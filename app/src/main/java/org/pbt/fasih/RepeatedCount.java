package org.pbt.fasih;

import android.content.Context;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A count written twice, in words and then in digits between brackets, is read once: «رسالة واحدة (1) غير مقروءة»,
 * «خلال خمسة (5) أيام». The digits are left out only when they are the very count just said. The number of an article, a clause, a verse or a footnote is never such a count: «المادة 3 (3)»,
 * «المادة خمسة (5)», «الفقرة (2)», «البندين (2) و(3)» are read as they are written.
 */
final class RepeatedCount {
    /** Marks of direction, which apps put around numbers. */
    private static final String BIDI = "[\u200E\u200F\u202A-\u202E\u2066-\u2069]*";
    private static final Pattern BRACKET = Pattern.compile("[ \u00A0]*" + BIDI + "\\(" + BIDI + "\\s*(\\d{1,3}(?:[,.]\\d{3})+|\\d{1,9})\\s*" + BIDI
            + "\\)" + BIDI + "(?=[ \u00A0]+" + BIDI + "(?:و\\s*)?[\u0621-\u063A\u0641-\u064A][\u064B-\u0652]*[\u0621-\u063A\u0641-\u064A]|\\s*(?:[.,،؛:!؟]\\D|[.,،؛:!؟]?\\s*$|\n))");
    private static final Pattern MARKS = Pattern.compile("[\u064B-\u0652\u0670\u0640\u200E\u200F\u202A-\u202E\u2066-\u2069]");
    private static final Pattern DIGITS = Pattern.compile("[0-9]+");
    private static final Pattern ARABIC = Pattern.compile("[\u0621-\u064A]+");
    /** A clause of more words than this before the brackets has no number that reaches them. */
    private static final int WORDS_BEFORE = 14;

    private static final Map<String, Integer> UNITS = new HashMap<>();
    private static final Map<String, Integer> TENS = new HashMap<>();
    private static final Map<String, Integer> HUNDREDS = new HashMap<>();

    static {
        String[] units = {"واحد واحده", "اثنان اثنين اثنتان اثنتين", "ثلاث ثلاثه", "اربع اربعه", "خمس خمسه", "ست سته", "سبع سبعه",
                "ثمان ثماني ثمانيه", "تسع تسعه", "عشر عشره"};
        String[] tens = {"عشر", "ثلاث", "اربع", "خمس", "ست", "سبع", "ثمان", "تسع"};
        for (int i = 0; i < units.length; i++) {
            for (String w : units[i].split(" ")) {
                UNITS.put(w, i + 1);
            }
        }
        for (int i = 0; i < tens.length; i++) {
            TENS.put(tens[i] + "ون", 10 * (i + 2));
            TENS.put(tens[i] + "ين", 10 * (i + 2));
            if (i > 0) {
                HUNDREDS.put(tens[i] + "مئه", 100 * (i + 2));
                HUNDREDS.put(tens[i] + "مائه", 100 * (i + 2));
            }
        }
        for (String w : "مئه مائه".split(" ")) {
            HUNDREDS.put(w, 100);
        }
        for (String w : "مئتان مئتين مائتان مائتين مئتا مئتي مائتا مائتي".split(" ")) {
            HUNDREDS.put(w, 200);
        }
    }

    /** What is numbered rather than counted; the plurals only before a number («المواد ثلاثة (3) وأربعة (4)»). */
    private static final Set<String> NUMBERED = words("ماده بند فقره فصل قسم باب جزء مجلد ملحق جدول شكل رسم صوره لوحه صفحه رقم نقطه سوال تمرين "
            + "مساله درس حلقه سوره ايه حديث كتاب طابق دور غرفه قاعه شقه مبني عماره بوابه رصيف شارع قناه خط مرحله مستوي خطوه فئه مجموعه صف "
            + "وحده محطه هامش حاشيه مرجع بيان قرار قانون مرسوم نموذج خيار حاله ساعه طريق منطقه فرع لائحه نظام قاعده مثال تعريف "
            + "اختبار ورقه عمود سطر نسخه اصدار طبعه موسم جوله كود رمز زر");
    private static final Set<String> NUMBERED_PLURALS = words("مواد بنود فقرات فصول اقسام ابواب اجزاء ملاحق جداول اشكال صور صفحات ارقام نقاط اسئله "
            + "تمارين مسائل دروس حلقات سور ايات احاديث مادتان مادتين بندان بندين فقرتان فقرتين فصلان فصلين صفحتان صفحتين ايتان ايتين");
    /** Pairs met in contracts and notices, beside those of the nouns the number rules know. */
    private static final Set<String> DUALS = words("نسختان نسختين دفعتان دفعتين قسطان قسطين طرفان طرفين شاهدان شاهدين جلستان جلستين حصتان حصتين "
            + "وثيقتان وثيقتين عضوان عضوين موظفان موظفين عاملان عاملين مرحلتان مرحلتين فئتان فئتين قسمان قسمين نوعان نوعين غرفتان غرفتين "
            + "زيارتان زيارتين مقابلتان مقابلتين رحلتان رحلتين فرصتان فرصتين طلقتان طلقتين جرعتان جرعتين حبتان حبتين");
    /** Words that begin with «ال» without being definite. */
    private static final Set<String> NOT_DEFINITE = words("الي الا الان الف الاف الفان الفين الفا التي الذي الذين اللي الم الق الو");

