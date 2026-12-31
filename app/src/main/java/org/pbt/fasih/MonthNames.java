package org.pbt.fasih;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Names of the Gregorian months" (a pronunciation rule): said as they are written, or always with the Arabic names (نيسان)
 * or always with the English ones in Arabic letters (أبريل), whatever is written, those of Algeria, Tunisia and Morocco
 * (أفريل، غشت) included.
 *
 * <p>Most names are of nothing else and are replaced wherever they stand. A few are ordinary words too («مارس الرياضة»,
 * a car of نيسان): those are replaced only where the words around them speak of a month.</p>
 */
final class MonthNames {
    static final String WRITTEN = "written";
    static final String ARABIC = "arabic";
    static final String ENGLISH = "english";
    static final String[] STYLES = {WRITTEN, ARABIC, ENGLISH};

    private static final String[] ENGLISH_NAMES = {"", "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو", "يوليو", "أغسطس",
            "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"};
    private static final String[] ARABIC_NAMES = {"", "كانون الثاني", "شباط", "آذار", "نيسان", "أيار", "حزيران", "تموز", "آب",
            "أيلول", "تشرين الأول", "تشرين الثاني", "كانون الأول"};

    /** Every way to write each month. */
    private static final String[] WRITTEN_AS = {"",
            "يناير|ينايير|جانفي|كانون الثاني|كانون الثانى|كانون ثاني|كانون ثان",
            "فبراير|فبرايير|فيفري|شباط",
            "مارس|آذار|أذار|اذار",
            "أبريل|ابريل|إبريل|أفريل|افريل|إفريل|نيسان",
            "مايو|ماي|أيار|ايار|آيار",
            "يونيو|يونيه|جوان|حزيران",
            "يوليو|يوليه|يوليوز|جويلية|جويليه|تموز",
            "أغسطس|اغسطس|أوت|اوت|غشت|آب",
            "سبتمبر|شتنبر|أيلول|ايلول",
            "أكتوبر|اكتوبر|تشرين الأول|تشرين الاول|تشرين أول|تشرين اول",
            "نوفمبر|نونبر|تشرين الثاني|تشرين الثانى|تشرين ثاني|تشرين ثان",
            "ديسمبر|دجنبر|كانون الأول|كانون الاول|كانون أول|كانون اول"};

    /** Words of their own as well. Those of {@link #NAMES_TOO} are not taken for a month after «من» or «إلى» either. */
    private static final String ALSO_WORDS = "|مارس|آب|ماي|جوان|أوت|اوت|";
    private static final String NAMES_TOO = "|ماي|جوان|أوت|اوت|";

    private static final Map<String, Integer> NUMBER = new HashMap<>();
    private static final String MARKS = "[\u064B-\u0652\u0670]*";
    private static final String LETTER = "[\u0621-\u063A\u0641-\u065F\u0670-\u06D3]";
    private static final Pattern MONTH;
    /** The same month written twice, in two ways: أبريل/نيسان، أبريل (نيسان). */
    private static final Pattern TWICE;

    static {
        StringBuilder all = new StringBuilder();
        java.util.TreeSet<String> longestFirst = new java.util.TreeSet<>((a, b) -> a.length() != b.length() ? b.length() - a.length() : a.compareTo(b));
        for (int i = 1; i <= 12; i++) {
            for (String name : WRITTEN_AS[i].split("\\|")) {
                NUMBER.put(name, i);
                longestFirst.add(name);
            }
        }
        for (String name : longestFirst) {
            all.append(all.length() == 0 ? "" : "|");
            for (int i = 0; i < name.length(); i++) {
                all.append(name.charAt(i) == ' ' ? "\\s+" : name.charAt(i) + MARKS);
            }
        }
        // و، ف then ب، ل، ك: وبأبريل
        String month = "(?<!" + LETTER + ")((?:[وف]" + MARKS + ")?(?:[بلك]" + MARKS + ")?)(" + all + ")(?!" + LETTER + ")";
        MONTH = Pattern.compile(month);
        TWICE = Pattern.compile(month + "(?:\\s*[/\\\\\u2013-]\\s*(" + all + ")(?!" + LETTER + ")|\\s*\\(\\s*(" + all + ")\\s*\\))");
    }

