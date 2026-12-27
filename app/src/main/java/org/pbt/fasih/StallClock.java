package org.pbt.fasih;

/**
 * How long a download has gone without a byte, for deciding when to give up. Time that passed while the app was
 * frozen or the phone slept is not counted: between two looks at the clock at most {@code maxStep} is.
 */
final class StallClock {
    private final long maxStall;
    private final long maxStep;
    private long lastLook;
    private long lastByte;
    private long stalled;

    StallClock(long maxStall, long maxStep, long now) {
        this.maxStall = maxStall;
        this.maxStep = maxStep;
        this.lastLook = now;
        this.lastByte = now;
    }

    /** Bytes arrived at {@code now}. */
    void progress(long now) {
        lastByte = now;
        lastLook = now;
        stalled = 0;
    }

    /** Looks at the clock; {@code byteAt} is when the last byte came. True when it has been too long. */
    boolean tooLong(long now, long byteAt) {
        if (byteAt != lastByte) {
            lastByte = byteAt;
            stalled = 0;
        }
        stalled += Math.max(0L, Math.min(maxStep, now - lastLook));
        lastLook = now;
        return stalled >= maxStall;
    }

    boolean tooLong(long now) {
        return tooLong(now, lastByte);
    }
}
