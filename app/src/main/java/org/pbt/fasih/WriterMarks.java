package org.pbt.fasih;

/**
 * A word written with some of its marks («مفعّلة», «يُحسّن», «قِبل»). The models read the letters alone, so they can take
 * it for another word (مِفْعَلَة, يُحْسِن), and the writer's shadda put into that one gave a word that cannot be said
 * («مِفْعَّلَة»). Where the model's word is not the writer's, Barq is asked again with the writer's marks, which it keeps
 * to; and whatever word is left with a sukun before a shadda is made sayable.
 */
final class WriterMarks {
    private static final char FATHA = '\u064E';
    private static final char DAMMA = '\u064F';
    private static final char KASRA = '\u0650';
    private static final char SHADDA = '\u0651';
    private static final char SUKUN = '\u0652';

    private WriterMarks() {
    }

    interface Reader {
        /** The text with its marks, those already there kept; null when it cannot be read. */
        String read(String text);
    }

    /**
     * @param input  as written
     * @param model  the model's reading of it
     * @param merged the model's reading with the writer's marks put into it
     */
    static String apply(String input, String model, String merged, Reader barq) {
        String[] in = null;
        String[] read = null;
        if (hasMarks(input)) {
            in = input.split(" ", -1);
            read = model.split(" ", -1);
        }
        boolean words = in != null && in.length == read.length;
        String again = null;
        String[] kept = null;
        String[] out = merged.split(" ", -1);
        boolean changed = false;
        for (int i = 0; i < out.length; i++) {
            if (words && out.length == in.length && hasMarks(in[i]) && !agrees(in[i], read[i])) {
                if (again == null) {
                    again = barq == null ? "" : barq.read(input);
                    again = again == null ? "" : again;
                    kept = again.split(" ", -1);
                }
                if (kept.length == in.length && agrees(in[i], kept[i])) {
                    String word = ArabicDiacritizer.mergeUserDiacritics(in[i], kept[i]);
                    if (!word.equals(out[i]) && !(passive(word) && in[i].indexOf(DAMMA) < 0 && !passive(out[i])
                            && out[i].equals(sayable(out[i], in[i])))) {
                        out[i] = word;
                        changed = true;
                    }
                }
            }
            String sayable = sayable(out[i], words && out.length == in.length ? in[i] : "");
            if (words && out.length == in.length && IMPERATIVE.matcher(in[i]).find()) {
                sayable = ENDING.matcher(sayable).replaceFirst("$1\u0652");
            }
            if (!sayable.equals(out[i])) {
                out[i] = sayable;
                changed = true;
            }
        }
        if (!changed) {
            return merged;
        }
        StringBuilder sb = new StringBuilder(merged.length() + 8);
        for (int i = 0; i < out.length; i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(out[i]);
        }
        return sb.toString();
    }

    /** اُسْتُخْدِمَ, حُرِّكَ: who writes some marks of such a verb writes its damma, so «حرِّك» is the order حَرِّكْ. */
    private static final java.util.regex.Pattern PASSIVE = java.util.regex.Pattern.compile(
            "^[^\u0621-\u064A]*(?:[\u0648\u0641]\u064E?)?(?:\u0627\u064F?[\u0621-\u064A]\u0652[\u0621-\u064A]\u064F"
                    + "|[\u0628\u062B-\u0644\u0647\u0648]\u064F[\u0621-\u064A](?:\u0651\u0650|\u0650\u0651?)).*", java.util.regex.Pattern.DOTALL);

    private static boolean passive(String word) {
        return PASSIVE.matcher(word).matches();
    }

    /** «حرِّك», «استخدِم»: a kasra written before the last letter of a verb without a prefix is an order, ending in sukun. */
    private static final java.util.regex.Pattern IMPERATIVE = java.util.regex.Pattern.compile(
            "^[^\u0621-\u0652]*(?:[\u0648\u0641]\u064E?)?(?:[\u0628\u062B-\u0639\u0641-\u0644\u0648]\u064E?[\u0621-\u064A](?:\u0651\u0650|\u0650\u0651)"
                    + "|\u0627\u0650?[\u0621-\u064A]\u0652?[\u062A\u0637\u062F]\u064E?[\u0621-\u064A]?\u0652?[\u0621-\u064A]\u0650)[\u0628-\u0647](?![\u0621-\u0652])");
    private static final java.util.regex.Pattern ENDING = java.util.regex.Pattern.compile("([\u0628-\u0647])[\u064B-\u0650](?![\u0621-\u0652])");

    private static boolean isMark(char c) {
        return c >= '\u064B' && c <= '\u0652' || c == '\u0670' || c == '\u0653';
    }

