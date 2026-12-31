package org.pbt.fasih;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hebrew for the Tiny Voca voice of buzagloidan: numbers and signs in words, then the sounds of the letters. The vowels, which
 * are not written, are told by a small model in the voice's own file (renikud-plus, CC BY 4.0) that sees the whole sentence.
 * Its answers are put together as renikud-onnx does, and the numbers are those of num2words' Hebrew.
 */
final class TinyHebrew {
    /** For each letter: how likely each consonant is, then each vowel, then "not stressed" and "stressed"; null: stopped. */
    interface Letters {
        float[] scores(int[] ids);
    }

    private static final Pattern NOT_NEEDED = Pattern.compile("[\u0591-\u05BD\u05BF-\u05C7\u200B-\u200F\u202A-\u202E\u2060-\u2069\uFEFF]+");
    private static final Pattern CLOCK = Pattern.compile("(?<![\\d:.,])(\\d{1,2}):(\\d{2})(?![\\d:])");
    private static final Pattern PREFIX = Pattern.compile("(?<=[א-ת])[-‐־]?(?=\\d)");
    private static final Pattern PERCENT = Pattern.compile("(\\d)\\s?%");
    private static final Pattern MONEY_FIRST = Pattern.compile("([₪$€])\\s?(\\d+(?:,\\d{3})*(?:\\.\\d+)?)");
    private static final Pattern MINUS = Pattern.compile("(?<![\\p{L}\\p{N}])[-−](?=\\d)");
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:,\\d{3})*(?:\\.\\d+)?");
    private static final Pattern DOTS = Pattern.compile("\\.{3,}");
    private static final Pattern DASH = Pattern.compile("-{2,}|\\s-\\s|[–―]");
    private static final Pattern SPACE = Pattern.compile("[\\s\u00A0]+");
    private static final Pattern LATIN = Pattern.compile("[A-Za-z\u00C0-\u024F]+(?:['’.&-]?[A-Za-z\u00C0-\u024F]+)*(?:[ \u00A0]+[A-Za-z\u00C0-\u024F]+(?:['’.&-]?[A-Za-z\u00C0-\u024F]+)*)*");

    private static final String[] ONES = "אחת שתיים שלוש ארבע חמש שש שבע שמונה תשע".split(" ");
    private static final String[] ONES_M = "אחד שניים שלושה ארבעה חמישה שישה שבעה שמונה תשעה".split(" ");
    private static final String[] ONES_OF = "- שני שלושת ארבעת חמשת ששת שבעת שמונת תשעת".split(" ");
    private static final String[] TENS = "עשרים שלושים ארבעים חמישים שישים שבעים שמונים תשעים".split(" ");
    private static final String[] LARGE = {"אלף", "מיליון", "מיליארד"};
    private static final String[] NAMES = ("אלף|בית|גימל|דלת|הא|וו|זין|חית|טית|יוד|כף סופית|כף|למד|מם סופית|מם|נון סופית|נון|סמך|עין|פא סופית|פא|"
            + "צדי סופית|צדי|קוף|ריש|שין|תו").split("\\|");

    private final Map<Character, Integer> alphabet = new HashMap<>();
    private final Map<Character, int[]> may = new HashMap<>();
    private final Map<Character, String> geresh = new HashMap<>();
    private final String[] consonants;
    private final String[] vowels;
    private final int[] special;
    private final Letters letters;
    private final TinyText.Reader reader;

    /** The tables are those of the voice's file ("letters.*"). */
    TinyHebrew(Map<String, String> meta, Letters letters, TinyText.Reader reader) {
        for (String l : meta.get("letters.alphabet").split("\n")) {
            int k = l.indexOf(' ');
            alphabet.put(l.charAt(k + 1), Integer.valueOf(l.substring(0, k)));
        }
        for (String l : meta.get("letters.may").split("\n")) {
            may.put(l.charAt(0), numbers(l.substring(2)));
        }
        for (String l : meta.get("letters.geresh").split("\n")) {
            geresh.put(l.charAt(0), l.substring(2));
        }
        String[] says = meta.get("letters.says").split("\n");
        consonants = says[0].split(" ");
        vowels = says[1].split(" ");
        special = numbers(meta.get("letters.special"));
        this.letters = letters;
        this.reader = reader;
    }

    private static int[] numbers(String s) {
        String[] w = s.split(" ");
        int[] out = new int[w.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = Integer.parseInt(w[i]);
        }
        return out;
    }

    private static boolean isLetter(char c) {
        return c >= 'א' && c <= 'ת';
    }

    List<TinyArabic.Piece> pieces(String given) {
        String text = NOT_NEEDED.matcher(Normalizer.normalize(given, Normalizer.Form.NFKC)).replaceAll("");
        String alone = text.trim();
        if (alone.length() == 1 && isLetter(alone.charAt(0))) {
            text = NAMES[alone.charAt(0) - 'א'];
        }
        text = inWords(text);
        List<TinyArabic.Piece> out = new ArrayList<>();
        Matcher m = LATIN.matcher(text);
        int at = 0;
        while (m.find()) {
            read(text.substring(at, m.start()), out);
            String said = reader == null ? null : reader.sounds("en-us", m.group(), false);
            if (said != null) {
                out.addAll(TinyText.ipaWords(said));
            }
            at = m.end();
        }
        read(text.substring(at), out);
        return out;
    }

    // ---- numbers and signs

    static String inWords(String s) {
        s = replace(CLOCK, s, m -> m.group(2).equals("00") ? m.group(1) : m.group(1) + " ו " + m.group(2));
        s = PERCENT.matcher(s).replaceAll("$1 אחוז");
        s = replace(MONEY_FIRST, s, m -> m.group(2) + m.group(1));
        s = s.replace("₪", " שקל ").replace("$", " דולר ").replace("€", " אירו ");
        s = MINUS.matcher(s).replaceAll("מינוס ");
        return replace(NUMBER, PREFIX.matcher(s).replaceAll(""), m -> number(m.group()));
    }

    private interface Change {
        String of(Matcher m);
    }

    private static String replace(Pattern p, String s, Change c) {
        Matcher m = p.matcher(s);
        StringBuilder b = new StringBuilder();
        int at = 0;
        while (m.find()) {
            b.append(s, at, m.start()).append(c.of(m));
            at = m.end();
        }
        return at == 0 ? s : b.append(s, at, s.length()).toString();
    }

    private static String number(String written) {
        String s = written.replace(",", "");
        int dot = s.indexOf('.');
        String whole = dot < 0 ? s : s.substring(0, dot);
        String part = dot < 0 ? "" : s.substring(dot + 1);
        if (whole.length() > 12 || whole.length() > 1 && whole.charAt(0) == '0') {
            return digits(whole + part);
        }
        return cardinal(Long.parseLong(whole)) + (part.isEmpty() ? "" : " נקודה " + digits(part));
    }

    private static String digits(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            b.append(i > 0 ? " " : "").append(cardinal(s.charAt(i) - '0'));
        }
        return b.toString();
    }

    static String cardinal(long n) {
        if (n == 0) {
            return "אפס";
        }
        List<String> w = new ArrayList<>();
        long size = 1000000000L;
        for (int i = 3; i >= 0; i--, size /= 1000) {
            int x = (int) (n / size % 1000);
            if (x == 0) {
                continue;
            }
            group(x, i, w);
            if (w.size() > 1) {
                w.set(w.size() - 1, "ו" + w.get(w.size() - 1));
            }
        }
        StringBuilder b = new StringBuilder();
        for (String s : w) {
            b.append(b.length() == 0 ? "" : " ").append(s);
        }
        return b.toString();
    }

    /** x thousands, millions... (i: how many times a thousand) */
    private static void group(int x, int i, List<String> w) {
        int hundreds = x / 100;
        int tens = x / 10 % 10;
        int ones = x % 10;
        if (hundreds > 0) {
            w.add(hundreds == 1 ? "מאה" : hundreds == 2 ? "מאתיים" : ONES[hundreds - 1] + " מאות");
        }
        if (tens > 1) {
            w.add(TENS[tens - 2]);
        }
        boolean male = i > 0;
        if (i == 0 || x >= 11) {
            String[] by = male ? ONES_M : ONES;
            String ten = male ? "עשר" : "עשרה";
            if (tens == 1) {
                w.add(ones == 0 ? male ? "עשרה" : "עשר" : ones == 2 ? (male ? "שנים " : "שתים ") + ten : by[ones - 1] + " " + ten);
            } else if (ones > 0) {
                w.add(by[ones - 1]);
            }
        }
        if (i == 0) {
            return;
        }
        String large = LARGE[i - 1];
        if (x >= 11) {
            w.set(w.size() - 1, w.get(w.size() - 1) + " " + large);
        } else if (ones == 0) {
            w.add(i == 1 ? "עשרת אלפים" : "עשרה " + large);
        } else if (i == 1) {
            w.add(ones == 1 ? large : ones == 2 ? "אלפיים" : ONES_OF[ones - 1] + " אלפים");
        } else {
            w.add(ones == 1 ? large : (ones == 2 ? "שני" : ONES_M[ones - 1]) + " " + large);
        }
    }

    // ---- the sounds of the letters

    private static final String MARKS = ",.?!;:()—…";

    /** The marks as the voice has them, and only what the letters' reader knows. */
    private static String plain(String s) {
        s = DOTS.matcher(s).replaceAll("…");
        s = DASH.matcher(s).replaceAll("—");
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ("‘’‚‛`´׳'".indexOf(c) >= 0) {
                b.append('\'');
            } else if ("“”„‟«»״\"".indexOf(c) >= 0) {
                b.append('"');
            } else if (c == '[' || c == '{') {
                b.append('(');
            } else if (c == ']' || c == '}') {
                b.append(')');
            } else if (isLetter(c) || MARKS.indexOf(c) >= 0 || "-‐־".indexOf(c) >= 0) {
                b.append(c);
            } else if (c != '\u00AD') {
                b.append(' ');
            }
        }
        return SPACE.matcher(b).replaceAll(" ").trim();
    }

    private static int best(float[] v, int from, int count) {
        int k = 0;
        for (int i = 1; i < count; i++) {
            k = v[from + i] > v[from + k] ? i : k;
        }
        return k;
    }

    private void read(String part, List<TinyArabic.Piece> out) {
        String s = plain(part);
        int n = s.length();
        boolean any = false;
        for (int i = 0; i < n && !any; i++) {
            any = isLetter(s.charAt(i));
        }
        float[] v = null;
        int width = consonants.length + vowels.length + 2;
        if (any && letters != null) {
            int[] ids = new int[n + 2];
            ids[0] = special[0];
            ids[n + 1] = special[1];
            for (int i = 0; i < n; i++) {
                Integer id = alphabet.get(s.charAt(i));
                ids[i + 1] = id == null ? special[2] : id;
            }
            v = letters.scores(ids);
            if (v != null && v.length != ids.length * width) {
                v = null;
            }
        }
        for (int from = 0; from < n; from++) {
            int to = s.indexOf(' ', from);
            to = to < 0 ? n : to;
            int stressed = -1;                              // the likeliest place, and no more than one in a word
            for (int i = from; v != null && i < to; i++) {
                if (stressed < 0 || v[(i + 2) * width - 1] > v[(stressed + 2) * width - 1]) {
                    stressed = i;
                }
            }
            word(s, from, to, stressed, v, width, out);
            from = to;
        }
    }

    private void word(String s, int from, int to, int stressed, float[] v, int width, List<TinyArabic.Piece> out) {
        List<String> sounds = new ArrayList<>();
        List<Integer> levels = new ArrayList<>();
        boolean stress = false;                             // the vowel after its mark carries it
        for (int i = from; i < to; i++) {
            char c = s.charAt(i);
            if (MARKS.indexOf(c) >= 0) {
                close(sounds, levels, out);
                stress = false;
                out.add(new TinyArabic.Piece(c));
                continue;
            }
            if (!isLetter(c) || v == null) {
                continue;
            }
            int row = (i + 1) * width;
            int k = best(v, row, consonants.length);
            int[] allowed = may.get(c);
            if (allowed != null) {
                boolean in = false;
                int top = allowed[0];
                for (int a : allowed) {
                    in |= a == k;
                    top = v[row + a] > v[row + top] ? a : top;
                }
                k = in ? k : top;
            }
            String consonant = consonants[k];
            char next = i + 1 < s.length() ? s.charAt(i + 1) : 0;
            if (next == '\'' && geresh.containsKey(c)) {
                consonant = geresh.get(c);
            }
            String vowel = vowels[best(v, row + consonants.length, vowels.length)];
            if (c == 'ח' && !isLetter(next) && vowel.equals("a")) {       // a final ח is said after its vowel
                stress |= i == stressed;
                sounds.add("a");
                levels.add(stress ? 1 : 0);
                stress = false;
                sounds.add("χ");
                levels.add(0);
                continue;
            }
            if (!consonant.equals("-")) {
                sounds.add(consonant);
                levels.add(0);
            }
            stress |= i == stressed;
            if (!vowel.equals("-")) {
                sounds.add(vowel);
                levels.add(stress ? 1 : 0);
                stress = false;
            }
        }
        close(sounds, levels, out);
    }

    private static void close(List<String> sounds, List<Integer> levels, List<TinyArabic.Piece> out) {
        if (sounds.isEmpty()) {
            return;
        }
        int[] l = new int[levels.size()];
        for (int i = 0; i < l.length; i++) {
            l[i] = levels.get(i);
        }
        out.add(new TinyArabic.Piece(new ArrayList<>(sounds), l, true));
        sounds.clear();
        levels.clear();
    }
}
