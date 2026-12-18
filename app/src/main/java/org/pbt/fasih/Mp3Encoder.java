package org.pbt.fasih;

/**
 * MP3 for Convert text to audio: LAME's encoder (libmp3lame, LGPL) in libfasih_mp3.so, built from native/mp3.
 * Constant bit rate, mono; the frames are written by {@link AudioFileWriter}.
 */
final class Mp3Encoder {
    private static final boolean LOADED;

    static {
        boolean ok;
        try {
            System.loadLibrary("fasih_mp3");
            ok = true;
        } catch (Throwable t) {
            ok = false;
        }
        LOADED = ok;
    }

    private Mp3Encoder() {
    }

    static boolean available() {
        return LOADED;
    }

    static native long nativeOpen(int rate, int kbps);

    static native int nativeEncode(long handle, short[] pcm, int count, byte[] out);

    static native int nativeFlush(long handle, byte[] out);

    static native void nativeClose(long handle);
}
