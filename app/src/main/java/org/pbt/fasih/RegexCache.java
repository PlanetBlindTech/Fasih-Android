package org.pbt.fasih;

import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** The small expressions of the text rules, each compiled once, when first needed. Only for expressions written in the code. */
final class RegexCache {
    private static final ConcurrentHashMap<String, Pattern> PATTERNS = new ConcurrentHashMap<>();

    private RegexCache() {
    }

    static Pattern of(String regex) {
        Pattern p = PATTERNS.get(regex);
        if (p == null) {
            p = Pattern.compile(regex);
            PATTERNS.put(regex, p);
        }
        return p;
    }
}
