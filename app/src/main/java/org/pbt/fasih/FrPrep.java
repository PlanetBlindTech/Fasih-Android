package org.pbt.fasih;

import android.content.res.AssetManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The French front end of Fasih for NVDA 3.1 (Riad Assoum), fr_prep.py ported line by line: numbers, times, amounts and
 * dates in words, acronyms and addresses spelled, the liaison (les\u203Fzamis: the consonant heard at the start of the
 * next word is written before it, which the French language of Fasih reads) and words spelled alike. For the voices of
 * RHVoice's French only: other engines do not know its signs and keys. Each method gives the same result as the Python.
 */
final class FrPrep {
    private FrPrep() {
    }

    private static final int U = UnicodeRegex.FLAG;

    private static Pattern p(String regex) {
        return Pattern.compile(regex, U);
    }

    private static Pattern pi(String regex) {
        return Pattern.compile(regex, U | Pattern.CASE_INSENSITIVE);
    }

    private interface Repl {
        String apply(Matcher m);
    }

    private static String sub(Pattern pattern, String text, Repl repl) {
        Matcher m = pattern.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuilder sb = new StringBuilder(text.length() + 16);
        int last = 0;
        do {
            sb.append(text, last, m.start()).append(repl.apply(m));
            last = m.end();
        } while (m.find());
        return sb.append(text, last, text.length()).toString();
    }

    private static Set<String> set(String s) {
        return new HashSet<>(Arrays.asList(s.split(" ")));
    }

