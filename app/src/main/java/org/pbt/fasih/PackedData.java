package org.pbt.fasih;

import org.tukaani.xz.LZMA2InputStream;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.zip.CRC32;

/**
 * A large data file as the APK holds it (".fz"), made by AssetPacker during the build. The file is cut into parts that
 * are unpacked on their own, so several processor cores work on it at once, and each part is stored in the order that
 * compresses best: the numbers of a voice by byte (the lowest bytes are noise and are stored as they are, which costs
 * no time), the English dictionary by what its states have in common. What comes out is the original, byte by byte;
 * the checksum of each part says so. No Android classes here: the build unpacks every file it packs, to compare it.
 */
final class PackedData {
    static final String SUFFIX = ".fz";
    static final int MAGIC = 0x465A5031;            // "FZP1"

    static final int PLAIN = 0;
    /** Rows of {@code width} 32-bit numbers: four streams, the first byte of every number, then the second... */
    static final int NUMBERS = 1;
    /** The states and arcs of a dictionary (see {@link #unpackStates}). */
    static final int STATES = 2;

    static final int STORED = 0;
    static final int LZMA2 = 1;
    /** The bytes of a column follow each other, instead of those of a row. */
    static final int BY_COLUMN = 2;

    /** Codes of the dictionary's main stream; below LABELS the code is the label of a state's only arc. */
    static final int LABELS = 125;
    static final int MANY = 140;
    static final int MANY_MAX = 100;
    /** Where an arc leads: to the state finished last, to a shared one, to one deeper in the pile, to a newly shared one. */
    static final int LAST = 0;
    static final int SHARED = 1;
    static final int DEEPER = 2;
    static final int NEW_SHARED = 3;

    private static final int WRITE_BYTES = 1 << 16;

    private static final class Stream {
        int method;
        int packed;
        int length;
        int at;
    }

    private static final class Part {
        int kind;
        int width;
        int at;
        int length;
        int crc;
        Stream[] streams;
    }

    private final ByteBuffer data;
    private final Part[] parts;
    final int length;

    PackedData(ByteBuffer source) throws IOException {
        data = source.duplicate();
        if (data.remaining() < 12 || data.getInt() != MAGIC) {
            throw new IOException("not a packed file");
        }
        length = data.getInt();
        parts = new Part[data.getInt()];
        for (int i = 0; i < parts.length; i++) {
            Part p = parts[i] = new Part();
            p.kind = data.get();
            p.width = data.getInt();
            p.at = data.getInt();
            p.length = data.getInt();
            p.crc = data.getInt();
            p.streams = new Stream[data.get()];
            for (int k = 0; k < p.streams.length; k++) {
                Stream s = p.streams[k] = new Stream();
                s.method = data.get();
                s.packed = data.getInt();
                s.length = data.getInt();
            }
        }
        int at = data.position();
        for (Part p : parts) {
            for (Stream s : p.streams) {
                s.at = at;
                at += s.packed;
            }
        }
        if (at > data.limit()) {
            throw new EOFException("packed file cut short");
        }
    }

    int parts() {
        return parts.length;
    }

    /** Unpacks part {@code index} to its place in {@code out}. Different parts can be unpacked at the same time. */
    void unpack(int index, FileChannel out) throws IOException {
        Part p = parts[index];
        CRC32 crc = new CRC32();
        if (p.kind == STATES) {
            unpackStates(p, out, crc);
        } else {
            byte[] whole = p.kind == NUMBERS ? numbers(p) : bytes(p.streams[0]);
            crc.update(whole, 0, whole.length);
            write(out, ByteBuffer.wrap(whole), p.at);
        }
        if ((int) crc.getValue() != p.crc) {
            throw new IOException("part " + index + " is damaged");
        }
    }

    private static void write(FileChannel out, ByteBuffer b, long at) throws IOException {
        while (b.hasRemaining()) {
            at += out.write(b, at);
        }
    }

    /** The dictionary size the build packs a stream of this length with. */
    static int dictionary(int length) {
        int size = 1 << 16;
        while (size < length && size < 1 << 23) {
            size <<= 1;
        }
        return size;
    }

    private byte[] bytes(Stream s) throws IOException {
        byte[] out = new byte[s.length];
        final ByteBuffer from = data.duplicate();
        from.limit(s.at + s.packed);
        from.position(s.at);
        if ((s.method & LZMA2) == 0) {
            from.get(out);
            return out;
        }
        InputStream raw = new InputStream() {
            @Override
            public int read() {
                return from.hasRemaining() ? from.get() & 0xFF : -1;
            }

            @Override
            public int read(byte[] b, int off, int len) {
                int n = Math.min(len, from.remaining());
                if (n <= 0) {
                    return len == 0 ? 0 : -1;
                }
                from.get(b, off, n);
                return n;
            }
        };
        try (InputStream in = new LZMA2InputStream(raw, dictionary(s.length))) {
            int n = 0;
            while (n < out.length) {
                int r = in.read(out, n, out.length - n);
                if (r < 0) {
                    throw new EOFException();
                }
                n += r;
            }
        }
        return out;
    }

