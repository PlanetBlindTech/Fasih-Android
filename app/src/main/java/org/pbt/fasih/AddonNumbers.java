package org.pbt.fasih;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Numbers, dates, times, money, units, ordinals, codes and abbreviations read the way Fasih for NVDA 2.1 reads them:
 * a line-by-line port of its ar_textnorm.py (written by Riad Assoum for ClaritySynth and Fasih). The words come out
 * without marks, so the diacritizer gives them their case from the sentence. Each method gives the same result as the
 * Python function it names; anything that fails leaves the text as it was.
 */
final class AddonNumbers {
    private AddonNumbers() {
    }

    private static final int U = UnicodeRegex.FLAG;

    /** How a clock time is read: as it is written (Fasih for Android) or as people say it (Fasih for NVDA 2.1). */
    static final String PREF_TIME_READING = "time_reading";
    static final String TIME_LITERAL = "literal";
    static final String TIME_NATURAL = "natural";
    static final String[] TIME_STYLES = {TIME_LITERAL, TIME_NATURAL};

    private static boolean naturalTimeSetting() {
        return TIME_NATURAL.equals(PronunciationRules.choice(PREF_TIME_READING));
    }

    /**
     * Fasih Android: "no Arabic letter follows" also holds when the letter comes after a vowel mark. Text is often
     * vowelled before its numbers are read (the dictionary writes غَيْرُ مَقْرُوءَة), and the غ of «2 غَيْرُ» was taken for
     * grams, the ل of «3 لَيَالٍ» for litres and the م of «5 مَعَ» for p.m.
     */
    private static Pattern p(String regex) {
        return Pattern.compile(regex.replace("(?![\u0621-\u064A", "(?![\u064B-\u0652\u0670]*[\u0621-\u064A"), U);
    }

    private interface Repl {
        String apply(Matcher m);
    }

    /** Python's re.sub with a function. */
    private static String sub(Pattern pattern, String text, Repl repl) {
        Matcher m = pattern.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuilder sb = new StringBuilder(text.length() + 16);
        int last = 0;
        do {
            sb.append(text, last, m.start()).append(repl.apply(m));
            last = m.end();
        } while (m.find());
        sb.append(text, last, text.length());
        return sb.toString();
    }

    private static String g(Matcher m, int group) {
        String s = m.group(group);
        return s == null ? "" : s;
    }

    private static int num(String s) {
        return Integer.parseInt(s.trim());
    }

    private static long lnum(String s) {
        return Long.parseLong(s.trim());
    }

