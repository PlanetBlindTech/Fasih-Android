package org.pbt.fasih;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.text.TextUtils;
import android.util.Log;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The files of the neural voices: Khaled and Linda, one voice each, and Mixer TTS, four. Each has a file of its own
 * (neural/khaled/voice.fnv...), and all of them share the vocoder that makes their sound (neural/vocos22/vocoder.fnv),
 * downloaded once with the first of them and removed with the last. Every file is checked by SHA-256. The catalog can
 * give newer files ("voicePackages", ids "neural-khaled", "neural-mixer", "neural-linda" and "neural-vocos22").
 * The Phonon voices ({@link PhononCatalog}) are packages too, one for each language ("phonon-ar", "phonon-en"...): a file
 * of its own (neural/phonon-ar/voice.fnv) that needs no vocoder. The phone writes it itself ({@link PhononMaker}) from the
 * model, downloaded where it is published, and a small file of ours. So are the Tiny Voca voices ({@link TinyCatalog}),
 * one file for each model ("tiny-ar21"...); some packages hold several of them ({@link TinyCatalog.Group}).
 */
final class NeuralPackage {
    private static final String TAG = "NeuralPackage";
    static final String KHALED = "khaled";
    static final String MIXER = "mixer";
    static final String LINDA = "linda";
    static final String MIXER_SHA = "73f2ef5e85e14ae2ff167866de133f9a06046deec504e10fcf6136ba6c02d13c";
    private static final String PHONON = "phonon-";
    private static final String TINY = "tiny-";
    /** Every package there is; another array when the online catalogue brought more. */
    static volatile String[] ALL = all();
    private static final String VOCODER = "vocos22";

    private static final String DIR = "neural";
    private static final String VOICE_FILE = "voice.fnv";
    private static final String VOCODER_FILE = "vocoder.fnv";
    /** Beside each file: its SHA-256, to know when the catalog has a newer one. */
    private static final String MARK = ".sha256";
    private static final String SOURCE = "https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/";
    private static final String SAMPLE_ASSETS = "neural/samples/";

    static final class FileSpec {
        final String url;
        final String sha256;
        final long size;
        /** What it is written from: our recipe, then the model (in one file or cut in several); null when it comes whole. */
        final FileSpec[] parts;
        /** The model's name inside the archive that is downloaded, or null when it is no archive. */
        final String entry;

        FileSpec(String url, String sha256, long size) {
            this(url, sha256, size, null, null);
        }

        FileSpec(String url, String sha256, long size, FileSpec[] parts, String entry) {
            this.entry = entry;
            this.url = url;
            this.sha256 = sha256;
            this.size = size;
            this.parts = parts;
        }

        /** What is downloaded. */
        long downloadSize() {
            if (parts == null) {
                return size;
            }
            long all = 0;
            for (FileSpec p : parts) {
                all += p.size;
            }
            return all;
        }

        /** The room it takes until it is in place: the model stands beside the voice file that is written from it. */
        long room() {
            return parts == null ? size : 2 * size + parts[0].size + (4L << 20);
        }
    }

    private static volatile Map<String, FileSpec> BUILT_IN = files();

    /** To be called when {@link PublishedVoices} changed the catalogues. */
    static void rebuild() {
        BUILT_IN = files();
        ALL = all();
    }

    private static Map<String, FileSpec> files() {
        Map<String, FileSpec> BUILT_IN = new java.util.HashMap<>();
        BUILT_IN.put(KHALED, new FileSpec(SOURCE + "Arabic/Neural/Khaled/Khaled.fnv",
                "6ebd47116d02f0156e09359a7580d1d528de7f9e532820db912806c8834ca587", 6019392L));
        BUILT_IN.put(MIXER, new FileSpec(SOURCE + "Arabic/Neural/Mixer-TTS/Mixer-TTS.fnv", MIXER_SHA, 5443712L));
        BUILT_IN.put(LINDA, new FileSpec(SOURCE + "English/Neural/Linda/Linda.fnv",
                "7516b5335966ab1108fba100f1071294757eaa966fa74f261724af1bf0377ffd", 6221938L));
        BUILT_IN.put(VOCODER, new FileSpec(SOURCE + "Neural/Vocos22/Vocos22.fnv",
                "ee68f00d5caee03a5d90a4be913aa68a461f6985e990cc1fb54ab3770216adf9", 20773636L));
        for (NeuralCatalog.Pack p : NeuralCatalog.PACKS.values()) {
            BUILT_IN.put(p.key, new FileSpec(p.url, p.sha256, p.size));
        }
        for (PhononCatalog.Pack p : PhononCatalog.PACKS.values()) {
            FileSpec[] parts = new FileSpec[p.url.length + 1];
            parts[0] = new FileSpec(p.more != null && p.more.recipeUrl != null ? p.more.recipeUrl
                    : phononFolder(p) + "Phonon-" + p.language + ".fnr", p.recipeSha, p.recipeSize);
            for (int i = 0; i < p.url.length; i++) {
                parts[i + 1] = new FileSpec(p.url[i].startsWith("@") ? SOURCE + p.url[i].substring(1) : p.url[i], p.urlSha[i], p.urlSize[i]);
            }
            BUILT_IN.put(PHONON + p.code, new FileSpec(null, p.sha256, p.size, parts, p.entry));
        }
        for (TinyCatalog.Pack p : TinyCatalog.PACKS.values()) {
            FileSpec[] parts = new FileSpec[2 + p.alongside.size()];
            parts[0] = new FileSpec(p.more != null && p.more.recipeUrl != null ? p.more.recipeUrl
                    : tinyFolder(p) + p.key + ".fnr", p.recipeSha, p.recipeSize);
            parts[1] = new FileSpec(p.url, p.urlSha, p.urlSize);
            for (int i = 2; i < parts.length; i++) {
                String[] a = p.alongside.get(i - 2);
                parts[i] = new FileSpec(a[0], a[1], Long.parseLong(a[2]));
            }
            BUILT_IN.put(TINY + p.key, new FileSpec(null, p.sha256, p.size, parts, null));
        }
        return BUILT_IN;
    }

