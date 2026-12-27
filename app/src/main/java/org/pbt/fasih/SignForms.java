package org.pbt.fasih;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Signs that Fasih has no name for, written as the sign with the same meaning that it does have one for in every
 * language: a check mark drawn in another way (✓), an empty box, the lowered digits of a formula (CO₂), ohms. Runs after
 * the person's own dictionary, so an entry of theirs for one of these signs comes first. A text without them is
 * returned as it is (the same object).
 */
final class SignForms {
    private SignForms() {
    }

    private static final String LOWERED = "\u2080\u2081\u2082\u2083\u2084\u2085\u2086\u2087\u2088\u2089";
    /** The lowered digits of a formula, after a Latin letter, a bracket or another of them: CO₂, C₆H₁₂O₆, Ca(OH)₂. */
    private static final Pattern FORMULA = Pattern.compile("(?<=[A-Za-z)\\]])[" + LOWERED + "]+");
    private static final Pattern OHMS = Pattern.compile("(?<=[\\d\u0660-\u0669])([ \u00A0]?)([kKM]?)[\u03A9\u2126](?![\\p{L}\\d])");

    /** The sign by itself among other words, not a letter of a Greek one. */
    private static final Pattern OHM_ALONE = Pattern.compile("(?<![\\p{L}\\d])[\u03A9\u2126](?![\\p{L}\\p{M}\\d])");
    private static final String OHM = "أُوم";

    static String plain(String text) {
        if (text == null || !hasAny(text)) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length() + 8);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            String same = sameSign(c);
            if (same == null) {
                out.append(c);
            } else {
                out.append(same);
            }
        }
        String t = out.toString();
        Matcher m = FORMULA.matcher(t);
        StringBuffer b = new StringBuffer(t.length());
        while (m.find()) {
            StringBuilder digits = new StringBuilder();
            for (int i = 0; i < m.group().length(); i++) {
                digits.append((char) ('0' + LOWERED.indexOf(m.group().charAt(i))));
            }
            m.appendReplacement(b, digits.toString());
        }
        t = m.appendTail(b).toString();
        return ohms(t);
    }

    private static boolean hasAny(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '\u2080' && c <= '\u2089' || c == '\u03A9' || c == '\u2126' || sameSign(c) != null) {
                return true;
            }
        }
        return false;
    }

    private static String sameSign(char c) {
        switch (c) {
            case '\u2713':                                  // ✓
                return "\u2714";
            case '\u2717':                                  // ✗ ✘ ☒
            case '\u2718':
            case '\u2612':
                return "\u274C";
            case '\u2715':                                  // ✕
                return "\u2716";
            case '\u2610':                                  // ☐ an empty box
                return "\u2B1C";
            case '\u2661':                                  // ♡ a white heart
                return "\uD83E\uDD0D";
            default:
                return null;
        }
    }

    /** "5 Ω", "4.7 kΩ": in Arabic words beside Arabic or alone, in English ones in a text of Latin letters. */
    private static String ohms(String t) {
        if (t.indexOf('\u03A9') < 0 && t.indexOf('\u2126') < 0) {
            return t;
        }
        Matcher m = OHMS.matcher(t);
        StringBuffer b = new StringBuffer(t.length() + 8);
        while (m.find()) {
            String rest = t.substring(0, m.start()) + t.substring(m.end());
            String scale = m.group(2);
            String word;
            if (BilingualSegmenter.hasArabic(rest) || !BilingualSegmenter.hasLatin(rest)) {
                word = (scale.isEmpty() ? "" : scale.equals("M") ? "مِيغَا " : "كِيلُو ") + OHM;
            } else {
                word = scale.isEmpty() ? "ohms" : scale.equals("M") ? "megohms" : "kilohms";
            }
            m.appendReplacement(b, Matcher.quoteReplacement(" " + word));
        }
        t = m.appendTail(b).toString();
        return BilingualSegmenter.hasArabic(t) ? OHM_ALONE.matcher(t).replaceAll(OHM) : t;
    }
}
