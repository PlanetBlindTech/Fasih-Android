package org.pbt.fasih;

/**
 * Makes the ص and س of the voice Khaled fuller. Measured against Fasih's other male voices, their hiss lacks 7 to 11 dB
 * between 2.5 and 5.5 kHz and has too much above 8.5 kHz, so that some hear a ث. Only a loud, high hiss is touched, and it
 * stays as loud as it was: ث and ف are too weak for that and ش too low, and any other sound passes bit for bit.
 *
 * <p>The sound is looked at in windows of 256 samples, 64 apart; what comes out is {@link #DELAY} samples late, until
 * {@link #flush}. For 24 kHz.</p>
 */
final class HissFilter {
    private static final int N = 256;
    private static final int HOP = 64;
    /** Windows on each side that take part in the decision for one, so that it does not come and go suddenly. */
    private static final int AROUND = 2;
    static final int DELAY = N - HOP + AROUND * HOP;
    private static final double BIN = 24000.0 / N;
    private static final double[] HZ = {0, 2000, 3000, 4000, 5000, 6000, 7000, 8000, 9250, 10750, 12000};
    private static final double[] DB = {0, 0, 7, 10, 7, 2, 1, 0, -4, -10, -10};
    private static final double[] NEAR = {0.25, 0.75, 1.0, 0.75, 0.25};
    private static final int FROM = (int) Math.ceil(2000 / BIN);

    private static final double[] WINDOW = new double[N];
    private static final double[] COS = new double[N / 2];
    private static final double[] SIN = new double[N / 2];
    private static final double[] GAIN = new double[N / 2 + 1];

    static {
        for (int i = 0; i < N; i++) {
            WINDOW[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / N);
        }
        for (int i = 0; i < N / 2; i++) {
            COS[i] = Math.cos(2 * Math.PI * i / N);
            SIN[i] = Math.sin(2 * Math.PI * i / N);
        }
        for (int k = 0; k <= N / 2; k++) {
            double hz = k * BIN;
            int i = 1;
            while (i < HZ.length - 1 && hz > HZ[i]) {
                i++;
            }
            GAIN[k] = DB[i - 1] + (DB[i] - DB[i - 1]) * (hz - HZ[i - 1]) / (HZ[i] - HZ[i - 1]);
        }
    }

    /** The loudness of the voice's vowels (100 to 3000 Hz in one window), in dB of this filter's own scale. */
    private final double vowels;
    /** The sound not yet given back, with N - HOP samples of what came before it. */
    private double[] in = new double[N * 8];
    /** What is added to it, for the same places. */
    private double[] change = new double[N * 8];
    private int length;
    private final double[][] re = new double[2 * AROUND + 1][N];
    private final double[][] im = new double[2 * AROUND + 1][N];
    private final double[] hiss = new double[2 * AROUND + 1];
    /** Windows taken since the start. */
    private long windows;
    private long given;
    private long taken;

    HissFilter(double vowels) {
        this.vowels = vowels;
        reset();
    }

    private void reset() {
        java.util.Arrays.fill(in, 0);
        java.util.Arrays.fill(change, 0);
        java.util.Arrays.fill(hiss, 0);
        length = N - HOP;                                 // silence before the first sound
        windows = 0;
        given = 0;
        taken = 0;
    }

    /** The sound that is ready, which may be none. */
    short[] process(short[] samples) {
        if (samples == null || samples.length == 0) {
            return samples;
        }
        taken += samples.length;
        return run(samples, samples.length, false);
    }

    /** The rest of the sound; the filter then begins anew. */
    short[] flush() {
        if (taken == given) {
            reset();
            return new short[0];
        }
        short[] rest = run(null, DELAY + HOP, true);
        reset();
        return rest;
    }

    private short[] run(short[] samples, int count, boolean last) {
        if (length + count > in.length) {
            int size = Math.max(in.length * 2, length + count);
            in = java.util.Arrays.copyOf(in, size);
            change = java.util.Arrays.copyOf(change, size);
        }
        for (int i = 0; i < count; i++) {
            in[length + i] = samples == null ? 0 : samples[i];
            change[length + i] = 0;
        }
        length += count;
        int at = 0;                                        // where the next window begins in "in"
        int done = 0;                                      // samples given back now
        // in[0] is always (AROUND * HOP) before the next window once enough windows were taken
        int lead = (int) Math.min(windows, AROUND) * HOP;
        while (lead + at + N <= length) {
            take(lead + at);
            at += HOP;
            if (windows > AROUND) {
                apply(lead + at - HOP - AROUND * HOP);
                done += HOP;                               // nothing more will be added to these
            } else {
                lead += HOP;
                at -= HOP;
            }
        }
        // The first N - HOP samples are the silence put before the sound.
        short[] out = new short[done];
        int n = 0;
        for (int i = 0; i < done && given < taken; i++) {
            if (skipped < N - HOP) {
                skipped++;
                continue;
            }
            double v = in[i] + change[i];
            out[n++] = (short) Math.max(-32768, Math.min(32767, Math.rint(v)));
            given++;
        }
        System.arraycopy(in, done, in, 0, length - done);
        System.arraycopy(change, done, change, 0, length - done);
        length -= done;
        if (last) {
            skipped = 0;
        }
        return n == out.length ? out : java.util.Arrays.copyOf(out, n);
    }