    private static final String DAY = "(?:[0-9\u0660-\u0669]{1,2}|(?:ال)?(?:أول|اول|ثاني|ثالث|رابع|خامس|سادس|سابع|ثامن|تاسع|عاشر|حادي|عشر|عشرين|عشرون|ثلاثين|ثلاثون))";
    private static final Pattern BEFORE = Pattern.compile("(?:(?<!" + LETTER + ")(?:[وفبلك]{0,2}(?:شهر|شهري|الشهر|أشهر|بداية|نهاية|أوائل|اوائل|أواخر|اواخر|منتصف|مطلع|خلال|منذ|غضون|حتى|في|يوم|ليلة|صباح|مساء))\\s+"
            + "|(?<!" + LETTER + "|[0-9\u0660-\u0669])" + DAY + "(?:\\s+(?:من\\s+)?(?:شهر\\s+)?|\\s*[/-]\\s*))$");
    private static final Pattern BEFORE_NOUN = Pattern.compile("(?<!" + LETTER + ")[وفك]?(?:من|إلى|الى|قبل|بعد|بين|عن|شتاء|ربيع|صيف|خريف)\\s+$");
    private static final Pattern AFTER = Pattern.compile("^\\s*[،,]?\\s*(?:(?:من\\s+)?(?:ال)?(?:عام|سنة)\\s+)?(?:1[3-9]|2[01]|\u0661[\u0663-\u0669]|\u0662[\u0660\u0661])[0-9\u0660-\u0669]{2}(?![0-9\u0660-\u0669])"
            + "|^\\s+(?:ال)?(?:ماضي|مقبل|قادم|جاري|حالي|فائت|منصرم|منقضي|آتي|سابق)(?!" + LETTER + ")");
    /** «من مارس الرياضة»: who did, not since when. */
    private static final Pattern DOES = Pattern.compile("(?<!" + LETTER + ")[وفك]?من\\s+\\|\\s+ال" + LETTER);
    /** نيسان the car, and أغسطس the emperor. */
    private static final Pattern CAR_BEFORE = Pattern.compile("(?<!" + LETTER + ")[وفبلك]{0,2}(?:ال)?(?:سيارة|سيارات|سيارته|سيارتي|شركة|شركات|موديل|محرك|وكيل|وكالة|مصنع|مصانع|طراز|ماركة|صيانة|تويوتا|هوندا|رينو|كيا|مازدا|هيونداي|ميتسوبيشي)\\s*(?:[،,]\\s*)?(?:من\\s+)?$");
    private static final Pattern CAR_AFTER = Pattern.compile("^\\s+(?:صني|باترول|التيما|ألتيما|ماكسيما|ليف|إكس|اكس|تيدا|سنترا|قشقاي|كاشكاي|جوك|باثفندر|مورانو|نافارا|زد|جي\\s*تي|موتور)(?!" + LETTER + ")");
    private static final Pattern EMPEROR = Pattern.compile("^\\s+(?:قيصر|الأول|أوكتافيوس)(?!" + LETTER + ")");
    /** مدينة 6 أكتوبر، جسر السادس من أكتوبر: names of places. */
    private static final Pattern PLACE = Pattern.compile("(?<!" + LETTER + ")[وفبلك]{0,2}(?:ال)?(?:مدينة|جامعة|جسر|كوبري|محور|حي|نادي|ميدان|شارع|مستشفى|مدرسة)\\s+(?:[0-9\u0660-\u0669]{1,2}|ال" + LETTER + "+(?:\\s+(?:عشر|و" + LETTER + "+))?)\\s+(?:من\\s+)?$");
    /** تشرين الأول والثاني: two months. */
    private static final Pattern BOTH = Pattern.compile("(?<!" + LETTER + ")([وفبلك]{0,2})(تشرين|كانون)\\s+الأول\\s+و\\s*(?:ال)?ثاني(?!" + LETTER + ")");

    private MonthNames() {
    }

    private static String style() {
        // text read for proofreading is said as it is written
        return PronunciationRules.on(PronunciationRules.PROOFREADING) ? WRITTEN : PronunciationRules.choice(PronunciationRules.MONTHS);
    }

