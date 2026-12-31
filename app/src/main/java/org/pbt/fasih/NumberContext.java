package org.pbt.fasih;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Numbers whose meaning is in the words around them (سورة 2 آية 255، 2 1/2 كوب، القرن 1 م، من 5 إلى 7 مساء), written out
 * so that the rules that come later (phone numbers, times, counted nouns) cannot take them for something else. The text
 * stays as it is where the context does not settle the reading.
 */
final class NumberContext {
    private static final String D = "[0-9\u0660-\u0669\u06F0-\u06F9]";
    private static final String L = "[\u0621-\u064A]";
    private static final String NOT_D = "(?<![0-9\u0660-\u0669\u06F0-\u06F9.,:/\u066B\u066C])";
    private static final String END_D = "(?![0-9\u0660-\u0669\u06F0-\u06F9]|[.,:/\u066B\u066C]" + D + ")";
    private static final String TATWEEL = "\u0640";

    /** «الـ 24», «بـ 12»: the space after the tatweel hid that the letters belong to the number. */
    private static final Pattern JOINED = p("(?<!" + L + ")([\u0648\u0641]?(?:\u0627\u0644|\u0628\u0627\u0644|\u0643\u0627\u0644|\u0644\u0644|[\u0628\u0644\u0643]))\u0640+\\s+(?=" + D + "+(?![A-Za-z0-9]))");

    /** 2 1/2 كوب، 2½ كوب. */
    private static final Pattern MIXED = p(NOT_D + "(" + D + "{1,3})(?:\\s+([1\u0661]/[2\u0662]|[1\u0661]/[34\u0663\u0664]|[23\u0662\u0663]/[34\u0663\u0664])(?!/|" + D + ")|\\s*([\u00BD\u00BC\u00BE\u2153\u2154]))"
            + "(?:(\\s+)(" + L + "{2,}))?");

    /** Words whose number names them. Two of them in a row (سورة 2 آية 255): the first number does not count the second. */
    private static final String LABEL = "(?:سورة|آية|صفحة|سطر|جزء|حزب|مادة|فقرة|بند|باب|فصل|قسم|درس|تمرين|سؤال|مجلد|عدد|غرفة|شقة|طابق|دور|عمارة|مبنى|منزل|شارع|قطعة|حي|بوابة|مقعد|صف|"
            + "حلقة|موسم|قاعة|رحلة|كتاب|حديث|جلسة|مجموعة|محطة|خط|لوحة|شكل|جدول)";
    private static final Pattern LABELS = p("(?<!" + L + ")([\u0648\u0641\u0628\u0644\u0643]?(?:\u0627\u0644)?" + LABEL + "\\s+" + D + "{1,4})\\s+(?=(?:\u0627\u0644)?" + LABEL + "\\s*:?\\s*(?:رقم\\s*)?" + D + ")");

    private static final Pattern CENTURY = p("(?<!" + L + ")([\u0648\u0641\u0628\u0644\u0643]?القرن(?:\\s+ال\u0640?)?\\s*" + D + "{1,2})\\s*(?:(م)|ه\u0640?)(?!" + L + "|\\.?" + L + ")");
    /** 11 هـ - 632 م. */
    private static final Pattern BOTH_YEARS = p(NOT_D + "(" + D + "{1,4})\\s*ه\u0640?\\s*([-\u2013/،(]|الموافق(?:\\s+ل\u0640?)?)\\s*(" + D + "{3,4})\\s*م(?!" + L + ")");
    /** (1302 - 1367 هـ / 1885 - 1948 م). */
    private static final Pattern HIJRI_SLASH = p("(?<=" + D + "{2})\\s*ه\u0640?\\s*/\\s*(?=" + D + "{3,4}(?!" + D + "))");
    /** 2005م/1426هـ. */
    private static final Pattern YEARS_BOTH = p(NOT_D + "(" + D + "{3,4})\\s*م\\s*([-\u2013/،(]|الموافق(?:\\s+ل\u0640?)?)\\s*(" + D + "{1,4})\\s*ه\u0640?(?!" + L + ")");
    /** (1902-1982): the years of a life, not the digits of a telephone number. */
    private static final Pattern LIFE = p("\\(\\s*(" + D + "{4})\\s*[-\u2013]\\s*(" + D + "{4})(\\s*[مه]\u0640?)?\\s*\\)");
    /** 1995- 1996: a space on one side made it a subtraction. */
    private static final Pattern YEARS_UNEVEN = p(NOT_D + "((?:1" + D + "|20|\u0661" + D + "|\u0662\u0660)" + D + "{2})(?:[-\u2013]\\s+|\\s+[-\u2013])((?:1" + D + "|20|\u0661" + D + "|\u0662\u0660)" + D + "{2})(?![0-9\u0660-\u0669\u06F0-\u06F9/=-]|\\s*[=/-])");
    /** 2023/2024. */
    private static final Pattern SEASON = p(NOT_D + "(" + D + "{4})\\s?/\\s?(" + D + "{4})(?![0-9\u0660-\u0669\u06F0-\u06F9/.-])");