    private static final Map<String, AtomicBoolean> RUNNING = new ConcurrentHashMap<>();
    private static final Map<String, Integer> PROGRESS = new ConcurrentHashMap<>();
    /** Two downloads at once: only one of them brings the vocoder, the other waits for it. */
    private static final ReentrantLock VOCODER_LOCK = new ReentrantLock();

    private NeuralPackage() {
    }

    private static String[] all() {
        List<String> out = new ArrayList<>(java.util.Arrays.asList(KHALED, MIXER, LINDA));
        for (String key : NeuralCatalog.PACKS.keySet()) {
            if (!key.equals(MIXER)) {
                out.add(key);
            }
        }
        for (String code : PhononCatalog.PACKS.keySet()) {
            out.add(phononPack(code));
        }
        for (String key : TinyCatalog.PACKS.keySet()) {
            out.add(tinyPack(key));
        }
        return out.toArray(new String[0]);
    }

    private static String phononFolder(PhononCatalog.Pack p) {
        return SOURCE + p.language + "/Neural/Phonon/";
    }

    static String phononPack(String code) {
        return PHONON + code;
    }

    /** The Phonon language of a package, or null for the other neural voices. */
    static PhononCatalog.Pack phonon(String pack) {
        return pack != null && pack.startsWith(PHONON) ? PhononCatalog.PACKS.get(pack.substring(PHONON.length())) : null;
    }

    private static String tinyFolder(TinyCatalog.Pack p) {
        return SOURCE + p.language + "/Neural/Tiny-Voca/";
    }

    static String tinyPack(String key) {
        return TINY + key;
    }

    /** The Tiny Voca model of a package, or null for the other neural voices. */
    static TinyCatalog.Pack tiny(String pack) {
        return pack != null && pack.startsWith(TINY) ? TinyCatalog.PACKS.get(pack.substring(TINY.length())) : null;
    }

    private static boolean needsVocoder(String pack) {
        return phonon(pack) == null && tiny(pack) == null;
    }

    /** What the vocoder's place must hold for this package: always so for one that needs none. */
    private static boolean hasVocoder(Context context, String pack) {
        return !needsVocoder(pack) || vocoderFile(context).isFile();
    }

    static String id(String pack) {
        return DIR + "-" + pack;
    }

    static File dir(Context context) {
        return new File(context.getFilesDir(), DIR);
    }

    static File voiceFile(Context context, String pack) {
        return new File(dir(context), pack + "/" + VOICE_FILE);
    }

    static File vocoderFile(Context context) {
        return new File(dir(context), VOCODER + "/" + VOCODER_FILE);
    }

    private static File staging(Context context, String part) {
        return new File(context.getFilesDir(), DIR + ".download/" + part);
    }

    /** The file of a voice or of the vocoder as it can be downloaded now: the catalog's, else the built-in one. */
    private static FileSpec spec(Context context, String part) {
        FileSpec builtIn = BUILT_IN.get(part);
        try {
            JSONArray packages = UnitsPackageHelper.catalogPackages(context, "voicePackages");
            for (int i = 0; packages != null && i < packages.length(); i++) {
                JSONObject p = packages.optJSONObject(i);
                if (p == null || !id(part).equalsIgnoreCase(p.optString("id", ""))
                        || p.optInt("minAppVersion", 0) > BuildConfig.VERSION_CODE) {
                    continue;
                }
                JSONArray files = p.optJSONArray("files");
                if (builtIn != null && builtIn.parts != null) {
                    FileSpec whole = inParts(p, files);
                    if (whole != null) {
                        return whole;
                    }
                    continue;
                }
                JSONObject f = files != null && files.length() == 1 ? files.optJSONObject(0) : null;
                String url = f != null ? f.optString("url", "").trim() : "";
                String sha = f != null ? f.optString("sha256", "").trim().toLowerCase(Locale.ROOT) : "";
                if (url.startsWith("https://") && sha.length() == 64 && f.optLong("sizeBytes", 0L) > 0L) {
                    return new FileSpec(url, sha, f.optLong("sizeBytes"));
                }
            }
        } catch (Throwable t) {
            Log.w("Fasih.NeuralPackage", "The catalog could not be read", t);
        }
        return builtIn;
    }

