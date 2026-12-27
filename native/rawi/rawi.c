/* Rawi diacritizer inference without ONNX Runtime (Fasih for Android). See rawi.h.
 * The model, the weights file format and the arithmetic follow rawi_native.c by Riad Assoum
 * (Fasih for NVDA); the ARM NEON kernels and the library interface are Fasih for Android's.
 * Weights: version 1 (fp32), 2 (fp16) and 3 (Fasih for NVDA 2.23: one kind byte per tensor, int8 with one scale per
 * row among them). Every tensor is turned into fp32 at load, so the kernels below are the same for every version. */
#include "rawi.h"

#include <math.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#if defined(__ARM_NEON) || defined(__ARM_NEON__)
#include <arm_neon.h>
#define RAWI_NEON 1
#endif

#define H 256
#define G (4 * H)
#define MAX_SYMBOLS 100000u

struct rawi {
    uint32_t V, E, D;
    int threads;
    float *emb, *wih[2][2], *whh[2][2], *bb[2][2], *pw, *pb, *vw, *vb;
    float *tbl[2];              /* layer 0: W.emb[c] + b per character and direction, filled on first use */
    unsigned char *tblok[2];
    size_t cap;                 /* buffers below hold cap symbols */
    float *x0, *y0, *y1, *proj[2], *lg;
    int32_t stops;              /* rawi_stops() when the text being read began; negative: it is not to be stopped */
};

/* ---------------------------------------------------------------- kernels: out[r] = W[r,:] . x */

#ifdef RAWI_NEON
#if defined(__aarch64__)
#define MLA(acc, a, b) vfmaq_f32((acc), (a), (b))
static inline float hsum(float32x4_t v) { return vaddvq_f32(v); }
#else
#define MLA(acc, a, b) vmlaq_f32((acc), (a), (b))
static inline float hsum(float32x4_t v) {
    float32x2_t s = vadd_f32(vget_low_f32(v), vget_high_f32(v));
    return vget_lane_f32(vpadd_f32(s, s), 0);
}
#endif

/* n is a multiple of 8 */
static void rows(const float *W, int nrows, int n, const float *x, float *out) {
    int r = 0;
    for (; r + 4 <= nrows; r += 4) {
        const float *w0 = W + (size_t)r * n, *w1 = w0 + n, *w2 = w1 + n, *w3 = w2 + n;
        float32x4_t a0 = vdupq_n_f32(0), a1 = a0, a2 = a0, a3 = a0, b0 = a0, b1 = a0, b2 = a0, b3 = a0;
        for (int i = 0; i < n; i += 8) {
            float32x4_t xa = vld1q_f32(x + i), xb = vld1q_f32(x + i + 4);
            a0 = MLA(a0, vld1q_f32(w0 + i), xa); b0 = MLA(b0, vld1q_f32(w0 + i + 4), xb);
            a1 = MLA(a1, vld1q_f32(w1 + i), xa); b1 = MLA(b1, vld1q_f32(w1 + i + 4), xb);
            a2 = MLA(a2, vld1q_f32(w2 + i), xa); b2 = MLA(b2, vld1q_f32(w2 + i + 4), xb);
            a3 = MLA(a3, vld1q_f32(w3 + i), xa); b3 = MLA(b3, vld1q_f32(w3 + i + 4), xb);
        }
        out[r] = hsum(vaddq_f32(a0, b0)); out[r + 1] = hsum(vaddq_f32(a1, b1));
        out[r + 2] = hsum(vaddq_f32(a2, b2)); out[r + 3] = hsum(vaddq_f32(a3, b3));
    }
    for (; r < nrows; r++) {
        const float *w = W + (size_t)r * n;
        float32x4_t a = vdupq_n_f32(0), b = a;
        for (int i = 0; i < n; i += 8) {
            a = MLA(a, vld1q_f32(w + i), vld1q_f32(x + i));
            b = MLA(b, vld1q_f32(w + i + 4), vld1q_f32(x + i + 4));
        }
        out[r] = hsum(vaddq_f32(a, b));
    }
}

