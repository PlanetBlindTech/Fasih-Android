package org.pbt.fasih;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The text work of the "Diacritize Arabic text" screen, as the add-on's Tools > Fasih > Diacritize text does it
 * (globalPlugins/fasihVoices.py DiacritizeDialog with ar_tashkeel.diacritize_strict):
 * the text is cut into paragraphs and sentences of at most 1500 characters, each piece is split into Arabic and
 * other runs, every Arabic run is diacritized as a whole with the model chosen on the screen (no other model in its
 * place), the writer's own marks are kept, and the add-on's corrections are applied, ending with the correct
 * vowelling of الله and the removal of impossible shaddas. Everything that is not Arabic is given back exactly.
 * Unlike the add-on, brackets and leading-zero numbers are left as written: they are text, not marks.
 */
final class DiacritizeTextHelper {

    static final int MODE_FULL = 0;
    static final int MODE_PARTIAL = 1;
    static final int MODE_ENDINGS = 2;
    static final int MODE_SUKOON = 3;

    private static final int PIECE_LIMIT = 1500;
    private static final Pattern MARKS = Pattern.compile("[\u064B-\u0652\u0670]");
    private static final Pattern HAS_ARABIC_LETTER = Pattern.compile("[\u0621-\u064A]");
    private static final String MARK_CHARS = "\u064B\u064C\u064D\u064E\u064F\u0650\u0651\u0652\u0670";
    private static final char SHADDA = '\u0651';
    private static final char SUKOON = '\u0652';
    private static final char TANWEEN_FATH = '\u064B';

    private DiacritizeTextHelper() {
    }