    private static FileSpec inParts(JSONObject p, JSONArray files) {
        String sha = p.optString("sha256", "").trim().toLowerCase(Locale.ROOT);
        if (files == null || files.length() < 2 || sha.length() != 64 || p.optLong("sizeBytes", 0L) <= 0L) {
            return null;
        }
        FileSpec[] parts = new FileSpec[files.length()];
        for (int i = 0; i < parts.length; i++) {
            JSONObject f = files.optJSONObject(i);
            String url = f != null ? f.optString("url", "").trim() : "";
            String part = f != null ? f.optString("sha256", "").trim().toLowerCase(Locale.ROOT) : "";
            if (!url.startsWith("https://") || part.length() != 64 || f.optLong("sizeBytes", 0L) <= 0L) {
                return null;
            }
            parts[i] = new FileSpec(url, part, f.optLong("sizeBytes"));
        }
        String entry = p.optString("entry", "").trim();
        return new FileSpec(null, sha, p.optLong("sizeBytes"), parts, entry.isEmpty() ? null : entry);
    }

    static boolean isInstalled(Context context, String pack) {
        return context != null && pack != null && voiceFile(context, pack).isFile() && hasVocoder(context, pack);
    }

    /**
     * Whether the installed file has the voice that is {@code place} in its package's list: the online catalogue can add voices to a
     * package, and the file on the phone has them only once it is updated.
     */
    static boolean hasVoice(Context context, String pack, int place) {
        PhononCatalog.Pack phonon = phonon(pack);
        TinyCatalog.Pack tiny = phonon != null ? null : tiny(pack);
        NeuralCatalog.Pack own = phonon != null || tiny != null ? null : NeuralCatalog.of(pack);
        PublishedVoices.More more = phonon != null ? phonon.more : tiny != null ? tiny.more : own != null ? own.more : null;
        if (more == null || more.earlier.isEmpty()) {
            return true;
        }
        String mark = readMark(voiceFile(context, pack)).toLowerCase(Locale.ROOT);
        return mark.equalsIgnoreCase(phonon != null ? phonon.sha256 : tiny != null ? tiny.sha256 : own.sha256) || place < more.voicesIn(mark);
    }

    static boolean anyInstalled(Context context) {
        for (String pack : ALL) {
            if (isInstalled(context, pack)) {
                return true;
            }
        }
        return false;
    }

    /** True when the catalog has a newer file than the one on the phone, of the voice or of the vocoder. */
    static boolean hasUpdate(Context context, String pack) {
        return isInstalled(context, pack) && (isOld(context, pack, voiceFile(context, pack))
                || (needsVocoder(pack) && isOld(context, VOCODER, vocoderFile(context))));
    }

    private static boolean isOld(Context context, String part, File file) {
        String mark = readMark(file);
        return !mark.isEmpty() && !mark.equalsIgnoreCase(spec(context, part).sha256);
    }

    /** What a download brings: the voice, and the vocoder when it is not here yet. */
    static long downloadSize(Context context, String pack) {
        long size = 0;
        if (!voiceFile(context, pack).isFile() || isOld(context, pack, voiceFile(context, pack))) {
            size += spec(context, pack).downloadSize();
        }
        if (needsVocoder(pack) && (!vocoderFile(context).isFile() || isOld(context, VOCODER, vocoderFile(context)))) {
            size += spec(context, VOCODER).size;
        }
        return size > 0 ? size : voiceFile(context, pack).length() + (needsVocoder(pack) ? vocoderFile(context).length() : 0);
    }

    /** The voice with the vocoder it needs, as the package screen shows it. */
    static long totalSize(Context context, String pack) {
        return spec(context, pack).downloadSize() + (needsVocoder(pack) ? spec(context, VOCODER).size : 0);
    }

    static String sampleUrl(String pack, String sample) {
        PhononCatalog.Pack phonon = phonon(pack);
        if (phonon != null) {
            return (phonon.more != null && phonon.more.samplesUrl != null ? phonon.more.samplesUrl : phononFolder(phonon) + "samples/") + sample;
        }
        TinyCatalog.Pack tiny = tiny(pack);
        if (tiny != null) {
            return (tiny.more != null && tiny.more.samplesUrl != null ? tiny.more.samplesUrl : tinyFolder(tiny) + "samples/") + sample;
        }
        NeuralCatalog.Pack own = NeuralCatalog.of(pack);
        if (own != null) {
            for (NeuralCatalog.Voice v : own.voices) {
                if (sample.equals(v.id + ".mp3")) {
                    return own.more.samplesUrl + sample;
                }
            }
        }
        return SOURCE + (LINDA.equals(pack) ? "English/Neural/Linda/" : MIXER.equals(pack) ? "Arabic/Neural/Mixer-TTS/" : "Arabic/Neural/Khaled/") + sample;
    }

