package org.pbt.fasih;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * «مجموعة بصمة متطوع»: a feminine noun followed by the name of a person in the masculine («بصمة متطوع») is joined to it
 * and carries no tanween. The diacritizer, which takes «متطوع» for an adjective, gave it one; an adjective of a
 * feminine noun would itself be feminine. Only where the sentence leaves no doubt: the second word closes its clause,
 * the first follows no word that could make it an adjective or the beginning of a sentence turned round
 * («لكل مجموعة مشرف»), and the writer put no marks on either.
 */
final class JoinedNouns {
    private static final String MARK = "\u064B-\u0652\u0670";
    /** ...ة with a damma or a kasra doubled, then a word without the article. */
    private static final Pattern PAIR = Pattern.compile("(?<![\u0621-\u0652\u0670\u0671])([\u0621-\u063A\u0641-\u0652\u0670\u0671]{3,}\u0629)([\u064C\u064D]) "
            + "([\u0621-\u063A\u0641-\u0652\u0670\u0671]{3,})(?=\\s*(?:$|[.\u060C\u061B:!?\u061F\n\r]))");
    private static final Pattern MARKS = Pattern.compile("[" + MARK + "]");
    /** متطوع، مبرمج، مشترك، متطوعين: begins with a meem that carries a damma, no feminine or adverbial ending. */
    private static final Pattern PARTICIPLE = Pattern.compile("\u0645\u064F(?:[\u0621-\u063A\u0641-\u064A][" + MARK + "]*){2,6}");
    /** مكفوفين، معاقين. */
    private static final Pattern PLURAL = Pattern.compile("\u0645[" + MARK + "]*(?:[\u0621-\u063A\u0641-\u064A][" + MARK + "]*){2,6}\u0650\u064A\u0652?\u0646\u064E?\u0652?");

    /** Names of persons that are no adjective of a feminine noun. */
    private static final Set<String> PERSONS = words("شاعر كاتب عالم قارئ صائم طالب لاعب فقير كفيف يتيم طبيب شاب أيتام");
    /** Said of a woman without the feminine ending, or no person at all. */
    private static final Set<String> NOT_JOINED = words("مرضع مطفل متئم معصر مثقل محال ممكن مباشر مهم مجاور مقابل محتمل معين مؤقت مجدد مبكر مماثل متبادل");
    /** Men and groups of men written with ة: an adjective after them is masculine («أساتذة متطوعين»، «داعية مصري»). */
    private static final Set<String> MASCULINE = words("خليفة علامة داعية طاغية نابغة رحالة راوية داهية حمزة طلحة أسامة معاوية عبيدة حذيفة قتادة عكرمة ربيعة عتبة شعبة سلمة عروة مسلمة أمية نخبة"
            + " طلبة كتبة سحرة قتلة حملة ورثة ظلمة فسقة فجرة كفرة عجزة سادة قادة باعة مارة صاغة حفظة خدمة سفلة إخوة فتية صبية غلمة أئمة أعزة أحبة أجنة أدلة أشقة بحارة مغاربة ملائكة متصوفة معتزلة مشايخة"
            + " أحد ثلاثة أربعة خمسة ستة سبعة ثمانية تسعة عشرة مئة مائة بضعة عدة جماعة ثلة فئة طائفة أقلية أكثرية أغلبية");
    /** With these before the first word the second begins something new («لكل مجموعة مشرف»، «ليس في قرية طبيب»). */
    private static final Set<String> EACH = words("كل لكل بكل ولكل وكل فلكل أي أية بأي لأي كم");
    private static final Set<String> PREPOSITIONS = words("في على من إلى عن مع عند لدى بين تحت فوق خلف أمام قبل بعد وفي وعلى ومن وإلى وعن ومع وعند فيه عليه فيها عليها به بها له لها هناك هنا"
            + " حتى منذ خلال داخل خارج حول ضد دون بدون قرب ليس ليست لا ولا ما");

    private static final Pattern DEFINITE = Pattern.compile("^[\u0648\u0641]?(?:[\u0628\u0643]?\u0627\u0644|\u0644\u0644)");

    private JoinedNouns() {
    }

    private static Set<String> words(String list) {
        return new HashSet<>(Arrays.asList(list.split(" ")));
    }