    static String toAsciiDigits(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '\u0660' && c <= '\u0669') {
                b.append((char) ('0' + (c - '\u0660')));
            } else if (c >= '\u06F0' && c <= '\u06F9') {
                b.append((char) ('0' + (c - '\u06F0')));
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    private static final Map<Character, String> DIGIT_NAMES = new HashMap<>();

    static {
        String[] names = {"صِفْرْ", "وَاحِدْ", "اِثْنَانْ", "ثَلَاثَهْ", "أَرْبَعَهْ", "خَمْسَهْ", "سِتَّهْ", "سَبْعَهْ", "ثَمَانِيَهْ", "تِسْعَهْ"};
        for (int i = 0; i < 10; i++) {
            DIGIT_NAMES.put((char) ('0' + i), names[i]);
        }
    }

    /**
     * _spell_digits: a run of digits read one by one (phone numbers, codes, IDs). inside the run the names end
     * as people say them («سَبْعَ تِسْعَ»), without the h of the pausal form, which was heard after every digit; the last
     * digit keeps the pausal form.
     */
    static String spellDigits(String digits) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0) {
                b.append(' ');
            }
            char c = digits.charAt(i);
            String n = DIGIT_NAMES.get(c);
            b.append(n == null ? String.valueOf(c) : i + 1 < digits.length() ? insideRun(n) : n);
        }
        return b.toString();
    }

    /** A digit's name followed by another digit: سَبْعَ for سَبْعَهْ; the others stay. */
    private static String insideRun(String name) {
        return name.endsWith("\u0647\u0652") ? name.substring(0, name.length() - 2) : name;
    }

    /** The name of the digit that {@code word} says («سَبْعَةٌ»، «سَبْعَ»), in its pausal form, or null. */
    private static String digitName(String word) {
        String bare = MARKS.matcher(word).replaceAll("").replace('\u0625', '\u0627').replace('\u0629', '\u0647');
        for (String n : DIGIT_NAMES.values()) {
            String name = MARKS.matcher(n).replaceAll("");
            if (name.equals(bare) || name.endsWith("\u0647") && name.length() == bare.length() + 1 && name.startsWith(bare)) {
                return n;
            }
        }
        return null;
    }

    /** Whether {@code word} is a digit as {@link #spellDigits} writes it at the end of a run. */
    static boolean isSpelledDigit(String word) {
        return word.endsWith("\u0652") && DIGIT_NAMES.containsValue(word.replace('\u0625', '\u0627'));
    }

    /**
     * Two digits (or a run and a digit) that a voice of its own reads one after the other, as one run; null when either
     * is more than a digit.
     */
    static String joinDigits(String run, String digit) {
        String d = digit.trim();
        String r = run.trim();
        if (d.indexOf(' ') >= 0) {
            return null;
        }
        String next = digitName(d);
        int at = r.lastIndexOf(' ');
        String word = r.substring(at + 1);
        String and = word.startsWith("و\u064E") && !word.startsWith("و\u064Eا") ? "و\u064E" : "";
        String last = digitName(word.substring(and.length()));
        return next == null || last == null ? null
                : (r.substring(0, at + 1) + and + insideRun(last) + " " + next).replace("اِثْ", "إِثْ");
    }

    /** Digits written apart («9 6 2», the way {@link PhoneNumberHelper} writes a number): one run. */
    private static final Pattern SPACED_DIGITS = p("((?:^|(?<=\\s))و\\s+)?(?<![\\d.,:/٫-])(?:(?<=\\+)\\d(?: \\d)+|\\d(?: \\d){2,})(?!\\d|[ .,:/٫%-]\\d|%)");

    /** The digits of a code after its name («رمز التحقق 4829»), written apart so that a number voice says them one by one. */
    static String codesApart(String text) {
        final boolean codes = PronunciationRules.on(PronunciationRules.CODES);
        String t = sub(CODE, text, m -> {
            if (CODE_WORD.matcher(m.group(1)).find()) {       // the way chosen for telephone numbers is not that of codes
                String[] sent = codes ? null : PhoneNumberHelper.longAsSent(toAsciiDigits(m.group(2)));
                return codes ? m.group(1) + apart(m.group(2)) : sent != null ? m.group(1) + String.join("، ", sent) : m.group();
            }
            return m.group(1) + groupsApart(m.group(2), !m.group(1).contains("الحساب"));
        });
        if (PhoneNumberHelper.STYLE_DIGITS.equals(PronunciationRules.choice(PhoneNumberHelper.PREF_STYLE))) {
            return t;
        }
        // The way chosen for phone numbers and codes holds for those too that begin with no 0 and no +
        String numbers = sub(PHONE_ALONE, t, m -> ROUND_NUMBER.matcher(m.group()).matches() ? m.group()
                : groupsApart(m.group(), isPhone(t, m.start())));
        return PhoneNumberHelper.STYLE_PAIRS.equals(PronunciationRules.choice(PhoneNumberHelper.PREF_STYLE))
                ? sub(NUMBER_OF, numbers, m -> m.group(1) + groupsApart(m.group(2), false)) : numbers;
    }

    /** 8 to 40 digits that count nothing: no Arabic word after them, unless one before says what they are. */
    private static final Pattern PHONE_ALONE = p("(?<![\\d.,:/٫\\p{L}+*#-])(?<!\\d )[1-9١-٩]\\d{7,39}(?![\\d*#]|[.,:/٫-]\\d| \\d|\\s*[%$€]|\\s*[\u0621-\u064A])"
            + "|(?<=(?:رقم|الرقم|رقمي|رقمه|رقمها|على|واتساب|الهوية|الوطني|الحساب|البطاقة|الجواز|الشحنة|الطلب|الفاتورة|المرجع|التسلسلي|السجل) )[1-9١-٩]\\d{7,39}(?![\\d*#]|[.,:/٫-]\\d| \\d|\\s*[%$€])");

    /** «رقم الطلب 48291»: 4 to 7 digits that are the number of something, which are a code and count nothing. */
    private static final Pattern NUMBER_OF = p("((?<![\u0621-\u064A])(?:ال)?رقم (?:ال[\u0621-\u064A]+ ){1,2}(?:هو |هي )?:? ?)(\\d{4,7})(?![\\d]|[.,:/٫-]\\d| \\d)");

    private static String apart(String digits) {
        return RegexCache.of("(?<=\\d)(?=\\d)").matcher(NON_DIGIT.matcher(toAsciiDigits(digits)).replaceAll("")).replaceAll(" ");
    }

    private static String groupsApart(String number, boolean phone) {
        String[] groups = PhoneNumberHelper.groupsOf(toAsciiDigits(number), phone);
        return groups == null ? apart(number) : String.join("، ", groups);
    }

    private static final String[] U_M = {"صفر", "واحد", "اثنان", "ثلاثة", "أربعة", "خمسة", "ستة", "سبعة", "ثمانية", "تسعة", "عشرة"};
    private static final String[] U_F = {"صفر", "واحدة", "اثنتان", "ثلاث", "أربع", "خمس", "ست", "سبع", "ثماني", "تسع", "عشر"};
    private static final String[] TENS = {"", "", "عشرون", "ثلاثون", "أربعون", "خمسون", "ستون", "سبعون", "ثمانون", "تسعون"};
    private static final Set<String> TENS_VALUES = new HashSet<>(Arrays.asList(TENS).subList(2, 10));
    private static final String[] HUND = {"", "مئة", "مئتان", "ثلاثمئة", "أربعمئة", "خمسمئة", "ستمئة", "سبعمئة", "ثمانمئة", "تسعمئة"};
    private static final long[] SCALE_SIZE = {1_000_000_000_000L, 1_000_000_000L, 1_000_000L, 1_000L};
    private static final String[][] SCALE_WORDS = {
            {"تريليون", "تريليونان", "تريليونات", "تريليونا"},
            {"مليار", "ملياران", "مليارات", "مليارا"},
            {"مليون", "مليونان", "ملايين", "مليونا"},
            {"ألف", "ألفان", "آلاف", "ألفا"}};

    private static String below100(int n, boolean fem) {
        if (n <= 10) {
            return (fem ? U_F : U_M)[n];
        }
        if (n < 20) {
            int u = n - 10;
            if (u == 1) {
                return fem ? "إحدى عشرة" : "أحد عشر";
            }
            if (u == 2) {
                return fem ? "اثنتا عشرة" : "اثنا عشر";
            }
            return fem ? U_F[u] + " عشرة" : U_M[u] + " عشر";
        }
        int t = n / 10;
        int u = n % 10;
        if (u == 0) {
            return TENS[t];
        }
        String unit = u == 1 ? (fem ? "إحدى" : "واحد") : (fem ? U_F : U_M)[u];
        return unit + " و" + TENS[t];
    }

    private static String below1000(int n, boolean fem) {
        int h = n / 100;
        int r = n % 100;
        List<String> parts = new ArrayList<>(2);
        if (h != 0) {
            parts.add(HUND[h]);
        }
        if (r != 0 || h == 0) {
            parts.add(below100(r, fem));
        }
        return String.join(" و", parts);
    }

    /** _ar_cardinal: fem, the counted noun is feminine (the last group only); gen, genitive/accusative forms. */
    static String arCardinal(long n, boolean fem, boolean gen) {
        if (n == 0) {
            return "صفر";
        }
        boolean neg = n < 0;
        n = Math.abs(n);
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < SCALE_SIZE.length; i++) {
            long m = n / SCALE_SIZE[i];
            n = n % SCALE_SIZE[i];
            if (m == 0) {
                continue;
            }
            String[] w = SCALE_WORDS[i];
            if (m == 1) {
                parts.add(w[0]);
            } else if (m == 2) {
                parts.add(w[1]);
            } else {
                long r = m % 100;
                String word = 3 <= r && r <= 10 ? w[2] : (r >= 11 ? w[3] : w[0]);
                parts.add(below1000((int) m, false) + " " + word);
            }
        }
        if (n != 0) {
            parts.add(below1000((int) n, fem));
        }
        String out = String.join(" و", parts);
        if (gen) {
            out = genitive(out);
        }
        return neg ? "سالب " + out : out;
    }

    private static final Map<String, String> GEN_REP = new HashMap<>();

    static {
        String[][] r = {{"اثنان", "اثنين"}, {"اثنتان", "اثنتين"}, {"اثنا", "اثني"}, {"اثنتا", "اثنتي"}, {"مئتان", "مئتين"},
                {"ألفان", "ألفين"}, {"مليونان", "مليونين"}, {"ملياران", "مليارين"}, {"تريليونان", "تريليونين"}};
        for (String[] kv : r) {
            GEN_REP.put(kv[0], kv[1]);
        }
    }

    private static String genitive(String s) {
        String[] w = s.split(" ", -1);
        List<String> out = new ArrayList<>(w.length);
        for (String x : w) {
            boolean waw = x.startsWith("و") && (GEN_REP.containsKey(x.substring(1)) || TENS_VALUES.contains(x.substring(1)));
            String pre = waw ? "و" : "";
            String core = x.substring(pre.length());
            if (GEN_REP.containsKey(core)) {
                core = GEN_REP.get(core);
            } else if (TENS_VALUES.contains(core)) {
                core = core.substring(0, core.length() - 2) + "ين";
            }
            out.add(pre + core);
        }
        return String.join(" ", out);
    }

    private static final Set<String> MASC_AT = words("ملفات حسابات مطارات فيديوهات مستشفيات حيوانات مشروعات منتجات مسلسلات "
            + "مليارات مستويات سجلات مجلدات مؤتمرات مكونات محركات متغيرات مخططات قطارات جنيهات دولارات "
            + "كيلومترات سنتيمترات مترات بايتات ميغابايتات جيجابايتات ميجابايتات تيرابايتات مقررات "
            + "مليمترات كيلوغرامات غرامات مليلترات لترات "
            + "مهرجانات معسكرات مختبرات مسدسات موتورات تلفزيونات تليفونات باصات أوتوبيسات بنطلونات "
            + "إعلانات حمامات نباتات ملحقات مرفقات مقترحات مواعيد");
    private static final Set<String> FEM_BROKEN = words("دقائق رسائل مدن دول نساء ليال ليالي جوائز وسائل قصص صور غرف نقاط "
            + "قطع مدارس قرى سور أعين أيد أرجل حروب شمس أنفس نفوس أرض أراض أراضي طرق مرات سنين "
            + "شقق نتائج أشجار مواد نوافذ سفن قوائم أغان أغاني أمهات قصائد جرائد صحف وظائف مزارع نسخ حصص فرص تجارب قضايا هدايا زوايا ضحايا خلايا مزايا وصايا "
            + "قطط أوراق ثمار أزهار معارك أفكار مشاكل قنابل مناطق عواصم مراحل مسائل ألعاب لعب علب جمل أسر أمم مهام فواصل عيون فتيات نظارات وثائق أسنان آذان أصابع "
            + "شبكات أدوات قلاع لوائح حقن جرع فقرات خطط غيوم بيوض دور عجائب مصائب روايات ساحات "
            + "حقائب جزر ذخائر ركائز فرائض شرائح خرائط حدائق كنائس بطاقات نجوم ثوان ثواني نواح نواحي");

    private static Set<String> words(String s) {
        return new HashSet<>(Arrays.asList(s.trim().split("\\s+")));
    }

    private static final Pattern NOUN_MARKS = p("[\u064B-\u0652\u0640]");
    private static final Pattern NOUN_VERBAL = p("^(?:است|ا.ت)");

    private static final Pattern VERBAL_MASC = p("^(?:إ..ا.ات|إ..اءات|ان..ا.ات|ات.ا.ات)$");
    private static final Pattern VERBAL_FEM = p("^(?:إ.ا.ات|است.ا.ات)$");

    /** _noun_gender: whether the noun counted by n is feminine. */
    static boolean nounGender(String word, long n) {
        String w = NOUN_MARKS.matcher(word == null ? "" : word).replaceAll("");
        if (w.startsWith("بال") || w.startsWith("لل") || YEAR_OF.contains(w)) {
            return false;                               // «85 بالمئة»: not the noun the number counts
        }
        if (w.startsWith("ال")) {
            w = w.substring(2);
        }
        boolean few = n % 100 >= 3 && n % 100 <= 10;
        if (!few && CountedNouns.isSingular(w)) {
            return CountedNouns.isFeminineSingular(w);  // 44 أسرة (a family), and not the plural of سرير
        }
        char known = CountedNouns.genderOfPlural(w);
        if (known != 0) {
            return known == 'f';
        }
        if (w.isEmpty() || MASC_AT.contains(w)) {
            return false;
        }
        if (FEM_BROKEN.contains(w)) {
            return true;
        }
        if (w.endsWith("ات") && w.length() > 3) {
            if (w.endsWith("يات")) {
                return true;                            // اتفاقيات, احتفاليات: of a noun in ية
            }
            if (VERBAL_FEM.matcher(w).find()) {
                return true;                            // إضافات, استشارات: إضافة, استشارة
            }
            if (VERBAL_MASC.matcher(w).find()) {
                return false;                           // إعلانات, انفجارات, اتصالات: إعلان, انفجار, اتصال
            }
            if ((w.startsWith("ت") && w.length() >= 7) || NOUN_VERBAL.matcher(w).find()) {
                return false;
            }
            return true;
        }
        long r = n % 100;
        if (w.endsWith("ة")) {
            return !(3 <= r && r <= 10);
        }
        return false;
    }

    private static final Map<String, String> SINGULAR = new HashMap<>();

    static {
        String[] kv = {"رسائل", "رسالة", "دقائق", "دقيقة", "ساعات", "ساعة", "أيام", "يوم", "ايام", "يوم", "أسابيع", "أسبوع",
                "أشهر", "شهر", "شهور", "شهر", "سنوات", "سنة", "سنين", "سنة", "مكالمات", "مكالمة", "ملفات", "ملف",
                "صور", "صورة", "مرات", "مرة", "نقاط", "نقطة", "ثوان", "ثانية", "ثواني", "ثانية", "تعليقات", "تعليق",
                "إشعارات", "إشعار", "طلبات", "طلب", "مشاركات", "مشاركة", "أشخاص", "شخص", "أعضاء", "عضو",
                "متابعين", "متابع", "مقاطع", "مقطع", "تحديثات", "تحديث", "رسالات", "رسالة", "صفحات", "صفحة",
                "كلمات", "كلمة", "أحرف", "حرف", "حروف", "حرف", "عناصر", "عنصر", "مجلدات", "مجلد", "تطبيقات", "تطبيق",
                "جهات", "جهة", "محادثات", "محادثة", "مجموعات", "مجموعة", "قنوات", "قناة", "فيديوهات", "فيديو",
                "دقيقتان", "دقيقة", "ساعتان", "ساعة", "يومان", "يوم", "أجهزة", "جهاز", "طلاب", "طالب", "نجوم", "نجمة"};
        for (int i = 0; i < kv.length; i += 2) {
            SINGULAR.put(kv[i], kv[i + 1]);
        }
    }

    private static final Set<String> FEM_SING = words("شمس أرض نفس عين يد حرب دار ريح نار بنت أخت أم أذن سن كأس بئر");
    // Fasih Android: «يساوي» (from =) is never a counted noun (1+1=2 was «زائد يساوي واحد اثنان»)
    private static final Set<String> COUNT_STOP = words("ونصف وربع وثلث وثلثان وثلاثة من إلى الى في على عن أو او و ثم مع بين حتى ـ نقطة فاصلة زائد ناقص ضرب على قسمة بالمئة بالمائة مقابل لكل كل فقط "
            + "غير سوى في المئة ألف آلاف مليون ملايين مليار مليارات صفر يساوي أس أُس");
    // Fasih Android: after the math words the number takes the oblique form (زائد اثنين، يساوي اثني عشر)
    private static final Set<String> GEN_BEFORE = words("في من إلى الى على عن حتى منذ مذ بعد قبل خلال حوالي حوالى نحو لمدة مدة "
            + "عام سنة العام السنة بين أكثر أقل أي كل بحوالي بنحو وفي ومن وإلى وعلى وعن وبعد وقبل وخلال وحوالي "
            + "فمن ففي لكل بكل يساوي زائد ناقص ضرب قسمة "
            // Fasih Android: nouns and adverbs said together with their number
            + "مدى غضون حدود بحدود ضد أصل نصف ربع ثلث ضعف مجموع إجمالي عامي سنتي أفضل أكبر أصغر أعلى أدنى أسرع أول آخر ضمن دون فوق تحت طيلة طوال قرابة زهاء");

    /** وسنة after a number (عام 2026 وسنة 1990): the conjunction starts a new phrase, the word is not counted. */
    private static boolean startsNewPhrase(String word) {
        String w = NOUN_MARKS.matcher(word == null ? "" : word).replaceAll("");
        if (w.length() < 3 || (w.charAt(0) != 'و' && w.charAt(0) != 'ف')) {
            return false;
        }
        String rest = w.substring(1);
        if (SINGULAR.containsKey(w) || SINGULAR.containsValue(w) || FEM_SING.contains(w) || MASC_COUNTED.contains(w)) {
            return false;
        }
        return GEN_BEFORE.contains(rest) || SINGULAR.containsKey(rest) || SINGULAR.containsValue(rest) || FEM_SING.contains(rest)
                || MASC_COUNTED.contains(rest) || rest.startsWith("ال");
    }

    /** GEN_BEFORE, also with و or ف attached (وسنة، فعام): the conjunction does not hide the word. */
    /** القانون رقم 5 لسنة 2020: ألفين وعشرين. */
    static final Set<String> YEAR_OF = words("لسنة لعام بسنة بعام كسنة كعام ولسنة ولعام وبسنة وبعام للعام للسنة بالعام بالسنة");

    static boolean isGenBefore(String w) {
        if (w == null || w.isEmpty()) {
            return false;
        }
        if (GEN_BEFORE.contains(w)) {
            return true;
        }
        return w.length() > 2 && (w.charAt(0) == 'و' || w.charAt(0) == 'ف') && GEN_BEFORE.contains(w.substring(1)) || YEAR_OF.contains(w);
    }

    // A noun already in the dual after 2 (2 رسالتان, as WhatsApp writes it) is not made dual again
    private static final Set<String> NOT_DUAL = words("بستان فستان كتان سلطان شيطان بركان عنوان إنسان ديوان ميدان لسان "
            + "مكان زمان بيان سكان أمان إيمان ميزان حيوان عدوان طوفان إحسان برهان فنان عثمان سليمان رمضان شعبان لبنان عمان "
            + "بنيان دين طين تين سنين مسكين ياسمين بساتين سكين تنين قانون يقين حين عجين تخمين جنين سجين");
    private static final Set<String> MASC_COUNTED = words("كتاب ملف يوم شهر عام أسبوع تعليق إشعار طلب منشور مقطع فيديو "
            + "رابط تحديث خطأ تطبيق جهاز حساب مستخدم عضو شخص صديق مجلد برنامج سطر حرف رقم اتصال موعد درس سؤال جواب رد "
            + "متابع مشترك ألبوم مرفق");

    private static boolean isDual(String w) {
        if (NOT_DUAL.contains(w) || w.length() < 4) {
            return false;
        }
        if ((w.endsWith("تان") || w.endsWith("تين")) && w.length() >= 5) {
            return true;
        }
        if (w.endsWith("انان") || w.endsWith("ينين") || w.endsWith("انين") || w.endsWith("ينان")) {
            return true;
        }
        if (w.endsWith("ان") || w.endsWith("ين")) {
            String stem = w.substring(0, w.length() - 2);
            return SINGULAR.containsValue(stem) || FEM_SING.contains(stem) || MASC_COUNTED.contains(stem);
        }
        return false;
    }

    /** The dual of a noun that is counted (رسالتان، يومين), and not a word that only ends like one (روتين، سنين). */
    static boolean isDualOfCounted(String w) {
        if (!isDual(w)) {
            return false;
        }
        String stem = w.substring(0, w.length() - 2);
        String one = stem.endsWith("ت") ? stem.substring(0, stem.length() - 1) + "ة" : stem;
        return isSingular(one) || isSingular(stem) || SINGULAR.containsKey(stem.endsWith("ت") ? stem.substring(0, stem.length() - 1) + "ات" : stem + "ات");
    }

    private static boolean isSingular(String w) {
        return SINGULAR.containsValue(w) || FEM_SING.contains(w) || MASC_COUNTED.contains(w) || TAMYIZ_NOUNS.contains(w);
    }

    /** Whether {@code w} is known as a counted noun: a plural after 3 to 10 ({@code few}), else a singular (رسالة، يوما). */
    static boolean isCounted(String w, boolean few) {
        if (few) {
            return SINGULAR.containsKey(w) && !isDual(w) || FEM_BROKEN.contains(w) || MASC_AT.contains(w) || w.length() > 4 && w.endsWith("ات");
        }
        return isSingular(w) || w.length() > 3 && w.endsWith("ا") && isSingular(w.substring(0, w.length() - 1));
    }

    /** 1 رسالة واحدة / 1 رسالة جديدة واحدة: «واحد» is already written within the next two words. */
    private static final Pattern ONE_ALREADY = p("^(?:\\s+[\u0621-\u064A\u064B-\u0652]+)?\\s+(?:واحد|واحدة|واحدٌ|واحدةٌ)(?![\u0621-\u064A])");

    private static final String[] ORD_M = {"", "الأول", "الثاني", "الثالث", "الرابع", "الخامس", "السادس", "السابع", "الثامن", "التاسع", "العاشر"};
    private static final String[] ORD_F = {"", "الأولى", "الثانية", "الثالثة", "الرابعة", "الخامسة", "السادسة", "السابعة", "الثامنة", "التاسعة", "العاشرة"};

    /** _ordinal_def: الأول ... التاسع والتسعون (definite), otherwise ال + cardinal. */
    static String ordinalDef(long n, boolean fem) {
        String[] tbl = fem ? ORD_F : ORD_M;
        if (1 <= n && n <= 10) {
            return tbl[(int) n];
        }
        if (n < 20) {
            if (n == 11) {
                return fem ? "الحادية عشرة" : "الحادي عشر";
            }
            // (Python's negative index: 0 takes the table's second entry)
            String u = n >= 12 ? tbl[(int) n - 10] : tbl[(int) n + 1];
            return u + (fem ? " عشرة" : " عشر");
        }
        if (n < 100) {
            int t = (int) n / 10;
            int u = (int) n % 10;
            String tens = "ال" + TENS[t];
            if (u == 0) {
                return tens;
            }
            String unit = u == 1 ? (fem ? "الحادية" : "الحادي") : tbl[u];
            return unit + " و" + tens;
        }
        if (n == 100) {
            return "المئة";
        }
        return "ال" + arCardinal(n, false, false);
    }

    private static final Pattern GEN_AT = p("([\u0621-\u064A]+)\\s*$");

    private static boolean genAt(String t, int start) {
        Matcher m = GEN_AT.matcher(t.substring(0, start));
        return m.find() && isGenBefore(m.group(1));
    }

    /**
     * Fasih Android: an amount of money is also genitive after a preposition joined to its number (ب2 د.أ،
     * لـ5 دنانير، وب20): بدينارين أردنيين. The conjunction و/ف alone does not make it genitive.
     */
    private static boolean amountGenAt(String t, int start) {
        if (genAt(t, start)) {
            return true;
        }
        int i = start - 1;
        while (i >= 0 && t.charAt(i) == '\u0640') {
            i--;                                    // بـ5
        }
        if (i < 0 || "بلك".indexOf(t.charAt(i)) < 0) {
            return false;
        }
        int j = i - 1;
        if (j >= 0 && "وف".indexOf(t.charAt(j)) >= 0) {
            j--;                                    // وب5، فل5
        }
        return j < 0 || !isArabicLetter(t.charAt(j));
    }

    private static String cardinal(String n, boolean fem, boolean gen) {
        try {
            return arCardinal(lnum(n), fem, gen);
        } catch (RuntimeException | StackOverflowError e) {
            return n;
        }
    }

    private static String cardinal(String n) {
        return cardinal(n, false, false);
    }

    private static final String[] MONTHS = {"", "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو", "يوليو", "أغسطس", "سبتمبر",
            "أكتوبر", "نوفمبر", "ديسمبر"};
    private static final String[] HIJRI_MONTHS = {"", "محرم", "صفر", "ربيع الأول", "ربيع الآخر", "جمادى الأولى", "جمادى الآخرة",
            "رجب", "شعبان", "رمضان", "شوال", "ذو القعدة", "ذو الحجة"};

    private static final LinkedHashMap<String, String> CURRENCY = new LinkedHashMap<>();

    static {
        String[] kv = {"$", "دولار", "USD", "دولار", "£", "جنيه إسترليني", "GBP", "جنيه", "€", "يورو", "EUR", "يورو", "¥", "ين",
                "ر.س", "ريال سعودي", "ريال", "ريال", "SAR", "ريال", "د.إ", "درهم إماراتي", "درهم", "درهم", "AED", "درهم",
                "ج.م", "جنيه مصري", "د.ك", "دينار كويتي", "د.ع", "دينار عراقي", "ل.ل", "ليرة لبنانية", "ل.س", "ليرة سورية",
                "د.أ", "دينار أردني", "ر.ق", "ريال قطري", "د.ب", "دينار بحريني", "ر.ع", "ريال عماني",
                // Fasih Android: the Maghreb currencies the table lacked
                "د.ج", "دينار جزائري", "د.م", "درهم مغربي", "د.ت", "دينار تونسي", "د.ل", "دينار ليبي",
                // the currencies divided into a thousand, named in words: 85.250 دينار أردني is dinars and fils
                "دينار أردني", "دينار أردني", "دينار اردني", "دينار أردني", "دينار كويتي", "دينار كويتي",
                "دينار بحريني", "دينار بحريني", "دينار تونسي", "دينار تونسي", "دينار ليبي", "دينار ليبي",
                "ريال عماني", "ريال عماني",
                // the other currencies named in words, so that 5 دولار is خمسة دولارات and 5 ليرة سورية خمس ليرات سورية
                "دولار", "دولار", "دينار", "دينار", "جنيه", "جنيه", "ليرة", "ليرة", "شيكل", "شيكل",
                // add-on 2.23: the euro written as a word too (2.50 يورو is two euros and fifty cents)
                "يورو", "يورو",
                "دولار أمريكي", "دولار أمريكي", "دولار أميركي", "دولار أمريكي", "دولار امريكي", "دولار أمريكي",
                "دولار كندي", "دولار كندي", "دولار أسترالي", "دولار أسترالي", "دولار استرالي", "دولار أسترالي",
                "جنيه مصري", "جنيه مصري", "جنيه سوداني", "جنيه سوداني", "جنيه إسترليني", "جنيه إسترليني",
                "جنيه استرليني", "جنيه إسترليني", "ريال سعودي", "ريال سعودي", "ريال قطري", "ريال قطري",
                "ريال يمني", "ريال يمني", "درهم إماراتي", "درهم إماراتي", "درهم اماراتي", "درهم إماراتي",
                "درهم مغربي", "درهم مغربي", "دينار عراقي", "دينار عراقي", "دينار جزائري", "دينار جزائري",
                "ليرة سورية", "ليرة سورية", "ليرة لبنانية", "ليرة لبنانية", "ليرة تركية", "ليرة تركية",
                // a plural written after the number (5 ريالات) is read with its singular, so it agrees
                "ريالات", "ريال", "دراهم", "درهم", "دولارات", "دولار", "دنانير", "دينار", "جنيهات", "جنيه",
                "ليرات", "ليرة", "شواقل", "شيكل",
                // Fasih Android: the signs that had a name alone but were dropped beside an amount (₪50 was «خمسون»)
                "\u20AA", "شيكل", "\uFDFC", "ريال", "\u20C1", "ريال سعودي", "\u20BA", "ليرة تركية", "\u20B9", "روبية", "\u20BD", "روبل",
                "\u20BF", "بيتكوين", "\u00A2", "سنت"};
        for (int i = 0; i < kv.length; i += 2) {
            CURRENCY.put(kv[i], kv[i + 1]);
        }
    }

    private static final LinkedHashMap<String, String> SYMBOLS = new LinkedHashMap<>();

    static {
        String[] kv = {"&", "و", "@", "آت", "#", "رقم", "%", "بالمئة", "\u066a", "بالمئة", "‰", "بالألف", "+", "زائد", "=", "يساوي", "≠", "لا يساوي",
                "<", "أصغر من", ">", "أكبر من", "≤", "أصغر أو يساوي", "≥", "أكبر أو يساوي", "±", "زائد أو ناقص", "×", "ضرب",
                "÷", "قسمة", "√", "جذر", "∞", "ما لا نهاية", "π", "باي", "°", "درجة", "µ", "ميكرو", "©", "حقوق النشر",
                "®", "علامة مسجلة", "™", "علامة تجارية", "§", "فقرة", "†", "خنجر", "•", "،", "◦", "،", "▪", "،",
                "★", "نجمة", "☆", "نجمة", "→", "يؤدي إلى", "←", "من", "↔", "ذهابا وإيابا", "⇒", "إذن"};
        for (int i = 0; i < kv.length; i += 2) {
            SYMBOLS.put(kv[i], kv[i + 1]);
        }
    }

    private static final String[][] ABBREV = {{"أ.د.", "الأستاذ الدكتور"}, {"أ.د", "الأستاذ الدكتور"}, {"ص.ب", "صندوق بريد"}, {"ق.م", "قبل الميلاد"},
            {"ب.م", "بعد الميلاد"}, {"إلخ", "إلى آخره"}, {"ا.هـ", "انتهى"}, {"د.", "الدكتور"}, {"م.", "المهندس"}, {"أ.", "الأستاذ"},
            {"ت.", "توفي"}, {"ولد.", "ولد"}};

    private static final Pattern DATE_NAMED;
    /** 12 و13 مايو، من 5 إلى 12 مايو: the first day is one too. */
    private static final Pattern DAYS_OF_MONTH;
    // Fasih Android: also with و ف ب ل ك attached before it (و31/12/2025)
    private static final Pattern DATE_NUMERIC = p("(?:\\b|(?<=^[وفبلك])|(?<=[^\u0621-\u064A\\d_][وفبلك]))(\\d{1,2})[/\\-](\\d{1,2})[/\\-](\\d{2,4})\\b");
    private static final Pattern DATE_HIJRI = p("(?<![\\d/\\-])(\\d{1,2})[/\\-](\\d{1,2})[/\\-](\\d{3,4})\\s*(?:هجرية|هجريا|هجري|هـ|ه)(?![\u0621-\u064A])");
    private static final Pattern WAW_BEFORE = p("(?:^|[^\u0621-\u064A])و\\s*$");
    private static final Pattern GEN_TENS = p("(?<=ال(?:عشر|ثلاث|أربع|خمس|ست|سبع|ثمان|تسع))ون(?![\u0621-\u064A])");

    /** The day of a date after a preposition (في 31/12/2025): الحادي والثلاثين. */
    private static String ordinalDay(int d, boolean gen) {
        String o = ordinalDef(d, false);
        return gen ? GEN_TENS.matcher(o).replaceAll("ين") : o;
    }

    static {
        TreeSet<String> names = new TreeSet<>((a, b) -> a.length() != b.length() ? b.length() - a.length() : a.compareTo(b));
        names.addAll(Arrays.asList(MONTHS).subList(1, 13));
        names.addAll(Arrays.asList(HIJRI_MONTHS).subList(1, 13));
        names.addAll(Arrays.asList("أبريل", "ابريل", "إبريل", "اغسطس", "اكتوبر", "أيار", "حزيران", "تموز", "آب", "أيلول",
                "تشرين الأول", "تشرين الثاني", "كانون الأول", "كانون الثاني", "شباط", "آذار", "نيسان",
                "جانفي", "فيفري", "أفريل", "ماي", "جوان", "جويلية", "أوت"));
        StringBuilder alt = new StringBuilder();
        for (String n : names) {
            if (alt.length() > 0) {
                alt.append('|');
            }
            alt.append(Pattern.quote(n));
        }
        // the dictionary has already vowelled ذو الحجة and ذو القعدة
        alt.append("|ذ[وي\u064B-\u0652]*\\s+[\u0627\u0671]ل[\u064B-\u0652]*(?:ح[\u064B-\u0652]*ج[\u064B-\u0652]*ة|ق[\u064B-\u0652]*ع[\u064B-\u0652]*د[\u064B-\u0652]*ة)[\u064B-\u0652]*");
        DAYS_OF_MONTH = p("((?:(?<![\u0621-\u064A])[وف]?(?:من|بين|في|أيام|يومي|بتاريخ|خلال)\\s+)?)(?<![\\d.,:/-])(\\d{1,2})(\\s+(?:إلى|الى|حتى|أو)\\s+|\\s*(?:،\\s*)?و\\s*)(\\d{1,2})(\\s+(?:" + alt + ")(?![\u0621-\u064A]))");
        DATE_NAMED = p("(?<!\\d)(\\d{1,2})\\s+(" + alt + ")(?![\u0621-\u064A])(?:\\s+(\\d{3,4})(?!\\d))?");
    }

    /** A Hijri month after «من»: ذي الحجة; صَفَر with its vowels, or it is read as the number zero. */
    private static String monthSaid(String month) {
        return month.equals("صفر") ? "صَفَر" : month.startsWith("ذ") ? "ذِي" + month.substring(month.indexOf(' ')) : month;
    }

    private static String xDates(String t) {
        // the case of the day: after a preposition the oblique form; after «و» the case of the date before it
        final boolean[] lastGen = {false};
        final String dsrc = t;
        t = sub(DAYS_OF_MONTH, t, m -> {
            int d = num(m.group(2));
            int e = num(m.group(4));
            return 1 <= d && d <= 31 && 1 <= e && e <= 31 && (m.group(3).trim().startsWith("إلى") ? d < e : d != e)
                    ? m.group(1) + ordinalDay(d, !m.group(1).trim().isEmpty() || genAt(dsrc, m.start(2))) + m.group(3) + m.group(4) + m.group(5) : m.group();
        });
        final String s1 = t;
        t = sub(DATE_NAMED, t, m -> {
            int d = num(m.group(1));
            if (!(1 <= d && d <= 31)) {
                return m.group();
            }
            boolean gen = dateGen(s1, m.start(), lastGen);
            return ordinalDay(d, gen) + " من " + monthSaid(m.group(2)) + (m.group(3) != null ? " " + cardinal(m.group(3), false, true) : "");
        });
        // Fasih 3.1: a Hijri date in numbers (15/9/1447هـ) names a Hijri month: it was «الخامس عشر من سبتمبر»
        final String s3 = t;
        t = sub(DATE_HIJRI, t, m -> {
            int d = num(m.group(1));
            int mo = num(m.group(2));
            if (!(1 <= d && d <= 30 && 1 <= mo && mo <= 12)) {
                return m.group();
            }
            return ordinalDay(d, dateGen(s3, m.start(), lastGen)) + " من " + monthSaid(HIJRI_MONTHS[mo]) + " "
                    + cardinal(m.group(3), false, true) + " هجري";
        });
        final String s2 = t;
        return sub(DATE_NUMERIC, t, m -> {
            if (numericDate(m, false) == null) {
                return m.group();
            }
            return numericDate(m, dateGen(s2, m.start(), lastGen));
        });
    }

    /** A matched d/m/y date in words ("الحادي عشر من ديسمبر ألفين وستة وعشرين"), or null when it is not a date. */
    private static String numericDate(Matcher m, boolean gen) {
        int d = num(m.group(1));
        int mo = num(m.group(2));
        if (1 <= d && d <= 12 && 13 <= mo && mo <= 31 && PronunciationRules.on(PronunciationRules.DATES_US)) {
            int x = d;              // 12/31/2025 can only be month/day: read as 31 December
            d = mo;
            mo = x;
        }
        if (!(1 <= d && d <= 31 && 1 <= mo && mo <= 12)) {
            return null;
        }
        long y = lnum(m.group(3));
        if (y < 100) {
            y += y < 50 ? 2000 : 1900;
        }
        if (d > daysInMonth(mo, y)) {
            return null;            // 31/02/2026 and 29/02/2025 are not dates
        }
        return ordinalDay(d, gen) + " من " + MonthNames.of(mo) + " " + arCardinal(y, false, true) + hijriOf(d, mo, y);
    }

    /**
     * (off unless switched on) the Hijri date after a Gregorian one, by the Umm al-Qura calendar,
     * «الموافق الخامس من رمضان ألف وأربعمئة وسبعة وأربعين هجري». Android 7 and later; nothing on older phones.
     */
    private static String hijriOf(int d, int mo, long y) {
        if (!PronunciationRules.on(PronunciationRules.HIJRI) || android.os.Build.VERSION.SDK_INT < 24 || y < 622 || y > 2200) {
            return "";
        }
        try {
            android.icu.util.GregorianCalendar g = new android.icu.util.GregorianCalendar((int) y, mo - 1, d, 12, 0);
            android.icu.util.IslamicCalendar h = new android.icu.util.IslamicCalendar();
            h.setCalculationType(android.icu.util.IslamicCalendar.CalculationType.ISLAMIC_UMALQURA);
            h.setTimeInMillis(g.getTimeInMillis());
            int hd = h.get(android.icu.util.Calendar.DAY_OF_MONTH);
            int hm = h.get(android.icu.util.Calendar.MONTH) + 1;
            int hy = h.get(android.icu.util.Calendar.YEAR);
            if (hd < 1 || hd > 30 || hm < 1 || hm > 12 || hy < 1) {
                return "";
            }
            return " الموافق " + ordinalDay(hd, false) + " من " + HIJRI_MONTHS[hm] + " " + arCardinal(hy, false, false)
                    + " هجري";
        } catch (Throwable t) {
            return "";
        }
    }

    /** يوم 22/12، بتاريخ 5/3: the day belongs to the word before it (genitive). */
    private static final Pattern DAY_OF = p("(?<![\u0621-\u064A])[\u0648\u0641]?(?:يوم|ليلة|صباح|مساء|فجر|ظهر|عصر|نهار|بتاريخ|تاريخ|حتى|لغاية|لتاريخ|بيوم|ليوم|اعتبارا من)\\s*$");

    /** Whether a day or an hour after {@code before} is genitive: «يوم», «بتاريخ», «في الساعة». */
    static boolean dayOf(String before) {
        String b = RegexCache.of("(?<![\u0621-\u064A])الساعة\\s*$")
                .matcher(RegexCache.of("[\u064B-\u0652\u0640]").matcher(before).replaceAll("")).replaceFirst("");
        return DAY_OF.matcher(b).find() || genAt(b, b.length());
    }

    private static boolean dateGen(String text, int start, boolean[] lastGen) {
        String before = text.substring(0, start);
        boolean gen = WAW_BEFORE.matcher(before).find() ? lastGen[0] : genAt(text, start) || DAY_OF.matcher(before).find();
        lastGen[0] = gen;
        return gen;
    }

    private static final String PERIOD_WORDS = "(?:صباحا|صباحًا|صباحاً|مساء|مساءً|مساءا|ظهرا|ظهرًا|ليلا|ليلًا|فجرا|فجرًا|عصرا|عصرًا|ص|م)(?![\u0621-\u064A])";
    private static final String DUR_WORDS = "(?:فيديو|الفيديو|مقطع|المقطع|صوتية|صوتي|المدة|مدة|الطول|طول|أغنية|الأغنية|حلقة|الحلقة|بودكاست|تسجيل|التسجيل|مكالمة|المكالمة|التشغيل)";
    private static final Pattern CLOCK_BEFORE = p("(?:الساعة|ساعة|في تمام|تمام)\\s*$");
    private static final Pattern TIME = p("(?<![\\d:])(\\d{1,2}):(\\d{2})(?::(\\d{2}))?(?![\\d:])(?:\\s*(" + PERIOD_WORDS + "))?");
    private static final Pattern TIME_JOINED = p("\\s*(?:/|من|of)\\s*");
    private static final Pattern TIME_RANGE_AFTER = p("\\s*(?:إلى|الى|حتى|-|–)\\s*\\d{1,2}:\\d{2}");
    private static final Pattern TIME_RANGE_BETWEEN = p("\\s*(?:إلى|الى|حتى|-|–)\\s*");
    private static final Pattern DUR_CONTEXT = p(DUR_WORDS + "([^\\d\\n.؛;]{0,16})$");
    private static final Pattern DUR_WORD_ONLY = p(DUR_WORDS);
    private static final Pattern MIDA = p("(?:ال)?(?:مدة|طول)");
    private static final Pattern TWO_LETTERS = p("[\u0621-\u064A]{2,}");
    private static final Pattern SAID_HOUR = p("ساعة(?:\\s+\\S+){0,2}\\s*$");
    private static final Pattern BARE_HOUR = p("(?<=الساعة\\s)(\\d{1,2})(?![\\d:.,٫])(\\s*" + PERIOD_WORDS + ")?");

    private static String hourName(int hh) {
        // One o'clock is الساعة الواحدة, not الأولى
        return hh == 1 ? "الواحدة" : ordinalDef(hh, true);
    }

    /** The hour as it is said and its part of the day: «صباحا» before noon and «مساء» from noon on, as ص and م divide it. */
    private static String[] dayPart(int h) {
        return new String[]{String.valueOf(h % 12 == 0 ? 12 : h % 12), h < 12 ? "صباحا" : "مساء"};
    }

    private static String toPhrase(int mi) {
        switch (mi) {
            case 40:
                return "إلا ثلثا";
            case 45:
                return "إلا ربعا";
            case 50:
                return "إلا عشر دقائق";
            case 55:
                return "إلا خمس دقائق";
            default:
                return null;
        }
    }

    private static String period(String given) {
        String g = given.trim();
        return g.equals("ص") ? "صباحا" : g.equals("م") ? "مساء" : g;
    }

    /** ar_textnorm 2.23 written(): the part of the day written after the time, unless the 24-hour value says otherwise (15:30 ص). */
    private static String written(String given, int h, String computed) {
        String g = period(given);
        if ((h >= 13 || h == 0) && (g.startsWith("ص") || g.startsWith("فجر"))) {
            return computed;
        }
        return g;
    }

    private static String dur(int h, int mi, int se) {
        List<String> parts = new ArrayList<>(3);
        int[] ns = {h, mi, se};
        String[][] w = {{"ساعة", "ساعتان", "ساعات", "ساعة"}, {"دقيقة", "دقيقتان", "دقائق", "دقيقة"}, {"ثانية", "ثانيتان", "ثوان", "ثانية"}};
        for (int i = 0; i < 3; i++) {
            int n = ns[i];
            if (n == 1) {
                parts.add(w[i][0]);
            } else if (n == 2) {
                parts.add(w[i][1]);
            } else if (n != 0) {
                parts.add(arCardinal(n, true, false) + " " + (3 <= n && n <= 10 ? w[i][2] : w[i][3]));
            }
        }
        String out = String.join(" و", parts);
        return out.isEmpty() ? "صفر ثانية" : out;
    }

    /**
     * The literal reading (the default): the hour and the minutes as they are written, 18:45 being «السادسة وخمس
     * وأربعون دقيقة مساء». The part of the day is said when the text gives it, for an hour after noon or at noon or
     * midnight, and for a morning hour written with a leading zero (09:15); «الساعة» only when the text has it.
     */
    private static String literalClock(int h, int mi, String hourDigits, String given) {
        String period;
        int hh;
        if (h == 0) {
            hh = 12;
            period = "صباحا";
        } else if (h == 12) {
            hh = 12;
            period = PhoneClock.is24() ? "مساء" : "";      // 12:30 may be of the night
        } else if (h > 12) {
            hh = h - 12;
            period = "مساء";
        } else {
            hh = h;
            period = hourDigits.startsWith("0") || PhoneClock.is24() ? "صباحا" : "";
        }
        if (given != null) {
            period = written(given, h, period);
        }
        String base = hourName(hh);
        if (mi == 1) {
            base += " ودقيقة واحدة";
        } else if (mi == 2) {
            base += " ودقيقتان";
        } else if (mi != 0) {
            base += " و" + arCardinal(mi, true, false) + " " + (3 <= mi && mi <= 10 ? "دقائق" : "دقيقة");
        }
        return period.isEmpty() ? base : base + " " + period;
    }

    private static String clock(int h, int mi, String given, String before) {
        String to = toPhrase(mi);
        String[] dp = dayPart(to != null ? (h + 1) % 24 : h);
        int hh = Integer.parseInt(dp[0]);
        String period = dayPart(h)[1];                    // «الثانية عشرة إلا ربعا مساء» for 23:45: that of the time itself
        if (given != null) {
            period = written(given, h, period);
        }
        boolean said = SAID_HOUR.matcher(before).find();
        String base = (said ? "" : "الساعة ") + hourName(hh);
        if (to != null) {
            base += " " + to;
        } else if (mi == 15) {
            base += " والربع";
        } else if (mi == 20) {
            base += " والثلث";
        } else if (mi == 30) {
            base += " والنصف";
        } else if (mi == 1) {
            base += " ودقيقة";
        } else if (mi == 2) {
            base += " ودقيقتان";
        } else if (mi != 0) {
            base += " و" + arCardinal(mi, true, false) + " " + (3 <= mi && mi <= 10 ? "دقائق" : "دقيقة");
        }
        return base + " " + period;
    }

    private static String xTimes(final String t0, final boolean natural) {
        final int[] lastEnd = {-1};
        final boolean[] lastDur = {false};
        String t = sub(TIME, t0, m -> {
            int h = num(m.group(1));
            int mi = num(m.group(2));
            String se = m.group(3);
            String given = m.group(4);
            String s = t0;
            String before = s.substring(0, m.start());
            final boolean battery = se != null && given == null && h <= 23 && mi <= 59 && num(se) <= 59
                    && clockBeforeBattery(s, m.start(), m.end());
            boolean isClock = given != null || battery || CLOCK_BEFORE.matcher(before).find();
            if (!isClock) {
                boolean joined = lastDur[0] && TIME_JOINED.matcher(lastEnd[0] >= 0 ? s.substring(lastEnd[0], m.start()) : "x").matches();
                boolean range = TIME_RANGE_AFTER.matcher(s.substring(m.end())).lookingAt()
                        || (!lastDur[0] && lastEnd[0] >= 0 && TIME_RANGE_BETWEEN.matcher(s.substring(lastEnd[0], m.start())).matches());
                Matcher ctx = DUR_CONTEXT.matcher(before);
                boolean hasCtx = ctx.find();
                if (!range && (se != null || m.group(1).equals("0") || joined || hasCtx)) {
                    lastEnd[0] = m.end();
                    lastDur[0] = true;
                    if (se != null) {
                        return dur(h, mi, num(se));
                    }
                    if (hasCtx) {
                        String whole = ctx.group();
                        String tail = ctx.group(1);
                        String word = whole.substring(0, whole.length() - tail.length());
                        if (MIDA.matcher(word).lookingAt() && MIDA.matcher(word).matches()
                                && TWO_LETTERS.matcher(tail).find() && !DUR_WORD_ONLY.matcher(tail).find() && h <= 23) {
                            return dur(h, mi, 0);
                        }
                    }
                    return dur(0, h, mi);
                }
            }
            lastEnd[0] = m.end();
            lastDur[0] = false;
            String hourDigits = m.group(1);
            if (h == 24 && mi == 0 && (se == null || num(se) == 0)) {
                h = 0;                  // 24:00 is midnight, read like 00:00
                hourDigits = "00";
            }
            if (!(0 <= h && h <= 23 && 0 <= mi && mi <= 59 && (se == null || num(se) <= 59))) {
                return m.group();
            }
            String out = natural && !battery ? clock(h, mi, given, before) : literalClock(h, mi, hourDigits, given);
            if (given == null && h > 0 && h < 12 && out.endsWith(" صباحا") && dayPartFollows(s, m.end())) {
                out = out.substring(0, out.length() - " صباحا".length());
            }
            if (battery && h > 0 && h < 12 && !PhoneClock.is24() && out.endsWith(" صباحا")) {
                // 09:45:11 may be of the morning or of the evening: nothing in the text says which
                out = out.substring(0, out.lastIndexOf(' '));
            }
            if (se != null && num(se) != 0) {
                int sec = num(se);
                String secs = battery && sec < 3 ? (sec == 1 ? " وثانية" : " وثانيتان") : " و" + arCardinal(sec, true, false) + " " + (3 <= sec && sec <= 10 ? "ثوان" : "ثانية");
                int sp = out.lastIndexOf(' ');
                String last = sp >= 0 ? out.substring(sp + 1) : "";
                boolean hasPeriod = last.equals("صباحا") || last.equals("مساء") || last.equals("ظهرا") || last.equals("ليلا")
                        || (given != null && last.equals(period(given)));
                // 12:00:05 ص: the seconds before the part of the day
                out = hasPeriod ? out.substring(0, sp) + secs + " " + last : out + secs;
            }
            boolean trailingSpace = given != null && !given.isEmpty() && Character.isWhitespace(given.charAt(given.length() - 1));
            return out + (trailingSpace ? " " : "");
        });
        return sub(BARE_HOUR, t, m -> {
            int h = num(m.group(1));
            if (!(0 <= h && h <= 24)) {
                return m.group();
            }
            String gv = g(m, 2).trim();
            // An hour alone says its part of the day when the hour carries one (الساعة 13, الساعة 0), and a
            // written ص that the 24-hour value contradicts gives way to it; 1 to 12 alone stay as written
            String[] dp = dayPart(h % 24);
            int hh = Integer.parseInt(dp[0]);
            String period = dp[1];
            if (1 <= h && h <= 12) {
                hh = h;
                period = "";
            }
            if (!gv.isEmpty()) {
                period = written(gv, h % 24, period);
            }
            return hourName(hh) + (!period.isEmpty() ? " " + period : "");
        });
    }

    // money, percent, math, phone

    private static final List<Object[]> CURRENCY_PATTERNS = new ArrayList<>();

    static {
        List<String> keys = new ArrayList<>(CURRENCY.keySet());
        keys.sort((a, b) -> b.length() - a.length());
        for (String sym : keys) {
            String esym = Pattern.quote(sym);
            // Fasih Android: a dotted symbol (د.ك) is not the start of a word ("5 د.كمال")
            boolean word = sym.indexOf('.') < 0 && isArabicLetter(sym.charAt(0));
            // Fasih Android: a word is not the start of a longer one (5 ريالات, 5 دولارًا); plain دينار may be divided
            // into a hundred or a thousand, so "5.5 دينار" is left to the decimal reading
            String amount = "دينار".equals(CURRENCY.get(sym)) ? "(?<![\\d.,])(\\d+)(?![.,]\\d)" : "(\\d+(?:\\.\\d+)?)";
            if (word) {
                amount = "(?<![$£€¥\u20AA\uFDFC\u20C1\u20BA\u20B9\u20BD\u20BF][\\s\u00A0]{0,2})" + amount;    // €20 دينار: the euro sign keeps its amount
            }
            Pattern post = p(amount + "\\s*" + esym + (sym.indexOf('.') > 0 ? "(?![\u0621-\u064A])"
                    : word ? "(?![\u0621-\u064A\u064B-\u0652\u0640])" : ""));
            Pattern pre = "$£€¥\u20AA\uFDFC\u20C1\u20BA\u20B9\u20BD\u20BF".contains(sym)
                    ? p(esym + "\\s*(\\d++(?:\\.\\d++(?!\\.\\d))?+)(?!\\.\\d)")      // $12.50.75 is no amount
                    // Fasih Android: a dotted symbol before the amount, as banks write it (د.أ 50)
                    : sym.indexOf('.') > 0 ? p("(?<![\u0621-\u064A.])" + esym + "\\s*(\\d+(?:\\.\\d+)?)(?![\\d.,]*\\d)") : null;
            CURRENCY_PATTERNS.add(new Object[]{sym, post, pre});
        }
    }

    /** A currency sign before a number with two dots or more ($12.50.75), which is no amount: the sign has nothing to count. */
    private static final Pattern SIGN_BEFORE_VERSION = p("[$£€¥]\\s*(?=\\d+\\.\\d+\\.\\d)");

    private static String xCurrency(String t) {
        t = SIGN_BEFORE_VERSION.matcher(t).replaceAll("");
        for (Object[] c : CURRENCY_PATTERNS) {
            if (t.indexOf((String) c[0]) < 0) {
                continue;
            }
            final String unit = CURRENCY.get((String) c[0]);
            final String s1 = t;
            t = sub((Pattern) c[1], s1, m -> amountWords(m.group(1), unit, amountGenAt(s1, m.start())));
            if (c[2] != null) {
                final String s2 = t;
                t = sub((Pattern) c[2], s2, m -> amountWords(m.group(1), unit, amountGenAt(s2, m.start())));
            }
        }
        return t;
    }

    /*
     * Fasih Android: the default dictionary reads ر.س، د.ك، د.إ and ج.م only when no amount is next to them; with an
     * amount they come here (5 ر.س is خمسة ريالات سعودية). A symbol whose number another rule read (ص 111 ر.س) is read
     * as the dictionary reads it.
     */
    private static final Pattern LEFT_DICT_SYMBOL = p("(?<![\\u0621-\\u064A\\u064B-\\u0652.])(ر\\.س|د\\.ك|د\\.إ|ج\\.م)\\.?"
            + "(?![\\u0621-\\u064A\\u064B-\\u0652])");
    private static final Map<String, String> DICT_SYMBOL_READING = new HashMap<>();

    static {
        DICT_SYMBOL_READING.put("ر.س", "رِيَال سُعُودِي");
        DICT_SYMBOL_READING.put("د.ك", "دِينَار كُوَيْتِي");
        DICT_SYMBOL_READING.put("د.إ", "دِرْهَم إِمَارَاتِي");
        DICT_SYMBOL_READING.put("ج.م", "جُنَيْه مِصْرِي");
    }

    /**
     * Fasih Android: currencies divided into a thousand (by their Arabic name and by their code): the subunit as
     * singular, plural (3–10), dual nominative, dual genitive, and whether it is feminine.
     */
    private static final Map<String, String[]> SUBUNITS = new HashMap<>();

    static {
        String[] fils = {"فِلْس", "فلوس", "فلسان", "فلسين", ""};
        String[] baisa = {"بيسة", "بيسات", "بيستان", "بيستين", "f"};
        String[] millime = {"مليم", "مليمات", "مليمان", "مليمين", ""};
        String[] dirham = {"درهم", "دراهم", "درهمان", "درهمين", ""};
        for (String k : new String[]{"دينار أردني", "دينار اردني", "دينار كويتي", "دينار بحريني", "دينار عراقي", "JOD", "JD", "KWD", "BHD", "IQD"}) {
            SUBUNITS.put(k, fils);
        }
        SUBUNITS.put("ريال عماني", baisa);
        SUBUNITS.put("OMR", baisa);
        SUBUNITS.put("دينار تونسي", millime);
        SUBUNITS.put("TND", millime);
        SUBUNITS.put("دينار ليبي", dirham);
        SUBUNITS.put("LYD", dirham);
    }

    /** Fasih Android: currencies divided into a hundred, with the same forms: 2.50 $ is دولاران وخمسون سنتًا. */
    private static final Map<String, String[]> CENTS = new HashMap<>();

    static {
        // (Fasih 3.0: the minor unit vowelled, so the diacritizer has nothing to guess: سِنْت, not سَنْت)
        String[] cent = {"سِنْت", "سنتات", "سنتان", "سنتين", ""};
        String[] penny = {"بنس", "بنسات", "بنسان", "بنسين", ""};
        String[] piastre = {"قِرْش", "قروش", "قرشان", "قرشين", ""};
        String[] halala = {"هَلَلَة", "هللات", "هللتان", "هللتين", "f"};
        String[] dirham = {"درهم", "دراهم", "درهمان", "درهمين", ""};
        String[] fils = {"فلس", "فلوس", "فلسان", "فلسين", ""};
        String[] centime = {"سنتيم", "سنتيمات", "سنتيمان", "سنتيمين", ""};
        Object[] kv = {cent, new String[]{"دولار", "دولار أمريكي", "دولار كندي", "دولار أسترالي", "يورو", "USD", "EUR"},
                penny, new String[]{"جنيه إسترليني", "GBP"},
                piastre, new String[]{"جنيه مصري", "جنيه سوداني", "ليرة", "ليرة سورية", "ليرة لبنانية", "ليرة تركية",
                        "EGP", "SDG", "SYP", "LBP", "TRY"},
                halala, new String[]{"ريال سعودي", "SAR"}, dirham, new String[]{"ريال قطري", "QAR"},
                fils, new String[]{"ريال يمني", "درهم إماراتي", "YER", "AED"},
                centime, new String[]{"درهم مغربي", "دينار جزائري", "MAD", "DZD"}};
        for (int i = 0; i < kv.length; i += 2) {
            for (String k : (String[]) kv[i + 1]) {
                CENTS.put(k, (String[]) kv[i]);
            }
        }
    }

    /** The cents of a decimal amount of one or two digits after the point ("2.5" → 50), or -1. */
    private static int cents(String frac) {
        if (frac.length() == 3 && frac.charAt(2) == '0') {
            frac = frac.substring(0, 2);                    // 0.750 ر.س: seventy-five halalas
        }
        if (frac.isEmpty() || frac.length() > 2) {
            return -1;
        }
        return Integer.parseInt((frac + "0").substring(0, 2));
    }

    /** 1 → فلس واحد, 2 → فلسان, 5 → خمسة فلوس, 250 → مئتان وخمسون فلسًا, 500 → خمسمئة فلس. */
    private static String subunitWords(int n, String[] s, boolean gen) {
        boolean fem = !s[4].isEmpty();
        if (n == 1) {
            return s[0] + (fem ? " واحدة" : " واحد");
        }
        if (n == 2) {
            return gen ? s[3] : s[2];
        }
        String words = cardinal(String.valueOf(n), fem, gen);
        int r = n % 100;
        if (3 <= r && r <= 10) {
            return words + " " + s[1];
        }
        if (11 <= r && r <= 99 && PronunciationRules.on(PronunciationRules.TAMYIZ)) {
            return words + " " + accusative(s[0]);
        }
        return words + " " + s[0];
    }

    private static String amountWords(String n, String unit, boolean gen) {
        int dot = n.indexOf('.');
        if (dot > 0 && unit.equals("بيتكوين")) {
            return cardinalDec(n) + " " + unit;             // no minor unit anyone names
        }
        if (dot < 0 && n.length() > 1 && n.charAt(0) == '0' && n.length() <= 12) {
            // 007 د.ك is an amount of seven: it agrees like 7 د.ك
            String bare = RegexCache.of("^0+").matcher(n).replaceFirst("");
            n = bare.isEmpty() ? "0" : bare;
        }
        String[] sub = SUBUNITS.get(unit);
        if (dot > 0 && sub != null) {
            // Fasih Android: 85.250 د.أ is dinars and fils (a thousand to the dinar), not "فاصلة"
            String whole = n.substring(0, dot);
            String frac = n.substring(dot + 1);
            if (frac.length() >= 1 && frac.length() <= 3 && whole.length() <= 9) {
                int fils = Integer.parseInt((frac + "000").substring(0, 3));
                long w = lnum(whole);
                if (fils == 0) {
                    return amountWords(String.valueOf(w), unit, gen);
                }
                String part = subunitWords(fils, sub, gen);
                return w == 0 ? part : amountWords(String.valueOf(w), unit, gen) + " و" + part;
            }
        }
        if (sub == null && dot > 0 && dot <= 3 && n.length() - dot - 1 == 3 && n.charAt(0) != '0' && n.indexOf('.', dot + 1) < 0) {
            // Fasih Android: «ج.م 1.250»: three digits after the point of a currency divided into a hundred are
            // thousands (1250), not "one pound and twenty-five"
            return amountWords(n.substring(0, dot) + n.substring(dot + 1), unit, gen);
        }
        String[] parts = nounParts(unit);
        if (dot >= 0) {
            String whole = n.substring(0, dot);
            String frac = n.substring(dot + 1);
            String[] cent = CENTS.get(unit);
            int c = cent != null && parts != null && !whole.isEmpty() && whole.length() <= 9 ? cents(frac) : -1;
            if (c >= 0) {
                long w = lnum(whole);
                if (c == 0) {
                    return agree(String.valueOf(w), parts, gen);
                }
                String part = subunitWords(c, cent, gen);
                return w == 0 ? part : agree(String.valueOf(w), parts, gen) + " و" + part;
            }
            if (frac.length() > 2 && lnum(frac) != 0) {
                // More digits than the minor unit has ($0.005): read as a decimal, never cut to two
                return cardinalDec(n) + " " + unit;
            }
            if (parts != null && !whole.isEmpty() && whole.length() <= 9) {
                // the whole amount agrees with its currency, as for the codes
                String w = agree(String.valueOf(lnum(whole)), parts, gen);
                if (!frac.isEmpty() && lnum(frac) != 0) {
                    return w + " و" + cardinal((frac + "00").substring(0, 2));
                }
                return w;
            }
            String w = cardinal(whole, false, gen);
            if (!frac.isEmpty() && lnum(frac) != 0) {
                String two = (frac + "00").substring(0, 2);
                return w + " " + unit + " و" + cardinal(two);
            }
            return w + " " + unit;
        }
        if (parts != null && n.length() <= 9 && !(n.length() > 1 && n.charAt(0) == '0')) {
            return agree(n, parts, gen);
        }
        long v = n.length() <= 9 && !(n.length() > 1 && n.charAt(0) == '0') ? lnum(n) % 100 : 0;
        if (11 <= v && v <= 99 && PronunciationRules.on(PronunciationRules.TAMYIZ)) {
            StringBuilder acc = new StringBuilder();
            for (String part : unit.split(" ")) {
                acc.append(acc.length() > 0 ? " " : "").append(accusative(part));
            }
            return cardinal(n, false, gen) + " " + acc;
        }
        return cardinal(n, false, gen) + " " + unit;
    }

    private static final Pattern PERCENT = p("(\\d+(?:\\.\\d+)?)\\s*[%٪]");
    private static final Pattern PERMILLE = p("(\\d+(?:\\.\\d+)?)\\s*‰");

    private static String xPercent(String t) {
        t = sub(PERCENT, t, m -> cardinalDec(m.group(1)) + " بالمئة");
        return sub(PERMILLE, t, m -> cardinalDec(m.group(1)) + " بالألف");
    }

    private static String cardinalDec(String n) {
        int dot = n.indexOf('.');
        if (dot >= 0) {
            String frac = n.substring(dot + 1);
            // One or two digits after the point are read as a number (see ArNorm.fractionWords)
            boolean asNumber = frac.length() >= 1 && frac.length() <= 2 && frac.charAt(0) != '0';
            return cardinal(n.substring(0, dot)) + " فاصلة " + (asNumber ? cardinal(frac) : spellDigits(frac));
        }
        return cardinal(n);
    }

    private static final Pattern MATH_PLUS = p("(?<=\\d)\\s*\\+\\s*(?=\\d)");
    private static final Pattern MATH_MINUS = p("(?<=\\d)\\s*[-−]\\s*(?=\\d)");
    private static final Pattern MATH_TIMES = p("(?<=\\d)\\s*[×x]\\s*(?=\\d)");
    private static final Pattern MATH_DIV = p("(?<=\\d)\\s*÷\\s*(?=\\d)");
    private static final Pattern FRACTION = p("(?<![\\d/])(\\d)/(\\d{1,2})(?![\\d/])");
    private static final Pattern MATH_OVER = p("(?<=\\d)\\s*/\\s*(?=\\d)");
    private static final Pattern MATH_EQ = p("(?<=\\d)\\s*=\\s*");
    private static final Map<String, String> FRACTIONS = new HashMap<>();

    static {
        String[] kv = {"1/2", "نصف", "1/3", "ثلث", "2/3", "ثلثان", "1/4", "ربع", "3/4", "ثلاثة أرباع", "1/5", "خمس", "1/8", "ثمن", "1/10", "عشر"};
        for (int i = 0; i < kv.length; i += 2) {
            FRACTIONS.put(kv[i], kv[i + 1]);
        }
    }

    private static String fraction(Matcher m) {
        String w = FRACTIONS.get(num(m.group(1)) + "/" + num(m.group(2)));
        return w != null ? w : m.group();
    }

    // before Latin text is set aside

    private static final Pattern DEG_LATIN = p("(\\d)\\s*(?:°\\s*([CF])|([℃℉]))(?![A-Za-z])");
    private static final String CODES = "JOD|JD|USD|EUR|GBP|SAR|AED|EGP|KWD|QAR|BHD|OMR|IQD|LBP|SYP|TRY|MAD|TND|DZD|LYD|YER|SDG|ILS|NIS";
    /** An amount, also grouped in thousands with commas (1,250.750). */
    private static final String AMOUNT = "(\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?)";
    private static final Pattern CODE_AFTER = p("(?<![\\d.,])" + AMOUNT + "\\s?(" + CODES + ")(?![A-Za-z])");
    private static final Pattern CODE_BEFORE = p("(?<![A-Za-z])(" + CODES + ")\\s?" + AMOUNT + "(?![\\d.,]*\\d)");
    private static final Pattern WORD_BEFORE = p("([\\p{L}][\\p{L}\\p{M}]*)[^\\p{L}]*$");
    private static final Pattern WORD_AFTER = p("^[^\\p{L}]*([\\p{L}])");
    private static final Map<String, String[]> CODE_NAMES = new HashMap<>();
    /** Currency nouns: singular, plural, dual. */
    private static final Map<String, String[]> NOUNS = new HashMap<>();

    /**
     * Fasih Android: the parts of a currency name of the symbol table ("دينار أردني", "ليرة سورية", "دولار") for
     * {@link #agree}; null for a name it does not know ("ين").
     */
    private static String[] nounParts(String unit) {
        String[] words = unit.split(" ");
        String[] n = words.length <= 2 ? NOUNS.get(words[0]) : null;
        if (n == null) {
            return null;
        }
        String adj = words.length == 2 ? words[1] : "";
        if (n[0].endsWith("ة") && adj.endsWith("ة")) {
            adj = adj.substring(0, adj.length() - 1);          // ليرة سورية: the adjective is agreed again
        }
        return new String[]{n[0], n[1], n[2], adj};
    }

    static {
        // noun, plural, dual (nominative), adjective (masculine singular, or "" for none), feminine noun?
        Object[][] nouns = {{"دينار", "دنانير", "ديناران"}, {"ريال", "ريالات", "ريالان"}, {"درهم", "دراهم", "درهمان"},
                {"جنيه", "جنيهات", "جنيهان"}, {"دولار", "دولارات", "دولاران"}, {"ليرة", "ليرات", "ليرتان"},
                {"شيكل", "شواقل", "شيكلان"}, {"يورو", "يورو", "يورو"},
                {"روبية", "روبيات", "روبيتان"}, {"روبل", "روبلات", "روبلان"}, };
        NOUNS.put("بيتكوين", new String[]{"بيتكوين", "بيتكوين", "بيتكوين"});
        NOUNS.put("سنت", new String[]{"سِنْت", "سنتات", "سنتان"});
        for (Object[] n : nouns) {
            NOUNS.put((String) n[0], new String[]{(String) n[0], (String) n[1], (String) n[2]});
        }
        String[] kv = {"JD", "دينار أردني", "JOD", "دينار أردني", "KWD", "دينار كويتي", "BHD", "دينار بحريني",
                "IQD", "دينار عراقي", "TND", "دينار تونسي", "DZD", "دينار جزائري", "LYD", "دينار ليبي", "SAR", "ريال سعودي",
                "QAR", "ريال قطري", "OMR", "ريال عماني", "YER", "ريال يمني", "AED", "درهم إماراتي", "MAD", "درهم مغربي",
                "EGP", "جنيه مصري", "SDG", "جنيه سوداني", "GBP", "جنيه إسترليني", "USD", "دولار أمريكي", "EUR", "يورو",
                "LBP", "ليرة لبناني", "SYP", "ليرة سوري", "TRY", "ليرة تركي", "ILS", "شيكل", "NIS", "شيكل"};
        for (int i = 0; i < kv.length; i += 2) {
            String[] parts = kv[i + 1].split(" ");
            for (Object[] n : nouns) {
                if (n[0].equals(parts[0])) {
                    CODE_NAMES.put(kv[i], new String[]{(String) n[0], (String) n[1], (String) n[2], parts.length > 1 ? parts[1] : ""});
                }
            }
        }
    }

    /** True when the words around [start, end) are Arabic (or there are none and the context is not Latin). */
    private static boolean arabicAround(String t, int start, int end) {
        Matcher b = WORD_BEFORE.matcher(t.substring(0, start));
        if (b.find()) {
            return isArabicLetter(b.group(1).charAt(0));
        }
        Matcher a = WORD_AFTER.matcher(t.substring(end));
        if (a.find()) {
            return isArabicLetter(a.group(1).charAt(0));
        }
        return BilingualSegmenter.getContextScript() == BilingualSegmenter.SCRIPT_ARABIC;
    }

    private static boolean isArabicLetter(char c) {
        return c >= '\u0600' && c <= '\u06FF' || c >= '\u0750' && c <= '\u077F' || c >= '\uFB50' && c <= '\uFEFF';
    }

    /** 5 JD → خمسة دنانير أردنية; the amount agrees with the number (واحد، اثنان، 3–10، 11–99، مئة). */
    private static String codeAmount(String amount, String code, boolean gen) {
        String[] c = CODE_NAMES.get(code);
        if (c == null) {
            return null;
        }
        amount = amount.replace(",", "");
        String[] sub = SUBUNITS.get(code);
        int dot = amount.indexOf('.');
        if (sub != null && dot >= 0) {
            // 85.250 JOD: dinars and fils
            String whole = amount.substring(0, dot);
            String frac = amount.substring(dot + 1);
            if (!whole.isEmpty() && frac.length() >= 1 && frac.length() <= 3 && whole.length() <= 9) {
                int fils = Integer.parseInt((frac + "000").substring(0, 3));
                long w = lnum(whole);
                if (fils == 0) {
                    return codeAmount(String.valueOf(w), code, gen);
                }
                String part = subunitWords(fils, sub, gen);
                return w == 0 ? part : codeAmount(String.valueOf(w), code, gen) + " و" + part;
            }
        }
        String[] cent = CENTS.get(code);
        if (cent != null && dot > 0 && dot < amount.length() - 1 && dot <= 9) {
            // 2.50 USD: dollars and cents
            int cn = cents(amount.substring(dot + 1));
            if (cn >= 0) {
                long w = lnum(amount.substring(0, dot));
                if (cn == 0) {
                    return agree(String.valueOf(w), c, gen);
                }
                String part = subunitWords(cn, cent, gen);
                return w == 0 ? part : agree(String.valueOf(w), c, gen) + " و" + part;
            }
        }
        return agree(amount, c, gen);
    }

    /**
     * The name of a currency after a whole amount a voice of its own reads: {null, "دنانير كويتية"} beside the number,
     * or {"دينار كويتي واحد", null} when the noun is the number itself; null for a name it does not know.
     */
    static String[] moneyNoun(String whole, String unitArabic, String text, int start) {
        String[] u = RegexCache.of("[\u064B-\u0652\u0640]").matcher(unitArabic).replaceAll("").trim().split(" ");
        if (u.length > 2 || whole.length() > 9 || whole.isEmpty()) {
            return null;
        }
        for (int i = 0; i < u.length; i++) {
            if (u[i].endsWith("ا") && u[i].length() > 3) {
                u[i] = u[i].substring(0, u[i].length() - 1);
            }
        }
        String[] parts = nounParts(String.join(" ", u));
        if (parts == null) {
            return null;
        }
        long n = lnum(whole);
        String said = agree(String.valueOf(n), parts, amountGenAt(text, start));
        if (n == 1 || n == 2 && !parts[0].equals("يورو")) {
            return new String[]{said, null};
        }
        int at = said.indexOf(" " + parts[0].substring(0, 2));
        return at < 0 ? null : new String[]{null, said.substring(at + 1)};
    }

    /**
     * An amount with its currency in agreement ({@code c}: noun, plural, dual, adjective or ""): دينار أردني واحد،
     * ديناران أردنيان، خمسة دنانير أردنية، خمسون دينارًا أردنيًا، مئة دينار أردني.
     */
    private static String agree(String amount, String[] c, boolean gen) {
        boolean fem = c[0].endsWith("ة");
        boolean euro = c[0].equals("يورو");
        String adj = c[3];
        String sing = c[0] + (adj.isEmpty() ? "" : " " + adj + (fem ? "ة" : ""));
        if (amount.indexOf('.') >= 0 || amount.length() > 9) {
            return amount + " " + sing;
        }
        long n = lnum(amount);
        long r = n % 100;
        if (n == 1) {
            return sing + (fem ? " واحدة" : " واحد");
        }
        if (n == 2 && !euro) {
            String dual = gen ? c[2].substring(0, c[2].length() - 2) + "ين" : c[2];
            String dualAdj = adj.isEmpty() ? "" : " " + adj + (fem ? "ت" : "") + (gen ? "ين" : "ان");
            return dual + dualAdj;
        }
        String words = cardinal(String.valueOf(n), fem, gen);
        if (3 <= r && r <= 10) {
            return words + " " + c[1] + (adj.isEmpty() ? "" : " " + adj + "ة");
        }
        if (11 <= r && r <= 99 && PronunciationRules.on(PronunciationRules.TAMYIZ)) {
            StringBuilder acc = new StringBuilder();
            for (String part : sing.split(" ")) {
                acc.append(acc.length() > 0 ? " " : "").append(accusative(part));
            }
            return words + " " + acc;
        }
        return words + " " + sing;
    }

    /**
     * Fasih Android: °C, °F, ℃, ℉ and currency codes (5 JD) next to a number in Arabic text, read in Arabic before
     * Latin letters are set aside for the other voice (the C of °C reached the English voice alone).
     */
    /**
     * A time with AM/PM after «الساعة» belongs to the Arabic sentence: «الساعة 5 PM» was read «خمسة» and
     * then an English "PM"; it is «الساعة الخامسة مساءً».
     */
    private static final Pattern CLOCK_AMPM = p("((?:\u0627\u0644)?\u0633\u0627\u0639\u0629\\s*\\d{1,2}(?:[:.]\\d{2})?)"
            + "\\s*([AaPp])\\.?\\s?[Mm]\\.?(?![A-Za-z])");
    /** A time in Arabic-Indic digits is Arabic text: its AM/PM is read in Arabic too (١٢:٣٠ PM). */
    private static final Pattern CLOCK_AMPM_AR = p("((?<![\u0660-\u0669])[\u0660-\u0669]{1,2}(?:[:.][\u0660-\u0669]{2})?)"
            + "\\s*([AaPp])\\.?\\s?[Mm]\\.?(?![A-Za-z])");

    private static boolean hasArabicIndicDigit(String t) {
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c >= '\u0660' && c <= '\u0669') {
                return true;
            }
        }
        return false;
    }

    private static final Pattern TIME_AMPM_AFTER_AR =
            p("(?<=[\u0621-\u064A\u064B-\u0652]\\s)(\\d{1,2}:\\d{2})\\s*([AaPp])\\.?\\s?[Mm]\\.?(?![A-Za-z])");

    /** A clock time with AM/PM, whatever stands before it; after «الساعة» the minutes may be missing. */
    private static final Pattern TIME_AMPM = p("(?<![\\d:.,/A-Za-z-])((\\d{1,2}):(\\d{2})(?::[0-5]\\d)?|(?<=ساعة\\s)(\\d{1,2}))"
            + "[\\s\u200E\u200F\u061C\u2066-\u2069]*([AaPp])(\\.?)\\s?[Mm](?![A-Za-z\\d])(\\.?)");

    private static final Pattern LATIN_LETTER = p("[A-Za-z\u00C0-\u024F]");

    /**
     * Where the Arabic voice alone reads the text, the AM/PM of a time is «صباحًا» and «مساءً»:
     * spelled by that voice it was «بي إم», «بم» or nothing at all, and 05:30 PM was «صباحًا».
     */
    static String arabicDayPart(String t) {
        if (t == null || t.length() < 4 || !hasDigit(t) && !hasArabicIndicDigit(t) || t.indexOf('m') < 0 && t.indexOf('M') < 0) {
            return t;
        }
        try {
            // with Latin words in the text, the time is first kept with them and only the letter «م» waits for it
            final boolean latin = LATIN_LETTER.matcher(TIME_AMPM.matcher(t).replaceAll(" ")).find();
            return sub(TIME_AMPM, t, m -> {
                int h = num(toAsciiDigits(m.group(2) != null ? m.group(2) : m.group(4)));
                if (h > 23 || m.group(3) != null && num(toAsciiDigits(m.group(3))) > 59) {
                    return m.group();
                }
                boolean morning = "Aa".indexOf(m.group(5).charAt(0)) >= 0;
                if (latin) {
                    return m.group(1) + (morning ? " ص" : " م") + (m.end() < t.length() && Character.isLetter(t.charAt(m.end())) ? " " : "");
                }
                String part = morning ? "صباحًا" : "مساءً";
                // the dot of "p.m." is its own unless the text ends there; that of "PM." ends the sentence
                boolean stop = !m.group(7).isEmpty() && (m.group(6).isEmpty() || EnglishTimeReader.endsSentence(t, m.end()));
                boolean joined = m.end() < t.length() && t.charAt(m.end()) >= '\u0621' && t.charAt(m.end()) <= '\u064A';
                return m.group(1) + " " + part + (stop ? "." : joined ? " " : "");
            });
        } catch (RuntimeException e) {
            return t;
        }
    }

    /** «05:30 في المساء», «01:15 بعد الظهر»: the part of the day follows in words, and the hour's zero does not say another. */
    private static final Pattern DAY_PART_AFTER = p("[\\s\u200E\u200F]*(?:في\\s+(?:ال)?(?:صباح|مساء|ليل)|(?:قبل|بعد)\\s+(?:ال)?(?:ظهر|عصر|مغرب|عشاء|فجر|منتصف))"
            + "(?![\u0621-\u064A])");

    private static final String MARK_RUN = "[\u064B-\u0652\u0670\u0640]*";
    private static final Pattern BATTERY_AFTER = p("[\\s\u200E\u200F]*[،,.:-]?[\\s\u200E\u200F]*(?:(?:" + marked("مستوى") + "|" + marked("مستوي") + "|"
            + marked("نسبة") + "|" + marked("شحن") + ")\\s+){0,2}(?:" + marked("ال") + ")?" + marked("بطارية") + "(?![\u0621-\u064A])");
    private static final Pattern NOTHING_YET = p("[\\s\u200E\u200F\u202A-\u202E\u2066-\u2069]*");

    private static String marked(String word) {
        StringBuilder out = new StringBuilder();
        for (char c : word.toCharArray()) {
            out.append(c).append(MARK_RUN);
        }
        return out.toString();
    }

    /**
     * «12:45:11 مستوى البطارية: 100 بالمئة»: a screen reader's time and battery. Three numbers alone are a length; at the
     * start of the text and right before the battery they are the time of day.
     */
    static boolean clockBeforeBattery(String text, int start, int end) {
        return BATTERY_AFTER.matcher(text).region(end, text.length()).lookingAt()
                && NOTHING_YET.matcher(text.substring(0, start)).matches();
    }

    static boolean dayPartFollows(String text, int from) {
        return DAY_PART_AFTER.matcher(text).region(from, text.length()).lookingAt();
    }

    private static final Pattern ISO_STAMP = p("(?<![\\d./-])(\\d{4})-(\\d{1,2})-(\\d{1,2})T(\\d{1,2}:\\d{2})(?::\\d{2}(?:\\.\\d+)?)?(?:Z|[+-]\\d{2}:?\\d{2})?(?![\\dA-Za-z])");
    private static final Pattern DEC_COMMA_SCALE = p("(?<![\\d,.])(\\d{1,3}),(\\d{1,2})(?=\\s*(?:مليون|ملايين|مليار|مليارات|ألف|آلاف|بالمئة|بالمائة|%))");

    /**
     * Fasih 3.0: an ISO time stamp ("2026-12-19T10:30") is the date, then the time after «الساعة» (the T went to the
     * English voice); a decimal comma before a scale word ("1,5 مليون") is one number, not two.
     */
    static String isoAndScale(String t) {
        if (t == null) {
            return t;
        }
        if (t.indexOf('T') > 0) {
            t = ISO_STAMP.matcher(t).replaceAll("$3/$2/$1 الساعة $4");
        }
        if (t.indexOf(',') > 0) {
            t = DEC_COMMA_SCALE.matcher(t).replaceAll("$1.$2");
        }
        return t;
    }

    static String preLatin(String t) {
        if (t == null || t.isEmpty()) {
            return t;
        }
        t = isoAndScale(t);
        if (t.indexOf('\u0633') >= 0 && t.indexOf("\u0633\u0627\u0639\u0629") >= 0) {
            t = sub(CLOCK_AMPM, t, m -> m.group(1)
                    + ("Aa".indexOf(m.group(2).charAt(0)) >= 0 ? " \u0635\u0628\u0627\u062d\u064b\u0627" : " \u0645\u0633\u0627\u0621\u064b"));
        }
        // Fasih 3.0: a clock time with AM/PM right after an Arabic word, without «الساعة» ("موعدنا 3:30 PM"): it was
        // cut off as English, read «الثالثة وثلاثون دقيقة PM» with the PM to the other voice
        if (t.indexOf(':') >= 0) {
            t = sub(TIME_AMPM_AFTER_AR, t, m -> m.group(1)
                    + ("Aa".indexOf(m.group(2).charAt(0)) >= 0 ? " \u0635\u0628\u0627\u062d\u064b\u0627" : " \u0645\u0633\u0627\u0621\u064b"));
        }
        if (hasArabicIndicDigit(t)) {
            t = sub(CLOCK_AMPM_AR, t, m -> m.group(1)
                    + ("Aa".indexOf(m.group(2).charAt(0)) >= 0 ? " \u0635\u0628\u0627\u062d\u064b\u0627" : " \u0645\u0633\u0627\u0621\u064b"));
        }
        boolean deg = (t.indexOf('°') >= 0 || t.indexOf('\u2103') >= 0 || t.indexOf('\u2109') >= 0)
                && PronunciationRules.on(PronunciationRules.DEGREES);
        boolean letters = false;
        for (int i = 0; i < t.length() && !letters && PronunciationRules.on(PronunciationRules.CURRENCY_CODES); i++) {
            char c = t.charAt(i);
            letters = c >= 'A' && c <= 'Z';
        }
        boolean latin = false;
        boolean arabic = false;
        for (int i = 0; i < t.length() && !(latin && arabic); i++) {
            char c = t.charAt(i);
            latin |= c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z';
            arabic |= c >= '\u0621' && c <= '\u064A';
        }
        boolean mixed = latin && arabic && hasDigit(t);
        if (!deg && !letters && !mixed) {
            return t;
        }
        try {
            if (mixed) {
                t = mixedArabicNumbers(t);
            }
            final String s0 = t;
            if (deg) {
                t = sub(DEG_LATIN, t, m -> {
                    if (!arabicAround(s0, m.start(), m.end())) {
                        return m.group();
                    }
                    boolean c = "C".equals(m.group(2)) || "\u2103".equals(m.group(3));
                    return m.group(1) + (c ? " درجة مئوية" : " درجة فهرنهايت");
                });
            }
            if (letters) {
                final String s1 = t;
                t = sub(CODE_AFTER, t, m -> {
                    if (!arabicAround(s1, m.start(), m.end())) {
                        return m.group();
                    }
                    String w = codeAmount(m.group(1), m.group(2), amountGenAt(s1, m.start()));
                    return w != null ? w : m.group();
                });
                final String s2 = t;
                t = sub(CODE_BEFORE, t, m -> {
                    if (!arabicAround(s2, m.start(), m.end())) {
                        return m.group();
                    }
                    String w = codeAmount(m.group(2), m.group(1), amountGenAt(s2, m.start()));
                    return w != null ? w : m.group();
                });
            }
            return t;
        } catch (RuntimeException | StackOverflowError e) {
            return t;
        }
    }

    private static boolean hasDigit(String t) {
        for (int i = 0; i < t.length(); i++) {
            if (t.charAt(i) >= '0' && t.charAt(i) <= '9') {
                return true;
            }
        }
        return false;
    }

    /**
     * Fasih Android: in a text that mixes Arabic and Latin words, the numbers that belong to Arabic are read
     * before the Latin words are set aside, so their digits do not go to the other voice with the Latin word next to
     * them: an amount with an Arabic currency ("الرصيد د.أ 93.739 Friday", "Friday 5 د.أ"), and a d/m/y date with an
     * Arabic word on either side ("ABUALMAKAREM 11/12/2026 07:02 م"). The words are those the Arabic reading gives.
     */
    private static String mixedArabicNumbers(String t) {
        if (PronunciationRules.on(PronunciationRules.DATES)) {
            final String s0 = t;
            t = sub(DATE_NUMERIC, t, m -> {
                if (!wordBeside(s0, m.start(), m.end(), true) || !wordBeside(s0, m.start(), m.end(), false)) {
                    return m.group();                   // between Arabic words the later reading has it
                }
                String w = numericDate(m, genAt(s0, m.start()));
                return w != null ? w : m.group();
            });
        }
        for (Object[] c : CURRENCY_PATTERNS) {
            final String sym = (String) c[0];
            if (!isArabicLetter(sym.charAt(0)) || t.indexOf(sym) < 0) {
                continue;
            }
            final String unit = CURRENCY.get(sym);
            for (int k = 1; k <= 2; k++) {
                if (c[k] == null) {
                    continue;
                }
                final String src = t;
                t = sub((Pattern) c[k], src, m -> {
                    int at = m.start(1) - 1;
                    if (at >= 0 && (Character.isDigit(src.charAt(at)) || src.charAt(at) == ',' || src.charAt(at) == '.')
                            || m.end(1) < src.length() && (src.charAt(m.end(1)) == ',' && m.end(1) + 1 < src.length()
                            && Character.isDigit(src.charAt(m.end(1) + 1)))) {
                        return m.group();               // part of a longer number (1,250): the later reading has it
                    }
                    if (!wordBeside(src, m.start(), m.end(), false)) {
                        return m.group();               // no Latin word next to it: the later reading has it
                    }
                    String amount = m.group(1);
                    if (DOT_THOUSANDS_MONEY.matcher(amount + " " + sym).lookingAt()) {
                        amount = amount.replace(".", "");    // 1.500 ل.س is fifteen hundred, as later
                    }
                    return amountWords(amount, unit, amountGenAt(src, m.start()));
                });
            }
        }
        return t;
    }

    /** True when the nearest word before or after [start, end) is Arabic ({@code arabic}) or Latin. */
    private static boolean wordBeside(String t, int start, int end, boolean arabic) {
        Matcher b = WORD_BEFORE.matcher(t.substring(0, start));
        if (b.find() && isArabicLetter(b.group(1).charAt(0)) == arabic) {
            return true;
        }
        Matcher a = WORD_AFTER.matcher(t.substring(end));
        return a.find() && isArabicLetter(a.group(1).charAt(0)) == arabic;
    }

    /** 5*4 / 2^10: only a run of digits joined by * or ^ (or spaced between numbers); *100# and *#06# stay codes. */
    private static final Pattern STAR_RUN = p("(?<![\\S])\\d+(?:\\.\\d+)?(?:[*^]\\d+(?:\\.\\d+)?)+(?![\\S])");
    private static final Pattern STAR_SPACED = p("(?<=\\d)\\s+([*^])\\s+(?=\\d)");
    private static final Pattern STAR_IN_RUN = p("\\s*([*^])\\s*");

    /** Fasih Android: * as «ضرب» and ^ as «أُس» between numbers (runs before the symbol clean-up, which drops ^). */
    static String preMath(String t) {
        if (t == null || (t.indexOf('*') < 0 && t.indexOf('^') < 0)) {
            return t;
        }
        t = sub(STAR_RUN, t, m -> sub(STAR_IN_RUN, m.group(), x -> x.group(1).equals("*") ? " ضرب " : " أُس "));
        return sub(STAR_SPACED, t, m -> m.group(1).equals("*") ? " ضرب " : " أُس ");
    }

    private static String xMath(String t) {
        t = MATH_PLUS.matcher(t).replaceAll(" زائد ");
        t = MATH_MINUS.matcher(t).replaceAll(" ناقص ");
        t = MATH_TIMES.matcher(t).replaceAll(" ضرب ");
        t = MATH_DIV.matcher(t).replaceAll(" قسمة ");
        t = sub(FRACTION, t, AddonNumbers::fraction);
        t = MATH_OVER.matcher(t).replaceAll(" على ");
        return MATH_EQ.matcher(t).replaceAll(" يساوي ");
    }

    private static final Pattern PHONE = p("\\+?\\d[\\d\\s\\-]{6,}\\d");
    private static final Pattern ROUND_NUMBER = p("[1-9]\\d{4,5}000|[1-9]\\d{0,2}000000|[1-9]\\d{2}0000000|[1-9]\\d{0,2}000000000");
    /** 2 مليار is written 2000000000 by {@link #ONE_TWO_SCALE}: a count, as no telephone number ends so. */
    private static final Pattern ROUND_BILLIONS = p("[1-9]\\d{2}0000000|[1-9]\\d{0,2}000000000");
    private static final Pattern NON_DIGIT = p("\\D");

    private static String xPhone(String t, Set<String> counts) {
        return sub(PHONE, t, m -> {
            String s = m.group();
            if (ROUND_NUMBER.matcher(s).matches() || counts.contains(s)) {
                return s;                               // 12000000: twelve million, as Fasih 1.0 read it
            }
            String out = inGroups(s, isPhone(t, m.start()));
            boolean joined = m.start() > 0 && Character.isLetter(t.charAt(m.start() - 1));       // «جوال0791234567»
            return (joined ? " " : "") + (s.startsWith("+") ? "زائد " + out : out);
        });
    }

    /** Before a long number that is no phone number: no country code is looked for in it. */
    private static final Pattern ACCOUNT_BEFORE = p("(?:العدد|عدد|بلغ|المبلغ|مبلغ|السكان|الهوية|هوية|الوطني|الحساب|حساب|حسابي|البطاقة|بطاقة|الجواز|جواز|الشحنة|التتبع|تتبع|الطلب|الطلبية|الفاتورة|فاتورة|"
            + "المرجع|المرجعي|التسلسلي|العضوية|المعاملة|السجل|الضريبي|الإقامة|التأمين|الاشتراك|الآيبان|آيبان|IBAN|ID|IMEI|ISBN)(?:\\s+(?:هو|هي|رقم))?\\s*[:#]?\\s*$");

    private static boolean isPhone(String text, int start) {
        return !ACCOUNT_BEFORE.matcher(text.substring(Math.max(0, start - 40), start)).find();
    }

    /** A phone number or a code in words, in the way chosen for them: digit by digit, in pairs, in the groups as written, or as numbers. */
    private static String inGroups(String raw, boolean phone) {
        String[] groups = PhoneNumberHelper.groupsOf(raw, phone);
        if (groups == null) {
            return spellDigits(NON_DIGIT.matcher(raw).replaceAll(""));
        }
        return groupWords(groups);
    }

    private static String groupWords(String[] groups) {
        StringBuilder out = new StringBuilder();
        for (String g : groups) {
            out.append(out.length() > 0 ? "، " : "").append(g.indexOf(' ') >= 0 || g.startsWith("0")
                    ? spellDigits(NON_DIGIT.matcher(g).replaceAll("")) : cardinal(g));
        }
        return out.toString();
    }

    private static final String ORD_MASC = "الفصل|الباب|الدرس|الجزء|الطابق|القرن|المجلد|الصف|المؤتمر|البند|المستوى|الأسبوع|اليوم|المركز|الشوط|الجيل|"
            + "المقطع|المحور|الموسم|المهرجان|الكتاب|الإصحاح|العقد|الحزب|الربع|الفصل الدراسي|الاجتماع|المقال|السطر|التمرين|السؤال|الدور|النوع|الفوج";
    private static final String ORD_FEM = "الصفحة|الحلقة|المرحلة|السورة|الآية|الدورة|النسخة|الطبعة|السنة|الجولة|المادة|الفقرة|الدرجة|العالمية|القمة|"
            + "الوحدة|المحاضرة|الحصة|المباراة|الليلة|الخطوة|المسألة|القاعدة|الجلسة|الفئة|المجموعة|الحركة|المرة|الدقيقة|المرتبة|الذكرى|الدفعة";
    private static final Set<String> ORD_FEM_SET = new HashSet<>(Arrays.asList(ORD_FEM.split("\\|")));
    private static final Set<String> ORD_MASC_SET = new HashSet<>(Arrays.asList(ORD_MASC.split("\\|")));
    private static final Pattern ORD_COUNTED = p("(?<![\u0621-\u064A])((?:[وف])?(?:" + ORD_MASC + "|" + ORD_FEM + "))\\s+(\\d{1,2})(?![\\d.,:/٫])(?!\\s*(?:من|/)\\s*\\d)"
            // A count after it is not an ordinal ("اليوم 35 درجة" was «اليوم الخامس والثلاثون درجةً»)
            + "(?!\\s*(?:%|٪|°|درجة|درجات|ساعة|ساعات|دقيقة|دقائق|ثانية|ثوان|يوما|أيام|يوم(?!\\s+ال)|شهرا|أشهر|سنة|سنوات|عاما|أعوام|"
            + "شخصا|أشخاص|شخص|طالبا|طلاب|كم|كيلو|متر|مترا|أمتار|كغ|كجم|غرام|لتر|دولار|دولارا|دينار|دينارا|ريال|ريالا|درهم|درهما|جنيه|جنيها|ليرة|ليرات|مليون|ألف|آلاف|بالمئة|بالمائة|في المئة)(?![\u0621-\u064A]))");
    private static final Pattern WAW_FA_BEFORE_AL = p("^[وف](?=ال)");
    private static final Pattern ORD_AL = p("([\u0621-\u064A]+\\s+)?(?<![\u0621-\u064A])ال(?:ـ\\s*)?(\\d{1,3})(?!\\d)");

    private static final Pattern AL_COUNT = p("([\u0621-\u064A]+\\s+)?(?<![\u0621-\u064A])ال(?:ـ\\s*)?(\\d{1,3})(?!\\d)"
            + "(\\s+(?:الأوائل|الاوائل|الأواخر|الأولى|الأولين|الأوليين|الأخيرة|الأخيرين|الأخيرون|الأفضل|الأكبر|الأكثر|الكبار|المتأهلين|المتأهلون))");

    /** Whether one or two between {@code before} and {@code after} is put after the second of them, as its count. */
    static boolean takesNoun(String before, String after) {
        return !after.equals("غير") && !COUNT_STOP.contains(after) && !WITH_AL.matcher(after).find() && !(before.startsWith("ال") && !isGenBefore(before));
    }

    /** Whether a number after {@code w} is read as an ordinal: المادة 2، والفصل 1. */
    static boolean isOrdered(String w) {
        String noun = WAW_FA_BEFORE_AL.matcher(w).replaceFirst("");
        return ORD_FEM_SET.contains(noun) || ORD_MASC_SET.contains(noun);
    }

    private static String definiteCardinal(int n) {
        StringBuilder out = new StringBuilder();
        for (String w : RegexCache.of("\\s+").split(cardinal(String.valueOf(n)))) {
            if (w.isEmpty()) {
                continue;
            }
            if (out.length() > 0) {
                out.append(' ');
            }
            if (w.equals("و")) {
                out.append(w);
            } else if (w.startsWith("و") && w.length() > 2 && !w.startsWith("واحد")) {
                out.append("وال").append(w.substring(1));
            } else {
                out.append("ال").append(w);
            }
        }
        return out.toString();
    }

    /**
     * وفقا للمادة 2 من القانون، عملا بالفقرة 3: after a preposition too, but only where the number can be nothing else.
     * What is sold or counted by the piece is left out («السعر للنسخة 5»، «باليوم 3»), and so is a number that goes on
     * («للمادة 2 و3»، «بالمادة 5/2») or that counts the word after it («للمادة 3 فقرات»).
     */
    private static final Pattern ORD_PREFIXED = p("(?<![\u0621-\u064A])([وف]?(?:لل|[بك]ال)(مادة|فقرة|بند|فصل الدراسي|فصل|باب|مجلد|طابق|قرن|صف|مؤتمر|مركز|شوط|"
            + "جيل|مقطع|محور|موسم|مهرجان|إصحاح|حزب|سورة|آية|طبعة|جولة|قمة|عالمية|مرحلة|خطوة|مسألة|قاعدة|مرة))\\s+(\\d{1,2})(?![\\d.,:/٫٪%°])"
            + "(?!\\s*\\)?\\s*(?:(?:و|أو|او|أم|إلى|الى|على|حتى|ثم|من|في|ف)?\\s*\\(?\\s*\\d|[-–—,،/:+*×=]\\s*\\(?\\s*\\d|[:%٪°]|في\\s+ال(?:مئة|مائة|مية|ألف)))"
            + "(?=\\s*\\)?\\s*(?:$|[.,،؛!؟»\"\\n]|([\u0621-\u064A]+)))");
    /** للمرة 3 على التوالي، لليوم 5 على التوالي. */
    private static final Pattern ORD_IN_A_ROW = p("(?<![\u0621-\u064A])([وف]?لل(مرة|سنة|يوم|أسبوع|جلسة|دورة|موسم|جولة))\\s+(\\d{1,2})(?=\\s+(?:على|علي)\\s+التوالي)");

    private static String prefixedOrdinals(String t) {
        t = sub(ORD_IN_A_ROW, t, m -> num(m.group(3)) < 1 ? m.group()
                : m.group(1) + " " + afterPreposition(ordinalDef(num(m.group(3)), m.group(2).endsWith("ة"))));
        return sub(ORD_PREFIXED, t, m -> {
            int n = num(m.group(3));
            String next = m.group(4);
            boolean alone = next == null || AFTER_ORDINAL.contains(next) || WITH_AL.matcher(next).find() && !AL_COUNT_WORD.contains(next)
                    // «وفقا للمادة 2 يعاقب المخالف» was «للمادة يعاقبان»: one and two of what is no known noun
                    || n <= 2 && LEGAL.contains(m.group(2)) && next.length() > 2 && (next.charAt(0) == 'ي' || LEGAL_VERBS.contains(next))
                            && !isCounted(next, false) && !isCounted(next, true);
            if (n < 1 || !alone) {
                return m.group();
            }
            return m.group(1) + " " + afterPreposition(ordinalDef(n, m.group(2).endsWith("ة")));
        });
    }

    private static final Set<String> LEGAL = words("مادة فقرة بند");
    private static final Set<String> LEGAL_VERBS = words("تنص تلتزم تسري تطبق تعد تعتبر تكون تقوم تتولى تختص تشكل تنشأ");
    private static final Set<String> AFTER_ORDINAL = words("من في على عن إلى الى مع بين حتى ثم أو او و غير سوى");
    /** With «ال» in their writing, and yet part of the number before them. */
    private static final Set<String> AL_COUNT_WORD = words("الف الفا الاف الفين الفان بالمئة بالمائة بالمية بالألف بالالف");

    /** الحادي والعشرين after a preposition. */
    private static String afterPreposition(String ordinal) {
        return ordinal.endsWith("ون") ? ordinal.substring(0, ordinal.length() - 2) + "ين" : ordinal;
    }

    /** The heads that take two ordinals or more: المادة 2 و3، المادتان 2 و3، الفصول 2 و3. */
    private static final String ORD_MANY_MASC = "الفصلان|الفصلين|الفصول|البابان|البابين|الأبواب|الدرسان|الدرسين|الدروس|الجزءان|الجزأين|الجزءين|الأجزاء|القرنان|القرنين|القرون|البندان|البندين|البنود|الطابقان|الطابقين|الموسمان|الموسمين|المركزان|المركزين";
    private static final String ORD_MANY_FEM = "المادتان|المادتين|المواد|الفقرتان|الفقرتين|الفقرات|الآيتان|الآيتين|السورتان|السورتين|الصفحتان|الصفحتين|الحلقتان|الحلقتين|الحلقات|المرحلتان|المرحلتين|المراحل|الجولتان|الجولتين|الدورتان|الدورتين|السنتان|السنتين|المرتبتان|المرتبتين";
    private static final Pattern ORD_LIST = p("(?<![\u0621-\u064A])((?:[وف])?(?:[بك])?(" + ORD_MASC + "|" + ORD_FEM + "|" + ORD_MANY_MASC + "|" + ORD_MANY_FEM + ")|[وف]?لل(?:مادة|فقرة|مادتين|فقرتين|فصل|فصلين|بند|بندين))"
            + "\\s+(\\d{1,2})((?:\\s*(?:،\\s*)?(?:و|أو\\s+|ثم\\s+|،\\s*)\\d{1,2})+)(?![\\d.,:/٫٪%°])(?!\\s*(?:من|على|إلى|/|-)\\s*\\d)(?=\\s*([\u0621-\u064A]*))");
    private static final Set<String> ORD_LIST_FEM = new HashSet<>();

    static {
        ORD_LIST_FEM.addAll(Arrays.asList(ORD_FEM.split("\\|")));
        ORD_LIST_FEM.addAll(Arrays.asList(ORD_MANY_FEM.split("\\|")));
    }

    /** «الدورة 62 عام 2007»، «الجلسة 12 يوم الأحد»: the noun belongs to what follows it. */
    private static final Pattern NAMES_NEXT = p("\\s*(?:\\d|ال)");
    private static final Pattern OUT_OF = p("\\s*(?:على|/)\\s*\\d");
    private static final Set<String> MEASURE_WORDS = words("بالمئة بالمائة مئوية كم كيلو سم مم كغ غ مليون مليار ألف آلاف ملايين");

    /** Whether {@code w}, after a number, is what the number counts (12 فصلا، 5 صفحات، 20 طالبا). */
    private static boolean isCountedAfter(String w, int n) {
        if (w == null || w.isEmpty()) {
            return false;
        }
        if (n >= 3 && n <= 10) {
            return CountedNouns.isPlural(w) || isCounted(w, true) || isCounted(w, false) || w.endsWith("ة") && CountedNouns.isSingular(w) || MEASURE_WORDS.contains(w);
        }
        // a masculine one only as it is written after a number (فصلا): «في الدقيقة 68 سجل» is a verb
        return w.endsWith("ة") && CountedNouns.isSingular(w) || isCounted(w, false) || w.length() > 3 && w.endsWith("ا") && CountedNouns.isSingular(w.substring(0, w.length() - 1))
                || MEASURE_WORDS.contains(w);
    }

    /** Whether the noun that ends right before {@code at} is genitive: after a preposition, or with one joined to it. */
    private static boolean nounGenitive(String t, int start, String noun) {
        if (noun.startsWith("بال") || noun.startsWith("كال") || noun.startsWith("لل") || noun.startsWith("وبال") || noun.startsWith("ولل") || noun.startsWith("فبال") || noun.startsWith("فلل")) {
            return true;
        }
        Matcher m = GEN_AT.matcher(t.substring(0, start));
        return m.find() && isGenBefore(m.group(1));
    }

    private static String ordinalAt(int n, boolean fem, boolean gen) {
        String o = ordinalDef(n, fem);
        return gen ? afterPreposition(o) : o;
    }

    private static final Set<String> FEM_DEFINITE = words("الذكرى المستشفى الأخرى الكبرى الأولى السنة");

    /** The noun before «الـ5» is more than one: الدول، الأيام، الطالبات، اللاعبون. */
    private static boolean isDefinitePlural(String noun) {
        String w = RegexCache.of("^[وف]?(?:[بك]?ال|لل)").matcher(noun).replaceFirst("");
        return !w.equals(noun) && (CountedNouns.isPlural(w) || SINGULAR.containsKey(w) || FEM_BROKEN.contains(w) || MASC_AT.contains(w)
                || w.length() > 4 && (w.endsWith("ات") || w.endsWith("ون")) || w.length() > 5 && w.endsWith("ين") && !NOT_DUAL.contains(w));
    }

    private static final Set<String> GROUP_OF = words("مجموعة لمجموعة بمجموعة ومجموعة قمة لقمة بقمة دول لدول بدول");
    private static final Pattern AL_NUMBER = p("(?:([\u0621-\u064A]+)(\\s+))?(?<![\u0621-\u064A])(و?)((?:[بك])?ال|لل)(?:\u0640\\s*)?(\\d{1,3})(?!\\d|[.,:/]\\d)(?=\\s*([\u0621-\u064A]*))");

    /** «الـ» and a number: how many there are (الـ24 ساعة، الدول الـ7، مجموعة الـ20), or which one it is (المركز الـ3). */
    private static String definiteCounts(String t) {
        final String src = t;
        return sub(AL_NUMBER, src, m -> {
            String said = definiteWords(src, m);
            return said == null ? m.group() : g(m, 1) + g(m, 2) + m.group(3) + said;
        });
    }

    /** The reading of the number at {@code at} that has «ال» before it, with its article, for a voice of its own; or null. */
    static String definiteAt(String text, int at) {
        Matcher m = AL_NUMBER.matcher(text);
        while (m.find()) {
            if (m.start(5) == at) {
                return definiteWords(text, m);
            }
        }
        return null;
    }

    private static String definiteWords(String src, Matcher m) {
        String prev = g(m, 1);
        String next = g(m, 6);
        int n = num(m.group(5));
        if (n < 1 || n > 100) {
            return null;
        }
        String art = m.group(4);
        boolean joined = art.length() > 2 || art.equals("لل");
        boolean before = !prev.isEmpty() && m.group(3).isEmpty();
        boolean gen = joined || before && isGenBefore(prev);
        // «واحدة من الـ21 مستوطنة»: no noun before it that it could number, and an indefinite one after it
        boolean unknown = n > 10 && next.length() > 3 && (!before || gen) && !next.startsWith("ال") && (next.endsWith("ة") || next.endsWith("ا"));
        if ((isCountedAfter(next, n) || unknown) && n > 2) {
            boolean fem = CountedNouns.isPlural(next) || SINGULAR.containsKey(next) || n > 10 ? nounGender(next, n) || CountedNouns.isFeminineSingular(next)
                    : CountedNouns.isFeminineSingular(next);
            return withArticle(art, NumberGrammar.definite(n, fem, gen || before && NumberGrammar.oblique(src.substring(0, m.start()) + prev, next)));
        }
        if (before && GROUP_OF.contains(prev)) {
            return withArticle(art, NumberGrammar.definite(n, n < 20, true));
        }
        if (before && n > 2 && isDefinitePlural(prev)) {
            String w = RegexCache.of("^[وف]?(?:[بك]?ال|لل)").matcher(prev).replaceFirst("");
            return withArticle(art, NumberGrammar.definite(n, nounGender(w, 5), nounGenitive(src, m.start(), prev)));
        }
        boolean fem = before && (prev.endsWith("ة") || FEM_DEFINITE.contains(prev) || FEM_DEFINITE.contains(RegexCache.of("^[وفبك](?=ال)").matcher(prev).replaceFirst("")));
        boolean named = before && (prev.startsWith("ال") || nounGenitive(src, m.start(), prev) && !isGenBefore(prev));
        return withArticle(art, ordinalAt(n, fem, gen || named && nounGenitive(src, m.start(), prev)));
    }

    /** {@code def} starts with ال: بال، كال، لل take its place. */
    private static String withArticle(String art, String def) {
        return art + def.substring(2);
    }

    private static String xOrdinals(String t) {
        final String s0 = t;
        t = sub(ORD_LIST, s0, m -> {
            Matcher one = RegexCache.of("\\d+").matcher(m.group(4));
            int last = 0;
            while (one.find()) {
                last = num(one.group());
                if (last < 1) {
                    return m.group();
                }
            }
            int first = num(m.group(3));
            if (first < 1 || isCountedAfter(g(m, 5), last) || last <= 2 && isCountedAfter(g(m, 5), 20)) {
                return m.group();
            }
            String head = m.group(1);
            String noun = m.group(2);
            boolean fem = noun != null ? ORD_LIST_FEM.contains(noun) : head.contains("مادة") || head.contains("فقرة") || head.contains("مادتين") || head.contains("فقرتين");
            boolean gen = nounGenitive(s0, m.start(), head) || head.endsWith("ين");
            return head + " " + ordinalAt(first, fem, gen) + sub(RegexCache.of("\\d+"), m.group(4), x -> ordinalAt(num(x.group()), fem, gen));
        });
        t = prefixedOrdinals(t);
        final String s1 = t;
        t = sub(ORD_COUNTED, s1, m -> {
            int n = num(m.group(2));
            Matcher noun = NOUN_AFTER.matcher(s1);
            noun.region(m.end(), s1.length());
            if (n < 1 || noun.lookingAt() && !NAMES_NEXT.matcher(s1.substring(noun.end())).lookingAt() && isCountedAfter(MARKS.matcher(noun.group(1)).replaceAll(""), n)) {
                return m.group();                       // «في الكتاب 12 فصلا»: twelve chapters
            }
            String head = WAW_FA_BEFORE_AL.matcher(m.group(1)).replaceFirst("");
            if (head.equals("الدرجة") && OUT_OF.matcher(s1.substring(m.end())).lookingAt()) {
                return m.group();                       // «الدرجة 12/20»: a mark
            }
            return m.group(1) + " " + ordinalAt(n, ORD_FEM_SET.contains(head), nounGenitive(s1, m.start(), m.group(1)));
        });
        // "الـ5 الأوائل" is «الخمسة الأوائل», a definite count, not «الخامس الأوائل»
        t = sub(AL_COUNT, t, m -> g(m, 1) + definiteCardinal(num(m.group(2))) + m.group(3));
        t = definiteCounts(t);
        return sub(ORD_AL, t, m -> {
            String before = g(m, 1);
            boolean fem = !before.isEmpty() && rstrip(before).endsWith("ة");
            return before + ordinalDef(num(m.group(2)), fem);
        });
    }

    /** كتابان، رسالتين; null for a noun whose dual is not made by adding to it (مستشفى، سماء). */
    static String dualOf(String one, boolean oblique) {
        if (one.endsWith("ة")) {
            return one.substring(0, one.length() - 1) + (oblique ? "تَيْنِ" : "تَانِ");
        }
        return one.endsWith("ى") || one.endsWith("ا") || one.endsWith("ء") || one.endsWith("و") ? null : one + (oblique ? "َيْنِ" : "َانِ");
    }

    private static String rstrip(String s) {
        int e = s.length();
        while (e > 0 && Character.isWhitespace(s.charAt(e - 1))) {
            e--;
        }
        return s.substring(0, e);
    }

    private static final Pattern ROMAN_TOKEN = p("\\b(?=[IVX]+\\b)[IVX]{1,5}\\b");

    /** The Arabic reading _x_roman gives a Roman numeral standing alone (I to XXI), or null. */
    private static final Pattern ROMAN_VALID = p("X{0,3}(?:IX|IV|V?I{0,3})");

    /** The value of a Roman numeral up to XXXIX, or 0. */
    private static int romanValue(String tok) {
        if (tok == null || tok.isEmpty() || !ROMAN_VALID.matcher(tok).matches()) {
            return 0;
        }
        int total = 0;
        int prev = 0;
        for (int i = tok.length() - 1; i >= 0; i--) {
            char c = tok.charAt(i);
            int v = c == 'X' ? 10 : c == 'V' ? 5 : 1;
            total += v < prev ? -v : v;
            prev = Math.max(prev, v);
        }
        return total;
    }

    /**
     * Fasih Android: a Roman numeral after an Arabic word is read as the definite ordinal, agreeing with that
     * word (الفصل IV: الرابع، القرن XXI: الحادي والعشرون، الحلقة IV: الرابعة، هنري IV: الرابع).
     */
    static String romanWord(String tok, String prevWord) {
        int n = PronunciationRules.on(PronunciationRules.ROMAN) ? romanValue(tok) : 0;
        if (n <= 0) {
            return null;
        }
        String w = prevWord == null ? "" : NOUN_MARKS.matcher(prevWord).replaceAll("");
        boolean fem = w.endsWith("ة") || FEM_SING.contains(w.startsWith("ال") ? w.substring(2) : w);
        return ordinalDef(n, fem);
    }

    private static String xRoman(String t) {
        final String src = t;
        return sub(ROMAN_TOKEN, t, m -> {
            String w = romanWord(m.group(), lastArabicWord(src.substring(0, m.start())));
            return w != null ? w : m.group();
        });
    }

    private static final Pattern VERSION = p("(?<![\\d.])\\d+(?:\\.\\d+){2,}(?![\\d.])");
    private static final Pattern DECIMAL = p("\\d+\\.\\d+");
    private static final Pattern ONE_TWO = p("((?:^|[\u0621-\u064A]+)\\s*)?(?<![\\d.,])([12])\\s+([\u0621-\u064A][\u0621-\u064A\u064B-\u0652]+)");
    private static final Pattern INTEGER = p("((?:^|[\u0621-\u064A]+)\\s*)?(?<!\\d)(\\d+)(?!\\d)(?=(\\s*[\u0621-\u064A\u064B-\u0652]*))");
    private static final Pattern AR_WORD = p("[\u0621-\u064A]+");
    private static final Pattern MARKS = p("[\u064B-\u0652]");
    private static final Pattern WITH_AL = p("^[وفبلك]?ال");
    /** What a screen reader says after the label of a control. */
    private static final Set<String> ROLE_WORDS = words("زر رابط مفتاح خانة عنوان");
    private static final Pattern NOUN_AFTER = p("\\s*([\u0621-\u064A\u064B-\u0652]+)");

    private static String lastArabicWord(String s) {
        Matcher m = AR_WORD.matcher(s);
        String last = null;
        while (m.find()) {
            last = m.group();
        }
        return last;
    }

    private static final Pattern POINT_OF = p("\\s*[\\u0621-\\u064A]*\\d|\\s+(?:صفر|واحد|اثن|ثلاث|أربع|خمس|ست|سبع|ثمان|تسع|عشر)");
    /** رسالتان جديدة → رسالتان جديدتان. */
    private static final Pattern DUAL_ADJECTIVE = p("(ت?َ(ان|يْن)ِ)(\\s+)(غ[\u064B-\u0652]*ي[\u064B-\u0652]*ر[\u064B-\u0652]*\\s+)?([\u0621-\u064A][\u0621-\u0652]{2,})(?![\u0621-\u064A\u064B-\u0652])");

    private static String xNumbers(String t, Set<String> counts) {
        t = sub(VERSION, t, m -> {
            String[] parts = m.group().split("\\.", -1);
            List<String> out = new ArrayList<>(parts.length);
            for (String x : parts) {
                out.add(x.length() > 1 && x.charAt(0) == '0' ? spellDigits(x) : cardinal(x));
            }
            return String.join(" نقطة ", out);
        });
        t = sub(FRACTION, t, AddonNumbers::fraction);
        t = sub(DECIMAL, t, m -> cardinalDec(m.group()));
        // One and two come after their noun, two as the dual
        final String[] src = {t};
        t = !PronunciationRules.on(PronunciationRules.DUAL) ? t : sub(ONE_TWO, t, m -> {
            int n = num(m.group(2));
            String noun = m.group(3);
            String bare = MARKS.matcher(noun).replaceAll("");
            String g1 = g(m, 1);
            String prevWord = lastArabicWord(g1);
            if (prevWord == null) {
                prevWord = "";
            }
            // «قوس مفتوح 2 قوس مغلق»: the name of a mark after the number, as in «2/ب»
            if (bare.equals("قوس") || bare.equals("حاصرة") || bare.equals("شرطة") || !bare.equals("غير") && COUNT_STOP.contains(bare) && !(bare.equals("نقطة") && !POINT_OF.matcher(src[0].substring(m.end())).lookingAt()) || bare.length() < 2 || WITH_AL.matcher(bare).find()
                    || (prevWord.startsWith("ال") && !isGenBefore(prevWord)) || prevWord.endsWith("رقم")
                    || bare.startsWith("لل") || (bare.charAt(0) == 'و' || bare.charAt(0) == 'ل' && bare.length() > 4) && !isSingular(bare) && !CountedNouns.isSingular(bare) && !CountedNouns.isPlural(bare)) {
                return m.group();
            }
            // Fasih Android: «2 غير مقروءة» counts things that are not named: اثنتان غير مقروءة, not a pair of غير
            if (bare.equals("غير")) {
                Matcher what = NOUN_AFTER.matcher(src[0]);
                what.region(m.end(), src[0].length());
                String w = what.lookingAt() ? MARKS.matcher(what.group(1)).replaceAll("") : "";
                boolean f = w.endsWith("ة") || w.endsWith("ات") || w.endsWith("تان") || w.endsWith("تين");
                boolean g = isGenBefore(prevWord);
                return g1 + (n == 1 ? (f ? "واحدة " : "واحد ") : f ? (g ? "اثنتين " : "اثنتان ") : g ? "اثنين " : "اثنان ") + noun;
            }
            // The dual already written, or «واحد» already there: the number is dropped
            if (n == 2 && isDual(bare)) {
                return g1 + noun;
            }
            if (n == 1 && ONE_ALREADY.matcher(src[0].substring(m.end())).lookingAt()) {
                return g1 + noun;
            }
            if (ROLE_WORDS.contains(bare)) {
                return m.group();                       // «2 زر»: the button named 2, not two buttons
            }
            String sing = SINGULAR.containsKey(bare) ? SINGULAR.get(bare) : CountedNouns.singularOf(bare);
            if (sing.equals(bare) && (FEM_BROKEN.contains(bare) || MASC_AT.contains(bare) || bare.endsWith("ات"))) {
                return m.group();
            }
            String prev = lastArabicWord(g1);
            // Fasih Android: money after a preposition joined to the number (ب2 ريال سعودي: بريالين)
            boolean gen = prev != null && isGenBefore(prev) || amountGenAt(src[0], m.start(2))
                    || n == 2 && NumberGrammar.oblique(src[0].substring(0, m.start(2)), sing);
            boolean fem = sing.endsWith("ة") || FEM_SING.contains(sing) || CountedNouns.isFeminineSingular(sing);
            if (n == 1) {
                return g1 + sing + (fem ? " واحدة" : " واحد");
            }
            if (sing.endsWith("ة")) {
                return g1 + sing.substring(0, sing.length() - 1) + (gen ? "تَيْنِ" : "تَانِ");
            }
            if (sing.endsWith("ى") || sing.endsWith("ا") || sing.endsWith("ء")) {
                return m.group();
            }
            return g1 + sing + (gen ? "َيْنِ" : "َانِ");
        });
        t = t.indexOf("َانِ") < 0 && t.indexOf("َيْنِ") < 0 ? t : sub(DUAL_ADJECTIVE, t, m -> {
            boolean f = m.group(1).startsWith("ت");
            String adj = MARKS.matcher(m.group(5)).replaceAll("");
            String bare = adj.endsWith("ة") ? adj.substring(0, adj.length() - 1) : adj;
            if (!PLAIN_ADJECTIVES.contains(bare)) {
                return m.group();
            }
            boolean gen = m.group(4) != null || m.group(1).contains("ي");     // غير مقروءتين: always in the genitive
            return m.group(1) + m.group(3) + (m.group(4) == null ? "" : m.group(4)) + bare + (f ? "ت" : "") + (gen ? "َيْنِ" : "َانِ");
        });
        // Fasih Android: 11..99 with a known counted noun after it: the noun in the accusative (خمسون دولارًا)
        if (PronunciationRules.on(PronunciationRules.TAMYIZ)) {
            t = fewOfSingular(t);
        }
        if (PronunciationRules.on(PronunciationRules.DUAL)) {
            t = oneOrTwoOverHundred(t);
        }
        final String[] beforeTamyiz = {t};
        t = !PronunciationRules.on(PronunciationRules.TAMYIZ) ? t : sub(TAMYIZ, t, m -> {
            String digits = m.group(1);
            if (digits.length() > 9 || (digits.length() > 1 && digits.charAt(0) == '0')
                    || !TAMYIZ_NOUNS.contains(m.group(3)) && !tamyizOfTable(beforeTamyiz[0], m)) {
                return m.group();
            }
            long n = lnum(digits) % 100;
            if (m.group(3).equals("يوم") && NAMES_NEXT.matcher(beforeTamyiz[0].substring(m.end())).lookingAt()) {
                return m.group();                       // «12 يوم الأحد»
            }
            return 11 <= n && n <= 99 ? m.group() + TAMYIZ_MARK : m.group();
        });
        // طفلًا فلسطينيًا: an adjective in the case of its noun
        t = t.indexOf(TAMYIZ_MARK) < 0 ? t : sub(TAMYIZ_ADJECTIVE, t, m -> PLAIN_ADJECTIVES.contains(MARKS.matcher(m.group(2)).replaceAll("")) ? m.group(1) + MARKS.matcher(m.group(2)).replaceAll("") + TAMYIZ_MARK : m.group(2).length() > 3 && "\u064A\u062A".indexOf(m.group(2).charAt(0)) < 0 && !NOT_NISBA.contains(m.group(2)) && m.group(2).endsWith("ي")
                && !m.group(2).startsWith("ال") ? m.group() + TAMYIZ_MARK : m.group());
        final String beforeIntegers = t;
        t = sub(INTEGER, t, m -> {
            String s = m.group(2);
            String before = g(m, 1);
            String follow = g(m, 3);
            if ((s.length() > 1 && s.charAt(0) == '0') || s.length() >= 10 && !(s.length() <= 15 && (counts.contains(s) || ROUND_BILLIONS.matcher(s).matches()))) {
                return before + spellDigits(s);
            }
            String prev = lastArabicWord(before);
            boolean gen = prev != null && isGenBefore(prev);
            Matcher noun = NOUN_AFTER.matcher(follow);
            if (!gen && noun.lookingAt() && NOUNS.containsKey(MARKS.matcher(noun.group(1)).replaceAll(""))) {
                gen = amountGenAt(beforeIntegers, m.start(2));   // Fasih Android: بعشرين ريالًا
            }
            long n = lnum(s);
            boolean fem = noun.lookingAt() && n % 100 != 1 && n % 100 != 2 && !startsNewPhrase(noun.group(1))
                    && !(n > 99 && n < 2300 && prev != null && YEAR_BEFORE.contains(prev))
                    && !(yearLike(s, "") && !noun.group(1).endsWith("ة")) && nounGender(noun.group(1), n) || n > 0 && n < 100 && ofFeminine(beforeIntegers, m.end(2));
            return before + cardinal(s, fem, gen);
        });
        return t.indexOf(TAMYIZ_MARK) < 0 ? t : sub(TAMYIZ_WORD, t, m -> accusative(m.group(1)));
    }

    private static final Pattern OF_THEM = p("^\\s+(?:منهن|من\\s+(?:هؤلاء\\s+)?ال([\u0621-\u064A]+))(?![\u0621-\u064A])");

    /** «5 من النساء»، «3 منهن»: the number agrees with what it is a part of. */
    private static boolean ofFeminine(String t, int end) {
        Matcher m = OF_THEM.matcher(t.substring(end, Math.min(t.length(), end + 60)));
        return m.find() && (m.group(1) == null || CountedNouns.genderOfPlural(m.group(1)) == 'f');
    }

    private static final Pattern FEW = p("(?:([\u0621-\u064A]+)\\s*)?(?<![\\d.,:/])(\\d{1,9})(\\s+)([\u0621-\u064A]+)(?![\u0621-\u064A\u064B-\u0652])(?:(\\s+)([\u0621-\u0652]+)(?![\u0621-\u064A\u064B-\u0652]))?(?=(\\s*:?\\s*\\d)?)");
    private static final Set<String> PLAIN_ADJECTIVES = words("جديد قديم كبير صغير وارد صادر فائت مهم هام مفتوح مغلق طويل قصير ثقيل خفيف كامل محذوف محفوظ مرسل مؤكد معلق نشط متصل إضافي "
            + "يومي شهري سنوي أسبوعي متاح جاهز مربع مكعب متتال متأخر مجاني عاجل مقروء مشترك مختلف متنوع حديث عربي أجنبي محلي سابق لاحق");

    /** The noun after 3 to 10 written in the singular, as counters and forms write it (5 دقيقة، 10 متر): its plural. */
    private static String fewOfSingular(String t) {
        return sub(FEW, t, m -> {
            String n = m.group(2);
            if (n.length() > 1 && n.charAt(0) == '0') {
                return m.group();
            }
            long r = lnum(n) % 100;
            String noun = m.group(4);
            if (r < 3 || r > 10 || yearLike(n, g(m, 1))) {
                return m.group();
            }
            String prev = g(m, 1);
            String next = g(m, 6);
            String plural = noun.equals("مليون") ? "ملايين" : noun.equals("مليار") ? "مليارات" : noun.equals("ألف") || noun.equals("الف") ? "آلاف" : CountedNouns.pluralAfterFew(noun);
            boolean label = prev.startsWith("ال") && !isGenBefore(prev) || ROLE_WORDS.contains(noun) || next.startsWith("ال") && !next.startsWith("الـ")
                    || m.group(7) != null && next.isEmpty() || prev.equals("رقم") || prev.endsWith("رقم");
            if (plural == null || label && !lnumScale(noun)) {
                return m.group();
            }
            String tail = next;
            String bareNext = MARKS.matcher(next).replaceAll("");
            if (!next.isEmpty() && PLAIN_ADJECTIVES.contains(bareNext) && !lnumScale(noun)) {
                tail = bareNext + "ة";
            }
            return m.group().substring(0, m.start(4) - m.start()) + plural + g(m, 5) + tail;
        });
    }

    private static final Set<String> YEAR_BEFORE = words("عام سنة العام السنة لعام لسنة بعام بسنة وعام وسنة موسم يناير فبراير مارس أبريل ابريل إبريل مايو يونيو يونيه يوليو يوليه أغسطس اغسطس سبتمبر أكتوبر اكتوبر نوفمبر ديسمبر "
            + "محرم رجب شعبان رمضان شوال جانفي فيفري أفريل ماي جوان جويلية أوت شباط آذار نيسان أيار حزيران تموز آب أيلول");

    /** 2007 before a noun is a year more often than a count («2007 مهرجان قرطاج»); after عام or a month any number of it is. */
    private static boolean yearLike(String n, String before) {
        if (n.length() > 4 || n.length() < 3) {
            return false;
        }
        long v = lnum(n);
        return v >= 1700 && v <= 2100 || v < 2300 && YEAR_BEFORE.contains(before);
    }

    private static boolean lnumScale(String noun) {
        return noun.equals("مليون") || noun.equals("مليار") || noun.equals("ألف") || noun.equals("الف");
    }

    private static final Pattern OVER_HUNDRED = p("(?:([\u0621-\u064A]+)\\s*)?(?<![\\d.,:/])(\\d{3,9})\\s+([\u0621-\u064A]+)(?![\u0621-\u064A\u064B-\u0652])(?!\\s+ال)");

    /** 101 and 102 of a known noun (1001 ليلة): ألف ليلة وليلة، مئة صفحة وصفحتان. */
    private static String oneOrTwoOverHundred(String t) {
        final String src = t;
        return sub(OVER_HUNDRED, src, m -> {
            long n = lnum(m.group(2));
            long r = n % 100;
            String noun = m.group(3);
            String one = noun.length() > 3 && noun.endsWith("ا") && CountedNouns.isSingular(noun.substring(0, noun.length() - 1)) ? noun.substring(0, noun.length() - 1) : noun;
            if (m.group(2).charAt(0) == '0' || r != 1 && r != 2 || yearLike(m.group(2), g(m, 1)) || !CountedNouns.isSingular(one) || ROLE_WORDS.contains(one) || NOUNS.containsKey(one) || UNIT_PLURALS.containsKey(one) || one.equals("ميل") || one.equals("قدم")) {
                return m.group();
            }
            String prev = g(m, 1);
            if (prev.startsWith("ال") && !isGenBefore(prev) || prev.endsWith("رقم")) {
                return m.group();
            }
            String before = src.substring(0, m.start(2));
            boolean gen = amountGenAt(src, m.start(2)) || NumberGrammar.oblique(before, one);
            String last = r == 1 ? one : dualOf(one, gen);
            return last == null ? m.group() : src.substring(m.start(), m.start(2)) + (n - r) + " " + one + " و" + last;
        });
    }

    /** 12 طن، 50 قرش: a noun of the table in the singular, not in construct with a definite one. */
    private static boolean tamyizOfTable(String t, Matcher m) {
        String w = m.group(3);
        if (!CountedNouns.isSingular(w) || CountedNouns.pluralAfterFew(w) == null || w.endsWith("ة")) {
            return false;
        }
        String prev = lastArabicWord(t.substring(Math.max(0, m.start() - 24), m.start()));
        if (yearLike(m.group(1), prev == null ? "" : prev)) {
            return false;
        }
        boolean label = prev != null && prev.startsWith("ال") && !isGenBefore(prev) && t.substring(0, m.start()).trim().endsWith(prev);
        return !label && !RegexCache.of("^\\s+ال|^\\s*:?\\s*\\d").matcher(t.substring(m.end(3))).find();
    }

    private static final char TAMYIZ_MARK = '\uE7FE';
    private static final Pattern TAMYIZ = p("(?<![\\d.,])(\\d+)(\\s+)([\u0621-\u064A]+)(?![\u0621-\u064A\u064B-\u0652\\d]|\\.[\u0621-\u064A])");
    private static final Pattern TAMYIZ_ADJECTIVE = p("(\uE7FE\\s+)([\u0621-\u0652]+)(?![\u0621-\u064A\u064B-\u0652])");
    private static final Set<String> NOT_NISBA = words("حوالي والتي والذي التي الذي اللاتي يعطي يأتي وتأتي ويأتي ينتهي وينتهي وتنتهي تنتهي يكفي تكفي وهي يحتوي تحتوي ويحتوي وتحتوي يمضي تمضي يجري تجري ولدي لغايتي بالتالي وبالتالي كالتالي يبني تبني يحوي تحوي ويحوي وتحوي يؤدي تؤدي يغطي تغطي ويغطي وتغطي يلتقي يرتقي يستدعي ماضي الثاني ثاني");
    private static final Pattern TAMYIZ_WORD = p("([\u0621-\u064A]+)\uE7FE");
    private static final Set<String> TAMYIZ_NOUNS = words("دولار دينار ريال درهم جنيه ليرة شيكل متر كيلومتر كيلوغرام غرام "
            + "لتر ميل سنتيمتر مليمتر ثانية دقيقة ساعة يوم أسبوع شهر عام سنة قرن رسالة ملف إشعار تعليق صورة مكالمة طلب منشور "
            + "مقطع رابط تحديث تطبيق جهاز حساب مستخدم عضو شخص صديق مجلد برنامج سطر حرف كلمة صفحة نقطة درجة مرة طالب كتاب "
            + "سؤال جواب رد متابع مشترك مرفق موعد درس");

    /** A noun or adjective in the indefinite accusative: كتاب → كتابًا، رسالة → رسالةً، مصري → مصريًا. */
    static String accusative(String w) {
        if (w == null || w.isEmpty() || w.equals("ين") || w.endsWith("و") || w.endsWith("ى") || w.endsWith("ا")
                || w.endsWith("ء") && w.length() > 1 && w.charAt(w.length() - 2) == 'ا') {
            return w;
        }
        return w.endsWith("ة") ? w + "ً" : w + "ًا";
    }

    private static String xSymbols(String t) {
        if (t.contains("©") && t.contains("حقوق")) {
            t = t.replace("©", " ");
        }
        t = RAQM_HASH.matcher(t).replaceAll("$1");
        for (Map.Entry<String, String> e : SYMBOLS.entrySet()) {
            if (t.contains(e.getKey())) {
                t = t.replace(e.getKey(), " " + e.getValue() + " ");
            }
        }
        return t;
    }

    private static final Pattern RAQM_HASH = p("(رقم\\s*)#");

    private static final String WORD = "[\u0610-\u061A\u0620-\u065F\u0660-\u0669\u0670-\u06D3\u06D5-\u06ED\u06FA-\u06FF\uFB50-\uFDFF\uFE70-\uFEFFA-Za-z0-9_]";
    private static final Pattern YEAR_AD = p("(?<![\\d:])(\\d{3,4})\\s*م(?=\\.?(?:$|[\\s.,،؛:!?؟)\\]»]))");
    private static final Pattern YEAR_WORD = p("(?:عام|سنة|عامي|سنتي|العام|السنة|توفي|ولد|حوالي سنة|القرن|هـ|ميلادي|م)[\\s\\d/\u0640،(–-]*(?:و|إلى)?\\s*$");
    private static final Pattern YEAR_AH = p("(?<![\\d:])(\\d{3,4})\\s*(?:هـ|ه)(?=\\.?(?:$|[\\s.,،؛:!?؟)\\]»]))");
    private static final List<Object[]> ABBREV_PATTERNS = new ArrayList<>();
    /** Titles before a name; read only while "read abbreviated titles" is on. */
    private static final Set<String> TITLES = new HashSet<>(Arrays.asList("أ.د.", "أ.د", "د.", "م.", "أ."));
    private static final Pattern SPACE_BEFORE_PUNCT = p(" +(?=[.,،؛:!?؟])");

    static {
        List<String[]> sorted = new ArrayList<>(Arrays.asList(ABBREV));
        sorted.sort((a, b) -> b[0].length() - a[0].length());
        for (String[] ab : sorted) {
            String esc = Pattern.quote(ab[0]);
            // Fasih Android: «د.» «أ.» are titles before a name, not letters of a dotted symbol: «5 د.أ.» is a
            // currency (دينار أردني) and «م.ب» a unit, so no single letter may follow, nor a dot come before.
            String pattern = ab[0].endsWith(".") && ab[0].length() == 2
                    // nor right after a time: «07:02 م. الرصيد» and «الساعة 7 م.» are p.m., not «مهندس»
                    ? "(?<!" + WORD + ")(?<!\\.)(?<![\\d\u0660-\u0669][:\u066B][\\d\u0660-\u0669]{2}[\\s\u00A0]{0,3})"
                    + "(?<!الساعة[\\s\u00A0]{1,3}[\\d\u0660-\u0669]{1,2}[\\s\u00A0]{0,3})" + esc + "(?=\\s*[\u0621-\u064A])"
                    + "(?![\u0621-\u064A](?![\u0621-\u064A\u064B-\u0652\u0640]))"
                    // nor the first letter of an abbreviation written with spaces (أ. ف. ب.); أ. د. محمد is two titles
                    + "(?!\\s+(?![دم]\\.)[\u0621-\u064A]\\.)"
                    : "(?<!" + WORD + ")" + esc + "(?!" + WORD + ")";
            boolean title = TITLES.contains(ab[0]);
            ABBREV_PATTERNS.add(new Object[]{p(pattern), Matcher.quoteReplacement(ab[1] + " "), title});
        }
    }

    private static final String EDGE = "[\u0621-\u0652\u0670-\u06D3A-Za-z0-9_.]";
    private static final Pattern REPUBLIC = p("(?<!" + EDGE + ")ج\\.\\s?م\\.\\s?ع(?![\u0621-\u0652])(?:\\.(?=\\s*[\u0621-\u064A(]))?");
    private static final Pattern POST_BOX = p("(?<!" + EDGE + ")ص\\.?\\s?ب\\.?(?=\\s*:?\\s*[\\d\u0660-\u0669])");
    private static final Pattern NEWS_AGENCY = p("(?<!" + EDGE + ")أ\\.\\s?([شف])\\.\\s?([أب])\\.?(?=\\s|$|[،؛:!?؟)])");
    private static final Pattern BC_SPACED = p("(?<=[\\d\u0660-\u0669])(\\s*)ق\\.\\s+م(?![\u0621-\u0652])");
    private static final Pattern TRADE_REGISTER = p("(?<!" + EDGE + ")س\\.\\s?ت\\.?(?=\\s*:?\\s*[\\d\u0660-\u0669])");
    /** A short Hijri year after its word (سنة 11 هـ); without the word it may be a class (الصف 5 هـ). */
    private static final Pattern SHORT_AH = p("((?:سنة|عام)\\s+)([\\d\u0660-\u0669]{1,2})\\s*(?:هـ|ه)(?=\\.?(?:$|[\\s.,،؛:!?؟)\\]»]))");
    private static final Pattern KILOMETRES = p("(?<=[\\d\u0660-\u0669])(\\s*)كلم(?![\u0621-\u0652])");

    /**
     * Fasih 3.2: abbreviations whose dots are not ends of sentences and that a shorter one, a currency or a title hid:
     * the Egyptian Republic (ج.م.ع), a post box, the news agencies (أ.ش.أ), BC with a space in it, a trade register, a
     * short Hijri year, kilometres written كلم. Done before the text is cut into sentences.
     */
    static String abbreviationsFirst(String t) {
        if (t == null || t.indexOf('.') < 0 && t.indexOf('ه') < 0 && t.indexOf("كلم") < 0) {
            return t;
        }
        t = REPUBLIC.matcher(t).replaceAll("جمهورية مصر العربية");
        t = POST_BOX.matcher(t).replaceAll("صُنْدُوق بَرِيد");
        t = NEWS_AGENCY.matcher(t).replaceAll("أ.$1.$2");
        t = BC_SPACED.matcher(t).replaceAll("$1ق.م");
        t = TRADE_REGISTER.matcher(t).replaceAll("سجل تجاري");
        t = SHORT_AH.matcher(t).replaceAll("$1$2 هجري");
        return KILOMETRES.matcher(t).replaceAll("$1كم");
    }

    private static String xAbbrev(String t) {
        final String years = t;
        // «500 م» is metres (Fasih said «ميلادي»); a year has its word before it, or four digits
        t = sub(YEAR_AD, years, m -> m.group(1) + (m.group(1).length() == 4 || YEAR_WORD.matcher(years.substring(0, m.start())).find()
                ? " ميلادي" : " متر"));
        t = YEAR_AH.matcher(t).replaceAll("$1 هجري");
        boolean titles = PronunciationRules.on(PronunciationRules.TITLE_DR);
        for (Object[] ab : ABBREV_PATTERNS) {
            if (!titles && (Boolean) ab[2]) {
                continue;
            }
            t = ((Pattern) ab[0]).matcher(t).replaceAll((String) ab[1]);
        }
        t = CALLED_TITLE.matcher(t).replaceAll("$1");              // يا د. أحمد: يا دكتور أحمد
        return SPACE_BEFORE_PUNCT.matcher(t).replaceAll("");
    }

    private static final Pattern CALLED_TITLE = p("(?<=(?:^|[^\u0621-\u064A])يا\\s{1,2})ال(أستاذ|دكتور|مهندس)(?= )");

    private static final String[][] HONORIFICS = {{"\uFDFA", " صلى الله عليه وسلم "}, {"\uFDFB", " جل جلاله "},
            {"\uFDFD", " بسم الله الرحمن الرحيم "}, {"(ص)", " صلى الله عليه وسلم "}, {"(صلعم)", " صلى الله عليه وسلم "},
            {"(رض)", " رضي الله عنه "}, {"(رضي)", " رضي الله عنه "}, {"(ع)", " عليه السلام "}, {"(عليه السلام)", " عليه السلام "},
            {"(رحمه الله)", " رحمه الله "}, {"(تعالى)", " تعالى "}};
    private static final Pattern SELECTORS = p("[\uFE0E\uFE0F\u200D]");
    // Fasih Android: also with decimals after it (1,250.75)
    private static final Pattern THOUSANDS = p("(?<![\\d,.])\\d{1,3}(?:,\\d{3})+(?![\\d,])");
    private static final Pattern DOT_THOUSANDS = p("(?<![\\d.])\\d{1,3}(?:\\.\\d{3}){2,}(?![\\d.])");
    // Fasih Android: not before a currency divided into a thousand named in full (85.250 دينار أردني: fils)
    private static final Pattern DOT_THOUSANDS_MONEY = p("(?<![\\d.])(\\d{1,3})\\.(\\d{3})(?=\\s*(?:ل\\.ل|ليرة|ل\\.س|دينار|ريال|درهم|جنيه|\\$|€))"
            + "(?!\\s*(?:دينار\\s+(?:أردني|اردني|كويتي|بحريني|تونسي|ليبي)|ريال\\s+عماني)(?![\u0621-\u064A]))");
    private static final Pattern ISO_DATE = p("(?<![\\d./-])(\\d{4})-(\\d{1,2})-(\\d{1,2})(?![\\d/-]|\\.\\d)");
    private static final Pattern DOT_DATE = p("(?<![\\d./])(\\d{1,2})\\.(\\d{1,2})\\.(\\d{4})(?!\\d|\\.\\d)");
    private static final Pattern CODE = p("((?:رمز|الرمز|كود|الكود|رقم الهاتف|رقم الجوال|رقم الموبايل|الهاتف|هاتف|جوال|موبايل|رقم الحساب|رمز التحقق|"
            + "كلمة المرور|الرقم السري|PIN|OTP|code)(?:\\s+الخاص بك)?(?:\\s+هو)?\\s*:?\\s*)(\\d[\\d\\s-]{2,}\\d)");
    /** The words of {@link #CODE} that are codes and not telephone or account numbers. */
    private static final Pattern CODE_WORD = p("رمز|كود|كلمة المرور|الرقم السري|PIN|OTP|code");
    private static final Pattern DASHED_PHONE = p("(?<![\\d-])(\\d{2,3})-(\\d{6,7})(?![\\d-])");
    private static final Pattern CELSIUS = p("(\\d)\\s*°\\s*(?:م|C|س)(?![\u0621-\u064Aa-zA-Z])");
    private static final Pattern FAHRENHEIT = p("(\\d)\\s*°\\s*F(?![a-zA-Z])");
    private static final String[][] VULGAR = {{"½", "نصف"}, {"¼", "ربع"}, {"¾", "ثلاثة أرباع"}, {"⅓", "ثلث"}, {"⅔", "ثلثان"},
            {"⅛", "ثمن"}};
    private static final Pattern[] VULGAR_AFTER_DIGIT = new Pattern[VULGAR.length];

    static {
        for (int i = 0; i < VULGAR.length; i++) {
            VULGAR_AFTER_DIGIT[i] = p("(\\d)\\s*" + VULGAR[i][0]);
        }
    }

    // Digits written raised or lowered never reach the engine as they are.
    private static final String SUPERSCRIPTS = "\u2070\u00B9\u00B2\u00B3\u2074\u2075\u2076\u2077\u2078\u2079";
    private static final String SUBSCRIPTS = "\u2080\u2081\u2082\u2083\u2084\u2085\u2086\u2087\u2088\u2089";
    /** 10² is ten to the power two: written as 10^2 for the math reading. */
    private static final Pattern SCRIPT_OR_FRACTION = p("[\u00B2\u00B3\u00B9\u2070-\u218B]");
    private static final Pattern SUPER_AFTER_DIGIT = p("(?<=\\d)(\u207B?)([" + SUPERSCRIPTS + "]+)");
    /** Raised or lowered digits left over (a footnote ¹, a lone ⁵), not after a Latin letter (x², H₂O). */
    private static final Pattern SCRIPT_DIGITS_LEFT = p("(?<![A-Za-z])[" + SUPERSCRIPTS + SUBSCRIPTS + "]+");

    private static String plainScriptDigits(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int d = SUPERSCRIPTS.indexOf(c);
            if (d < 0) {
                d = SUBSCRIPTS.indexOf(c);
            }
            b.append(d >= 0 ? (char) ('0' + d) : c);
        }
        return b.toString();
    }

    /** Raised or lowered digits in words, so that a footnote's number does not count the next word («كتاب² جديد»). */
    private static String spelledScript(String s) {
        String digits = plainScriptDigits(s);
        return digits.length() > 9 ? digits : cardinal(digits);
    }

    /** "№ 5" is «رقم 5», read like "#5"; "≈ 5" is «حوالي 5», and between two sides «يساوي تقريبا». */
    private static final Pattern NUMERO = p("\u2116\\s*(?=\\d)");
    private static final Pattern ABOUT = p("(?:(?<=[\\p{L}\\p{M}\\d)])(\\s*))?\u2248\\s*(?=[-\u2212]?\\d)");
    /** An area or a volume without a number: «سعر م²». */
    private static final Pattern METRE_ALONE = p("(?<![\\d\u0621-\u064A\u064B-\u0652])(?<!\\d\\s)(ال)?([كسم]?م)([²³])(?![\u0621-\u064A²³])");

    /** "$5 مليون" is five million dollars, not «خمسة دولارات مليون». */
    private static final Pattern SIGN_AND_SCALE = p("([$£€¥\u20AA\uFDFC\u20C1\u20BA\u20B9\u20BD\u20BF])\\s*(\\d+(?:[.,]\\d+)*)\\s+(ألف|آلاف|مليون|ملايين|مليار|مليارات)(?![\u0621-\u064A\u064B-\u0652])");

    /** "$5 مليون دولار", with the sign and the word: once is enough. */
    private static final Pattern SAME_UNIT_TWICE = p("(?<![\u0621-\u064A])(دولار|يورو|شيكل|ريال|روبية|روبل|بيتكوين)\\s+\\1(?![\u0621-\u064A\u064B-\u0652])");

    private static String signsBeforeNumbers(String t) {
        if (t.indexOf('\u2116') >= 0) {
            t = NUMERO.matcher(t).replaceAll("#");
        }
        if (t.indexOf('\u2248') >= 0) {
            t = sub(ABOUT, t, m -> aboutWords(m));
        }
        if (t.indexOf('²') >= 0 || t.indexOf('³') >= 0) {
            t = sub(METRE_ALONE, t, m -> {
                boolean the = m.group(1) != null;
                String unit = m.group(2).equals("م") ? "مِتْر" : m.group(2).equals("كم") ? "كِيلُومِتْر" : m.group(2).equals("سم") ? "سَنْتِيمِتْر" : "مِلِّيمِتْر";
                return (the ? "ال" + unit + " ال" : unit + " ") + (m.group(3).equals("²") ? "مُرَبَّع" : "مُكَعَّب");
            });
        }
        return t;
    }

    private static String aboutWords(Matcher m) {
        return m.group(1) == null ? "حوالي " : " يساوي تقريبا ";
    }

    /** Fractions without a word of their own (⅕, ⅜...) become 1/5, 3/8, as the add-on's unicode fold does. */
    private static String otherFractions(String t) {
        StringBuilder b = null;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c >= '\u2150' && c <= '\u218B' && c != '\u2153' && c != '\u2154' && c != '\u215B') {
                String n = java.text.Normalizer.normalize(String.valueOf(c), java.text.Normalizer.Form.NFKC)
                        .replace('\u2044', '/');
                if (!n.equals(String.valueOf(c))) {
                    if (b == null) {
                        b = new StringBuilder(t.substring(0, i));
                    }
                    b.append(n);
                    continue;
                }
            }
            if (b != null) {
                b.append(c);
            }
        }
        return b == null ? t : b.toString();
    }
    private static final Pattern NEGATIVE = p("(?:(?<=^)|(?<=[\\s(:=]))[-−](?=\\d)");
    private static final Pattern PAGE_PART = p("(?<![\u0600-\u06FF\\w])(ص|ج|ع|ط)\\.?\\s*(\\d{1,4})(?!\\d)");
    private static final Pattern WAW_NUMBER = p("(?<![\u0621-\u064A])و\\s+(?=\\d)");
    private static final Pattern UNDERSCORE = p("(?<=[\u0621-\u064A\\w])_(?=[\u0621-\u064A\\w])");
    private static final Pattern SPACED_RANGE = p("(?<=\\d) [-–] (?=\\d)");
    private static final Pattern VERSION_WORD = p("((?:ال)?(?:إصدار|اصدار|نسخة|تحديث)\\s+|[vV]\\s?)(\\d+)\\.(\\d+)(?![\\d.])");
    private static final Pattern LIST_LETTER = p("(?:(?<=^)|(?<=\\n))\\s*([أبجدهوزحطي])[).-]\\s+");
    /**
     * «د. محمد», «م. أحمد» at the start of the text: an abbreviated title read in full (أ.د. أستاذ دكتور, د. دكتور,
     * أ. أستاذ, م. مهندس, ش. شيخ), unless the next word starts with ال (a list item: «د. التحقق»).
     */
    private static final Pattern TITLE_ABBR = p("^\\s*(أ\\.\\s?د|د|أ|م|ش)\\.\\s+(?=[\u0621-\u064A])(?!ال)");
    /** 7-12-2026: day-month-year with dashes is a date (validated), read like 7/12/2026. */
    private static final Pattern DASH_DATE = p("(?<![\\d./\\-])(\\d{1,2})-(\\d{1,2})-(\\d{4})(?![\\d/\\-]|\\.\\d)");
    /** 2026/12/07: year/month/day with slashes (validated), read like 7/12/2026. */
    private static final Pattern SLASH_ISO = p("(?<![\\d./\\-])(\\d{4})/(\\d{1,2})/(\\d{1,2})(?![\\d/\\-]|\\.\\d)");
    /** 5-2=3: a dash between two numbers followed by = is minus, not a range. */
    private static final Pattern MINUS_BEFORE_EQ = p("(?<=\\d)\\s*[-−–]\\s*(?=\\d+(?:\\.\\d+)?\\s*=)");
    /** %50 / ٪50: the sign written before the number. */
    private static final Pattern PERCENT_BEFORE = p("(?<![\\d.,%٪\\p{L}\uE000-\uF8FF])(?<![\\d\uE000-\uF8FF]\\s)[%٪]\\s?(\\d+(?:\\.\\d+)?)(?![\\d.,/:٫٬\\-]|\\s*[%٪])");
    /** «رقم الطلب #4521»: # is not read when رقم is one of the two words before it. */
    private static final Pattern HASH_AFTER_RAQM = p("((?:^|(?<=[^\\u0621-\\u064A]))(?:[وفبلك]?(?:ال)?رقم)(?:\\s+[\\u0621-\\u064A\\u064B-\\u0652]+)?\\s*)#\\s*(?=\\d)");

    private static String validDate(int d, int mo, String y) {
        return 1 <= d && d <= 31 && 1 <= mo && mo <= 12 && d <= (lnum(y) < 1700 ? 30 : daysInMonth(mo, lnum(y))) ? d + "/" + mo + "/" + y : null;
    }

    /** The days of month {@code mo} (1-12) in year {@code y}: February has 29 in a leap year (Gregorian). */
    static int daysInMonth(int mo, long y) {
        if (mo == 2) {
            boolean leap = (y % 4 == 0 && y % 100 != 0) || y % 400 == 0;
            return leap ? 29 : 28;
        }
        return mo == 4 || mo == 6 || mo == 9 || mo == 11 ? 30 : 31;
    }
    private static final Map<String, String> LIST_LETTERS = new HashMap<>();

    private static final Pattern LIST_LINE = p("(?m)^([ \\t]*)(?:([أبجدهوزحطي])\u0640?[)-]|([بجهوزحطي])\u0640?\\.|(أ)\\.(?=[^\\n]*\\n[ \\t]*ب[.)-]))[ \\t]+(?=\\S)");
    /** «د.» right after a line that starts with «ج.» is the list's fourth item, not a doctor. */
    private static final Pattern LIST_DAL = p("((?:^|\\n)[ \\t]*ج[.)-][^\\n]*\\n[ \\t]*)د\\.(?=[ \\t]+\\S)");

    /**
     * Fasih 3.1: the letters that number the lines of a list, named before the text is cut at its dots («ج. ثالثًا» was
     * cut after the dot, and the letter was heard as its sound).
     */
    static String listLines(String text) {
        if (text == null || !PronunciationRules.on(PronunciationRules.LIST_LETTERS)
                || text.indexOf('.') < 0 && text.indexOf(')') < 0 && text.indexOf('-') < 0) {
            return text;
        }
        text = LIST_DAL.matcher(text).replaceAll("$1د)");
        return sub(LIST_LINE, text, m -> m.group(1)
                + LIST_LETTERS.get(m.group(2) != null ? m.group(2) : m.group(3) != null ? m.group(3) : m.group(4)) + "، ");
    }

    /** The reading of a list letter (أ ب ج...), or null. */
    static String listLetterName(String letter) {
        return LIST_LETTERS.get(letter);
    }

    static {
        String[] kv = {"أ", "أَلِفْ", "ب", "بَاءْ", "ج", "جِيمْ", "د", "دَالْ", "ه", "هَاءْ", "و", "وَاوْ", "ز", "زَايْ", "ح", "حَاءْ", "ط", "طَاءْ", "ي", "يَاءْ"};
        for (int i = 0; i < kv.length; i += 2) {
            LIST_LETTERS.put(kv[i], kv[i + 1]);
        }
    }

    private static final String[][] UNITS = {{"كم²", "كيلومتر مربع"}, {"سم²", "سنتيمتر مربع"}, {"مم²", "مليمتر مربع"},
            {"كم³", "كيلومتر مكعب"}, {"سم³", "سنتيمتر مكعب"}, {"مم³", "مليمتر مكعب"}, {"م³", "متر مكعب"},
            {"كم\\s*/\\s*س(?:اعة)?", "كيلومتر في الساعة"}, {"كم", "كيلومتر"}, {"سم", "سنتيمتر"},
            {"مم", "مليمتر"}, {"كغ|كجم", "كيلوغرام"}, {"غ|جم", "غرام"}, {"مل", "مليلتر"}, {"ل(?!\\.)", "لتر"}, {"م²", "متر مربع"},
            {"km/h", "كيلومتر في الساعة"}, {"kg", "كيلوغرام"}, {"km", "كيلومتر"}, {"cm", "سنتيمتر"},
            {"GB|غيغا|ج\\.ب|جب", "غيغابايت"}, {"MB|ميغا|م\\.ب|مب", "ميغابايت"}, {"KB|ك\\.ب|كب", "كيلوبايت"}, {"TB", "تيرابايت"}};
    private static final Pattern[] UNIT_PATTERNS = new Pattern[UNITS.length];

    static {
        for (int i = 0; i < UNITS.length; i++) {
            UNIT_PATTERNS[i] = p("(\\d)\\s*(?:" + UNITS[i][0] + ")(?![\u0621-\u064Aa-zA-Z²³/])");
        }
    }

    /** Fasih Android: the plural of a unit after 3–10 (خمسة كيلومترات); data units stay as they are. */
    private static final Map<String, String> UNIT_PLURALS = new HashMap<>();

    static {
        String[] kv = {"كيلومتر", "كيلومترات", "سنتيمتر", "سنتيمترات", "مليمتر", "مليمترات", "متر", "أمتار",
                "كيلوغرام", "كيلوغرامات", "غرام", "غرامات", "مليلتر", "مليلترات", "لتر", "لترات"};
        for (int i = 0; i < kv.length; i += 2) {
            UNIT_PLURALS.put(kv[i], kv[i + 1]);
        }
    }

    /** "كيلومتر مربع" → "كيلومترات مربعة", "كيلومتر في الساعة" → "كيلومترات في الساعة"; null for none. */
    private static String unitPlural(String unit) {
        String[] w = unit.split(" ");
        String head = UNIT_PLURALS.get(w[0]);
        if (head == null) {
            return null;
        }
        if (w.length == 2 && (w[1].equals("مربع") || w[1].equals("مكعب"))) {
            return head + " " + w[1] + "ة";
        }
        return head + unit.substring(w[0].length());
    }

    /**
     * A square or cubic unit after a lone 1 or 2: "كيلومتر مربع واحد", "كيلومتران مربعان" (genitive "كيلومترين
     * مربعين"), as the dual rule reads other nouns; null otherwise.
     */
    private static String oneOrTwoUnit(String t, int digit, String unit) {
        String[] w = unit.split(" ");
        if (w.length != 2 || !(w[1].equals("مربع") || w[1].equals("مكعب")) || !PronunciationRules.on(PronunciationRules.DUAL)) {
            return null;
        }
        char c = t.charAt(digit);
        if (c != '1' && c != '2' || digit > 0 && (Character.isDigit(t.charAt(digit - 1))
                || (t.charAt(digit - 1) == '.' || t.charAt(digit - 1) == ',') && digit > 1 && Character.isDigit(t.charAt(digit - 2)))) {
            return null;
        }
        if (c == '1') {
            return unit + " واحد";
        }
        String end = amountGenAt(t, digit) ? "ين" : "ان";
        return w[0] + end + " " + w[1] + end;
    }

    /** Whether the whole number ending at {@code end} counts 11–99 (also 112) while the tamyiz rule is on. */
    private static boolean tamyizCount(String t, int end) {
        if (!PronunciationRules.on(PronunciationRules.TAMYIZ)) {
            return false;
        }
        int start = end;
        while (start > 0 && Character.isDigit(t.charAt(start - 1))) {
            start--;
        }
        if (start > 1 && (t.charAt(start - 1) == '.' || t.charAt(start - 1) == ',') && Character.isDigit(t.charAt(start - 2))) {
            return false;
        }
        String n = t.substring(start, end);
        if (n.isEmpty() || n.length() > 9 || n.length() > 1 && n.charAt(0) == '0') {
            return false;
        }
        long r = lnum(n) % 100;
        return r >= 11 && r <= 99;
    }

    /** Whether the whole number ending at {@code end} counts 3–10 (also 103, 1005), without decimals or leading 0. */
    private static boolean pluralCount(String t, int end) {
        int start = end;
        while (start > 0 && Character.isDigit(t.charAt(start - 1))) {
            start--;
        }
        if (start > 0 && (t.charAt(start - 1) == '.' || t.charAt(start - 1) == ',')
                && start > 1 && Character.isDigit(t.charAt(start - 2))) {
            return false;
        }
        String n = t.substring(start, end);
        if (n.isEmpty() || n.length() > 9 || n.length() > 1 && n.charAt(0) == '0') {
            return false;
        }
        long r = lnum(n) % 100;
        return r >= 3 && r <= 10;
    }

    private static final Pattern ONE_TWO_SCALE = p("(?<![\\d.,/:\\-])([12])\\s(ألف|الف|مليون|مليار)(?![\u0621-\u064A])");
    private static final Pattern RANGE = p("(?<=\\d)[-–](?=\\d)(?!\\d{1,2}[-/]\\d)");
    private static final Pattern MULTI_SPACE = p("\\s{2,}");

    /** ar_textnorm.normalize: numbers, dates, symbols and the rest of written text, as spoken Arabic. */
    static String normalize(String text) {
        return normalize(text, naturalTimeSetting());
    }

    /** «من 9 ص إلى 5 م»، «9 ص - 5 م»: hours of the day, as Fasih 1.0 read them. */
    private static final Pattern HOUR_LETTERS = p("(?<![\\d:.,/])(1[0-2]|[1-9])\\s*([صم])\\s*(إلى|الى|حتى|-|–)\\s*(1[0-2]|[1-9])\\s*([صم])(?![\u0621-\u064A\\d.])");
    /** «12,5»: a comma between a number and one or two digits is the point of a decimal; «1,2,3» is a list. */
    private static final Pattern DEC_COMMA = p("(?<![\\d,.])(\\d{1,9}),(\\d{1,2})(?![\\d,.]\\d|\\d)");
    /** «.5»: a decimal written without its zero. */
    private static final Pattern NO_ZERO = p("(?:(?<=^)|(?<=[\\s(+$£€-]))\\.(?=\\d+(?![\\d.]))");
    /** «-5°», «90°»: degrees, counted with their number. */
    private static final Pattern DEGREE_SIGN = p("(\\d)\\s*°(?!\\s*[A-Za-z\u0621-\u064A])");
    /** Latin letters one by one («G H I»): not Roman numerals. */
    private static final Pattern SPELLED_LATIN = p("(?<![A-Za-z])[A-Z] [A-Z] [A-Z](?![A-Za-z])");
    /** «9 ص»، «9 م» at the end of a phrase: an hour, as Fasih 1.0 read it. */
    private static final Pattern HOUR_ALONE = p("(?<![\\d:.,/-])(1[0-2]|[1-9])\\s*([صم])(?=\\s*(?:$|[،,؛\n]|\\.\\s*$))");
    private static final Pattern METRES = p("(?<![\\d:.,/-])(\\d{1,9})\\s*م(?![\u0621-\u064A\u064B-\u0652]|\\.[\u0621-\u064A])");
    private static final Pattern MEASURED = p("(?:مساحة|بمساحة|المساحة|مسافة|بعد|طول|بطول|ارتفاع|بارتفاع|عرض|بعرض|عمق|بعمق|قطر|سباق|المسافة|الطول|الارتفاع|العرض|العمق|زائد|ناقص|[+×=]|(?:طول|ارتفاع|عرض|عمق|قطر|مسافت|بعد)(?:ه|ها))[\\s:\u0640]*$");
    /** «5 - 3» with spaces and the larger number first is a subtraction. */
    private static final Pattern SPACED_MINUS = p("^\\s*(\\d{1,9}) [-−] (\\d{1,9})\\s*$");
    private static final Pattern LONG_DIGIT_RUN = p("\\d{16,}");

    /** One dash between two numbers, with nothing more joined to them. */
    private static final Pattern ONE_RANGE = p("(?<![\\d\\-\u2013/.:,])(\\d+(?:[.:,]\\d+)*)[-\u2013](\\d+(?:[.:,]\\d+)*)(?![\\-\u2013/]?\\d)");
    private static final Pattern PLAIN_DATE = p("(?<![\\d./\\-])(\\d{1,4})([/\\-])(\\d{1,2})\\2(\\d{2,4})(?![\\d/\\-]|\\.\\d)");

    /**
     * The signs of numbers in Arabic words, for a text whose numbers a voice of another language says: it says the
     * numbers alone, so a date, a minus or a range has to be in words before («-5» was read "5").
     */
    static String signsSaid(String t) {
        if (t.indexOf('-') < 0 && t.indexOf('\u2212') < 0 && t.indexOf('\u2013') < 0 && t.indexOf('/') < 0 && t.indexOf('.') < 0) {
            return t;
        }
        if (PronunciationRules.on(PronunciationRules.DATES)) {
            t = ISO_DATE.matcher(t).replaceAll("$3/$2/$1");
            t = DOT_DATE.matcher(t).replaceAll("$1/$2/$3");
            t = sub(SLASH_ISO, t, m -> {
                String v = validDate(num(m.group(3)), num(m.group(2)), m.group(1));
                return v != null ? v : m.group();
            });
            t = sub(DASH_DATE, t, m -> {
                String v = validDate(num(m.group(1)), num(m.group(2)), m.group(3));
                return v != null ? v : m.group();
            });
        } else {
            t = sub(PLAIN_DATE, t, m -> {
                String sign = m.group(2).equals("/") ? " على " : " ناقص ";
                return m.group(1) + sign + m.group(3) + sign + m.group(4);
            });
        }
        t = MINUS_BEFORE_EQ.matcher(t).replaceAll(" ناقص ");
        if (PronunciationRules.on(PronunciationRules.NEGATIVE)) {
            t = NEGATIVE.matcher(t).replaceAll("سالب ");
        }
        final String to = PronunciationRules.on(PronunciationRules.RANGES) ? " إلى " : " ناقص ";
        t = SPACED_RANGE.matcher(t).replaceAll(to);
        return sub(ONE_RANGE, t, m -> {
            int first = m.group(1).length();
            int second = m.group(2).length();
            // 0791234567-12: no range
            return Math.max(first, second) > 5 && Math.abs(first - second) > 2 ? m.group() : m.group(1) + to + m.group(2);
        });
    }

    /** {@link #normalize(String)} with the reading of clock times given (natural: the add-on's). */
    /** Three numbers or more joined by dashes ("3-0-0", "1-2-3-4"): read one by one, not as a sum or a range. */
    private static final Pattern DASH_CHAIN = p("(?<![\\d\\-/.:])\\d{1,3}(?:[-\u2013]\\d{1,3}){2,}(?![\\d\\-/.:])");

    /**
     * "3-0-0" was read «ثلاثة ناقص صفر إلى صفر». The numbers of such a chain are read one after the other,
     * with a comma between them; a date written so ("19-12-26") is left to the date rules.
     */
    static String dashChains(String text) {
        if (text == null || text.indexOf('-') < 0 && text.indexOf('\u2013') < 0) {
            return text;
        }
        Matcher m = DASH_CHAIN.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuffer sb = new StringBuffer();
        do {
            String[] parts = RegexCache.of("[-\u2013]").split(m.group());
            boolean date = parts.length == 3 && parts[0].length() <= 2 && parts[1].length() <= 2 && parts[2].length() >= 2
                    && Integer.parseInt(parts[0]) >= 1 && Integer.parseInt(parts[0]) <= 31
                    && Integer.parseInt(parts[1]) >= 1 && Integer.parseInt(parts[1]) <= 12;
            // a date with a two-digit year ("19-12-26") is read as the same date written with slashes, which the date
            // rules know (with dashes it was «تسعة عشر ناقص اثني عشر إلى ستة وعشرين»)
            String said = date ? (PronunciationRules.on(PronunciationRules.DATES) && parts[2].length() == 2
                    ? String.join("/", parts) : m.group()) : String.join("، ", parts);
            m.appendReplacement(sb, Matcher.quoteReplacement(said));
        } while (m.find());
        m.appendTail(sb);
        return sb.toString();
    }

    private static final Pattern MIN_SEC_UNIT = p("(?<![\\d:])(\\d{1,3}):([0-5]\\d)\\s*(?:دقيقة|دقائق|دقيقه)(?![\u0621-\u064A])");
    private static final Pattern HOUR_MIN_UNIT = p("(?<![\\d:])(\\d{1,3}):([0-5]\\d)(?::([0-5]\\d))?\\s*(?:ساعة|ساعات|ساعه)(?![\u0621-\u064A])");

    /**
     * A duration whose unit is written after it ("3:20 دقيقة", "1:30 ساعة") was read with the unit said
     * twice («ثلاث دقائق وعشرون ثانيةً دقيقة»); it is written with the duration letters the rules read ("3 د 20 ث").
     */
    static String unitColonDurations(String t) {
        if (t == null || t.indexOf(':') < 0 || !PronunciationRules.on(PronunciationRules.DURATIONS)) {
            return t;
        }
        t = sub(MIN_SEC_UNIT, t, m -> m.group(1) + " د" + part(m.group(2), " ث"));
        return sub(HOUR_MIN_UNIT, t, m -> m.group(1) + " س" + part(m.group(2), " د") + part(m.group(3), " ث"));
    }

    private static String part(String n, String unit) {
        return n == null || Integer.parseInt(n) == 0 ? "" : " " + Integer.parseInt(n) + unit;
    }

    static String normalize(String text, boolean natural) {
        if (text == null || text.trim().isEmpty()) {
            return text;
        }
        try {
            String t = unitColonDurations(dashChains(isoAndScale(toAsciiDigits(abbreviationsFirst(NumberContext.prepare(text))))));
            // 2 مليون دولار is مليونا دولار, not «اثنان مليون دولار»; 1 ألف is ألف
            t = signsBeforeNumbers(t);
            t = sub(SIGN_AND_SCALE, t, m -> m.group(2) + " " + m.group(3) + " " + CURRENCY.get(m.group(1)));
            t = SAME_UNIT_TWICE.matcher(t).replaceAll("$1");
            t = sub(ONE_TWO_SCALE, t, m -> m.group(1) + (m.group(2).equals("ألف") || m.group(2).equals("الف") ? "000"
                    : m.group(2).equals("مليون") ? "000000" : "000000000"));
            // A run of 16 digits or more (a hash, a code, a log line) is no number anyone reads: it is read in the
            // way chosen for codes before the other rules, which would otherwise spend time on it that grows with its square
            t = sub(LONG_DIGIT_RUN, t, m -> " " + inGroups(m.group(), false) + " ");
            if (SCRIPT_OR_FRACTION.matcher(t).find()) {
                t = sub(SUPER_AFTER_DIGIT, t, m -> (m.group(1).isEmpty() ? "^" : " أُس سالب ") + plainScriptDigits(m.group(2)));
                t = otherFractions(t);
            }
            t = sub(SPACED_DIGITS, t, m -> (m.group(1) != null ? "و" : "")
                    + spellDigits(NON_DIGIT.matcher(m.group()).replaceAll("")));
            t = sub(HOUR_LETTERS, t, m -> m.group(1) + ":00 " + m.group(2) + " " + (m.group(3).length() > 1 ? m.group(3) : "إلى") + " "
                    + m.group(4) + ":00 " + m.group(5));
            final String hours = t;
            t = sub(METRES, hours, m -> {
                if (!MEASURED.matcher(hours.substring(0, m.start())).find()) {
                    return m.group();
                }
                long n = lnum(m.group(1));
                return m.group(1) + (n % 100 >= 3 && n % 100 <= 10 ? " أمتار" : " متر");
            });
            t = HOUR_ALONE.matcher(t).replaceAll("$1:00 $2");
            t = sub(SPACED_MINUS, t, m -> lnum(m.group(1)) > lnum(m.group(2)) ? m.group(1) + " ناقص " + m.group(2) : m.group());
            t = DEC_COMMA.matcher(t).replaceAll("$1.$2");
            t = NO_ZERO.matcher(t).replaceAll("0.");
            t = DEGREE_SIGN.matcher(t).replaceAll("$1 درجة");
            t = preMath(t);
            t = t.replace('\u066B', '.').replace('\u066C', ',');
            if (PronunciationRules.on(PronunciationRules.HONORIFICS)) {
                for (String[] h : HONORIFICS) {
                    t = t.replace(h[0], h[1]);
                }
            }
            t = SELECTORS.matcher(t).replaceAll("");
            // Abbreviated durations ("3 س 16 د") and data-rate units ("2 م.ب/ث"), each with its own switch.
            t = ArabicCountHelper.expandUnits(t);
            t = ArabicCountHelper.expandUnitDurations(t);
            final Set<String> counts = new HashSet<>();          // «123,456,789»: its commas say that it is no phone number
            t = sub(THOUSANDS, t, m -> {
                String n = m.group().replace(",", "");
                counts.add(n);
                return n;
            });
            t = sub(DOT_THOUSANDS, t, m -> m.group().replace(".", ""));
            t = DOT_THOUSANDS_MONEY.matcher(t).replaceAll("$1$2");
            // Each step below that a user can turn off is asked about (pronunciation rules screen).
            boolean dates = PronunciationRules.on(PronunciationRules.DATES);
            if (dates) {
                t = ISO_DATE.matcher(t).replaceAll("$3/$2/$1");
                t = DOT_DATE.matcher(t).replaceAll("$1/$2/$3");
                t = sub(SLASH_ISO, t, m -> {
                    String v = validDate(num(m.group(3)), num(m.group(2)), m.group(1));
                    return v != null ? v : m.group();
                });
            }
            // Fasih Android: arithmetic, "#" after رقم and a percent sign before the number are always read
            t = MINUS_BEFORE_EQ.matcher(t).replaceAll(" ناقص ");
            t = HASH_AFTER_RAQM.matcher(t).replaceAll("$1");
            t = sub(PERCENT_BEFORE, t, m -> m.group(1) + "%");
            final boolean codes = PronunciationRules.on(PronunciationRules.CODES);
            t = sub(CODE, t, m -> {
                String name = m.group(1) + (Character.isLetter(m.group(1).charAt(m.group(1).length() - 1)) ? " " : "");
                if (CODE_WORD.matcher(name).find()) {         // the way chosen for telephone numbers is not that of codes
                    String[] sent = codes ? null : PhoneNumberHelper.longAsSent(m.group(2));
                    return codes ? name + spellDigits(NON_DIGIT.matcher(m.group(2)).replaceAll("")) : sent != null ? name + groupWords(sent) : m.group();
                }
                return name + inGroups(m.group(2), !m.group(1).contains("الحساب"));
            });
            if (PhoneNumberHelper.STYLE_PAIRS.equals(PronunciationRules.choice(PhoneNumberHelper.PREF_STYLE))) {
                t = sub(NUMBER_OF, t, m -> m.group(1) + inGroups(m.group(2), false));
            }
            t = sub(DASHED_PHONE, t, m -> inGroups(m.group(), true));
            if (dates) {
                // after the codes, so that «رقم الهاتف 01-10-2030» stays a telephone number
                t = sub(DASH_DATE, t, m -> {
                    String v = validDate(num(m.group(1)), num(m.group(2)), m.group(3));
                    return v != null ? v : m.group();
                });
            }
            if (PronunciationRules.on(PronunciationRules.DEGREES)) {
                t = CELSIUS.matcher(t).replaceAll("$1 درجة مئوية");
                t = FAHRENHEIT.matcher(t).replaceAll("$1 درجة فهرنهايت");
            }
            for (int i = 0; i < VULGAR.length; i++) {
                // 3½ is three and a half (ثلاثة ونصف), not "three half"
                t = VULGAR_AFTER_DIGIT[i].matcher(t).replaceAll("$1 و" + VULGAR[i][1] + " ");
                t = t.replace(VULGAR[i][0], " " + VULGAR[i][1] + " ");
            }
            if (PronunciationRules.on(PronunciationRules.NEGATIVE)) {
                t = NEGATIVE.matcher(t).replaceAll("سالب ");
            }
            t = !PronunciationRules.on(PronunciationRules.PAGE_PART) ? t : sub(PAGE_PART, t, m -> {
                String w;
                switch (m.group(1)) {
                    case "ص":
                        w = "صفحة";
                        break;
                    case "ج":
                        w = "الجزء";
                        break;
                    case "ع":
                        w = "العدد";
                        break;
                    default:
                        w = "الطبعة";
                        break;
                }
                int part = num(m.group(2));
                if (!w.equals("صفحة") && !w.equals("العدد") && part >= 1 && part <= 99) {
                    return w + " " + ordinalDef(part, w.endsWith("ة"));      // ج 2، ط 2
                }
                return w + " " + cardinal(m.group(2));
            });
            t = WAW_NUMBER.matcher(t).replaceAll("و");
            t = UNDERSCORE.matcher(t).replaceAll(" ");
            boolean ranges = PronunciationRules.on(PronunciationRules.RANGES);
            if (ranges && t.indexOf('=') < 0) {
                t = SPACED_RANGE.matcher(t).replaceAll(" إلى ");
            }
            t = sub(VERSION_WORD, t, m -> m.group(1) + cardinal(m.group(2)) + " نقطة " + cardinal(m.group(3)));
            if (PronunciationRules.on(PronunciationRules.TITLE_DR)) {
                Matcher title = TITLE_ABBR.matcher(t);
                if (title.find()) {
                    String abbr = RegexCache.of("\\s").matcher(title.group(1)).replaceAll("");
                    String word = "أ.د".equals(abbr) ? "الأستاذ الدكتور" : "د".equals(abbr) ? "الدكتور"
                            : "أ".equals(abbr) ? "الأستاذ" : "م".equals(abbr) ? "المهندس" : "الشيخ";
                    t = t.substring(0, title.start()) + word + " " + t.substring(title.end());
                }
            }
            if (PronunciationRules.on(PronunciationRules.LIST_LETTERS)) {
                t = sub(LIST_LETTER, t, m -> LIST_LETTERS.get(m.group(1)) + "، ");
            }
            if (PronunciationRules.on(PronunciationRules.UNITS)) {
                for (int i = 0; i < UNIT_PATTERNS.length; i++) {
                    final String unit = UNITS[i][1];
                    final String plural = unitPlural(unit);
                    if (plural == null) {
                        t = UNIT_PATTERNS[i].matcher(t).replaceAll("$1 " + unit);
                        continue;
                    }
                    final String src = t;
                    t = sub(UNIT_PATTERNS[i], src, m -> {
                        String one = oneOrTwoUnit(src, m.start(1), unit);
                        if (one != null) {
                            return one;
                        }
                        if (pluralCount(src, m.end(1))) {
                            return m.group(1) + " " + plural;
                        }
                        String[] w = unit.split(" ");
                        if (w.length == 2 && (w[1].equals("مربع") || w[1].equals("مكعب")) && tamyizCount(src, m.end(1))) {
                            return m.group(1) + " " + accusative(w[0]) + " " + accusative(w[1]);   // كيلومترًا مربعًا
                        }
                        return m.group(1) + " " + unit;
                    });
                }
            }
            t = sub(SCRIPT_DIGITS_LEFT, t, m -> " " + spelledScript(m.group()) + " ");
            if (ranges) {
                t = RANGE.matcher(t).replaceAll(" إلى ");
            }
            t = xAbbrev(t);
            if (dates) {
                t = xDates(t);
            }
            t = xTimes(t, natural);
            t = xCurrency(t);
            t = sub(LEFT_DICT_SYMBOL, t, m -> DICT_SYMBOL_READING.get(m.group(1)));
            t = xPercent(t);
            t = xMath(t);
            if (PronunciationRules.on(PronunciationRules.ROMAN) && !SPELLED_LATIN.matcher(t).find()) {
                t = xRoman(t);
            }
            t = xOrdinals(t);
            t = xPhone(t, counts);
            t = xNumbers(t, counts);
            t = xSymbols(t);
            t = MULTI_SPACE.matcher(t).replaceAll(" ").trim();
            return t.isEmpty() ? text : NumberGrammar.vowel(toAsciiDigits(text), t);
        } catch (RuntimeException | StackOverflowError e) {
            return text;
        }
    }
}
