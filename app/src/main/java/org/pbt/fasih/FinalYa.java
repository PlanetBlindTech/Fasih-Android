package org.pbt.fasih;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Words ending in an alif maqsura or a ya. The diacritization models know one letter for both, so «رضى» is «رضي» to
 * them and only the sentence tells which is meant; with little around it («سجاد رضى 8:28 م») it became «رَضِي».
 * The letter the writer typed is evidence the models never see. It is not proof: many write the ya without its dots
 * («فى»، «الذى»), so a word is only corrected when it is one the models are known to miss, and one that also makes
 * sense with a ya is left to the model where the text itself is written without dots.
 */
final class FinalYa {
    private static final String MARK = "\u064B-\u0652\u0670";
    private static final Pattern WORD = Pattern.compile("[\u0621-\u063A\u0641-\u064A\u0671][\u0621-\u063A\u0641-\u064A\u0671" + MARK + "]*");
    private static final Pattern MARKS = Pattern.compile("[" + MARK + "]");
    private static final Pattern READ_WITH_KASRA = Pattern.compile("\u0650\u0651?\u0649[" + MARK + "]*$");
    private static final Pattern READ_WITH_FATHA = Pattern.compile("\u064E\u0651?[\u0649\u064A]$");

    /** What stands before the word itself, as a pattern over bare letters, and whether a ya there is another word. */
    private static final class Entry {
        final String said;
        final Pattern before;
        final boolean twoWords;

        Entry(String said, String before, boolean twoWords) {
            this.said = said;
            this.before = Pattern.compile(before);
            this.twoWords = twoWords;
        }
    }

    private static final String ANY = "[وف]?(?:[بك]?(?:ال)?|لل?)";
    private static final String ARTICLE = "[وف]?(?:[بك]?ال|لل)";
    private static final Map<String, Entry> MAQSURA = new HashMap<>();

    private static void add(String said, String before, boolean twoWords) {
        MAQSURA.put(bare(said), new Entry(said, before, twoWords));
    }

    static {
        add("رِضَى", "[وف]?[بكل]?", true);
        add("مَنْفَى", ANY, true);
        add("مُفْتَرَى", ANY, true);
        add("كُلَى", ARTICLE, true);
        add("خُطَى", ARTICLE, false);
        add("أَدْرَى", ARTICLE, false);
        add("مَبْنَى", ARTICLE, true);
        add("مَشْتَى", ARTICLE, false);
        add("نَشْوَى", ARTICLE, false);
        add("فُصْحَى", ANY, false);
        add("جَوْعَى", ANY, false);
        add("مُبْتَغَى", ANY, false);
        add("خُزَامَى", ANY, false);
        add("شَذَى", ANY, false);
        add("مَرْمَى", ANY, false);
        add("مُوسِيقَى", ANY, false);
        add("أَسَى", "[وف]?ب", false);
        add("أَرْقَى", "[وف]?[بكل]", false);
        add("نَرْقَى", "[وف]?ل?", false);
        add("سَيَقْوَى", "[وف]?", false);
        add("سَتُمْحَى", "[وف]?", false);
        add("نَنْعَى", "[وف]?", false);
        add("أَنْعَى", "[وف]?", false);
        add("أَتَمَشَّى", "[وف]?", false);
        add("عَفَى", "[وف]", false);
        add("اسْتَحَى", "[وف]?", false);
        add("إِمْتَى", "[وف]?", false);
        add("امْتَى", "[وف]?", false);
        add("مَتَى", "[وف]?ل", false);
    }

    /** Words no ya can end, typed with one («مصطفي»): said with the alif they have. */
    private static final Map<String, String> TYPED_YA = new HashMap<>();

    static {
        for (String said : new String[]{"مُصْطَفَى", "مُسْتَشْفَى", "مُرْتَضَى", "مُجْتَبَى", "مُوسَى", "عِيسَى", "حَتَّى"}) {
            String word = bare(said);
            TYPED_YA.put(word.substring(0, word.length() - 1) + "ي", said);
        }
    }

    private static final Pattern TYPED_YA_BEFORE = Pattern.compile("[وف]?(?:[بك]?(?:ال)?|لل?)");
    private static final Pattern LANDS = Pattern.compile("[وف]?(?:[بك]?(?:ال)?|لل?)[اأ]راض[يى]");
    /** «شعراوي», not «الفتاوي»، «الشكاوي» (الفتاوى). */
    private static final Pattern NISBA = Pattern.compile("(?![وف]?(?:[بك]?(?:ال)?|لل?)[\u0621-\u064A]{2}اوي$)[\u0621-\u064A]{3,}اوي");
    private static final Pattern ALWAYS_FATHA = Pattern.compile("[وف]?(?:رض[يى]|هى)");
    private static final Pattern READ_BARE = Pattern.compile("\u0650[\u0649\u064A]$");
    private static final Pattern ANH = Pattern.compile("عن(?:ه|ها|هم|هما|هن|ك|كم|نا|ي|ى)");
    private static final Pattern VERB_AHEAD = Pattern.compile("[وف]?(?:ل?قد|هل|ما|لا|إذا|اذا|لو|لما|الذي|الذى|التي|مهما)");

