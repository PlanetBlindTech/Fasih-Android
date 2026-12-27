/* The same work as PackedData.java, for the first start after an installation: Java code still runs slowly then. */
#define _FILE_OFFSET_BITS 64
#define _POSIX_C_SOURCE 200809L
#include "unpack.h"

#include <errno.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <zlib.h>

#include "lzma/Lzma2Dec.h"

enum { NUMBERS = 1, STATES = 2 };
enum { LZMA2 = 1, BY_COLUMN = 2 };
enum { LABELS = 125, MANY = 140, MANY_MAX = 100 };
enum { LAST = 0, SHARED = 1, DEEPER = 2, NEW_SHARED = 3 };
enum { MAX_STREAMS = 9, WRITE_BYTES = 1 << 16, MAX_LENGTH = 1 << 28 };
enum { BAD_FORMAT = -1, NO_MEMORY = -2, WRITE_FAILED = -3, DAMAGED = -4 };

typedef struct {
    int method;
    uint32_t packed, length;
    const uint8_t *at;
} Stream;

typedef struct {
    int kind, streams;
    uint32_t width, at, length, crc;
    Stream s[MAX_STREAMS];
} Part;

static uint32_t be32(const uint8_t *p) {
    return (uint32_t) p[0] << 24 | (uint32_t) p[1] << 16 | (uint32_t) p[2] << 8 | p[3];
}

static uint8_t *put32(uint8_t *p, uint32_t v) {
    p[0] = (uint8_t) (v >> 24);
    p[1] = (uint8_t) (v >> 16);
    p[2] = (uint8_t) (v >> 8);
    p[3] = (uint8_t) v;
    return p + 4;
}

static int find_part(const uint8_t *data, size_t size, int wanted, Part *out) {
    if (size < 12 || be32(data) != 0x465A5031u) {
        return BAD_FORMAT;
    }
    const uint32_t whole = be32(data + 4), parts = be32(data + 8);
    if (wanted < 0 || (uint32_t) wanted >= parts || whole > MAX_LENGTH) {
        return BAD_FORMAT;
    }
    size_t p = 12;
    uint64_t before = 0;                                    /* packed bytes of the parts before the wanted one */
    for (uint32_t i = 0; i < parts; i++) {
        if (size - p < 18) {
            return BAD_FORMAT;
        }
        const int streams = data[p + 17];
        if (streams < 1 || streams > MAX_STREAMS || size - p - 18 < (size_t) streams * 9) {
            return BAD_FORMAT;
        }
        const int mine = i == (uint32_t) wanted;
        if (mine) {
            out->kind = data[p];
            out->width = be32(data + p + 1);
            out->at = be32(data + p + 5);
            out->length = be32(data + p + 9);
            out->crc = be32(data + p + 13);
            out->streams = streams;
            if (out->length > whole || out->at > whole - out->length) {
                return BAD_FORMAT;
            }
        }
        p += 18;
        for (int k = 0; k < streams; k++, p += 9) {
            if (mine) {
                out->s[k].method = data[p];
                out->s[k].packed = be32(data + p + 1);
                out->s[k].length = be32(data + p + 5);
                if (out->s[k].length > MAX_LENGTH) {
                    return BAD_FORMAT;
                }
            } else if (i < (uint32_t) wanted) {
                before += be32(data + p + 1);
            }
        }
    }
    uint64_t at = p + before;
    for (int k = 0; k < out->streams; k++) {
        if (at > size || out->s[k].packed > size - at) {
            return BAD_FORMAT;
        }
        out->s[k].at = data + at;
        at += out->s[k].packed;
    }
    return 0;
}

static void *lzma_alloc(ISzAllocPtr p, size_t size) {
    (void) p;
    return malloc(size);
}

static void lzma_free(ISzAllocPtr p, void *address) {
    (void) p;
    free(address);
}

static const ISzAlloc ALLOC = {lzma_alloc, lzma_free};

/* The bytes of a stream: its place in the packed file when it is stored as it is, else *own, which the caller frees. */
static int stream_bytes(const Stream *s, const uint8_t **bytes, uint8_t **own) {
    *own = NULL;
    if (!(s->method & LZMA2)) {
        if (s->packed != s->length) {
            return BAD_FORMAT;
        }
        *bytes = s->at;
        return 0;
    }
    uint8_t *out = malloc(s->length ? s->length : 1);
    if (!out) {
        return NO_MEMORY;
    }
    SizeT length = s->length, packed = s->packed;
    ELzmaStatus status;
    const SRes r = Lzma2Decode(out, &length, s->at, &packed, 40, LZMA_FINISH_END, &status, &ALLOC);
    if (r != SZ_OK || length != s->length || status != LZMA_STATUS_FINISHED_WITH_MARK) {
        free(out);
        return r == SZ_ERROR_MEM ? NO_MEMORY : DAMAGED;
    }
    *bytes = *own = out;
    return 0;
}

