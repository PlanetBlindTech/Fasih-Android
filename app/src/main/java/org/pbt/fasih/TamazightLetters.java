package org.pbt.fasih;

import android.content.Context;

import java.text.Normalizer;

/**
 * The letters ɛ and ɣ of Tamazight in Latin letters, once a voice of it is installed. Unicode keeps them away from the other
 * Latin letters, so a word with one of them would fall apart on its way to the voice, and many write them with the Greek ε and
 * γ. All become ƹ and ƣ, which stand among the Latin letters and which the voice's language package reads as ɛ and ɣ.
 */
final class TamazightLetters {
    private static final String TYPED = "ɛԑεƐԐΣɣγƔΓ";
    private static final String READ = "ƹƹƹƸƸƸƣƣƢƢ";
    /** Those of the Greek alphabet: they count only in a word with Latin letters. */
    private static final String GREEK = "εΣγΓ";

    private static final char DOT_BELOW = '\u0323';
    private static final char CARON = '\u030C';

    private static volatile int seen = -1;
    private static volatile boolean installed;

    private TamazightLetters() {
    }

    private static boolean isInstalled(Context context) {
        int now = FasihCache.generation();
        if (now != seen) {
            boolean found = false;
            for (VoiceCatalog.InstalledVoice voice : VoiceCatalog.getInstalledSecondaryVoices(context)) {
                found |= "|kab|ber|tzm|zgh|".contains("|" + SymbolNames.code(voice.langDirName) + "|");
            }
            installed = found;
            seen = now;
        }
        return installed;
    }

    /** {@code text} with these letters as the voice takes them; as it is without such a voice. */
    static String prepare(Context context, String text) {
        try {
            return context == null || text == null || !has(text) || !isInstalled(context) ? text : replace(compose(text));
        } catch (RuntimeException e) {
            return text;
        }
    }

    private static boolean has(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c > '\u017F' && c < '\u0530' && (TYPED.indexOf(c) >= 0 || c == DOT_BELOW || c == CARON)) {
                return true;
            }
        }
        return false;
    }

    /** ḍ typed as d and a dot of its own becomes the one letter that the voice knows. Only that: the rest stays as written. */
    private static String compose(String text) {
        StringBuilder out = null;
        int from = 0;
        for (int i = 1; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == DOT_BELOW || c == CARON) {
                String one = Normalizer.normalize(text.substring(i - 1, i + 1), Normalizer.Form.NFC);
                if (one.length() == 1 && i - 1 >= from) {
                    out = (out == null ? new StringBuilder(text.length()) : out).append(text, from, i - 1).append(one);
                    from = i + 1;
                }
            }
        }
        return out == null ? text : out.append(text, from, text.length()).toString();
    }

    static String replace(String text) {
        StringBuilder out = new StringBuilder(text);
        for (int i = 0; i < text.length(); i++) {
            int k = TYPED.indexOf(text.charAt(i));
            if (k >= 0 && (GREEK.indexOf(text.charAt(i)) < 0 || isInLatinWord(text, i))) {
                out.setCharAt(i, READ.charAt(k));
            }
        }
        return out.toString();
    }

    /** A letter of the Latin blocks: Character.UnicodeScript needs Android 7. */
    private static boolean isLatin(char c) {
        return c < '\u0250' || c >= '\u1E00' && c < '\u1F00';
    }

    /** No Greek letter but these in the word at {@code at}, and a Latin one. */
    private static boolean isInLatinWord(String text, int at) {
        boolean latin = false;
        for (int step = -1; step <= 1; step += 2) {
            for (int i = at + step; i >= 0 && i < text.length() && Character.isLetter(text.charAt(i)); i += step) {
                char c = text.charAt(i);
                if (c >= '\u0370' && c < '\u0400' && GREEK.indexOf(c) < 0) {
                    return false;
                }
                latin |= isLatin(c);
            }
        }
        return latin;
    }
}
