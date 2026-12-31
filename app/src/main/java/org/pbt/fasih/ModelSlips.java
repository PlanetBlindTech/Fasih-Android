package org.pbt.fasih;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Two slips of the diacritizer that the sentence itself shows, put right in words the writer left without marks:
 * an order after an order («افتح الملف ثم استمع إليه») read as a past verb, and a short noun with tanween on its alif
 * maqsura («ضحىً») read as a verb.
 */
final class ModelSlips {
    private static final String L = "[\u0621-\u063A\u0641-\u064A]";
    /** A letter that is no long vowel and no alif: a root letter that carries its vowel. */
    private static final String R = "[\u0628\u062A-\u063A\u0641-\u0647]";

    /**
     * The sentence begins with an order: an alif, a letter with sukun, and a last letter with sukun, or with the kasra
     * that joins it to a word beginning with an alif (اضْغَطْ عَلَى، افْتَحِ الْمِلَفَّ).
     */
    private static final Pattern ORDER_FIRST = Pattern.compile("^[^\u0621-\u064A\u0671]*(?:[\u0648\u0641]\u064E?)?[\u0627\u0671][\u064F\u0650]?"
            + "(?!\u0644)" + R + "\u0652(?:" + R + "[\u064B-\u0652]{1,2}){1,3}(?:(?<=\u0652)\\s|(?<=[^\u0651]\u0650)\\s+[\u0627\u0671])");
    /** استمع، انتظر، انتقل، استخرج: a derived verb of three root letters in the past, right after ثم. */
    private static final Pattern PAST_AFTER_THUMMA = Pattern.compile("(?<=\\s\u062B\u064F\u0645\u0651?\u064E\u0651?\\s)"
            + "([\u0627\u0671]\u0650?(?:\u0633\u0652\u062A\u064E" + R + "\u0652|" + R + "\u0652[\u062A\u0637\u062F]\u064E|\u0646\u0652" + R + "\u064E)"
            + R + ")\u064E(" + R + ")\u064E(?=\\s|$)");

    private static final Pattern SHORT_NOUN = Pattern.compile("(?<![\u0621-\u0652\u0670\u0671])((?:[\u0648\u0641\u0628\u0644\u0643][\u064E\u0650]?)?)(" + R + ")([\u064E-\u0650]?)(" + R
            + ")[\u0651\u0652]*\u064B[\u0651\u0652]*\u0649(?![\u0621-\u0652\u0670\u0671])");
    /** هدى، ضحى، سدى، تقى: said with a damma. */
    private static final String WITH_DAMMA = " \u0647\u062F \u0636\u062D \u0633\u062F \u062A\u0642 ";

    private ModelSlips() {
    }

    /** {@code read}: {@code written} with its marks, the tanween already before its alif maqsura. */
    static String fix(String written, String read) {
        if (written == null || read == null) {
            return read;
        }
        return shortNouns(written, orders(written, read));
    }

    private static String orders(String written, String read) {
        if (read.indexOf("\u062B\u064F\u0645") < 0 || !ORDER_FIRST.matcher(read).find()) {
            return read;
        }
        Matcher m = PAST_AFTER_THUMMA.matcher(read);
        StringBuffer sb = null;
        while (m.find()) {
            boolean own = unmarked(written, bare(m.group()));
            sb = sb == null ? new StringBuffer() : sb;
            m.appendReplacement(sb, own ? "$1\u0650$2\u0652" : "$0");
        }
        return sb == null ? read : m.appendTail(sb).toString();
    }

    private static String shortNouns(String written, String read) {
        if (read.indexOf("\u064B") < 0 || read.indexOf('\u0649') < 0) {
            return read;
        }
        Matcher m = SHORT_NOUN.matcher(read);
        StringBuffer sb = null;
        while (m.find()) {
            String root = m.group(2) + m.group(4);
            boolean named = WITH_DAMMA.contains(" " + root + " ") && unmarkedButTanween(written, bare(m.group()));
            sb = sb == null ? new StringBuffer() : sb;
            m.appendReplacement(sb, m.group(1) + m.group(2) + (named ? "\u064F" : m.group(3)) + m.group(4) + "\u064B\u0649");
        }
        return sb == null ? read : m.appendTail(sb).toString();
    }

    /** The word stands in the text with no mark at all. */
    private static boolean unmarked(String written, String word) {
        return Pattern.compile("(?<![\u0621-\u0652\u0670\u0671])" + word.replace('\u0671', '\u0627') + "(?![\u0621-\u0652\u0670\u0671])").matcher(written).find();
    }

    /** The word stands in the text with no mark but the tanween at its end. */
    private static boolean unmarkedButTanween(String written, String word) {
        int n = word.length();
        return Pattern.compile("(?<![\u0621-\u0652\u0670\u0671])" + word.substring(0, n - 1) + "(?:\u064B\u0649|\u064E?\u0649\u064B)").matcher(written).find();
    }

    private static String bare(String word) {
        return RegexCache.of("[\u064B-\u0652\u0670]").matcher(word).replaceAll("");
    }
}
