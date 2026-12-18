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
        // °C and currency codes in Arabic text, before the Latin letters go to the other voice
        prepared = AddonNumbers.preLatin(prepared);
        boolean digitsForSecondary = shouldKeepDigitsForSecondary(service);

        boolean diacritize = true;
        boolean pausalEnding = true;
        if (service != null) {
            try {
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
        for (int i = 0; i < count; i++) {
            BilingualSegmenter.Segment segment = segments.get(i);
            String piece = segment.text;
            boolean numberSlot = piece != null && piece.length() == 1 && NumberRoutingHelper.isSlotChar(piece.charAt(0));
            if (!numberSlot) {
                if (segment.isArabic) {
                    // Only the last segment of the chunk ends where speech stops.
                    piece = FasihPrepHelper.arabicCore(service, piece, diacritize, pausalEnding, i == count - 1);
                } else if (!hasEmoji(piece)) {
                    piece = ArabicSymbolHelper.preprocessContinuous(piece, !hasLatin(piece));
                }
            }
            sb.append(piece);
        }
        return FasihPrepHelper.unprotectLatin(sb.toString(), protectedLatin);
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
        for (int i = 0; i < count; i++) {
            BilingualSegmenter.Segment segment = segments.get(i);
            String segmentText = segment.text;
            if (segmentText == null || segmentText.trim().isEmpty()) {
                continue;
            }
            String voice = segment.voice != null
                    ? segment.voice
                    : (segment.isArabic ? primary : VoiceSelectorHelper.resolveSecondaryVoice(service));
            if (voice == null || voice.isEmpty()) {
                voice = primary;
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
                if (!isArabicVoice(service, voice) && EnglishTimeReader.isEnglishVoice(service, voice)) {
                    number = EnglishTimeReader.apply(number);
                }
                prepared.add(new PreparedSegment(finishForEngine(service, voice, number), voice, numberParams));
                continue;
            }

            String ready;
            SynthesisParameters segmentParams;
            if (bilingualPrimary && !segment.isArabic && !hasEmoji(segmentText)
                    && (voice.equals(primary) || !isArabicVoice(service, voice))) {
                String trimmed = segmentText.trim();
                ready = trimmed.length() == 1 && Character.isLetter(trimmed.charAt(0)) && trimmed.charAt(0) < 0x250
                        ? EnPrep.letterNames(trimmed)            // no Latin letter names in its language
                        : EnPrep.enBilingual(prepareBilingualDigits(segmentText));
                voice = primary;
                segmentParams = params;
            } else if (isArabicVoice(service, voice)) {
                ready = EmojiPipelineHelper.replaceAndDiacritizeArabicEmojiChunk(service, segmentText);
                if (hasDigit(ready)) {
                    ready = ArabicTextNormalizer.normalize(ready, false);
                }
                if (ready != null && ready.length() > 1 && ArabicTextNormalizer.getSingleCharName(ready) == null) {
                    ready = ArabicSymbolHelper.cleanPostEmoji(
                            ArabicSymbolHelper.preprocessContinuous(ready, !hasLatin(ready)));
                }
                segmentParams = params;
            } else {
                segmentParams = getSecondaryParameters(service, params);
                ready = prepareSecondaryText(service, voice, segmentText);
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
        return new PreparedChunk(prepared, primary, false);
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
        if (text == null || !hasDigit(text)) {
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
    private static String prepareSecondaryText(RHVoiceService service, String voice, String text) {
        return prepareSecondaryText(text, LatinTextNormalizer.languageOfVoice(service, voice));
    }

    /** {@code text} ready for a voice of {@code language} (its language folder, or null if unknown). */
    static String prepareSecondaryText(String text, String language) {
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
        if (text == null || text.trim().isEmpty() || voice == null) {
            return null;
        }
        // SSML goes to the engine as it is; its markup must not be touched.
        String resolved = params != null && params.getSSMLMode() ? text : prepareSecondaryText(service, voice, text);
        if (resolved == null || resolved.trim().isEmpty()) {
            return null;
        }
        List<PreparedSegment> prepared = new java.util.ArrayList<>(1);
        prepared.add(new PreparedSegment(resolved, voice, getSecondaryParameters(service, params)));
        return new PreparedChunk(prepared, voice, true);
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

    private static void speakChunk(TTSEngine engine, TTSClient client, String text, String voice,
                                   SynthesisParameters params) {
        if (text == null) {
            return;
        }
        String resolved = sanitizeResolvedForTts(
                NumberRoutingHelper.resolveAllSlots(UserDictEngine.resolveAllPlaceholders(text)));
        if ("Zayd".equalsIgnoreCase(voice)) {
            // The bundled Zayd voice does not know alif wasla, and wants tanween fath without the alif.
            if (resolved.indexOf('ٱ') >= 0) {
                resolved = resolved.replace('ٱ', 'ا');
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
                // Fasih 2.2: a piece the engine refuses before saying anything is tried once more with only letters,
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
        }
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
