package org.pbt.fasih;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The way chosen for ordinary numbers, those of two to seven digits written together: whole (the default), digit by digit,
 * digit by digit from four digits on, or in pairs. Dates, years, times, percentages, amounts of money, decimals and what is
 * sent in groups already stay as they are, and so do telephone numbers and codes, which have a choice of their own
 * ({@link PhoneNumberHelper#PREF_STYLE}).
 */
final class OrdinaryNumbers {
    static final String PREF_STYLE = "ordinary_number_reading";
    static final String WHOLE = "whole";
    static final String DIGITS = "digits";
    static final String DIGITS_FROM_FOUR = "digits_from_four";
    static final String PAIRS = "pairs";
    static final String[] STYLES = {WHOLE, DIGITS, DIGITS_FROM_FOUR, PAIRS};

    private static final String D = "[0-9٠-٩۰-۹]";
    private static final String SIGN = "%٪٫٬°$€£¥₪₺₹+*×÷=<>≈~^#@_";

    /** Alone: no letter, sign, decimal, time, date, range or other group of digits beside it. */
    private static final Pattern NUMBER = Pattern.compile("(?:(?<![\\p{L}\\p{M}ـ])|(?<=(?<![\\p{L}\\p{M}ـ])[وفبلك]))(?<![" + SIGN + "\\\\&0-9٠-٩۰-۹\uE020])(?<!" + D + "[.,:/\\-–—()\\s])(?<!" + D + " ?[-–—:/] ?)(?<![-−–/:.,])"
            + "(?<![" + SIGN + "] )(" + D + "{2,7})(?![\\p{L}\\p{M}" + SIGN + "\\\\&0-9٠-٩۰-۹])(?![.,:/]" + D + "|\\s*[-–—ـ/:]\\s*" + D + "|\\s" + D + "|\\s*[" + SIGN + "]|/)");

    private static final String END = "(?![\\p{L}\\p{M}])";
    private static final String TASHKEEL = "[\u064B-\u0652]*";
    private static final String MONTHS = "يناير|فبراير|مارس|[أإا]بريل|مايو|يونيو|يوليو|[أا]غسطس|سبتمبر|[أا]كتوبر|نوفمبر|ديسمبر|كانون|شباط|آذار|نيسان|[أا]يار|حزيران|تموز|آب|[أا]يلول|تشرين"
            + "|جانفي|فيفري|أفريل|ماي|جوان|جويلية|أوت|محرم|صفر|ربيع|جمادى|رجب|شعبان|رمضان|شوال|ذو|ذي"
            + "|(?i:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?"
            + "|janvier|février|mars|avril|mai|juin|juillet|août|septembre|octobre|novembre|décembre)";

    /** What follows a day, a part of the time, an amount of money, or thousands and millions. */
    private static final Pattern AFTER = Pattern.compile("^(?:\\s+|\\s*\\()(?:(?:(?:و|أو |إلى )" + D + "{1,2}\\s+)?(?:من\\s+)?(?:" + MONTHS + ")"
            + "|ساعة|ساعات|دقيقة|دقائق|ثانية|ثوان|ثواني|صباح|مساء|ظهر|فجر|ليلا|هـ|هجري|ميلادي|بالمئة|بالمائة|في المئة|في المائة"
            + "|[أا]لف|آلاف|الاف|مليون|ملايين|مليار|تريليون|بليون"
            + "|دينار|دنانير|دولار|ريال|درهم|دراهم|جنيه|ليرة|ليرات|ليره|يورو|شيكل|شيقل|شواكل|فلس|قرش|قروش|سنت|هللة|هللات|روبل|روبية|يوان|ين" + END
            + "|د\\.[أإاكعبتج]|ر\\.[سقعي]|ج\\.م|ل\\.[لس]"
            + "|(?i:hours?|hrs?|minutes?|mins?|seconds?|secs?|[ap]\\.?m|o'clock|percent|thousand|million|billion|trillion|dollars?|euros?|pounds?|cents?|dinars?|riyals?|dirhams?"
            + "|heures?|secondes?|pour cent|mille|millions?|milliards?|livres?)" + END
            + "|(?:USD|EUR|GBP|JOD|SAR|AED|QAR|KWD|BHD|OMR|EGP|SYP|LBP|IQD|LYD|TND|DZD|MAD|YER|SDG|ILS|TRY|JPY|CNY|INR)" + END + ")");

    /** What stands before a time, a year or an amount. */
    private static final Pattern BEFORE = Pattern.compile("(?:(?<![\\p{L}\\p{M}])[وفبلك]?(?:ال|ل)?(?:ساعة|سنة|عام|عامي|عقد)"
            + "|(?<![\\p{L}])(?:" + MONTHS + "|USD|EUR|GBP|JOD|SAR|AED|KWD|EGP)\\.?" + ")" + TASHKEEL + "[:,،]?\\s+$");

    /** What a telephone number, an account or a code follows: these have their own choice. */
    private static final Pattern CODE_BEFORE = Pattern.compile("(?:رمز|الرمز|كود|الكود|الهاتف|هاتف|الجوال|جوال|الموبايل|موبايل|الحساب|التحقق|المرور|السري|PIN|OTP|(?i:code|password|phone|verification))"
            + "(?:\\s+(?:الخاص بك|هو|هي|is))*\\s*:?\\s*$");

    private OrdinaryNumbers() {
    }

    /** {@code text} with its ordinary numbers apart in the way chosen. */
    static String apply(String text) {
        String style = PronunciationRules.choice(PREF_STYLE);
        if (style == null || WHOLE.equals(style)) {
            return text;
        }
        Matcher m = NUMBER.matcher(text);
        StringBuffer out = null;
        final boolean arabic = BilingualSegmenter.hasArabic(text);
        final boolean named = arabic && !BilingualHelper.numbersHaveVoice(FasihCache.app());
        while (m.find()) {
            String number = m.group(1);
            if (DIGITS_FROM_FOUR.equals(style) && number.length() < 4 || PAIRS.equals(style) && number.length() < 3 || isYear(number)
                    || AFTER.matcher(text.substring(m.end(), Math.min(text.length(), m.end() + 32))).find()) {
                continue;
            }
            String before = text.substring(Math.max(0, m.start() - 32), m.start());
            if (BEFORE.matcher(before).find() || CODE_BEFORE.matcher(before).find()) {
                continue;
            }
            out = out != null ? out : new StringBuffer(text.length() + 32);
            m.appendReplacement(out, PAIRS.equals(style) ? pairs(number, arabic ? "، " : ", ", named)
                    // two digits and a noun would be taken for one digit and a count («1 2 رسالة»: one, two messages), so they are named
                    : named && number.length() == 2 ? AddonNumbers.spellDigits(AddonNumbers.toAsciiDigits(number)) : apart(number));
        }
        return out == null ? text : m.appendTail(out).toString();
    }

    /** 1900 to 2099, in any digits. */
    private static boolean isYear(String number) {
        return number.length() == 4 && (Character.digit(number.charAt(0), 10) == 1 && Character.digit(number.charAt(1), 10) == 9
                || Character.digit(number.charAt(0), 10) == 2 && Character.digit(number.charAt(1), 10) == 0);
    }

    private static String apart(String number) {
        StringBuilder out = new StringBuilder(number.length() * 2);
        for (int i = 0; i < number.length(); i++) {
            out.append(i > 0 ? " " : "").append(number.charAt(i));
        }
        return out.toString();
    }

    private static String pairs(String number, String separator, boolean named) {
        StringBuilder out = new StringBuilder(number.length() * 2);
        for (int i = 0; i < number.length(); i += 2) {
            String pair = number.substring(i, Math.min(i + 2, number.length()));
            boolean zeroLed = pair.length() == 2 && Character.digit(pair.charAt(0), 10) == 0;
            // in words, so that a noun beside it makes no count or ordinal of a part of the number («الصفحة 12، 0»)
            out.append(i > 0 ? separator : "").append(named ? zeroLed ? AddonNumbers.spellDigits(AddonNumbers.toAsciiDigits(pair))
                    : AddonNumbers.arCardinal(Integer.parseInt(AddonNumbers.toAsciiDigits(pair)), false, false) : zeroLed ? apart(pair) : pair);
        }
        return out.toString();
    }
}
