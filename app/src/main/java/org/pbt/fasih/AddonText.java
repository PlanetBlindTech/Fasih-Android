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

    static String normalizePrep(String text) {
        for (int i = 0; i < COMPOSE.length; i++) {
            text = COMPOSE[i].matcher(text).replaceAll(COMPOSED[i] + "$1");
        }
        text = UNREADABLE_MARKS.matcher(text).replaceAll("");
        text = text.replace("\u0640", "");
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
        text = ORPHAN_MARKS.matcher(text).replaceAll("");
        return FINAL_YA.matcher(text).replaceAll("$1\u0650");
    }

    // pausal form (waqf)

    private static final Pattern END = Pattern.compile("([" + LET + "\u0671][" + LET + "\u0671\u064B-\u0652\u0670]*)(?=\\s*(?:[.!?\u061F\u06D4\n]|$))",
            UnicodeRegex.FLAG);
    /** The same, without the end of the text (a segment that more text follows). */
    private static final Pattern END_INSIDE = Pattern.compile("([" + LET + "\u0671][" + LET + "\u0671\u064B-\u0652\u0670]*)(?=\\s*[.!?\u061F\u06D4\n])",
            UnicodeRegex.FLAG);
    private static final Pattern PHRASE_END = Pattern.compile("([" + LET + "\u0671][" + LET + "\u0671\u064B-\u0652\u0670]*)(?=\\s*[,:\u060C\u061B;])",
            UnicodeRegex.FLAG);
    private static final Pattern TAN_FATH_ALIF_END = Pattern.compile("(\u064B\u0627|\u0627\u064B)$");
    private static final Pattern TAN_FATH_YA_END = Pattern.compile("(\u064B\u0649|\u0649\u064B)$");
    private static final Pattern TA_MARBUTA_END = Pattern.compile("\u0629[\u064B-\u0652]*$");
    private static final Pattern FINAL_MARKS = Pattern.compile("[\u064B-\u0652]+$");
    private static final Pattern VOWEL_OR_TANWEEN = Pattern.compile("[\u064B-\u0650]");

    /** ar_prep._waqf_word. */
    static String waqfWord(String w) {
        if ("\u0627\u0644\u0644\u0647\u0645".equals(MARKS_ONLY.matcher(w).replaceAll(""))) {
            return w; // 2.23: the final fatha of اللَّهُمَّ is part of the word, not a case ending
        }
        Matcher m = TAN_FATH_ALIF_END.matcher(w);
        if (m.find()) {
            return w.substring(0, m.start()) + "\u064E\u0627";
        }
        m = TAN_FATH_YA_END.matcher(w);
        if (m.find()) {
            return w.substring(0, m.start()) + "\u064E\u0649";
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
            m.appendReplacement(sb, Matcher.quoteReplacement(waqfWord(m.group(1))));
        } while (m.find());
        m.appendTail(sb);
        return sb.toString();
    }

    /** ar_prep.pausal_ending; {@code atEnd} false when more text follows (only sentence ends inside count). */
    static String pausalEnding(String text, boolean atEnd) {
        return text == null || text.isEmpty() ? text : waqfAll(atEnd ? END : END_INSIDE, text);
    }

    /** ar_prep.light_case: everyday reading, no case endings in the middle of a phrase. */
    static String lightCase(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        text = waqfAll(PHRASE_END, text);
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
            if (joined && !beforeWasl && bare.length() > 2 && !bare.endsWith("\u0629") && !endsWithKafTaVowel(w)) {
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
    static String markWasl(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        // "Connecting hamza" can be turned off on the pronunciation rules screen.
        boolean wasl = PronunciationRules.on(PronunciationRules.WASL);
        text = normalizePrep(text);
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
            // 2.23: a word already written with the wasla (ٱللَّه) joins too: the sukun before it takes its
            // helping vowel (مِنَ ٱللَّه) and a long vowel before it is shortened (عَلَى ٱللَّه)
            if (wasl && prevWord && (w.charAt(0) == ALEF || w.charAt(0) == WASLA)) {
                if (w.charAt(0) == ALEF) {
                    w = WASLA + LEADING_MARKS.matcher(w.substring(1)).replaceAll("");
                }
                if (last >= 0) {
                    out.set(last, shortBeforeWasl(helpingVowel(out.get(last))));
                }
            }
            out.add(gap);
            out.add(w);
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

    private static final Pattern MARK_ONE = Pattern.compile("[\u064B-\u0652]");
    private static final Pattern LETTER_ONE = Pattern.compile("[\u0621-\u064A]");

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

    /** 2.23: also after a joined و، ف، ب or ل (وعبدالرحمن). */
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
     * arabic_pipeline.other_script (Fasih 2.2): letters of scripts no voice reads (Cyrillic, Greek, Hebrew, Chinese,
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
    private static final Pattern LEAD_PUNCT = Pattern.compile("^(\\s*" + LONE_PUNCT + "+)+(?=\\s|$)", UnicodeRegex.FLAG);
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

    /** Fasih 2.1: Khaled holds the l of a lone أَلِف so long that it is heard as «اللف»; only «أَلِفٌ» comes out right. */
    static final String KHALED_ALIF = "أَلِفٌ";

    // Qur'an (Uthmani script)

    private static final Pattern UTH_CHARS = Pattern.compile("[\u0653\u0654\u0670\u06D6-\u06ED\u08F0-\u08F2\u0656\u0657\u065E]");
    private static final Map<Character, String> UTH_MAP = new HashMap<>();

    static {
        UTH_MAP.put('\u06E1', "\u0652");
        UTH_MAP.put('\u0657', "\u064B");
        UTH_MAP.put('\u065E', "\u064C");
        UTH_MAP.put('\u0656', "\u064D");
        UTH_MAP.put('\u08F0', "\u064B");
        UTH_MAP.put('\u08F1', "\u064C");
        UTH_MAP.put('\u08F2', "\u064D");
        for (char c : new char[]{'\u06E2', '\u06ED', '\u06E3', '\u06E8', '\u06EA', '\u06EB', '\u06EC', '\u06DC', '\u06D9', '\u06D6', '\u06DB', '\u06E0', '\u06E4'}) {
            UTH_MAP.put(c, "");
        }
    }

    private static final Pattern UTH_PAUSE = Pattern.compile("[\u06D7\u06DA\u06D8]");
    private static final Pattern UTH_TANWEEN = Pattern.compile("([\u064E\u064F\u0650])\u06E2");
    private static final Pattern UTH_SILENT = Pattern.compile("[\u0621-\u064A]\u06DF");
    private static final Pattern UTH_DAGGER = Pattern.compile("\u064E?\u0670");
    private static final Pattern UTH_SMALL_WAW = Pattern.compile("(?<=\u064F)\u06E5|\u06E5");
    private static final Pattern UTH_SMALL_YA = Pattern.compile("\u06E6|\u06E7");
    private static final Pattern UTH_HAMZA_TATWEEL = Pattern.compile("\u0640([\u064B-\u0652]*)\u0654");
    private static final Pattern UTH_HAMZA_SEAT = Pattern.compile("([\u0627\u0648\u064A\u0649])([\u064B-\u0652]*)\u0654");
    private static final Pattern UTH_MADDA = Pattern.compile("\u0627([\u064B-\u0652]*)\u0653");
    private static final Pattern UTH_DOUBLE_COMMA = Pattern.compile("\u060C\\s*\u060C", UnicodeRegex.FLAG);

    /** arabic_pipeline._uthmani: the Mushaf's own marks turned into ordinary spelling. */
    static String uthmani(String text) {
        if (text == null || !UTH_CHARS.matcher(text).find()) {
            return text;
        }
        String t = UTH_PAUSE.matcher(text).replaceAll("\u060C");
        Matcher m = UTH_TANWEEN.matcher(t);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            char v = m.group(1).charAt(0);
            m.appendReplacement(sb, v == '\u064E' ? "\u064B" : v == '\u064F' ? "\u064C" : "\u064D");
        }
        m.appendTail(sb);
        t = sb.toString();
        t = UTH_SILENT.matcher(t).replaceAll("");
        t = t.replace("\u06DF", "");
        t = t.replace("\u0648\u0670", "\u0627");
        t = t.replace("\u0649\u0670", "\u0649");
        t = UTH_DAGGER.matcher(t).replaceAll("\u064E\u0627");
        t = UTH_SMALL_WAW.matcher(t).replaceAll("\u0648");
        t = UTH_SMALL_YA.matcher(t).replaceAll("\u064A");
        StringBuilder tr = new StringBuilder(t.length());
        for (int i = 0; i < t.length(); i++) {
            String r = UTH_MAP.get(t.charAt(i));
            if (r == null) {
                tr.append(t.charAt(i));
            } else {
                tr.append(r);
            }
        }
        t = tr.toString();
        t = UTH_HAMZA_TATWEEL.matcher(t).replaceAll("\u0621$1");
        m = UTH_HAMZA_SEAT.matcher(t);
        sb = new StringBuffer();
        while (m.find()) {
            char seat = m.group(1).charAt(0);
            String pre = seat == '\u0627' ? "\u0623" : seat == '\u0648' ? "\u0624" : "\u0626";
            m.appendReplacement(sb, Matcher.quoteReplacement(pre + m.group(2)));
        }
        m.appendTail(sb);
        t = sb.toString();
        t = UTH_MADDA.matcher(t).replaceAll("\u0622$1");
        t = t.replace("\u0653", "").replace("\u0654", "\u0621");
        return UTH_DOUBLE_COMMA.matcher(t).replaceAll("\u060C");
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

    // Fasih 2.2: a fixed-word entry never replaces vowels the writer typed (عُمَان stays عُمَان, not عَمَّان). Unlike the
    // add-on, which goes by the word wherever it stands, the writer's harakat are taken from the request as it came
    // (so the vowels the pronunciation dictionary wrote, as on «الرَّحْمَنِ», are not taken for the writer's), and only
    // the occurrence the writer vowelled is left alone (a later «الله» without harakat still gets its fixed form).

    private static final Pattern AUTHORED_MARK = Pattern.compile("[\u064B-\u0651]");
    private static volatile Set<String> writerAuthored = Collections.emptySet();

    /** The request as the writer sent it, before any dictionary: the words they vowelled are kept. */
    static void setWriterText(String text) {
        if (text == null || !AUTHORED_MARK.matcher(text).find()) {
            writerAuthored = Collections.emptySet();
            return;
        }
        Set<String> out = new HashSet<>();
        Matcher m = FIXED_WORD.matcher(text);
        while (m.find()) {
            if (AUTHORED_MARK.matcher(m.group()).find()) {
                out.add(bareWord(m.group()));
            }
        }
        writerAuthored = out;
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

    /**
     * True when the writer's word and the fixed form give one of its letters different short vowels (عُمَان and
     * عَمَّان). A writer who only left marks out (الرَّحْمَنِ for ٱلرَّحْمَٰن, اللَّه for ٱللَّه) does not disagree:
     * the fixed form, which completes it, is read.
     */
    private static boolean vowelsDisagree(String writer, String fixedForm) {
        if (writer.equals(fixedForm)) {
            return false;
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

    /** arabic_pipeline._fixed_words: names, places, brands and dialect words the diacritizers misread. */
    static String fixedWords(String text) {
        return fixedWords(text, null);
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
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(said));
        } while (m.find());
        m.appendTail(sb);
        return sb.toString();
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
            String ending = e.find() ? e.group() : "";
            return head + TRAILING_MARKS_PLUS.matcher(vowelled).replaceAll("") + ending;
        }
        return tok;
    }

    private static boolean isMark(char c) {
        return c >= '\u064B' && c <= '\u0652';
    }

    // the learned pause model (2.1)

    private static volatile Object[] pauses;      // {Double bias, Map<String, Double> weights} or {} when missing
    private static final int PAUSE_MIN_WORDS = 3;
    private static final int MAX_RUN = 14;
    private static final Pattern SPACES_SPLIT = Pattern.compile("(\\s+)", UnicodeRegex.FLAG);
    private static final Pattern ENDS_WITH_PUNCT = Pattern.compile("[\u060C,.;:!?\u061F\u061B]$");
    private static final Pattern PAUSE_NORM_MARKS = Pattern.compile("[\u064B-\u0652\u0670\u0640]");
    private static final Pattern PAUSE_NORM_ALIF = Pattern.compile("[\u0625\u0623\u0622\u0671]");
    private static final Pattern PAUSE_NORM_OTHER = Pattern.compile("[^\u0621-\u064A0-9]");

    @SuppressWarnings("unchecked")
    private static Object[] pauseModel() {
        Object[] p = pauses;
        if (p != null) {
            return p;
        }
        synchronized (AddonText.class) {
            if (pauses != null) {
                return pauses;
            }
            Object[] loaded = new Object[0];
            AssetManager am = assets;
            if (am != null) {
                try (InputStream in = am.open("arabic/ar_pauses.tsv");
                     BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 65536)) {
                    String first = r.readLine();
                    if (first != null && first.startsWith("bias\t")) {
                        double bias = Double.parseDouble(first.substring(5));
                        Map<String, Double> w = new HashMap<>(90000);
                        String line;
                        while ((line = r.readLine()) != null) {
                            int tab = line.lastIndexOf('\t');
                            if (tab > 0) {
                                w.put(line.substring(0, tab), Double.parseDouble(line.substring(tab + 1)));
                            }
                        }
                        loaded = new Object[]{bias, w};
                    }
                } catch (Throwable t) {
                    Log.e(TAG, "Pause model not loaded", t);
                }
            }
            pauses = loaded;
            return loaded;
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

    /**
     * arabic_pipeline._phrase_breaks: a short pause (،) where a reader takes one in a long stretch without
     * punctuation, by the learned model; with {@code longRunBreaks} (bilingual voices) also in any stretch still
     * longer than 14 words.
     */
    @SuppressWarnings("unchecked")
    private static final java.util.Set<String> NO_BREAK_AROUND = new java.util.HashSet<>(java.util.Arrays.asList("فاصلة", "نقطة"));

    static String phraseBreaks(String text, boolean longRunBreaks) {
        if (text == null || text.isEmpty() || !PronunciationRules.on(PronunciationRules.PHRASE_BREAKS)) {
            return text;
        }
        Object[] model = pauseModel();
        if (model.length < 2) {
            return text;
        }
        double bias = (Double) model[0];
        Map<String, Double> weights = (Map<String, Double>) model[1];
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
            String p = i > 0 ? words.get(i - 1) : "<s>";
            String n2 = i + 2 < words.size() ? words.get(i + 2) : "</s>";
            String[] feats = {"w=" + w, "n=" + n, "p=" + p, "wn=" + w + "|" + n, "ws=" + tail(w, 2), "np=" + take(n, 2),
                    "np1=" + take(n, 1), "n2p=" + take(n2, 2), "s=" + Math.min(since, 15),
                    "r=" + Math.min(words.size() - 1 - i, 6), "nlen=" + Math.min(n.length(), 8)};
            double sum = 0.0;
            for (String f : feats) {
                Double v = weights.get(f);
                sum += v != null ? v : 0.0;
            }
            double z = bias + sum;
            zs.put(i, z);
            if (z > threshold && since >= PAUSE_MIN_WORDS && words.size() - 1 - i >= 2) {
                tokens.set(idx.get(i), tok + "\u060C");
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
                            tokens.set(idx.get(best), tokens.get(idx.get(best)) + "\u060C");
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

    private static boolean isAllWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isWhitespace(s.charAt(i)) && !Character.isSpaceChar(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
