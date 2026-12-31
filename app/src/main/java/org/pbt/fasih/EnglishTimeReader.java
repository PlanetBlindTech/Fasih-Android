package org.pbt.fasih;

import android.content.Context;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Clock times for the English secondary voice. The English voice reads "9:05" as "nine zero five"
 * and "22:30" as "twenty two thirty"; here they become "nine oh five" and "ten thirty p m", the
 * way a time is said in English ("10:00" → "ten o'clock").
 */
final class EnglishTimeReader {

    /** h:mm or h:mm:ss, not part of a longer number, optionally followed by am / pm. */
    private static final Pattern TIME = Pattern.compile(
            "(?<![\\d:.,])(\\d{1,2}):(\\d{2})(?::(\\d{2}))?(?![\\d:]|[.,]\\d)(\\s*(?:a\\.?m\\.?|p\\.?m\\.?)(?![A-Za-z]))?",
            Pattern.CASE_INSENSITIVE);

    private static final String[] ONES = {
            "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
            "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"
    };
    private static final String[] TENS = {"", "", "twenty", "thirty", "forty", "fifty"};

    private EnglishTimeReader() {
    }

    /** True when {@code voice} is an installed English voice. */
    static boolean isEnglishVoice(Context context, String voice) {
        if (context == null || voice == null || voice.isEmpty()) {
            return false;
        }
        try {
            for (VoiceCatalog.InstalledVoice installed : FasihCache.installedSecondary(context)) {
                if (voice.equalsIgnoreCase(installed.engineName) || voice.equalsIgnoreCase(installed.folderId)) {
                    return "English".equalsIgnoreCase(installed.langDirName) || "EnglishGB".equalsIgnoreCase(installed.langDirName);
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** {@code text} with every valid clock time written the way it is said in English. */
    static String apply(String text) {
        if (text == null || text.indexOf(':') < 0) {
            return text;
        }
        Matcher m = TIME.matcher(text);
        StringBuffer out = null;
        while (m.find()) {
            int hour = Integer.parseInt(m.group(1));
            int minute = Integer.parseInt(m.group(2));
            int second = m.group(3) != null ? Integer.parseInt(m.group(3)) : -1;
            if (hour > 23 || minute > 59 || second > 59) {
                continue;
            }
            if (out == null) {
                out = new StringBuffer(text.length() + 16);
            }
            if (isDuration(m, text)) {
                m.appendReplacement(out, Matcher.quoteReplacement(durationOf(minute, second)));
                continue;
            }
            String spoken = spoken(hour, minute, second, m.group(4));
            if (m.group(4) != null && m.group(4).endsWith(".") && endsSentence(text, m.end())) {
                spoken += ".";                                   // "at 10 a.m. Then" keeps its full stop
            }
            m.appendReplacement(out, Matcher.quoteReplacement(spoken));
        }
        if (out == null) {
            return text;
        }
        m.appendTail(out);
        return out.toString();
    }

    /**
     * A length of time rather than a time of day: no hours ("0:04", "0:12:05", as a voice message or a timer
     * shows it) and no a.m. / p.m. The same rule as the Arabic numbers (a zero hour is a duration);
     * "00:04" stays a time of day (a 24-hour clock just after midnight).
     */
    private static boolean isDuration(Matcher m, String text) {
        if (!"0".equals(m.group(1)) || m.group(4) != null) {
            return false;
        }
        // not the last digit of a spaced-out number before it ("1 0:30" from a phone number and "10:30")
        int i = m.start() - 1;
        while (i >= 0 && text.charAt(i) == ' ') {
            i--;
        }
        return i < 0 || i == m.start() - 1 || !Character.isDigit(text.charAt(i));
    }

    /**
     * The words of a duration from the second and third numbers: "0:04" is 0 minutes and 4 seconds
     * ({@code third} -1), "0:12:05" is 0 hours, 12 minutes and 5 seconds.
     */
    private static String durationOf(int second, int third) {
        return third < 0 ? duration(0, second) : duration(second, third);
    }

    /** "four seconds", "twelve minutes and five seconds", "one minute". */
    private static String duration(int minute, int second) {
        if (minute == 0 && second <= 0) {
            return "zero seconds";
        }
        StringBuilder words = new StringBuilder();
        if (minute > 0) {
            words.append(number(minute)).append(minute == 1 ? " minute" : " minutes");
        }
        if (second > 0) {
            if (words.length() > 0) {
                words.append(" and ");
            }
            words.append(number(second)).append(second == 1 ? " second" : " seconds");
        }
        return words.toString();
    }

    /** The text ends at {@code index}, or a new sentence starts there ("p.m. Then"). */
    static boolean endsSentence(String text, int index) {
        int i = index;
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) {
            i++;
        }
        return i == text.length() || i > index && Character.isUpperCase(text.charAt(i));
    }

    private static String spoken(int hour, int minute, int second, String suffix) {
        String period = null;
        if (suffix != null && !suffix.trim().isEmpty()) {
            period = suffix.toLowerCase(Locale.ROOT).contains("p") ? "p m" : "a m";
        } else if (hour == 0) {
            period = "a m";
        } else if (hour > 12) {
            period = "p m";
        } else if (PhoneClock.is24()) {
            period = hour == 12 ? "p m" : "a m";             // a time alone on a phone with the 24-hour clock
        }
        int clockHour = hour % 12 == 0 ? 12 : hour % 12;
        StringBuilder words = new StringBuilder(number(clockHour));
        if (minute == 0 && second <= 0) {
            words.append(period == null ? " o'clock" : "");
        } else if (minute < 10) {
            words.append(" oh ").append(number(minute));
        } else {
            words.append(' ').append(number(minute));
        }
        if (second > 0) {
            words.append(" and ").append(number(second)).append(second == 1 ? " second" : " seconds");
        }
        if (period != null) {
            words.append(' ').append(period);
        }
        return words.toString();
    }

    /** The "p m" of a time in words, and the "P M" of {@link EnPrep}: only after a number, "seconds" or a digit. */
    private static final Pattern AP_M = Pattern.compile("(?<![\\w'])((?:" + String.join("|", ONES) + "|twenty|thirty|forty|fifty|seconds?"
            + "|\\d+) )([ap]) m(?![\\w'])", Pattern.CASE_INSENSITIVE);

    /**
     * "six fifty two PM" for "six fifty two p m": the voices of Fasih's engine say two letters, a neural voice made one
     * strange word of them ("pemium"), or took the a of "a m" for the article.
     */
    static String joined(String text) {
        if (text == null || text.length() < 5) {
            return text;
        }
        Matcher m = AP_M.matcher(text);
        StringBuffer out = new StringBuffer(text.length());
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(m.group(1) + m.group(2).toUpperCase(Locale.ROOT) + "M"));
        }
        return m.appendTail(out).toString();
    }

    /** 0–59 in words. */
    private static String number(int value) {
        if (value < 20) {
            return ONES[value];
        }
        int ones = value % 10;
        return ones == 0 ? TENS[value / 10] : TENS[value / 10] + " " + ONES[ones];
    }
}
