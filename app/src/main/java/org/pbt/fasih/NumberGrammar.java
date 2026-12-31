package org.pbt.fasih;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The case endings of a number written in words. The number rules write bare words («خمس وثلاثون») and the
 * diacritizer used to guess the ending of each word on its own, so the words of one number could disagree («خَمْسَ
 * وَثَلَاثُونَ دَرَجَةً») or be plainly wrong («مِلْيُونَ وَمِئَتَانِ أَلْفَ نَسَمَة»). Here the number gets one case, from the words
 * before it, and every word of it is vowelled by the grammar of Arabic numbers; the diacritizer keeps marks that are
 * already written. Only numbers that Fasih itself wrote are touched, never number words the writer typed.
 */
final class NumberGrammar {
    private static final char NOM = 'N';
    private static final char ACC = 'A';
    private static final char GEN = 'G';

    private static final Pattern WORD = Pattern.compile("[\u0621-\u064A\u064B-\u0652\u0670\u0671]+");
    private static final Pattern MARKS = Pattern.compile("[\u064B-\u0652\u0670\u0640]");

    /** The stem of each word, vowelled up to its last letter. */
    private static final Map<String, String> UNITS = new HashMap<>();
    private static final Map<String, String> TENS = new HashMap<>();
    /** ثلاثمئة...: the part before مئة, which takes the case; مئة itself is then always genitive. */
    private static final Map<String, String> HUNDREDS = new HashMap<>();
    private static final Map<String, String> SCALES = new HashMap<>();
    private static final Map<String, String> SCALE_PLURALS = new HashMap<>();
    /** The dual, without its ending: مئت، ألف، مليون. */
    private static final Map<String, String> DUALS = new HashMap<>();

    static {
        put(UNITS, "ثلاثة", "ثَلَاثَة", "أربعة", "أَرْبَعَة", "خمسة", "خَمْسَة", "ستة", "سِتَّة", "سبعة", "سَبْعَة", "ثمانية", "ثَمَانِيَة",
                "تسعة", "تِسْعَة", "عشرة", "عَشَرَة", "ثلاث", "ثَلَاث", "أربع", "أَرْبَع", "خمس", "خَمْس", "ست", "سِتّ", "سبع", "سَبْع",
                "ثماني", "ثَمَان", "تسع", "تِسْع", "عشر", "عَشْر");
        put(TENS, "عشر", "عِشْر", "ثلاث", "ثَلَاث", "أربع", "أَرْبَع", "خمس", "خَمْس", "ست", "سِتّ", "سبع", "سَبْع", "ثمان", "ثَمَان", "تسع", "تِسْع");
        put(HUNDREDS, "ثلاث", "ثَلَاث", "أربع", "أَرْبَع", "خمس", "خَمْس", "ست", "سِتّ", "سبع", "سَبْع", "ثمان", "ثَمَان", "تسع", "تِسْع");
        put(SCALES, "ألف", "أَلْف", "مليون", "مِلْيُون", "مليار", "مِلْيَار", "تريليون", "تِرِيلْيُون");
        put(SCALE_PLURALS, "آلاف", "آلَاف", "ملايين", "مَلَايِين", "مليارات", "مِلْيَارَات", "تريليونات", "تِرِيلْيُونَات");
        put(DUALS, "مئت", "مِئَت", "ألف", "أَلْف", "مليون", "مِلْيُون", "مليار", "مِلْيَار", "تريليون", "تِرِيلْيُون");
    }

    private static void put(Map<String, String> map, String... kv) {
        for (int i = 0; i < kv.length; i += 2) {
            map.put(kv[i], kv[i + 1]);
        }
    }

    private static Set<String> words(String s) {
        return new HashSet<>(Arrays.asList(s.trim().split("\\s+")));
    }

