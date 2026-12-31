package org.pbt.fasih;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds phone numbers and rewrites them so the number readers speak them as phone numbers:
 * digit by digit (default), in pairs, following the groups the writer used, or (option off) as
 * ordinary numbers. Without this, +962791234567 was read as "nine hundred sixty-two billion..."
 * and 079-123-4567 as "079 minus 123 minus 4567".
 */
public final class PhoneNumberHelper {

    public static final String PREF_STYLE = "phone_number_reading";
    public static final String STYLE_DIGITS = "digits";
    public static final String STYLE_PAIRS = "pairs";
    public static final String STYLE_GROUPS = "groups";
    public static final String STYLE_PLAIN = "plain";
    /** In the order of the settings list. */
    public static final String[] STYLES = {STYLE_DIGITS, STYLE_PAIRS, STYLE_GROUPS, STYLE_PLAIN};

    private static final String D = "[0-9٠-٩۰-۹]";

    /** A digit run that may contain spaces, dashes, dots and parentheses between digits. */
    // A dot followed by a space ends a sentence, not a group of digits: "+963 11 656 3106. 1 SIM".
    private static final Pattern CANDIDATE = Pattern.compile(
            "(?<![\\p{L}\\p{N}.,/:])(\\+|00)?\\(?" + D + "(?:[" + "0-9٠-٩۰-۹" + " \\-()]|\\.(?!\\s))" + "{5,}" + D + "(?![\\p{L}\\p{N}%]|[.,]" + D + ")");

    private static final Pattern DATE = Pattern.compile("^" + D + "{1,4}[-/.]" + D + "{1,2}[-/.]" + D + "{1,4}$");

    /** "791-234-567", "555-123-4567": three groups that no date and no range has. */
    private static final Pattern DASHED = Pattern.compile("^" + D + "{2,3}-" + D + "{3}-" + D + "{3,4}$");

    /** "(1902-1982": the years of a life in brackets, no area code. */
    private static final Pattern YEARS = Pattern.compile("^\\(\\s*(?:[1١۱]" + D + "|[2٢۲][0٠۰])" + D + "{2}\\s*-\\s*(?:[1١۱]" + D + "|[2٢۲][0٠۰])" + D + "{2}$");

    /** One digit in brackets before a range of years: no area code. */
    private static final Pattern NUMBERED_ITEM = Pattern.compile("\\(\\s*" + D + "\\s*\\)\\s*(?:"
            + "(?:[1١۱]" + D + "|[2٢۲][0٠۰])" + D + "{2}\\s*-\\s*(?:[1١۱]" + D + "|[2٢۲][0٠۰])" + D + "{2})");

    /** Country calling codes, longest first, used to split an international number written without spaces. */
    private static final String[] COUNTRY_CODES = {
            "212", "213", "216", "218", "222", "249", "252", "253", "961", "962", "963", "964", "965", "966",
            "967", "968", "970", "971", "972", "973", "974", "90", "20", "44", "33", "49", "39", "34", "91",
            "92", "86", "81", "82", "7", "1"
    };

    private PhoneNumberHelper() {
    }

    /** Wraps a phone number in the text between the speech-preprocessing steps, see {@link #restore}. */
    static final char MARK_START = '\uE020';
    static final char MARK_END = '\uE021';
    private static final char MARK_ARABIC_SEPARATOR = '\uE01E';
    private static final char MARK_LATIN_SEPARATOR = '\uE01F';

    /**
     * Invisible characters next to a digit or "+": zero-width spaces and joiners, word joiners,
     * BOMs and direction marks or isolates. Phone apps put them in copied numbers
     * ("\u200B+\u200B9\u200B6\u200B3...") and they hide the number from {@link #CANDIDATE}.
     */
    private static final Pattern INVISIBLE_IN_NUMBER = Pattern.compile(
            "[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\u2066-\\u2069\\uFEFF]+(?=[\\s+(]*[0-9\\u0660-\\u0669\\u06F0-\\u06F9+])"
                    + "|(?<=[0-9\\u0660-\\u0669\\u06F0-\\u06F9+)])[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\u2066-\\u2069\\uFEFF]+");

    public static String apply(Context context, String text) {
        if (text == null) {
            return null;
        }
        text = SafeStep.apply("ranges with a tatweel", text, PhoneNumberHelper::tatweelRanges);
        text = SafeStep.apply("ordinary numbers", text, OrdinaryNumbers::apply);
        if (text.length() < 7) {
            return text;
        }
        try {
            return applyChecked(text);
        } catch (StackOverflowError e) {
            // A very long run of digits (a code or a hash, thousands of digits) is too deep for the number pattern:
            // it is no phone number, so the text goes on unchanged and the later steps read the digits one by one.
            return text;
        }
    }

