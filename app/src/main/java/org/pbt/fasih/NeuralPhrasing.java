package org.pbt.fasih;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where the Arabic neural voices pause. Fasih cuts a text at its marks before any voice gets it, but the short pauses it
 * adds itself in a long sentence (the rule "Short automatic pauses in long sentences") arrive as commas inside the text.
 * The engine's own voices know a comma; the neural models hardly pause at one, so here each part is spoken on its own,
 * its last word as at a pause, with a real silence after it.
 */
final class NeuralPhrasing {
    /**
     * The silence put between two parts. With what is left at the ends of the parts it makes some 280 ms, the pause the
     * engine's own voices make at the same place (measured: 230 to 340 ms), and like theirs it shrinks with the speed.
     */
    private static final int PAUSE_MS = 220;
    /** The longest silence a model may make by itself between two words, at normal speed. */
    private static final int LONGEST_GAP_MS = 120;
    /** The same for a Phonon voice. */
    private static final int LONGEST_PHONON_GAP_MS = 90;
    /**
     * A Phonon voice also stops by itself, for 200 to 600 ms, where nothing in the text asks for it (صباح أمس | ثم عاد),
     * whatever its temperature. A closed mouth, a doubled letter's too, lasts less than this; a longer silence is such a
     * stop, and hardly any of it is left, so the words run on.
     */
    private static final int STOP_MS = 160;
    private static final int LEFT_OF_STOP_MS = 35;
    /** Below this (the mean of 2.5 ms) there is silence: some 40 dB under a loud voice. */
    private static final int QUIET = 150;
    /** And below this part of the voice's own loudness: a Phonon voice breathes softly in its stops, which is no speech. */
    private static final double SOFT = 0.07;

    private static final Pattern INNER_MARK = Pattern.compile("[،,؛;:]+(?=\\s*\\S)");
    private static final Pattern LAST_MARKS = Pattern.compile("[\\s،,؛;:؟?!.]+$");
    private NeuralPhrasing() {
    }

    /**
     * The parts of {@code text} between which there is a pause. {@code fullStop}: the voice says a stray sound at any mark
     * but the full stop, so every part ends with one.
     */
    static List<String> parts(String text, boolean fullStop) {
        List<String> out = new ArrayList<>();
        StringBuilder part = new StringBuilder();
        Matcher m = INNER_MARK.matcher(text);
        int pos = 0;
        while (m.find()) {
            part.append(text, pos, m.start());
            pos = m.end();
            if (part.toString().trim().isEmpty()) {
                continue;
            }
            out.add(ending(atPause(part.toString()) + m.group().charAt(0), fullStop));
            part.setLength(0);
        }
        part.append(text, pos, text.length());
        if (!part.toString().trim().isEmpty()) {
            out.add(ending(part.toString(), fullStop));
        }
        return out;
    }

    /** A letter that ends the text with its vowel or tanween still on it; "شكرًا" ends in its alif and is not one, nor is a lone "وَ". */
    private static final Pattern LAST_VOWEL = Pattern.compile("(?<=[\\u0621-\\u065F\\u0670\\u0671])([ء-يٱ]ّ?)([ً-ِ])(ّ?)(?=[^ء-يً-ْٰٱ]*$)");

