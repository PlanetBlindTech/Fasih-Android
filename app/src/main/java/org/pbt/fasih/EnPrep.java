package org.pbt.fasih;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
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
 * The English front end of Fasih for NVDA 2.1 (Riad Assoum), ported line by line: en_prep.py (web and e-mail
 * addresses, paths, file names, keyboard shortcuts, abbreviations, money, dates, decades and years, Roman numerals,
 * percentages, decimals, units, identifiers), en_homographs.py (words spelled alike, for the American English
 * lexicon) and the driver's English for a bilingual voice (_en_bilingual: numbers in English words, brands and
 * letter groups spelled, a breath in a long stretch). Each method gives the same result as the Python it names.
 */
final class EnPrep {
    private EnPrep() {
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
        sb.append(text, last, text.length());
        return sb.toString();
    }

    private static Set<String> set(String s) {
        return new HashSet<>(Arrays.asList(s.trim().split("\\s+")));
    }

    private static final String[] ONES = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(" ");
    private static final String[] TENS = "_ _ twenty thirty forty fifty sixty seventy eighty ninety".split(" ");
    private static final String[] MONTHS = "January February March April May June July August September October November December".split(" ");
    private static final Map<String, String> ORD = new HashMap<>();

    static {
        ORD.put("one", "first");
        ORD.put("two", "second");
        ORD.put("three", "third");
        ORD.put("five", "fifth");
        ORD.put("eight", "eighth");
        ORD.put("nine", "ninth");
        ORD.put("twelve", "twelfth");
    }

    /** words: 0..999,999 in words (larger numbers as the add-on says them). */
    static String words(long n) {
        if (n < 20) {
            return ONES[(int) n];
        }
        if (n < 100) {
            return TENS[(int) (n / 10)] + (n % 10 != 0 ? "-" + ONES[(int) (n % 10)] : "");
        }
        if (n < 1000) {
            return ONES[(int) (n / 100)] + " hundred" + (n % 100 != 0 ? " " + words(n % 100) : "");
        }
        return words(n / 1000) + " thousand" + (n % 1000 != 0 ? " " + words(n % 1000) : "");
    }

    static String ordinal(long n) {
        String w = words(n);
        String head;
        String last;
        String sep;
        if (w.contains("-")) {
            int k = w.lastIndexOf('-');
            head = w.substring(0, k);
            last = w.substring(k + 1);
            sep = "-";
        } else {
            int k = w.lastIndexOf(' ');
            head = k >= 0 ? w.substring(0, k) : "";
            last = k >= 0 ? w.substring(k + 1) : w;
            sep = " ";
        }
        if (ORD.containsKey(last)) {
            last = ORD.get(last);
        } else if (last.endsWith("y")) {
            last = last.substring(0, last.length() - 1) + "ieth";
        } else {
            last += "th";
        }
        return (!head.isEmpty() ? head + sep : "") + last;
    }

    static String year(long n) {
        if ((2000 <= n && n <= 2009) || n < 1000 || n >= 10000) {
            return words(n);
        }
        long hi = n / 100;
        long lo = n % 100;
        if (lo == 0) {
            return words(hi) + " hundred";
        }
        return words(hi) + " " + (lo < 10 ? "oh " + ONES[(int) lo] : words(lo));
    }

    static String decade(long n) {
        if (n < 100) {
            String t = TENS[(int) (n / 10)];
            return t.substring(0, t.length() - 1) + "ies";
        }
        if (n % 100 == 0) {
            return year(n) + "s";
        }
        String w = year(n);
        return w.substring(0, w.length() - 1) + "ies";
    }

    private static int romanValue(char c) {
        switch (c) {
            case 'I':
                return 1;
            case 'V':
                return 5;
            case 'X':
                return 10;
            case 'L':
                return 50;
            case 'C':
                return 100;
            case 'D':
                return 500;
            default:
                return 1000;
        }
    }

    static int roman(String s) {
        int total = 0;
        int prev = 0;
        for (int i = s.length() - 1; i >= 0; i--) {
            int v = romanValue(s.charAt(i));
            total = v < prev ? total - v : total + v;
            prev = Math.max(prev, v);
        }
        return total;
    }

    private static final Map<String, String> LETTER_SYMBOLS = new HashMap<>();

    static {
        String[] kv = {".", "dot", "/", "slash", "\\", "backslash", "-", "dash", "_", "underscore", ":", "colon", "?", "question mark",
                "=", "equals", "&", "and", "#", "hash", "~", "tilde", "%", "percent", "+", "plus", "@", "at"};
        for (int i = 0; i < kv.length; i += 2) {
            LETTER_SYMBOLS.put(kv[i], kv[i + 1]);
        }
    }

    private static final Set<String> EXT_SAY = set("zip exe jar rar pdf docx doc txt md html htm css js py json csv png jpg jpeg gif mp3 mp4 wav ogg xlsx pptx xml ini log srt "
            + "epub apk iso dll bat sh nvda-addon");
    private static final Set<String> EXT_WORD = set("zip exe jar rar doc docx gif jpeg log ini iso bat");

    private static String spell(String s) {
        String up = s.toUpperCase(Locale.ROOT);
        StringBuilder b = new StringBuilder(up.length() * 2);
        for (int i = 0; i < up.length(); i++) {
            if (i > 0) {
                b.append(' ');
            }
            b.append(up.charAt(i));
        }
        return b.toString();
    }

    private static final Pattern VOWEL = p("[aeiouy]");

