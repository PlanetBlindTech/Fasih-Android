package org.pbt.fasih;

import android.content.Context;
import android.os.Build;
import android.text.TextUtils;
import android.util.Log;

import com.cadence.pulse.CadenceEngine;
import com.cadence.pulse.VoiceInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The voices of the Cadence packages (Jumping Fridge). Their files are downloaded with the package of their language
 * ({@link CadencePackage}); the library that reads them (libcadence_pulse.so) is part of the app and runs on
 * Android 7 and later.
 * Text reaches them after Fasih's own processing and diacritization; their sound (16 kHz) is brought to
 * Fasih's 24 kHz and goes through the same output as every other voice.
 */
final class CadenceVoices {
    private static final String TAG = "CadenceVoices";

    static final String QUALITY = "cadence";
    static final String LABEL = "Cadence";

    static final class Spec {
        final String id;
        /** The voice in the library: its language ("ar", "en") and its number in that language. */
        final String cadenceLanguage;
        final int nativeId;
        final String nameEn;
        final String nameAr;
        final String language;
        final String gender;
        /**
         * Its speed against the voices Fasih already has at the same setting (Fasih 2.21, measured on six sentences):
         * Tariq and Layla are about 1.3 times slower than Aseel at the same rate, Daniel and Claire faster than Bdl.
         * The level needs no such factor: every voice is brought to one loudness by its own measured gain.
         */
        final float speed;

        Spec(String id, String cadenceLanguage, int nativeId, String nameEn, String nameAr, String language,
             String gender, float speed) {
            this.id = id;
            this.cadenceLanguage = cadenceLanguage;
            this.nativeId = nativeId;
            this.nameEn = nameEn;
            this.nameAr = nameAr;
            this.language = language;
            this.gender = gender;
            this.speed = speed;
        }

        boolean isArabic() {
            return "Arabic".equals(language);
        }
    }

    static final List<Spec> SPECS = Collections.unmodifiableList(java.util.Arrays.asList(
            new Spec("Tariq-Cadence", "ar", 0, "Tariq (Cadence)", "طارق (Cadence)", "Arabic", "male", 1.325f),
            new Spec("Layla-Cadence", "ar", 1, "Layla (Cadence)", "ليلى (Cadence)", "Arabic", "female", 1.293f),
            new Spec("Daniel-Cadence", "en", 0, "Daniel (Cadence)", "Daniel (Cadence)", "English", "male", 0.881f),
            new Spec("Claire-Cadence", "en", 1, "Claire (Cadence)", "Claire (Cadence)", "English", "female", 0.795f),
            new Spec("Daniel-Legacy-Cadence", "en", 2, "Daniel Legacy (Cadence)", "Daniel Legacy (Cadence)",
                    "English", "male", 0.881f),
            new Spec("Claire-Legacy-Cadence", "en", 3, "Claire Legacy (Cadence)", "Claire Legacy (Cadence)",
                    "English", "female", 0.795f)));

    private static final Object LOCK = new Object();
    private static final Object SPEAK_LOCK = new Object();
    private static Boolean supported;
    private static volatile CadenceEngine engine;
    private static volatile CadenceEngine speakingEngine;

    private CadenceVoices() {
    }

    /** The Cadence voice that {@code name} names (its id, or either of its names), or null. */
    static Spec find(String name) {
        if (TextUtils.isEmpty(name)) {
            return null;
        }
        String wanted = name.trim();
        for (Spec spec : SPECS) {
            if (spec.id.equalsIgnoreCase(wanted) || spec.nameEn.equalsIgnoreCase(wanted) || spec.nameAr.equals(wanted)) {
                return spec;
            }
        }
        return null;
    }

    static boolean isCadence(String name) {
        return find(name) != null;
    }

    /** Tariq and Layla: they speak Arabic letters only. */
    static boolean isArabicCadence(String name) {
        Spec spec = find(name);
        return spec != null && spec.isArabic();
    }

    /** The package language of a catalog entry's Cadence voice, or null. */
    static String languageOf(VoiceCatalogData.VoiceSpec spec) {
        Spec cadence = spec == null ? null : find(spec.id);
        return cadence == null ? null : cadence.language;
    }

