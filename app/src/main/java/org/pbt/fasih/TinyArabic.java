package org.pbt.fasih;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Arabic for the Tiny Voca voices: the text as Fasih prepared it (diacritized, its ends as at a pause) -> the sounds and the
 * stress these models read. Formal Arabic is said as it is written. The voices that speak a dialect read by the dialect's
 * own rules, words and endings. After Riad Assoum's tinyvoca_text.py (GPL 3), where the rules and their sources are told.
 */
final class TinyArabic {
    /** A word's sounds, or a mark (then {@code mark} is not 0). */
    static final class Piece {
        final char mark;
        final List<String> sounds;
        /** The place of the stressed sound, or -1. For words of other languages the stress of each sound is in {@link #levels}. */
        final int stress;
        final int[] levels;
        /** True when the sounds are symbols of the model already. */
        final boolean symbols;

        Piece(char mark) {
            this.mark = mark;
            sounds = Collections.emptyList();
            stress = -1;
            levels = null;
            symbols = false;
        }

        Piece(List<String> sounds, int stress) {
            mark = 0;
            this.sounds = sounds;
            this.stress = stress;
            levels = null;
            symbols = false;
        }

        Piece(List<String> sounds, int[] levels, boolean symbols) {
            mark = 0;
            this.sounds = sounds;
            this.levels = levels;
            stress = -1;
            this.symbols = symbols;
        }

        /** The sounds from {@code from} to {@code to} as a piece of their own. */
        Piece part(int from, int to) {
            List<String> some = new ArrayList<>(sounds.subList(from, to));
            return levels != null ? new Piece(some, Arrays.copyOfRange(levels, from, Math.max(from, Math.min(to, levels.length))), symbols)
                    : new Piece(some, stress >= from && stress < to ? stress - from : -1);
        }

        int level(int i) {
            return levels != null ? levels[i] : i == stress ? 1 : 0;
        }

        /** True for a word of the Arabic rules, whose doubled sounds and back a are written as each model writes them. */
        boolean arabic() {
            return mark == 0 && levels == null;
        }
    }

    // The marks on a letter, in the order of their characters
    private static final int TAN_A = 1;
    private static final int TAN_U = 2;
    private static final int TAN_I = 4;
    private static final int FATHA = 8;
    private static final int DAMMA = 16;
    private static final int KASRA = 32;
    private static final int SHADDA = 64;
    private static final int SUKUN = 128;
    private static final int DAGGER = 256;
    private static final int SHORT = FATHA | DAMMA | KASRA;
    private static final int TANWEEN = TAN_A | TAN_U | TAN_I;
    private static final String MARKS = "\u064B\u064C\u064D\u064E\u064F\u0650\u0651\u0652\u0670";
    private static final String H = "\u064B-\u0652\u0670";
    /** After a word: the person vowelled it, and its last letter too. (Characters that no text has: Unicode keeps them for programs.) */
    static final char TYPED = '\uFDD0';
    static final char TYPED_END = '\uFDD1';

    private static final Map<Character, String> CONS = new HashMap<>();
    private static final Set<String> VOWELS = new HashSet<>(Arrays.asList("a", "i", "u", "aː", "iː", "uː", "e", "eː", "o", "oː", "ɑ", "ɑː"));
    private static final String SUN = "تثدذرزسشصضطظلن";
    private static final Map<String, Integer> HIDDEN = new HashMap<>();
    private static final Map<String, Integer> SILENT = new HashMap<>();

    static {
        String[] cons = ("ء ʔ أ ʔ إ ʔ ؤ ʔ ئ ʔ ب b ت t ث θ ج dʒ ح ħ خ x د d ذ ð ر r ز z س s ش ʃ ص sˤ ض dˤ ط tˤ ظ ðˤ ع ʕ غ ɣ ف f ق q ك k ل l م m ن n "
                + "ه h و w ي j ة t پ p ڤ v ڨ ɡ گ ɡ چ tʃ ژ ʒ ک k ی j ھ h ہ h").split(" ");
        for (int i = 0; i < cons.length; i += 2) {
            CONS.put(cons[i].charAt(0), cons[i + 1]);
        }
        // words said with a long a that is not written: the letter it follows, counted without marks and proclitics
        numbers(HIDDEN, "هذا 0 هذ 0 هذه 0 هذي 0 هذان 0 هذين 0 هؤلاء 0 هؤلا 0 هكذا 0 ههنا 0 هأنذا 0 ذلك 0 ذلكم 0 ذلكما 0 لكن 0 لكنه 0 لكنها 0 لكني 0 "
                + "لكنني 0 لكنهم 0 لكنك 0 لكننا 0 لكنا 0 لكنكم 0 لكنهما 0 أولئك 2 أولئكم 2 إله 1 إلهي 1 إلهنا 1 إلهك 1 إلهكم 1 إلههم 1 إلها 1 رحمن 2 "
                + "طه 0 إسحق 2 إبرهيم 2 إسمعيل 2");
        numbers(SILENT, "أولئك 1 أولئكم 1 أولو 1 أولي 1 أولات 1 عمرو 3 مائة 1 مائتان 1 مائتين 1");
    }

    private static void numbers(Map<String, Integer> to, String list) {
        String[] w = list.split(" ");
        for (int i = 0; i < w.length; i += 2) {
            to.put(w[i], Integer.parseInt(w[i + 1]));
        }
    }

    private static Set<String> words(String list) {
        return new HashSet<>(Arrays.asList(list.trim().split("\\s+")));
    }

    /** A letter with its marks. */
    private static final class Unit {
        char c;
        int m;

        Unit(char c, int m) {
            this.c = c;
            this.m = m;
        }
    }

    private TinyArabic() {
    }

    // ---- every way the marks are written

    private static final Map<Character, String> JOINED = new HashMap<>();
    private static final Map<Character, String> SAME = new HashMap<>();

    static {
        String[] joined = {"\uFC5E", "\u0651\u064C", "\uFC5F", "\u0651\u064D", "\uFC60", "\u0651\u064E", "\uFC61", "\u0651\u064F", "\uFC62", "\u0651\u0650",
                "\uFC63", "\u0651\u0670", "\uFCF2", "\u0651\u064E", "\uFCF3", "\u0651\u064F", "\uFCF4", "\u0651\u0650", "\uFD3C", "\u064B", "\uFD3D", "\u064B"};
        for (int i = 0; i < joined.length; i += 2) {
            JOINED.put(joined[i].charAt(0), joined[i + 1]);
        }
        String[] same = {"\u06E1", "\u0652", "\u06DF", "", "\u06E0", "", "\u08F0", "\u064B", "\u08F1", "\u064C", "\u08F2", "\u064D", "\u065E", "\u064E",
                "\u06E5", "\u0648", "\u06E6", "\u064A", "\u06E7", "\u064A", "ں", "ن", "ې", "ي", "ۍ", "ي", "ێ", "ي", "ۆ", "و"};
        for (int i = 0; i < same.length; i += 2) {
            SAME.put(same[i].charAt(0), same[i + 1]);
        }
    }

    private static final Pattern NOTHING = Pattern.compile("[\u0610-\u061A\u0653\u0658-\u065D\u065F\u06D6-\u06E4\u06E8-\u06ED\u08D3-\u08EF\u08F3-\u08FF"
            + "\u200B-\u200F\u202A-\u202E\u2060-\u2069\uFEFF\u00AD\u034F]");
    private static final Pattern HAMZA_ON_LINE = Pattern.compile("\u0640([" + H + "]*)[\u0654\u0655]([" + H + "]*)");
    private static final Pattern HAMZA_ABOVE = Pattern.compile("([اٱوىي])([" + H + "]+)\u0654");
    private static final Pattern HAMZA_BELOW = Pattern.compile("([اٱ])([" + H + "]+)\u0655");
    private static final Pattern LONG_I = Pattern.compile("([" + H + "]*)\u0656");
    private static final Pattern LONG_U = Pattern.compile("([" + H + "]*)\u0657");
    private static final Pattern SMALL_ALIF_ON_WAW = Pattern.compile("\u064E?و\u0670");
    private static final Pattern MADDA_AFTER_FATHA = Pattern.compile("\u064Eآ(?=ء|[^\u0621-\u0652]|$)");