    private static boolean hasMarks(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '\u064B' && c <= '\u0652') {
                return true;
            }
        }
        return false;
    }

    private static boolean isLetter(char c) {
        return c >= '\u0621' && c <= '\u063A' || c >= '\u0641' && c <= '\u064A' || c == '\u0671';
    }

    /**
     * Whether {@code read} is the word written: the same letters, and inside it the marks of the writer's. Its ending
     * does not count: that is the sentence's, and the writer's own is put there in any case.
     */
    private static boolean agrees(String written, String read) {
        int r = 0;
        int last = lastLetter(written);
        for (int i = 0; i < written.length(); i++) {
            char c = written.charAt(i);
            if (isMark(c) || c == '\u0640') {
                continue;
            }
            while (r < read.length() && (isMark(read.charAt(r)) || read.charAt(r) == '\u0640')) {
                r++;
            }
            if (r >= read.length() || fold(read.charAt(r)) != fold(c)) {
                return false;
            }
            int w = i + 1;
            r++;
            boolean shadda = false;
            char vowel = 0;
            for (; w < written.length() && isMark(written.charAt(w)); w++) {
                shadda |= written.charAt(w) == SHADDA;
                vowel = written.charAt(w) == SHADDA ? vowel : written.charAt(w);
            }
            if (!shadda && vowel == 0 || c == '\u0627' || c == '\u0671') {
                continue;
            }
            boolean theirShadda = false;
            char theirVowel = 0;
            for (int k = r; k < read.length() && isMark(read.charAt(k)); k++) {
                theirShadda |= read.charAt(k) == SHADDA;
                theirVowel = read.charAt(k) == SHADDA ? theirVowel : read.charAt(k);
            }
            if (shadda && !theirShadda) {
                return false;
            }
            if (i >= last || vowel == 0 || vowel == theirVowel) {
                continue;
            }
            // a long vowel's letter with a sukun or without one, a letter whose vowel the model left out
            if (theirVowel != 0 && !(vowel == SUKUN && theirVowel == 0)) {
                return false;
            }
        }
        while (r < read.length()) {
            if (isLetter(read.charAt(r++))) {
                return false;
            }
        }
        return true;
    }

    private static char fold(char c) {
        switch (c) {
            case '\u0623':
            case '\u0625':
            case '\u0622':
            case '\u0671':
                return '\u0627';
            case '\u0649':
                return '\u064A';
            default:
                return c;
        }
    }

    private static int lastLetter(String word) {
        for (int i = word.length() - 1; i >= 0; i--) {
            if (isLetter(word.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    /**
     * No Arabic word has a sukun before a shadda, but for the lam of the article and long vowels. The shadda is the
     * writer's: the letter before it has a vowel after all (مُحْدِّث: مُحَدِّث). It is not: the shadda goes (بَرْقّ: بَرْق).
     */
    static String sayable(String word, String written) {
        if (word.indexOf(SHADDA) < 0) {
            return word;
        }
        StringBuilder sb = new StringBuilder(word);
        for (int i = 2; i < sb.length(); i++) {
            if (sb.charAt(i) != SHADDA) {
                continue;
            }
            int letter = i - 1;
            while (letter > 0 && isMark(sb.charAt(letter))) {
                letter--;
            }
            if (letter < 2 || sb.charAt(letter - 1) != SUKUN || !isLetter(sb.charAt(letter))) {
                continue;
            }
            char before = sb.charAt(letter - 2);
            if (!isLetter(before) || "\u0627\u0671\u0648\u064A\u0649".indexOf(before) >= 0
                    || before == '\u0644' && isArticle(sb, letter - 2)) {
                continue;
            }
            if (written.indexOf(SHADDA) >= 0) {
                sb.setCharAt(letter - 1, FATHA);
                participle(sb, letter - 2);
            } else {
                sb.deleteCharAt(i--);
            }
        }
        String said = sb.toString();
        return written.indexOf(SHADDA) >= 0 ? ORDER.matcher(said).replaceFirst("$1\u064E$2") : said;
    }

    /** فِعِّلْ: no word begins so but those of سِكِّين's form; it is the order فَعِّلْ. */
    private static final java.util.regex.Pattern ORDER = java.util.regex.Pattern.compile(
            "^((?:[\u0648\u0641]\u064E)?[\u0621-\u064A])\u0650([\u0621-\u064A](?:\u0651\u0650|\u0650\u0651)(?!\u064A))");

    /** The lam at {@code lam} is the article's (الْـ, بِالْـ, لِلْـ). */
    private static boolean isArticle(CharSequence word, int lam) {
        int i = lam - 1;
        while (i >= 0 && isMark(word.charAt(i))) {
            i--;
        }
        if (i < 0) {
            return false;
        }
        char c = word.charAt(i);
        return (c == '\u0627' || c == '\u0671' || c == '\u0644') && i <= 4;
    }

    /** The meem of مُفَعَّل and the first letter of يُفَعِّل have a damma; they had been read as in مِفْعَل and يَفْعِل. */
    private static void participle(StringBuilder word, int second) {
        int i = second - 1;
        while (i >= 0 && isMark(word.charAt(i))) {
            i--;
        }
        if (i < 0) {
            return;
        }
        char first = word.charAt(i);
        int next = second + 1;
        while (next < word.length() && isMark(word.charAt(next))) {
            next++;
        }
        boolean kasra = false;
        for (int k = next + 1; k < word.length() && isMark(word.charAt(k)); k++) {
            kasra |= word.charAt(k) == KASRA;
        }
        if (first != '\u0645' && !(kasra && "\u064A\u062A\u0646".indexOf(first) >= 0)) {
            return;
        }
        if (i + 1 < second && (word.charAt(i + 1) == KASRA || word.charAt(i + 1) == FATHA)) {
            word.setCharAt(i + 1, DAMMA);
        }
    }
}
