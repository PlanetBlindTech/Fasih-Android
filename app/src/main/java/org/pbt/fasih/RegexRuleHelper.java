package org.pbt.fasih;

import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Regular-expression entries of the user dictionary: checking a pattern before it is saved,
 * expanding $1 in the correction, and matching with a time limit so a pattern that turns out to
 * be very slow can never stall speech (it is switched off for the rest of the session instead).
 */
final class RegexRuleHelper {
    private static final String TAG = "RegexRuleHelper";

    static final int OK = 0;
    static final int ERR_INVALID = 1;
    static final int ERR_SLOW = 2;
    static final int ERR_GROUP = 3;

    /** Time allowed for all regex entries on one utterance. */
    private static final long MATCH_TIMEOUT_MS = 300;
    /** Time allowed for the trial run before a pattern is saved. */
    private static final long PROBE_TIMEOUT_MS = 300;
    private static final int PROBE_LENGTH = 32;

    /** Patterns that ran out of time; skipped until the app restarts or the pattern is changed. */
    private static final Set<String> SUSPENDED = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private static final Object LOCK = new Object();
    private static ExecutorService executor;

    private RegexRuleHelper() {
    }

    /** One match of a regex entry, with its correction already expanded. */
    static final class RegexMatch {
        final int start;
        final int end;
        final String replacement;

        RegexMatch(int start, int end, String replacement) {
            this.start = start;
            this.end = end;
            this.replacement = replacement;
        }
    }

    /** The pattern compiled as written, or null when it is not a valid regular expression. */
    static Pattern compile(String pattern) {
        if (pattern == null || pattern.isEmpty()) {
            return null;
        }
        try {
            return Pattern.compile(pattern);
        } catch (Exception e) {
            return null;
        } catch (StackOverflowError e) {
            return null;
        }
    }

    /**
     * A correction made only of spaces stands for one space; an empty correction removes the
     * match. Anything else is kept exactly as typed.
     */
    static String cleanReplacement(String replacement) {
        if (replacement == null) {
            return "";
        }
        if (replacement.trim().isEmpty()) {
            return replacement.isEmpty() ? "" : " ";
        }
        return replacement;
    }

    /** Checks a pattern and its correction before they are saved. */
    static int check(String pattern, String replacement) {
        Pattern compiled = compile(pattern);
        if (compiled == null) {
            return ERR_INVALID;
        }
        if (maxGroupReference(replacement) > groupCount(compiled)) {
            return ERR_GROUP;
        }
        if (hasNestedRepetition(pattern) || !probe(compiled, pattern)) {
            return ERR_SLOW;
        }
        return OK;
    }

    private static int groupCount(Pattern pattern) {
        try {
            return pattern.matcher("").groupCount();
        } catch (Exception e) {
            return 0;
        }
    }

    private static boolean isGroupDigit(char c) {
        return (c >= '0' && c <= '9') || (c >= '٠' && c <= '٩');
    }

    private static int digitValue(char c) {
        return c >= '٠' ? c - '٠' : c - '0';
    }

