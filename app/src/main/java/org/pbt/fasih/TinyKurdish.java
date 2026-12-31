package org.pbt.fasih;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Kurdish in Arabic letters for the Tiny Voca voices of Smit TV: Sorani and Badini. Numbers, addresses, signs and English words
 * are first written in Kurdish ones; then the sounds of each word are found: every way to read its و and ی and to put the short i
 * that is not written, the best of them by its syllables.
 *
 * <p>After Tiny Voca Fast for Android (Smit TV, Apache-2.0: tvf/frontends/kurdish, ckb and ku) and AsoSoft's G2P.py (MIT, Copyright (C)
 * 2019 Aso Mahmudi, Hadi Veisi: "Automated grapheme-to-phoneme conversion for Central Kurdish based on optimality theory").
 * The voices were trained with these rules: they are not to be changed.
 */
final class TinyKurdish {
    private static final class Table {
        final String[] ones;
        final String[] tens;
        final String[] sizes;
        final String point;
        final String minus;
        final String percent;
        final boolean percentFirst;
        final boolean hundredsApart;
        final Map<String, String> signs = new HashMap<>();
        final Map<String, String> units = new HashMap<>();

        Table(String ones, String tens, String thousand, String point, String minus, String percent, boolean percentFirst, boolean hundredsApart,
              String signs, String units) {
            this.ones = ones.split(" ");
            this.tens = tens.split(" ");
            sizes = new String[]{"ملیار", "ملیۆن", thousand};
            this.point = point;
            this.minus = minus;
            this.percent = percent;
            this.percentFirst = percentFirst;
            this.hundredsApart = hundredsApart;
            pairs(signs, this.signs);
            pairs(units, this.units);
        }
    }

    private static void pairs(String list, Map<String, String> to) {
        for (String e : list.split("\\|")) {
            to.put(e.substring(0, e.indexOf('~', 1)), e.substring(e.indexOf('~', 1) + 1));
        }
    }

    private static final Table SORANI = new Table("سفر یەک دوو سێ چوار پێنج شەش حەوت هەشت نۆ دە یازدە دوازدە سێزدە چواردە پازدە شازدە حەڤدە هەژدە نۆزدە",
            "- - بیست سی چل پەنجا شەست حەفتا هەشتا نەوەد", "هەزار", "پۆینت", "سالب", "لە سەدا", true, true,
            ".~خاڵ|/~سلاش|@~ئەت|-~داش|_~ژێرهێڵ|:~دوو خاڵ|?~نیشانەی پرسیار|=~یەکسانە|&~و|%~لە سەدا|#~هاشتاگ|+~کۆ|~~تیلدە",
            "km~کیلۆمەتر|kg~کیلۆگرام|cm~سانتیمەتر|mm~میلیمەتر");
    private static final Table BADINI = new Table("سفر ئێک دوو سێ چار پێنج شەش حەفت هەشت نەه دەه یازدە دوازدە سێزدە چاردە پازدە شازدە هەڤدە هەژدە نۆزدە",
            "- - بیست سیه چل پێنجی شێست حەفتێ هەشتێ نۆت", "هزار", "پوینت", "سالب", "ژ سەدێ", false, false,
            ".~خال|/~سلاش|@~ئەت|-~داش|_~بن خێز|:~دوو خال|?~نیشانا پرسیارێ|=~یەکسانە|&~و|%~ژ سەدێ|#~هاشتاگ|+~زێدە|~~تیلدە",
            "km~کیلۆمەتر|kg~کیلۆگرام|cm~سانتیمەتر|mm~ملیمەتر");
    private static final Map<String, String> MONEY = new HashMap<>();
    private static final Map<String, String> LETTERS = new HashMap<>();

    static {
        pairs("$~دۆلار|€~یۆرۆ|£~پاوەند", MONEY);
        pairs("ا~ئەلف|ئ~هەمزە|ب~بێ|پ~پێ|ت~تێ|ث~سێ|ج~جیم|چ~چیم|ح~حێ|خ~خێ|د~داڵ|ر~ڕێ|ڕ~ڕێی گەورە|ز~زێ|ژ~ژێ|س~سین|ش~شین|ص~ساد|ض~زاد|ط~تا|ظ~زا|ذ~زاڵ|ع~عەین|غ~غەین|ف~فێ|"
                + "ڤ~ڤێ|ق~قاف|ک~کاف|ك~کاف|گ~گاف|ل~لام|ڵ~لامی گەورە|م~میم|ن~نوون|ه~هێ|و~واو|ۆ~ئۆ|ی~یێ|ي~یێ|ێ~ئێ|ە~ئە", LETTERS);
    }

