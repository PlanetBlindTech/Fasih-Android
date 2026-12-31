package org.pbt.fasih;

import android.media.AudioFormat;
import android.speech.tts.SynthesisCallback;
import android.speech.tts.SynthesisRequest;
import android.speech.tts.TextToSpeech;

/**
 * The last way to be heard: the words as the app sent them, the engine, and Android's callback, with nothing of Fasih in
 * between. It is taken only when everything else failed, so it uses none of it: no rule of the text, no setting, no filter,
 * no expression, nothing that could fail for the same reason.
 */
final class BareSpeech {
    /** What the engine gives, in samples a second. */
    private static final int RATE = 24000;

    private BareSpeech() {
    }

    /** Speaks the request; {@code startedAt} is the rate its sound was begun with, 0 when it was not. True when it was heard. */
    static boolean speak(TTSEngine engine, SynthesisRequest request, SynthesisCallback callback, int startedAt) {
        try {
            String text = request == null || engine == null ? null : request.getText();
            if (text == null) {
                return false;
            }
            StringBuilder plain = new StringBuilder(text.length());
            boolean marked = text.contains("<speak") || text.contains("</");
            boolean tag = false;
            boolean arabic = false;
            boolean words = false;
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (marked && c == '<') {
                    tag = true;
                    plain.append(' ');
                } else if (marked && c == '>' && tag) {
                    tag = false;
                } else if (!tag) {
                    // the private letters are Fasih's own marks, and no voice says them
                    plain.append(c >= '\uE000' && c <= '\uF8FF' || c < ' ' ? ' ' : c);
                    arabic |= c >= '\u0621' && c <= '\u064A';
                    words |= Character.isLetterOrDigit(c);
                }
            }
            if (!words) {
                return false;
            }
            Sink sink = new Sink(callback, startedAt);
            for (String voice : voices(engine, arabic, request.getVoiceName())) {
                SynthesisParameters params = new SynthesisParameters();
                params.setVoiceProfile(voice);
                params.setRate(within(request.getSpeechRate() / 100.0, 0.3, 5.0));
                params.setPitch(within(request.getPitch() / 100.0, 0.5, 2.0));
                params.setVolume(1.0);
                try {
                    engine.speak(plain.toString(), params, sink);
                } catch (Throwable t) {
                    android.util.Log.e("BareSpeech", "The voice " + voice + " did not speak", t);
                }
                if (sink.heard || sink.refused) {
                    break;
                }
            }
            return sink.heard;
        } catch (Throwable t) {
            android.util.Log.e("BareSpeech", "Not even the bare words", t);
            return false;
        }
    }

    private static double within(double value, double low, double high) {
        return value > 0 ? Math.max(low, Math.min(high, value)) : 1.0;
    }

    /** The voice asked for, if the engine has it and it is of this text's language; then every other one of that language. */
    private static java.util.List<String> voices(TTSEngine engine, boolean arabic, String asked) {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            for (VoiceInfo v : engine.getVoices()) {
                LanguageInfo language = v == null ? null : v.getLanguage();
                String name = v == null ? null : v.getName();
                String of = language == null || language.getName() == null ? "" : language.getName();
                if (name == null || !(arabic ? of.startsWith("Arabic") : of.startsWith("English"))) {
                    continue;
                }
                if (name.equalsIgnoreCase(asked)) {
                    out.add(0, name);
                } else if (out.size() < 4) {
                    out.add(name);
                }
            }
        } catch (Throwable t) {
            android.util.Log.w("BareSpeech", "The voices are not known", t);
        }
        if (out.isEmpty()) {
            out.add(arabic ? "Zayd" : "Bdl");
        }
        return out;
    }

    private static final class Sink implements TTSClient {
        private final SynthesisCallback callback;
        private int rate;
        boolean heard;
        boolean refused;

        Sink(SynthesisCallback callback, int startedAt) {
            this.callback = callback;
            rate = startedAt;
        }

        @Override
        public boolean setSampleRate(int sampleRate) {
            return true;
        }

        @Override
        public boolean playSpeech(short[] samples) {
            if (samples == null || samples.length == 0) {
                return true;
            }
            if (rate == 0) {
                rate = RATE;
                if (callback.start(RATE, AudioFormat.ENCODING_PCM_16BIT, 1) != TextToSpeech.SUCCESS) {
                    refused = true;                 // stopped, or its file cannot be written
                    return false;
                }
            }
            int times = Math.max(1, rate / RATE);    // begun at 48000: every sample twice
            byte[] bytes = new byte[samples.length * 2 * times];
            int at = 0;
            for (short s : samples) {
                for (int k = 0; k < times; k++) {
                    bytes[at++] = (byte) s;
                    bytes[at++] = (byte) (s >> 8);
                }
            }
            int most = Math.max(2, callback.getMaxBufferSize() & ~1);
            for (int from = 0; from < bytes.length; from += most) {
                if (callback.audioAvailable(bytes, from, Math.min(most, bytes.length - from)) != TextToSpeech.SUCCESS) {
                    refused = true;
                    return false;
                }
                heard = true;
            }
            return true;
        }
    }
}