    /** The highest $n used in the correction (a backslash makes the next character literal). */
    static int maxGroupReference(String replacement) {
        int max = 0;
        if (replacement == null) {
            return 0;
        }
        for (int i = 0; i < replacement.length(); i++) {
            char c = replacement.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == '$' && i + 1 < replacement.length() && isGroupDigit(replacement.charAt(i + 1))) {
                max = Math.max(max, digitValue(replacement.charAt(i + 1)));
                i++;
            }
        }
        return max;
    }

    /**
     * The correction for one match: $0 to $9 (Arabic-Indic digits too) insert the groups, a
     * group that did not take part inserts nothing, and a backslash makes the next character
     * literal.
     */
    static String expand(Matcher matcher, String replacement) {
        if (replacement.indexOf('$') < 0 && replacement.indexOf('\\') < 0) {
            return replacement;
        }
        StringBuilder out = new StringBuilder(replacement.length() + 16);
        int groups = matcher.groupCount();
        for (int i = 0; i < replacement.length(); i++) {
            char c = replacement.charAt(i);
            if (c == '\\' && i + 1 < replacement.length()) {
                out.append(replacement.charAt(++i));
            } else if (c == '$' && i + 1 < replacement.length() && isGroupDigit(replacement.charAt(i + 1))
                    && digitValue(replacement.charAt(i + 1)) <= groups) {
                String value = matcher.group(digitValue(replacement.charAt(++i)));
                if (value != null) {
                    out.append(value);
                }
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /**
     * True for the classic shape of patterns whose matching time explodes: a repeated group whose
     * only required content is one open-ended repetition, as in (a+)+, (\w+\s?)* or (\d*)+.
     * Groups with several repetitions, such as (\s+[a-z]+)*, are left to the trial run.
     */
    static boolean hasNestedRepetition(String pattern) {
        // Per open group: [0] open-ended repetitions, [1] required atoms that are not repeated.
        List<int[]> stack = new ArrayList<>();
        stack.add(new int[2]);
        int n = pattern.length();
        int i = 0;
        while (i < n) {
            char c = pattern.charAt(i);
            int[] closed = null;
            boolean atom = true;
            if (c == '\\') {
                char next = i + 1 < n ? pattern.charAt(i + 1) : ' ';
                if (next == 'Q') {
                    int e = pattern.indexOf("\\E", i + 2);
                    i = e < 0 ? n : e + 2;
                } else {
                    // Anchors and boundaries take no characters.
                    atom = "bBAzZG".indexOf(next) < 0;
                    i += 2;
                }
            } else if (c == '[') {
                i = skipClass(pattern, i);
            } else if (c == '(') {
                stack.add(new int[2]);
                i = skipGroupMarker(pattern, i + 1);
                continue;
            } else if (c == ')') {
                if (stack.size() > 1) {
                    closed = stack.remove(stack.size() - 1);
                }
                i++;
            } else if (c == '^' || c == '$' || c == '|') {
                atom = false;
                i++;
            } else {
                i++;
            }
            int q = quantifierKind(pattern, i);
            i += quantifierLength(pattern, i);
            int[] top = stack.get(stack.size() - 1);
            if (closed != null) {
                if (q >= 1 && closed[0] == 1 && closed[1] == 0) {
                    return true;
                }
                if (q == 2 || closed[0] > 0) {
                    top[0]++;
                } else if (closed[1] > 0 && q != -1) {
                    top[1]++;
                }
            } else if (atom) {
                if (q == 2) {
                    top[0]++;
                } else if (q != -1) {
                    top[1]++;
                }
            }
        }
        return false;
    }

    /** Skips the kind marker after "(": ?: ?= ?! ?> ?<= ?<! ?<name> or inline flags. */
    private static int skipGroupMarker(String pattern, int i) {
        int n = pattern.length();
        if (i >= n || pattern.charAt(i) != '?') {
            return i;
        }
        i++;
        char kind = i < n ? pattern.charAt(i) : ')';
        if (kind == ':' || kind == '=' || kind == '!' || kind == '>') {
            return i + 1;
        }
        if (kind == '<') {
            i++;
            if (i < n && (pattern.charAt(i) == '=' || pattern.charAt(i) == '!')) {
                return i + 1;
            }
            while (i < n && pattern.charAt(i) != '>') {
                i++;
            }
            return i + 1;
        }
        while (i < n && (Character.isLetter(pattern.charAt(i)) || pattern.charAt(i) == '-')) {
            i++;
        }
        return i < n && pattern.charAt(i) == ':' ? i + 1 : i;
    }

    private static int skipClass(String pattern, int start) {
        int depth = 0;
        int i = start;
        int n = pattern.length();
        while (i < n) {
            char c = pattern.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == '[') {
                depth++;
            } else if (c == ']' && i > start + 1 && pattern.charAt(i - 1) != '[') {
                depth--;
                if (depth == 0) {
                    return i + 1;
                }
            }
            i++;
        }
        return n;
    }

    /**
     * 0: no quantifier; -1: optional ("?" or {0,m} with a small m); 1: bounded repetition of
     * more than one; 2: open-ended (* + {n,} or a wide {n,m}).
     */
    private static int quantifierKind(String pattern, int i) {
        if (i >= pattern.length()) {
            return 0;
        }
        char c = pattern.charAt(i);
        if (c == '*' || c == '+') {
            return 2;
        }
        if (c == '?') {
            return -1;
        }
        if (c == '{') {
            int close = pattern.indexOf('}', i);
            if (close < 0) {
                return 0;
            }
            String body = pattern.substring(i + 1, close);
            try {
                int comma = body.indexOf(',');
                if (comma < 0) {
                    int times = Integer.parseInt(body.trim());
                    return times > 1 ? 1 : times == 0 ? -1 : 0;
                }
                String hi = body.substring(comma + 1).trim();
                if (hi.isEmpty()) {
                    return 2;
                }
                int min = Integer.parseInt(body.substring(0, comma).trim());
                int max = Integer.parseInt(hi);
                if (max - min > 20) {
                    return 2;
                }
                if (min == 0) {
                    return -1;
                }
                return max > 1 ? 1 : 0;
            } catch (NumberFormatException e) {
                return 0;
            }
        }
        return 0;
    }

    private static int quantifierLength(String pattern, int i) {
        if (i >= pattern.length()) {
            return 0;
        }
        char c = pattern.charAt(i);
        int len = 0;
        if (c == '*' || c == '+' || c == '?') {
            len = 1;
        } else if (c == '{') {
            int close = pattern.indexOf('}', i);
            len = close < 0 ? 0 : close - i + 1;
        }
        if (len > 0 && i + len < pattern.length()) {
            char lazy = pattern.charAt(i + len);
            if (lazy == '?' || lazy == '+') {
                len++;
            }
        }
        return len;
    }

    /** Runs the pattern on long repetitive texts; false when that takes too long. */
    private static boolean probe(final Pattern compiled, final String pattern) {
        final List<String> inputs = new ArrayList<>();
        StringBuilder seeds = new StringBuilder("a1 _.اب");
        for (int i = 0; i < pattern.length() && seeds.length() < 40; i++) {
            char c = pattern.charAt(i);
            boolean literal = !Character.isWhitespace(c) && "\\^$.|?*+()[]{}".indexOf(c) < 0;
            if (literal && seeds.indexOf(String.valueOf(c)) < 0) {
                seeds.append(c);
            }
        }
        for (int s = 0; s < seeds.length(); s++) {
            StringBuilder text = new StringBuilder(PROBE_LENGTH + 2);
            for (int k = 0; k < PROBE_LENGTH; k++) {
                text.append(seeds.charAt(s));
            }
            inputs.add(text.append("\u0001!").toString());
        }
        // The pattern's own letters in turn, for shapes such as (ab|a)*.
        String own = seeds.substring(7);
        if (own.length() > 1) {
            StringBuilder text = new StringBuilder(PROBE_LENGTH + 2);
            for (int k = 0; k < PROBE_LENGTH; k++) {
                text.append(own.charAt(k % own.length()));
            }
            inputs.add(text.append("\u0001!").toString());
        }
        ExecutorService probeExecutor = Executors.newSingleThreadExecutor(daemonFactory("FasihRegexProbe"));
        Future<?> future = probeExecutor.submit(() -> {
            for (String input : inputs) {
                Matcher matcher = compiled.matcher(input);
                while (matcher.find()) {
                    if (matcher.end() == matcher.start() && matcher.end() >= input.length()) {
                        break;
                    }
                }
            }
        });
        try {
            future.get(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            return true;
        } catch (TimeoutException e) {
            future.cancel(true);
            return false;
        } catch (Exception e) {
            // A matching error (such as running out of stack) counts as unsafe.
            return false;
        } finally {
            probeExecutor.shutdownNow();
        }
    }

    private static java.util.concurrent.ThreadFactory daemonFactory(final String name) {
        return runnable -> {
            Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            return thread;
        };
    }

    private static ExecutorService executor() {
        synchronized (LOCK) {
            if (executor == null) {
                executor = Executors.newSingleThreadExecutor(daemonFactory("FasihRegexDict"));
            }
            return executor;
        }
    }

    private static void abandonExecutor() {
        synchronized (LOCK) {
            if (executor != null) {
                executor.shutdownNow();
                executor = null;
            }
        }
    }

    /**
     * All matches of the regex entries, in the entries' order. An entry that runs past the time
     * limit is switched off and the remaining entries still run.
     */
    static List<List<RegexMatch>> findAll(final String text, final List<UserDictEngine.CompiledUserRule> rules) {
        final int count = rules.size();
        final List<List<RegexMatch>> results = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            results.add(Collections.<RegexMatch>emptyList());
        }
        int from = 0;
        while (from < count) {
            final int first = from;
            final AtomicInteger current = new AtomicInteger(first);
            final List<List<RegexMatch>> partial = Collections.synchronizedList(new ArrayList<List<RegexMatch>>());
            final java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
            Future<?> future = executor().submit(() -> {
                started.countDown();
                for (int r = first; r < count; r++) {
                    current.set(r);
                    UserDictEngine.CompiledUserRule rule = rules.get(r);
                    List<RegexMatch> found = new ArrayList<>();
                    if (rule.pattern() != null && !SUSPENDED.contains(rule.original)) {
                        Matcher matcher = rule.pattern().matcher(text);
                        while (matcher.find()) {
                            if (matcher.end() > matcher.start()) {
                                found.add(new RegexMatch(matcher.start(), matcher.end(),
                                        expand(matcher, rule.replacement)));
                            }
                        }
                    }
                    partial.add(found);
                }
                current.set(count);
            });
            try {
                // the time starts with the matching: on a slow cold start the thread itself was late, and an innocent
                // entry was switched off for it
                started.await(5, TimeUnit.SECONDS);
                future.get(MATCH_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                copyInto(results, partial, first);
                return results;
            } catch (TimeoutException e) {
                int stuck = current.get();
                future.cancel(true);
                abandonExecutor();
                if (stuck < count) {
                    SUSPENDED.add(rules.get(stuck).original);
                    Log.w(TAG, "Regex entry took too long and was switched off: " + rules.get(stuck).original);
                }
                copyInto(results, partial, first);
                from = Math.max(stuck + 1, first + 1);
            } catch (Exception e) {
                Log.w(TAG, "Regex entries failed", e);
                copyInto(results, partial, first);
                return results;
            }
        }
        return results;
    }

    private static void copyInto(List<List<RegexMatch>> results, List<List<RegexMatch>> partial, int first) {
        synchronized (partial) {
            for (int k = 0; k < partial.size() && first + k < results.size(); k++) {
                results.set(first + k, partial.get(k));
            }
        }
    }
}
