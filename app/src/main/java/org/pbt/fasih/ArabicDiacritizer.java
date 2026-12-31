package org.pbt.fasih;

import android.content.Context;
import android.content.Intent;
import android.util.Log;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.planetblindtech.barq.barq;

/**
 * Arabic diacritization with the diacritizer chosen in the settings (see {@link DiacritizerModelHelper}):
 * Rawi + Barq, Rawi alone, or Barq alone. Rawi runs in its own native library ({@link RawiNative}),
 * Barq in PlanetBlindTech's. Long texts are split by {@link LongTextSafetyHelper}, which calls back
 * into {@link #diacritizeSingleWindow(String)} for each window.
 */
public class ArabicDiacritizer {

    private final Context context;
    private static final String TAG = "ArabicDiacritizer";
    private static final String VOCAB_ASSET = "model/vocab.json";
    private static final String RAWN_ASSET = "model/rawi_fasih.rawn";
    /** The copy of the int8 model (Fasih for NVDA 2.23, 2.5 MB); its own name, so an older fp32 copy is never taken for it. */
    private static final String RAWN_FILE = "rawi_fasih_i8.rawn";
    /** Copies of the model that earlier versions ran with ONNX Runtime: removed, they are no longer read. */
    private static final String LEGACY_ONNX_FILE = "rawi_ensemble.onnx";
    /** The fp32 copy of the model that versions up to 1.1 (46) extracted (9.7 MB): no longer read. */
    private static final String LEGACY_FP32_FILE = "rawi_fasih.rawn";

    // Size limits that identify a usable copy of the bundled Rawi model.
    private static final long MIN_RAWI_BYTES = 2_000_000L;
    private static final Object EXTRACT_LOCK = new Object();
    private static final long MAX_RAWI_BYTES = 12_000_000L;

    /**
     * Rawi + Barq: where Rawi's confidence on any character of a word is below this, the whole word is
     * taken from Barq (measured with Barq 2026.12.29: fewer wrong words than with 0.75).
     */
    private static final float RAWI_BARQ_GATE = 0.85f;

    private barq barqEngine = null;
    private volatile RawiNative rawi = null;
    /** A load that failed is tried again only after RAWI_RETRY_NS (no retry on every sentence). */
    private boolean rawiFailed = false;
    private long rawiRetryAtNs = 0L;
    private boolean rawiReported = false;
    private static final long RAWI_RETRY_NS = 60_000_000_000L;
    /**
     * True while Rawi cannot run on this phone (its library or model cannot be loaded): Barq, which runs
     * wherever the app runs, diacritizes in its place until Rawi loads, so the text is never left bare.
     */
    private volatile boolean barqStandIn = false;
    private boolean barqFailed = false;
    private boolean barqReported = false;
    /** Why the last Rawi load failed, for the error report. */
    private String rawiFailure = null;

    private Map<String, Integer> charToIdx = new HashMap<>();
    private Map<Integer, String> idxToDiac = new HashMap<>();
    private boolean isLoaded = false;

    private static final int CACHE_SIZE = 1500;
    private static final android.util.LruCache<String, String> DIACRITICS_CACHE = new android.util.LruCache<>(CACHE_SIZE);

    /** A model fixed for this instance (the diacritization screen), or null for the one chosen in the settings. */
    private final String model;

    public ArabicDiacritizer(Context context) {
        this(context, null);
    }

    /** A diacritizer that always uses {@code model} (one of DiacritizerModelHelper.MODEL_*), whatever the settings say. */
    public ArabicDiacritizer(Context context, String model) {
        this.context = context;
        this.model = model;
    }

    private boolean barqSelected() {
        return model != null ? DiacritizerModelHelper.MODEL_BARQ.equals(model) : DiacritizerModelHelper.isBarqSelected(context);
    }

    private boolean rawiBarqSelected() {
        return model != null ? DiacritizerModelHelper.MODEL_RAWI_BARQ.equals(model)
                : DiacritizerModelHelper.isRawiBarqSelected(context);
    }

    public synchronized boolean isLoaded() {
        boolean rawiReady = isLoaded && rawi != null;
        if (barqSelected()) {
            return DiacritizerModelHelper.isBarqOpen(barqEngine) || (rawiStandsInForBarq() && rawiReady);
        }
        if (barqStandIn) {
            return DiacritizerModelHelper.isBarqOpen(barqEngine);
        }
        if (rawiBarqSelected()) {
            // When Barq cannot be loaded, Rawi alone diacritizes, rather than nothing
            return rawiReady && (DiacritizerModelHelper.isBarqOpen(barqEngine) || rawiStandsInForBarq());
        }
        return rawiReady;
    }

    /**
     * For speech, when the chosen Barq (or Rawi + Barq) cannot be loaded, Rawi diacritizes instead of
     * nothing. Not for a diacritizer fixed to one model (the diacritization screen), which shows that model's work.
     */
    private boolean rawiStandsInForBarq() {
        return model == null && barqFailed;
    }

