package org.pbt.fasih;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The name of God after diacritization. {@link #fix} is the add-on's ar_g2p._fix_allah_diacritics (2.23) for the
 * Fasih voices and the diacritization screen. {@link #withDaggerAlif} is for the bundled Zayd voice and rewrites
 * only الله، لله، اللهم، والله، فالله، بالله، ولله، فلله, keeping the vowel the diacritizer put on the final ha.
 */
public final class AllahNameHelper {
    private static final char ALEF = 'ا';
    private static final char WASLA = 'ٱ';
    private static final char LAM = 'ل';
    private static final char HEH = 'ه';
    private static final char MEEM = 'م';
    private static final char FATHA = 'َ';
    private static final char DAMMA = 'ُ';
    private static final char KASRA = 'ِ';
    private static final char SHADDA = 'ّ';
    private static final char DAGGER = 'ٰ';

    /** An Arabic word with its marks and tatweel. */
    private static final Pattern WORD = Pattern.compile("[ء-يٱً-ْٰ]+");

    private AllahNameHelper() {
    }

    private static boolean isMark(char c) {
        return (c >= 'ً' && c <= 'ْ') || c == DAGGER || c == 'ـ';
    }

    /**
     * Puts the right marks on every whole-word form of the name of God: Fasih for NVDA 2.23's
     * ar_g2p._fix_allah_diacritics. Only the name's own marks are set (no vowel on the alif and the first lam,
     * shadda and fatha on the second lam); a prefix keeps the vowel written on it or gets its usual one; the case
     * ending written on the ha is kept. Covers [و ف] [أ] [ب ت ك] + الله (and اللهم), [و ف] + لله, and يا + (ا)لله.
     * After a prefix the alif is written as a wasla, which the voices' rules drop after any prefixes.
     * Unlike the add-on, a word that already has its wasla (ٱللَّه in Qur'anic text, or this method's own result)
     * is read as one word (the add-on splits it at the wasla and turns the rest into لِلَّه), and the li- of
     * لِلَّه، وَلِلَّه، فَلِلَّه always gets its kasra, as Fasih for Android 1.1 (46) gave it.
     */
    public static String fix(String text) {
        if (text == null || text.indexOf(LAM) < 0 || text.indexOf(HEH) < 0) {
            return text;
        }
        Matcher m = RUN.matcher(text);
        StringBuilder out = null;
        int last = 0;
        while (m.find()) {
            String word = m.group();
            String fixed;
            try {
                fixed = fixWord223(word);
            } catch (RuntimeException e) {
                fixed = null;
            }
            if (fixed != null && !fixed.equals(word)) {
                if (out == null) {
                    out = new StringBuilder(text.length() + 8);
                }
                out.append(text, last, m.start()).append(fixed);
                last = m.end();
            }
        }
        if (out == null) {
            return text;
        }
        return out.append(text, last, text.length()).toString();
    }

    /** ء to ي, the marks, tatweel and (unlike the add-on) the wasla: what the add-on takes as one word. */
    private static final Pattern RUN = Pattern.compile("[ء-يً-ْٰٱ]+");
    /** The add-on's skeletons: [wa|fa]? [a]? [bi|ta|ka]? + allah (+ m) ; [wa|fa]? + li + llah ; ya + (a)llah. */
    private static final Pattern CORE = Pattern.compile("^((?:[وف])?(?:أ)?(?:[بتك])?)(الله)(م?)$"
            + "|^((?:[وف])?ل)(له)$|^(يا)(ا?لله)$");
    private static final String MARKS_223 = "ًٌٍَُِّْٰ";

    /** The usual vowel of a prefix, when none is written. */
    private static String prefixVowel(char c) {
        switch (c) {
            case 'و': case 'ف': case 'ت': case 'ك': case 'أ':
                return String.valueOf(FATHA);
            case 'ب': case 'ل':
                return String.valueOf(KASRA);
            default:
                return "";
        }
    }

    /** One word as the add-on 2.23 writes it, or null when it is not a form of the name. */
    static String fixWord223(String tok) {
        StringBuilder letters = new StringBuilder();
        java.util.List<String> marks = new java.util.ArrayList<>();
        for (int i = 0; i < tok.length(); i++) {
            char ch = tok.charAt(i);
            if (MARKS_223.indexOf(ch) >= 0) {
                if (letters.length() > 0) {
                    int k = marks.size() - 1;
                    marks.set(k, marks.get(k) + ch);
                }
            } else if (ch != 'ـ') {
                letters.append(ch);
                marks.add("");
            }
        }
        String original = letters.toString();
        String sk = original.replace(WASLA, ALEF);
        Matcher c = CORE.matcher(sk);
        if (!c.matches()) {
            return null;
        }
        String pre, name, mim;
        if (c.group(2) != null) {
            pre = c.group(1);
            name = c.group(2);
            mim = c.group(3);
        } else if (c.group(5) != null) {
            pre = c.group(4);
            name = c.group(5);
            mim = "";
        } else {
            pre = c.group(6);
            name = c.group(7);
            mim = "";
        }
        if (original.substring(0, pre.length()).indexOf(WASLA) >= 0) {
            return null; // a wasla among the prefixes: no form of the name
        }
        StringBuilder out = new StringBuilder(tok.length() + 6);
        boolean ya = "يا".equals(pre);
        boolean lillah = c.group(5) != null;
        for (int i = 0; i < pre.length(); i++) {
            char ch = pre.charAt(i);
            String mk = marks.get(i).isEmpty() ? prefixVowel(ch) : marks.get(i);
            if (ya) {
                mk = i == 0 && !marks.get(i).isEmpty() ? marks.get(i) : (i == 0 ? String.valueOf(FATHA) : "");
            } else if (lillah && i == pre.length() - 1) {
                mk = String.valueOf(KASRA); // the li- of لِلَّه always has its kasra (the diacritizer sometimes gives it a fatha)
            }
            out.append(ch).append(mk);
        }
        int n0 = pre.length();
        int nl = name.length();
        String end = mim.isEmpty() ? marks.get(n0 + nl - 1) : "";
        end = end.replace(String.valueOf(SHADDA), "").replace("ْ", ""); // no shadda or sukun on the ha
        if (n0 > 0 && pre.charAt(n0 - 1) == 'ب' && (end.equals(String.valueOf(DAMMA)) || end.equals(String.valueOf(FATHA)))) {
            end = String.valueOf(KASRA);        // after ب it is always genitive: «أبالله عليك» was given a damma
        }
        if (nl == 4) {
            // after a prefix the alif is a wasla; an alif written as a wasla stays one
            char first = !pre.isEmpty() || original.charAt(n0) == WASLA ? WASLA : name.charAt(0);
            out.append(first).append(name.charAt(1));
        } else if (ya && nl == 3) {
            out.append(name.charAt(0));          // «يالله»: the first lam, with no vowel (يَاللَّه)
        }
        String dag = marks.get(n0 + nl - 2).indexOf(DAGGER) >= 0 ? String.valueOf(DAGGER) : "";
        out.append(name.charAt(nl - 2)).append(SHADDA).append(FATHA).append(dag);
        if (!mim.isEmpty()) {
            out.append(name.charAt(nl - 1)).append(DAMMA).append(MEEM).append(SHADDA).append(FATHA);
        } else {
            out.append(name.charAt(nl - 1)).append(end);
        }
        return out.toString();
    }

    /**
     * For the bundled Zayd voice: its rules read a long aa only from a written alif, so the name gets a
     * dagger alif ("اللَّٰه"), which Zayd reads as the long aa of "قال".
     */
    public static String withDaggerAlif(String text) {
        return rewrite(text, true);
    }

    private static String rewrite(String text, boolean dagger) {
        if (text == null || text.indexOf(LAM) < 0 || text.indexOf(HEH) < 0) {
            return text;
        }
        Matcher m = WORD.matcher(text);
        StringBuilder out = null;
        int last = 0;
        while (m.find()) {
            String word = m.group();
            String fixed = fixWord(word, dagger);
            if (fixed != null && !fixed.equals(word)) {
                if (out == null) {
                    out = new StringBuilder(text.length() + 8);
                }
                out.append(text, last, m.start()).append(fixed);
                last = m.end();
            }
        }
        if (out == null) {
            return text;
        }
        return out.append(text, last, text.length()).toString();
    }

    /** The word rewritten, or null when it is not a form of the name. */
    static String fixWord(String word, boolean dagger) {
        // letters, and the marks that follow each one
        StringBuilder letters = new StringBuilder();
        java.util.List<String> marks = new java.util.ArrayList<>();
        for (int i = 0; i < word.length(); i++) {
            char c = word.charAt(i);
            if (isMark(c)) {
                if (marks.isEmpty()) {
                    return null; // a mark before any letter: leave it alone
                }
                int k = marks.size() - 1;
                marks.set(k, marks.get(k) + c);
            } else {
                letters.append(c);
                marks.add("");
            }
        }
        String s = letters.toString();
        int n = s.length();
        boolean allahumma = n >= 5 && s.endsWith("للهم");
        int core = allahumma ? n - 4 : n - 3; // index of the first lam of "لله"
        if (core < 0 || !s.startsWith("لله", core) || n - core != (allahumma ? 4 : 3)) {
            return null;
        }
        // What comes before the lam-lam-ha: an article alif (else it is li-), and at most one prefix.
        String head = s.substring(0, core);
        boolean article = head.endsWith(String.valueOf(ALEF)) || head.endsWith(String.valueOf(WASLA));
        String prefixes = article ? head.substring(0, head.length() - 1) : head;
        if (allahumma && !(article && prefixes.isEmpty())) {
            return null; // only اللهم itself
        }
        if (!article && !(prefixes.isEmpty() || prefixes.length() == 1 && "وف".indexOf(prefixes.charAt(0)) >= 0)) {
            return null; // لله، ولله، فلله
        }
        if (prefixes.length() > 1 || !validPrefixes(prefixes, article)) {
            return null;
        }
        StringBuilder w = new StringBuilder(word.length() + 4);
        for (int i = 0; i < prefixes.length(); i++) {
            char p = prefixes.charAt(i);
            w.append(p).append(p == 'ب' ? KASRA : FATHA);
        }
        if (article) {
            w.append(head.charAt(head.length() - 1)); // the alif, without marks (it is not pronounced mid-phrase)
            w.append(LAM);                             // the lam of the article, assimilated
        } else {
            w.append(LAM).append(KASRA);               // li-
        }
        w.append(LAM).append(SHADDA).append(FATHA);
        if (dagger) {
            w.append(DAGGER);
        }
        w.append(HEH);
        if (allahumma) {
            w.append(DAMMA).append(MEEM).append(SHADDA).append(FATHA);
        } else {
            w.append(caseVowel(marks.get(core + 2)));
        }
        return w.toString();
    }

    /** و ف ب before الله; و ف before لله. */
    private static boolean validPrefixes(String prefixes, boolean article) {
        return prefixes.isEmpty() || prefixes.length() == 1
                && (article ? "وفب" : "وف").indexOf(prefixes.charAt(0)) >= 0;
    }

    /** The one short vowel the diacritizer put on the final ha, if any. */
    private static String caseVowel(String marks) {
        for (int i = 0; i < marks.length(); i++) {
            char c = marks.charAt(i);
            if (c == FATHA || c == DAMMA || c == KASRA) {
                return String.valueOf(c);
            }
        }
        return "";
    }
}