    static boolean isCadence(VoiceCatalogData.VoiceSpec spec) {
        return spec != null && (QUALITY.equalsIgnoreCase(spec.quality) || find(spec.id) != null);
    }

    /**
     * True when this phone can run the voices: Android 7 or later (the library needs its system library) and
     * a library that loads. Checked once.
     */
    static boolean isSupported() {
        synchronized (LOCK) {
            if (supported == null) {
                boolean ok = false;
                if (Build.VERSION.SDK_INT >= 24) {
                    try {
                        System.loadLibrary("cadence_pulse");
                        ok = true;
                    } catch (Throwable t) {
                        Log.w(TAG, "Cadence voices are not available on this device", t);
                    }
                }
                supported = ok;
            }
            return supported;
        }
    }

    /** The installed Cadence voices of one side: Arabic ones ({@code arabic}) or the others. */
    static List<VoiceCatalog.InstalledVoice> installed(Context context, boolean arabic) {
        List<VoiceCatalog.InstalledVoice> out = new ArrayList<>();
        if (context == null || !isAvailable(context)) {
            return out;
        }
        boolean arabicUi = VoiceCatalog.isArabicLocale(context);
        for (Spec spec : SPECS) {
            if (spec.isArabic() != arabic || !CadencePackage.isInstalled(context, spec.language)) {
                continue;
            }
            String languageName = VoiceCatalog.getLocalizedLanguageName(context, spec.language);
            String display;
            if (arabic) {
                display = arabicUi ? spec.nameAr : spec.nameEn;
            } else {
                display = spec.nameEn + " (" + languageName + ")";
            }
            String withLanguage = (arabic ? display : spec.nameEn) + " - " + languageName;
            out.add(new VoiceCatalog.InstalledVoice(spec.id, spec.id, spec.language, arabic, display, withLanguage,
                    spec.nameEn));
        }
        return out;
    }

    /** True when some of the voices can be used: the phone runs them and a package is downloaded. */
    static boolean isAvailable(Context context) {
        return isAvailable(context, CadencePackage.ARABIC) || isAvailable(context, CadencePackage.ENGLISH);
    }

    /** True when the voices of {@code language} can be used: the phone runs them and their package is downloaded. */
    static boolean isAvailable(Context context, String language) {
        return CadencePackage.isInstalled(context, language) && isSupported();   // the library is loaded only for an installed package
    }

    /** True when the package can be offered for {@code languageId}: a language it has, on a phone that runs it. */
    static boolean offersPackage(String languageId) {
        if (languageId == null || !isSupported()) {
            return false;
        }
        for (Spec spec : SPECS) {
            if (spec.language.equalsIgnoreCase(languageId)) {
                return true;
            }
        }
        return false;
    }

    /** The voices of the package in {@code language} ("Arabic", "English"), in their order. */
    static List<Spec> voicesOf(String language) {
        List<Spec> out = new ArrayList<>();
        for (Spec spec : SPECS) {
            if (spec.language.equalsIgnoreCase(language)) {
                out.add(spec);
            }
        }
        return out;
    }

    /** The voice manager shows the package as one row of its own: catalog entries of its voices are left out. */
    static void adjustList(String languageId, List<VoiceCatalogData.VoiceSpec> voices) {
        if (voices == null) {
            return;
        }
        java.util.Iterator<VoiceCatalogData.VoiceSpec> it = voices.iterator();
        while (it.hasNext()) {
            if (isCadence(it.next())) {
                it.remove();
            }
        }
    }

    /** Loads the voices ahead of the first sentence (the chosen voice is a Cadence voice). */
    static void prepare(Context context) {
        if (isAvailable(context)) {
            engine(context);
        }
    }

    /** Frees the loaded voices (before the package files are replaced or deleted); they load again when needed. */
    static void release() {
        cancel();
        synchronized (SPEAK_LOCK) {
            if (engine != null) {
                try {
                    engine.close();
                } catch (Throwable ignored) {
                }
                engine = null;
            }
        }
    }

    private static volatile long usedAt;

    static boolean anyLoaded() {
        return engine != null;
    }

