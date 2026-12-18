package org.pbt.fasih;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * Reads a zip archive by its central directory, so the list of files is known at once and any one file can be
 * read without going through the ones before it. Needs a seekable file (a local document); ZIP64 is supported.
 * Stored and deflated entries only; encrypted entries are refused.
 */
final class ZipIndex implements Closeable {
    static final class Entry {
        final int index;
        final String name;
        final int method;
        final long compressedSize;
        final long size;
        final long localHeaderOffset;
        final boolean encrypted;

        Entry(int index, String name, int method, long compressedSize, long size, long localHeaderOffset, boolean encrypted) {
            this.index = index;
            this.name = name;
            this.method = method;
            this.compressedSize = compressedSize;
            this.size = size;
            this.localHeaderOffset = localHeaderOffset;
            this.encrypted = encrypted;
        }

        boolean isDirectory() {
            return name.endsWith("/");
        }
    }

    private static final int EOCD_SIG = 0x06054b50;
    private static final int ZIP64_LOCATOR_SIG = 0x07064b50;
    private static final int ZIP64_EOCD_SIG = 0x06064b50;
    private static final int CEN_SIG = 0x02014b50;
    private static final int LOC_SIG = 0x04034b50;
    private static final int MAX_ENTRIES = 200000;

    private final FileChannel channel;
    private final Closeable owner;
    final List<Entry> entries = new ArrayList<>();

    private ZipIndex(FileChannel channel, Closeable owner) {
        this.channel = channel;
        this.owner = owner;
    }

    /**
     * The index of the archive in {@code channel} ({@code owner} is closed with it), or an exception when it is not a
     * zip archive that can be read this way (the caller then reads it as a stream).
     */
    static ZipIndex open(FileChannel channel, Closeable owner) throws IOException {
        ZipIndex zip = new ZipIndex(channel, owner);
        try {
            zip.readCentralDirectory();
            return zip;
        } catch (IOException | RuntimeException e) {
            zip.close();
            throw e instanceof IOException ? (IOException) e : new IOException(e);
        }
    }

    private void readFully(ByteBuffer buf, long position) throws IOException {
        while (buf.hasRemaining()) {
            int n = channel.read(buf, position);
            if (n < 0) {
                throw new IOException("unexpected end of archive");
            }
            position += n;
        }
        buf.flip();
    }

    private ByteBuffer read(long position, int length) throws IOException {
        ByteBuffer buf = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
        readFully(buf, position);
        return buf;
    }

