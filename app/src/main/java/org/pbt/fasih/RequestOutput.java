package org.pbt.fasih;

import android.media.AudioFormat;
import android.speech.tts.SynthesisCallback;
import android.speech.tts.TextToSpeech;

/**
 * Where the sound of one request goes, begun and ended as Android asks for it.
 *
 * <p>Android stops a request in two steps: its callback first, then onStop(), which does not say whose stop it was.
 * The next request may begin between the two, and onStop() then seems to be meant for it. The answer of start() tells
 * them apart: Android refuses the start of a request that was stopped, and accepts that of any other.
 *
 * <p>A request is also never ended as done before it has begun: Android would write the header of a sound file with
 * no format ("Bad audio format 0"), and the app that asked would get no answer at all.
 */
final class RequestOutput {
    private final SynthesisCallback callback;
    private boolean asked;
    private boolean accepted;
    /** The filter whose rate the sound began with, when it began before its voice was known; else null. */
    AudioFilter filter;

    RequestOutput(SynthesisCallback callback) {
        this.callback = callback;
    }

    /**
     * Begins the sound, once. True when Android accepted it: a stop that came before was then meant for another
     * request, and the calling thread works on as one that nobody has stopped.
     */
    boolean open(int sampleRate) {
        if (!asked) {
            asked = true;
            // Read before the start: a stop of this request counted by now has already reached its callback.
            int generation = SpeechRequests.current();
            accepted = callback.start(sampleRate, AudioFormat.ENCODING_PCM_16BIT, 1) == TextToSpeech.SUCCESS;
            if (accepted) {
                SpeechRequests.bind(generation);
            }
        }
        return accepted;
    }

    /** True once {@link #open} was called, whatever Android answered. */
    boolean asked() {
        return asked;
    }

    /** True when Android refused the start: the request was stopped, or its file cannot be written. */
    boolean refused() {
        return asked && !accepted;
    }

    /** The end of a request that was read, or that Android refused. */
    void done() {
        if (asked) {
            callback.done();
        } else {
            fail(0);
        }
    }

    /** The end of a request that could not be read: the app that asked is told. {@code sampleRate}: 0 when not known. */
    void fail(int sampleRate) {
        if (!asked && sampleRate > 0 && SpeechRequests.isStale()) {
            open(sampleRate);                       // a stopped request is not a failed one: Android knows which it is
        }
        if (refused()) {
            callback.done();
            return;
        }
        callback.error();
        if (!callback.hasStarted()) {
            callback.done();                        // Android itself ends only a request that has begun
        }
    }
}