static int write_at(int fd, const uint8_t *b, size_t length, off_t at) {
    while (length > 0) {
        const ssize_t n = pwrite(fd, b, length, at);
        if (n < 0 && errno == EINTR) {
            continue;
        }
        if (n <= 0) {
            return WRITE_FAILED;
        }
        b += n;
        length -= (size_t) n;
        at += n;
    }
    return 0;
}

/* Rows of `width` 32-bit numbers from four streams, one for each byte of a number. */
static int numbers(const Part *p, int fd) {
    if (p->streams != 4 || p->width == 0 || p->width > MAX_LENGTH / 4 || p->length % (4 * p->width) != 0) {
        return BAD_FORMAT;
    }
    const size_t width = p->width, count = p->length / 4, rows = count / width;
    uint8_t *out = malloc(p->length ? p->length : 1);
    if (!out) {
        return NO_MEMORY;
    }
    int result = 0;
    for (int plane = 0; plane < 4 && result == 0; plane++) {
        const uint8_t *b;
        uint8_t *own;
        if (p->s[plane].length != count) {
            result = BAD_FORMAT;
            break;
        }
        result = stream_bytes(&p->s[plane], &b, &own);
        if (result != 0) {
            break;
        }
        if (p->s[plane].method & BY_COLUMN) {
            /* a row at a time, so what is written stays close together */
            for (size_t r = 0; r < rows; r++) {
                uint8_t *o = out + 4 * width * r + plane;
                const uint8_t *in = b + r;
                for (size_t c = 0; c < width; c++, o += 4, in += rows) {
                    *o = *in;
                }
            }
        } else {
            uint8_t *o = out + plane;
            for (size_t i = 0; i < count; i++, o += 4) {
                *o = b[i];
            }
        }
        free(own);
    }
    if (result == 0) {
        result = (uint32_t) crc32(0, out, p->length) == p->crc ? write_at(fd, out, p->length, p->at) : DAMAGED;
    }
    free(out);
    return result;
}

static int plain(const Part *p, int fd) {
    const uint8_t *b;
    uint8_t *own;
    if (p->s[0].length != p->length) {
        return BAD_FORMAT;
    }
    int result = stream_bytes(&p->s[0], &b, &own);
    if (result == 0) {
        result = (uint32_t) crc32(0, b, p->length) == p->crc ? write_at(fd, b, p->length, p->at) : DAMAGED;
        free(own);
    }
    return result;
}

static uint32_t three(const uint8_t *const *planes, size_t k) {
    return planes[0][k] | (uint32_t) planes[1][k] << 8 | (uint32_t) planes[2][k] << 16;
}