    private static Map<String, String> map(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private static boolean in(String w, String... options) {
        if (w != null) {
            for (String o : options) {
                if (o.equals(w)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static final char LIAISON = '\u203F';
    private static final String VOWEL_START = "aeiouy\u00E0\u00E2\u00E6\u00E8\u00E9\u00EA\u00EB\u00EE\u00EF\u00F4\u00F6\u00F9\u00FB\u00FC\u0153";
    private static final Set<String> NO_LIAISON_NEXT = set("et hache haches haine hall halte hamac hameau hanche handicap hangar hareng haricot haricots harpe hasard hausse haut haute hautes hauts hibou hiboux hockey hollande homard hongrois honte hors hublot huer huit huiti\u00E8me hurler hutte h\u00E9risson h\u00E9ros h\u00EAtre onze onzi\u00E8me ou oui ouistiti o\u00F9 yacht yaourt yoga \u00E9gale");
    /** Word to the liaison consonant it gives (the common, obligatory or nearly obligatory ones). */
    private static final Map<String, String> LINK = map("les", "z", "des", "z", "ces", "z", "mes", "z", "tes", "z", "ses", "z",
            "nos", "z", "vos", "z", "leurs", "z", "aux", "z", "quels", "z", "quelles", "z",
            "plusieurs", "z", "certains", "z", "certaines", "z", "nous", "z", "vous", "z", "ils", "z",
            "elles", "z", "deux", "z", "trois", "z", "six", "z", "dix", "z", "dans", "z",
            "chez", "z", "sans", "z", "sous", "z", "tr\u00E8s", "z", "plus", "z", "moins", "z",
            "gros", "z", "mauvais", "z", "quelques", "z", "autres", "z", "m\u00EAmes", "z", "un", "n",
            "aucun", "n", "mon", "n", "ton", "n", "son", "n", "on", "n", "en", "n",
            "bien", "n", "rien", "n", "bon", "n", "est", "t", "sont", "t", "petit", "t",
            "grand", "t", "tout", "t", "quand", "t", "dont", "t", "vingt", "t", "cent", "t",
            "font", "t", "vont", "t", "doit", "t", "peut", "t", "fait", "t", "\u00E9taient", "t",
            "\u00E9tait", "t", "premier", "r", "dernier", "r", "trop", "p", "beaucoup", "p", "petits", "z",
            "petites", "z", "grands", "z", "grandes", "z", "bons", "z", "bonnes", "z", "beaux", "z",
            "belles", "z", "nouveaux", "z", "nouvelles", "z", "vieux", "z", "vieilles", "z", "anciens", "z",
            "anciennes", "z", "premiers", "z", "premi\u00E8res", "z", "derniers", "z", "derni\u00E8res", "z", "diff\u00E9rents", "z",
            "diff\u00E9rentes", "z", "divers", "z", "diverses", "z", "tels", "z", "telles", "z", "aucuns", "z",
            "lesquels", "z", "lesquelles", "z", "desquels", "z", "auxquels", "z", "assez", "z", "jamais", "z",
            "toujours", "z", "apr\u00E8s", "z", "depuis", "z", "comment", "t", "fort", "t", "avaient", "t",
            "seront", "t", "serait", "t", "ont", "t", "cents", "z", "vingts", "z");
    private static final String[][] ABBR = {{"\\bM\\.\\s", "Monsieur "},
            {"\\bMM\\.\\s", "Messieurs "},
            {"\\bMme\\b\\.?", "Madame"},
            {"\\bMlle\\b\\.?", "Mademoiselle"},
            {"\\bDr\\b\\.?", "Docteur"},
            {"\\bSt\\b\\.?", "Saint"},
            {"\\betc\\.", "et cetera"},
            {"\\bp\\.\\s?ex\\.", "par exemple"},
            {"\\bn\u00B0\\s?", "num\u00E9ro "},
            {"(\\d)\\s?%", "$1 pour cent"}};
    private static final Pattern[] ABBR_PATTERNS = new Pattern[ABBR.length];

    static {
        for (int i = 0; i < ABBR.length; i++) {
            ABBR_PATTERNS[i] = p(ABBR[i][0]);
        }
    }

    private static final Pattern TOKEN = p("\u203F?[A-Za-z\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u00FF\u0152\u0153]+(?:'[A-Za-z\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u00FF\u0152\u0153]+)*'?|[^\\sA-Za-z\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u00FF\u0152\u0153\u203F]+|\\s+");
    private static final Pattern VULGAR_AFTER = p("(\\d)([\u00BD\u2153\u2154\u00BC\u00BE])");
    private static final Pattern VULGAR_ALONE = p("[\u00BD\u2153\u2154\u00BC\u00BE]");
    private static final Pattern YEARS = p("(?<![\\w\\p{No},./+-])(1[0-9]\\d\\d|20\\d\\d)\\s?[-\u2013]\\s?(1[0-9]\\d\\d|20\\d\\d)(?![\\w\\p{No},./-]\\d|\\d|\\s?=)");
    private static final Pattern EN_DASH = p("(?<=[\\d%])\\s?\u2013\\s?(?=\\d)");
    private static final Pattern SPAN = p("(?<![\\w\\p{No},./:+-])(\\d{1,2})-(\\d{1,3})(?=\\s?[%\u20AC]|\\s?(?:km|kg|cm|mm|ml|h|min)\\b|\\s+[a-z\u00E0-\u00FF]{2,})(?!\\s?[-=/+])");
    private static final Pattern PAGES = p("\\b([Pp]ages?|[Ll]ignes?|[Vv]ersets?|[Cc]hapitres?|pp?\\.)(\\s+)(\\d{1,4})-(\\d{1,4})(?![\\w\\p{No}-])");
    private static final Pattern MILLIONS = p("\\b(\\d+(?:[.,]\\d+)?)\\s?(?:(M|[Mm]illions?)|Mds?|[Mm]illiards?)\\s?([\u20AC$\u00A3])");
    private static final Pattern KILO = p("\\b(\\d+(?:,\\d+)?)\\s?k([\u20AC$\u00A3])");
    private static final Pattern MIXED = p("(?<![\\d/.,-])(\\d{1,3}) (?=([1-9])/(\\d)(?![\\d/.,-]))");
    private static final Pattern CLOCK = p("\\b([01]?\\d|2[0-4]):([0-5]\\d)(?::([0-5]\\d))?\\b(?![:/])");
    private static final Pattern HOUR_H = p("\\b([01]?\\d|2[0-4])\\s?h(?:\\s?([0-5]\\d))?\\b(?![\\w\\p{No}])");
    private static final Pattern FRACTION = p("(?<![\\d/.,-])([1-3])/([234])(?![\\d/.,-]\\d|\\d)");
    private static final Pattern TIMES = p("(?<=\\d)\\s*[\u00D7\u2715]\\s*(?=\\d)");
    private static final Pattern DIVIDED = p("(?<=\\d)\\s*\u00F7\\s*(?=\\d)");
    private static final Pattern EQUALS = p("(?<=\\d)\\s*=\\s*(?=[-\u2212]?\\d)");
    private static final Pattern PLUS = p("(?<=\\d)\\s*\\+\\s*(?=\\d)");
    private static final Pattern MINUS = p("(?<=\\d)\\s+[-\u2212]\\s+(?=\\d)");
    private static final Pattern NEGATIVE = p("(?:(?<=^)|(?<=[\\s(\u00AB]))[-\u2212\u2013](?=\\d)");
    private static final Pattern EURO_CENTS = p("\\b(\\d{1,9}),(\\d{2})\\s?\u20AC");
    private static final Pattern EURO_ONE = p("\\b1\\s?\u20AC(?![\\w\\p{No}])|(?<!\\S)\u20AC\\s?1\\b(?![.,]?\\d)");
    private static final Pattern EURO_AFTER = p("(\\d)\\s?\u20AC");
    private static final Pattern EURO_BEFORE = p("(?<![\\w\\p{No}])\u20AC\\s?(\\d+(?:[.,]\\d+)?)");
    private static final Pattern DOLLAR_CENTS = p("\\b(\\d{1,9}),(\\d{2})\\s?\\$");
    private static final Pattern DOLLAR_ONE = p("\\b1\\s?\\$(?![\\w\\p{No}])|(?<!\\S)\\$\\s?1\\b(?![.,]?\\d)");
    private static final Pattern DOLLAR_AFTER = p("(\\d)\\s?\\$");
    private static final Pattern DOLLAR_BEFORE = p("(?<![\\w\\p{No}])\\$\\s?(\\d+(?:[.,]\\d+)?)");
    private static final Pattern POUND_CENTS = p("\\b(\\d{1,9}),(\\d{2})\\s?\u00A3");
    private static final Pattern POUND_ONE = p("\\b1\\s?\u00A3(?![\\w\\p{No}])|(?<!\\S)\u00A3\\s?1\\b(?![.,]?\\d)");
    private static final Pattern POUND_AFTER = p("(\\d)\\s?\u00A3");
    private static final Pattern POUND_BEFORE = p("(?<![\\w\\p{No}])\u00A3\\s?(\\d+(?:[.,]\\d+)?)");
    private static final Pattern FIRST = p("\\b1(er|re|\u00E8re)\\b");
    private static final Pattern ORDINAL = p("\\b(\\d{1,12})(e|\u00E8me|eme)\\b");
    private static final Pattern DECIMAL = p("\\b(\\d+),(\\d+)\\b");
    private static final Pattern CARDINAL = p("\\b(\\d+)\\b");
    private static final Pattern LOAN = p("(?<![\\w\\p{No}-])(week\\-ends|week\\-end|e\\-mails|e\\-mail|Wi\\-Fi|wi\\-fi|Wifi|WiFi)(?![\\w\\p{No}-])");
    private static final Pattern URL = pi("(?:(?:https?|ftp)://|www\\.)[^\\s<>\\\"]+[^\\s<>\\\".,;:!?)]");
    private static final Pattern EMAIL = p("\\b[\\w\\p{No}.+-]+@[\\w\\p{No}-]+(?:\\.[\\w\\p{No}-]+)+\\b");
    private static final Pattern SCHEME = pi("(https?|ftp)://");
    private static final Pattern ADDRESS_SPLIT = p("([./\\\\\\-_:?=&#~%+@])");
    private static final Pattern VOWEL = p("[aeiouy\u00E9\u00E8\u00EA]");
    private static final Pattern KEY_COMBO = p("\\b(?:[A-Za-z\u00E9]+\\d*\\s*\\+\\s*)+[A-Za-z0-9]+\\b");
    private static final Pattern PLUS_SPLIT = p("\\s*\\+\\s*");
    private static final Pattern ROMAN_ORDINAL = p("\\b([IVXLC]{2,6}|[IVX])(e|\u00E8me)\\b");
    private static final Pattern KING_FIRST = p("\\b(Louis|Henri|Charles|Fran\u00E7ois|Napol\u00E9on|Philippe|Jean|Pie|Beno\u00EEt|L\u00E9on|Gr\u00E9goire|Paul|Jean-Paul|Elizabeth|\u00C9lisabeth)\\s+(I)\\b");
    private static final Pattern ROMAN_AFTER = p("\\b([A-Z\u00C9][a-z\u00E9\u00E8\u00EA\u00EB\u00E0\u00E2\u00EE\u00EF\u00F4\u00FB\u00E7-]+)\\s+([IVXLC]{2,6}|[VX])\\b");
    private static final Pattern UNIT = pi("(\\d)\\s?(km/h|\u00B0C|\u00B0|ghz|mhz|km|kg|mg|cm|mm|ml|ko|mo|go|to|hz|ms|g|m|l)(?![\\w\\p{No}/])");
    private static final Pattern DATE = p("\\b(\\d{1,2})/(\\d{1,2})/(\\d{4})\\b");
    private static final Pattern ISO = p("\\b(\\d{4})-(\\d{1,2})-(\\d{1,2})\\b");
    private static final Pattern ACRONYM = p("\\b[A-Z]{2,5}\\b");
    private static final Pattern AMP = p("(?<=[\\w\\p{No}])\\s*&\\s*(?=[\\w\\p{No}])");
    private static final Pattern DMY = p("(?<![\\w\\p{No}./-])(\\d{1,2})([.-])(\\d{1,2})\\2(\\d{4})(?![\\w\\p{No}/-]|\\.\\d)");
    private static final Pattern NON_DIGIT = p("\\D");
    private static final Pattern THOUSANDS = p("(?<![\\d.])\\d{1,3}(?:[ \u00A0\u202F.]\\d{3})+(?!\\d|\\.\\d)");
    private static final Pattern DEGREES_C = p("(?<=\\d) degr\u00E9s? C\\b");
    private static final Pattern COMPOUND_NUM = pi("(?<![\\w\\p{No}])(dix-(?:sept|huit|neuf)(?:i\u00E8me)?)(?![\\w\\p{No}])");
    private static final Pattern COMPOUND = pi("(?<![\\w\\p{No}-])(arri\u00E8re\\-petits\\-enfants|croque\\-monsieur|tout\\-\u00E0\\-l'\u00E9gout|chefs\\-d'oeuvre|pr\u00EAt\\-\u00E0\\-porter|sous\\-ensembles|sous\\-officiers|c'est\\-\u00E0\\-dire|chef\\-d'oeuvre|chefs\\-d'\u0153uvre|pied\\-\u00E0\\-terre|quelques\\-unes|saint\\-exup\u00E9ry|saint\\-\u00E9tienne|sous\\-ensemble|sous\\-entendre|sous\\-entendus|sous\\-officier|baby\\-sitters|baby\\-sitting|best\\-sellers|chef\\-d'\u0153uvre|chewing\\-gums|dix\\-huiti\u00E8me|dix\\-neuvi\u00E8me|dix\\-septi\u00E8me|face\\-\u00E0\\-face|haut\\-parleur|jean\\-jacques|quant\\-\u00E0\\-soi|quelques\\-uns|saint\\-esprit|sous\\-entendu|sous\\-estimer|sous\\-estimez|t\u00EAte\\-\u00E0\\-t\u00EAte|vingt\\-et\\-un|baby\\-sitter|basket\\-ball|best\\-seller|bien\\-aim\u00E9es|chewing\\-gum|grand\\-oncle|living\\-room|milk\\-shakes|new\\-yorkais|night\\-clubs|pot\\-au\\-feu|sous\\-entend|sous\\-estime|sous\\-estim\u00E9|strip\\-tease|volley\\-ball|avant\\-hier|beaux\\-arts|bien\\-aim\u00E9e|bien\\-aim\u00E9s|check\\-list|etats\\-unis|fast\\-foods|guet\\-apens|milk\\-shake|mot\\-\u00E0\\-mot|night\\-club|pull\\-overs|tee\\-shirts|vis\\-\u00E0\\-vis|\u00E9tats\\-unis|baby\\-foot|base\\-ball|bien\\-aim\u00E9|bien\\-\u00EAtre|dix\\-neuve|fast\\-food|feed\\-back|foot\\-ball|hand\\-ball|high\\-tech|knock\\-out|moyen\\-\u00E2ge|peut\\-\u00EAtre|ping\\-pong|play\\-back|play\\-list|porc\\-\u00E9pic|pull\\-over|start\\-ups|tee\\-shirt|week\\-ends|check\\-up|cow\\-boys|dix\\-huit|dix\\-neuf|dix\\-sept|juke\\-box|new\\-york|non\\-\u00EAtre|plug\\-ins|side\\-car|stand\\-by|start\\-up|t\\-shirts|week\\-end|back\\-up|cow\\-boy|hold\\-up|jet\\-set|pick\\-up|plug\\-in|pop\\-ups|post\\-it|t\\-shirt|log\\-in|pin\\-up|pop\\-up)(?![\\w\\p{No}'-])");
    private static final Pattern VINGT = pi("(?<![\\w\\p{No}-])vingt(?=-(?:deux|trois|quatre|cinq|six|sept|huit|neuf))");

    // numbers

    private static final String[] ONES = {"z\u00E9ro", "un", "deux", "trois", "quatre", "cinq", "six", "sept", "huit", "neuf", "dix", "onze", "douze", "treize", "quatorze", "quinze", "seize"};
    private static final String[] TENS = {"", "", "vingt", "trente", "quarante", "cinquante", "soixante"};
    /** Feminine nouns often counted: vingt et une heures, une fois. */
    private static final Set<String> FEM = set("ann\u00E9e ann\u00E9es chose choses femme femmes fille filles fois heure heures journ\u00E9e journ\u00E9es minute minutes page pages personne personnes place places seconde secondes semaine semaines voix");

    private static String below100(int n) {
        if (n <= 16) {
            return ONES[n];
        }
        if (n < 20) {
            return "dix-" + ONES[n - 10];
        }
        int t = n / 10;
        int u = n % 10;
        if (t <= 6) {
            return TENS[t] + (u == 0 ? "" : u == 1 ? " et un" : "-" + ONES[u]);
        }
        if (t == 7) {
            return "soixante" + (u == 1 ? " et onze" : "-" + below100(10 + u));
        }
        return t == 8 ? "quatre-vingt" + (u == 0 ? "s" : "-" + ONES[u]) : "quatre-vingt-" + below100(10 + u);
    }

    private static String below1000(int n, boolean plural) {
        int h = n / 100;
        int r = n % 100;
        String t = h == 0 ? "" : h == 1 ? "cent" : ONES[h] + " cent" + (r == 0 && plural ? "s" : "");
        if (r != 0 || h == 0) {
            t += (t.isEmpty() ? "" : " ") + below100(r);
        }
        return !plural && t.endsWith("vingts") ? t.substring(0, t.length() - 1) : t;
    }

    static String numberWords(long n) {
        if (n == 0) {
            return "z\u00E9ro";
        }
        List<String> parts = new ArrayList<>();
        long[] size = {1000000000L, 1000000L, 1000L};
        String[] one = {"un milliard", "un million", "mille"};
        String[] many = {"milliards", "millions", "mille"};
        for (int i = 0; i < 3; i++) {
            long k = n / size[i];
            n %= size[i];
            if (k != 0) {
                parts.add(k == 1 ? one[i] : below1000((int) k, false) + " " + many[i]);
            }
        }
        if (n != 0) {
            parts.add(below1000((int) n, true));
        }
        return String.join(" ", parts);
    }

    private static String ordinal(long n) {
        if (n == 1) {
            return "premier";
        }
        String w = n == 1000 ? "mill" : n == 1000000 ? "million" : n == 1000000000 ? "milliard" : numberWords(n);
        if (w.endsWith("cinq")) {
            return w + "ui\u00E8me";
        }
        if (w.endsWith("neuf")) {
            return w.substring(0, w.length() - 1) + "vi\u00E8me";
        }
        if (w.endsWith("e")) {
            w = w.substring(0, w.length() - 1);
        }
        if (w.endsWith("vingts") || w.endsWith("cents")) {
            w = w.substring(0, w.length() - 1);
        }
        return w.endsWith(" et un") || w.equals("un") ? w.substring(0, w.length() - 2) + "uni\u00E8me" : w + "i\u00E8me";
    }

    private static String digits(String s) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < s.length(); i++) {
            out.add(ONES[Character.digit(s.charAt(i), 10)]);
        }
        return String.join(" ", out);
    }

    private static int leadingZeros(String s) {
        int z = 0;
        while (z < s.length() && s.charAt(z) == '0') {
            z++;
        }
        return z;
    }

    /** 3,05: trois virgule z\u00E9ro cinq; a long fraction digit by digit. */
    private static String decimal(String whole, String frac) {
        String w = whole.length() <= 12 ? numberWords(Long.parseLong(whole)) : digits(whole);
        int zeros = leadingZeros(frac);
        String rest = frac.substring(zeros);
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < zeros; i++) {
            parts.add("z\u00E9ro");
        }
        if (!rest.isEmpty()) {
            parts.add(rest.length() <= 3 ? numberWords(Long.parseLong(rest)) : digits(rest));
        }
        return w + " virgule " + String.join(" ", parts);
    }

    private static String hour(String h, String m, String s) {
        int hh = Integer.parseInt(h);
        int mm = m == null ? 0 : Integer.parseInt(m);
        return hh + " heure" + (hh > 1 ? "s" : "") + (mm != 0 || s != null ? " " + mm : "")
                + (s != null ? " minutes " + Integer.parseInt(s) + " secondes" : "");
    }

    private static String fraction(String d, boolean many) {
        return d.equals("2") ? many ? "demis" : "demi" : d.equals("3") ? "tiers" : many ? "quarts" : "quart";
    }

    private static String vulgar(String c) {
        switch (c.charAt(0)) {
            case '\u00BD':
                return "1/2";
            case '\u2153':
                return "1/3";
            case '\u2154':
                return "2/3";
            case '\u00BC':
                return "1/4";
            default:
                return "3/4";
        }
    }

    private static String span(Matcher m) {
        String a = m.group(1);
        return Integer.parseInt(a) < Integer.parseInt(m.group(2)) && a.charAt(0) != '0' ? a + " \u00E0 " + m.group(2) : m.group();
    }

    private static String amount(String t, Pattern cents, Pattern one, Pattern after, Pattern before, String unit) {
        t = sub(cents, t, m -> {
            int c = Integer.parseInt(m.group(2));
            return m.group(1) + " " + unit + (Integer.parseInt(m.group(1)) < 2 ? "" : "s") + (c != 0 ? " " + c : "");
        });
        t = one.matcher(t).replaceAll("1 " + unit);
        t = after.matcher(t).replaceAll("$1 " + unit + "s");
        return before.matcher(t).replaceAll("$1 " + unit + "s");
    }

    private static String maths(String t) {
        t = sub(VULGAR_AFTER, t, m -> m.group(1) + " et " + vulgar(m.group(2)));
        t = sub(VULGAR_ALONE, t, m -> vulgar(m.group()));
        t = sub(YEARS, t, FrPrep::span);
        t = EN_DASH.matcher(t).replaceAll(" \u00E0 ");
        t = sub(SPAN, t, FrPrep::span);
        t = sub(PAGES, t, m -> m.group(1) + m.group(2) + m.group(3)
                + (Integer.parseInt(m.group(3)) < Integer.parseInt(m.group(4)) ? " \u00E0 " : "-") + m.group(4));
        t = sub(MILLIONS, t, m -> m.group(1).replace('.', ',') + (m.group(2) != null ? " million" : " milliard")
                + (Double.parseDouble(m.group(1).replace(',', '.')) >= 2 ? "s " : " ")
                + (m.group(3).equals("\u20AC") ? "d'euros" : m.group(3).equals("$") ? "de dollars" : "de livres"));
        t = sub(KILO, t, m -> m.group(1) + " mille " + (m.group(2).equals("\u20AC") ? "euros" : m.group(2).equals("$") ? "dollars" : "livres"));
        t = sub(MIXED, t, m -> Integer.parseInt(m.group(2)) < Integer.parseInt(m.group(3)) && in(m.group(3), "2", "3", "4") ? m.group(1) + " et " : m.group());
        t = sub(CLOCK, t, m -> hour(m.group(1), m.group(2), m.group(3)));
        t = sub(HOUR_H, t, m -> hour(m.group(1), m.group(2), null));
        t = sub(FRACTION, t, m -> Integer.parseInt(m.group(1)) >= Integer.parseInt(m.group(2)) ? m.group()
                : m.group(1) + " " + fraction(m.group(2), Integer.parseInt(m.group(1)) > 1));
        t = TIMES.matcher(t).replaceAll(" fois ");
        t = DIVIDED.matcher(t).replaceAll(" divis\u00E9 par ");
        t = EQUALS.matcher(t).replaceAll(" \u00E9gale ");
        t = PLUS.matcher(t).replaceAll(" plus ");
        t = MINUS.matcher(t).replaceAll(" moins ");
        t = NEGATIVE.matcher(t).replaceAll("moins ");
        t = amount(t, EURO_CENTS, EURO_ONE, EURO_AFTER, EURO_BEFORE, "euro");
        t = amount(t, DOLLAR_CENTS, DOLLAR_ONE, DOLLAR_AFTER, DOLLAR_BEFORE, "dollar");
        return amount(t, POUND_CENTS, POUND_ONE, POUND_AFTER, POUND_BEFORE, "livre");
    }

    private static final Pattern NEXT_WORD_EDGE = Pattern.compile("^[.,;:!?]+|[.,;:!?]+$");

    private static String numbers(String text) {
        text = sub(FIRST, text, m -> m.group(1).equals("er") ? "premier" : "premi\u00E8re");
        text = sub(ORDINAL, text, m -> ordinal(Long.parseLong(m.group(1))));
        text = sub(DECIMAL, text, m -> decimal(m.group(1), m.group(2)));
        final String t = text;
        return sub(CARDINAL, t, m -> {
            String n = m.group(1);
            if (n.length() > 12) {
                return digits(n);
            }
            int zeros = n.length() > 1 ? leadingZeros(n) : 0;
            if (zeros > 0) {                                // 06 12 34, 007: the zeros are heard
                StringBuilder sb = new StringBuilder("z\u00E9ro");
                for (int i = 1; i < zeros; i++) {
                    sb.append(" z\u00E9ro");
                }
                return zeros == n.length() ? sb.toString() : sb.append(' ').append(numberWords(Long.parseLong(n))).toString();
            }
            String w = numberWords(Long.parseLong(n));
            int k = m.end();
            while (k < t.length() && (Character.isWhitespace(t.charAt(k)) || t.charAt(k) == '\u00A0' || t.charAt(k) == '\u202F')) {
                k++;
            }
            int e = t.indexOf(' ', k);
            String next = NEXT_WORD_EDGE.matcher(t.substring(k, e < 0 ? t.length() : e).toLowerCase(Locale.ROOT)).replaceAll("");
            return FEM.contains(next) && (w.equals("un") || w.endsWith(" un") || w.endsWith("-un")) ? w + "e" : w;
        });
    }

    // letters, acronyms, symbols

    private static final Map<String, String> LETTERS = map("a", "a", "b", "b\u00E9", "c", "c\u00E9", "d", "d\u00E9", "e", "euh", "f", "effe",
            "g", "g\u00E9", "h", "ache", "i", "i", "j", "ji", "k", "ka", "l", "elle",
            "m", "emme", "n", "enne", "o", "o", "p", "p\u00E9", "q", "ku", "r", "erre",
            "s", "esse", "t", "t\u00E9", "u", "u", "v", "v\u00E9", "w", "double v\u00E9", "x", "ixe",
            "y", "i grec", "z", "z\u00E8de", "\u00E9", "e accent aigu", "\u00E8", "e accent grave", "\u00EA", "e accent circonflexe", "\u00EB", "e tr\u00E9ma",
            "\u00E0", "a accent grave", "\u00E2", "a accent circonflexe", "\u00EE", "i accent circonflexe", "\u00EF", "i tr\u00E9ma", "\u00F4", "o accent circonflexe", "\u00F9", "u accent grave",
            "\u00FB", "u accent circonflexe", "\u00FC", "u tr\u00E9ma", "\u00FF", "i grec tr\u00E9ma", "\u00E7", "c\u00E9 c\u00E9dille", "\u0153", "o e coll\u00E9s", "\u00E6", "a e coll\u00E9s");
    /** Acronyms said as words, not spelled. */
    private static final Set<String> WORD_ACRONYMS = set("CAF COVID LASER NASA ONU OTAN OVNI RADAR SIDA SMIC UNESCO ZUP");
    private static final Map<String, String> SYM = map(".", "point", "/", "barre oblique", "\\", "barre oblique invers\u00E9e", "-", "tiret", "_", "tiret bas", ":", "deux-points",
            "?", "point d'interrogation", "=", "\u00E9gal", "&", "et", "#", "di\u00E8se", "@", "arobase", "~", "tilde",
            "%", "pour cent", "+", "plus");
    private static final Map<String, String> UNITS = map("km", "kilom\u00E8tres", "kg", "kilos", "g", "grammes", "mg", "milligrammes", "cm", "centim\u00E8tres", "mm", "millim\u00E8tres",
            "m", "m\u00E8tres", "km/h", "kilom\u00E8tres heure", "l", "litres", "ml", "millilitres", "ko", "kilo-octets", "mo", "m\u00E9ga-octets",
            "go", "giga-octets", "to", "t\u00E9ra-octets", "\u00B0c", "degr\u00E9s", "\u00B0", "degr\u00E9s", "ghz", "gigahertz", "mhz", "m\u00E9gahertz",
            "hz", "hertz", "ms", "millisecondes");
    private static final Map<String, String> KEYS = map("ctrl", "Contr\u00F4le", "alt", "Alt", "maj", "Majuscule", "shift", "Majuscule", "suppr", "Supprimer", "del", "Supprimer",
            "\u00E9chap", "\u00C9chap", "esc", "\u00C9chap", "entr\u00E9e", "Entr\u00E9e", "enter", "Entr\u00E9e", "tab", "Tab", "inser", "Ins\u00E9rer",
            "win", "Windows", "nvda", "N V D A");
    private static final Map<String, String> LOANWORDS = map("week-end", "weekend", "week-ends", "weekends", "e-mail", "email", "e-mails", "emails", "Wi-Fi", "wifi", "wi-fi", "wifi",
            "Wifi", "wifi", "WiFi", "wifi");
    private static final String[] MONTHS = "janvier f\u00E9vrier mars avril mai juin juillet ao\u00FBt septembre octobre novembre d\u00E9cembre".split(" ");

    /** The French name of a text that is one letter, or null for any other: the voices say a sound for it (e like "eu"). */
    static String letterName(String text) {
        String t = text == null ? "" : text.trim();
        return t.length() == 1 ? LETTERS.get(t.toLowerCase(Locale.ROOT)) : null;
    }

    private static String spell(String word) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < word.length(); i++) {
            String c = word.substring(i, i + 1);
            String name = LETTERS.get(c.toLowerCase(Locale.ROOT));
            out.add(name != null ? name : c);
        }
        return String.join(" ", out);
    }