    /** After these the number is genitive: prepositions, and nouns said together with their number. */
    private static final Set<String> GEN_BEFORE = words("في من إلى الى على علي عن منذ مذ بعد قبل خلال حوالي حوالى نحو لمدة مدة عام سنة العام السنة "
            + "بين أكثر أقل أي كل عند غير سوى قرابة زهاء قدر بقدر بمقدار مقدار نسبة بنسبة ونسبة سعر بسعر ثمن بثمن مبلغ بمبلغ قيمة بقيمة "
            + "سرعة بسرعة وزن بوزن طول بطول ارتفاع بارتفاع عرض بعرض عمق بعمق مسافة بمسافة مساحة بمساحة عمر بعمر سن معدل بمعدل بواقع "
            + "رقم مجموع بمجموع عدد بعدد يوم ليلة صباح مساء فجر بتاريخ تاريخ بعمق بفارق فارق بزيادة بتكلفة بكلفة "
            + "بدرجة بقوة بحجم حجم بسعة سعة براتب راتب بخصم خصم آخر أول كأول ضمن وسط أمام خلف فوق تحت لدى مع بدون دون بأكثر بأقل مليئة فئة لفئة بفئة "
            + "سالب نتيجة بنتيجة مقابل مدى غضون حدود بحدود بنحو بحوالي ضد أصل نصف ربع ثلث ضعف إجمالي بإجمالي عامي سنتي أفضل أكبر أصغر أعلى أدنى أسرع طيلة طوال "
            // the year of an event, a model, a law: مواليدُ ألفٍ وتسعمئةٍ
            + "مواليد موديل طراز مونديال أولمبياد ثورة حرب دستور عقد موسم انتخابات تعداد "
            // a verbal noun and its object: تم إرسالُ أربعةِ ملفات
            + "إرسال تحميل حذف إضافة نشر استلام استقبال بيع شراء قراءة كتابة تسجيل توزيع إنشاء بناء تنزيل رفع مشاركة نقل نسخ استيراد تصدير اختيار تحديد تحديث تثبيت مقتل "
            + "إصابة اعتقال وفاة وصول فتح إغلاق إضافة إنقاذ تدمير إطلاق استخدام تعيين توظيف تخصيص صرف سداد مرور انتظار تكرار عرض إيجاد اكتشاف فقدان تغيير "
            // the year belongs to its month: ديسمبرَ ألفين وستةٍ وعشرين
            + "يناير فبراير مارس أبريل ابريل إبريل مايو يونيو يونيه يوليو يوليه أغسطس اغسطس سبتمبر أكتوبر اكتوبر نوفمبر ديسمبر محرم صفر رجب شعبان رمضان شوال "
            + "القعدة الحجة أيار حزيران تموز آب أيلول شباط آذار نيسان جانفي فيفري أفريل ماي جوان جويلية أوت");
    /** The months of two words: ربيعٍ الأولِ ألفٍ وأربعمئةٍ. */
    private static final Set<String> MONTH_FIRST = words("ربيع جمادى تشرين كانون");
    private static final Set<String> MONTH_SECOND = words("الأول الآخر الثاني الأولى الآخرة الثانية");
    /** After these (as the verb before, or one its subject stands between) the number is accusative. */
    private static final Set<String> ACC_VERBS = words("بلغ يبلغ تبلغ اشترى يشتري باع يبيع دفع يدفع قرأ يقرأ كتب يكتب أكل يأكل شرب يشرب انتظر ينتظر "
            + "استغرق يستغرق تستغرق كلف يكلف تكلف ربح يربح خسر يخسر سجل يسجل أحرز يحرز حقق يحقق حصد جمع يجمع أرسل يرسل استقبل يستقبل تلقى يتلقى "
            + "أضاف يضيف حذف يحذف نشر ينشر شاهد يشاهد رأى يرى وجد يجد يضم تضم ضم شمل يشمل تشمل أمضى يمضي قضى يقضي مكث يمكث لبث تجاوز يتجاوز تتجاوز "
            + "قارب يقارب تقارب ناهز يناهز تعدى يتعدى أنتج ينتج بنى يبني أعطى يعطي منح يمنح أطلق يطلق استخدم يستخدم تستخدم أنفق ينفق وفر يوفر توفر حمل يحمل "
            + "زار يزور حفظ يحفظ درس يدرس أنهى أكمل يكمل احتاج يحتاج تحتاج استمر يستمر تستمر دام يدوم تدوم نام ينام عمل يعمل غاب يغيب سافر يسافر عاش يعيش "
            + "أضف احذف اختر اكتب ادفع انتظر أرسل اشتر خذ ضع أدخل اقرأ استخدم حدد اضغط كرر أعد جهز أحضر هات "
            + "اعتقل أصاب قتل استهدف دمر أنقذ افتتح يملك تملك امتلك يمتلك تمتلك يزن تزن وزع يوزع سدد يسدد سلم استلم يستلم استعمل قدم يقدم صنع يصنع ترك يساوي تساوي "
            + "قابل يقابل يتضمن تتضمن تضمن يبعد تبعد حجز يحجز كسب يكسب فقد يفقد اقترض استعار سرق زرع يزرع غرس ترجم يترجم نظم ينظم وظف ضبط صادر أوقف أحرق هدم أسس تناول يتناول اقتنى جلب أحضر رسم يرسم فحص عالج يعالج استضاف يستضيف حرر أطعم ألقى يلقي أسقط "
            + "قطع يقطع قاد مشى ركض خصص رصد أحصى أصدر شهد يشهد شهدت لعب خاض يخوض فتح أغلق ألغى أجرى يجري طلب يطلب باعت");
    /** The number is their subject: nominative, whatever verb stands further back. */
    private static final Set<String> NOM_VERBS = words("وصل يصل تصل جاء يجيء حضر يحضر بقي يبقى تبقى مر يمر تمر مضى يمضي مضت انقضى انقضت ظهر سقط حدث وقع شارك يشارك "
            + "نجح توفي أصيب غادر دخل خرج انضم يوجد توجد هناك هنالك لدي لديك لديه لديها لدينا لديكم لديهم عندي عندك عنده عندها عندنا عندكم عندهم معي معك معه معنا "
            + "صدر فاز تأهل نزل ورد اجتمع انتهى يتبقى فيه فيها منها منهم بها به له لها لهم لك لي عليه عليها");
    private static final Set<String> TIME_NOUNS = words("ساعة ساعات دقيقة دقائق ثانية ثوان ثواني يوم يوما يومًا أيام أسبوع أسبوعا أسبوعًا أسابيع شهر شهرا شهرًا أشهر شهور سنة سنوات سنين عام عاما عامًا أعوام ليلة ليال ليالي مرة مرات");
    /** A verb whose number is a length of time (نام ٨ ساعات); other nouns after them are their subject. */
    private static final Set<String> DURATION_VERBS = words("نام ينام عمل يعمل غاب يغيب سافر يسافر عاش يعيش درس يدرس لعب مشى ركض استمر يستمر تستمر دام يدوم تدوم");
    private static final Set<String> LENGTH_NOUNS = words("كيلومتر كيلومترا كيلومترًا كيلومترات متر مترا مترًا أمتار ميل ميلا ميلًا أميال");
    /** «إن 20 رجلًا»: the number is their noun and accusative; «إن عددهم 20»: it is their predicate. */
    private static final Set<String> INNA = words("إن أن لأن لكن كأن لعل ليت فإن وإن بأن ولأن ولكن فلأن وأن");
    /** «كان عددهم 20»: accusative, as a predicate; «كان 20 رجلًا حاضرين»، «كان في القاعة 20 رجلًا»: their noun. */
    private static final Set<String> KANA = words("كان كانت يكون تكون سيكون ستكون يكن تكن أصبح أصبحت يصبح تصبح سيصبح ستصبح صار صارت يصير تصير ليس ليست ظل ظلت يظل تظل بات باتت أضحى أمسى");
    private static final Set<String> PREPOSITIONS = words("في من إلى الى على عن بين لدى عند مع أمام خلف فوق تحت داخل خارج ضمن وسط");
    private static final Set<String> NEGATIVES = words("لم لا ما لن ليس ليست هل وما ولم ولا ولن");
    /** Joined to a number by و these are what it adds to (يوم و12 ساعة), not what governs it. */
    private static final Set<String> PART_OF_TIME = words("يوم ليلة صباح مساء مساءً صباحا فجر عام سنة شهر أسبوع ساعة دقيقة ظهرا ليلا فجرا عصرا");
    /** Directly before their number these are read in the passive (قُتِلَ اثنا عشرَ شخصًا): the number is their subject. */
    private static final Set<String> PASSIVE_FIRST = words("قتل اعتقل جرح قتلت اعتقلت جرحت");
    /** Never the noun a number counts. */
    private static final Set<String> NOT_COUNTED = words("زر رابط مفتاح خانة عنوان فقط تقريبا تقريبًا تقريباً في من إلى الى على عن أو او أم ثم حتى لأن التي الذي الذين اللتي اللذين الآن اليوم غدا أمس مساء مساءً صباحا صباحًا صباحاً "
            + "ظهرا ظهرًا ليلا ليلًا فجرا عصرا منهم منها منه منهن مقابل ضد عند مع هي هو هم هذا هذه ذلك تلك كان كانت يساوي تساوي زائد ناقص ضرب قسمة فاصلة نقطة بالمئة بالمائة بالألف سالب "
            + "بين بعد قبل لكل كل لا ما لم لن قد إن أن إذا كما حيث عندما بينما لكن بل أي أس أُس فأكثر فأقل فما أكثر أقل أيضا أيضًا وهو وهي معا معًا هجري ميلادي هـ");

    private NumberGrammar() {
    }

    /** One word of the text: where it stands, its bare form and the marks written on it. */
    private static final class Tok {
        final int start;
        final int end;
        final String text;
        final String bare;
        /** For a number word: the و / ف and ب ل ك joined before it, and the word itself. */
        String waw = "";
        String prep = "";
        String core;
        boolean number;

        Tok(int start, int end, String text) {
            this.start = start;
            this.end = end;
            this.text = text;
            this.bare = MARKS.matcher(text).replaceAll("");
        }
    }

    /** Whether {@code bare} (no marks, no و) is a word numbers are made of. */
    static boolean isNumberWord(String bare) {
        if (UNITS.containsKey(bare) || SCALES.containsKey(bare) || SCALE_PLURALS.containsKey(bare) || bare.equals("مئة")
                || bare.equals("مائة") || bare.equals("ألفا") || bare.equals("مليونا") || bare.equals("مليارا") || bare.equals("تريليونا")
                || bare.equals("اثنا") || bare.equals("اثني") || bare.equals("اثنتا") || bare.equals("اثنتي") || bare.equals("اثنان")
                || bare.equals("اثنين") || bare.equals("اثنتان") || bare.equals("اثنتين") || bare.equals("إحدى")) {
            return true;
        }
        return tensStem(bare) != null || hundredStem(bare) != null || dualStem(bare) != null || shortDualStem(bare) != null;
    }

