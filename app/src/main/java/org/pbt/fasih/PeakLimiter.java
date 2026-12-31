package org.pbt.fasih;

/**
 * Look-ahead peak limiter for 16-bit mono speech: a gain stage followed by a limiter that sees
 * each peak {@link #LOOKAHEAD_MS} ms before it plays and lowers the level smoothly, so no sample
 * ever exceeds -1 dBFS and nothing is clipped. The audio is delayed by the look-ahead; call
 * {@link #flush()} at the end of a segment to get the held samples.
 */
public final class PeakLimiter {
    private static final double CEILING = 0.891 * 32767.0;   // -1 dBFS
    private static final double LOOKAHEAD_MS = 5.0;
    private static final double RELEASE_MS = 80.0;

    private final int lookahead;
    private final double releaseCoeff;
    private final double[] delay;
    private final double[] needed;     // gain each delayed sample needs
    private int pos;
    private int filled;
    /** How many of {@link #needed} are below 1: with none, as in nearly all speech, there is nothing to look for. */
    private int low;
    private double envelope = 1.0;
    private double gain = 1.0;
    /** The gain asked for; {@link #gain} moves to it over about 20 ms instead of jumping. */
    private double targetGain = 1.0;
    private boolean gainSet;
    private final double gainCoeff;

    public PeakLimiter(int sampleRate) {
        int rate = sampleRate > 0 ? sampleRate : 24000;
        lookahead = Math.max(1, (int) Math.round(rate * LOOKAHEAD_MS / 1000.0));
        releaseCoeff = Math.exp(-1.0 / (rate * RELEASE_MS / 1000.0));
        gainCoeff = 1.0 - Math.exp(-1.0 / (rate * 0.020));
        delay = new double[lookahead];
        needed = new double[lookahead];
        java.util.Arrays.fill(needed, 1.0);         // a segment shorter than the look-ahead needs nothing: it was muted
    }

    /** Linear gain applied before limiting (normalization, boost and volume together). */
    public void setGain(double gain) {
        targetGain = gain > 0.0 ? gain : 0.0;
        if (!gainSet) {
            this.gain = targetGain;
            gainSet = true;
        }
    }

    public short[] process(short[] samples) {
        if (samples == null || samples.length == 0) {
            return samples;
        }
        short[] out = new short[samples.length];
        int outCount = 0;
        for (short s : samples) {
            if (gain != targetGain) {
                gain += (targetGain - gain) * gainCoeff;
                if (Math.abs(gain - targetGain) < 1e-4 * targetGain) {
                    gain = targetGain;
                }
            }
            double x = s * gain;
            double require = Math.abs(x) > CEILING ? CEILING / Math.abs(x) : 1.0;
            if (filled < lookahead) {
                delay[pos] = x;
                needed[pos] = require;
                if (require < 1.0) {
                    low++;
                }
                pos = (pos + 1) % lookahead;
                filled++;
                continue;
            }
            double y = delay[pos];
            double yNeeds = needed[pos];
            delay[pos] = x;
            needed[pos] = require;
            if (yNeeds < 1.0) {
                low--;
            }
            if (require < 1.0) {
                low++;
            }
            pos = pos + 1 == lookahead ? 0 : pos + 1;
            out[outCount++] = toShort(y * nextGain(yNeeds));
        }
        if (outCount == out.length) {
            return out;
        }
        short[] trimmed = new short[outCount];
        System.arraycopy(out, 0, trimmed, 0, outCount);
        return trimmed;
    }

    /** The smallest gain any sample in the window needs; reached instantly, released slowly. */
    private double nextGain(double outgoing) {
        double min = outgoing;
        if (low > 0) {
            for (double n : needed) {
                if (n < min) {
                    min = n;
                }
            }
        }
        envelope = min < envelope ? min : min + releaseCoeff * (envelope - min);
        return envelope;
    }

    /** Returns the samples still held by the look-ahead and empties it. */
    public short[] flush() {
        short[] out = new short[filled];
        int start = (pos - filled + lookahead) % lookahead;
        for (int i = 0; i < filled; i++) {
            int idx = (start + i) % lookahead;
            double own = needed[idx];
            needed[idx] = 1.0;
            if (own < 1.0) {
                low--;
            }
            out[i] = toShort(delay[idx] * nextGain(own));
        }
        filled = 0;
        pos = 0;
        return out;
    }

    private static short toShort(double v) {
        long r = Math.round(v);
        if (r > Short.MAX_VALUE) {
            return Short.MAX_VALUE;
        }
        if (r < Short.MIN_VALUE) {
            return Short.MIN_VALUE;
        }
        return (short) r;
    }
}
