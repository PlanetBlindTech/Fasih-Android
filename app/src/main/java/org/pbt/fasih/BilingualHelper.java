package org.pbt.fasih;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bilingual reading: Arabic text goes to the Arabic voice, Latin text to the
 * secondary voice. {@link #processMixed} prepares a chunk (diacritization,
 * numbers, emoji) and {@link #synthesize} speaks it segment by segment, each
 * with its own voice and parameters.
 */
public final class BilingualHelper {
    private static final String TAG = "ArabicTTS.Bilingual";
    private static final String AUTO = "context_auto";

    /** A vowel typed before the shadda; the engine expects the shadda first. */
    private static final Pattern PAT_VOWEL_BEFORE_SHADDA = Pattern.compile("([\\u064B-\\u0650\\u0652]+)\\u0651");
    /** Tanween fath with the alif maqsura it is written on (either order), at the end of a word. */
    private static final Pattern ZAYD_TANWEEN_MAQSURA = Pattern.compile(
            "(?:\u064B\u0649|\u0649\u064B)(?![\u0621-\u064A\u0671\u064B-\u0652\u0670])");
    /**
     * A ta marbuta without a vowel before a pause (punctuation or the end of the text), not after
     * an alif or alif madda ("حياة", "مرآة" already end in a long a). Group 1 is the letter or mark before it.
     */
    private static final Pattern ZAYD_PAUSAL_TA_MARBUTA = Pattern.compile(
            "([\\u0621\\u0623-\\u0626\\u0628\\u062A-\\u064A\\u0651])\\u064E?\u0629\\u0652?(?![\\u064B-\\u0652\\u0670])"
                    + "(?=[\"'»”)\\]}]*\\s*(?:[.!?؟،,؛;:…\\n]|$))");
    private static final Pattern PAT_DUP_DIAC = Pattern.compile("([\\u064B-\\u0652])\\1+");
    private static final Pattern PAT_INVISIBLE_TTS =
            Pattern.compile("[\\u00AD\\u061C\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF]+");

    /** Rate and pitch of the current request, used by the secondary voice. */
    public static double lastRequestRate = 1.0;
    /** The speed the main voice of the request really speaks at (the app's own speed and its doubling included). */
    static volatile double lastSpokenRate = 1.0;
    public static double lastRequestPitch = 1.0;
    /** The volume asked for by the request being spoken (for voices with their own settings). */
    public static volatile double lastRequestVolume = 1.0;

    private BilingualHelper() {
    }

    public static boolean hasArabic(String text) {
        if (text == null) {
            return false;
        }
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c >= '؀' && c <= 'ۿ') {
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
            if (BilingualSegmenter.isLatinLetter(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasDigit(String text) {
        if (text == null) {
            return false;
        }
        int len = text.length();
        for (int i = 0; i < len; i++) {
            if (BilingualSegmenter.isDigit(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasEmoji(String text) {
        return EmojiPipelineHelper.hasEmoji(text);
    }

    public static boolean hasDigitOrEmoji(String text) {
        return text != null && (hasDigit(text) || hasEmoji(text));
    }

    public static boolean isArabicVoice(Context context, String voice) {
        return VoiceCatalog.isArabicVoice(context, voice);
    }

    public static boolean isArabicVoice(String voice) {
        return isArabicVoice(null, voice);
    }

    public static boolean isBilingual(Context context) {
        if (context == null) {
            return true;
        }
        try {
            return PreferenceManager.getDefaultSharedPreferences(context).getBoolean("use_bilingual", true);
        } catch (Throwable t) {
            return true;
        }
    }

    /** True when a voice was chosen for numbers, whatever its language: it gets them as digits. */
    static boolean numbersHaveVoice(Context context) {
        if (context == null) {
            return false;
        }
        try {
            String chosen = PreferenceManager.getDefaultSharedPreferences(context).getString("voice_for_numbers", AUTO);
            return chosen != null && !chosen.trim().isEmpty() && !AUTO.equalsIgnoreCase(chosen.trim());
        } catch (Throwable t) {
            return false;
        }
    }

    /** True when numbers are routed to a non-Arabic voice. */
    public static boolean shouldKeepDigitsForSecondary(Context context) {
        if (context == null || !isBilingual(context)) {
            return false;
        }
        String numberVoice = PreferenceManager.getDefaultSharedPreferences(context).getString("voice_for_numbers", AUTO);
        if (numberVoice == null || numberVoice.isEmpty()) {
            return false;
        }
        try {
            if (!AUTO.equalsIgnoreCase(numberVoice)) {
                return !isArabicVoice(context, numberVoice);
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * Parameters for the secondary voice: its own rate, pitch and volume when
     * "separate secondary settings" is on, otherwise the primary parameters.
     */
    public static SynthesisParameters getSecondaryParameters(Context context, SynthesisParameters primary) {
        if (primary == null) {
            return null;
        }
        if (context == null || ConvertSettings.active() != null) {
            return primary;
        }
        SharedPreferences prefs;
        try {
            prefs = PreferenceManager.getDefaultSharedPreferences(context);
            if (!prefs.getBoolean("separate_secondary_settings", false)) {
                return primary;
            }
        } catch (Throwable t) {
            return primary;
        }
        SynthesisParameters params = new SynthesisParameters();
        double rate;
        double pitch;
        if (prefs.getBoolean("sec_allow_screen_reader_rate_pitch", true)) {
            rate = lastRequestRate;
            pitch = lastRequestPitch;
        } else {
            // Slider 0..100 → 0.5..1.5
            rate = (prefs.getInt("sec_speech_rate", 50) + 50) / 100.0;
            if (prefs.getBoolean("sec_rate_boost", false)) {
                rate *= VoiceSettings.RATE_BOOST_FACTOR;
            }
            pitch = (prefs.getInt("sec_speech_pitch", 50) + 50) / 100.0;
        }
        params.setRate(clamp(rate, 0.2, 8.0));
        params.setPitch(clamp(pitch, 0.3, 2.5));
        params.setVolume(clamp(prefs.getInt("sec_speech_volume", 100) / 100.0, 0.0, 4.0));
        params.setSSMLMode(primary.getSSMLMode());
        params.setVoiceProfile(VoiceSelectorHelper.resolveSecondaryVoice(context));
        return params;
    }

    private static double clamp(double value, double min, double max) {
        if (value < min) {
            value = min;
        }
        if (value > max) {
            value = max;
        }
        return value;
    }

    /** No voice but the Arabic one reads the Latin letters: none other is there, or an app asked for it by name. */
    private static boolean onlyArabicVoice(RHVoiceService service) {
        try {
            String voice = VoiceSelectorHelper.resolveVoice(service, null);
            if (!isArabicVoice(service, voice) || VoiceCatalog.isBilingualVoice(service, voice)) {
                return false;
            }
            String other = VoiceSelectorHelper.resolveSecondaryVoice(service);
            return VoiceSelectorHelper.requestReadsAll() || other == null || other.isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Prepares a chunk of mixed text: Arabic parts are normalized and
     * diacritized, Latin parts keep their characters (protected from the
     * Arabic preprocessing), and numbers follow the number-voice setting.
     */
    public static String processMixed(RHVoiceService service, String text) {
        VoiceCustomizationHelper.syncSettings(service);
        if (text == null || text.trim().isEmpty()) {
            return text;
        }
        String prepared = FasihPrepHelper.separateAbd(
                ArabicTextNormalizer.normalizePresentationForms(
                        UserDictEngine.prepareForPreprocessing(
                                UserDictEngine.cleanBeforeDictionaries(
                                        KeyboardDiacriticHelper.expandInSsmlOrContext(text)))));
        // letters with a voice of their own (Russian text beside an English secondary voice) go to it as they are
        prepared = ScriptVoices.route(service, prepared);
        if (service != null && !hasArabic(prepared) && (hasLatin(prepared) || SymbolNames.foreignContext(service))
                && SymbolNames.foreignIsRead(service)) {
            // letters that no voice here reads are announced in the language of the text
            prepared = AddonText.announceOther(prepared, SymbolNames.name(SymbolNames.OTHER_LANGUAGE, SymbolNames.foreignLanguage(service)));
        }
        // °C and currency codes in Arabic text, before the Latin letters go to the other voice
        prepared = AddonNumbers.preLatin(prepared);
        if (service != null && hasLatin(prepared) && onlyArabicVoice(service) && !numbersHaveVoice(service)) {
            prepared = AddonNumbers.arabicDayPart(prepared);
        }
        boolean digitsForSecondary = shouldKeepDigitsForSecondary(service);

        boolean diacritize = true;
        boolean pausalEnding = true;
        if (service != null) {
            try {
                VoiceSelectorHelper.resolveSecondaryVoice(service);      // whose letters are they: see BilingualSegmenter
                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(service);
                diacritize = prefs.getBoolean("diacritize_arabic", true);
                pausalEnding = PronunciationRules.on(PronunciationRules.PAUSE_SUKOON);
            } catch (Throwable ignored) {
            }
        }

        String numberVoice = AUTO;
        if (service != null && isBilingual(service)) {
            try {
                String chosen = PreferenceManager.getDefaultSharedPreferences(service).getString("voice_for_numbers", AUTO);
                if (chosen != null && !chosen.trim().isEmpty() && !AUTO.equalsIgnoreCase(chosen.trim())) {
                    String resolved = VoiceCatalog.resolveEngineVoiceName(service, chosen.trim());
                    if (resolved != null && !resolved.isEmpty()) {
                        numberVoice = resolved;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (!AUTO.equalsIgnoreCase(numberVoice)) {
            prepared = AddonNumbers.codesApart(AddonNumbers.dashChains(prepared));
            prepared = NumberRoutingHelper.routeNumbers(service, prepared, numberVoice,
                    isArabicVoice(service, numberVoice), diacritize, pausalEnding);
        }

        if (!hasArabic(prepared)) {
            if (UserDictEngine.containsUserPlaceholder(prepared) || digitsForSecondary
                    || NumberRoutingHelper.hasAnySlot(prepared)) {
                return prepared;
            }
            if (!hasDigit(prepared) || hasLatin(prepared) || hasEmoji(prepared)) {
                return EmojiPipelineHelper.processStandaloneEmojiInMixed(service, prepared, diacritize, pausalEnding);
            }
            // Only digits and symbols. Around Latin text (or on a phone whose language is not Arabic)
            // they stay digits for the secondary voice; Arabic-Indic digits are always Arabic.
            if (BilingualSegmenter.getContextScript() == BilingualSegmenter.SCRIPT_SECONDARY
                    && isBilingual(service) && !hasArabicIndicDigit(prepared)) {
                return prepared;
            }
            // Otherwise read the numbers in Arabic.
            String normalized = ArabicTextNormalizer.normalize(prepared, false);
            if (!hasArabic(normalized)) {
                return prepared;
            }
            // the number words go through the Arabic core like any Arabic text, as in the add-on
            return FasihPrepHelper.arabicCore(service, normalized, diacritize, pausalEnding, true);
        }

        List<String> protectedLatin = new ArrayList<>();
        String guarded = FasihPrepHelper.protectLatin(prepared, digitsForSecondary ? "secondary" : "auto", protectedLatin);
        List<BilingualSegmenter.Segment> segments = BilingualSegmenter.split(service, guarded, "Zayd");
        if (segments == null || segments.isEmpty()) {
            return FasihPrepHelper.unprotectLatin(guarded, protectedLatin);
        }
        StringBuilder sb = new StringBuilder(guarded.length() + 16);
        int count = segments.size();
        String[] numbers = numbersInContext(segments);
        for (int i = 0; i < count; i++) {
            BilingualSegmenter.Segment segment = segments.get(i);
            String piece = numbers[i] != null ? numbers[i] : segment.text;
            boolean numberSlot = piece != null && piece.length() == 1 && NumberRoutingHelper.isSlotChar(piece.charAt(0));
            if (!numberSlot) {
                if (segment.isArabic && EmojiPipelineHelper.isNamedEmoji(piece) && EmojiPipelineHelper.inMainVoice(service)) {
                    sb.append(piece);               // an emoji in foreign text: named when its segment is prepared
                    continue;
                }
                if (segment.isArabic) {
                    // Only the last segment of the chunk ends where speech stops.
                    String before = i > 0 ? arabicSlotWords(numbers[i - 1]) : null;
                    String after = before == null && i + 1 < count ? arabicSlotFirstWords(numbers[i + 1]) : null;
                    piece = before != null
                            ? arabicCoreAfterNumber(service, before, piece, diacritize, pausalEnding, i == count - 1)
                            : after != null
                            ? arabicCoreBeforeNumber(service, piece, after, diacritize, pausalEnding)
                            : FasihPrepHelper.arabicCore(service, piece, diacritize, pausalEnding, i == count - 1);
                } else if (!hasEmoji(piece)) {
                    piece = ArabicSymbolHelper.preprocessContinuous(piece, !hasLatin(piece));
                    // A number with a Latin unit ("100MB", "2.5GB") came back as Arabic words the
                    // diacritizer never saw («مئة ميغابايت»), and the engine read them unvowelled
                    if (hasArabic(piece) && !hasLatin(piece)) {
                        piece = FasihPrepHelper.arabicCore(service, piece, diacritize, pausalEnding, i == count - 1);
                    }
                }
            }
            sb.append(piece);
        }
        return FasihPrepHelper.unprotectLatin(sb.toString(), protectedLatin);
    }

    /** One digit of several said one by one (a telephone number): it stands in no sentence. */
    private static boolean besideNumber(List<BilingualSegmenter.Segment> segments, int i) {
        for (int step = -1; step <= 1; step += 2) {
            int k = i + step;
            while (k >= 0 && k < segments.size() && (segments.get(k).text == null
                    || NUMBER_JOIN_MARKS.matcher(segments.get(k).text).replaceAll("").trim().isEmpty())) {
                k += step;
            }
            if (k >= 0 && k < segments.size() && segments.get(k).text.length() == 1
                    && NumberRoutingHelper.isSlotChar(segments.get(k).text.charAt(0))) {
                return true;
            }
        }
        return false;
    }

    /**
     * The numbers a voice of their own reads, as slots whose words have the ending of their place in the
     * sentence («دفعتُ مئتين وخمسين دينارًا»), as the reading voice says them. Null for every other segment.
     */
    private static String[] numbersInContext(List<BilingualSegmenter.Segment> segments) {
        String[] res = new String[segments.size()];
        StringBuilder before = new StringBuilder();
        for (int i = 0; i < res.length; i++) {
            String t = segments.get(i).text;
            NumberRoutingHelper.NumberSlot slot = t != null && t.length() == 1 && NumberRoutingHelper.isSlotChar(t.charAt(0))
                    ? NumberRoutingHelper.getSlot(t.charAt(0)) : null;
            if (slot == null) {
                before.append(t == null ? "" : t);
                continue;
            }
            res[i] = t;
            String words = slot.text;
            if (slot.isArabic && hasArabic(words) && !besideNumber(segments, i)) {
                try {
                    String after = i + 1 < res.length && segments.get(i + 1).text != null ? segments.get(i + 1).text : "";
                    words = NumberGrammar.inContext(RegexCache.of("(?<=\\S)\\s*[-–]\\s*$").matcher(before.toString()).replaceFirst(" إلى "), slot.text, after);
                } catch (Throwable ignored) {
                    words = slot.text;
                }
                String label = i > 0 ? segments.get(i - 1).text : null;
                if (res[i - (i > 0 ? 1 : 0)] == null && label != null && label.endsWith(NumberRoutingHelper.HOUR_LABEL)
                        && AddonNumbers.dayOf(label)) {
                    res[i - 1] = label.substring(0, label.length() - 2) + "\u0650 ";       // في الساعةِ
                }
                if (!words.equals(slot.text)) {
                    res[i] = String.valueOf(NumberRoutingHelper.allocateSlot(words, slot.voice, true));
                }
            }
            before.append(words);
        }
        return res;
    }

    /** The Arabic words of a number read by its own Arabic voice, when {@code piece} is such a number; else null. */
    private static String arabicSlotWords(String piece) {
        if (piece == null || piece.length() != 1 || !NumberRoutingHelper.isSlotChar(piece.charAt(0))) {
            return null;
        }
        NumberRoutingHelper.NumberSlot slot = NumberRoutingHelper.getSlot(piece.charAt(0));
        if (slot == null || !slot.isArabic || !hasArabic(slot.text)) {
            return null;
        }
        String[] words = RegexCache.of("\\s+").split(slot.text.trim());
        int from = Math.max(0, words.length - 2);
        return String.join(" ", java.util.Arrays.copyOfRange(words, from, words.length));
    }

    /** The first words of a number read by its own Arabic voice, when {@code piece} is such a number; else null. */
    private static String arabicSlotFirstWords(String piece) {
        if (piece == null || piece.length() != 1 || !NumberRoutingHelper.isSlotChar(piece.charAt(0))) {
            return null;
        }
        NumberRoutingHelper.NumberSlot slot = NumberRoutingHelper.getSlot(piece.charAt(0));
        if (slot == null || !slot.isArabic || !hasArabic(slot.text)) {
            return null;
        }
        String[] words = RegexCache.of("\\s+").split(slot.text.trim());
        return String.join(" ", java.util.Arrays.copyOfRange(words, 0, Math.min(2, words.length)));
    }

    /** As {@link #arabicCoreAfterNumber}, for the Arabic before a number: «الموعدُ» before the date, not «الموعدِ». */
    private static String arabicCoreBeforeNumber(RHVoiceService service, String piece, String numberWords,
                                                 boolean diacritize, boolean pausal) {
        try {
            int end = piece.length();
            while (end > 0 && Character.isWhitespace(piece.charAt(end - 1))) {
                end--;
            }
            String body = piece.substring(0, end);
            if (body.trim().isEmpty() || !diacritize || !hasArabic(body)) {
                return FasihPrepHelper.arabicCore(service, piece, diacritize, pausal, false);
            }
            int n = RegexCache.of("\\s+").split(numberWords).length;
            String out = FasihPrepHelper.arabicCore(service, body + " " + numberWords, true, pausal, false).trim();
            String[] tokens = RegexCache.of("\\s+").split(out);
            if (tokens.length > n) {
                int lead = 0;
                while (lead < body.length() && Character.isWhitespace(body.charAt(lead))) {
                    lead++;
                }
                String kept = String.join(" ", java.util.Arrays.copyOfRange(tokens, 0, tokens.length - n));
                if (!loose(kept).isEmpty() && loose(kept).equals(loose(body))) {
                    // «بـ3», «و5»: the letter before the number stands alone here, and was guessed («بُ»)
                    java.util.regex.Matcher one = LETTER_BEFORE_NUMBER.matcher(kept);
                    if (one.find()) {
                        kept = kept.substring(0, one.start(1)) + one.group(1)
                                + ("بل".contains(one.group(1)) ? "\u0650" : "\u064E");
                    }
                    return body.substring(0, lead) + kept + piece.substring(end);
                }
            }
        } catch (Throwable ignored) {
        }
        return FasihPrepHelper.arabicCore(service, piece, diacritize, pausal, false);
    }

    private static final java.util.regex.Pattern LETTER_BEFORE_NUMBER =
            java.util.regex.Pattern.compile("(?:^|\\s)([بلكوف])[\u064B-\u0652\u0640]*$");
    private static final java.util.regex.Pattern LOOSE_DROP =
            java.util.regex.Pattern.compile("[\u064B-\u0652\u0670\u0640\\s\\p{Punct}\u060C\u061B\u061F]");

    private static String loose(String s) {
        return LOOSE_DROP.matcher(s).replaceAll("").replace('\u0671', '\u0627').replace('\u0623', '\u0627')
                .replace('\u0625', '\u0627').replace('\u0622', '\u0627').replace('\u0649', '\u064A');
    }

    /**
     * The Arabic after a number read by another voice is diacritized with the number's last words before
     * it, so «3 كتب» is «كُتُب» and not «كَتَب» (alone, the diacritizer had no number to go by). The words of the
     * number are taken off again; if the words do not come back as they were, the piece is done alone, as before.
     */
    private static String arabicCoreAfterNumber(RHVoiceService service, String numberWords, String piece,
                                                boolean diacritize, boolean pausal, boolean atEnd) {
        try {
            int lead = 0;
            while (lead < piece.length() && Character.isWhitespace(piece.charAt(lead))) {
                lead++;
            }
            String body = piece.substring(lead);
            if (body.isEmpty() || !diacritize) {
                return FasihPrepHelper.arabicCore(service, piece, diacritize, pausal, atEnd);
            }
            int n = RegexCache.of("\\s+").split(numberWords).length;
            String out = FasihPrepHelper.arabicCore(service, numberWords + " " + body, true, pausal, atEnd);
            String[] tokens = RegexCache.of("\\s+").split(out.trim(), n + 1);
            if (tokens.length == n + 1 && !loose(tokens[n]).isEmpty() && loose(tokens[n]).equals(loose(body))) {
                return piece.substring(0, lead) + tokens[n];
            }
        } catch (Throwable ignored) {
        }
        return FasihPrepHelper.arabicCore(service, piece, diacritize, pausal, atEnd);
    }

    /** Splits {@code text} by script and speaks each segment with its voice. */
    /** One piece of a chunk, ready for the engine: its text, its voice and its parameters. */
    public static final class PreparedSegment {
        final String text;
        final String voice;
        final SynthesisParameters params;

        PreparedSegment(String text, String voice, SynthesisParameters params) {
            this.text = text;
            this.voice = voice;
            this.params = params;
        }
    }

    /** A chunk split into the segments of each voice, prepared in advance. */
    public static final class PreparedChunk {
        final List<PreparedSegment> segments;
        final String primary;
        /** The segmenter returned nothing: the text is spoken as it is, in one piece. */
        final boolean unsplit;

        PreparedChunk(List<PreparedSegment> segments, String primary, boolean unsplit) {
            this.segments = segments;
            this.primary = primary;
            this.unsplit = unsplit;
        }
    }

    /** The words of a chunk whose preparation failed, for the main voice: heard rather than passed over. */
    static PreparedChunk plainChunk(RHVoiceService service, String text, SynthesisParameters params) {
        try {
            String words = refusedFallback(NumberRoutingHelper.resolveAllSlots(UserDictEngine.resolveAllPlaceholders(text)));
            String asked = params != null ? params.getVoiceProfile() : null;
            String voice = asked != null && !asked.isEmpty() ? asked : VoiceSelectorHelper.resolveVoice(service, null);
            if (words == null || words.trim().isEmpty()) {
                return null;
            }
            return new PreparedChunk(java.util.Collections.singletonList(new PreparedSegment(words, voice, params)), voice, true);
        } catch (Throwable t) {
            return null;
        }
    }

    public static void synthesize(RHVoiceService service, TTSEngine engine, TTSClient client,
                                  String text, SynthesisParameters params) {
        speakPrepared(service, engine, client, prepare(service, text, params), params);
    }

    /**
     * Splits a processed chunk into the segments of each voice and prepares every segment
     * (diacritization, numbers, symbols) before anything is spoken. Preparing the next chunk while
     * the current one plays removes the pauses that used to appear at every switch between the
     * Arabic and the secondary voice. The text of each segment is exactly what was spoken before.
     */
    public static PreparedChunk prepare(RHVoiceService service, String text, SynthesisParameters params) {
        VoiceCustomizationHelper.syncSettings(service);
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        String requested = params != null ? params.getVoiceProfile() : null;
        String primary = requested != null && !requested.isEmpty() && isArabicVoice(service, requested)
                ? requested
                : null;
        if (primary == null || primary.isEmpty() || !isArabicVoice(service, primary)) {
            primary = VoiceSelectorHelper.resolveVoice(service, null);
        }

        // A bilingual voice (Bassam) reads English itself, in the same breath as its Arabic.
        boolean bilingualPrimary = VoiceCatalog.readsLatinItself(service, primary);
        List<PreparedSegment> prepared = new java.util.ArrayList<>();
        List<BilingualSegmenter.Segment> segments = BilingualSegmenter.split(service, text, primary);
        if (segments == null || segments.isEmpty()) {
            prepared.add(new PreparedSegment(finishForEngine(service, primary, text), primary, params));
            return new PreparedChunk(prepared, primary, true);
        }
        int count = segments.size();
        // Numbers read by their own voice. A number just added (lastNumber), and what stood between it
        // and the next one (between): "3-0-0" and "2-1" are one utterance of the number voice, not one per digit
        // with a stop after each, and a time's «مساءً» is said with its time, without a stop before it.
        int lastNumber = -1;
        StringBuilder between = new StringBuilder();
        for (int i = 0; i < count; i++) {
            BilingualSegmenter.Segment segment = segments.get(i);
            String segmentText = segment.text;
            if (segmentText == null || segmentText.trim().isEmpty()) {
                if (segmentText != null) {
                    between.append(segmentText);
                }
                continue;
            }
            boolean numberSlot = segmentText.length() == 1 && NumberRoutingHelper.isSlotChar(segmentText.charAt(0));
            NumberRoutingHelper.NumberSlot scriptSlot = numberSlot ? NumberRoutingHelper.getSlot(segmentText.charAt(0)) : null;
            if (scriptSlot != null && scriptSlot.script) {
                String held = between.toString();
                between.setLength(0);
                lastNumber = -1;
                if (hasArabic(held)) {
                    prepared.add(new PreparedSegment(finishForEngine(service, primary, numberJoin(held).trim()), primary, params));
                }
                String own = prepareScriptText(service, scriptSlot.voice, scriptSlot.text, params != null && params.getSSMLMode());
                if (own != null && !own.trim().isEmpty() && !ArabicSymbolHelper.isPunctuationOnlyChunk(own)) {
                    prepared.add(new PreparedSegment(own, scriptSlot.voice, getSecondaryParameters(service, params)));
                }
                continue;
            }
            if (!numberSlot && lastNumber >= 0 && lastNumber == prepared.size() - 1) {
                String bare = NUMBER_JOIN_MARKS.matcher(segmentText).replaceAll("").trim();
                if (NUMBER_CONNECTOR.matcher(bare).matches()) {
                    between.append(segmentText);        // waits for the number after it
                    continue;
                }
                if (TIME_OF_DAY.matcher(bare).matches() && isArabicVoice(service, prepared.get(lastNumber).voice)) {
                    PreparedSegment num = prepared.get(lastNumber);
                    String word = finishForEngine(service, num.voice, timeOfDayWord(bare));
                    prepared.set(lastNumber, new PreparedSegment(num.text + " " + word, num.voice, num.params));
                    lastNumber = -1;
                    between.setLength(0);
                    continue;
                }
            }
            if (!numberSlot && between.length() > 0) {
                // a connector with no number after it is said as it was written
                String held = between.toString();
                between.setLength(0);
                if (!ArabicSymbolHelper.isPunctuationOnlyChunk(held.trim()) && hasArabic(held)) {
                    segmentText = held + segmentText;
                }
            }
            String voice = segment.voice != null
                    ? segment.voice
                    : (segment.isArabic ? primary : VoiceSelectorHelper.resolveSecondaryVoice(service));
            if (voice == null || voice.isEmpty()) {
                voice = primary;
            }
            boolean tags = params != null && params.getSSMLMode();
            if (!segment.isArabic && !tags && (bilingualPrimary && VoiceCatalog.isBilingualVoice(service, voice)
                    || !isArabicVoice(service, voice))) {
                // an emoji in foreign text has its name in that language, whatever voice reads it
                segmentText = SymbolNames.nameEmoji(service, segmentText, languageRead(service, voice));
            }

            if (segmentText.length() == 1 && NumberRoutingHelper.isSlotChar(segmentText.charAt(0))) {
                // A number routed to its own voice.
                String number = NumberRoutingHelper.resolveAllSlots(segmentText);
                if (number == null || number.trim().isEmpty() || ArabicSymbolHelper.isPunctuationOnlyChunk(number)) {
                    continue;
                }
                SynthesisParameters numberParams = isArabicVoice(service, voice)
                        ? params
                        : getSecondaryParameters(service, params);
                if (!isArabicVoice(service, voice)) {
                    number = prepareSecondaryText(service, voice, number, tags);     // its signs in that language too
                }
                String said = finishForEngine(service, voice, number);
                PreparedSegment prev = lastNumber >= 0 && lastNumber == prepared.size() - 1 ? prepared.get(lastNumber) : null;
                if (prev != null && voice.equals(prev.voice) && prev.params == numberParams
                        && isArabicVoice(service, voice)) {
                    // digits read one by one are one run («سَبْعَ تِسْعَ»), not a list with a pause after each
                    String run = between.toString().trim().isEmpty() ? AddonNumbers.joinDigits(prev.text, said) : null;
                    prepared.set(lastNumber, new PreparedSegment(
                            run != null ? run : prev.text + numberJoin(between.toString()) + said, voice, numberParams));
                } else {
                    String held = between.toString();
                    if (hasArabic(held)) {
                        // «إلى» or «و» after a number of another voice: the Arabic voice says it, as before
                        prepared.add(new PreparedSegment(finishForEngine(service, primary, numberJoin(held).trim()),
                                primary, params));
                    }
                    prepared.add(new PreparedSegment(said, voice, numberParams));
                    lastNumber = prepared.size() - 1;
                }
                between.setLength(0);
                continue;
            }

            String ready;
            SynthesisParameters segmentParams;
            if (bilingualPrimary && !segment.isArabic && !hasEmoji(segmentText)
                    && (voice.equals(primary) || !isArabicVoice(service, voice))) {
                String trimmed = segmentText.trim();
                ready = trimmed.length() == 1 && Character.isLetter(trimmed.charAt(0)) && trimmed.charAt(0) < 0x250
                        ? EnPrep.letterNames(trimmed)            // no Latin letter names in its language
                        : NeuralVoices.isTiny(primary) ? forTiny(service, primary, segmentText, tags)
                        : EnPrep.enBilingual(signs(prepareBilingualDigits(segmentText), "English", tags));
                voice = primary;
                segmentParams = params;
            } else if (isArabicVoice(service, voice)) {
                ready = EmojiPipelineHelper.replaceAndDiacritizeArabicEmojiChunk(service, segmentText);
                if (hasDigit(ready)) {
                    String before = ready;
                    ready = ArabicTextNormalizer.normalize(ready, false);
                    // A number with a Latin unit beside Arabic ("سعة 64GB") came back as Arabic words the
                    // diacritizer never saw («أربعة وستون غيغابايت»), and the engine said them unvowelled
                    if (!ready.equals(before) && hasArabic(ready)) {
                        boolean[] flags = EmojiPipelineHelper.readDiacritizeFlags(service);
                        if (hasLatin(ready)) {
                            // "4K", "100 Mbps": the Latin stays as it is, the Arabic around it is diacritized
                            List<String> kept = new ArrayList<>();
                            String guarded = FasihPrepHelper.protectLatin(ready, "auto", kept);
                            ready = FasihPrepHelper.unprotectLatin(
                                    FasihPrepHelper.arabicCore(service, guarded, flags[0], flags[1], i == count - 1), kept);
                        } else {
                            ready = FasihPrepHelper.arabicCore(service, ready, flags[0], flags[1], i == count - 1);
                        }
                    }
                }
                if (ready != null && ready.length() > 1 && ArabicTextNormalizer.getSingleCharName(ready) == null) {
                    ready = ArabicSymbolHelper.cleanPostEmoji(
                            ArabicSymbolHelper.preprocessContinuous(ready, !hasLatin(ready)));
                }
                segmentParams = params;
            } else {
                segmentParams = getSecondaryParameters(service, params);
                ready = prepareSecondaryText(service, voice, segmentText, tags);
            }
            String resolved = NumberRoutingHelper.resolveAllSlots(UserDictEngine.resolveAllPlaceholders(ready));
            if (count > 1) {
                resolved = i > 0 ? ArabicSymbolHelper.stripLeadingBoundaryPunctuation(resolved) : resolved;
                if (ArabicSymbolHelper.isPunctuationOnlyChunk(resolved)) {
                    continue;
                }
            }
            String finished = finishForEngine(service, voice, resolved);
            PreparedSegment previous = prepared.isEmpty() ? null : prepared.get(prepared.size() - 1);
            if (bilingualPrimary && previous != null && previous.voice != null && previous.voice.equals(voice)
                    && previous.params == segmentParams) {
                // one utterance for the bilingual voice, as the add-on sends it
                String joined = previous.text + (needsSpace(previous.text, finished) ? " " : "") + finished;
                prepared.set(prepared.size() - 1, new PreparedSegment(joined, voice, segmentParams));
            } else {
                prepared.add(new PreparedSegment(finished, voice, segmentParams));
            }
        }
        if (hasArabic(between.toString())) {
            prepared.add(new PreparedSegment(finishForEngine(service, primary, numberJoin(between.toString()).trim()),
                    primary, params));
        }
        return new PreparedChunk(prepared, primary, false);
    }

    private static final java.util.regex.Pattern NUMBER_JOIN_MARKS =
            java.util.regex.Pattern.compile("[\u064B-\u0652\u0670\u0640]");
    /** What may stand between two numbers of one utterance: a dash, a comma, «إلى» or «و». */
    private static final java.util.regex.Pattern NUMBER_CONNECTOR =
            java.util.regex.Pattern.compile("[-\u2013\u2014,\u060C/]?|إلى|الى|و|،");
    private static final java.util.regex.Pattern TIME_OF_DAY =
            java.util.regex.Pattern.compile("(?:مساء|مساءا|صباحا|صباح|ظهرا|عصرا|ليلا|فجرا)[.،,!؟?]?");

    /** The words between two numbers of the number voice. */
    private static String numberJoin(String between) {
        String bare = NUMBER_JOIN_MARKS.matcher(between).replaceAll("").trim();
        if (bare.equals("-") || bare.equals("\u2013") || bare.equals("\u2014") || bare.equals("إلى") || bare.equals("الى")) {
            return " إِلَى ";
        }
        if (bare.equals("و")) {
            return " وَ";
        }
        if (bare.equals("/")) {
            return " عَلَى ";
        }
        return "، ";
    }

    private static String timeOfDayWord(String bare) {
        String w = RegexCache.of("[.،,!؟?]$").matcher(bare).replaceAll("");
        switch (w) {
            case "مساء":
            case "مساءا":
                return "مَسَاءً";
            case "صباحا":
            case "صباح":
                return "صَبَاحًا";
            case "ظهرا":
                return "ظُهْرًا";
            case "عصرا":
                return "عَصْرًا";
            case "ليلا":
                return "لَيْلًا";
            default:
                return "فَجْرًا";
        }
    }

    private static boolean needsSpace(String a, String b) {
        return !a.isEmpty() && !b.isEmpty() && !Character.isWhitespace(a.charAt(a.length() - 1))
                && !Character.isWhitespace(b.charAt(0));
    }

    /** Arabic-Indic digits in an English stretch are read as English numbers too. */
    private static final java.util.regex.Pattern TIME_AFTER_LETTER =
            java.util.regex.Pattern.compile("([A-Za-z])(?=\\d{1,2}:\\d{2}(?!\\d))");
    private static final java.util.regex.Pattern TIME_BEFORE_LETTER =
            java.util.regex.Pattern.compile("((?<![\\d:])\\d{1,2}:\\d{2}(?::\\d{2})?)(?=[A-Za-z])(?![aApP]\\.?[mM](?![A-Za-z]))");

    /** A one-time code after its name ("Your OTP is 482913", "PIN: 4821") is said digit by digit. */
    private static final java.util.regex.Pattern EN_CODE = java.util.regex.Pattern.compile(
            "(?i)\\b((?:OTP|PIN|passcode|password|verification code|security code|code)\\s*(?:is|:)?\\s*)(\\d{4,8})(?!\\d|[.,]\\d)");

    static String codeDigits(String text) {
        if (text == null || !hasDigit(text) || !PronunciationRules.on(PronunciationRules.CODES)) {
            return text;
        }
        java.util.regex.Matcher m = EN_CODE.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuffer sb = new StringBuffer(text.length() + 16);
        do {
            StringBuilder spaced = new StringBuilder();
            for (char c : m.group(2).toCharArray()) {
                spaced.append(spaced.length() > 0 ? " " : "").append(c);
            }
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(m.group(1) + spaced));
        } while (m.find());
        m.appendTail(sb);
        return sb.toString();
    }

    private static String prepareBilingualDigits(String text) {
        // a duration ("0:04") or a clock time is said in words first; the digits that remain as the English digit setting says
        // and a clock time the English way ("7:02 PM" was "seven:two P M")
        if (!hasDigit(text)) {
            return text;
        }
        // a time written against a letter ("T10:30", "10:30iPhone") stays a separate word once it is said
        String spaced = TIME_AFTER_LETTER.matcher(TIME_BEFORE_LETTER.matcher(text).replaceAll("$1 ")).replaceAll("$1 ");
        return VoiceCustomizationHelper.formatEnglishDigitsIfNeeded(EnglishTimeReader.apply(codeDigits(spaced)));
    }

    /**
     * The add-on's last steps before the engine: for an Arabic voice, inputs the engine cannot pronounce are
     * replaced and its punctuation written the engine's way (_engine_punct); for every voice, a punctuation run
     * standing on its own is attached to the word before it, and a wasl alif that starts the segment is spoken
     * (_engine_tidy and the driver's rule for the start of a segment).
     */
    static String finishForEngine(RHVoiceService service, String voice, String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        try {
            String out = text;
            if (isArabicVoice(service, voice)) {
                out = "Zayd".equalsIgnoreCase(voice) ? AddonText.engineSafe(out) : AddonText.enginePunct(out);
            }
            if (out.indexOf('<') < 0 || out.indexOf('>') < 0) {          // not SSML
                out = AddonText.engineTidy(out);
            }
            return questionMarkForEngine(service, voice, out);
        } catch (Throwable t) {
            return questionMarkForEngine(service, voice, text);
        }
    }

    /**
     * The engine marks a sentence as a question only when it ends with the Latin "?": with "؟" an
     * Arabic question was read like a statement. Fasih's Arabic voices get "?" in its place, so a
     * question rises at its end. Zayd keeps "؟": his language has no question intonation.
     */
    static String questionMarkForEngine(RHVoiceService service, String voice, String text) {
        if (text == null || text.indexOf('؟') < 0 || "Zayd".equalsIgnoreCase(voice)
                || !isArabicVoice(service, voice)) {
            return text;
        }
        return text.replace('؟', '?');
    }

    /** The text of a segment read by a non-Arabic voice, ready for that voice. */
    private static String prepareSecondaryText(RHVoiceService service, String voice, String text, boolean tags) {
        return prepareSecondaryText(service, voice, text, LatinTextNormalizer.languageOfVoice(service, voice), tags);
    }

    private static String prepareSecondaryText(RHVoiceService service, String voice, String text, String language, boolean tags) {
        // a neural or Cadence voice has its own dictionary, without the keys of the American English one for words spelled alike
        boolean outside = NeuralVoices.isOutsideEngine(voice);
        String letter = tags ? null : "French".equalsIgnoreCase(language) ? FrPrep.letterName(text)
                : outside ? PhononText.letterName(text, language) : SymbolNames.addedLetterName(text, language);
        if (letter != null) {
            return letter;
        }
        if (!tags && !outside && "French".equalsIgnoreCase(language)) {
            // Fasih 3.1: the French front end, whose liaisons and keys only the engine's own French voices know
            text = FrPrep.prepare(LatinTextNormalizer.apply(text, language),
                    service != null ? FrPrep.lexicon(new java.io.File(service.getFilesDir(), "data/languages")) : 0);
        }
        String ready = prepareSecondaryText(text, outside && "English".equalsIgnoreCase(language) ? "EnglishGB" : language, tags);
        if (!tags && ready != null && "Arthur Premium".equalsIgnoreCase(voice)) {
            ready = KEY_NAMED.matcher(ready).replaceAll("$1, $2");
        }
        return !tags && "English".equalsIgnoreCase(language) && NeuralVoices.find(voice) != null ? EnglishTimeReader.joined(ready) : ready;
    }

    /** "Capital H", as a screen reader names a key: Arthur Premium ran the two together ("capitulate"). */
    private static final Pattern KEY_NAMED = Pattern.compile("^\\s*(capital|cap|uppercase|upper case|letter)\\s+([a-z])\\s*$",
            Pattern.CASE_INSENSITIVE);

    /** A text for the voice chosen for its letters, made ready as the secondary voice's text is. */
    private static String prepareScriptText(RHVoiceService service, String voice, String text, boolean tags) {
        String language = languageRead(service, voice);
        String ready = BilingualSegmenter.toAsciiDigits(text).replace('\u066B', '.');
        String lone = tags || !NeuralVoices.isOutsideEngine(voice) ? null : SymbolNames.lone(ready, language);
        if (lone == null) {
            ready = tags ? ready : SymbolNames.nameEmoji(service, ready, language);
            ready = prepareSecondaryText(service, voice, ScriptVoices.degreesSaid(ready, language), tags);
        } else {
            ready = lone;
        }
        return finishForEngine(service, voice, NumberRoutingHelper.resolveAllSlots(UserDictEngine.resolveAllPlaceholders(ready)));
    }

    /** English, or French for a voice that has it, inside the text of an Arabic Tiny Voca voice that reads it itself. */
    private static String forTiny(RHVoiceService service, String voice, String text, boolean tags) {
        return NeuralVoices.readsFrench(voice) && TinyText.isFrench(text) ? prepareSecondaryText(service, voice, text, "French", tags)
                : EnPrep.enTiny(signs(EnglishTimeReader.joined(prepareBilingualDigits(text)), "English", tags));
    }

    /** The language that {@code voice} reads foreign text in: a bilingual voice reads English. */
    private static String languageRead(Context context, String voice) {
        String language = LatinTextNormalizer.languageOfVoice(context, voice);
        return language != null ? language : "English";
    }

    /** The signs of a foreign text in words, unless it is SSML, whose tags are made of them. */
    private static String signs(String text, String language, boolean tags) {
        return tags || text == null ? text : SymbolNames.nameSigns(text, language);
    }

    private static String prepareSecondaryText(String text, String language, boolean tags) {
        String ready = "English".equalsIgnoreCase(language) || "EnglishGB".equalsIgnoreCase(language) ? codeDigits(text) : text;
        if (hasDigit(ready)) {
            ready = VoiceCustomizationHelper.formatEnglishDigitsIfNeeded(ready);
        }
        if ("English".equalsIgnoreCase(language) || "EnglishGB".equalsIgnoreCase(language)) {
            // Fasih 2.1's English front end; the homograph keys exist only in the American English lexicon
            ready = EnPrep.prepare(ready, true, "English".equalsIgnoreCase(language));
        } else {
            ready = LatinTextNormalizer.apply(ready, language);
        }
        if (hasDigit(ready) && ("English".equalsIgnoreCase(language) || "EnglishGB".equalsIgnoreCase(language))) {
            ready = EnglishTimeReader.apply(ready);
        }
        ready = signs(ready, language, tags);
        if (ready != null && ready.length() > 1) {
            boolean withEmoji = hasEmoji(ready);
            ready = ArabicSymbolHelper.preprocessContinuous(ready, false);
            if (!withEmoji) {
                ready = ArabicSymbolHelper.cleanPostEmoji(ready);
            }
        }
        return ready;
    }

    /**
     * A request for a non-Arabic voice that another app chose (an automatic language switcher, for
     * example): that app has already split the text by language, so the whole text is read by that
     * voice alone, prepared as Fasih prepares the secondary voice's text, with its settings.
     */
    public static PreparedChunk prepareDirect(RHVoiceService service, String text, String voice,
                                              SynthesisParameters params) {
        return prepareDirect(service, text, voice, params, getSecondaryParameters(service, params));
    }

    static PreparedChunk prepareDirect(RHVoiceService service, String text, String voice,
                                       SynthesisParameters params, SynthesisParameters spoken) {
        if (text == null || text.trim().isEmpty() || voice == null) {
            return null;
        }
        if ((params == null || !params.getSSMLMode()) && hasEmoji(text)) {
            List<PreparedSegment> apart = emojiApart(service, text, voice, params);
            if (apart != null) {
                return new PreparedChunk(apart, voice, false);
            }
        }
        // SSML goes to the engine as it is; its markup must not be touched.
        String resolved = text;
        if (params == null || !params.getSSMLMode()) {
            String language = languageRead(service, voice);
            // the engine's own voices name a lone key themselves; the others would say nothing
            String lone = NeuralVoices.isOutsideEngine(voice) ? SymbolNames.lone(text, language) : null;
            if (lone != null && !lone.equals(text.trim())) {
                resolved = lone;
            } else {
                // letters that this voice does not read are announced here too: with nothing else in the text it was silent
                String named = SymbolNames.nameEmoji(service, AddonText.announceOther(text,
                        SymbolNames.name(SymbolNames.OTHER_LANGUAGE, language), BilingualSegmenter.scriptCode(language)), language);
                resolved = prepareSecondaryText(service, voice, NeuralVoices.isOutsideEngine(voice) || text.trim().length() > 1
                        ? SymbolReadingHelper.applyForeign(service, named, language, voice) : named, false);
            }
        }
        if (resolved == null || resolved.trim().isEmpty()) {
            return null;
        }
        List<PreparedSegment> prepared = new java.util.ArrayList<>(1);
        prepared.add(new PreparedSegment(resolved, voice, spoken));
        return new PreparedChunk(prepared, voice, true);
    }

    private static final Pattern LATIN_WORDS = Pattern.compile("[A-Za-z\u00C0-\u024F][A-Za-z0-9\u00C0-\u024F'\u2019.&+/_\\-]*(?:[ \u00A0]+(?:\\d+(?=[ \u00A0]+[A-Za-z])|[A-Za-z\u00C0-\u024F][A-Za-z0-9\u00C0-\u024F'\u2019.&+/_\\-]*))*[.!?]?");

    /**
     * A text for a main voice that reads by its own rules, in runs {text, voice}: its words, and those in Latin letters for
     * {@code other}, the secondary voice (null or empty: it reads all).
     */
    static List<String[]> runsOf(String text, String voice, String other) {
        List<String[]> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        int pos = 0;
        if (other != null && !other.isEmpty() && !other.equalsIgnoreCase(voice)) {
            java.util.regex.Matcher m = LATIN_WORDS.matcher(text);
            while (m.find()) {
                if (hasArabic(text.substring(pos, m.start())) || hasDigit(text.substring(pos, m.start()))) {
                    out.add(new String[]{text.substring(pos, m.start()), voice});
                }
                out.add(new String[]{m.group(), other});
                pos = m.end();
            }
        }
        if (pos == 0 || !text.substring(pos).trim().isEmpty() && !ArabicSymbolHelper.isPunctuationOnlyChunk(text.substring(pos))) {
            out.add(new String[]{text.substring(pos), voice});
        }
        return out;
    }

    /** A text for one voice whose emoji belong to another ({@link EmojiPipelineHelper#voice}); null when they are its own. */
    private static List<PreparedSegment> emojiApart(RHVoiceService service, String text, String voice, SynthesisParameters params) {
        if (service == null || !PreferenceManager.getDefaultSharedPreferences(service).getBoolean("read_emojis", true)) {
            return null;
        }
        String own = EmojiPipelineHelper.voice(service);
        if (AUTO.equalsIgnoreCase(own)) {
            own = EmojiPipelineHelper.inMainVoice(service) ? VoiceSelectorHelper.resolveVoice(service, null) : null;
        }
        if (own == null || own.isEmpty() || own.equalsIgnoreCase(voice)) {
            return null;
        }
        boolean arabic = EmojiPipelineHelper.saysInArabic(service, own);
        boolean voiceIsArabic = isArabicVoice(service, voice) && !VoiceCatalog.isBilingualVoice(service, voice);
        if (!arabic && !voiceIsArabic && languageRead(service, own).equals(languageRead(service, voice))) {
            return null;
        }
        List<PreparedSegment> out = new ArrayList<>();
        int from = 0;
        for (int i = 0; i <= text.length(); ) {
            int end = i < text.length() ? EmojiPipelineHelper.findEmojiRunEnd(text, i) : i;
            if (end <= i && i < text.length()) {
                i++;
                continue;
            }
            String before = text.substring(from, i);
            PreparedChunk plain = !before.trim().isEmpty() && !ArabicSymbolHelper.isPunctuationOnlyChunk(before) ? prepareDirect(service, before, voice, params) : null;
            if (plain != null) {
                out.addAll(plain.segments);
            }
            if (i == text.length()) {
                break;
            }
            String emoji = text.substring(i, end);
            String said = arabic ? EmojiPipelineHelper.replaceAndDiacritizeArabicEmojiChunk(service, emoji)
                    : prepareSecondaryText(service, own, SymbolNames.nameEmoji(service, emoji, languageRead(service, own)), false);
            if (said != null && !said.trim().isEmpty()) {
                out.add(new PreparedSegment(finishForEngine(service, own, said), own,
                        arabic ? params : getSecondaryParameters(service, params)));
            }
            from = i = end;
        }
        return out.isEmpty() ? null : out;
    }

    /**
     * The sound of a chunk that is spoken next begins to be made while the one before it is heard, for a voice that makes
     * it whole first (Tiny Voca): a long sentence after a short one was waited for in silence on a slow phone.
     */
    static void soundAhead(PreparedChunk chunk) {
        try {
            PreparedSegment next = chunk == null || chunk.segments.isEmpty() ? null : chunk.segments.get(0);
            if (next == null || next.text == null || next.params == null || !NeuralVoices.isTiny(next.voice) || SpeechRequests.isStale()) {
                return;
            }
            // as in speakOnce
            String text = sanitizeResolvedForTts(NumberRoutingHelper.resolveAllSlots(UserDictEngine.resolveAllPlaceholders(next.text)));
            text = AddonText.dalIntoTa(text);
            text = next.params.getSSMLMode() ? withoutTags(text) : text;
            double rate = next.params.getRate();
            double pitch = next.params.getPitch();
            if (VoiceSettings.isEnabled(null) && ConvertSettings.active() == null) {
                double[] own = VoiceSettings.speechParameters(next.voice, lastRequestRate, lastRequestPitch, lastRequestVolume);
                rate = own[0];
                pitch = own[1];
            }
            NeuralVoices.ahead(FasihCache.app(), text, next.voice, rate, pitch);
        } catch (Throwable t) {
            Log.w(TAG, "The next sound was not begun ahead", t);
        }
    }

    /** Speaks a prepared chunk segment by segment, stopping as soon as speech is stopped. */
    public static void speakPrepared(RHVoiceService service, TTSEngine engine, TTSClient client,
                                     PreparedChunk chunk, SynthesisParameters params) {
        if (chunk == null || engine == null || client == null) {
            return;
        }
        if (chunk.unsplit) {
            PreparedSegment whole = chunk.segments.get(0);
            speakChunk(engine, client, whole.text, whole.voice, whole.params);
            return;
        }
        for (PreparedSegment segment : chunk.segments) {
            if (service != null && !service.isSpeaking()) {
                break;
            }
            speakChunk(engine, client, segment.text, segment.voice, segment.params);
            if (client instanceof SegmentFinishable) {
                ((SegmentFinishable) client).finishSegment();
            }
        }
        if (params != null) {
            params.setVoiceProfile(chunk.primary);
        }
    }

    public static void speakDirectChunk(TTSEngine engine, TTSClient client, String text, String voice,
                                        SynthesisParameters params) {
        speakChunk(engine, client, text, voice, params);
    }

    /** A ta marbuta with no vowel of its own, as at a pause: group 1 is what stands before it, group 2 the marks of that. */
    private static final Pattern PAUSAL_TA_MARBUTA = Pattern.compile(
            "([\u0621-\u064A])([\u064E\u0651]*)\u0629\u0652?(?![\u0621-\u064A\u064B-\u0652\u0670\u0671])");
    /** The last digit of a run read one by one (سَبْعَهْ). */
    private static final Pattern PAUSAL_DIGIT = Pattern.compile(
            "(?<![\u0621-\u0652])((?:وَ)?(?:ثَلَاثَ|أَرْبَعَ|خَمْسَ|سِت[\u064E\u0651]{2}|سَبْعَ|ثَمَانِيَ|تِسْعَ))هْ(?![\u0621-\u0652])");

    /** The ta marbuta is followed by another word at once, with no pause between them. */
    private static final Pattern NEXT_WORD = Pattern.compile("[ \\u00A0]+[\u0621-\u064A\u0671]");

    /**
     * The ta marbuta of «مدرسة», «سبعة» or «حياة» is not said: the word ends in the a before it, with no h, whatever
     * voice reads it. Before another word it is left out. At a pause a bare ة asks for that a: the voices have hardly
     * any where a word is written to end in one, and say it in full for the ة, whose own h the engine leaves out; the
     * neural voices do so by themselves. After a long a («حياة») the engine leaves a trace of breath of that h at a pause.
     * Words that do end in ه (وجهه، كتابه) are not touched. When proofreading, the h is said in full.
     */
    static String everydayEndings(String voice, String text) {
        if (text == null || text.indexOf('\u0629') < 0 && text.indexOf("ه\u0652") < 0) {
            return text;
        }
        final boolean outside = "Zayd".equalsIgnoreCase(voice) || NeuralVoices.isOutsideEngine(voice);
        final boolean full = PronunciationRules.on(PronunciationRules.PROOFREADING);
        if (outside && full || NeuralVoices.isPhonon(voice) || NeuralVoices.isTiny(voice)) {  // NeuralPhrasing writes that a the way a Phonon voice says it
            return text;
        }
        java.util.regex.Matcher m = PAUSAL_TA_MARBUTA.matcher(text);
        StringBuffer b = new StringBuffer(text.length());
        while (m.find()) {
            String marks = m.group(2);
            boolean afterLongA = "\u0627\u0649\u0622".contains(m.group(1));
            boolean inside = NEXT_WORD.matcher(text).region(m.end(), text.length()).lookingAt();
            if (outside && !inside) {
                continue;
            }
            String end = inside && !full ? "" : full ? "ه\u0652" : "\u0629";
            String a = afterLongA || marks.indexOf('\u064E') >= 0 ? marks : marks + "\u064E";
            m.appendReplacement(b, java.util.regex.Matcher.quoteReplacement(m.group(1) + a + end));
        }
        m.appendTail(b);
        return full ? b.toString() : PAUSAL_DIGIT.matcher(b).replaceAll("$1\u0629");
    }

    /**
     * Says one piece of a text. In a long text a piece that gave no sound, for whatever reason, was passed over as if it
     * had not been written; now it is said again, and then by an ordinary voice.
     */
    private static void speakChunk(TTSEngine engine, final TTSClient client, String text, String voice,
                                   SynthesisParameters params) {
        if (text == null) {
            return;
        }
        final boolean[] heard = {false};
        String again = text;
        try {
            speakOnce(engine, new Heard(client, heard), text, voice, params);
        } catch (Throwable t) {
            Log.e(TAG, "Speech error", t);
            again = refusedFallback(NumberRoutingHelper.resolveAllSlots(UserDictEngine.resolveAllPlaceholders(text)));
        }
        if (heard[0] || !wasLost(text, voice)) {
            return;
        }
        Log.w(TAG, "A piece of " + text.length() + " characters gave no sound with " + voice + "; said again");
        try {
            speakOnce(engine, new Heard(client, heard), again, voice, params);
        } catch (Throwable t) {
            Log.e(TAG, "Speech error", t);
        }
        if (heard[0] || !wasLost(text, voice)
                || !(client instanceof SegmentFinishable) || !((SegmentFinishable) client).isPartOfMore()) {
            return;                                     // a request of one piece is looked after by the service
        }
        String other = NeuralVoices.standIn(FasihCache.app(), isArabicVoice(FasihCache.app(), voice), voice);
        if (!other.equalsIgnoreCase(voice)) {
            speakOnce(engine, client, again, other, params);
        }
    }

    /** Nobody stopped it, and it has at least two letters or digits that this voice reads. */
    private static boolean wasLost(String text, String voice) {
        try {
            if (!SpeechRequests.isBound() || SpeechRequests.isStale()) {
                return false;
            }
            String said = NumberRoutingHelper.resolveAllSlots(UserDictEngine.resolveAllPlaceholders(text));
            boolean arabic = isArabicVoice(FasihCache.app(), voice);
            int letters = 0;
            for (int i = 0; i < said.length() && letters < 2; i++) {
                char c = said.charAt(i);
                if (Character.isDigit(c) || (arabic ? c >= '\u0621' && c <= '\u064A' && c != '\u0640'
                        : c < '\u0250' && Character.isLetter(c))) {
                    letters++;
                }
            }
            return letters >= 2;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Passes the sound on and notes whether there was any. */
    private static final class Heard implements TTSClient, SegmentFinishable {
        private final TTSClient client;
        private final boolean[] heard;

        Heard(TTSClient client, boolean[] heard) {
            this.client = client;
            this.heard = heard;
        }

        @Override
        public boolean playSpeech(short[] samples) {
            for (int i = 0; !heard[0] && samples != null && i < samples.length; i++) {
                heard[0] = samples[i] != 0;
            }
            return client.playSpeech(samples);
        }

        @Override
        public boolean setSampleRate(int sampleRate) {
            return client.setSampleRate(sampleRate);
        }

        @Override
        public void beginSegment(String voice, double volume) {
            if (client instanceof SegmentFinishable) {
                ((SegmentFinishable) client).beginSegment(voice, volume);
            }
        }

        @Override
        public void finishSegment() {
            if (client instanceof SegmentFinishable) {
                ((SegmentFinishable) client).finishSegment();
            }
        }

        @Override
        public boolean isPartOfMore() {
            return client instanceof SegmentFinishable && ((SegmentFinishable) client).isPartOfMore();
        }
    }

    private static void speakOnce(TTSEngine engine, final TTSClient client, String text, String voice,
                                  SynthesisParameters params) {
        String resolved = sanitizeResolvedForTts(
                NumberRoutingHelper.resolveAllSlots(UserDictEngine.resolveAllPlaceholders(text)));
        resolved = everydayEndings(voice, resolved);
        if (!NeuralVoices.isOutsideEngine(voice)) {
            resolved = AddonText.typedVowelHeard(resolved);
        }
        resolved = AddonText.dalIntoTa(resolved);
        if (resolved.indexOf(TinyArabic.TYPED) >= 0 && !NeuralVoices.isTiny(voice)) {
            resolved = resolved.replace(String.valueOf(TinyArabic.TYPED), "").replace(String.valueOf(TinyArabic.TYPED_END), "");
        }
        if ("Zayd".equalsIgnoreCase(voice)) {
            // The bundled Zayd voice does not know alif wasla, and wants tanween fath without the alif.
            if (resolved.indexOf('ٱ') >= 0) {
                resolved = RegexCache.of("(?<=[\u0648\u0641\u0628\u0643\u0644][\u064E\u0650])\u0671(?=[\u0628-\u0643\u0645-\u064A][\u064E-\u0652])").matcher(resolved).replaceAll("").replace('ٱ', 'ا');
            }
            if (resolved.indexOf('ً') >= 0) {
                resolved = resolved.replace("ًا", "ً").replace("اً", "ً");
                // Zayd reads "هُدًى" as "هُدَنَا": tanween fath on an alif maqsura is said on its own.
                resolved = ZAYD_TANWEEN_MAQSURA.matcher(resolved).replaceAll("ً");
            }
            // Zayd reads the long aa of the name of God only from a written (dagger) alif.
            resolved = AllahNameHelper.withDaggerAlif(resolved);
            if (resolved.indexOf('ة') >= 0) {
                // Zayd swallows a ta marbuta read with a pause ("عَيِّنَة" sounds like "عين");
                // written with an alif he says its fatha.
                resolved = ZAYD_PAUSAL_TA_MARBUTA.matcher(resolved).replaceAll("$1\u064Eا");
            }
        }
        if (resolved.trim().isEmpty()) {
            return;
        }
        try {
            SynthesisParameters segmentParams = new SynthesisParameters();
            double volume = params != null ? params.getVolume() : 1.0;
            if (params != null) {
                segmentParams.setRate(params.getRate());
                segmentParams.setPitch(params.getPitch());
                segmentParams.setSSMLMode(params.getSSMLMode());
            }
            if (VoiceSettings.isEnabled(null) && ConvertSettings.active() == null) {
                // Each voice speaks with its own speed, pitch and volume.
                double[] own = VoiceSettings.speechParameters(voice, lastRequestRate, lastRequestPitch, lastRequestVolume);
                segmentParams.setRate(own[0]);
                segmentParams.setPitch(own[1]);
                volume = own[2];
            }
            segmentParams.setVolume(volume);
            segmentParams.setVoiceProfile(voice);
            AudioFilter.activeVoice = voice;
            if (client instanceof SegmentFinishable) {
                // The volume is applied after loudness normalization, not by the engine (which
                // caps it at twice the voice level).
                ((SegmentFinishable) client).beginSegment(voice, volume);
                segmentParams.setVolume(1.0);
            }
            if (CadenceVoices.speak(FasihCache.app(), resolved, voice, segmentParams.getRate(),
                    segmentParams.getPitch(), client)) {
                return;
            }
            int neural = NeuralVoices.speak(FasihCache.app(), params != null && params.getSSMLMode() ? withoutTags(resolved)
                            : resolved, voice, segmentParams.getRate(),
                    segmentParams.getPitch(), client);
            if (neural == NeuralVoices.FAILED) {
                // a neural voice that cannot speak: an ordinary one says it, rather than nobody
                speakOnce(engine, client, text, NeuralVoices.standIn(FasihCache.app(), voice), params);
            }
            if (neural != NeuralVoices.NOT_NEURAL) {
                return;
            }
            final boolean[] spoke = {false};
            TTSClient watched = new TTSClient() {
                @Override
                public boolean playSpeech(short[] samples) {
                    spoke[0] = true;
                    return client.playSpeech(samples);
                }

                @Override
                public boolean setSampleRate(int sampleRate) {
                    return client.setSampleRate(sampleRate);
                }
            };
            try {
                engine.speak(resolved, segmentParams, watched);
            } catch (RHVoiceException refused) {
                // A piece the engine refuses before saying anything is tried once more with only letters,
                // digits, harakat and plain punctuation, instead of being lost; the log says how long it was, not
                // what it said
                String retry = spoke[0] || SpeechRequests.isStale() ? null : refusedFallback(resolved);
                if (retry == null || retry.equals(resolved) || retry.trim().isEmpty()) {
                    throw refused;
                }
                Log.w(TAG, "The engine refused " + resolved.length() + " characters; read without their symbols");
                engine.speak(retry, segmentParams, client);
            }
        } catch (Exception e) {
            Log.e(TAG, "Speech error", e);
            RHVoiceService.noteFailure("voice " + voice + ": " + e);
        }
    }

    private static final Pattern PAT_TAG = Pattern.compile("<[^>]*>");

    /** The words of an SSML text, for a voice that does not read its tags. */
    static String withoutTags(String ssml) {
        return PAT_TAG.matcher(ssml).replaceAll(" ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&apos;", "'").replace("&amp;", "&");
    }

    /** Everything but letters, digits, harakat, spaces and plain sentence punctuation, left out (tags kept). */
    private static final Pattern PAT_REFUSED_DROP = Pattern.compile(
            "[^\\p{L}\\p{N}_\\s.,!?\u060C\u061F\u0610-\u061A\u064B-\u065F\u0670\u06D6-\u06ED]");
    private static final Pattern PAT_SSML_TEXT = Pattern.compile(">([^<]*)<");

    static String refusedFallback(String text) {
        if (text == null) {
            return null;
        }
        if (text.indexOf('<') >= 0 && text.indexOf('>') >= 0) {
            Matcher m = PAT_SSML_TEXT.matcher(text);
            StringBuffer sb = new StringBuffer(text.length());
            while (m.find()) {
                m.appendReplacement(sb, Matcher.quoteReplacement(">" + PAT_REFUSED_DROP.matcher(m.group(1)).replaceAll(" ") + "<"));
            }
            m.appendTail(sb);
            return sb.toString();
        }
        return PAT_REFUSED_DROP.matcher(text).replaceAll(" ");
    }

    /**
     * Last cleanup before the engine: removes invisible characters and
     * tatweel, puts the shadda before its vowel and removes doubled marks.
     */
    public static String sanitizeResolvedForTts(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = PAT_INVISIBLE_TTS.matcher(text).replaceAll("");
        if (result.indexOf('ـ') >= 0) {
            result = result.replace("ـ", "");
        }
        if (result.indexOf('ّ') >= 0) {
            result = PAT_VOWEL_BEFORE_SHADDA.matcher(result).replaceAll("ّ$1");
        }
        if (hasArabic(result)) {
            result = PAT_DUP_DIAC.matcher(result).replaceAll("$1");
        }
        return result;
    }

    private static boolean hasArabicIndicDigit(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= '\u0660' && c <= '\u0669') || (c >= '\u06F0' && c <= '\u06F9')) {
                return true;
            }
        }
        return false;
    }
}