    private byte[] numbers(Part p) throws IOException {
        byte[] out = new byte[p.length];
        int width = p.width;
        int rows = p.length / 4 / width;
        for (int plane = 0; plane < 4; plane++) {
            byte[] b = bytes(p.streams[plane]);
            if ((p.streams[plane].method & BY_COLUMN) == 0) {
                for (int i = 0, o = plane; i < b.length; i++, o += 4) {
                    out[o] = b[i];
                }
            } else {
                int i = 0;
                for (int c = 0; c < width; c++) {
                    for (int r = 0, o = plane + 4 * c; r < rows; r++, o += 4 * width) {
                        out[o] = b[i++];
                    }
                }
            }
        }
        return out;
    }

    /**
     * A dictionary: each state is a flag (final or not), the number of its arcs, and for each arc the state it leads to
     * and two labels. A state is numbered when all it leads to is, so nearly every arc leads to the state finished last
     * or to one that several words share. State 0, the start, stands first but leads to the others: it is packed last.
     */
    private void unpackStates(Part p, FileChannel out, CRC32 crc) throws IOException {
        ByteBuffer head = ByteBuffer.wrap(bytes(p.streams[0]));     // number of states, labels, size of state 0, the bytes before it
        byte[] codes = bytes(p.streams[1]);                         // from the last to the first
        byte[] more = bytes(p.streams[2]);
        byte[][] fresh = {bytes(p.streams[3]), bytes(p.streams[4]), bytes(p.streams[5])};
        byte[][] again = {bytes(p.streams[6]), bytes(p.streams[7]), bytes(p.streams[8])};
        int states = head.getInt();
        int[] labels = new int[head.getInt()];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = head.getInt();
        }
        int firstSize = head.getInt();
        int prefix = head.remaining();

        int[] pile = new int[1024];
        int top = 0;
        int[] shared = new int[fresh[0].length];
        int sharedCount = 0;
        int againAt = 0;
        int moreAt = 0;
        int c = codes.length;
        ByteBuffer b = ByteBuffer.allocate(WRITE_BYTES + 8 * 4096);
        long at = p.at + prefix + firstSize;
        for (int n = 1; n <= states; n++) {
            boolean first = n == states;                            // state 0
            if (first || b.position() >= WRITE_BYTES) {
                b.flip();
                crc.update(b.array(), 0, b.limit());
                write(out, b, at);
                at += b.limit();
                b.clear();
                if (first) {
                    at = p.at;
                    b = ByteBuffer.allocate(prefix + firstSize);
                    b.put(head);
                }
            }
            int code = codes[--c] & 0xFF;
            int arcs = 1;
            int last = 0;
            int route = LAST;
            boolean many = code >= MANY;
            if (many) {
                arcs = code - MANY;
                if (arcs == MANY_MAX) {
                    arcs = (more[moreAt++] & 0xFF) << 8 | more[moreAt++] & 0xFF;
                }
                last = more[moreAt++];
            } else if (code >= LABELS) {
                route = code - LABELS & 3;
                last = code - LABELS >> 2;
                code = codes[--c] & 0xFF;
            }
            b.put((byte) last).putInt(arcs);
            for (int j = 0; j < arcs; j++) {
                if (many) {
                    code = codes[--c] & 0xFF;
                    route = more[moreAt++];
                }
                int to;
                if (route == LAST) {
                    to = pile[--top];
                } else if (route == SHARED) {
                    to = shared[again[0][againAt] & 0xFF | (again[1][againAt] & 0xFF) << 8 | (again[2][againAt] & 0xFF) << 16];
                    againAt++;
                } else if (route == NEW_SHARED) {
                    int k = sharedCount++;
                    to = n - (fresh[0][k] & 0xFF | (fresh[1][k] & 0xFF) << 8 | (fresh[2][k] & 0xFF) << 16);
                    shared[k] = to;
                } else {
                    int depth = (more[moreAt++] & 0xFF) << 8 | more[moreAt++] & 0xFF;
                    int k = top - 1 - depth;
                    to = pile[k];
                    System.arraycopy(pile, k + 1, pile, k, depth);
                    top--;
                }
                b.putInt(to).putInt(labels[code]);
            }
            if (top == pile.length) {
                pile = java.util.Arrays.copyOf(pile, top * 2);
            }
            pile[top++] = n;
        }
        b.flip();
        crc.update(b.array(), 0, b.limit());
        write(out, b, at);
    }
}