    /** The same for a word of running text, with its marks, its و and the article (الخامسة والثلاثون). */
    static boolean isSpokenNumber(String word) {
        String b = MARKS.matcher(word).replaceAll("").replace('\u0671', '\u0627').replace("\u0625\u062B\u0646", "\u0627\u062B\u0646");
        if (b.length() > 2 && (b.charAt(0) == 'و' || b.charAt(0) == 'ف') && !b.startsWith("واحد")) {
            b = b.substring(1);
        }
        if (b.startsWith("ب") && b.length() > 3 && isNumberWord(b.substring(1))) {
            return true;
        }
        if (b.startsWith("ال") && b.length() > 4) {
            String o = b.substring(2);
            return isNumberWord(o) || ORDINALS.contains(o);
        }
        return isNumberWord(b) || b.endsWith("ا") && UNITS.containsKey(b.substring(0, b.length() - 1)) || b.equals("واحدا") || b.equals("ثمان") || b.equals("ثمانيا") || b.equals("واحد") || b.equals("واحدة") || b.equals("صفر");
    }

    private static final Set<String> ORDINALS = words("أول أولى ثاني ثانية ثالث ثالثة رابع رابعة خامس خامسة سادس سادسة سابع سابعة ثامن ثامنة تاسع تاسعة عاشر عاشرة "
            + "حادي حادية واحدة");

    private static String tensStem(String w) {
        return w.length() > 3 && (w.endsWith("ون") || w.endsWith("ين")) ? TENS.get(w.substring(0, w.length() - 2)) : null;
    }

    private static String hundredStem(String w) {
        return w.length() > 4 && w.endsWith("مئة") ? HUNDREDS.get(w.substring(0, w.length() - 3)) : null;
    }

    private static String dualStem(String w) {
        return w.length() > 4 && (w.endsWith("ان") || w.endsWith("ين")) ? DUALS.get(w.substring(0, w.length() - 2)) : null;
    }

    /** مئتا، ألفي: the dual before its noun. */
    private static String shortDualStem(String w) {
        return w.equals("مئتا") || w.equals("مئتي") ? "مِئَت" : null;
    }

    /**
     * {@code out} is {@code written} after the number rules. Every number in words that is not in {@code written}
     * gets its case endings.
     */
    static String vowel(String written, String out) {
        if (out == null || written == null || !hasDigit(written)) {
            return out;
        }
        List<Tok> toks = new ArrayList<>();
        Matcher m = WORD.matcher(out);
        while (m.find()) {
            Tok t = new Tok(m.start(), m.end(), m.group());
            split(t);
            toks.add(t);
        }
        for (int i = 1; i < toks.size(); i++) {
            // الثانية عشرة، الثالث عشر: the end of an ordinal, not a ten (see ordinalPairs)
            Tok t = toks.get(i);
            String before = toks.get(i - 1).bare;
            if (t.number && isTeenEnd(t.core) && t.waw.isEmpty() && t.prep.isEmpty() && isOrdinal(before)) {
                t.number = false;
            }
        }
        final boolean byPlace = PronunciationRules.on(PronunciationRules.NUMBER_CASE);
        String typed = " " + RegexCache.of("[^\u0621-\u064A]+").matcher(MARKS.matcher(written).replaceAll("")).replaceAll(" ") + " ";
        StringBuilder b = null;
        int pos = 0;
        char lastCase = 0;
        int lastPhraseEnd = -1;
        for (int i = 0; i < toks.size(); i++) {
            if (!toks.get(i).number) {
                continue;
            }
            int j = i;                                  // the last word of the number that starts at i
            while (j + 1 < toks.size() && toks.get(j + 1).number && spaceOnly(out, toks.get(j), toks.get(j + 1))
                    && continues(toks, i, j)
                    && !(isScale(toks.get(j + 1).core) && i > 0 && toks.get(i - 1).bare.equals("فاصلة"))) {
                j++;
            }
            StringBuilder phrase = new StringBuilder(" ");
            for (int k = i; k <= j; k++) {
                phrase.append(toks.get(k).bare).append(' ');
            }
            boolean ours = !typed.contains(phrase);
            char c = byPlace ? caseOf(out, toks, i, j, lastCase, lastPhraseEnd) : NOM;
            if (i > 1 && isScale(toks.get(i).core) && toks.get(i - 2).bare.equals("فاصلة")) {
                c = GEN;                                // واحد فاصلة خمسة ألفِ مشاهدة
            }
            if (ours) {
                // the digits after the point count nothing themselves: «خمسةٌ فاصلة خمسةٌ كيلومتر»
                boolean decimal = i > 0 && (toks.get(i - 1).bare.equals("فاصلة") || toks.get(i - 1).bare.equals("نقطة"));
                boolean noun = !decimal && countsNoun(out, toks, j);
                for (int k = i; k <= j; k++) {
                    Tok t = toks.get(k);
                    String v = vowelled(toks, i, j, k, c, noun);
                    if (v == null) {
                        continue;
                    }
                    if (b == null) {
                        b = new StringBuilder(out.length() + 32);
                    }
                    b.append(out, pos, t.start).append(prefix(t)).append(v);
                    pos = t.end;
                }
            }
            lastCase = c;
            lastPhraseEnd = j;
            i = j;
        }
        String res = b == null ? out : b.append(out, pos, out.length()).toString();
        return operators(passives(dateDays(ordinalPairs(ordinalTeens(res)))));
    }

    private static final Pattern OPERATOR = Pattern.compile("(?<![\u0621-\u0652])(زائد|ناقص|ضرب|قسمة|فاصلة|نقطة)(?= +([\u0621-\u0652]+))");

    /** «خمسة ضرب ثلاثة»، «اثنان فاصلة خمسة»: the sign between two numbers, vowelled as Fasih 1.0 did. */
    private static String operators(String t) {
        Matcher m = OPERATOR.matcher(t);
        StringBuffer b = null;
        while (m.find()) {
            int e = m.start();
            while (e > 0 && t.charAt(e - 1) == ' ') {
                e--;
            }
            int w = e;
            while (w > 0 && t.charAt(w - 1) >= '\u0621' && t.charAt(w - 1) <= '\u0652') {
                w--;
            }
            String before = t.substring(w, e);
            if (!isSpokenNumber(m.group(2)) || !before.isEmpty() && !isSpokenNumber(before) || before.isEmpty() && !m.group(1).equals("زائد")) {
                continue;
            }
            if (b == null) {
                b = new StringBuffer();
            }
            String o = m.group(1);
            m.appendReplacement(b, o.equals("زائد") ? "زَائِدٌ" : o.equals("ناقص") ? "نَاقِصٌ" : o.equals("ضرب") ? "ضَرْبٌ"
                    : o.equals("قسمة") ? "قِسْمَةٌ" : o.equals("فاصلة") ? "فَاصِلَةٌ" : "نُقْطَةٌ");
        }
        return b == null ? t : m.appendTail(b).toString();
    }

    private static final Pattern PASSIVE = Pattern.compile("(?<![\u0621-\u064A\u064B-\u0652])([\u0648\u0641]?)(قتل|جرح|اعتقل)(ت?)(?= +([\u0621-\u0652]+))");

    /** «قتل 12 شخصا»: the number is the subject of a passive verb, so the verb is written as one: قُتِلَ اثنا عشرَ شخصًا. */
    private static String passives(String t) {
        Matcher m = PASSIVE.matcher(t);
        StringBuffer b = null;
        while (m.find()) {
            String first = MARKS.matcher(m.group(4)).replaceAll("");
            if (first.equals(m.group(4)) || !isNumberWord(first)) {
                continue;                               // a word the writer typed, or no number
            }
            if (b == null) {
                b = new StringBuffer();
            }
            String verb = m.group(2).equals("قتل") ? "قُتِل" : m.group(2).equals("جرح") ? "جُرِح" : "اعْتُقِل";
            m.appendReplacement(b, (m.group(1).isEmpty() ? "" : m.group(1) + "\u064E") + verb + (m.group(3).isEmpty() ? "\u064E" : "\u064Eتْ"));
        }
        return b == null ? t : m.appendTail(b).toString();
    }