    public void warmup() {
        if (warm || !isLoaded()) return;
        try {
            // A first pass allocates the working memory of each model that will be asked, before the first real
            // sentence. Not through the cache, which outlives them and would answer in their place.
            if (rawi != null) {
                runRawi("بسم الله الرحمن الرحيم", true);
            }
            if (model == null && (barqSelected() || barqStandIn || rawiBarqSelected()
                    || DiacritizerModelHelper.isShortTextBarqOn(context))) {
                synchronized (this) {
                    if (!DiacritizerModelHelper.isBarqOpen(barqEngine) && !barqFailed) {
                        openBarqLocked();
                    }
                }
                DiacritizerModelHelper.diacritizeBarq(barqEngine, "بسم الله");
            }
            warm = true;
            Log.d(TAG, "Diacritizer warmup completed");
        } catch (Throwable t) {
            Log.w(TAG, "Diacritizer warmup ignored", t);
        }
    }

    /** True once {@link #warmup} is done, until another model is chosen or {@link #release}. */
    private volatile boolean warm;

    /** True once a load has succeeded, until {@link #release}. */
    private volatile boolean usable;
    private final java.util.concurrent.atomic.AtomicInteger loading = new java.util.concurrent.atomic.AtomicInteger();

    /** Being loaded for the first time right now: whoever asks for its marks would wait for all of it. */
    boolean isStillLoading() {
        return loading.get() > 0 && !usable;
    }

    /**
     * Rawi + Barq, while Rawi is loading: Barq, already open, once that has taken {@link #RAWI_PATIENCE_MS}. It then
     * diacritizes in place of both, so the first words are neither late nor without marks. Null at any other time.
     */
    barq barqMeanwhile() {
        barq open = barqOpenFirst;
        return open != null && android.os.SystemClock.uptimeMillis() - loadStarted >= RAWI_PATIENCE_MS ? open : null;
    }

    private volatile barq barqOpenFirst;
    private volatile long loadStarted;
    private static final long RAWI_PATIENCE_MS = 250;

    public boolean load() {
        if (loading.getAndIncrement() == 0) {
            loadStarted = android.os.SystemClock.uptimeMillis();
        }
        try {
            synchronized (this) {
                boolean ok = loadLocked();
                usable = ok;
                return ok;
            }
        } finally {
            loading.decrementAndGet();
        }
    }

    private boolean loadLocked() {
        if (barqSelected()) {
            if (DiacritizerModelHelper.isBarqOpen(barqEngine)) {
                releaseRawiLocked();
                return true;
            }
            if (!barqFailed || model != null) {
                openBarqLocked();
            }
            if (!barqFailed) {
                releaseRawiLocked();
                return true;
            }
            if (!rawiStandsInForBarq()) {
                return false;
            }
            boolean rawiReady = (isLoaded && rawi != null) || loadRawiLocked();
            if (rawiReady) {
                Log.w(TAG, "Barq cannot be loaded: Rawi diacritizes in its place");
            }
            return rawiReady;
        }
        if (!rawiBarqSelected()) {
            if ((isLoaded && rawi != null) || loadRawiLocked()) {
                barqStandIn = false;
                releaseBarqLocked();
                return true;
            }
            return standInLocked();
        }
        boolean rawiReady = isLoaded && rawi != null;
        if (!rawiReady) {
            // Barq opens in a moment: it comes first, and reads for speech until Rawi is there
            if (model == null && !barqFailed && !DiacritizerModelHelper.isBarqOpen(barqEngine)) {
                openBarqLocked();
            }
            barqOpenFirst = model == null && DiacritizerModelHelper.isBarqOpen(barqEngine) ? barqEngine : null;
            try {
                rawiReady = loadRawiLocked();
            } finally {
                barqOpenFirst = null;
            }
        }
        if (!rawiReady) {
            return standInLocked();
        }
        barqStandIn = false;
        if (!DiacritizerModelHelper.isBarqOpen(barqEngine) && !barqFailed) {
            openBarqLocked();
            if (barqFailed && rawiStandsInForBarq()) {
                Log.w(TAG, "Barq cannot be loaded: Rawi alone diacritizes");
            }
        }
        return DiacritizerModelHelper.isBarqOpen(barqEngine) || rawiStandsInForBarq();
    }

    /** Rawi cannot run here: Barq takes its place. False when Barq cannot be opened either. */
    private boolean standInLocked() {
        if (!DiacritizerModelHelper.isBarqOpen(barqEngine) && !barqFailed) {
            openBarqLocked();
        }
        barqStandIn = DiacritizerModelHelper.isBarqOpen(barqEngine);
        if (barqStandIn) {
            Log.w(TAG, "Rawi cannot run on this device: Barq diacritizes in its place");
        }
        return barqStandIn;
    }

