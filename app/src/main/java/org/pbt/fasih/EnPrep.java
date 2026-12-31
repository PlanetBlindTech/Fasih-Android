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

    /** A whole number in words. */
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
        long size = n >= 1000000000000L ? 1000000000000L : n >= 1000000000L ? 1000000000L : n >= 1000000L ? 1000000L : 1000L;
        String name = size == 1000L ? " thousand" : size == 1000000L ? " million" : size == 1000000000L ? " billion" : " trillion";
        return words(n / size) + name + (n % size != 0 ? " " + words(n % size) : "");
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
        return n % 100 == 10 ? w + "s" : w.substring(0, w.length() - 1) + "ies";       // Nineteen tens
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

    private static final Pattern SCHEME = pi("(https?|ftp|file)://");
    private static final Pattern ADDRESS_SPLIT = p("([./\\\\\\-_:?=&#~%+@])");

    static String sayAddress(String s) {
        List<String> out = new ArrayList<>();
        Matcher m = SCHEME.matcher(s);
        if (m.lookingAt()) {
            out.add((m.group(1).equalsIgnoreCase("file") ? "file" : spell(m.group(1))) + " colon slash slash");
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
        String[] kv = {"km", "kilometres", "kg", "kilograms", "g", "grams", "mg", "milligrams", "cm", "centimetres", "mm", "millimetres", "km/h", "kilometres per hour", "mph", "miles per hour", "mi", "miles", "ft", "feet", "lb", "pounds", "lbs", "pounds", "oz", "ounces", "ml", "millilitres", "l", "litres", "kb", "kilobytes", "mb", "megabytes", "gb", "gigabytes", "tb", "terabytes", "kbps", "kilobits per second", "mbps", "megabits per second", "ghz", "gigahertz", "mhz", "megahertz", "khz", "kilohertz", "hz", "hertz", "ms", "milliseconds", "\u00B0c", "degrees Celsius", "\u00B0f", "degrees Fahrenheit", "mah", "milliamp hours", "w", "watts", "kw", "kilowatts", "v", "volts", "gbps", "gigabits per second", "kwh", "kilowatt hours", "db", "decibels", "fps", "frames per second", "px", "pixels", "kcal", "kilocalories", "min", "minutes", "mins", "minutes", "sec", "seconds", "secs", "seconds", "hr", "hours", "hrs", "hours", "m\u00B2", "square metres", "m\u00B3", "cubic metres", "km\u00B2", "square kilometres", "km\u00B3", "cubic kilometres", "cm\u00B2", "square centimetres", "cm\u00B3", "cubic centimetres", "ft\u00B2", "square feet", "\u00B0", "degrees", "\u00BA", "degrees"};
        for (int i = 0; i < kv.length; i += 2) {
            UNITS.put(kv[i], kv[i + 1]);
        }
        String[] one = {"kilometres", "kilometre", "kilograms", "kilogram", "grams", "gram", "milligrams", "milligram", "centimetres", "centimetre", "millimetres", "millimetre", "miles", "mile", "feet", "foot", "pounds", "pound", "ounces", "ounce", "millilitres", "millilitre", "litres", "litre", "kilobytes", "kilobyte", "megabytes", "megabyte", "gigabytes", "gigabyte", "terabytes", "terabyte", "hertz", "hertz", "milliseconds", "millisecond", "degrees Celsius", "degree Celsius", "degrees Fahrenheit", "degree Fahrenheit", "watts", "watt", "kilowatts", "kilowatt", "volts", "volt", "decibels", "decibel", "pixels", "pixel", "kilocalories", "kilocalorie", "minutes", "minute", "seconds", "second", "hours", "hour", "degrees", "degree", "square metres", "square metre", "cubic metres", "cubic metre", "square kilometres", "square kilometre", "cubic kilometres", "cubic kilometre", "square centimetres", "square centimetre", "cubic centimetres", "cubic centimetre", "square feet", "square foot", "kilobits per second", "kilobit per second", "megabits per second", "megabit per second", "gigabits per second", "gigabit per second", "kilowatt hours", "kilowatt hour", "frames per second", "frame per second", "milliamp hours", "milliamp hour", "kilometres per hour", "kilometre per hour", "miles per hour", "mile per hour"};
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
            case "\u20A9":
                one = "won";
                many = "won";
                sub1 = "";
                subn = "";
                break;
            case "\u20B9":
                one = "rupee";
                many = "rupees";
                sub1 = "paisa";
                subn = "paise";
                break;
            case "\u20BA":
                one = "lira";
                many = "lira";
                sub1 = "";
                subn = "";
                break;
            case "\u20AA":
                one = "shekel";
                many = "shekels";
                sub1 = "";
                subn = "";
                break;
            case "\u20BD":
                one = "ruble";
                many = "rubles";
                sub1 = "";
                subn = "";
                break;
            case "\u20BF":
                one = "bitcoin";
                many = "bitcoins";
                sub1 = "";
                subn = "";
                break;
            case "\uFDFC":
                one = "rial";
                many = "rials";
                sub1 = "";
                subn = "";
                break;
            case "\u00A2":
                one = "cent";
                many = "cents";
                sub1 = "";
                subn = "";
                break;
            default:
                one = "yen";
                many = "yen";
                sub1 = "";
                subn = "";
                break;
        }
        // An amount is never deleted or scaled: £0.00 is zero pounds, ¥0.50 is zero point five yen (the yen
        // has no minor unit), and a comma before exactly two final digits (2,50 €) is a decimal comma, not thousands
        whole = whole == null ? "" : whole;
        if (frac == null && MONEY_DECIMAL_COMMA.matcher(whole).matches()) {
            int comma = whole.indexOf(',');
            frac = whole.substring(comma + 1);
            whole = whole.substring(0, comma);
        }
        whole = whole.replace(",", "");
        long w = whole.isEmpty() ? 0 : Long.parseLong(whole);
        if (frac != null && RegexCache.of("0+$").matcher(frac).replaceAll("").length() > 2) {
            return w + "." + frac + " " + many;             // A rate ($1.2345): every digit counts
        }
        int f = frac != null && !frac.isEmpty() ? Integer.parseInt((frac + "00").substring(0, 2)) : 0;
        if (sub1.isEmpty()) {
            String num = String.valueOf(w);
            if (frac != null && !frac.isEmpty() && Long.parseLong(frac) != 0) {
                String digits = RegexCache.of("0+$").matcher(frac).replaceAll("");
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
    private static final Pattern MONEY_BEFORE = p("([$\u00A3\u20AC\u00A5\u20A9\u20B9\u20BA\u20AA\u20BD\u20BF\uFDFC])\\s?(\\d[\\d,]*)(?:\\.(\\d+))?\\b");
    private static final Pattern MONEY_AFTER = p("\\b(\\d[\\d,]*)(?:\\.(\\d{1,2}))?\\s?([\u20AC$\u00A3\u00A5\u20A9\u20B9\u20BA\u20AA\u20BD\u20BF\uFDFC\u00A2])(?!\\s?\\d)");
    private static final Pattern MONEY_DECIMAL_COMMA = p("\\d{1,3},\\d{2}");
    private static final Pattern ISO_DATE = p("(?<![\\w\\p{No}/-])(\\d{4})([-/])(\\d{1,2})\\2(\\d{1,2})(?![\\w\\p{No}/]|-\\d)");
    private static final Pattern SLASH_DATE = p("\\b(\\d{1,2})[/.](\\d{1,2})[/.](\\d{4}|\\d{2})\\b");
    private static final Pattern DECADE = p("\\b(1[1-9]\\d0|20[0-9]0)s\\b");
    private static final Pattern SHORT_DECADE = p("(?:'|\\b)([2-9]0)s\\b");
    private static final Pattern YEAR_AFTER = pi("\\b(in|since|by|until|till|from|to|of|year|before|after|around|circa|during|early|late|mid|born|class|copyright|summer|winter|spring|autumn|fall)\\s+(1[1-9]\\d\\d|20[1-9]\\d)\\b(?!\\s*(?:%|percent|[a-z]))");
    private static final Pattern ERA = p("\\b(1[1-9]\\d\\d|20\\d\\d)\\s*(BC|BCE|AD|CE)\\b");
    private static final Pattern ROMAN_COUNTED = p("\\b(" + COUNTED + ")\\s+([IVXLC]{1,6})\\b");
    private static final Pattern ROMAN_REGNAL = p("\\b(" + REGNAL + ")\\s+([IVXLC]{1,6})\\b");
    private static final Pattern PERCENT = p("(\\d)\\s?%");
    /** 1.12.20, also right after a letter (v1.12.20 is a version, not 1.12 point 2 0). */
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
        URL = pi("(?:(?:https?|ftp|file)://|www\\.)[^\\s<>\\\"]+[^\\s<>\\\".,;:!?)]");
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
        UNIT = pi("\\b(\\d[\\d,]*|\\d[\\d,]*\\s(?:thousand|million|billion|trillion)|a half|quarters?|thirds?)\\s?(km/h|\u00B0[CF]|kbps|mbps|gbps|kcal|mins|secs|mph|lbs|ghz|mhz|khz|mah|kwh|fps|min|sec|hrs|km\u00B2|km\u00B3|cm\u00B2|cm\u00B3|ft\u00B2|km|kg|mg|cm|mm|mi|ft|lb|oz|ml|kb|mb|gb|tb|hz|ms|kw|db|px|hr|m\u00B2|m\u00B3|g|l|w|v|\u00B0|\u00BA)(?![\\w\\p{No}/])");
    }

    // Ordinals (1st, 22nd, 103rd), clock times (bilingual voices), short weekday and month names in dates,
    // and a year after a month
    private static final Pattern ORDINAL_NUM = p("(?<![\\d,.])\\b(\\d{1,3}(?:,\\d{3})+|\\d{1,15})(st|nd|rd|th|ST|ND|RD|TH)\\b");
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
    private static final Pattern YEAR_AFTER_MONTH = p("\\b(January|February|March|April|May|June|July|August|September|October|November|December)(\\s+(?:\\d{1,2}(?:st|nd|rd|th)?|[a-z]+(?:-[a-z]+)?(?:st|nd|rd|th)),?|,)?\\s+(1[1-9]\\d\\d|20\\d\\d)\\b(?![\\d:.,]\\d)");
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

    private static final Pattern M_PHONE = p("(?<![\\w\\p{No}.+/-])(?:\\+?1[-. ]?)?(?:\\(\\d{3}\\)[-. ]?\\d{3}[-. ]|\\d{3}([-. ])\\d{3}\\1)\\d{4}(?:-\\d{1,4})?(?![\\w\\p{No}/-]|\\.\\d)");
    private static final Pattern M_LONG_PHONE = p("(?<![\\w\\p{No}.+])\\+\\d(?:[ -]?\\d){7,14}(?![\\w\\p{No}-])");
    private static final Pattern M_SSN = p("(?<![\\w\\p{No}.+/-])\\d{3}-\\d{2}-\\d{4}(?![\\w\\p{No}/-])");
    private static final Pattern M_STREET = p("\\b(\\d+[A-Za-z]?\\s+(?:[NSEW]\\.?\\s+)?(?:[A-Z][\\w\\p{No}']*\\s+|\\d+(?:st|nd|rd|th)\\s+){1,3})(St|Ave|Blvd|Rd|Dr|Ln|Hwy|Pkwy|Ct|Pl|Sq|Expy)\\b(\\.?)(?=[\\s,;.!?)]|$)");
    private static final Pattern M_COMPASS = p("\\b([NSEW])\\.?(?=\\s)");
    private static final Pattern M_STREET_END = p("\\s*(?:$|[A-Z])");
    private static final Pattern M_ZIP = p("(,\\s*[A-Z]{2}\\s+)(\\d{5})(?:-(\\d{4}))?\\b");
    private static final Pattern M_YEARS = p("\\b(1[1-9]\\d\\d|20\\d\\d)\\s?[-\u2013]\\s?(1[1-9]\\d\\d|20\\d\\d|\\d\\d)\\b(?![-\u2013/.:]?\\d|\\s?=)");
    private static final Pattern M_DECADES = p("(\\d{2}s)\\s?[-\u2013]\\s?(?=(?:\\d\\d)?\\d0s\\b)");
    private static final Pattern M_SIGNS = p("([$\u00A3\u20AC\u00A5\u20A9\u20B9\u20BA\u20AA\u20BD\u20BF\uFDFC]\\s?\\d[\\d,.]*[kKmMbB]?)\\s?[-\u2013]\\s?(?=[$\u00A3\u20AC\u00A5\u20A9\u20B9\u20BA\u20AA\u20BD\u20BF\uFDFC]\\s?\\d)");
    private static final Pattern M_SIGN_RANGE = p("([$\u00A3\u20AC\u00A5\u20A9\u20B9\u20BA\u20AA\u20BD\u20BF\uFDFC])\\s?(\\d[\\d,.]*)\\s?[-\u2013]\\s?(\\d[\\d,.]*\\d|\\d)(?![\\w\\p{No}-])");
    private static final Pattern M_CLOCKS = p("(\\d\\s?[AaPp]\\.?[Mm]\\b\\.?|:\\d\\d)\\s?[-\u2013]\\s?(?=\\d{1,2}(?::\\d\\d|\\s?[AaPp]\\.?[Mm]\\b))");
    private static final Pattern M_EN_DASH = p("(\\d%?)\\s?\u2013\\s?(?=\\d)");
    private static final Pattern M_SPAN = pi("(?<![\\w\\p{No}.,:/+=\u2013-])(\\d{1,2}(?:\\.\\d+)?|\\d{3}(?=-\\d+(?:%|\\s?(?:mm|cm|km|kg|mg|g|ml|ms|hz|px|w|v)\\b)))-(\\d{1,3}(?:\\.\\d+)?)(?=%|\\s+[A-Za-z]|\\s?(?:km/h|kbps|mbps|gbps|kcal|mins|secs|mph|lbs|ghz|mhz|khz|mah|kwh|fps|min|sec|hrs|km\u00B2|km\u00B3|cm\u00B2|cm\u00B3|ft\u00B2|km|kg|mg|cm|mm|mi|ft|lb|oz|ml|kb|mb|gb|tb|hz|ms|\u00B0c|\u00B0f|kw|db|px|hr|m\u00B2|m\u00B3|g|l|w|v|\u00B0|\u00BA)(?![\\w\\p{No}]))(?!\\s?[-=/+])");
    private static final Pattern M_PAGES = p("\\b([Pp]ages?|pp\\.|[Cc]hapters?|[Vv]erses?|[Ll]ines?|[Ii]tems?|[Rr]ows?|[Ss]teps?|[Ss]ections?|[Aa]ges?|[Aa]ged)(\\s+)(\\d{1,4})-(\\d{1,4})(?![\\w\\p{No}-])");
    private static final Pattern M_VULGAR = p("(\\d)?\\s?([\u00BD\u2153\u2154\u00BC\u00BE\u215B\u215C\u215D\u215E])");
    private static final Pattern M_FRACTION = p("(?<![\\d/.,-])(?<![Pp]age )(?<![Ss]tep )(?<![Pp]art )(?<![Ss]lide )(?<![Ll]evel )(\\d{1,3}[ -])?(\\d)/([2348])(?![\\d/]|[.,-]\\d)(?:th|rd)?\\b");
    private static final Pattern M_TIMES = p("(?<=\\d)\\s*[\u00D7x]\\s*(?=\\d[\\d.,]*\\s*=)|(?<=\\d)\\s+\u00D7\\s+(?=\\d)");
    private static final Pattern M_HEX = p("\\b0x");
    private static final Pattern M_BY = p("(?<=\\d)\\s?[\u00D7x]\\s?(?=\\d)");
    private static final Pattern M_DIVIDED = p("(?<=\\d)\\s*\u00F7\\s*(?=\\d)");
    private static final Pattern M_PLUS = p("(?<=\\d)\\s*\\+\\s*(?=\\d)|(?<=\\b[a-z])\\s+\\+\\s*(?=\\d)");
    private static final Pattern M_MINUS = p("(?<=\\d)\\s*[-\u2212]\\s*(?=\\d[\\d.,]*\\s*=)|(?<=\\d)\\s+[-\u2212]\\s+(?=\\d)|(?<=\\d)\u2212(?=\\d)");
    private static final Pattern M_EQUALS = p("(?<=\\d)\\s*=\\s*(?=[-\u2212]?\\d)|(?<=\\b[a-z])\\s*=\\s*(?=[a-z]?\\b)(?=[\\w\\p{No}])|(?<=\\d)\\s+=\\s+(?=[a-z]\\b)");
    private static final Pattern M_POINT = p("(?<![\\w\\p{No}.\\\\/$\u00A3\u20AC\u00A5\u20A9\u20B9\u20BA\u20AA\u20BD\u20BF\uFDFC])\\.(\\d+)\\b(?!\\.\\d)");
    private static final Pattern M_HEIGHT = p("\\b(\\d)['\u2032]\\s?(\\d{1,2})(?:\\\"|\u2033|'')");
    private static final Pattern A_BIG = p("(?:\\b(US|CA|C|AU|A|NZ|HK)\\s?(?=\\$))?([$\u00A3\u20AC\u00A5\u20A9\u20B9\u20BA\u20AA\u20BD\u20BF\uFDFC])\\s?(\\d[\\d,]*(?:\\.\\d+)?)\\s?(thousand|million|billion|trillion|bn|mn|tn|[kKmMbBT])\\b(?!\\.[\\w\\p{No}])");
    private static final Pattern A_AFTER = p("\\b(\\d[\\d,]*(?:\\.\\d+)?)\\s?(million|billion|trillion|bn|[kKM])\\s?([$\u00A3\u20AC\u00A5\u20A9\u20B9\u20BA\u20AA\u20BD\u20BF\uFDFC])");
    private static final Pattern A_COUNTRY = p("\\b(US|CA|C|AU|A|NZ|HK)\\$\\s?(\\d[\\d,]*)(?:\\.(\\d+))?\\b");
    private static final Pattern A_NO_ZERO = p("([$\u00A3\u20AC\u00A5\u20A9\u20B9\u20BA\u20AA\u20BD\u20BF\uFDFC])\\.(\\d+)\\b");
    private static final Pattern A_COUNT = p("\\b(\\d[\\d,]*(?:\\.\\d+)?)([KMB])(?=\\+?\\s+[a-z]+s\\b)");
    private static final Pattern TLD_ADDRESS = p("(?<![\\w\\p{No}@./\\\\-])(?:[A-Za-z0-9-]+\\.)+(?:com|org|net|edu|gov|io|co|uk|info|tv|app|dev|ai|eu|biz|lb|fr|de|es|ca|au|nz|ie|sa|ae|eg)(?:/[^\\s<>\\\"]*[^\\s<>\\\".,;:!?)]|/)?(?![\\w\\p{No}-]|\\.[\\w\\p{No}])");
    private static final Pattern PER = p("\\b(dollars?|pounds?|euros?|cents?|pence|yen|won|rupees?|lira)\\s?(?:/|\\bslash\\b)\\s?(person|month|night|year|week|hour|user|day|min|mo|yr|wk|hr|d|h)\\b");
    private static final Pattern DASH_DATE = p("(?<![\\w\\p{No}-])(\\d{1,2})-(\\d{1,2})-(\\d{4})(?![\\w\\p{No}-])");
    private static final Pattern BARE_HOUR = p("(?<![\\d:.,])(\\d{1,2})\\s?([AaPp])(\\.?)[Mm]\\b(\\.?)");
    private static final Pattern BARE_HOUR_END = p("\\s*(?:$|[A-Z\\\"'(])");
    private static final Pattern LOW_MONTH = pi("\\b(jan|feb|apr|jun|jul|aug|sept?|oct|nov|dec)\\.?(?=\\s+\\d)|(?<=\\d )(jan|feb|mar|apr|jun|jul|aug|sept?|oct|nov|dec)\\.?(?=\\s+\\d{4}\\b)");
    private static final Pattern LOW_MONTH_NAME = pi("\\b(January|February|April|June|July|August|September|October|November|December)\\b(?=\\s+\\d)|(?<=\\d)(\\s+)(January|February|March|April|May|June|July|August|September|October|November|December)\\b(?=,?\\s+\\d{4}\\b|\\W*$)");
    private static final Pattern DAY_OF_MONTH = p("\\b(the\\s+)?(?<![\\d:.,/-])(\\d{1,2}|thirty-first|thirtieth|twenty-ninth|twenty-eighth|twenty-seventh|twenty-sixth|twenty-fifth|twenty-fourth|twenty-third|twenty-second|twenty-first|twentieth|nineteenth|eighteenth|seventeenth|sixteenth|fifteenth|fourteenth|thirteenth|twelfth|eleventh|tenth|ninth|eighth|seventh|sixth|fifth|fourth|third|second|first)\\s+(January|February|March|April|May|June|July|August|September|October|November|December)\\b");
    private static final Pattern MONTH_DAY = p("\\b(January|February|March|April|May|June|July|August|September|October|November|December)\\s+(\\d{1,2})\\b(?![:.,/-]?\\d|\\s*(?:%|percent))");
    private static final Pattern YEAR_ALONE = p("(?<=\\()(1[1-9]\\d\\d|20\\d\\d)(?=\\))|(?<=\u00A9 )(1[1-9]\\d\\d|20\\d\\d)\\b");
    private static final Pattern NOT_ONE = p("(?:point(?: \\d)*|and) $");
    private static final Pattern DEGREES_LETTER = p("(?<=\\d) degrees ([CF])\\b");
    private static final Pattern LETTER_A = p("(?<![\\w\\p{No}'])(?<!^)A(?= [B-Z]\\b(?!'))|(?<=\\b[A-Z] )A\\b(?!')|(?<=[a-z\\d] )A(?=\\s*(?:$|[,;:!?)/]|\\.(?![\\w\\p{No}]))|\\s+[a-z\\d])");

    private static Map<String, String> map(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private static final Map<String, String> STREET = map("St", "Street", "Ave", "Avenue", "Blvd", "Boulevard", "Rd", "Road", "Dr", "Drive", "Ln", "Lane", "Hwy", "Highway", "Pkwy", "Parkway", "Ct", "Court", "Pl", "Place", "Sq", "Square", "Expy", "Expressway");
    private static final Map<String, String> SCALE = map("k", "thousand", "m", "million", "mn", "million", "b", "billion", "bn", "billion", "tn", "trillion", "t", "trillion");
    private static final Map<String, String> PER_WORD = map("mo", "month", "month", "month", "yr", "year", "year", "year", "wk", "week", "week", "week", "d", "day", "day", "day", "h", "hour", "hr", "hour", "hour", "hour", "min", "minute", "night", "night", "person", "person", "user", "user");
    private static final Map<String, String> COUNTRY = map("US", "U S", "CA", "Canadian", "C", "Canadian", "AU", "Australian", "A", "Australian", "NZ", "New Zealand", "HK", "Hong Kong");
    private static final Map<String, String> VULGAR = map("\u00BD", "1/2", "\u2153", "1/3", "\u2154", "2/3", "\u00BC", "1/4", "\u00BE", "3/4", "\u215B", "1/8", "\u215C", "3/8", "\u215D", "5/8", "\u215E", "7/8");
    private static final Pattern DIGITS = p("\\d+");

    /** A telephone number: every digit, a short stop between the groups. */
    private static String saidDigits(String text) {
        List<String> groups = new ArrayList<>();
        Matcher m = DIGITS.matcher(text);
        while (m.find()) {
            groups.add(digitWords(m.group()));
        }
        return String.join(", ", groups);
    }

    private static String digitWords(String digits) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < digits.length(); i++) {
            out.add(ONES[Character.digit(digits.charAt(i), 10)]);
        }
        return String.join(" ", out);
    }

    private static String phone(String s) {
        return (s.startsWith("+") ? "plus " : "") + saidDigits(s);
    }

    private static String longPhone(String s) {
        List<String> groups = new ArrayList<>();
        Matcher m = DIGITS.matcher(s);
        while (m.find()) {
            groups.add(m.group());
        }
        if (groups.size() == 1) {                       // +96170123456: threes, the last group two to four
            String g = groups.remove(0);
            for (int i = 0; i < g.length(); i += 3) {
                groups.add(g.substring(i, Math.min(g.length(), i + 3)));
            }
            int n = groups.size();
            if (n > 1 && groups.get(n - 1).length() == 1) {
                String last = groups.remove(n - 1);
                groups.set(n - 2, groups.get(n - 2) + last);
            }
        }
        return "plus " + saidDigits(String.join(" ", groups));
    }

    private static String fractions(String t) {
        t = sub(M_VULGAR, t, m -> (m.group(1) != null ? m.group(1) + " " : Character.isWhitespace(m.group().charAt(0)) ? " " : "")
                + VULGAR.get(m.group(2)));
        return sub(M_FRACTION, t, m -> {
            int n = Integer.parseInt(m.group(2));
            int d = Integer.parseInt(m.group(3));
            if (n >= d || n == 0 || (d != 3 && n % 2 == 0)) {
                return m.group();
            }
            String one = d == 2 ? "half" : d == 3 ? "third" : d == 4 ? "quarter" : "eighth";
            String said = n == 1 ? one : d == 2 ? "halves" : one + "s";
            return m.group(1) != null ? m.group(1).trim() + " and " + (n == 1 ? "a" : ONES[n]) + " " + said : ONES[n] + " " + said;
        });
    }

    /**
     * Fasih 3.1 (en_prep._maths): what was dropped or read in pieces: telephone numbers, ranges, fractions, sums, streets.
     */
    private static String maths(String t) {
        boolean digit = false;
        for (int i = 0; i < t.length() && !digit; i++) {
            char c = t.charAt(i);
            digit = Character.isDigit(c) || c >= '\u00BC' && c <= '\u00BE' || c >= '\u2150' && c <= '\u215E';
        }
        if (!digit) {
            return t;                                       // every rule here needs a digit
        }
        t = sub(M_PHONE, t, m -> phone(m.group()));
        t = sub(M_LONG_PHONE, t, m -> longPhone(m.group()));
        t = sub(M_SSN, t, m -> phone(m.group()));
        final String streets = t;
        t = sub(M_STREET, t, m -> sub(M_COMPASS, m.group(1), c -> c.group(1).equals("N") ? "North" : c.group(1).equals("S") ? "South"
                : c.group(1).equals("E") ? "East" : "West") + STREET.get(m.group(2))
                + (!m.group(3).isEmpty() && M_STREET_END.matcher(streets).region(m.end(), streets.length()).lookingAt() ? "." : ""));
        t = sub(M_ZIP, t, m -> m.group(1) + saidDigits(m.group(2) + " " + (m.group(3) != null ? m.group(3) : "")));
        t = sub(M_YEARS, t, m -> {
            int a = Integer.parseInt(m.group(1));
            int b = Integer.parseInt(m.group(2));
            boolean whole = m.group(2).length() == 4;
            return whole && a <= b || !whole && a % 100 < b && b > 12 ? year(a) + " to " + (whole ? year(b) : words(b)) : m.group();
        });
        t = sub(M_DECADES, t, m -> m.group(1) + " to ");
        t = sub(M_SIGNS, t, m -> m.group(1) + " to ");
        t = sub(M_SIGN_RANGE, t, m -> m.group(2) + " to " + m.group(1) + m.group(3));
        t = sub(M_CLOCKS, t, m -> m.group(1) + " to ");
        t = sub(M_EN_DASH, t, m -> m.group(1) + " to ");
        t = sub(M_SPAN, t, m -> {
            String a = m.group(1);
            String b = m.group(2);
            return a.charAt(0) == '0' && a.indexOf('.') < 0 || Double.parseDouble(a) >= Double.parseDouble(b)
                    || b.equals("800") || b.equals("888") || b.equals("11") && (a.equals("9") || a.equals("7")) ? m.group() : a + " to " + b;
        });
        t = sub(M_PAGES, t, m -> m.group(1) + m.group(2) + m.group(3)
                + (Integer.parseInt(m.group(3)) < Integer.parseInt(m.group(4)) ? " to " : "-") + m.group(4));
        t = fractions(t);
        t = M_TIMES.matcher(t).replaceAll(" times ");
        if (!M_HEX.matcher(t).find()) {
            t = M_BY.matcher(t).replaceAll(" by ");
        }
        t = M_DIVIDED.matcher(t).replaceAll(" divided by ");
        t = M_PLUS.matcher(t).replaceAll(" plus ");
        t = M_MINUS.matcher(t).replaceAll(" minus ");
        t = M_EQUALS.matcher(t).replaceAll(" equals ");
        t = sub(M_POINT, t, m -> "point " + spell(m.group(1)));
        return sub(M_HEIGHT, t, m -> m.group(1) + (m.group(1).equals("1") ? " foot " : " feet ") + m.group(2)
                + (m.group(2).equals("1") ? " inch" : " inches"));
    }

    private static String moneyMany(String sign) {
        String said = money(sign, "2", null);
        return said.substring(said.indexOf(' ') + 1);
    }

    /** Fasih 3.1: $2.5 million is 2.5 million dollars (it was "2 dollars and 50 cents million"); US$5, $20/month. */
    private static String amounts(String t) {
        t = sub(A_BIG, t, m -> {
            String country = m.group(1) != null ? COUNTRY.get(m.group(1)) + " " : "";
            String scale = m.group(4).toLowerCase(Locale.ROOT);
            return m.group(3) + " " + (SCALE.containsKey(scale) ? SCALE.get(scale) : scale) + " " + country + moneyMany(m.group(2));
        });
        t = sub(A_AFTER, t, m -> {
            String scale = SCALE.get(m.group(2).toLowerCase(Locale.ROOT));
            return m.group(1) + " " + (scale != null ? scale : m.group(2)) + " " + moneyMany(m.group(3));
        });
        t = sub(A_COUNTRY, t, m -> RegexCache.of("dollar").matcher(money("$", m.group(2), m.group(3))).replaceFirst(COUNTRY.get(m.group(1)) + " dollar"));
        t = sub(A_NO_ZERO, t, m -> m.group(1) + "0." + m.group(2));
        // 1.5M views, 20K followers (not a 4K screen)
        return sub(A_COUNT, t, m -> (m.group(1).equals("4") || m.group(1).equals("8")) && m.group(2).equals("K") ? m.group()
                : m.group(1) + " " + SCALE.get(m.group(2).toLowerCase(Locale.ROOT)));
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
        // The dot of AM. / p.m. that ends the sentence stays a full stop, or the sentence ran into the next
        String end = ap != null && m.group().endsWith(".")
                && SENTENCE_START.matcher(text).region(m.end(), text.length()).lookingAt() ? "." : "";
        return said + (ap != null ? " " + ap.toUpperCase(Locale.ROOT) + " M" : "") + end;
    }

    private static String capital(String s) {
        return s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1).toLowerCase(Locale.ROOT);
    }

    private static String date(int d, int mo, String y, boolean dayFirst) {
        if (!(1 <= mo && mo <= 12 && 1 <= d && d <= 31)) {
            return null;
        }
        long yy = Long.parseLong(y);
        if (d > AddonNumbers.daysInMonth(mo, yy < 100 ? yy + 2000 : yy)) {
            return null;            // 31/02 and 29/02/2025 are not dates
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
            t = sub(TLD_ADDRESS, t, m -> sayAddress(m.group()));       // An address without www: its dot was not said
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
            t = amounts(maths(t));
            for (int i = 0; i < ABBR.length; i++) {
                t = ABBR_PATTERNS[i].matcher(t).replaceAll(Matcher.quoteReplacement(ABBR[i][1]));
            }
            t = sub(MONEY_BEFORE, t, m -> money(m.group(1), m.group(2), m.group(3)));
            t = sub(MONEY_AFTER, t, m -> money(m.group(3), m.group(1), m.group(2)));
            t = sub(PER, t, m -> m.group(1) + " per " + PER_WORD.get(m.group(2)));
            t = sub(ISO_DATE, t, m -> {
                String d = date(Integer.parseInt(m.group(4)), Integer.parseInt(m.group(3)), m.group(1), dayFirst);
                return d != null ? d : m.group();
            });
            final Repl slash = m -> {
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
            };
            t = sub(DASH_DATE, sub(SLASH_DATE, t, slash), slash);
            t = sub(ORDINAL_NUM, t, m -> {
                long n = Long.parseLong(m.group(1).replace(",", ""));
                String suf = m.group(2).toLowerCase(Locale.ROOT);
                long r100 = n % 100;
                long r10 = n % 10;
                String want = 10 <= r100 && r100 <= 20 ? "th" : r10 == 1 ? "st" : r10 == 2 ? "nd" : r10 == 3 ? "rd" : "th";
                return suf.equals(want) ? ordinal(n) : m.group();
            });
            if (clockTimes) {
                final String clockText = t;
                t = sub(CLOCK, t, mm -> clock(mm, clockText));
            }
            final String hours = t;
            t = sub(BARE_HOUR, t, m -> words(Integer.parseInt(m.group(1))) + " " + m.group(2).toUpperCase(Locale.ROOT) + " M"
                    + (!m.group(4).isEmpty() && (m.group(3).isEmpty()
                    || BARE_HOUR_END.matcher(hours).region(m.end(), hours.length()).lookingAt()) ? "." : ""));      // 5pm, 9 a.m.
            t = sub(MON_BEFORE_NUM, t, m -> MONTH_FULL.get(m.group(1)));
            t = sub(LOW_MONTH, t, m -> MONTH_FULL.get(capital(m.group().replace(".", ""))));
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
            // The day of a month is an ordinal (July 4: July fourth; 4 July: the fourth of July)
            t = sub(LOW_MONTH_NAME, t, m -> m.group(1) != null ? capital(m.group(1)) : m.group(2) + capital(m.group(3)));
            t = sub(DAY_OF_MONTH, t, m -> {
                boolean digits = Character.isDigit(m.group(2).charAt(0));
                int d = digits ? Integer.parseInt(m.group(2)) : 1;
                return d < 1 || d > 31 ? m.group() : (m.group(1) != null ? m.group(1) : "the ")
                        + (digits ? ordinal(d) : m.group(2)) + " of " + m.group(3);
            });
            t = sub(MONTH_DAY, t, m -> {
                int d = Integer.parseInt(m.group(2));
                return d < 1 || d > 31 ? m.group() : m.group(1) + " " + ordinal(d);
            });
            t = sub(YEAR_AFTER_MONTH, t, m -> m.group(1) + (m.group(2) != null ? m.group(2) : "") + " "
                    + year(Long.parseLong(m.group(3))));
            t = sub(DECADE, t, m -> decade(Long.parseLong(m.group(1))));
            t = sub(SHORT_DECADE, t, m -> decade(Long.parseLong(m.group(1))));
            t = sub(YEAR_AFTER, t, m -> m.group(1) + " " + year(Long.parseLong(m.group(2))));
            t = sub(YEAR_ALONE, t, m -> year(Long.parseLong(m.group())));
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
            final String unitText = t;
            t = sub(UNIT, t, m -> {
                String n = m.group(1);
                String u = UNITS.get(m.group(2).toLowerCase(Locale.ROOT));
                if (m.group(2).equals("W") && unitText.startsWith(" X Y Z", m.end())) {
                    return m.group();                   // the letters of a dial pad's 9
                }
                if (m.group(2).equals("G") && n.length() == 1 && "23456".contains(n)) {
                    return n + " G";                    // 4G, 5G: the network, not grams
                }
                if (u == null || m.group(2).equals("G")) {
                    return m.group();
                }
                if (n.replace(",", "").equals("1") && !NOT_ONE.matcher(unitText.substring(0, m.start())).find()) {
                    String one = UNITS_ONE.get(u);
                    u = one != null ? one : u;
                }
                return n + " " + u;
            });
            t = sub(DEGREES_LETTER, t, m -> " degrees " + (m.group(1).equals("C") ? "Celsius" : "Fahrenheit"));
            t = AMP.matcher(t).replaceAll(" and ");
            t = AT.matcher(t).replaceAll("at ");
            t = HASH.matcher(t).replaceAll("hashtag ");
            if (homographs) {
                // A letter A is not the article: N V D A, vitamin A ("ay" is its name in the American dictionary)
                t = LETTER_A.matcher(t).replaceAll("ay");
                t = Homographs.disambiguate(t, false);
            } else {
                t = Homographs.disambiguate(t, true);
            }
            t = SNAKE.matcher(t).replaceAll(" ");
            t = sub(CAMEL, t, m -> m.group(1).length() > 2 ? m.group(1) + CAP.matcher(m.group(2)).replaceAll(" $1") : m.group());
            return t;
        } catch (RuntimeException | StackOverflowError e) {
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
        return bilingualBreaks(spellVowelless(numbers(prepare(text, true, false, true))), 11);
    }

    private static final Pattern LONE_AM_PM = p("(?<![\\w'.])([AP])M(?![\\w'])");
    private static final Pattern NAMED_A = p("(?<![\\w'])(?:A|ay)(?= (?:[A-Z]|zero|one|two|three|four|five|six|seven|eight|nine|ten)\\b)"
            + "|(?<=\\b[A-Z] )A(?![\\w'])|(?<![\\w'])a(?= dot )");

    /** The driver's _en_tiny: English inside a sentence of an Arabic Tiny Voca voice, all in words. */
    static String enTiny(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String t = spellVowelless(numbers(prepare(text, true, false, true)));
        t = LONE_AM_PM.matcher(t).replaceAll("$1 M");
        return NAMED_A.matcher(t).replaceAll("eh");        // the letter's name, not the article
    }

    /** The driver's _en_numbers: whatever is still written in digits. */
    private static String numbers(String t) {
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
        } catch (RuntimeException e) {
            android.util.Log.w("Fasih.EnPrep", "A rule of numbers failed", e);
        }
        return t;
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
            TARGETS.addAll(set("read live close use excuse abuse house lead wind content winds tear tears wound bass polish desert"));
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

        private static String decide(String word, String low, int i, List<String> words, boolean capMid) {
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
                    if (low.equals("lives") || p1 == null && n1 == null) {
                        return null;                    // the plural noun; a Live badge or button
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
                    if (capMid || Character.isUpperCase(word.charAt(0)) && p1 == null && n1 == null || in(n1, "language", "people", "government", "president", "city", "border", "history", "food", "culture",
                            "translation", "version", "zloty")) {
                        return "polishcountry";
                    }
                    if (in(p1, VERBY) || in(p1, SUBJ) || in(p1, DET) || in(p1, "nail", "shoe", "furniture")) {
                        return "polishverb";
                    }
                    return null;
                case "content":
                    if (in(p1, "is", "are", "was", "were", "be", "been", "am", "i'm", "you're", "he's", "she's", "very", "quite", "perfectly", "not",
                            "seemed", "seems", "feel", "felt", "feels") && (n1 == null || in(n1, "with", "to", "and", "just", "in"))
                            || in(n1, "with", "to") && !in(p1, DET) && p1 != null && !nounish && !in(p1, "page", "of", "add", "access")) {
                        return "contentadj";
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
            } catch (Throwable t) {
                android.util.Log.w("Fasih.EnPrep", "The English table was not loaded", t);
            }
            keys = loaded;
            return loaded;
        }

        // the model (Fasih 3.1): for the words of en_homograph_model.tsv, learnt from example sentences

        private static final Pattern SEQ = p("[A-Za-z]+(?:'[A-Za-z]+)?|\\d+|[.!?;:,()\\[\\]\"]");
        private static final Map<String, String> CLASS = new HashMap<>();
        private static final String[] ENDINGS = {"ing", "ed", "ly", "tion", "ment", "ness", "ity", "ous", "ful", "ive", "al", "ic", "able", "er", "est", "'s"};
        /** Fewer words and marks than this: a menu, a button, a heading; the model learnt from whole sentences. */
        private static final int SENTENCE = 6;
        /** Few examples of the rarer reading: the rules do as well or better. */
        private static final Set<String> RULES_FIRST = set("polish content wind winds wound excuse");

        static {
            String[][] kinds = {{"D", "the a an this that these those my your his her its our their no every each some any another which whose what either neither"},
                    {"P", "of in on for with by from at about into onto over under through without within between against during after before upon via per among across as"},
                    {"M", "will would can could should must may might shall cannot can't won't wouldn't couldn't shouldn't mustn't"},
                    {"O", "do does did don't doesn't didn't not never please let's"}, {"T", "to"}, {"S", "i you we they"}, {"H", "he she it who"},
                    {"B", "is are was were be been being am isn't aren't wasn't weren't"}, {"V", "have has had having"}, {"C", "and or but nor"},
                    {"Q", "many few several all both two three four five six seven eight nine ten most more other"}, {"U", "them me us him"},
                    {"A", "also often always usually then still now only just really"}};
            for (String[] k : kinds) {
                for (String w : k[1].split(" ")) {
                    CLASS.put(w, k[0]);
                }
            }
        }

        private static String kind(String w) {
            if (w == null) {
                return "#";
            }
            if (w.length() == 1 && BOUNDARY.contains(w)) {
                return ".";
            }
            String c = CLASS.get(w);
            if (c != null) {
                return c;
            }
            if (Character.isDigit(w.charAt(0))) {
                return "9";
            }
            for (String e : ENDINGS) {
                if (w.endsWith(e) && w.length() > e.length() + 1) {
                    return "-" + e;
                }
            }
            return w.endsWith("s") && !w.endsWith("ss") ? "-s" : "w";
        }

        private static final class Model {
            /** word: the key for a negative score, the key for a positive one, "1" when the shared weights count. */
            final Map<String, String[]> words = new HashMap<>();
            final Map<String, Double> weights = new HashMap<>();
        }

        private static volatile Model model;

        private static Model model() {
            Model m = model;
            if (m != null) {
                return m;
            }
            m = new Model();
            try {
                android.content.res.AssetManager am = AddonText.assetsOrNull();
                if (am != null) {
                    try (InputStream in = am.open("english/en_homograph_model.tsv");
                         BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = r.readLine()) != null) {
                            String[] c = line.split("\t", -1);
                            if (c[0].equals("W")) {
                                m.words.put(c[1], new String[]{c[2], c[3], c[4]});
                            } else if (c[0].equals("F")) {
                                m.weights.put(c[1], Double.valueOf(c[2]));
                            }
                        }
                    }
                }
            } catch (Throwable t) {
                m = new Model();
            }
            model = m;
            return m;
        }

        private static String at(List<String> seq, int i, int from, int to) {
            return i >= from && i < to && i >= 0 && i < seq.size() ? seq.get(i) : null;
        }

        /** The key to write for word {@code n} of {@code low} (the word itself: the lexicon's own reading). */
        private static String modelKey(Model m, List<String> low, int n, String word) {
            String[] w = m.words.get(low.get(n));
            String p1 = at(low, n - 1, 0, n);
            String p2 = at(low, n - 2, 0, n);
            String n1 = at(low, n + 1, n, low.size());
            String n2 = at(low, n + 2, n, low.size());
            String a = kind(p1);
            String b = kind(p2);
            String c = kind(n1);
            String d = kind(n2);
            String[] f = {"", "p1=" + none(p1), "p2=" + none(p2), "n1=" + none(n1), "n2=" + none(n2), "c1" + a, "c2" + b, "d1" + c, "d2" + d, "c" + b + a,
                    "d" + c + d, "x" + a + c, "y" + b + a + c, "c3" + kind(at(low, n - 3, 0, n)),
                    Character.isUpperCase(word.charAt(0)) ? a.equals("#") || a.equals(".") ? "Cap" : "CAP" : null,
                    word.equals(word.toUpperCase(Locale.ROOT)) ? "UP" : null};
            double s = 0;
            for (String x : f) {
                if (x != null) {
                    Double own = m.weights.get(low.get(n) + "|" + x);
                    Double shared = w[2].equals("1") ? m.weights.get("|" + x) : null;
                    s += own != null ? own : 0;
                    s += shared != null ? shared : 0;
                }
            }
            return s > 0 ? w[1] : w[0];
        }

        private static String none(String s) {
            return s == null ? "None" : s;
        }

        /** Readings that one neighbour settles, whatever the model says; the key, the word itself, or null. */
        private static String sure(String low, String p2, String p1, String n1) {
            switch (low) {
                case "read":
                    if (in(p1, VERBY)) {
                        return "readpresent";
                    }
                    if (in(p1, "have", "has", "had", "having", "'ve", "was", "were", "been", "being", "be", "he", "she")
                            || p1 != null && (p1.endsWith("'ve") || p1.endsWith("'s"))
                            || in(p1, "already", "just", "never", "ever", "recently", "once", "also", "you", "i", "we", "they", "not")
                            && in(p2, "have", "has", "had", "haven't", "hasn't", "hadn't")) {
                        return "readpast";
                    }
                    return null;
                case "live":
                    return in(p1, SUBJ) || in(p1, "who", "people", "to") || in(p1, MODAL) || in(p1, DO) ? "liveverb" : null;
                case "close":
                    if (in(n1, "button", "window", "tab", "dialog", "menu", "app", "all", "the")) {
                        return "closeverb";
                    }
                    return "to".equals(n1) && !in(p1, VERBY) ? low : null;
                case "tear":
                    return in(n1, "gas", "drop", "drops", "duct", "ducts") || in(p2, "shed", "shedding", "wiped", "wipe", "single", "cry") ? "tearalt" : null;
                case "upset":
                    return in(p1, PERF) || in(p1, "very", "so", "really", "too", "get", "gets", "got", "getting", "feel", "feels", "felt", "deeply",
                            "quite", "visibly", "extremely") || p1 != null && p1.endsWith("'m") ? low : null;
                case "bow":
                    return "a".equals(p1) && in(p2, "take", "takes", "took", "taking", "taken") && keys().contains("bowribbon") ? low : null;
                default:
                    return null;
            }
        }

        private static final Pattern TOK = p("[A-Za-z]+(?:'[A-Za-z]+)?|\\s+|[^\\sA-Za-z]");
        private static final String BOUNDARY = ".!?;:,()[]\"";

        /** The verb, for the voices that read a spelling and no key of the American dictionary. */
        private static final Map<String, String> BRITISH = new HashMap<>();
        private static final Pattern RECORD = p("(?i)\\brecords?\\b");
        /** What follows "Record" on a button. */
        private static final Set<String> RECORDED = set("voice video audio sound screen message call calls note memo voicemail clip new again now your my it this in on with and");

        static {
            BRITISH.put("recordverb", "recored");
            BRITISH.put("recordsverb", "recoreds");
        }

        /** "Record", "Record voice message": what a button does, not a thing that was recorded. */
        private static boolean isRecordButton(String word, String low, String before, String after) {
            return low.equals("record") && before == null
                    && (after == null ? Character.isUpperCase(word.charAt(0)) : in(after, RECORDED) || in(after, OBJ));
        }

        /** {@code british}: only "record", written as the verb sounds; otherwise the keys of the American dictionary. */
        static String disambiguate(String text, boolean british) {
            if (british && !RECORD.matcher(text).find()) {
                return text;
            }
            Model model = model();
            List<String> toks = new ArrayList<>();
            List<Integer> offsets = new ArrayList<>();
            Matcher m = TOK.matcher(text);
            boolean any = false;
            while (m.find()) {
                String t = m.group();
                toks.add(t);
                offsets.add(m.start());
                if (!any && Character.isLetter(t.charAt(0))) {
                    String low = t.toLowerCase(Locale.ROOT);
                    any = TARGETS.contains(low) || model.words.containsKey(low);
                }
            }
            if (!any) {
                return text;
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
            List<String> seq = new ArrayList<>();
            Map<Integer, Integer> at = new HashMap<>();
            m = SEQ.matcher(text);
            while (m.find()) {
                at.put(m.start(), seq.size());
                seq.add(m.group().toLowerCase(Locale.ROOT));
            }
            List<String> out = new ArrayList<>(toks);
            for (int i = 0; i < words.size(); i++) {
                String w = words.get(i);
                if (w == null || !TARGETS.contains(w) && !model.words.containsKey(w)
                        || british && !w.equals("record") && !w.equals("records")) {
                    continue;
                }
                String t = toks.get(where.get(i));
                boolean sentStart = i == 0 || words.get(i - 1) == null;
                String key = null;
                if (TARGETS.contains(w)) {
                    key = decide(t, w, i, words, Character.isUpperCase(t.charAt(0)) && !sentStart);
                }
                Integer n = at.get(offsets.get(where.get(i)));
                if (n != null && model.words.containsKey(w) && (key == null || !RULES_FIRST.contains(w) && seq.size() >= SENTENCE)) {
                    key = modelKey(model, seq, n, t);
                }
                String sure = sure(w, i > 1 ? words.get(i - 2) : null, i > 0 ? words.get(i - 1) : null,
                        i + 1 < words.size() ? words.get(i + 1) : null);
                key = sure != null ? sure : key;
                if (isRecordButton(t, w, i > 0 ? words.get(i - 1) : null, i + 1 < words.size() ? words.get(i + 1) : null)) {
                    key = "recordverb";
                }
                if (british) {
                    String said = key != null ? BRITISH.get(key) : null;
                    if (said != null) {
                        out.set(where.get(i), said);
                    }
                } else if (key != null && known.contains(key)) {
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