    static String sampleAsset(String sample) {
        return SAMPLE_ASSETS + sample;
    }

    // Downloading

    static boolean isDownloading(String pack) {
        return pack != null && RUNNING.containsKey(pack);
    }

    static int progress(String pack) {
        Integer p = pack == null ? null : PROGRESS.get(pack);
        return p == null ? 0 : p;
    }

    /** Starts the download of a package in the background; it goes on when its screen is closed. */
    /** Several voice files shown as one package: those that are not here yet, one after the other, under one name. */
    static void download(Context context, final String pack, final List<String> files) {
        final Context app = context.getApplicationContext();
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        if (RUNNING.putIfAbsent(pack, cancelled) != null) {
            return;
        }
        PROGRESS.put(pack, 0);
        new Thread(() -> {
            int failure = VoiceManagerHelper.FAIL_DOWNLOAD;
            try {
                failure = fetchAll(app, files, cancelled, new VoiceManagerHelper.ProgressCallback() {
                    @Override
                    public void onProgress(int percent) {
                        Integer last = PROGRESS.put(pack, percent);
                        if (last == null || last != percent) {
                            VoicePackage.notifyProgress(id(pack), percent);
                        }
                    }
                });
            } finally {
                RUNNING.remove(pack);
            }
            VoicePackage.notifyFinished(id(pack), failure == 0, cancelled.get() ? 0 : failure);
        }, "Neural-Download-" + pack).start();
    }

    private static int fetchAll(Context app, List<String> packs, AtomicBoolean cancelled, final VoiceManagerHelper.ProgressCallback callback) {
        if (packs.size() == 1) {
            return fetch(app, packs.get(0), cancelled, callback);
        }
        List<String> missing = new ArrayList<>();
        long sum = 0;
        for (String p : packs) {
            if (!isInstalled(app, p) || hasUpdate(app, p)) {
                missing.add(p);
                sum += downloadSize(app, p);
            }
        }
        final long all = Math.max(1, sum);
        long done = 0;
        List<String> brought = new ArrayList<>();
        for (String p : missing) {
            final long before = done;
            final long size = downloadSize(app, p);
            boolean had = isInstalled(app, p);
            int failure = fetch(app, p, cancelled, new VoiceManagerHelper.ProgressCallback() {
                @Override
                public void onProgress(int percent) {
                    callback.onProgress(Math.min(99, (int) ((before + size * percent / 100) * 100 / all)));
                }
            });
            if (cancelled.get()) {
                // a cancelled download leaves nothing behind, neither the files that had already arrived
                for (String b : brought) {
                    delete(app, b);
                }
                return VoiceManagerHelper.FAIL_DOWNLOAD;
            }
            if (failure != 0) {
                return failure;
            }
            if (!had) {
                brought.add(p);
            }
            done += size;
        }
        return 0;
    }

    static void cancel(String pack) {
        AtomicBoolean current = pack == null ? null : RUNNING.get(pack);
        if (current != null) {
            current.set(true);
            DownloadResilienceHelper.abortActiveConnection(current);
        }
    }

    /**
     * Brings the voice's file, and the vocoder unless it is here, checks them and puts them in place: 0 when the voice
     * can be used, else VoiceManagerHelper.FAIL_* . An unfinished download is kept for the next try, unless cancelled.
     */
    static int fetch(Context app, String pack, AtomicBoolean cancelled, VoiceManagerHelper.ProgressCallback callback) {
        final AtomicBoolean stop = cancelled != null ? cancelled : new AtomicBoolean(false);
        boolean locked = false;
        try {
            // the vocoder is looked at only once no other download can be bringing it
            while (needsVocoder(pack) && !(locked = VOCODER_LOCK.tryLock(200, java.util.concurrent.TimeUnit.MILLISECONDS))) {
                if (stop.get()) {
                    return VoiceManagerHelper.FAIL_DOWNLOAD;
                }
            }
            boolean needVocoder = needsVocoder(pack) && (!vocoderFile(app).isFile() || isOld(app, VOCODER, vocoderFile(app)));
            if (!needVocoder && locked) {
                VOCODER_LOCK.unlock();
                locked = false;
            }
            boolean needVoice = !voiceFile(app, pack).isFile() || isOld(app, pack, voiceFile(app, pack));
            FileSpec voice = spec(app, pack);
            FileSpec vocoder = spec(app, VOCODER);
            long all = (needVoice ? voice.downloadSize() : 0) + (needVocoder ? vocoder.size : 0);
            if (all == 0) {
                return 0;
            }
            if (app.getFilesDir().getUsableSpace() < (needVoice ? voice.room() : 0) + (needVocoder ? vocoder.size : 0) + (16L << 20)) {
                return VoiceManagerHelper.FAIL_NO_SPACE;
            }
            int failure = needVoice ? bring(app, pack, voice, 0, all, stop, callback) : 0;
            if (failure == 0 && needVocoder) {
                failure = bring(app, VOCODER, vocoder, needVoice ? voice.size : 0, all, stop, callback);
            }
            if (failure == 0 && !stop.get()) {
                if (callback != null) {
                    callback.onInstalling();
                }
                NeuralVoices.release();
                if ((needVoice && !place(app, pack, voiceFile(app, pack), voice.sha256))
                        || (needVocoder && !place(app, VOCODER, vocoderFile(app), vocoder.sha256))) {
                    failure = VoiceManagerHelper.FAIL_INSTALL;
                }
            }
            if (stop.get()) {
                VoiceManagerHelper.deleteRecursive(staging(app, pack));
                if (needVocoder) {
                    VoiceManagerHelper.deleteRecursive(staging(app, VOCODER));
                }
                return VoiceManagerHelper.FAIL_DOWNLOAD;
            }
            if (failure == 0) {
                if (phonon(pack) != null && takesAdded(phonon(pack).code)) {
                    bringMatrix(app, phonon(pack).code, stop);          // without it the package works as well; it is asked for again when a voice is added
                }
                changed(app);
            }
            return failure;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return VoiceManagerHelper.FAIL_DOWNLOAD;
        } catch (Throwable t) {
            Log.e(TAG, "Neural download failed", t);
            return VoiceManagerHelper.FAIL_DOWNLOAD;
        } finally {
            if (locked) {
                VOCODER_LOCK.unlock();
            }
        }
    }

