package org.pbt.fasih;

/** Small Arabic spelling fixes and names for invisible formatting characters. */
public final class FasihTextExt {

    private static final String INVISIBLE_SYMBOL = "رَمْزٌ خَفِيٌّ";

    private FasihTextExt() {
    }

    /** Spoken name of a single invisible character, or null. */
    public static String getInvisibleCharName(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.length() != 1) {
            return null;
        }
        char c = trimmed.charAt(0);
        switch (c) {
            case '­': // soft hyphen
                return "شَرْطَةٌ مَخْفِيَّةٌ";
            case '؜': // Arabic letter mark
                return "عَلَامَةٌ عَرَبِيَّةٌ";
            case '​': // zero width space
                return "مَسَافَةٌ صِفْرِيَّةٌ";
            case '‌': // zero width non-joiner
                return "مَانِعُ الوَصْلِ";
            case '‍': // zero width joiner
                return "وَاصِلٌ";
            case '‎': // left-to-right mark
                return "عَلَامَةُ اليَسَارِ";
            case '‏': // right-to-left mark
                return "عَلَامَةُ اليَمِينِ";
            case '\uFEFF': // byte order mark
                return INVISIBLE_SYMBOL;
            default:
                // Bidi embeddings/overrides and the invisible operators.
                if ((c >= '‪' && c <= '‮') || (c >= '⁠' && c <= '⁩')) {
                    return INVISIBLE_SYMBOL;
                }
                return null;
        }
    }
}
