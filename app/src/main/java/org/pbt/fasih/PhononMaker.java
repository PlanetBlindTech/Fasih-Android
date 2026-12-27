package org.pbt.fasih;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

/**
 * Writes the voice file of a Phonon language or of a Tiny Voca model on the phone, from the model as its makers publish it and a small file of ours
 * that says what goes where (made by native/neural/tools/phonon_recipe.py, which describes it; it may come compressed by gzip). The numbers are only moved,
 * and some rows multiplied by their scale, so the result is always the same file, byte for byte: its checksum is known.
 */
final class PhononMaker {
    /** 2 adds numbers of 8 bits. */
    private static final int VERSION = 2;
    private static final int LARGEST_TENSOR = 64 << 20;

    private PhononMaker() {
    }

    /** False when it was cancelled; an exception when the two files do not fit each other. */
    static boolean make(File recipe, File model, File out, AtomicBoolean cancelled) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(opened(recipe), 1 << 16));
             RandomAccessFile source = new RandomAccessFile(model, "r");
             FileOutputStream to = new FileOutputStream(out)) {
            int version = int32(in) == 0x52504E46 ? int32(in) : 0;               // "FNPR"
            if (version < 1 || version > VERSION) {
                throw new IOException("not a recipe this version knows");
            }
            if (int64(in) != source.length()) {
                throw new IOException("made for another model");
            }
            final long size = int64(in);
            int steps = int32(in);
            FileChannel channel = to.getChannel();
            byte[] block = new byte[1 << 16];
            for (int i = 0; i < steps; i++) {
                if (cancelled != null && cancelled.get()) {
                    return false;
                }
                int kind = in.readUnsignedByte();
                if (kind == 1) {
                    write(channel, panels(in, source));
                } else if (kind == 0) {
                    for (long left = int64(in); left > 0; ) {
                        int n = in.read(block, 0, (int) Math.min(block.length, left));
                        if (n < 0) {
                            throw new EOFException();
                        }
                        write(channel, ByteBuffer.wrap(block, 0, n));
                        left -= n;
                    }
                } else {
                    throw new IOException("unknown step " + kind);
                }
            }
            if (channel.position() != size) {
                throw new IOException("the voice file has " + channel.position() + " bytes, not " + size);
            }
            to.getFD().sync();
        }
        return true;
    }

    private static InputStream opened(File recipe) throws IOException {
        PushbackInputStream in = new PushbackInputStream(new FileInputStream(recipe), 2);
        int a = in.read();
        int b = in.read();
        if (b >= 0) {
            in.unread(b);
        }
        if (a >= 0) {
            in.unread(a);
        }
        return a == 0x1F && b == 0x8B ? new GZIPInputStream(in, 1 << 16) : in;
    }

    /** One tensor of the model in the order the library reads it: panels of rows, column after column. */
    private static ByteBuffer panels(DataInputStream in, RandomAccessFile source) throws IOException {
        int from = in.readUnsignedByte();                                        // 0: 32 bits, 1: 16 bits, 2: the upper 16 of 32, 3 and 4: 8 bits with and without a sign
        boolean half = in.readUnsignedByte() == 1;
        int panel = int32(in);
        int r1 = int32(in);
        int r2 = int32(in);
        int c1 = int32(in);
        int c2 = int32(in);
        long base = int64(in);
        long stepR1 = int64(in);
        long stepR2 = int64(in);
        long stepC1 = int64(in);
        long stepC2 = int64(in);
        long start = int64(in);
        int count = int32(in);
        float[] scales = new float[int32(in)];
        for (int i = 0; i < scales.length; i++) {
            scales[i] = Float.intBitsToFloat(int32(in));
        }
        int zero = from >= 3 ? int32(in) : 0;
        int width = from == 0 ? 4 : from >= 3 ? 1 : 2;
        long rows = (long) r1 * r2;
        long columns = (long) c1 * c2;
        long written = panel <= 0 ? -1 : (rows + panel - 1) / panel * panel * columns * (half ? 2 : 4);
        if (written <= 0 || written > LARGEST_TENSOR || count <= 0 || (long) count * width > LARGEST_TENSOR) {
            throw new IOException("a tensor out of measure");
        }
        byte[] raw = new byte[count * width];
        source.seek(start);
        source.readFully(raw);
        ByteBuffer numbers = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer out = ByteBuffer.allocate((int) written).order(ByteOrder.LITTLE_ENDIAN);
        boolean asIs = scales.length == 0 && (half ? from == 1 : from == 0);     // the bits themselves, not their value
        for (int top = 0; top < rows; top += panel) {
            for (int c = 0; c < columns; c++) {
                long column = base + (c / c2) * stepC1 + (c % c2) * stepC2;
                for (int r = top; r < top + panel; r++) {
                    if (r >= rows) {
                        if (half) {
                            out.putShort((short) 0);
                        } else {
                            out.putInt(0);
                        }
                        continue;
                    }
                    int at = (int) (column + (r / r2) * stepR1 + (r % r2) * stepR2) * width;
                    if (asIs) {
                        if (half) {
                            out.putShort(numbers.getShort(at));
                        } else {
                            out.putInt(numbers.getInt(at));
                        }
                        continue;
                    }
                    float v = from >= 3 ? (from == 3 ? numbers.get(at) : numbers.get(at) & 255) - zero
                            : from == 0 ? numbers.getFloat(at) : from == 1 ? fromHalf(numbers.getShort(at))
                            : Float.intBitsToFloat(numbers.getShort(at) << 16);
                    if (scales.length > 0) {
                        v *= scales[r];
                    }
                    if (half) {
                        out.putShort(toHalf(v));
                    } else {
                        out.putFloat(v);
                    }
                }
            }
        }
        out.flip();
        return out;
    }

    private static void write(FileChannel channel, ByteBuffer b) throws IOException {
        while (b.hasRemaining()) {
            channel.write(b);
        }
    }

    private static int int32(DataInputStream in) throws IOException {
        return Integer.reverseBytes(in.readInt());
    }

    private static long int64(DataInputStream in) throws IOException {
        return Long.reverseBytes(in.readLong());
    }

    static float fromHalf(short h) {
        int sign = (h & 0x8000) << 16;
        int exponent = h >> 10 & 31;
        int fraction = h & 0x3FF;
        if (exponent == 0) {
            float v = fraction * (1f / (1 << 24));
            return sign != 0 ? -v : v;
        }
        return Float.intBitsToFloat(sign | (exponent == 31 ? 255 : exponent + 112) << 23 | fraction << 13);
    }

    /** To the nearest number of 16 bits, and to the even one of two as near. */
    static short toHalf(float v) {
        int bits = Float.floatToRawIntBits(v);
        int sign = bits >>> 16 & 0x8000;
        int magnitude = bits & 0x7FFFFFFF;
        if (magnitude >= 0x47800000) {                                           // 65536 and more, or not a number
            return (short) (sign | (magnitude > 0x7F800000 ? 0x7E00 : 0x7C00));
        }
        if (magnitude < 0x38800000) {                                            // under the smallest normal one
            return (short) (sign | (int) Math.rint((double) Math.abs(v) * (1 << 24)));
        }
        int rounded = magnitude - 0x38000000;
        int rest = rounded & 0x1FFF;
        rounded >>= 13;
        if (rest > 0x1000 || rest == 0x1000 && (rounded & 1) == 1) {
            rounded++;
        }
        return (short) (sign | rounded);
    }
}