    /** The marks written the one way the rules read, and nothing invisible inside a word. */
    static String clean(String text) {
        boolean plain = text.indexOf('\u0640') < 0 && !text.contains("\u064Eآ");
        for (int i = 0; plain && i < text.length(); i++) {
            plain = text.charAt(i) <= '\u0652';
        }
        if (plain) {
            return Normalizer.normalize(text, Normalizer.Form.NFC);
        }
        StringBuilder b = new StringBuilder(text.length() + 8);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            String j = JOINED.get(c);
            if (j != null) {
                b.append(j);
            } else if (c >= '\uFB50' && c <= '\uFDFF' || c >= '\uFE70' && c <= '\uFEFC') {
                b.append(Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFKC).trim());
            } else {
                b.append(c);
            }
        }
        String t = Normalizer.normalize(b, Normalizer.Form.NFC);
        t = HAMZA_ON_LINE.matcher(t).replaceAll("ئ$1$2");
        Matcher m = HAMZA_ABOVE.matcher(t);
        StringBuffer s = new StringBuffer();
        while (m.find()) {
            char c = m.group(1).charAt(0);
            m.appendReplacement(s, (c == 'ا' || c == 'ٱ' ? "أ" : c == 'و' ? "ؤ" : "ئ") + m.group(2));
        }
        t = m.appendTail(s).toString();
        t = HAMZA_BELOW.matcher(t).replaceAll("إ$2");
        t = t.replace('\u0654', 'ء').replace('\u0655', 'ء');
        t = LONG_I.matcher(t).replaceAll("\u0650ي");
        t = LONG_U.matcher(t).replaceAll("\u064Fو");
        b.setLength(0);
        for (int i = 0; i < t.length(); i++) {
            String j = SAME.get(t.charAt(i));
            if (j != null) {
                b.append(j);
            } else {
                b.append(t.charAt(i));
            }
        }
        t = NOTHING.matcher(b).replaceAll("").replace("\u0640", "");
        t = SMALL_ALIF_ON_WAW.matcher(t).replaceAll("\u064Eا");
        t = t.replace("ى\u0670", "ى");
        return MADDA_AFTER_FATHA.matcher(t).replaceAll("\u064Eا");
    }

    private static final Pattern WORD_WITH_MARKS = Pattern.compile("[\u0621-\u063A\u0641-\u064A\u0671][\u0621-\u063A\u0641-\u064A\u0671" + H + "]*");
    private static final Pattern MARK = Pattern.compile("[" + H + "]");

    /** A word without its marks and with its letters as people mix them up: أإآٱ as ا, ى as ي... */
    static String skeleton(String word) {
        return skel(MARK.matcher(word).replaceAll(""));
    }

    private static String skel(String bare) {
        StringBuilder b = new StringBuilder(bare.length());
        for (int i = 0; i < bare.length(); i++) {
            char c = bare.charAt(i);
            b.append(c == 'أ' || c == 'إ' || c == 'آ' || c == 'ٱ' ? 'ا' : c == 'ى' || c == 'ئ' ? 'ي' : c == 'ؤ' ? 'و' : c);
        }
        return b.toString();
    }

    private static void marks(StringBuilder b, int m) {
        for (int k = 0; k < 9; k++) {
            if ((m >> k & 1) != 0) {
                b.append(MARKS.charAt(k));
            }
        }
    }

    private static String write(List<Unit> units, boolean shaddaFirst) {
        StringBuilder b = new StringBuilder();
        for (Unit u : units) {
            b.append(u.c);
            if (shaddaFirst) {
                marks(b, u.m & SHADDA);
                marks(b, u.m & ~SHADDA);
            } else {
                marks(b, u.m);
            }
        }
        return b.toString();
    }

    /** The word as Fasih prepared it, with every mark the person typed in it. */
    private static String merge(String typed, String given, boolean pause, boolean tell) {
        List<Unit> t = letters(typed);
        List<Unit> g = letters(given);
        if (t.size() != g.size()) {
            return given;
        }
        int last = g.size() - 1;
        boolean end = false;
        for (int i = 0; i < t.size(); i++) {
            int a = t.get(i).m;
            if (a == 0) {
                continue;
            }
            int b = g.get(i).m;
            if (i == last && pause && (a & (SHORT | TAN_U | TAN_I)) != 0 && !AddonText.writerEnds(typed)) {
                a &= SHADDA;                               // the end of a phrase is said without its case ending, as everywhere
                if (a == 0) {
                    continue;
                }
            }
            if ((a & ~SHADDA) != 0) {
                boolean sun = i > 0 && g.get(i - 1).c == 'ل' && SUN.indexOf(t.get(i).c) >= 0;
                b = a | (sun && (b & SHADDA) != 0 ? SHADDA : 0);
            } else {
                b |= SHADDA;
            }
            g.set(i, new Unit(g.get(i).c, b));
            if ((a & ~SHADDA) != 0 && (i == last || i == last - 1 && (g.get(last).c == 'ا' || g.get(last).c == 'ى') && (a & TAN_A) != 0)) {
                end = true;
            }
        }
        return write(g, true) + (tell ? TYPED + (end ? String.valueOf(TYPED_END) : "") : "");
    }

    /**
     * {@code given} with the marks of {@code typed}, the same word, where it has others or none; the word itself when they
     * agree. An alif and its hamza keep their vowel, which their spelling says (أِ cannot be said), and a sukoon on the last
     * letter is not asked for: before «ال» it gives way.
     */
    static String own(String typed, String given) {
        List<Unit> t = letters(typed);
        List<Unit> g = letters(given);
        if (t.size() != g.size()) {
            return given;
        }
        boolean changed = false;
        for (int i = 0; i < t.size(); i++) {
            int a = t.get(i).m & (SHORT | TAN_A | TAN_U | TAN_I | SHADDA | (i < t.size() - 1 ? SUKUN : 0));
            int b = g.get(i).m;
            char c = g.get(i).c;
            if (a == 0 || c == 'ا' || c == 'أ' || c == 'إ' || c == 'آ' || c == 'ٱ' || c == 'ى' || (a & b) == a) {
                continue;
            }
            if ((a & SUKUN) != 0 && (b & (SHORT | TAN_A | TAN_U | TAN_I)) == 0) {
                continue;                                  // no vowel either: said the same
            }
            boolean sun = i > 0 && g.get(i - 1).c == 'ل' && SUN.indexOf(c) >= 0;
            // a shadda that the writer left out is not taken away: few write them all
            int own = (a & ~SHADDA) == 0 ? b | SHADDA : sun || (a & SUKUN) == 0 ? a | b & SHADDA : a;
            g.set(i, new Unit(c, own));
            changed = true;
        }
        return changed ? write(g, true) : given;
    }

    /** Which words that the person did not vowel lose the marks they were given: by the skeleton of the word. */
    interface Plain {
        boolean plain(String skeleton);
    }

    /** Fasih's prepared text, with the marks the person typed put back wherever they were changed or left out. */
    static String withTyped(String typed, String given, boolean pausal, Plain plain) {
        List<String> a = new ArrayList<>();
        List<String> keysA = new ArrayList<>();
        boolean any = false;
        Matcher m = WORD_WITH_MARKS.matcher(clean(typed));
        while (m.find()) {
            a.add(m.group());
            keysA.add(skeleton(m.group()));
            any |= MARK.matcher(m.group()).find();
        }
        if (!any && plain == null) {
            return given;
        }
        List<int[]> spans = new ArrayList<>();
        List<String> keysB = new ArrayList<>();
        m = WORD_WITH_MARKS.matcher(given);
        while (m.find()) {
            spans.add(new int[]{m.start(), m.end()});
            keysB.add(skeleton(m.group()));
        }
        int[] pair = new int[keysB.size()];
        Arrays.fill(pair, -1);
        if (any) {
            match(keysA, 0, keysA.size(), keysB, 0, keysB.size(), pair);
        }
        StringBuilder out = new StringBuilder(given.length() + 16);
        int pos = 0;
        for (int j = 0; j < pair.length; j++) {
            int from = spans.get(j)[0];
            int to = spans.get(j)[1];
            out.append(given, pos, from);
            String w = given.substring(from, to);
            String t = pair[j] >= 0 ? a.get(pair[j]) : "";
            if (plain != null && plain.plain(keysB.get(j))) {
                w = MARK.matcher(w).replaceAll("");
            }
            if (!t.isEmpty() && MARK.matcher(t).find()) {
                int next = to;
                while (next < given.length() && given.charAt(next) == ' ') {
                    next++;
                }
                w = merge(t, w, pausal && (next == given.length() || "،؛؟.,;:?!…\n".indexOf(given.charAt(next)) >= 0), plain != null);
            }
            out.append(w);
            pos = to;
        }
        return out.append(given, pos, given.length()).toString();
    }

    /**
     * Fasih's prepared text for a voice that finds the vowels itself: the words of the person's text as they typed them, with
     * no mark that is not theirs; the words that Fasih put there (of numbers, dates, abbreviations) as Fasih prepared them.
     */
    static String asTyped(String typed, String given, boolean pausal) {
        List<String> a = new ArrayList<>();
        List<String> keysA = new ArrayList<>();
        Matcher m = WORD_WITH_MARKS.matcher(clean(typed));
        while (m.find()) {
            a.add(m.group());
            keysA.add(skeleton(m.group()));
        }
        List<int[]> spans = new ArrayList<>();
        List<String> keysB = new ArrayList<>();
        m = WORD_WITH_MARKS.matcher(given);
        while (m.find()) {
            spans.add(new int[]{m.start(), m.end()});
            keysB.add(skeleton(m.group()));
        }
        int[] pair = new int[keysB.size()];
        Arrays.fill(pair, -1);
        match(keysA, 0, keysA.size(), keysB, 0, keysB.size(), pair);
        StringBuilder out = new StringBuilder(given.length() + 16);
        int pos = 0;
        for (int j = 0; j < pair.length; j++) {
            int from = spans.get(j)[0];
            int to = spans.get(j)[1];
            out.append(given, pos, from);
            pos = to;
            String w = given.substring(from, to);
            if (pair[j] >= 0) {
                String t = a.get(pair[j]);
                boolean vowelled = MARK.matcher(t).find();
                w = MARK.matcher(w).replaceAll("");
                if (t.indexOf('ٱ') < 0) {
                    w = w.replace('ٱ', 'ا');
                }
                if (vowelled) {
                    int next = to;
                    while (next < given.length() && given.charAt(next) == ' ') {
                        next++;
                    }
                    w = merge(t, w, pausal && (next == given.length() || "،؛؟.,;:?!…\n".indexOf(given.charAt(next)) >= 0), false);
                }
            }
            out.append(w);
        }
        return out.append(given, pos, given.length()).toString();
    }

    /** The words the two texts have in common, in order: the longest common run first, then what is on each side of it. */
    private static void match(List<String> a, int a1, int a2, List<String> b, int b1, int b2, int[] pair) {
        if (a1 >= a2 || b1 >= b2) {
            return;
        }
        int bestA = a1;
        int bestB = b1;
        int best = 0;
        int[] run = new int[b2 - b1 + 1];
        for (int i = a1; i < a2; i++) {
            int before = 0;
            for (int j = b1; j < b2; j++) {
                int was = run[j - b1 + 1];
                int now = a.get(i).equals(b.get(j)) ? before + 1 : 0;
                run[j - b1 + 1] = now;
                before = was;
                if (now > best) {
                    best = now;
                    bestA = i - now + 1;
                    bestB = j - now + 1;
                }
            }
        }
        if (best == 0) {
            return;
        }
        for (int k = 0; k < best; k++) {
            pair[bestB + k] = bestA + k;
        }
        match(a, a1, bestA, b, b1, bestB, pair);
        match(a, bestA + best, a2, b, bestB + best, b2, pair);
    }

    private static List<Unit> letters(String word) {
        List<Unit> out = new ArrayList<>(word.length());
        for (int i = 0; i < word.length(); i++) {
            char c = word.charAt(i);
            int k = MARKS.indexOf(c);
            if (k >= 0) {
                if (!out.isEmpty()) {
                    out.get(out.size() - 1).m |= 1 << k;
                }
            } else if (CONS.containsKey(c) || c == 'ا' || c == 'آ' || c == 'ٱ' || c == 'ى') {
                out.add(new Unit(c, 0));
            }
        }
        return out;
    }

    private static String bare(List<Unit> units, int from, int to) {
        StringBuilder b = new StringBuilder();
        for (int i = from; i < to && i < units.size(); i++) {
            b.append(units.get(i).c == 'ٱ' ? 'ا' : units.get(i).c);
        }
        return b.toString();
    }

    private static String bare(List<Unit> units) {
        return bare(units, 0, units.size());
    }

    private static String vowel(int m) {
        return (m & FATHA) != 0 ? "a" : (m & DAMMA) != 0 ? "u" : (m & KASRA) != 0 ? "i" : null;
    }

    private static String tanween(int m) {
        return (m & TAN_A) != 0 ? "a" : (m & TAN_U) != 0 ? "u" : (m & TAN_I) != 0 ? "i" : null;
    }

    private static boolean isAlif(char c) {
        return c == 'ا' || c == 'ٱ';
    }

    private static String last(List<String> l) {
        return l.isEmpty() ? "" : l.get(l.size() - 1);
    }

    private static final Pattern PROCLITICS = Pattern.compile("[وفأ]?[بكل]?(?:ال)?");

    /** A lam that belongs to the word, not the article: الْتَقَى. */
    private static boolean verbLam(List<Unit> u, int k) {
        return k + 1 < u.size() && (u.get(k).m & SUKUN) != 0 && SUN.indexOf(u.get(k + 1).c) >= 0 && u.get(k + 1).c != 'ل' && (u.get(k + 1).m & SHADDA) == 0;
    }

    /** One word as Fasih wrote it -> its sounds. initial: the first of a phrase, whose hamzat al-wasl is said. */
    static List<String> word(String word, boolean initial) {
        List<Unit> u = letters(word);
        List<String> out = new ArrayList<>();
        int n = u.size();
        if (n == 0) {
            return out;
        }
        String bare = bare(u);
        int hidden = -1;
        int silent = -1;
        for (int skip = 0; skip < Math.min(4, n); skip++) {
            if (skip > 0 && !PROCLITICS.matcher(bare.substring(0, skip)).matches()) {
                continue;
            }
            String rest = bare.substring(skip);
            if (hidden < 0 && HIDDEN.containsKey(rest)) {
                hidden = skip + HIDDEN.get(rest);
            }
            if (silent < 0 && SILENT.containsKey(rest)) {
                silent = skip + SILENT.get(rest);
            }
        }
        int i = 0;
        boolean article;
        char c0 = u.get(0).c;
        if (isAlif(c0) && n == 1) {
            String v = vowel(u.get(0).m);
            out.add("ʔ");
            out.add(v != null ? v : "a");
            return out;
        }
        if (isAlif(c0)) {
            if (initial) {
                String v = vowel(u.get(0).m);
                if (v == null) {
                    v = u.get(1).c == 'ل' && !verbLam(u, 1) ? "a" : "i";
                }
                out.add("ʔ");
                out.add(v);
            }
            i = 1;
            article = n > 2 && u.get(1).c == 'ل';
        } else if (n > 3 && "وفبكل".indexOf(c0) >= 0 && isAlif(u.get(1).c) && u.get(2).c == 'ل') {
            String v = vowel(u.get(0).m);
            out.add(CONS.get(c0));
            out.add(v != null ? v : c0 == 'ب' || c0 == 'ل' ? "i" : "a");
            i = 2;
            article = true;
        } else if (n > 2 && c0 == 'ل' && u.get(1).c == 'ل') {
            String v = vowel(u.get(0).m);
            out.add("l");
            out.add(v != null ? v : "i");
            i = 1;
            article = true;
        } else {
            article = false;
        }
        if (article && i < n - 1 && u.get(i).c == 'ل' && !verbLam(u, i)) {
            String rest = bare(u, i, n);
            if (rest.equals("لله") || rest.equals("للهم") || (rest.equals("له") || rest.equals("لهم"))
                    && ((u.get(i).m & SHADDA) != 0 || bare.equals("لله") || bare.equals("ولله") || bare.equals("فلله"))) {
                boolean dark = !(last(out).equals("i") || last(out).equals("iː"));     // the l of Allah's name
                out.add(dark ? "lˤ" : "l");
                out.add(dark ? "lˤ" : "l");
                out.add("aː");
                while (u.get(i).c != 'ه') {
                    i++;
                }
                hidden = -1;
            } else if (SUN.indexOf(u.get(i + 1).c) >= 0 && (u.get(i + 1).c != 'ل' || (u.get(i + 1).m & SHADDA) != 0)) {
                i++;
                u.get(i).m |= SHADDA;
            }
        }
        while (i < n) {
            char c = u.get(i).c;
            int m = u.get(i).m;
            String prev = last(out);
            if (i == silent && (m & ~SUKUN) == 0) {
                i++;
                continue;
            }
            if (c == 'ا' || c == 'ى') {
                if ((m & DAGGER) != 0 || !VOWELS.contains(prev)) {
                    if ((m & TANWEEN) != 0) {
                        out.add("a");
                        out.add("n");
                    } else if (i > 0 && (u.get(i - 1).m & TANWEEN) != 0) {
                        // the alif that only carries a tanween
                    } else if (c == 'ا' && i == n - 1 && i > 0 && u.get(i - 1).c == 'و') {
                        // the alif after a plural waw
                    } else if (i > 0 && !prev.isEmpty()) {
                        out.add("aː");
                    }
                } else if (prev.equals("a") || prev.equals("aː")) {
                    if ((m & TANWEEN) == 0) {
                        out.set(out.size() - 1, "aː");
                    } else {
                        out.add("n");
                    }
                } else if (prev.equals("i") && c == 'ى') {
                    out.set(out.size() - 1, "iː");
                }
                i++;
                continue;
            }
            if (c == 'آ') {
                out.add("ʔ");
                out.add("aː");
                i++;
                continue;
            }
            String v = vowel(m);
            String tan = tanween(m);
            if ((c == 'و' || c == 'ي') && v == null && tan == null && (m & (SHADDA | DAGGER)) == 0) {
                String want = c == 'و' ? "u" : "i";
                if (prev.equals(want)) {
                    out.set(out.size() - 1, want + "ː");
                    i++;
                    if (i < n && u.get(i).c == 'ا' && i == n - 1 && c == 'و') {
                        i++;
                    }
                    continue;
                }
                if (!prev.isEmpty() && !VOWELS.contains(prev) && (m & SUKUN) == 0 && i > 0) {
                    out.add(want + "ː");                   // no vowel before it: read as a long one
                    i++;
                    continue;
                }
            }
            if (c == 'ة' && i == n - 1 && v == null && tan == null) {
                if (!prev.equals("a") && !prev.equals("aː")) {
                    out.add("a");
                }
                i++;
                continue;
            }
            String s = CONS.get(c);
            if (s == null) {                               // hamzat al-wasl after a prefix is silent
                i++;
                continue;
            }
            out.add(s);
            if ((m & SHADDA) != 0) {
                out.add(s);
            }
            if ((m & DAGGER) != 0) {
                out.add("aː");
            } else if (tan != null) {
                out.add(tan);
                out.add("n");
            } else if (v != null) {
                out.add(v);
            } else if (c == 'إ' && (m & SUKUN) == 0) {
                out.add("i");
            }
            if (i == hidden) {
                if (last(out).equals("a")) {
                    out.set(out.size() - 1, "aː");
                } else if (!VOWELS.contains(last(out))) {
                    out.add("aː");
                }
            }
            i++;
        }
        return out;
    }

    /** The place of the stressed vowel of a word, by the weight of its syllables, or -1. */
    static int stressAt(List<String> phones) {
        List<Integer> at = new ArrayList<>();
        for (int k = 0; k < phones.size(); k++) {
            if (VOWELS.contains(phones.get(k))) {
                at.add(k);
            }
        }
        int n = at.size();
        if (n == 0) {
            return -1;
        }
        int[] weight = new int[n];
        for (int j = 0; j < n; j++) {
            int coda = Math.max(0, j + 1 < n ? at.get(j + 1) - at.get(j) - 2 : phones.size() - at.get(j) - 1);
            boolean isLong = phones.get(at.get(j)).endsWith("ː");
            weight[j] = !isLong && coda == 0 ? 1 : (isLong ? 1 : 0) + coda == 1 ? 2 : 3;
        }
        if (n == 1) {
            return at.get(0);
        }
        if (weight[n - 1] == 3) {
            return at.get(n - 1);
        }
        return weight[n - 2] >= 2 || n == 2 ? at.get(n - 2) : at.get(n - 3);
    }

    private static final Pattern CASE_ENDING = Pattern.compile("[\u064B-\u0650]\u0651?$|\u064B[اى]$");

    /** The stressed vowel of a formal word as it is said: its case ending does not move the stress. */
    private static int spokenStress(List<String> phones, String word) {
        if (phones.size() > 4 && CASE_ENDING.matcher(word).find()) {
            String l = last(phones);
            String before = phones.get(phones.size() - 2);
            int cut = l.equals("n") && isShort(before) ? 2 : isShort(l) ? 1 : 0;
            if (cut > 0) {
                List<String> stem = phones.subList(0, phones.size() - cut);
                int e = word.length();
                while (e > 0 && word.charAt(e - 1) >= '\u064B' && word.charAt(e - 1) <= '\u0650') {
                    e--;
                }
                if (e > 0 && word.charAt(e - 1) == 'ة') {
                    stem = stem.subList(0, stem.size() - 1);
                }
                int vowels = 0;
                for (String p : stem) {
                    vowels += VOWELS.contains(p) ? 1 : 0;
                }
                if (vowels > 1) {
                    return stressAt(stem);
                }
            }
        }
        return stressAt(phones);
    }

    private static boolean isShort(String p) {
        return p.equals("a") || p.equals("u") || p.equals("i");
    }

    private static final Pattern TOKEN = Pattern.compile("[\u0621-\u064A\u0671\u067E\u0686\u0698\u06A4\u06A8\u06A9\u06AF\u06BE\u06C1\u06CC"
            + "\u064B-\u0652\u0670\u0640" + TYPED + TYPED_END + "]+|[،؛؟۔,;:.?!…]");

    /** Fasih's text -> words and marks. dialect: null for formal Arabic. */
    static List<Piece> pieces(String text, Dialect dialect) {
        List<Piece> out = new ArrayList<>();
        boolean initial = true;
        Matcher m = TOKEN.matcher(clean(text));
        while (m.find()) {
            String t = m.group();
            if (dialect == null) {
                t = t.replace(String.valueOf(TYPED), "").replace(String.valueOf(TYPED_END), "");
            }
            Piece last = out.isEmpty() ? null : out.get(out.size() - 1);
            int k = t.length() == 1 ? "،,؛;:.۔؟?!…".indexOf(t.charAt(0)) : -1;
            if (k >= 0) {
                char mark = ",,;;:..??!…".charAt(k);
                if (last != null && last.mark != 0) {
                    if (",:;".indexOf(last.mark) >= 0 && ".?!".indexOf(mark) >= 0) {
                        out.set(out.size() - 1, new Piece(mark));
                    }
                } else if (last != null) {
                    out.add(new Piece(mark));
                }
                initial = true;
                continue;
            }
            List<String> ph;
            int s;
            if (dialect != null) {
                boolean afterVowel = last != null && last.mark == 0 && VOWELS.contains(last(last.sounds));
                Said said = dialect.word(t, initial, afterVowel);
                ph = said.sounds;
                s = said.stress;
            } else {
                ph = word(t, initial);
                s = ph.isEmpty() ? -1 : spokenStress(ph, t);
            }
            if (ph.isEmpty()) {
                continue;
            }
            if (ph.get(0).equals("lˤ") && !initial && last != null && last.mark == 0 && (last(last.sounds).equals("i") || last(last.sounds).equals("iː"))) {
                List<String> light = new ArrayList<>(ph);     // Allah's name after an i in the word before it: a light l
                Collections.replaceAll(light, "lˤ", "l");
                ph = light;
            }
            if (s < 0) {
                s = stressAt(ph);
            }
            if (dialect != null && dialect.levantine() && !initial && ph.get(0).equals("i") && ph.size() > 2 && !VOWELS.contains(ph.get(1))
                    && last != null && last.mark == 0) {
                List<String> longer = new ArrayList<>(last.sounds);    // «بنت الجيران»: the vowel that links them ends the first
                longer.add("i");
                out.set(out.size() - 1, new Piece(longer, last.stress));
                ph = new ArrayList<>(ph.subList(1, ph.size()));
                s = s > 0 ? s - 1 : s;
            }
            out.add(new Piece(ph, s));
            initial = false;
        }
        return out;
    }

    /** What a word is in a dialect; stress -1: not known. */
    static final class Said {
        final List<String> sounds;
        final int stress;

        Said(List<String> sounds, int stress) {
            this.sounds = sounds;
            this.stress = stress;
        }
    }

    /** Many thousand words kept as one sorted text ("word value" a line) and searched in place, in the file itself. */
    static final class Words {
        private final ByteBuffer text;
        private final int size;

        Words(ByteBuffer text) {
            this.text = text;
            size = text.limit();
        }

        String get(String word) {
            byte[] key = word.getBytes(StandardCharsets.UTF_8);
            int lo = 0;
            int hi = size;
            while (lo < hi) {
                int a = (lo + hi) >>> 1;
                while (a > lo && text.get(a - 1) != '\n') {
                    a--;
                }
                int c = compare(key, a);
                if (c < 0) {
                    hi = a;
                    continue;
                }
                int from = a;
                while (from < size && text.get(from) != ' ' && text.get(from) != '\n') {
                    from++;
                }
                int to = from;
                while (to < size && text.get(to) != '\n') {
                    to++;
                }
                if (c > 0) {
                    lo = to + 1;
                    continue;
                }
                byte[] value = new byte[Math.max(0, to - from - 1)];
                for (int i = 0; i < value.length; i++) {
                    value[i] = text.get(from + 1 + i);
                }
                return new String(value, StandardCharsets.UTF_8);
            }
            return null;
        }

        private int compare(byte[] key, int a) {
            for (int i = 0; ; i++) {
                boolean over = a + i >= size || text.get(a + i) == ' ';
                if (i == key.length) {
                    return over ? 0 : -1;
                }
                if (over) {
                    return 1;
                }
                int d = (key[i] & 255) - (text.get(a + i) & 255);
                if (d != 0) {
                    return d;
                }
            }
        }
    }

    /** One of the dialects these voices speak: "arz" (Cairo), "apc" (the towns of the Levant) or "ars" (Saudi). */
    static final class Dialect {
        final String code;
        private final Map<String, String> own;
        private final Set<String> keptQ;
        private final Words arz;
        private final Words msa;
        private final Words apc;
        private final boolean cairo;
        private final boolean levant;

        /** own: the words of the models' authors; keptQ: those whose ق stays a q. */
        Dialect(String code, Map<String, String> own, Set<String> keptQ, Words arz, Words msa, Words apc) {
            this.code = code;
            this.own = own;
            this.keptQ = keptQ;
            this.arz = arz;
            this.msa = msa;
            this.apc = apc;
            cairo = "arz".equals(code);
            levant = "apc".equals(code);
        }

        boolean levantine() {
            return levant;
        }

        /** Whether the dialect's lists have a word (its skeleton), so that the diacritizer's marks are not wanted on it. */
        boolean known(String key) {
            return own.containsKey(key) || levant && notEmpty(levantine(key)) || egyptian(key) != null && (cairo || formalWord(key) == null);
        }

        boolean inOwn(String key) {
            return own.containsKey(key);
        }

        private static boolean notEmpty(List<String> l) {
            return l != null && !l.isEmpty();
        }

        Said word(String word, boolean initial, boolean afterVowel) {
            Said s = inDialect(word, initial, afterVowel);
            if (cairo && !s.sounds.isEmpty()) {
                List<String> out = cairene(s.sounds);
                return new Said(out, s.stress >= 0 ? s.stress : cairoStress(out));
            }
            return s;
        }

        private Said article(List<String> out, int st, boolean initial, boolean afterVowel) {
            // the article inside a phrase: its vowel only after a consonant
            List<String> o = new ArrayList<>(out);
            if (o.get(0).equals("ʔ") && o.size() > 2 && (o.get(1).equals("a") || o.get(1).equals("i") || o.get(1).equals("e"))) {
                o.remove(0);
                st = st > 0 ? st - 1 : st;
            }
            if (initial) {
                o.add(0, "ʔ");
                return new Said(o, st >= 0 ? st + 1 : st);
            }
            if (afterVowel) {
                o.remove(0);
                return new Said(o, st > 0 ? st - 1 : st);
            }
            o.set(0, "i");
            return new Said(o, st);
        }

        private Said inDialect(String word, boolean initial, boolean afterVowel) {
            boolean typed = word.indexOf(TYPED) >= 0;
            boolean typedEnd = word.indexOf(TYPED_END) >= 0;
            word = word.replace(String.valueOf(TYPED), "").replace(String.valueOf(TYPED_END), "");
            List<Unit> u = letters(word);
            if (u.isEmpty()) {
                return new Said(new ArrayList<String>(), -1);
            }
            if (DIGIT_H.contains(bare(u))) {                // digits said one by one arrive spelled with ه
                u.set(u.size() - 1, new Unit('ة', 0));
                word = write(u, false);
            }
            boolean given = false;
            for (Unit x : u) {
                given |= x.m != 0;
            }
            String exact = bare(u);
            String bare = skel(exact);
            // the pipeline writes إلى as إِلَ before the article
            if (exact.equals("إلى") || exact.equals("إل") || exact.equals("الى")) {
                return new Said(list("ʔ i l a"), -1);
            }
            if (exact.equals("عل")) {
                return new Said(list("ʕ a l a"), -1);
            }
            if (exact.equals("حت")) {
                return new Said(list("ħ a t t a"), -1);
            }
            if (exact.equals("ال")) {                      // «الـ» before a Latin word
                return new Said(initial ? list(cairo ? "ʔ i l" : "ʔ a l") : afterVowel ? list("l") : list("i l"), -1);
            }
            boolean al = exact.startsWith("ال");
            String mine = own.get(bare);
            if (mine != null && !typed) {
                Said d = sounds(mine);
                List<String> o = d.sounds;
                String o0 = o.get(0);
                if (al && ((o0.equals("a") || o0.equals("e") || o0.equals("ʔ") || o0.equals("i")) && (at(o, 1).equals("l") || at(o, 2).equals("l"))
                        || (o0.equals("a") || o0.equals("e")) && at(o, 1).equals(at(o, 2)))) {
                    return article(o, d.stress, initial, afterVowel);
                }
                return d;
            }
            if (!given) {
                Said s = unvowelled(word, exact, bare, al, initial, afterVowel);
                if (s != null) {
                    return s;
                }
            }
            fill(u);
            return finish(u, bare, typed, typedEnd, initial, afterVowel);
        }

        private Said unvowelled(String word, String exact, String bare, boolean al, boolean initial, boolean afterVowel) {
            if (bare.length() > 3 && "وفبلك".indexOf(bare.charAt(0)) >= 0 && own.containsKey(bare.substring(1)) && !bare.startsWith("ال", 1)) {
                List<String> rest = sounds(own.get(bare.substring(1))).sounds;
                List<String> head = list(bare.charAt(0) == 'و' ? "w a" : bare.charAt(0) == 'ف' ? "f a" : bare.charAt(0) == 'ك' ? "k a" : bare.charAt(0) == 'ب' ? "b i" : "l i");
                if (rest.get(0).equals("ʔ") && (at(rest, 1).equals("i") || at(rest, 1).equals("e"))) {
                    rest = rest.subList(1, rest.size());
                }
                return new Said(plus(VOWELS.contains(rest.get(0)) ? head.subList(0, 1) : head, rest), -1);
            }
            if (bare.length() > 5 && bare.startsWith("عال")) {     // عالبيت: on the
                return new Said(plus(list("ʕ a"), word(word.substring(1), false, true).sounds), -1);
            }
            if (bare.length() > 4 && al && own.containsKey(bare.substring(2)) && !cairo) {
                List<String> rest = sounds(own.get(bare.substring(2))).sounds;
                return article(plus(Arrays.asList("a", isSun(bare.charAt(2)) ? rest.get(0) : "l"), rest), -1, initial, afterVowel);
            }
            if (cairo) {
                Said got = egyptian(exact);
                if (got != null) {
                    List<String> o = got.sounds;
                    boolean i = o.get(0).equals("i") || o.get(0).equals("e") || o.get(0).equals("ʔ") && (at(o, 1).equals("i") || at(o, 1).equals("e"));
                    if (al && i && (exact.length() > 2 && exact.charAt(2) != 'ت' || !(o.get(0).equals("l") || at(o, 1).equals("l") || at(o, 2).equals("l")))) {
                        return article(o, got.stress, initial, afterVowel);
                    }
                    if (initial && (o.get(0).equals("i") || o.get(0).equals("a") || o.get(0).equals("u") || o.get(0).equals("e"))) {
                        return new Said(plus(list("ʔ"), o), got.stress >= 0 ? got.stress + 1 : got.stress);
                    }
                    return got;
                }
            }
            for (String[] p : pronouns()) {                // شلونك، عندهم: one of the dialect's own words with a pronoun
                if (bare.length() - p[0].length() > 2 && bare.endsWith(p[0])) {
                    String stem = bare.substring(0, bare.length() - p[0].length());
                    if (own.containsKey(stem) && "اويىةه".indexOf(stem.charAt(stem.length() - 1)) < 0) {
                        List<String> rest = sounds(own.get(stem)).sounds;
                        if (!VOWELS.contains(last(rest))) {
                            return new Said(plus(rest, list(p[1])), -1);
                        }
                    }
                }
            }
            if (levant) {
                List<String> o = levantine(exact);
                if (notEmpty(o)) {
                    return al && o.get(0).equals("a") ? article(o, -1, initial, afterVowel) : new Said(o, -1);
                }
            }
            return null;
        }

        private Said finish(List<Unit> u, String bare, boolean typed, boolean typedEnd, boolean initial, boolean afterVowel) {
            // the ending: no case, no tanween (but in شكرًا and its like), the pronouns in the dialect's form
            boolean allah = ROOT_H.contains(bare) && bare.contains("لل");
            int n = u.size();
            List<String> end = new ArrayList<>();
            if (!typed && n > 4) {
                String tail = "" + u.get(n - 2).c + u.get(n - 1).c;
                Unit x = u.get(n - 3);
                if ((tail.equals("ها") || tail.equals("هم") || tail.equals("كم") || tail.equals("هن") || tail.equals("كن") || tail.equals("نا"))
                        && "اوي".indexOf(x.c) < 0 && (x.m & SHORT) != 0 && (x.m & SHADDA) == 0 && !ROOT_H.contains(bare) && u.get(n - 2).c != 'ن') {
                    u.set(n - 3, new Unit(x.c, x.m & ~SHORT | SUKUN));      // كتابُها: no case vowel before the pronoun
                }
            }
            if (n > 1 && !allah && !typedEnd) {             // an ending the person typed is said
                Unit l = u.get(n - 1);
                Unit b = u.get(n - 2);
                String shortV = vowel(l.m);
                boolean tan = ((l.m | b.m) & TANWEEN) != 0;
                if (tan && AN_KEPT.contains(bare)) {
                    // said as it is
                } else if (tan && (l.c == 'ا' || l.c == 'ى')) {
                    char was = l.c;
                    if (was == 'ا') {
                        u.remove(n - 1);
                    }
                    int k = u.size() - 1;
                    u.set(k, new Unit(u.get(k).c, u.get(k).m & ~TANWEEN));
                    if (was == 'ى') {
                        u.set(k - 1, new Unit(u.get(k - 1).c, u.get(k - 1).m & ~TANWEEN | FATHA));
                    }
                } else if (tan) {
                    u.set(n - 1, new Unit(l.c, l.m & ~TANWEEN));
                } else if (l.c == 'ه' && shortV != null && !ROOT_H.contains(bare) && n > 2) {
                    if ("اوي".indexOf(b.c) >= 0 && vowel(b.m) == null) {
                        u.set(n - 1, new Unit(l.c, 0));     // فيه، عليه، أبوه: h after a long vowel
                    } else {
                        u.remove(n - 1);
                        u.set(n - 2, new Unit(b.c, b.m & ~SHORT));
                        end = list(cairo ? "u" : levant ? "o" : "a h");
                    }
                } else if (l.c == 'ك' && shortV != null && !shortV.equals("u") && n > 2 && !THAT.contains(bare) && "اوي".indexOf(b.c) < 0) {
                    String before = vowel(b.m);
                    if (before != null && !before.equals("i") || before == null && (b.m & SUKUN) != 0 || shortV.equals("i")) {
                        u.remove(n - 1);
                        u.set(n - 2, new Unit(b.c, b.m & ~SHORT));
                        end = list(shortV.equals("i") ? "i k" : "a k");
                    } else {
                        u.set(n - 1, new Unit(l.c, 0));
                    }
                } else if (shortV != null) {
                    u.set(n - 1, new Unit(l.c, l.m & ~SHORT));
                }
            }
            boolean nisba = false;
            Unit l = u.get(u.size() - 1);
            if (end.isEmpty() && !typedEnd && n > 2 && l.c == 'ي' && (l.m & SHADDA) != 0) {
                u.set(u.size() - 1, new Unit('ي', 0));      // سعودي، نصي: the last i of a dialect is short and single
                nisba = true;
            }
            boolean marbuta = u.get(u.size() - 1).c == 'ة' && end.isEmpty() && !typedEnd;
            String text = write(u, false);
            boolean isArticle = ARTICLE.matcher(text).find() && n > 3;
            List<String> out = TinyArabic.word(text, isArticle || initial);
            if (out.isEmpty()) {
                return new Said(end, -1);
            }
            if (isArticle && !allah) {
                out.set(1, initial ? cairo ? "i" : "a" : "i");
                if (!initial) {
                    out = new ArrayList<>(out.subList(afterVowel ? 2 : 1, out.size()));
                }
            } else if (!initial && isAlif(u.get(0).c) && !afterVowel && !VOWELS.contains(out.get(0)) && out.size() > 1 && !VOWELS.contains(out.get(1))) {
                out.add(0, "i");                            // استقبل after a consonant
            }
            if (out.contains("q") && (cairo ? everydayQ(bare) : !formalQ(bare))) {
                Collections.replaceAll(out, "q", cairo || levant ? "ʔ" : "ɡ");
            }
            if (cairo || levant) {
                Collections.replaceAll(out, "dʒ", cairo ? "ɡ" : "ʒ");
                Collections.replaceAll(out, "θ", "s");
                Collections.replaceAll(out, "ð", "z");
                Collections.replaceAll(out, "ðˤ", "zˤ");
            }
            if (!NO_WIDE.contains(bare)) {
                // بيت، يوم: a long e and a long o; not in the double w and y of أوّل and سيّد, nor before a vowel
                List<String> res = new ArrayList<>(out.size());
                for (int k = 0; k < out.size(); k++) {
                    String nxt = at(out, k + 1);
                    String after = at(out, k + 2);
                    if (out.get(k).equals("a") && (nxt.equals("j") || nxt.equals("w")) && !VOWELS.contains(after) && !after.equals(nxt)
                            && (!after.isEmpty() || end.isEmpty())) {
                        res.add(nxt.equals("j") ? "eː" : "oː");
                        k++;
                    } else {
                        res.add(out.get(k));
                    }
                }
                out = res;
            }
            if (nisba && last(out).equals("iː")) {
                out.set(out.size() - 1, "i");
            }
            if (marbuta && levant && last(out).equals("a") && out.size() > 1) {
                String c = out.get(out.size() - 2);
                String v = out.size() > 2 ? out.get(out.size() - 3) : "";
                if (!(BEFORE_A.contains(c) || c.equals("r") && !(v.equals("i") || v.equals("iː") || v.equals("e") || v.equals("eː")))) {
                    out.set(out.size() - 1, "e");
                }
            }
            if (cairo && end.isEmpty() && !marbuta && !typedEnd && (last(out).equals("aː") || last(out).equals("iː") || last(out).equals("uː"))) {
                int vowels = 0;
                for (String p : out) {
                    vowels += VOWELS.contains(p) ? 1 : 0;
                }
                if (vowels > 1) {
                    out.set(out.size() - 1, last(out).substring(0, 1));     // إلى، هذا، كتابي: a last long vowel is said short
                }
            }
            return new Said(plus(out, end), -1);
        }

        // ---- the words

        private static boolean isSun(char c) {
            return SUN.indexOf(c) >= 0;
        }

        /** (the sounds, the stressed one or -1) of a dictionary's word. */
        private static Said sounds(String ipa) {
            List<String> out = new ArrayList<>();
            int stress = -1;
            boolean mark = false;
            Matcher m = SOUND.matcher(ipa);
            while (m.find()) {
                String x = m.group();
                if (x.equals("ˈ")) {
                    mark = true;
                } else if (x.equals("ː")) {
                    if (!out.isEmpty()) {
                        out.add(last(out));                // a doubled consonant
                    }
                } else {
                    out.add(x);
                    if (mark && "aeiouɑ".indexOf(x.charAt(0)) >= 0) {
                        stress = out.size() - 1;
                        mark = false;
                    }
                }
            }
            return new Said(out, stress);
        }

        private static String find(Words w, String bare) {
            String p = w.get(bare);
            return p != null && !p.isEmpty() ? p : w.get(skel(bare));
        }

        private Said egyptian(String bare) {
            String p = find(arz, bare);
            if (p != null && !p.isEmpty()) {
                return sounds(p);
            }
            int n = bare.length();
            if (n > 4 && bare.startsWith("ال")) {
                p = find(arz, bare.substring(2));
                if (p != null && !p.isEmpty()) {
                    Said q = sounds(p);
                    return new Said(plus(Arrays.asList("i", isSun(bare.charAt(2)) ? q.sounds.get(0) : "l"), q.sounds), q.stress >= 0 ? q.stress + 2 : -1);
                }
            }
            if (n > 4 && bare.startsWith("لل")) {           // للتفعيل: to the ..., one l and the article's
                Said q = egyptian(bare.substring(2));
                if (q != null && !VOWELS.contains(q.sounds.get(0))) {
                    return new Said(plus(Arrays.asList("l", "i", isSun(bare.charAt(2)) ? q.sounds.get(0) : "l"), q.sounds), q.stress >= 0 ? q.stress + 3 : -1);
                }
            }
            if (n > 3 && "وفبلك".indexOf(bare.charAt(0)) >= 0) {
                Said got = egyptian(bare.substring(1));
                if (got != null) {
                    List<String> q = got.sounds;
                    int st = got.stress;
                    char c = bare.charAt(0);
                    List<String> head = list(c == 'و' ? "w i" : c == 'ف' ? "f a" : c == 'ب' ? "b i" : c == 'ل' ? "l i" : "k a");
                    if (VOWELS.contains(q.get(0))) {
                        head = new ArrayList<>(head.subList(0, 1));
                        if (q.get(0).equals("i")) {
                            head.add("i");
                            q = q.subList(1, q.size());
                            st = st > 0 ? st - 1 : st;
                        }
                    }
                    return new Said(plus(head, q), st >= 0 ? st + head.size() : -1);
                }
            }
            return null;
        }

        private List<String> levantine(String bare) {
            String p = find(apc, bare);
            if (p != null && !p.isEmpty()) {
                return sounds(p).sounds;
            }
            int n = bare.length();
            if (n > 4 && (bare.startsWith("ال") || bare.startsWith("لل"))) {
                List<String> q = levantine(bare.substring(2));
                if (!notEmpty(q) || VOWELS.contains(q.get(0))) {
                    return null;
                }
                String l = isSun(bare.charAt(2)) ? q.get(0) : "l";
                return plus(bare.charAt(0) == 'ا' ? Arrays.asList("a", l) : Arrays.asList("l", "i", l), q);
            }
            if (n > 5 && "وبهعفك".indexOf(bare.charAt(0)) >= 0 && bare.startsWith("ال", 1)) {
                List<String> q = levantine(bare.substring(3));
                if (!notEmpty(q) || VOWELS.contains(q.get(0))) {
                    return null;
                }
                char c = bare.charAt(0);
                List<String> head = list(c == 'و' ? "w i" : c == 'ب' ? "b i" : c == 'ه' ? "h a" : c == 'ع' ? "ʕ a" : c == 'ف' ? "f a" : "k a");
                head.add(isSun(bare.charAt(3)) ? q.get(0) : "l");
                return plus(head, q);
            }
            for (String[] t : APC_PRONOUNS_H) {
                if (n - t[0].length() < 3 || !bare.endsWith(t[0])) {
                    continue;
                }
                String stem = bare.substring(0, n - t[0].length());
                List<String> said = list(t[1]);
                p = apc.get(stem);
                if (p != null && !p.isEmpty()) {
                    List<String> q = sounds(p).sounds;
                    if (!VOWELS.contains(last(q))) {
                        return plus(q, said);
                    }
                } else if (stem.endsWith("ت")) {            // سيارتي: her ة is a t before a pronoun
                    p = apc.get(stem.substring(0, stem.length() - 1) + "ة");
                    if (p != null && !p.isEmpty()) {
                        List<String> q = sounds(p).sounds;
                        q = new ArrayList<>(q.subList(0, q.size() - 1));
                        boolean joined = VOWELS.contains(said.get(0)) && q.size() > 1 && VOWELS.contains(q.get(q.size() - 2));
                        if (!joined) {
                            q.add("i");
                        }
                        q.add("t");
                        return plus(q, said);
                    }
                }
            }
            if (n > 3 && "وفبل".indexOf(bare.charAt(0)) >= 0) {
                List<String> q = levantine(bare.substring(1));
                if (notEmpty(q)) {
                    char c = bare.charAt(0);
                    List<String> head = list(c == 'و' ? "w" : c == 'ف' ? "f" : c == 'ب' ? "b" : "l");
                    if (!VOWELS.contains(q.get(0))) {
                        head.add(c == 'ب' || c == 'ل' ? "i" : "a");
                    }
                    return plus(head, q.get(0).equals("ʔ") && bare.charAt(1) == 'ا' ? q.subList(1, q.size()) : q);
                }
            }
            return null;
        }

        /** A formal word's letters with their marks, or null: the word itself, or without the article or a one-letter proclitic. */
        private List<Unit> formalWord(String bare) {
            String got = find(msa, bare);
            if (got != null && !got.isEmpty()) {
                return letters(got);
            }
            if (bare.length() > 4 && (bare.startsWith("ال") || bare.startsWith("لل"))) {
                List<Unit> w = formalWord(bare.substring(2));
                if (w != null) {
                    w.add(0, new Unit('ل', 0));
                    w.add(0, new Unit(bare.charAt(0), bare.charAt(0) == 'ا' ? 0 : KASRA));
                    return w;
                }
            }
            if (bare.length() > 3 && "وفبلك".indexOf(bare.charAt(0)) >= 0) {
                List<Unit> w = formalWord(bare.substring(1));
                if (w != null) {
                    w.add(0, new Unit(bare.charAt(0), bare.charAt(0) == 'ب' || bare.charAt(0) == 'ل' ? KASRA : FATHA));
                    return w;
                }
            }
            return null;
        }

        /** The marks of a dictionary's word on the letters that have none; false when the person's own say it is another word. */
        private static boolean put(List<Unit> units, List<Unit> marks) {
            int n = units.size();
            if (n != marks.size()) {
                return false;
            }
            for (int i = 0; i < n; i++) {
                int m = units.get(i).m;
                int x = marks.get(i).m;
                if (i < n - 1 && (m & ~SHADDA) != 0 && x != 0 && (m & ~(x | SUKUN)) != 0 || (m & SHADDA) != 0 && (x & SHADDA) == 0) {
                    return false;
                }
            }
            for (int i = 0; i < n; i++) {
                Unit u = units.get(i);
                char c = marks.get(i).c;
                if (u.c == 'ا' && (c == 'أ' || c == 'إ' || c == 'آ')) {
                    u.c = c;                                // الاحد: the hamza left out in typing
                }
                if ((u.m & ~SHADDA) == 0) {
                    u.m |= marks.get(i).m;
                }
            }
            return true;
        }

        /** The marks a word's letters have in these sounds, on the letters that have none; false when the two do not match. */
        private static boolean voweled(List<Unit> units, List<String> sounds) {
            int k = 0;
            int n = sounds.size();
            int size = units.size();
            List<Integer> got = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                char c = units.get(i).c;
                int m = 0;
                int g = got.size() - 1;
                if (i == 1 && isAlif(c) && "وفبلك".indexOf(units.get(0).c) >= 0 && size > 3 && units.get(2).c == 'ل') {
                    // the article after a proclitic
                } else if ((isAlif(c) || c == 'ى') && i > 0) {
                    if (k < n && isA(sounds.get(k))) {
                        k++;
                    } else if (g >= 0 && (got.get(g) & FATHA) != 0) {
                        // said already
                    } else if (i != size - 1) {
                        return false;
                    }
                } else if (isAlif(c)) {
                    if (k < n && sounds.get(k).equals("ʔ")) {
                        k++;
                    }
                    if (k < n && isShort(sounds.get(k))) {
                        m |= sounds.get(k).equals("a") ? FATHA : sounds.get(k).equals("i") ? KASRA : DAMMA;
                        k++;
                    }
                } else if (g >= 0 && k < n && (c == 'و' && WAW.contains(sounds.get(k)) || c == 'ي' && YA.contains(sounds.get(k)))) {
                    boolean wide = "oe".indexOf(sounds.get(k).charAt(0)) >= 0 && sounds.get(k).length() > 1;
                    got.set(g, got.get(g) | (wide ? FATHA : c == 'و' ? DAMMA : KASRA));
                    if (wide) {
                        m |= SUKUN;
                    }
                    k++;
                } else if (c == 'آ') {
                    if (k + 1 >= n || !sounds.get(k).equals("ʔ") || !sounds.get(k + 1).equals("aː")) {
                        return false;
                    }
                    k += 2;
                } else if (c == 'ة') {
                    if (k < n && sounds.get(k).equals("a")) {
                        got.set(g, got.get(g) | FATHA);
                        k++;
                    } else if (g >= 0) {
                        got.set(g, got.get(g) | FATHA);
                    }
                } else if (c == 'ه' && i == size - 1 && k < n && (sounds.get(k).equals("u") || sounds.get(k).equals("a") || sounds.get(k).equals("o"))) {
                    m |= DAMMA;
                    k++;
                } else {
                    String want = SAID.get(c);
                    if (want == null) {
                        String s = CONS.get(c);
                        want = s == null ? "" : s.substring(0, 1);
                    }
                    if (c == 'ل' && (i == 1 || i == 2) && isAlif(units.get(i - 1).c) && k + 1 < n && sounds.get(k).equals(sounds.get(k + 1))) {
                        got.add(m);
                        k++;                                // the article before a sun letter
                        continue;
                    }
                    if (k >= n || want.indexOf(sounds.get(k).charAt(0)) < 0) {
                        return false;
                    }
                    k++;
                    if (k < n && sounds.get(k).equals(sounds.get(k - 1))) {
                        m |= SHADDA;
                        k++;
                    } else if ((units.get(i).m & SHADDA) != 0) {
                        return false;                       // the person's word is another one
                    }
                    char nxt = i + 1 < size ? units.get(i + 1).c : 0;
                    String s = k < n ? sounds.get(k) : "";
                    if ((nxt == 'ا' || nxt == 'ى') && k < n && isA(s)) {
                        m |= FATHA;
                    } else if (SHORT_SOUNDS.contains(s) && !((nxt == 'ا' || nxt == 'ى' || nxt == 'ة') && s.equals("a"))
                            && !(nxt == 'ه' && i + 2 == size && k == n - 1)) {
                        if ((nxt == 'و' || nxt == 'ي') && (k + 1 == n || "wj".indexOf(sounds.get(k + 1).charAt(0)) < 0)
                                && (s.equals("u") || s.equals("o") || s.equals("i") || s.equals("e"))) {
                            // the long vowel's own letter follows
                        } else {
                            m |= s.equals("a") || s.equals("ɑ") ? FATHA : s.equals("i") || s.equals("e") ? KASRA : DAMMA;
                            k++;
                        }
                    } else if (nxt != 0 && "اىةوي".indexOf(nxt) < 0) {
                        m |= SUKUN;
                    } else if (nxt != 0 && k < n && "aeiouɑ".indexOf(s.charAt(0)) < 0) {
                        m |= SUKUN;
                    }
                }
                got.add(m);
            }
            if (k == n - 1 && k > 0 && sounds.get(k).equals("n") && sounds.get(k - 1).equals("a") && units.get(size - 1).c == 'ا' && got.size() > 1) {
                got.set(got.size() - 2, got.get(got.size() - 2) & ~FATHA | TAN_A);      // شكرا: shukran
                k++;
            }
            if (k < n) {
                return false;
            }
            for (int i = 0; i < Math.min(size, got.size()); i++) {
                Unit u = units.get(i);
                if (u.m == 0) {
                    u.m = got.get(i);
                } else if (u.m == SHADDA) {
                    u.m |= got.get(i) & ~SUKUN;
                }
            }
            return true;
        }

        private static boolean isA(String s) {
            return s.charAt(0) == 'a' || s.charAt(0) == 'ɑ';
        }

        private static boolean longAt(List<Unit> units, int first, int j) {
            int n = units.size();
            if (j <= first || j >= n || units.get(j).m != 0) {
                return false;
            }
            char c = units.get(j).c;
            return c == 'ا' || c == 'ى' || (c == 'و' || c == 'ي') && (j == n - 1 || "اىةوي".indexOf(units.get(j + 1).c) < 0);
        }

        /** The likely marks of a word no list knows, from the usual shapes of Arabic words, on the letters that have none. */
        private static void shape(List<Unit> units) {
            int n = units.size();
            int i = 0;
            char c0 = units.get(0).c;
            if (n > 4 && "وفبلك".indexOf(c0) >= 0 && isAlif(units.get(1).c) && units.get(2).c == 'ل') {
                if (units.get(0).m == 0) {
                    units.get(0).m = c0 == 'ب' || c0 == 'ل' ? KASRA : FATHA;
                }
                i = 3;
            } else if (n > 4 && isAlif(c0) && units.get(1).c == 'ل') {
                i = 2;
            } else if (n > 4 && (c0 == 'و' || c0 == 'ف')) {
                if (units.get(0).m == 0) {
                    units.get(0).m = FATHA;
                }
                i = 1;
            }
            int first = i;
            if (n - first > 4 && units.get(first).c == 'م' && units.get(first + 1).c == 'ت' && units.get(first).m == 0 && units.get(first + 1).m == 0
                    && !longAt(units, first, first + 2)) {
                units.get(first).m |= DAMMA;                // متصفح، متقدم
                units.get(first + 1).m |= FATHA;
                if (n - first == 5 && units.get(n - 2).m == 0 && !longAt(units, first, n - 2)) {
                    units.get(n - 2).m |= SHADDA | KASRA;
                }
            }
            int before = 0;                                 // before the letter: 1 an open syllable with a short vowel, 2 a long one
            for (; i < n; i++) {
                Unit u = units.get(i);
                if (longAt(units, first, i) || u.c == 'آ') {
                    before = 2;
                    continue;
                }
                if ((u.m & (SHORT | TANWEEN | DAGGER)) != 0) {
                    before = 1;
                } else if ((u.m & SUKUN) != 0) {
                    before = 0;
                } else if (i != n - 1 && u.c != 'ة') {
                    char nxt = units.get(i + 1).c;
                    if (longAt(units, first, i + 1) || nxt == 'ة' || nxt == 'آ') {
                        u.m |= "اىةآ".indexOf(nxt) >= 0 ? FATHA : nxt == 'و' ? DAMMA : KASRA;
                        before = 1;
                    } else if (before == 1 && i + 2 < n && (u.m & SHADDA) == 0 && (units.get(i + 1).m & SHADDA) == 0
                            && (longAt(units, first, i + 2) || units.get(i + 2).c == 'ة' || i + 3 < n)) {
                        u.m |= SUKUN;
                        before = 0;
                    } else {
                        boolean waw = false;
                        for (int j = 0; j < n; j++) {
                            waw |= units.get(j).c == 'و' && longAt(units, first, j);
                        }
                        u.m |= before == 2 ? KASRA : i == first && u.c == 'م' && n - first > 4 && !waw ? DAMMA : u.c == 'إ' ? KASRA : FATHA;
                        before = 1;
                    }
                }
            }
        }

        /** Marks for the letters the person left bare. */
        private void fill(List<Unit> units) {
            String bare = bare(units);
            boolean need = false;
            for (int i = 0; i + 1 < units.size(); i++) {
                Unit u = units.get(i);
                char nxt = units.get(i + 1).c;
                need |= (u.m & ~SHADDA) == 0 && "اٱىآة".indexOf(u.c) < 0 && nxt != 'ا' && nxt != 'ى' && nxt != 'آ'
                        && !((u.c == 'و' || u.c == 'ي') && i > 0) && !(u.c == 'ل' && i > 0 && isAlif(units.get(i - 1).c));
            }
            if (!need) {
                return;
            }
            // each dialect's own words first; Saudi has no such list: the formal words, which its model learned, then its neighbours'
            for (String source : cairo ? new String[]{"arz", "msa"} : levant ? new String[]{"apc", "msa", "arz"} : new String[]{"msa", "apc", "arz"}) {
                if (source.equals("msa")) {
                    List<Unit> got = formalWord(bare);
                    if (got != null && put(units, got)) {
                        int n = units.size();
                        Unit l = units.get(n - 1);
                        if (l.c == 'ه' && l.m == 0 && n > 2 && !ROOT_H.contains(bare) && "اوي".indexOf(units.get(n - 2).c) < 0) {
                            String stem = bare.substring(0, bare.length() - 1);
                            List<Unit> withTa = formalWord(stem + "ة");
                            Said said = egyptian(bare);
                            if (withTa != null && (formalWord(stem) == null || said != null && (last(said.sounds).equals("a") || last(said.sounds).equals("ɑ")))) {
                                units.clear();
                                units.addAll(letters(stem + "ة"));
                                put(units, withTa);
                                units.get(units.size() - 1).c = 'ة';   // مدرسه, as many write مدرسة
                            } else {
                                l.m |= DAMMA;               // كتابه: his book
                            }
                        }
                        return;
                    }
                } else if (source.equals("apc")) {
                    List<String> got = levantine(bare);
                    if (notEmpty(got) && voweled(units, plain(got))) {
                        return;
                    }
                } else {
                    Said got = egyptian(bare);
                    if (got != null && voweled(units, plain(got.sounds))) {
                        return;
                    }
                }
            }
            shape(units);
        }

        private static List<String> plain(List<String> sounds) {
            List<String> out = new ArrayList<>(sounds.size());
            for (String p : sounds) {
                out.add(p.equals("ɑ") ? "a" : p.equals("ɑː") ? "aː" : p.equals("e") ? "i" : p.equals("o") ? "u" : p);
            }
            return out;
        }

        /** Cairo's vowels: a heavy letter darkens every a of the word; a short i or u beside one, or beside ح and ع, is e or o. */
        private static List<String> cairene(List<String> sounds) {
            boolean heavy = false;
            for (String p : sounds) {
                heavy |= HEAVY.contains(p);
            }
            List<String> out = new ArrayList<>(sounds.size());
            int last = sounds.size() - 1;
            for (int k = 0; k <= last; k++) {
                String p = sounds.get(k);
                if (heavy && (p.equals("a") || p.equals("aː"))) {
                    p = "ɑ" + p.substring(1);
                } else if ((p.equals("i") || p.equals("u")) && k < last && (colours(sounds.get(k + 1)) || k > 0 && colours(sounds.get(k - 1)))) {
                    p = p.equals("i") ? "e" : "o";
                }
                out.add(p);
            }
            return out;
        }

        private static boolean colours(String s) {
            return s.equals("ħ") || s.equals("ʕ") || HEAVY.contains(s);
        }

        /** The stressed vowel of an Egyptian word, as it is stressed in Cairo. */
        private static int cairoStress(List<String> sounds) {
            List<Integer> at = new ArrayList<>();
            for (int k = 0; k < sounds.size(); k++) {
                if (VOWELS.contains(sounds.get(k))) {
                    at.add(k);
                }
            }
            int n = at.size();
            if (n == 0) {
                return -1;
            }
            int[] weight = new int[n];
            for (int j = 0; j < n; j++) {
                int coda = j + 1 < n ? at.get(j + 1) - at.get(j) - 2 : sounds.size() - at.get(j) - 1;
                weight[j] = 1 + (sounds.get(at.get(j)).endsWith("ː") ? 1 : 0) + Math.min(2, Math.max(0, coda));
            }
            if (n == 1 || weight[n - 1] >= 3) {
                return at.get(n - 1);
            }
            if (weight[n - 2] >= 2 || n == 2) {
                return at.get(n - 2);
            }
            int heavy = -1;
            for (int i = 0; i < n - 2; i++) {
                if (weight[i] >= 2) {
                    heavy = i;
                }
            }
            return at.get((n - 3 - heavy) % 2 == 0 ? n - 2 : n - 3);
        }

        private static boolean everydayQ(String bare) {
            for (String w : new String[]{bare, PROCLITIC.matcher(bare).replaceFirst("")}) {
                for (int k = 0; k < 3; k++) {
                    if (EVERYDAY_Q.contains(w) || EVERYDAY_Q.contains(w + "ة")) {
                        return true;
                    }
                    String shorter = SUFFIX.matcher(w).replaceFirst("");
                    if (shorter.equals(w) || shorter.length() < 2) {
                        break;
                    }
                    w = shorter;
                }
            }
            return false;
        }

        private boolean formalQ(String bare) {
            for (String w : new String[]{bare, PROCLITIC.matcher(bare).replaceFirst("")}) {
                if (keptQ.contains(w) || keptQ.contains(w + "ة") || keptQ.contains(SUFFIX.matcher(w).replaceFirst(""))) {
                    return true;
                }
            }
            return false;
        }

        private String[][] pronouns() {
            return cairo ? ARZ_PRONOUNS : levant ? APC_PRONOUNS : ARS_PRONOUNS;
        }
    }

    private static List<String> list(String s) {
        return new ArrayList<>(Arrays.asList(s.split(" ")));
    }

    private static List<String> plus(List<String> a, List<String> b) {
        List<String> out = new ArrayList<>(a.size() + b.size());
        out.addAll(a);
        out.addAll(b);
        return out;
    }

    private static String at(List<String> l, int i) {
        return i < l.size() ? l.get(i) : "";
    }

    private static final String[][] ARZ_PRONOUNS = {{"ها", "h a"}, {"هم", "h u m"}, {"نا", "n a"}, {"ك", "a k"}, {"ي", "i"}};
    private static final String[][] APC_PRONOUNS = {{"ها", "h a"}, {"هم", "h o n"}, {"نا", "n a"}, {"كم", "k o n"}, {"كن", "k o n"}, {"ك", "a k"}, {"ي", "i"}};
    private static final String[][] APC_PRONOUNS_H = {{"ها", "h a"}, {"هم", "h o n"}, {"نا", "n a"}, {"كم", "k o n"}, {"كن", "k o n"}, {"ك", "a k"}, {"ي", "i"}, {"ه", "o"}};
    private static final String[][] ARS_PRONOUNS = {{"ها", "h a"}, {"هم", "h u m"}, {"نا", "n a"}, {"كم", "k u m"}, {"ك", "i k"}, {"ي", "i"}};
    private static final Pattern SOUND = Pattern.compile("dʒ|[bdfhjklmnpqrstvwxzħɡɣʃʒʔʕθð]ˤ?|[aeiouɑ]ː?|ː|ˈ");
    private static final Pattern SUFFIX = Pattern.compile("(?:ات|ها|هم|نا|كم|وا|ون|ين|تي|ته|تك|تها|[ةهكيتا])$");
    private static final Pattern PROCLITIC = Pattern.compile("^[وف]?(?:لل|[بكل]?ال|[بلك])?");
    private static final Pattern ARTICLE = Pattern.compile("^[اٱ][\u064B-\u0652\u0670]*ل");
    private static final Set<String> HEAVY = words("sˤ dˤ tˤ zˤ ðˤ");
    private static final Set<String> WAW = words("uː oː o");
    private static final Set<String> YA = words("iː eː i e");
    private static final Set<String> SHORT_SOUNDS = words("a i u e o ɑ");
    private static final Set<String> BEFORE_A = words("ʕ ħ x ɣ h ʔ q sˤ dˤ tˤ zˤ w");
    private static final Set<String> NO_WIDE = words("او اي كي لكي لو");
    private static final Set<String> THAT = words("ذلك كذلك لذلك بذلك");
    private static final Set<String> DIGIT_H = words("واحده ثلاثه اربعه أربعه خمسه سته سبعه ثمانيه تسعه عشره");
    private static final Map<Character, String> SAID = new HashMap<>();
    /** Egyptian: words with the everyday ق that the dictionary may lack, without their proclitics and endings. */
    private static final Set<String> EVERYDAY_Q = words("قال قلت قول اقول يقول تقول نقول قالت قالو قلب قلوب قهوة قهو قبل قدام وقت اوقات دقيقة دقيق دقائق دقايق "
            + "قريب قعد قاعد يقعد قام قوم يقوم قلم اقلام سوق اسواق طريق طرق فوق قديم قصير قوي قليل ورق ورقة اوراق رقبة قميص قمر بقي بقى يبقى تبقى لقى لقي يلقى "
            + "شقة سرق يسرق حلق قطع يقطع قطة قفل يقفل قدر يقدر تقدر نقدر اقدر بقرة قرش قشر معلقة ملعقة ضيق عتيق قرد طبق فرق قلق يقلق رقص يرقص قرب يقرب حقيبة وقف "
            + "يوقف يقف واقف ساق يسوق سواق قماش عقل عرق قاس قص قلي ازرق زرقاء دق يدق صدق يصدق ذاق ذوق قمح برق مقص احمق غرق يغرق حرق يحرق لصق");
    private static final Set<String> AN_KEPT = words("شكرا عفوا اهلا سهلا مرحبا ابدا طبعا مثلا دائما دايما جدا تقريبا فعلا احيانا غالبا حاليا اصلا حقا فورا اولا ثانيا "
            + "ثالثا اخيرا سابقا لاحقا معا تماما خصوصا عموما قريبا كثيرا قليلا يوميا مباشرة عادة صباحا مساء ليلا نهارا غدا");
    private static final Set<String> ROOT_H = words("وجه فقه شبه كره نبه اتجاه مياه انتباه رفاه شفاه اله تنزيه تشبيه توجيه ترفيه شبيه نزيه فقيه وجوه تافه الله لله والله "
            + "بالله فالله تنبيه");

    static {
        String[] said = "ق qʔ ج ɡʒ ث θst ذ ðzd ظ zd ض dz ط t ص sz س sz ء ʔj أ ʔ إ ʔ ؤ ʔw ئ ʔj ة t ز zs ت t د dt".split(" ");
        for (int i = 0; i < said.length; i += 2) {
            SAID.put(said[i].charAt(0), said[i + 1]);
        }
    }
}