    private FinalYa() {
    }

    private static String bare(String text) {
        return MARKS.matcher(text).replaceAll("");
    }

    /**
     * The reading of {@code text} with the vowels of such words put right; no letter changes.
     *
     * @param text as written
     * @param read the same with its marks
     * @param model the model's own marks: those it put on a ya without dots («رَضِىَ»، «الْمِصْرِىُّ») were taken off an alif
     */
    static String vowels(String text, String read, String model) {
        try {
            return vowelsOf(text, read, model);
        } catch (RuntimeException e) {
            return read;                                      // never worse than the model's own reading
        }
    }

    private static String vowelsOf(String text, String read, String model) {
        if (text == null || read == null || text.indexOf('ى') < 0 && text.indexOf('ي') < 0) {
            return read;
        }
        List<String> typed = new ArrayList<>();
        for (Matcher m = WORD.matcher(text); m.find(); ) {
            typed.add(m.group());
        }
        List<int[]> at = new ArrayList<>();
        List<String> words = new ArrayList<>();
        for (Matcher m = WORD.matcher(read); m.find(); ) {
            at.add(new int[]{m.start(), m.end()});
            words.add(m.group());
        }
        if (typed.size() != words.size()) {
            return read;                                      // the words cannot be told apart: as the model read them
        }
        List<String> raw = new ArrayList<>();
        for (Matcher m = WORD.matcher(model == null ? "" : model); m.find(); ) {
            raw.add(m.group());
        }
        StringBuilder out = null;
        int done = 0;
        boolean ofGod = false;                                // «رضى الله»: the word after it is in the genitive
        for (int i = 0; i < words.size(); i++) {
            String word = typed.get(i);
            char last = word.charAt(word.length() - 1);
            if (ofGod) {
                ofGod = false;
                String said = words.get(i);
                if (word.equals("الله") && said.endsWith("\u064F")) {
                    out.append(read, done, at.get(i)[1] - 1).append('\u0650');
                    done = at.get(i)[1];
                }
                continue;
            }
            if (last != 'ى' && last != 'ي' || !bare(words.get(i)).equals(word)) {
                continue;                                     // another ending, or a word the writer vowelled
            }
            String fixed = last == 'ى' ? maqsura(typed, words, i) : null;
            ofGod = fixed != null && word.endsWith("رضى");
            if (fixed == null) {
                fixed = ya(word, words.get(i));
            }
            if (fixed == null && last == 'ى' && raw.size() == words.size()) {
                fixed = withItsMarks(word, words.get(i), raw.get(i));
            }
            if (ALWAYS_FATHA.matcher(word).matches() && (!word.contains("رض") || isVerb(typed, i))) {
                String said = fixed != null ? fixed : words.get(i);
                if (READ_BARE.matcher(said).find()) {
                    fixed = said + "\u064E";                  // «رَضِيَ اللَّهُ عَنْهُ», where the model left the ya without a vowel
                }
            }
            if (fixed != null) {
                if (out == null) {
                    out = new StringBuilder(read.length() + 16);
                }
                out.append(read, done, at.get(i)[0]).append(fixed);
                done = at.get(i)[1];
            }
        }
        return out == null ? read : out.append(read, done, read.length()).toString();
    }

    private static String maqsura(List<String> typed, List<String> words, int i) {
        String word = typed.get(i);
        String read = words.get(i);
        if (!READ_WITH_KASRA.matcher(read).find()) {
            return null;
        }
        if (word.equals("أبى")) {                             // «أبى أن يذهب», never «أبي أن»
            return i + 1 < typed.size() && RegexCache.of("أن|إلا").matcher(typed.get(i + 1)).matches() && !withoutDots(typed, words, i) ? "أَبَى" : null;
        }
        String stem = stemOf(word);
        if (stem == null) {
            return null;
        }
        Entry entry = MAQSURA.get(stem);
        if (entry.twoWords && withoutDots(typed, words, i) || stem.equals("رضى") && isVerb(typed, i)) {
            return null;
        }
        return withStem(read, entry.said);
    }

    private static String stemOf(String word) {
        for (int from = 0; word.length() - from >= 3; from++) {
            Entry entry = MAQSURA.get(word.substring(from));
            if (entry != null && entry.before.matcher(word.substring(0, from)).matches()) {
                return word.substring(from);
            }
        }
        return null;
    }

