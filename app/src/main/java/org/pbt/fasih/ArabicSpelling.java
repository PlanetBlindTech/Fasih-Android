package org.pbt.fasih;

import android.content.res.AssetManager;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The common ways Arabic is typed that change how it is read, put right before the diacritizer: a hamza left out
 * (اسرائيل، الاعمال), ه for ة (المدرسه), ى for ي (الثانى), a letter held down (جمييييل، ههههه). Only a word with a
 * single reading is touched (على and علي stay as typed), and never one its writer gave a vowel.
 */
final class ArabicSpelling {
    private static final String TAG = "ArabicSpelling";
    private static final Pattern WORD = Pattern.compile("[\u0621-\u064A\u0671][\u0621-\u0652\u0670\u0671]*");
    private static final Pattern MARK = Pattern.compile("[\u064B-\u0652\u0670]");
    private static final Pattern OTHER_LANGUAGE = Pattern.compile("[\u067E\u0686\u0698\u06A9\u06AF\u06CC\u06BA\u06BE\u06C1\u06D2\u0679\u0688\u0691\u06D5\u06CE\u06C6\u0695\u06B5]");
    private static final Pattern SENTENCE = Pattern.compile("[.!\u061F?:\n\"\u00AB\u201C]");
    private static final Pattern TYPED_TA = Pattern.compile("ة(?![\u0621-\u064A])");
    private static final Pattern TYPED_YA = Pattern.compile("[\u0621-\u064A]ي(?![\u0621-\u0652])");
    private static final Pattern AL_HA = Pattern.compile("(?<![\u0621-\u0652])[وفبك]?(?:ال|لل)[\u0621-\u064A]{2,}ه(?![\u0621-\u0652])");
    private static final Pattern AL_YA = Pattern.compile("(?<![\u0621-\u0652])[وفبك]?(?:ال|لل)[\u0621-\u064A]{2,}ى(?![\u0621-\u0652])");
    private static final Pattern HELD = Pattern.compile("([\u0621-\u064A])\\1{2,}");
    private static final Pattern LAUGH = Pattern.compile("([\u0647\u062E])\\1{2,}");
    private static final Pattern HELD_ALEF = Pattern.compile("\u0627{2,}");
    private static final String[] ARTICLES = {"\u0648\u0628\u0627\u0644", "\u0641\u0628\u0627\u0644", "\u0648\u0643\u0627\u0644", "\u0648\u0644\u0644",
            "\u0641\u0644\u0644", "\u0648\u0627\u0644", "\u0641\u0627\u0644", "\u0628\u0627\u0644", "\u0643\u0627\u0644", "\u0644\u0644", "\u0627\u0644"};
    private static final String[] JOINED = {"و", "ف", "ب", "ل", "ك", "وب", "ول", "فب", "فل"};

    /** Short words, whole. */
    private static final Map<String, String> WHOLE = new HashMap<>();
    private static final Set<String> SAYING = new HashSet<>(Arrays.asList(("قال قالت قالوا يقول تقول نقول يقولون أقول اقول قلت قلنا قل "
            + "وقال فقال وقالت ويقول وتقول قائلا قائلة القول وقلت").split(" ")));
    private static final Set<String> INNA = new HashSet<>(Arrays.asList("ان انه انها انهم انهما انك انكم انني اني اننا".split(" ")));
    /** After these «ان» is إن as well, but only right after them. */
    private static final Set<String> BEFORE_IN = new HashSet<>(Arrays.asList("حيث اذ إذ وحيث".split(" ")));
    private static final Set<String> BEFORE_ALLA = new HashSet<>(Arrays.asList("يجب ينبغي عليك عليه عليها علينا عليكم يفضل يستحسن بشرط شريطة أرجو ارجو أتمنى حاول أخشى لابد المحتمل الممكن الحذر".split(" ")));
    private static final Set<String> BEFORE_AN = new HashSet<>(Arrays.asList("من على إلى الى في عن يمكن يجب يريد أريد اريد نريد تريد قبل بعد دون بدون غير سوى".split(" ")));
    private static final Set<String> AFTER_AN = new HashSet<>(Arrays.asList("يكون تكون نكون يكونوا يتم تتم يحصل يصبح تصبح".split(" ")));
    private static final Set<String> WEDDING = new HashSet<>(Arrays.asList("عقد حفل كتب وعقد بعقد لعقد حج".split(" ")));
    /** Dutch names (فان دايك). */
    private static final Set<String> VAN = new HashSet<>(Arrays.asList("دايك ديك جوخ غوخ خوخ باستن هالين دير دن دي دام نيستلروي بيرسي بوميل غال جال مارفيك هولي غروتينغن غروتنغن هيلسينغ بورين روسوم ايك آيك".split(" ")));
    private static final Set<String> AFTER_WA_IN = new HashSet<>(Arrays.asList("كان كانت كنت كانوا كنا لم شاء".split(" ")));