    private static int bring(Context app, String part, FileSpec f, final long before, final long all, AtomicBoolean cancelled,
                             final VoiceManagerHelper.ProgressCallback callback) {
        File out = new File(staging(app, part), "file");
        if (f.parts != null) {
            return bringParts(app, part, f, out, before, all, cancelled, callback);
        }
        boolean got = DownloadResilienceHelper.downloadFileWithResume(f.url, out, f.sha256, null, f.size, false, cancelled,
                new VoiceManagerHelper.ProgressCallback() {
                    @Override
                    public void onProgress(int percent) {
                    }

                    @Override
                    public void onBytes(long downloaded, long length) {
                        if (callback != null) {
                            callback.onBytes(before + downloaded, all);
                            callback.onProgress(Math.min(99, (int) ((before + downloaded) * 100 / Math.max(1, all))));
                        }
                    }
                });
        if (!got) {
            int failure = DownloadResilienceHelper.lastFailure();
            return failure != 0 ? failure : VoiceManagerHelper.FAIL_DOWNLOAD;
        }
        if (!f.sha256.equalsIgnoreCase(CadencePackage.sha256(out))) {
            Log.w(TAG, "Checksum mismatch: " + part);
            VoiceManagerHelper.deleteRecursive(staging(app, part));
            return VoiceManagerHelper.FAIL_CORRUPT;
        }
        return 0;
    }

    /** A Phonon or a Tiny Voca voice: its recipe and its model are downloaded (what is already here is kept), then the voice file is written. */
    private static int bringParts(Context app, String part, FileSpec f, File out, final long before, final long all,
                                  AtomicBoolean cancelled, final VoiceManagerHelper.ProgressCallback callback) {
        long done = before;
        File[] files = new File[f.parts.length];
        for (int i = 0; i < files.length; i++) {
            files[i] = new File(out.getPath() + "." + (i + 1));
            final long start = done;
            FileSpec p = f.parts[i];
            if (!(files[i].isFile() && files[i].length() == p.size && p.sha256.equalsIgnoreCase(CadencePackage.sha256(files[i])))) {
                boolean got = DownloadResilienceHelper.downloadFileWithResume(p.url, files[i], p.sha256, null, p.size, false,
                        cancelled, new VoiceManagerHelper.ProgressCallback() {
                            @Override
                            public void onProgress(int percent) {
                            }

                            @Override
                            public void onBytes(long downloaded, long length) {
                                if (callback != null) {
                                    callback.onBytes(start + downloaded, all);
                                    callback.onProgress(Math.min(99, (int) ((start + downloaded) * 100 / Math.max(1, all))));
                                }
                            }
                        });
                if (!got) {
                    int failure = DownloadResilienceHelper.lastFailure();
                    return failure != 0 ? failure : VoiceManagerHelper.FAIL_DOWNLOAD;
                }
            }
            if (cancelled.get()) {
                return VoiceManagerHelper.FAIL_DOWNLOAD;
            }
            done += p.size;
        }
        File model = files[1];
        try {
            if (f.entry != null) {
                model = new File(out.getPath() + ".model");
                extract(files[1], f.entry, model, cancelled);
                files[1].delete();                          // both would not fit beside the voice file on a full phone
            } else if (files.length > 2) {
                model = new File(out.getPath() + ".model");
                if (!files[1].renameTo(model)) {
                    return VoiceManagerHelper.FAIL_INSTALL;
                }
                try (java.io.FileOutputStream to = new java.io.FileOutputStream(model, true)) {
                    for (int i = 2; i < files.length; i++) {
                        try (java.io.FileInputStream in = new java.io.FileInputStream(files[i])) {
                            copy(in, to, cancelled);
                        }
                        files[i].delete();
                    }
                }
            }
            if (cancelled.get() || !PhononMaker.make(files[0], model, out, cancelled)) {
                return VoiceManagerHelper.FAIL_DOWNLOAD;
            }
        } catch (IOException e) {
            Log.w(TAG, "The voice file could not be written: " + part, e);
            VoiceManagerHelper.deleteRecursive(staging(app, part));
            return VoiceManagerHelper.FAIL_INSTALL;
        }
        model.delete();
        files[0].delete();
        if (!f.sha256.equalsIgnoreCase(CadencePackage.sha256(out))) {
            Log.w(TAG, "Checksum mismatch: " + part);
            VoiceManagerHelper.deleteRecursive(staging(app, part));
            return VoiceManagerHelper.FAIL_CORRUPT;
        }
        return 0;
    }