    /**
     * What a Phonon voice can say of {@code text}, or "" when that is nothing. Given a sign it does not know (a star, ™,
     * an emoji) it makes words up, where the other neural voices are silent. In languages other than Arabic it reads the
     * signs of money, sums and degrees itself.
     */
    static String sayable(String text, boolean arabic) {
        StringBuilder out = new StringBuilder(text.length());
        boolean words = false;
        boolean afterLetter = false;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            boolean letter = Character.isLetterOrDigit(cp);
            if (cp == TinyArabic.TYPED || cp == TinyArabic.TYPED_END) {
                out.appendCodePoint(cp);
                continue;
            }
            if (letter) {
                if (arabic && (cp == 0xFDFD || cp >= 0xFDF0 && cp <= 0xFDFB)) {
                    out.append(java.text.Normalizer.normalize(new String(Character.toChars(cp)), java.text.Normalizer.Form.NFKC));
                } else {
                    out.appendCodePoint(cp);
                }
                words = true;
                afterLetter = true;
                continue;
            }
            switch (Character.getType(cp)) {
                case Character.MATH_SYMBOL:
                case Character.CURRENCY_SYMBOL:
                    if (arabic || cp >= 0x2190 && cp <= 0x21FF) {
                        out.append(' ');
                    } else {
                        out.appendCodePoint(cp);
                        words = true;
                    }
                    break;
                case Character.OTHER_SYMBOL:
                    out.append(!arabic && (cp == 0xB0 || cp == 0x2103 || cp == 0x2109 || cp == 0x2116) ? new String(Character.toChars(cp)) : " ");
                    break;
                case Character.MODIFIER_SYMBOL:
                case Character.SURROGATE:
                case Character.PRIVATE_USE:
                case Character.UNASSIGNED:
                    out.append(' ');
                    break;
                case Character.CONTROL:
                    out.append(cp == '\n' || cp == '\t' || cp == '\r' ? (char) cp : ' ');
                    break;
                case Character.FORMAT:
                    if ((cp == 0x200C || cp == 0x200D) && afterLetter) {
                        out.appendCodePoint(cp);           // they shape the letters of Hindi
                    }
                    break;
                case Character.NON_SPACING_MARK:
                case Character.COMBINING_SPACING_MARK:
                    if (cp < 0xFE00 || cp > 0xFE0F) {
                        out.appendCodePoint(cp);
                        continue;                          // the letter it stands on is still the last one
                    }
                    break;
                default:
                    out.appendCodePoint(cp);
                    break;
            }
            afterLetter = false;
        }
        return words ? out.toString() : "";
    }

    /**
     * The parts of a text for a Phonon voice, with a pause of Fasih's own between them. Left to itself the voice makes
     * one of any length at a comma, and then no stop of its own elsewhere in the text can be told from it.
     */
    static List<String> phononParts(String text) {
        return phononParts(text, false);
    }

    /** {@code own}: the voice finds the vowels itself, so it knows best how a ة is said in its place («حملة تطعيم»). */
    static List<String> phononParts(String text, boolean own) {
        List<String> out = new ArrayList<>();
        for (String part : RegexCache.of("(?<=،)\\s*(?=\\S)").split(phonon(breathing(own ? text : taMarbuta(text))))) {
            if (!part.trim().isEmpty()) {
                out.add(own ? part.trim() : taMarbuta(part.trim()));           // also one that has just lost its vowel before a pause
            }
        }
        return out;
    }

    /** The parts of a text for a Tiny Voca voice, with a pause of Fasih's own between them; each keeps the mark that ends it. */
    static List<String> tinyParts(String text) {
        return parts(breathing(text), false);
    }

    private static final Pattern AFTER_MARK = Pattern.compile("(?<=[.!?…؟۔।。！？])\\s+|(?<=[。！？])|\\s*\\n\\s*|(?<=[,;:،؛、，；])\\s+|(?<=[、，；])");
    private static final Pattern ENDS_SENTENCE = Pattern.compile("[.!?…؟۔।。！？][\"'»”)\\]]*$");
    /** So the first of a long text is heard soon: a part ends at the first mark after so many characters. */
    private static final int ENOUGH = 120;

    /** The parts of a text in another language for a Tiny Voca voice, which makes each of them whole before it is heard. */
    static List<String> foreignParts(String text) {
        List<String> out = new ArrayList<>();
        if (text.length() < ENOUGH / 2) {
            out.add(text);
            return out;
        }
        StringBuilder part = new StringBuilder();
        Matcher m = AFTER_MARK.matcher(text);
        int pos = 0;
        while (m.find()) {
            part.append(text, pos, m.start());
            pos = m.end();
            boolean line = m.group().indexOf('\n') >= 0;
            if (part.length() >= ENOUGH || (line || ENDS_SENTENCE.matcher(part).find()) && part.length() >= ENOUGH / 3) {
                out.add(part.toString());
                part.setLength(0);
            } else {
                part.append(line && !ENDS_SENTENCE.matcher(part).find() ? ". " : " ");
            }
        }
        part.append(text, pos, text.length());
        if (!part.toString().trim().isEmpty()) {
            out.add(part.toString());
        }
        return out;
    }

    /** «الحياة جميلة»: nothing is needed there, the long a says itself. */
    private static final Pattern AFTER_LONG_A = Pattern.compile("(?<=[\u0627\u0649])\u0629\u0652?(?=[ \\u00A0]+[\u0621-\u064A\u0671])");
    private static final Pattern TA_MARBUTA = Pattern.compile("([\u0621-\u0626\u0628-\u0648\u064A])([\u064E\u0651]*)\u0629\u0652?(?![\u0621-\u0652\u0670\u0671])");

    /**
     * The ta marbuta of a word that ends in it with no vowel (مدرسة) is not said, only the a before it. Of a word left
     * without it the model makes another («المدرسُ صباحا»), and with it a t is heard; a small alif is what it says as that a.
     */
    private static String taMarbuta(String text) {
        if (text.indexOf('ة') < 0 || PronunciationRules.on(PronunciationRules.PROOFREADING)) {
            return text;
        }
        Matcher m = TA_MARBUTA.matcher(text);
        StringBuffer b = new StringBuffer(text.length() + 16);
        while (m.find()) {
            String marks = m.group(2).indexOf('\u064E') >= 0 ? m.group(2) : m.group(2) + '\u064E';
            m.appendReplacement(b, Matcher.quoteReplacement(m.group(1) + marks + '\u0670'));
        }
        return AFTER_LONG_A.matcher(m.appendTail(b)).replaceAll("");
    }

    /**
     * The model says up to some 140 pieces of text (about {@link #ONE_BREATH} letters and vowels) in one go; the library
     * cuts anything longer in its middle, and each half was read as a sentence of its own (يستطيع قراءة الرسائل التي | يتم
     * إرسالها). So a text longer than that, without a mark, gets its pause where a reader would take one.
     */
    static final int ONE_BREATH = 260;

    private static String breathing(String text) {
        if (text.length() <= ONE_BREATH) {
            return text;
        }
        StringBuilder out = new StringBuilder();
        Matcher m = INNER_MARK.matcher(text);
        int pos = 0;
        while (m.find()) {
            out.append(cut(text.substring(pos, m.start()))).append(m.group());
            pos = m.end();
        }
        return out.append(cut(text.substring(pos))).toString();
    }

    /**
     * {@code text} with a pause (،) put in its first part, so that no more than {@code share} of that is before it; null when
     * there is no good place, or either side would be shorter than {@code shortest} characters.
     */
    static String sooner(String text, double share, int shortest) {
        Matcher m = INNER_MARK.matcher(text);
        int length = m.find() ? m.start() : text.length();
        int most = Math.min((int) (length * share), length - shortest);
        most = Math.max(most, Math.min(shortest + 20, length - shortest));
        if (most < shortest) {
            return null;
        }
        int end = AddonText.bestBreak(text.substring(0, length), Math.max(shortest, most / 2), most);
        return end <= 0 ? null : text.substring(0, end) + "،" + text.substring(end);
    }

    private static String cut(String part) {
        int length = lighter(part).length();
        if (length <= ONE_BREATH) {
            return part;
        }
        // as few parts as there must be, none of them short
        int parts = (length + ONE_BREATH - 1) / ONE_BREATH;
        int most = part.length() * ONE_BREATH / length;
        int end = AddonText.bestBreak(part, Math.max(most / 4, part.length() - (parts - 1) * most), Math.min(most, part.length() * 3 / 4));
        return end <= 0 ? part : part.substring(0, end) + "،" + cut(part.substring(end));
    }

    /**
     * Text for a Phonon voice: the word before each mark is read as at a pause. The model never says the vowel of
     * the last letter (البابُ was «الباب»): where Fasih left one there it is to be heard, and is written as a letter.
     */
    static String phonon(String text) {
        StringBuilder out = new StringBuilder();
        Matcher m = INNER_MARK.matcher(text);
        int pos = 0;
        int from = 0;                                      // where the part begins in out
        while (m.find()) {
            out.append(text, pos, m.start());
            pos = m.end();
            if (out.substring(from).trim().isEmpty()) {
                continue;
            }
            String part = lighter(out.substring(from));
            part = lastVowelWritten(AddonText.sukoonAtAutomaticPause() ? AddonText.pausalEnding(part, true) : part);
            out.setLength(from);
            out.append(part).append('،');
            from = out.length();
        }
        out.append(text, pos, text.length());
        String all = lighter(out.toString());
        if (!LAST_VOWEL.matcher(all).find()) {
            return all;
        }
        // most often it is a word that did not pass through the pauses, as the name of a sign (نُقْطَةٌ)
        return lastVowelWritten(endingsWanted() ? all : AddonText.pausalEnding(all, true));   // still there: the writer typed it
    }

    /**
     * Marks that say nothing the letters do not: the sukun, and a vowel before its own long letter or a before ة.
     * The sukun of "جُبْنًا" stays: without it some voices put a vowel there.
     */
    private static final Pattern NEEDLESS = Pattern.compile("(?:\u0652(?![\u0621-\u064A]\u064B\u0627)|\u064E(?=[\u0627\u0649\u0629])"
            + "|\u064F(?=\u0648(?![\u064B-\u0652]*[\u064B-\u0651]))|\u0650(?=\u064A(?![\u064B-\u0652]*[\u064B-\u0651])))"
            // not in a word that taMarbuta has changed: the model no longer knows it by its last letter
            + "(?![\u0621-\u0652\u0671]*[\u064E\u0651]\u0670(?![\u0621-\u0652\u0671]))");

    /**
     * The vowelling as people write it. With every mark there, the model read words one by one and stopped between them
     * two times in ten, at the hour and its minutes above all; without the needless ones, hardly there. A word alone keeps
     * all of its marks.
     */
    static String lighter(String text) {
        return text.trim().indexOf(' ') < 0 ? text : NEEDLESS.matcher(text).replaceAll("");
    }

    /** True when the person asked for the last vowels to be read: at every pause, at some mark, or for proofreading. */
    private static boolean endingsWanted() {
        if (PronunciationRules.on(PronunciationRules.PROOFREADING) || !PronunciationRules.on(PronunciationRules.PAUSE_SUKOON)) {
            return true;
        }
        for (String mark : PAUSES) {
            if (PronunciationRules.MODE_KEEP.equals(PronunciationRules.pauseMode(mark))) {
                return true;
            }
        }
        return false;
    }

    private static final String[] PAUSES = {PronunciationRules.COMMA, PronunciationRules.PERIOD, PronunciationRules.QUESTION,
            PronunciationRules.EXCLAMATION, PronunciationRules.SEMICOLON, PronunciationRules.COLON, PronunciationRules.ELLIPSIS,
            PronunciationRules.DASH, PronunciationRules.BRACKET, PronunciationRules.NEWLINE, PronunciationRules.PARAGRAPH};

    static String lastVowelWritten(String text) {
        Matcher m = LAST_VOWEL.matcher(text);
        if (!m.find()) {
            return text;
        }
        String letter = m.group(1).replace('ة', 'ت') + m.group(3);
        String vowel;
        switch (m.group(2).charAt(0)) {
            case 'َ': vowel = "َا"; break;
            case 'ُ': vowel = "ُو"; break;
            case 'ِ': vowel = "ِي"; break;
            case 'ً': vowel = "َنْ"; break;
            case 'ٌ': vowel = "ُنْ"; break;
            default: vowel = "ِنْ"; break;
        }
        return text.substring(0, m.start()) + letter + vowel + text.substring(m.end());
    }

    private static String atPause(String part) {
        return AddonText.sukoonAtAutomaticPause() ? AddonText.pausalEnding(part, true) : part;
    }

    private static String ending(String part, boolean fullStop) {
        String p = part.trim();
        if (!fullStop) {
            return p;
        }
        Matcher m = LAST_MARKS.matcher(p);
        return m.find() && m.start() > 0 ? p.substring(0, m.start()) + "." : p;
    }

    /** The longest silence left inside a text of another language, whose marks the voice itself says. */
    private static final int LONGEST_FOREIGN_GAP_MS = 350;

    static int pauseMs(double rate) {
        return (int) Math.max(40, Math.min(300, PAUSE_MS / (rate > 0 ? rate : 1.0)));
    }

    /**
     * Shortens the silences that a model makes in the middle of a phrase: they fell anywhere (ثلاثمئة | وخمسين), up to
     * 700 ms, where the engine's own voices have none. A soft breath in one is silence too. How much of a silence stays
     * depends on its length, so all but its beginning waits until it is over. The cut fades out and in, so it is not heard.
     */
    static final class Gaps {
        private final int longest;
        private final int stop;
        private final int leftOfStop;
        private final int frame;
        private final boolean phonon;
        /** What did not fill a frame yet. */
        private final short[] rest;
        private int held;
        /** The frames of the present silence that wait: those after the first {@link #leftOfStop}, up to {@link #longest}. */
        private final short[] waiting;
        /** The last frame of the silence, for the fade back in. */
        private final short[] last;
        private int quiet;
        private double loud;

        /** For a voice of another language, whose own pauses at the marks stay, but no longer than they should be. */
        Gaps(int sampleRate, double rate) {
            this(sampleRate, rate, false, LONGEST_FOREIGN_GAP_MS);
        }

        Gaps(int sampleRate, double rate, boolean phonon) {
            this(sampleRate, rate, phonon, phonon ? LONGEST_PHONON_GAP_MS : LONGEST_GAP_MS);
        }

        private Gaps(int sampleRate, double rate, boolean phonon, int longestMs) {
            this.phonon = phonon;
            frame = sampleRate / 400;
            double fast = Math.max(1.0, Math.min(3.0, rate));
            longest = (int) (longestMs / 2.5 / fast);
            stop = phonon ? (int) (STOP_MS / 2.5 / fast) : Integer.MAX_VALUE;
            leftOfStop = phonon ? (int) (LEFT_OF_STOP_MS / 2.5 / fast) : longest;
            rest = new short[frame];
            last = new short[frame];
            waiting = new short[(longest - leftOfStop) * frame];
        }

        short[] shorten(short[] in) {
            // what waited comes out with this sound at the most once, and a frame of fading in with each silence that ends
            short[] out = new short[((held + in.length) / frame + 1) * 2 * frame + waiting.length];
            int n = 0;
            for (short v : in) {
                rest[held++] = v;
                if (held == frame) {
                    n = add(out, n);
                    held = 0;
                }
            }
            return Arrays.copyOf(out, n);
        }

        /** The last samples, when the voice has finished: its own ending, no longer than any other silence. */
        short[] end() {
            int kept = Math.max(0, Math.min(quiet, longest) - leftOfStop) * frame;
            int more = quiet >= longest ? 0 : held;
            short[] out = Arrays.copyOf(waiting, kept + more);
            System.arraycopy(rest, 0, out, kept, more);
            held = 0;
            quiet = 0;
            return out;
        }

        private int add(short[] out, int n) {
            double sum = 0;
            for (short v : rest) {
                sum += (double) v * v;
            }
            double level = Math.sqrt(sum / frame);
            loud = Math.max(level, loud * 0.9985);         // it halves in a little over a second
            if (level < Math.max(QUIET, phonon ? SOFT * loud : 0)) {
                quiet++;
                if (quiet <= leftOfStop) {
                    System.arraycopy(rest, 0, out, n, frame);
                    n += frame;
                } else if (quiet <= longest) {
                    System.arraycopy(rest, 0, waiting, (quiet - leftOfStop - 1) * frame, frame);
                }
                System.arraycopy(rest, 0, last, 0, frame);
                return n;
            }
            if (quiet > leftOfStop) {
                int kept = quiet > stop ? 0 : Math.min(quiet, longest) - leftOfStop;
                System.arraycopy(waiting, 0, out, n, kept * frame);
                n += kept * frame;
                if (quiet > leftOfStop + kept) {
                    if (kept > 0) {
                        for (int k = 0; k < frame; k++) {      // fades out in what is kept of the silence
                            out[n - frame + k] = (short) (out[n - frame + k] * (frame - k) / frame);
                        }
                    }
                    for (int k = 0; k < frame; k++) {
                        out[n++] = (short) (last[k] * (k + 1) / (frame + 1));
                    }
                }
            }
            quiet = 0;
            System.arraycopy(rest, 0, out, n, frame);
            return n + frame;
        }
    }
}
