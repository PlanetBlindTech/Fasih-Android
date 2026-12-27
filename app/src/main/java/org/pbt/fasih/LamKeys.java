package org.pbt.fasih;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * «لا» and «لأ» are words and also keys that a long press of the letter lam offers. A screen reader sends the
 * same text for both, so they are taken for keys only shortly after the letter lam (or another of its keys) was read on
 * its own, with no other letter read since; everywhere else they are the words.
 */
final class LamKeys {
    private static final long WINDOW_MS = 8000;
    private static final Set<String> KEYS = new HashSet<>(Arrays.asList("ل", "لا", "لأ", "لإ", "لآ",
            "\uFEFB", "\uFEFC", "\uFEF7", "\uFEF8", "\uFEF9", "\uFEFA", "\uFEF5", "\uFEF6"));
    /** When the letter lam or one of its keys was last read; 0 when another letter came after it. */
    private static volatile long since;
    private static volatile boolean active;

    private LamKeys() {
    }

    /** Called with the text of every request, before it is read. */
    static void onRequest(String text, long now) {
        String t = text == null ? "" : text.trim();
        active = since != 0 && now - since < WINDOW_MS;
        if (KEYS.contains(t)) {
            since = active || !isWord(t) ? now : 0;
        } else if (t.length() == 1) {
            since = 0;                                  // another letter: typing «ل ا» and hearing the word «لا» back
        }
    }

    /** Whether the request being read may be a key of the letter lam. */
    static boolean active() {
        return active;
    }

    /** A key that is also a word. */
    static boolean isWord(String text) {
        return text.equals("لا") || text.equals("لأ");
    }
}
