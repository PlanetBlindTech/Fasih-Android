package org.pbt.fasih;

/**
 * Fasih Neural (native/neural): one neural voice with its vocoder, ready to speak. {@link #speak} is called from one
 * thread at a time; {@link #cancel} from any thread.
 */
final class NeuralEngine {
    /** The sound of a sentence, piece by piece, at the rate asked for; false: stop. Called on the speaking thread. */
    interface Sink {
        boolean sound(short[] samples);
    }

    static final int OK = 0;
    static final int STOPPED = 1;

    static final int HOLD_UNTIL_SAFE = 1;
    static final int HOLD_WHOLE = 2;

    private static Boolean supported;
    private long handle;
    private boolean speaking;

    /** True when this phone can run the library (a processor the app has it for). */
    static synchronized boolean isSupported() {
        if (supported == null) {
            boolean ok = false;
            try {
                System.loadLibrary("fasih_neural");
                ok = true;
            } catch (Throwable t) {
                android.util.Log.w("NeuralEngine", "The neural library does not load", t);
            }
            supported = ok;
        }
        return supported;
    }

    /** Throws an exception with the reason when the files cannot be used; a Phonon voice has no vocoder (null). */
    NeuralEngine(String voicePath, String vocoderPath) throws java.io.IOException {
        String[] error = new String[1];
        handle = create(voicePath, vocoderPath, error);
        if (handle == 0) {
            throw new java.io.IOException(error[0] != null && !error[0].isEmpty() ? error[0] : "the neural voice could not be made ready");
        }
    }

    /**
     * Speaks {@code text}: {@link #OK}, {@link #STOPPED}, or a negative number. speed 1 is the speed of Fasih's other
     * voices and pitch 1 the voice's own; maxPace is how much faster the model itself may speak before its sound is
     * sped up instead; denoise goes from 0 to 100 (usual: 10).
     */
    int speak(String text, int speaker, float speed, float pitch, float maxPace, float denoise, int rate, int hold, Sink sink) {
        long h;
        synchronized (this) {
            if (handle == 0 || speaking) {
                return -1;
            }
            speaking = true;
            h = handle;
        }
        try {
            return speak(h, text, speaker, speed, pitch, maxPace, denoise, rate, hold, sink);
        } finally {
            synchronized (this) {
                speaking = false;
                notifyAll();
            }
        }
    }

    /** Phonon voices: takes the speaker in ahead of time, so that the first text does not wait for it. */
    void ready(int speaker) {
        long h;
        synchronized (this) {
            if (handle == 0 || speaking) {
                return;
            }
            speaking = true;
            h = handle;
        }
        try {
            ready(h, speaker);
        } finally {
            synchronized (this) {
                speaking = false;
                notifyAll();
            }
        }
    }

    /** Khaled Neural: {@code letter} is held longer, and at least {@code frames} of the model; null: none. */
    synchronized void holdLetter(String letter, float times, float frames) {
        if (handle != 0 && !speaking && !java.util.Objects.equals(letter, held)) {
            holdLetter(handle, letter, times, frames);
            held = letter;
        }
    }

    private String held;
    private String guestKey;
    private int guestSpeaker;

    /**
     * Phonon voices: gives the engine a voice from outside its file and returns its speaker number. {@code key} names it and
     * its level: the same one is not taken in twice. Throws an exception with the reason when it is refused.
     */
    int guest(String key, float[] frames, float gain) throws java.io.IOException {
        long h;
        synchronized (this) {
            if (handle == 0 || speaking) {
                throw new java.io.IOException("the voice's engine is busy");
            }
            speaking = true;
            h = handle;
        }
        try {
            guestKey = null;
            int speaker = guest(h, frames, gain);
            if (speaker < 0) {
                throw new java.io.IOException(lastError(h));
            }
            guestKey = key;
            guestSpeaker = speaker;
            return speaker;
        } finally {
            synchronized (this) {
                speaking = false;
                notifyAll();
            }
        }
    }

    /** The speaker number of the guest {@code key} when it is the one the engine has, else -1. */
    int guestOf(String key) {
        return key.equals(guestKey) ? guestSpeaker : -1;
    }

    /** Tiny Voca voices: the sounds of a text in a language whose reader is in the voice's file (see TinyText.Reader); "" if none. */
    synchronized String sounds(String language, String text, boolean names) {
        byte[] said = handle == 0 ? null : sounds(handle, language, text, names);
        return said == null ? "" : new String(said, java.nio.charset.StandardCharsets.UTF_8);
    }

    /** Tiny Voca voices with a reader of letters (Hebrew): the scores of each letter (see TinyHebrew.Letters), or null. */
    synchronized float[] letters(int[] ids) {
        return handle == 0 ? null : letters(handle, ids);
    }

    synchronized void cancel() {
        if (handle != 0) {
            cancel(handle);
        }
    }

    synchronized String lastError() {
        return handle != 0 ? lastError(handle) : "";
    }

    /** Frees the memory, once the sentence being spoken has stopped. */
    synchronized void close() {
        boolean interrupted = false;
        while (speaking) {
            cancel(handle);
            try {
                wait(50);
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (handle != 0) {
            destroy(handle);
            handle = 0;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static native long create(String voicePath, String vocoderPath, String[] error);

    private static native void destroy(long handle);

    private static native void cancel(long handle);

    private static native int ready(long handle, int speaker);

    private static native int holdLetter(long handle, String letter, float times, float frames);

    private static native int guest(long handle, float[] frames, float gain);

    private static native String lastError(long handle);

    private static native byte[] sounds(long handle, String language, String text, boolean names);

    private static native float[] letters(long handle, int[] ids);

    private static native int speak(long handle, String text, int speaker, float speed, float pitch, float maxPace,
                                    float denoise, int rate, int hold, Sink sink);
}
