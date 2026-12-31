package org.pbt.fasih;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/**
 * The learned weights of the automatic pauses (arabic/ar_pauses.bin). Each feature is kept as a 48-bit number made
 * from its text and its weight in thousandths, in two arrays: about a tenth of the memory of a map of texts, read at
 * once. File: bias (double), count (int), the sorted numbers as differences (7 bits a byte, low first), then the
 * high bytes of the weights and their low bytes.
 */
final class PauseModel {
    final double bias;
    private final long[] keys;
    private final short[] weights;

    private PauseModel(double bias, long[] keys, short[] weights) {
        this.bias = bias;
        this.keys = keys;
        this.weights = weights;
    }

    static PauseModel read(InputStream stream) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(stream, 65536))) {
            double bias = in.readDouble();
            int count = in.readInt();
            if (count < 1 || count > 1_000_000) {
                throw new IOException("not a pause model");
            }
            long[] keys = new long[count];
            long last = 0;
            for (int i = 0; i < count; i++) {
                long step = 0;
                int shift = 0;
                int b;
                do {
                    b = in.readUnsignedByte();
                    step |= (long) (b & 0x7F) << shift;
                    shift += 7;
                } while ((b & 0x80) != 0);
                last += step;
                keys[i] = last;
            }
            byte[] high = new byte[count];
            byte[] low = new byte[count];
            in.readFully(high);
            in.readFully(low);
            short[] weights = new short[count];
            for (int i = 0; i < count; i++) {
                weights[i] = (short) (high[i] << 8 | low[i] & 0xFF);
            }
            return new PauseModel(bias, keys, weights);
        }
    }

    /** The weight of a feature; 0 for one the model does not know. */
    double weight(String feature) {
        int i = Arrays.binarySearch(keys, number(feature));
        return i >= 0 ? weights[i] / 1000.0 : 0.0;
    }

    private static long number(String s) {
        long x = 0xcbf29ce484222325L;
        for (int i = 0; i < s.length(); i++) {
            x ^= s.charAt(i);
            x *= 0x100000001b3L;
            x ^= x >>> 29;
        }
        return x >>> 16;
    }
}