    private final Table table;
    private final boolean badini;
    private final TinyText.Reader reader;

    TinyKurdish(boolean badini, TinyText.Reader reader) {
        this.badini = badini;
        this.reader = reader;
        table = badini ? BADINI : SORANI;
    }

    // ---- what is not a word, in words

    private static final Pattern ADDRESS = Pattern.compile("(?<![\\p{L}\\p{N}_@.])(?:https?://\\S+|www\\.\\S+|[A-Za-z0-9_.+-]+@[A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)+"
            + "|[a-z][A-Za-z0-9_-]*(?:\\.[A-Za-z0-9_-]+)*\\.(?:krd|iq|tr|com|org|net|info|io|app|dev|tv|co|edu|gov)\\b(?:/\\S*)?)", Pattern.CASE_INSENSITIVE);
    private static final String N = "[0-9]+(?:,[0-9]{3})*(?:\\.[0-9]+)?";
    private static final Pattern MONEY_FIRST = Pattern.compile("([$€£])\\s?(" + N + ")(?![0-9.,]*[0-9])");
    private static final Pattern MONEY_LAST = Pattern.compile("(" + N + ")\\s?([$€£])");
    private static final Pattern UNIT = Pattern.compile("([0-9])\\s?(km|kg|cm|mm)(?![\\p{L}\\p{N}])", Pattern.CASE_INSENSITIVE);
    private static final Pattern PERCENT = Pattern.compile("(?<![0-9.,])%\\s?(" + N + ")|(" + N + ")\\s?%");
    private static final Pattern MINUS = Pattern.compile("(?<![\\p{L}\\p{N}_.,)-])[-−](?=[0-9])");
    private static final Pattern VERSION = Pattern.compile("(?<![0-9.,])([0-9]+(?:\\.[0-9]+){2,})(?![0-9,])");
    private static final Pattern AMOUNT = Pattern.compile("(?<![0-9.,])" + N + "(?![0-9]|[.,][0-9])");
    private static final Pattern DIGITS = Pattern.compile("[0-9]+");
    private static final Pattern SIGN = Pattern.compile("[@%&=+#~/_]");
    private static final Pattern IN_ADDRESS = Pattern.compile("[\\p{L}\\p{Nl}\\p{No}]+|[0-9]+|.");

    private interface Said {
        String of(Matcher m);
    }

    private static String sub(Pattern p, String text, Said said) {
        Matcher m = p.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuffer b = new StringBuffer();
        do {
            m.appendReplacement(b, Matcher.quoteReplacement(said.of(m)));
        } while (m.find());
        return m.appendTail(b).toString();
    }

    private String number(long n) {
        List<String> parts = new ArrayList<>();
        long size = 1_000_000_000L;
        for (int k = 0; k < 3; k++, size /= 1000) {
            long head = n / size;
            n %= size;
            if (head > 0) {
                parts.add(head == 1 && k == 2 ? table.sizes[k] : number(head) + " " + table.sizes[k]);
            }
        }
        int r = (int) n;
        if (r >= 100) {
            parts.add(r / 100 == 1 ? "سەد" : table.ones[r / 100] + (table.hundredsApart ? " " : "") + "سەد");
            r %= 100;
        }
        if (r >= 20) {
            parts.add(table.tens[r / 10]);
            r %= 10;
            if (r == 0) {
                return join(" و ", parts);
            }
        }
        if (r > 0 || parts.isEmpty()) {
            parts.add(table.ones[r]);
        }
        return join(" و ", parts);
    }

    private static String join(String with, List<String> parts) {
        StringBuilder b = new StringBuilder();
        for (String p : parts) {
            b.append(b.length() == 0 ? "" : with).append(p);
        }
        return b.toString();
    }

