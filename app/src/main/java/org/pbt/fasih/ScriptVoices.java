package org.pbt.fasih;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The voices chosen for writing systems that neither the main voice nor the secondary one reads: Cyrillic, Devanagari,
 * Korean, Japanese, Georgian, Greek, Sinhala, Chinese, Hebrew, and the others of {@link BilingualSegmenter#BLOCKS}. With such a voice installed its letters are read by it; without one (or with
 * "none") they are announced as text in another language, as always. A writing system has no choice of its own while the
 * secondary voice reads it.
 *
 * <p>There is always one voice, by name: the first one installed. A later one does not take its place; when it is deleted
 * another of the same letters does.
 */
final class ScriptVoices {
    /** The writing systems, by the language that stands for each in {@link BilingualSegmenter#isOfScript}. */
    private static final String[] SYSTEMS;
    /** Where the choice for each is kept. */
    static final String[] KEYS;
    private static final String[] OWN_KEYS = {"voice_for_cyrillic", "voice_for_devanagari", "voice_for_korean", "voice_for_japanese",
            "voice_for_georgian", "voice_for_greek", "voice_for_sinhala", "voice_for_chinese", "voice_for_hebrew"};

    static {
        String[] own = {"ru", "hi", "ko", "ja", "ka", "el", "si", "zh", "he"};
        int more = BilingualSegmenter.BLOCKS.length;
        SYSTEMS = java.util.Arrays.copyOf(own, own.length + more);
        KEYS = java.util.Arrays.copyOf(OWN_KEYS, own.length + more);
        for (int i = 0; i < more; i++) {
            SYSTEMS[own.length + i] = BilingualSegmenter.BLOCKS[i][0];
            KEYS[own.length + i] = "voice_for_script_" + BilingualSegmenter.BLOCKS[i][0];
        }
    }

    /** The language that stands for writing system {@code k}. */
    static String system(int k) {
        return SYSTEMS[k];
    }

    private static final int JAPANESE = 3;
    private static final int GREEK = 5;
    private static final int CHINESE = 7;
    /** Stored when the person wants no voice to read a writing system. */
    static final String NONE = "none";
    /** The context script of a text without letters that follows writing system k: this plus k. */
    static final int CONTEXT = 16;

    private static final String AUTO = "context_auto";

    private ScriptVoices() {
    }

    // Which letters, which languages

    /** The writing system of a letter, or -1. */
    static int systemOf(char c) {
        if (c < '\u0370' || c >= '\u0600' && c < '\u0900') {      // Latin, and the letters of Arabic
            return -1;
        }
        for (int k = 0; k < SYSTEMS.length; k++) {
            if (BilingualSegmenter.isOfScript(SYSTEMS[k], c)) {
                return k;
            }
        }
        return -1;
    }

    /** The writing system whose voice reads a letter: the characters that Chinese and Japanese share are Chinese without a Japanese voice. */
    static int systemOf(char c, String[] voices) {
        int k = systemOf(c);
        return k == JAPANESE && voices[JAPANESE] == null && BilingualSegmenter.isHan(c) ? CHINESE : k;
    }

    /** The voices for one text: where both are there, one without a Japanese syllable is Chinese. */
    private static String[] forText(String text, String[] voices) {
        if (voices[JAPANESE] == null || voices[CHINESE] == null && !BilingualSegmenter.secondaryReads("zh")) {
            return voices;
        }
        boolean japanese = false;
        for (int i = 0; i < text.length() && !japanese; i++) {
            char c = text.charAt(i);
            japanese = c >= '\u3041' && c <= '\u30FF' || c >= '\uFF66' && c <= '\uFF9F';
        }
        String[] out = voices.clone();
        out[japanese ? CHINESE : JAPANESE] = null;
        return out;
    }

    /** The writing system of a language folder ("Russian", "Hindi"), or -1 for one in Arabic or Latin letters. */
    static int systemOfLanguage(String language) {
        String code = language == null ? "" : BilingualSegmenter.scriptCode(language);
        for (int k = 0; k < SYSTEMS.length; k++) {
            if (SYSTEMS[k].equals(code)) {
                return k;
            }
        }
        return -1;
    }