/* Input projection of a whole layer: out[t*G + r] = W[r,:] . X[t,:] for t < n. Four time steps share each
 * load of a weight row, so the 2 MB weight matrix is read a quarter as often. in is a multiple of 8. */
static void proj(const float *W, int nrows, int in, const float *X, int n, float *out) {
    int t = 0;
    for (; t + 4 <= n; t += 4) {
        const float *x0 = X + (size_t)t * in, *x1 = x0 + in, *x2 = x1 + in, *x3 = x2 + in;
        for (int r = 0; r < nrows; r++) {
            const float *w = W + (size_t)r * in;
            float32x4_t a0 = vdupq_n_f32(0), a1 = a0, a2 = a0, a3 = a0;
            for (int i = 0; i < in; i += 4) {
                float32x4_t wv = vld1q_f32(w + i);
                a0 = MLA(a0, wv, vld1q_f32(x0 + i)); a1 = MLA(a1, wv, vld1q_f32(x1 + i));
                a2 = MLA(a2, wv, vld1q_f32(x2 + i)); a3 = MLA(a3, wv, vld1q_f32(x3 + i));
            }
            out[(size_t)t * G + r] = hsum(a0); out[(size_t)(t + 1) * G + r] = hsum(a1);
            out[(size_t)(t + 2) * G + r] = hsum(a2); out[(size_t)(t + 3) * G + r] = hsum(a3);
        }
    }
    for (; t < n; t++) rows(W, nrows, in, X + (size_t)t * in, out + (size_t)t * G);
}

/* exp, the Cephes polynomial (as in Riad's AVX2 kernel), four lanes at a time */
static inline float32x4_t exp4(float32x4_t x) {
    x = vminq_f32(x, vdupq_n_f32(88.3762626647949f));
    x = vmaxq_f32(x, vdupq_n_f32(-88.3762626647949f));
    float32x4_t fx = MLA(vdupq_n_f32(0.5f), x, vdupq_n_f32(1.44269504088896341f));
    float32x4_t tr = vcvtq_f32_s32(vcvtq_s32_f32(fx));                          /* toward zero */
    uint32x4_t gt = vcgtq_f32(tr, fx);                                          /* floor */
    fx = vsubq_f32(tr, vreinterpretq_f32_u32(vandq_u32(gt, vreinterpretq_u32_f32(vdupq_n_f32(1.0f)))));
    x = vmlsq_f32(x, fx, vdupq_n_f32(0.693359375f));
    x = vmlsq_f32(x, fx, vdupq_n_f32(-2.12194440e-4f));
    float32x4_t z = vmulq_f32(x, x);
    float32x4_t y = vdupq_n_f32(1.9875691500E-4f);
    y = MLA(vdupq_n_f32(1.3981999507E-3f), y, x);
    y = MLA(vdupq_n_f32(8.3334519073E-3f), y, x);
    y = MLA(vdupq_n_f32(4.1665795894E-2f), y, x);
    y = MLA(vdupq_n_f32(1.6666665459E-1f), y, x);
    y = MLA(vdupq_n_f32(5.0000001201E-1f), y, x);
    y = MLA(x, y, z);
    y = vaddq_f32(y, vdupq_n_f32(1.0f));
    int32x4_t e = vshlq_n_s32(vaddq_s32(vcvtq_s32_f32(fx), vdupq_n_s32(127)), 23);
    return vmulq_f32(y, vreinterpretq_f32_s32(e));
}

static inline float32x4_t recip4(float32x4_t d) {
#if defined(__aarch64__)
    return vdivq_f32(vdupq_n_f32(1.0f), d);
#else
    float32x4_t r = vrecpeq_f32(d);
    r = vmulq_f32(vrecpsq_f32(d, r), r);
    r = vmulq_f32(vrecpsq_f32(d, r), r);
    return vmulq_f32(vrecpsq_f32(d, r), r);
#endif
}

static inline float32x4_t sig4(float32x4_t x) {
    return recip4(vaddq_f32(vdupq_n_f32(1.0f), exp4(vnegq_f32(x))));
}