    /** «1998 ـ 2000», «1977ـ1983»: a tatweel written for the dash of a range (with the same spaces on both sides, or between two years). */
    private static final Pattern TATWEEL_RANGE = Pattern.compile("(?<![\\p{L}ـ.,:/٫٬+-]|" + D + "|" + D + "\\s|ـ\\s)(" + D + "{1,6})(\\s?)ـ{1,3}(\\s?)(" + D + "{1,6})(?!" + D
            + "|[ـ.,:/٫٬-]" + D + "|\\s?ـ|\\s" + D + ")");

    /**
     * The tatweel is dropped as an ornament of letters, which left the two numbers together, and two years were then
     * read digit by digit as a telephone number. It becomes a dash when the numbers go up, or are two years.
     */
    private static String tatweelRanges(String text) {
        if (text.indexOf('ـ') < 0) {
            return text;
        }
        Matcher m = TATWEEL_RANGE.matcher(text);
        StringBuffer out = null;
        while (m.find()) {
            int from = Integer.parseInt(AddonNumbers.toAsciiDigits(m.group(1)));
            int to = Integer.parseInt(AddonNumbers.toAsciiDigits(m.group(4)));
            boolean years = m.group(1).length() == 4 && m.group(4).length() == 4;
            if (isZeroLed(m.group(1)) || isZeroLed(m.group(4)) || !years && (from >= to || !m.group(2).equals(m.group(3)))) {
                continue;
            }
            out = out != null ? out : new StringBuffer(text.length());
            m.appendReplacement(out, Matcher.quoteReplacement(m.group(1) + " \u2013 " + m.group(4)));
        }
        return out == null ? text : m.appendTail(out).toString();
    }

    private static String applyChecked(String text) {
        text = INVISIBLE_IN_NUMBER.matcher(text).replaceAll("");
        String style = PronunciationRules.choice(PREF_STYLE);
        boolean plain = STYLE_PLAIN.equals(style);
        boolean arabicText = BilingualSegmenter.hasArabic(text);
        Matcher m = CANDIDATE.matcher(text);
        StringBuffer out = null;
        while (m.find()) {
            String match = m.group();
            if (YEARS.matcher(match).matches()) {
                continue;                               // «(1902-1982)»
            }
            String spoken = rewrite(match, plain ? STYLE_GROUPS : style, arabicText);
            if (spoken == null) {
                spoken = STYLE_PAIRS.equals(style) && DASHED.matcher(match.trim()).matches()
                        ? rewrite(match, style, arabicText, true) : twoNumbers(match, style, arabicText);
            }
            if (spoken == null) {
                continue;
            }
            // Marked so that symbol reading leaves the number (and its "+", brackets, commas) alone.
            // As ordinary numbers a dash between the groups is a short pause, not a minus or a range.
            spoken = MARK_START + (plain ? match.replace('-', arabicText ? MARK_ARABIC_SEPARATOR : MARK_LATIN_SEPARATOR) : spoken.replace("، ", String.valueOf(MARK_ARABIC_SEPARATOR))
                    .replace(", ", String.valueOf(MARK_LATIN_SEPARATOR))) + MARK_END;
            if (out == null) {
                out = new StringBuffer(text.length() + 32);
            }
            m.appendReplacement(out, Matcher.quoteReplacement(spoken));
        }
        if (out == null) {
            return text;
        }
        m.appendTail(out);
        return out.toString();
    }

