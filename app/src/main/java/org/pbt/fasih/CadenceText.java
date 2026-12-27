package org.pbt.fasih;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Arabic text Cadence Pulse reads (Fasih 2.21, cadence.py fix_text). Cadence says every written letter, and each
 * silent letter adds about 150 ms of sound, so the text Fasih has prepared is turned into the letters it says as
 * written: silent alifs dropped, hidden long vowels written (هذا، ذلك، لكن، الرحمن، الله...), the name of God with its
 * long a, and hamzat al-wasl said only at the start of speech.
 */
final class CadenceText {
    private static final String HARAKAT = "\u064B\u064C\u064D\u064E\u064F\u0650\u0651\u0652\u0670";
    private static final String P = "[.,!?\u060C\u061B\u061F;:]";
    private static final String PREFIX = "\u0648\u0641\u0628\u0643\u0644";

    private static final Pattern SHADDA_FIRST = Pattern.compile("([\u064B-\u0650])\u0651");
    private static final Pattern WAW_ALIF = Pattern.compile("\u064F\u0648\u0652?\u0627(?=$|\\s|" + P + ")", UnicodeRegex.FLAG);
    private static final Pattern AN_AT_PAUSE = Pattern.compile("(?:\u064B\u0627|\u0627\u064B)(?=$|" + P + ")");
    private static final Pattern ANY_PAUSE = Pattern.compile("(?:\u064B\u0649|\u0649\u064B)(?=$|" + P + ")");
    private static final Pattern TOKEN = Pattern.compile("^(" + P + "*)(.*?)(" + P + "*)$", Pattern.DOTALL);
    private static final Pattern SPACE = Pattern.compile("\\s+", UnicodeRegex.FLAG);
    private static final Pattern ALLAH = Pattern.compile(
            "^([\u0648\u0641\u062A\u0628][\u064E\u0650]?)?(\u0644\u0650?)?[\u0671\u0627]?\u0644\u0644?[\u064E\u0651\u0670]*\u0627?\u0647([\u064B-\u0652]*)$");
    private static final Pattern LAKIN = Pattern.compile(
            "^([\u0648\u0641][" + HARAKAT + "]*)?(\u0644)[" + HARAKAT + "]*(\u0643.*)$", Pattern.DOTALL);
    private static final Pattern LETTER_MARKS = Pattern.compile("([^" + HARAKAT + "])([" + HARAKAT + "]*)");
    private static final Pattern ENDING = Pattern.compile("[\u064B-\u0650]+$");

    /** Words whose written form hides a long vowel; key: the bare letters, value: the word as said. */
    private static final Map<String, String> SAID = new HashMap<>();

