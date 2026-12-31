package org.pbt.fasih;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.speech.tts.SynthesisCallback;
import android.speech.tts.SynthesisRequest;
import android.speech.tts.TextToSpeech;
import android.speech.tts.TextToSpeechService;
import android.speech.tts.Voice;
import android.util.Log;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.PreferenceManager;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class RHVoiceService extends TextToSpeechService {

    /** The text is the correction being written in the dictionary: said as it will be once saved. For this app only. */
    static final String KEY_PARAM_READING = "org.pbt.fasih.param_reading";
    public static final String KEY_PARAM_TEST_VOICE = "org.pbt.fasih.param_test_voice";
    public static final String ACTION_CHECK_DATA = "org.pbt.fasih.ACTION_CHECK_DATA";
    public static final String ACTION_CONFIG_CHANGE = "org.pbt.fasih.ACTION_CONFIG_CHANGE";

    private static final String TAG = "FasihTTS";

    /** Release the engine and the diacritizer after 30 minutes without speech. */
    private static final long IDLE_RELEASE_DELAY_MS = 30 * 60 * 1000;
    /** After the last client unbinds, release sooner (10 minutes). */
    private static final long UNBIND_RELEASE_DELAY_MS = 10 * 60 * 1000;

    private static final int ENGINE_SAMPLE_RATE = 24000;
    private static final String TATWEEL = "ـ";
    /** Pauses shorter than this are left to the natural gap between chunks. */
    private static final int MIN_INSERTED_PAUSE_MS = 23;
    /** The longest pause a person can choose, a little longer at a slow speed. */
    private static final int LONGEST_PAUSE_MS = PronunciationRules.CUSTOM_MS_MAX * 13 / 10;
    /** The least Android's own player keeps in its buffer (BlockingAudioTrack.MIN_AUDIO_BUFFER_SIZE). */
    private static final int TRACK_LEAST_BYTES = 8192;
    /** Roughly what the gate/segment flush already adds between chunks. */
    private static final int PAUSE_OVERLAP_MS = 20;

    /** The engine, held by whoever uses it now: null here while a request or a warm-up has it. */
    static final class Tts {
        TTSEngine engine;

        Tts(TTSEngine engine) {
            this.engine = engine;
        }

        Tts lend() {
            Tts lent = new Tts(engine);
            engine = null;
            return lent;
        }
    }

    /**
     * Owns the single native engine. A synthesis request borrows it with
     * {@link #acquireForSynthesis()} and gives it back with {@link #release(Tts)}.
     * Voice pre-warming borrows it too ({@link #acquireForPrewarm()}); synthesis
     * waits for a running warm-up to hand the engine back.
     */
    public static class TtsManager {
        private Tts tts;
        private boolean done;
        private boolean warming;
        private int warmingThread;
        /** A request is speaking with the engine: it comes back when the request ends. */
        private boolean inUse;

        private void waitWhileWarmingLocked() {
            if (!done && warming) {
                // The voice loads on a background thread, which Android gives little time: not while speech waits for it.
                ArabicSymbolHelper.hurry(warmingThread);
            }
            while (!done && warming) {
                try {
                    wait(50);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }

        public synchronized void reset(Tts newTts) {
            if (newTts == null) {
                throw new IllegalArgumentException();
            }
            if (done) {
                // The service was destroyed while this engine was loading: nobody would ever shut it down.
                if (newTts.engine != null) {
                    newTts.engine.shutdown();
                    newTts.engine = null;
                }
                return;
            }
            if (tts != null && tts.engine != null) {
                tts.engine.shutdown();
            }
            tts = newTts;
        }

        public synchronized void destroy() {
            done = true;
            if (tts != null && tts.engine != null) {
                tts.engine.shutdown();
            }
            warming = false;
            inUse = false;
            tts = null;
            notifyAll();
        }

        public synchronized void unload() {
            if (tts != null && tts.engine != null) {
                try {
                    tts.engine.shutdown();
                } catch (Throwable ignored) {
                }
                tts.engine = null;
            }
            warming = false;
            inUse = false;
            notifyAll();
        }

        public synchronized boolean isEngineReady() {
            // Held by a request or a warm-up it is still "ready": it comes back, and a second one must not be opened.
            return !done && tts != null && (tts.engine != null || warming || inUse);
        }

        public synchronized Tts acquireForSynthesis() {
            waitWhileWarmingLocked();
            if (done || tts == null || tts.engine == null) {
                return null;
            }
            inUse = true;
            return tts.lend();
        }

        public synchronized Tts acquireForPrewarm() {
            if (done || tts == null || tts.engine == null) {
                return null;
            }
            warming = true;
            warmingThread = android.os.Process.myTid();
            return tts.lend();
        }

        public synchronized void release(Tts usedTts) {
            if (usedTts == null || usedTts.engine == null) {
                throw new IllegalArgumentException();
            }
            if (done || (tts != null && tts.engine != null)) {
                usedTts.engine.shutdown();
            } else {
                tts = usedTts.lend();
            }
            warming = false;
            inUse = false;
            notifyAll();
        }
    }

    private final TtsManager ttsManager = new TtsManager();
    private volatile boolean speaking = false;
    /** The language and voice folders, found by {@link #initializeEngine}. */
    private volatile List<String> paths = new ArrayList<>();
    private Handler handler;
    private volatile ArabicDiacritizer diacritizer;
    /**
     * Set first in {@link #onDestroy}. A load or a request may still be running then: it must not leave an engine
     * behind, nor a timer that later frees the neural and Cadence voices of the next service while they speak.
     */
    private volatile boolean destroyed;

    private final Object initLock = new Object();
    private volatile boolean isInitComplete = false;

    private final Runnable idleReleaseRunnable = () ->
            new Thread(this::releaseIfIdle, "RHVoice-IdleRelease").start();

    /**
     * Prepares the next chunk while the current one is spoken. It runs at normal priority (not the
     * audio priority of the synthesis thread), so it never competes with the sound being produced.
     */
    private final ExecutorService prefetchExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(() -> {
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT);
            } catch (Throwable ignored) {
            }
            r.run();
        }, "RHVoice-Prefetch");
        t.setDaemon(true);
        return t;
    });
    private volatile Future<?> currentPrefetchFuture = null;

    private DictionaryManager.UserDict userDictionary;

    private final BroadcastReceiver configReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            PronunciationRules.reload(RHVoiceService.this);
            if (userDictionary != null) {
                // Reloads only when the dictionary file actually changed.
                userDictionary.checkAndReload();
            }
            // Default entries stopped or replaced from the default dictionary screen.
            final Context appContext = getApplicationContext();
            new Thread(() -> DictionaryManager.refreshDefaultRules(appContext), "fasih-default-dict").start();
            // Not on the main thread: this can wait for a model that is loading or for voice files being rewritten.
            ConsonantRepairHelper.submitReload(() -> {
                if (destroyed) {
                    return;
                }
                try {
                    syncDiacritizerModel();
                    if (ConsonantRepairHelper.shouldReloadEngine(RHVoiceService.this, intent)) {
                        reloadEngineAfterRepair();
                    } else {
                        kickVoiceWarmup(null);
                    }
                } catch (Throwable t) {
                    Log.e(TAG, "The new settings could not be applied", t);
                }
            });
        }
    };

    private volatile boolean clientBound;

    private boolean diacritizationWanted() {
        try {
            return PreferenceManager.getDefaultSharedPreferences(getApplicationContext()).getBoolean("diacritize_arabic", true);
        } catch (Throwable t) {
            return true;
        }
    }

    private boolean diacritizerReady() {
        ArabicDiacritizer marks = diacritizer;                // onDestroy can take it away meanwhile
        return marks != null && (!diacritizationWanted() || !marks.isStillLoading() && marks.isLoaded());
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_BACKGROUND) {
            releaseWhenMemoryLow();
        }
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        releaseWhenMemoryLow();
    }

    /**
     * Low memory frees the engine only when no app is using Fasih. While a screen reader is bound, unloading it here
     * (new in 1.1) meant that the next item it read waited for every voice to load again: silence after changing
     * apps or a long quiet. 1.0 never did this.
     */
    private void releaseWhenMemoryLow() {
        if (handler != null && !clientBound) {
            handler.removeCallbacks(idleReleaseRunnable);
            handler.post(idleReleaseRunnable);
        }
    }

    private void releaseIfIdle() {
        synchronized (initLock) {
            if (destroyed) {
                return;                                   // what is loaded now belongs to the service that followed
            }
            if (speaking || clientBound) {
                scheduleIdleRelease(IDLE_RELEASE_DELAY_MS);
                return;
            }
            Log.i(TAG, "Releasing TTS engine and diacritizer after the idle timeout to save RAM and battery");
            if (diacritizer != null) {
                diacritizer.release();
            }
            ttsManager.unload();
            NeuralVoices.release();
            CadenceVoices.release();
            isInitComplete = false;
        }
    }

    private void scheduleIdleRelease(long delayMs) {
        if (destroyed || clientBound && delayMs == IDLE_RELEASE_DELAY_MS) {
            return;
        }
        if (handler != null) {
            handler.removeCallbacks(idleReleaseRunnable);
            handler.postDelayed(idleReleaseRunnable, delayMs);
        }
    }

    private void cancelIdleRelease() {
        if (handler != null) {
            handler.removeCallbacks(idleReleaseRunnable);
        }
    }

    private boolean modelsReady() {
        return isInitComplete && ttsManager.isEngineReady() && diacritizerReady();
    }

    /** Loads running or about to run (see {@link #triggerModelPreload}). */
    private final AtomicInteger preloads = new AtomicInteger();

    private void triggerModelPreload() {
        cancelIdleRelease();
        preloads.incrementAndGet();
        new Thread(() -> {
            try {
                preloadModels();
            } finally {
                preloads.decrementAndGet();
            }
        }, "RHVoice-Preload").start();
    }

    private void preloadModels() {
        ArabicSymbolHelper.boostAudioThread();
        synchronized (initLock) {
            if (destroyed || modelsReady()) {
                return;
            }
            long start = System.currentTimeMillis();
            try {
                loadModelsLocked(true);
                isInitComplete = true;
                Log.i(TAG, "Models preloaded and warmed up in " + (System.currentTimeMillis() - start) + "ms");
                kickVoiceWarmup(null);
            } catch (Throwable t) {
                Log.e(TAG, "Preload failed", t);
            } finally {
                scheduleIdleRelease(IDLE_RELEASE_DELAY_MS);
            }
        }
    }

    /**
     * Loads everything speech needs, with {@link #initLock} held. The native engine (voices and
     * their warm-up) loads on a thread of its own while the dictionaries and the diacritizer load
     * here, so a cold start takes about as long as the slower of the two instead of their sum.
     *
     * @param warmUp also run the diacritizer once, so the first request does not pay for it
     */
    private void loadModelsLocked(boolean warmUp) {
        // Assets first: both the engine and the diacritizer read the copied files.
        AssetExtractor.copyAssets(getApplicationContext());
        Thread engineThread = null;
        if (!ttsManager.isEngineReady()) {
            engineThread = new Thread(() -> {
                ArabicSymbolHelper.boostAudioThread();
                initializeEngine();
            }, "RHVoice-EngineInit");
            engineThread.start();
        }
        try {
            DictionaryManager.loadDefault(getApplicationContext());
            if (warmUp) {
                DictionaryManager.initEmojiAsync(getApplicationContext());
            }
            ArabicDiacritizer marks = diacritizer;
            if (marks == null) {
                return;                                   // the service was destroyed meanwhile
            }
            if (!diacritizationWanted()) {
                Log.i(TAG, "Automatic diacritization is off: the diacritizer loads when it is first needed");
            } else if (warmUp) {
                if (marks.load()) {
                    marks.warmup();
                }
            } else if (!marks.isLoaded()) {
                marks.load();
            }
            if (destroyed) {
                marks.release();                          // onDestroy may have come before the load began
            }
        } finally {
            joinUninterruptibly(engineThread);
        }
    }

    private static void joinUninterruptibly(Thread thread) {
        if (thread == null) {
            return;
        }
        boolean interrupted = false;
        while (thread.isAlive()) {
            try {
                thread.join();
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Waits until this request can be spoken. It waits for the engine, but for the diacritizer only a short while:
     * after a cold start the first words are heard without its marks rather than late, or never (a screen reader
     * that moves on stops the request). A request stopped meanwhile stops waiting at once.
     */
    private void waitForModels(RequestOutput output) {
        final long start = android.os.SystemClock.uptimeMillis();
        final boolean converting = ConvertSettings.converting();   // a sound file is never made without its marks
        if (preloads.get() == 0) {
            triggerModelPreload();
        }
        while (stillWanted(output)) {
            boolean engine = ttsManager.isEngineReady();
            if (engine && (diacritizerReady() || !converting && (barqReadsMeanwhile()
                    || android.os.SystemClock.uptimeMillis() - start >= DIACRITIZER_WAIT_MS))) {
                return;
            }
            if (preloads.get() == 0) {
                return;                                   // the load ended: whatever it gave is what there is
            }
            android.os.SystemClock.sleep(10);
        }
    }

    private static final long DIACRITIZER_WAIT_MS = 3000;

    /**
     * False when this request has been stopped. A stop that came while it had not begun may have been meant for the
     * one before: Android is asked by beginning the sound now (see {@link RequestOutput}).
     */
    private boolean stillWanted(RequestOutput output) {
        if (!SpeechRequests.isStale()) {
            return true;
        }
        if (destroyed || output.asked()) {
            return false;
        }
        // The sound keeps the rate it began with (48 kHz or not), so the filter made here is the one that will be used.
        output.filter = new AudioFilter(getApplicationContext(), ENGINE_SAMPLE_RATE, null);
        return openOutput(output, output.filter.getEffectiveSampleRate(ENGINE_SAMPLE_RATE));
    }

    /** Begins the sound of a request; once Android accepts it, a stop from before no longer counts. */
    private boolean openOutput(RequestOutput output, int sampleRate) {
        if (!output.open(sampleRate)) {
            speaking = false;                             // Android has stopped it: its onStop() may not have come yet
            return false;
        }
        speaking = true;
        if (destroyed || SpeechRequests.isStale()) {
            speaking = false;                             // stopped since: onStop() counts before it clears "speaking"
            return false;
        }
        return true;
    }

    /** Rawi has been loading for a while: the text is read now, with Barq's marks (as in Fasih for NVDA 3.1.1). */
    private boolean barqReadsMeanwhile() {
        ArabicDiacritizer marks = diacritizer;
        return marks != null && marks.barqMeanwhile() != null;
    }

    /** Synthesis output: post filter, user audio filter, silence gate, then the callback. */
    public class Player implements TTSClient, SegmentFinishable {
        private final SynthesisCallback callback;
        private final RequestOutput output;
        /** Samples handed to Android for this request: none at the end of a request with words means it was lost. */
        long written;
        private int sampleRate;
        private final AudioPostFilter postFilter = new AudioPostFilter();
        private final AudioFilter audioFilter;
        private final FasihAudioGate audioGate = new FasihAudioGate();
        private final PeakLimiter limiter = new PeakLimiter(ENGINE_SAMPLE_RATE);
        private String segmentVoice;
        private double segmentVolume = 1.0;
        /**
         * The loudness gain of the current segment, worked out at its first sound and kept to its end. A
         * voice's gain is measured over its first 30 s of speech; the measured gain used to replace the first guess in
         * the middle of a sentence, and the level jumped up or down there.
         */
        private double segmentGain = -1.0;
        private String segmentGainVoice;
        /** For the voice Khaled, when the person asked for it; null for any other. */
        private HissFilter letters;
        private String lettersVoice;
        /** Run once when the engine delivers the next audio (see {@link #runOnFirstSound}). */
        private Runnable firstSoundAction;

        // Reusable buffer to avoid GC pressure from per-call allocations.
        // Grown lazily on first use or when a larger buffer is needed.
        private ByteBuffer reusableBuffer;
        private byte[] reusableBytes;

        /** The request after the user dictionary, which may hold words that are never to be spoken; null: as it came. */
        private String asked;
        private boolean severalPieces;
        private boolean segmentBegun;
        private boolean audibleSegment;

        /** True when all that was spoken had its volume at zero: that it is not heard is what was asked for. */
        boolean silentByVolume() {
            return segmentBegun && !audibleSegment;
        }

        /** Runs {@code action} (on the synthesis thread) when the engine next delivers audio; null clears it. */
        void runOnFirstSound(Runnable action) {
            firstSoundAction = action;
        }

        /** {@code firstVoice}: the voice that begins, whose 48 kHz setting the request takes; null when not known. */
        Player(SynthesisCallback callback, RequestOutput output, String firstVoice) {
            this.callback = callback;
            this.output = output;
            this.audioFilter = output.filter != null ? output.filter
                    : new AudioFilter(getApplicationContext(), ENGINE_SAMPLE_RATE, firstVoice);
        }

        @Override
        public boolean setSampleRate(int sr) {
            if (sampleRate != 0) {
                return true;
            }
            sampleRate = audioFilter != null ? audioFilter.getEffectiveSampleRate(sr) : sr;
            postFilter.reset();
            audioGate.reset(sampleRate);
            output.rate = sampleRate;
            // Android makes the way to the loudspeaker as soon as it is told that the sound begins, and tells the app that
            // asked. Told before the text was prepared and its first piece made, a slow phone kept both waiting for seconds
            // with nothing to play: there the sound begins with its first samples (writeOutput), unless a stop is in doubt.
            begunAt = android.os.SystemClock.uptimeMillis();
            if (!wanted() || output.asked()) {
                return true;
            }
            if (RequestOutput.comesQuickly()) {
                openOutput(output, sampleRate);
            }
            return true;
        }

        /** False when the request was stopped; a stop that came before its sound began may be another's: Android is asked. */
        boolean wanted() {
            if (speaking && !SpeechRequests.isStale()) {
                return true;
            }
            return !output.asked() && sampleRate > 0 && openOutput(output, sampleRate);
        }

        @Override
        public boolean playSpeech(short[] samples) {
            if (!speaking && !wanted()) {
                return false;
            }
            if (samples == null || samples.length == 0) {
                return true;
            }
            Runnable action = firstSoundAction;
            if (action != null) {
                firstSoundAction = null;
                action.run();
            }
            postFilter.process(samples);
            String voice = segmentVoice != null ? segmentVoice : AudioFilter.activeVoice;
            if (voice != null && LoudnessNormalizer.needsMeasurement(RHVoiceService.this, voice)) {
                LoudnessNormalizer.measure(RHVoiceService.this, voice, samples, ENGINE_SAMPLE_RATE);
            }
            if (segmentGain < 0.0 || (voice != null ? !voice.equals(segmentGainVoice) : segmentGainVoice != null)) {
                boolean boost = audioFilter != null && audioFilter.isBoosted(voice);
                segmentGain = LoudnessNormalizer.linearGain(RHVoiceService.this, voice, boost) * segmentVolume;
                segmentGainVoice = voice;
            }
            limiter.setGain(segmentGain);
            audioGate.setInputGain(segmentGain);
            if (voice != null && !voice.equals(lettersVoice)) {
                flushLetters();
                lettersVoice = voice;
                letters = KhaledLetters.filterFor(RHVoiceService.this, voice);
            }
            if (letters != null) {
                samples = letters.process(samples);
                if (samples.length == 0) {
                    return true;
                }
            }
            return writeProcessed(limiter.process(samples), voice);
        }

        /** The last moment of Khaled's sound, which his filter still holds. */
        private void flushLetters() {
            if (letters != null) {
                short[] rest = letters.flush();
                if (rest.length > 0) {
                    writeProcessed(limiter.process(rest), lettersVoice);
                }
            }
        }

        /** Same voice settings (high-pass, 48 kHz) and silence gate for every path to the output. */
        private boolean writeProcessed(short[] limited, String voice) {
            if (limited == null || limited.length == 0) {
                return true;
            }
            short[] filtered = audioFilter != null ? audioFilter.process(limited, voice) : limited;
            if (filtered == null || filtered.length == 0) {
                return true;
            }
            short[] gated = audioGate.processChunk(filtered);
            if (gated == null || gated.length == 0) {
                return true;
            }
            return writeOutput(gated);
        }

        @Override
        public void beginSegment(String voice, double volume) {
            flushLetters();
            segmentVoice = voice;
            segmentVolume = volume > 0.0 ? volume : 0.0;
            segmentBegun = true;
            audibleSegment |= segmentVolume > 0.0;
            segmentGain = -1.0;
        }

        @Override
        public boolean isPartOfMore() {
            return severalPieces || written > 0;
        }

        /** Flushes the gate at a chunk boundary so an inserted pause follows real audio. */
        @Override
        public void finishSegment() {
            flushLetters();
            writeProcessed(limiter.flush(), segmentVoice);
            short[] tail = audioGate.finishChunk(false);
            if (tail != null && tail.length > 0) {
                writeOutput(tail);
            }
        }

        public void playSilenceMs(int ms) {
            if (ms <= 0 || !speaking || sampleRate <= 0) {
                return;
            }
            int frames = sampleRate * Math.min(ms, LONGEST_PAUSE_MS) / 1000;
            if (frames > 0) {
                writeOutput(new short[frames]);
            }
        }

        public void finish() {
            flushLetters();
            writeProcessed(limiter.flush(), segmentVoice);
            if (audioFilter != null) {
                short[] rest = audioFilter.finish();
                if (rest != null && rest.length > 0) {
                    short[] gated = audioGate.processChunk(rest);
                    if (gated != null && gated.length > 0) {
                        writeOutput(gated);
                    }
                }
            }
            short[] tail = audioGate.finishChunk(true);
            if (tail != null && tail.length > 0) {
                writeOutput(tail);
            }
            fillTrack();
            PausePunctuationHelper.clearSession(this);
        }

        /** When what has been handed over will have been heard, how much of it came since the sound last ran out, in ms. */
        private double heardUntil;
        private long begunAt;
        private double sinceDry;
        private boolean ranDry;

        private void countSound(int samples) {
            double now = android.os.SystemClock.uptimeMillis();
            if (now > heardUntil) {
                ranDry |= heardUntil > 0;
                heardUntil = now;
                sinceDry = 0;
            }
            double ms = samples * 1000.0 / Math.max(1, sampleRate);
            heardUntil += ms;
            sinceDry += ms;
        }

        /**
         * On a slow phone the sound can run out before the next of it is made. Android then plays again only once its
         * buffer is full, so the last words after such a gap, when shorter than the buffer, were never heard, and the
         * next item waited 2.5 s for them (BlockingAudioTrack.blockUntilCompletion). Silence fills the rest.
         */
        private void fillTrack() {
            if (!ranDry || written == 0 || !speaking || ConvertSettings.converting()) {
                return;
            }
            double full = TRACK_LEAST_BYTES * 500.0 / sampleRate;
            try {
                full = Math.max(full, android.media.AudioTrack.getMinBufferSize(sampleRate,
                        android.media.AudioFormat.CHANNEL_OUT_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT) * 500.0 / sampleRate);
            } catch (Throwable ignored) {
            }
            int missing = (int) Math.ceil(Math.min(full, 1000) + 40 - sinceDry);
            if (missing > 0) {
                writeOutput(new short[sampleRate * missing / 1000]);
            }
        }

        private boolean writeOutput(short[] samples) {
            if (!speaking && !wanted()) {
                return false;
            }
            if (samples == null || samples.length == 0) {
                return true;
            }
            if (!output.asked() && !openOutput(output, sampleRate)) {
                return false;
            }
            if (written == 0) {
                RequestOutput.firstSoundAfter(android.os.SystemClock.uptimeMillis() - begunAt);
            }
            countSound(samples.length);
            written += samples.length;
            int needed = samples.length * 2;
            if (reusableBuffer == null || reusableBuffer.capacity() < needed) {
                reusableBuffer = ByteBuffer.allocate(needed);
                reusableBuffer.order(ByteOrder.LITTLE_ENDIAN);
                reusableBytes = reusableBuffer.array();
            }
            reusableBuffer.clear();
            reusableBuffer.asShortBuffer().put(samples);
            final int size = callback.getMaxBufferSize();
            int offset = 0;
            while (offset < needed) {
                if (!speaking) {
                    return false;
                }
                int count = Math.min(size, needed - offset);
                if (callback.audioAvailable(reusableBytes, offset, count) != TextToSpeech.SUCCESS) {
                    return false;
                }
                offset += count;
            }
            return true;
        }
    }

    public boolean isSpeaking() {
        return speaking;
    }

    /** Why the last request failed (for Convert text to audio's report); null once read. */
    private static volatile String lastFailure;

    static void noteFailure(String why) {
        lastFailure = why;
    }

    static String takeLastFailure() {
        String f = lastFailure;
        lastFailure = null;
        return f;
    }

    /** Uptime of the last start, end or stop of a request. */
    private volatile long lastRequestActivity;

    /**
     * How long no request has started, ended or been stopped. A background warm-up waits for a
     * quiet moment, so it does not take the engine between the quick requests of fast navigation
     * (loading a Premium voice can take a while, and the next request would wait for it).
     */
    public long quietForMs() {
        return android.os.SystemClock.uptimeMillis() - lastRequestActivity;
    }

    @Override
    public void onCreate() {
        startPart("text rules", () -> AddonText.init(this));
        startPart("dictionary", () -> userDictionary = new DictionaryManager.UserDict(this));
        startPart("voice settings", () -> VoiceSettings.init(this));
        startPart("pronunciation rules", () -> PronunciationRules.reload(this));
        startPart("settings receiver", () -> LocalBroadcastManager.getInstance(this)
                .registerReceiver(configReceiver, new IntentFilter(ACTION_CONFIG_CHANGE)));
        diacritizer = new ArabicDiacritizer(this);
        handler = new Handler(Looper.getMainLooper());

        super.onCreate();

        triggerModelPreload();
    }

    /** A warm-up only saves time: the engine is opened whatever becomes of it. */
    private void warmUpMain(TTSEngine engine) {
        try {
            ArabicSymbolHelper.warmUpPrimaryVoice(this, engine);
        } catch (Throwable t) {
            Log.w(TAG, "The main voice was not warmed up", t);
        }
    }

    /** One part of the start: the service comes up, and speaks, without a part that fails. */
    private void startPart(String name, Runnable part) {
        try {
            part.run();
        } catch (Throwable t) {
            Log.e(TAG, "Not started: " + name, t);
        }
    }

    private void initializeEngine() {
        if (destroyed || ttsManager.isEngineReady()) {
            return;
        }
        AssetExtractor.copyAssets(this);
        paths = VoiceCatalog.buildDynamicResourcePaths(this);
        Tts tts = new Tts(null);
        try {
            tts.engine = new TTSEngine("", Config.getDir(this).getAbsolutePath(), paths, "", CoreLogger.instance);
            if (tts.engine.getVoices().isEmpty() && !hasVoicesOfPackages()) {
                Log.e(TAG, "No voices found");
                CrashReporter.reportProblem(this, "RHVoiceService.initialize", "No voices found in paths " + paths);
                tts.engine.shutdown();
                return;
            }
            // Only the main voice is loaded before the engine is ready; the secondary follows in the background run.
            warmUpMain(tts.engine);
            ttsManager.reset(tts);
            initRetried = false;
        } catch (Throwable e) {
            if (tts.engine != null) {
                try {
                    tts.engine.shutdown();          // it was opened, but its voices could not be used
                } catch (Throwable ignored) {
                }
            }
            if (!initRetried && e instanceof RHVoiceException && String.valueOf(e.getMessage()).startsWith("Unable to open")) {
                // A language or voice being installed right now: its files are in place a moment later.
                initRetried = true;
                Log.w(TAG, "Engine init failed, trying again", e);
                android.os.SystemClock.sleep(1500);
                initializeEngine();
                return;
            }
            Log.e(TAG, "Engine init failed", e);
            CrashReporter.captureError(this, "RHVoiceService.initializeEngine", e);
            openWithoutDamagedFiles();
        }
    }

    /**
     * The engine refuses to open at all when one language folder is damaged. Then it opens without the downloaded
     * languages, and if need be with nothing but what comes with Fasih: a bad download never silences the rest.
     */
    private void openWithoutDamagedFiles() {
        for (boolean everyVoice : new boolean[]{true, false}) {
            List<String> safe = VoiceCatalog.bundledResourcePaths(this, everyVoice);
            Tts tts = new Tts(null);
            try {
                tts.engine = new TTSEngine("", Config.getDir(this).getAbsolutePath(), safe, "", CoreLogger.instance);
                if (!tts.engine.getVoices().isEmpty() || !everyVoice && hasVoicesOfPackages()) {
                    paths = safe;
                    warmUpMain(tts.engine);
                    ttsManager.reset(tts);
                    return;
                }
            } catch (Throwable e) {
                Log.e(TAG, "Engine init failed without the downloaded languages too", e);
            }
            if (tts.engine != null) {
                try {
                    tts.engine.shutdown();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private boolean initRetried;

    /** Voices of packages speak by themselves: with one of them the service works without a voice of the engine's own. */
    private boolean hasVoicesOfPackages() {
        for (VoiceCatalog.InstalledVoice voice : VoiceCatalog.getInstalledAllVoices(this)) {
            if (NeuralVoices.isOutsideEngine(voice.engineName)) {
                return true;
            }
        }
        return false;
    }

    /** True when a request with words has given no sample at all, while nothing stopped it. */
    private boolean lostItsSound(String text, Player player) {
        if (player == null || player.written > 0 || !speaking || SpeechRequests.isStale() || text == null) {
            return false;
        }
        if (player.silentByVolume()) {
            return false;
        }
        // punctuation, a symbol, a space, words the user dictionary never speaks: silence can be right
        return hasWords(text) && (player.asked == null || hasWords(UserDictEngine.resolveAllPlaceholders(player.asked)));
    }

    /** Two letters or digits that are to be heard, or the one that is the whole text: letters that no voice here reads are passed over, and that is no lost sound. */
    private boolean hasWords(String text) {
        int spoken = 0;
        String[] voices = null;
        for (int i = 0; i < text.length() && spoken < 2; i++) {
            char c = text.charAt(i);
            if (!Character.isLetterOrDigit(c)) {
                continue;
            }
            if (Character.isDigit(c) || BilingualSegmenter.isArabicChar(c) || isUsualLatin(c) || AddonText.isAnnounced(c)) {
                spoken++;
                continue;
            }
            int system = ScriptVoices.systemOf(c);
            if (system < 0) {
                continue;
            }
            if (voices == null) {
                voices = ScriptVoices.voices(this);
                if (voices == null) {
                    voices = new String[ScriptVoices.KEYS.length];
                }
            }
            if (voices[ScriptVoices.systemOf(c, voices)] != null || BilingualSegmenter.isOfSecondaryVoice(c)) {
                spoken++;
            }
        }
        return spoken >= 2 || spoken == 1 && text.trim().length() == 1;
    }

    /** The letters of words in Latin script; not those of phonetics, nor the small capitals and other shapes. */
    private static boolean isUsualLatin(char c) {
        return c < '\u0250' || c >= '\u1E00' && c <= '\u1EFF' || c >= '\uFB00' && c <= '\uFB06';
    }

    /** A renewed engine loads its voices again: not for every item in turn that has no sound. */
    private static final long RENEWAL_INTERVAL_MS = 2 * 60 * 1000;
    private long renewedAt = -RENEWAL_INTERVAL_MS;

    /**
     * A screen reader must never go silent: a request that lost its sound is spoken again, first with a renewed
     * engine (its voices load afresh), then with another voice that is installed (Zayd may have been deleted), as plain words.
     */
    private void recoverSilence(SynthesisRequest request, Tts tts, Player player, SynthesisParameters params, String voice) {
        String text = request.getText();
        try {
            if (!lostItsSound(text, player)) {
                return;
            }
            if (player.asked != null) {
                text = UserDictEngine.resolveAllPlaceholders(player.asked);
            }
            // an app that cuts a long marked-up text into pieces can leave half a tag at the end
            String plain = BilingualHelper.refusedFallback(isSsml(text)
                    ? BilingualHelper.withoutTags(RegexCache.of("<[^>]*$").matcher(text).replaceAll(" ")) : text).trim();
            if (plain.isEmpty()) {
                return;
            }
            boolean arabic = !NeuralVoices.hasOwnRules(voice) && BilingualSegmenter.hasArabic(plain) || !BilingualSegmenter.hasLatin(plain)
                    && VoiceCatalog.isArabicVoice(this, voice);
            String own = arabic == VoiceCatalog.isArabicVoice(this, voice) ? voice
                    : arabic ? VoiceSelectorHelper.getDefaultPrimaryVoice(this) : VoiceSelectorHelper.resolveSecondaryVoice(this);
            String words = plain;
            if (!BilingualSegmenter.hasArabic(plain) && ScriptVoices.present(plain)) {
                String[] voices = ScriptVoices.voices(this);
                int script = voices == null ? 0 : ScriptVoices.firstScript(plain, voices);
                if (script >= ScriptVoices.CONTEXT) {
                    own = voices[script - ScriptVoices.CONTEXT];
                    arabic = false;
                }
            }
            if (arabic) {
                String processed = processArabicText(plain, false);
                words = processed != null && !processed.trim().isEmpty() ? processed.replace(TATWEEL, "") : plain;
            }
            Log.w(TAG, "No sound for " + text.length() + " characters; speaking them again");
            long now = android.os.SystemClock.uptimeMillis();
            if (now - renewedAt >= RENEWAL_INTERVAL_MS) {
                TTSEngine fresh = newEngine();
                TTSEngine old = tts.engine;
                tts.engine = fresh;
                old.shutdown();
                renewedAt = now;
            }
            // The words are plain by now: said as the marked-up text they came from, the engine refused them once more.
            SynthesisParameters plainly = new SynthesisParameters();
            plainly.setRate(params.getRate());
            plainly.setPitch(params.getPitch());
            plainly.setVolume(params.getVolume());
            plainly.setVoiceProfile(params.getVoiceProfile());
            if (own != null && !own.isEmpty()) {
                BilingualHelper.speakDirectChunk(tts.engine, player, words, own, plainly);
            }
            if (lostItsSound(text, player)) {
                BilingualHelper.speakDirectChunk(tts.engine, player, words, NeuralVoices.standIn(this, arabic, own), plainly);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Could not speak the lost request again", t);
        }
        try {
            // The rules of the text can fail a second time as they did the first: then the words go to the engine as they came.
            if (player.written == 0 && speaking && !SpeechRequests.isStale() && !player.silentByVolume() && stillLost(text, player)) {
                try {
                    speakRaw(tts, player, withoutMarkup(text).trim(), voice, params);
                } catch (Throwable t) {
                    Log.e(TAG, "Not spoken through the filters either", t);
                }
                if (player.written == 0 && !ConvertSettings.converting() && !SpeechRequests.isStale()) {
                    saidBare = BareSpeech.speak(tts.engine, request, player.callback, player.callback.hasStarted() ? player.output.rate : 0);
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "The words could not be spoken as they came", t);
        }
    }

    /** {@link #lostItsSound}, and yes when even that cannot be told. */
    private boolean stillLost(String text, Player player) {
        try {
            return lostItsSound(text, player);
        } catch (Throwable t) {
            return true;
        }
    }

    /**
     * The words as they came, straight to the engine, with {@code voice} or, when that is none of the engine's own or belongs
     * to other letters, with an ordinary one. It uses as little as it can: it is there for when the rest fails.
     */
    private void speakRaw(Tts tts, Player player, String text, String voice, SynthesisParameters like) throws RHVoiceException {
        boolean arabic = false;
        boolean words = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            arabic |= c >= '\u0621' && c <= '\u064A';
            words |= Character.isLetterOrDigit(c);
        }
        if (!words) {
            return;
        }
        String own = null;
        try {
            if (voice != null && !NeuralVoices.isOutsideEngine(voice) && VoiceCatalog.isArabicVoice(this, voice) == arabic) {
                own = voice;
            } else {
                own = NeuralVoices.standIn(this, arabic, voice);
            }
        } catch (Throwable t) {
            Log.w(TAG, "No stand-in for " + voice, t);
        }
        if (own == null || own.isEmpty()) {
            own = arabic ? "Zayd" : "Bdl";
        }
        SynthesisParameters params = new SynthesisParameters();
        if (like != null) {
            params.setRate(like.getRate());
            params.setPitch(like.getPitch());
            params.setVolume(like.getVolume());
        }
        params.setVoiceProfile(own);
        AudioFilter.activeVoice = own;
        tts.engine.speak(text, params, player);
    }

    /**
     * Someone who tries voice after voice fills the memory, and on a 32-bit phone loading one more voice then crashed
     * the process (HTS_calloc writes into a failed allocation). When voices that are no longer in use pile up, they are
     * freed before {@code keep} is loaded; should too many still be loaded, the engine is replaced by a fresh one, and
     * the voices in use load again on their own. (In a quiet minute {@link #freeUnusedVoices} frees them sooner.)
     */
    void recycleEngineIfCrowded(Tts tts, boolean duringRequest, String... keep) {
        if (tts == null || tts.engine == null) {
            return;
        }
        try {
            // A renewed engine loads its voices again, which is heard as silence: during a request it is done only
            // when memory really needs it (a 32-bit process), else in a quiet moment.
            if (keep != null) {
                for (String voice : keep) {
                    rememberRequestVoice(voice);
                }
            }
            final int limit = staleVoiceLimit(duringRequest);
            Set<String> used = tts.engine.usedVoices();
            if (used.size() < limit) {
                return;                                   // too few voices loaded for any to be in the way
            }
            Set<String> wanted = voicesInUse(keep);
            int stale = 0;
            for (String voice : used) {
                if (!wanted.contains(voice)) {
                    stale++;
                }
            }
            if (stale < limit && used.size() <= limit + MAX_KEPT_VOICES) {
                return;
            }
            for (String voice : used) {
                if (!wanted.contains(voice)) {
                    freeVoice(tts.engine, voice);
                }
            }
            if (used.size() - stale <= limit + MAX_KEPT_VOICES) {
                return;
            }
            TTSEngine fresh = new TTSEngine("", Config.getDir(this).getAbsolutePath(), paths, "", CoreLogger.instance);
            TTSEngine old = tts.engine;
            tts.engine = fresh;
            old.shutdown();
            Log.i(TAG, "Engine renewed: " + stale + " voices no longer in use were in memory");
        } catch (Throwable e) {
            Log.w(TAG, "Engine renewal failed; the current engine is kept", e);
        }
    }

    /** The voices chosen in the settings and those apps have asked for lately, in lower case, with {@code keep}. */
    private Set<String> voicesInUse(String... keep) {
        Set<String> wanted = new HashSet<>();
        addVoiceKeys(wanted, VoiceSelectorHelper.getDefaultPrimaryVoice(this));
        addVoiceKeys(wanted, VoiceSelectorHelper.resolveSecondaryVoice(this));
        // the voices chosen for numbers and emojis are in use too
        SharedPreferences voicePrefs = PreferenceManager.getDefaultSharedPreferences(this);
        for (String key : new String[]{"voice_for_numbers", "voice_for_emojis"}) {
            String chosen = voicePrefs.getString(key, "");
            if (chosen != null && !chosen.trim().isEmpty()) {
                addVoiceKeys(wanted, VoiceCatalog.resolveEngineVoiceName(this, chosen.trim()));
            }
        }
        for (String voice : ScriptVoices.inUse(this)) {
            addVoiceKeys(wanted, voice);
        }
        if (keep != null) {
            for (String voice : keep) {
                addVoiceKeys(wanted, voice);
            }
        }
        for (String voice : recentRequestVoices()) {
            addVoiceKeys(wanted, voice);
        }
        return wanted;
    }

    private static void freeVoice(TTSEngine engine, String voice) {
        engine.releaseVoice(voice);
        ArabicSymbolHelper.forgetWarmed(engine, voice);
        Log.i(TAG, "Voice no longer in use freed: " + voice);
    }

    /**
     * A voice that is not in use (see {@link #voicesInUse}) is freed once it has been silent for a minute, as in Fasih
     * for NVDA 3.1.1: a Premium voice takes 100 to 200 MB. It loads again when it next speaks.
     */
    private static final long VOICE_KEPT_MS = 60_000;
    private static final long VOICE_CHECK_MS = 30_000;
    private static final long QUIET_BEFORE_FREEING_MS = 1500;
    private final java.util.concurrent.atomic.AtomicBoolean voiceCheckPending = new java.util.concurrent.atomic.AtomicBoolean();

    private void scheduleVoiceCheck() {
        Handler h = handler;
        if (h != null && !destroyed && voiceCheckPending.compareAndSet(false, true)) {
            h.postDelayed(() -> new Thread(this::freeUnusedVoices, "RHVoice-FreeVoices").start(), VOICE_CHECK_MS);
        }
    }

    private void freeUnusedVoices() {
        voiceCheckPending.set(false);
        if (destroyed) {
            return;
        }
        boolean again = true;
        if (!speaking && quietForMs() >= QUIET_BEFORE_FREEING_MS) {      // never while it reads
            Tts tts = ttsManager.acquireForPrewarm();
            if (tts != null) {
                try {
                    again = false;
                    Set<String> wanted = voicesInUse();
                    for (Map.Entry<String, Long> e : tts.engine.silentFor().entrySet()) {
                        if (wanted.contains(e.getKey())) {
                            continue;
                        }
                        if (e.getValue() >= VOICE_KEPT_MS) {
                            freeVoice(tts.engine, e.getKey());
                        } else {
                            again = true;
                        }
                    }
                    again |= NeuralVoices.freeUnused(wanted, VOICE_KEPT_MS);
                    again |= CadenceVoices.freeUnused(wanted, VOICE_KEPT_MS);
                } catch (Throwable t) {
                    Log.w(TAG, "Voices no longer in use could not be freed", t);
                } finally {
                    ttsManager.release(tts);
                }
            } else if (!ttsManager.isEngineReady()) {
                again = false;                            // nothing is loaded any more
            }
        }
        if (again) {
            scheduleVoiceCheck();
        }
    }

    private static final int MAX_KEPT_VOICES = 5;
    private static final int RECENT_VOICES = 2;
    private static final long RECENT_VOICE_MS = 10 * 60 * 1000;
    private final LinkedHashMap<String, Long> recentVoices = new LinkedHashMap<>();

    private void rememberRequestVoice(String voice) {
        if (voice == null || voice.trim().isEmpty()) {
            return;
        }
        synchronized (recentVoices) {
            recentVoices.remove(voice);
            recentVoices.put(voice, android.os.SystemClock.uptimeMillis());
            while (recentVoices.size() > RECENT_VOICES) {
                recentVoices.remove(recentVoices.keySet().iterator().next());
            }
        }
    }

    private List<String> recentRequestVoices() {
        List<String> out = new ArrayList<>();
        long now = android.os.SystemClock.uptimeMillis();
        synchronized (recentVoices) {
            int left = recentVoices.size();
            for (Map.Entry<String, Long> e : recentVoices.entrySet()) {
                if (--left == 0 || now - e.getValue() <= RECENT_VOICE_MS) {      // the last one asked for, always
                    out.add(e.getKey());
                }
            }
        }
        return out;
    }

    private static void addVoiceKeys(Set<String> out, String profile) {
        if (profile == null) {
            return;
        }
        for (String part : profile.split("\\+")) {
            String name = part.trim().toLowerCase(Locale.ROOT);
            if (!name.isEmpty()) {
                out.add(name);
            }
        }
    }

    /** An engine of its own for work that must never hold the one that reads; the caller shuts it down. */
    TTSEngine newEngine() throws RHVoiceException {
        return new TTSEngine("", Config.getDir(this).getAbsolutePath(), paths, "", CoreLogger.instance);
    }

    /** How many voices not in use may stay loaded: one on a 32-bit process; on a 64-bit one three, or eight while speaking. */
    private static int staleVoiceLimit(boolean duringRequest) {
        boolean is64;
        if (Build.VERSION.SDK_INT >= 23) {
            is64 = android.os.Process.is64Bit();
        } else {
            String arch = System.getProperty("os.arch", "");
            is64 = arch.contains("64");
        }
        return !is64 ? 1 : duringRequest ? 8 : 3;
    }

    /** Pre-warms the installed voices (or just {@code voiceName}) in the background. */
    public void kickVoiceWarmup(String voiceName) {
        ArabicSymbolHelper.scheduleAllVoicesWarmup(this, ttsManager, voiceName);
    }

    /** Called after the consonant-repair patch changed voice data on disk. */
    public void reloadEngineAfterRepair() {
        boolean reloaded;
        synchronized (initLock) {
            Context context = getApplicationContext();
            if (context == null) {
                context = this;
            }
            ConsonantRepairHelper.syncIfNeeded(context);
            reloaded = isInitComplete;
            if (reloaded) {
                ttsManager.unload();
                initializeEngine();
            }
        }
        if (reloaded) {
            kickVoiceWarmup(null);
        }
    }

    /** Loads the diacritizer again if the selected model changed and it was released. */
    public void syncDiacritizerModel() {
        ArabicDiacritizer marks = diacritizer;
        if (marks == null || marks.isLoaded()) {
            return;
        }
        triggerModelPreload();
    }

    public String diacritizeArabicChunk(String text) {
        return FasihPrepHelper.diacritizeChunk(this, diacritizer, text);
    }

    @Override
    public IBinder onBind(Intent intent) {
        clientBound = true;
        cancelIdleRelease();
        triggerModelPreload();
        // Android 17 throws on the old way of asking for the accessibility stream; see TtsBinderGuard.
        return TtsBinderGuard.wrap(super.onBind(intent));
    }

    @Override
    public boolean onUnbind(Intent intent) {
        clientBound = false;
        scheduleIdleRelease(UNBIND_RELEASE_DELAY_MS);
        super.onUnbind(intent);
        // The main screen also starts the service, which then outlives its clients. Android gives the next one the same
        // binder without calling onBind; only this answer makes it call onRebind instead.
        return true;
    }

    @Override
    public void onRebind(Intent intent) {
        super.onRebind(intent);
        clientBound = true;
        cancelIdleRelease();
        triggerModelPreload();                            // ends at once when all is still loaded
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        SpeechRequests.stopAll();                         // what still runs must not load the diacritizer again
        cancelIdleRelease();
        try {
            LocalBroadcastManager.getInstance(this).unregisterReceiver(configReceiver);
        } catch (Exception ignored) {
        }
        ArabicDiacritizer marks = diacritizer;
        diacritizer = null;
        if (marks != null) {
            marks.release();
        }
        // A request still running on the synthesis thread stops at its next chunk.
        speaking = false;
        prefetchExecutor.shutdownNow();
        if (handler != null) {
            handler.removeCallbacksAndMessages(null);
        }
        ttsManager.destroy();
        super.onDestroy();
    }

    @Override
    protected String[] onGetLanguage() {
        // Some devices have locales without an ISO-3 code; never throw here.
        return FasihCache.safeLanguage(Locale.getDefault());
    }

    @Override
    public String onGetDefaultVoiceNameFor(String lang, String country, String variant) {
        // Under the name the voice has in onGetVoices(), so TextToSpeech.getVoice() finds it.
        // Arabic: the user's own voice. Another language: the voice the user installed last for it.
        String name = null;
        try {
            boolean arabic = lang == null || lang.isEmpty() || "ar".equalsIgnoreCase(lang) || "ara".equalsIgnoreCase(lang);
            VoiceCatalog.InstalledVoice latest = arabic ? null : VoiceCatalog.latestVoiceForLanguage(this, lang);
            name = latest != null ? latest.systemName : null;
        } catch (Throwable ignored) {
        }
        if (name == null) {
            name = VoiceCatalog.systemNameOf(this, VoiceSelectorHelper.getDefaultPrimaryVoice(this));
        }
        VoiceSelectorHelper.noteHandedDefault(name);
        return name;
    }

    @Override
    public List<Voice> onGetVoices() {
        VoiceSelectorHelper.noteContact();
        return VoiceCatalog.buildAndroidTtsVoices(this);
    }

    @Override
    public int onIsValidVoiceName(String voiceName) {
        int result = VoiceCatalog.isValidInstalledVoiceName(this, voiceName);
        if (result == TextToSpeech.SUCCESS) {
            VoiceSelectorHelper.recordValidatedVoice(this, voiceName);
        }
        return result;
    }

    @Override
    public int onLoadVoice(String voiceName) {
        // setVoice() from another app loads its own choice; setLanguage() loads the default.
        // Neither changes the user's default voice.
        VoiceSelectorHelper.recordLoadedVoice(this, voiceName);
        kickVoiceWarmup(VoiceSelectorHelper.loadedVoice(this, voiceName));
        return TextToSpeech.SUCCESS;
    }

    @Override
    protected int onIsLanguageAvailable(String language, String country, String variant) {
        // Fasih reads every language: Arabic natively, the rest through the secondary voice.
        VoiceSelectorHelper.noteContact();
        return TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE;
    }

    @Override
    protected int onLoadLanguage(String language, String country, String variant) {
        return onIsLanguageAvailable(language, country, variant);
    }

    @Override
    protected void onStop() {
        SpeechRequests.stopAll();                         // before "speaking": see synthesize()
        speaking = false;
        RawiNative.stop();
        CadenceVoices.cancel();
        NeuralVoices.cancel();
        lastRequestActivity = android.os.SystemClock.uptimeMillis();
        Future<?> f = currentPrefetchFuture;
        if (f != null) {
            f.cancel(true);
            currentPrefetchFuture = null;
        }
    }

    private static final Pattern SSML_TAG = Pattern.compile("<[^>]*>");

    /** SSML from another app: an XML prolog or a speak element, or prosody tags in plain text. */
    static boolean isSsml(String text) {
        if (text == null) {
            return false;
        }
        String head = text.trim();
        return head.startsWith("<?xml") || head.startsWith("<speak")
                || text.contains("<prosody") || text.contains("</prosody>");
    }

    /**
     * Prepares only the text between the tags; tags and their attributes (rate="150%",
     * time="500ms") reach the engine exactly as the app wrote them.
     */
    private String processSsmlText(String ssml) {
        Matcher tag = SSML_TAG.matcher(ssml);
        StringBuilder out = new StringBuilder(ssml.length() + 64);
        int pos = 0;
        while (tag.find()) {
            out.append(processSsmlTextNode(ssml.substring(pos, tag.start())));
            out.append(tag.group());
            pos = tag.end();
        }
        out.append(processSsmlTextNode(ssml.substring(pos)));
        return out.toString();
    }

    private String processSsmlTextNode(String node) {
        if (node.trim().isEmpty()) {
            return node;
        }
        if (node.indexOf('&') < 0 && !BilingualSegmenter.hasArabic(node) && SymbolNames.foreignContextOf(this, node)) {
            String language = SymbolNames.foreignLanguage(this);     // entities (&amp;) stay as they are
            node = SymbolNames.nameSigns(SymbolReadingHelper.applyForeign(this,
                    SymbolNames.nameEmoji(this, node, language), language), language);
        }
        String processed = processArabicText(node, false);
        return processed != null ? processed : node;
    }

    /**
     * A lone Arabic letter that a screen reader sends wrapped in punctuation, invisible marks or
     * SSML while echoing typed or deleted characters ("ل،", "\u200Fل", "ﻝ", a prosody tag) is read
     * by its name, as while exploring the keyboard: the request becomes the letter itself, or in
     * SSML the letter is replaced by its name.
     */
    private String nameLoneLetter(String text, boolean ssml) {
        if (!ssml && text.length() == 1 && ArabicTextNormalizer.foldedLetter(text, 0) == null) {
            return text;
        }
        int index = ArabicTextNormalizer.loneLetterIndex(text, ssml);
        if (index < 0) {
            return text;
        }
        String letter = ArabicTextNormalizer.foldedLetter(text, index);
        if (letter == null || !ssml) {
            return letter != null ? letter : text;
        }
        String name = processArabicText(letter, true);
        if (name == null || name.trim().isEmpty()) {
            return text;
        }
        int end = index + Character.charCount(text.codePointAt(index));
        return text.substring(0, index) + name + text.substring(end);
    }

    private String processArabicText(String text, boolean isSingleCharRequest) {
        VoiceCustomizationHelper.syncSettings(this);
        if (text == null) {
            return null;
        }

        if (isSingleCharRequest && ScriptVoices.present(text)) {
            String routed = ScriptVoices.route(this, text.trim());
            if (NumberRoutingHelper.hasAnySlot(routed)) {
                return routed;                          // a Russian letter typed: its own voice names it
            }
        }
        if (isSingleCharRequest && !UserDictEngine.isSinglePlaceholder(text)) {
            // A key or a character by itself has its name in the interface's language, unless it is an Arabic one.
            String foreign = SymbolNames.foreignContextOf(this, text)
                    && !(EmojiPipelineHelper.isNamedEmoji(text) && EmojiPipelineHelper.inMainVoice(this))
                    ? SymbolNames.lone(text, SymbolNames.foreignLanguage(this)) : null;
            if (foreign != null) {
                return foreign;
            }
            String digit = ArabicSymbolHelper.getSingleDigitName(text);
            if (digit != null) {
                return digit;
            }
            String single = ArabicTextNormalizer.getSingleCharName(text);
            if (single != null && !single.isEmpty()) {
                String symbol = EmojiPipelineHelper.maybeDiacritizeSingleSymbol(this, single);
                if (symbol != null) {
                    return symbol;
                }
                return FasihPrepHelper.singleCharName(this, text, single);
            }
        }

        if (text.trim().isEmpty()) {
            return text;
        }

        boolean tracked = PausePunctuationHelper.enterChunkTracked(text);
        try {
            if (!isSingleCharRequest) {
                text = ArabicSymbolHelper.cleanInvisible(text);
            }
            boolean bilingual = PreferenceManager.getDefaultSharedPreferences(getApplicationContext())
                    .getBoolean("use_bilingual", true);
            ArabicTextNormalizer.useBilingual = bilingual;
            if (bilingual) {
                return BilingualHelper.processMixed(this, text);
            }
            return FasihPrepHelper.processSingleFallback(this, diacritizer, text, isSingleCharRequest);
        } finally {
            PausePunctuationHelper.exitChunk(tracked);
        }
    }

    /** Preprocesses one chunk (on the synthesis thread for the first chunk, else on the prefetch thread). */
    private String prefetchChunk(String chunk, int contextScript) {
        BilingualSegmenter.setContextScript(contextScript);
        try {
            String processed = processArabicText(chunk, false);
            return processed != null ? processed.replace(TATWEEL, "") : null;
        } catch (Throwable e) {
            // Whatever fails in the text rules, the chunk is still spoken as written.
            Log.e(TAG, "Preprocessing failed", e);
            return chunk.replace(TATWEEL, "");
        } finally {
            BilingualSegmenter.clearContextScript();
        }
    }

    /**
     * The language the calling app gave the request (a screen reader gives its interface language): the
     * language of text without letters ("0:04", "50%"). 0 when the request has none.
     */
    private volatile int requestScript;

    static int scriptOfLanguage(String language) {
        if (language == null || language.trim().isEmpty()) {
            return 0;
        }
        String l = language.trim().toLowerCase(Locale.ROOT);
        return l.equals("ara") || l.equals("ar") || l.startsWith("ar-") || l.startsWith("ar_")
                ? BilingualSegmenter.SCRIPT_ARABIC : BilingualSegmenter.SCRIPT_SECONDARY;
    }

    /** A clock time, a length or a date on its own between two marks: "22:30", "0:04", "22/12/2026". */
    private static final Pattern LONE_TIME_OR_DATE = Pattern.compile(
            "[\\s\u200E\u200F\u202A-\u202E\u2066-\u2069]*(?:\\d{1,3}:\\d{2}(?::\\d{2})?|\\d{1,4}[/.-]\\d{1,2}[/.-]\\d{1,4})"
                    + "[\\s\u200E\u200F\u202A-\u202E\u2066-\u2069]*[.,\u060C;:]?\\s*");

    /**
     * The language of a time on its own: that of the interface when it is not Arabic ("السلام عليكم, 22:30" in an
     * English WhatsApp), and Arabic in an Arabic interface as soon as the text has any Arabic. 0: as the text around it.
     */
    private int timeScript(List<String> chunks) {
        if (requestScript == BilingualSegmenter.SCRIPT_SECONDARY) {
            return requestScript;
        }
        if (requestScript == BilingualSegmenter.SCRIPT_ARABIC) {
            for (String chunk : chunks) {
                if (BilingualSegmenter.hasArabic(chunk)) {
                    return requestScript;
                }
            }
        }
        return 0;
    }

    /** The language of a text without letters: the request's; failing that, that of Fasih itself. */
    private int interfaceScript() {
        return requestScript != 0 ? requestScript
                : "ar".equals(Locale.getDefault().getLanguage())
                ? BilingualSegmenter.SCRIPT_ARABIC : BilingualSegmenter.SCRIPT_SECONDARY;
    }

    /**
     * For each chunk, the language a letterless chunk (a number alone on its line) should take:
     * the language of the chunk before it, else of the chunk after it, else of the phone.
     */
    private int[] contextScripts(List<String> chunks, String text) {
        int[] scripts = new int[chunks.size()];
        final String[] voices = ScriptVoices.present(text) ? ScriptVoices.voices(this) : null;
        int deviceScript = interfaceScript();
        int at = 0;
        int previous = 0;
        for (int i = 0; i < chunks.size(); i++) {
            int own = lastScript(chunks.get(i), voices);
            if (own != 0) {
                scripts[i] = firstScript(chunks.get(i), voices);
                previous = own;
                continue;
            }
            if (LONE_TIME_OR_DATE.matcher(chunks.get(i)).matches()) {
                // the time of a message or the length of a recording belongs to the app, not to the message before it
                int app = timeScript(chunks);
                if (app != 0) {
                    scripts[i] = app;
                    continue;
                }
            }
            if (!BilingualHelper.hasDigit(chunks.get(i))) {
                // an emoji or a sign: by the words around it, as inside a sentence
                String sign = chunks.get(i).trim();
                int found = sign.isEmpty() ? -1 : text.indexOf(sign, at);
                if (found >= 0) {
                    at = found + sign.length();
                    int chosen = SymbolNames.chosenScriptOf(this, sign);
                    if (chosen == 0 && voices != null) {
                        chosen = ScriptVoices.around(text, found, at, voices);
                    }
                    scripts[i] = chosen != 0 ? chosen : SymbolNames.scriptAt(text, found, at, deviceScript);
                    continue;
                }
            }
            int context = previous;
            for (int j = i + 1; context == 0 && j < chunks.size(); j++) {
                context = firstScript(chunks.get(j), voices);
            }
            scripts[i] = context != 0 ? context : deviceScript;
        }
        return scripts;
    }

    /** The language of the first letter; with {@code voices} for other letters ({@link ScriptVoices}), theirs too. */
    private static int firstScript(String chunk, String[] voices) {
        return voices != null ? ScriptVoices.firstScript(chunk, voices) : BilingualSegmenter.firstLetterScript(chunk);
    }

    private static int lastScript(String chunk, String[] voices) {
        return voices != null ? ScriptVoices.lastScript(chunk, voices) : BilingualSegmenter.lastLetterScript(chunk);
    }

    private static int readPercentPref(SharedPreferences prefs, String key) {
        // Older builds stored these as strings, newer ones as ints.
        try {
            return Integer.parseInt(prefs.getString(key, "100"));
        } catch (Exception e) {
            try {
                return prefs.getInt(key, 100);
            } catch (Exception ignored) {
                return 100;
            }
        }
    }

    @Override
    protected void onSynthesizeText(SynthesisRequest request, SynthesisCallback callback) {
        boolean answered = false;
        saidBare = false;
        try {
            SpeechRequests.bind(SpeechRequests.current());
            // Fasih's own "convert with independent settings" brings its settings with the request.
            ConvertSettings.begin(request != null && (Build.VERSION.SDK_INT < 24
                    || request.getCallerUid() == android.os.Process.myUid()) ? request.getParams() : null);
            synthesize(request, callback);
            answered = true;
        } catch (Throwable t) {
            // Outside what synthesize() catches itself: thrown on, it would end the service, and with it all speech.
            Log.e(TAG, "The request failed", t);
            SafeStep.report("RHVoiceService.onSynthesizeText", t);
        } finally {
            startPart("the end of the settings", ConvertSettings::end);
            startPart("the end of the request", SpeechRequests::unbind);
        }
        if (!answered) {
            answerBare(request, callback);
        }
    }

    /** Set when {@link BareSpeech} has spoken the request: nothing says it once more. */
    private boolean saidBare;

    /** The answer to a request that failed outside every net: its bare words, or the news that it failed. */
    private void answerBare(SynthesisRequest request, SynthesisCallback callback) {
        speaking = false;
        if (saidBare) {
            callback.done();
            return;
        }
        Tts tts = null;
        try {
            tts = ttsManager.acquireForSynthesis();
            if (tts != null && !callback.hasStarted()) {
                saidBare = BareSpeech.speak(tts.engine, request, callback, 0);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Not spoken bare", t);
        } finally {
            if (tts != null) {
                ttsManager.release(tts);
            }
        }
        if (saidBare) {
            callback.done();
        } else {
            callback.error();
        }
    }

    private static boolean isDictionaryReading(SynthesisRequest request) {
        try {
            return request.getCallerUid() == android.os.Process.myUid() && request.getParams() != null
                    && request.getParams().getBoolean(KEY_PARAM_READING, false);
        } catch (Throwable t) {
            return false;
        }
    }

    private void synthesize(SynthesisRequest request, SynthesisCallback callback) {
        lastRequestActivity = android.os.SystemClock.uptimeMillis();
        startPart("the length of a piece", () -> LongTextSafetyHelper.pieceLimit = PieceLimit.get(this));
        try {
            requestScript = request != null ? scriptOfLanguage(request.getLanguage()) : 0;
        } catch (Throwable t) {
            requestScript = 0;
        }
        startPart("the priority of the sound", ArabicSymbolHelper::boostAudioThread);
        cancelIdleRelease();
        final RequestOutput output = new RequestOutput(callback);
        if (!isInitComplete || !ttsManager.isEngineReady()) {
            if (!ttsManager.isEngineReady() || !diacritizerReady()) {
                try {
                    waitForModels(output);
                } catch (Throwable t) {
                    Log.e(TAG, "Waiting for the models failed", t);   // below: spoken if the engine is there, else an error
                }
            }
        }

        Tts tts = ttsManager.acquireForSynthesis();
        if (tts == null) {
            Log.e(TAG, "Engine not ready");
            lastFailure = "engine not ready";
            output.fail(ENGINE_SAMPLE_RATE);
            speaking = false;
            return;
        }
        Player player = null;
        final boolean converting = ConvertSettings.converting();
        try {
            speaking = true;
            lastFailure = null;
            if (!stillWanted(output)) {
                pieceLost |= converting;
                pieceStopped |= converting;
                output.done();                            // stopped while it waited for the engine
                return;
            }
            String rawText = request.getText();
            final boolean reading = isDictionaryReading(request) && rawText != null && !rawText.trim().isEmpty();
            PhoneClock.begin(this, reading ? null : rawText, converting);
            String asked = null;
            LamKeys.onRequest(rawText, android.os.SystemClock.uptimeMillis());
            // The app asking (Android 7+): its own voice choices count, and an enabled screen reader follows Fasih.
            final int callerUid = Build.VERSION.SDK_INT >= 24
                    ? VoiceSelectorHelper.appUid(request.getCallerUid()) : VoiceSelectorHelper.NO_UID;
            // A non-Arabic voice chosen by the calling app reads the whole text on its own.
            String directVoice = VoiceSelectorHelper.requestedSecondaryVoice(this, request.getVoiceName(), rawText, callerUid);
            VoiceSelectorHelper.setRequestReadsAll(directVoice != null);
            if (directVoice == null && !reading && LoneNumber.isOfPhone(this, rawText, callerUid)) {
                requestScript = BilingualSegmenter.SCRIPT_SECONDARY;
            }
            if (reading) {
                rawText = String.valueOf(UserDictEngine.allocateSlot(rawText.trim()));
                AddonText.setWriterText(rawText);
                asked = rawText;
            } else if (rawText != null) {
                rawText = TamazightLetters.prepare(this, rawText);
                // Decorated letters (𝐇𝐞𝐥𝐥𝐨, Ⓐ, ᴀʙᴄ...) become plain before anything else reads them.
                // With "read decorated text" off, decorated text is left out as if it were not there.
                rawText = PronunciationRules.on(PronunciationRules.DECORATED)
                        ? DecoratedTextNormalizer.normalize(rawText) : DecoratedTextNormalizer.remove(rawText);
                AddonText.setWriterText(rawText);
                if (userDictionary != null) {
                    rawText = userDictionary.applyReplacements(rawText);
                }
                asked = rawText;
                rawText = AddonText.defaultRules(rawText);
            }

            final SynthesisParameters params = new SynthesisParameters();
            String requestVoice = VoiceSelectorHelper.resolveVoice(this, request.getVoiceName(), callerUid);
            VoiceSelectorHelper.setRequestPrimaryVoice(
                    requestVoice.equalsIgnoreCase(VoiceSelectorHelper.getDefaultPrimaryVoice(this)) ? null : requestVoice);
            params.setVoiceProfile(requestVoice);
            recycleEngineIfCrowded(tts, true, requestVoice, directVoice);
            // A voice the app named reads the whole text on its own, whatever the text holds; but Tariq and Layla
            // (Cadence) say nothing for Latin letters: a text with no Arabic in it goes to the secondary voice.
            VoiceSelectorHelper.setRequestReadsAll(directVoice != null
                    || VoiceSelectorHelper.isExplicitArabicRequest(this, request.getVoiceName(), callerUid)
                    && !(CadenceVoices.isArabicCadence(requestVoice) && BilingualSegmenter.hasLatin(rawText)
                            && !BilingualSegmenter.hasArabic(rawText)));

            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
            double appRate = readPercentPref(prefs, "language.ara.rate") / 100.0;
            double appPitch = readPercentPref(prefs, "language.ara.pitch") / 100.0;
            double appVolume = readPercentPref(prefs, "language.ara.volume") / 100.0;

            double requestRate = extractRequestRate(request, request.getSpeechRate());
            double requestPitch = extractRequestPitch(request, request.getPitch());
            BilingualHelper.lastRequestRate = requestRate;
            BilingualHelper.lastRequestPitch = requestPitch;
            double requestVolume = extractRequestVolume(request);
            BilingualHelper.lastRequestVolume = requestVolume;

            VoiceCustomizationHelper.syncSettings(this);
            double rate = VoiceCustomizationHelper.calculatePrimaryRate(this, appRate, requestRate);
            double pitch = VoiceCustomizationHelper.calculatePrimaryPitch(this, appPitch, requestPitch);
            double volume = appVolume * requestVolume;
            ConvertSettings own = ConvertSettings.active();
            if (own != null) {
                rate = own.engineRate();
                pitch = own.enginePitch();
                volume = own.engineVolume();
                BilingualHelper.lastRequestRate = rate;
                BilingualHelper.lastRequestPitch = pitch;
                BilingualHelper.lastRequestVolume = 1.0;
            }
            if (volume < 0.0) {
                volume = 0.0;
            }
            if (volume > 4.0) {
                volume = 4.0;
            }
            params.setRate(rate);
            params.setPitch(pitch);
            params.setVolume(volume);
            BilingualHelper.lastSpokenRate = VoiceSettings.rateOf(this, requestVoice, rate);

            boolean isSsml = isSsml(rawText);
            if (isSsml) {
                params.setSSMLMode(true);
            }
            if (directVoice == null && rawText != null && !NeuralVoices.hasOwnRules(requestVoice)) {
                rawText = nameLoneLetter(rawText, isSsml);
            }
            if (directVoice != null) {
                if (!isSsml && rawText != null) {
                    rawText = PhoneNumberHelper.restore(PhoneNumberHelper.apply(this, rawText));
                }
                player = new Player(callback, output, directVoice);
                player.asked = asked;
                player.setSampleRate(ENGINE_SAMPLE_RATE);
                if (output.refused()) {
                    pieceLost |= converting;
                    pieceStopped |= converting;
                    output.done();                            // stopped before it began
                    return;
                }
                BilingualHelper.speakPrepared(this, tts.engine, player,
                        BilingualHelper.prepareDirect(this, rawText, directVoice, params), params);
                recoverSilence(request, tts, player, params, directVoice);
                pieceLost |= converting && soundMissing(request, player);
                player.finish();
                output.done();
                return;
            }
            if (NeuralVoices.hasOwnRules(requestVoice)) {
                // Persian, Urdu or Kurdish as the main voice: its text is read by its own rules, not by those of Arabic
                VoiceSelectorHelper.setRequestReadsAll(true);
                if (!isSsml && rawText != null) {
                    rawText = PhoneNumberHelper.restore(PhoneNumberHelper.apply(this, rawText));
                }
                player = new Player(callback, output, requestVoice);
                player.asked = asked;
                player.setSampleRate(ENGINE_SAMPLE_RATE);
                if (output.refused()) {
                    pieceLost |= converting;
                    pieceStopped |= converting;
                    output.done();                            // stopped before it began
                    return;
                }
                String other = isSsml || !BilingualHelper.isBilingual(this) ? null : VoiceSelectorHelper.resolveSecondaryVoice(this);
                for (String[] run : BilingualHelper.runsOf(rawText, requestVoice, other)) {
                    if (!speaking) {
                        break;
                    }
                    BilingualHelper.speakPrepared(this, tts.engine, player, run[1].equals(requestVoice)
                            ? BilingualHelper.prepareDirect(this, run[0], run[1], params, params) : BilingualHelper.prepareDirect(this, run[0], run[1], params), params);
                    player.finishSegment();
                }
                recoverSilence(request, tts, player, params, requestVoice);
                pieceLost |= converting && soundMissing(request, player);
                player.finish();
                output.done();
                return;
            }
            // Symbols and punctuation are read at the chosen punctuation level;
            // a single typed character keeps its own reading below.
            if (!isSsml && rawText != null && rawText.trim().length() > 1) {
                // Phone numbers first: their "+", "-" and brackets must not be read as symbols.
                // Before them a count written twice, whose digits may look like one: مليون ومئتا ألف (1200000) دولار.
                rawText = PhoneNumberHelper.apply(this, RepeatedCount.prepare(this, rawText));
                rawText = SymbolReadingHelper.apply(this, rawText, interfaceScript());
                rawText = PhoneNumberHelper.restore(rawText);
            }

            player = new Player(callback, output, firstVoice(rawText, requestVoice));
            player.asked = asked;
            player.setSampleRate(ENGINE_SAMPLE_RATE);
            if (output.refused()) {
                pieceLost |= converting;
                pieceStopped |= converting;
                output.done();                            // stopped before it began
                return;
            }

            if (!VoiceManagerHelper.tryHandleTestVoice(this, request, tts.engine, player, params)) {
                boolean isSingleChar = rawText != null
                        && (rawText.length() == 1
                            || rawText.trim().length() == 1
                            || rawText.trim().isEmpty()
                            || ArabicTextNormalizer.getSingleCharName(rawText) != null)
                        && !EmojiPipelineHelper.shouldBypassSingleCharForCustomEmojiVoice(this, rawText);

                if (isSsml || (rawText != null && isSingleChar)) {
                    String text = rawText;
                    // A lone sign or digit is the interface's; what an SSML text leaves without letters, that text's.
                    int script = isSsml ? BilingualSegmenter.firstLetterScript(SSML_TAG.matcher(rawText).replaceAll(" ")) : 0;
                    BilingualSegmenter.setContextScript(script != 0 ? script : interfaceScript());
                    try {
                        try {
                            text = isSsml ? processSsmlText(rawText) : processArabicText(rawText, isSingleChar);
                        } catch (Throwable e) {
                            Log.e(TAG, "Preprocessing failed", e);
                        }
                        if (text != null) {
                            text = text.replace(TATWEEL, "");
                        }
                        LongTextSafetyHelper.synthesizeSafely(this, tts.engine, player, text, params);
                    } finally {
                        BilingualSegmenter.clearContextScript();
                    }
                } else if (rawText != null) {
                    List<String> chunks;
                    BilingualSegmenter.setContextScript(interfaceScript());
                    try {
                        chunks = PausePunctuationHelper.prepareAndRegister(player, rawText, this);
                    } finally {
                        BilingualSegmenter.clearContextScript();
                    }
                    speakChunks(tts, player, params, chunks, rawText);
                }
            }

            recoverSilence(request, tts, player, params, requestVoice);
            pieceLost |= converting && soundMissing(request, player);
            player.finish();
            output.done();
        } catch (Throwable e) {
            Log.e(TAG, "Synthesis error", e);
            lastFailure = Log.getStackTraceString(e);
            try {
                CrashReporter.captureError(this, "RHVoiceService.onSynthesizeText", e);
            } catch (Throwable ignored) {
                // telling of it must not cost the speech
            }
            if (converting || !speakAnyway(request, tts, player, callback, output)) {
                saidBare = !converting && (saidBare || !SpeechRequests.isStale()
                        && BareSpeech.speak(tts.engine, request, callback, callback.hasStarted() ? output.rate : 0));
                if (saidBare) {
                    callback.done();
                } else {
                    output.fail(ENGINE_SAMPLE_RATE);
                }
            }
        } finally {
            startPart("the end of the voice", () -> VoiceSelectorHelper.setRequestPrimaryVoice(null));
            speaking = false;
            lastRequestActivity = android.os.SystemClock.uptimeMillis();
            boolean severalVoices = false;
            try {
                severalVoices = tts.engine != null && tts.engine.usedVoices().size() > 1;
            } finally {
                ttsManager.release(tts);                 // whatever happened, the next request needs it
            }
            if (severalVoices || NeuralVoices.anyLoaded() || CadenceVoices.anyLoaded()) {
                scheduleVoiceCheck();
            }
            PausePunctuationHelper.clearSession(player);  // finish() does it, but an error comes before
            scheduleIdleRelease(IDLE_RELEASE_DELAY_MS);
        }
    }

    /**
     * Something in the preparation of a request failed: its words are spoken all the same, with as few of the rules as it
     * takes. First the way of a single chunk, which has its own nets; then the words as they came, straight to the engine
     * with a voice of its own. False when there was nothing to say or nothing could be heard.
     */
    private boolean speakAnyway(SynthesisRequest request, Tts tts, Player begun, SynthesisCallback callback, RequestOutput output) {
        try {
            String text = request == null ? null : request.getText();
            if (text == null || tts == null || tts.engine == null || output.refused() || SpeechRequests.isStale()) {
                return false;
            }
            if (begun != null && begun.written > 0) {       // part of it was heard: it is not begun again
                startPart("the end of the sound", begun::finish);
                output.done();
                return true;
            }
            if (saidBare) {
                return false;
            }
            text = withoutMarkup(text).trim();
            boolean arabic = false;
            for (int i = 0; i < text.length(); i++) {
                arabic |= text.charAt(i) >= '\u0621' && text.charAt(i) <= '\u064A';
            }
            String voice = null;
            try {
                voice = arabic ? VoiceSelectorHelper.getDefaultPrimaryVoice(this) : VoiceSelectorHelper.resolveSecondaryVoice(this);
            } catch (Throwable t) {
                Log.w(TAG, "The chosen voice could not be found", t);
            }
            if (voice == null || voice.isEmpty()) {
                voice = arabic ? "Zayd" : "Bdl";
            }
            SynthesisParameters params = new SynthesisParameters();
            try {
                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
                params.setRate(VoiceCustomizationHelper.calculatePrimaryRate(this, readPercentPref(prefs, "language.ara.rate") / 100.0,
                        extractRequestRate(request, request.getSpeechRate())));
                params.setPitch(VoiceCustomizationHelper.calculatePrimaryPitch(this, readPercentPref(prefs, "language.ara.pitch") / 100.0,
                        extractRequestPitch(request, request.getPitch())));
                params.setVolume(readPercentPref(prefs, "language.ara.volume") / 100.0 * extractRequestVolume(request));
            } catch (Throwable t) {
                Log.w(TAG, "The usual speed is used", t);
            }
            speaking = true;
            Player player = begun;
            if (player == null) {
                player = new Player(callback, output, voice);
                player.setSampleRate(ENGINE_SAMPLE_RATE);
            }
            try {
                String prepared = arabic ? prefetchChunk(text, BilingualSegmenter.SCRIPT_ARABIC) : text;
                BilingualHelper.speakDirectChunk(tts.engine, player, prepared != null && !prepared.trim().isEmpty() ? prepared : text,
                        voice, params);
            } catch (Throwable t) {
                Log.e(TAG, "The simple way failed too", t);
            }
            if (player.written == 0 && !SpeechRequests.isStale()) {
                speakRaw(tts, player, text, voice, params);
            }
            if (player.written == 0) {
                return false;
            }
            player.finish();
            output.done();
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "The request could not be spoken in any way", t);
            return false;
        }
    }

    /** What a marked-up text says, without its tags; written with nothing that could fail. */
    static String withoutMarkup(String text) {
        if (!isSsml(text)) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        boolean tag = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '<') {
                tag = true;
                out.append(' ');
            } else if (c == '>') {
                tag = false;
            } else if (!tag) {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** Set when a piece of Convert text to audio ended as if it had been spoken, while sound of it is missing. */
    private static volatile boolean pieceLost;

    /** Whether that happened since the last call. */
    static boolean takePieceLost() {
        boolean lost = pieceLost;
        pieceLost = false;
        return lost;
    }

    /** The same, when it was a stop that took the sound, and not the piece itself. */
    private static volatile boolean pieceStopped;

    static boolean takePieceStopped() {
        boolean stopped = pieceStopped;
        pieceStopped = false;
        return stopped;
    }

    /** A stop meant for the item before can reach the next one just as it begins, which then ends early or unheard. */
    private boolean soundMissing(SynthesisRequest request, Player player) {
        boolean stopped = !speaking || SpeechRequests.isStale();
        pieceStopped = stopped;
        return stopped || lostItsSound(request.getText(), player);
    }

    /** The voice that begins a request: the secondary one when the text is all its own, else the request's. */
    private String firstVoice(String text, String requestVoice) {
        try {
            if (text != null && BilingualSegmenter.hasLatin(text) && !BilingualSegmenter.hasArabic(text)
                    && BilingualHelper.isBilingual(this) && !VoiceCatalog.readsLatinItself(this, requestVoice)) {
                return VoiceSelectorHelper.resolveSecondaryVoice(this);
            }
        } catch (Throwable ignored) {
        }
        return requestVoice;
    }

    /**
     * Speaks the chunks one by one while the next chunk is preprocessed on the
     * prefetch thread, inserting the planned pause after each chunk.
     */
    private void speakChunks(Tts tts, Player player, final SynthesisParameters params, List<String> chunks, String text) {
        if (chunks.isEmpty()) {
            return;
        }
        final int[] contextScripts = contextScripts(chunks, text);
        BilingualHelper.PreparedChunk first = prepareChunk(chunks.get(0), contextScripts[0], params);
        if (SpeechRequests.isStale() && player.wanted()) {
            first = prepareChunk(chunks.get(0), contextScripts[0], params);     // the stop was meant for the item before
        }

        // The chunk after the one being spoken is prepared on the prefetch thread. Its preparation
        // starts when the current chunk's first sound has been delivered, so it never delays it.
        final Prefetch prefetch = new Prefetch(chunks, contextScripts, params);
        for (int i = 0; i < chunks.size(); i++) {
            if (!player.wanted()) {
                prefetch.cancel();
                break;
            }
            BilingualHelper.PreparedChunk chunk = i == 0 ? first : prefetch.take(i);
            final int following = i + 1;
            if (following < chunks.size()) {
                player.runOnFirstSound(() -> prefetch.start(following));
            }
            if (chunk != null) {
                player.severalPieces = chunks.size() > 1 || chunk.segments.size() > 1;
                try {
                    BilingualHelper.speakPrepared(this, tts.engine, player, chunk, params);
                } catch (Throwable t) {
                    Log.e(TAG, "Chunk synthesis error, skipping broken chunk safely", t);
                }
            }
            player.runOnFirstSound(null);
            if (following < chunks.size()) {
                prefetch.start(following);              // no sound came: start it now
            }
            if (chunk != null && (following < chunks.size() || ConvertSettings.goesOn()) && speaking) {
                int pauseMs = PausePunctuationHelper.getPauseAfterChunk(player, i);
                if (pauseMs > MIN_INSERTED_PAUSE_MS) {
                    player.finishSegment();
                    player.playSilenceMs(pauseMs - PAUSE_OVERLAP_MS);
                }
            }
        }
        currentPrefetchFuture = null;
    }

    /** The preparation of one chunk ahead on the prefetch thread, for {@link #speakChunks}. */
    private final class Prefetch {
        private final List<String> chunks;
        private final int[] contextScripts;
        private final SynthesisParameters params;
        private int index = -1;
        private Future<BilingualHelper.PreparedChunk> future;

        Prefetch(List<String> chunks, int[] contextScripts, SynthesisParameters params) {
            this.chunks = chunks;
            this.contextScripts = contextScripts;
            this.params = params;
        }

        /** Starts preparing chunk {@code i}, unless it has already been started. */
        void start(int i) {
            if (index == i || i >= chunks.size()) {
                return;
            }
            final String text = chunks.get(i);
            final int script = contextScripts[i];
            index = i;
            final int generation = SpeechRequests.own();
            final ConvertSettings own = ConvertSettings.active();
            final boolean converting = ConvertSettings.converting();
            try {
                future = prefetchExecutor.submit(() -> {
                    SpeechRequests.bind(generation);
                    ConvertSettings.use(own);
                    ConvertSettings.setConverting(converting);
                    // A conversion has no sound playing to protect: its preparation runs at the synthesis
                    // thread's priority, so the next piece is ready sooner (back to normal afterwards).
                    int before = converting ? ArabicSymbolHelper.boostAudioThreadPriority() : Integer.MIN_VALUE;
                    try {
                        if (SpeechRequests.isStale()) {
                            return null;                    // stopped before it started
                        }
                        BilingualHelper.PreparedChunk chunk = prepareChunk(text, script, params);
                        BilingualHelper.soundAhead(chunk);
                        return chunk;
                    } finally {
                        if (before != Integer.MIN_VALUE) {
                            ArabicSymbolHelper.restoreThreadPriority(before);
                        }
                        ConvertSettings.end();
                        SpeechRequests.unbind();
                    }
                });
            } catch (RejectedExecutionException e) {
                // The service is being destroyed while this request is still running (its prefetch
                // thread is already shut down): nothing is prepared ahead, take() prepares it if needed.
                future = null;
                return;
            }
            currentPrefetchFuture = future;
        }

        /** Chunk {@code i}, prepared ahead when possible, else here. */
        BilingualHelper.PreparedChunk take(int i) {
            if (index == i && future != null) {
                try {
                    return future.get();
                } catch (Exception e) {
                    // Interrupted or failed: prepared here below, unless the request was stopped.
                    if (!speaking || SpeechRequests.isStale()) {
                        return null;
                    }
                }
            }
            return prepareChunk(chunks.get(i), contextScripts[i], params);
        }

        void cancel() {
            if (future != null) {
                future.cancel(true);
            }
            currentPrefetchFuture = null;
        }
    }

    /**
     * Processes one chunk and prepares the segments of each voice, all on the calling thread.
     * Null when there is nothing to speak (or preparation failed, as a broken chunk was skipped before).
     */
    private BilingualHelper.PreparedChunk prepareChunk(String chunk, int contextScript, SynthesisParameters params) {
        String text = prefetchChunk(chunk, contextScript);
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        // The split into voices needs the language around the chunk too: without it a chunk with no letters ("0:04",
        // "22:30", "45%") always went to the Arabic voice.
        BilingualSegmenter.setContextScript(contextScript);
        try {
            return BilingualHelper.prepare(this, text, params);
        } catch (Throwable t) {
            Log.e(TAG, "Chunk preparation error, read without its symbols", t);
            return SpeechRequests.isStale() ? null : BilingualHelper.plainChunk(this, text, params);
        } finally {
            BilingualSegmenter.clearContextScript();
        }
    }

    private double normalizeParamValue(double value) {
        if (value < 0.0) {
            return 1.0;
        }
        // Values given in percent (e.g. 150) are scaled to a factor (1.5).
        return value >= 10.0 ? value / 100.0 : value;
    }

    private double normalizeRateValue(double value) {
        if (value <= 0.0) {
            return 1.0;
        }
        return value >= 10.0 ? value / 100.0 : value;
    }

    private static Double readPositiveParam(Bundle params, String[] keys) {
        for (String key : keys) {
            if (!params.containsKey(key)) {
                continue;
            }
            Object value = params.get(key);
            if (value instanceof Number) {
                double d = ((Number) value).doubleValue();
                if (d > 0.0 && Math.abs(d - 1.0) > 0.001) {
                    return d;
                }
            } else if (value instanceof String) {
                try {
                    double d = Double.parseDouble((String) value);
                    if (d > 0.0 && Math.abs(d - 1.0) > 0.001) {
                        return d;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return null;
    }

    private double extractRequestRate(SynthesisRequest request, int speechRate) {
        if (request == null) {
            return 1.0;
        }
        if (speechRate > 0 && speechRate != 100) {
            return speechRate / 100.0;
        }
        Bundle params = request.getParams();
        if (params != null) {
            Double fromParams = readPositiveParam(params, new String[]{"rate", "speechRate", "speech_rate", "speed"});
            if (fromParams != null) {
                return normalizeRateValue(fromParams);
            }
        }
        return 1.0;
    }

    private double extractRequestPitch(SynthesisRequest request, int pitch) {
        if (request == null) {
            return 1.0;
        }
        if (pitch > 0 && pitch != 100) {
            return pitch / 100.0;
        }
        Bundle params = request.getParams();
        if (params != null) {
            Double fromParams = readPositiveParam(params, new String[]{"pitch", "speechPitch", "speech_pitch"});
            if (fromParams != null) {
                return normalizeParamValue(fromParams);
            }
        }
        return 1.0;
    }

    private double extractRequestVolume(SynthesisRequest request) {
        if (request == null) {
            return 1.0;
        }
        Bundle params = request.getParams();
        if (params != null) {
            String[] keys = {TextToSpeech.Engine.KEY_PARAM_VOLUME, "volume", "speech_volume", "speechVolume"};
            for (String key : keys) {
                if (!params.containsKey(key)) {
                    continue;
                }
                Object value = params.get(key);
                if (value instanceof Number) {
                    double d = ((Number) value).doubleValue();
                    if (d >= 0.0) {
                        return normalizeParamValue(d);
                    }
                } else if (value instanceof String) {
                    try {
                        double d = Double.parseDouble((String) value);
                        if (d >= 0.0) {
                            return normalizeParamValue(d);
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        return 1.0;
    }
}
