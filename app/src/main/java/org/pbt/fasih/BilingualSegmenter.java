package org.pbt.fasih;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import java.util.ArrayList;
import java.util.List;

/** Splits text into runs for the Arabic voice and the secondary (Latin) voice. */
public final class BilingualSegmenter {

    /** A run of text and the voice that reads it (null: decided by the caller). */
    public static class Segment {
        public final boolean isArabic;
        public final String text;
        public final String voice;

        public Segment(boolean isArabic, String text, String voice) {
            this.isArabic = isArabic;
            this.text = text;
            this.voice = voice;
        }
    }

    private BilingualSegmenter() {
    }

    /** The script of the first letter; without letters, the context script (Arabic by default). */
    public static int findInitialScript(String text) {
        if (text == null) {
            return getContextScript();
        }
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (isArabicChar(c)) {
                return SCRIPT_ARABIC;
            }
            if (isLatinLetter(c)) {
                return SCRIPT_SECONDARY;
            }
        }
        return getContextScript();
    }

    public static boolean hasArabic(String text) {
        if (text == null) {
            return false;
        }
        int len = text.length();
        for (int i = 0; i < len; i++) {
            if (isArabicChar(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasLatin(String text) {
        if (text == null) {
            return false;
        }
        int len = text.length();
        for (int i = 0; i < len; i++) {
            if (isLatinLetter(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /** Arabic, Arabic Supplement, Arabic Extended-A and the presentation forms. */
    public static boolean isArabicChar(char c) {
        return (c >= '\u0600' && c <= '\u06FF')
                || (c >= '\u0750' && c <= '\u077F')
                || (c >= '\u08A0' && c <= '\u08FF')
                || (c >= '\uFB50' && c <= '\uFDFF')
                || (c >= '\uFE70' && c <= '\uFEFF');
    }

    /** ASCII, Arabic-Indic and Eastern Arabic-Indic digits. */
    public static boolean isDigit(char c) {
        return (c >= '0' && c <= '9') || (c >= '\u0660' && c <= '\u0669') || (c >= '\u06F0' && c <= '\u06F9');
    }

    /** ASCII letters and Latin letters with accents (without × and ÷). */
    public static boolean isLatinLetter(char c) {
        if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
            return true;
        }
        if (c >= '\u00C0' && c <= '\u024F') {
            return c != '\u00D7' && c != '\u00F7';
        }
        return c >= '\u1E00' && c <= '\u1EFF' || c >= '\u0370' && secondaryScript != null && isOfSecondaryScript(c);
    }

    /** True for a letter outside Latin that the secondary voice reads. */
    static boolean isOfSecondaryVoice(char c) {
        return c >= '\u0370' && secondaryScript != null && isOfSecondaryScript(c);
    }

    /**
     * The language of the secondary voice when it is written in letters of its own ("hi", "ko", "ja", "ru" for all that
     * use the Cyrillic ones, "ka", "el", "si", "zh", "he"), else null: it reads its letters in an Arabic text, as the others do the Latin ones.
     */
    private static volatile String secondaryScript;

    static void setSecondaryVoice(String voice) {
        NeuralVoices.Spec s = NeuralVoices.find(voice);
        String code = s != null && !s.arabic ? scriptCode(s.language()) : "";
        if (s == null && voice != null && !voice.isEmpty() && FasihCache.app() != null) {
            code = scriptCode(LatinTextNormalizer.languageOfVoice(FasihCache.app(), voice));
        }
        secondaryScript = ScriptVoices.isCode(code) ? code : null;
    }

    /** Whether the secondary voice reads the letters that {@code script} stands for. */
    static boolean secondaryReads(String script) {
        return script.equals(secondaryScript);
    }

    /** The language that stands for the letters of a language folder: "ru" for all that use the Cyrillic ones. */
    static String scriptCode(String language) {
        if ("tatar".equalsIgnoreCase(language)) {
            return "ru";
        }
        String code = SymbolNames.code(language);
        return "|ne|mr|sa|".contains("|" + code + "|") ? "hi" : "|ru|uk|be|ky|mk|sr|kk|bg|mn|tg|tt|".contains("|" + code + "|") ? "ru"
                : "as".equals(code) ? "bn" : "ti".equals(code) ? "am" : code;
    }

    private static boolean isOfSecondaryScript(char c) {
        return isOfScript(secondaryScript, c);
    }

    /** The characters that Chinese and Japanese share. */
    static boolean isHan(char c) {
        return c == '\u3005' || c >= '\u3400' && c <= '\u4DBF' || c >= '\u4E00' && c <= '\u9FFF' || c >= '\uF900' && c <= '\uFAFF';
    }

    /** Writing systems that are one block of Unicode: the language that stands for each, its first and its last character. */
    static final String[][] BLOCKS = {{"bn", "\u0980", "\u09FF"}, {"pa", "\u0A00", "\u0A7F"}, {"gu", "\u0A80", "\u0AFF"},
            {"or", "\u0B00", "\u0B7F"}, {"ta", "\u0B80", "\u0BFF"}, {"te", "\u0C00", "\u0C7F"}, {"kn", "\u0C80", "\u0CFF"},
            {"ml", "\u0D00", "\u0D7F"}, {"th", "\u0E00", "\u0E7F"}, {"lo", "\u0E80", "\u0EFF"}, {"bo", "\u0F00", "\u0FFF"},
            {"my", "\u1000", "\u109F"}, {"am", "\u1200", "\u137F"}, {"km", "\u1780", "\u17FF"}, {"hy", "\u0530", "\u058F"}};

    private static boolean isOfBlock(String script, char c) {
        for (String[] block : BLOCKS) {
            if (block[0].equals(script)) {
                return c >= block[1].charAt(0) && c <= block[2].charAt(0) && !Character.isDigit(c);
            }
        }
        return false;
    }

    /** Whether {@code c} is a letter of the writing system that {@code script} stands for. */
    static boolean isOfScript(String script, char c) {
        if ("hi".equals(script)) {
            return c >= '\u0900' && c <= '\u097F' && c != '\u0964' && c != '\u0965' && (c < '\u0966' || c > '\u096F');
        }
        if ("ru".equals(script)) {
            return c >= '\u0400' && c <= '\u052F' && (c < '\u0482' || c > '\u0489');
        }
        if ("ka".equals(script)) {
            return c >= '\u10A0' && c <= '\u10FF' || c >= '\u1C90' && c <= '\u1CBF';
        }
        if ("ko".equals(script)) {
            return c >= '\uAC00' && c <= '\uD7AF' || c >= '\u1100' && c <= '\u11FF' || c >= '\u3130' && c <= '\u318F';
        }
        if ("el".equals(script)) {
            return c >= '\u0370' && c <= '\u03FF' && c != '\u037E' && c != '\u0387' || c >= '\u1F00' && c <= '\u1FFF';
        }
        if ("he".equals(script)) {
            return c >= '\u0591' && c <= '\u05F4' || c >= '\uFB1D' && c <= '\uFB4F';
        }
        if ("si".equals(script)) {
            return c >= '\u0D80' && c <= '\u0DFF' && c != '\u0DF4';
        }
        if ("zh".equals(script)) {
            return isHan(c) || c >= '\u3105' && c <= '\u312F';
        }
        if (!"ja".equals(script)) {
            return isOfBlock(script, c);
        }
        return (c >= '\u3041' && c <= '\u30FF' || c >= '\u31F0' && c <= '\u31FF' || c == '\u3005'
                || c >= '\u3400' && c <= '\u4DBF' || c >= '\u4E00' && c <= '\u9FFF' || c >= '\uFF66' && c <= '\uFF9F');
    }

    /** True when the next word after {@code pos} (skipping spaces and - / :) is Latin. */
    /**
     * The number of a list item whose text is in English ("1. Open file",
     * "2) Save") is read by the English voice with its item, not «واحد» and then "Open file". Only a number that
     * starts its line, followed by "." or ")" and a Latin word.
     */
    private static boolean listNumberBeforeLatin(String text, int start, int end) {
        for (int k = start - 1; k >= 0; k--) {
            char c = text.charAt(k);
            if (c == '\n') {
                break;
            }
            if (c != ' ' && c != '\t') {
                return false;
            }
        }
        if (end - start > 3 || end >= text.length() || (text.charAt(end) != '.' && text.charAt(end) != ')')) {
            return false;
        }
        int k = end + 1;
        if (k >= text.length() || (text.charAt(k) != ' ' && text.charAt(k) != '\t')) {
            return false;
        }
        return nextWordIsLatin(text, k);
    }

    private static boolean nextWordIsLatin(String text, int pos) {
        int len = text.length();
        for (int i = pos; i < len; i++) {
            char c = text.charAt(i);
            if (c != ' ' && c != '\t' && c != '-' && c != '/' && c != ':') {
                return isLatinLetter(c);
            }
        }
        return false;
    }

    /**
     * Extends a number over ":" "/" "-" "." followed by more digits, so a time
     * or date stays one piece for the number voice.
     */
    private static int scanCustomNumberSpanEnd(String text, int start, int digitsEnd) {
        int len = text.length();
        int end = digitsEnd;
        while (end < len) {
            char c = text.charAt(end);
            boolean joiner = c == ':' || c == '/' || c == '-' || c == '.';
            if (!joiner || end + 1 >= len || !isDigit(text.charAt(end + 1))) {
                break;
            }
            end = ArabicNumberHelper.scanDigitOrThousandsEnd(text, end + 1);
        }
        return end;
    }

    /** The end of the decimal part(s) after a number ending at {@code end} (".4", "٫4", ".5.1"). */
    private static int decimalEnd(String text, int end) {
        int len = text.length();
        while (end + 1 < len && (text.charAt(end) == '.' || text.charAt(end) == '\u066B')
                && isDigit(text.charAt(end + 1))) {
            int next = end + 2;
            while (next < len && isDigit(text.charAt(next))) {
                next++;
            }
            end = next;
        }
        return end;
    }

    public static String toAsciiDigits(String text) {
        if (text == null) {
            return null;
        }
        char[] chars = text.toCharArray();
        for (int i = 0; i < chars.length; i++) {
            char c = chars[i];
            if (c >= '\u0660' && c <= '\u0669') {
                chars[i] = (char) (c - '\u0660' + '0');
            } else if (c >= '\u06F0' && c <= '\u06F9') {
                chars[i] = (char) (c - '\u06F0' + '0');
            }
        }
        return new String(chars);
    }

    private static final String AUTO = "context_auto";
    private static final int SCRIPT_NONE = -1;
    public static final int SCRIPT_ARABIC = 1;
    public static final int SCRIPT_SECONDARY = 2;

    /**
     * Script for a piece of text that has no letters at all (a number on its own line, a TalkBack
     * utterance that is only "(30012)"): the language of the text around it, set by the caller for
     * the thread that prepares the piece.
     */
    private static final ThreadLocal<Integer> CONTEXT_SCRIPT = new ThreadLocal<>();

    public static void setContextScript(int script) {
        CONTEXT_SCRIPT.set(script);
    }

    public static void clearContextScript() {
        CONTEXT_SCRIPT.remove();
    }

    /** The context script of the current thread; Arabic when none was set. */
    public static int getContextScript() {
        Integer script = CONTEXT_SCRIPT.get();
        return script != null ? script : SCRIPT_ARABIC;
    }

    /** Script of the first letter, or 0 when the text has no Arabic or Latin letter. */
    public static int firstLetterScript(String text) {
        if (text != null) {
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (isArabicChar(c)) {
                    return SCRIPT_ARABIC;
                }
                if (isLatinLetter(c)) {
                    return SCRIPT_SECONDARY;
                }
            }
        }
        return 0;
    }

    /** Script of the last letter, or 0 when the text has no Arabic or Latin letter. */
    public static int lastLetterScript(String text) {
        if (text != null) {
            for (int i = text.length() - 1; i >= 0; i--) {
                char c = text.charAt(i);
                if (isArabicChar(c)) {
                    return SCRIPT_ARABIC;
                }
                if (isLatinLetter(c)) {
                    return SCRIPT_SECONDARY;
                }
            }
        }
        return 0;
    }

    /**
     * Splits {@code text} into runs for the primary (Arabic) voice and the
     * secondary (Latin) voice. Numbers and emoji follow the user's routing
     * preferences ("voice_for_numbers" / "voice_for_emojis"), and protected
     * user-dictionary replacements keep the script of their replacement text.
     */
    public static List<Segment> split(Context context, String text, String voice) {
        List<Segment> segments = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return segments;
        }
        boolean useBilingual = true;
        boolean readEmojis = true;
        String numberVoice = AUTO;
        String emojiVoice = AUTO;
        boolean emojiInMain = false;
        if (context != null) {
            try {
                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
                useBilingual = prefs.getBoolean("use_bilingual", true);
                readEmojis = prefs.getBoolean("read_emojis", true);
                numberVoice = prefs.getString("voice_for_numbers", AUTO);
                emojiVoice = readEmojis && EmojiPipelineHelper.hasEmoji(text) ? EmojiPipelineHelper.voice(context) : AUTO;
                if (!AUTO.equalsIgnoreCase(numberVoice)) {
                    String resolved = VoiceCatalog.resolveEngineVoiceName(context, numberVoice);
                    numberVoice = resolved != null ? resolved : AUTO;
                }
            } catch (Throwable ignored) {
                // Keep whatever was read before the failure.
            }
        }
        String primary = (voice == null || voice.isEmpty())
                ? VoiceSelectorHelper.resolveVoice(context, null)
                : voice;
        String secondary = VoiceSelectorHelper.resolveSecondaryVoice(context);
        if (VoiceCatalog.readsLatinItself(context, primary)) {
            // A bilingual voice reads English itself: Latin runs stay apart (prepared as English), with its voice.
            // Its settings screen hides the bilingual switch, so a switch turned off earlier does not apply.
            secondary = primary;
            useBilingual = true;
        } else if (secondary == null || secondary.isEmpty()) {
            secondary = primary;
            useBilingual = false;
        }

        int script = findInitialScript(text);
        if (PausePunctuationHelper.shouldPreferSecondaryEmoji(text)) {
            script = SCRIPT_SECONDARY;
        }
        if (readEmojis && AUTO.equalsIgnoreCase(emojiVoice) && EmojiPipelineHelper.hasEmoji(text)) {
            emojiInMain = EmojiPipelineHelper.inMainVoice(context);
        }
        StringBuilder buf = new StringBuilder(text.length());
        int len = text.length();
        int current = SCRIPT_NONE;
        int i = 0;
        while (i < len) {
            int emojiEnd = EmojiPipelineHelper.findEmojiRunEnd(text, i);
            if (emojiEnd > i) {
                String emoji = text.substring(i, emojiEnd);
                if (!readEmojis) {
                    if (buf.length() > 0 && buf.charAt(buf.length() - 1) != ' ') {
                        buf.append(' ');
                    }
                } else if (AUTO.equalsIgnoreCase(emojiVoice)) {
                    if (script == SCRIPT_SECONDARY && useBilingual && emojiInMain && EmojiPipelineHelper.isNamedEmoji(emoji)) {
                        // in foreign text too the main voice says it, in Arabic; named when the segment is prepared
                        if (current == SCRIPT_SECONDARY && buf.length() > 0) {
                            segments.add(new Segment(false, buf.toString(), secondary));
                            buf.setLength(0);
                        }
                        buf.append(emoji);
                        current = SCRIPT_ARABIC;
                    } else if (script == SCRIPT_SECONDARY && useBilingual) {
                        if (current == SCRIPT_ARABIC && buf.length() > 0) {
                            segments.add(new Segment(true, buf.toString(), primary));
                            buf.setLength(0);
                        }
                        buf.append(emoji);
                        current = SCRIPT_SECONDARY;
                    } else {
                        if (current == SCRIPT_SECONDARY && buf.length() > 0) {
                            segments.add(new Segment(false, buf.toString(), secondary));
                            buf.setLength(0);
                        }
                        buf.append(DictionaryManager.replaceEmojis(emoji));
                        current = SCRIPT_ARABIC;
                    }
                } else if (script == SCRIPT_SECONDARY && useBilingual && emojiVoice.equalsIgnoreCase(secondary)
                        && !EmojiPipelineHelper.saysInArabic(context, emojiVoice)) {
                    // the voice of the text around it: one sentence, not three pieces
                    if (current == SCRIPT_ARABIC && buf.length() > 0) {
                        segments.add(new Segment(true, buf.toString(), primary));
                        buf.setLength(0);
                    }
                    buf.append(emoji);
                    current = SCRIPT_SECONDARY;
                } else {
                    flush(segments, buf, current, primary, secondary);
                    segments.add(new Segment(EmojiPipelineHelper.saysInArabic(context, emojiVoice), emoji, emojiVoice));
                    current = SCRIPT_NONE;
                }
                i = emojiEnd;
                continue;
            }

            char c = text.charAt(i);

            // Number placeholders produced by NumberRoutingHelper.
            if (c >= '' && c <= '') {
                NumberRoutingHelper.NumberSlot slot = NumberRoutingHelper.getSlot(c);
                if (slot != null) {
                    flush(segments, buf, current, primary, secondary);
                    segments.add(new Segment(slot.isArabic, String.valueOf(c), slot.voice));
                    i++;
                    current = SCRIPT_NONE;
                    continue;
                }
            }

            if (isDigit(c)) {
                int digitsEnd = ArabicNumberHelper.scanDigitOrThousandsEnd(text, i);
                int end = AUTO.equalsIgnoreCase(numberVoice)
                        ? digitsEnd
                        : scanCustomNumberSpanEnd(text, i, digitsEnd);
                if (AUTO.equalsIgnoreCase(numberVoice) && useBilingual) {
                    // "1.4 GB": a decimal before a Latin word goes whole to the Latin voice,
                    // not "1." to the Arabic voice and "4 GB" to the other.
                    int decimalEnd = decimalEnd(text, end);
                    if (decimalEnd > end && (script == SCRIPT_SECONDARY || nextWordIsLatin(text, decimalEnd))) {
                        end = decimalEnd;
                    }
                }
                String number = text.substring(i, end);
                if (AUTO.equalsIgnoreCase(numberVoice)) {
                    if (useBilingual && (script == SCRIPT_SECONDARY || nextWordIsLatin(text, end)
                            || listNumberBeforeLatin(text, i, end))) {
                        if (current == SCRIPT_ARABIC && buf.length() > 0) {
                            segments.add(new Segment(true, buf.toString(), primary));
                            buf.setLength(0);
                        }
                        buf.append(toAsciiDigits(number).replace('\u066B', '.'));
                        current = SCRIPT_SECONDARY;
                    } else {
                        if (current == SCRIPT_SECONDARY && buf.length() > 0) {
                            segments.add(new Segment(false, buf.toString(), secondary));
                            buf.setLength(0);
                        }
                        buf.append(number);
                        current = SCRIPT_ARABIC;
                    }
                } else if (secondary.equalsIgnoreCase(numberVoice)) {
                    if (current == SCRIPT_SECONDARY) {
                        buf.append(toAsciiDigits(number));
                    } else {
                        flush(segments, buf, current, primary, secondary);
                        segments.add(new Segment(false, toAsciiDigits(number), secondary));
                        current = SCRIPT_NONE;
                    }
                } else if (primary.equalsIgnoreCase(numberVoice) && VoiceCatalog.isArabicVoice(context, numberVoice)) {
                    if (current == SCRIPT_SECONDARY && buf.length() > 0) {
                        segments.add(new Segment(false, buf.toString(), secondary));
                        buf.setLength(0);
                    }
                    buf.append(number);
                    current = SCRIPT_ARABIC;
                } else {
                    flush(segments, buf, current, primary, secondary);
                    boolean arabic = VoiceCatalog.isArabicVoice(context, numberVoice);
                    segments.add(new Segment(arabic, arabic ? number : toAsciiDigits(number), numberVoice));
                    current = SCRIPT_NONE;
                }
                i = end;
                continue;
            }

            // Protected user-dictionary replacements follow the script of their text.
            if (c >= '' && c <= '') {
                UserDictEngine.ProtectedReplacement replacement = UserDictEngine.getSlot(c);
                if (replacement != null) {
                    if (replacement.hasArabicLetters || replacement.hasArabicDiacritics) {
                        if (current == SCRIPT_SECONDARY && buf.length() > 0) {
                            segments.add(new Segment(false, buf.toString(), secondary));
                            buf.setLength(0);
                        }
                        current = SCRIPT_ARABIC;
                        script = SCRIPT_ARABIC;
                    } else if (useBilingual && hasLatin(replacement.replacement)) {
                        if (current == SCRIPT_ARABIC && buf.length() > 0) {
                            segments.add(new Segment(true, buf.toString(), primary));
                            buf.setLength(0);
                        }
                        current = SCRIPT_SECONDARY;
                        script = SCRIPT_SECONDARY;
                    }
                }
                buf.append(c);
                i++;
                continue;
            }

            if (isArabicChar(c)) {
                if (current == SCRIPT_SECONDARY && buf.length() > 0) {
                    segments.add(new Segment(false, buf.toString(), secondary));
                    buf.setLength(0);
                }
                buf.append(c);
                i++;
                current = SCRIPT_ARABIC;
                script = SCRIPT_ARABIC;
                continue;
            }

            if (isLatinLetter(c) && useBilingual) {
                if (current == SCRIPT_ARABIC && buf.length() > 0) {
                    segments.add(new Segment(true, buf.toString(), primary));
                    buf.setLength(0);
                }
                current = SCRIPT_SECONDARY;
                script = SCRIPT_SECONDARY;
            }
            buf.append(c);
            i++;
        }
        flush(segments, buf, current, primary, secondary);
        return segments;
    }

    /** Emits the pending buffer, if any, with the voice of the current script. */
    private static void flush(List<Segment> segments, StringBuilder buf, int current,
                              String primary, String secondary) {
        if (buf.length() > 0) {
            boolean arabic = current != SCRIPT_SECONDARY;
            segments.add(new Segment(arabic, buf.toString(), arabic ? primary : secondary));
            buf.setLength(0);
        }
    }
}
