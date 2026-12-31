package org.pbt.fasih;

import android.content.Context;
import android.preference.PreferenceManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Arabic text preparation taken over from the Fasih NVDA add-on: hamza and alif clean-up,
 * sun letters after "al", tanween handling around the diacritizer, pausal endings (sukoon at the
 * end of a sentence), and protection of Latin words while Arabic text is processed.
 */
public final class FasihPrepHelper {
    private static final Pattern PAT_COMB_ALIF_INIT = Pattern.compile("(?<![ء-يٱ])((?:[وفبكل][َِ]?)?(?:الْ?)?)ا([ً-ْٰ]*)([ٕٓٔ])");
    private static final Pattern PAT_COMB_HAMZA_STRAY = Pattern.compile("[ٕٓٔ]");
    private static final Pattern PAT_TAN_AFTER_ALIF = Pattern.compile("اً");
    private static final Pattern PAT_ALIF_FATHA = Pattern.compile("([ب-ي])اَ");
    private static final Pattern PAT_LONE_TAN_WORD = Pattern.compile("([ً-ٍ])(ا|ى)?([^ء-ي]*)$");
    private static final Pattern PAT_RESTORE_TAN_TAIL = Pattern.compile("[ً-ِ]?(ا|ى)?([^ء-يً-ْ]*)$");
    private static final Pattern PAT_ALL_AR_MARKS = Pattern.compile("[ً-ْ]");
    /**
     * A web address is one island with everything in it (? = & # and the rest), not cut at "=" with the
     * rest read in Arabic; trailing sentence punctuation stays outside.
     */
    private static final String URL_ISLAND = "(?:[A-Za-z][A-Za-z0-9+.\\-]*://|www\\.)[^\\s<>\"'\\u0600-\\u06FF]*"
            + "[^\\s<>\"'.,;:!?)\\]\\u0600-\\u06FF\\u060C\\u061F]";
    // The number before an island starts only where a number starts (a run such as 1,2,3,... was tried
    // from every position); possessive loops, so a long run of numbers or English words cannot overflow the stack
    private static final Pattern PAT_LATIN_ISLAND = Pattern.compile(URL_ISLAND + "|(?:(?<![0-9])(?<![0-9][.,:])[0-9]++(?:[.,:][0-9]++)*+[ \\t]*)?[A-Za-z\\u00C0-\\u00D6\\u00D8-\\u00F6\\u00F8-\\u024F\\u1E00-\\u1EFF][A-Za-z\\u00C0-\\u00D6\\u00D8-\\u00F6\\u00F8-\\u024F\\u1E00-\\u1EFF0-9@._+\\-/'\\u2019&#%]*(?:[ \\t]*[.,:;!?]?[ \\t]+(?=[A-Za-z\\u00C0-\\u00D6\\u00D8-\\u00F6\\u00F8-\\u024F\\u1E00-\\u1EFF0-9])(?:[0-9]++(?:[.,:][0-9]++)*+|[A-Za-z\\u00C0-\\u00D6\\u00D8-\\u00F6\\u00F8-\\u024F\\u1E00-\\u1EFF][A-Za-z\\u00C0-\\u00D6\\u00D8-\\u00F6\\u00F8-\\u024F\\u1E00-\\u1EFF0-9@._+\\-/'\\u2019&#%]*))*+");
    private static final Pattern PAT_SEC_NUMS = Pattern.compile("[0-9\\u0660-\\u0669]+(?:[.,:/][0-9\\u0660-\\u0669]+)*");
    private static final Pattern PAT_PUA = Pattern.compile("[\ue000-\ue7ff]");
    private static final Pattern PAT_PLAIN_AR_WORD_3PLUS = Pattern.compile("[ء-يً-ْٰ]{3,}");
    private static final Pattern PAT_ANY_AR_MARKS = Pattern.compile("[ً-ْٰ]");
    private static String joinBySpace(String[] words) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < words.length; i++) {
            if (i > 0) {
                out.append(' ');
            }
            out.append(words[i]);
        }
        return out.toString();
    }

    /** Private-use characters stand for protected Latin words while Arabic text is processed. */
    private static final char PROTECTED_BASE = '\ue000';

    /** Default-dictionary entries Fasih does not use. */
    private static final Set<String> SKIP_CP = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            // An ellipsis in running text is a pause; its name is read only on its own.
            "...",
            // أما / إما: the diacritizer chooses correctly; the PBT entry dropped the hamza
            "اما",
            // Fasih 3.1: the entry made it مِنْ قَبْلْ ("before") everywhere, but on screen it is mostly مِنْ قِبَلِ
            // ("by"); the diacritizer tells them apart from the next word
            "من قبل")));

    private FasihPrepHelper() {
    }

    /** A default-dictionary entry as Fasih uses it, or null when Fasih handles that key itself. */
    public static String adaptDefaultDictEntry(String key, String reading) {
        if (key == null || reading == null) {
            return null;
        }
        String trimmed = key.trim();
        if (SKIP_CP.contains(trimmed) || SKIP_CP.contains(trimmed.toUpperCase(Locale.ROOT))) {
            return null;
        }
        return fasihEntry(key, fixSplit(key, reading));
    }

    private static final Pattern PAT_DICT_LATIN = Pattern.compile("[A-Za-z]");
    private static final Pattern PAT_DICT_AR_WORD = Pattern.compile("[\u0621-\u064A\u064B-\u0652\u0670\u0640]+");
    private static final Pattern PAT_DICT_LAST_VOWEL = Pattern.compile("[\u064B-\u0650\u0652]+(?=\u0651?[^\u0621-\u064A\u064B-\u0652]*$)");
    private static final Pattern PAT_DICT_SHADDA_VOWEL = Pattern.compile("(\u0651)[\u064B-\u0650\u0652]+(?=[^\u0621-\u064A\u064B-\u0652]*$)");

    /**
     * The add-on's _fasih_entry: an entry of the default dictionary adapted to a diacritizer that reads the sentence
     * as a whole. Half-vowelled entries (hints for another diacritizer) are dropped; a single ordinary Arabic word is
     * dropped too, as it is better read from its sentence (measured on 1,200 human-vowelled sentences, such entries
     * made 67 words wrong and 12 right); a single word kept loses the marks of its last letter, so its case ending
     * comes from the sentence. Names and phrases are kept.
     */
    static String fasihEntry(String cp, String tts) {
        if (cp == null || tts == null) {
            return tts;
        }
        int letters = 0;
        int marks = 0;
        for (int i = 0; i < tts.length(); i++) {
            char c = tts.charAt(i);
            if (c >= '\u0621' && c <= '\u064A') {
                letters++;
            } else if ((c >= '\u064B' && c <= '\u0652') || c == '\u0670') {
                marks++;
            }
        }
        if (letters > 0 && !PAT_DICT_LATIN.matcher(tts).find()) {
            if (marks < 0.5 * letters) {
                return null;
            }
            String key = cp.trim();
            if (key.indexOf(' ') >= 0 && tts.trim().indexOf(' ') >= 0) {
                tts = freeFirstCase(tts);
            }
            boolean oneWord = key.indexOf(' ') < 0 && tts.trim().indexOf(' ') < 0;
            if (oneWord && PAT_DICT_AR_WORD.matcher(key).matches()) {
                return null;
            }
            if (oneWord) {
                tts = PAT_DICT_LAST_VOWEL.matcher(tts).replaceAll("");
                tts = PAT_DICT_SHADDA_VOWEL.matcher(tts).replaceAll("$1");
            }
        }
        return tts;
    }

    private static final Pattern FIRST_WORD = Pattern.compile("^\\s*\\S+");
    private static final Pattern END_MARKS = Pattern.compile("[\u064B-\u0652]*$");
    /** A final ه، كم، هم، تم: the last vowel belongs to the word (رَحِمَهُ الله، عَلَيْكُمُ السَّلَام), not to the sentence. */
    private static final Pattern OWN_FINAL = Pattern.compile("(?:\u0647|[\u0643\u0647\u062A]\u0645)$");

    /**
     * Fasih 3.1: a phrase's first word takes its case from the words before the phrase, which the entry cannot know
     * (لوحة المفاتيح was always لَوْحَةُ, even in «مُخَطَّطَيْ لَوْحَةِ الْمَفَاتِيحِ»): its final damma or kasra is left to
     * the diacritizer. A final fatha stays: on a first word it is mostly a built-in ending (past verbs, إِنَّ، مِنَ).
     */
    static String freeFirstCase(String tts) {
        Matcher m = FIRST_WORD.matcher(tts);
        if (!m.find()) {
            return tts;
        }
        String first = m.group();
        Matcher e = END_MARKS.matcher(first);
        if (!e.find() || e.group().isEmpty()) {
            return tts;
        }
        String bare = RegexCache.of("[\u064B-\u0652\u0670]").matcher(first).replaceAll("");
        boolean letters = false;
        for (int i = 0; i < bare.length(); i++) {
            letters |= bare.charAt(i) >= '\u0621' && bare.charAt(i) <= '\u064A';
        }
        // Tanween kasr on a phrase's first word is that of a noun without its ya (جَارٍ التَّحْمِيل): its own, not a case.
        if (!letters || e.group().indexOf('\u064D') >= 0 || OWN_FINAL.matcher(bare).find()) {
            return tts;
        }
        return first.substring(0, e.start()) + RegexCache.of("[\u064C\u064D\u064F\u0650]").matcher(e.group()).replaceAll("") + tts.substring(m.end());
    }

    /** Fasih 2.1's own words: ones the diacritizer misreads at the edge of a phrase or when they stand alone. */
    private static final String[][] FASIH_WORDS = {
            {"ثم", "ثُمَّ"}, {"زر", "زِرّ"}, {"ملف", "مِلَفّ"}, {"ملفات", "مِلَفَّات"}, {"مربع", "مُرَبَّع"},
            {"مربعات", "مُرَبَّعَات"}, {"مجلد", "مُجَلَّد"}, {"مجلدات", "مُجَلَّدَات"}, {"لديك", "لَدَيْكَ"},
            {"سياسة", "سِيَاسَة"}, {"محمي", "مَحْمِيّ"}, {"معطل", "مُعَطَّل"}, {"مفعل", "مُفَعَّل"}, {"محدد", "مُحَدَّد"}};

    /** Adds Fasih's own words to the default rules, as the add-on does after loading the dictionary. */
    public static void addFasihExtraWordRules(Map<String, String> rules, List<Map.Entry<String, String>> toCompile) {
        for (String[] w : FASIH_WORDS) {
            rules.put(w[0], w[1]);
            toCompile.add(new java.util.AbstractMap.SimpleEntry<>(w[0], w[1]));
        }
    }

    /** A fatha written on the alif goes on the letter before it: "بَا" instead of "باَ". */
    public static String alifFatha(String text) {
        return text == null || text.isEmpty() ? text : PAT_ALIF_FATHA.matcher(text).replaceAll("$1\u064Eا");
    }

    private static final String ARABIC_MARKS = "[\\u064B-\\u065F\\u0670\\u0640]";

    private static boolean isArabicBlockChar(char c) {
        return (c >= '؀' && c <= 'ۿ') || c == 'ٰ' || c == 'ٱ';
    }

    /** Letters that are often written interchangeably, as a regex class. */
    private static String letterClass(char c) {
        switch (c) {
            case 'ا': // ا
            case 'ٱ': // ٱ
                return "[اٱ]";
            case 'أ': // أ
                return "[أا]";
            case 'إ': // إ
                return "[إا]";
            case 'آ': // آ
                return "[آ]";
            case 'ه': // ه
                return "[ه]";
            case 'ة': // ة
                return "[ة]";
            case 'ي': // ي
            case 'ى': // ى
                return "[يى]";
            case 'و': // و
            case 'ؤ': // ؤ
                return "[وؤ]";
            case 'ئ': // ئ
            case 'ء': // ء
                return "[ئء]";
            default:
                return Pattern.quote(String.valueOf(c));
        }
    }

    /**
     * Builds a whole-word pattern for a dictionary key that ignores diacritics
     * and tatweel and tolerates common hamza / alif / yaa spelling variants.
     */
    /** Currency symbols of the default dictionary that the number reader reads with their amount. */
    private static final Set<String> AMOUNT_SYMBOLS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "ر.س", "د.ك", "د.إ", "ج.م")));
    private static final String AMOUNT_DIGIT = "[0-9\u0660-\u0669\u06F0-\u06F9]";
    private static final String NO_MARK = "(?![\u064B-\u0652])";

    /**
     * The pattern of a default-dictionary entry. A currency symbol written plainly next to an amount ("5 ر.س",
     * "ر.س 5") is left to the number reader, which agrees the noun and its adjective with the amount (خمسة ريالات
     * سعودية); written alone, the symbol is still read by the dictionary.
     */
    static Pattern defaultRuleRegex(String key) {
        Pattern p = buildFlexibleRegexFasih(key, true);
        if (p == null || key == null || !AMOUNT_SYMBOLS.contains(key.trim())) {
            return p;
        }
        try {
            // only the plain symbol: one the diacritizer marked (د.إِ) is still read by the dictionary
            String bare = Pattern.quote(key.trim());
            String lead = p.pattern().startsWith("(?=") ? p.pattern().substring(0, p.pattern().indexOf(')') + 1) : "";
            return Pattern.compile(lead + "(?!(?<=" + AMOUNT_DIGIT + "[\\s\u00A0]{0,3})" + bare + NO_MARK + ")(?!" + bare
                    + NO_MARK + "[\\s\u00A0]{0,3}" + AMOUNT_DIGIT + ")" + p.pattern(), p.flags());
        } catch (RuntimeException e) {
            return p;
        }
    }

    /**
     * As {@link #buildFlexibleRegexFasih(String)}; with {@code capsExact}, a Latin key written in capitals (AI, HA,
     * APK) is an abbreviation and matches capitals only, so the words ai (French j'ai), ha and la are read as words
     * (2.2, built-in entries).
     */
    public static Pattern buildFlexibleRegexFasih(String key, boolean capsExact) {
        if (key == null || key.trim().isEmpty()) {
            return null;
        }
        String bare = key.trim().replaceAll(ARABIC_MARKS, "");
        if (bare.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        boolean arabic;
        char first = bare.charAt(0);
        if (isArabicBlockChar(first)) {
            if (first >= '\u0600' && first <= '\u06FF' && first != ' ') {
                sb.append("(?=").append(letterClass(first)).append(')');
            }
            sb.append("(?<![\\u0621-\\u064A\\u0670\\u0671\\u064B-\\u065F\\u0640])");
            arabic = true;
        } else {
            if (Character.isLetterOrDigit(first) || first == '_') {
                // Not inside a word joined by an apostrophe either (the "ai" of j'ai, the "s" of it's)
                sb.append("(?<![a-zA-Z0-9_\\u00C0-\\u024F'\\u2019])");
            }
            arabic = false;
        }
        for (int i = 0; i < bare.length(); i++) {
            char c = bare.charAt(i);
            if (c == ' ') {
                sb.append("\\s+");
            } else if (c >= '؀' && c <= 'ۿ') {
                sb.append(letterClass(c)).append(ARABIC_MARKS).append('*');
                arabic = true;
            } else {
                sb.append(Pattern.quote(String.valueOf(c)));
            }
        }
        char last = bare.charAt(bare.length() - 1);
        if (isArabicBlockChar(last)) {
            sb.append("(?!").append(ARABIC_MARKS).append("*[\\u0621-\\u064A\\u0670\\u0671])");
        } else if (Character.isLetterOrDigit(last) || last == '_') {
            sb.append("(?![a-zA-Z0-9_\\u00C0-\\u024F]|['\\u2019][a-zA-Z])");
        }
        boolean exactCaps = capsExact && !arabic && bare.equals(bare.toUpperCase(java.util.Locale.ROOT))
                && RegexCache.of(".*[A-Z].*").matcher(bare).matches();
        try {
            // Latin-only keys match case-insensitively, except a built-in abbreviation in capitals.
            return Pattern.compile(sb.toString(), arabic || exactCaps ? 0 : Pattern.CASE_INSENSITIVE);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Combining hamzas written on a bare alif at the start of a word become the proper letter
     * (ا + hamza below → إِ, + madda → آ, + hamza above → أ); any other stray ones are dropped.
     */
    public static String cleanCombiningHamzas(String text) {
        if (text == null || text.isEmpty() || !hasCombiningHamza(text)) {
            return text;
        }
        Matcher m = PAT_COMB_ALIF_INIT.matcher(text);
        if (m.find()) {
            StringBuffer out = new StringBuffer(text.length() + 4);
            do {
                String prefix = m.group(1);
                String marks = m.group(2);
                char hamza = m.group(3).charAt(0);
                String replacement;
                if (hamza == '\u0655') {
                    replacement = prefix + "إِ";             // hamza below: its kasra replaces the marks
                } else if (hamza == '\u0653') {
                    replacement = prefix + "آ";              // madda
                } else {
                    replacement = prefix + "أ" + marks;      // hamza above keeps the marks
                }
                m.appendReplacement(out, Matcher.quoteReplacement(replacement));
            } while (m.find());
            m.appendTail(out);
            text = out.toString();
        }
        return PAT_COMB_HAMZA_STRAY.matcher(text).replaceAll("");
    }

    /**
     * Diacritizes one chunk when diacritization is on: lone tanween is taken out first (the model
     * would otherwise drop it), the model's output is merged with the user's own diacritics, and
     * the add-on's corrections are applied.
     */
    public static String diacritizeChunk(Context context, ArabicDiacritizer diacritizer, String text) {
        if (text == null) {
            return null;
        }
        if (context != null) {
            try {
                if (!PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext())
                        .getBoolean("diacritize_arabic", true)) {
                    return text;
                }
            } catch (Throwable ignored) {
            }
        }
        if (diacritizer != null && diacritizer.isStillLoading() && diacritizer.barqMeanwhile() == null
                && !ConvertSettings.converting()) {
            return ArabicSymbolHelper.fixPostDiacritizerNumbers(text);   // a cold start: spoken as written rather than late
        }
        // A final ى read with a kasra before it is a ya written the Egyptian way ("فى" for "في"); for speech
        // only: the diacritization screen keeps the letters as written.
        return kasraAlifMaqsura(FinalYa.letters(text, diacritizeChunkCore(diacritizer, text)));
    }

    /**
     * The diacritization step itself, whatever the reading settings say (the diacritization screen uses it):
     * the model's marks merged with the writer's own, then the add-on's corrections.
     */
    /**
     * A shadda typed without a vowel («المحوّل», «عطّل», common in modern writing) is kept out of the model's sight: given
     * it, the model left the letter without a vowel. {@link ArabicDiacritizer#mergeUserDiacritics} puts it back.
     */
    private static final Pattern LONE_SHADDA = Pattern.compile("(?<![\u064B-\u0650\u0652])\u0651(?![\u064B-\u0650\u0652\u0670])");

    static String diacritizeChunkCore(ArabicDiacritizer diacritizer, String text) {
        if (text == null) {
            return null;
        }
        if (text.trim().length() > 1 && diacritizer != null && !SpeechRequests.isStale()) {
            try {
                String input = tanweenPre(text);
                List<String> loneTanween = new ArrayList<>();
                String diacritized = diacritizer.diacritizeWhole(LONE_SHADDA.matcher(stripLoneTanween(input, loneTanween)).replaceAll(""));
                if (diacritized != null && !diacritized.trim().isEmpty()) {
                    String restored = restoreTanween(diacritized, loneTanween);
                    String merged = WriterMarks.apply(input, restored,
                            ArabicDiacritizer.mergeUserDiacritics(input, restored), diacritizer::keepingMarks);
                    String fixed = cleanCombiningHamzas(ArabicTextNormalizer.restoreHamza(input, merged));
                    // The name of God with its shadda and long aa (the add-on's _fix_allah_diacritics).
                    fixed = AllahNameHelper.fix(fixed);
                    fixed = ArabicTextNormalizer.fixNaaPronoun(input, fixed);
                    fixed = ArabicTextNormalizer.dedupeTanween(fixed);
                    fixed = ArabicTextNormalizer.fixBareHamzaVowel(fixed);
                    fixed = ArabicTextNormalizer.swapTanweenFathaAlif(fixed);
                    // Tanween fath before its alif maqsura ("هُدًى"): written after it ("هُدىً"), the voices read "hudaaan".
                    text = JoinedNouns.fix(input, ModelSlips.fix(input,
                            tanweenBeforeAlifMaqsura(tanweenPost(FinalYa.vowels(text, fixed, restored)))));
                }
            } catch (Exception t) {
                android.util.Log.w("Fasih.FasihPrepHelper", "The diacritizer or the marks after it failed: read as written", t);
                // The text is spoken undiacritized rather than not at all.
            }
        }
        return ArabicSymbolHelper.fixPostDiacritizerNumbers(text);
    }

    /**
     * A word-final ى (alif maqsura) after a kasra: the diacritizer reads the word with a final ya, as in
     * the common way of writing "في" as "فى" or "الذي" as "الذى". An alif maqsura is never read after a
     * kasra, and the voices read "ِى" as "i" followed by "aa", so it becomes the ya the diacritizer meant, with
     * any mark of its own («الْمِصْرِىّ»).
     */
    private static final Pattern KASRA_ALIF_MAQSURA = Pattern.compile(
            "(?<=[\u0621-\u063F\u0641-\u064A])(\u0651?)\u0650(\u0651?)\u0649(?![\u0621-\u064A\u0671])");

    private static final Pattern TANWEEN_AFTER_ALIF_MAQSURA = Pattern.compile(
            "\u0649\u064B(?![\u0621-\u064A\u0671\u064B-\u0652\u0670])");

    static String tanweenBeforeAlifMaqsura(String text) {
        if (text == null || text.indexOf('\u0649') < 0) {
            return text;
        }
        return TANWEEN_AFTER_ALIF_MAQSURA.matcher(text).replaceAll("\u064B\u0649");
    }

    static String kasraAlifMaqsura(String text) {
        if (text == null || text.indexOf('\u0649') < 0) {
            return text;
        }
        return KASRA_ALIF_MAQSURA.matcher(text).replaceAll("$1\u0650$2\u064A");
    }

    private static boolean hasCombiningHamza(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\u0653' || c == '\u0654' || c == '\u0655') {
                return true;
            }
        }
        return false;
    }

    /**
     * When a one-word Arabic key is read as several words, the reading's parts are joined back
     * into one word except before "ال" and Latin words: "عبدالله" → "عبد الله" is kept apart,
     * a split such as "مست شفى" is not.
     */
    public static String fixSplit(String key, String reading) {
        if (key == null || reading == null) {
            return reading;
        }
        String trimmedKey = key.trim();
        String trimmedReading = reading.trim();
        if (trimmedKey.indexOf(' ') >= 0 || trimmedReading.indexOf(' ') < 0
                || !PAT_PLAIN_AR_WORD_3PLUS.matcher(trimmedKey).matches()) {
            return reading;
        }
        String[] parts = reading.split(" ");
        StringBuilder out = new StringBuilder(parts[0]);
        for (int i = 1; i < parts.length; i++) {
            String part = parts[i];
            String bare = PAT_ANY_AR_MARKS.matcher(part).replaceAll("");
            boolean keepApart = bare.isEmpty() || bare.startsWith("ال") || bare.startsWith("ٱل")
                    || (bare.charAt(0) >= 'A' && bare.charAt(0) <= 'Z')
                    || (bare.charAt(0) >= 'a' && bare.charAt(0) <= 'z');
            if (keepApart) {
                out.append(' ');
            }
            out.append(part);
        }
        return out.toString();
    }

    /** ar_prep.mark_wasl: hamzat al-wasl in connected speech, after the add-on's clean-up of the marks. */
    public static String markWasl(String text) {
        return text == null || text.isEmpty() ? text : AddonText.markWasl(text);
    }

    /**
     * ar_prep.pausal_ending: the last word of each sentence, and of the text, in its pausal form (waqf), unless a
     * chunk is cut where speech goes on (before an emoji or a bracket).
     */
    public static String pausalEnding(String text) {
        if (text == null || text.isEmpty() || PausePunctuationHelper.isSuppressSukunActive()) {
            return text;
        }
        return AddonText.pausalEnding(text, true);
    }

    /** The full preparation of a short request (a word, a letter, a label) spoken in one piece. */
    public static String processSingleFallback(Context context, ArabicDiacritizer diacritizer, String text,
                                               boolean singleCharRequest) {
        if (text == null) {
            return null;
        }
        String expanded = KeyboardDiacriticHelper.expandInSsmlOrContext(UserDictEngine.prepareForPreprocessing(text));
        if (singleCharRequest) {
            String name = ArabicTextNormalizer.getSingleCharName(expanded);
            if (name != null && !name.isEmpty()) {
                return singleCharName(context, expanded, name);
            }
        }
        String timed = singleCharRequest ? expanded : AddonNumbers.arabicDayPart(expanded);
        String text2 = separateAbd(EmojiPipelineHelper.replaceEmojisIfEnabled(context, timed));
        boolean diacritize = !singleCharRequest;
        boolean pauseSukoon = true;
        if (context != null) {
            try {
                android.content.SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
                pauseSukoon = PronunciationRules.on(PronunciationRules.PAUSE_SUKOON);
                diacritize = diacritize && prefs.getBoolean("diacritize_arabic", true);
            } catch (Throwable ignored) {
            }
        }
        if (singleCharRequest) {
            // characters read one by one: numbers and names as the normalizer reads them, without the diacritizer
            String normalized = ArabicTextNormalizer.normalize(text2, true);
            if (ArabicTextNormalizer.isPreDiacritizedSpelling(normalized)) {
                return markWasl(AddonText.hiddenA(AddonText.alifMarks(AddonText.alifFatha(normalized))));
            }
            return arabicCore(context instanceof RHVoiceService ? (RHVoiceService) context : null, normalized, false,
                    pauseSukoon, true);
        }
        String read = arabicCore(context instanceof RHVoiceService ? (RHVoiceService) context : null, text2, diacritize,
                pauseSukoon, true);
        // a Latin word beside a time whose PM became «مساءً» stays readable by the Arabic voice, as it was
        return read == null || timed.equals(expanded) || ArabicTextNormalizer.useBilingual ? read
                : ArabicTextNormalizer.LatinTransliterator.transliterate(read);
    }

    /**
     * The add-on's Arabic core (arabic_pipeline._arabic_core) for one piece of Arabic text whose Latin words are
     * protected: the Mushaf's spelling, joined عبد names, numbers and abbreviations, the diacritizer, words with
     * fixed vowels, the learned pauses of a long stretch, everyday case endings, the pausal form and hamzat al-wasl.
     * Each step that fails leaves the text as it was, so speech never stops.
     *
     * @param atEnd nothing follows the piece in its chunk (its last word is then in its pausal form)
     */
    public static String arabicCore(RHVoiceService service, String text, boolean diacritize, boolean pausal,
                                    boolean atEnd) {
        if (text == null || text.trim().isEmpty()) {
            return text;
        }
        if (PAT_ASCII_LETTER.matcher(text).find()) {
            // Latin words left in the piece (in an emoji's name, say) are hidden from the Arabic steps, as the
            // add-on hides them before its Arabic core
            List<String> latin = new ArrayList<>();
            String guarded = protectIslands(text, PAT_LATIN_ISLAND, CORE_BASE, latin, true);
            if (!latin.isEmpty() && latin.size() < 256) {
                return unprotectCore(arabicCoreProtected(service, guarded, diacritize, pausal, atEnd), latin);
            }
        }
        return arabicCoreProtected(service, text, diacritize, pausal, atEnd);
    }

    private static final Pattern LONE_MARKED_LETTER = Pattern.compile("\\s*[\u0621-\u064A][\u064B-\u0652\u0670]+\\s*");

    private static String arabicCoreProtected(RHVoiceService service, String text, boolean diacritize, boolean pausal,
                                              boolean atEnd) {
        if (!PronunciationRules.on(PronunciationRules.PROOFREADING)) {
            text = SafeStep.apply("spelling", text, t -> step(t, ArabicSpelling.fix(t, AddonText.startsRequest(t))));
        }
        NeuralVoices.TinyReading reading = null;
        try {
            reading = NeuralVoices.reading(service, VoiceSelectorHelper.resolveVoice(service, null));
        } catch (Throwable t) {
            android.util.Log.w("Fasih.FasihPrepHelper", "The voice's reading is not known", t);
        }
        if (reading == null) {
            return arabicCoreRead(service, text, diacritize, pausal, atEnd, true, true);
        }
        String given = arabicCoreRead(service, text, diacritize && reading.diacritize(), pausal, atEnd, !reading.keepsLetters(), false);
        try {
            return step(given, reading.fit(text, given, pausal && !fullCaseEndings(service)));
        } catch (Throwable t) {
            return given;
        }
    }

    private static String join(String text, boolean join, boolean noon) {
        return join ? AddonText.markWasl(text, noon) : text;
    }

    /** {@code join}: words are written as they join in speech (فِ ٱلبيت); {@code noon}: a tanween too (رَجُلُنِ ٱسْتَقَالَ). */
    private static String arabicCoreRead(RHVoiceService service, String text, boolean diacritize, boolean pausal,
                                         boolean atEnd, boolean join, boolean noon) {
        // (off unless chosen) the writer's harakat exactly as written, for checking a vowelled
        // text (a lesson, a poem, the Qur'an): no fixed words, no phrase breaks, no light case and no pausal ending
        final boolean proofing = PronunciationRules.on(PronunciationRules.PROOFREADING);
        // the request itself went through it already; what is left here comes from an entry of a dictionary
        String out = AddonText.MUSHAF_MARKS.matcher(text).find() ? step(text, AddonText.uthmani(text)) : text;
        try {
            out = step(out, ArabicTextNormalizer.normalize(
                    AddonText.splitAbd(ArabicTextNormalizer.normalizePresentationForms(out)), false));
        } catch (Throwable t) {
            android.util.Log.w("Fasih.FasihPrepHelper", "The text rules failed: read as written", t);
        }
        if (!LONE_MARKED_LETTER.matcher(out).matches()) {
            out = step(out, AddonText.loosePrefix(AddonText.nameLoneLetters(out), atEnd));
        }
        try {
            if (ArabicTextNormalizer.isPreDiacritizedSpelling(out)) {
                return step(out, join(AddonText.hiddenA(AddonText.alifMarks(AddonText.alifFatha(out))), join, noon));
            }
        } catch (Throwable t) {
            android.util.Log.w("Fasih.FasihPrepHelper", "The check of a spelled text failed", t);
        }
        out = step(out, AddonText.tanweenPre(out));
        String[] authored = AddonText.authoredTokens(out);
        // whether a word before a pause loses its vowel here: the person's choice, and that of the mark after this chunk
        final boolean sukoonAtPause = PronunciationRules.on(PronunciationRules.PAUSE_SUKOON)
                && !PausePunctuationHelper.isSuppressSukunActive();
        // a fully vowelled text (the Qur'an, poetry, school books) keeps the case endings its author wrote
        boolean vowelled = AddonText.isWriterVowelled(out);
        if (diacritize && service != null) {
            try {
                // Fasih 3.1: a word its writer vowelled in full is read as written; the diacritizer is only for the
                // others (it made مُبِينٌ into مُبِيَّنٌ)
                out = step(out, AddonText.keepWritten(out, step(out, service.diacritizeArabicChunk(out)),
                        !sukoonAtPause && !proofing));
            } catch (Throwable t) {
                android.util.Log.w("Fasih.FasihPrepHelper", "The marks could not be added", t);
            }
        }
        try {
            out = step(out, AddonText.tanweenPost(out));
            out = step(out, NumberGrammar.countedNoun(out));
            if (diacritize && !vowelled && !proofing) {
                out = step(out, AddonText.fixedWords(out, authored));
                out = step(out, AddonText.labels(out));
                String voice = VoiceSelectorHelper.resolveVoice(service, null);
                out = step(out, AddonText.phraseBreaks(out, VoiceCatalog.isBilingualVoice(service, voice) && !NeuralVoices.isTiny(voice)
                        && !PronunciationRules.AMOUNT_FEW.equals(PronunciationRules.choice(PronunciationRules.PHRASE_AMOUNT))));
            }
            boolean fullCase = fullCaseEndings(service);
            boolean sukoonAll = PronunciationRules.ENDINGS_SUKOON.equals(PronunciationRules.choice(PronunciationRules.ENDINGS));
            if ((!fullCase || sukoonAll) && !vowelled && !proofing) {
                if (!fullCase) {
                    out = step(out, AddonText.lightCase(out, sukoonAtPause));
                }
                if (sukoonAll) {
                    String voice = VoiceSelectorHelper.resolveVoice(service, null);
                    out = step(out, AddonText.sukoonAll(out, pausal && !PronunciationRules.keepsVowelAtAMark()
                            && !LONE_MARKED_LETTER.matcher(out).matches(), NeuralVoices.isPhonon(voice) || NeuralVoices.isTiny(voice)));
                }
                out = out.replace("أَحَد عَشَر", "أَحَدَ عَشَر");           // the first word of the number 11
            }
            // Case endings in the middle of a sentence leave the last word to its own rule (sukoon at a pause), as
            // Fasih 1.0 read; one letter with its marks said on its own (بَّ, a grapheme being inspected) keeps the
            // marks the writer gave it
            if (pausal && !proofing && !LONE_MARKED_LETTER.matcher(out).matches()
                    && !PausePunctuationHelper.isSuppressSukunActive()) {
                out = step(out, AddonText.tanweenPost(AddonText.pausalEnding(out, atEnd)));
            }
            return step(out, join(AddonText.writersOwn(AddonText.hiddenA(out)), join, noon));
        } catch (Throwable t) {
            return out;
        }
    }

    /**
     * A character named on its own (cursor movement, spelling): the name in its pausal form (شَدَّة, not شَدَّةٌ).
     * With Khaled a lone alif is «أَلِفٌ»; the engine itself says it well with Khaled Premium.
     */
    public static String singleCharName(Context context, String character, String name) {
        if (character != null && character.trim().equals("\u0627") && isKhaled(context)) {
            return AddonText.KHALED_ALIF;
        }
        return AddonText.engineSafe(markWasl(pausalEnding(alifFatha(name))));
    }

    private static boolean isKhaled(Context context) {
        try {
            String voice = VoiceSelectorHelper.resolveVoice(context, null);
            if (voice == null) {
                return false;
            }
            String name = voice.toLowerCase(Locale.ROOT);
            return name.startsWith("khaled") && !name.contains("premium");
        } catch (Throwable t) {
            return false;
        }
    }

    /** The add-on's _step: a step whose result is empty keeps the text it was given. */
    private static String step(String before, String after) {
        return after != null && !after.trim().isEmpty() ? after : before;
    }

    /** Case endings in the middle of a sentence, on by default as in Fasih 1.0; off reads them only where a phrase ends. */
    static boolean fullCaseEndings(Context context) {
        if (context == null) {
            return false;
        }
        return !PronunciationRules.ENDINGS_LIGHT.equals(PronunciationRules.choice(PronunciationRules.ENDINGS));
    }

    /**
     * Replaces Latin words (and, for the secondary voice, numbers) by private-use placeholders so
     * Arabic processing leaves them alone; {@link #unprotectLatin} puts them back. Private-use
     * characters already in the text cannot be spoken and would be mistaken for placeholders, so
     * they are removed first.
     */
    public static String protectLatin(String text, String mode, List<String> store) {
        if (text == null || text.isEmpty() || "arabic".equalsIgnoreCase(mode)) {
            return text;
        }
        String out = PAT_PUA.matcher(text).replaceAll("");
        out = protectIslands(out, PAT_LATIN_ISLAND, PROTECTED_BASE, store, "auto".equalsIgnoreCase(mode));
        if ("secondary".equalsIgnoreCase(mode)) {
            out = protect(out, PAT_SEC_NUMS, store);
        }
        return out;
    }

    private static final Pattern PAT_ROMAN_OK = Pattern.compile("(?:X{0,2})(?:IX|IV|V?I{0,3})");

    /**
     * The add-on's _protect: Latin islands become private-use placeholders from {@code base}. In "auto" mode a
     * Roman numeral right after an Arabic word (الفصل IV) is read in Arabic, as the add-on's normalizer reads it.
     */
    private static String protectIslands(String text, Pattern pattern, char base, List<String> store, boolean auto) {
        Matcher m = pattern.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        int last = 0;
        do {
            String tok = m.group();
            out.append(text, last, m.start());
            last = m.end();
            if (auto && tok.length() >= 2 && PAT_ROMAN_OK.matcher(tok).matches()) {
                int k = m.start() - 1;
                while (k >= 0 && Character.isWhitespace(text.charAt(k))) {
                    k--;
                }
                int ws = k;
                while (ws > 0 && text.charAt(ws - 1) >= '\u0600' && text.charAt(ws - 1) <= '\u06FF'
                        && !Character.isWhitespace(text.charAt(ws - 1))) {
                    ws--;
                }
                String word = k >= 0 ? AddonNumbers.romanWord(tok, text.substring(ws, k + 1)) : null;
                if (word != null && k >= 0 && text.charAt(k) >= '\u0600' && text.charAt(k) <= '\u06FF') {
                    out.append(word);                  // read in Arabic, as the add-on's normalizer reads it
                    continue;
                }
            }
            store.add(tok);
            out.append((char) (base + store.size() - 1));
        } while (m.find());
        out.append(text, last, text.length());
        return out.toString();
    }

    private static final char CORE_BASE = '\ue600';
    private static final Pattern PAT_CORE_PUA = Pattern.compile("[\ue600-\ue6ff]");
    private static final Pattern PAT_ASCII_LETTER = Pattern.compile("[A-Za-z]");

    private static String unprotectCore(String text, List<String> store) {
        if (text == null || store.isEmpty()) {
            return text;
        }
        Matcher m = PAT_CORE_PUA.matcher(text);
        StringBuilder out = new StringBuilder(text.length() + 16);
        int last = 0;
        while (m.find()) {
            int index = m.group().charAt(0) - CORE_BASE;
            out.append(text, last, m.start()).append(index >= 0 && index < store.size() ? store.get(index) : "");
            last = m.end();
        }
        out.append(text, last, text.length());
        return out.toString();
    }

    private static String protect(String text, Pattern pattern, List<String> store) {
        Matcher m = pattern.matcher(text);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            store.add(m.group());
            char placeholder = (char) (PROTECTED_BASE + store.size() - 1);
            m.appendReplacement(out, Matcher.quoteReplacement(String.valueOf(placeholder)));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** Puts back what {@link #protectLatin} replaced. */
    public static String unprotectLatin(String text, List<String> store) {
        if (text == null || store == null || store.isEmpty()) {
            return text;
        }
        Matcher m = PAT_PUA.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuffer out = new StringBuffer();
        do {
            int index = m.group().charAt(0) - PROTECTED_BASE;
            String original = index >= 0 && index < store.size() ? store.get(index) : "";
            m.appendReplacement(out, Matcher.quoteReplacement(original));
        } while (m.find());
        m.appendTail(out);
        return out.toString();
    }

    /** Puts back the tanween {@link #stripLoneTanween} took out ("index:mark" entries). */
    public static String restoreTanween(String text, List<String> removed) {
        if (text == null || removed == null || removed.isEmpty()) {
            return text;
        }
        String[] words = text.split(" ", -1);
        for (String entry : removed) {
            int colon = entry.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            int index = Integer.parseInt(entry.substring(0, colon));
            String tanween = entry.substring(colon + 1);
            if (index < 0 || index >= words.length) {
                continue;
            }
            String word = words[index];
            Matcher m = PAT_RESTORE_TAN_TAIL.matcher(word);
            if (m.find()) {
                words[index] = word.substring(0, m.start()) + tanween
                        + (m.group(1) != null ? m.group(1) : "") + (m.group(2) != null ? m.group(2) : "");
            }
        }
        return joinBySpace(words);
    }

    /** Names written joined are read as two words (عبدالله → عبد الله), as the add-on does. */
    public static String separateAbd(String text) {
        return AddonText.splitAbd(text);
    }

    /**
     * Takes out tanween that is the only mark of its word (the model tends to drop or misplace
     * it); each removal is recorded as "index:mark" in {@code removed}.
     */
    public static String stripLoneTanween(String text, List<String> removed) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String[] words = text.split(" ", -1);
        for (int i = 0; i < words.length; i++) {
            String word = words[i];
            Matcher m = PAT_LONE_TAN_WORD.matcher(word);
            if (!m.find() || countMarks(word, 2) != 1) {
                continue;
            }
            words[i] = word.substring(0, m.start()) + (m.group(2) != null ? m.group(2) : "")
                    + (m.group(3) != null ? m.group(3) : "");
            if (removed != null) {
                removed.add(i + ":" + m.group(1));
            }
        }
        return joinBySpace(words);
    }

    /** The number of Arabic marks in {@code word}, counting no further than {@code limit}. */
    private static int countMarks(String word, int limit) {
        Matcher m = PAT_ALL_AR_MARKS.matcher(word);
        int count = 0;
        while (count < limit && m.find()) {
            count++;
        }
        return count;
    }

    /** arabic_pipeline._tanween_post: tanween and alif marks written the add-on's way. */
    public static String tanweenPost(String text) {
        return text == null || text.isEmpty() ? text : AddonText.tanweenPost(text);
    }

    /** "اً" → "ًا" before diacritization. */
    public static String tanweenPre(String text) {
        return text == null || text.isEmpty() ? text : PAT_TAN_AFTER_ALIF.matcher(text).replaceAll("\u064Bا");
    }
}
