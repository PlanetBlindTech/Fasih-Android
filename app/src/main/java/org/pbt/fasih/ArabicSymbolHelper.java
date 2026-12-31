package org.pbt.fasih;

import android.content.Context;
import android.os.Process;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Text clean-up before synthesis (invisible characters, decorative symbols, divider lines),
 * fixes for numbers the diacritizer gets wrong, and voice warm-up so the first sentence spoken
 * with a voice is not delayed by loading it.
 */
public final class ArabicSymbolHelper {
    private static final Pattern PAT_INVISIBLE = Pattern.compile("[\\u00AD\\u061C\\u200B\\u200C\\u200E\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF]+");
    private static final Pattern PAT_WEIRD_SPACES = Pattern.compile("[\\u00A0\\u2000-\\u200A\\u202F\\u205F\\u3000]+");
    private static final Pattern PAT_DECORATIVE = Pattern.compile("[~\\u301C\\uFF5E\\u0640\\uFD3E\\uFD3F\\u06DD\\u06DE\\u06E9^`|\\u00A6\\u2022\\u2023\\u2043\\u204C\\u204D\\u2219\\u2500-\\u25FF\\u2605\\u2606\\u2610-\\u2612\\u2720-\\u2757\\u2765-\\u2767\\u2794-\\u27BE]");
    private static final Pattern PAT_DIVIDER_RUNS = Pattern.compile("(?:[-=*#_\\\\<>]{3,}|/{3,}|\\.{4,})");
    private static final Pattern PAT_EDGE_UNDERSCORE = Pattern.compile("(?<!\\S)_+|_+(?!\\S)");
    private static final Pattern PAT_LEADING_PLUS = Pattern.compile("(?<![\\p{L}\\p{N}_+])\\+\\s*(?=[0-9\\u0660-\\u0669\\u06F0-\\u06F9])");
    private static final Pattern PAT_STRAY_ZWJ_VS = Pattern.compile("[\\u200C\\u200D\\uFE0E\\uFE0F]+");
    private static final Pattern PAT_MULTI_SPACE = Pattern.compile("[ \\t]{2,}");
    private static final Pattern PAT_LEAD_BOUNDARY_PUNCT = Pattern.compile("^[\\s,\\u060C;\\u061B:]+|^(?:[.!?\\u061F]+)(?:\\s+|$)");
    private static final Pattern PAT_WAAHID_DIAC = Pattern.compile("(?<=^|[^\\p{L}])\\u0648[\\u064B-\\u065F\\u0670]*(?:\\u0627[\\u064B-\\u065F\\u0670]+\\u062D([\\u064B-\\u065F\\u0670]*)|[\\u0623\\u0625][\\u064B-\\u065F\\u0670]*\\u062D\\u0650)\\u062F");
    private static final Pattern PAT_ITHN_DIAC = Pattern.compile("(?<=^|[^\\p{L}])(?<!\u0644[\\u064B-\\u0652])[\\u0627\\u0623\\u0625][\\u064B-\\u065F\\u0670]*\\u062B[\\u064B-\\u065F\\u0670]*\\u0646([\\u064B-\\u065F\\u0670]*(?:\\u0627[\\u064B-\\u065F\\u0670]*\\u0646|\\u062A[\\u064B-\\u065F\\u0670]*\\u0627[\\u064B-\\u065F\\u0670]*\\u0646|\\u0627|\\u062A[\\u064B-\\u065F\\u0670]*\\u0627)(?![\\p{L}]))");
    private static final String[] DIGIT_WORDS = {"صِفْر", "وَاحِد", "إِثْنَان", "ثَلَاثَة", "أَرْبَعَة", "خَمْسَة", "سِتَّة", "سَبْعَة", "ثَمَانِيَة", "تِسْعَة"};

    private static final Object WARM_LOCK = new Object();
    /** Voices already loaded once, per engine instance. */
    private static final Map<TTSEngine, Set<String>> WARMED_VOICES = new WeakHashMap<>();
    private static final AtomicBoolean PREWARM_RUNNING = new AtomicBoolean(false);
    /** A voice to warm up first; set by the service, taken by the warm-up thread. */
    private static volatile String pendingPriorityVoice = null;