    static {
            SAID.put("\u0647\u0630\u0627", "\u0647\u064E\u0627\u0630\u064E\u0627"); // هذا
            SAID.put("\u0647\u0630", "\u0647\u064E\u0627\u0630\u064E"); // هذ
            SAID.put("\u0647\u0630\u0647", "\u0647\u064E\u0627\u0630\u0650\u0647\u0650"); // هذه
            SAID.put("\u0647\u0630\u0627\u0646", "\u0647\u064E\u0627\u0630\u064E\u0627\u0646\u0650"); // هذان
            SAID.put("\u0647\u0630\u064A\u0646", "\u0647\u064E\u0627\u0630\u064E\u064A\u0652\u0646\u0650"); // هذين
            SAID.put("\u0647\u0624\u0644\u0627\u0621", "\u0647\u064E\u0627\u0624\u064F\u0644\u064E\u0627\u0621\u0650"); // هؤلاء
            SAID.put("\u0630\u0644\u0643", "\u0630\u064E\u0627\u0644\u0650\u0643\u064E"); // ذلك
            SAID.put("\u0630\u0644\u0643\u0645", "\u0630\u064E\u0627\u0644\u0650\u0643\u064F\u0645\u0652"); // ذلكم
            SAID.put("\u0630\u0644\u0643\u0645\u0627", "\u0630\u064E\u0627\u0644\u0650\u0643\u064F\u0645\u064E\u0627"); // ذلكما
            SAID.put("\u0623\u0648\u0644\u0626\u0643", "\u0623\u064F\u0644\u064E\u0627\u0626\u0650\u0643\u064E"); // أولئك
            SAID.put("\u0623\u0648\u0644\u0648", "\u0623\u064F\u0644\u064F\u0648"); // أولو
            SAID.put("\u0623\u0648\u0644\u064A", "\u0623\u064F\u0644\u0650\u064A"); // أولي
            SAID.put("\u0627\u0644\u0631\u062D\u0645\u0646", "\u0627\u0644\u0631\u0651\u064E\u062D\u0652\u0645\u064E\u0627\u0646\u0650"); // الرحمن
            SAID.put("\u0631\u062D\u0645\u0646", "\u0631\u064E\u062D\u0652\u0645\u064E\u0627\u0646\u064F"); // رحمن
            SAID.put("\u0625\u0644\u0647", "\u0625\u0650\u0644\u064E\u0627\u0647\u064C"); // إله
            SAID.put("\u0627\u0644\u0625\u0644\u0647", "\u0627\u0644\u0652\u0625\u0650\u0644\u064E\u0627\u0647\u064F"); // الإله
            SAID.put("\u0627\u0644\u0644\u0647\u0645", "\u0627\u0644\u0644\u0651\u064E\u0627\u0647\u064F\u0645\u0651\u064E"); // اللهم
            SAID.put("\u0637\u0647", "\u0637\u064E\u0627\u0647\u064E\u0627"); // طه
            SAID.put("\u062F\u0627\u0648\u062F", "\u062F\u064E\u0627\u0648\u064F\u0648\u062F\u064F"); // داود
            SAID.put("\u0639\u0645\u0631\u0648", "\u0639\u064E\u0645\u0652\u0631\u064C"); // عمرو
            SAID.put("\u0645\u0627\u0626\u0629", "\u0645\u0650\u0626\u064E\u0629\u064C"); // مائة
    }

    private CadenceText() {
    }

