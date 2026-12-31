package org.pbt.fasih;

import java.util.ArrayList;
import java.util.List;

/**
 * NVDA's own speech dictionaries (default.dic, those of its voices): a line for each entry with the pattern, what is said,
 * whether capitals count (0 or 1) and the kind of the entry, separated by tabs; "#" begins a comment. Every entry becomes
 * one of the user dictionary that matches where NVDA matches: a whole word an ordinary entry, the others a regular
 * expression. The dictionary of Fasih for NVDA (user-dic.json) has the same form as the app's and does not come here.
 */
final class NvdaDictionary {
    private static final int ANYWHERE = 0;
    private static final int REGEX = 1;
    private static final int WORD = 2;
    private static final int PART_OF_WORD = 3;
    private static final int START_OF_WORD = 4;
    private static final int END_OF_WORD = 5;
    private static final int WILDCARDS = 6;

    private static final String IN_WORD = "[\\p{L}\\p{M}\\p{N}_]";

    final List<DictionaryManager.UserEntry> entries = new ArrayList<>();
    /** Entries that the app has no equal for (an expression only Python knows, or one too slow). */
    int left;

    private NvdaDictionary() {
    }

    /** Whether {@code text} is such a dictionary: at least one line has its four parts. */
    static boolean isOne(String text) {
        if (text == null) {
            return false;
        }
        for (String line : lines(text)) {
            if (parts(line) != null) {
                return true;
            }
        }
        return false;
    }

    static NvdaDictionary read(String text) {
        NvdaDictionary out = new NvdaDictionary();
        for (String line : lines(text)) {
            String[] p = parts(line);
            if (p == null) {
                continue;
            }
            DictionaryManager.UserEntry entry = entry(p[0].replace("\\#", "#"), p[1].replace("\\#", "#"),
                    !p[2].trim().equals("0"), p[3].trim().charAt(0) - '0');
            if (entry != null) {
                out.entries.add(entry);
            } else {
                out.left++;
            }
        }
        return out;
    }

    private static String[] lines(String text) {
        return (text.startsWith("\uFEFF") ? text.substring(1) : text).split("\r\n|\n|\r");
    }

    private static String[] parts(String line) {
        if (line.startsWith("#") || line.indexOf('\t') < 0) {
            return null;
        }
        String[] p = line.split("\t", -1);
        return p.length == 4 && !p[0].isEmpty() && p[2].trim().matches("[01]") && p[3].trim().matches("[0-6]") ? p : null;
    }

    private static DictionaryManager.UserEntry entry(String pattern, String said, boolean capitals, int kind) {
        boolean cased = !pattern.equals(pattern.toLowerCase(java.util.Locale.ROOT)) || !pattern.equals(pattern.toUpperCase(java.util.Locale.ROOT));
        if (kind == WORD && (!capitals || !cased) && isPlainWords(pattern) || kind == ANYWHERE && isPlainSign(pattern)) {
            boolean silent = said.trim().isEmpty();
            return new DictionaryManager.UserEntry(pattern, said, false, silent);
        }
        String regex;
        String result = said.replace("\\", "\\\\").replace("$", "\\$");
        switch (kind) {
            case REGEX: {
                List<String> names = new ArrayList<>();
                regex = pattern(pattern, names);
                result = replacement(said, names);
                break;
            }
            case WORD:
                regex = edge(pattern, true) + literal(pattern) + edge(pattern, false);
                break;
            case PART_OF_WORD:
                regex = "(?<=" + IN_WORD + ")" + literal(pattern) + "|" + literal(pattern) + "(?=" + IN_WORD + ")";
                break;
            case START_OF_WORD:
                regex = edge(pattern, true) + literal(pattern) + "(?=" + IN_WORD + ")";
                break;
            case END_OF_WORD:
                regex = "(?<=" + IN_WORD + ")" + literal(pattern) + edge(pattern, false);
                break;
            case WILDCARDS:
                regex = wildcards(pattern);
                break;
            default:
                regex = literal(pattern);
        }
        if (regex == null || result == null) {
            return null;
        }
        if (!capitals && cased) {
            regex = "(?i)" + (kind == PART_OF_WORD ? "(?:" + regex + ")" : regex);
        }
        // the app takes away the spaces at the two ends of an entry
        if (regex.startsWith(" ")) {
            regex = "\\x20" + regex.substring(1);
        }
        if (regex.endsWith(" ")) {
            regex = regex.substring(0, regex.length() - (regex.endsWith("\\ ") ? 2 : 1)) + "\\x20";
        }
        return RegexRuleHelper.check(regex, result) == RegexRuleHelper.OK
                ? new DictionaryManager.UserEntry(regex, result, true) : null;
    }

    /** Words an ordinary entry matches as whole words: Arabic or Latin letters, digits, and single spaces between them. */
    private static boolean isPlainWords(String s) {
        return s.matches("[\u0621-\u063A\u0641-\u064A\u0671A-Za-z0-9_]" + "(?:[\u0621-\u063A\u0641-\u0652\u0670\u0671A-Za-z0-9_]| (?! ))*") && !s.endsWith(" ");
    }