    static {
        String[] kv = {"الى", "إلى", "والى", "وإلى", "انا", "أنا", "وانا", "وأنا", "او", "أو", "اي", "أي", "اى", "أي", "اذا", "إذا",
                "واذا", "وإذا", "فاذا", "فإذا", "اذ", "إذ", "الا", "إلا", "والا", "وإلا", "اما", "أما", "واما", "وأما", "انت", "أنت", "وانت", "وأنت", "انتم", "أنتم",
                "اين", "أين", "امس", "أمس", "اول", "أول", "احد", "أحد", "ايضا", "أيضا", "اليه", "إليه", "اليها", "إليها", "اليهم", "إليهم",
                "اليك", "إليك", "اليكم", "إليكم", "الينا", "إلينا", "فاننا", "فإننا", "لانه", "لأنه", "لانها", "لأنها", "لانهم", "لأنهم", "لانك", "لأنك", "لاننا", "لأننا", "لاني", "لأني", "لانني", "لأنني",
                "بانه", "بأنه", "بانها", "بأنها", "بانهم", "بأنهم", "فانه", "فإنه", "فانها", "فإنها", "فانهم", "فإنهم", "وانه", "وأنه", "وانها", "وأنها", "وانهم", "وأنهم",
                "كانه", "كأنه", "كانها", "كأنها", "وكانه", "وكأنه", "وكانها", "وكأنها", "لاي", "لأي", "باي", "بأي", "لاول", "لأول", "لاجل", "لأجل", "الان", "الآن",
                "فى", "في", "وفى", "وفي", "ففى", "ففي", "هى", "هي", "وهى", "وهي", "فهى", "فهي", "التى", "التي", "والتى", "والتي", "الذى", "الذي", "والذى", "والذي",
                "اللى", "اللي", "هذة", "هذه", "وهذة", "وهذه", "شئ", "شيء", "الشئ", "الشيء", "بشئ", "بشيء", "القران", "القرآن", "امراة", "امرأة", "امراه", "امرأة", "المراة", "المرأة", "المراه", "المرأة", "بكره", "بكرة", "انشاءالله", "إن شاء الله"};
        for (int i = 0; i < kv.length; i += 2) {
            WHOLE.put(kv[i], kv[i + 1]);
        }
    }

    /** Words in one string, sorted, looked up by halves: thirty thousand of them as a set would take some megabytes. */
    private static final class Words {
        private final String all;

        Words(String line) {
            all = " " + line.trim() + " ";
        }

        boolean has(String w) {
            int lo = 0;
            int hi = all.length() - 1;
            while (hi - lo > 1) {
                int start = all.lastIndexOf(' ', (lo + hi) >>> 1);
                if (start < lo) {
                    start = lo;
                }
                int end = all.indexOf(' ', start + 1);
                int c = compare(w, start + 1, end);
                if (c == 0) {
                    return true;
                }
                if (c < 0) {
                    hi = start;
                } else {
                    lo = end;
                }
            }
            return false;
        }

        private int compare(String w, int from, int to) {
            int n = Math.min(w.length(), to - from);
            for (int i = 0; i < n; i++) {
                int d = w.charAt(i) - all.charAt(from + i);
                if (d != 0) {
                    return d;
                }
            }
            return w.length() - (to - from);
        }
    }

    private static volatile Map<Character, Words> lists;

    private ArabicSpelling() { }