    private static boolean letters(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isLetter(s.charAt(i))) {
                return false;
            }
        }
        return !s.isEmpty();
    }

    private static String address(String s) {
        List<String> out = new ArrayList<>();
        Matcher m = SCHEME.matcher(s);
        if (m.lookingAt()) {
            out.add(spell(m.group(1)) + " deux-points barre oblique barre oblique");
            s = s.substring(m.end());
        }
        m = ADDRESS_SPLIT.matcher(s);
        int last = 0;
        List<String> pieces = new ArrayList<>();
        while (m.find()) {
            pieces.add(s.substring(last, m.start()));
            pieces.add(m.group());
            last = m.end();
        }
        pieces.add(s.substring(last));
        for (String piece : pieces) {
            if (piece.isEmpty()) {
                continue;
            }
            String sym = SYM.get(piece);
            out.add(sym != null ? sym : piece.equalsIgnoreCase("www") ? "trois double v\u00E9"
                    : piece.length() <= 3 && letters(piece) && !VOWEL.matcher(piece.toLowerCase(Locale.ROOT)).find() ? spell(piece) : piece);
        }
        return String.join(" ", out);
    }

    private static String date(int d, int mo, String y, String asWritten) {
        return !(1 <= mo && mo <= 12 && 1 <= d && d <= 31) || d > AddonNumbers.daysInMonth(mo, Long.parseLong(y)) ? asWritten
                : (d == 1 ? "1er" : String.valueOf(d)) + " " + MONTHS[mo - 1] + " " + y;
    }

    private static String symbols(String t) {
        t = sub(LOAN, t, m -> LOANWORDS.get(m.group(1)));
        t = sub(URL, t, m -> address(m.group()));
        t = sub(EMAIL, t, m -> address(m.group()));
        t = sub(KEY_COMBO, t, m -> {
            List<String> out = new ArrayList<>();
            for (String part : PLUS_SPLIT.split(m.group(), -1)) {
                String k = KEYS.get(part.toLowerCase(Locale.ROOT));
                out.add(k != null ? k : part);
            }
            return String.join(" ", out);
        });
        t = sub(ROMAN_ORDINAL, t, m -> ordinal(EnPrep.roman(m.group(1))));
        t = sub(KING_FIRST, t, m -> m.group(1) + " premier");
        t = sub(ROMAN_AFTER, t, m -> m.group(1) + " " + numberWords(EnPrep.roman(m.group(2))));
        t = sub(UNIT, t, m -> {
            String u = UNITS.get(m.group(2).toLowerCase(Locale.ROOT));
            return m.group(1) + " " + (m.group(1).equals("1") && u.endsWith("s") ? u.substring(0, u.length() - 1) : u);
        });
        t = sub(DATE, t, m -> date(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), m.group(3), m.group()));
        t = sub(ISO, t, m -> date(Integer.parseInt(m.group(3)), Integer.parseInt(m.group(2)), m.group(1),
                m.group(3) + "/" + m.group(2) + "/" + m.group(1)));
        t = sub(ACRONYM, t, m -> WORD_ACRONYMS.contains(m.group()) || m.group().equals("XXI") ? m.group() : spell(m.group()));
        return AMP.matcher(t).replaceAll(" et ");
    }

    // liaison

    private static volatile Set<String> hAspire;

    /** Every word with an aspirated h (les haras, les h\u00E9ros): no liaison before them. */
    private static Set<String> hAspire() {
        Set<String> h = hAspire;
        if (h != null) {
            return h;
        }
        h = new HashSet<>();
        try {
            AssetManager am = AddonText.assetsOrNull();
            if (am != null) {
                try (InputStream in = am.open("french/fr_h_aspire.txt");
                     BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        if (!line.trim().isEmpty() && !line.startsWith("#")) {
                            h.add(line.trim());
                        }
                    }
                }
            }
        } catch (Throwable t) {
            android.util.Log.w("Fasih.FrPrep", "The French table was not loaded", t);
        }
        hAspire = h;
        return h;
    }

    private static boolean noLiaison(String word) {
        int k = word.indexOf('\'');
        String w = k >= 0 ? word.substring(0, k) : word;
        if (NO_LIAISON_NEXT.contains(w) || hAspire().contains(w)) {
            return true;
        }
        for (String cut : new String[]{"s", "x", "es", "e"}) {
            if (w.endsWith(cut) && NO_LIAISON_NEXT.contains(w.substring(0, w.length() - cut.length()))) {
                return true;
            }
        }
        return false;
    }

    /** c'est: est, qu'ils: ils; a liaison already written is left out. */
    private static String tail(String word) {
        if (!word.isEmpty() && word.charAt(0) == LIAISON) {
            word = word.substring(Math.min(2, word.length()));
        }
        word = word.toLowerCase(Locale.ROOT);
        return word.substring(word.lastIndexOf('\'') + 1);
    }

    // words spelled alike

    private static final Set<String> PRON = set("elle elles en il ils je nous on vous y");
    private static final Set<String> ENT_VERBS = set("adh\u00E9rent affluent confluent content couvent diff\u00E9rent divergent excellent exc\u00E9dent exp\u00E9dient ferment influent n\u00E9gligent parent pr\u00E9c\u00E9dent pressent pr\u00E9sident r\u00E9f\u00E9rent r\u00E9sident somnolent violent \u00E9mergent");
    private static final Set<String> TIONS_VERBS = set("acceptions actions adoptions affections assertions auditions contractions directions d\u00E9sertions d\u00E9tections exemptions ex\u00E9cutions formations infections injections interceptions inventions notions objections options portions potions promotions prospections rations relations stations s\u00E9cr\u00E9tions translations");
    private static final Set<String> SUBJ_PL = set("elles ils n' ne qui s' se y");
    private static final Set<String> OBJ_PRON = set("en l' la le les leur lui m' me nous t' te vous");
    private static final Set<String> DETERMINERS = set("aucun aucune ce ces cet cette chaque d' de des du l' la le les leur leurs ma mes mon nos notre plusieurs quelques sa ses son ta tes ton un une vos votre");
    private static final Map<String, String> NUM_SILENT = map("six", "sixc", "dix", "dixc", "huit", "huitc", "dixhuit", "dixhuitc");
    private static final Set<String> NUMBER_WORDS = set("cinq cinquante deux dix dixhuit dixneuf dixsept douze huit neuf onze quarante quatorze quatre quinze seize sept six soixante treize trente trois un une vingt vingtt virgule z\u00E9ro");
    /** Compounds whose parts are not read as they are alone (the t of peut-\u00EAtre): one entry of the 3.1 lexicon each. */
    private static final Map<String, String> COMPOUNDS = map("arri\u00E8re-petits-enfants", "arri\u00E8repetitsenfants", "avant-hier", "avanthier", "baby-foot", "babyfoot", "baby-sitter", "babysitter", "baby-sitters", "babysitters", "baby-sitting", "babysitting",
            "back-up", "backup", "base-ball", "baseball", "basket-ball", "basketball", "beaux-arts", "beauxarts", "best-seller", "bestseller", "best-sellers", "bestsellers",
            "bien-aim\u00E9", "bienaim\u00E9", "bien-aim\u00E9e", "bienaim\u00E9e", "bien-aim\u00E9es", "bienaim\u00E9es", "bien-aim\u00E9s", "bienaim\u00E9s", "bien-\u00EAtre", "bien\u00EAtre", "c'est-\u00E0-dire", "cest\u00E0dire",
            "check-list", "checklist", "check-up", "checkup", "chef-d'oeuvre", "chefdoeuvre", "chef-d'\u0153uvre", "chefd\u0153uvre", "chefs-d'oeuvre", "chefsdoeuvre", "chefs-d'\u0153uvre", "chefsd\u0153uvre",
            "chewing-gum", "chewinggum", "chewing-gums", "chewinggums", "cow-boy", "cowboy", "cow-boys", "cowboys", "croque-monsieur", "croquemonsieur", "dix-huit", "dixhuit",
            "dix-huiti\u00E8me", "dixhuiti\u00E8me", "dix-neuf", "dixneuf", "dix-neuve", "dixneuve", "dix-neuvi\u00E8me", "dixneuvi\u00E8me", "dix-sept", "dixsept", "dix-septi\u00E8me", "dixsepti\u00E8me",
            "etats-unis", "etatsunis", "face-\u00E0-face", "face\u00E0face", "fast-food", "fastfood", "fast-foods", "fastfoods", "feed-back", "feedback", "foot-ball", "football",
            "grand-oncle", "grandoncle", "guet-apens", "guetapens", "hand-ball", "handball", "haut-parleur", "hautparleur", "high-tech", "hightech", "hold-up", "holdup",
            "jean-jacques", "jeanjacques", "jet-set", "jetset", "juke-box", "jukebox", "knock-out", "knockout", "living-room", "livingroom", "log-in", "login",
            "milk-shake", "milkshake", "milk-shakes", "milkshakes", "mot-\u00E0-mot", "mot\u00E0mot", "moyen-\u00E2ge", "moyen\u00E2ge", "new-york", "newyork", "new-yorkais", "newyorkais",
            "night-club", "nightclub", "night-clubs", "nightclubs", "non-\u00EAtre", "non\u00EAtre", "peut-\u00EAtre", "peut\u00EAtre", "pick-up", "pickup", "pied-\u00E0-terre", "pied\u00E0terre",
            "pin-up", "pinup", "ping-pong", "pingpong", "play-back", "playback", "play-list", "playlist", "plug-in", "plugin", "plug-ins", "plugins",
            "pop-up", "popup", "pop-ups", "popups", "porc-\u00E9pic", "porc\u00E9pic", "post-it", "postit", "pot-au-feu", "potaufeu", "pr\u00EAt-\u00E0-porter", "pr\u00EAt\u00E0porter",
            "pull-over", "pullover", "pull-overs", "pullovers", "quant-\u00E0-soi", "quant\u00E0soi", "quelques-unes", "quelquesunes", "quelques-uns", "quelquesuns", "saint-esprit", "saintesprit",
            "saint-exup\u00E9ry", "saintexup\u00E9ry", "saint-\u00E9tienne", "saint\u00E9tienne", "side-car", "sidecar", "sous-ensemble", "sousensemble", "sous-ensembles", "sousensembles", "sous-entend", "sousentend",
            "sous-entendre", "sousentendre", "sous-entendu", "sousentendu", "sous-entendus", "sousentendus", "sous-estime", "sousestime", "sous-estimer", "sousestimer", "sous-estimez", "sousestimez",
            "sous-estim\u00E9", "sousestim\u00E9", "sous-officier", "sousofficier", "sous-officiers", "sousofficiers", "stand-by", "standby", "start-up", "startup", "start-ups", "startups",
            "strip-tease", "striptease", "t-shirt", "tshirt", "t-shirts", "tshirts", "tee-shirt", "teeshirt", "tee-shirts", "teeshirts", "tout-\u00E0-l'\u00E9gout", "tout\u00E0l\u00E9gout",
            "t\u00EAte-\u00E0-t\u00EAte", "t\u00EAte\u00E0t\u00EAte", "vingt-et-un", "vingtetun", "vis-\u00E0-vis", "vis\u00E0vis", "volley-ball", "volleyball", "week-end", "weekend", "week-ends", "weekends",
            "\u00E9tats-unis", "\u00E9tatsunis");
    private static final String CONSONANTS = "bcdfgjklmnpqrstvwxz\u00E7";

    private static boolean word(String t) {
        return !t.isEmpty() && (Character.isLetter(t.charAt(0)) || t.charAt(0) == LIAISON);
    }

    private static boolean blank(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isWhitespace(s.charAt(i)) && !Character.isSpaceChar(s.charAt(i))) {
                return false;
            }
        }
        return !s.isEmpty();
    }

    private static boolean subject(String p) {
        return p != null && (SUBJ_PL.contains(p) || p.endsWith("'ils") || p.endsWith("'elles"));
    }

    private static void homographs(List<String> toks, boolean lexicon31, boolean twoReadings) {
        List<String> words = new ArrayList<>();             // null at a boundary
        List<Integer> where = new ArrayList<>();
        for (int k = 0; k < toks.size(); k++) {
            String t = toks.get(k);
            if (word(t)) {
                words.add(t.toLowerCase(Locale.ROOT));
                where.add(k);
            } else if (!blank(t)) {
                for (int i = 0; i < t.length(); i++) {
                    if (".!?;:,()\u00AB\u00BB\"\u2013\u2014".indexOf(t.charAt(i)) >= 0) {
                        words.add(null);
                        where.add(-1);
                        break;
                    }
                }
            }
        }
        for (int i = 0; i < words.size(); i++) {
            String w = words.get(i);
            if (w == null) {
                continue;
            }
            int k = where.get(i);
            String p1 = i > 0 ? words.get(i - 1) : null;
            String p2 = i > 1 ? words.get(i - 2) : null;
            String n1 = i + 1 < words.size() ? words.get(i + 1) : null;
            String tail = w.substring(w.lastIndexOf('\'') + 1);
            if (ENT_VERBS.contains(tail) && (twoReadings || !tail.equals("pressent"))) {
                boolean subj = subject(p1) || tail.equals(p1)
                        || p1 != null && !p1.isEmpty() && "sx".indexOf(p1.charAt(p1.length() - 1)) >= 0 && !DETERMINERS.contains(p1) && p2 != null && DETERMINERS.contains(p2)
                        || p1 != null && OBJ_PRON.contains(p1) && subject(p2);
                if (subj && !(DETERMINERS.contains(p1) && !OBJ_PRON.contains(p1))) {
                    toks.set(k, toks.get(k) + "vb");
                }
            } else if (TIONS_VERBS.contains(tail) && in(p1, "nous", "\u203Fznous")) {
                toks.set(k, toks.get(k) + "vb");
            } else if (NUM_SILENT.containsKey(tail) && n1 != null && !n1.isEmpty() && CONSONANTS.indexOf(n1.charAt(0)) >= 0
                    && !in(n1, "cents", "mille", "millions", "milliards") && !NUMBER_WORDS.contains(n1)
                    && k + 2 < toks.size() && toks.get(k + 1).equals(" ")) {
                toks.set(k, NUM_SILENT.get(tail));          // six livres (si), dix jours (di)
            } else if (tail.equals("tous")) {
                boolean pron;
                if (n1 == null || in(n1, "les", "ces", "mes", "tes", "ses", "nos", "vos", "leurs", "deux", "trois", "ceux", "celles", "ceux-ci")) {
                    pron = n1 == null && p1 != null;
                } else {
                    pron = in(p1, "sont", "\u00E9taient", "seront", "ont", "avons", "avez", "sommes", "\u00EAtes", "nous", "vous", "eux", "ils",
                            "elles", "proviennent", "viennent", "vont", "venus", "partis", "arriv\u00E9s", "presque", "\u00E0", "pour", "de");
                }
                if (pron) {
                    toks.set(k, "touspron");
                }
            } else if (tail.equals("plus")) {
                boolean neg = false;
                for (int j = Math.max(0, i - 4); j < i; j++) {
                    String x = words.get(j);
                    neg |= in(x, "ne", "n'", "non", "ni") || x != null && x.startsWith("n'");
                }
                if (n1 == null && !neg || "en".equals(p1) && !neg || p1 == null && n1 == null || "de".equals(p1) && n1 == null) {
                    toks.set(k, "plusfin");
                }
            } else if (lexicon31 && w.equals("as") && in(p1, "un", "des", "les", "cet", "ces", "deux", "trois", "quatre")) {
                toks.set(k, "asnom");
            } else if (lexicon31 && w.equals("os") && p1 != null && DETERMINERS.contains(p1) && !in(p1, "un", "l'", "cet", "d'", "du", "le")) {
                toks.set(k, "ospl");
            } else if (lexicon31 && w.equals("fils") && in(n1, "\u00E9lectriques", "\u00E9lectrique", "barbel\u00E9s", "conducteurs", "m\u00E9talliques", "dentaires", "tendus")) {
                toks.set(k, "filsfil");
            } else if (twoReadings && TWO.contains(w)) {
                String key = rarerReading(w, p1, p2, n1);
                if (key != null) {
                    toks.set(k, key);
                }
            } else if (lexicon31 && w.equals("quant") && in(n1, "\u00E0", "au", "aux")) {
                toks.set(k, "quantt");
            } else if (in(w, "l'est", "l'est-ce") && in(p1, "\u00E0", "de", "vers", "dans", "par", "depuis", "nord", "sud")) {
                toks.set(k, "l'estpoint");
            } else if (w.equals("est") && in(p1, "nord", "sud")) {
                toks.set(k, "estpoint");
            }
        }
    }

    // The lexicon's own reading is the common one (je lis, je vis, il est fier, le scanner); the other has a key.
    private static final Set<String> TWO = set("lis vis sens fier scanner reporter supporter sus");
    private static final Set<String> BEFORE_VERB = set("je tu ne me te lui leur nous vous");
    private static final Set<String> BEFORE_NOUN = set("un une des du au aux ce cet cette ces mon ma mes ton ta tes son sa ses notre nos votre vos leurs "
            + "chaque deux trois quatre quelques plusieurs grand bon jeune beau petit");
    private static final Set<String> BEFORE_INFINITIVE = set("\u00E0 de pour sans peut peux pouvez peuvent pouvoir veut veux voulez va vais vas allez vont "
            + "faut doit dois devez puis faire ne pas me te se y");

    /** The key of the rarer reading of {@code w} here, or null. */
    private static String rarerReading(String w, String p1, String p2, String n1) {
        boolean er = in(w, "scanner", "reporter", "supporter");
        boolean noun = p1 != null && BEFORE_NOUN.contains(p1)
                || in(p1, "le", "la", "les") && !(p2 != null && BEFORE_VERB.contains(p2))
                && (!er || !(p2 != null && BEFORE_INFINITIVE.contains(p2)) || in(p2, "de", "\u00E0", "pour", "sans")) && !in(n1, "tu", "je");
        switch (w) {
            case "lis":                                     // un lis, la fleur de lis: the s is heard
                return noun || "de".equals(p1) && in(p2, "fleur", "fleurs") ? "lisfleur" : null;
            case "vis":                                     // une vis, un pas de vis
                return noun || in(p1, "de", "\u00E0", "sans") ? "visnom" : null;
            case "sens":                                    // je sens, tu ne sens rien (not le sens, bon sens)
                return in(p1, "je", "tu", "ne", "me", "te") || p1 != null && (p1.endsWith("'en") || p1.endsWith("'y")) || "tu".equals(n1)
                        || in(p1, "le", "la", "les", "en", "y", "nous", "vous") && in(p2, "je", "tu", "ne") ? "sensverbe" : null;
            case "fier":                                    // se fier \u00E0 (not il est fier)
                return in(p1, "se", "me", "te", "y") || p1 != null && p1.endsWith("'y")
                        || in(p1, "nous", "vous") && in(n1, "\u00E0", "au", "aux", "uniquement") ? "fierverbe" : null;
            case "scanner":                                 // scanner un document (not le scanner)
                return !noun && (p1 != null && BEFORE_INFINITIVE.contains(p1)
                        || in(n1, "un", "une", "le", "la", "les", "des", "ce", "cette", "ces", "votre", "vos", "l'image", "du", "mon", "ma")) ? "scannerverbe" : null;
            case "reporter":
            case "supporter":                               // un reporter (not reporter la date)
                return noun && !in(n1, "le", "la", "les", "un", "une", "des", "cette", "ce", "ces") ? w + "nom" : null;
            default:
                return "en".equals(p1) ? "susadverbe" : null;
        }
    }

    private static final String RAISED = "\u1D49\u02B3\u1D50\u02E2\u02E1\u1D52\u1D48";
    private static final Pattern RAISED_ONE = Pattern.compile("[" + RAISED + "]");

    /**
     * fr_prep.prepare. {@code lexicon} says which keys the installed French language knows ({@link #lexicon}): the words
     * whose key it does not have are left as written.
     */
    static String prepare(String text, int lexicon) {
        final boolean lexicon31 = lexicon >= COMPOUND_KEYS;
        if (text == null || text.isEmpty()) {
            return text;
        }
        try {
            String t = Normalizer.normalize(text, Normalizer.Form.NFC).replace('\u2019', '\'').replace('\u02BC', '\'');
            t = sub(RAISED_ONE, t, m -> String.valueOf("ermslod".charAt(RAISED.indexOf(m.group().charAt(0)))));
            for (int i = 0; i < ABBR.length; i++) {
                t = ABBR_PATTERNS[i].matcher(t).replaceAll(ABBR[i][1]);
            }
            t = sub(DMY, t, m -> {
                int d = Integer.parseInt(m.group(1));
                int mo = Integer.parseInt(m.group(3));
                return 1 <= d && d <= 31 && 1 <= mo && mo <= 12 ? m.group(1) + "/" + m.group(3) + "/" + m.group(4) : m.group();
            });
            t = sub(THOUSANDS, t, m -> NON_DIGIT.matcher(m.group()).replaceAll(""));
            t = DEGREES_C.matcher(t).replaceAll(" degr\u00E9s Celsius");
            t = numbers(symbols(maths(t)));
            if (lexicon31) {
                t = sub(COMPOUND_NUM, t, m -> m.group(1).replace("-", ""));
                t = sub(COMPOUND, t, m -> COMPOUNDS.get(m.group(1).toLowerCase(Locale.ROOT)));
                t = VINGT.matcher(t).replaceAll("vingtt");
            }
            List<String> toks = new ArrayList<>();
            Matcher m = TOKEN.matcher(t);
            while (m.find()) {
                toks.add(m.group());
            }
            homographs(toks, lexicon31, lexicon >= TWO_READINGS);
            for (int i = 0; i + 2 < toks.size(); i++) {
                String tok = toks.get(i);
                if (!word(tok)) {
                    continue;
                }
                String sep = toks.get(i + 1);
                String next = toks.get(i + 2);
                boolean hyphen = sep.equals("-");
                if (!(blank(sep) && sep.indexOf('\n') < 0 || hyphen) || !Character.isLetter(next.charAt(0))) {
                    continue;
                }
                String w = tail(tok);
                String low = next.toLowerCase(Locale.ROOT);
                String c = LINK.get(w);
                boolean vingtEt = w.equals("vingt") && low.equals("et");
                if (hyphen) {
                    // inversion: dit-il, vont-ils, a-t-elle (already written), allons-y, prends-en
                    char e = w.isEmpty() ? 0 : w.charAt(w.length() - 1);
                    if (PRON.contains(low) && !in(low, "je", "nous", "vous")) {
                        c = w.equals("t") ? null : e == 't' || e == 'd' ? "t" : e == 's' || e == 'x' || e == 'z' ? "z" : null;
                    } else if (!vingtEt && ((low.startsWith("et") || low.startsWith("un") || low.startsWith("huit") || low.startsWith("onze"))
                            && in(w, "vingt", "trente", "quarante", "cinquante", "soixante")
                            || !in(w, "deux", "trois", "six", "dix", "vingt", "cent") || noLiaison(low))) {
                        c = null;
                    }
                }
                if (vingtEt) {
                    c = "t";
                }
                if (w.equals("cent") && (low.startsWith("un") || low.startsWith("onz") || low.startsWith("huit"))) {
                    continue;                               // cent un, cent onze
                }
                if (in(w, "neuf", "dixneuf") && in(low, "heures", "ans", "hommes", "heure", "autres")) {
                    toks.set(i, tok.substring(0, tok.length() - 1) + "ve");     // neuf heures: the f itself becomes v
                    continue;
                }
                if (c == null || noLiaison(low) && !vingtEt) {
                    continue;
                }
                if (VOWEL_START.indexOf(low.charAt(0)) >= 0 || low.charAt(0) == 'h' && low.length() > 1) {
                    toks.set(i + 2, LIAISON + c + next);
                }
            }
            return String.join("", toks);
        } catch (RuntimeException | StackOverflowError e) {
            return text;
        }
    }

    /** The keys of compounds and of the words Fasih 3.1 added. */
    static final int COMPOUND_KEYS = 1;
    /** Also the rarer readings of lis, vis, sens, fier, scanner... */
    static final int TWO_READINGS = 2;
    /** The French g2p.fst that first had them. */
    private static final long TWO_READINGS_SIZE = 86672888L;

    /** Which keys the French language installed in {@code languages} has; 0 before Fasih 3.1. */
    static int lexicon(File languages) {
        if (!new File(languages, "French/dur-mod.dt").isFile()) {       // 3.1 is the first with vowel lengths
            return 0;
        }
        return new File(languages, "French/g2p.fst").length() >= TWO_READINGS_SIZE ? TWO_READINGS : COMPOUND_KEYS;
    }
}
