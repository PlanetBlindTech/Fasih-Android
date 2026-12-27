package org.pbt.fasih;

import android.util.Log;

import java.nio.ByteBuffer;

/**
 * The parts of a packed file (see {@link PackedData}) unpacked by native code (native/unpack). Right after the app is
 * installed its Java code is not compiled yet and unpacks many times slower. Without the library, or for a file that
 * is not mapped in memory, PackedData does the same work.
 */
final class NativeUnpacker {
    private static final boolean AVAILABLE = load();

    private NativeUnpacker() {
    }

    private static boolean load() {
        try {
            System.loadLibrary("fasih_unpack");
            return true;
        } catch (Throwable t) {
            Log.w("ArabicTTS.Assets", "Cannot load libfasih_unpack", t);
            return false;
        }
    }

    static boolean canUnpack(ByteBuffer data) {
        return AVAILABLE && data.isDirect();
    }

    /** Unpacks part {@code part} of the packed file in {@code data} to the open file {@code fd}: 0 when it is right. */
    static native int unpack(ByteBuffer data, int size, int part, int fd);
}