    /** While Barq stands in, Rawi is tried again once its retry time has come. */
    private synchronized void retryRawiIfDue() {
        if (!barqStandIn || barqSelected() || (rawiFailed && System.nanoTime() - rawiRetryAtNs < 0)) {
            return;
        }
        if (loadRawiLocked()) {
            barqStandIn = false;
            if (!rawiBarqSelected()) {
                releaseBarqLocked();
            }
        }
    }

    /**
     * Opens Barq and records the result. When Barq is the model in use (Barq, or Rawi + Barq) and cannot be opened,
     * the Barq error dialog is shown, as for Rawi: with Barq chosen the setting moves to Rawi, with Rawi + Barq Rawi
     * alone diacritizes until Barq works.
     */
    private void openBarqLocked() {
        barqEngine = DiacritizerModelHelper.loadBarq(context);
        barqFailed = !DiacritizerModelHelper.isBarqOpen(barqEngine);
        if (!barqFailed) {
            if (model == null) {
                DiacritizerModelHelper.barqLoaded(context);
            }
            return;
        }
        if (barqReported || !(barqSelected() || rawiBarqSelected())) {
            return;
        }
        barqReported = true;
        boolean switched = model == null && DiacritizerModelHelper.switchToRawiAfterBarqFailure(context);
        try {
            CrashReporter.reportBarqFailure(context, "Barq could not be loaded: " + DiacritizerModelHelper.lastBarqError, switched);
        } catch (Throwable ignored) {
        }
        if (switched) {
            try {
                LocalBroadcastManager.getInstance(context.getApplicationContext())
                        .sendBroadcast(new Intent(RHVoiceService.ACTION_CONFIG_CHANGE));
            } catch (Throwable ignored) {
            }
        }
    }

    /** Loads the Rawi model into its native library; false when that is not possible here. */
    private boolean loadRawiLocked() {
        if (rawiFailed && System.nanoTime() - rawiRetryAtNs < 0) return false;
        rawiFailure = null;
        boolean ok = loadRawiOnce();
        rawiFailed = !ok;
        if (!ok) {
            rawiRetryAtNs = System.nanoTime() + RAWI_RETRY_NS;
        }
        if (ok) {
            if (model == null) {
                DiacritizerModelHelper.rawiLoaded(context);
            }
        } else if (!rawiReported) {
            rawiReported = true;
            boolean switched = model == null && DiacritizerModelHelper.switchToBarqAfterRawiFailure(context);
            try {
                CrashReporter.reportRawiFailure(context, rawiFailure != null ? rawiFailure : "Rawi could not be loaded",
                        switched);
            } catch (Throwable ignored) {
            }
            if (switched) {
                try {
                    LocalBroadcastManager.getInstance(context.getApplicationContext())
                            .sendBroadcast(new Intent(RHVoiceService.ACTION_CONFIG_CHANGE));
                } catch (Throwable ignored) {
                }
            }
        }
        return ok;
    }

    private boolean loadRawiOnce() {
        if (!RawiNative.isAvailable()) {
            rawiFailure = "libfasih_rawi cannot be loaded: " + RawiNative.loadError();
            isLoaded = false;
            return false;
        }
        try {
            if (charToIdx.isEmpty() || idxToDiac.isEmpty()) {
                JSONObject vocabJson = loadVocab();
                if (vocabJson == null) {
                    Log.e(TAG, "Failed to load vocab.json");
                    rawiFailure = "vocab.json cannot be read";
                    return false;
                }

                JSONObject charToIdxObj = vocabJson.getJSONObject("char_to_idx");
                Iterator<String> charKeys = charToIdxObj.keys();
                while (charKeys.hasNext()) {
                    String key = charKeys.next();
                    charToIdx.put(key, charToIdxObj.getInt(key));
                }

                JSONObject diacToIdxObj = vocabJson.getJSONObject("diac_to_idx");
                Iterator<String> diacKeys = diacToIdxObj.keys();
                while (diacKeys.hasNext()) {
                    String key = diacKeys.next();
                    idxToDiac.put(diacToIdxObj.getInt(key), key);
                }
            }

            // With 4 cores or more the two directions of the model run side by side (same result, sooner).
            int cpuCores = Runtime.getRuntime().availableProcessors();
            int threads = cpuCores >= 4 ? 2 : 1;

            File modelDir = new File(context.getFilesDir(), "model");
            File modelFile = new File(modelDir, RAWN_FILE);
            RawiNative opened;
            // One extraction at a time in the whole app: the engine and the diacritization screen each have their
            // own diacritizer, and two copies of the model written at once could leave no file at all.
            synchronized (EXTRACT_LOCK) {
                if (!isUsableRawiFile(modelFile)) {
                    Log.i(TAG, "Extracting the Rawi model from assets...");
                    copyAssetToFile(RAWN_ASSET, modelFile);
                }
                opened = RawiNative.open(modelFile.getAbsolutePath(), threads);
                if (opened == null) {
                    // A damaged copy (an interrupted update, a full disk): extract it once more.
                    Log.w(TAG, "Rawi model unreadable, extracting it again");
                    copyAssetToFile(RAWN_ASSET, modelFile);
                    opened = RawiNative.open(modelFile.getAbsolutePath(), threads);
                }
            }
            if (opened == null) {
                rawiFailure = "The Rawi model cannot be opened (" + modelFile.length() + " bytes)";
                isLoaded = false;
                return false;
            }
            int maxId = unkForVocab();
            for (Integer id : charToIdx.values()) {
                if (id != null && id > maxId) maxId = id;
            }
            if (maxId >= opened.vocabSize()) {
                Log.e(TAG, "Rawi vocabulary (" + (maxId + 1) + ") larger than the model's (" + opened.vocabSize() + ")");
                rawiFailure = "Rawi vocabulary (" + (maxId + 1) + ") larger than the model's (" + opened.vocabSize() + ")";
                opened.close();
                isLoaded = false;
                return false;
            }
            rawi = opened;
            isLoaded = true;
            deleteLegacyOnnxCopies();
            Log.i(TAG, "Rawi Diacritizer loaded (threads=" + threads + ", cores=" + cpuCores + ")");
            return true;
        } catch (Throwable e) {
            // Throwable, not Exception: a native library that cannot load here must not stop the engine.
            Log.e(TAG, "Error loading Rawi diacritizer", e);
            rawiFailure = String.valueOf(e);
            isLoaded = false;
            return false;
        }
    }

