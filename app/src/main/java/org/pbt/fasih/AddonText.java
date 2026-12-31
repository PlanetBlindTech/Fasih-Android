package org.pbt.fasih;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Arabic text steps of Fasih for NVDA 2.1 (Riad Assoum), ported line by line so the app reads
 * as the add-on does: ar_prep.py (hamzat al-wasl in connected speech, the pausal form, everyday case
 * endings) and the parts of arabic_pipeline.py that come after the diacritizer (tanween clean-up,
 * the Mushaf's Uthmani marks, words with fixed vowels, the learned pause model, and the last
 * clean-up for the engine). Each method gives the same result as the Python function it names.
 */
final class AddonText {
    private static final String TAG = "Fasih.AddonText";

    private AddonText() {
    }

    private static final char ALEF = '\u0627';
    private static final char WASLA = '\u0671';
    /** ar_prep.MARKS: the short vowels, tanween, shadda, sukun and the dagger alif. */
    private static final String MARKS = "\u064B-\u0652\u0670";
    /** Letters, as ar_prep spells them (Persian letters included). */
    private static final String LET = "\u0621-\u064A\u067E\u0686\u0698\u06A4\u06A8\u06AF\u06A9\u06CC";

    private static final Pattern WORD = Pattern.compile("[\u0621-\u064A\u0671\u067E\u0686\u0698\u06A4\u06A8\u06AF\u06A9\u06CC" + MARKS + "\u0640]+");
    private static final Pattern PHRASE_BREAK = Pattern.compile("[.,;:!?\u060C\u061B\u061F\u06D4()\\[\\]{}\"\u00AB\u00BB\n\\-\u2013\u2014]");
    private static final Pattern MARKS_ONLY = Pattern.compile("[" + MARKS + "]");

    private static final Pattern[] COMPOSE = {
            Pattern.compile("\u0627([\u064B-\u0652\u0670]*)\u0654"), Pattern.compile("\u0627([\u064B-\u0652\u0670]*)\u0655"),
            Pattern.compile("\u0627([\u064B-\u0652\u0670]*)\u0653"), Pattern.compile("\u0648([\u064B-\u0652\u0670]*)\u0654"),
            Pattern.compile("\u064A([\u064B-\u0652\u0670]*)\u0654"), Pattern.compile("\u0649([\u064B-\u0652\u0670]*)\u0654")};
    private static final String[] COMPOSED = {"\u0623", "\u0625", "\u0622", "\u0624", "\u0626", "\u0626"};
    private static final Pattern UNREADABLE_MARKS = Pattern.compile("[\u0610-\u061A\u0653-\u065F\u06D6-\u06ED]");
    private static final Pattern SUN_LAM_SUKUN = Pattern.compile("(?<![" + LET + "])((?:[\u0648\u0641\u0628\u0643][\u064E\u0650]?)?(?:[\u0627\u0671][\u064E]?\u0644|\u0644\u0650?\u0644))\u0652"
            + "([\u062A\u062B\u062F\u0630\u0631\u0632\u0633\u0634\u0635\u0636\u0637\u0638\u0644\u0646])([\u064B-\u0652]*)");
    private static final Pattern ORPHAN_MARKS = Pattern.compile("(^|(?<=[^" + LET + "\u0671\u064B-\u0652\u0670]))[\u064B-\u0652\u0670]+");
    private static final Pattern FINAL_YA = Pattern.compile("([\u0628-\u063A\u0641-\u0648])(?=\u064A(?![" + LET + "\u064B-\u0652\u0670]))");

    private static final Pattern MAQSURA_TANWEEN = Pattern.compile("\u064E?\u0649\u064E?\u064B(?![\u0621-\u064A\u0671\u064B-\u0652\u0670])");
    private static final Pattern SILENT_ALIF_MIA = Pattern.compile("(?<=\u0645\u0650)\u0627(?=\u0626)");
    private static final Pattern SILENT_ALIF_WAW = Pattern.compile("(?<=[\u064E\u0651]\u0648\u064F)\u0627(?![\u0621-\u064A\u064B-\u0652])|(?<=\u0624\u064F)\u0627(?![\u0621-\u064A\u064B-\u0652])");
    private static final Pattern OWN_LAM = Pattern.compile("(?<![\u0621-\u064A])((?:[\u0648\u0641\u0628][\u064E\u0650])?[\u0627\u0671]\u0644)\u0652(?!\u062A\u064E[\u0621-\u064A]\u064E(?:\u0627[\u0621-\u064A]|[\u0621-\u064A](?:\u064F\u0651|\u0651\u064F)))(?=\u062A(?:"
            + "\u064E(?:\u0642\u064E(?:\u0649|\u0627|\u0637|\u064A\u0652|\u0648\u0652|\u062A|\u0645\u064E)|\u0641\u064E?(?:\u0651|\u062A)|\u0632\u064E|\u0645[\u064E\u0650]?\u0633|\u0647\u064E?\u0645|\u062D\u064E?[\u0642\u0645]|\u0628\u064E?\u0633|\u0635\u064E?\u0642|\u062C\u064E?\u0623|\u0642\u0650)"
            + "|\u0650(?:\u0642\u064E\u0627|\u0632\u064E\u0627|\u0641\u064E\u0627|\u0645\u064E\u0627\u0633|\u0647\u064E\u0627|\u062D\u064E\u0627|\u0628\u064E\u0627|\u0635\u064E\u0627|\u062C\u064E\u0627\u0621)))");