/* A dictionary, see PackedData.unpackStates. */
static int states(const Part *p, int fd) {
    const uint8_t *in[MAX_STREAMS] = {0};
    uint8_t *own[MAX_STREAMS] = {0};
    uint32_t *pile = NULL, *shared = NULL;
    uint8_t *out = NULL;
    int result = p->streams == MAX_STREAMS ? 0 : BAD_FORMAT;
    for (int i = 0; i < MAX_STREAMS && result == 0; i++) {
        result = stream_bytes(&p->s[i], &in[i], &own[i]);
    }
    if (result != 0) {
        goto end;
    }
    result = BAD_FORMAT;                                    /* until the last state is in place */
    const uint8_t *head = in[0], *codes = in[1], *more = in[2];
    const uint8_t *const *fresh = in + 3, *const *again = in + 6;
    const size_t head_length = p->s[0].length, more_length = p->s[2].length;
    const size_t fresh_count = p->s[3].length, again_count = p->s[6].length;
    if (head_length < 12 || p->s[4].length != fresh_count || p->s[5].length != fresh_count
            || p->s[7].length != again_count || p->s[8].length != again_count) {
        goto end;
    }
    const uint32_t count = be32(head), label_count = be32(head + 4);
    if (label_count > LABELS || head_length < 12 + 4 * (size_t) label_count || count == 0 || count > p->length / 5) {
        goto end;
    }
    const uint8_t *labels = head + 8;
    const uint32_t first_size = be32(labels + 4 * label_count);
    const uint8_t *prefix = labels + 4 * label_count + 4;
    const size_t prefix_length = (size_t) (head + head_length - prefix);
    if (prefix_length > p->length || first_size > p->length - prefix_length) {
        goto end;
    }

    /* The whole file in memory: the states after the first one, then what stands before them. */
    pile = malloc(((size_t) count + 1) * sizeof *pile);
    shared = malloc((fresh_count + 1) * sizeof *shared);
    out = malloc(p->length ? p->length : 1);
    if (!pile || !shared || !out) {
        result = NO_MEMORY;
        goto end;
    }
    memcpy(out, prefix, prefix_length);
    size_t top = 0, shared_count = 0, again_at = 0, more_at = 0, c = p->s[1].length;
    uint8_t *w = out + prefix_length + first_size, *limit = out + p->length;
    for (uint32_t n = 1; n <= count; n++) {
        if (n == count) {                                   /* state 0 */
            if (w != limit) {
                goto end;
            }
            w = out + prefix_length;
            limit = w + first_size;
        }
        if (c == 0) {
            goto end;
        }
        unsigned code = codes[--c], last = 0, route = LAST;
        uint32_t arcs = 1;
        const int many = code >= MANY;
        if (many) {
            arcs = code - MANY;
            if (arcs == MANY_MAX) {
                if (more_length - more_at < 2) {
                    goto end;
                }
                arcs = (uint32_t) more[more_at] << 8 | more[more_at + 1];
                more_at += 2;
            }
            if (more_at >= more_length) {
                goto end;
            }
            last = more[more_at++];
        } else if (code >= LABELS) {
            route = (code - LABELS) & 3;
            last = (code - LABELS) >> 2;
            if (c == 0) {
                goto end;
            }
            code = codes[--c];
        }
        if ((size_t) (limit - w) < 5 + 8 * (size_t) arcs) {
            goto end;
        }
        *w++ = (uint8_t) last;
        w = put32(w, arcs);
        for (uint32_t j = 0; j < arcs; j++) {
            if (many) {
                if (c == 0 || more_at >= more_length) {
                    goto end;
                }
                code = codes[--c];
                route = more[more_at++];
            }
            uint32_t to;
            if (route == LAST) {
                if (top == 0) {
                    goto end;
                }
                to = pile[--top];
            } else if (route == SHARED) {
                if (again_at >= again_count) {
                    goto end;
                }
                const uint32_t k = three(again, again_at++);
                if (k >= shared_count) {
                    goto end;
                }
                to = shared[k];
            } else if (route == NEW_SHARED) {
                if (shared_count >= fresh_count) {
                    goto end;
                }
                to = n - three(fresh, shared_count);
                shared[shared_count++] = to;
            } else if (route == DEEPER) {
                if (more_length - more_at < 2) {
                    goto end;
                }
                const size_t depth = (size_t) more[more_at] << 8 | more[more_at + 1];
                more_at += 2;
                if (depth >= top) {
                    goto end;
                }
                uint32_t *k = pile + top - 1 - depth;
                to = *k;
                memmove(k, k + 1, depth * sizeof *k);
                top--;
            } else {
                goto end;
            }
            if (code >= label_count) {
                goto end;
            }
            w = put32(w, to);
            memcpy(w, labels + 4 * code, 4);
            w += 4;
        }
        pile[top++] = n;
    }
    if (w != limit) {
        goto end;
    }
    /* The checksum is of the states after the first one, then of what stands before them. */
    const size_t before = prefix_length + first_size;
    uLong crc = crc32(0, out + before, (uInt) (p->length - before));
    crc = crc32(crc, out, (uInt) before);
    result = (uint32_t) crc == p->crc ? write_at(fd, out, p->length, p->at) : DAMAGED;
end:
    for (int i = 0; i < MAX_STREAMS; i++) {
        free(own[i]);
    }
    free(pile);
    free(shared);
    free(out);
    return result;
}

int fz_unpack(const uint8_t *data, size_t size, int part, int fd) {
    Part p;
    const int found = find_part(data, size, part, &p);
    if (found != 0) {
        return found;
    }
    return p.kind == STATES ? states(&p, fd) : p.kind == NUMBERS ? numbers(&p, fd) : plain(&p, fd);
}