static inline float32x4_t tanh4(float32x4_t x) {
    return vsubq_f32(vmulq_f32(vdupq_n_f32(2.0f), sig4(vaddq_f32(x, x))), vdupq_n_f32(1.0f));
}

/* LSTM cell, gates in the order i, f, g, o */
static void cell(const float *z, float *c, float *h) {
    for (int k = 0; k < H; k += 4) {
        float32x4_t i = sig4(vld1q_f32(z + k)), f = sig4(vld1q_f32(z + H + k));
        float32x4_t g = tanh4(vld1q_f32(z + 2 * H + k)), o = sig4(vld1q_f32(z + 3 * H + k));
        float32x4_t cc = MLA(vmulq_f32(i, g), f, vld1q_f32(c + k));
        vst1q_f32(c + k, cc);
        vst1q_f32(h + k, vmulq_f32(o, tanh4(cc)));
    }
}

#else /* portable C */

static float dot(const float *a, const float *b, int n) {
    float s0 = 0, s1 = 0, s2 = 0, s3 = 0, s4 = 0, s5 = 0, s6 = 0, s7 = 0;
    for (int i = 0; i < n; i += 8) {
        s0 += a[i] * b[i]; s1 += a[i + 1] * b[i + 1]; s2 += a[i + 2] * b[i + 2]; s3 += a[i + 3] * b[i + 3];
        s4 += a[i + 4] * b[i + 4]; s5 += a[i + 5] * b[i + 5]; s6 += a[i + 6] * b[i + 6]; s7 += a[i + 7] * b[i + 7];
    }
    return ((s0 + s4) + (s1 + s5)) + ((s2 + s6) + (s3 + s7));
}

static void rows(const float *W, int nrows, int n, const float *x, float *out) {
    for (int r = 0; r < nrows; r++) out[r] = dot(x, W + (size_t)r * n, n);
}

static void proj(const float *W, int nrows, int in, const float *X, int n, float *out) {
    for (int t = 0; t < n; t++) rows(W, nrows, in, X + (size_t)t * in, out + (size_t)t * G);
}

static float sigm(float x) { return 1.0f / (1.0f + expf(-x)); }

static void cell(const float *z, float *c, float *h) {
    for (int k = 0; k < H; k++) {
        float i = sigm(z[k]), f = sigm(z[H + k]), g = tanhf(z[2 * H + k]), o = sigm(z[3 * H + k]);
        c[k] = f * c[k] + i * g;
        h[k] = o * tanhf(c[k]);
    }
}

#endif

/* ---------------------------------------------------------------- weights */

static float h2f(uint16_t h) {
    uint32_t s = (uint32_t)(h >> 15) << 31, e = (h >> 10) & 31, m = h & 1023, u;
    if (e == 0) {
        if (!m) u = s;
        else { int k = 0; while (!(m & 1024)) { m <<= 1; k++; } m &= 1023; u = s | ((uint32_t)(113 - k) << 23) | (m << 13); }
    } else if (e == 31) u = s | 0x7F800000u | (m << 13);
    else u = s | ((e + 112) << 23) | (m << 13);
    float f; memcpy(&f, &u, 4); return f;
}

static float *rd_f(FILE *f, size_t n, int ver) {
    float *p = malloc(n * sizeof *p);
    if (!p) return NULL;
    if (ver == 1) {
        if (fread(p, sizeof *p, n, f) != n) { free(p); return NULL; }
        return p;
    }
    uint16_t *b = malloc(n * 2);
    if (!b || fread(b, 2, n, f) != n) { free(b); free(p); return NULL; }
    for (size_t i = 0; i < n; i++) p[i] = h2f(b[i]);
    free(b);
    return p;
}

/* Version 3: before each tensor one kind byte, then its rows and cols. 0 fp32, 1 fp16, 2 int8 with one fp32 scale per
 * 32 weights, 3 int8 with one fp32 scale per row, 4 int4 (two per byte) with one fp32 scale per 32 weights. A size
 * that is not a whole number of blocks, an unknown kind, a short file or a value that is not finite refuses it. */