    /** The name of month {@code number} (1 to 12) in a date that was written in digits. */
    static String of(int number) {
        return (ARABIC.equals(style()) ? ARABIC_NAMES : ENGLISH_NAMES)[number];
    }

    static String apply(String text) {
        String style = style();
        if (text == null || text.length() < 2 || WRITTEN.equals(style)) {
            return text;
        }
        try {
            return replace(text, ARABIC.equals(style) ? ARABIC_NAMES : ENGLISH_NAMES);
        } catch (RuntimeException e) {
            return text;
        }
    }

    private static int numberOf(String written) {
        return NUMBER.get(written.replaceAll(MARKS, "").replaceAll("\\s+", " "));
    }

    static String replace(String text, String[] names) {
        Matcher m = MONTH.matcher(text);
        if (!m.find()) {
            return text;
        }
        if (names == ENGLISH_NAMES) {
            Matcher both = BOTH.matcher(text);
            StringBuffer b = new StringBuffer();
            while (both.find()) {
                boolean autumn = both.group(2).equals("تشرين");
                both.appendReplacement(b, both.group(1) + names[autumn ? 10 : 12] + " و" + names[autumn ? 11 : 1]);
            }
            text = both.appendTail(b).toString();
        }
        Matcher twice = TWICE.matcher(text);
        StringBuffer once = new StringBuffer();
        while (twice.find()) {
            String second = twice.group(3) != null ? twice.group(3) : twice.group(4);
            int number = numberOf(twice.group(2));
            twice.appendReplacement(once, Matcher.quoteReplacement(number == numberOf(second) ? twice.group(1) + names[number] : twice.group()));
        }
        text = twice.appendTail(once).toString();
        m = MONTH.matcher(text);
        StringBuffer out = new StringBuffer();
        int lastEnd = -1;                                   // where a month that was surely one ended
        while (m.find()) {
            int number = numberOf(m.group(2));
            boolean sure = isMonth(text, m, lastEnd);
            if (sure) {
                lastEnd = m.end();
            }
            String plain = m.group(2).replaceAll(MARKS, "");
            m.appendReplacement(out, Matcher.quoteReplacement(!sure || plain.equals(names[number]) ? m.group() : m.group(1) + names[number]));
        }
        return m.appendTail(out).toString();
    }

    private static final Pattern BETWEEN = Pattern.compile("\\s*(?:[،,/\\\\\u2013-]|إلى|الى|حتى|أو|ثم)?\\s*");

    private static boolean isMonth(String text, Matcher m, int lastEnd) {
        String name = m.group(2).replaceAll(MARKS, "");
        String before = text.substring(Math.max(0, m.start() - 40), m.start());
        String after = text.substring(m.end(), Math.min(text.length(), m.end() + 40));
        if (PLACE.matcher(before).find() || name.equals("نيسان") && (CAR_BEFORE.matcher(before).find() || CAR_AFTER.matcher(after).find())
                || (name.equals("أغسطس") || name.equals("اغسطس")) && EMPEROR.matcher(after).find()) {
            return false;
        }
        if (!ALSO_WORDS.contains("|" + name + "|")) {
            return true;
        }
        boolean nameToo = NAMES_TOO.contains("|" + name + "|");
        String prefix = m.group(1).replaceAll(MARKS, "");
        if (before.trim().isEmpty() && after.trim().isEmpty() && prefix.isEmpty()) {
            return !name.equals("جوان");                    // alone: a button of a calendar
        }
        if (BEFORE.matcher(before).find() || AFTER.matcher(after).find()
                || !nameToo && (BEFORE_NOUN.matcher(before).find() && !DOES.matcher(before + "|" + after).find() || prefix.endsWith("ب") || prefix.endsWith("ل"))) {
            return true;
        }
        if (lastEnd >= 0 && lastEnd <= m.start() && BETWEEN.matcher(text.substring(lastEnd, m.start())).matches()) {
            return true;                                    // أبريل ومارس، يناير، فبراير، مارس
        }
        Matcher next = MONTH.matcher(text);                 // مارس وأبريل، مارس - أبريل
        return next.find(m.end()) && BETWEEN.matcher(text.substring(m.end(), next.start())).matches()
                && !ALSO_WORDS.contains("|" + next.group(2).replaceAll(MARKS, "") + "|");
    }
}