    /** Whether a voice's language code is one of these writing systems. */
    static boolean isCode(String code) {
        for (String system : SYSTEMS) {
            if (system.equals(code)) {
                return true;
            }
        }
        return false;
    }

    /** True when {@code text} has a letter of one of the writing systems; nothing else here costs anything without one. */
    static boolean present(String text) {
        if (text != null) {
            for (int i = 0; i < text.length(); i++) {
                if (text.charAt(i) >= '\u0370' && systemOf(text.charAt(i)) >= 0) {
                    return true;
                }
            }
        }
        return false;
    }

    // The voices

    /** The installed voices that read writing system {@code k}. */
    static List<VoiceCatalog.InstalledVoice> installed(Context context, int k) {
        List<VoiceCatalog.InstalledVoice> out = new ArrayList<>();
        for (VoiceCatalog.InstalledVoice voice : VoiceCatalog.getInstalledSecondaryVoices(context)) {
            if (systemOfLanguage(voice.langDirName) == k) {
                out.add(voice);
            }
        }
        return out;
    }

    /** The voice taken when none was chosen: a Russian one for the Cyrillic letters, else the first. */
    private static String first(List<VoiceCatalog.InstalledVoice> voices) {
        for (VoiceCatalog.InstalledVoice voice : voices) {
            if ("russian".equals(voice.langDirName.toLowerCase(Locale.ROOT))) {
                return voice.engineName;
            }
        }
        return voices.get(0).engineName;
    }

    /** The voice of writing system {@code k}; null without an installed one, or when the person wants none. */
    static String chosen(Context context, int k) {
        List<VoiceCatalog.InstalledVoice> voices = installed(context, k);
        if (voices.isEmpty()) {
            return null;
        }
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        String saved = prefs.getString(KEYS[k], null);
        if (NONE.equals(saved)) {
            return null;
        }
        if (saved != null) {
            for (VoiceCatalog.InstalledVoice voice : voices) {
                if (voice.engineName.equalsIgnoreCase(saved) || voice.folderId.equalsIgnoreCase(saved)) {
                    return voice.engineName;
                }
            }
            return first(voices);                           // missing for now (an update, a backup): the choice is kept
        }
        String voice = first(voices);
        prefs.edit().putString(KEYS[k], voice).apply();     // from now on it is the one, whatever is installed later
        return voice;
    }

    /** After an installation: the first voice of a writing system becomes the one that reads it. */
    static void settle(Context context) {
        SymbolNames.forget();
        if (context == null) {
            return;
        }
        try {
            for (int k = 0; k < KEYS.length; k++) {
                chosen(context, k);
            }
        } catch (Throwable ignored) {
        }
    }

    /** After {@code deleted} is gone: another voice of the same letters takes its place, if there is one. */
    static void afterDelete(Context context, String deleted) {
        SymbolNames.forget();
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        for (int k = 0; k < KEYS.length; k++) {
            String saved = prefs.getString(KEYS[k], null);
            if (saved == null || deleted == null || !saved.equalsIgnoreCase(deleted)) {
                continue;
            }
            List<VoiceCatalog.InstalledVoice> left = new ArrayList<>();
            for (VoiceCatalog.InstalledVoice voice : installed(context, k)) {
                if (!voice.engineName.equalsIgnoreCase(deleted)) {
                    left.add(voice);
                }
            }
            if (left.isEmpty()) {
                prefs.edit().remove(KEYS[k]).apply();
            } else {
                prefs.edit().putString(KEYS[k], first(left)).apply();
            }
        }
    }

    /** True when the person can choose a voice for {@code k}: one is installed, and the secondary voice does not read it. */
    static boolean canChoose(Context context, int k) {
        return BilingualHelper.isBilingual(context) && !installed(context, k).isEmpty() && k != ofSecondary(context);
    }

    /** The writing system that the secondary voice reads, or -1. */
    private static int ofSecondary(Context context) {
        if (VoiceCatalog.isBilingualVoice(context, VoiceSelectorHelper.resolveVoice(context, null))) {
            return -1;                                      // the main voice reads English itself: the secondary is not used
        }
        return systemOfLanguage(LatinTextNormalizer.languageOfVoice(context, VoiceSelectorHelper.resolveSecondaryVoice(context)));
    }