    private RepeatedCount() {
    }

    private static Set<String> words(String s) {
        return new HashSet<>(Arrays.asList(s.split("\\s+")));
    }

    static String drop(String text) {
        if (text == null || text.indexOf('(') < 0) {
            return text;
        }
        try {
            Matcher m = BRACKET.matcher(AddonNumbers.toAsciiDigits(text));     // the same length: digits only
            StringBuilder out = null;
            int from = 0;
            while (m.find()) {
                if (m.start() > 0 && isSaid(text.substring(from, m.start()), Long.parseLong(RegexCache.of("[,.]").matcher(m.group(1)).replaceAll("")))) {
                    out = out == null ? new StringBuilder(text.length()) : out;
                    out.append(text, from, m.start());
                    from = m.end();
                }
            }
            return out == null ? text : out.append(text, from, text.length()).toString();
        } catch (RuntimeException e) {
            return text;
        }
    }

    /** One or two between brackets, after a word and before another. */
    private static final Pattern ONE_OR_TWO = Pattern.compile("([\u0621-\u064A][\u0621-\u064A\u064B-\u0652\u0670]*)([ \u00A0]*" + BIDI + "\\(" + BIDI + "\\s*)"
            + "([12\u0661\u0662])(\\s*" + BIDI + "\\)" + BIDI + ")(?=[ \u00A0]+" + BIDI + "([\u0621-\u064A][\u0621-\u064A\u064B-\u0652\u0670]+))");

    /** The text of a request as it came; one who wants to hear the brackets named hears all that is written. */
    static String prepare(Context context, String text) {
        if (text == null || text.indexOf('(') < 0 || SymbolReadingHelper.namesBrackets(context)) {
            return text;
        }
        return prepare(text, BilingualHelper.numbersHaveVoice(context));
    }

    /**
     * Before the text is cut into sentences, which leaves out the brackets: then the rule that says one and
     * two after their noun (2 رسالة: رسالتان) took the word after the brackets for it, and «البند واحد (1) ينص» was read
     * «ينص واحد», «من نسختين (2) لكل طرف» «لكلان طرف». Such a number is written here as a word, unless it does count
     * («مدة (2) يوم») or orders («المادة (2)»). {@code ownVoice}: numbers have a voice of their own, which needs digits.
     */
    static String prepare(String text, boolean ownVoice) {
        String t = drop(text);
        if (t == null || t.indexOf('(') < 0 || ownVoice) {
            return t;
        }
        try {
            Matcher m = ONE_OR_TWO.matcher(t);
            StringBuilder out = null;
            int from = 0;
            while (m.find()) {
                String before = MARKS.matcher(m.group(1)).replaceAll("");
                String after = MARKS.matcher(m.group(5)).replaceAll("");
                boolean genitive = AddonNumbers.isGenBefore(before) || before.endsWith("رقم") && !before.startsWith("ال");
                if (!AddonNumbers.takesNoun(before, after) || AddonNumbers.isOrdered(before) || AddonNumbers.isCounted(after, false)
                        || AddonNumbers.isCounted(after, true) || before.endsWith("عدد") || genitive && !numbered(plain(before))) {
                    continue;
                }
                boolean one = m.group(3).equals("1") || m.group(3).equals("\u0661");
                out = out == null ? new StringBuilder(t.length() + 16) : out;
                out.append(t, from, m.start(2)).append(one ? " واحد" : genitive ? " اثنين" : " اثنان");
                from = m.end(4);
            }
            return out == null ? t : out.append(t, from, t.length()).toString();
        } catch (RuntimeException e) {
            return t;
        }
    }