    private static boolean isAlpha(String s) {
        if (s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isLetter(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static String urlPart(String part) {
        if (part.equalsIgnoreCase("www")) {
            return "W W W";
        }
        if (part.length() <= 3 && isAlpha(part) && !VOWEL.matcher(part.toLowerCase(Locale.ROOT)).find()) {
            return spell(part);
        }
        return part;
    }

    private static final Pattern SCHEME = pi("(https?|ftp)://");
    private static final Pattern ADDRESS_SPLIT = p("([./\\\\\\-_:?=&#~%+@])");

    static String sayAddress(String s) {
        List<String> out = new ArrayList<>();
        Matcher m = SCHEME.matcher(s);
        if (m.lookingAt()) {
            out.add(spell(m.group(1)) + " colon slash slash");
            s = s.substring(m.end());
        }
        Matcher sp = ADDRESS_SPLIT.matcher(s);
        int last = 0;
        List<String> pieces = new ArrayList<>();
        while (sp.find()) {
            pieces.add(s.substring(last, sp.start()));
            pieces.add(sp.group(1));
            last = sp.end();
        }
        pieces.add(s.substring(last));
        for (String piece : pieces) {
            if (piece.isEmpty()) {
                continue;
            }
            String sym = LETTER_SYMBOLS.get(piece);
            out.add(sym != null ? sym : urlPart(piece));
        }
        return String.join(" ", out);
    }

    private static String ext(String e) {
        e = e.toLowerCase(Locale.ROOT);
        if (EXT_WORD.contains(e)) {
            return e;
        }
        if (e.contains("-")) {
            List<String> parts = new ArrayList<>();
            for (String x : e.split("-")) {
                if (!x.isEmpty()) {
                    parts.add(ext(x));
                }
            }
            return String.join(" ", parts);
        }
        return e.length() <= 4 ? spell(e) : e;
    }

    private static final Map<String, String> KEYS = new HashMap<>();

    static {
        String[] kv = {"ctrl", "Control", "control", "Control", "alt", "Alt", "shift", "Shift", "del", "Delete", "delete", "Delete",
                "esc", "Escape", "escape", "Escape", "ins", "Insert", "insert", "Insert", "pgup", "Page Up", "pgdn", "Page Down",
                "pageup", "Page Up", "pagedown", "Page Down", "win", "Windows", "windows", "Windows", "cmd", "Command",
                "tab", "Tab", "enter", "Enter", "space", "Space", "home", "Home", "end", "End", "backspace", "Backspace",
                "nvda", "N V D A", "capslock", "Caps Lock", "numpad", "Num Pad", "fn", "F N", "up", "Up", "down", "Down",
                "left", "Left", "right", "Right", "applications", "Applications", "apps", "Applications", "prtsc", "Print Screen"};
        for (int i = 0; i < kv.length; i += 2) {
            KEYS.put(kv[i], kv[i + 1]);
        }
    }

    private static final Map<String, String> UNITS = new java.util.LinkedHashMap<>();
    private static final Map<String, String> UNITS_ONE = new HashMap<>();

    static {
        String[] kv = {"km", "kilometres", "kg", "kilograms", "g", "grams", "mg", "milligrams", "cm", "centimetres", "mm", "millimetres",
                "km/h", "kilometres per hour", "mph", "miles per hour", "mi", "miles", "ft", "feet", "lb", "pounds", "lbs", "pounds",
                "oz", "ounces", "ml", "millilitres", "l", "litres", "kb", "kilobytes", "mb", "megabytes", "gb", "gigabytes",
                "tb", "terabytes", "kbps", "kilobits per second", "mbps", "megabits per second", "ghz", "gigahertz",
                "mhz", "megahertz", "khz", "kilohertz", "hz", "hertz", "ms", "milliseconds", "°c", "degrees Celsius",
                "°f", "degrees Fahrenheit", "mah", "milliamp hours", "w", "watts", "kw", "kilowatts", "v", "volts"};
        for (int i = 0; i < kv.length; i += 2) {
            UNITS.put(kv[i], kv[i + 1]);
        }
        String[] one = {"kilometres", "kilometre", "kilograms", "kilogram", "grams", "gram", "milligrams", "milligram",
                "centimetres", "centimetre", "millimetres", "millimetre", "miles", "mile", "feet", "foot", "pounds", "pound",
                "ounces", "ounce", "millilitres", "millilitre", "litres", "litre", "kilobytes", "kilobyte", "megabytes", "megabyte",
                "gigabytes", "gigabyte", "terabytes", "terabyte", "hertz", "hertz", "milliseconds", "millisecond",
                "degrees Celsius", "degree Celsius", "degrees Fahrenheit", "degree Fahrenheit", "watts", "watt",
                "kilowatts", "kilowatt", "volts", "volt"};
        for (int i = 0; i < one.length; i += 2) {
            UNITS_ONE.put(one[i], one[i + 1]);
        }
    }

    private static final String[][] ABBR = {{"\\bDr\\.(?=\\s+[A-Z])", "Doctor"}, {"\\bProf\\.(?=\\s+[A-Z])", "Professor"},
            {"\\bMrs\\.", "Missus"}, {"\\bMs\\.(?=\\s+[A-Z])", "Miz"}, {"\\bJr\\.", "Junior"}, {"\\bSr\\.", "Senior"},
            {"\\bvs\\.?(?=\\s)", "versus"}, {"\\bapprox\\.", "approximately"}, {"\\b[Nn]o\\.\\s?(?=\\d)", "number "},
            {"\\be\\.g\\.", "for example"}, {"\\bi\\.e\\.", "that is"}, {"\\bSt\\.(?=\\s+[A-Z])", "Saint"}, {"\\bAve\\.", "Avenue"},
            {"\\bDept\\.", "Department"}, {"\\bFig\\.\\s?(?=\\d)", "figure "}, {"\\bVol\\.\\s?(?=\\d)", "volume "},
            {"\\bpp\\.\\s?(?=\\d)", "pages "}, {"\\bp\\.\\s?(?=\\d)", "page "}, {"\\bca\\.\\s?(?=\\d)", "circa "}, {"\\betc\\.?", "et cetera"}};
    private static final Pattern[] ABBR_PATTERNS = new Pattern[ABBR.length];

    static {
        for (int i = 0; i < ABBR.length; i++) {
            ABBR_PATTERNS[i] = p(ABBR[i][0]);
        }
    }

    private static final String REGNAL = "Henry|Louis|Elizabeth|George|Edward|Charles|James|William|Richard|John|Pope|King|Queen|Pius|Leo|Benedict|"
            + "Gregory|Peter|Philip|Frederick|Napoleon|Mary|Anne|Victoria|Ramses|Mehmed|Suleiman|Selim|Murad|Alexander|Nicholas";
    private static final String COUNTED = "War|Chapter|Part|Volume|Book|Act|Scene|Section|Phase|Episode|Season|Article|Appendix|Unit|Level|Grade";

    private static String money(String sym, String whole, String frac) {
        String one;
        String many;
        String sub1;
        String subn;
        switch (sym) {
            case "$":
                one = "dollar";
                many = "dollars";
                sub1 = "cent";
                subn = "cents";
                break;
            case "£":
                one = "pound";
                many = "pounds";
                sub1 = "penny";
                subn = "pence";
                break;
            case "€":
                one = "euro";
                many = "euros";
                sub1 = "cent";
                subn = "cents";
                break;
            default:
                one = "yen";
                many = "yen";
                sub1 = "";
                subn = "";
                break;
        }
        // Fasih 2.2: an amount is never deleted or scaled: £0.00 is zero pounds, ¥0.50 is zero point five yen (the yen
        // has no minor unit), and a comma before exactly two final digits (2,50 €) is a decimal comma, not thousands
        whole = whole == null ? "" : whole;
        if (frac == null && MONEY_DECIMAL_COMMA.matcher(whole).matches()) {
            int comma = whole.indexOf(',');
            frac = whole.substring(comma + 1);
            whole = whole.substring(0, comma);
        }
        whole = whole.replace(",", "");
        long w = whole.isEmpty() ? 0 : Long.parseLong(whole);
        int f = frac != null && !frac.isEmpty() ? Integer.parseInt((frac + "00").substring(0, 2)) : 0;
        if (sub1.isEmpty()) {
            String num = String.valueOf(w);
            if (frac != null && !frac.isEmpty() && Long.parseLong(frac) != 0) {
                String digits = frac.replaceAll("0+$", "");
                StringBuilder sp = new StringBuilder();
                for (int i = 0; i < digits.length(); i++) {
                    sp.append(' ').append(digits.charAt(i));
                }
                num += " point" + sp;
            }
            return num + " " + (w == 1 && f == 0 ? one : many);
        }
        List<String> out = new ArrayList<>(2);
        if (w != 0 || f == 0) {
            out.add(w + " " + (w == 1 ? one : many));
        }
        if (f != 0) {
            out.add(f + " " + (f == 1 ? sub1 : subn));
        }
        return String.join(" and ", out);
    }

    private static final Pattern URL;
    private static final Pattern EMAIL = p("\\b[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+\\b");
    private static final Pattern WIN_PATH = p("\\b([A-Za-z]):\\\\((?:[^\\\\\\s]+\\\\?)*)");
    private static final Pattern FILE;
    private static final Pattern KEY_COMBO = p("\\b(?:[A-Za-z]+\\d*\\s*\\+\\s*)+[A-Za-z0-9]+\\b");
    private static final Pattern PLUS_SPLIT = p("\\s*\\+\\s*");
    private static final Pattern F_KEY = p("^F(\\d{1,2})$");
    private static final Pattern CTRL = p("\\bCtrl\\b");
    private static final Pattern MONEY_BEFORE = p("([$£€¥])\\s?(\\d[\\d,]*)(?:\\.(\\d+))?\\b");
    private static final Pattern MONEY_AFTER = p("\\b(\\d[\\d,]*)(?:\\.(\\d{1,2}))?\\s?([€$£¥])");
    private static final Pattern MONEY_DECIMAL_COMMA = p("\\d{1,3},\\d{2}");
    private static final Pattern ISO_DATE = p("\\b(\\d{4})-(\\d{1,2})-(\\d{1,2})\\b");
    private static final Pattern SLASH_DATE = p("\\b(\\d{1,2})[/.](\\d{1,2})[/.](\\d{4}|\\d{2})\\b");
    private static final Pattern DECADE = p("\\b(1[1-9]\\d0|20[0-9]0)s\\b");
    private static final Pattern SHORT_DECADE = p("(?:'|\\b)([2-9]0)s\\b");
    private static final Pattern YEAR_AFTER = pi("\\b(in|since|by|until|till|from|to|of|year|before|after|around|circa|during|early|late|mid|summer|winter|spring|autumn|fall)\\s+(1[1-9]\\d\\d|20[1-9]\\d)\\b(?!\\s*(?:%|percent|[a-z]))");
    private static final Pattern ERA = p("\\b(1[1-9]\\d\\d|20\\d\\d)\\s*(BC|BCE|AD|CE)\\b");
    private static final Pattern ROMAN_COUNTED = p("\\b(" + COUNTED + ")\\s+([IVXLC]{1,6})\\b");
    private static final Pattern ROMAN_REGNAL = p("\\b(" + REGNAL + ")\\s+([IVXLC]{1,6})\\b");
    private static final Pattern PERCENT = p("(\\d)\\s?%");
    /** 1.12.20, also right after a letter (Fasih 2.2: v1.12.20 is a version, not 1.12 point 2 0). */
    private static final Pattern DOTTED = p("(?<![\\d.])(\\d+)\\.(\\d+)\\.(\\d+)(?:\\.(\\d+))?\\b");
    private static final Pattern DECIMAL = p("\\b(\\d+)\\.(\\d+)\\b");
    private static final Pattern UNIT;
    private static final Pattern AMP = p("(?<=\\w)\\s*&\\s*(?=\\w)");
    private static final Pattern AT = p("(?<![\\w.])@(?=\\w)");
    private static final Pattern HASH = p("(?<![\\w&])#(?=[A-Za-z])");
    private static final Pattern SNAKE = p("(?<=[A-Za-z])_(?=[A-Za-z])");
    private static final Pattern CAMEL = p("\\b([a-z]+)((?:[A-Z][a-z]+){1,})\\b");
    private static final Pattern CAP = p("([A-Z])");

    static {
        URL = pi("(?:(?:https?|ftp)://|www\\.)[^\\s<>\"]+[^\\s<>\".,;:!?)]");
        List<String> exts = new ArrayList<>(EXT_SAY);
        exts.sort((a, b) -> b.length() != a.length() ? b.length() - a.length() : a.compareTo(b));
        StringBuilder alt = new StringBuilder();
        for (String e : exts) {
            if (alt.length() > 0) {
                alt.append('|');
            }
            alt.append(Pattern.quote(e));
        }
        FILE = pi("\\b([\\w-]+)\\.(" + alt + ")\\b");
        List<String> units = new ArrayList<>();
        for (String k : UNITS.keySet()) {
            if (!k.startsWith("°") && !k.startsWith("km/")) {
                units.add(k);
            }
        }
        units.sort((a, b) -> b.length() - a.length());
        StringBuilder ualt = new StringBuilder();
        for (String k : units) {
            ualt.append('|').append(Pattern.quote(k));
        }
        UNIT = pi("\\b(\\d[\\d,]*)\\s?(km/h|°[CF]" + ualt + ")(?![\\w/])");
    }

    // Fasih 2.22: ordinals (1st, 22nd, 103rd), clock times (bilingual voices), short weekday and month names in dates,
    // and a year after a month
    private static final Pattern ORDINAL_NUM = p("\\b(\\d{1,3}(?:,\\d{3})|\\d{1,6})(st|nd|rd|th|ST|ND|RD|TH)\\b");
    private static final Pattern CLOCK = p("(?<![\\d:.])([01]?\\d|2[0-3]):([0-5]\\d)(?![\\d:])(?:\\s?([AaPp])\\.?\\s?[Mm]\\.?(?![A-Za-z]))?");
    private static final String ABBR_DOT = "(?:\\.(?=,|\\s*\\d|\\s+[a-z]))?";
    private static final String MON = "(Jan|Feb|Mar|Apr|Jun|Jul|Aug|Sept?|Oct|Nov|Dec)";
    private static final String DAY = "(Mon|Tues?|Wed|Thu(?:rs?)?|Fri|Sat|Sun)";
    private static final String MONTH_NAMES = "January|February|March|April|May|June|July|August|September|October|November|December";
    private static final Pattern MON_BEFORE_NUM = p("\\b" + MON + "\\.?(?=\\s+\\d)");
    private static final Pattern MON_AFTER_NUM = p("(?<=\\d)(\\s+)" + MON + "\\b" + ABBR_DOT);
    private static final Pattern DAY_IN_DATE = p("\\b" + DAY + "\\.?(?=,?\\s*(?:\\d|(?:" + MONTH_NAMES + ")\\b))");
    private static final Pattern DAY_RANGE = p("\\b" + DAY + "\\.?(\\s*(?:-|\u2013|to|through)\\s*)" + DAY + "\\b" + ABBR_DOT);
    private static final Pattern DAY_UNAMBIGUOUS = p("\\b(Tues?|Thu(?:rs?)?|Fri)\\b" + ABBR_DOT);
    private static final Pattern DAY_IN_LIST = p("(day(?:,| and| or|, and|, or)\\s+)(Mon|Wed|Sat|Sun)\\b" + ABBR_DOT);
    private static final Pattern YEAR_AFTER_MONTH = p("\\b(" + MONTH_NAMES + ")(\\s+\\d{1,2}(?:st|nd|rd|th)?,?|,)?\\s+(1[1-9]\\d\\d|20\\d\\d)\\b(?![\\d:.,]\\d)");
    private static final java.util.Map<String, String> MONTH_FULL = new java.util.HashMap<>();
    private static final java.util.Map<String, String> DAY_FULL = new java.util.HashMap<>();

    static {
        String[] shortMonths = "Jan Feb Mar Apr May Jun Jul Aug Sep Oct Nov Dec".split(" ");
        for (int i = 0; i < 12; i++) {
            MONTH_FULL.put(shortMonths[i], MONTHS[i]);
        }
        MONTH_FULL.put("Sept", "September");
        String[][] days = {{"Mon", "Monday"}, {"Tue", "Tuesday"}, {"Tues", "Tuesday"}, {"Wed", "Wednesday"},
                {"Thu", "Thursday"}, {"Thur", "Thursday"}, {"Thurs", "Thursday"}, {"Fri", "Friday"},
                {"Sat", "Saturday"}, {"Sun", "Sunday"}};
        for (String[] d : days) {
            DAY_FULL.put(d[0], d[1]);
        }
    }

    /** What may follow a sentence-ending AM. or p.m. (en_prep 2.23; case-sensitive, as in Python). */
    private static final Pattern SENTENCE_START = Pattern.compile("\\s*(?:$|[A-Z\"'(\u2018\u201c])");

    /** en_prep 2.23 clock(): 10:45, 3:05 pm, 9:00 a.m. */
    private static String clock(Matcher m, String text) {
        int h = Integer.parseInt(m.group(1));
        int mi = Integer.parseInt(m.group(2));
        String ap = m.group(3);
        String said;
        if (mi == 0) {
            said = words(h) + (ap == null && h <= 12 ? " o'clock" : ap == null ? " hundred" : "");
        } else {
            said = words(h) + " " + (mi < 10 ? "oh " + ONES[mi] : words(mi));
        }
        // 2.23: the dot of AM. / p.m. that ends the sentence stays a full stop, or the sentence ran into the next
        String end = ap != null && m.group().endsWith(".")
                && SENTENCE_START.matcher(text).region(m.end(), text.length()).lookingAt() ? "." : "";
        return said + (ap != null ? " " + ap.toUpperCase(Locale.ROOT) + " M" : "") + end;
    }

    private static String date(int d, int mo, String y, boolean dayFirst) {
        if (!(1 <= mo && mo <= 12 && 1 <= d && d <= 31)) {
            return null;
        }
        long yy = Long.parseLong(y);
        if (d > AddonNumbers.daysInMonth(mo, yy < 100 ? yy + 2000 : yy)) {
            return null;            // Fasih 2.2: 31/02 and 29/02/2025 are not dates
        }
        return !dayFirst ? MONTHS[mo - 1] + " " + ordinal(d) + ", " + year(yy)
                : "the " + ordinal(d) + " of " + MONTHS[mo - 1] + " " + year(yy);
    }

    /** en_prep.prepare. dayFirst: 04/12/2026 is 4 December; homographs: for the American English lexicon. */
    static String prepare(String text, final boolean dayFirst, boolean homographs) {
        return prepare(text, dayFirst, homographs, false);
    }

    /**
     * clockTimes: say clock times here (Fasih 2.22, for the bilingual voices); the English voices have
     * EnglishTimeReader after this, which says 22:30 as "ten thirty p m".
     */
    static String prepare(String text, final boolean dayFirst, boolean homographs, boolean clockTimes) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        try {
            String t = text;
            t = sub(URL, t, m -> sayAddress(m.group()));
            t = sub(EMAIL, t, m -> sayAddress(m.group()));
            t = sub(WIN_PATH, t, m -> {
                List<String> parts = new ArrayList<>();
                for (String x : m.group(2).split("\\\\")) {
                    if (!x.isEmpty()) {
                        parts.add(x);
                    }
                }
                return m.group(1).toUpperCase(Locale.ROOT) + " colon backslash " + String.join(" backslash ", parts);
            });
            t = sub(FILE, t, m -> m.group(1) + " dot " + ext(m.group(2)));
            t = sub(KEY_COMBO, t, m -> {
                String[] parts = PLUS_SPLIT.split(m.group(), -1);
                boolean any = false;
                for (String part : parts) {
                    if (KEYS.containsKey(part.toLowerCase(Locale.ROOT))) {
                        any = true;
                        break;
                    }
                }
                if (!any) {
                    return m.group();
                }
                List<String> out = new ArrayList<>(parts.length);
                for (String part : parts) {
                    String k = KEYS.get(part.toLowerCase(Locale.ROOT));
                    if (k == null) {
                        Matcher f = F_KEY.matcher(part);
                        k = f.matches() ? "F " + words(Long.parseLong(f.group(1))) : part;
                    }
                    out.add(k);
                }
                return String.join(" ", out);
            });
            t = CTRL.matcher(t).replaceAll("Control");
            for (int i = 0; i < ABBR.length; i++) {
                t = ABBR_PATTERNS[i].matcher(t).replaceAll(Matcher.quoteReplacement(ABBR[i][1]));
            }
            t = sub(MONEY_BEFORE, t, m -> money(m.group(1), m.group(2), m.group(3)));
            t = sub(MONEY_AFTER, t, m -> money(m.group(3), m.group(1), m.group(2)));
            t = sub(ISO_DATE, t, m -> {
                String d = date(Integer.parseInt(m.group(3)), Integer.parseInt(m.group(2)), m.group(1), dayFirst);
                return d != null ? d : m.group();
            });
            t = sub(SLASH_DATE, t, m -> {
                int a = Integer.parseInt(m.group(1));
                int b = Integer.parseInt(m.group(2));
                String y = m.group(3);
                if (y.length() == 2) {
                    y = Integer.parseInt(y) < 50 ? "20" + y : "19" + y;
                }
                int d;
                int mo;
                if ((dayFirst && b > 12 && 12 >= a) || (!dayFirst && a <= 12)) {
                    d = b;
                    mo = a;
                } else {
                    d = a;
                    mo = b;
                }
                String r = date(d, mo, y, dayFirst);
                return r != null ? r : m.group();
            });
            t = sub(ORDINAL_NUM, t, m -> {
                long n = Long.parseLong(m.group(1).replace(",", ""));
                String suf = m.group(2).toLowerCase(Locale.ROOT);
                long r100 = n % 100;
                long r10 = n % 10;
                String want = 10 <= r100 && r100 <= 20 ? "th" : r10 == 1 ? "st" : r10 == 2 ? "nd" : r10 == 3 ? "rd" : "th";
                return suf.equals(want) && n < 1000000 ? ordinal(n) : m.group();
            });
            if (clockTimes) {
                final String clockText = t;
                t = sub(CLOCK, t, mm -> clock(mm, clockText));
            }
            t = sub(MON_BEFORE_NUM, t, m -> MONTH_FULL.get(m.group(1)));
            t = sub(MON_AFTER_NUM, t, m -> m.group(1) + MONTH_FULL.get(m.group(2)));
            t = sub(DAY_IN_DATE, t, m -> DAY_FULL.get(m.group(1)));
            t = sub(DAY_RANGE, t, m -> {
                String mid = m.group(2).trim();
                return DAY_FULL.get(m.group(1)) + ("-".equals(mid) || "\u2013".equals(mid) ? " to " : m.group(2))
                        + DAY_FULL.get(m.group(3));
            });
            t = sub(DAY_UNAMBIGUOUS, t, m -> DAY_FULL.get(m.group(1)));
            for (int i = 0; i < 2; i++) {
                t = sub(DAY_IN_LIST, t, m -> m.group(1) + DAY_FULL.get(m.group(2)));
            }
            t = sub(YEAR_AFTER_MONTH, t, m -> m.group(1) + (m.group(2) != null ? m.group(2) : "") + " "
                    + year(Long.parseLong(m.group(3))));
            t = sub(DECADE, t, m -> decade(Long.parseLong(m.group(1))));
            t = sub(SHORT_DECADE, t, m -> decade(Long.parseLong(m.group(1))));
            t = sub(YEAR_AFTER, t, m -> m.group(1) + " " + year(Long.parseLong(m.group(2))));
            t = sub(ERA, t, m -> year(Long.parseLong(m.group(1))) + " " + spell(m.group(2)));
            t = sub(ROMAN_COUNTED, t, m -> m.group(1) + " " + words(roman(m.group(2))));
            t = sub(ROMAN_REGNAL, t, m -> m.group(1) + " the " + ordinal(roman(m.group(2))));
            t = PERCENT.matcher(t).replaceAll("$1 percent");
            t = sub(DOTTED, t, m -> {
                List<String> g = new ArrayList<>(4);
                for (int i = 1; i <= 4; i++) {
                    if (m.group(i) != null && !m.group(i).isEmpty()) {
                        g.add(m.group(i));
                    }
                }
                return String.join(" dot ", g);
            });
            t = sub(DECIMAL, t, m -> m.group(1) + " point " + spell(m.group(2)));
            t = sub(UNIT, t, m -> {
                String n = m.group(1);
                String u = UNITS.get(m.group(2).toLowerCase(Locale.ROOT));
                if (u == null) {
                    return m.group();
                }
                if (n.replace(",", "").equals("1")) {
                    String one = UNITS_ONE.get(u);
                    u = one != null ? one : u;
                }
                return n + " " + u;
            });
            t = AMP.matcher(t).replaceAll(" and ");
            t = AT.matcher(t).replaceAll("at ");
            t = HASH.matcher(t).replaceAll("hashtag ");
            if (homographs) {
                t = Homographs.disambiguate(t);
            }
            t = SNAKE.matcher(t).replaceAll(" ");
            t = sub(CAMEL, t, m -> m.group(1).length() > 2 ? m.group(1) + CAP.matcher(m.group(2)).replaceAll(" $1") : m.group());
            return t;
        } catch (RuntimeException e) {
            return text;
        }
    }

    // English for a bilingual voice

    /** English letter names, as words the bilingual voices' English dictionary knows. */
    private static final String[] EN_LETTERS = {"ay", "bee", "see", "dee", "ee", "ef", "gee", "aitch", "eye", "jay", "kay", "el", "em",
            "en", "oh", "pee", "cue", "ar", "ess", "tee", "you", "vee", "double you", "ex", "why", "zee"};

    /** The letters of {@code text} named in English (a bilingual voice has no Latin letter names). */
    static String letterNames(String text) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                continue;
            }
            char l = Character.toLowerCase(c);
            out.add(l >= 'a' && l <= 'z' ? EN_LETTERS[l - 'a'] : String.valueOf(c));
        }
        return String.join(" ", out);
    }

    private static final Pattern JOINED_CAPS = p("\\b([a-z])([A-Z]{2,})\\b");
    private static final Pattern CAMEL_SPLIT = p("(?<=[a-z])(?=[A-Z][a-z])");
    private static final Pattern LETTERS_BEFORE_DIGITS = p("\\b([A-Za-z]{1,3})(?=\\d)");
    private static final Pattern EN_NUMBER = p("(?<![\\d.,])(\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.(\\d+))?(?![\\d])");

    /** The driver's _en_bilingual: English for a bilingual voice, whose language reads digits in Arabic. */
    static String enBilingual(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        text = sub(JOINED_CAPS, text, m -> m.group(1) + " " + spellLetters(m.group(2)));
        text = CAMEL_SPLIT.matcher(text).replaceAll(" ");
        String t = prepare(text, true, false, true);
        try {
            t = sub(LETTERS_BEFORE_DIGITS, t, m -> spell(m.group(1)) + " ");
            final String s = t;
            t = sub(EN_NUMBER, s, m -> {
                String whole = m.group(1).replace(",", "");
                String frac = m.group(2);
                String out = words(Long.parseLong(whole));
                if (frac != null && !frac.isEmpty()) {
                    List<String> ds = new ArrayList<>();
                    for (int i = 0; i < frac.length(); i++) {
                        ds.add(words(frac.charAt(i) - '0'));
                    }
                    out += " point " + String.join(" ", ds);
                }
                boolean before = m.start() > 0 && Character.isLetter(s.charAt(m.start() - 1));
                boolean after = m.end() < s.length() && Character.isLetter(s.charAt(m.end()));
                return (before ? " " : "") + out + (after ? " " : "");
            });
        } catch (RuntimeException ignored) {
        }
        return bilingualBreaks(spellVowelless(t), 11);
    }

    private static String spellLetters(String s) {
        StringBuilder b = new StringBuilder(s.length() * 2);
        for (int i = 0; i < s.length(); i++) {
            if (i > 0) {
                b.append(' ');
            }
            b.append(s.charAt(i));
        }
        return b.toString();
    }

    private static final Pattern VOWELLESS = p("(?<![\\w'])([BCDFGHJKLMNPQRSTVWXZbcdfghjklmnpqrstvwxz]{2,})(?![\\w'])");
    private static final Set<String> KEEP_VOWELLESS = set("hmm shh psst brr nth pfft grr");

    static String spellVowelless(String t) {
        return sub(VOWELLESS, t, m -> KEEP_VOWELLESS.contains(m.group(1).toLowerCase(Locale.ROOT)) ? m.group(1) : spell(m.group(1)));
    }

    private static final Set<String> PHRASE_START = set("and but or so because that which who where when while if "
            + "are is was were to for with from after before until although");
    private static final Pattern BREAK_SPLIT = p("([.,;:!?()\\[\\]{}\\n،؛؟-]+\\s*)");

    static String bilingualBreaks(String t, int longest) {
        List<String> parts = new ArrayList<>();
        Matcher m = BREAK_SPLIT.matcher(t);
        int last = 0;
        while (m.find()) {
            parts.add(t.substring(last, m.start()));
            parts.add(m.group(1));
            last = m.end();
        }
        parts.add(t.substring(last));
        StringBuilder out = new StringBuilder(t.length() + 8);
        for (String part : parts) {
            List<String> words = new ArrayList<>(Arrays.asList(part.split(" ", -1)));
            while (true) {
                List<Integer> real = new ArrayList<>();
                for (int i = 0; i < words.size(); i++) {
                    if (!words.get(i).isEmpty()) {
                        real.add(i);
                    }
                }
                if (real.size() <= longest) {
                    break;
                }
                int mid = real.size() / 2;
                int best = -1;
                int bestDist = Integer.MAX_VALUE;
                for (int k = 0; k < real.size(); k++) {
                    int i = real.get(k);
                    if (4 <= k && k <= real.size() - 4 && PHRASE_START.contains(words.get(i).toLowerCase(Locale.ROOT))) {
                        int dist = Math.abs(k - mid);
                        if (dist < bestDist) {
                            best = i;
                            bestDist = dist;
                        }
                    }
                }
                if (best < 0) {
                    break;
                }
                int j = real.get(real.indexOf(best) - 1);
                words.set(j, words.get(j) + ",");
                out.append(String.join(" ", words.subList(0, best))).append(' ');
                words = new ArrayList<>(words.subList(best, words.size()));
            }
            out.append(String.join(" ", words));
        }
        return out.toString();
    }

    // homographs (American English)

    static final class Homographs {
        private Homographs() {
        }

        private static final Set<String> DET = set("the a an this that these those my your his her its our their no every each some any another which whose what either neither");
        private static final Set<String> PREP = set("of in on for with by from at about into onto over under through without within between against during after before upon via per among across");
        private static final Set<String> MODAL = set("will would can could should must may might shall cannot can't won't wouldn't couldn't shouldn't mustn't 'll 'd ll");
        private static final Set<String> DO = set("do does did don't doesn't didn't not never please let's lets");
        private static final Set<String> SUBJ = set("i you we they");
        private static final Set<String> SUBJ3 = set("he she it who");
        private static final Set<String> PERF = set("have has had having 've was were been be being is are am 's");
        private static final Set<String> OBJ = union(DET, set("it them me us him her you all"));
        private static final Set<String> QUANT = set("many few several all both two three four five six seven eight nine ten most more");
        private static final Set<String> VERBY = union(set("to"), MODAL, DO);
        private static final Set<String> SUBJ_ALL = union(SUBJ, SUBJ3);
        private static final Set<String> VERBY_SUBJ = union(VERBY, SUBJ);
        private static final Set<String> LIVE_NEXT = set("music show shows stream streams streaming broadcast broadcasts performance performances concert concerts event events "
                + "wire coverage version album recording recordings chat update updates demo tv radio feed audience action bait "
                + "ammunition footage blog session sessions translation captions caption preview region regions mode data on");
        private static final Set<String> LIVE_PREV = set("go goes went gone going is are was were be been being broadcast broadcasting stream streaming streamed performed "
                + "performing play played playing now still");
        private static final Set<String> CLOSE_NEXT = set("to by friend friends call calls relationship relationships enough attention together family range contact "
                + "relative relatives second look eye behind proximity encounter encounters quarters up");
        private static final Set<String> CLOSE_PREV = set("very so too quite is are was were be being been get gets got getting stay stayed staying come came coming more most "
                + "really pretty as remain remains a");
        private static final Set<String> METAL_NEXT = set("poisoning pipe pipes paint pencil pencils levels level exposure contamination bullet bullets acid free shot weight weights");
        private static final Set<String> BASS_FISH = set("fish fishing boat lake pond");
        private static final Set<String> BASS_FISH_PREV = set("sea striped largemouth smallmouth caught catch");
        private static final Set<String> NOUN_VERB = set("record present object project produce permit conduct contract increase decrease import progress rebel subject "
                + "suspect convert conflict contest insult protest refund reject survey upset update extract combat transfer transport perfect console "
                + "compound discount digest convict defect torment segment implant insert recall reset addict ally");
        private static final Set<String> ATE = set("separate estimate graduate moderate alternate appropriate associate duplicate approximate advocate delegate");
        private static final Map<String, String> ATE_KIND = new HashMap<>();
        private static final Set<String> TARGETS = new HashSet<>();

        static {
            for (String w : new String[]{"separate", "moderate", "alternate", "appropriate", "approximate"}) {
                ATE_KIND.put(w, "adj");
            }
            TARGETS.addAll(NOUN_VERB);
            for (String w : NOUN_VERB) {
                TARGETS.add(w + "s");
            }
            TARGETS.addAll(ATE);
            TARGETS.addAll(set("read live close use excuse abuse house lead wind winds tear tears wound bass polish desert"));
        }

        @SafeVarargs
        private static Set<String> union(Set<String>... sets) {
            Set<String> out = new HashSet<>();
            for (Set<String> s : sets) {
                out.addAll(s);
            }
            return out;
        }

        private static boolean in(String w, Set<String> s) {
            return w != null && s.contains(w);
        }

        private static boolean in(String w, String... options) {
            if (w == null) {
                return false;
            }
            for (String o : options) {
                if (o.equals(w)) {
                    return true;
                }
            }
            return false;
        }

        private static boolean isDigits(String w) {
            if (w == null || w.isEmpty()) {
                return false;
            }
            for (int i = 0; i < w.length(); i++) {
                if (!Character.isDigit(w.charAt(i))) {
                    return false;
                }
            }
            return true;
        }

        private static String decide(String low, int i, List<String> words, boolean capMid) {
            String p1 = i > 0 ? words.get(i - 1) : null;
            String p2 = i > 1 ? words.get(i - 2) : null;
            String n1 = i + 1 < words.size() ? words.get(i + 1) : null;
            boolean nounish = in(p1, DET) || in(p1, PREP) || (p1 != null && p1.endsWith("'s")) || isDigits(p1);
            boolean verbish = in(p1, VERBY) || in(p1, SUBJ) || (p1 == null && in(n1, OBJ))
                    || (in(p1, "and", "or") && in(n1, OBJ) && !in(p2, DET));
            String base = low.endsWith("s") && NOUN_VERB.contains(low.substring(0, low.length() - 1)) ? low.substring(0, low.length() - 1) : low;
            if (NOUN_VERB.contains(base)) {
                boolean plural = !base.equals(low);
                if (plural) {
                    if (in(p1, SUBJ3) || (in(p1, "also", "often", "always", "never", "usually", "still") && in(p2, SUBJ3))) {
                        return low + "verb";
                    }
                    if (nounish || in(p1, QUANT)) {
                        return low + "noun";
                    }
                    return null;
                }
                if (nounish) {
                    return low + "noun";
                }
                if (verbish || (in(p1, "also", "often", "always", "never", "just", "then", "not") && in(p2, VERBY_SUBJ))) {
                    return low + "verb";
                }
                return null;
            }
            if (ATE.contains(low)) {
                if (in(p1, VERBY) || in(p1, SUBJ) || (p1 == null && in(n1, OBJ))) {
                    return low + "verb";
                }
                if (nounish || in(p1, "is", "are", "was", "were", "be", "very", "more", "most", "as") || in(n1, "from", "and")) {
                    String kind = ATE_KIND.get(low);
                    return low + (kind != null ? kind : "noun");
                }
                return null;
            }
            switch (low) {
                case "read": {
                    boolean past = (in(p1, SUBJ3) && !"who".equals(p1)) || in(p1, PERF) || "by".equals(n1)
                            || (in(p1, "already", "just", "never", "ever", "recently", "once", "also") && (in(p2, PERF) || in(p2, SUBJ_ALL)));
                    if (!past && in(p1, SUBJ) && in(n1, "it", "that", "this", "the", "a", "an", "about", "yesterday")) {
                        for (int k = i + 1; k < Math.min(words.size(), i + 6); k++) {
                            if (in(words.get(k), "yesterday", "ago", "last", "once", "already")) {
                                past = true;
                                break;
                            }
                        }
                    }
                    if (in(p1, VERBY)) {
                        past = false;
                    }
                    return past ? "readpast" : "readpresent";
                }
                case "live":
                case "lives": {
                    if (low.equals("lives")) {
                        return null;
                    }
                    boolean adj = in(n1, LIVE_NEXT) || in(p1, LIVE_PREV) || in(p1, DET) || in(p1, "go", "went", "goes")
                            || (n1 == null && in(p1, "go", "went", "goes", "gone", "going", "now"));
                    if (in(p1, VERBY) || in(p1, SUBJ) || in(p1, "who", "where", "people", "they")) {
                        adj = false;
                    }
                    return adj ? "liveadj" : "liveverb";
                }
                case "close": {
                    if ("the".equals(p1) && "of".equals(n1)) {
                        return "closeverb";
                    }
                    boolean adj = (in(n1, CLOSE_NEXT) || in(p1, CLOSE_PREV)) && !in(p1, VERBY) && !in(p1, SUBJ);
                    return adj ? "closeadj" : "closeverb";
                }
                case "use": {
                    boolean noun = nounish || in(p1, "much", "little", "good", "great", "full", "common", "personal", "commercial", "fair")
                            || in(n1, "of", "case", "cases");
                    if (in(p1, VERBY) || in(p1, SUBJ)) {
                        noun = false;
                    }
                    return noun ? "usenoun" : "useverb";
                }
                case "excuse":
                case "abuse": {
                    if (nounish || in(p1, "an", "good", "poor", "lame", "child", "drug", "substance", "verbal", "physical")) {
                        return low + "noun";
                    }
                    if (in(p1, VERBY) || in(p1, SUBJ) || in(n1, "me", "us", "him", "her", "them", "my", "the", "it", "your", "yourself")) {
                        return low + "verb";
                    }
                    return null;
                }
                case "house":
                    if (in(p1, VERBY) || (in(p1, SUBJ) && in(n1, OBJ)) || (p1 == null && in(n1, OBJ) && !in(n1, DET))) {
                        return "houseverb";
                    }
                    return null;
                case "lead":
                    if (in(n1, METAL_NEXT) || ("of".equals(p1) && in(p2, "made", "full", "traces", "levels", "amounts"))) {
                        return "leadmetal";
                    }
                    return null;
                case "wind":
                    if ((in(p1, VERBY) || in(p1, SUBJ) || in(n1, "up", "down", "back", "around", "it", "them", "your", "my", "the")) && !in(p1, DET)) {
                        return "windverb";
                    }
                    return null;
                case "winds":
                    if ((in(p1, SUBJ3) || in(n1, "up", "down", "around", "its", "his", "her", "through")) && !in(p1, DET)
                            && !in(p1, "strong", "high", "cold", "trade")) {
                        return "windsverb";
                    }
                    return null;
                case "tear":
                case "tears": {
                    String[] nxt = {"up", "down", "apart", "off", "open", "it", "them", "the", "through", "into", "out", "away", "my", "your", "his", "her"};
                    if (low.equals("tear") && (in(p1, VERBY) || in(p1, SUBJ) || in(n1, nxt)) && !in(p1, DET)) {
                        return "tearverb";
                    }
                    if (low.equals("tears") && in(p1, SUBJ3) && in(n1, nxt)) {
                        return "tearsverb";
                    }
                    return null;
                }
                case "wound":
                    if ((in(p1, SUBJ_ALL) || in(p1, PERF)) && in(n1, "up", "down", "around", "back", "the", "it", "its", "his", "her", "their",
                            "through", "tightly", "itself")) {
                        return "woundpast";
                    }
                    return null;
                case "bass":
                    if (in(n1, BASS_FISH) || in(p1, BASS_FISH_PREV)) {
                        return null;
                    }
                    return "bassmusic";
                case "polish":
                    if (capMid || in(n1, "language", "people", "government", "president", "city", "border", "history", "food", "culture",
                            "translation", "version", "zloty")) {
                        return "polishcountry";
                    }
                    if (in(p1, VERBY) || in(p1, SUBJ) || in(p1, DET) || in(p1, "nail", "shoe", "furniture")) {
                        return "polishverb";
                    }
                    return null;
                case "desert":
                    if (in(p1, VERBY) || in(p1, SUBJ)) {
                        return "desertverb";
                    }
                    return null;
                default:
                    return null;
            }
        }

        private static volatile Set<String> keys;

        /** The keys present in the lexicon: only those are written. */
        private static Set<String> keys() {
            Set<String> k = keys;
            if (k != null) {
                return k;
            }
            Set<String> loaded = new HashSet<>();
            try {
                android.content.res.AssetManager am = AddonText.assetsOrNull();
                if (am != null) {
                    try (InputStream in = am.open("english/en_homographs.tsv");
                         BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = r.readLine()) != null) {
                            if (!line.trim().isEmpty() && !line.startsWith("#")) {
                                loaded.add(line.split("\t", 2)[0]);
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            keys = loaded;
            return loaded;
        }

        private static final Pattern TOK = p("[A-Za-z]+(?:'[A-Za-z]+)?|\\s+|[^\\sA-Za-z]");
        private static final String BOUNDARY = ".!?;:,()[]\"";

        static String disambiguate(String text) {
            List<String> toks = new ArrayList<>();
            Matcher m = TOK.matcher(text);
            while (m.find()) {
                toks.add(m.group());
            }
            Set<String> known = keys();
            List<String> words = new ArrayList<>();
            List<Integer> where = new ArrayList<>();
            for (int k = 0; k < toks.size(); k++) {
                String t = toks.get(k);
                if (Character.isLetter(t.charAt(0))) {
                    words.add(t.toLowerCase(Locale.ROOT));
                    where.add(k);
                } else if (!isSpace(t) && t.length() == 1 && BOUNDARY.indexOf(t.charAt(0)) >= 0) {
                    words.add(null);
                    where.add(-1);
                }
            }
            List<String> out = new ArrayList<>(toks);
            for (int i = 0; i < words.size(); i++) {
                String w = words.get(i);
                if (w == null || !TARGETS.contains(w)) {
                    continue;
                }
                String t = toks.get(where.get(i));
                boolean sentStart = i == 0 || words.get(i - 1) == null;
                String key = decide(w, i, words, Character.isUpperCase(t.charAt(0)) && !sentStart);
                if (key != null && known.contains(key)) {
                    out.set(where.get(i), key);
                }
            }
            StringBuilder sb = new StringBuilder(text.length() + 16);
            for (String s : out) {
                sb.append(s);
            }
            return sb.toString();
        }

        private static boolean isSpace(String s) {
            for (int i = 0; i < s.length(); i++) {
                if (!Character.isWhitespace(s.charAt(i))) {
                    return false;
                }
            }
            return true;
        }
    }
}