    /** Frees the voices when none of {@code wanted} is one of them and they have been silent for {@code keptMs}; true when still there. */
    static boolean freeUnused(java.util.Set<String> wanted, long keptMs) {
        if (engine == null) {
            return false;
        }
        for (String name : wanted) {
            if (isCadence(name)) {
                return false;
            }
        }
        if (speakingEngine != null || android.os.SystemClock.uptimeMillis() - usedAt < keptMs) {
            return true;
        }
        release();
        return false;
    }

    /** Builds the engine with both languages on first use; null when the voices cannot run. */
    private static CadenceEngine engine(Context context) {
        synchronized (SPEAK_LOCK) {
            usedAt = android.os.SystemClock.uptimeMillis();
            if (engine != null) {
                return engine;
            }
            if (context == null || !isAvailable(context)) {
                return null;
            }
            try {
                CadenceEngine created = new CadenceEngine();
                created.setArabicDiacritizer(null);
                created.setArabicPrePostProcessingEnabled(false);
                if (CadencePackage.isInstalled(context, CadencePackage.ARABIC)) {
                    created.loadArabicFromFile(CadencePackage.file(context, "ar/cadence_hnm_ar.bin"));
                }
                if (CadencePackage.isInstalled(context, CadencePackage.ENGLISH)) {
                    created.loadEnglishFromFiles(CadencePackage.file(context, "en/cadence_hnm.bin"),
                            CadencePackage.file(context, "en/cadence_hnm_dict.bin"));
                }
                engine = created;
            } catch (Throwable t) {
                Log.e(TAG, "Cadence voices could not be loaded", t);
                CrashReporter.reportProblem(context, "CadenceVoices.load", Log.getStackTraceString(t));
                return null;
            }
            return engine;
        }
    }

    /**
     * Speaks {@code text} with the Cadence voice {@code voice}; its sound goes to {@code client} at 24 kHz.
     * Returns true when the voice was a Cadence voice (spoken or not).
     */
    static boolean speak(Context context, String text, String voice, double rate, double pitch, TTSClient client) {
        Spec spec = find(voice);
        if (spec == null) {
            return false;
        }
        if (TextUtils.isEmpty(text) || text.trim().isEmpty() || client == null) {
            return true;
        }
        if (!isAvailable(context, spec.language)) {
            fail(context, spec, "not available", "supported=" + isSupported() + ", installed="
                    + (context != null && CadencePackage.isInstalled(context, spec.language)) + files(context, spec));
            return true;
        }
        synchronized (SPEAK_LOCK) {
            CadenceEngine cadence = engine(context);
            if (cadence == null) {
                fail(context, spec, "engine not loaded", files(context, spec));
                return true;
            }
            int textLength = text.length();
            if (spec.isArabic()) {
                try {
                    text = CadenceText.fix(text);
                } catch (Throwable t) {
                    // Its rules failing must not silence the voice: the text is read as Fasih prepared it.
                    fail(context, spec, "text rules failed", Log.getStackTraceString(t));
                }
                if (text.trim().isEmpty()) {
                    return true;
                }
            }
            final long[] delivered = {0};
            final Throwable[] inCallback = {null};
            final boolean[] going = {true};
            int result = Integer.MIN_VALUE;
            cancelled = false;
            try {
                VoiceInfo info = null;
                List<VoiceInfo> available = cadence.getVoices(spec.cadenceLanguage);
                for (VoiceInfo candidate : available) {
                    if (candidate.getNativeId() == spec.nativeId) {
                        info = candidate;
                        break;
                    }
                }
                if (info == null || !cadence.setVoice(info)) {
                    fail(context, spec, info == null ? "voice not found" : "setVoice refused",
                            "language " + spec.cadenceLanguage + ", number " + spec.nativeId + ", voices "
                                    + describe(available) + ", loaded " + cadence.getLoadedLanguages());
                    return true;
                }
                cadence.setRate(clamp((float) rate * spec.speed, 0.4f, 4.0f));
                cadence.setPitch(clamp((float) pitch, 0.5f, 2.0f));
                cadence.setVolume(1.0f);
                if (!client.setSampleRate(24000)) {
                    fail(context, spec, "sample rate refused", "");
                    return true;
                }
                final Upsampler upsampler = new Upsampler();
                speakingEngine = cadence;
                com.cadence.pulse.AudioStreamCallback callback = (pcm, count) -> {
                    if (!going[0]) {
                        return false;
                    }
                    try {
                        if (pcm != null && count > 0) {
                            delivered[0] += count;
                        }
                        short[] out = upsampler.process(pcm, count);
                        if (out.length > 0 && !client.playSpeech(out)) {
                            going[0] = false;
                        }
                    } catch (Throwable t) {
                        // An exception must not cross the library: it is reported below and the voice stops.
                        if (inCallback[0] == null) {
                            inCallback[0] = t;
                        }
                        going[0] = false;
                    }
                    return going[0];
                };
                result = cadence.synthesizeStream(text, info, callback);
                if (going[0]) {
                    short[] tail = upsampler.flush();
                    if (tail.length > 0) {
                        client.playSpeech(tail);
                    }
                }
                if (inCallback[0] != null) {
                    fail(context, spec, "sound output failed", Log.getStackTraceString(inCallback[0]));
                } else if (!cancelled && going[0] && (result < 0 || delivered[0] == 0)) {
                    fail(context, spec, NO_SOUND, "result " + result + ", samples " + delivered[0]
                            + ", text " + textLength + " characters (" + text.length() + " after fixing)"
                            + ", rate " + rate + ", pitch " + pitch + ", engine rate " + cadence.getSampleRate());
                }
            } catch (Throwable t) {
                Log.e(TAG, "Cadence speech failed", t);
                fail(context, spec, "speech failed", "result " + result + ", samples " + delivered[0] + "\n"
                        + Log.getStackTraceString(t));
            } finally {
                speakingEngine = null;
                usedAt = android.os.SystemClock.uptimeMillis();
            }
        }
        return true;
    }