    /** The diacritized text, or null when {@code cancel} was set. */
    static String diacritize(ArabicDiacritizer diacritizer, String text, int mode, AtomicBoolean cancel) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        if (mode == MODE_FULL) {
            text = MARKS.matcher(text).replaceAll("");      // from scratch: the marks already there are dropped
        }
        StringBuilder out = new StringBuilder(text.length() * 2);
        for (String piece : splitForProgress(text)) {
            if (cancel != null && cancel.get()) {
                return null;
            }
            if (HAS_ARABIC_LETTER.matcher(piece).find()) {
                String d = diacritizeStrict(diacritizer, piece);
                out.append(d != null && !d.trim().isEmpty() ? d : piece);
            } else {
                out.append(piece);
            }
        }
        String result = out.toString();
        if (mode == MODE_ENDINGS) {
            result = onlyLastLetters(result, writtenWords(text, result));
        } else if (mode == MODE_SUKOON) {
            result = sukoonEndings(result, writtenWords(text, result));
        }
        return result;
    }

    /**
     * For each Arabic word of {@code result}, the same word as the person gave it: these two types leave
     * the marks that the person wrote inside the words alone. Null when the two texts do not have the same words.
     */
    private static List<String> writtenWords(String text, String result) {
        if (!MARKS.matcher(text).find()) {
            return null;
        }
        List<String> words = new ArrayList<>();
        Matcher m = ARABIC_WORD.matcher(text);
        while (m.find()) {
            words.add(m.group());
        }
        int n = 0;
        m = ARABIC_WORD.matcher(result);
        while (m.find()) {
            if (n >= words.size() || !TinyArabic.skeleton(words.get(n)).equals(TinyArabic.skeleton(m.group()))) {
                return null;
            }
            n++;
        }
        return n == words.size() ? words : null;
    }

    /** The letters of {@code w}, each with its marks after it. */
    private static List<String> letters(String w) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < w.length(); i++) {
            if (MARK_CHARS.indexOf(w.charAt(i)) >= 0 && !out.isEmpty()) {
                out.set(out.size() - 1, out.get(out.size() - 1) + w.charAt(i));
            } else {
                out.add(w.substring(i, i + 1));
            }
        }
        return out;
    }

    /** fasihVoices._split_for_progress: paragraphs, and sentences inside long ones; joined they give the text back. */
    static List<String> splitForProgress(String text) {
        List<String> pieces = new ArrayList<>();
        for (String para : text.split("(?<=\n)")) {
            if (para.length() <= PIECE_LIMIT) {
                if (!para.isEmpty()) {
                    pieces.add(para);
                }
                continue;
            }
            StringBuilder cur = new StringBuilder();
            for (String sent : para.split("(?<=[.!?\u061F\u061B:\u06D4])(?=\\s)")) {
                if (cur.length() > 0 && cur.length() + sent.length() > PIECE_LIMIT) {
                    pieces.add(cur.toString());
                    cur.setLength(0);
                }
                cur.append(sent);
            }
            if (cur.length() > 0) {
                pieces.add(cur.toString());
            }
        }
        return pieces;
    }

    private static boolean isArabicChar(char ch) {
        return (ch >= '\u0600' && ch <= '\u06FF') || (ch >= '\u0750' && ch <= '\u077F')
                || (ch >= '\uFB50' && ch <= '\uFDFF') || (ch >= '\uFE70' && ch <= '\uFEFF');
    }

    /** ar_tashkeel._diacritize_strict_raw + apply_post_diacritization_fixes (without the bracket change). */
    static String diacritizeStrict(ArabicDiacritizer diacritizer, String text) {
        // A single letter is left as written: with no context a model invents a random mark.
        int letters = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '\u0621' && c <= '\u064A') {
                letters++;
            }
        }
        if (letters <= 1 && text.trim().length() <= 1) {
            return text;
        }
        // Runs of Arabic and of other letters; spaces, punctuation and digits stay in the run they are in.
        List<String> runs = new ArrayList<>();
        List<Boolean> arabic = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        Boolean curAr = null;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            int type = Character.getType(ch);
            boolean mark = type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                    || type == Character.ENCLOSING_MARK;
            if (!Character.isLetter(ch) && !mark) {
                cur.append(ch);
                continue;
            }
            boolean a = isArabicChar(ch);
            if (curAr == null) {
                curAr = a;
                cur.append(ch);
            } else if (a == curAr) {
                cur.append(ch);
            } else {
                runs.add(cur.toString());
                arabic.add(curAr);
                cur.setLength(0);
                cur.append(ch);
                curAr = a;
            }
        }
        if (cur.length() > 0) {
            runs.add(cur.toString());
            arabic.add(curAr != null && curAr);
        }
        StringBuilder out = new StringBuilder(text.length() * 2);
        for (int i = 0; i < runs.size(); i++) {
            String run = runs.get(i);
            if (!arabic.get(i) || run.trim().isEmpty()) {
                out.append(run);
                continue;
            }
            // the spaces around the run are given back as they were (the diacritization steps trim them)
            int a = 0;
            int b = run.length();
            while (a < b && Character.isWhitespace(run.charAt(a))) {
                a++;
            }
            while (b > a && Character.isWhitespace(run.charAt(b - 1))) {
                b--;
            }
            String core = run.substring(a, b);
            String d = null;
            try {
                d = FasihPrepHelper.diacritizeChunkCore(diacritizer, core);
            } catch (Throwable t) {
                android.util.Log.w("Fasih.DiacritizeTextHelper", "A part was not diacritized", t);
            }
            out.append(run, 0, a).append(d != null && !d.trim().isEmpty() ? d.trim() : core).append(run, b, run.length());
        }
        return fixInvalidShadda(fixAllahDiacritics(out.toString()));
    }

    // ar_g2p post-diacritization fixes

    /** ar_g2p._fix_allah_diacritics (2.23): the same correction the voices get. */
    static String fixAllahDiacritics(String text) {
        return AllahNameHelper.fix(text);
    }

    /** ar_g2p._fix_invalid_shadda: a shadda on a long-vowel alif, on nothing or doubled is removed. */
    static String fixInvalidShadda(String text) {
        if (text.indexOf(SHADDA) < 0) {
            return text;
        }
        String harakat = "\u064B\u064C\u064D\u064E\u064F\u0650\u0652\u0670";
        String alifMadd = "\u0627\u0622\u0649";
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == SHADDA) {
                int j = out.length() - 1;
                while (j >= 0 && harakat.indexOf(out.charAt(j)) >= 0) {
                    j--;
                }
                char base = j >= 0 ? out.charAt(j) : 0;
                if (base == 0 || Character.isWhitespace(base) || alifMadd.indexOf(base) >= 0 || base == SHADDA) {
                    continue;
                }
            }
            out.append(ch);
        }
        return out.toString();
    }

    // the screen's other two types

    private static final Pattern ARABIC_WORD = Pattern.compile("[\u0621-\u064A\u0671\u064B-\u0652\u0670]+");

    /** The base letter positions of {@code w} (anything that is not a mark). */
    private static int lastLetter(String w) {
        for (int i = w.length() - 1; i >= 0; i--) {
            if (MARK_CHARS.indexOf(w.charAt(i)) < 0) {
                return i;
            }
        }
        return -1;
    }

    /** "Diacritize word endings": every word keeps only the marks of its last letter, and those the person had written. */
    static String onlyLastLetters(String text) {
        return onlyLastLetters(text, null);
    }

    private static String onlyLastLetters(String text, List<String> written) {
        int k = 0;
        Matcher m = ARABIC_WORD.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String w = m.group();
            String mine = written == null ? null : written.get(k++);
            boolean marked = mine != null && MARKS.matcher(mine).find();
            w = marked ? TinyArabic.own(mine, w) : w;
            int last = lastLetter(w);
            if (last < 0) {
                m.appendReplacement(sb, Matcher.quoteReplacement(w));
                continue;
            }
            // with an alif (or alif maqsura) after a tanween fath, that tanween belongs to the ending: كتابًا
            int keepFrom = last;
            char lastCh = w.charAt(last);
            if ((lastCh == '\u0627' || lastCh == '\u0649') && last > 0 && w.charAt(last - 1) == TANWEEN_FATH) {
                int prev = last - 1;
                while (prev >= 0 && MARK_CHARS.indexOf(w.charAt(prev)) >= 0) {
                    prev--;
                }
                keepFrom = Math.max(0, prev);
            }
            StringBuilder o = new StringBuilder(w.length());
            for (int i = 0; i < w.length(); i++) {
                char c = w.charAt(i);
                if (i < keepFrom && MARK_CHARS.indexOf(c) >= 0) {
                    continue;
                }
                o.append(c);
            }
            if (marked) {
                List<String> a = letters(mine);
                List<String> b = letters(o.toString());
                if (a.size() == b.size()) {
                    o.setLength(0);
                    for (int i = 0; i < b.size(); i++) {
                        o.append(b.get(i).length() > 1 ? b.get(i) : b.get(i) + a.get(i).substring(1));
                    }
                }
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(o.toString()));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /**
     * "Sukoon on word endings": everything diacritized, and the end of every word read as at a pause, as the app's
     * own pausal ending does it (AddonText.waqfWord: كتابًا to كتابَا, مدرسةٌ to مدرسة, حقٌّ to حقّ); where that
     * leaves a consonant bare, it gets a visible sukoon. That is what the
     * person asked for here, so it goes for the endings they wrote too; their marks inside the words stay.
     */
    static String sukoonEndings(String text) {
        return sukoonEndings(text, null);
    }

    private static String sukoonEndings(String text, List<String> written) {
        int k = 0;
        Matcher m = ARABIC_WORD.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String w = m.group();
            String mine = written == null ? null : written.get(k++);
            if (mine != null && MARKS.matcher(mine).find()) {
                w = TinyArabic.own(mine, w);
            }
            String p = AddonText.waqfWord(w);
            if (!p.equals(w) && !p.isEmpty()) {
                char end = p.charAt(p.length() - 1);
                boolean consonant = end >= '\u0621' && end <= '\u064A' && "\u0627\u0649\u0629\u0622".indexOf(end) < 0;
                if (consonant) {
                    p = p + SUKOON;
                }
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(p));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