    /** The voice of every writing system (null for one without), or null when there is none at all. */
    static String[] voices(Context context) {
        if (context == null) {
            return null;
        }
        try {
            if (!BilingualHelper.isBilingual(context) || VoiceSelectorHelper.requestReadsAll()) {
                return null;
            }
            String[] out = null;
            int secondary = -2;
            for (int k = 0; k < KEYS.length; k++) {
                String voice = chosen(context, k);
                if (voice == null) {
                    continue;
                }
                if (secondary == -2) {
                    secondary = ofSecondary(context);
                }
                if (k != secondary && !(k == CHINESE && secondary == JAPANESE)) {
                    out = out == null ? new String[KEYS.length] : out;
                    out[k] = voice;
                }
            }
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    /** The voices chosen for writing systems, for what must know every voice in use. */
    static List<String> inUse(Context context) {
        List<String> out = new ArrayList<>();
        String[] voices = voices(context);
        for (int k = 0; voices != null && k < voices.length; k++) {
            if (voices[k] != null) {
                out.add(voices[k]);
            }
        }
        return out;
    }

    // Whose is a letter, a sign

    /** 0 for what is no letter, the script of an Arabic or a Latin one, CONTEXT + k for one with a voice, -1 for others. */
    private static int scriptOf(char c, String[] voices) {
        if (BilingualSegmenter.isArabicChar(c)) {
            return BilingualSegmenter.SCRIPT_ARABIC;
        }
        int k = systemOf(c, voices);
        if (k >= 0 && voices[k] != null) {
            return CONTEXT + k;
        }
        return BilingualSegmenter.isLatinLetter(c) ? BilingualSegmenter.SCRIPT_SECONDARY : Character.isLetter(c) ? -1 : 0;
    }

    /** The script of the first letter of {@code text} (0: none), as {@link BilingualSegmenter#firstLetterScript} with these voices. */
    static int firstScript(String text, String[] voices) {
        voices = forText(text, voices);
        for (int i = 0; i < text.length(); i++) {
            int script = scriptOf(text.charAt(i), voices);
            if (script > 0) {
                return script;
            }
        }
        return 0;
    }

    static int lastScript(String text, String[] voices) {
        voices = forText(text, voices);
        for (int i = text.length() - 1; i >= 0; i--) {
            int script = scriptOf(text.charAt(i), voices);
            if (script > 0) {
                return script;
            }
        }
        return 0;
    }

    /**
     * CONTEXT + k when what stands at [start, end) is among words of writing system k: on both of its sides, or on the only
     * side of its line that has words; 0 otherwise.
     */
    static int around(String text, int start, int end, String[] voices) {
        int from = text.lastIndexOf('\n', start - 1) + 1;
        int to = text.indexOf('\n', end);
        int left = lastScript(text.substring(from, start), voices);
        int right = firstScript(text.substring(end, to < 0 ? text.length() : to), voices);
        int script = left == right || right == 0 ? left : left == 0 ? right : 0;
        if (left == 0 && right == 0) {
            script = lastScript(text.substring(0, from), voices);
        }
        return script >= CONTEXT ? script : 0;
    }

    // The text

    /** Letters that look the same in Latin: a word of both is a Latin one written with a few of these. */
    private static final String LOOK_ALIKE = "АВЕКМНОРСТХУаеорсухіІјЈѕЅ";
    private static final String OPENING = "([{\u00AB\u201C\u201E\u300C\u300E\"'";

    /**
     * Every run of letters that a chosen voice reads, with its numbers, signs and emoji, becomes one placeholder that
     * carries it to that voice; the rest of the text goes on as before. A text without letters after such a run goes with it.
     */
    static String route(Context context, String text) {
        if (text == null) {
            return null;
        }
        int around = BilingualSegmenter.getContextScript();
        boolean letters = present(text);
        if (!letters && around < CONTEXT) {
            return text;
        }
        String[] voices = voices(context);
        if (voices == null) {
            return text;
        }
        voices = letters ? forText(text, voices) : voices;
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        final boolean hasEmoji = EmojiPipelineHelper.hasEmoji(text);
        final String emojiVoice = hasEmoji ? EmojiPipelineHelper.voice(context) : AUTO;
        // emoji go with the text around them when its voice is theirs, or when they have none
        boolean anyEmoji = prefs.getBoolean(DictionaryManager.PREF_READ_EMOJIS, true)
                && !(hasEmoji && EmojiPipelineHelper.inMainVoice(context));
        if (!letters) {
            int k = around - CONTEXT;
            if (k >= voices.length || voices[k] == null || text.trim().isEmpty()
                    || hasEmoji && !(anyEmoji && (AUTO.equalsIgnoreCase(emojiVoice) || emojiVoice.equalsIgnoreCase(voices[k])))) {
                return text;
            }
            for (int i = 0; i < text.length(); i++) {
                if (stops(text.charAt(i), voices, k)) {
                    return text;
                }
            }
            return slot(text, voices[k]);
        }
        // a voice chosen for numbers takes them, whatever the language around them; its own sentences stay whole
        final boolean free = !BilingualHelper.numbersHaveVoice(context);
        final String numbers = free ? null : VoiceCatalog.resolveEngineVoiceName(context, prefs.getString("voice_for_numbers", AUTO));
        StringBuilder out = new StringBuilder(text.length());
        int done = 0;
        for (int i = 0; i < text.length(); i++) {
            int k = systemOf(text.charAt(i), voices);
            if (k < 0 || voices[k] == null || isDisguisedLatin(text, i, k)) {
                continue;
            }
            final boolean emoji = anyEmoji && (AUTO.equalsIgnoreCase(emojiVoice) || emojiVoice.equalsIgnoreCase(voices[k]));
            final boolean digits = free || voices[k].equalsIgnoreCase(numbers) && !BilingualSegmenter.hasArabic(text);
            int from = digits ? numberBefore(text, i, done) : i;
            int end = i;
            while (end < text.length()) {
                char c = text.charAt(end);
                int run = EmojiPipelineHelper.findEmojiRunEnd(text, end);
                if (run > end) {
                    if (!emoji) {
                        break;
                    }
                    end = run;
                    continue;
                }
                if (c == '&') {
                    int entity = entityEnd(text, end);      // &amp; of an SSML text
                    if (entity > end) {
                        end = entity;
                        continue;
                    }
                }
                if (stops(c, voices, k) || !digits && BilingualSegmenter.isDigit(c) || c == '\u0964' && k != 1 && k <= CHINESE + 1) {
                    break;
                }
                if (systemOf(c, voices) == k && isDisguisedLatin(text, end, k)) {
                    break;
                }
                end++;
            }
            end = numberOfArabicWord(text, i, end);
            // what opens the words after it is theirs
            while (end < text.length() && end > i + 1
                    && (Character.isWhitespace(text.charAt(end - 1)) || OPENING.indexOf(text.charAt(end - 1)) >= 0)) {
                end--;
            }
            out.append(text, done, from).append(slot(text.substring(from, end), voices[k]));
            done = end;
            i = end - 1;
        }
        return done == 0 ? text : out.append(text, done, text.length()).toString();
    }

    /** «Россия 500 دولار»: a number at the end of a run, just before an Arabic word, counts that word. */
    private static int numberOfArabicWord(String text, int from, int end) {
        if (end >= text.length() || !BilingualSegmenter.isArabicChar(text.charAt(end))) {
            return end;
        }
        int i = end;
        while (i > from && Character.isWhitespace(text.charAt(i - 1))) {
            i--;
        }
        int digits = i;
        while (i > from && (BilingualSegmenter.isDigit(text.charAt(i - 1)) || ".,\u066B".indexOf(text.charAt(i - 1)) >= 0)) {
            i--;
        }
        return i < digits && digits < end && i > from && Character.isWhitespace(text.charAt(i - 1)) ? i : end;
    }

    /**
     * "20 °C" in a text that is all in such letters: the C is no Latin word there. Written as the one sign it is until the
     * voice's language says it ({@link #degreesSaid}).
     */
    static String degrees(String text) {
        if (text.indexOf('\u00B0') < 0 || BilingualSegmenter.hasArabic(text)
                || BilingualSegmenter.hasLatin(text.replace("\u00B0C", "").replace("\u00B0F", ""))) {
            return text;
        }
        return text.replace("\u00B0C", "\u2103").replace("\u00B0F", "\u2109");
    }

    static String degreesSaid(String text, String language) {
        if (text.indexOf('\u2103') < 0 && text.indexOf('\u2109') < 0) {
            return text;
        }
        String code = SymbolNames.code(language);
        String[] said = code.equals("ru") ? new String[]{" градусов Цельсия", " градусов Фаренгейта"}
                : code.equals("uk") ? new String[]{" градусів Цельсія", " градусів Фаренгейта"}
                : code.equals("be") ? new String[]{" градусаў Цэльсія", " градусаў Фарэнгейта"}
                : new String[]{"\u00B0C", "\u00B0F"};
        return text.replaceAll("\\s*\u2103", said[0]).replaceAll("\\s*\u2109", said[1]);
    }

    private static int entityEnd(String text, int at) {
        int i = at + 1;
        while (i < text.length() && i - at < 8 && (Character.isLetterOrDigit(text.charAt(i)) || text.charAt(i) == '#')) {
            i++;
        }
        return i > at + 1 && i < text.length() && text.charAt(i) == ';' ? i + 1 : at;
    }

    private static String slot(String text, String voice) {
        return String.valueOf(NumberRoutingHelper.allocateScriptSlot(text, voice));
    }

    /** Whether {@code c} ends a run of writing system {@code k}: a letter of another, or a placeholder. */
    private static boolean stops(char c, String[] voices, int k) {
        if (c >= '\uE000' && c <= '\uF8FF' || c == '<' || c == '>') {
            return true;
        }
        int system = systemOf(c, voices);
        if (system >= 0) {
            return system != k;
        }
        return Character.isLetter(c) || BilingualSegmenter.isArabicChar(c) && !BilingualSegmenter.isDigit(c)
                && c != '\u060C' && c != '\u061B' && c != '\u061F' && c != '\u066A' && c != '\u066B';
    }

    /** A Greek letter alone in a text without Greek words is a sign: π, μ, Ω. */
    private static boolean hasGreekWord(String text) {
        for (int i = 1; i < text.length(); i++) {
            if (text.charAt(i) >= '\u0370' && systemOf(text.charAt(i)) == GREEK && systemOf(text.charAt(i - 1)) == GREEK) {
                return true;
            }
        }
        return false;
    }

    /** "Неllо": a Latin word with a few letters from the wrong keyboard is still a Latin word. */
    private static boolean isDisguisedLatin(String text, int at, int k) {
        if (k == GREEK) {
            return !hasGreekWord(text);
        }
        if (k != 0) {
            return false;
        }
        int from = at;
        while (from > 0 && Character.isLetter(text.charAt(from - 1))) {
            from--;
        }
        boolean latin = false;
        for (int i = from; i < text.length() && Character.isLetter(text.charAt(i)); i++) {
            char c = text.charAt(i);
            if (c < '\u0250') {
                latin = true;
            } else if (LOOK_ALIKE.indexOf(c) < 0) {
                return false;
            }
        }
        return latin;
    }

    /**
     * Where a number just before {@code at} begins ("5 яблок", "1 000 рублей"), or {@code at}. After a Latin word the
     * number is that word's ("iPhone 15 для мамы").
     */
    private static int numberBefore(String text, int at, int floor) {
        final boolean arabic = BilingualSegmenter.hasArabic(text);
        for (int i = at - 1; i >= floor; i--) {
            if (BilingualSegmenter.isLatinLetter(text.charAt(i))) {
                return at;
            }
            if (Character.isLetter(text.charAt(i)) || text.charAt(i) == '\n') {
                break;
            }
        }
        int i = at;
        while (i > floor && " \t-/:.)\u00A0".indexOf(text.charAt(i - 1)) >= 0) {
            i--;
        }
        if (i == floor || !BilingualSegmenter.isDigit(text.charAt(i - 1))) {
            return at;
        }
        while (i > floor && (BilingualSegmenter.isDigit(text.charAt(i - 1))
                || i - 1 > floor && (arabic ? ".,:/\u066B-" : ".,:/\u066B- \u00A0").indexOf(text.charAt(i - 1)) >= 0 && BilingualSegmenter.isDigit(text.charAt(i - 2)))) {
            i--;
        }
        return i > floor && Character.isLetter(text.charAt(i - 1)) ? at : i;
    }
}
