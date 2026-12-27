package org.pbt.fasih;

/**
 * Arabic readings of numbers that need more than the engine's own number rules: thousands
 * separators (1,250,000), decimals, percentages and per-mille signs, and amounts of money.
 */
public final class ArabicNumberHelper {

    /** No digit, and no digit followed by a separator, right before the number. */
    public static final String BOUNDARY_LEFT = "(?<!\\d)(?<!\\d[.,\\u060c\\u066b\\u066c])";
    /** No digit, and no separator followed by a digit, right after the number. */
    public static final String BOUNDARY_RIGHT = "(?!\\d)(?![.,\\u060c\\u066b\\u066c]\\d)";

    /** A number with thousands separators (1,250 or 1,250,000), optionally with a decimal part. */
    private static final String THOUSANDS_CORE =
            "(?:\\d{1,3}(?:[,\\u066c]\\d{3}){2,}|[1-9]\\d{0,2}[,\\u066c]\\d{3})(?:\\.\\d+)?";

    /** Group 1: a number with thousands separators, or a plain or decimal number. */
    public static final String CURRENCY_NUMBER_CORE =
            "(" + THOUSANDS_CORE + "|\\d+(?:[.,\\u060c\\u066b]\\d+)?)";

    private ArabicNumberHelper() {
    }

    private static char toWesternDigit(char c) {
        if (c >= '٠' && c <= '٩') {
            return (char) (c - '٠' + '0');
        }
        if (c >= '۰' && c <= '۹') {
            return (char) (c - '۰' + '0');
        }
        return c;
    }

    private static boolean isThousandsSeparator(char c) {
        return c == ',' || c == '٬';
    }

    /**
     * The end of the number starting at {@code start}: its digits, and its thousands groups when
     * they are written correctly (two or more groups, or one group after a non-zero lead).
     */
    public static int scanDigitOrThousandsEnd(String text, int start) {
        int length = text.length();
        int end = start;
        while (end < length && BilingualSegmenter.isDigit(text.charAt(end))) {
            end++;
        }
        int leadDigits = end - start;
        if (leadDigits < 1 || leadDigits > 3 || end >= length || !isThousandsSeparator(text.charAt(end))) {
            return end;
        }
        int groups = 0;
        int groupEnd = end;
        // A group is a separator and exactly three digits.
        while (groupEnd + 3 < length
                && isThousandsSeparator(text.charAt(groupEnd))
                && BilingualSegmenter.isDigit(text.charAt(groupEnd + 1))
                && BilingualSegmenter.isDigit(text.charAt(groupEnd + 2))
                && BilingualSegmenter.isDigit(text.charAt(groupEnd + 3))
                && !(groupEnd + 4 < length && BilingualSegmenter.isDigit(text.charAt(groupEnd + 4)))) {
            groups++;
            groupEnd += 4;
        }
        if (groups >= 2 || (groups == 1 && toWesternDigit(text.charAt(start)) != '0')) {
            return groupEnd;
        }
        return end;
    }
}