static float *rd_v3(FILE *f, uint32_t rows, uint32_t cols) {
    unsigned char kind; uint32_t r, c;
    size_t n = (size_t)rows * cols;
    if (n == 0 || n > ((size_t)1 << 28)) return NULL;
    if (fread(&kind, 1, 1, f) != 1 || fread(&r, 4, 1, f) != 1 || fread(&c, 4, 1, f) != 1 || r != rows || c != cols) return NULL;
    float *p = malloc(n * sizeof *p);
    if (!p) return NULL;
    if (kind == 0) {
        if (fread(p, sizeof *p, n, f) != n) goto bad;
    } else if (kind == 1) {
        uint16_t *b = malloc(n * 2);
        if (!b || fread(b, 2, n, f) != n) { free(b); goto bad; }
        for (size_t i = 0; i < n; i++) p[i] = h2f(b[i]);
        free(b);
    } else if (kind == 2 || kind == 3) {
        size_t blk = kind == 2 ? 32 : cols;
        if (n % blk) goto bad;
        size_t ns = n / blk;
        int8_t *q = malloc(n); float *s = malloc(ns * sizeof *s);
        if (!q || !s || fread(q, 1, n, f) != n || fread(s, sizeof *s, ns, f) != ns) { free(q); free(s); goto bad; }
        for (size_t i = 0; i < n; i++) p[i] = (float)q[i] * s[i / blk];
        free(q); free(s);
    } else if (kind == 4) {
        if (n % 32) goto bad;
        size_t ns = n / 32;
        uint8_t *b = malloc(n / 2); float *s = malloc(ns * sizeof *s);
        if (!b || !s || fread(b, 1, n / 2, f) != n / 2 || fread(s, sizeof *s, ns, f) != ns) { free(b); free(s); goto bad; }
        for (size_t i = 0; i < n; i++) {
            int nib = (i & 1) ? (b[i / 2] >> 4) : (b[i / 2] & 15);
            if (nib > 7) nib -= 16;
            p[i] = (float)nib * s[i / 32];
        }
        free(b); free(s);
    } else goto bad;
    for (size_t i = 0; i < n; i++) if (!isfinite(p[i])) goto bad;
    return p;
bad:
    free(p);
    return NULL;
}

void rawi_close(rawi *m) {
    if (!m) return;
    free(m->emb);
    for (int l = 0; l < 2; l++) for (int d = 0; d < 2; d++) { free(m->wih[l][d]); free(m->whh[l][d]); free(m->bb[l][d]); }
    free(m->pw); free(m->pb); free(m->vw); free(m->vb);
    for (int d = 0; d < 2; d++) { free(m->tbl[d]); free(m->tblok[d]); free(m->proj[d]); }
    free(m->x0); free(m->y0); free(m->y1); free(m->lg);
    free(m);
}

