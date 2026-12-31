package org.pbt.fasih;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads symbols and punctuation according to the punctuation level the user chose.
 *
 * <ul>
 *   <li><b>None</b>: no symbol is named; symbols the engine might read are removed, and a mention
 *       or hashtag is read as its word ("@ahmed" → "ahmed").</li>
 *   <li><b>Some</b> (default): symbols such as # @ & * + = / are named. A symbol attached to a
 *       word is named in that word's language ("@ahmed" → "at ahmed", "#رمضان_كريم" →
 *       "هاشتاغ رمضان كريم"); one standing alone, in the language of the text around it
 *       ({@link SymbolNames#scriptAt}). Punctuation only pauses.</li>
 *   <li><b>Most</b>: brackets, quotation marks and dashes are named too.</li>
 *   <li><b>All</b>: sentence punctuation (. , ? ! : ;) is named as well. It still pauses.</li>
 * </ul>
 *
 * C#, F# and C++ are read the way programmers say them at every level. URLs, e-mail addresses,
 * phone numbers and symbols between digits (dates, times, decimals, arithmetic, which have their
 * own readers) are left untouched. When the secondary voice has its own settings, symbols named
 * in a Latin-script word follow the secondary voice's level.
 */
public final class SymbolReadingHelper {

    public static final String PREF_LEVEL = "punctuation_level";
    public static final String PREF_SECONDARY_LEVEL = "sec_punctuation_level";

    public static final int LEVEL_NONE = 0;
    public static final int LEVEL_SOME = 1;
    public static final int LEVEL_MOST = 2;
    public static final int LEVEL_ALL = 3;
    /** Stored values, in level order. */
    public static final String[] LEVEL_VALUES = {"none", "some", "most", "all"};
    public static final String DEFAULT_LEVEL = "some";

    private SymbolReadingHelper() {
    }

    /** Named from "some" up. */
    private static final String SYMBOLS = "#@&*+=~|^\\/<>_";
    /** Named from "most" up. */
    private static final String BRACKETS_AND_QUOTES = "()[]{}\"«»“”„–—-";
    /** Named at "all". */
    private static final String SENTENCE_PUNCTUATION = ".,?!:;،؛؟…";

    private static final Pattern PROTECTED = Pattern.compile(
            "(?i)\\b(?:https?://|ftp://|www\\.)\\S+|[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+"
                    + "|" + PhoneNumberHelper.MARK_START + "[^" + PhoneNumberHelper.MARK_END + "]*"
                    + PhoneNumberHelper.MARK_END);
    private static final Pattern PROGRAMMING = Pattern.compile("(?<![\\p{L}\\p{N}_])([CFJcfj])(#|\\+\\+)(?![\\p{L}\\p{N}_+#])");
    private static final Pattern MENTION = Pattern.compile("(?<![\\p{L}\\p{N}_@#])([@#])([\\p{L}\\p{M}][\\p{L}\\p{M}\\p{N}_]*)");

    /** Reads the levels from the settings and applies them. */
    /** The letters under the digits of a phone's dial pad: names of letters, never words («DEF», «GHI», «TUV»). */
    private static final Pattern DIAL_LETTERS = Pattern.compile("^(\\W*[2-9\u0662-\u0669]?\\W*)(ABC|DEF|GHI|JKL|MNO|PQRS|TUV|WXYZ"
            + "|abc|def|ghi|jkl|mno|pqrs|tuv|wxyz)(?![A-Za-z])");

    /** A letter of algebra with its power, not the unit of a number ("5 m²"). */
    private static final Pattern POWER = Pattern.compile("(?<![\\p{L}\\p{N}])(?<!\\d )([A-Za-z])²(?![\\p{L}\\p{N}])");

    static String dialPad(String text) {
        if (text == null || text.length() > 40) {
            return text;
        }
        Matcher m = DIAL_LETTERS.matcher(text);
        if (!m.find()) {
            return text;
        }
        boolean key = RegexCache.of("(?s).*[2-9\u0662-\u0669].*").matcher(m.group(1)).matches();
        if (!key && (RegexCache.of("(?s).*[A-Za-z].*").matcher(text.substring(m.end())).matches() || Character.isLowerCase(m.group(2).charAt(0)))) {
            return text;                                // «DEF CON», "def main": text, not a key
        }
        StringBuilder b = new StringBuilder(m.group(1));
        if (b.length() > 0 && Character.isDigit(b.charAt(b.length() - 1))) {
            b.append(' ');
        }
        for (char c : m.group(2).toUpperCase(java.util.Locale.ROOT).toCharArray()) {
            b.append(c).append(' ');
        }
        return b.toString().trim() + text.substring(m.end());
    }

    /** {@code interfaceScript}: the language of a text without any letters (see {@link BilingualSegmenter}). */
    static String apply(Context context, String text, int interfaceScript) {
        String[] voices = ScriptVoices.present(text) ? ScriptVoices.voices(context) : null;
        if (voices == null) {
            return applyLevels(context, text, interfaceScript);
        }
        text = ScriptVoices.degrees(text);
        OWN.set(new OwnVoices(context, voices));
        try {
            return applyLevels(context, text, interfaceScript);
        } finally {
            OWN.remove();
        }
    }

    /** The voices chosen for writing systems ({@link ScriptVoices}) while a text with such letters is read. */
    private static final class OwnVoices {
        final String[] voices;
        final String[] languages;
        /** The level of each while every voice has its own; -1: that of the secondary voice. */
        final int[] levels;

        OwnVoices(Context context, String[] voices) {
            this.voices = voices;
            languages = new String[voices.length];
            levels = new int[voices.length];
            boolean each = VoiceSettings.isEnabled(context);
            for (int k = 0; k < voices.length; k++) {
                levels[k] = -1;
                if (voices[k] != null) {
                    languages[k] = LatinTextNormalizer.languageOfVoice(context, voices[k]);
                    if (each) {
                        levels[k] = levelOf(VoiceSettings.getString(context, VoiceSettings.idOf(context, voices[k]),
                                VoiceSettings.PUNCTUATION));
                    }
                }
            }
        }
    }

    private static final ThreadLocal<OwnVoices> OWN = new ThreadLocal<>();

    private static String applyLevels(Context context, String text, int interfaceScript) {
        text = dialPad(text);
        boolean foreign = SymbolNames.foreignIsRead(context);
        if (foreign && text != null && (text.indexOf('²') >= 0 || text.indexOf('³') >= 0)
                && "en".equals(SymbolNames.code(SymbolNames.foreignLanguage(context)))) {
            // x² in an Arabic sentence is read by the voice that reads the x
            text = RegexCache.of("(?<![\\p{L}\\p{N}])(?<!\\d )([A-Za-z])³(?![\\p{L}\\p{N}])").matcher(POWER.matcher(text).replaceAll("$1 squared ")).replaceAll("$1 cubed ");
        }
        String language = foreign ? SymbolNames.foreignLanguage(context) : "English";
        int none = foreign ? interfaceScript : BilingualSegmenter.SCRIPT_ARABIC;
        int chosen = foreign ? SymbolNames.chosenScript(context) : 0;
        int primary = LEVEL_SOME;
        int secondary = LEVEL_SOME;
        if (context != null) {
            try {
                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
                if (VoiceSettings.isEnabled(context)) {
                    // Each voice reads symbols at its own level.
                    primary = levelOf(VoiceSettings.getString(context, VoiceSettings.idOf(context,
                            VoiceSelectorHelper.resolveVoice(context, null)), VoiceSettings.PUNCTUATION));
                    secondary = levelOf(VoiceSettings.getString(context, VoiceSettings.idOf(context,
                            VoiceSelectorHelper.resolveSecondaryVoice(context)), VoiceSettings.PUNCTUATION));
                    return apply(text, new Levels(primary, secondary, foreign, language, none, chosen));
                }
                primary = levelOf(prefs.getString(PREF_LEVEL, DEFAULT_LEVEL));
                // As on the settings screens: separate only when a secondary voice is installed.
                boolean separate = prefs.getBoolean("use_bilingual", true)
                        && prefs.getBoolean("separate_secondary_settings", false)
                        && !VoiceCatalog.getInstalledSecondaryVoices(context).isEmpty()
                        && !VoiceCatalog.isBilingualPrimary(context);
                secondary = separate ? levelOf(prefs.getString(PREF_SECONDARY_LEVEL, DEFAULT_LEVEL)) : primary;
            } catch (Throwable ignored) {
            }
        }
        return apply(text, new Levels(primary, secondary, foreign, language, none, chosen));
    }

    /** Whether brackets are named in the main voice's text. */
    static boolean namesBrackets(Context context) {
        try {
            String level = VoiceSettings.isEnabled(context)
                    ? VoiceSettings.getString(context, VoiceSettings.idOf(context, VoiceSelectorHelper.resolveVoice(context, null)), VoiceSettings.PUNCTUATION)
                    : PreferenceManager.getDefaultSharedPreferences(context).getString(PREF_LEVEL, DEFAULT_LEVEL);
            return levelOf(level) >= LEVEL_MOST;
        } catch (Throwable t) {
            return false;
        }
    }

    /** For a text that a foreign voice of {@code language} reads whole. */
    static String applyForeign(Context context, String text, String language) {
        return applyForeign(context, text, language, null);
    }

    /** The same at the level chosen for {@code voice}: its own, the secondary voice's, or the general one. */
    static String applyForeign(Context context, String text, String language, String voice) {
        int level = LEVEL_SOME;
        try {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
            if (voice != null && VoiceSettings.isEnabled(context)) {
                level = levelOf(VoiceSettings.getString(context, VoiceSettings.idOf(context, voice), VoiceSettings.PUNCTUATION));
            } else {
                boolean secondary = voice != null && prefs.getBoolean("use_bilingual", true)
                        && prefs.getBoolean("separate_secondary_settings", false)
                        && voice.equalsIgnoreCase(VoiceSelectorHelper.resolveSecondaryVoice(context));
                level = levelOf(prefs.getString(secondary ? PREF_SECONDARY_LEVEL : PREF_LEVEL, DEFAULT_LEVEL));
            }
        } catch (Throwable ignored) {
        }
        return apply(text, new Levels(level, level, true, language, BilingualSegmenter.SCRIPT_SECONDARY, 0));
    }

    /** The level for a stored value; unknown values mean the default. */
    public static int levelOf(String value) {
        for (int i = 0; i < LEVEL_VALUES.length; i++) {
            if (LEVEL_VALUES[i].equals(value)) {
                return i;
            }
        }
        return LEVEL_SOME;
    }

    private static String apply(String text, Levels levels) {
        int highest = Math.max(levels.primary, levels.secondary);
        int lowest = Math.min(levels.primary, levels.secondary);
        OwnVoices own = OWN.get();
        for (int k = 0; own != null && k < own.levels.length; k++) {
            highest = Math.max(highest, own.levels[k]);
            lowest = own.levels[k] < 0 ? lowest : Math.min(lowest, own.levels[k]);
        }
        if (text == null || text.isEmpty() || !containsHandled(text, highest, lowest)
                || lowest == LEVEL_NONE && isLoneMark(text)) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length() + 32);
        Matcher protectedMatcher = PROTECTED.matcher(text);
        int pos = 0;
        while (protectedMatcher.find()) {
            out.append(readSegment(text, pos, protectedMatcher.start(), levels));
            out.append(protectedMatcher.group());
            pos = protectedMatcher.end();
        }
        out.append(readSegment(text, pos, text.length(), levels));
        String result = out.toString();
        return result.equals(text) ? text : result;
    }

    private static final class Levels {
        final int primary;
        final int secondary;
        /** Foreign text has a voice that reads it; its language folder. */
        final boolean foreign;
        final String language;
        /** The language of a text without letters. */
        final int none;
        /** The language chosen for the names of all signs, or 0 when each has that of the text around it. */
        final int chosen;

        Levels(int primary, int secondary, boolean foreign, String language, int none, int chosen) {
            this.primary = primary;
            this.secondary = secondary;
            this.foreign = foreign;
            this.language = language;
            this.none = none;
            this.chosen = chosen;
        }

        /** The script a sign is named in, when it belongs to {@code script}. */
        Script named(Script script) {
            return chosen == 0 || script == Script.CYRILLIC || script == Script.OTHER ? script
                    : chosen == BilingualSegmenter.SCRIPT_SECONDARY ? Script.LATIN : Script.ARABIC;
        }

        int forScript(Script script) {
            if (script.own >= 0) {
                int level = OWN.get().levels[script.own];
                return level < 0 ? secondary : level;
            }
            return script == Script.LATIN ? secondary : primary;
        }
    }

    /** The lowest level at which {@code c} is named, or -1 when it is never named. */
    private static int levelNeeded(char c) {
        if (SYMBOLS.indexOf(c) >= 0) {
            return LEVEL_SOME;
        }
        if (BRACKETS_AND_QUOTES.indexOf(c) >= 0) {
            return LEVEL_MOST;
        }
        if (SENTENCE_PUNCTUATION.indexOf(c) >= 0) {
            return LEVEL_ALL;
        }
        return -1;
    }

    private static boolean containsHandled(String text, int highestLevel, int lowestLevel) {
        for (int i = 0; i < text.length(); i++) {
            int needed = levelNeeded(text.charAt(i));
            if (needed < 0) {
                continue;
            }
            // At "none" every mark is looked at: it is removed, so that nothing is read or paused.
            if (lowestLevel == LEVEL_NONE || needed == LEVEL_SOME || needed > 0 && needed <= highestLevel) {
                return true;
            }
        }
        return false;
    }

    /** A lone mark (a key pressed on the keyboard) is named by the engine, whatever the level. */
    private static boolean isLoneMark(String text) {
        String t = text.trim();
        return t.length() == 1 && levelNeeded(t.charAt(0)) >= 0;
    }

    /** Reads text[start, end); the characters around it decide spacing and language at its edges. */
    private static String readSegment(String text, int start, int end, Levels levels) {
        String segment = text.substring(start, end);
        if (segment.isEmpty()) {
            return segment;
        }
        char prevChar = start > 0 ? text.charAt(start - 1) : ' ';
        char nextChar = end < text.length() ? text.charAt(end) : ' ';
        // 1. C#, F#, C++ (names, not punctuation: read at every level)
        Matcher m = PROGRAMMING.matcher(segment);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String name = m.group(1).toUpperCase(Locale.ROOT)
                    + ("#".equals(m.group(2)) ? " sharp" : " plus plus");
            m.appendReplacement(sb, Matcher.quoteReplacement(name));
        }
        m.appendTail(sb);
        segment = sb.toString();

        // 2. @mention and #hashtag
        m = MENTION.matcher(segment);
        sb = new StringBuffer();
        while (m.find()) {
            String symbol = m.group(1);
            String word = m.group(2);
            Script script = levels.named(scriptOf(word));
            String spokenWord = "#".equals(symbol) ? word.replace('_', ' ').trim() : word;
            String replacement;
            if (levels.forScript(script) == LEVEL_NONE) {
                replacement = spokenWord;
            } else {
                String name = "@".equals(symbol) ? mentionWord(script, levels) : hashtagWord(script, levels);
                replacement = name == null ? m.group() : name + " " + spokenWord;
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        segment = sb.toString();

        // 3. Remaining symbols and punctuation, one by one
        StringBuilder out = new StringBuilder(segment.length() + 16);
        // Stands for the text before the segment, so a name never sticks to it.
        out.append(prevChar);
        int i = 0;
        while (i < segment.length()) {
            char c = segment.charAt(i);
            int needed = levelNeeded(c);
            if (needed < 0) {
                out.append(c);
                i++;
                continue;
            }
            // A run of dots is one ellipsis.
            int runEnd = i + 1;
            if (c == '.') {
                while (runEnd < segment.length() && segment.charAt(runEnd) == '.') {
                    runEnd++;
                }
            }
            if (c == '.' && runEnd == i + 1 && isArabicAbbreviationDot(segment, i)) {
                // "أ." "د." "ج.ب" "م.ب" "ل.س": the dot marks an abbreviation, not the end of a sentence. It is
                // left as it is at every level, for the rules that read the abbreviation.
                out.append(c);
                i++;
                continue;
            }
            String original = segment.substring(i, runEnd);
            char before = i > 0 ? segment.charAt(i - 1) : prevChar;
            char after = runEnd < segment.length() ? segment.charAt(runEnd) : nextChar;
            readSymbol(out, c, original, runEnd - i, before, after, segment, i, needed, levels, text, start, end);
            i = runEnd;
        }
        return out.substring(1);
    }

    /**
     * A dot right after a one-letter Arabic word ("أ." "د." the "ج" of "ج.ب", "هـ."): the letter stands
     * alone (nothing Arabic before it), so the dot shortens a word. A word of two letters or more is
     * never taken for an abbreviation.
     */
    static boolean isArabicAbbreviationDot(String segment, int dot) {
        int letter = dot - 1;
        // marks or the tatweel of "هـ" between the letter and the dot
        while (letter >= 0 && isArabicMark(segment.charAt(letter))) {
            letter--;
        }
        if (letter < 0 || !isArabicLetter(segment.charAt(letter))) {
            return false;
        }
        // nothing of an Arabic word just before the letter
        return letter == 0 || !isArabicLetter(segment.charAt(letter - 1)) && !isArabicMark(segment.charAt(letter - 1));
    }

    private static boolean isArabicLetter(char c) {
        return c >= '\u0621' && c <= '\u064A' && c != '\u0640' || c == '\u0671';
    }

    private static boolean isArabicMark(char c) {
        return c >= '\u064B' && c <= '\u0652' || c == '\u0670' || c == '\u0640';
    }

    private static void readSymbol(StringBuilder out, char c, String original, int runLength, char before, char after,
                                   String segment, int index, int needed, Levels levels,
                                   String text, int start, int end) {
        boolean alone = Character.isWhitespace(before) && Character.isWhitespace(after);
        Script script;
        if (alone) {
            script = aroundIt(segment, index, runLength, text, start, end, levels);
        } else if (Character.isLetter(after) && !isClosing(c)) {
            script = scriptOf(String.valueOf(after));
        } else if (Character.isLetter(before)) {
            script = scriptOf(String.valueOf(before));
        } else if (Character.isLetter(after)) {
            script = scriptOf(String.valueOf(after));
        } else {
            script = nearestLetterScript(segment, index, text, start, end, levels);   // "at 10:30, then"
        }
        if (levels.foreign && !alone && (script == Script.ARABIC || script == Script.LATIN)) {
            script = bySentence(script, c, before, after, segment, index, text, start, end, levels);
        }
        script = levels.named(script);
        int level = levels.forScript(script);

        if (level == LEVEL_NONE) {
            // Nothing is read and nothing is paused; only what belongs to a number or a rate stays.
            if (isNumberPart(c, segment, index, before, after) || isUnitRate(c, segment, index)) {
                out.append(original);
                return;
            }
            boolean spaceBefore = Character.isWhitespace(out.charAt(out.length() - 1));
            if (spaceBefore && Character.isWhitespace(after) && out.length() > 1) {
                out.setLength(out.length() - 1);                 // "a + b" → "a b"
            } else if (!spaceBefore && !Character.isWhitespace(after)) {
                out.append(' ');                                 // "x+y" → "x y"
            }
            return;
        }
        if ((c == '*' || c == '#') && isDialled(segment, index,
                start > 0 ? text.charAt(start - 1) : ' ', end < text.length() ? text.charAt(end) : ' ')) {
            String key = script == Script.LATIN || script.own >= 0 ? foreignName(c, script, levels) : arabicName(c);
            if (key != null) {
                if (script == Script.ARABIC) {
                    sayOneOrTwo(out);
                }
                appendName(out, key, after);
                return;
            }
        }
        if (isNumberPart(c, segment, index, before, after) || isWordInternal(c, before, after)
                || isUnitRate(c, segment, index)) {
            out.append(original);                                // read with the number or the word
            return;
        }
        if (level < needed || !alone && needed == LEVEL_SOME && script == Script.OTHER
                || !alone && needed == LEVEL_SOME && !Character.isLetter(before) && !Character.isLetter(after)) {
            out.append(original);                                // only a pause, or left to the engine
            return;
        }
        String name = runLength > 1 || c == '…'
                ? (script == Script.LATIN || script.own >= 0 ? foreignName('…', script, levels) : arabicName('…'))
                : script == Script.LATIN || script.own >= 0 ? foreignName(c, script, levels) : script == Script.ARABIC ? arabicName(c) : null;
        if (name == null) {
            out.append(original);
            return;
        }
        if (needed == LEVEL_SOME) {
            appendName(out, name, after);                        // the name replaces the symbol
        } else {
            appendName(out, name, ' ');
            out.append(original);                                // the punctuation still pauses
        }
    }

    /**
     * Whether a star or a hash is a key to press among digits: "*100#", "*123*4#", "#31#", "*5", "1234#". Not "#45" (number 45),
     * "5*3" (times), nor stars on both sides of a number ("**5**"). A telephone number inside the code stands between marks,
     * outside the segment: {@code before} and {@code after} it.
     */
    private static boolean isDialled(String segment, int index, char before, char after) {
        int from = index;
        while (from > 0 && isKey(segment.charAt(from - 1))) {
            from--;
        }
        int to = index + 1;
        while (to < segment.length() && isKey(segment.charAt(to))) {
            to++;
        }
        boolean numberBefore = from == 0 && before == PhoneNumberHelper.MARK_END;
        boolean numberAfter = to == segment.length() && after == PhoneNumberHelper.MARK_START;
        String keys = (numberBefore ? "0" : "") + segment.substring(from, to) + (numberAfter ? "0" : "");
        char left = from > 0 ? segment.charAt(from - 1) : ' ';
        char right = to < segment.length() ? segment.charAt(to) : ' ';
        if (Character.isLetter(left) || Character.isLetter(right) || left == '_' || right == '_' || left == '.' || left == ','
                || right == '\uFE0F' || right == '\u20E3') {           // the emoji of a key
            return false;
        }
        if ("-/:.,\u066B\u066C\u060C".indexOf(right) >= 0 && to + 1 < segment.length() && Character.isDigit(segment.charAt(to + 1))) {
            return false;                          // a star before a date, a time or a price: "*2024-01-15"
        }
        char first = keys.charAt(0);
        char last = keys.charAt(keys.length() - 1);
        boolean digits = false;
        int signs = 0;
        for (int i = 0; i < keys.length(); i++) {
            boolean digit = Character.isDigit(keys.charAt(i));
            digits |= digit;
            signs += digit ? 0 : 1;
        }
        return digits && last != '*' && (last == '#' || first == '*' || first == '#' && signs > 1);
    }

    /** A 1 or a 2 before the next key in words, or the rules of counting would make two stars of "2*". */
    private static void sayOneOrTwo(StringBuilder out) {
        int n = out.length();
        if (n == 0 || n > 1 && Character.isDigit(out.charAt(n - 2))) {
            return;
        }
        int digit = Character.digit(out.charAt(n - 1), 10);
        if (digit == 1 || digit == 2) {
            out.setLength(n - 1);
            out.append(digit == 1 ? "وَاحِد" : "اثْنَان");
        }
    }

    private static boolean isKey(char c) {
        return c == '*' || c == '#' || c >= '0' && c <= '9' || c >= '\u0660' && c <= '\u0669';
    }

    /**
     * The language of a sign standing alone: that of the words on its two sides. The segment is text[start, end) with
     * some of its words already changed, so what is around it is put together again.
     */
    private static Script aroundIt(String segment, int index, int length, String text, int start, int end, Levels levels) {
        if (!levels.foreign) {
            return Script.ARABIC;                                // the Arabic voice reads it all
        }
        if (OWN.get() != null) {
            int own = ScriptVoices.around(segment, index, index + length, OWN.get().voices);
            if (own != 0) {
                return Script.ofOwn(own - ScriptVoices.CONTEXT);
            }
        }
        int script = start == 0 && end == text.length()
                ? SymbolNames.scriptAt(segment, index, index + length, levels.none)
                : SymbolNames.scriptAt(text.substring(0, start) + segment + text.substring(end), start + index,
                        start + index + length, levels.none);
        return script == BilingualSegmenter.SCRIPT_SECONDARY ? Script.LATIN : Script.ARABIC;
    }

    /** The script of a sign that is written against a word but belongs to more than that word; else as it was. */
    private static Script bySentence(Script script, char c, char before, char after, String segment, int index, String text,
                                     int start, int end, Levels levels) {
        String whole = start == 0 && end == text.length() ? segment : text.substring(0, start) + segment + text.substring(end);
        int at = start + index;
        int found = 0;
        if (BRACKETS_AND_QUOTES.indexOf(c) >= 0 && "\u2013\u2014-".indexOf(c) < 0) {
            found = SymbolNames.scriptOfPair(whole, at);
        } else if (SENTENCE_PUNCTUATION.indexOf(c) >= 0) {
            if (!Character.isLetterOrDigit(after)) {
                found = SymbolNames.scriptOfEnd(whole, at, levels.none);
            }
        } else if ("/\\_".indexOf(c) >= 0) {
            found = SymbolNames.scriptInWord(whole, at);         // a path or a file name: one language for all of its signs
        } else if (Character.isLetter(before) && Character.isLetter(after)) {
            Script left = scriptOf(String.valueOf(before));
            Script right = scriptOf(String.valueOf(after));
            if (left != right && left != Script.OTHER && right != Script.OTHER) {
                found = SymbolNames.scriptInWord(whole, at);
            }
        }
        return found == 0 ? script : found == BilingualSegmenter.SCRIPT_SECONDARY ? Script.LATIN : Script.ARABIC;
    }

    /** The name of a sign in the language of the voice that reads foreign text. */
    private static String foreignName(char c, Script script, Levels levels) {
        String name = SymbolNames.name(String.valueOf(c), script.own >= 0 ? OWN.get().languages[script.own] : levels.language);
        return name != null ? name : String.valueOf(c);
    }

    /** The script of the closest letter before {@code index} (else after it); the interface's when there is none. */
    private static Script nearestLetterScript(String segment, int index, String text, int start, int end, Levels levels) {
        for (int i = index - 1; i >= 0; i--) {
            if (Character.isLetter(segment.charAt(i))) {
                return scriptOf(String.valueOf(segment.charAt(i)));
            }
        }
        for (int i = index + 1; i < segment.length(); i++) {
            if (Character.isLetter(segment.charAt(i))) {
                return scriptOf(String.valueOf(segment.charAt(i)));
            }
        }
        return aroundIt(segment, index, 1, text, start, end, levels);
    }

    /** Symbols that belong to a number: 5 + 3, 10/12, 3.5, 1,000, 10:30, 2020-01-05, -5. */
    private static boolean isNumberPart(char c, String segment, int index, char before, char after) {
        if (SENTENCE_PUNCTUATION.indexOf(c) >= 0) {
            // 3.5, 1,000, 10:30 have no spaces; "10, 20" is a list and the comma is punctuation.
            if (Character.isDigit(before) && Character.isDigit(after)) {
                return true;
            }
        } else if (isBetweenDigits(segment, index)) {
            return true;
        }
        if (c == '_' && (Character.isDigit(before) || Character.isDigit(after))) {
            return true;
        }
        // A minus sign or decimal point directly before a number.
        return (c == '-' || c == '.' || c == '+') && Character.isDigit(after) && !Character.isLetterOrDigit(before);
    }

    private static final Pattern UNIT_BEFORE_RATE = Pattern.compile("[0-9\\u0660-\\u0669\\u06F0-\\u06F9][ \\u00A0]?[كمغت]\\.بت?$");

    private static final Pattern LATIN_UNIT_BEFORE_RATE = Pattern.compile(
            "[0-9][ \\u00A0]?(?:[kKMG]B|[KMG]b|kb|[kKMG]bit|[KMG]o|m)$");
    private static final Pattern ARABIC_UNIT_BEFORE_HOUR = Pattern.compile("[0-9\\u0660-\\u0669\\u06F0-\\u06F9][ \\u00A0]?كم$");
    private static final Pattern CYRILLIC_UNIT_BEFORE_RATE = Pattern.compile("[0-9][ \\u00A0]?(?:км|м|[КМГкмг]бит|[КМГ][Бб])$");
    private static final Pattern LATIN_UNIT_BEFORE_HOUR = Pattern.compile("[0-9][ \\u00A0]?km$");

    /**
     * The slash of a rate, read with its unit: "2 م.ب/ث" by the Arabic normalizer, "5 MB/s" and
     * "120 km/h" by the voice's own language.
     */
    private static boolean isUnitRate(char c, String segment, int index) {
        if (c != '/' || index + 1 >= segment.length()) {
            return false;
        }
        char next = segment.charAt(index + 1);
        if (next == 'ч' || next == 'с') {
            return (index + 2 == segment.length() || !Character.isLetterOrDigit(segment.charAt(index + 2)))
                    && CYRILLIC_UNIT_BEFORE_RATE.matcher(segment.substring(Math.max(0, index - 8), index)).find();
        }
        if (next != 'ث' && next != 'س' && next != 's' && next != 'h') {
            return false;
        }
        if (index + 2 < segment.length() && Character.isLetterOrDigit(segment.charAt(index + 2))) {
            return false;
        }
        String before = segment.substring(Math.max(0, index - 8), index);
        if (next == 'ث') {
            return UNIT_BEFORE_RATE.matcher(before).find();
        }
        if (next == 'س') {
            return ARABIC_UNIT_BEFORE_HOUR.matcher(before).find();      // 80 كم/س
        }
        return (next == 's' ? LATIN_UNIT_BEFORE_RATE : LATIN_UNIT_BEFORE_HOUR).matcher(before).find();
    }

    /** Hyphens and apostrophe-like marks inside a word (well-known, e-mail) are not punctuation. */
    private static boolean isWordInternal(char c, char before, char after) {
        return c == '-' && Character.isLetterOrDigit(before) && Character.isLetterOrDigit(after);
    }

    private static boolean isClosing(char c) {
        return ")]}»”".indexOf(c) >= 0 || SENTENCE_PUNCTUATION.indexOf(c) >= 0;
    }

    private static void appendName(StringBuilder out, String name, char next) {
        if (out.length() > 0 && !Character.isWhitespace(out.charAt(out.length() - 1))) {
            out.append(' ');
        }
        out.append(name);
        if (!Character.isWhitespace(next)) {
            out.append(' ');
        }
    }

    /** Digits on both sides, spaces allowed in between (5 + 3, 10/12, 3*4). */
    private static boolean isBetweenDigits(String s, int index) {
        int left = index - 1;
        while (left >= 0 && s.charAt(left) == ' ') {
            left--;
        }
        int right = index + 1;
        while (right < s.length() && (s.charAt(right) == ' ' || s.charAt(right) == s.charAt(index) && s.charAt(right) == '.')) {
            right++;
        }
        return left >= 0 && right < s.length() && Character.isDigit(s.charAt(left)) && Character.isDigit(s.charAt(right));
    }

    private enum Script {
        ARABIC(-1), LATIN(-1), CYRILLIC(-1), OTHER(-1),
        /** Letters with a voice of their own, by their place in {@link ScriptVoices#KEYS}. */
        OWN_0(0), OWN_1(1), OWN_2(2), OWN_3(3), OWN_4(4), OWN_5(5), OWN_6(6), OWN_7(7);

        final int own;

        Script(int own) {
            this.own = own;
        }

        static Script ofOwn(int k) {
            return values()[OWN_0.ordinal() + k];
        }
    }

    private static Script scriptOf(String word) {
        OwnVoices own = OWN.get();
        for (int i = 0; own != null && i < word.length(); i++) {
            int k = ScriptVoices.systemOf(word.charAt(i), own.voices);
            if (k >= 0 && own.voices[k] != null) {
                return Script.ofOwn(k);
            }
            if (Character.isLetter(word.charAt(i))) {
                break;
            }
        }
        for (int i = 0; i < word.length(); i++) {
            if (BilingualSegmenter.isOfSecondaryVoice(word.charAt(i))) {
                return Script.LATIN;                    // letters of its own that the secondary voice reads
            }
            if (Character.isLetter(word.charAt(i))) {
                break;
            }
        }
        if (android.os.Build.VERSION.SDK_INT < 24) {
            return scriptByBlock(word);                 // Character.UnicodeScript needs Android 7
        }
        for (int i = 0; i < word.length(); i++) {
            Character.UnicodeScript script = Character.UnicodeScript.of(word.codePointAt(i));
            if (script == Character.UnicodeScript.ARABIC) {
                return Script.ARABIC;
            }
            if (script == Character.UnicodeScript.LATIN) {
                return Script.LATIN;
            }
            if (script == Character.UnicodeScript.CYRILLIC) {
                return Script.CYRILLIC;
            }
            if (Character.isLetter(word.codePointAt(i))) {
                return Script.OTHER;
            }
        }
        return Script.OTHER;
    }

    private static Script scriptByBlock(String word) {
        for (int i = 0; i < word.length(); i++) {
            int cp = word.codePointAt(i);
            Character.UnicodeBlock block = Character.UnicodeBlock.of(cp);
            if (block == Character.UnicodeBlock.ARABIC || block == Character.UnicodeBlock.ARABIC_SUPPLEMENT
                    || block == Character.UnicodeBlock.ARABIC_PRESENTATION_FORMS_A
                    || block == Character.UnicodeBlock.ARABIC_PRESENTATION_FORMS_B) {
                return Script.ARABIC;
            }
            if (Character.isLetter(cp) && (block == Character.UnicodeBlock.BASIC_LATIN
                    || block == Character.UnicodeBlock.LATIN_1_SUPPLEMENT || block == Character.UnicodeBlock.LATIN_EXTENDED_A
                    || block == Character.UnicodeBlock.LATIN_EXTENDED_B
                    || block == Character.UnicodeBlock.LATIN_EXTENDED_ADDITIONAL)) {
                return Script.LATIN;
            }
            if (block == Character.UnicodeBlock.CYRILLIC || block == Character.UnicodeBlock.CYRILLIC_SUPPLEMENTARY) {
                return Script.CYRILLIC;
            }
            if (Character.isLetter(cp)) {
                return Script.OTHER;
            }
        }
        return Script.OTHER;
    }

    private static String mentionWord(Script script, Levels levels) {
        if (script.own >= 0) {
            return foreignName('@', script, levels);
        }
        switch (script) {
            case ARABIC: return "آت";
            case LATIN: return foreignName('@', script, levels);
            case CYRILLIC: return "собака";
            default: return null;
        }
    }

    private static String hashtagWord(Script script, Levels levels) {
        if (script.own >= 0) {
            return SymbolNames.name("hashtag", OWN.get().languages[script.own]);
        }
        switch (script) {
            case ARABIC: return "هاشتاغ";
            case LATIN: return SymbolNames.name("hashtag", levels.language);
            case CYRILLIC: return "хэштег";
            default: return null;
        }
    }

    /** The name the default dictionary gives the symbol (the same one heard when typing it), else ours. */
    private static String arabicName(char c) {
        try {
            String name = DictionaryManager.getSymbols().get(String.valueOf(c));
            if (name != null && !name.trim().isEmpty()) {
                return name.trim();
            }
        } catch (Throwable ignored) {
        }
        switch (c) {
            case '#': return "مُرَبَّع";
            case '@': return "آت";
            case '&': return "عَلَامَةُ الْعَطْف";
            case '*': return "نَجْمَة";
            case '+': return "زَائِد";
            case '=': return "يُسَاوِي";
            case '~': return "عَلَامَةُ التَّقْرِيب";
            case '|': return "خَطٌّ عَمُودِيّ";
            case '^': return "عَلَامَةُ الْأُسّ";
            case '\\': return "شَرْطَةٌ مَائِلَةٌ عَكْسِيَّة";
            case '/': return "شَرْطَةٌ مَائِلَة";
            case '<': return "أَصْغَرُ مِنْ";
            case '>': return "أَكْبَرُ مِنْ";
            case '_': return "شَرْطَةٌ سُفْلِيَّة";
            case '(': return "قَوْسٌ مَفْتُوح";
            case ')': return "قَوْسٌ مُغْلَق";
            case '[': return "قَوْسٌ مَعْقُوفٌ مَفْتُوح";
            case ']': return "قَوْسٌ مَعْقُوفٌ مُغْلَق";
            case '{': return "حَاصِرَةٌ مَفْتُوحَة";
            case '}': return "حَاصِرَةٌ مُغْلَقَة";
            case '"': return "عَلَامَةُ تَنْصِيص";
            case '«': case '“': case '„': return "فَتْحُ تَنْصِيص";
            case '»': case '”': return "إِغْلَاقُ تَنْصِيص";
            case '-': return "شَرْطَة";
            case '–': return "شَرْطَةٌ قَصِيرَة";
            case '—': return "شَرْطَةٌ طَوِيلَة";
            case '.': return "نُقْطَة";
            case ',': case '،': return "فَاصِلَة";
            case '?': case '؟': return "عَلَامَةُ اسْتِفْهَام";
            case '!': return "عَلَامَةُ تَعَجُّب";
            case ':': return "نُقْطَتَان";
            case ';': case '؛': return "فَاصِلَةٌ مَنْقُوطَة";
            case '…': return "عَلَامَةُ الْحَذْف";
            default: return String.valueOf(c);
        }
    }
}
