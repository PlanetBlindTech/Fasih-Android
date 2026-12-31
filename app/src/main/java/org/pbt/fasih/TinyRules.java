package org.pbt.fasih;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * How the text of a language is read, told by the voice's own file: so a language that the app has never heard of needs no new
 * version of it. The rules are lines of text in named sets ("rules" in the file):
 *
 * <pre>
 * &#64;all name      each line a pattern, a tab and what is put in its place, one line after the other over the whole text
 * &#64;loop name     the same again and again until nothing changes
 * &#64;first name    the first line whose pattern is the whole text says what it becomes
 * &#64;map name      each line a text, a tab and what it becomes; an empty one stands for all the others
 * &#64;chars name    the same for each character by itself
 * </pre>
 *
 * In what is put, $1 is a group of the pattern and {name:...} the answer of another set, or of eSpeak NG ({es.bn:...}) or
 * {low:...}, {each.name:...} (for each of the parts between "_"). "text" is the first set, "word" makes a word its sounds, written as eSpeak does ("n_ˈa_m"), and
 * "line", when there is one, has the whole text of sounds before it is cut into words.
 */
final class TinyRules {
    private static final int DEEPEST = 60;
    private static final int LONGEST = 40000;

    private interface Part {
        void add(Matcher m, StringBuilder to, int depth);
    }

    private static final class Rule {
        final Pattern match;
        final List<Part> becomes;

        Rule(Pattern match, List<Part> becomes) {
            this.match = match;
            this.becomes = becomes;
        }
    }

    private static final class RuleSet {
        final char kind;                                    // the first letter of its kind
        final List<Rule> rules = new ArrayList<>();
        final Map<String, String> map = new HashMap<>();

        RuleSet(char kind) {
            this.kind = kind;
        }
    }

