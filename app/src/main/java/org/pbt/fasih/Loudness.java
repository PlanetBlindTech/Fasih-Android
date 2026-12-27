package org.pbt.fasih;

/** How loud a sound is to the ear, in LUFS (ITU-R BS.1770-4, one channel): the measure Fasih's voices are levelled by. */
final class Loudness {
    private Loudness() {
    }

    /** Not-a-number for silence, or for less than 0.4 seconds. */
    static double of(short[] pcm, int count, int rate) {
        double[] x = new double[count];
        for (int i = 0; i < count; i++) {
            x[i] = pcm[i] / 32768.0;
        }
        filter(x, shelf(rate));
        filter(x, highPass(rate));
        int block = (int) (0.4 * rate);
        int step = (int) (0.1 * rate);
        int blocks = count < block ? 0 : (count - block) / step + 1;
        double[] power = new double[blocks];
        for (int b = 0; b < blocks; b++) {
            double sum = 0;
            for (int i = b * step; i < b * step + block; i++) {
                sum += x[i] * x[i];
            }
            power[b] = sum / block;
        }
        double first = above(power, Math.pow(10, (-70 + 0.691) / 10));
        return Double.isNaN(first) ? Double.NaN : level(above(power, Math.max(first * 0.1, Math.pow(10, (-70 + 0.691) / 10))));
    }

    private static double level(double power) {
        return -0.691 + 10 * Math.log10(power);
    }

    /** The mean of the blocks louder than {@code gate}. */
    private static double above(double[] power, double gate) {
        double sum = 0;
        int n = 0;
        for (double p : power) {
            if (p > gate) {
                sum += p;
                n++;
            }
        }
        return n == 0 ? Double.NaN : sum / n;
    }

    /** {b0, b1, b2, a1, a2}: the head's lift of the high sounds. */
    private static double[] shelf(int rate) {
        double a = Math.pow(10, 4.0 / 40);
        double w = 2 * Math.PI * 1500 / rate;
        double alpha = Math.sin(w) / (2 / Math.sqrt(2));
        double cos = Math.cos(w);
        double root = 2 * Math.sqrt(a) * alpha;
        double a0 = (a + 1) - (a - 1) * cos + root;
        return new double[]{a * ((a + 1) + (a - 1) * cos + root) / a0, -2 * a * ((a - 1) + (a + 1) * cos) / a0,
                a * ((a + 1) + (a - 1) * cos - root) / a0, 2 * ((a - 1) - (a + 1) * cos) / a0, ((a + 1) - (a - 1) * cos - root) / a0};
    }

    private static double[] highPass(int rate) {
        double w = 2 * Math.PI * 38 / rate;
        double alpha = Math.sin(w) / (2 * 0.5);
        double cos = Math.cos(w);
        double a0 = 1 + alpha;
        return new double[]{(1 + cos) / 2 / a0, -(1 + cos) / a0, (1 + cos) / 2 / a0, -2 * cos / a0, (1 - alpha) / a0};
    }

    private static void filter(double[] x, double[] c) {
        double x1 = 0;
        double x2 = 0;
        double y1 = 0;
        double y2 = 0;
        for (int i = 0; i < x.length; i++) {
            double in = x[i];
            double y = c[0] * in + c[1] * x1 + c[2] * x2 - c[3] * y1 - c[4] * y2;
            x2 = x1;
            x1 = in;
            y2 = y1;
            y1 = y;
            x[i] = y;
        }
    }
}
