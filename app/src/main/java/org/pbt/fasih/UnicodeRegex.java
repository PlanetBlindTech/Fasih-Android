package org.pbt.fasih;

import java.util.regex.Pattern;

/**
 * The flag that makes \s, \d, \w and \b of a regular expression Unicode-aware, as they are in the add-on's Python.
 * Android's regular expressions (ICU) are always Unicode-aware and reject this flag with an exception, so it is only
 * set where it is accepted (the desktop Java used to test the text rules against the add-on).
 */
final class UnicodeRegex {
    private UnicodeRegex() {
    }

    static final int FLAG = probe();

    private static int probe() {
        try {
            Pattern.compile("a", Pattern.UNICODE_CHARACTER_CLASS);
            return Pattern.UNICODE_CHARACTER_CLASS;
        } catch (Throwable t) {
            return 0;
        }
    }
}