rawi *rawi_open(const char *path, int threads) {
    FILE *f = path ? fopen(path, "rb") : NULL;
    if (!f) return NULL;
    rawi *m = calloc(1, sizeof *m);
    char magic[4]; uint32_t h[6];
    int ok = m && fread(magic, 1, 4, f) == 4 && !memcmp(magic, "RAWN", 4) && fread(h, 4, 6, f) == 6
             && (h[0] == 1 || h[0] == 2 || h[0] == 3) && h[3] == H && h[4] == 2;
    if (ok) {
        int ver = (int)h[0];
        m->V = h[1]; m->E = h[2]; m->D = h[5];
        m->threads = threads < 1 ? 1 : threads;
        ok = m->V > 0 && m->D > 0 && m->E > 0 && m->E % 8 == 0 && m->E <= 512 && m->D <= 4096;
        if (ok && ver == 3) {
            ok = (m->emb = rd_v3(f, m->V, m->E)) != NULL;
            for (int l = 0; ok && l < 2; l++) for (int d = 0; ok && d < 2; d++) {
                uint32_t in = l == 0 ? m->E : 2 * H;
                ok = (m->wih[l][d] = rd_v3(f, G, in)) && (m->whh[l][d] = rd_v3(f, G, H)) && (m->bb[l][d] = rd_v3(f, 1, G));
            }
            if (ok) ok = (m->pw = rd_v3(f, 1, 2 * H)) && (m->pb = rd_v3(f, 1, 1))
                         && (m->vw = rd_v3(f, m->D, 2 * H)) && (m->vb = rd_v3(f, 1, m->D));
        } else if (ok) {
            ok = (m->emb = rd_f(f, (size_t)m->V * m->E, ver)) != NULL;
            for (int l = 0; ok && l < 2; l++) for (int d = 0; ok && d < 2; d++) {
                size_t in = l == 0 ? m->E : 2 * H;
                ok = (m->wih[l][d] = rd_f(f, (size_t)G * in, ver)) && (m->whh[l][d] = rd_f(f, (size_t)G * H, ver))
                     && (m->bb[l][d] = rd_f(f, G, ver));
            }
            if (ok) ok = (m->pw = rd_f(f, 2 * H, ver)) && (m->pb = rd_f(f, 1, ver))
                         && (m->vw = rd_f(f, (size_t)m->D * 2 * H, ver)) && (m->vb = rd_f(f, m->D, ver));
        }
        if (ok) { int extra = fgetc(f); ok = extra == EOF; }                  /* nothing after the last tensor */
        if (ok) ok = (m->lg = malloc(m->D * sizeof(float))) != NULL;
        for (int d = 0; ok && d < 2; d++)
            ok = (m->tbl[d] = malloc((size_t)m->V * G * sizeof(float))) && (m->tblok[d] = calloc(m->V, 1));
    }
    fclose(f);
    if (!ok) { rawi_close(m); return NULL; }
    return m;
}

uint32_t rawi_vocab_size(const rawi *m) { return m ? m->V : 0; }
uint32_t rawi_class_count(const rawi *m) { return m ? m->D : 0; }

/* ---------------------------------------------------------------- inference */

/* how often speech was stopped (never negative), and what it was when the text being read began */
static int32_t stop_count;
int32_t rawi_stops(void) { return __atomic_load_n(&stop_count, __ATOMIC_ACQUIRE); }
void rawi_stop(void) {
    int32_t was = rawi_stops();
    while (!__atomic_compare_exchange_n(&stop_count, &was, was == INT32_MAX ? 0 : was + 1, 0, __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE)) { }
}
static inline int stopped(const rawi *m) { return m->stops >= 0 && m->stops != rawi_stops(); }

/* one direction of one layer. x: n x in (row-major); y: n x 2H, this direction's half written */
static void dirpass(rawi *m, int l, int d, const float *x, int in, int n, float *y, float *pr, const int64_t *ids) {
    const float *W = m->wih[l][d], *U = m->whh[l][d], *B = m->bb[l][d];
    if (l == 0) {                     /* layer 0 sees only the embedding: W.emb[c] + b is cached per character */
        for (int t = 0; t < n; t++) {
            int64_t c = ids[t];
            float *e = m->tbl[d] + (size_t)c * G;
            if (!m->tblok[d][c]) {
                rows(W, G, in, x + (size_t)t * in, e);
                for (int g = 0; g < G; g++) e[g] += B[g];
                m->tblok[d][c] = 1;
            }
            memcpy(pr + (size_t)t * G, e, G * sizeof(float));
        }
    } else {
        for (int t = 0; t < n; t += 32) {        /* in slices, to notice a stop: groups of 4 stay whole, the same numbers */
            if (stopped(m)) return;
            proj(W, G, in, x + (size_t)t * in, n - t < 32 ? n - t : 32, pr + (size_t)t * G);
        }
        for (int t = 0; t < n; t++) { float *pt = pr + (size_t)t * G; for (int g = 0; g < G; g++) pt[g] += B[g]; }
    }
    float hs[H], cs[H], z[G];
    memset(hs, 0, sizeof hs); memset(cs, 0, sizeof cs);
    for (int s = 0; s < n; s++) {
        if (!(s & 15) && stopped(m)) return;
        int t = d ? n - 1 - s : s;
        const float *pt = pr + (size_t)t * G;
        rows(U, G, H, hs, z);
        for (int g = 0; g < G; g++) z[g] += pt[g];
        cell(z, cs, hs);
        memcpy(y + (size_t)t * 2 * H + d * H, hs, sizeof hs);
    }
}