    /** What went wrong the last time a Cadence voice could not speak; read once (null when nothing did). */
    private static volatile String lastFailure;
    private static volatile boolean cancelled;
    /** A text the voice has nothing to say for: no error, another voice says it. */
    private static final String NO_SOUND = "no sound";
    private static final java.util.Set<String> REPORTED =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());

    static String takeLastFailure() {
        String failure = lastFailure;
        lastFailure = null;
        return failure;
    }

    /** A Cadence voice did not speak: remembered for the conversion, logged, and reported once. */
    private static void fail(Context context, Spec spec, String step, String details) {
        String message = spec.id + ": " + step + (TextUtils.isEmpty(details) ? "" : " (" + details + ")");
        lastFailure = message;
        Log.w(TAG, message);
        if (NO_SOUND.equals(step) || !REPORTED.add(spec.id + "|" + step)) {
            return;                                     // one report per voice and step while the app runs
        }
        try {
            CrashReporter.reportProblem(context != null ? context : FasihCache.app(), "CadenceVoices." + step,
                    message + "\nAndroid " + Build.VERSION.SDK_INT + ", " + Build.SUPPORTED_ABIS[0]);
        } catch (Throwable ignored) {
        }
    }

    private static String describe(List<VoiceInfo> voices) {
        StringBuilder sb = new StringBuilder("[");
        if (voices != null) {
            for (VoiceInfo v : voices) {
                if (sb.length() > 1) {
                    sb.append(", ");
                }
                sb.append(v.getNativeId()).append(' ').append(v.getName());
            }
        }
        return sb.append(']').toString();
    }

    /** The package's files on the phone, with their sizes, for a report. */
    private static String files(Context context, Spec spec) {
        if (context == null) {
            return ", no context";
        }
        StringBuilder sb = new StringBuilder();
        try {
            for (CadencePackage.FileSpec f : CadencePackage.files(context, spec.language)) {
                java.io.File file = CadencePackage.file(context, f.path);
                sb.append(", ").append(f.path).append('=').append(file.isFile() ? file.length() : -1)
                        .append('/').append(f.size);
            }
        } catch (Throwable t) {
            sb.append(", files: ").append(t);
        }
        return sb.toString();
    }

    /** Stops a Cadence voice that is speaking now (from any thread). */
    static void cancel() {
        cancelled = true;
        CadenceEngine current = speakingEngine;
        if (current != null) {
            try {
                current.cancel();
            } catch (Throwable ignored) {
            }
        }
    }

    private static float clamp(float v, float min, float max) {
        if (Float.isNaN(v)) {
            return 1.0f;
        }
        return Math.max(min, Math.min(max, v));
    }

    static String displayName(Context context, Spec spec) {
        return spec == null ? null : VoiceCatalog.isArabicLocale(context) ? spec.nameAr : spec.nameEn;
    }

    /** The name without "(Cadence)". */
    static String baseName(String name) {
        return name == null ? "" : name.replaceAll("(?i)\\s*\\(cadence\\)\\s*$", "").trim();
    }

    static boolean isCadenceQuality(String quality) {
        return quality != null && QUALITY.equals(quality.toLowerCase(Locale.ROOT));
    }

    /**
     * 16 kHz to 24 kHz (up by 3, down by 2) with a windowed-sinc low-pass of 32 taps per phase; its state
     * carries over from one block to the next, so the blocks join without a seam.
     */
    static final class Upsampler {
        private static final int UP = 3;
        private static final int DOWN = 2;
        private static final int TAPS_PER_PHASE = 32;
        private static final float[] FILTER = design();
        private final float[] history = new float[TAPS_PER_PHASE - 1];
        private long consumed;
        private long produced;

        private static float[] design() {
            int n = UP * TAPS_PER_PHASE;
            float[] h = new float[n];
            double center = (n - 1) / 2.0;
            double cutoff = 0.95 / UP;
            double beta = 8.0;
            double i0Beta = besselI0(beta);
            for (int i = 0; i < n; i++) {
                double x = i - center;
                double sinc = x == 0 ? 2 * cutoff * 0.5 : Math.sin(Math.PI * cutoff * x) / (Math.PI * x);
                double r = 2.0 * i / (n - 1) - 1.0;
                double window = besselI0(beta * Math.sqrt(Math.max(0.0, 1.0 - r * r))) / i0Beta;
                h[i] = (float) (sinc * window * UP);
            }
            return h;
        }

        private static double besselI0(double x) {
            double sum = 1.0;
            double term = 1.0;
            for (int k = 1; k < 30; k++) {
                term *= (x / (2.0 * k)) * (x / (2.0 * k));
                sum += term;
            }
            return sum;
        }

        short[] process(short[] pcm, int count) {
            int n = Math.max(0, Math.min(count, pcm == null ? 0 : pcm.length));
            int hist = history.length;
            float[] x = new float[hist + n];
            System.arraycopy(history, 0, x, 0, hist);
            for (int i = 0; i < n; i++) {
                x[hist + i] = pcm[i];
            }
            long available = consumed + n;
            int capacity = (int) Math.max(0, (available * UP) / DOWN - produced + 1);
            short[] out = new short[capacity];
            int written = 0;
            while (true) {
                long u = produced * DOWN;
                long inputIndex = u / UP;
                int phase = (int) (u % UP);
                if (inputIndex >= available) {
                    break;
                }
                int base = (int) (inputIndex - consumed) + hist;
                double acc = 0.0;
                for (int j = 0; j < TAPS_PER_PHASE; j++) {
                    int k = base - j;
                    if (k < 0) {
                        break;
                    }
                    acc += FILTER[phase + UP * j] * x[k];
                }
                int v = (int) Math.round(acc);
                out[written++] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, v));
                produced++;
            }
            for (int i = 0; i < hist; i++) {
                int src = x.length - hist + i;
                history[i] = src >= 0 ? x[src] : 0f;
            }
            consumed = available;
            if (written == out.length) {
                return out;
            }
            short[] exact = new short[written];
            System.arraycopy(out, 0, exact, 0, written);
            return exact;
        }

        /** The filter's delay worth of silence pushed through, so the last sounds are not cut. */
        short[] flush() {
            return process(new short[TAPS_PER_PHASE / 2], TAPS_PER_PHASE / 2);
        }
    }
}