    static String normalizePrep(String text) {
        for (int i = 0; i < COMPOSE.length; i++) {
            text = COMPOSE[i].matcher(text).replaceAll(COMPOSED[i] + "$1");
        }
        text = UNREADABLE_MARKS.matcher(text).replaceAll("");
        text = text.replace("\u0640", "");
        // Fasih 3.1: tanween fath on an alif maqsura (معنىً، هُدىً) goes on the letter before it; written on it, it was
        // read as a ya ("ma'nyan")
        text = MAQSURA_TANWEEN.matcher(text).replaceAll("\u064B\u0649");
        // the silent alif of مِائَة, and the silent alif after a waw with a damma of its own (آتَوُا ٱلزَّكَاةَ، يَبْدَؤُا)
        text = SILENT_ALIF_MIA.matcher(text).replaceAll("");
        text = SILENT_ALIF_WAW.matcher(text).replaceAll("");
        // in اِلْتَقَى، اِلْتِزَام، اِلْتَفَتَ the lam is the word's own, not the article
        text = OWN_LAM.matcher(text).replaceAll("$1\u0001");
        Matcher m = SUN_LAM_SUKUN.matcher(text);
        if (m.find()) {
            StringBuffer sb = new StringBuffer();
            do {
                String marks = m.group(3);
                if (marks.indexOf('\u0651') < 0) {
                    marks = "\u0651" + marks;
                }
                m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + m.group(2) + marks));
            } while (m.find());
            m.appendTail(sb);
            text = sb.toString();
        }
        text = text.replace('\u0001', '\u0652');
        text = ORPHAN_MARKS.matcher(text).replaceAll("");
        return FINAL_YA.matcher(text).replaceAll("$1\u0650");
    }

    // pausal form (waqf)

    // A chunk that ends in a comma, a colon or a closing quote ends its last word too, as in Fasih 1.0
    private static final Pattern END = Pattern.compile("([" + LET + "\u0671][" + LET + "\u0671\u064B-\u0652\u0670]*)(?=\\s*[)\\]}\"\u00BB\u201D']*\\s*(?:[.!?\u061F\u06D4\n]|[,\u060C\u061B;:!\\-_\u2026]*\\s*$))",
            UnicodeRegex.FLAG);
    /** The same, without the end of the text (a segment that more text follows). */
    private static final Pattern END_INSIDE = Pattern.compile("([" + LET + "\u0671][" + LET + "\u0671\u064B-\u0652\u0670]*)(?=\\s*[.!?\u061F\u06D4\n])",
            UnicodeRegex.FLAG);
    private static final Pattern PHRASE_END = Pattern.compile("([" + LET + "\u0671][" + LET + "\u0671\u064B-\u0652\u0670]*)(?=\\s*[,:\u060C\u061B;])",
            UnicodeRegex.FLAG);
    private static final Pattern TAN_FATH_ALIF_END = Pattern.compile("(\u064B(\u0651?)\u0627|\u0627\u064B)$");
    private static final Pattern TAN_FATH_YA_END = Pattern.compile("(\u064B(\u0651?)\u0649|\u0649\u064B)$");
    private static final Pattern TA_MARBUTA_END = Pattern.compile("\u0629[\u064B-\u0652]*$");
    private static final Pattern FINAL_MARKS = Pattern.compile("[\u064B-\u0652]+$");
    private static final Pattern VOWEL_OR_TANWEEN = Pattern.compile("[\u064B-\u0650]");

    /** ar_prep._waqf_word. */
    static String waqfWord(String w) {
        if ("\u0627\u0644\u0644\u0647\u0645".equals(MARKS_ONLY.matcher(w).replaceAll(""))) {
            return w; // The final fatha of اللَّهُمَّ is part of the word, not a case ending
        }
        Matcher m = TAN_FATH_ALIF_END.matcher(w);
        if (m.find()) {
            return w.substring(0, m.start()) + (m.group(2) != null ? m.group(2) : "") + "\u064E\u0627";
        }
        m = TAN_FATH_YA_END.matcher(w);
        if (m.find()) {
            return w.substring(0, m.start()) + (m.group(2) != null ? m.group(2) : "") + "\u064E\u0649";
        }
        m = TA_MARBUTA_END.matcher(w);
        if (m.find()) {
            return w.substring(0, m.start()) + "\u0629";
        }
        m = FINAL_MARKS.matcher(w);
        if (m.find()) {
            return w.substring(0, m.start()) + VOWEL_OR_TANWEEN.matcher(m.group()).replaceAll("");
        }
        return w;
    }

    private static String waqfAll(Pattern p, String text) {
        Matcher m = p.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuffer sb = new StringBuffer();
        do {
            m.appendReplacement(sb, Matcher.quoteReplacement(writerEnds(m.group(1)) ? m.group(1) : waqfWord(m.group(1))));
        } while (m.find());
        m.appendTail(sb);
        return sb.toString();
    }

    /** ar_prep.pausal_ending; {@code atEnd} false when more text follows (only sentence ends inside count). */
    static String pausalEnding(String text, boolean atEnd) {
        return text == null || text.isEmpty() ? text : waqfAll(atEnd ? END : END_INSIDE, text);
    }

    /**
     * ar_prep.light_case: everyday reading, no case endings in the middle of a phrase. {@code pausal}: the word before a
     * comma or a colon ends in sukoon; false when the person switched that off, or keeps the vowel at that mark.
     */
    static String lightCase(String text, boolean pausal) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        text = pausal ? waqfAll(PHRASE_END, text) : text;
        List<int[]> spans = new ArrayList<>();
        Matcher m = WORD.matcher(text);
        while (m.find()) {
            spans.add(new int[]{m.start(), m.end()});
        }
        StringBuilder out = new StringBuilder(text.length());
        int pos = 0;
        for (int i = 0; i < spans.size(); i++) {
            int[] s = spans.get(i);
            String w = text.substring(s[0], s[1]);
            int[] nxt = i + 1 < spans.size() ? spans.get(i + 1) : null;
            boolean joined = nxt != null && !PHRASE_BREAK.matcher(text.substring(s[1], nxt[0])).find();
            boolean beforeWasl = joined && (text.charAt(nxt[0]) == ALEF || text.charAt(nxt[0]) == WASLA);
            String bare = MARKS_ONLY.matcher(w).replaceAll("");
            if (joined && !beforeWasl && bare.length() > 2 && !writerEnds(w) && !bare.endsWith("\u0629") && !endsWithKafTaVowel(w)
                    && !NumberGrammar.isSpokenNumber(w)) {
                char last = w.charAt(w.length() - 1);
                if (last == '\u064C' || last == '\u064D') {
                    w = w.substring(0, w.length() - 1);                       // tanween damm / kasr
                } else if (last == '\u064B' && !bare.endsWith("\u0627") && !bare.endsWith("\u0649")
                        && !bare.endsWith("\u0627\u0621") && !bare.endsWith("\u0623")) {
                    // tanween fath without alif; after alif and hamza (بناءً) and on a hamza over alif (خطأً)
                    // the spelling has no room for the alif, and the -an is read as on an alif (2.2)
                    w = w.substring(0, w.length() - 1);
                } else if ((last == '\u064F' || last == '\u0650')
                        && !(w.length() > 1 && w.charAt(w.length() - 2) == '\u0651')) {
                    w = w.substring(0, w.length() - 1);                       // final damma / kasra
                }
            }
            out.append(text, pos, s[0]).append(w);
            pos = s[1];
        }
        out.append(text, pos, text.length());
        return out.toString();
    }

    /**
     * Fasih 1.2, "Sukoon on every word": the words inside a phrase also end as at a pause («ذهب الطالبْ إلى المدرسهْ»),
     * except a word before a hamzat al-wasl, which keeps the vowel that joins it to the next word, and short words.
     *
     * @param last the last word too: the text is cut where speech goes on (before an emoji, a bracket or another voice)
     * @param keepTa a ta marbuta before another word keeps its vowel (سَيَّارَةُ جَدِيدَة), for a Phonon voice: it knows the
     *               word by it, and says it as people do, with the t or without
     */
    static String sukoonAll(String text, boolean last, boolean keepTa) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        List<int[]> spans = new ArrayList<>();
        Matcher m = WORD.matcher(text);
        while (m.find()) {
            spans.add(new int[]{m.start(), m.end()});
        }
        StringBuilder out = new StringBuilder(text.length());
        int pos = 0;
        for (int i = 0; i < spans.size(); i++) {
            int[] s = spans.get(i);
            String w = text.substring(s[0], s[1]);
            int[] nxt = i + 1 < spans.size() ? spans.get(i + 1) : null;
            boolean joined = nxt != null && !PHRASE_BREAK.matcher(text.substring(s[1], nxt[0])).find();
            boolean beforeWasl = joined && (text.charAt(nxt[0]) == ALEF || text.charAt(nxt[0]) == WASLA);
            String bare = MARKS_ONLY.matcher(w).replaceAll("");
            if ((joined || nxt == null && last) && !beforeWasl && bare.length() > 2 && !writerEnds(w) && !endsWithKafTaVowel(w) && !NumberGrammar.isSpokenNumber(w)) {
                w = keepTa && joined && TA_WITH_VOWEL.matcher(w).find() ? oneVowel(w) : waqfWord(w);
            }
            out.append(text, pos, s[0]).append(w);
            pos = s[1];
        }
        out.append(text, pos, text.length());
        return out.toString();
    }

    private static final Pattern TA_WITH_VOWEL = Pattern.compile("\u0629[\u064B-\u0650]$");

    /** The last vowel without its n: ٌ is ُ. */
    private static String oneVowel(String w) {
        char v = w.charAt(w.length() - 1);
        return v <= '\u064D' ? w.substring(0, w.length() - 1) + (char) (v + 3) : w;
    }

    private static boolean endsWithKafTaVowel(String w) {
        int n = w.length();
        if (n < 2) {
            return false;
        }
        char v = w.charAt(n - 1);
        char c = w.charAt(n - 2);
        return (v == '\u064F' || v == '\u0650') && (c == '\u0643' || c == '\u062A');
    }

    private static final Pattern LONE_ALIF_WORD = Pattern.compile("[\u0627\u0671" + MARKS + "\u0640]+");
    private static final Pattern LEADING_MARKS = Pattern.compile("^[" + MARKS + "]+");
    private static final Pattern HUM_KUM_TUM = Pattern.compile("(\u0647\u0645|\u0643\u0645|\u062A\u0645)$");
    private static final Pattern[] SHORT_BEFORE_WASL = {
            Pattern.compile("\u0651?\u064E\u0651?[\u0627\u0649]\u0652?$"),
            Pattern.compile("\u0651?\u0650\u0651?\u064A\u0652?$"),
            Pattern.compile("\u0651?\u064F\u0651?\u0648\u0627?\u0652?$")};
    private static final Pattern LONG_LETTERS = Pattern.compile("[\u0627\u0649\u064A\u0648\u0652]");

    private static String helpingVowel(String word) {
        if (!word.endsWith("\u0652")) {
            return word;
        }
        String bare = MARKS_ONLY.matcher(word).replaceAll("");
        char v;
        if (bare.equals("\u0645\u0646") || bare.equals("\u0648\u0645\u0646") || bare.equals("\u0641\u0645\u0646")) {
            v = '\u064E';
        } else if (HUM_KUM_TUM.matcher(bare).find()) {
            v = '\u064F';
        } else {
            v = '\u0650';
        }
        return word.substring(0, word.length() - 1) + v;
    }

    private static String shortBeforeWasl(String word) {
        for (Pattern p : SHORT_BEFORE_WASL) {
            Matcher m = p.matcher(word);
            if (m.find()) {
                return word.substring(0, m.start()) + LONG_LETTERS.matcher(m.group()).replaceAll("");
            }
        }
        return word;
    }

    /** ar_prep.mark_wasl: a word-initial bare alif after another word of the same phrase becomes ٱ. */
    /*
     * Fasih 3.0 (ar_prep._hamza_alif): a word-initial alif written without its hamza is not always hamzat al-wasl.
     * Most chat and web Arabic leaves the hamza out (انا، الى، احمد), and every such alif after another word became a
     * wasla («اريد ان اذهب الى البيت» was read «ارِيدُ ٱنِ ٱذْهَبِ ٱلَ ٱلْبَيْت»). These common words get their hamza
     * back; the article and the closed wasl list stay wasl; a vowel the diacritizer put on the alif means a hamza
     * (fatha or damma: أ, kasra: إ); with none, the alif stays wasl as before (imperatives such as اكتب, maṣdars such as
     * اجتماع).
     */
    private static final java.util.Map<String, String> QAT = new java.util.HashMap<>();
    private static final java.util.Set<String> WASL_WORDS = new java.util.HashSet<>(java.util.Arrays.asList(
            "ابن", "ابنة", "ابنا", "ابنان", "ابنين", "اسم", "اسمه", "اسمها", "اسمي", "اسمك", "امرأة", "امرؤ",
            "امرئ", "امرأ", "اثنان", "اثنين", "اثنتان", "اثنتين", "ايم", "ايمن", "است"));
    static {
        String[] kv = {"انا", "أنا", "الى", "إلى", "ان", "أن", "او", "أو", "اي", "أي", "اذا", "إذا", "اذ", "إذ", "الا", "إلا",
                "اما", "أما", "انت", "أنت", "انتم", "أنتم", "انتما", "أنتما", "انتن", "أنتن", "اين", "أين", "امس", "أمس",
                "اول", "أول", "اولى", "أولى", "اخ", "أخ", "اخي", "أخي", "اخت", "أخت", "اختي", "أختي", "اب", "أب", "ابي", "أبي",
                "ام", "أم", "امي", "أمي", "احمد", "أحمد", "ارض", "أرض", "اكثر", "أكثر", "اقل", "أقل", "احد", "أحد",
                "احدى", "إحدى", "اخرى", "أخرى", "اخر", "آخر", "اهل", "أهل", "امام", "أمام", "اثناء", "أثناء", "انه", "أنه",
                "انها", "أنها", "اننا", "أننا", "اني", "أني", "انني", "أنني", "ايضا", "أيضا", "اعرف", "أعرف", "اريد", "أريد",
                "احب", "أحب", "اكون", "أكون", "امر", "أمر", "اسرة", "أسرة", "اسبوع", "أسبوع", "اسماء", "أسماء", "اطفال", "أطفال",
                "اكبر", "أكبر", "اصغر", "أصغر", "افضل", "أفضل", "احسن", "أحسن", "اسئلة", "أسئلة", "اجل", "أجل", "امين", "أمين",
                "ايام", "أيام", "ايها", "أيها", "اية", "أية", "انسان", "إنسان", "اسلام", "إسلام", "اذن", "إذن", "ابراهيم", "إبراهيم",
                "اسماعيل", "إسماعيل", "اسحاق", "إسحاق", "ادريس", "إدريس", "الياس", "إلياس"};
        for (int i = 0; i + 1 < kv.length; i += 2) {
            QAT.put(kv[i], kv[i + 1]);
        }
    }
    private static final java.util.Set<String> QAT_DAMMA = new java.util.HashSet<>(java.util.Arrays.asList(
            "اريد", "احب", "اخت", "اختي", "اخرى", "اسرة", "اسبوع", "ام", "امي", "اولى"));
    private static final Pattern ALIF_VOWEL = Pattern.compile("^\u0627\u0651?([\u064E\u064F\u0650])");

    /** The word with its hamza back, or null when its alif is (or may be) hamzat al-wasl. */
    static String hamzaAlif(String w) {
        if (w == null || w.isEmpty() || w.charAt(0) != ALEF) {
            return null;
        }
        String bare = MARKS_ONLY.matcher(w).replaceAll("").replace("\u0640", "");
        String q = QAT.get(bare);
        if (q != null) {
            char h = q.charAt(0);
            String rest = w.substring(1);
            if (h == '\u0622') {                   // آ: the long vowel is in the letter, no mark on it
                rest = LEADING_MARKS.matcher(rest).replaceAll("");
                return rest.startsWith(String.valueOf(ALEF)) ? h + rest.substring(1) : h + rest;
            }
            // the diacritizer, taking the alif for a wasla, often left it bare: the hamza gets its vowel (أُرِيدُ, not أَرِيدُ)
            if (rest.isEmpty() || !LEADING_MARKS.matcher(rest).lookingAt()) {
                rest = (h == '\u0625' ? "\u0650" : QAT_DAMMA.contains(bare) ? "\u064F" : "\u064E") + rest;
            }
            return h + rest;
        }
        if (bare.startsWith("\u0627\u0644") || WASL_WORDS.contains(bare)) {
            return null;
        }
        Matcher m = ALIF_VOWEL.matcher(w);
        if (m.find()) {
            return (m.group(1).equals("\u0650") ? "\u0625" : "\u0623") + w.substring(1);
        }
        return null;
    }

    /**
     * Whether the next word can join {@code word}: after tanween or a bare consonant («جَارٍ التحميل», «زِرّ
     * الصوت») joining left a run of consonants with no vowel, so the next word begins on its own, as in Fasih 1.0.
     */
    private static boolean joinsWasl(String word) {
        int n = word.length();
        if (n < 2 || AddonNumbers.isSpelledDigit(word)) {
            return false;
        }
        char c = word.charAt(n - 1);
        if (c == '\u0651') {
            c = word.charAt(n - 2);
        }
        if (c >= '\u064E' && c <= '\u0650' || c == '\u0652') {
            return true;
        }
        return (c == '\u0627' || c == '\u0649' || c == '\u0648' || c == '\u064A') && word.indexOf('\u064B') < 0;
    }

    /** و، ف، ب، ك، ل with its vowel, then an alif. */
    private static final Pattern PREFIXED_ALIF = Pattern.compile("^((?:[\u0648\u0641]\u064E)?(?:[\u0628\u0644]\u0650|\u0643\u064E)?)\u0627(?=([\u0628-\u064A])([\u064E-\u0650]?\u0651|\u0652))");
    private static final Pattern OBJECT_SUFFIX = Pattern.compile("^\u0627...(?:\u0647\u0627|\u0647|\u0647\u0645|\u0646\u064A|\u0646\u0627|\u0648\u0627)$");      // واحفظها، واجعله
    private static final Pattern WASL_FORMS = Pattern.compile("^\u0627(?:\u0633\u062A..+|\u0646[^\u0627\u0648\u064A]..+|[^\u0627\u0648\u064A\u062A][\u062A\u0637].+|\u062B\u0646.+|\u0633\u0645.?.?|\u0628\u0646.?.?|\u0645\u0631[\u0623\u0624\u0626].?)$");

    /**
     * A hamzat al-wasl after a letter joined to the word («واختيار»، «باستخدام»، «واستمع») is not a long aa:
     * the engine read «وَاخْتِيَار» as "waakhtiyar". Written ٱ, it is silent. Words whose alif is long (واتساب) stay.
     */
    static String prefixWasl(String w) {
        String own = ownPrefixWasl(w);
        if (!own.equals(w)) {
            return own;
        }
        // Fasih 3.1: known by what follows the alif: a letter with a sukun, or the doubled ت د ط ض ز of اِفْتَعَلَ; a
        // foreign name can have a long vowel there (واتساب، فاكس), an Arabic word cannot
        if (w.indexOf(ALEF) < 1) {
            return w;
        }
        String bare = MARKS_ONLY.matcher(w).replaceAll("");
        if (FOREIGN.contains(bare) || FOREIGN.contains(FOREIGN_ENDING.matcher(bare).replaceAll(""))) {
            return w;
        }
        w = PREFIX_ARTICLE.matcher(w).replaceAll("$1" + WASLA);                 // أَفَبِالْبَاطِلِ، لَبِالْمِرْصَادِ
        return PREFIX_WASL.matcher(w).replaceAll("$1" + WASLA);
    }

    private static final Pattern FOREIGN_ENDING = Pattern.compile("(?:ات|يون|يين|ية|ي|ا)$");
    private static final Set<String> FOREIGN = new HashSet<>(java.util.Arrays.asList(("فاغنر واطسون فازلين فاسكو فاستيان فارنهايت فاندربيلت واشنطون واندا فاكس واتس واتساب واتسآب وارسو وارنر وانغ والت والتر فانكوفر فالنتاين فارما فاست واتر فانتازيا فانتوم فاندام فانز فانتا "
            + "واشنطن وارن والمارت فالكون فالكونز فاستر فانسي والدورف وارويك فارجاس فابيوس فاندوم").split(" ")));
    private static final Pattern PREFIX_ARTICLE = Pattern.compile("^((?:\u0623\u064E(?:\u0641\u064E)?|\u0644\u064E)\u0628\u0650)\u0627(?=\u0644)");
    private static final Pattern PREFIX_WASL = Pattern.compile("^((?:(?:\u0648\u064e)?\u062a\u064e(?=\u0627\u0644\u0644)|(?:[\u0623\u0644]\u064e)?(?:[\u0648\u0641]\u064e(?:\u0628\u0650)?|\u0628\u0650)))\u0627"
            + "(?=[\u0621-\u0643\u0645-\u0647]\u0652[\u0621-\u064a]|\u062a(?:\u0651[\u064e-\u0650]|[\u064e-\u0650]\u0651)[\u0621-\u064a]|[\u062f\u0637\u0636\u0632](?:\u0651[\u064e-\u0650]|[\u064e-\u0650]\u0651)[\u0621-\u064a][\u064b-\u0652]*[\u0621-\u064a]|(?<=\u062a\u064e\u0627)\u0644\u0644|\u0644\u0652\u062a[\u064e\u0650][\u0641-\u0642\u0632\u0645\u0647\u062d\u0628\u0635\u062c]\u064e?[\u0649\u0637\u062a\u0645\u0633\u0642\u0635\u0627])");
    /**
     * Fasih 3.1: where speech starts on hamzat al-wasl, a verb whose third letter has a damma starts with u (اُنْظُرْ،
     * اُكْتُبْ، اُسْتُخْدِمَ), not i; the damma of اِمْشُوا belongs to its ending, and the nouns (اِسْمُهُ، اِبْنُ) keep their i.
     */
    private static final Pattern START_U = Pattern.compile("^\u0627(?=[\u0621-\u064a](?:(?:\u0652[\u0621-\u064a]\u0651?|\u0651)\u064f|\u064f\u0651))");
    private static final Set<String> U_DEFECTIVE = new HashSet<>(java.util.Arrays.asList(
            "ادعوا اغزوا اتلوا ارجوا ابلوا اعفوا امحوا اشكوا ادنوا اخلوا اغدوا اسموا".split(" ")));
    private static final Pattern START_WEAK = Pattern.compile("(\u0627[\u0621-\u064A]{2}\u0648)(?:\u0627|\u0647|\u0647\u0627|\u0647\u0645|\u0647\u0645\u0627|\u0647\u0646|\u0646\u064A|\u0646\u0627)");
    private static final Pattern START_NOUN = Pattern.compile("^\u0627(?:\u0628\u0646|\u0633\u0645|\u0645\u0631\u0624)(?:\u0647|\u0643|\u0646\u0627|$)");

    /**
     * اِلْتِقَاط، اِلْتَزَمَ، اِلْتَقَى: their lam is the root's, not the article's (which would have made the ta a double
     * one), so where speech starts on it the alif is i; left bare, the voices said "al".
     */
    private static final Pattern START_ILT = Pattern.compile("^\u0627(?=\u0644\u0652\u062A(?:"
            + "\u064E[\u0641\u0642\u0632\u0645\u0647\u062D\u0628\u0635\u062C\u0648]\u064E?[\u0649\u0637\u062A\u0645\u0633\u0642\u0635\u0628\u0623]"
            + "|\u0650[\u0641\u0642\u0632\u0645\u0647\u062D\u0628\u0635\u062C]\u064E?\u0627))");

    private static String startDamma(String w) {
        if (START_ILT.matcher(w).find()) {
            return "\u0627\u0650" + w.substring(1);
        }
        Matcher u = START_U.matcher(w);
        if (!u.find()) {
            return w;
        }
        String bare = MARKS_ONLY.matcher(w).replaceAll("");
        Matcher weak = START_WEAK.matcher(bare);
        if (bare.startsWith("\u0627\u0644") || weak.matches() && !U_DEFECTIVE.contains(weak.group(1) + "\u0627") && w.indexOf('\u0651') < 0
                || START_NOUN.matcher(bare).find()) {
            return w;
        }
        return "\u0627\u064F" + w.substring(1);
    }

    private static String ownPrefixWasl(String w) {
        Matcher m = PREFIXED_ALIF.matcher(w);
        if (!m.find() || m.group(1).isEmpty()) {
            return w;
        }
        String core = MARKS_ONLY.matcher(w.substring(m.end(1))).replaceAll("");
        char second = core.charAt(1);
        boolean doubled = !m.group(3).equals("\u0652");
        boolean yes;
        if (second == '\u0644') {
            return w;                                   // the article, which the engine knows
        } else if (doubled) {
            yes = "\u062A\u0637\u062F".indexOf(second) >= 0 && m.group(1).charAt(0) != '\u0643' && core.length() > 3;
        } else if (m.group(1).endsWith("\u0643\u064E")) {
            yes = core.startsWith("\u0627\u0633\u062A");
        } else {
            yes = WASL_FORMS.matcher(core).matches()
                    || (core.length() == 4 || core.length() > 4 && OBJECT_SUFFIX.matcher(core).matches()) && "\u0648\u0641".indexOf(m.group(1).charAt(0)) >= 0 && m.group(1).length() == 2
                    && "\u0627\u0648\u064A\u0649".indexOf(core.charAt(2)) < 0 && "\u0627\u0648\u064A\u0649".indexOf(core.charAt(3)) < 0;
        }
        return yes ? m.group(1) + WASLA + w.substring(m.end()) : w;
    }

    static String markWasl(String text) {
        return markWasl(text, true);
    }

    /** Before hamzat al-wasl the noon of a tanween takes a kasra: رَجُلُنِ ٱسْتَقَالَ. */
    private static final Pattern TANWEEN_END = Pattern.compile("(\u0629?)(\u0651?)([\u064B-\u064D])(\u0651?)[\u0627\u0649]?$|([\u0627\u0649])\u064B$");
    /** The ta of a tanween already written out (خَبِيثَةِنِ ٱجتثت). */
    private static final Pattern OPEN_TA = Pattern.compile("\u0629(?=[\u064E-\u0650]\u0646\u0650 )");
    /** Names of signs, counted points and the «جارٍ» of a label: what follows them starts on its own. */
    private static final Set<String> NO_NOON = new HashSet<>(java.util.Arrays.asList(("جار زائد ناقص ضرب قسمة على فاصلة نقطة شرطة مائلة سفلية نجمة "
            + "أولا ثانيا ثالثا رابعا خامسا سادسا سابعا ثامنا تاسعا عاشرا أخيرا صفر واحد ثلاثة أربعة خمسة ستة سبعة ثمانية تسعة عشرة").split(" ")));

    /** {@code word} with its tanween as it is said before a wasla, or null. */
    private static String noonBeforeWasl(String word) {
        Matcher m = TANWEEN_END.matcher(word);
        if (!m.find() || NO_NOON.contains(bareWord(word))) {
            return null;
        }
        String head = word.substring(0, m.start());
        if (m.group(5) != null) {
            return (head.endsWith("\u064E") ? head : head + "\u064E") + "\u0646\u0650";
        }
        String vowel = String.valueOf((char) (m.group(3).charAt(0) + 3));               // ً ٌ ٍ to َ ُ ِ
        return head + (m.group(1).isEmpty() ? "" : "\u062A") + (m.group(2).isEmpty() && m.group(4).isEmpty() ? "" : "\u0651") + vowel + "\u0646\u0650";
    }

    static String markWasl(String text, boolean noon) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        // "Connecting hamza" can be turned off on the pronunciation rules screen.
        boolean wasl = PronunciationRules.on(PronunciationRules.WASL);
        text = normalizePrep(text);
        text = OPEN_TA.matcher(text).replaceAll("\u062A");
        List<String> out = new ArrayList<>();
        boolean prevWord = false;
        int last = -1;
        int pos = 0;
        Matcher m = WORD.matcher(text);
        while (m.find()) {
            String gap = text.substring(pos, m.start());
            if (PHRASE_BREAK.matcher(gap).find()) {
                prevWord = false;
            }
            String w = m.group();
            if (LONE_ALIF_WORD.matcher(w).matches()) {
                out.add(gap);                       // a lone alif is a typo, not a word
                pos = m.end();
                continue;
            }
            // A word already written with the wasla (ٱللَّه) joins too: the sukun before it takes its
            // helping vowel (مِنَ ٱللَّه) and a long vowel before it is shortened (عَلَى ٱللَّه)
            String hamza = w.charAt(0) == ALEF ? hamzaAlif(w) : null;
            if (hamza != null) {
                w = hamza;                          // Fasih 3.0: a hamza, not a wasla: the word stands on its own
            } else if (wasl && prevWord && (w.charAt(0) == ALEF || w.charAt(0) == WASLA) && last >= 0 && joinsWasl(out.get(last))) {
                if (w.charAt(0) == ALEF) {
                    w = WASLA + LEADING_MARKS.matcher(w.substring(1)).replaceAll("");
                }
                if (last >= 0) {
                    out.set(last, shortBeforeWasl(helpingVowel(out.get(last))));
                }
            } else if (noon && wasl && prevWord && (w.charAt(0) == ALEF || w.charAt(0) == WASLA) && last >= 0 && gap.trim().isEmpty()
                    && w.length() > 2 && "أإآا".indexOf(w.charAt(1)) < 0 && noonBeforeWasl(out.get(last)) != null) {
                out.set(last, noonBeforeWasl(out.get(last)));
                w = WASLA + LEADING_MARKS.matcher(w.substring(1)).replaceAll("");
            } else if (w.charAt(0) == ALEF) {
                w = startDamma(w);
            } else if (w.charAt(0) == WASLA) {
                String plain = ALEF + w.substring(1);
                String damma = startDamma(plain);
                if (!damma.equals(plain)) {
                    w = damma;
                }
            }
            out.add(gap);
            out.add(prefixWasl(w));
            last = out.size() - 1;
            prevWord = true;
            pos = m.end();
        }
        out.add(text.substring(pos));
        StringBuilder sb = new StringBuilder(text.length() + 8);
        for (String s : out) {
            sb.append(s);
        }
        return sb.toString();
    }

    // tanween (arabic_pipeline)

    private static final Pattern TAN_AFTER_ALIF = Pattern.compile("\u0627\u064B");
    private static final Pattern FATHA_TAN = Pattern.compile("\u064E+(?=[\u0627\u0649]?\u064B)|(?<=\u064B)\u064E+");
    private static final Pattern DUP = Pattern.compile("([\u064B-\u0652])\\1+");
    private static final Pattern ALIF_FATHA = Pattern.compile("([\u0628-\u064A])\u0627\u064E");
    private static final Pattern ALIF_MARKS = Pattern.compile("\u0627[\u064C-\u0652]+");
    private static final Pattern MADDA_MARKS = Pattern.compile("\u0622[\u064B-\u0652]+");
    private static final Pattern HAMZA_KASRA = Pattern.compile("\u0625[\u064E\u064F]");
    private static final Pattern ALAYKUM = Pattern.compile("(?<=\u064A\u0652)\u0643\u064E(?=\u0645)");
    private static final Pattern ALAYHIM = Pattern.compile("(?<=\u064A\u0652)\u0647[\u064E\u064F](?=\u0645)");

    static String tanweenPre(String text) {
        return text == null ? null : TAN_AFTER_ALIF.matcher(text).replaceAll("\u064B\u0627");
    }

    private static final String QUESTION = "((?<![\u0621-\u0652\u0670\u0671])[وف]?\u064E?أ\u064E(?:[وفك]\u064E|[بل]\u0650)*)";
    private static final String CLITICS = "(?<![\u0621-\u064A\u0671])((?:[وفك]\u064E|[بل]\u0650";
    /** The pattern, and what is written after its first group. */
    private static final Object[][] HIDDEN_A = {
            {Pattern.compile(QUESTION + "ه\u064E(?=ذ|ؤ\u064Fل\u064E|ك\u064Eذ\u064E)"), "$1ه\u064Eا"},
            {Pattern.compile(QUESTION + "ذ\u064E(?=ل\u0650ك)"), "$1ذ\u064Eا"},
            {Pattern.compile(CLITICS + ")*)ه\u064E(?=ه\u064Fن\u064Eا)"), "$1ه\u064Eا"},
            {Pattern.compile(CLITICS + "|أ\u064E)*)ه\u064E(?=أ\u064Eن\u064E?ذ\u064Eا)"), "$1ه\u064Eا"},
            {Pattern.compile(CLITICS + ")*ر\u064Eح\u0652م\u064E)(?=ن[\u064B-\u0650\u0652]*(?![\u0621-\u0652]))"), "$1ا"}};

    /**
     * Fasih 3.2 (arabic_pipeline._hidden_a): the long a that is said and not written. The language's own rules know it in
     * هذا، ذلك، هكذا and after و ف ب ل ك, but not after the hamza of a question (أهذا كتابك؟), nor in ههنا and in رحمن
     * without its article: there it is written out for the voice.
     */
    static String hiddenA(String text) {
        for (Object[] rule : HIDDEN_A) {
            text = ((Pattern) rule[0]).matcher(text).replaceAll((String) rule[1]);
        }
        return text;
    }

    static String alifFatha(String text) {
        return text == null ? null : ALIF_FATHA.matcher(text).replaceAll("$1\u064E\u0627");
    }

    static String alifMarks(String text) {
        if (text == null) {
            return null;
        }
        return MADDA_MARKS.matcher(ALIF_MARKS.matcher(text).replaceAll("\u0627")).replaceAll("\u0622");
    }

    static String tanweenPost(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        text = alifMarks(alifFatha(text));
        text = HAMZA_KASRA.matcher(text).replaceAll("\u0625\u0650");
        text = ALAYKUM.matcher(text).replaceAll("\u0643\u064F");
        text = ALAYHIM.matcher(text).replaceAll("\u0647\u0650");
        text = TAN_AFTER_ALIF.matcher(text).replaceAll("\u064B\u0627");
        text = FATHA_TAN.matcher(text).replaceAll("");
        return DUP.matcher(text).replaceAll("$1");
    }

    /** A fully vowelled text (the Qur'an, poetry, school books) keeps the case endings its author wrote. */
    static boolean isVowelled(String text) {
        if (text == null) {
            return false;
        }
        int letters = 0;
        int marks = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '\u0621' && c <= '\u064A') {
                letters++;
            } else if (c >= '\u064B' && c <= '\u0652') {
                marks++;
            }
        }
        return letters > 3 && marks >= 0.6 * letters;
    }

    /** Also after a joined و، ف، ب or ل (وعبدالرحمن). */
    private static final Pattern ABD = Pattern.compile("(?:(?<![ء-ي])|(?<=(?<![ء-ي])[وفبل]))(عبد)(?=ال[ء-ي]{2})");

    /** Names written joined are read as two words: عبدالله → عبد الله. */
    static String splitAbd(String text) {
        return text == null || text.indexOf('ع') < 0 ? text : ABD.matcher(text).replaceAll("$1 ");
    }

    // the engine's last clean-up

    private static final Pattern WASL_AFTER_PAUSE = Pattern.compile("(^|[.!?\u061F:\u061B\u060C,;\n\"'\u00AB\u00BB()\\[\\]{}\u2013\u2014\u2026-])(\\s*)\u0671",
            UnicodeRegex.FLAG);
    private static final Pattern BAD_WASL = Pattern.compile("(?<=[\u0621-\u064A\u0671-\u06D3])\u0671");
    private static final Pattern BAD_ZH = Pattern.compile("(?<=[\u0627\u0671])[\u0698\u06A8]|[\u0698\u06A8](?=\u0651)");

    private static final String OTHER_LETTERS = "\u0370-\u03FF\u0400-\u052F\u0530-\u058F\u0590-\u05FF\u0900-\u0DFF"
            + "\u0E00-\u0EFF\u10A0-\u10FF\u1100-\u11FF\u3040-\u30FF\u3400-\u4DBF\u4E00-\u9FFF\uAC00-\uD7AF";
    private static final Pattern OTHER_SCRIPT = Pattern.compile("[" + OTHER_LETTERS + "]+(?:[ \t\n\u0300-\u036F]*["
            + OTHER_LETTERS + "]+)*");
    /** نَصٌّ بِلُغَةٍ أُخْرَى */
    private static final String OTHER_SAID = " \u0646\u064e\u0635\u0651\u064c \u0628\u0650\u0644\u064f\u063a\u064e\u0629\u064d"
            + " \u0623\u064f\u062e\u0652\u0631\u064e\u0649 ";

    /**
     * arabic_pipeline.other_script: letters of scripts no voice reads (Cyrillic, Greek, Hebrew, Chinese,
     * Japanese, Korean, Hindi, Thai...) were dropped by the engine, or silenced the whole sentence. Each run of them is
     * said as «نَصٌّ بِلُغَةٍ أُخْرَى», or, with the rule "Announce text in other languages" off, left out as if it
     * were not there.
     */
    static String otherScript(String s) {
        if (s == null || s.isEmpty()) {
            return s;
        }
        Matcher m = OTHER_SCRIPT.matcher(s);
        if (!m.find()) {
            return s;
        }
        return m.replaceAll(PronunciationRules.on(PronunciationRules.OTHER_SCRIPT) ? OTHER_SAID : " ");
    }

    /** Whether {@code c} is of the letters that are announced as «text in another language» where no voice reads them. */
    static boolean isAnnounced(char c) {
        return c >= '\u0370' && PronunciationRules.on(PronunciationRules.OTHER_SCRIPT) && OTHER_SCRIPT.matcher(String.valueOf(c)).matches();
    }

    /** The same in a text that the foreign voice reads, with its own words for it; a Greek letter alone is a sign (Ω). */
    static String announceOther(String s, String said) {
        return announceOther(s, said, null);
    }

    /** With {@code own}, the script code of the one voice that reads the whole text ("" for Latin letters), instead of the secondary voice. */
    static String announceOther(String s, String said, String own) {
        if (s == null) {
            return null;
        }
        Matcher m = OTHER_SCRIPT.matcher(s);
        StringBuffer out = null;
        while (m.find()) {
            char first = m.group().charAt(0);
            boolean read = own == null ? BilingualSegmenter.isOfSecondaryVoice(first)
                    : !Character.isLetter(first) || ScriptVoices.isCode(own) && BilingualSegmenter.isOfScript(own, first);
            if (read || first < '\u0400' && m.group().length() == 1) {
                continue;
            }
            if (out == null) {
                out = new StringBuffer(s.length() + 32);
            }
            m.appendReplacement(out, Matcher.quoteReplacement(
                    said != null && PronunciationRules.on(PronunciationRules.OTHER_SCRIPT) ? " " + said + " " : " "));
        }
        return out == null ? s : m.appendTail(out).toString();
    }

    private static final Pattern WORD_WITH_WASLA = Pattern.compile(
            "[\u0621-\u064A\u0671-\u06D3][\u0621-\u064A\u0671-\u06D3\u064B-\u0652\u0670]*\u0671[\u0621-\u064A\u0671-\u06D3\u064B-\u0652\u0670]*");
    private static final Pattern ONE_PROCLITIC = Pattern.compile("[\u0628\u0641\u0643\u0648][\u064B-\u0652\u0670]*");

    /**
     * Safety net for language data older than Fasih 2.21 (whose g2p.fst reads these words itself). A hamzat al-wasl (ٱ)
     * inside a word is said by the old engine only after one of ب ف ك و, with or without its vowel (وَٱللَّه،
     * بِٱلْكِتَاب). After two letters or more (وَوَٱللَّه، وَبِٱللَّه، فَوَٱللَّه، أَفَبِٱللَّه) it dropped the whole
     * word, or the whole sentence when the word is alone: such a ٱ becomes a plain alif, which both the old and the
     * new data read as the same connecting alif (found by trying every letter and vowel before ٱ against the engine).
     */
    static String innerWasla(String s) {
        if (s == null || s.indexOf('\u0671') < 0) {
            return s;
        }
        Matcher m = WORD_WITH_WASLA.matcher(s);
        if (!m.find()) {
            return s;
        }
        StringBuffer out = new StringBuffer(s.length());
        do {
            String w = m.group();
            StringBuilder b = new StringBuilder(w);
            for (int i = 1; i < b.length(); i++) {
                if (b.charAt(i) == '\u0671' && !ONE_PROCLITIC.matcher(b.subSequence(0, i)).matches()) {
                    b.setCharAt(i, '\u0627');
                }
            }
            m.appendReplacement(out, Matcher.quoteReplacement(b.toString()));
        } while (m.find());
        m.appendTail(out);
        return out.toString();
    }

    /** arabic_pipeline._engine_safe: inputs the engine cannot pronounce (it would drop the whole sentence). */
    static String engineSafe(String s) {
        if (s == null || s.isEmpty()) {
            return s;
        }
        s = otherScript(s);
        s = WASL_AFTER_PAUSE.matcher(s).replaceAll("$1$2\u0627");
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u063B' || c == '\u063C') {
                sb.append('\u0643');
            } else if (c == '\u063D' || c == '\u063E' || c == '\u063F') {
                sb.append('\u064A');
            } else if (c != '\u0640') {
                sb.append(c);
            }
        }
        s = BAD_WASL.matcher(sb.toString()).replaceAll("\u0627");
        s = innerWasla(s);
        Matcher m = BAD_ZH.matcher(s);
        if (!m.find()) {
            return s;
        }
        StringBuffer out = new StringBuffer();
        do {
            m.appendReplacement(out, m.group().equals("\u0698") ? "\u062C" : "\u06AF");
        } while (m.find());
        m.appendTail(out);
        return out.toString();
    }

    /**
     * arabic_pipeline._engine_punct: the engine knows only the Latin "?" and ";" as sentence ends (with "؟" a
     * question got a comma's pause and no rise), and reads "…" as three dots.
     */
    static String enginePunct(String s) {
        if (s == null || s.isEmpty()) {
            return s;
        }
        s = engineSafe(s);
        if (s.indexOf('؟') >= 0) {
            s = s.replace('؟', '?');
        }
        if (s.indexOf('؛') >= 0) {
            s = s.replace('؛', ';');
        }
        return s.indexOf('…') >= 0 ? s.replace("…", "...") : s;
    }

    private static final String LONE_PUNCT = "[.!?:;…؟؛۔,،\"'«»“”‘’()\\[\\]{}\\-–—*/\\\\|~]";
    /** One sign at a time: with a repeat inside the repeat, twenty quotes in a row kept Android busy for minutes. */
    private static final Pattern LEAD_PUNCT = Pattern.compile("^(?:\\s*" + LONE_PUNCT + ")+(?=\\s|$)", UnicodeRegex.FLAG);
    private static final Pattern ALONE_PUNCT = Pattern.compile("(?<=\\S)\\s+(" + LONE_PUNCT + "+)(?=\\s|$)", UnicodeRegex.FLAG);
    private static final Pattern SEGMENT_START_WASL = Pattern.compile("^(\\s*)ٱ", UnicodeRegex.FLAG);

    /**
     * The driver's _engine_tidy and its rule for the start of a segment: the engine drops a whole sentence (and often
     * what follows) when it starts with a punctuation run standing on its own, so such a run is removed at the start
     * and attached to the word before it elsewhere; a wasl alif that starts the segment is spoken, so it is a plain alif.
     */
    static String engineTidy(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        text = LEAD_PUNCT.matcher(text).replaceAll("");
        while (true) {
            String next = ALONE_PUNCT.matcher(text).replaceAll("$1");
            if (next.equals(text)) {
                break;
            }
            text = next;
        }
        return SEGMENT_START_WASL.matcher(text).replaceFirst("$1ا");
    }

    /** Khaled holds the l of a lone أَلِف so long that it is heard as «اللف»; only «أَلِفٌ» comes out right. */
    static final String KHALED_ALIF = "أَلِفٌ";

    // Qur'an (Uthmani script)

    private static final Pattern TWO_LETTERS = Pattern.compile("[\u0621-\u063A\u0641-\u064A\u0671][^\u0621-\u063A\u0641-\u064A\u0671]*[\u0621-\u063A\u0641-\u064A\u0671]");
    private static final Pattern MARK_ALONE = Pattern.compile("(?<![\u0621-\u065F\u0670\u0671\u06D6-\u06ED])[\u0640\u25CC][\u064B-\u065F\u0670\u06D6-\u06ED]+(?![\u0621-\u064A\u0671])"
            + "|^\\s*[\u064B-\u065F\u0670\u06DF-\u06E8\u06EA-\u06ED]+\\s*[,\u060C]");

    /** A verse number is read apart (the pause signs: {@link QuranPrep}: never a pause at صلى لا ∴). */
    private static final Pattern PROOF_VERSE_END = Pattern.compile("\u06DD\\s*([0-9\u0660-\u0669\u06F0-\u06F9]+)");

    static final Pattern MUSHAF_MARKS = Pattern.compile("[\u0653\u0654\u0670\u06D6-\u06ED\u08F0-\u08F2\u0656\u0657\u065E]");

    /** arabic_pipeline._uthmani: the Mushaf's own marks turned into ordinary spelling ({@link QuranPrep}, Fasih 3.1). */
    static String uthmani(String text) {
        if (text == null || text.isEmpty() || !TWO_LETTERS.matcher(text).find() || MARK_ALONE.matcher(text).find()) {
            return text;            // a mark being typed or looked at (ـٰ، «ٓ, تم حذف») keeps its own name
        }
        Matcher named = PausePunctuationHelper.quranNamed(text);
        if (named == null || !named.find()) {
            return uthmaniPart(text);
        }
        // the signs that are named stay in the text, each on its own; what is between them is written plainly
        StringBuilder out = new StringBuilder(text.length() + 16);
        int from = 0;
        do {
            char sign = named.group(1).charAt(0);
            out.append(uthmaniPart(text.substring(from, named.start(1)))).append(PausePunctuationHelper.quranName(sign));
            from = named.end(1);
        } while (named.find());
        return PausePunctuationHelper.oneComma(out.append(uthmaniPart(text.substring(from))).toString());
    }

    private static String uthmaniPart(String text) {
        if (!TWO_LETTERS.matcher(text).find()) {
            return text;
        }
        boolean proofing = PronunciationRules.on(PronunciationRules.PROOFREADING);
        if (proofing) {
            text = PROOF_VERSE_END.matcher(text).replaceAll("\u060C $1\u060C");
        }
        try {
            return QuranPrep.toPlain(text, !proofing && PronunciationRules.on(PronunciationRules.PAUSE_SUKOON), !proofing,
                    proofing || PronunciationRules.on(PronunciationRules.QURAN_PAUSE));
        } catch (RuntimeException | StackOverflowError e) {
            return text;
        }
    }

    /**
     * The default dictionary's rules, on ordinary spelling (they know no other), as the add-on applies them from Fasih
     * 3.1. A word its writer vowelled in full stays as written (ثُمَّ and ثَمَّ are not made ثُمّ).
     */
    static String defaultRules(String text) {
        text = SafeStep.apply("signs", text, SignForms::plain);
        text = SafeStep.apply("months", text, MonthNames::apply);
        text = SafeStep.apply("Arabic signs", text, ArabicSigns::plain);
        text = SafeStep.apply("numbers in context", text, NumberContext::prepare);
        if (text != null && text.trim().length() > 1) {
            text = SafeStep.apply("lists", text, t -> AddonNumbers.listLines(uthmani(t)));
        }
        return SafeStep.apply("dictionary", text, t -> keepWritten(t, DictionaryManager.applyDefaultRulesProtected(t)));
    }

    /** {@link QuranPrep#keepWritten}: the words the writer vowelled in full stay as written; never fails. */
    static String keepWritten(String before, String after) {
        return keepWritten(before, after, false);
    }

    static String keepWritten(String before, String after, boolean endings) {
        if (before == null || after == null || before.equals(after)) {
            return after;
        }
        try {
            String kept = QuranPrep.keepWritten(before, after, endings);
            return kept == null || kept.trim().isEmpty() ? after : kept;
        } catch (RuntimeException e) {
            return after;
        }
    }

    private static final String AR_LETTER = "[\u0621-\u063A\u0641-\u064A\u066E-\u066F\u0671-\u06D3]";
    private static final String NOT_WORD_EDGE = "[\u0621-\u063A\u0640\u0641-\u064A\u066E-\u06D3\u064B-\u0652\u0670A-Za-z0-9]";
    private static final Pattern LONE_ABBR = Pattern.compile("(?<!" + NOT_WORD_EDGE + ")" + AR_LETTER + "(?:\\." + AR_LETTER + ")+\\.?(?!" + NOT_WORD_EDGE + ")");
    /** A letter that ends a sentence («الخيار ب.»); not one after a number (a unit). */
    private static final Pattern LONE_LAST = Pattern.compile("(?<!" + NOT_WORD_EDGE + ")(?<![0-9]\\s)(" + AR_LETTER + ")(?=[.!?\u061F]+\\s*$)");

    /**
     * Fasih 3.1 (arabic_pipeline._name_lone_letters): the letters of an abbreviation (ش.ق.ز) and a letter that ends a
     * sentence reached the engine bare and were heard as their sounds, not their names. The other lone letters are
     * named earlier ({@link KeyboardDiacriticHelper#nameLoneLetters}).
     */
    static String nameLoneLetters(String text) {
        if (text == null || text.indexOf('.') < 0 && text.indexOf('!') < 0 && text.indexOf('?') < 0 && text.indexOf('\u061F') < 0) {
            return text;
        }
        Matcher m = LONE_ABBR.matcher(text);
        StringBuffer sb = null;
        while (m.find()) {
            StringBuilder names = new StringBuilder();
            for (int i = 0; i < m.group().length(); i++) {
                char c = m.group().charAt(i);
                if (c != '.') {
                    names.append(names.length() > 0 ? " " : "").append(labelName(c));
                }
            }
            sb = sb == null ? new StringBuffer() : sb;
            m.appendReplacement(sb, Matcher.quoteReplacement(names.toString()));
        }
        if (sb != null) {
            text = m.appendTail(sb).toString();
        }
        m = LONE_LAST.matcher(text);
        return m.find() && text.trim().length() > 2 ? text.substring(0, m.start()) + labelName(m.group(1).charAt(0)) + text.substring(m.end()) : text;
    }

    private static final Pattern LOOSE_PREFIX = Pattern.compile("(?<!" + NOT_WORD_EDGE + ")([\u0628\u0643\u0644\u0641\u0648])(?=\\s+[\uE000-\uF8FF]|\\s*$)");

    /** «ب Windows»: a prefix written apart from a Latin word keeps its vowel; bare, it was not heard. */
    static String loosePrefix(String text, boolean atEnd) {
        Matcher m = LOOSE_PREFIX.matcher(text);
        StringBuffer sb = null;
        while (m.find()) {
            char c = m.group(1).charAt(0);
            boolean last = m.end() == text.length() || text.substring(m.end()).trim().isEmpty();
            sb = sb == null ? new StringBuffer() : sb;
            m.appendReplacement(sb, last && atEnd ? m.group() : c + (c == '\u0628' || c == '\u0644' ? "\u0650" : "\u064E"));
        }
        return sb == null ? text : m.appendTail(sb).toString();
    }

    private static String labelName(char letter) {
        if (letter == '\u0623') {
            return "أَلِفْ";
        }
        String name = ArabicTextNormalizer.getSingleCharName(String.valueOf(letter));
        return name == null || name.trim().isEmpty() ? String.valueOf(letter) : KeyboardDiacriticHelper.letterName(name);
    }

    private static volatile AssetManager assets;

    /** Called once with the application context; the tables load on first use (or in {@link #preload}). */
    static void init(Context context) {
        if (context != null && assets == null) {
            try {
                assets = context.getApplicationContext() != null ? context.getApplicationContext().getAssets() : context.getAssets();
            } catch (Throwable ignored) {
            }
        }
    }

    static AssetManager assetsOrNull() {
        return assets;
    }

    /** Loads the tables ahead of the first sentence. */
    static void preload(Context context) {
        init(context);
        fixedTable();
        pauseModel();
        // Each prepares its expressions when it is first used, which made the first sentence wait. None of them needs,
        // while it is prepared, another that needs it in turn, so a sentence that comes meanwhile cannot lock with this.
        Class<?>[] rules = {CountedNouns.class, NumberContext.class, AddonNumbers.class, ArabicTextNormalizer.class, ArabicTextNormalizer.ArNorm.class,
                ArabicCurrencyHelper.class, ArabicCountHelper.class, NumberGrammar.class, NumberRoutingHelper.class,
                RepeatedCount.class, PhoneNumberHelper.class, OrdinaryNumbers.class, FinalYa.class, LatinTextNormalizer.class,
                BilingualHelper.class, BilingualSegmenter.class, FasihPrepHelper.class, ArabicSymbolHelper.class,
                SymbolReadingHelper.class, EmojiPipelineHelper.class, KeyboardDiacriticHelper.class,
                PausePunctuationHelper.class, QuranPrep.class, ArabicSpelling.class, ArabicSigns.class};
        ArabicSpelling.preload();
        for (Class<?> rule : rules) {
            try {
                Class.forName(rule.getName(), true, rule.getClassLoader());
            } catch (Throwable t) {
                Log.w(TAG, "Not prepared ahead: " + rule.getSimpleName(), t);
            }
        }
    }

    // words with fixed vowels (2.1)

    private static volatile Map<String, String[]> fixed;
    private static final Pattern FIXED_WORD = Pattern.compile("[\u0621-\u064A\u0671][\u0621-\u0652\u0670\u0671]*");
    private static final Pattern MARK_RE = Pattern.compile("[\u064B-\u0652]");
    private static final Pattern TRAILING_MARKS = Pattern.compile("[\u064B-\u0652]*$");
    private static final Pattern TRAILING_MARKS_PLUS = Pattern.compile("[\u064B-\u0652]+$");

    private static Map<String, String[]> fixedTable() {
        Map<String, String[]> t = fixed;
        if (t != null) {
            return t;
        }
        synchronized (AddonText.class) {
            if (fixed != null) {
                return fixed;
            }
            Map<String, String[]> table = new HashMap<>();
            AssetManager am = assets;
            if (am != null) {
                try (InputStream in = am.open("arabic/ar_fixed.tsv");
                     BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        if (line.startsWith("#") || line.indexOf('\t') < 0) {
                            continue;
                        }
                        String[] parts = line.split("\t", -1);
                        table.put(parts[0], new String[]{parts[1], parts.length > 2 && parts[2].equals("=") ? "=" : ""});
                    }
                } catch (Throwable t2) {
                    Log.e(TAG, "Fixed words not loaded", t2);
                }
            }
            fixed = table;
            return table;
        }
    }

    private static String bareWord(String tok) {
        return MARK_RE.matcher(tok).replaceAll("").replace('\u0671', '\u0627').replace("\u0670", "");
    }

    // A fixed-word entry never replaces vowels the writer typed (عُمَان stays عُمَان, not عَمَّان). Unlike the
    // add-on, which goes by the word wherever it stands, the writer's harakat are taken from the request as it came
    // (so the vowels the pronunciation dictionary wrote, as on «الرَّحْمَنِ», are not taken for the writer's), and only
    // the occurrence the writer vowelled is left alone (a later «الله» without harakat still gets its fixed form).

    private static final Pattern AUTHORED_MARK = Pattern.compile("[\u064B-\u0651]");
    private static volatile Set<String> writerAuthored = Collections.emptySet();

    /**
     * Fasih 3.0: "fully vowelled" is judged on the text as the writer sent it. A dictionary phrase is fully vowelled
     * (السلام عليكم ورحمة الله وبركاته): judged after it, a sentence holding a greeting counted as vowelled and lost
     * the fixed words, the phrase breaks and the light case endings («السلامُ», «يا خالد» left unfixed). Only the
     * marks of the words the writer vowelled count here.
     */
    static boolean isWriterVowelled(String text) {
        if (!isVowelled(text)) {
            return false;
        }
        if (writerWholeVowelled) {
            return true;                            // the writer's own text is vowelled (the Qur'an, a poem)
        }
        Set<String> authored = writerAuthored;
        int letters = 0;
        int marks = 0;
        Matcher m = FIXED_WORD.matcher(text);
        while (m.find()) {
            String tok = m.group();
            boolean mine = authored.contains(bareWord(tok));
            for (int i = 0; i < tok.length(); i++) {
                char c = tok.charAt(i);
                if (c >= '\u0621' && c <= '\u064A') {
                    letters++;
                } else if (mine && c >= '\u064B' && c <= '\u0652') {
                    marks++;
                }
            }
        }
        return letters > 3 && marks >= 0.6 * letters;
    }

    /** The start of the request as sent, letters only: a label is known by standing at it. */
    private static volatile String writerStart = "";
    /** The same before its spelling was put right. */
    private static volatile String writerTyped = "";

    /** Whether {@code text} is the start of the request, not a later piece of it. */
    static boolean startsRequest(String text) {
        String typed = writerTyped;
        String bare = MARKS_ONLY.matcher(text).replaceAll("").trim();
        int end = 0;
        while (end < bare.length() && bare.charAt(end) >= '\u0621' && bare.charAt(end) <= '\u064A') {
            end++;
        }
        return end > 0 && typed.startsWith(bare.substring(0, end));
    }

    /** Words of buttons and labels: alone, or before one word with «ال», they are nouns, and were read as verbs. */
    private static final Map<String, String> LABELS = new HashMap<>();
    /** Whole labels, and words the diacritizers misread wherever they stand. */
    private static final String[][] LABEL_PHRASES = {{"آخَر(ُ?) ظ", "آخِر$1 ظ"}, {"(?<![\u0621-\u0652])وَ([ا\u0671])للَّهُ(?= (?:مَا|مَ|لَا|لَن|لَو|لَأ|إِن|إِنّ|الْعَظِيم|[ا\u0671]لْعَظِيم))", "وَ$1للَّهِ"},
            {"(?<!فِي|إِلَى|إِلَ|عَلَى|كُلِّ|مِنْ|عَنْ|أَيِّ)( +)وَاحِدٍ(?= مِن[َْ] [\u0621-\u0671]+$)", "$1وَاحِدٌ"},
            {"^زِر[َّ]+ (?=\\S)", "زِرُّ "}, {"^(زِرُّ [ا\u0671]ل[\u0621-\u0652]*[\u0621-\u0648\u064A]\u0651?)[\u064E\u064F](?= |$)", "$1\u0650"}, {"^جَار[ُِ]? (?=[ا\u0671]ل)", "جَارٍ "},
            {"(?<=\u0644\u0652|\u0650|\u064E|^| )مَلَف(?=[\u064B-\u0650]?\u0651)", "مِلَف"}, {"مِيجَابَايِتْ", "مِيجَابَايْت"},
            {"مَيِكْرُوفُون", "مِيكْرُوفُون"}, {"لِلِ(?=[\u0621-\u0626\u0628-\u064A])(?!(?:قَاء|وَاء|بَاس|سَان|جَان|قَاح|حَاف|ثَام|صّ|صَّ|حْي|يبِي))", "لِلْ"},
            {"(?<![\u0621-\u0652])((?:[وف]َ)?مِنْ )ثُم", "$1ثَم"}, {"(?<![\u0621-\u0652])مِن[\u064B-\u0652]*[يى][\u064B-\u0652]*(?= زَك)", "مُنَى"},
            {"(?<=[ا\u0671])لِ(?=[إأآ])", "لْ"}, {"لِلْقَا(?=[ءئ])", "لِلِقَا"}, {"^(زِر)\u0651?\u0650\u0651?(?= [ا\u0671]ل)", "$1\u0651\u064F"}, {"(?<![\u0621-\u0652])(ال|)بَدُّو(?= [ا\u0671]ل)", "$1بَدْوُ"}, {"لْمَلْء(?=[\u064B-\u0650]? [ا\u0671]لتِّلْق)", "لْمِلْء"},
            {"سِمَاعَ(?=[ةت])", "سَمَّاعَ"}, {"مُقْبِض", "مِقْبَض"}, {"(?<![\u0621-\u064A\u064B-\u0652])بِزْرِ (?=[ا\u0671]ل)", "بِزِرِّ "},
            {"(?<![\u0644\u0651])لُقَ?\u0652?طَ(?=[ةت])", "لَقْطَ"}, {"لَقْطَةً(?= شَاشَة)", "لَقْطَةَ"},
            {"لَقْطَةٌ(?= شَاشَة)", "لَقْطَةُ"}, {"لَقْطَةٍ(?= شَاشَة)", "لَقْطَةِ"}, {"^أَخَذَ لَقْطَة[\u064E\u064B]?(?= )", "أَخْذُ لَقْطَةِ"},
            {"حَاوَلْ(?= |$)|حَاوَلَ(?= مَرَّةً)|حَاوِلَ(?= )", "حَاوِلْ"}, {"(?<=^| )((?:وَ?)?جَارٍ [ا\u0671]?[\u0621-\u064A][\u0621-\u0652]*)\u0650(?= |$)", "$1\u064F"},
            {"(?<=^| )((?:وَ?)?جَارٍ [\u0621-\u064A][\u0621-\u0652]*)\u064D(?= |$)", "$1\u064C"}};
    private static final Pattern[] LABEL_PATTERNS = new Pattern[LABEL_PHRASES.length];

    static {
        String[] kv = {"لصق", "لَصْق", "حفظ", "حِفْظ", "قطع", "قَطْع", "نقل", "نَقْل", "عرض", "عَرْض", "مسح", "مَسْح", "كتم", "كَتْم", "ربط", "رَبْط",
                "قفل", "قَفْل", "دفع", "دَفْع", "منح", "مَنْح", "رفع", "رَفْع", "حذف", "حَذْف", "سحب", "سَحْب", "حظر", "حَظْر", "نشر", "نَشْر",
                "ضبط", "ضَبْط", "فتح", "فَتْح", "نسخ", "نَسْخ", "بحث", "بَحْث", "دمج", "دَمْج", "فصل", "فَصْل", "قص", "قَصّ", "رد", "رَدّ", "شحن", "شَحْن", "رفض", "رَفْض", "وضع", "وَضْع", "قيد", "قَيْد",
                "وقف", "وَقْف", "أخذ", "أَخْذ", "صنع", "صُنْع", "نقش", "نَقْش", "حصر", "حَصْر", "طرح", "طَرْح", "جمع", "جَمْع"};
        for (int i = 0; i < kv.length; i += 2) {
            LABELS.put(kv[i], kv[i + 1]);
        }
        for (int i = 0; i < LABEL_PHRASES.length; i++) {
            LABEL_PATTERNS[i] = Pattern.compile(LABEL_PHRASES[i][0]);
        }
    }

    /** What follows a label's two words when it is still one: فتح الجهاز ببصمة الوجه, كتم الصوت حتى إعادة التشغيل. */
    private static final Pattern LABEL_REST = Pattern.compile(
            "^\\S+ \\S+ (?:من|إلى|على|في|عبر|عن|حتى|أو|عند|قبل|بعد|باستخدام|تلقائي[اة]?|[بل][\u0621-\u064A]{3,})(?: |$)");

    /** The word after a label's noun, whose ending is then the genitive's: كَتْمُ الصَّوْتِ. */
    private static final Pattern SECOND = Pattern.compile("^( +[ا\u0671][\u0621-\u0652\u0670]*[\u0621-\u0648\u064A]\u0651?)[\u064E\u064F](?![\u0621-\u0652])");

    /** Words read alone in another sense than inside a sentence («أم»: mother, not "or"). */
    private static final String[][] LONE_WORDS = {{"أم", "أُمّ"}, {"جو", "جَوّ"}, {"ال", "أَل"}, {"مساعدة", "مُسَاعَدَة"}, {"سنة", "سَنَة"}, {"عمل", "عَمَل"},
            {"أعد المحاولة", "أَعِدِ الْمُحَاوَلَةَ"}, {"أعد التشغيل", "أَعِدِ التَّشْغِيلَ"}, {"ارسم نقشك", "اُرْسُمْ نَقْشَكَ"}};
    private static final Set<String> START_ACC = new HashSet<>(java.util.Arrays.asList(("عادة خاصة فجأة مباشرة حقيقة بداية نهاية إضافة نتيجة مقارنة رغبة "
            + "خشية سنة دقيقة ساعة لحظة مرة تارة غالبا عامة كافة صراحة ثانية جملة استجابة مراعاة محاولة وقاية حماية زيادة "
            + "علاوة إشارة تلبية تكملة تتمة استعاضة بغية مسايرة مواكبة").split(" ")));
    /** Nouns whose first letter only looks like a joined ب، ل، ك. */
    private static final Pattern OWN_FIRST = Pattern.compile("^(?:بطاق|بصم|بداي|بواب|بيان|برمج|كتاب|كلم|كمي|كامير|لوح|لجن|لحظ|لائح|لقط)");
    /** Said of when something happens, so with a fatha at the start of a sentence too. */
    private static final Set<String> TIME_ACC = new HashSet<>(java.util.Arrays.asList(
            "اليوم الليلة الساعة البارحة السنة العام الأسبوع الشهر الصباح المساء الظهر".split(" ")));
    private static final Pattern VERBAL_NOUN = Pattern.compile("إ[\u0621-\u064A]{2}ا[\u0621-\u064A]|ت[\u0621-\u064A]{2}ي[\u0621-\u064A]");
    private static final Pattern AGREEING = Pattern.compile("^( +[" + LET + "\u064B-\u0652]+\u0629)[\u064B\u064D]");
    private static final Pattern START_GENITIVE = Pattern.compile("\u0651?\u0650\u0651?$");
    private static final Pattern AL_NEXT = Pattern.compile(" [\u0627\u0671]\u0644");
    /** Nouns that labels start with; any other word there may be a verb with its helping kasra (اُكْتُبِ الرسالة). */
    private static final Set<String> LABEL_NOUNS = new HashSet<>(java.util.Arrays.asList(("زر سجل ملف قسم شريط مربع رمز مدير محرر متجر معرض "
            + "تقويم مشغل مفتاح عنوان اسم رقم نوع حجم لون خط صوت مستوى موقع مركز مجلد مستند تاريخ وقت حساب جهاز مؤشر مؤقت متصفح "
            + "محتوى جدول نص وضع نظام تطبيق برنامج معدل مصدر سعر عدد باب كتاب درس").split(" ")));
    private static final Pattern FIRST_TOKEN = Pattern.compile("^(\\s*)([" + LET + "\u0671][" + LET + "\u0671\u064B-\u0652\u0670]*)");

    /**
     * The start of a request. Nothing stands before its first word, so it cannot be genitive («الْبَرِيدِ
     * الإلكتروني»), and «رِسَالَةً جديدة» is a label, not an object; one-word and two-word buttons are nouns.
     */
    static String labels(String text) {
        for (int i = 0; i < LABEL_PATTERNS.length; i++) {
            text = LABEL_PATTERNS[i].matcher(text).replaceAll(LABEL_PHRASES[i][1]);
        }
        Matcher m = FIRST_TOKEN.matcher(text);
        if (writerFirstEnding || !m.find()) {
            return text;
        }
        String word = m.group(2);
        String bare = bareWord(word);
        String whole = RegexCache.of("[^\u0621-\u064A ]").matcher(MARKS_ONLY.matcher(text).replaceAll("").replace('\u0671', '\u0627')).replaceAll("").trim();
        String rest = text.substring(m.end());
        for (String[] w : LONE_WORDS) {
            if (w[0].equals(whole)) {
                if (whole.equals(bare)) {
                    return m.group(1) + w[1] + rest;
                }
                int end = text.length();
                while (end > 0 && !(text.charAt(end - 1) >= '\u0621' && text.charAt(end - 1) <= '\u0652')) {
                    end--;
                }
                return m.group(1) + w[1] + text.substring(end);
            }
        }
        String start = writerStart;
        if (start.isEmpty() || !(start.equals(bare) || start.startsWith(bare + " "))) {
            return text;
        }
        int words = RegexCache.of(" +").split(whole).length;
        String label = LABELS.get(bare);
        if (label != null && start.equals(whole) && (words == 1 || words <= 6 && whole.startsWith("ال", bare.length() + 1)
                && (words == 2 || LABEL_REST.matcher(whole).find()))) {
            return m.group(1) + label + (words == 1 ? "" : "\u064F" + SECOND.matcher(rest).replaceFirst("$1\u0650")) ;
        }
        // «سِجِلِّ المكالمات»: a noun before «ال» at the start of a label is no genitive either
        Matcher genitive = START_GENITIVE.matcher(word);
        if (genitive.find() && rest.length() > 3 && AL_NEXT.matcher(rest).lookingAt() && LABEL_NOUNS.contains(bare)
                && !word.startsWith("سَ")) {
            return m.group(1) + word.substring(0, genitive.start()) + genitive.group().replace('\u0650', '\u064F') + rest;
        }
        if (bare.length() < 4 || rest.trim().isEmpty()) {
            return text;
        }
        // «وبالإضافة»: the preposition may stand after a و or ف of its own
        int own = word.length() > 3 && "وف".indexOf(word.charAt(0)) >= 0 && word.charAt(1) == '\u064E' ? 2 : 0;
        String noun1 = own > 0 ? bare.substring(1) : bare;
        char last = word.charAt(word.length() - 1);
        boolean al = bare.startsWith("ال") && !START_ILT.matcher(word).find() && !bare.endsWith("ي") && !bare.equals("الآن") && !bare.equals("اللاتي");
        boolean noun = bare.endsWith("ة") || bare.endsWith("ات") && bare.length() > 4;
        boolean joined = word.length() > own + 1 && !OWN_FIRST.matcher(noun1).find() && "بلك".indexOf(word.charAt(own)) >= 0
                && (word.charAt(own + 1) == '\u0650' || word.startsWith("كَ", own));
        String end = null;
        if (last == '\u0650' && (al || noun && !joined) || last == '\u064E' && al && !bare.endsWith("ن") && !TIME_ACC.contains(bare)) {
            end = "\u064F";
        } else if (last == '\u064D' && (noun && !joined || VERBAL_NOUN.matcher(bare).matches())) {
            end = "\u064C";
        } else if (last == '\u064B' && bare.endsWith("ة") && !START_ACC.contains(bare) && !START_ACC.contains(noun1)) {
            end = "\u064C";
        }
        if (end != null && end.equals("\u064C")) {
            rest = AGREEING.matcher(rest).replaceFirst("$1\u064C");           // رسالةٌ جديدةٌ من أحمد
        }
        return end == null ? text : m.group(1) + word.substring(0, word.length() - 1) + end + rest;
    }

    /** The request as the writer sent it, before any dictionary: the words they vowelled are kept. */
    private static volatile boolean writerWholeVowelled;

    /** Whether the writer gave the request's first word its ending («محمدٌ»): then no label's ending goes there. */
    private static volatile boolean writerFirstEnding;
    private static final Pattern FIRST_ENDING = Pattern.compile("^[^\u0621-\u064A]*[\u0621-\u0652\u0670]*[\u064B-\u0650\u0652](?![\u0621-\u0652])");

    /** The words whose last letter the writer gave a vowel or tanween, each with it: "كتاب\u064C". */
    private static volatile Set<String> writerEndings = Collections.emptySet();
    /** The request is in the spelling of the mushaf. */
    private static volatile boolean mushafText;
    private static final Pattern MUSHAF_TEXT = Pattern.compile("[\u0671\u06D6-\u06ED\u08F0-\u08F2]");
    private static final Pattern WORD_ENDING = Pattern.compile("([\u064B-\u0650])\u0651?(?:(?<=\u064B\u0651?)[\u0627\u0649])?$|(?<=[\u0627\u0649])\u064B$");

    /** A word, whatever is done to its other marks and hamzas, and the vowel it ends in; null when it ends in none. */
    static String endingOf(String word) {
        Matcher m = WORD_ENDING.matcher(word);
        if (!m.find()) {
            return null;
        }
        return TinyArabic.skeleton(word) + (m.group(1) != null ? m.group(1) : "\u064B");
    }

    /**
     * True when the writer typed the vowel this word ends in: it is then said, at a pause too, whatever the choices for
     * the ends of words are. Those are for the vowels that the diacritizer adds.
     */
    static boolean writerEnds(String word) {
        Set<String> typed = writerEndings;
        return !typed.isEmpty() && word != null && typed.contains(endingOf(word));
    }

    /** A short vowel at a pause, after a consonant without voice: the word up to that consonant, the consonant, the vowel. */
    private static final Pattern WHISPERED = Pattern.compile("([\u0621-\u064A\u0671][\u0621-\u064A\u0671\u064B-\u0652\u0670]*)"
            + "([\u0629\u062A\u062B\u062D\u062E\u0633\u0634\u0635\u0637\u0641\u0642\u0643\u0647]\u0651?)([\u064E-\u0650])\u0651?"
            + "(?=[\\s)\\]}\"\u00BB\u201D']*(?:[.!?\u061F\u06D4,\u060C\u061B;:\u2026]|$))");

    /** A د with a sukun (or left bare by a writer who put the shadda on the ت) before the ت of the same word. */
    private static final Pattern DAL_BEFORE_TA = Pattern.compile("(?<=[\u0621-\u064A\u0671][\u064B-\u0651\u0670]{0,2})"
            + "\u062F(?:\u0652\u062A\u0651?\u0652?|\u062A(?=[\u064B-\u0650]?\u0651)\u0651?)");

    /**
     * «أردتُ» is said أَرَتُّ, by every reader of Arabic: a د with no vowel goes into the ت after it. The voices said the two one
     * after the other. When proofreading, the letters are heard as they are written.
     */
    static String dalIntoTa(String text) {
        text = noonWords(text);
        if (text == null || text.indexOf('\u062F') < 0 || PronunciationRules.on(PronunciationRules.PROOFREADING)
                || !PronunciationRules.on(PronunciationRules.IDGHAM)) {
            return text;
        }
        return DAL_BEFORE_TA.matcher(text).replaceAll("\u062A\u0651");
    }

    /** أَنْ لَا، مِنْ مَا، مِنْ مَنْ، عَنْ مَا، عَنْ مَنْ, with و ف ب ل before them, and nothing but a blank between the two. */
    private static final Pattern NOON_WORDS = Pattern.compile("(?<![\u0621-\u0652\u0670\u0671])"
            + "((?:[\u0648\u0641]\u064E)?(?:(?:[\u0628\u0644]\u0650)?\u0623\u064E(?=\u0646\u0652? +\u0644)"
            + "|(?:\u0645\u0650|\u0639\u064E)(?=\u0646\u0652? +\u0645)))\u0646\u0652? +"
            + "(?:(\u0644)\u064E(?=\u0627? +[\u0621-\u064A\u0671])"
            + "|(\u0645)\u064E(?=(?:\u0646\u0652?|\u0627(?! +\u0632\u064E?\u0627\u0644))?(?![\u0621-\u0652\u0670\u0671])))");   // «من ما زال هنا؟» asks who

    /** Nothing before {@code at}, or the end of a sentence. */
    private static boolean opens(String text, int at) {
        int i = at - 1;
        while (i >= 0 && (Character.isWhitespace(text.charAt(i)) || "\"\u00AB\u201C(".indexOf(text.charAt(i)) >= 0)) {
            i--;
        }
        return i < 0 || ".!?\u061F:\u061B;\u060C,".indexOf(text.charAt(i)) >= 0;
    }

    /** «أن لا» is said ألّا, «من من» ممّن, «عن ما» عمّا: these five only; any other n is left to be heard. */
    static String noonWords(String text) {
        if (text == null || text.indexOf('\u0646') < 0 || PronunciationRules.on(PronunciationRules.PROOFREADING)
                || !PronunciationRules.on(PronunciationRules.IDGHAM)) {
            return text;
        }
        Matcher m = NOON_WORDS.matcher(text);
        StringBuffer sb = null;
        while (m.find()) {
            if (m.group(1).equals("\u0645\u0650") && !text.startsWith("\u0646", m.end()) && opens(text, m.start())) {
                continue;                                           // «من ما أعجبك؟», «من ما نام بعد؟»: who
            }
            sb = sb == null ? new StringBuffer(text.length()) : sb;
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + (m.group(2) != null ? m.group(2) : m.group(3)) + "\u0651\u064E"));
        }
        return sb == null ? text : m.appendTail(sb).toString();
    }

    /**
     * «كيف حالُكِ؟», «حالُكَ»: at a pause the voices only breathe a short vowel that follows ك ت س ه and the like (they learned
     * from speakers who stop on the consonant), so the two were heard alike. Where the writer typed that vowel it is written
     * as its letter, which they do say. After the other consonants the vowel is heard as it is.
     */
    static String typedVowelHeard(String text) {
        if (writerEndings.isEmpty() || mushafText || text == null) {
            return text;                                            // a verse of the Qur'an is given no letter of ours
        }
        Matcher m = WHISPERED.matcher(text);
        StringBuffer sb = null;
        while (m.find()) {
            if (!writerEnds(m.group()) || bareWord(m.group()).endsWith("\u0644\u0644\u0647")) {   // the name of God stays itself
                continue;
            }
            char v = m.group(3).charAt(0);
            sb = sb == null ? new StringBuffer(text.length() + 4) : sb;
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + m.group(2).replace('\u0629', '\u062A') + v
                    + (v == '\u064E' ? '\u0627' : v == '\u064F' ? '\u0648' : '\u064A')));
        }
        return sb == null ? text : m.appendTail(sb).toString();
    }

    /** Each word the writer gave some marks, by its letters, as typed; null for one typed in two ways, or without marks elsewhere. */
    private static volatile Map<String, String> writerForms = Collections.emptyMap();

    /**
     * The last word on the vowels: where a step (the default dictionary, a fixed word, a label, the diacritizer) gave a
     * letter another mark than the writer's, or left it out, the writer's is put back («كيف حالُكِ» lost its kasra).
     */
    static String writersOwn(String text) {
        Map<String, String> forms = writerForms;
        if (forms.isEmpty() || text == null) {
            return text;
        }
        Matcher m = FIXED_WORD.matcher(text);
        StringBuffer sb = null;
        while (m.find()) {
            String typed = forms.get(TinyArabic.skeleton(m.group()));
            String own = typed == null ? m.group() : TinyArabic.own(typed, m.group());
            if (!own.equals(m.group())) {
                sb = sb == null ? new StringBuffer(text.length() + 8) : sb;
                m.appendReplacement(sb, Matcher.quoteReplacement(own));
            }
        }
        return sb == null ? text : m.appendTail(sb).toString();
    }

    static void setWriterText(String text) {
        mushafText = text != null && MUSHAF_TEXT.matcher(text).find();
        text = uthmani(text);           // counted in ordinary spelling: a mushaf has its own sukun and tanween characters
        writerStart = text == null || text.length() > 200 ? "" : RegexCache.of("[^\u0621-\u064A ]").matcher(text).replaceAll("").trim();
        writerTyped = writerStart;
        if (!writerStart.isEmpty() && !PronunciationRules.on(PronunciationRules.PROOFREADING)) {
            writerStart = SafeStep.apply("start of the text", text, t -> ArabicSpelling.fix(
                    RegexCache.of("[^\u0621-\u064A ]").matcher(ArabicSigns.plain(t)).replaceAll("").trim(), true));
        }
        writerWholeVowelled = text != null && isVowelled(text);
        writerFirstEnding = text != null && FIRST_ENDING.matcher(text).find();
        if (text == null || !AUTHORED_MARK.matcher(text).find()) {
            writerAuthored = Collections.emptySet();
            writerEndings = Collections.emptySet();
            writerForms = Collections.emptyMap();
            return;
        }
        Set<String> out = new HashSet<>();
        Set<String> endings = new HashSet<>();
        Map<String, String> forms = new HashMap<>();
        Matcher m = FIXED_WORD.matcher(text);
        while (m.find()) {
            String key = TinyArabic.skeleton(m.group());
            boolean marked = AUTHORED_MARK.matcher(m.group()).find();
            if (!forms.containsKey(key)) {
                forms.put(key, marked ? m.group() : null);
            } else if (!m.group().equals(forms.get(key))) {
                forms.put(key, null);
            }
            String ending = endingOf(m.group());
            if (ending != null) {
                endings.add(ending);
            }
            if (AUTHORED_MARK.matcher(m.group()).find()) {
                out.add(bareWord(m.group()));
            }
        }
        writerAuthored = out;
        writerEndings = endings;
        writerForms = forms;
    }

    /**
     * Per Arabic word of {@code text} (before diacritization), its bare form when the writer vowelled this very
     * occurrence, else null; null for the whole text when nothing is the writer's.
     */
    static String[] authoredTokens(String text) {
        Set<String> authored = writerAuthored;
        if (text == null || authored.isEmpty() || !AUTHORED_MARK.matcher(text).find()) {
            return null;
        }
        List<String> out = new ArrayList<>();
        boolean any = false;
        Matcher m = FIXED_WORD.matcher(text);
        while (m.find()) {
            String tok = m.group();
            String bare = AUTHORED_MARK.matcher(tok).find() ? bareWord(tok) : null;
            if (bare != null && !authored.contains(bare)) {
                bare = null;
            }
            any |= bare != null;
            out.add(bare);
        }
        return any ? out.toArray(new String[0]) : null;
    }

    /** Tanween fath with its alif or alif maqsura at the end of a word. */
    private static final Pattern WRITER_TANWEEN = Pattern.compile("\u064B[\u0627\u0649]$|[\u0627\u0649]\u064B$");

    /**
     * True when the writer's word and the fixed form give one of its letters different short vowels (عُمَان and
     * عَمَّان). A writer who only left marks out (الرَّحْمَنِ for ٱلرَّحْمَٰن, اللَّه for ٱللَّه) does not disagree:
     * the fixed form, which completes it, is read.
     */
    private static boolean vowelsDisagree(String writer, String fixedForm) {
        if (writer.equals(fixedForm)) {
            return false;
        }
        if (WRITER_TANWEEN.matcher(writer).find() && fixedForm.indexOf('\u064B') < 0) {
            return true;                            // هُدًى, not the name هُدَى
        }
        char[] a = shortVowels(writer);
        char[] b = shortVowels(fixedForm);
        if (a == null || b == null || a.length != b.length) {
            return true;
        }
        for (int i = 0; i < a.length; i++) {
            if (a[i] != 0 && b[i] != 0 && a[i] != b[i]) {
                return true;
            }
        }
        return false;
    }

    /** Per base letter of {@code word}, its short vowel (fatha, damma or kasra, tanween as its vowel), or 0. */
    private static char[] shortVowels(String word) {
        StringBuilder out = new StringBuilder(word.length());
        for (int i = 0; i < word.length(); i++) {
            char c = word.charAt(i);
            if (c >= '\u064B' && c <= '\u0652' || c == '\u0670') {
                if (out.length() == 0) {
                    return null;
                }
                char v = c == '\u064B' || c == '\u064E' ? '\u064E' : c == '\u064C' || c == '\u064F' ? '\u064F'
                        : c == '\u064D' || c == '\u0650' ? '\u0650' : 0;
                if (v != 0) {
                    out.setCharAt(out.length() - 1, v);
                }
            } else {
                out.append('\0');
            }
        }
        return out.toString().toCharArray();
    }

    /** As {@link #fixedWords(String)}, leaving the words of {@code authored} ({@link #authoredTokens}) as written. */
    static String fixedWords(String text, String[] authored) {
        Map<String, String[]> table = fixedTable();
        if (text == null || table.isEmpty()) {
            return text;
        }
        Matcher m = FIXED_WORD.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuffer sb = new StringBuffer();
        int k = 0;
        do {
            String tok = m.group();
            String mine = authored != null && k < authored.length ? authored[k] : null;
            k++;
            String said = fixedWord(tok, table);
            if (mine != null && mine.equals(bareWord(tok)) && vowelsDisagree(tok, said)) {
                said = tok;
            } else if (!said.equals(tok) && otherWord(tok, text, m.start(), m.end())) {
                said = tok;                         // سَلْطَنَةُ عُمَانَ، حُسْنُ الظَّنِّ
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(said));
        } while (m.find());
        m.appendTail(sb);
        return sb.toString();
    }

    /**
     * Words with a second reading that the diacritizer gives only where it is meant: عُمَان (not after مدينة or جامعة),
     * حُسْن, سَارَّة, عَتَبَة, the verb تَسَلَّمَ, البَدْو. The fixed form is for the name or the dialect word.
     */
    private static final Pattern OTHER_WORD = Pattern.compile("^(?:[وفبلك][\u064E\u0650])*(?:عُمَان|حُسْن|سَارَّة|عَتَبَة|تَسَلَّم|تَسْلَم|الْمُلْك)[\u064B-\u0652]*$");
    private static final Pattern AMMAN_BEFORE = Pattern.compile("(?:مدينة|جامعة|العاصمة|مطار|بلدية|أمانة|الأردنية) $");

    private static boolean otherWord(String tok, String text, int start, int end) {
        String bare = bareWord(tok);
        if (bare.endsWith("تسلم")) {
            String next = bareWord(text.substring(end, Math.min(text.length(), end + 14))).trim();
            return !(next.isEmpty() || next.startsWith("إيد") || next.startsWith("ايد") || next.startsWith("يا "));
        }
        if (!OTHER_WORD.matcher(tok).matches() || bare.endsWith("الملك") && !bareWord(text.substring(end)).startsWith(" لله")) {
            return false;
        }
        return !bare.endsWith("عمان") || !AMMAN_BEFORE.matcher(bareWord(text.substring(Math.max(0, start - 40), start))).find();
    }

    private static String fixedWord(String tok, Map<String, String[]> table) {
        String bare = bareWord(tok);
        for (int cut = 0; cut <= 2; cut++) {
            if (cut > bare.length()) {
                break;
            }
            String pre = bare.substring(0, cut);
            String core = bare.substring(cut);
            if (cut > 0) {
                boolean prefixLetters = true;
                for (int i = 0; i < pre.length(); i++) {
                    if ("\u0648\u0641\u0628\u0644\u0643".indexOf(pre.charAt(i)) < 0) {
                        prefixLetters = false;
                        break;
                    }
                }
                if (!prefixLetters || core.length() < 3) {
                    break;
                }
            }
            String[] hit = table.get(core);
            if (hit == null) {
                continue;
            }
            if (cut > 0 && ownFirstLetter(tok, cut, hit[0])) {
                continue;     // كَسَّارَة is not ك + سارة, nor وَلِيّ و + ليه
            }
            String vowelled = hit[0];
            boolean exact = "=".equals(hit[1]);
            if (cut > 0 && exact && !pre.equals("\u0648")) {
                continue;     // an exact entry never stands for part of a longer word
            }
            // the prefix letters with the diacritizer's own marks
            int i = 0;
            int seen = 0;
            while (seen < cut && i < tok.length()) {
                if (!isMark(tok.charAt(i))) {
                    seen++;
                }
                i++;
            }
            while (i < tok.length() && isMark(tok.charAt(i))) {
                i++;
            }
            String head = tok.substring(0, i);
            if (exact) {
                return head + vowelled;
            }
            Matcher e = TRAILING_MARKS.matcher(tok);
            String ending = e.find() ? e.group().replace("\u0651", "") : "";
            // the case ending is the diacritizer's, a shadda on the last letter the word's own: برق read as بَرَقَّ gave بَرْقّ
            e = TRAILING_MARKS.matcher(vowelled);
            String own = e.find() && e.group().indexOf('\u0651') >= 0 ? "\u0651" : "";
            return head + TRAILING_MARKS_PLUS.matcher(vowelled).replaceAll("") + own + ending;
        }
        return tok;
    }

    /** Whether the first {@code cut} letters belong to the word itself: the letter after them is doubled, and is not in {@code hit}. */
    private static boolean ownFirstLetter(String tok, int cut, String hit) {
        int i = 0;
        for (int seen = 0; seen < cut && i < tok.length(); i++) {
            if (!isMark(tok.charAt(i))) {
                seen++;
            }
        }
        while (i < tok.length() && isMark(tok.charAt(i))) {
            i++;
        }
        return doubled(tok, i) && !doubled(hit, 0) || hit.equals("لِيه") && tok.indexOf('\u0651') >= 0;
    }

    private static boolean doubled(String s, int at) {
        return at + 1 < s.length() && (s.charAt(at + 1) == '\u0651' || at + 2 < s.length() && isMark(s.charAt(at + 1)) && s.charAt(at + 2) == '\u0651');
    }

    private static boolean isMark(char c) {
        return c >= '\u064B' && c <= '\u0652';
    }

    // the learned pause model (2.1)

    private static volatile PauseModel pauses;
    private static volatile boolean pausesRead;   // also when the model is missing
    private static final int PAUSE_MIN_WORDS = 3;
    private static final int MAX_RUN = 14;
    private static final Pattern SPACES_SPLIT = Pattern.compile("(\\s+)", UnicodeRegex.FLAG);
    private static final Pattern ENDS_WITH_PUNCT = Pattern.compile("[\u060C,.;:!?\u061F\u061B]$");
    private static final Pattern PAUSE_NORM_MARKS = Pattern.compile("[\u064B-\u0652\u0670\u0640]");
    private static final Pattern PAUSE_NORM_ALIF = Pattern.compile("[\u0625\u0623\u0622\u0671]");
    private static final Pattern PAUSE_NORM_OTHER = Pattern.compile("[^\u0621-\u064A0-9]");

    /** The model, or null when it is missing. */
    private static PauseModel pauseModel() {
        if (pausesRead) {
            return pauses;
        }
        synchronized (AddonText.class) {
            if (!pausesRead) {
                AssetManager am = assets;
                if (am != null) {
                    try {
                        pauses = PauseModel.read(am.open("arabic/ar_pauses.bin"));
                    } catch (Throwable t) {
                        Log.e(TAG, "Pause model not loaded", t);
                    }
                }
                pausesRead = true;
            }
            return pauses;
        }
    }

    private static String pauseNorm(String w) {
        w = PAUSE_NORM_MARKS.matcher(w).replaceAll("");
        w = PAUSE_NORM_ALIF.matcher(w).replaceAll("\u0627");
        return PAUSE_NORM_OTHER.matcher(w).replaceAll("");
    }

    private static String take(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n);
    }

    private static String tail(String s, int n) {
        return s.length() <= n ? s : s.substring(s.length() - n);
    }

    /** Splits like Python's re.split(r"(\s+)", text): text pieces and the spaces between them, in order. */
    private static List<String> splitKeepingSpaces(String text) {
        List<String> tokens = new ArrayList<>();
        Matcher m = SPACES_SPLIT.matcher(text);
        int pos = 0;
        while (m.find()) {
            tokens.add(text.substring(pos, m.start()));
            tokens.add(m.group());
            pos = m.end();
        }
        tokens.add(text.substring(pos));
        return tokens;
    }

    /** How well a pause stands after word {@code i}, the higher the better; {@code since}: words since the last pause. */
    private static double pauseWeight(PauseModel model, List<String> words, int i, int since) {
        String w = words.get(i);
        String n = words.get(i + 1);
        String p = i > 0 ? words.get(i - 1) : "<s>";
        String n2 = i + 2 < words.size() ? words.get(i + 2) : "</s>";
        String[] feats = {"w=" + w, "n=" + n, "p=" + p, "wn=" + w + "|" + n, "ws=" + tail(w, 2), "np=" + take(n, 2),
                "np1=" + take(n, 1), "n2p=" + take(n2, 2), "s=" + Math.min(since, 15),
                "r=" + Math.min(words.size() - 1 - i, 6), "nlen=" + Math.min(n.length(), 8)};
        double sum = 0.0;
        for (String f : feats) {
            sum += model.weight(f);
        }
        return sum;
    }

    private static final Pattern NOT_SPACE = Pattern.compile("\\S+", UnicodeRegex.FLAG);

    /**
     * Where a text without marks that has to be cut is best cut: the end of the word, from {@code from} to {@code to},
     * after which a reader would soonest take a breath; -1 when there is none or the model is missing.
     */
    static int bestBreak(String text, int from, int to) {
        PauseModel model = pauseModel();
        if (model == null) {
            return -1;
        }
        List<String> words = new ArrayList<>();
        List<Integer> ends = new ArrayList<>();
        Matcher m = NOT_SPACE.matcher(text);
        while (m.find()) {
            String n = pauseNorm(m.group());
            words.add(n.isEmpty() ? "_" : n);
            ends.add(m.end());
        }
        int best = -1;
        double bestZ = 0;
        for (int i = 0; i < words.size() - 1; i++) {
            int end = ends.get(i);
            if (end < from || end > to || NO_BREAK_AROUND.contains(words.get(i)) || NO_BREAK_AROUND.contains(words.get(i + 1))) {
                continue;
            }
            double z = pauseWeight(model, words, i, 15);
            if (best < 0 || z > bestZ) {
                best = end;
                bestZ = z;
            }
        }
        return best;
    }

    /**
     * arabic_pipeline._phrase_breaks: a short pause (،) where a reader takes one in a long stretch without
     * punctuation, by the learned model; with {@code longRunBreaks} (bilingual voices) also in any stretch still
     * longer than 14 words.
     */
    private static final java.util.Set<String> NO_BREAK_AROUND = new java.util.HashSet<>(java.util.Arrays.asList("فاصلة", "نقطة"));

    static String phraseBreaks(String text, boolean longRunBreaks) {
        if (text == null || text.isEmpty() || !PronunciationRules.on(PronunciationRules.PHRASE_BREAKS)) {
            return text;
        }
        PauseModel model = pauseModel();
        if (model == null) {
            return text;
        }
        List<String> tokens = splitKeepingSpaces(text);
        List<Integer> idx = new ArrayList<>();
        for (int k = 0; k < tokens.size(); k++) {
            if (!tokens.get(k).trim().isEmpty() && !isAllWhitespace(tokens.get(k))) {
                idx.add(k);
            }
        }
        List<String> words = new ArrayList<>(idx.size());
        for (int k : idx) {
            String n = pauseNorm(tokens.get(k));
            words.add(n.isEmpty() ? "_" : n);
        }
        // The number of automatic pauses chosen on the pronunciation rules screen (0.7 by default).
        double chosen = PronunciationRules.phraseThreshold();
        double threshold = Math.log(chosen / (1 - chosen));
        int since = 0;
        Map<Integer, Double> zs = new HashMap<>();
        for (int i = 0; i < idx.size() - 1; i++) {
            String tok = tokens.get(idx.get(i));
            if (ENDS_WITH_PUNCT.matcher(tok).find()) {
                since = 0;
                continue;
            }
            String w = words.get(i);
            String n = words.get(i + 1);
            if (NO_BREAK_AROUND.contains(n) || NO_BREAK_AROUND.contains(w)) {
                // Fasih Android: never a pause inside a number read aloud (ثلاثة فاصلة خمسة)
                zs.put(i, -1e9);
                since++;
                continue;
            }
            double z = model.bias + pauseWeight(model, words, i, since);
            zs.put(i, z);
            if (z > threshold && since >= PAUSE_MIN_WORDS && words.size() - 1 - i >= 2) {
                tokens.set(idx.get(i), pausedAt(tok));
                since = 0;
            } else {
                since++;
            }
        }
        boolean changed = longRunBreaks;
        while (changed) {
            changed = false;
            int start = 0;
            for (int end = 0; end < idx.size(); end++) {
                if (end == idx.size() - 1 || ENDS_WITH_PUNCT.matcher(tokens.get(idx.get(end))).find()) {
                    if (end - start + 1 > MAX_RUN) {
                        int best = -1;
                        double bestZ = 0;
                        for (int i = start + 3; i < end - 2; i++) {
                            Double z = zs.get(i);
                            if (z != null && z > -1e8 && (best < 0 || z > bestZ)) {   // max() keeps the first of equal values
                                best = i;
                                bestZ = z;
                            }
                        }
                        if (best >= 0) {
                            tokens.set(idx.get(best), pausedAt(tokens.get(idx.get(best))));
                            changed = true;
                            break;
                        }
                    }
                    start = end + 1;
                }
            }
        }
        StringBuilder sb = new StringBuilder(text.length() + 8);
        for (String t : tokens) {
            sb.append(t);
        }
        return sb.toString();
    }

    /**
     * The word before an automatic pause: it ends as at a comma the writer put, in sukoon unless the person chose to
     * keep the vowel there. (The light reading always did this; with full case endings the voice stopped on the vowel:
     * «رقمِ الهاتفِ» | «وكلمة».)
     */
    private static String pausedAt(String token) {
        return (sukoonAtAutomaticPause() ? pausalEnding(token, true) : token) + "\u060C";
    }

    static boolean sukoonAtAutomaticPause() {
        return PronunciationRules.on(PronunciationRules.PAUSE_SUKOON) && !PronunciationRules.on(PronunciationRules.PROOFREADING)
                && !PronunciationRules.MODE_KEEP.equals(PronunciationRules.pauseMode(PronunciationRules.COMMA));
    }

    private static boolean isAllWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isWhitespace(s.charAt(i)) && !Character.isSpaceChar(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