    private static boolean isBlank(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isWhitespace(s.charAt(i)) && !Character.isSpaceChar(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isHaraka(char c) {
        return HARAKAT.indexOf(c) >= 0;
    }

    private static String bare(String w) {
        StringBuilder b = new StringBuilder(w.length());
        for (int i = 0; i < w.length(); i++) {
            char c = w.charAt(i);
            if (!isHaraka(c)) {
                b.append(c == '\u0671' ? '\u0627' : c);
            }
        }
        return b.toString();
    }

    /** The name of God in any written form, in a spelling that keeps its prefix and its long a. */
    private static String allah(String word, boolean first) {
        Matcher m = ALLAH.matcher(word);
        if (!m.find()) {
            return word;
        }
        String pre = m.group(1) == null ? "" : m.group(1);
        String lam = m.group(2);
        String end = m.group(3);
        String core = word.substring(pre.length() + (lam == null ? 0 : lam.length()));
        if (lam == null && !core.contains("\u0644\u0644")) {
            return word;
        }
        if (lam != null) {
            return pre + "\u0644\u0650\u0644\u0651\u064E\u0627\u0647" + end;
        }
        if (!pre.isEmpty()) {
            return pre + "\u0644\u0644\u0651\u064E\u0627\u0647" + end;
        }
        return (first ? "\u0623\u064E" : "\u0671") + "\u0644\u0644\u0651\u064E\u0627\u0647" + end;
    }

    /** A word from SAID, with up to two one-letter prefixes, as it is said; else the word unchanged. */
    private static String said(String w, boolean pause) {
        String bare = bare(w);
        if (bare.equals("\u0623\u0648\u0644\u0648") && w.startsWith("\u0623\u064E\u0648\u064E")) {
            return w;                                       // أَوَلَوْ, "even if", is not أُولُو
        }
        String hit = SAID.get(bare);
        String pre = "";
        int k = 0;
        for (int nPre = 1; nPre <= 2; nPre++) {
            if (hit != null || bare.length() <= nPre + 1 || PREFIX.indexOf(bare.charAt(nPre - 1)) < 0) {
                break;
            }
            k++;
            while (k < w.length() && isHaraka(w.charAt(k))) {
                k++;
            }
            hit = SAID.get(bare.substring(nPre));
            if (hit != null) {
                StringBuilder p = new StringBuilder();
                Matcher lm = LETTER_MARKS.matcher(w.substring(0, Math.min(k, w.length())));
                while (lm.find()) {
                    String ch = lm.group(1);
                    String rest = lm.group(2);
                    p.append(ch).append(!rest.isEmpty() ? rest : ("\u0628\u0644".contains(ch) ? "\u0650" : "\u064E"));
                }
                pre = p.toString();
            }
        }
        if (hit == null) {
            Matcher m = LAKIN.matcher(w);
            if (m.find() && bare(m.group(3)).startsWith("\u0643\u0646")) {
                return (m.group(1) == null ? "" : m.group(1)) + "\u0644\u064E\u0627" + m.group(3);
            }
            return w;
        }
        String out = pre + hit;
        if (pause && !hit.endsWith("\u0627")) {
            out = ENDING.matcher(out).replaceFirst("");
        }
        return out;
    }

    /** Fasih's prepared Arabic text, as Cadence Pulse should read it. */
    static String fix(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String t = SHADDA_FIRST.matcher(text).replaceAll("\u0651$1");
        t = WAW_ALIF.matcher(t).replaceAll("\u064F\u0648");
        t = AN_AT_PAUSE.matcher(t).replaceAll("\u064E\u0627");
        t = t.replace("\u064B\u0627", "\u064B").replace("\u0627\u064B", "\u064B");
        t = ANY_PAUSE.matcher(t).replaceAll("\u064E\u0649");
        t = t.replace("\u064B\u0649", "\u064B").replace("\u0649\u064B", "\u064B");
        java.util.List<String> toks = new java.util.ArrayList<>();
        Matcher sm = SPACE.matcher(t);
        int pos = 0;
        while (sm.find()) {
            toks.add(t.substring(pos, sm.start()));
            toks.add(sm.group());
            pos = sm.end();
        }
        toks.add(t.substring(pos));
        int lastWord = -1;
        for (int k = 0; k < toks.size(); k++) {
            if (!isBlank(toks.get(k))) {
                lastWord = k;
            }
        }
        StringBuilder out = new StringBuilder(t.length() + 16);
        boolean first = true;
        for (int k = 0; k < toks.size(); k++) {
            String tok = toks.get(k);
            if (isBlank(tok)) {
                out.append(tok);
                continue;
            }
            Matcher m = TOKEN.matcher(tok);
            if (!m.find()) {
                out.append(tok);
                continue;
            }
            String a = m.group(1);
            String w = m.group(2);
            String z = m.group(3);
            if (!a.isEmpty()) {
                first = true;
            }
            boolean pause = !z.isEmpty() || k == lastWord;
            w = allah(w, first);
            w = said(w, pause);
            if (first && w.length() > 2 && (w.charAt(0) == '\u0671' || w.charAt(0) == '\u0627')) {
                if (w.charAt(1) == '\u0644') {
                    w = "\u0623\u064E" + w.substring(1);
                } else if (w.charAt(1) == '\u064F') {
                    w = "\u0623" + w.substring(1);              // اُنْظُرْ: أُنْظُرْ
                } else if (w.charAt(2) == '\u0652' || w.charAt(2) == '\u0651') {
                    w = "\u0625\u0650" + w.substring(1);
                }
            }
            out.append(a).append(w.replace('\u0671', '\u0627')).append(z);
            first = !z.isEmpty();
        }
        return out.toString();
    }
}