    private static final Pattern SQUARE = p("(?<=" + D + "|مليون|مليار|ألف|آلاف|ملايين)(\\s*)(كم|سم|مم|ملم|م)([23\u0662\u0663])(?![\\p{L}0-9\u0660-\u0669\u06F0-\u06F9])");
    /** 3x4=12 in Arabic text: the x is a sign, not a word of the other voice. */
    private static final Pattern TIMES = p("(?<=" + D + ")\\s*[xX]\\s*(?=" + D + "+\\s*=)");
    private static final Pattern METRE_PER = p("(?<=" + D + ")(\\s*)(كم|كلم|م)\\s*/\\s*(ساعة|س|ثانية|ث)(?!" + L + "|\u0640)");
    private static final Pattern UNIT_NAMES = p("(?<=" + D + ")(\\s*)(ملم|كغم|كلغ|ملغم|ملغ|مغ|مجم|دج)(?![\\p{L}\u064B-\u0652/])");

    private static final String PERIOD = "(?:صباحا|صباحًا|صباحاً|مساء|مساءً|مساءا|ظهرا|ظهرًا|ظهراً|ليلا|ليلًا|ليلاً|فجرا|فجرًا|فجراً|عصرا|عصرًا|عصراً)(?!" + L + ")";
    private static final String HOUR = "((?:0?[1-9]|1[0-2]|[\u0661-\u0669]|\u0661[\u0660-\u0662]))";
    /** من 5 إلى 7 مساء. */
    private static final Pattern HOURS_OF_DAY = p("(?<!" + L + ")([\u0648\u0641]?(?:من|بين))\\s+" + HOUR + "\\s*(إلى|الى|حتى|و|-|\u2013)\\s*" + HOUR + "(?=\\s+" + PERIOD + ")");
    /** بين الساعة 5 و7، من الساعة 9 إلى 11. */
    private static final Pattern HOURS_NAMED = p("(?<!" + L + ")((?:[\u0648\u0641]?بين|[\u0648\u0641]?من)\\s+الساعة\\s+)" + HOUR + "\\s*(إلى|الى|حتى|و|-|\u2013)\\s*" + HOUR
            + "(?![0-9\u0660-\u0669\u06F0-\u06F9:.,/])(?!\\s*(?:دقيقة|دقائق|ثانية|ثوان|ثواني|يوم|أيام|من\\s+(?:يناير|فبراير|مارس|أبريل|مايو|يونيو|يوليو|أغسطس|سبتمبر|أكتوبر|نوفمبر|ديسمبر|أيار|حزيران|تموز|آب|أيلول|شباط|آذار|نيسان|تشرين|كانون))(?!" + L + "))");

    /** فاز 3-1. */
    private static final Pattern SCORE = p("(?<!" + L + ")([\u0648\u0641\u0628]?(?:ال)?(?:فاز|فازت|فوز|خسر|خسرت|خسارة|تعادل|تعادلت|نتيجة|هزم|هزمت|انتهت|انتهى|يفوز|تفوز|يتقدم|تقدم|متقدما)(?:\\s+" + L + "+){0,4}?\\s+(?:ب\u0640?\\s*)?)("
            + D + "{1,2})\\s*[-\u2013:]\\s*(" + D + "{1,2})(?![0-9\u0660-\u0669\u06F0-\u06F9/:]|[.-]" + D + ")(?!\\s*(?:%|\u066A|من|يناير|فبراير|مارس|أبريل|مايو|يونيو|يوليو|أغسطس|سبتمبر|أكتوبر|نوفمبر|ديسمبر|أيار|حزيران|تموز|آب|أيلول|شباط|آذار|نيسان|تشرين|كانون|يوم|أيام|ساعة|ساعات|دقيقة|دقائق|سنة|سنوات|صباحا|مساء|ص|م)(?!" + L + "))");
    /** بنسبة 2:1، 16:9: no time has one digit after its colon. */
    private static final Pattern RATIO = p(NOT_D + "(?<!الساعة\\s)(" + D + "{1,3}):(" + D + ")(?![0-9\u0660-\u0669\u06F0-\u06F9:])");
    private static final Pattern RATIO_NAMED = p("(?<!" + L + ")([\u0648\u0641\u0628]?(?:ال)?(?:نسبة|مقياس|مقياس رسم|أبعاد|بأبعاد)\\s+)(" + D + "{1,4}):(" + D + "{1,7})(?![0-9\u0660-\u0669\u06F0-\u06F9:])");