typedef struct { rawi *m; int l, d, in, n; const float *x; float *y, *pr; const int64_t *ids; } job_t;

static void *jobmain(void *p) {
    job_t *j = p;
    dirpass(j->m, j->l, j->d, j->x, j->in, j->n, j->y, j->pr, j->ids);
    return NULL;
}

/* The two directions are independent and write separate halves of y, and the layer-0 cache is per
 * direction, so running them side by side gives exactly the same numbers. */
static void layer(rawi *m, int l, const float *x, int in, int n, float *y, const int64_t *ids) {
    if (m->threads >= 2 && n >= 16) {
        job_t j = {m, l, 1, in, n, x, y, m->proj[1], ids};
        pthread_t th;
        if (pthread_create(&th, NULL, jobmain, &j) == 0) {
            dirpass(m, l, 0, x, in, n, y, m->proj[0], ids);
            pthread_join(th, NULL);
            return;
        }
    }
    dirpass(m, l, 0, x, in, n, y, m->proj[0], ids);
    dirpass(m, l, 1, x, in, n, y, m->proj[0], ids);
}

static int reserve(rawi *m, size_t n) {
    if (n <= m->cap) return 1;
    size_t cap = n < 64 ? 64 : n * 2;
    float *x0 = realloc(m->x0, cap * m->E * sizeof(float)); if (x0) m->x0 = x0;
    float *y0 = realloc(m->y0, cap * 2 * H * sizeof(float)); if (y0) m->y0 = y0;
    float *y1 = realloc(m->y1, cap * 2 * H * sizeof(float)); if (y1) m->y1 = y1;
    float *p0 = realloc(m->proj[0], cap * G * sizeof(float)); if (p0) m->proj[0] = p0;
    float *p1 = realloc(m->proj[1], cap * G * sizeof(float)); if (p1) m->proj[1] = p1;
    if (!x0 || !y0 || !y1 || !p0 || !p1) return 0;
    m->cap = cap;
    return 1;
}

int rawi_run(rawi *m, const int64_t *ids, uint32_t n, int32_t *cls, float *conf) {
    return rawi_run_until(m, ids, n, cls, conf, -1);
}

int rawi_run_until(rawi *m, const int64_t *ids, uint32_t n, int32_t *cls, float *conf, int32_t stops) {
    if (!m || (n && (!ids || !cls)) || n > MAX_SYMBOLS) return -1;
    if (n == 0) return 0;
    for (uint32_t i = 0; i < n; i++) if (ids[i] < 0 || ids[i] >= (int64_t)m->V) return -2;
    if (!reserve(m, n)) return -3;
    m->stops = stops;
    for (uint32_t i = 0; i < n; i++) memcpy(m->x0 + (size_t)i * m->E, m->emb + (size_t)ids[i] * m->E, m->E * sizeof(float));
    layer(m, 0, m->x0, (int)m->E, (int)n, m->y0, ids);
    if (stopped(m)) return 1;
    layer(m, 1, m->y0, 2 * H, (int)n, m->y1, ids);
    if (stopped(m)) return 1;
    for (uint32_t i = 0; i < n; i++) {
        const float *hh = m->y1 + (size_t)i * 2 * H;
        float p0, mx = -1e30f;
        int arg = 0;
        rows(m->pw, 1, 2 * H, hh, &p0);
        float p = m->pb[0] + p0;
        rows(m->vw, (int)m->D, 2 * H, hh, m->lg);
        for (uint32_t j = 0; j < m->D; j++) { m->lg[j] += m->vb[j]; if (m->lg[j] > mx) { mx = m->lg[j]; arg = (int)j; } }
        float pr = 1.0f / (1.0f + expf(-p));
        if (p > 0) {
            float sum = 0;
            for (uint32_t j = 0; j < m->D; j++) sum += expf(m->lg[j] - mx);
            float sm = 1.0f / sum;
            cls[i] = arg;
            if (conf) conf[i] = pr < sm ? pr : sm;
        } else {
            cls[i] = 0;
            if (conf) conf[i] = 1.0f - pr;
        }
    }
    return 0;
}
