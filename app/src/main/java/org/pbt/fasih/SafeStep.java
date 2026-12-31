package org.pbt.fasih;

/**
 * One rule of the text, on its own: when it fails, whatever the reason, the text goes on without it. A rule that cannot be
 * loaded (its class fails as the phone reads it) is an Error and no exception: one such rule once silenced every request.
 */
final class SafeStep {
    interface Rule {
        String apply(String text);
    }

    private SafeStep() {
    }

    static String apply(String name, String text, Rule rule) {
        try {
            return rule.apply(text);
        } catch (RuntimeException | LinkageError | StackOverflowError e) {
            report(name, e);
            return text;
        }
    }

    static void report(String name, Throwable e) {
        try {
            CrashReporter.captureError(FasihCache.app(), "text rule " + name, e);
        } catch (Throwable ignored) {
            // telling of it must not cost the speech either
        }
    }
}