    /** Copies earlier versions kept: the model for ONNX Runtime and the fp32 Rawi model (each about 10 MB), no longer used. */
    private void deleteLegacyOnnxCopies() {
        File[] legacy = {new File(new File(context.getFilesDir(), "model"), LEGACY_ONNX_FILE),
                new File(context.getCacheDir(), LEGACY_ONNX_FILE),
                new File(new File(context.getFilesDir(), "model"), LEGACY_FP32_FILE)};
        for (File f : legacy) {
            if (f.exists() && !f.delete()) {
                Log.w(TAG, "Could not delete " + f);
            }
        }
    }

    private static boolean isUsableRawiFile(File file) {
        return file.exists() && file.length() >= MIN_RAWI_BYTES && file.length() <= MAX_RAWI_BYTES;
    }

    private String diacritizeWithBarq(String text) {
        barq engine = barqEngine;
        if (!DiacritizerModelHelper.isBarqOpen(engine)) {
            load();
            engine = barqEngine;
        }
        String result = DiacritizerModelHelper.diacritizeBarq(engine, text);
        if (result == null && load()) {
            result = DiacritizerModelHelper.diacritizeBarq(barqEngine, text);
        }
        return result;
    }

    /**
     * Raw whole-string diacritization that mirrors the Windows (Python)
     * DirectRawiDiacritizer.__call__ byte-for-byte:
     *   - build "bare" by NFD-normalising, dropping symbol (So) and mark (Mn)
     *     characters (this folds أ/ؤ/ئ to ا/و/ي, exactly like Python);
     *   - run the model on the whole string in one pass (no punctuation splitting,
     *     no phrase rules);
     *   - reattach the predicted mark to each letter and return.
     * The merge with the user's own diacritics and hamza restoration are done by
     * the caller, in the same order as Windows, so the two platforms match.
     */
    public String diacritizeWhole(String text) {
        if (shortTextForBarq(text)) {
            String byBarq = diacritizeShortWithBarq(text);
            if (byBarq != null) {
                return byBarq;
            }
        }
        return LongTextSafetyHelper.diacritizePreservingContext(this, text);
    }

    /**
     * Rawi reads a word from the sentence around it, and with too little sentence it guesses.
     * Measured by Riad on 250 sentences, a word alone is right 57.9% of the time with Rawi and 93.0% with Barq
     * (Rawi + Barq 91.9%); 5 words 90.4% / 96.1%; 8 words 94.0% / 97.7%; a whole sentence 99.5% / 97.9%. So when
     * Rawi or Rawi + Barq is chosen, a text of fewer than eight Arabic words (a list item, a button, a short line)
     * goes to Barq. Not when the text is a piece of a longer one read with its neighbours as context, and not for
     * the diacritization screen, which shows the chosen model's own work.
     */
    private static final int SHORT_TEXT_WORDS = 8;
    private static final Pattern AR_WORD = Pattern.compile("[\u0621-\u064A]{2,}");

    private boolean shortTextForBarq(String text) {
        if (model != null || text == null || barqSelected() || !DiacritizerModelHelper.isShortTextBarqOn(context)
                || LongTextSafetyHelper.hasNeighborContext()) {
            return false;
        }
        Matcher m = AR_WORD.matcher(stripMarks(text));
        int words = 0;
        while (m.find()) {
            if (++words >= SHORT_TEXT_WORDS) {
                return false;
            }
        }
        return words > 0;
    }