    private final Map<String, RuleSet> sets = new HashMap<>();
    private final TinyText.Reader reader;
    private final String marks;
    private final Map<String, String> words = new LinkedHashMap<String, String>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > 2000;
        }
    };

    /** marks: the characters that are marks of the voice, each a sign by itself. */
    TinyRules(String rules, String marks, TinyText.Reader reader) {
        this.reader = reader;
        this.marks = marks;
        RuleSet set = null;
        for (String line : rules.split("\n")) {
            int tab = line.indexOf('\t');
            if (line.startsWith("@") && tab < 0) {
                int space = line.indexOf(' ');
                set = new RuleSet(line.charAt(1));
                sets.put(line.substring(space + 1), set);
            } else if (tab >= 0 && set != null) {
                String key = line.substring(0, tab);
                String value = line.substring(tab + 1);
                if (set.kind == 'm' || set.kind == 'c') {
                    set.map.put(key, value);
                } else {
                    set.rules.add(new Rule(Pattern.compile(key), parts(value)));
                }
            }
        }
    }

    // ---- what is put in the place of a match

    private List<Part> parts(String s) {
        List<Part> out = new ArrayList<>();
        StringBuilder plain = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                plain.append(s.charAt(++i));
            } else if (c == '$' && i + 1 < s.length() && Character.isDigit(s.charAt(i + 1))) {
                literal(plain, out);
                final int group = s.charAt(++i) - '0';
                out.add((m, to, depth) -> {
                    String g = m.group(group);
                    to.append(g == null ? "" : g);
                });
            } else if (c == '{') {
                literal(plain, out);
                int open = 1;
                int end = i + 1;
                for (; end < s.length() && open > 0; end++) {
                    char d = s.charAt(end);
                    if (d == '\\') {
                        end++;
                    } else {
                        open += d == '{' ? 1 : d == '}' ? -1 : 0;
                    }
                }
                int colon = s.indexOf(':', i);
                final String name = s.substring(i + 1, colon);
                final List<Part> inside = parts(s.substring(colon + 1, end - 1));
                out.add((m, to, depth) -> {
                    StringBuilder b = new StringBuilder();
                    for (Part p : inside) {
                        p.add(m, b, depth);
                    }
                    to.append(call(name, b.toString(), depth + 1));
                });
                i = end - 1;
            } else {
                plain.append(c);
            }
        }
        literal(plain, out);
        return out;
    }

    private static void literal(StringBuilder plain, List<Part> out) {
        if (plain.length() > 0) {
            final String text = plain.toString();
            plain.setLength(0);
            out.add((m, to, depth) -> to.append(text));
        }
    }

    // ---- the sets

    boolean has(String name) {
        return sets.containsKey(name);
    }

    String call(String name, String text) {
        return call(name, text, 0);
    }

    private String call(String name, String text, int depth) {
        if (depth > DEEPEST || text.length() > LONGEST) {
            throw new IllegalStateException("the rules do not end: " + name);
        }
        if (name.startsWith("es.")) {
            String said = reader == null || text.trim().isEmpty() ? null : reader.sounds(name.substring(3), text, false);
            return said == null ? "" : said;
        }
        if (name.equals("low")) {
            return text.toLowerCase(java.util.Locale.ROOT);
        }
        if (name.startsWith("each.")) {
            StringBuilder b = new StringBuilder();
            for (String unit : text.split("_")) {
                String said = unit.isEmpty() ? "" : call(name.substring(5), unit, depth + 1);
                if (!said.isEmpty()) {
                    b.append(b.length() == 0 ? "" : "_").append(said);
                }
            }
            return b.toString();
        }
        RuleSet set = sets.get(name);
        if (set == null) {
            throw new IllegalStateException("no rules called " + name);
        }
        switch (set.kind) {
            case 'm':
                String found = set.map.get(text);
                found = found == null ? set.map.get("") : found;
                return found == null ? text : found;
            case 'c':
                StringBuilder b = new StringBuilder(text.length() + 16);
                String other = set.map.get("");
                for (int i = 0; i < text.length(); i++) {
                    String c = set.map.get(String.valueOf(text.charAt(i)));
                    if (c != null || other != null) {
                        b.append(c != null ? c : other);
                    } else {
                        b.append(text.charAt(i));
                    }
                }
                return b.toString();
            case 'f':
                for (Rule r : set.rules) {
                    Matcher m = r.match.matcher(text);
                    if (m.matches()) {
                        return put(r, m, depth);
                    }
                }
                return text;
            case 'l':
                for (int i = 0; i < 200; i++) {
                    String next = over(set, text, depth);
                    if (next.equals(text)) {
                        break;
                    }
                    text = next;
                }
                return text;
            default:
                return over(set, text, depth);
        }
    }

    private static String put(Rule r, Matcher m, int depth) {
        StringBuilder b = new StringBuilder();
        for (Part p : r.becomes) {
            p.add(m, b, depth);
        }
        return b.toString();
    }

    private static String over(RuleSet set, String text, int depth) {
        for (Rule r : set.rules) {
            Matcher m = r.match.matcher(text);
            int at = 0;
            StringBuilder b = null;
            while (m.find()) {
                b = b == null ? new StringBuilder(text.length() + 32) : b;
                b.append(text, at, m.start());
                for (Part p : r.becomes) {
                    p.add(m, b, depth);
                }
                at = m.end();
            }
            if (b != null) {
                text = b.append(text, at, text.length()).toString();
            }
        }
        return text;
    }

    // ---- a text

    /** The words of a text in the voice's sounds, and its marks. */
    List<TinyArabic.Piece> pieces(String given) {
        String text = Normalizer.normalize(given, Normalizer.Form.NFC);
        StringBuilder b = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            int digit = c > 127 && Character.getType(c) == Character.DECIMAL_DIGIT_NUMBER ? Character.digit(c, 10) : -1;
            b.append(digit >= 0 ? (char) ('0' + digit) : space(c) ? ' ' : c);
        }
        text = b.toString();
        if (has("alone")) {
            text = call("alone", text.trim());
        }
        text = call("text", text);
        b.setLength(0);
        int n = text.length();
        for (int i = 0; i < n; ) {
            char c = text.charAt(i);
            int end = i + 1;
            if (marks.indexOf(c) >= 0) {
                b.append(' ').append(c);
            } else if (!space(c)) {
                while (end < n && !space(text.charAt(end)) && marks.indexOf(text.charAt(end)) < 0) {
                    end++;
                }
                b.append(' ').append(word(text.substring(i, end)));
            }
            i = end;
        }
        String line = b.toString();
        if (has("line")) {
            line = call("line", line);
        }
        List<TinyArabic.Piece> out = new ArrayList<>();
        for (String w : line.split(" ")) {
            if (w.length() == 1 && marks.indexOf(w.charAt(0)) >= 0) {
                out.add(new TinyArabic.Piece(w.charAt(0)));
            } else if (!w.isEmpty()) {
                add(w, out);
            }
        }
        return out;
    }

    private static boolean space(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    private String word(String w) {
        String said = words.get(w);
        if (said == null) {
            said = call("word", w);
            words.put(w, said);
        }
        return said;
    }

    /** "ˈa" has the first level, "ˌa" the second, "a^7" the seventh. */
    private static void add(String word, List<TinyArabic.Piece> out) {
        List<String> sounds = new ArrayList<>();
        List<Integer> levels = new ArrayList<>();
        for (String unit : word.split("_")) {
            int level = 0;
            int up = unit.indexOf('^');
            if (up > 0) {
                level = Integer.parseInt(unit.substring(up + 1));
                unit = unit.substring(0, up);
            }
            if (unit.startsWith("ˈ") || unit.startsWith("ˌ")) {
                level = unit.charAt(0) == 'ˈ' ? 1 : 2;
                unit = unit.substring(1);
            }
            if (!unit.isEmpty()) {
                sounds.add(unit);
                levels.add(level);
            }
        }
        if (!sounds.isEmpty()) {
            int[] l = new int[levels.size()];
            for (int i = 0; i < l.length; i++) {
                l[i] = levels.get(i);
            }
            out.add(new TinyArabic.Piece(sounds, l, false));
        }
    }
}
