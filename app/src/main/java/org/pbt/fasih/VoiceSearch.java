package org.pbt.fasih;

import android.content.Context;

import java.text.Normalizer;
import java.util.Locale;

/** The search box of a language's voices: every word typed must be in the voice's name, in Arabic or in Latin letters, or its quality. */
final class VoiceSearch {
    private VoiceSearch() {
    }

    /** Without case, vowel signs and accents, and with the letters people write for one another as one. */
    static String fold(String text) {
        if (text == null) {
            return "";
        }
        String s = Normalizer.normalize(ArabicTextNormalizer.foldDigits(text), Normalizer.Form.NFKD).toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int type = Character.getType(c);
            if (type == Character.NON_SPACING_MARK || type == Character.FORMAT || c == 'ـ') {
                continue;
            }
            b.append(c == 'ى' ? 'ي' : c == 'ة' ? 'ه' : c == 'ٱ' ? 'ا' : c);
        }
        return b.toString();
    }

    /** Whether {@code text} has what was typed ({@code q}, in lower case), as it is or folded: the search of the dictionaries. */
    static boolean has(String text, String q, String folded) {
        return text.toLowerCase(Locale.ROOT).contains(q) || !folded.isEmpty() && fold(text).contains(folded);
    }

    static boolean matches(String query, String... texts) {
        StringBuilder all = new StringBuilder();
        for (String t : texts) {
            all.append(fold(t)).append('\n');
        }
        for (String word : fold(query).trim().split("\\s+")) {
            if (all.indexOf(word) < 0) {
                return false;
            }
        }
        return true;
    }

    static boolean matches(Context context, String query, VoiceCatalogData.VoiceSpec v) {
        return query.isEmpty() || matches(query, v.nameAr, v.nameEn, v.id,
                VoicePackHelper.qualityLabel(context, VoiceListHelper.resolveVoiceQuality(context, v)));
    }

    /** By its own name or by one of its voices'. */
    static boolean matches(Context context, String query, VoicePackage p) {
        if (query.isEmpty() || matches(query, p.fullName(context), p.fileName())) {
            return true;
        }
        for (VoicePackage.Member m : p.members(context)) {
            NeuralVoices.Spec s = NeuralVoices.find(m.id);
            if (matches(query, m.name, m.label, m.id, s != null ? s.nameAr + " " + s.nameEn : "")) {
                return true;
            }
        }
        return false;
    }
}