    /** الخامس، والثانية، بالحادي. */
    private static boolean isOrdinal(String w) {
        int al = w.startsWith("ال") ? 2 : w.length() > 3 && w.startsWith("ال", 1) ? 3 : w.startsWith("لل") ? 2 : -1;
        return al > 0 && ORDINALS.contains(w.substring(al));
    }

    private static boolean hasDigit(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isDigit(s.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static void split(Tok t) {
        if (!t.text.equals(t.bare)) {
            t.core = t.bare;
            return;                                     // already vowelled (a digit's name, a word of the writer)
        }
        String w = t.bare;
        if (isNumberWord(w) || w.equals("أحد") || w.equals("واحد") || w.equals("واحدة")) {
            t.core = w;
            t.number = true;
            return;
        }
        String rest = w;
        String waw = "";
        String prep = "";
        if (rest.length() > 2 && (rest.charAt(0) == 'و' || rest.charAt(0) == 'ف')) {
            waw = rest.substring(0, 1);
            rest = rest.substring(1);
        }
        if (!isNumberWord(rest) && !rest.equals("أحد") && !rest.equals("واحد") && !rest.equals("واحدة")
                && rest.length() > 2 && "بلك".indexOf(rest.charAt(0)) >= 0) {
            prep = rest.substring(0, 1);
            rest = rest.substring(1);
        }
        if (isNumberWord(rest) || rest.equals("أحد") || rest.equals("واحد") || rest.equals("واحدة")) {
            t.waw = waw;
            t.prep = prep;
            t.core = rest;
            t.number = true;
        } else {
            t.core = w;
        }
    }

    private static String prefix(Tok t) {
        return (t.waw.isEmpty() ? "" : t.waw + "\u064E") + (t.prep.isEmpty() ? "" : t.prep + (t.prep.equals("ك") ? "\u064E" : "\u0650"));
    }

    private static boolean spaceOnly(String s, Tok a, Tok b) {
        for (int i = a.end; i < b.start; i++) {
            char c = s.charAt(i);
            if (c != ' ' && c != '\u00A0') {
                return false;
            }
        }
        return true;
    }

    private static boolean isTeenEnd(String w) {
        return w.equals("عشر") || w.equals("عشرة");
    }

    private static boolean isScale(String w) {
        return SCALES.containsKey(w) || SCALE_PLURALS.containsKey(w) || w.equals("ألفا") || w.equals("مليونا") || w.equals("مليارا") || w.equals("تريليونا");
    }

    private static boolean isUnit(String w) {
        return UNITS.containsKey(w);
    }

    /** Whether word j+1 belongs to the number i..j: joined by و, or a teen's عشر, or a scale after its count. */
    private static boolean continues(List<Tok> toks, int i, int j) {
        Tok a = toks.get(j);
        Tok n = toks.get(j + 1);
        if (!n.prep.isEmpty()) {
            return false;
        }
        if (n.waw.equals("و")) {
            // «5 و10»: a new number, not a part of this one: parts go from large to small, or a unit before its ten
            return magnitude(n, toks, j + 1) < magnitudeEnd(toks, i, j) || isUnitLike(a.core) && tensStem(n.core) != null;
        }
        if (!n.waw.isEmpty()) {
            return false;
        }
        if (isTeenEnd(n.core)) {
            return isUnit(a.core) && !isTeenEnd(a.core) || a.core.equals("أحد") || a.core.equals("إحدى") || a.core.startsWith("اثن");
        }
        return isScale(n.core) && !isScale(a.core);
    }

    private static boolean isUnitLike(String w) {
        return isUnit(w) && !isTeenEnd(w) || w.equals("واحد") || w.equals("واحدة") || w.equals("إحدى") || w.startsWith("اثن");
    }

    private static long scaleSize(String w) {
        if (w.startsWith("تريليون")) {
            return 1_000_000_000_000L;
        }
        if (w.startsWith("مليار")) {
            return 1_000_000_000L;
        }
        if (w.startsWith("مليون") || w.equals("ملايين")) {
            return 1_000_000L;
        }
        return w.startsWith("ألف") || w.equals("آلاف") ? 1000L : 1L;
    }

    /** The size of the part that starts at word k: its scale, when one follows its count, else of the word itself. */
    private static long magnitude(Tok t, List<Tok> toks, int k) {
        long own = own(t.core);
        for (int n = k; n < toks.size() && n < k + 7 && toks.get(n).number; n++) {
            if (n > k && (toks.get(n).waw.isEmpty() ? !isScale(toks.get(n).core) && !isTeenEnd(toks.get(n).core)
                    : own(toks.get(n).core) >= own && !(isUnitLike(toks.get(n - 1).core) && tensStem(toks.get(n).core) != null))) {
                break;
            }
            long s = scaleSize(toks.get(n).core);
            if (s > 1) {
                return s;
            }
        }
        return own;
    }

    private static long own(String w) {
        long s = scaleSize(w);
        if (s > 1) {
            return s;
        }
        return w.contains("مئ") ? 100 : tensStem(w) != null ? 10 : 1;
    }

    /** The size of the smallest part at the end of i..j. */
    private static long magnitudeEnd(List<Tok> toks, int i, int j) {
        return own(toks.get(j).core);
    }

    private static boolean countsNoun(String out, List<Tok> toks, int j) {
        if (j + 1 >= toks.size() || !spaceOnly(out, toks.get(j), toks.get(j + 1))) {
            return false;
        }
        String w = toks.get(j + 1).bare;
        if (w.equals("نقطة") && !(j + 2 < toks.size() && toks.get(j + 2).number)) {
            return true;                                // «200 نقطة»: points, and not the point of a number
        }
        return !toks.get(j + 1).number && w.length() > 1 && !w.startsWith("ال") && !w.startsWith("بال") && !w.startsWith("لل") && !AddonNumbers.YEAR_OF.contains(w) && !NOT_COUNTED.contains(w)
                && !startsNewPhrase(w);
    }

    private static boolean startsNewPhrase(String w) {
        return w.charAt(0) == 'و' && !CountedNouns.isPlural(w) && !CountedNouns.isSingular(w) && !w.equals("وحدة") && !w.equals("وحدات") && !w.startsWith("ولد") && !w.startsWith("ورق") && !w.startsWith("وجب")
                && !w.startsWith("وزير") && !w.startsWith("وزراء") && !w.startsWith("وظيف") && !w.startsWith("وظائف") && !w.startsWith("ولاي")
                && !w.startsWith("وثيق") && !w.startsWith("وثائق") && !w.startsWith("وسائ") && !w.startsWith("وسيل") && !w.startsWith("واط") && !w.startsWith("ورد");
    }

    // the case

    private static char caseOf(String out, List<Tok> toks, int i, int j, char lastCase, int lastPhraseEnd) {
        Tok first = toks.get(i);
        if (!first.prep.isEmpty()) {
            return GEN;
        }
        if (i == 0) {
            return NOM;
        }
        String next = j + 1 < toks.size() && spaceOnly(out, toks.get(j), toks.get(j + 1)) ? toks.get(j + 1).bare : "";
        // a second number of the same clause («3 كتب و5 أقلام»، «5 أو 6») has the case of the first
        if (lastCase != 0 && lastPhraseEnd >= 0 && i - lastPhraseEnd <= 4 && sameClause(out, toks, lastPhraseEnd, i)) {
            String before = toks.get(i - 1).bare;
            if (before.equals("فاصلة") || before.equals("نقطة") || before.equals("أو") || before.equals("او") || before.equals("أم") || before.equals("بل")
                    || first.waw.equals("و") && !startsWithVerb(toks, lastPhraseEnd + 1, i)) {
                return lastCase;
            }
        }
        boolean hourSeen = false;
        boolean placed = false;                         // a preposition between the verb and the number: «كان في القاعة 20 رجلًا»
        for (int k = i - 1, steps = 0; k >= 0 && steps < 6; k--, steps++) {
            if (!sameClause(out, toks, k, k + 1)) {
                break;
            }
            Tok t = toks.get(k);
            String w = t.bare;
            if (k == lastPhraseEnd) {
                break;
            }
            String bareWaw = w.length() > 2 && (w.charAt(0) == 'و' || w.charAt(0) == 'ف') ? w.substring(1) : w;
            if (steps == 0 && first.waw.equals("و")) {
                // «لمدة ساعتين و20 دقيقة»، «يوم و12 ساعة»: the case of what it is added to
                if (AddonNumbers.isDualOfCounted(bareWaw)) {
                    return w.endsWith("ين") ? GEN : NOM;
                }
                if (PART_OF_TIME.contains(w)) {
                    hourSeen = true;
                    continue;
                }
            }
            if (steps == 0 && (w.equals("إلا") || w.equals("خلا") || w.equals("عدا"))) {
                boolean negative = false;
                for (int q = k - 1; q >= 0 && q > k - 7 && sameClause(out, toks, q, q + 1); q--) {
                    negative |= NEGATIVES.contains(toks.get(q).bare);
                }
                if (!negative) {
                    return ACC;                         // الثالثة إلا خمسَ دقائق
                }
                continue;
            }
            if (first.waw.isEmpty()) {
                if (INNA.contains(w)) {
                    return steps == 0 || placed ? ACC : NOM;
                }
                if (steps > 0 && KANA.contains(bareWaw)) {
                    // the year of what is named (كانت البطولة 1958) is no predicate
                    return placed || next.isEmpty() && first.core.startsWith("ألف") ? NOM : ACC;
                }
                if (steps == 0 && KANA.contains(bareWaw)) {
                    return NOM;
                }
            }
            if (steps == 0 && bareWaw.equals("حتى") && next.isEmpty()) {
                return GEN;                             // حتى ألفين واثني عشر
            }
            if (steps == 0 || hourSeen) {
                if (GEN_BEFORE.contains(w) || GEN_BEFORE.contains(bareWaw) || AddonNumbers.YEAR_OF.contains(w)
                        || steps == 0 && k > 0 && MONTH_SECOND.contains(w) && MONTH_FIRST.contains(toks.get(k - 1).bare)) {
                    return GEN;
                }
            }
            if (hourSeen && (w.startsWith("بال") || w.startsWith("لل"))) {
                return GEN;
            }
            // «في الساعة الخامسة وثلاثين دقيقة»: the minutes follow the hour's case
            boolean hour = w.endsWith("ساعة") || w.startsWith("ال") && ORDINALS.contains(w.substring(2)) && w.endsWith("ة")
                    || w.equals("تمام") || w.equals("عشرة");
            if (hour && !first.waw.isEmpty()) {
                if (w.startsWith("بالساعة") || w.startsWith("للساعة")) {
                    return GEN;
                }
                hourSeen = true;
                continue;
            }
            if (steps == 0 && (PASSIVE_FIRST.contains(w) || PASSIVE_FIRST.contains(bareWaw))) {
                return NOM;
            }
            if (steps == 1 && PREPOSITIONS.contains(w) && next.isEmpty() && first.waw.isEmpty() && !toks.get(i - 1).bare.startsWith("ال")
                    && (first.core.startsWith("ألف") || first.core.startsWith("ألفان"))) {
                return GEN;                             // في عقد 1820، من موسم 2012: said together with their year
            }
            char v = verbCase(w, bareWaw, next, steps);
            if (v != 0) {
                return v;
            }
            placed |= PREPOSITIONS.contains(bareWaw) || w.startsWith("بال") || w.startsWith("لل");
            if (steps == 0 && !w.startsWith("ال") && !isSubjectBetween(w)) {
                break;                                  // an unknown word: the number is a predicate or a subject
            }
        }
        return NOM;
    }

    /** بلغت درجة الحرارة 35: words that may stand between the verb and its number. */
    private static boolean isSubjectBetween(String w) {
        return w.length() > 2;
    }

    private static boolean startsWithVerb(List<Tok> toks, int from, int to) {
        for (int k = from; k < to; k++) {
            String w = toks.get(k).bare;
            if (k == from && (CountedNouns.isPlural(w) || CountedNouns.isSingular(w))) {
                continue;                               // «3 كتب و2 دفتر»: books, and not the verb
            }
            if (verbCase(w, w.length() > 2 && w.charAt(0) == 'و' ? w.substring(1) : w, "", 0) != 0) {
                return true;
            }
        }
        return false;
    }

    private static final Pattern CLAUSE_END = Pattern.compile("[.,;:!?\u060C\u061B\u061F\u06D4()\\[\\]{}\"\u00AB\u00BB\n\u2014|]");

    private static boolean sameClause(String out, List<Tok> toks, int a, int b) {
        return !CLAUSE_END.matcher(out.substring(toks.get(a).end, toks.get(b).start)).find();
    }

    private static final String[] VERB_ENDINGS = {"", "ت", "نا", "وا", "تم", "ها", "ه", "تها", "ته", "ني", "تني", "ون", "ان"};

    /** The words of a number a voice of its own reads, vowelled for its place between {@code before} and {@code after}. */
    static String inContext(String before, String words, String after) {
        if (words == null || words.indexOf('\u060C') >= 0) {
            return words;
        }
        String[] w = RegexCache.of("\\s+").split(words.trim());
        String[] bare = new String[w.length];
        boolean any = false;
        for (int i = 0; i < w.length; i++) {
            String b = MARKS.matcher(w[i]).replaceAll("").replace("مائة", "مئة").replace("مائت", "مئت").replace("إثن", "اثن");
            if (b.equals("ثمان") || b.equals("وثمان")) {
                b += "ي";
            }
            Tok t = new Tok(0, 0, b);
            split(t);
            boolean single = b.equals("واحد") || b.equals("واحدة") || b.equals("صفر");
            if (t.number && !(single && i == w.length - 1) && !b.equals("أحد") || b.equals("أحد") && w.length > 1) {
                bare[i] = b;
                any = true;
            } else {
                bare[i] = w[i];
            }
        }
        for (int i = 1; i < w.length; i++) {
            if (bare[i].equals("صفر") || w[i].endsWith("\u0647\u0652") || isUnitLike(bare[i]) && !isTeenEnd(bare[i]) && (isUnitLike(bare[i - 1]) || bare[i - 1].equals("صفر"))) {
                return words;                           // digit by digit: a telephone number
            }
        }
        boolean ordinal = MARKS.matcher(w[0]).replaceAll("").startsWith("ال") && isSpokenNumber(w[0]);
        if (!any && !ordinal) {
            return words;
        }
        Matcher next = FIRST_WORD.matcher(after);
        String noun = next.lookingAt() ? MARKS.matcher(next.group(1)).replaceAll("") : "";
        int last = w.length - 1;
        boolean tens = last > 0 && bare[last].startsWith("و") && tensStem(bare[last].substring(1)) != null;
        boolean teen = last > 0 && bare[last].equals("عشر");
        if (!noun.isEmpty() && AddonNumbers.nounGender(noun, tens || teen ? 20 : 5)) {
            int at = tens || teen ? last - 1 : last;
            String waw = bare[at].startsWith("و") && !bare[at].startsWith("واحد") ? "و" : "";
            String f = feminine(bare[at].substring(waw.length()), tens || teen);
            if (f != null) {
                bare[at] = waw + f;                     // مئة وثلاثُ صفحات، خمسٌ وعشرون ليرة
                if (teen) {
                    bare[last] = "عشرة";
                }
            }
        }
        String head = before.replace("\u0640", "").trim();
        // «ب» or «و» written on to the number: one word with it here, and still said by the other voice
        String joined = "";
        if (!head.isEmpty() && !before.isEmpty() && !Character.isWhitespace(before.charAt(before.length() - 1))) {
            int sp = head.lastIndexOf(' ');
            String tail = head.substring(sp + 1);
            if (tail.length() == 1 && "بلكوف".contains(tail)) {
                joined = tail;
                head = head.substring(0, sp + 1).trim();
            }
        }
        String line = (head.isEmpty() ? "" : head + " ") + joined + String.join(" ", bare) + (noun.isEmpty() ? "" : " " + noun);
        String[] done = RegexCache.of("\\s+").split(vowel("0", line).trim());
        int skip = head.isEmpty() ? 0 : RegexCache.of("\\s+").split(head).length;
        if (done.length < skip + w.length) {
            return words;
        }
        String said = String.join(" ", Arrays.copyOfRange(done, skip, skip + w.length));
        if (!joined.isEmpty()) {
            said = RegexCache.of("^[\u064B-\u0652]+").matcher(said.substring(1)).replaceFirst("");
        }
        if (ordinal && PronunciationRules.on(PronunciationRules.NUMBER_CASE) && AddonNumbers.dayOf(before)) {
            said = ordinalGenitive(said);
        }
        char end = words.trim().charAt(words.trim().length() - 1);
        if (noun.isEmpty() && end >= '\u0621' && end <= '\u064A') {
            said = RegexCache.of("[\u064B-\u0650]$").matcher(said).replaceFirst("");              // the end of the sentence, as it was
        }
        return said;
    }

    /** The unit before a feminine noun: خمس، إحدى; null when it is one already or is no unit. */
    private static String feminine(String unit, boolean compound) {
        if (UNITS.containsKey(unit) && unit.endsWith("ة")) {
            return unit.substring(0, unit.length() - 1);
        }
        if (!compound) {
            return null;
        }
        switch (unit) {
            case "أحد":
            case "واحد":
                return "إحدى";
            case "اثنان":
                return "اثنتان";
            case "اثنا":
                return "اثنتا";
            default:
                return null;
        }
    }

    /** «الْخَامِسُ وَالْعِشْرُونَ مِنْ» after «بتاريخ», «الثَّالِثَةُ وَثَلَاثُونَ» after «في الساعة»: genitive. */
    private static String ordinalGenitive(String said) {
        String[] w = said.split(" ");
        for (int i = 0; i < w.length; i++) {
            String b = MARKS.matcher(w[i]).replaceAll("");
            if (b.startsWith("وال") && b.endsWith("ون")) {
                w[i] = RegexCache.of("\u064F\u0648\u0646").matcher(w[i]).replaceFirst("\u0650\u064A\u0646");
            } else if (i == 0) {
                w[i] = RegexCache.of("\u064F$").matcher(w[i]).replaceFirst("\u0650");
            } else {
                break;
            }
        }
        return String.join(" ", w);
    }

    private static final Pattern FIRST_WORD = Pattern.compile("^[ \u00A0]+([\u0621-\u064A\u064B-\u0652]+)");

    /** 0 when {@code w} is no verb this knows; else the case it gives the number after it. */
    private static char verbCase(String w, String bareWaw, String next, int distance) {
        for (String form : w.equals(bareWaw) ? new String[]{w} : new String[]{w, bareWaw}) {
            if (NOM_VERBS.contains(form)) {
                return NOM;
            }
            for (String e : VERB_ENDINGS) {
                if (form.length() <= e.length() + 1 || !form.endsWith(e)) {
                    continue;
                }
                String stem = form.substring(0, form.length() - e.length());
                for (String s : new String[]{stem, stem + "ى", future(stem)}) {
                    if (s == null) {
                        continue;
                    }
                    if (ACC_VERBS.contains(s)) {
                        return DURATION_VERBS.contains(s) && !TIME_NOUNS.contains(next) && !LENGTH_NOUNS.contains(next) ? NOM : ACC;
                    }
                    if (NOM_VERBS.contains(s) && !e.isEmpty()) {
                        return NOM;
                    }
                }
                // اشتريت، تلقيت، أمضينا: a verb in ى before its ending
                if ((e.equals("ت") || e.equals("نا") || e.equals("تم")) && stem.endsWith("ي") && ACC_VERBS.contains(stem.substring(0, stem.length() - 1) + "ى")) {
                    return ACC;
                }
            }
        }
        return 0;
    }

    /** سيستغرق → يستغرق. */
    private static String future(String stem) {
        return stem.length() > 4 && stem.charAt(0) == 'س' && "يتنأ".indexOf(stem.charAt(1)) >= 0 ? stem.substring(1) : null;
    }

    /** 1 to 100 with its article, vowelled: الْخَمْسَةُ، السَّبْعِ، الْأَرْبَعِ وَالْعِشْرِينَ، الْأَحَدَ عَشَرَ. */
    static String definite(int n, boolean fem, boolean gen) {
        String end = gen ? "\u0650" : "\u064F";
        if (n == 100) {
            return withAl("مِئَة") + end;
        }
        int u = n % 10;
        int t = n / 10;
        if (n == 1 || n == 2) {
            return withAl(n == 1 ? (fem ? "وَاحِدَة" : "وَاحِد") + end : (fem ? "اثْنَت" : "اثْن") + (gen ? "َيْنِ" : "َانِ"));
        }
        if (n <= 10) {
            return withAl(unitStem(n, fem) + (n == 8 && fem ? "ِي" : end));
        }
        if (t == 1) {
            String teen = fem ? " عَشْرَةَ" : " عَشَرَ";
            return withAl(u == 1 ? (fem ? "إِحْدَى" : "أَحَدَ") : u == 2 ? (fem ? "اثْنَت" : "اثْن") + (gen ? "َيْ" : "َا")
                    : unitStem(u, fem) + (u == 8 && fem ? "ِيَ" : "\u064E")) + teen;
        }
        String tens = withAl(TENS.get(t == 2 ? "عشر" : UNITS_BARE[t]) + (gen ? "ِينَ" : "ُونَ"));
        if (u == 0) {
            return tens;
        }
        String unit = u == 1 ? (fem ? "إِحْدَى" : "وَاحِد" + end) : u == 2 ? (fem ? "اثْنَت" : "اثْن") + (gen ? "َيْنِ" : "َانِ")
                : unitStem(u, fem) + (u == 8 && fem ? "ِي" : end);
        return withAl(unit) + " وَ" + tens;
    }

    private static final String[] UNITS_BARE = {"", "", "", "ثلاث", "أربع", "خمس", "ست", "سبع", "ثمان", "تسع", "عشر"};

    private static String unitStem(int n, boolean fem) {
        return n == 8 ? (fem ? "ثَمَان" : "ثَمَانِيَة") : UNITS.get(UNITS_BARE[n] + (fem ? "" : "ة"));
    }

    private static String withAl(String w) {
        char c = w.charAt(0);
        if (c == 'ا') {
            return w.startsWith("اثْن") ? "الاثن" + w.substring(4) : "الِ" + w;      // الاثنَيْ عَشَرَ
        }
        return "\u062A\u062B\u0633\u0634".indexOf(c) >= 0 ? "ال" + c + "\u0651" + w.substring(1) : "الْ" + w;
    }

    /** Whether a number after {@code before} (and before {@code noun}) is in the oblique case: دفعت دولارين، في غضون ساعتين. */
    static boolean oblique(String before, String noun) {
        String b = before.length() > 90 ? before.substring(before.length() - 90) : before;
        b = RegexCache.of("[0-9]+(?:[.,:/][0-9]+)*").matcher(b).replaceAll("خمسة");
        String joined = RegexCache.of("(?<![\u0621-\u064A])[وف]?[بلك]?$").matcher(b).find() ? "" : " ";      // «ب» of «ب2» stays on the number
        String said = vowel("0", b + joined + "عشرون" + (noun.isEmpty() ? "" : " " + noun));
        int at = said.lastIndexOf("عِشْر");
        return at >= 0 && said.startsWith("عِشْرِ", at);
    }

    // the vowels

    private static String tanween(char c) {
        return c == NOM ? "\u064C" : c == GEN ? "\u064D" : "\u064B";
    }

    private static String vowel(char c) {
        return c == NOM ? "\u064F" : c == GEN ? "\u0650" : "\u064E";
    }

    /** Word k of the number i..j, vowelled; null to leave it as it is. */
    private static String vowelled(List<Tok> toks, int i, int j, int k, char c, boolean noun) {
        String w = toks.get(k).core;
        Tok nx = k < j ? toks.get(k + 1) : null;
        boolean nextJoined = nx != null && !nx.waw.isEmpty();
        // in construct: directly before what it counts (a scale word, or the noun after the last word)
        boolean construct = nx != null ? !nextJoined : noun;
        String next = nx != null ? nx.core : "";
        Tok pv = k > i ? toks.get(k - 1) : null;
        if (w.equals("واحد") || w.equals("واحدة")) {
            if (i == j) {
                return null;                            // «كتاب واحد»: an adjective, vowelled with its noun
            }
            return w.equals("واحد") ? "وَاحِد" + (c == ACC ? "\u064B\u0627" : tanween(c)) : "وَاحِدَة" + tanween(c);
        }
        if (w.equals("أحد")) {
            return isTeenEnd(next) ? "أَحَدَ" : null;
        }
        if (w.equals("إحدى")) {
            return "إِحْدَى";
        }
        if (w.startsWith("اثن")) {
            boolean f = w.startsWith("اثنت");
            String stem = f ? "إِثْنَت" : "إِثْن";      // with its hamza, clear after any word, as in Fasih 1.0
            if (isTeenEnd(next) && !nextJoined) {
                return stem + (c == NOM ? "\u064Eا" : "\u064Eيْ");
            }
            return stem + (c == NOM ? "\u064Eانِ" : "\u064Eيْنِ");
        }
        if (isTeenEnd(w) && pv != null && toks.get(k).waw.isEmpty()) {
            return w.equals("عشر") ? "عَشَرَ" : "عَشْرَةَ";
        }
        String s = UNITS.get(w);
        if (s != null) {
            boolean eight = w.equals("ثماني");
            if (isTeenEnd(next) && !nextJoined) {
                return eight ? "ثَمَانِيَ" : s + "\u064E";
            }
            if (construct) {
                return eight ? (c == ACC ? "ثَمَانِيَ" : "ثَمَانِي") : s + vowel(c);
            }
            if (eight) {
                return c == ACC ? "ثَمَانِيًا" : "ثَمَانٍ";
            }
            return s + (c == ACC && !w.endsWith("ة") ? "\u064B\u0627" : tanween(c));
        }
        s = tensStem(w);
        if (s != null) {
            return s + (c == NOM ? "\u064Fونَ" : "\u0650ينَ");
        }
        if (w.equals("مئة") || w.equals("مائة")) {
            return "مِئَة" + (construct ? vowel(c) : tanween(c));
        }
        s = hundredStem(w);
        if (s != null) {
            return s + (s.equals("ثَمَان") ? "\u0650" : vowel(c)) + "مِئَة" + (construct ? "\u0650" : "\u064D");
        }
        // ألف after its count: accusative after 11–99 (ألفًا), genitive after a hundred (مئة ألفِ)
        boolean counted = pv != null && toks.get(k).waw.isEmpty();
        if (w.equals("ألفا") || w.equals("مليونا") || w.equals("مليارا") || w.equals("تريليونا")) {
            String base = SCALES.get(w.substring(0, w.length() - 1));
            return construct ? base + "\u064E" : base + "\u064B\u0627";
        }
        s = SCALE_PLURALS.get(w);
        if (s != null) {
            return w.equals("ملايين") && !construct ? s + "\u064E" : s + (construct ? "\u0650" : "\u064D");
        }
        s = SCALES.get(w);
        if (s != null) {
            // 15 ألفَ شخص (as after every count of 11-99), 200 ألفِ نسمة
            char own = !counted ? c : isTeenEnd(pv.core) && k - 1 > i || tensStem(pv.core) != null ? ACC : GEN;
            return s + (construct ? vowel(own) : own == ACC ? "\u064B\u0627" : tanween(own));
        }
        s = dualStem(w);
        if (s == null) {
            s = shortDualStem(w);
        }
        if (s != null) {
            if (construct) {
                return s + (c == NOM ? "\u064Eا" : "\u064Eيْ");      // مئتا كتاب، ألفي دينار
            }
            return s + (c == NOM ? "\u064Eانِ" : "\u064Eيْنِ");
        }
        return null;
    }

    /** A number word, then a plural of the measures دقائق، رسائل، دنانير with a final kasra. */
    private static final Pattern COUNTED_DIPTOTE = Pattern.compile("([\u0621-\u064A\u064B-\u0652]+)( )((?:[\u0621-\u064A][\u064B-\u0652]+){2}\u0627(?:[\u0621-\u064A][\u064B-\u0652]*)"
            + "(?:\u064A\u0652?)?[\u0621-\u064A])[\u0650\u064D](?![\u0621-\u064A\u064B-\u0652])(?! [\u0627\u0671]\u0644)");

    /**
     * After the diacritizer: a counted plural that takes no tanween and no kasra (خمسُ دَقَائِقَ، ثلاثُ رَسَائِلَ), and قِطَع,
     * which it reads as قَطْع.
     */
    static String countedNoun(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        Matcher m = COUNTED_DIPTOTE.matcher(text);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            boolean number = isSpokenNumber(m.group(1)) && !isSpokenNumber(m.group(3)) && !MARKS.matcher(m.group(3)).replaceAll("").equals("ملايين");
            m.appendReplacement(b, Matcher.quoteReplacement(number ? m.group(1) + m.group(2) + m.group(3) + "\u064E" : m.group()));
        }
        m.appendTail(b);
        String out = hours(b.toString());
        if (out.indexOf('\u0642') < 0) {
            return out;
        }
        m = PIECES.matcher(out);
        b = new StringBuffer();
        while (m.find()) {
            m.appendReplacement(b, Matcher.quoteReplacement(isSpokenNumber(m.group(1)) ? m.group(1) + " قِطَع" : m.group()));
        }
        return m.appendTail(b).toString();
    }

    private static final Pattern PIECES = Pattern.compile("([\u0621-\u064A\u064B-\u0652]+) \u0642\u064E\u0637\u0652?\u0639(?![\u0621-\u064A])");

    private static final Pattern HOUR = Pattern.compile("(السَّاعَة|السَّاعَة)([\u064E-\u0650]) (ال[\u0621-\u0652]+ة)([\u064E-\u0650])(?! عَش)");
    private static final Pattern MINUTES_ONE = Pattern.compile("(?<= وَدَقِيقَة)[\u064B-\u064D] وَاحِدَة[\u064B-\u064D]");

    /**
     * After the diacritizer: the hour agrees with «الساعة» before it, and «ودقيقتان» and «ودقيقة واحدة» with them («في
     * الساعةِ الواحدةِ ودقيقتينِ»); at the start of a text «الساعةُ الثانيةُ» is nominative.
     */
    private static String hours(String t) {
        if (t.indexOf('\u0633') < 0 || !t.contains("اعَة")) {
            return t;
        }
        Matcher m = HOUR.matcher(t);
        StringBuffer b = new StringBuffer();
        char c = 0;
        while (m.find()) {
            c = t.substring(0, m.start()).trim().isEmpty() ? '\u064F' : m.group(2).charAt(0);
            m.appendReplacement(b, Matcher.quoteReplacement(m.group(1) + c + " " + m.group(3) + c));
        }
        String out = m.appendTail(b).toString();
        boolean teen = out.contains("عَشْرَةَ وَدَقِيقَ");
        if (teen) {
            Matcher h = SAA.matcher(out);
            c = h.find() ? h.group(1).charAt(0) : c;
        }
        if (c == 0) {
            return out;
        }
        char tan = c == '\u064F' ? '\u064C' : c == '\u0650' ? '\u064D' : '\u064B';
        out = MINUTES_ONE.matcher(out).replaceAll(tan + " وَاحِدَة" + tan);
        return c == '\u0650' ? out.replace(" وَدَقِيقَتَانِ", " وَدَقِيقَتَيْنِ") : out;
    }

    private static final Pattern SAA = Pattern.compile("(?:السَّاعَة|السَّاعَة)([\u064E-\u0650])");

    private static final Pattern DATE_DAY = Pattern.compile("(?<![\u0621-\u0652])ال(أول|ثالث|رابع|خامس|سادس|سابع|ثامن|تاسع|عاشر)(?= من (?:يناير|فبراير|مارس|أبريل|إبريل|مايو|يونيو|يوليو|أغسطس|سبتمبر|أكتوبر|نوفمبر|ديسمبر|أيار|حزيران|تموز|آب|أيلول|شباط|آذار|نيسان|تشرين|كانون))");

    /** The day of a date Fasih wrote in words: «الموعدُ السادسُ من يوليو», «بتاريخِ السادسِ من يوليو». */
    private static String dateDays(String t) {
        Matcher m = DATE_DAY.matcher(t);
        StringBuffer b = null;
        while (m.find()) {
            if (b == null) {
                b = new StringBuffer();
            }
            String w = m.group(1);
            String stem = w.equals("أول") ? "أَوَّل" : w.equals("عاشر") ? "عَاشِر" : ORDINAL_STEMS.get(w);
            m.appendReplacement(b, article("ال", stem) + stem + (PronunciationRules.on(PronunciationRules.NUMBER_CASE) && AddonNumbers.dayOf(t.substring(0, m.start())) ? "\u0650" : "\u064F"));
        }
        return b == null ? t : m.appendTail(b).toString();
    }

    // ordinals of two words: الخامسُ والعشرون، الخامسِ والعشرين

    private static final Pattern ORDINAL_PAIR = Pattern.compile("(?<![\u0621-\u064A])((?:[\u0648\u0641\u0628\u0643])?\u0627\u0644|\u0644\u0644)"
            + "(حادي|ثاني|ثالث|رابع|خامس|سادس|سابع|ثامن|تاسع|حادية|ثانية|ثالثة|رابعة|خامسة|سادسة|سابعة|ثامنة|تاسعة) "
            + "\u0648\u0627\u0644(عشر|ثلاث|أربع|خمس|ست|سبع|ثمان|تسع)(ون|ين)(?![\u0621-\u064A\u064B-\u0652])");
    private static final Map<String, String> ORDINAL_STEMS = new HashMap<>();

    static {
        put(ORDINAL_STEMS, "حادي", "حَادِي", "ثاني", "ثَّانِي", "ثالث", "ثَّالِث", "رابع", "رَّابِع", "خامس", "خَامِس", "سادس", "سَّادِس", "سابع", "سَّابِع",
                "ثامن", "ثَّامِن", "تاسع", "تَّاسِع", "حادية", "حَادِيَة", "ثانية", "ثَّانِيَة", "ثالثة", "ثَّالِثَة", "رابعة", "رَّابِعَة", "خامسة", "خَامِسَة",
                "سادسة", "سَّادِسَة", "سابعة", "سَّابِعَة", "ثامنة", "ثَّامِنَة", "تاسعة", "تَّاسِعَة");
    }

    private static final Pattern ORDINAL_TEEN = Pattern.compile("(?<![\u0621-\u064A])((?:[\u0648\u0641\u0628\u0643])?\u0627\u0644|\u0644\u0644)"
            + "(حادي|ثاني|ثالث|رابع|خامس|سادس|سابع|ثامن|تاسع|حادية|ثانية|ثالثة|رابعة|خامسة|سادسة|سابعة|ثامنة|تاسعة) "
            + "(\u0639\u0634\u0631\u0629?)(?![\u0621-\u064A\u064B-\u0652])");

    /** الثالثَ عشرَ، الثانيةَ عشْرةَ: both words always end in fatha. */
    private static String ordinalTeens(String t) {
        Matcher m = ORDINAL_TEEN.matcher(t);
        if (!m.find()) {
            return t;
        }
        StringBuffer b = new StringBuffer();
        do {
            String stem = ORDINAL_STEMS.get(m.group(2));
            m.appendReplacement(b, Matcher.quoteReplacement(article(m.group(1), stem) + stem + (stem.endsWith("ي") ? "" : "\u064E") + " "
                    + (m.group(3).endsWith("ة") ? "عَشْرَةَ" : "عَشَرَ")));
        } while (m.find());
        m.appendTail(b);
        return b.toString();
    }

    /** The article before {@code stem}, with what is joined to it: وَالْ، بِال، لِلْ. */
    private static String article(String art, String stem) {
        String sukoon = stem.indexOf('\u0651') == 1 ? "" : "\u0652";
        if (art.equals("لل")) {
            return "لِل" + sukoon;
        }
        return (art.length() > 2 ? art.charAt(0) + (art.charAt(0) == 'ب' ? "\u0650" : "\u064E") : "") + "ال" + sukoon;
    }

    private static String ordinalPairs(String t) {
        Matcher m = ORDINAL_PAIR.matcher(t);
        if (!m.find()) {
            return t;
        }
        StringBuffer b = new StringBuffer();
        do {
            boolean nom = m.group(4).equals("ون");
            String stem = ORDINAL_STEMS.get(m.group(2));
            String pre = article(m.group(1), stem);
            String end = stem.endsWith("ي") ? "" : nom ? "\u064F" : "\u0650";
            String ten = TENS.get(m.group(3));
            boolean sun = "ثستر".indexOf(m.group(3).charAt(0)) >= 0;
            String tail = "وَال" + (sun ? ten.charAt(0) + "\u0651" + ten.substring(1) : "\u0652" + ten) + (nom ? "\u064Fونَ" : "\u0650ينَ");
            m.appendReplacement(b, Matcher.quoteReplacement(pre + stem + end + " " + tail));
        } while (m.find());
        m.appendTail(b);
        return b.toString();
    }
}