    /** Whether the words at the end of {@code before} count {@code n}. */
    private static boolean isSaid(String before, long n) {
        String[] all = RegexCache.of("[\\s\u00A0]+").split(before.substring(Math.max(0, before.lastIndexOf('\n') + 1)).trim());
        int first = all.length;
        String[] raw = new String[all.length];
        String[] w = new String[all.length];
        while (first > 0 && all.length - first < WORDS_BEFORE) {
            String t = AddonNumbers.toAsciiDigits(MARKS.matcher(all[first - 1]).replaceAll(""));
            boolean digits = !t.isEmpty() && t.length() < 10 && DIGITS.matcher(t).matches();
            if (!digits && !ARABIC.matcher(t).matches()) {
                break;                                       // the clause begins after a mark
            }
            first--;
            raw[first] = t;
            w[first] = plain(t);
        }
        int last = all.length - 1;
        if (last < first || n < 1) {
            return false;
        }
        // خمسة (5) أيام، رسالة واحدة (1) غير مقروءة
        int start = numberStart(w, first, last, n);
        if (start == OTHER_NUMBER) {
            return false;                                    // «خمسة وعشرون (5)»
        }
        if (start >= 0) {
            if (start == first && first > 0 && all[first - 1].endsWith(")") && w[start].startsWith("و") && value(w, start, last) < 0) {
                return false;                                // «المواد ثلاثة (3) وأربعة (4)»: the first was a number of articles
            }
            String owner = start > first ? w[start - 1] : null;
            // «فقرة واحدة» is one clause; «الفقرة واحد» and «البند واحد» are the clause number one
            boolean one = n == 1 && w[last].equals("واحده") && owner != null && owner.endsWith("ه") && !definite(raw[start - 1], owner);
            return one || !numbered(owner);
        }
        String noun = w[last];
        if (definite(raw[last], noun) || noun.length() < 3) {
            return false;
        }
        // رسالتان (2)
        if (n == 2) {
            return AddonNumbers.isDualOfCounted(raw[last]) || DUALS.contains(noun);
        }
        if (n < 3 || last == first) {
            return false;
        }
        boolean few = n % 100 >= 3 && n % 100 <= 10;
        // ثلاث رسائل (3)، خمسة عشر يومًا (15)
        start = numberStart(w, first, last - 1, n);
        if (start >= 0) {
            return !(few && isNumberedNoun(noun)) && !numbered(start > first ? w[start - 1] : null);
        }
        // 3 رسائل (3), but not «المادة 3 فقرة (3)»
        if (w[last - 1].equals(String.valueOf(n))) {
            String owner = last - 1 > first ? w[last - 2] : null;
            return !isNumberedNoun(noun) && AddonNumbers.isCounted(raw[last], few) && !numbered(owner)
                    && (owner == null || !definite(raw[last - 2], owner));
        }
        return false;
    }

    /** Letters that are written in more than one way in one of them: أ إ آ as ا، ة as ه، ى as ي. */
    private static String plain(String t) {
        return t.replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه').replace('ى', 'ي').replace('ؤ', 'و');
    }

    private static boolean definite(String raw, String plain) {
        String t = plain;
        if (t.length() > 4 && "وفبك".indexOf(t.charAt(0)) >= 0 && t.startsWith("ال", 1)) {
            t = t.substring(1);
        }
        return (t.startsWith("ال") || t.startsWith("لل")) && !raw.startsWith("إ") && !raw.startsWith("أ") && !raw.startsWith("آ")
                && !NOT_DEFINITE.contains(t);
    }

    private static boolean isNumberedNoun(String plain) {
        return NUMBERED.contains(plain);
    }

    /** Whether a number after {@code owner} is its number: المادة، للفقرة، وبند، a letter alone (م 15), another number. */
    private static boolean numbered(String owner) {
        if (owner == null) {
            return false;
        }
        String t = owner;
        if (t.length() == 1 || Character.isDigit(t.charAt(0))) {
            return true;
        }
        for (int i = 0; i < 3; i++) {
            if (NUMBERED.contains(t) || NUMBERED_PLURALS.contains(t)) {
                return true;
            }
            if (t.startsWith("ال") && t.length() > 3) {
                t = t.substring(2);
            } else if (t.startsWith("لل") && t.length() > 3) {
                t = t.substring(2);
            } else if (t.length() > 3 && "وفبكل".indexOf(t.charAt(0)) >= 0) {
                t = t.substring(1);
            } else {
                return false;
            }
        }
        return NUMBERED.contains(t) || NUMBERED_PLURALS.contains(t);
    }