    /** Removes the marks {@link #apply} put around phone numbers; call once the other steps ran. */
    public static String restore(String text) {
        if (text == null || text.indexOf(MARK_START) < 0) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == MARK_START || c == MARK_END) {
                continue;
            }
            if (c == MARK_ARABIC_SEPARATOR) {
                out.append("، ");
            } else if (c == MARK_LATIN_SEPARATOR) {
                out.append(", ");
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** The spoken form of {@code raw}, or null when it does not look like a phone number. */
    static String rewrite(String raw, String style, boolean arabicText) {
        return rewrite(raw, style, arabicText, false);
    }

    /** {@code known}: that it is a phone number is known, whatever it begins with. */
    private static String rewrite(String raw, String style, boolean arabicText, boolean known) {
        String trimmed = raw.trim();
        boolean international = trimmed.startsWith("+") || trimmed.startsWith("00");
        String digitsOnly = RegexCache.of("[^0-9٠-٩۰-۹]").matcher(trimmed).replaceAll("");
        int count = digitsOnly.length();
        if (count < 7 || count > 15 || DATE.matcher(trimmed).matches()) {
            return null;
        }
        boolean hasSeparators = RegexCache.of(".*[ \\-.()].*").matcher(trimmed).matches();
        boolean startsWithZero = digitsOnly.charAt(0) == '0' || digitsOnly.charAt(0) == '٠' || digitsOnly.charAt(0) == '۰';
        boolean bracketedArea = trimmed.startsWith("(") && !isBracketedRange(trimmed);
        if (!international && NUMBERED_ITEM.matcher(trimmed).matches()) {
            return null;                          // "(3) 2020-2021": an item's number, then years
        }
        if (!known && !international && !startsWithZero && !bracketedArea) {
            return null;                          // 5123456 alone is an ordinary number
        }
        if (trimmed.indexOf('.') >= 0 && !hasSeveral(trimmed, '.')) {
            return null;                          // a decimal number, not a phone number
        }

        List<String> groups = writtenGroups(trimmed);
        String prefix = "";
        if (trimmed.startsWith("+")) {
            prefix = "+";
        }
        if (trimmed.startsWith("00")) {
            // 00 is read as digits like the rest of the country code.
            groups.set(0, groups.get(0));
        }
        String separator = arabicText ? "، " : ", ";
        StringBuilder spoken = new StringBuilder(prefix);

        if (STYLE_GROUPS.equals(style) && groups.size() > 1) {
            for (int i = 0; i < groups.size(); i++) {
                if (i > 0) {
                    spoken.append(separator);
                }
                String g = groups.get(i);
                spoken.append(isZeroLed(g) || (i == 0 && international) ? spaced(g) : g);
            }
            return spoken.toString();
        }

        // Digit by digit or in pairs: the country code (if any) first, then the national number.
        String national = digitsOnly;
        if (international) {
            String afterPlus = digitsOnly.startsWith("00") && trimmed.startsWith("00") ? digitsOnly.substring(2) : digitsOnly;
            String code = groups.size() > 1 && trimmed.startsWith("+") ? RegexCache.of("\\D").matcher(groups.get(0)).replaceAll("") : countryCode(afterPlus);
            if (trimmed.startsWith("00")) {
                spoken.append(spaced("00")).append(' ');
            }
            spoken.append(spaced(code)).append(separator);
            national = afterPlus.substring(Math.min(code.length(), afterPlus.length()));
        }
        if (STYLE_PAIRS.equals(style)) {
            spoken.append(pairs(national, separator));
        } else {
            spoken.append(spaced(national));
        }
        return spoken.toString();
    }

    /** «(10000-20000)»: a range in brackets, not a number whose area code is in them. */
    private static final Pattern BRACKETED_RANGE = Pattern.compile("^\\(\\s*([1-9]" + D + "{4,5})\\s?-\\s?([1-9]" + D + "{4,5})\\s*\\)?$");

    private static boolean isBracketedRange(String number) {
        Matcher m = BRACKETED_RANGE.matcher(number);
        return m.matches() && m.group(1).length() <= m.group(2).length()
                && Integer.parseInt(m.group(1)) < Integer.parseInt(m.group(2));
    }

    /** Two phone numbers with a dash between them ("0791234567-0781234567"), which was read as "to"; else null. */
    private static String twoNumbers(String raw, String style, boolean arabicText) {
        int dash = raw.indexOf('-');
        if (dash < 0 || raw.indexOf('-', dash + 1) >= 0) {
            return null;
        }
        String first = rewrite(raw.substring(0, dash), style, arabicText);
        String second = first == null ? null : rewrite(raw.substring(dash + 1), style, arabicText);
        return second == null ? null : first + (arabicText ? "، " : ", ") + second;
    }

    /**
     * A number that the later rules take for a phone number, a code or an account («الجوال 551234567», 966501234567,
     * «رمز التحقق 4829»), in the groups that the chosen way of reading makes of it: digits with spaces between them are
     * read one by one, the others as a number. Null when it is to be read digit by digit all along.
     * {@code phone}: it is a phone number, so a country code at its beginning stands apart.
     */
    static String[] groupsOf(String raw, boolean phone) {
        String style = PronunciationRules.choice(PREF_STYLE);
        String number = raw.trim();
        String digits = RegexCache.of("\\D").matcher(number).replaceAll("");
        if (digits.isEmpty() || STYLE_DIGITS.equals(style)) {
            return null;
        }
        if (STYLE_PLAIN.equals(style)) {
            return plainGroups(number);
        }
        boolean asWritten = STYLE_GROUPS.equals(style);
        if (asWritten && writtenGroups(number).size() < 2) {
            return null;
        }
        if (phone) {
            boolean marked = number.startsWith("+") || digits.startsWith("0");
            if (!marked && digits.length() >= 11 && isCountryCode(countryCode(digits))) {
                number = "+" + number;            // written without its + or 00
            }
            String spoken = rewrite(number, style, true, true);
            if (spoken != null) {
                return (spoken.startsWith("+") ? spoken.substring(1) : spoken).split("، ");
            }
        }
        if (!asWritten) {
            return pairs(digits, "، ").split("، ");
        }
        List<String> groups = writtenGroups(number);
        for (int i = 0; i < groups.size(); i++) {
            groups.set(i, isZeroLed(groups.get(i)) ? spaced(groups.get(i)) : groups.get(i));
        }
        return groups.toArray(new String[0]);
    }

    /**
     * The groups of a code that is not to be read digit by digit, when the later rules would take it for a telephone
     * number; null when they read it as it was sent by themselves.
     */
    static String[] longAsSent(String raw) {
        List<String> groups = writtenGroups(raw.trim());
        for (String group : groups) {
            if (group.length() == 1) {
                return null;                          // sent digit by digit
            }
        }
        return groups.size() < 3 && RegexCache.of("\\D").matcher(raw).replaceAll("").length() < 8 ? null : plainGroups(raw.trim());
    }

    /** As ordinary numbers: each written group, its leading zeros said first. Null for more digits than a number is read with. */
    private static String[] plainGroups(String number) {
        List<String> out = new ArrayList<>();
        for (String group : writtenGroups(number)) {
            int zeros = 0;
            while (zeros < group.length() && isZeroLed(group.substring(zeros))) {
                zeros++;
            }
            if (group.length() - zeros > 12) {
                return null;
            }
            if (zeros > 0) {
                out.add(spaced(group.substring(0, zeros)));
            }
            if (zeros < group.length()) {
                out.add(group.substring(zeros));
            }
        }
        return out.toArray(new String[0]);
    }

    private static boolean isCountryCode(String code) {
        return code.length() > 1 && java.util.Arrays.asList(COUNTRY_CODES).contains(code);
    }

    private static boolean hasSeveral(String s, char c) {
        int first = s.indexOf(c);
        return first >= 0 && s.indexOf(c, first + 1) > first;
    }

    private static List<String> writtenGroups(String raw) {
        List<String> groups = new ArrayList<>();
        for (String part : RegexCache.of("[ \\-.()+]+").split(raw)) {
            if (!part.isEmpty()) {
                groups.add(part);
            }
        }
        if (groups.isEmpty()) {
            groups.add(raw);
        }
        return groups;
    }

    private static boolean isZeroLed(String group) {
        char c = group.charAt(0);
        return c == '0' || c == '٠' || c == '۰';
    }

    private static String countryCode(String digits) {
        for (String code : COUNTRY_CODES) {
            if (digits.startsWith(code)) {
                return code;
            }
        }
        return digits.substring(0, Math.min(3, digits.length()));
    }

    /** "079" → "0 7 9": every digit read on its own. */
    private static String spaced(String digits) {
        StringBuilder sb = new StringBuilder(digits.length() * 2);
        for (int i = 0; i < digits.length(); i++) {
            if (!Character.isDigit(digits.charAt(i))) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(digits.charAt(i));
        }
        return sb.toString();
    }

    /** "0791234567" → "0 7, 91, 23, 45, 67": leading zeros and the next digit alone, then pairs. */
    private static String pairs(String digits, String separator) {
        int i = 0;
        StringBuilder sb = new StringBuilder();
        while (i < digits.length() && isZeroLed(digits.substring(i))) {
            i++;
        }
        if (i > 0 && i < digits.length()) {
            i++;                                   // the digit after the zeros joins them: "0 7"
            sb.append(spaced(digits.substring(0, i)));
        }
        while (i < digits.length()) {
            int end = Math.min(digits.length(), i + 2);
            if (sb.length() > 0) {
                sb.append(separator);
            }
            String pair = digits.substring(i, end);
            sb.append(isZeroLed(pair) ? spaced(pair) : pair);
            i = end;
        }
        return sb.toString();
    }
}