    private void readCentralDirectory() throws IOException {
        long size = channel.size();
        if (size < 22) {
            throw new IOException("too small");
        }
        // The end record is at the end, before a comment of at most 64 KB.
        int tail = (int) Math.min(size, 65535 + 22);
        ByteBuffer end = read(size - tail, tail);
        int eocd = -1;
        for (int i = tail - 22; i >= 0; i--) {
            if (end.getInt(i) == EOCD_SIG) {
                eocd = i;
                break;
            }
        }
        if (eocd < 0) {
            throw new IOException("no end record");
        }
        long eocdPos = size - tail + eocd;
        long count = end.getShort(eocd + 10) & 0xFFFF;
        long cdSize = end.getInt(eocd + 12) & 0xFFFFFFFFL;
        long cdOffset = end.getInt(eocd + 16) & 0xFFFFFFFFL;
        if ((count == 0xFFFF || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) && eocdPos >= 20) {
            ByteBuffer locator = read(eocdPos - 20, 20);
            if (locator.getInt(0) == ZIP64_LOCATOR_SIG) {
                long z64 = locator.getLong(8);
                ByteBuffer rec = read(z64, 56);
                if (rec.getInt(0) != ZIP64_EOCD_SIG) {
                    throw new IOException("bad zip64 record");
                }
                count = rec.getLong(32);
                cdSize = rec.getLong(40);
                cdOffset = rec.getLong(48);
            }
        }
        if (count > MAX_ENTRIES || cdOffset < 0 || cdSize < 0 || cdOffset + cdSize > size || cdSize > 64L * 1024 * 1024) {
            throw new IOException("bad central directory");
        }
        ByteBuffer cd = read(cdOffset, (int) cdSize);
        int p = 0;
        for (int i = 0; i < count; i++) {
            if (p + 46 > cdSize || cd.getInt(p) != CEN_SIG) {
                throw new IOException("bad entry " + i);
            }
            int flags = cd.getShort(p + 8) & 0xFFFF;
            int method = cd.getShort(p + 10) & 0xFFFF;
            long csize = cd.getInt(p + 20) & 0xFFFFFFFFL;
            long usize = cd.getInt(p + 24) & 0xFFFFFFFFL;
            int nameLen = cd.getShort(p + 28) & 0xFFFF;
            int extraLen = cd.getShort(p + 30) & 0xFFFF;
            int commentLen = cd.getShort(p + 32) & 0xFFFF;
            long offset = cd.getInt(p + 42) & 0xFFFFFFFFL;
            if (p + 46 + nameLen + extraLen + commentLen > cdSize) {
                throw new IOException("bad entry " + i);
            }
            byte[] nameBytes = new byte[nameLen];
            for (int k = 0; k < nameLen; k++) {
                nameBytes[k] = cd.get(p + 46 + k);
            }
            String name = new String(nameBytes, StandardCharsets.UTF_8);
            // ZIP64 sizes and offset, in this order, for the fields that are full.
            int e = p + 46 + nameLen;
            int extraEnd = e + extraLen;
            while (e + 4 <= extraEnd) {
                int id = cd.getShort(e) & 0xFFFF;
                int len = cd.getShort(e + 2) & 0xFFFF;
                if (id == 0x0001) {
                    int q = e + 4;
                    if (usize == 0xFFFFFFFFL && q + 8 <= e + 4 + len) {
                        usize = cd.getLong(q);
                        q += 8;
                    }
                    if (csize == 0xFFFFFFFFL && q + 8 <= e + 4 + len) {
                        csize = cd.getLong(q);
                        q += 8;
                    }
                    if (offset == 0xFFFFFFFFL && q + 8 <= e + 4 + len) {
                        offset = cd.getLong(q);
                    }
                }
                e += 4 + len;
            }
            if (offset < 0 || csize < 0 || usize < 0 || offset + csize > size) {
                throw new IOException("bad entry " + i);
            }
            entries.add(new Entry(i, name, method, csize, usize, offset, (flags & 1) != 0));
            p += 46 + nameLen + extraLen + commentLen;
        }
    }

    /** The contents of {@code entry}, uncompressed. */
    InputStream open(Entry entry) throws IOException {
        if (entry.encrypted) {
            throw new IOException("encrypted entry");
        }
        if (entry.method != 0 && entry.method != 8) {
            throw new IOException("unsupported method " + entry.method);
        }
        ByteBuffer local = read(entry.localHeaderOffset, 30);
        if (local.getInt(0) != LOC_SIG) {
            throw new IOException("bad local header");
        }
        long start = entry.localHeaderOffset + 30 + (local.getShort(26) & 0xFFFF) + (local.getShort(28) & 0xFFFF);
        // Raw deflate needs one byte past the data to finish (as java.util.zip.ZipFile gives it).
        InputStream raw = new ChannelInputStream(channel, start, entry.compressedSize, entry.method == 8);
        if (entry.method == 0) {
            return raw;
        }
        final Inflater inflater = new Inflater(true);
        return new InflaterInputStream(raw, inflater, 1 << 16) {
            private boolean closed;

            @Override
            public void close() throws IOException {
                if (!closed) {
                    closed = true;
                    inflater.end();
                    super.close();
                }
            }
        };
    }

    @Override
    public void close() {
        try {
            channel.close();
        } catch (Throwable ignored) {
        }
        if (owner != null) {
            try {
                owner.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /** A window of the channel, read with positional reads (several can be open at once). */
    private static final class ChannelInputStream extends InputStream {
        private final FileChannel channel;
        private long position;
        private long remaining;
        private final byte[] one = new byte[1];
        private boolean dummy;

        ChannelInputStream(FileChannel channel, long start, long length, boolean dummy) {
            this.channel = channel;
            this.position = start;
            this.remaining = length;
            this.dummy = dummy;
        }

        @Override
        public int read() throws IOException {
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0) {
                if (dummy && len > 0) {
                    dummy = false;
                    b[off] = 0;
                    return 1;
                }
                return -1;
            }
            int want = (int) Math.min(len, remaining);
            int n = channel.read(ByteBuffer.wrap(b, off, want), position);
            if (n < 0) {
                throw new IOException("unexpected end of archive");
            }
            position += n;
            remaining -= n;
            return n;
        }

        @Override
        public int available() {
            return (int) Math.min(Integer.MAX_VALUE, remaining);
        }
    }
}