    /** At most this many voices are warmed up per run, within this time. */
    private static final int MAX_VOICES_PER_RUN = 4;
    private static final long RUN_TIME_LIMIT_MS = 30000;
    /** A warm-up starts only after this long without any request (see RHVoiceService.quietForMs). */
    private static final long QUIET_BEFORE_WARMUP_MS = 1500;

    /** Throws the warm-up audio away. */
    private static final TTSClient DISCARD_CLIENT = new TTSClient() {
        @Override
        public boolean playSpeech(short[] samples) {
            return true;
        }

        @Override
        public boolean setSampleRate(int sampleRate) {
            return true;
        }
    };

    private ArabicSymbolHelper() {
    }

    public static boolean isPunctuationOnlyChunk(String text) {
        return EmojiPipelineHelper.isPunctuationOnlyChunk(text);
    }

    /** The Arabic name of a text that is one digit (Western, Arabic-Indic or Persian), else null. */
    public static String getSingleDigitName(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        String trimmed = cleanInvisible(text).trim();
        if (trimmed.length() != 1) {
            return null;
        }
        char c = trimmed.charAt(0);
        if (c >= '0' && c <= '9') {
            return DIGIT_WORDS[c - '0'];
        }
        if (c >= '\u0660' && c <= '\u0669') {
            return DIGIT_WORDS[c - '\u0660'];
        }
        if (c >= '\u06F0' && c <= '\u06F9') {
            return DIGIT_WORDS[c - '\u06F0'];
        }
        return null;
    }

    /** Drops commas, colons and sentence-end marks a chunk starts with. */
    public static String stripLeadingBoundaryPunctuation(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        return PAT_LEAD_BOUNDARY_PUNCT.matcher(text).replaceFirst("");
    }

    /** Corrects the diacritics the diacritizer puts on "واحد" and "اثنان/اثنتان". */
    public static String fixPostDiacritizerNumbers(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        if (text.indexOf('\u062D') >= 0) {
            Matcher m = PAT_WAAHID_DIAC.matcher(text);
            StringBuffer out = new StringBuffer();
            while (m.find()) {
                String vowel = m.group(1) != null ? m.group(1) : "\u0650";
                m.appendReplacement(out, "وَاح" + Matcher.quoteReplacement(vowel) + "د");
            }
            m.appendTail(out);
            text = out.toString();
        }
        if (text.indexOf('\u062B') >= 0) {
            return PAT_ITHN_DIAC.matcher(text).replaceAll("إِثْن$1");
        }
        return text;
    }

    /** Removes invisible formatting characters and turns unusual spaces into ordinary ones. */
    public static String cleanInvisible(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        return PAT_WEIRD_SPACES.matcher(PAT_INVISIBLE.matcher(text).replaceAll("")).replaceAll(" ");
    }

    /** Removes joiners and variation selectors left over after emoji handling. */
    public static String cleanPostEmoji(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        return PAT_MULTI_SPACE.matcher(PAT_STRAY_ZWJ_VS.matcher(text).replaceAll("")).replaceAll(" ");
    }

    public static String preprocessContinuous(String text) {
        return preprocessContinuous(text, true);
    }

