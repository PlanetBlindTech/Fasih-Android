package org.pbt.fasih;

import android.util.Log;

/**
 * The Rawi diacritizer's own native library (libfasih_rawi.so): the same model as before, run
 * without ONNX Runtime, giving for every character its diacritic class and how sure it is.
 * Not thread-safe: callers serialise {@link #run} on one instance.
 */
final class RawiNative {
    private static final String TAG = "RawiNative";
    private static final long RETRY_NS = 60_000_000_000L;
    private static Throwable libraryError;
    private static volatile boolean libraryLoaded;
    private static long nextAttemptNs;
    private static boolean attempted;

    private long handle;

    private RawiNative(long handle) {
        this.handle = handle;
    }

    /**
     * Loads the library on first use. A failure (such as a phone short of memory at that moment) is tried
     * again a minute later instead of lasting until the app restarts.
     */
    private static synchronized boolean loadLibrary() {
        if (libraryLoaded) {
            return true;
        }
        long now = System.nanoTime();
        if (attempted && now - nextAttemptNs < 0) {
            return false;
        }
        attempted = true;
        nextAttemptNs = now + RETRY_NS;
        try {
            System.loadLibrary("fasih_rawi");
            libraryLoaded = true;
            libraryError = null;
            return true;
        } catch (Throwable t) {
            libraryError = t;
            Log.e(TAG, "Cannot load libfasih_rawi", t);
            return false;
        }
    }

    /** Why the native library could not be loaded, or null. */
    static Throwable loadError() {
        return libraryError;
    }

    /** False when the native library cannot be loaded on this device. */
    static boolean isAvailable() {
        return libraryLoaded || loadLibrary();
    }

    /** Loads a .rawn weights file; null when the library or the file cannot be used. */
    static RawiNative open(String path, int threads) {
        if (!isAvailable() || path == null) {
            return null;
        }
        try {
            long h = nativeOpen(path, Math.max(1, threads));
            return h != 0 ? new RawiNative(h) : null;
        } catch (Throwable t) {
            Log.e(TAG, "Cannot open " + path, t);
            return null;
        }
    }

    synchronized int vocabSize() {
        return handle != 0 ? nativeVocabSize(handle) : 0;
    }

    /**
     * Diacritic classes of {@code n} symbol ids into {@code classes}, and when {@code confidence} is
     * not null how sure the model is of each one (0 to 1). False when the model could not run.
     */
    synchronized boolean run(long[] ids, int n, int[] classes, float[] confidence) {
        int rc = STOPPED;
        for (int attempt = 0; rc == STOPPED; attempt++) {
            if (handle == 0) {
                return false;
            }
            // Read before asking whether the text is still wanted: a stop that comes in between is noticed by one or the
            // other. One meant for another text (a sound file being made, a request that has just begun) is not for this one:
            // it is done again, the last time to the end.
            int stops = SpeechRequests.isBound() && attempt < 5 ? nativeStops() : -1;
            if (SpeechRequests.isStale()) {
                return false;
            }
            rc = nativeRun(handle, ids, n, classes, confidence, stops);
        }
        if (rc != 0) {
            Log.e(TAG, "Rawi failed (" + rc + ") on " + n + " characters");
        }
        return rc == 0;
    }

    synchronized void close() {
        if (handle != 0) {
            nativeClose(handle);
            handle = 0;
        }
    }

    /** Speech was stopped: what the model is working on for it is given up at once, so the next text does not wait for it. */
    static void stop() {
        if (libraryLoaded) {
            try {
                nativeStop();
            } catch (Throwable t) {
                Log.w(TAG, "Rawi could not be stopped", t);
            }
        }
    }

    /** What nativeRun returns when it was stopped. */
    private static final int STOPPED = 1;

    private static native long nativeOpen(String path, int threads);

    private static native int nativeStops();

    private static native void nativeStop();

    private static native int nativeVocabSize(long handle);

    private static native int nativeRun(long handle, long[] ids, int n, int[] classes, float[] confidence, int stops);

    private static native void nativeClose(long handle);
}