    private static final int OTHER_NUMBER = -2;

    /**
     * The first word of the number in words that ends at {@code last} when it is {@code n}; {@link #OTHER_NUMBER} when it
     * is another, -1 when no number ends there. The longest one counts.
     */
    private static int numberStart(String[] w, int first, int last, long n) {
        for (int i = Math.max(first, last - 11); i <= last; i++) {
            long v = value(w, i, last);
            if (v < 0 && w[i].length() > 2 && w[i].charAt(0) == 'و' && !w[i].equals("واحد") && !w[i].equals("واحده")) {
                String kept = w[i];
                w[i] = kept.substring(1);                    // «ثلاثة (3) وخمسة (5) أيام»
                v = value(w, i, last);
                w[i] = kept;
            }
            if (v >= 0) {
                return v == n ? i : OTHER_NUMBER;
            }
        }
        return -1;
    }

    /** The number that all the words from {@code i} to {@code last} are, or -1. */
    private static long value(String[] w, int i, int last) {
        long total = 0;
        long part = 0;                                       // of the thousands, the millions...
        long scaleBefore = Long.MAX_VALUE;
        int room = 1000;                                     // the next word of the part has to be smaller than this
        for (int k = i; k <= last; k++) {
            String t = w[k];
            boolean joined = false;
            // «وأحد عشر» is written here as «واحد» is
            boolean eleven = t.equals("واحد") && k < last && w[k + 1].equals("عشر");
            if (k > i && t.length() > 2 && t.charAt(0) == 'و' && (eleven || !t.equals("واحد") && !t.equals("واحده"))) {
                t = t.substring(1);
                joined = true;
            }
            long scale = scale(t);
            if (scale > 0) {
                boolean dual = t.endsWith("ان") || t.endsWith("ين") && !t.equals("ملايين");
                if (scale >= scaleBefore || part > 0 && (joined || dual) || part == 0 && k > i && !joined) {
                    return -1;
                }
                total += scale * (dual ? 2 : part == 0 ? 1 : part);
                scaleBefore = scale;
                part = 0;
                room = 1000;
                continue;
            }
            if (k > i && !joined && !(part > 0 && room == 1)) {
                return -1;
            }
            Integer h = HUNDREDS.get(t);
            if (h != null) {
                if (room <= 100) {
                    return -1;
                }
                part += h;
                room = 100;
                continue;
            }
            Integer ten = TENS.get(t);
            if (ten != null) {
                // خمسة وعشرون: the unit before its ten
                boolean afterUnit = part % 100 > 0 && part % 100 < 10 && room == 10;
                if (!afterUnit && room < 100 || afterUnit && !joined) {
                    return -1;
                }
                part += ten;
                room = 0;
                continue;
            }
            // أحد عشر، اثنا عشر، خمسة عشر: two words, of which the second has no «و»
            if (k < last && (w[k + 1].equals("عشر") || w[k + 1].equals("عشره"))) {
                Integer u = "احد".equals(t) || "احدي".equals(t) ? Integer.valueOf(1)
                        : "اثنا".equals(t) || "اثني".equals(t) || "اثنتا".equals(t) || "اثنتي".equals(t) ? Integer.valueOf(2) : UNITS.get(t);
                if (u == null || u == 10 || room < 100) {
                    return -1;
                }
                part += 10 + u;
                room = 0;
                k++;
                continue;
            }
            Integer u = "احدي".equals(t) && k < last && w[k + 1].startsWith("و") ? Integer.valueOf(1) : UNITS.get(t);   // إحدى وعشرون
            if (u == null) {
                return -1;
            }
            if (u <= 9 && k < last && (w[k + 1].equals("مئه") || w[k + 1].equals("مائه")) && room > 100 && u > 2) {
                part += 100 * u;                             // ثلاث مئة
                room = 100;
                k++;
                continue;
            }
            if (room < 100) {
                return -1;
            }
            part += u;
            room = u < 10 ? 10 : 0;
        }
        return total + part > 0 ? total + part : -1;
    }

    private static long scale(String t) {
        switch (t) {
            case "الف":
            case "الفا":
            case "الاف":
            case "الفان":
            case "الفين":
                return 1000;
            case "مليون":
            case "مليونا":
            case "ملايين":
            case "مليونان":
            case "مليونين":
                return 1_000_000;
            case "مليار":
            case "مليارا":
            case "مليارات":
            case "ملياران":
            case "مليارين":
                return 1_000_000_000L;
            default:
                return 0;
        }
    }
}