    /**
     * Clean-up for running text: invisible characters, tatweel, divider lines (-----, =====),
     * decorative symbols (emojis are kept), underscores at word edges, and optionally a "+" before
     * a number, which is read as "زائد".
     */
    public static String preprocessContinuous(String text, boolean readLeadingPlus) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String cleaned = cleanInvisible(text).replace("\u0640", "");
        cleaned = PAT_DIVIDER_RUNS.matcher(cleaned).replaceAll(" ");
        cleaned = EmojiPipelineHelper.stripDecorativePreservingEmojis(cleaned, PAT_DECORATIVE);
        cleaned = PAT_EDGE_UNDERSCORE.matcher(cleaned).replaceAll(" ");
        if (readLeadingPlus) {
            Matcher m = PAT_LEADING_PLUS.matcher(cleaned);
            if (m.find()) {
                cleaned = m.replaceAll(" زَائِدٌ ");
            }
        }
        return PAT_MULTI_SPACE.matcher(cleaned).replaceAll(" ");
    }

    private static String voiceKey(String voice) {
        return voice == null ? "" : voice.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean isVoiceWarmed(TTSEngine engine, String voice) {
        String key = voiceKey(voice);
        if (engine == null || key.isEmpty()) {
            return false;
        }
        synchronized (WARM_LOCK) {
            Set<String> warmed = WARMED_VOICES.get(engine);
            return warmed != null && warmed.contains(key);
        }
    }

    private static void markVoiceWarmed(TTSEngine engine, String voice) {
        String key = voiceKey(voice);
        if (engine == null || key.isEmpty()) {
            return;
        }
        synchronized (WARM_LOCK) {
            Set<String> warmed = WARMED_VOICES.get(engine);
            if (warmed == null) {
                warmed = new HashSet<>();
                WARMED_VOICES.put(engine, warmed);
            }
            warmed.add(key);
        }
    }

    /** {@code voice} was freed (see {@link TTSEngine#releaseVoice}): it is to be loaded ahead again when it is chosen. */
    static void forgetWarmed(TTSEngine engine, String voice) {
        synchronized (WARM_LOCK) {
            Set<String> warmed = WARMED_VOICES.get(engine);
            if (warmed == null) {
                return;
            }
            for (java.util.Iterator<String> it = warmed.iterator(); it.hasNext(); ) {
                for (String part : it.next().split("\\+")) {
                    if (part.trim().equals(voiceKey(voice))) {
                        it.remove();
                        break;
                    }
                }
            }
        }
    }

    /** One letter in the voice's script: speaking it loads the voice. */
    private static String warmUpTextFor(TTSEngine engine, String voice) {
        try {
            List<VoiceInfo> voices = engine.getVoices();
            if (voices == null) {
                return "ا";
            }
            for (VoiceInfo info : voices) {
                if (info == null || !voice.equalsIgnoreCase(info.getName())) {
                    continue;
                }
                LanguageInfo language = info.getLanguage();
                if (language == null) {
                    return "ا";
                }
                String code = language.getAlpha2Code();
                if (code != null && !"ar".equalsIgnoreCase(code)) {
                    return "a";
                }
                String name = language.getName();
                return name == null || name.toLowerCase(Locale.ROOT).startsWith("arabic") ? "ا" : "a";
            }
            return "ا";
        } catch (Throwable t) {
            return "ا";
        }
    }

    /** Loads {@code voice} by speaking one silent letter; false when it was already loaded or failed. */
    public static boolean warmUpSingleVoice(TTSEngine engine, String voice) {
        if (engine == null || voice == null || voice.trim().isEmpty()) {
            return false;
        }
        String name = voice.trim();
        if (NeuralVoices.isOutsideEngine(name) || isVoiceWarmed(engine, name)) {
            return false;
        }
        try {
            SynthesisParameters params = new SynthesisParameters();
            params.setVoiceProfile(name);
            params.setRate(1.0);
            params.setPitch(1.0);
            params.setVolume(0.0);
            engine.speak(warmUpTextFor(engine, name), params, DISCARD_CLIENT);
            markVoiceWarmed(engine, name);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Loads the default primary voice, so the engine is ready to speak as soon as it can be. */
    static void warmUpPrimaryVoice(final Context context, TTSEngine engine) {
        try {
            String primary = VoiceSelectorHelper.resolveVoice(context, null);
            warmUpSingleVoice(engine, primary == null || primary.isEmpty() ? "Zayd" : primary);
            if (CadenceVoices.isCadence(primary) || CadenceVoices.isCadence(VoiceSelectorHelper.resolveSecondaryVoice(context))) {
                CadenceVoices.prepare(context);
            }
            NeuralVoices.prepare(context, primary);
            final String secondary = VoiceSelectorHelper.resolveSecondaryVoice(context);
            if (NeuralVoices.isNeural(secondary)) {
                // the engine is ready with the main voice; this one follows on its own
                new Thread(() -> NeuralVoices.prepare(context, secondary), "Neural-Prepare").start();
            }
        } catch (Throwable ignored) {
        }
    }

    /** {@code priorityVoice} (if any), then the default primary and secondary voices, not yet loaded. */
    public static List<String> getUnwarmedVoices(Context context, TTSEngine engine, String priorityVoice) {
        if (engine == null) {
            return Collections.emptyList();
        }
        Set<String> candidates = new LinkedHashSet<>();
        if (priorityVoice != null && !priorityVoice.trim().isEmpty()) {
            candidates.add(priorityVoice.trim());
        }
        if (context != null) {
            try {
                String primary = VoiceSelectorHelper.resolveVoice(context, null);
                if (primary != null && !primary.isEmpty()) {
                    candidates.add(primary);
                }
                String secondary = VoiceSelectorHelper.resolveSecondaryVoice(context);
                if (secondary != null && !secondary.isEmpty()) {
                    candidates.add(secondary);
                }
            } catch (Throwable ignored) {
            }
        }
        List<String> unwarmed = new ArrayList<>();
        for (String voice : candidates) {
            if (!NeuralVoices.isOutsideEngine(voice) && !isVoiceWarmed(engine, voice)) {
                unwarmed.add(voice);
            }
        }
        return unwarmed;
    }

    /**
     * Loads the voices that will be needed, one at a time, on a low-priority thread, borrowing the
     * engine only while nothing is being spoken. A voice passed while a run is active is warmed up
     * by that run or by a new run right after it.
     */
    public static void scheduleAllVoicesWarmup(final RHVoiceService service,
                                               final RHVoiceService.TtsManager ttsManager,
                                               String priorityVoice) {
        if (service == null || ttsManager == null) {
            return;
        }
        if (priorityVoice != null && !priorityVoice.trim().isEmpty()) {
            pendingPriorityVoice = priorityVoice.trim();
        }
        if (!PREWARM_RUNNING.compareAndSet(false, true)) {
            return;
        }
        Thread thread = new Thread(() -> {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            } catch (Throwable ignored) {
            }
            try {
                warmUpVoices(service, ttsManager);
            } catch (Throwable t) {
                android.util.Log.w("Fasih.ArabicSymbolHelper", "The voices were not prepared", t);
            } finally {
                PREWARM_RUNNING.set(false);
            }
            // A voice requested while this run was finishing gets a run of its own.
            String next = pendingPriorityVoice;
            if (next != null && ttsManager.isEngineReady()) {
                pendingPriorityVoice = null;
                scheduleAllVoicesWarmup(service, ttsManager, next);
            }
        }, "RHVoice-AllVoiceWarm");
        thread.setDaemon(true);
        thread.start();
    }

    private static void warmUpVoices(RHVoiceService service, RHVoiceService.TtsManager ttsManager)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + RUN_TIME_LIMIT_MS;
        Thread.sleep(500);
        int warmed = 0;
        while (System.currentTimeMillis() < deadline && warmed < MAX_VOICES_PER_RUN && ttsManager.isEngineReady()) {
            if (service.isSpeaking() || service.quietForMs() < QUIET_BEFORE_WARMUP_MS) {
                Thread.sleep(250);
                continue;
            }
            RHVoiceService.Tts tts = ttsManager.acquireForPrewarm();
            if (tts == null) {
                Thread.sleep(200);                       // the engine is busy or reloading
                continue;
            }
            String priority = pendingPriorityVoice;
            pendingPriorityVoice = null;
            prepareNeural(service, priority);
            List<String> unwarmed;
            try {
                service.recycleEngineIfCrowded(tts, false, priority);
                unwarmed = getUnwarmedVoices(service, tts.engine, priority);
                if (!unwarmed.isEmpty()) {
                    warmUpSingleVoice(tts.engine, unwarmed.get(0));
                    markVoiceWarmed(tts.engine, unwarmed.get(0));   // one that failed is not tried again and again
                    warmed++;
                }
            } finally {
                ttsManager.release(tts);
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);   // a waiting request may have raised it
            }
            if (unwarmed.isEmpty()) {
                // Then each installed voice whose level is not known yet is measured, one at a time,
                // so none changes level while it reads
                if (!calibrateNextVoice(service)) {
                    return;
                }
                warmed++;
            }
            Thread.sleep(80);                            // let a waiting request take the engine
        }
    }

    /**
     * The neural voice an app has just chosen, else the chosen main and secondary ones, loaded ahead on a thread of
     * its own at normal priority: speech that comes meanwhile waits for it.
     */
    private static void prepareNeural(Context context, String chosen) {
        final String[] voices = chosen != null && !chosen.isEmpty() ? new String[]{chosen}
                : new String[]{VoiceSelectorHelper.resolveVoice(context, null), VoiceSelectorHelper.resolveSecondaryVoice(context)};
        for (final String voice : voices) {
            if (NeuralVoices.isNeural(voice) && !NeuralVoices.isLoaded(voice)) {
                new Thread(() -> NeuralVoices.prepare(context, voice), "Neural-Prepare").start();
            }
        }
    }

    /**
     * Measures the level of the next installed voice that has none; false when there is none left. It speaks
     * silently with an engine of its own, never with the one that reads: a request never waits for it, and it stops
     * (to be tried again later) as soon as a request comes.
     */
    private static boolean calibrateNextVoice(RHVoiceService service) {
        if (service.isSpeaking() || service.quietForMs() < CALIBRATION_QUIET_MS) {
            return true;                                 // try again when it is quiet
        }
        TTSEngine own = null;
        try {
            for (VoiceCatalog.InstalledVoice voice : VoiceCatalog.getInstalledAllVoices(service)) {
                String name = voice != null ? voice.engineName : null;
                if (name == null || NeuralVoices.isOutsideEngine(name) || CALIBRATION_TRIED.contains(name)
                        || !LoudnessNormalizer.needsMeasurement(service, name)) {
                    continue;
                }
                CALIBRATION_TRIED.add(name);             // once per process, unless a request interrupted it
                own = service.newEngine();
                boolean arabic = voice.isArabic;
                LoudnessNormalizer.calibrate(service, own, name, arabic,
                        () -> service.isSpeaking() || service.quietForMs() < CALIBRATION_QUIET_MS);
                if (service.isSpeaking() || service.quietForMs() < CALIBRATION_QUIET_MS) {
                    CALIBRATION_TRIED.remove(name);
                }
                return true;
            }
            return false;
        } catch (Throwable t) {
            return false;
        } finally {
            if (own != null) {
                own.shutdown();
            }
        }
    }

    private static final long CALIBRATION_QUIET_MS = 4000;
    private static final Set<String> CALIBRATION_TRIED = java.util.Collections.newSetFromMap(
            new java.util.concurrent.ConcurrentHashMap<>());

    public static void boostAudioThread() {
        boostAudioThreadPriority();
    }

    /** Raises the calling thread to audio priority; returns its previous priority. */
    public static int boostAudioThreadPriority() {
        try {
            int previous = Process.getThreadPriority(Process.myTid());
            if (previous > Process.THREAD_PRIORITY_AUDIO) {
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
            }
            return previous;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Audio priority for a thread of ours that speech is waiting for. */
    static void hurry(int thread) {
        try {
            Process.setThreadPriority(thread, Process.THREAD_PRIORITY_AUDIO);
        } catch (Throwable ignored) {
        }
    }

    public static void restoreThreadPriority(int priority) {
        if (priority != Process.THREAD_PRIORITY_AUDIO) {
            try {
                Process.setThreadPriority(priority);
            } catch (Throwable ignored) {
            }
        }
    }
}