    private static final Pattern ANY_DIGIT = p(D);
    private static final Pattern ANY_LETTER = p(L);
    /** Letters of Persian, Urdu and Kurdish: their numbers are not said in Arabic. */
    private static final Pattern OTHER_LANGUAGE = p("[\u067E\u0686\u0698\u06A9\u06CC\u06D2\u0679\u0688\u0691\u06BE\u06C1\u06D5\u06B5\u06CE\u06C6]");

    private NumberContext() {
    }

    private static Pattern p(String regex) {
        return Pattern.compile(regex);
    }

    interface Repl {
        String of(Matcher m);
    }

    private static String sub(Pattern pattern, String text, Repl repl) {
        Matcher m = pattern.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuffer b = new StringBuffer();
        do {
            m.appendReplacement(b, Matcher.quoteReplacement(repl.of(m)));
        } while (m.find());
        return m.appendTail(b).toString();
    }

    private static int num(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            n = n * 10 + Character.digit(s.charAt(i), 10);
        }
        return n;
    }

    /** Never fails: the text as it was, when something in it was not foreseen. */
    static String prepare(String text) {
        if (text == null || !ANY_DIGIT.matcher(text).find() || !ANY_LETTER.matcher(text).find() || OTHER_LANGUAGE.matcher(text).find()) {
            return text;
        }
        try {
            return prepared(text);
        } catch (RuntimeException | StackOverflowError e) {
            return text;
        }
    }

    private static String prepared(String t) {
        if (t.contains(TATWEEL)) {
            t = JOINED.matcher(t).replaceAll("$1" + TATWEEL);
        }
        if (t.indexOf('/') >= 0 || t.indexOf('\u00BD') >= 0 || t.indexOf('\u00BC') >= 0 || t.indexOf('\u00BE') >= 0
                || t.indexOf('\u2153') >= 0 || t.indexOf('\u2154') >= 0) {
            final String src = t;
            t = sub(MIXED, src, m -> mixed(m, src.substring(0, m.start())));
            t = sub(SEASON, t, m -> {
                int a = num(m.group(1));
                return a >= 1300 && a < 2200 && num(m.group(2)) == a + 1 ? m.group(1) + " إلى " + m.group(2) : m.group();
            });
            t = sub(METRE_PER, t, m -> m.group(2).equals("م") ? " متر في " + (m.group(3).startsWith("س") ? "الساعة" : "الثانية")
                    : m.group(3).startsWith("س") ? " كيلومتر في الساعة" : " كيلومتر في الثانية");
        }
        t = LABELS.matcher(t).replaceAll("$1، ");
        t = sub(CENTURY, t, m -> m.group(1) + (m.group(2) != null ? " الميلادي" : " الهجري"));
        t = sub(BOTH_YEARS, t, m -> {
            int ad = num(m.group(3));
            return ad >= 600 && ad < 2200 ? m.group(1) + " هجري" + between(m.group(2)) + m.group(3) + " ميلادي" : m.group();
        });
        t = HIJRI_SLASH.matcher(t).replaceAll(" هجري، ");
        t = sub(YEARS_BOTH, t, m -> {
            int ad = num(m.group(1));
            return ad >= 600 && ad < 2200 ? m.group(1) + " ميلادي" + between(m.group(2)) + m.group(3) + " هجري" : m.group();
        });
        if (t.indexOf('(') >= 0) {
            t = sub(LIFE, t, m -> {
                int a = num(m.group(1));
                int b = num(m.group(2));
                return a < b && b < 2200 && a >= 100 ? "(" + m.group(1) + " إلى " + m.group(2) + (m.group(3) == null ? "" : m.group(3)) + ")" : m.group();
            });
        }
        t = sub(YEARS_UNEVEN, t, m -> num(m.group(1)) < num(m.group(2)) ? m.group(1) + " إلى " + m.group(2) : m.group());
        t = sub(SQUARE, t, m -> " " + lengthName(m.group(2)) + (num(m.group(3)) == 2 ? " متر مربع" : " متر مكعب").substring(4));
        t = TIMES.matcher(t).replaceAll(" \u00D7 ");
        t = sub(UNIT_NAMES, t, m -> " " + unitName(m.group(2)));
        t = sub(HOURS_OF_DAY, t, m -> m.group(1) + " " + m.group(2) + ":00 " + joiner(m.group(3)) + m.group(4) + ":00");
        t = sub(HOURS_NAMED, t, m -> m.group(1) + m.group(2) + ":00 " + joiner(m.group(3)) + m.group(4) + ":00");
        t = sub(SCORE, t, m -> m.group(1) + m.group(2) + " مقابل " + second(m.group(3)));
        if (t.indexOf(':') >= 0) {
            t = sub(RATIO_NAMED, t, m -> m.group(1) + m.group(2) + " إلى " + second(m.group(3)));
            t = sub(RATIO, t, m -> m.group(1) + " إلى " + second(m.group(2)));
        }
        return t;
    }

    /** One and two in words: the word after them is not what they count («3 مقابل 1 لصالح الفريق»). */
    private static String second(String n) {
        return num(n) == 1 ? "واحد" : num(n) == 2 ? "اثنين" : n;
    }

    private static String lengthName(String unit) {
        return unit.equals("كم") ? "كيلومتر" : unit.equals("سم") ? "سنتيمتر" : unit.equals("م") ? "متر" : "مليمتر";
    }

    private static String between(String sign) {
        return sign.equals("(") ? " (" : sign.length() > 1 ? " " + sign + " " : "، ";
    }

    private static String joiner(String written) {
        return written.equals("و") ? "و" : written.length() == 1 ? "إلى " : written + " ";
    }

    private static String unitName(String unit) {
        switch (unit) {
            case "ملم":
                return "مليمتر";
            case "كغم":
            case "كلغ":
                return "كيلوغرام";
            case "دج":
                return "د.ج";
            default:
                return "مليغرام";
        }
    }

    private static String fractionWord(String f, boolean oblique) {
        String s = AddonNumbers.toAsciiDigits(f);
        switch (s) {
            case "1/2":
            case "\u00BD":
                return "نصف";
            case "1/4":
            case "\u00BC":
                return "ربع";
            case "1/3":
            case "\u2153":
                return "ثلث";
            case "3/4":
            case "\u00BE":
                return "ثلاثة أرباع";
            case "2/3":
            case "\u2154":
                return oblique ? "ثلثين" : "ثلثان";
            default:
                return null;                            // 2/4
        }
    }

    /** ساعة ونصف، كوبان ونصف، 3 أكواب ونصف، 12 كوبًا ونصف; «2 ونصف» with a noun that is not known. */
    private static String mixed(Matcher m, String before) {
        String noun = m.group(5);
        int n = num(m.group(1));
        String known = noun != null && (CountedNouns.isSingular(noun) || noun.equals("كيلو")) ? noun
                : noun != null && CountedNouns.isPlural(noun) ? noun : null;
        boolean oblique = NumberGrammar.oblique(before, known == null ? "" : known);
        String part = fractionWord(m.group(2) != null ? m.group(2) : m.group(3), oblique);
        if (part == null || n == 0) {
            return m.group();
        }
        String tail = noun == null ? "" : m.group(4) + noun;
        if (known == null || CountedNouns.isPlural(known) && n < 3) {
            return m.group(1) + " و" + part + tail;
        }
        if (n == 1) {
            return known + " و" + part;
        }
        if (n == 2 && !known.equals("كيلو")) {
            String dual = AddonNumbers.dualOf(known, oblique);
            return dual == null ? m.group(1) + " و" + part + tail : dual + " و" + part;
        }
        return m.group(1) + " " + known + " و" + part;
    }
}