    private static Map<Character, Words> lists() {
        Map<Character, Words> l = lists;
        if (l != null) {
            return l;
        }
        synchronized (ArabicSpelling.class) {
            if (lists != null) {
                return lists;
            }
            AssetManager am = AddonText.assetsOrNull();
            if (am == null) {
                return null;                        // not ready yet: asked again next time
            }
            Map<Character, Words> read = new HashMap<>();
            try (InputStream in = am.open("arabic/ar_spelling.tsv");
                 BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.length() > 2 && line.charAt(1) == '\t') {
                        read.put(line.charAt(0), new Words(line.substring(2)));
                    }
                }
            } catch (Throwable t) {
                Log.e(TAG, "Spelling words not loaded", t);
            }
            lists = read;
            return read;
        }
    }

    static void preload() {
        lists();
    }

    /** {@code text} with its words as they are properly spelled; {@code start}: it is the start of what is read. */
    static String fix(String text, boolean start) {
        if (text == null || text.isEmpty() || OTHER_LANGUAGE.matcher(text).find()) {
            return text;
        }
        Matcher m = WORD.matcher(text);
        if (!m.find()) {
            return text;
        }
        try {
            Map<Character, Words> l = lists();
            StringBuilder out = new StringBuilder(text.length() + 16);
            int pos = 0;
            // who types ة and ي at the ends of other words means ه and ى where they stand
            int careful = (TYPED_TA.matcher(text).find() ? 1 : 0) | (TYPED_YA.matcher(text).find() ? 2 : 0);
            if (l != null && (careful & 1) == 0 && typedLoosely(text, AL_HA, l)) {
                careful |= 4;
            }
            if (l != null && typedLoosely(text, AL_YA, l)) {
                careful = careful & ~2 | 8;         // «الدوري المصرى»: typed both ways, so any ى may be a ي
            }
            if (l != null && (careful & 13) == 0 && !few(text, l)) {
                careful |= 1;                       // one such word in a long text is a pronoun (رتّبه، أعاده)
            }
            boolean sentence = start;
            String before = "";
            int said = 0;                           // how many more words a verb of saying reaches
            do {
                String gap = text.substring(pos, m.start());
                if (SENTENCE.matcher(gap).find()) {
                    sentence = true;
                    said = 0;
                    before = "";
                }
                String w = m.group();
                String word = w;
                if (!MARK.matcher(w).find()) {
                    if (w.startsWith("\u064A\u0627\u0627") && w.length() > 4 && w.charAt(3) != '\u0627') {
                        out.append(gap).append("\u064A\u0627");          // يااخي: يا أخي
                        gap = " ";
                        w = w.substring(2);
                    }
                    word = held(w);
                    if (INNA.contains(word)) {
                        boolean opens = (sentence || said > 0) && !(word.equals("ان") && (BEFORE_AN.contains(before) || AFTER_AN.contains(next(text, m.end()))));
                        word = (opens ? "إ" : "أ") + word.substring(1);
                        said = 0;
                    } else if (word.equals("القران") && WEDDING.contains(before)) {
                        said = 0;                   // عقد القران
                    } else {
                        String next = next(text, m.end());
                        word = word.equals("الا") && BEFORE_ALLA.contains(before) && next.length() > 2 && "يتن".indexOf(next.charAt(0)) >= 0
                                ? "ألا" : whole(word, next, l, careful);
                    }
                }
                said = SAYING.contains(word) ? 5 : BEFORE_IN.contains(word) ? 1 : said - 1;
                before = word;
                sentence = false;
                out.append(gap).append(word);
                pos = m.end();
            } while (m.find());
            return out.append(text, pos, text.length()).toString();
        } catch (RuntimeException e) {
            return text;
        }
    }

    /** The word right after {@code at}, one space away, or nothing. */
    private static String next(String text, int at) {
        Matcher n = WORD.matcher(text);
        return at < text.length() && text.charAt(at) == ' ' && n.find(at) && n.start() == at + 1 ? n.group() : "";
    }

    private static String held(String w) {
        if (w.length() < 3) {
            return w;
        }
        Matcher laugh = LAUGH.matcher(w);
        if (laugh.matches()) {
            String c = laugh.group(1) + "\u064E";
            return c + c + laugh.group(1) + "\u0652";
        }
        Matcher m = HELD.matcher(w);
        if (!m.find()) {
            return w.indexOf("\u0627\u0627") < 0 ? w : HELD_ALEF.matcher(w).replaceAll("\u0627");
        }
        if (m.matches()) {
            return m.group(1).equals("\u0627") ? "\u0622" : w;            // اااا
        }
        String one = HELD_ALEF.matcher(m.replaceAll("$1")).replaceAll("\u0627");
        return one.equals("\u0627\u0644\u0647") ? "\u0627\u0644\u0644\u0647" : one;                     // اللللله
    }

    private static String whole(String w, String next, Map<Character, Words> l, int careful) {
        String known = WHOLE.get(w);
        if (known != null) {
            return known;
        }
        switch (w) {
            case "وان":
                return AFTER_WA_IN.contains(next) ? "وإن" : "وأن";
            case "لان":
                return next.isEmpty() ? w : "لأن";
            case "بان":
                return next.length() < 3 || next.startsWith("علي") || next.startsWith("له") || next.equals("الحق") ? w : "بأن";
            case "فان":
                return next.length() < 2 || VAN.contains(next) ? w : "فإن";
            case "واي":
                return next.isEmpty() || next.startsWith("فا") ? w : "وأي";
            default:
        }
        if (l == null || l.isEmpty() || w.length() < 3) {
            return w;
        }
        return hamza(ending(w, l, careful), l);
    }

    /** Whether {@code text} is a few words, as a button or a short message is, or has two words that can only end in ة. */
    private static boolean few(String text, Map<Character, Words> l) {
        int words = 0;
        int found = 0;
        Matcher m = WORD.matcher(text);
        while (m.find()) {
            words++;
            if (m.group().endsWith("ه") && !ending(m.group(), l, 0).equals(m.group())) {
                found++;
            }
        }
        return words <= 5 || found > 1;
    }

    /** Whether a word with «ال» ends in ه that is a ة, or in ى that is a ي: others are likely to be so too. */
    private static boolean typedLoosely(String text, Pattern ends, Map<Character, Words> l) {
        Matcher m = ends.matcher(text);
        while (m.find()) {
            if (!ending(m.group(), l, 0).equals(m.group())) {
                return true;
            }
        }
        return false;
    }

    private static int article(String w) {
        for (String a : ARTICLES) {
            if (w.startsWith(a) && w.length() - a.length() >= 3) {
                return a.length();
            }
        }
        return 0;
    }

    private static boolean has(Map<Character, Words> l, char list, String w) {
        Words words = l.get(list);
        return words != null && words.has(w);
    }

    private static String plainAlef(String w) {
        char c = w.isEmpty() ? 0 : w.charAt(0);
        return c == 'أ' || c == 'إ' || c == 'آ' ? "\u0627" + w.substring(1) : w;
    }

    private static String ending(String w, Map<Character, Words> l, int careful) {
        char last = w.charAt(w.length() - 1);
        if (last != 'ه' && last != 'ى') {
            return w;
        }
        String head = w.substring(0, w.length() - 1);
        char right = last == 'ه' ? 'ة' : 'ي';
        int al = article(w);
        if (w.charAt(0) == '\u0627' && carrier(w.substring(1), l) != 0) {
            return w;                               // الفاظه
        }
        if (al > 0) {
            String stem = plainAlef(head.substring(al));
            if (has(l, last, stem)) {
                return w;                           // الوجه، المستشفى
            }
            // a word with the article has no pronoun at its end, but التزامه is no such word
            boolean open = last == 'ه' ? stem.length() >= 3 && stem.charAt(0) != 'ت' && !stem.endsWith("\u0627") && !stem.endsWith("ائ")
                    : stem.length() >= 4 && !stem.endsWith("و") && !stem.endsWith("ا");
            return open || has(l, right, stem) || last == 'ه' && has(l, 'w', stem) ? head + right : w;
        }
        if ((careful & (last == 'ه' ? 1 : 2)) != 0 || has(l, last, plainAlef(head))) {
            return w;                               // «في مكتبه وصورة»: who writes ة where it belongs means the pronoun
        }
        if (has(l, right, plainAlef(head)) || (careful & 4) != 0 && last == 'ه' && has(l, 'w', plainAlef(head))) {
            return head + right;
        }
        if (last == 'ى' && (careful & 8) != 0) {
            boolean own = has(l, 'z', plainAlef(head));
            for (String p : JOINED) {
                own |= head.startsWith(p) && has(l, 'z', plainAlef(head.substring(p.length())));
            }
            return own ? w : head + right;
        }
        if (last == 'ى') {
            for (String p : JOINED) {
                if (head.startsWith(p) && has(l, 'z', plainAlef(head.substring(p.length())))) {
                    return w;                       // فسوى
                }
            }
        }
        if (last == 'ه' && has(l, 'v', w)) {
            return w;                               // وجوده is no و + جودة
        }
        for (String p : JOINED) {
            if (head.startsWith(p) && head.length() - p.length() >= 3 && has(l, right, plainAlef(head.substring(p.length())))
                    && !has(l, last, plainAlef(head.substring(p.length())))) {
                return head + right;
            }
        }
        return w;
    }

    private static String hamza(String w, Map<Character, Words> l) {
        int at = -1;
        int al = article(w);
        if (w.charAt(0) == '\u0627' && (al == 0 || carrier(w.substring(1), l) != 0)) {
            at = 0;                                 // also الغاء، المانيا: that «ال» is no article
        } else if (al > 0 && w.charAt(al) == '\u0627') {
            at = al;
        } else if (!has(l, 'x', w)) {
            for (String p : JOINED) {
                if (w.startsWith(p) && w.length() - p.length() >= 3 && w.charAt(p.length()) == '\u0627' && !w.endsWith("الى") && carrier(w.substring(p.length() + 1), l) != 0) {
                    at = p.length();
                    break;
                }
            }
        }
        if (at < 0) {
            return w;
        }
        char h = carrier(w.substring(at + 1), l);
        return h == 0 ? w : w.substring(0, at) + h + w.substring(at + 1);
    }

    private static char carrier(String rest, Map<Character, Words> l) {
        return has(l, 'أ', rest) ? 'أ' : has(l, 'إ', rest) ? 'إ' : has(l, 'آ', rest) ? 'آ' : 0;
    }
}