    /** A sign that an ordinary entry matches wherever it stands. */
    private static boolean isPlainSign(String s) {
        if (s.isEmpty() || s.length() == 1 && "/:+.".contains(s)) {
            return false;                                   // the app leaves these alone inside times, numbers and addresses
        }
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            int type = Character.getType(c);
            if (Character.isLetterOrDigit(c) || Character.isWhitespace(c) || c == '_' || type == Character.NON_SPACING_MARK
                    || type == Character.COMBINING_SPACING_MARK || type == Character.CONTROL || type == Character.FORMAT) {
                return false;
            }
            i += Character.charCount(c);
        }
        return true;
    }

    /** \b beside the first or the last character of {@code s}: a change between a word and what is no word. */
    private static String edge(String s, boolean before) {
        int c = before ? s.codePointAt(0) : s.codePointBefore(s.length());
        int type = Character.getType(c);
        boolean word = Character.isLetterOrDigit(c) || c == '_' || type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK;
        return (before ? word ? "(?<!" : "(?<=" : word ? "(?!" : "(?=") + IN_WORD + ")";
    }

    private static String literal(String s) {
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ("\\^$.|?*+()[]{}#&-~".indexOf(c) >= 0) {
                out.append('\\');
            }
            out.append(c);
        }
        return out.toString();
    }

    /** Python's fnmatch: * any text, ? one character, [abc] and [!abc]. */
    private static String wildcards(String s) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '*') {
                while (i + 1 < s.length() && s.charAt(i + 1) == '*') {
                    i++;
                }
                out.append("[\\s\\S]*");
            } else if (c == '?') {
                out.append("[\\s\\S]");
            } else if (c == '[') {
                int from = i + 1 < s.length() && s.charAt(i + 1) == '!' ? i + 2 : i + 1;
                int end = s.indexOf(']', from + 1);
                if (end < 0) {
                    out.append("\\[");
                    continue;
                }
                out.append(from == i + 2 ? "[^" : "[");
                for (int k = from; k < end; k++) {
                    char d = s.charAt(k);
                    if ("\\[]^&~".indexOf(d) >= 0) {
                        out.append('\\');
                    }
                    out.append(d);
                }
                out.append(']');
                i = end;
            } else {
                out.append(literal(String.valueOf(c)));
            }
        }
        return out.toString();
    }

    /** A Python expression as this platform writes it, or null; {@code names} gets the names of its groups, by number. */
    private static String pattern(String s, List<String> names) {
        names.add(null);                                    // group 0
        StringBuilder out = new StringBuilder(s.length() + 16);
        boolean set = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char d = s.charAt(++i);
                out.append(d == 'Z' && !set ? "\\z" : "\\" + d);
                continue;
            }
            if (set) {
                if (c == '[' || c == '&' && s.startsWith("&&", i)) {
                    out.append('\\');
                }
                out.append(c);
                set = c != ']';
                continue;
            }
            if (c == '[') {
                set = true;
                out.append(c);
                if (s.startsWith("^", i + 1)) {
                    out.append('^');
                    i++;
                }
                if (s.startsWith("]", i + 1)) {             // a bracket that comes first is one of the set
                    out.append("\\]");
                    i++;
                }
            } else if (c == '(' && !s.startsWith("(?", i)) {
                names.add(null);
                out.append(c);
            } else if (s.startsWith("(?P<", i)) {
                int end = s.indexOf('>', i);
                if (end < 0) {
                    return null;
                }
                names.add(s.substring(i + 4, end));
                out.append('(');
                i = end;
            } else if (s.startsWith("(?P=", i)) {
                int end = s.indexOf(')', i);
                int number = end < 0 ? -1 : names.indexOf(s.substring(i + 4, end));
                if (number < 1) {
                    return null;
                }
                out.append("(?:\\").append(number).append(')');
                i = end;
            } else if (c == '(' && s.substring(i).matches("(?s)\\(\\?[a-zA-Z]*u[a-zA-Z]*[):-].*")) {
                int end = i + 2;                            // (?u): letters of every script, as here always
                StringBuilder flags = new StringBuilder();
                for (; Character.isLetter(s.charAt(end)); end++) {
                    if (s.charAt(end) != 'u') {
                        flags.append(s.charAt(end));
                    }
                }
                if (s.charAt(end) == ')' && flags.length() == 0) {
                    i = end;
                } else {
                    out.append("(?").append(flags);
                    i = end - 1;
                }
            } else if (c == '{') {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{(\\d*)(,?)(\\d*)\\}").matcher(s).region(i, s.length());
                if (!m.lookingAt() || m.group(1).isEmpty() && m.group(3).isEmpty()) {
                    out.append("\\{");
                } else {
                    out.append('{').append(m.group(1).isEmpty() ? "0" : m.group(1)).append(m.group(2)).append(m.group(3)).append('}');
                    i = m.end() - 1;
                }
            } else if (c == '}') {
                out.append("\\}");
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** What Python puts in place of a match (\1, \g<1>, \g<name>), written with $; null when the app cannot say it. */
    private static String replacement(String s, List<String> names) {
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '$') {
                out.append("\\$");
            } else if (c != '\\') {
                out.append(c);
            } else if (++i >= s.length()) {
                return null;
            } else {
                char d = s.charAt(i);
                int group = -1;
                if (d >= '1' && d <= '9') {
                    if (i + 1 < s.length() && s.charAt(i + 1) >= '0' && s.charAt(i + 1) <= '9') {
                        return null;                        // group 10 and more
                    }
                    group = d - '0';
                } else if (d == 'g' && s.startsWith("<", i + 1) && s.indexOf('>', i) > 0) {
                    int end = s.indexOf('>', i);
                    String name = s.substring(i + 2, end);
                    group = name.matches("\\d") ? name.charAt(0) - '0' : name.isEmpty() ? -1 : names.indexOf(name);
                    if (group < 0 || group > 9) {
                        return null;
                    }
                    i = end;
                } else if (d == 'n' || d == 't' || d == 'r') {
                    out.append(' ');
                    continue;
                } else if (d == '\\') {
                    out.append("\\\\");
                    continue;
                } else {
                    return null;
                }
                if (group >= names.size()) {
                    return null;
                }
                out.append('$').append(group);
            }
        }
        return out.toString();
    }
}