    private static void extract(File archive, String entry, File to, AtomicBoolean cancelled) throws IOException {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(archive)) {
            java.util.zip.ZipEntry e = zip.getEntry(entry);
            if (e == null) {
                throw new IOException("the archive has no " + entry);
            }
            try (java.io.InputStream in = zip.getInputStream(e); java.io.FileOutputStream out = new java.io.FileOutputStream(to)) {
                copy(in, out, cancelled);
            }
        }
    }

    private static void copy(java.io.InputStream in, java.io.OutputStream out, AtomicBoolean cancelled) throws IOException {
        byte[] buffer = new byte[1 << 16];
        for (int n; !cancelled.get() && (n = in.read(buffer)) > 0; ) {
            out.write(buffer, 0, n);
        }
    }

    /** Moves a checked file from its staging folder to its place; the old one goes only when the new one is there. */
    private static boolean place(Context app, String part, File target, String sha) {
        File from = new File(staging(app, part), "file");
        File dir = target.getParentFile();
        if (!from.isFile() || dir == null || (!dir.isDirectory() && !dir.mkdirs())) {
            return false;
        }
        new File(target.getPath() + MARK).delete();
        if (!from.renameTo(target)) {
            return false;
        }
        writeMark(target, sha);
        VoiceManagerHelper.deleteRecursive(staging(app, part));
        return true;
    }

    private static String readMark(File file) {
        File mark = new File(file.getPath() + MARK);
        if (!mark.isFile() || mark.length() > 100) {
            return "";
        }
        try (java.io.BufferedReader in = new java.io.BufferedReader(new java.io.FileReader(mark))) {
            String line = in.readLine();
            return line == null ? "" : line.trim();
        } catch (IOException e) {
            return "";
        }
    }

    private static void writeMark(File file, String sha) {
        try (java.io.FileWriter out = new java.io.FileWriter(file.getPath() + MARK)) {
            out.write(sha);
        } catch (IOException ignored) {
            // without it the voice works; only a newer file would not be offered
        }
    }

    // The matrix of a Phonon model, which only the voices that the person adds need

    private static final String MATRIX_FILE = "added.xz";
    /** {name, SHA-256, size} of each file in "Neural/Phonon/added-voices". */
    private static final String[][] MATRICES = {
            {"ar", "816cebb4ac4594fb64d9894405295d14a83bb73310937a82036903c6a054d484", "355356"},
            {"en", "4beb38685aa0689ca226b293eb615ad3d60f73ab8781a44b960f7c426989d2ce", "356312"},
            {"fi", "10506b544dd7d402ce8d2103d17143826c9b7dd053ec8ad9eec3ed3548436559", "356484"},
            {"hi", "af6721af96c705701bcf66c1aab1fcb6c45b38b214d966960b8632a2e5849916", "357916"},
            {"it", "02d4398c707732dd86a2d21722d613f52b7cf116b95c9ef084dd9781c1f87be6", "352096"},
            {"ja", "a8df60c8923a9174079dd895b8fb287e1e723335984184aff2413d3fe0f6e9e6", "360332"},
            {"ko", "d843391a07fd3712faf8eabbfe15a96412d815bb15e09c00bc8f4918aac25e1d", "357104"},
            {"multi", "8fd09ef64e9cc6bb55b7abbf63f1483131c858a78b7b125d39288ce202dbda6d", "356828"},
            {"nl", "c936a28d3e7542f104068e2e9afb405e1ef8fdaff5a2ce7c06bdd809e7630bb4", "355720"},
            {"no", "1a44731373b4911ba4b91e0ce0b035a43e47f7e0b21915024ab6712793a62251", "356332"},
            {"pl", "81d25c420299919a11ec221dd2b92df3d2a1075829499f49970aff60a1f1594e", "357136"},
            {"sv", "081784204275b1ea831208cb73fe64f52f091253926e4675ed31db562534894c", "356940"}
    };
    private static final Object MATRIX_LOCK = new Object();

    /** Whether the voices that the person adds can be of this language: Fasih has its model's matrix. */
    static boolean takesAdded(String code) {
        PhononCatalog.Pack p = PhononCatalog.PACKS.get(code);
        return p != null && (p.more == null || p.more.matrix != null || PhononCatalog.BUILT_IN.containsKey(code));
    }

    /** The languages of {@link #takesAdded}, in the order of the lists. */
    static List<String> languagesForAdded() {
        List<String> out = new ArrayList<>();
        for (String code : PhononCatalog.PACKS.keySet()) {
            if (takesAdded(code)) {
                out.add(code);
            }
        }
        return out;
    }

    private static String[] matrix(String code) {
        PhononCatalog.Pack pack = PhononCatalog.PACKS.get(code);
        if (pack != null && pack.more != null && pack.more.matrix != null) {
            return pack.more.matrix;
        }
        String name = "fr".equals(code) || "de".equals(code) || "es".equals(code) || "pt".equals(code) ? "multi" : code;      // these four are one model
        for (String[] m : MATRICES) {
            if (m[0].equals(name)) {
                return m;
            }
        }
        throw new IllegalArgumentException(code);
    }

    /** Beside the voice file of its package, so it goes and comes with it. */
    static File matrixFile(Context context, String code) {
        return new File(dir(context), phononPack(code) + "/" + MATRIX_FILE);
    }

    static boolean hasMatrix(Context context, String code) {
        return matrixFile(context, code).length() == Long.parseLong(matrix(code)[2]);
    }

    /** Brings the matrix of an installed package unless it is here (some 350 KB); false when it could not be. Not for the main thread. */
    static boolean bringMatrix(Context context, String code, AtomicBoolean cancelled) {
        Context app = context.getApplicationContext();
        synchronized (MATRIX_LOCK) {
            if (!isInstalled(app, phononPack(code))) {
                return false;
            }
            if (hasMatrix(app, code)) {
                return true;
            }
            String[] m = matrix(code);
            for (String other : languagesForAdded()) {
                if (matrix(other) == m && takeMatrix(app, code, matrixFile(app, other))) {
                    return true;
                }
            }
            if (!VoiceCatalog.isNetworkAvailable(app)) {
                return false;
            }
            File folder = staging(app, "matrix-" + m[0]);
            File file = new File(folder, "file");
            try {
                return (folder.isDirectory() || folder.mkdirs())
                        && DownloadResilienceHelper.downloadFileWithResume(m.length > 3 ? m[3] : SOURCE + "Neural/Phonon/added-voices/" + m[0] + ".xz", file, m[1], null,
                        Long.parseLong(m[2]), false, cancelled, null) && takeMatrix(app, code, file);
            } catch (Throwable t) {
                Log.w(TAG, "No matrix for " + code, t);
                return false;
            } finally {
                VoiceManagerHelper.deleteRecursive(folder);
            }
        }
    }

    /** Copies a matrix to its package when it is the right one, whole. */
    static boolean takeMatrix(Context context, String code, File from) {
        String[] m = matrix(code);
        if (from.length() != Long.parseLong(m[2]) || !isInstalled(context, phononPack(code)) || !m[1].equalsIgnoreCase(CadencePackage.sha256(from))) {
            return false;
        }
        File to = matrixFile(context, code);
        File next = new File(to.getPath() + ".tmp");
        try {
            CadencePackage.copy(from, next);
            return next.renameTo(to);
        } catch (IOException e) {
            Log.w(TAG, "The matrix could not be kept", e);
            return false;
        } finally {
            next.delete();
        }
    }

    // Exporting, importing, deleting

    /** The folder of a package inside an export or a backup: "neural/khaled"; the vocoder goes along in "neural/vocos22". */
    static String exportPath(String pack) {
        return DIR + "/" + pack;
    }

    /** {folder in the archive, folder on the phone}: the voice's, then the vocoder's. */
    static List<String[]> exportParts(Context context, String pack) {
        List<String[]> parts = new ArrayList<>();
        parts.add(new String[]{exportPath(pack), new File(dir(context), pack).getAbsolutePath()});
        if (needsVocoder(pack)) {
            parts.add(new String[]{exportPath(VOCODER), new File(dir(context), VOCODER).getAbsolutePath()});
        }
        return parts;
    }

    /** The folder that must be unpacked besides the voice's own to import it, or null when the vocoder is here. */
    static File vocoderRoot(Context context, String pack, File stage) {
        return hasVocoder(context, pack) ? null : new File(stage, exportPath(VOCODER));
    }

    /**
     * Installs a package from an unpacked archive: {@code root} is its "neural/khaled". Only the files Fasih knows are
     * taken (by their SHA-256); if any is missing or another one, nothing changes.
     */
    static boolean installFrom(Context context, String pack, File root) {
        if (pack == null || root == null || !root.isDirectory() || isDownloading(pack) || !NeuralEngine.isSupported()) {
            return false;
        }
        Context app = context.getApplicationContext();
        VOCODER_LOCK.lock();
        try {
            boolean needVocoder = !hasVocoder(app, pack);
            File voice = new File(root, VOICE_FILE);
            File vocoder = new File(new File(root.getParentFile(), VOCODER), VOCODER_FILE);
            String voiceSha = known(app, pack, voice);
            String vocoderSha = needVocoder ? known(app, VOCODER, vocoder) : null;
            if (voiceSha == null || (needVocoder && vocoderSha == null)) {
                return false;
            }
            if (!stage(app, pack, voice) || (needVocoder && !stage(app, VOCODER, vocoder))) {
                return false;
            }
            NeuralVoices.release();
            if ((needVocoder && !place(app, VOCODER, vocoderFile(app), vocoderSha))
                    || !place(app, pack, voiceFile(app, pack), voiceSha)) {
                return false;
            }
        } catch (Throwable t) {
            Log.w(TAG, "Import failed", t);
            return false;
        } finally {
            VOCODER_LOCK.unlock();
        }
        if (phonon(pack) != null && takesAdded(phonon(pack).code)) {
            takeMatrix(app, phonon(pack).code, new File(root, MATRIX_FILE));
        }
        changed(app);
        return true;
    }

    /** The SHA-256 of a file when it is one Fasih would download itself, else null. */
    private static String known(Context app, String part, File file) {
        if (!file.isFile()) {
            return null;
        }
        String sha = CadencePackage.sha256(file);
        return sha.equalsIgnoreCase(BUILT_IN.get(part).sha256) || sha.equalsIgnoreCase(spec(app, part).sha256) ? sha : null;
    }

    private static boolean stage(Context app, String part, File file) throws IOException {
        File dir = staging(app, part);
        VoiceManagerHelper.deleteRecursive(dir);
        if (!dir.mkdirs()) {
            return false;
        }
        File out = new File(dir, "file");
        if (!file.renameTo(out)) {
            CadencePackage.copy(file, out);
        }
        return out.isFile();
    }

    /** Removes a package, and the vocoder with the last one; the choices that named its voices go back to others. */
    static boolean delete(Context context, String pack) {
        Context app = context.getApplicationContext();
        cancel(pack);
        NeuralVoices.release();
        boolean ok = VoiceManagerHelper.deleteRecursive(new File(dir(app), pack));
        VoiceManagerHelper.deleteRecursive(staging(app, pack));
        boolean others = false;
        for (String other : ALL) {
            others |= !other.equals(pack) && needsVocoder(other) && (voiceFile(app, other).isFile() || isDownloading(other)
                    || VoiceDownloadService.getActiveTask(NeuralVoices.singleVoiceId(other)) != null);
        }
        if (needsVocoder(pack) && !others && VOCODER_LOCK.tryLock()) {
            try {
                VoiceManagerHelper.deleteRecursive(new File(dir(app), VOCODER));
            } finally {
                VOCODER_LOCK.unlock();
            }
        }
        FasihCache.invalidate();
        final String gone = pack;
        forgetChoices(app, value -> {
            NeuralVoices.Spec spec = NeuralVoices.find(value);
            return spec != null && spec.pack.equals(gone);
        });
        if (phonon(pack) != null) {
            AddedVoices.packageGone(phonon(pack).code);
        }
        changed(app);
        return ok;
    }

    interface Gone {
        boolean isGone(String value);
    }

    /** Removes the settings whose value is a voice that is gone: each goes back to another voice. */
    static void forgetChoices(Context app, Gone gone) {
        try {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(app);
            SharedPreferences.Editor editor = prefs.edit();
            for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
                if (e.getValue() instanceof String && !TextUtils.isEmpty(e.getKey()) && gone.isGone((String) e.getValue())) {
                    editor.remove(e.getKey());
                }
            }
            editor.apply();
        } catch (Throwable ignored) {
        }
    }

    /** Voice files of a package that Fasih no longer has: nothing can use them. */
    private static void removeUnknown(Context app) {
        if (!PublishedVoices.isRead()) {
            return;                                         // it may be one that the online catalogue added
        }
        File[] folders = dir(app).listFiles();
        for (int i = 0; folders != null && i < folders.length; i++) {
            String name = folders[i].getName();
            if (name.startsWith(TINY) && tiny(name) == null) {
                VoiceManagerHelper.deleteRecursive(folders[i]);
            }
        }
    }

    /** The voice lists and the speech service see the change at once. */
    private static void changed(Context context) {
        removeUnknown(context);
        FasihCache.invalidate();
        ScriptVoices.settle(context);
        AddedVoices.settle(context);
        try {
            LocalBroadcastManager.getInstance(context).sendBroadcast(new Intent(RHVoiceService.ACTION_CONFIG_CHANGE));
        } catch (Throwable ignored) {
        }
    }
}