    private String digits(String s) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < s.length(); i++) {
            out.add(table.ones[s.charAt(i) - '0']);
        }
        return join(" ", out);
    }

    private String whole(String s) {
        return s.length() > 12 || s.charAt(0) == '0' && s.length() > 1 ? digits(s) : number(Long.parseLong(s));
    }

    private String amount(String written) {
        String w = written.replace(",", "");
        int dot = w.indexOf('.');
        return dot < 0 ? whole(w) : whole(w.substring(0, dot)) + " " + table.point + " " + digits(w.substring(dot + 1));
    }

    /** An ending written on the number stays on it. */
    private static String beside(String text, Matcher m, String said) {
        char after = m.end() < text.length() ? text.charAt(m.end()) : ' ';
        return " " + said + (after >= '\u0600' && after <= '\u06FF' && Character.isLetter(after) ? "" : " ");
    }

    private String address(String address) {
        int end = address.length();
        while (end > 0 && ".,;:!?)\"'".indexOf(address.charAt(end - 1)) >= 0) {
            end--;
        }
        List<String> out = new ArrayList<>();
        Matcher m = IN_ADDRESS.matcher(address.substring(0, end));
        while (m.find()) {
            String sign = table.signs.get(m.group());
            out.add(sign == null ? m.group() : sign);
        }
        return " " + join(" ", out) + " " + address.substring(end);
    }

    String words(String given) {
        StringBuilder western = new StringBuilder(given.length());
        for (int i = 0; i < given.length(); i++) {
            char c = given.charAt(i);
            western.append(c > 127 && Character.getType(c) == Character.DECIMAL_DIGIT_NUMBER ? (char) ('0' + Character.digit(c, 10)) : c);
        }
        String text = western.toString();
        text = RegexCache.of("(?<=[0-9])٬(?=[0-9]{3})").matcher(text).replaceAll(",");
        text = RegexCache.of("(?<=[0-9])٫(?=[0-9])").matcher(text).replaceAll(".").replace("٪", "%");
        text = sub(ADDRESS, text, m -> address(m.group()));
        text = sub(MONEY_FIRST, text, m -> m.group(2) + " " + MONEY.get(m.group(1)) + " ");
        text = sub(MONEY_LAST, text, m -> m.group(1) + " " + MONEY.get(m.group(2)) + " ");
        text = RegexCache.of("(?<![0-9:])([0-9]{1,2}):00(?![0-9:])").matcher(text).replaceAll("$1");
        text = RegexCache.of("(?<=[0-9])[:/](?=[0-9])").matcher(text).replaceAll(" ");
        text = sub(UNIT, text, m -> m.group(1) + " " + table.units.get(m.group(2).toLowerCase(Locale.ROOT)) + " ");
        text = sub(PERCENT, text, m -> {
            String n = m.group(1) != null ? m.group(1) : m.group(2);
            return table.percentFirst ? " " + table.percent + " " + n + " " : " " + n + " " + table.percent + " ";
        });
        text = MINUS.matcher(text).replaceAll(table.minus + " ");
        text = sub(VERSION, text, m -> m.group().replace(".", " " + table.point + " "));
        final String before = text;
        text = sub(AMOUNT, text, m -> beside(before, m, amount(m.group())));
        final String rest = text;
        text = sub(DIGITS, text, m -> beside(rest, m, whole(m.group())));
        return sub(SIGN, text, m -> " " + table.signs.get(m.group()) + " ");
    }

    // ---- English words, as Kurdish would write them

    private static final Map<String, String> ENGLISH = new HashMap<>();
    private static final Pattern ENGLISH_SOUND;
    private static final Pattern SWITCH = Pattern.compile("\\((?:_?[a-z]_?){2,3}(?:-(?:_?[a-z0-9]_?)+)*\\)");
    private static final Pattern LATIN = Pattern.compile("[A-Za-z]+(?:['’][A-Za-z]+)?");
    private static final Map<Character, String> PLAIN = new HashMap<>();

    static {
        pairs("aɪɚ~ایەر|aɪə~ایە|tʃ~چ|dʒ~ج|aɪ~ای|aʊ~او|ɔɪ~ۆی|eɪ~ەی|oʊ~ۆ|əʊ~ۆ|iː~ی|uː~وو|ɑː~ا|ɔː~ۆ|ɜː~ێر|oː~ۆ|əl~ڵ|ɚ~ەر|ɝ~ێر|ɐ~ە|ə~ە|ʌ~ە|æ~ا|ɑ~ا|ɒ~ۆ|ɔ~ۆ|ɛ~ێ|e~ێ|ɪ~ی|i~ی|"
                + "ᵻ~ی|ʊ~و|u~و|o~ۆ|a~ا|p~پ|b~ب|t~ت|ɾ~ت|d~د|k~ک|ɡ~گ|f~ف|v~ڤ|θ~س|ð~ز|s~س|z~ز|ʃ~ش|ʒ~ژ|h~ه|m~م|n~ن|ŋ~نگ|l~ل|ɫ~ڵ|ɹ~ر|r~ر|w~و|j~ی|x~خ", ENGLISH);
        List<String> keys = new ArrayList<>(ENGLISH.keySet());
        Collections.sort(keys, (a, b) -> b.length() - a.length());
        ENGLISH_SOUND = Pattern.compile(join("|", keys));
        String plain = "łlđdøoæeœoıiðdþtəe";
        for (int i = 0; i < plain.length(); i += 2) {
            PLAIN.put(plain.charAt(i), String.valueOf(plain.charAt(i + 1)));
        }
        PLAIN.put('ß', "ss");
    }

    private String english(String word) {
        String ipa = reader == null ? null : reader.sounds("en-us", word, false);
        List<String> out = new ArrayList<>();
        for (String said : RegexCache.of("\\s+").split(ipa == null ? "" : SWITCH.matcher(ipa).replaceAll(" ").trim())) {
            said = RegexCache.of("[_ˈˌ\u0329ʲʔ]").matcher(Normalizer.normalize(said, Normalizer.Form.NFC)).replaceAll("");
            StringBuilder letters = new StringBuilder();
            Matcher m = ENGLISH_SOUND.matcher(said);
            while (m.find()) {
                letters.append(ENGLISH.get(m.group()));
            }
            if (letters.length() > 0) {
                out.add(("aɑæɐəʌɒɔɛeɪiᵻʊuoɜɚɝ".indexOf(said.charAt(0)) >= 0 ? "ئ" : "") + letters);
            }
        }
        return join(" ", out);
    }

    /** Latin letters without the accents that Kurdish does not have. */
    private static String plainLatin(String text) {
        StringBuilder b = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 128 || !Character.isLetter(c) || c > 0x24F && !(c >= 0x1E00 && c <= 0x1EFF)) {
                b.append(c);
                continue;
            }
            int at = b.length();
            for (char x : Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFKD).toCharArray()) {
                if (x < 128) {
                    b.append(x);
                }
            }
            if (b.length() == at) {
                String near = PLAIN.get(Character.toLowerCase(c));
                b.append(near == null ? "" : near);
            }
        }
        return b.toString();
    }

    // ---- AsoSoft's reading of a word

    private static final String V = "aeêouûiîȯė";            // its vowels, in its Latin letters
    private static final String[][] NORMAL = {
            {"  +", " "}, {"دٚ", "ڎ"}, {"گٚ", "ڴ"}, {"(^|\\s)چ بکە", "$1چبکە"}, {"َ", "ە"}, {"ِ", "ی"}, {"ُ", "و"}, {"ء", "ئ"}, {"أ", "ئە"}, {"إ", "ئی"},
            {"آ", "ئا"}, {"ظ|ذ|ض", "ز"}, {"ص|ث", "س"}, {"ط", "ت"}, {"ك", "ک"}, {"ي|ى", "ی"}, {"ه\u200C", "ە"}, {"ھ", "ه"}, {"ـ", ""}, {"؟", "?"},
            {"،", ","}, {"؛", ";"}, {"\\r", ""}};
    private static final String[][] CERTAIN = {
            {"حەییی", "ḧeyyî"}, {"تەییی", "teyyî"}, {"ئاگر", "ʔagir"}, {"قانع", "qaniƹ"}, {"سالم", "salim"}, {"عاشق", "ƹaşiq"},
            {"ڴ", "ĝ"}, {"ڎ", "đ"}, {"ۉ", "ŵ"}, {"ݵ", "ė"}, {"ݸ", "ȯ"}, {"ۊ", "ü"}, {"ئ", "ʔ"}, {"ب", "b"}, {"پ", "p"}, {"ت", "t"}, {"ج", "c"}, {"چ", "ç"},
            {"ح", "ḧ"}, {"خ", "x"}, {"د", "d"}, {"ر", "r"}, {"ڕ", "ř"}, {"ز", "z"}, {"ژ", "j"}, {"س", "s"}, {"ش", "ş"}, {"ع", "ƹ"}, {"غ", "ẍ"}, {"ف", "f"},
            {"ڤ", "v"}, {"ق", "q"}, {"ک", "k"}, {"گ", "g"}, {"ل", "l"}, {"ڵ", "ł"}, {"م", "m"}, {"ن", "n"}, {"ه", "h"}, {"ا", "a"}, {"ۆ", "o"}, {"ە", "e"},
            {"ێ", "ê"}, {"^ی", "y"}, {"^و", "w"}, {"(?<=[aeêo])و", "w"}, {"و(?=[aeêo])", "w"}, {"(?<=[aeêo])ی", "y"}, {"ی(?=[aeêo])", "y"}, {"^([bçdjl])$", "$1i"}};
    private static final Pattern[] NORMAL_P = compile(NORMAL);
    private static final Pattern[] CERTAIN_P = compile(CERTAIN);

    private static Pattern[] compile(String[][] table) {
        Pattern[] out = new Pattern[table.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = Pattern.compile(table[i][0]);
        }
        return out;
    }

    private static String replace(String s, Pattern[] what, String[][] with) {
        for (int i = 0; i < what.length; i++) {
            s = what[i].matcher(s).replaceAll(with[i][1]);
        }
        return s;
    }

    /** و and ی, one or more of them: the ways to read them. */
    private static final String[][] UNCERTAIN = {
            {"ووووو", "uwuwu uwuww uwwuw uwûw wuwwu wuwuw wuwû wûww wwuwu wwuww wwûw wûwu ûwwu ûwuw ûwû"},
            {"وووو", "uwwu uwuw uwû wwuw wwû wuww wuwu wûw ûwu ûww"}, {"ووو", "wuw wwu wû uww uwu ûw"}, {"وو", "wu uw ww û"}, {"و", "u w"},
            {"یی", "îy yî"}, {"ی", "y î"}};

    private static boolean vowel(char c) {
        return V.indexOf(c) >= 0;
    }

    private static List<String> candidates(String gr) {
        gr = replace(gr, CERTAIN_P, CERTAIN);
        List<String> out = new ArrayList<>();
        out.add("");
        for (int at = 0; at < gr.length(); ) {
            String[] ways = null;
            for (String[] u : UNCERTAIN) {
                if (gr.startsWith(u[0], at)) {
                    ways = u[1].split(" ");
                    at += u[0].length();
                    break;
                }
            }
            if (ways == null) {
                ways = new String[]{gr.substring(at, ++at)};
            }
            List<String> next = new ArrayList<>(out.size() * ways.length);
            for (String t : out) {
                char last = t.isEmpty() ? 0 : t.charAt(t.length() - 1);
                boolean after = last != 0 && (vowel(last) || last == 'ü');
                for (String w : ways) {
                    boolean now = vowel(w.charAt(0)) || w.charAt(0) == 'ü';
                    if (!(after && now) && (after || !w.startsWith("ww"))) {
                        next.add(t + w);
                    }
                }
            }
            out = next;
        }
        // the short i between two consonants
        List<String> all = new ArrayList<>();
        for (String c : out) {
            List<String> made = new ArrayList<>();
            if (c.isEmpty()) {
                all.add(c);
                continue;
            }
            made.add(c.substring(0, 1));
            for (int j = 1; j < c.length(); j++) {
                char x = c.charAt(j);
                boolean between = !(vowel(c.charAt(j - 1)) || c.charAt(j - 1) == 'ü') && !(vowel(x) || x == 'ü');
                List<String> next = new ArrayList<>(made.size() * 2);
                for (String t : made) {
                    next.add(t + x);
                    if (between) {
                        next.add(t + 'i' + x);
                    }
                }
                made = next;
            }
            all.addAll(made);
        }
        // its syllables
        int count = all.size();
        for (int i = 0; i < count; i++) {
            String c = ONSET.matcher(all.get(i)).replaceAll("ˈ$1$2");
            if (c.isEmpty() || c.charAt(0) != 'ˈ' && c.charAt(0) != '\n') {
                c = c.isEmpty() ? c : "ˈ" + c;
            }
            all.set(i, c);
            if (OTHER_CUT.matcher(c).find()) {
                all.add(MOVED.matcher(c).replaceAll("$1$2ˈ$3"));
            }
        }
        if (all.size() > 1) {
            List<String> kept = new ArrayList<>(all.size());
            for (int i = 0; i < all.size(); i++) {
                String c = all.get(i);
                if (!(NO_VOWEL.matcher(c).find() || LONG_CODA.matcher(c).find())) {
                    kept.add(c);
                }
            }
            all = kept;
        }
        return all;
    }

    private static final String VS = "[" + V + "]";          // a vowel
    private static final String CS = "[^" + V + "]";         // no vowel
    private static final String CN = "[^" + V + "ˈ]";        // a consonant
    private static final String VX = "[aeêouûiî]";           // as some of its rules have them
    private static final String CX = "[^aeêouûiîˈ]";
    private static final Pattern ONSET = Pattern.compile("([^" + V + "wy][wy]|" + CS + ")(" + VS + ")");
    private static final Pattern OTHER_CUT = Pattern.compile(VS + CS + "?ˈ[^" + V + "wy][wy]");
    private static final Pattern MOVED = Pattern.compile("(" + VS + CS + "?)ˈ([^" + V + "wy])([wy])");
    private static final Pattern NO_VOWEL = Pattern.compile("ˈ[^aeêouûiîüȯė]+(ˈ|$)");
    private static final Pattern LONG_CODA = Pattern.compile("[aeêouûiîüȯė][^aeêouûiîüȯėˈ]{4,}");

    private static final Object[][] PENALTIES = {
            {"ˈ(" + CN + "{2,}[wy]|" + CN + "+[^wy])" + VS, 20}, {CN + "[wy]" + VS + "[wy]" + CN, 20}, {"i", 2}, {"kˈr", 3},
            {CN + "ˈsiˈtaˈ?n", 3}, {"yu", 5}, {"uy", 5}, {"yi", 5}, {"wu", 5}, {"wi", 2}, {"iw", 2}, {"wû", 5}, {"uˈwî", 1},
            {CS + "ˈyî", 3}, {"(?<!^)ˈ[^aeêouûiî][wy]", 3}, {"[^aeêouûiî]ˈ[^aeêouûiî][y][aeêouûî]", 2}, {"[^aeêouûiî]wîˈw", 3},
            {"[^aeêouûiî]ixˈ", 2}, {"^ˈhe(ł[^aeêouûiîˈ]ˈ|ˈłi)", 3}, {"rn", 5}, {"[aêoûî][w]" + CX, 5}, {"uw(ˈ|$)", 5}, {VX + CX + "ˈriˈ", 5}};
    private static final Pattern[] PENALTY_P = new Pattern[PENALTIES.length];
    private static final Pattern CODA3 = Pattern.compile(VS + CN + "{3}");
    private static final Pattern CODA = Pattern.compile("(?<=" + VS + ")" + CN + "{2,}");
    private static final Pattern ENDS_WELL = Pattern.compile("(rift|neft|kurt|girt|xirt|germ|term|port)");
    private static final Pattern ENDING = Pattern.compile(VS + "([^aeêouûiîyȯėˈ]m|[^aeêouûiîysşxwˈ]t)$");
    private static final Pattern CLUSTER_1 = Pattern.compile("(" + CX + ")ˈ(" + CX + ")i(" + CX + ")");
    private static final Pattern CLUSTER_2 = Pattern.compile("(" + CX + ")(" + CX + ")ˈ(" + CX + ")");
    private static final Pattern CLUSTER_3 = Pattern.compile("(" + CX + ")ˈ(" + CX + ")iˈ(" + CX + ")");
    private static final Pattern CLUSTER_4 = Pattern.compile(VX + "ˈ(" + CX + ")i(" + CX + ")ˈ(" + CX + ")");

    static {
        for (int i = 0; i < PENALTIES.length; i++) {
            PENALTY_P[i] = Pattern.compile((String) PENALTIES[i][0]);
        }
    }

    /** How open a sound is: a syllable falls from its vowel to its end. */
    private static int sonority(char c) {
        return "wy".indexOf(c) >= 0 ? 6 : "lłrř".indexOf(c) >= 0 ? 5 : "mn".indexOf(c) >= 0 ? 4 : "fvszşjxẍƹḧh".indexOf(c) >= 0 ? 3 : "cç".indexOf(c) >= 0 ? 2 : 1;
    }

    private static int count(Pattern p, String s) {
        int n = 0;
        for (Matcher m = p.matcher(s); m.find(); ) {
            n++;
        }
        return n;
    }

    private static int penalty(String c) {
        int p = 0;
        for (int i = 0; i < PENALTY_P.length; i++) {
            p += count(PENALTY_P[i], c) * (Integer) PENALTIES[i][1];
        }
        if (!c.equals("ˈpoynt")) {
            p += count(CODA3, c) * 10;
        }
        for (Matcher m = CODA.matcher(c); m.find(); ) {
            String coda = m.group();
            for (int j = 0; j + 1 < coda.length(); j++) {
                p += sonority(coda.charAt(j)) <= sonority(coda.charAt(j + 1)) ? 10 : 0;
            }
        }
        if (!ENDS_WELL.matcher(c).find()) {
            p += count(ENDING, c) * 3;
        }
        Matcher m = CLUSTER_1.matcher(c);
        if (m.find() && sonority(m.group(2).charAt(0)) > sonority(m.group(3).charAt(0))) {
            p += 3;
        }
        m = CLUSTER_2.matcher(c);
        if (m.find() && sonority(m.group(1).charAt(0)) > sonority(m.group(2).charAt(0))) {
            p += 3;
        }
        m = CLUSTER_3.matcher(c);
        if (m.find() && sonority(m.group(1).charAt(0)) > sonority(m.group(2).charAt(0)) && sonority(m.group(2).charAt(0)) > sonority(m.group(3).charAt(0))) {
            p += 3;
        }
        m = CLUSTER_4.matcher(c);
        if (m.find() && sonority(m.group(3).charAt(0)) >= sonority(m.group(2).charAt(0))) {
            p += 3;
        }
        return p;
    }

    private static String best(String gr) {
        String best = null;
        int least = Integer.MAX_VALUE;
        for (String c : candidates(gr)) {
            int p = penalty(c);
            if (p < least) {
                least = p;
                best = c;
            }
        }
        return best == null ? gr : best;
    }

    // ---- the sounds

    private static final String SAID = "[a-zêîûçşřłḧẍƹʔ]";
    private static final Pattern IS_SAID = Pattern.compile(SAID);
    private static final Pattern OPEN = Pattern.compile("[^اەۆێ](?=[^اەۆێ])");
    private static final Pattern EITHER = Pattern.compile("[وی]");
    private static final Pattern VOWEL_PAIR = Pattern.compile("([اەۆێ])(?=[اەۆێ])");
    private static final Pattern LONG_U = Pattern.compile("uw(?=[ˈ.]?(?:[^aeêouûiîwy.ˈ]|$))");
    private static final Pattern BADINI_I;
    private static final Map<String, String> BADINI_OWN = new HashMap<>();
    private static final Set<String> LEANS = new HashSet<>(Arrays.asList("we", "le", "be", "ke", "bo", "û", "u"));
    private static final Set<String> BADINI_LEANS = new HashSet<>(LEANS);
    /** A sound of its Latin letters -> the symbol that stands for it in the model, whose table is the Russian one. */
    private static final Map<Character, String> SYMBOL = new HashMap<>();

    static {
        String k = "[ʔbptcçḧxdrřzjsşƹẍfvqkglłmnhw]";
        BADINI_I = Pattern.compile("(?<=" + k + ")y(?=[aeê]n?$)|(?<=^" + k + ")y(?=[aeêouûiî])");
        pairs("و~û|نوی~nwî|خودێ~xudê|دونیا~dunya|دونیایێ~dunyayê|دنیا~dunya|هاتنە~hatine|هاتبوو~hatibû|نەرم~nerm|مەزنی~mezinî|نمایش~nimayiş|پرسیار~pirsyar|بەرپرسیار~berpirsyar",
                BADINI_OWN);
        BADINI_LEANS.addAll(Arrays.asList("bi", "di", "li", "ji", "ku", "ya", "yê", "yên", "da", "dê", "řa"));
        Map<String, String> all = new HashMap<>();
        pairs("ʔ~pʲ|b~b|p~p|t~t|c~ɡʲ|ç~tɕ|ḧ~ɕ|x~x|d~d|r~r|ř~rʲ|z~z|j~ʐ|s~s|ş~ʂ|ƹ~dʲ|ẍ~zʲ|f~f|v~v|q~kʲ|k~k|g~ɡ|l~l|ł~lʲ|m~m|n~n|w~vʲ|u~ə|û~u|o~o|h~xʲ|y~j|a~a|e~ɐ|ê~e|i~ɨ|î~i", all);
        for (Map.Entry<String, String> e : all.entrySet()) {
            SYMBOL.put(e.getKey().charAt(0), e.getValue());
        }
    }

    private static final int MOST_KEPT = 2048;
    private static final Map<String, String> KNOWN = new LinkedHashMap<String, String>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MOST_KEPT;
        }
    };

    /** A word in AsoSoft's Latin letters; one too long to be a word goes through it in halves, as its time doubles with each letter. */
    private static String latin(String word) {
        synchronized (KNOWN) {
            String known = KNOWN.get(word);
            if (known != null) {
                return known;
            }
        }
        String said;
        if (word.length() > 5 && count(OPEN, word) + count(EITHER, word) > 14) {
            said = latin(word.substring(0, word.length() / 2)) + latin(word.substring(word.length() / 2));
        } else {
            said = best(word);
            if (!IS_SAID.matcher(said).find()) {
                said = best(VOWEL_PAIR.matcher(word).replaceAll("$1ئ"));
            }
            if (!IS_SAID.matcher(said).find() && word.length() > 1) {
                StringBuilder b = new StringBuilder();
                for (int i = 0; i < word.length(); i++) {
                    b.append(latin(word.substring(i, i + 1)));
                }
                said = b.toString();
            }
            said = LONG_U.matcher(said).replaceAll("û").replace("ˈ", "").replace(".", "");
        }
        synchronized (KNOWN) {
            KNOWN.put(word, said);
        }
        return said;
    }

    private String said(String word) {
        if (!badini) {
            return latin(word);
        }
        String own = BADINI_OWN.get(word);
        if (own != null) {
            return own;
        }
        String s = BADINI_I.matcher(latin(word)).replaceAll("iy");
        return s.startsWith("r") ? "ř" + s.substring(1) : s;
    }

    private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{Nl}\\p{No}]+|[,.?!;:\"()…—]");
    private static final String VOWELS = "aeêouûiî";

    /** The words with their sounds, already the model's symbols, and the marks between them. */
    List<TinyArabic.Piece> pieces(String text) {
        String t = text.trim();
        String letter = t.length() == 1 ? LETTERS.get(t) : null;
        text = letter != null ? letter : text;
        if (badini) {
            text = RegexCache.of("[\"()']").matcher(Normalizer.normalize(text, Normalizer.Form.NFKC).replace("\u200C", "").replace("ـ", "")).replaceAll(" ");
        }
        text = words(plainLatin(text));
        text = sub(LATIN, text, m -> " " + english(m.group()) + " ");
        text = text.replace('ة', 'ە').replace('ؤ', 'ۆ').replace('ٱ', 'ا').replace('ہ', 'ه').replace('ۋ', 'ڤ').replace("ڭ", "نگ");
        List<TinyArabic.Piece> out = new ArrayList<>();
        List<String> sounds = null;
        List<Integer> levels = null;
        List<List<String>> allSounds = new ArrayList<>();
        List<List<Integer>> allLevels = new ArrayList<>();
        List<Character> marks = new ArrayList<>();
        char lastLetter = 0;
        Matcher m = TOKEN.matcher(replace(text, NORMAL_P, NORMAL));
        while (m.find()) {
            String token = m.group();
            if (!Character.isLetter(token.charAt(0)) && token.length() == 1 && ",.?!;:\"()…—".contains(token)) {
                allSounds.add(null);
                allLevels.add(null);
                marks.add(token.charAt(0));
                sounds = null;
                continue;
            }
            if (token.equals("و") && sounds != null && !sounds.isEmpty()) {     // "and" leans on the word before it
                boolean v = VOWELS.indexOf(lastLetter) >= 0;
                sounds.add(v ? "vʲ" : "ə");
                levels.add(0);
                lastLetter = v ? 'w' : 'u';
                continue;
            }
            String s = said(token);
            sounds = new ArrayList<>();
            levels = new ArrayList<>();
            StringBuilder kept = new StringBuilder();
            for (int i = 0; i < s.length(); i++) {
                if (SYMBOL.containsKey(s.charAt(i))) {
                    kept.append(s.charAt(i));
                }
            }
            int stressed = -1;
            boolean leans = (badini ? BADINI_LEANS : LEANS).contains(s);
            for (int i = 0; i < kept.length(); i++) {
                char c = kept.charAt(i);
                char next = i + 1 < kept.length() ? kept.charAt(i + 1) : 0;
                sounds.add(c == 'n' && (next == 'k' || next == 'g') ? "nʲ" : SYMBOL.get(c));
                levels.add(0);
                stressed = VOWELS.indexOf(c) >= 0 ? i : stressed;
            }
            if (stressed >= 0 && !leans) {
                levels.set(stressed, 1);
            }
            lastLetter = kept.length() == 0 ? 0 : kept.charAt(kept.length() - 1);
            allSounds.add(sounds);
            allLevels.add(levels);
            marks.add((char) 0);
        }
        int lastWord = allSounds.size() - 1;
        while (lastWord >= 0 && (allSounds.get(lastWord) == null || allSounds.get(lastWord).isEmpty())) {
            lastWord--;
        }
        for (int i = 0; i < allSounds.size(); i++) {
            if (allSounds.get(i) == null) {
                mark(marks.get(i), i < lastWord, out);
            } else if (!allSounds.get(i).isEmpty()) {
                int[] l = new int[allLevels.get(i).size()];
                for (int k = 0; k < l.length; k++) {
                    l[k] = allLevels.get(i).get(k);
                }
                out.add(new TinyArabic.Piece(allSounds.get(i), l, true));
            }
        }
        return out;
    }

    /** One mark between two words, and one at the end: as in the sentences the voices learnt from, where a full stop only ever closed the text. */
    private static void mark(char c, boolean wordsFollow, List<TinyArabic.Piece> out) {
        if (c == '"' || out.isEmpty()) {
            return;
        }
        boolean ends = ".?!…".indexOf(c) >= 0;
        if ("()—".indexOf(c) >= 0 || ends && wordsFollow) {
            if (!wordsFollow) {
                return;
            }
            c = ',';
            ends = false;
        } else if (c == '…') {
            c = '.';
        }
        char last = out.get(out.size() - 1).mark;
        if (last != 0) {
            if (ends && ".?!".indexOf(last) < 0 || last == ',' && (c == ';' || c == ':')) {
                out.remove(out.size() - 1);
            } else {
                return;
            }
        }
        out.add(new TinyArabic.Piece(c));
    }
}