    /** Barq's marks for a short text, or null when Barq cannot be used here (then the chosen model reads it). */
    private String diacritizeShortWithBarq(String text) {
        if (SpeechRequests.isStale()) {
            return text;
        }
        String cacheKey = "short-barq:" + text;
        synchronized (DIACRITICS_CACHE) {
            String cached = DIACRITICS_CACHE.get(cacheKey);
            if (cached != null) {
                return cached;
            }
        }
        barq engine = barqMeanwhile();                    // while Rawi loads, the lock below is held for as long
        if (engine == null) {
            synchronized (this) {
                if (!DiacritizerModelHelper.isBarqOpen(barqEngine) && !barqFailed) {
                    openBarqLocked();
                }
                engine = barqEngine;
            }
        }
        if (!DiacritizerModelHelper.isBarqOpen(engine)) {
            return null;
        }
        String result = DiacritizerModelHelper.diacritizeBarq(engine, text);
        if (result == null || result.trim().isEmpty()) {
            return null;
        }
        synchronized (DIACRITICS_CACHE) {
            DIACRITICS_CACHE.put(cacheKey, result);
        }
        return result;
    }

    /**
     * Diacritizes one window of text in a single model pass. Called by
     * {@link LongTextSafetyHelper}, which splits long input into windows with context.
     */
    public String diacritizeSingleWindow(String text) {
        if (text == null || text.trim().isEmpty() || SpeechRequests.isStale()) return text;
        barq meanwhile = ConvertSettings.converting() ? null : barqMeanwhile();
        if (meanwhile != null) {
            String byBarq = DiacritizerModelHelper.diacritizeBarq(meanwhile, text);
            if (byBarq != null && !byBarq.trim().isEmpty()) {
                return byBarq;                            // not kept: Rawi reads this text too the next time
            }
        }
        if (!isLoaded() && !load()) return text;
        if (barqStandIn) {
            retryRawiIfDue();
        }
        boolean standIn = barqStandIn;

        // The key includes the selected model, so switching models never returns stale marks.
        String cacheKey = standIn ? "barq-stand-in:" + text
                : (model != null ? model + ":" + text : DiacritizerModelHelper.makeCacheKey(context, text));
        synchronized (DIACRITICS_CACHE) {
            String cached = DIACRITICS_CACHE.get(cacheKey);
            if (cached != null) {
                return cached;
            }
        }

        if (barqSelected() && !standIn && !DiacritizerModelHelper.isBarqOpen(barqEngine) && rawiStandsInForBarq()
                && rawi != null) {
            RawiPass alone = runRawi(text, false);     // Barq cannot be loaded, Rawi takes its place
            if (alone == null || alone.bare.isEmpty()) {
                return text;
            }
            return decode(alone.bare, alone.classes, 0, alone.bare.length());
        }
        if (standIn || barqSelected()) {
            String result = diacritizeWithBarq(text);
            if (result == null) return text;
            synchronized (DIACRITICS_CACHE) {
                DIACRITICS_CACHE.put(cacheKey, result);
            }
            return result;
        }

        boolean withBarq = rawiBarqSelected();
        RawiPass pass = runRawi(text, withBarq);
        if (pass == null && model == null && !SpeechRequests.isStale()) {
            // Rawi did not answer for this text: Barq diacritizes it instead of it being read bare,
            // which is a different text in Arabic (not cached, so Rawi is used again for the next one)
            String standInText = barqForFailedRawi(text);
            return standInText != null ? standInText : text;
        }
        if (pass == null || pass.bare.isEmpty()) {
            return text;
        }
        String result;
        if (withBarq) {
            String theirs = diacritizeWithBarqIfOpen(pass.bare);
            if (theirs != null) {
                result = mergeWithBarq(pass, theirs);
            } else if (rawiStandsInForBarq()) {
                // Barq cannot be loaded: Rawi alone, rather than no harakat at all (not cached, so Rawi +
                // Barq is used again as soon as Barq can be)
                return decode(pass.bare, pass.classes, 0, pass.bare.length());
            } else {
                return text;
            }
        } else {
            result = decode(pass.bare, pass.classes, 0, pass.bare.length());
        }
        synchronized (DIACRITICS_CACHE) {
            DIACRITICS_CACHE.put(cacheKey, result);
        }
        return result;
    }

    /** What one Rawi pass gives: the text without its diacritics, and per character a class and a confidence. */
    private static final class RawiPass {
        final String bare;
        final int[] classes;
        final float[] confidence;

        RawiPass(String bare, int[] classes, float[] confidence) {
            this.bare = bare;
            this.classes = classes;
            this.confidence = confidence;
        }
    }

