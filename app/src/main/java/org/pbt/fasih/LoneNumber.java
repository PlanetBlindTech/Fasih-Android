package org.pbt.fasih;

import android.content.Context;
import android.preference.PreferenceManager;

import java.util.Locale;

/**
 * A number, a time or a length that a screen reader sends with no word beside it: the "0:24" of a voice message, a
 * battery's "85%". Nothing in it says which language it is of. The language of the request does not say it either: it
 * is that of the voice the reader uses, so on an English phone read with an Arabic voice "0:24" was «أربع وعشرون ثانية».
 * On a phone in another language than Arabic it is therefore read as in a request of that language. Written with the
 * Arabic digits (٢٤) it stays Arabic, and an app that is no screen reader has its request read in the language it asked for.
 */
final class LoneNumber {
    private LoneNumber() {
    }

    /** True when {@code text} is such a number and is to be read in the phone's language. */
    static boolean isOfPhone(Context context, String text, int callerUid) {
        try {
            return isAlone(text) && !"ar".equals(Locale.getDefault().getLanguage())
                    && VoiceSelectorHelper.isFromScreenReader(context, callerUid)
                    // a voice chosen for the numbers reads them in its own language
                    && VoiceCustomizationHelper.CONTEXT_AUTO.equalsIgnoreCase(PreferenceManager.getDefaultSharedPreferences(context)
                            .getString(VoiceCustomizationHelper.PREF_NUMBERS_VOICE, VoiceCustomizationHelper.CONTEXT_AUTO));
        } catch (Throwable t) {
            return false;
        }
    }

    /** True for a text with a digit (1, not ١) and without a letter of any alphabet. */
    static boolean isAlone(String text) {
        boolean digit = false;
        for (int i = 0; text != null && i < text.length(); ) {
            int c = text.codePointAt(i);
            if (Character.isLetter(c)) {
                return false;
            }
            if (Character.isDigit(c) && (c < '0' || c > '9')) {
                return false;
            }
            digit |= Character.isDigit(c);
            i += Character.charCount(c);
        }
        return digit;
    }
}