    /** {@code read}: {@code written} with the diacritizer's marks. */
    static String fix(String written, String read) {
        if (written == null || read == null || read.indexOf('\u0629') < 0
                || read.indexOf('\u064C') < 0 && read.indexOf('\u064D') < 0) {
            return read;
        }
        Matcher m = PAIR.matcher(read);
        StringBuilder out = null;
        int from = 0;
        while (m.find()) {
            if (!joined(m.group(1), m.group(3)) || !clear(read, m.start(), m.group(1))
                    || !unmarked(written, bare(m.group(1)) + " " + bare(m.group(3)))) {
                continue;
            }
            out = out == null ? new StringBuilder(read.length()) : out;
            String second = m.group(3);
            out.append(read, from, m.end(1)).append(m.group(2).charAt(0) == '\u064C' ? '\u064F' : '\u0650').append(' ')
                    .append(second.endsWith("\u064C") || second.endsWith("\u064F") ? second.substring(0, second.length() - 1) + "\u064D" : second);
            from = m.end();
        }
        return out == null ? read : out.append(read, from, read.length()).toString();
    }

    private static boolean joined(String first, String second) {
        String one = bare(first);
        String two = bare(second);
        if (two.startsWith("ال") || NOT_JOINED.contains(two) || MASCULINE.contains(one)) {
            return false;
        }
        char end = two.charAt(two.length() - 1);
        if (end == '\u0629' || end == '\u0649' || end == '\u0627' || end == '\u0621' || end == '\u064A' || two.endsWith("ات") || two.endsWith("ون")
                || second.indexOf('\u064B') >= 0) {
            return false;
        }
        if (PLURAL.matcher(second).matches()) {
            return !brokenPlural(one);
        }
        return PERSONS.contains(two) || PARTICIPLE.matcher(second).matches() && !two.endsWith("ين");
    }

    /** أساتذة، فلاسفة، قضاة: men in the plural. */
    private static boolean brokenPlural(String word) {
        return word.endsWith("اة") || word.length() >= 5 && word.charAt(2) == '\u0627' && word.charAt(0) != '\u0645'
                && word.length() == 6;
    }

    /** Nothing before the first word makes it an adjective, or lets a new part of the sentence begin after it. */
    private static boolean clear(String read, int at, String first) {
        String one = bare(first);
        if (one.startsWith("ل") && first.length() > 1 && first.charAt(1) == '\u0650' || one.startsWith("ب") && first.length() > 1 && first.charAt(1) == '\u0650') {
            return false;                                   // «لمجموعة مشرف»، «بقرية طبيب»
        }
        List<String> before = new ArrayList<>();
        int end = at;
        while (end > 0 && before.size() < 6) {
            int start = read.lastIndexOf(' ', end - 2) + 1;
            if (start >= end) {
                break;
            }
            String word = read.substring(start, end).trim();
            if (word.isEmpty() || !Character.isLetter(word.charAt(0)) || word.indexOf('\n') >= 0
                    || !Character.isLetter(word.charAt(word.length() - 1)) && MARKS.matcher(word.substring(word.length() - 1)).replaceAll("").length() > 0) {
                break;                                      // the clause begins here
            }
            before.add(word);
            end = start;
        }
        if (before.isEmpty()) {
            return true;
        }
        String last = before.get(0);
        if (last.indexOf('\u064B') >= 0 || last.indexOf('\u064C') >= 0 || last.indexOf('\u064D') >= 0 || DEFINITE.matcher(bare(last)).find()) {
            return false;                                   // «رسالة جديدة»، «الغرفة مفتوحة»: the first word is an adjective
        }
        for (int i = 0; i < before.size(); i++) {
            String word = bare(before.get(i));
            if (EACH.contains(word)) {
                return false;
            }
            if (PREPOSITIONS.contains(word) && i == before.size() - 1) {
                return false;                               // «في غرفة مريض»: the clause may be turned round
            }
        }
        return true;
    }

    private static boolean unmarked(String written, String words) {
        return written.replace('\u0671', '\u0627').contains(words);
    }

    private static String bare(String word) {
        return MARKS.matcher(word).replaceAll("").replace('\u0671', '\u0627');
    }
}