    private int skipped;

    private void take(int at) {
        int slot = (int) (windows % hiss.length);
        double[] a = re[slot];
        double[] b = im[slot];
        for (int i = 0; i < N; i++) {
            a[i] = in[at + i] / 32768.0 * WINDOW[i];
            b[i] = 0;
        }
        fft(a, b);
        double high = 1e-9, low = 1e-9, middle = 1e-9;
        for (int k = 1; k <= N / 2; k++) {
            double p = a[k] * a[k] + b[k] * b[k];
            double hz = k * BIN;
            if (hz >= 4000 && hz < 11500) {
                high += p;
            } else if (hz >= 100 && hz < 1500) {
                low += p;
            }
            if (hz >= 1800 && hz < 3600) {
                middle += p;
            }
        }
        double h = db(high);
        hiss[slot] = between(h - db(low), 3, 9) * between(h - vowels, -20, -15) * between(h - db(middle), 7, 12);
        windows++;
    }

    /** Works on the window that began at {@code at}, AROUND windows before the last one taken. */
    private void apply(int at) {
        long middle = windows - 1 - AROUND;
        double w = 0, sum = 0;
        for (int i = -AROUND; i <= AROUND; i++) {
            if (middle + i >= 0) {
                w += hiss[(int) ((middle + i) % hiss.length)] * NEAR[i + AROUND];
            }
            sum += NEAR[i + AROUND];
        }
        w /= sum;
        if (w < 0.01) {
            return;
        }
        int slot = (int) (middle % hiss.length);
        double[] a = re[slot];
        double[] b = im[slot];
        double[] gain = new double[N / 2 + 1];
        double before = 1e-12, after = 1e-12;
        for (int k = 0; k <= N / 2; k++) {
            gain[k] = Math.pow(10, GAIN[k] * w / 20);
            if (k >= FROM) {
                double p = a[k] * a[k] + b[k] * b[k];
                before += p;
                after += p * gain[k] * gain[k];
            }
        }
        double level = 1 + w * 0.6 * (Math.sqrt(before / after) - 1);
        for (int k = 0; k <= N / 2; k++) {
            double g = gain[k] * (k >= FROM ? level : 1) - 1;
            a[k] *= g;
            b[k] *= -g;                                    // conjugate: the forward transform then goes back
            if (k > 0 && k < N / 2) {
                a[N - k] = a[k];
                b[N - k] = -b[k];
            }
        }
        fft(a, b);
        for (int i = 0; i < N; i++) {
            // windows of this shape, a quarter apart, squared, add up to 1.5
            change[at + i] += a[i] / N * WINDOW[i] / 1.5 * 32768.0;
        }
    }

    private static double db(double power) {
        return 10 * Math.log10(power);
    }

    private static double between(double v, double low, double high) {
        return Math.max(0, Math.min(1, (v - low) / (high - low)));
    }

    private static void fft(double[] a, double[] b) {
        for (int i = 1, j = 0; i < N; i++) {
            int bit = N >> 1;
            for (; (j & bit) != 0; bit >>= 1) {
                j ^= bit;
            }
            j ^= bit;
            if (i < j) {
                double t = a[i];
                a[i] = a[j];
                a[j] = t;
                t = b[i];
                b[i] = b[j];
                b[j] = t;
            }
        }
        for (int size = 2; size <= N; size <<= 1) {
            int half = size / 2;
            int step = N / size;
            for (int s = 0; s < N; s += size) {
                for (int k = 0; k < half; k++) {
                    double c = COS[k * step];
                    double d = -SIN[k * step];
                    int p = s + k;
                    int q = p + half;
                    double x = a[q] * c - b[q] * d;
                    double y = a[q] * d + b[q] * c;
                    a[q] = a[p] - x;
                    b[q] = b[p] - y;
                    a[p] += x;
                    b[p] += y;
                }
            }
        }
    }
}