    /** {@code text} without its Arabic diacritics and tatweel, every base letter kept as it is. */
    private static String stripMarks(String text) {
        StringBuilder bareSb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!isArabicDiacriticMark(c)) {
                bareSb.append(c);
            }
        }
        return bareSb.toString();
    }

    /** One Rawi pass over {@code text}; null when the model fails. */
    private RawiPass runRawi(String text, boolean withConfidence) {
        // Strip only Arabic diacritics and tatweel, keeping all base letters
        // (including أ إ آ ؤ ئ ء ى ا ٱ) exactly as they are in the input.
        String bare = stripMarks(text);
        if (bare.isEmpty()) return new RawiPass(bare, new int[0], new float[0]);
        RawiNative model = rawi;
        if (model == null) return null;

        // Tokenize: flatten Hamza variants only for model vocabulary lookup,
        // but keep the original characters in 'bare' for reassembly.
        long[] tokenIds = new long[bare.length()];
        int unkId = unkForVocab();
        for (int i = 0; i < bare.length(); i++) {
            char mapped = mapCharForVocab(bare.charAt(i));
            Integer id = charToIdx.get(String.valueOf(mapped));
            tokenIds[i] = id != null ? id : unkId;
        }
        int[] classes = new int[tokenIds.length];
        float[] confidence = withConfidence ? new float[tokenIds.length] : null;
        try {
            if (!model.run(tokenIds, tokenIds.length, classes, confidence)) return null;
        } catch (Throwable e) {
            Log.e(TAG, "Error during whole-string diacritization", e);
            return null;
        }
        return new RawiPass(bare, classes, confidence);
    }

    /**
     * Characters {@code from} to {@code to} of {@code bare} with Rawi's diacritics: each predicted mark is
     * attached to its ORIGINAL letter (أ إ آ ؤ ئ ء ى ا are kept exactly as in the input).
     */
    private String decode(String bare, int[] classes, int from, int to) {
        StringBuilder out = new StringBuilder((to - from) * 2);
        for (int i = from; i < to; i++) {
            char ch = bare.charAt(i);
            out.append(ch);
            if (i < classes.length && Character.isLetter(ch)) {
                String mark = idxToDiac.get(classes[i]);
                if (mark != null && !mark.isEmpty()) out.append(mark);
            }
        }
        return out.toString();
    }

    /**
     * Rawi + Barq, as in Fasih for NVDA 2.1: Rawi's diacritics, except that a word of two characters or more
     * on which Rawi is unsure anywhere (confidence below {@link #RAWI_BARQ_GATE}) is taken whole from Barq
     * ({@code theirsText}), since the two make different mistakes. When Barq splits the text into a different
     * number of words, the words cannot be matched and Rawi's diacritics are used, as in Fasih for NVDA.
     */
    private String mergeWithBarq(RawiPass pass, String theirsText) {
        if (pass.confidence == null) return decode(pass.bare, pass.classes, 0, pass.bare.length());
        String[] pieces = pass.bare.split(" ", -1);
        String[] theirs = theirsText.split(" ", -1);
        if (theirs.length != pieces.length) return decode(pass.bare, pass.classes, 0, pass.bare.length());
        StringBuilder out = new StringBuilder(pass.bare.length() * 2);
        int pos = 0;
        for (int k = 0; k < pieces.length; k++) {
            String word = pieces[k];
            int end = pos + word.length();
            String seg = null;
            if (word.length() > 1 && !theirs[k].isEmpty()) {
                float min = 1f;
                for (int i = pos; i < end; i++) min = Math.min(min, pass.confidence[i]);
                if (min < RAWI_BARQ_GATE) seg = theirs[k];
            }
            if (k > 0) out.append(' ');
            out.append(seg != null ? seg : decode(pass.bare, pass.classes, pos, end));
            pos = end + 1;
        }
        return out.toString();
    }

    /** Barq's diacritics for {@code text} when Barq is loaded, else null (it is never loaded from here). */
    /** Barq for one text Rawi did not answer, opened if needed and kept open, as for short texts. */
    private String barqForFailedRawi(String text) {
        barq engine;
        synchronized (this) {
            if (!DiacritizerModelHelper.isBarqOpen(barqEngine) && !barqFailed) {
                openBarqLocked();
            }
            engine = barqEngine;
        }
        if (!DiacritizerModelHelper.isBarqOpen(engine)) {
            return null;
        }
        String result = DiacritizerModelHelper.diacritizeBarq(engine, text);
        return result == null || result.trim().isEmpty() ? null : result;
    }

    /**
     * Barq's reading of {@code text} with the writer's marks in it, or null. Barq is opened if short texts may use it,
     * and otherwise asked only when it is there: the diacritization screen shows the chosen model's own work.
     */
    String keepingMarks(String text) {
        if (SpeechRequests.isStale()) {
            return null;
        }
        String cacheKey = "marks:" + text;
        synchronized (DIACRITICS_CACHE) {
            String cached = DIACRITICS_CACHE.get(cacheKey);
            if (cached != null) {
                return cached;
            }
        }
        barq engine = barqMeanwhile();
        if (engine == null) {
            synchronized (this) {
                if (model == null && !DiacritizerModelHelper.isBarqOpen(barqEngine) && !barqFailed
                        && DiacritizerModelHelper.isShortTextBarqOn(context)) {
                    openBarqLocked();
                }
                engine = barqEngine;
            }
        }
        String result = DiacritizerModelHelper.diacritizeKeepingMarks(engine, text);
        if (result != null) {
            synchronized (DIACRITICS_CACHE) {
                DIACRITICS_CACHE.put(cacheKey, result);
            }
        }
        return result;
    }

    private String diacritizeWithBarqIfOpen(String text) {
        barq engine = barqEngine;
        if (!DiacritizerModelHelper.isBarqOpen(engine)) return null;
        return DiacritizerModelHelper.diacritizeBarq(engine, text);
    }

    /**
     * Returns true for Arabic combining diacritical marks, Hamza combining
     * marks (U+0654/U+0655), superscript alef, and tatweel — characters that
     * should be stripped before feeding text to the Rawi model, but that are
     * NOT base letters. This deliberately does NOT strip Hamza seat characters
     * (أ إ آ ؤ ئ ء ٱ) which are base letters and must be preserved.
     */
    private static boolean isArabicDiacriticMark(char c) {
        return (c >= '\u064B' && c <= '\u0652')  // fathatan .. sukun
            || c == '\u0653'    // maddah above
            || c == '\u0654'    // hamza above (combining, from NFD)
            || c == '\u0655'    // hamza below (combining, from NFD)
            || c == '\u0670'    // superscript alef
            || c == '\u0640';   // tatweel
    }

    private int unkForVocab() {
        Integer unk = charToIdx.get("<UNK>");
        return unk != null ? unk : 1;
    }

    private char mapCharForVocab(char c) {
        if (c == 'أ' || c == 'إ' || c == 'آ' || c == 'ٱ') return 'ا';
        if (c == 'ؤ') return 'و';
        if (c == 'ئ') return 'ي';
        return c;
    }

    private JSONObject loadVocab() {
        try (InputStream is = context.getAssets().open(VOCAB_ASSET)) {
            int size = is.available();
            byte[] buffer = new byte[size];
            int read = 0;
            while (read < size) {
                int r = is.read(buffer, read, size - read);
                if (r == -1) break;
                read += r;
            }
            return new JSONObject(new String(buffer, StandardCharsets.UTF_8));
        } catch (Exception e) {
            Log.e(TAG, "Error reading vocab.json from assets", e);
            return null;
        }
    }

    private void copyAssetToFile(String assetPath, File destFile) throws java.io.IOException {
        if (destFile.getParentFile() != null) {
            destFile.getParentFile().mkdirs();
        }
        File tmpFile = new File(destFile.getAbsolutePath() + "." + android.os.Process.myTid() + ".tmp");
        try (InputStream in = new java.io.BufferedInputStream(context.getAssets().open(assetPath), 65536);
             OutputStream out = new java.io.BufferedOutputStream(new FileOutputStream(tmpFile), 65536)) {
            byte[] buffer = new byte[65536];
            int len;
            while ((len = in.read(buffer)) != -1) {
                out.write(buffer, 0, len);
            }
            out.flush();
        }
        // The new copy replaces the old one in one step (no moment without a model).
        if (!tmpFile.renameTo(destFile)) {
            destFile.delete();
            if (!tmpFile.renameTo(destFile)) {
                tmpFile.delete();
                throw new java.io.IOException("could not put the model in place: " + destFile);
            }
        }
    }

    private static class CharWithDiac {
        char baseChar;
        String diacritics;
        CharWithDiac(char baseChar, String diacritics) {
            this.baseChar = baseChar;
            this.diacritics = diacritics;
        }
    }

    private static List<CharWithDiac> parseCharsWithDiac(String text) {
        List<CharWithDiac> list = new ArrayList<>();
        int i = 0;
        int len = text.length();
        while (i < len) {
            char base = text.charAt(i);
            i++;
            StringBuilder diac = new StringBuilder();
            while (i < len && isDiacriticChar(text.charAt(i))) {
                diac.append(text.charAt(i));
                i++;
            }
            list.add(new CharWithDiac(base, diac.toString()));
        }
        return list;
    }

    private static boolean isDiacriticChar(char c) {
        return (c >= 0x064B && c <= 0x0652) || c == 0x0653 || c == 0x0670;
    }

    private static final String TANWEEN_SET = "\u064B\u064C\u064D"; // ً ٌ ٍ
    private static boolean isTanween(char c) { return TANWEEN_SET.indexOf(c) != -1; }
    private static boolean isAlifChar(char c) { return c == '\u0627' || c == '\u0649'; } // ا ى
    private static boolean anyTanween(String s) {
        for (int i = 0; i < s.length(); i++) if (isTanween(s.charAt(i))) return true;
        return false;
    }
    private static String dropTanween(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) if (!isTanween(s.charAt(i))) b.append(s.charAt(i));
        return b.toString();
    }
    private static String keepTanween(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) if (isTanween(s.charAt(i))) b.append(s.charAt(i));
        return b.toString();
    }
    private static String dropShortVowels(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\u064E' && c != '\u064F' && c != '\u0650') b.append(c);
        }
        return b.toString();
    }

    /** Faithful port of the Windows (Python) _dedupe_tanween_alif, in place. */
    private static void dedupeTanweenAlif(List<CharWithDiac> pairs) {
        int n = pairs.size();
        for (int i = 0; i < n - 1; i++) {
            CharWithDiac cur = pairs.get(i);
            CharWithDiac next = pairs.get(i + 1);
            boolean isLastAlif = (i + 1 == n - 1) && isAlifChar(next.baseChar);
            if (!isLastAlif) continue;

            boolean consT = anyTanween(cur.diacritics);
            boolean alifT = anyTanween(next.diacritics);
            if (consT && alifT) {
                cur.diacritics = dropTanween(cur.diacritics);
            } else if (consT && !alifT) {
                String moved = keepTanween(cur.diacritics);
                cur.diacritics = dropTanween(cur.diacritics);
                next.diacritics = dropShortVowels(next.diacritics) + moved;
            }
        }
    }

    /**
     * Faithful port of the Windows (Python) merge_user_diacritics, so both platforms
     * produce identical tashkeel: prefer the user's own marks where supplied, else the
     * model's, then collapse a tanween duplicated across the consonant/alif boundary.
     */
    public static String mergeUserDiacritics(String originalText, String modelDiacritized) {
        if (originalText == null || modelDiacritized == null || originalText.isEmpty() || modelDiacritized.isEmpty()) {
            return modelDiacritized;
        }

        List<CharWithDiac> origList = parseCharsWithDiac(originalText);
        List<CharWithDiac> modelList = parseCharsWithDiac(modelDiacritized);

        if (origList.size() != modelList.size()) {
            String[] oWords = originalText.split(" ", -1);
            String[] mWords = modelDiacritized.split(" ", -1);
            if (oWords.length > 1 && oWords.length == mWords.length) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < oWords.length; i++) {
                    if (i > 0) sb.append(" ");
                    sb.append(mergeUserDiacritics(oWords[i], mWords[i]));
                }
                return sb.toString();
            }
            return modelDiacritized;
        }

        List<CharWithDiac> merged = new ArrayList<>();
        for (int i = 0; i < origList.size(); i++) {
            CharWithDiac orig = origList.get(i);
            CharWithDiac model = modelList.get(i);
            String diac = !orig.diacritics.isEmpty() ? orig.diacritics : model.diacritics;
            if (orig.diacritics.equals("\u0651")) {
                // a shadda typed alone says nothing of the vowel: the model's is kept («عدّلت» was read with no vowel there)
                String vowel = RegexCache.of("[\u0651\u0652]").matcher(model.diacritics).replaceAll("");
                boolean inside = i + 1 < origList.size() && Character.isLetter(origList.get(i + 1).baseChar);
                diac = "\u0651" + (vowel.isEmpty() && inside ? "\u064E" : vowel);
            }
            if (orig.diacritics.length() == 1 && isTanween(orig.diacritics.charAt(0)) && model.diacritics.indexOf('\u0651') >= 0) {
                diac = "\u0651" + orig.diacritics;     // «جدًا»: everyone writes the tanween, hardly anyone the shadda under it
            }
            diac = ArabicTextNormalizer.sanitizeCharVowels(orig.baseChar, diac);
            merged.add(new CharWithDiac(orig.baseChar, diac));
        }
        dedupeTanweenAlif(merged);

        StringBuilder sb = new StringBuilder();
        for (CharWithDiac cd : merged) {
            sb.append(cd.baseChar);
            if (!cd.diacritics.isEmpty()) sb.append(cd.diacritics);
        }
        return Normalizer.normalize(sb.toString(), Normalizer.Form.NFC);
    }

    private void releaseBarqLocked() {
        warm = false;
        barqFailed = false;
        barqReported = false;
        barqStandIn = false;
        if (barqEngine != null) {
            DiacritizerModelHelper.closeBarq(barqEngine);
            barqEngine = null;
        }
    }

    private void releaseRawiLocked() {
        warm = false;
        RawiNative model = rawi;
        rawi = null;
        isLoaded = false;
        rawiFailed = false;
        rawiReported = false;
        if (model != null) {
            try {
                model.close();
            } catch (Throwable t) {
                Log.w(TAG, "Error releasing Rawi", t);
            }
        }
    }

    public synchronized void release() {
        usable = false;
        releaseBarqLocked();
        releaseRawiLocked();
    }
}