    /** Whether another word of the text is a ya written without its dots («فى»، «الذى»): the writer's habit. */
    private static boolean withoutDots(List<String> typed, List<String> words, int but) {
        for (int i = 0; i < typed.size(); i++) {
            String word = typed.get(i);
            if (i != but && word.endsWith("ى") && READ_WITH_KASRA.matcher(words.get(i)).find() && stemOf(word) == null) {
                return true;
            }
        }
        return false;
    }

    /** «رضى الله عنه»، «رضى بالقليل»، «قد رضى»: the verb رَضِيَ without its dots. */
    private static boolean isVerb(List<String> typed, int i) {
        String word = typed.get(i);
        if (word.length() > 3 && "وف".indexOf(word.charAt(0)) < 0) {
            return false;                                     // برضى، لرضى
        }
        if (i > 0 && VERB_AHEAD.matcher(bare(typed.get(i - 1))).matches()) {
            return true;
        }
        if (i + 1 >= typed.size()) {
            return false;
        }
        String next = bare(typed.get(i + 1));
        if (next.equals("الله") || next.equals("اللّه") || next.equals("المولى")) {
            for (int k = i + 2; k < typed.size() && k <= i + 4; k++) {
                if (ANH.matcher(bare(typed.get(k))).matches()) {
                    return true;
                }
            }
            return false;
        }
        return ANH.matcher(next).matches() || next.length() > 3 && next.charAt(0) == 'ب';
    }

    /** «رَضِى» as the model really read it: «رَضِىَ». */
    private static String withItsMarks(String word, String read, String model) {
        if (!READ_WITH_KASRA.matcher(read).find() || !READ_WITH_KASRA.matcher(model).find() || !bare(model).equals(word)) {
            return null;
        }
        String fixed = read.substring(0, read.lastIndexOf('ى')) + model.substring(model.lastIndexOf('ى'));
        return fixed.equals(read) ? null : fixed;
    }

    private static String ya(String word, String read) {
        if (READ_WITH_FATHA.matcher(read).find() && (LANDS.matcher(word).matches() || NISBA.matcher(word).matches())) {
            int fatha = read.lastIndexOf('\u064E');           // «الِارَاضَي»، «شَعْرَاوَي»
            return read.substring(0, fatha) + "\u0650" + read.substring(fatha + 1);
        }
        return null;
    }

    /** {@code read} with its last letters vowelled as {@code said}; what comes before them stays as the model read it. */
    private static String withStem(String read, String said) {
        int letters = bare(said).length();
        int from = read.length();
        while (letters > 0) {
            if (MARKS.matcher(read.substring(--from, from + 1)).matches()) {
                continue;
            }
            letters--;
        }
        boolean sunLetter = from + 1 < read.length() && read.substring(from + 1, Math.min(read.length(), from + 3)).indexOf('\u0651') >= 0
                && bare(read.substring(0, from)).endsWith("ال");
        String before = read.substring(0, from);
        if (RegexCache.of(".*[بلك][" + MARK + "]*").matcher(before).matches() && !bare(before).endsWith("ال") && !bare(before).endsWith("لل")) {
            int letter = Math.max(before.lastIndexOf('ك'), Math.max(before.lastIndexOf('ب'), before.lastIndexOf('ل')));
            before = before.substring(0, letter + 1) + (before.charAt(letter) == 'ك' ? "\u064E" : "\u0650");
        }
        return before + said.charAt(0) + (sunLetter ? "\u0651" : "") + said.substring(1);
    }

    /** For speech only: a word that can only end in an alif maqsura, typed with a ya («مصطفي»), gets its alif. */
    static String letters(String text, String read) {
        try {
            return lettersOf(text, read);
        } catch (RuntimeException e) {
            return read;
        }
    }

    private static String lettersOf(String text, String read) {
        if (text == null || read == null || text.indexOf('ي') < 0) {
            return read;
        }
        StringBuilder out = null;
        int done = 0;
        for (Matcher m = WORD.matcher(read); m.find(); ) {
            String word = bare(m.group());
            if (!word.endsWith("ي") || word.length() < 3) {
                continue;
            }
            for (int from = 0; word.length() - from >= 3; from++) {
                String said = TYPED_YA.get(word.substring(from));
                if (said != null && TYPED_YA_BEFORE.matcher(word.substring(0, from)).matches()
                        && (from == 0 || !word.endsWith("حتي"))) {
                    if (out == null) {
                        out = new StringBuilder(read.length() + 16);
                    }
                    out.append(read, done, m.start()).append(withStem(m.group(), said));
                    done = m.end();
                    break;
                }
            }
        }
        return out == null ? read : out.append(read, done, read.length()).toString();
    }
}
