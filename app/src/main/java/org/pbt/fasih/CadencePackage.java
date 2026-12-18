package org.pbt.fasih;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.PreferenceManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The Cadence voice packages (Jumping Fridge): one for Arabic and one for English, each downloaded or deleted on
 * its own. Their files go into the app's files (cadence/ar, cadence/en) and are checked by SHA-256; the library
 * that reads them is part of the app, and so are the voice samples. The catalog can give other addresses for the
 * files ("voicePackages", ids "cadence-ar" and "cadence-en"); the built-in ones are the author's repository at a
 * fixed commit.
 */
final class CadencePackage {
    private static final String TAG = "CadencePackage";
    static final String ARABIC = "Arabic";
    static final String ENGLISH = "English";
    private static final String DIR = "cadence";
    private static final String SAMPLE_ASSETS = "cadence/samples/";

    private static final String SOURCE = "https://raw.githubusercontent.com/notex29/cadence-pulse-android-sdk/"
            + "3157f2357d59c1294d6b2da51b58b2a7c22d5a33/voices/";
    private static final String SAMPLES = "https://raw.githubusercontent.com/PlanetBlindTech/Fasih-Android/main/voices/Cadence/";

    static final class FileSpec {
        final String path;
        final String url;
        final String sha256;
        final long size;

        FileSpec(String path, String url, String sha256, long size) {
            this.path = path;
            this.url = url;
            this.sha256 = sha256;
            this.size = size;
        }
    }

    private static final Map<String, List<FileSpec>> BUILT_IN_FILES = new HashMap<>();
    private static final Map<String, String> SAMPLE_NAMES = new HashMap<>();

    static {
        BUILT_IN_FILES.put(ARABIC, Collections.unmodifiableList(java.util.Arrays.asList(
                new FileSpec("ar/cadence_hnm_ar.bin", SOURCE + "ar/cadence_hnm_ar.bin",
                        "686f249b7b1abb9b7df432f745d4ea11b1613eb0cdb04696a569444c487df744", 146040L))));
        BUILT_IN_FILES.put(ENGLISH, Collections.unmodifiableList(java.util.Arrays.asList(
                new FileSpec("en/cadence_hnm.bin", SOURCE + "en/cadence_hnm.bin",
                        "6e8327093b5bb6592bbdd58cb3a0b73ef6d6141da58e4dbb7200acd354f360fe", 282572L),
                new FileSpec("en/cadence_hnm_dict.bin", SOURCE + "en/cadence_hnm_dict.bin",
                        "d8e723c1c003c86b0ac4717b2d0b6c444a6b9c2bdb996fd128ad7dd2f556e6ca", 2473727L))));
        SAMPLE_NAMES.put("Tariq-Cadence", "Arabic/Tariq.mp3");
        SAMPLE_NAMES.put("Layla-Cadence", "Arabic/Layla.mp3");
        SAMPLE_NAMES.put("Daniel-Cadence", "English/Daniel.mp3");
        SAMPLE_NAMES.put("Claire-Cadence", "English/Claire.mp3");
        SAMPLE_NAMES.put("Daniel-Legacy-Cadence", "English/Daniel-Legacy.mp3");
        SAMPLE_NAMES.put("Claire-Legacy-Cadence", "English/Claire-Legacy.mp3");
    }

    /** Download progress and its end for one package, on the main thread. */
    interface Listener {
        void onProgress(String language, int percent);

        void onFinished(String language, boolean installed, int failure);
    }

    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<String, AtomicBoolean> RUNNING = new ConcurrentHashMap<>();
    private static final Map<String, Integer> PROGRESS = new ConcurrentHashMap<>();

    private CadencePackage() {
    }

    /** The package language ("Arabic", "English") for a language id of the voice manager, or null. */
    static String language(String languageId) {
        if (ARABIC.equalsIgnoreCase(languageId)) {
            return ARABIC;
        }
        if (ENGLISH.equalsIgnoreCase(languageId)) {
            return ENGLISH;
        }
        return null;
    }

    private static String code(String language) {
        return ARABIC.equals(language) ? "ar" : "en";
    }

    static String id(String language) {
        return DIR + "-" + code(language);
    }

    /** The package language of a package id ("cadence-ar", "cadence-en"), or null. */
    static String languageOfId(String id) {
        if (id == null) {
            return null;
        }
        if (id.equalsIgnoreCase(id(ARABIC))) {
            return ARABIC;
        }
        if (id.equalsIgnoreCase(id(ENGLISH))) {
            return ENGLISH;
        }
        return null;
    }

    /** The folder of an installed package, as it goes into an export ("cadence/ar"). */
    static File installedDir(Context context, String language) {
        return new File(dir(context), code(language));
    }

    /** The folder name inside an export or a backup: "cadence/ar", "cadence/en". */
    static String exportPath(String language) {
        return DIR + "/" + code(language);
    }

    /**
     * Installs the package from {@code from} (an imported pack's "cadence/ar" or "cadence/en"): every file must be
     * there with its SHA-256, or nothing changes. The other package is not touched.
     */
    static boolean installFrom(Context context, String language, File from) {
        if (language == null || from == null || !from.isDirectory() || isDownloading(language)) {
            return false;
        }
        Context app = context.getApplicationContext();
        List<FileSpec> list = files(app, language);
        File staging = staging(app, language);
        deleteRecursive(staging);
        if (!staging.mkdirs()) {
            return false;
        }
        try {
            for (FileSpec f : list) {
                String name = f.path.substring(f.path.indexOf('/') + 1);
                File src = new File(from, name);
                if (!src.isFile() || !f.sha256.equalsIgnoreCase(sha256(src))) {
                    deleteRecursive(staging);
                    return false;
                }
                File dst = new File(staging, name);
                if (!src.renameTo(dst)) {
                    copy(src, dst);
                }
                if (!f.sha256.equalsIgnoreCase(sha256(dst))) {
                    deleteRecursive(staging);
                    return false;
                }
            }
            if (!install(app, language, staging, list)) {
                deleteRecursive(staging);
                return false;
            }
        } catch (Throwable t) {
            deleteRecursive(staging);
            return false;
        }
        changed(app);
        return true;
    }

    private static void copy(File src, File dst) throws java.io.IOException {
        try (java.io.InputStream in = new java.io.FileInputStream(src);
             java.io.OutputStream out = new java.io.FileOutputStream(dst)) {
            byte[] b = new byte[1 << 16];
            int n;
            while ((n = in.read(b)) > 0) {
                out.write(b, 0, n);
            }
        }
    }

    static File dir(Context context) {
        return new File(context.getFilesDir(), DIR);
    }

    static File file(Context context, String path) {
        return new File(dir(context), path);
    }

    /** The files of one package: the catalog's when it lists them, else the built-in ones. */
    static List<FileSpec> files(Context context, String language) {
        List<FileSpec> builtIn = BUILT_IN_FILES.get(language);
        if (builtIn == null) {
            return Collections.emptyList();
        }
        JSONObject entry = catalogEntry(context, id(language));
        JSONArray list = entry != null ? entry.optJSONArray("files") : null;
        if (list != null && list.length() > 0) {
            String prefix = code(language) + "/";
            List<FileSpec> out = new ArrayList<>();
            for (int i = 0; i < list.length(); i++) {
                JSONObject f = list.optJSONObject(i);
                if (f == null) {
                    continue;
                }
                String path = f.optString("path", "").trim();
                String url = f.optString("url", "").trim();
                String sha = f.optString("sha256", "").trim();
                if (path.isEmpty() || url.isEmpty() || sha.isEmpty() || path.contains("..") || !path.startsWith(prefix)) {
                    return builtIn;
                }
                out.add(new FileSpec(path, url, sha.toLowerCase(Locale.ROOT), f.optLong("sizeBytes", 0L)));
            }
            if (!out.isEmpty()) {
                return out;
            }
        }
        return builtIn;
    }

    /** The asset of a voice's sample, part of the app. */
    static String sampleAsset(String voiceId) {
        String name = SAMPLE_NAMES.get(voiceId);
        return name == null ? null : SAMPLE_ASSETS + name.substring(name.indexOf('/') + 1);
    }

    /** The address of a voice's sample on the internet, used only when the app has no copy of it. */
    static String sampleUrl(Context context, String voiceId) {
        CadenceVoices.Spec spec = CadenceVoices.find(voiceId);
        if (spec != null) {
            JSONObject entry = catalogEntry(context, id(spec.language));
            JSONObject samples = entry != null ? entry.optJSONObject("samples") : null;
            String url = samples != null ? samples.optString(voiceId, "").trim() : "";
            if (!url.isEmpty()) {
                return url;
            }
        }
        String name = SAMPLE_NAMES.get(voiceId);
        return name == null ? null : SAMPLES + name;
    }

    static long totalSize(Context context, String language) {
        long total = 0;
        for (FileSpec f : files(context, language)) {
            total += f.size;
        }
        return total;
    }

    private static JSONObject catalogEntry(Context context, String id) {
        try {
            String json = UnitsPackageHelper.readCatalogJson(context);
            if (json == null) {
                return null;
            }
            JSONArray packages = new JSONObject(json).optJSONArray("voicePackages");
            if (packages == null) {
                return null;
            }
            for (int i = 0; i < packages.length(); i++) {
                JSONObject p = packages.optJSONObject(i);
                if (p != null && id.equalsIgnoreCase(p.optString("id", ""))
                        && p.optInt("minAppVersion", 0) <= BuildConfig.VERSION_CODE) {
                    return p;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** True when every file of the package is in place, at its size. */
    static boolean isInstalled(Context context, String language) {
        if (context == null || language == null) {
            return false;
        }
        List<FileSpec> list = files(context, language);
        if (list.isEmpty()) {
            return false;
        }
        for (FileSpec f : list) {
            File file = file(context, f.path);
            if (!file.isFile() || (f.size > 0 && file.length() != f.size)) {
                return false;
            }
        }
        return true;
    }

    static boolean isDownloading(String language) {
        return language != null && RUNNING.containsKey(language);
    }

    static int progress(String language) {
        Integer p = language == null ? null : PROGRESS.get(language);
        return p == null ? 0 : p;
    }

    static void addListener(Listener listener) {
        if (listener != null) {
            LISTENERS.addIfAbsent(listener);
        }
    }

    static void removeListener(Listener listener) {
        LISTENERS.remove(listener);
    }

    /** Starts the download of one package unless it is running; it goes on when the package screen is closed. */
    static void download(Context context, final String language) {
        if (language == null || !BUILT_IN_FILES.containsKey(language)) {
            return;
        }
        final Context app = context.getApplicationContext();
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        if (RUNNING.putIfAbsent(language, cancelled) != null) {
            return;
        }
        PROGRESS.put(language, 0);
        new Thread(() -> {
            boolean ok = false;
            int failure = VoiceManagerHelper.FAIL_DOWNLOAD;
            File staging = staging(app, language);
            try {
                List<FileSpec> list = files(app, language);
                long total = 0;
                for (FileSpec f : list) {
                    total += Math.max(1, f.size);
                }
                long done = 0;
                ok = true;
                for (FileSpec f : list) {
                    if (cancelled.get()) {
                        ok = false;
                        break;
                    }
                    File out = new File(staging, f.path.substring(f.path.indexOf('/') + 1));
                    final long before = done;
                    final long all = total;
                    boolean got = DownloadResilienceHelper.downloadFileWithResume(f.url, out, f.sha256, null, f.size,
                            false, cancelled, new VoiceManagerHelper.ProgressCallback() {
                                @Override
                                public void onProgress(int percent) {
                                }

                                @Override
                                public void onBytes(long downloaded, long length) {
                                    post(language, Math.min(99, (int) ((before + downloaded) * 100 / Math.max(1, all))));
                                }
                            });
                    if (!got) {
                        failure = DownloadResilienceHelper.lastFailure();
                        ok = false;
                        break;
                    }
                    if (!f.sha256.equalsIgnoreCase(sha256(out))) {
                        Log.w(TAG, "Checksum mismatch: " + f.path);
                        out.delete();
                        new File(out.getPath() + ".meta").delete();
                        failure = VoiceManagerHelper.FAIL_CORRUPT;
                        ok = false;
                        break;
                    }
                    new File(out.getPath() + ".meta").delete();
                    done += Math.max(1, f.size);
                }
                if (ok && !cancelled.get()) {
                    ok = install(app, language, staging, list);
                    if (!ok) {
                        failure = VoiceManagerHelper.FAIL_INSTALL;
                    }
                } else {
                    ok = false;
                }
                if (cancelled.get()) {
                    deleteRecursive(staging);
                }
            } catch (Throwable t) {
                Log.e(TAG, "Cadence download failed", t);
                ok = false;
            } finally {
                RUNNING.remove(language);
            }
            final boolean installed = ok;
            final int reason = cancelled.get() ? 0 : failure;
            if (installed) {
                changed(app);
            }
            MAIN.post(() -> {
                for (Listener l : LISTENERS) {
                    l.onFinished(language, installed, reason);
                }
            });
        }, "Cadence-Download-" + code(language)).start();
    }

    static void cancel(String language) {
        AtomicBoolean current = language == null ? null : RUNNING.get(language);
        if (current != null) {
            current.set(true);
            DownloadResilienceHelper.abortActiveConnection(current);
        }
    }

    private static void post(final String language, final int percent) {
        Integer last = PROGRESS.put(language, percent);
        if (last != null && last == percent) {
            return;
        }
        MAIN.post(() -> {
            for (Listener l : LISTENERS) {
                l.onProgress(language, percent);
            }
        });
    }

    private static File staging(Context context, String language) {
        return new File(context.getFilesDir(), DIR + ".download/" + code(language));
    }

    /**
     * Puts one package's downloaded files in place in one step: its old folder goes only once the new one is
     * complete. The other package is not touched.
     */
    private static boolean install(Context context, String language, File staging, List<FileSpec> list) {
        for (FileSpec f : list) {
            File file = new File(staging, f.path.substring(f.path.indexOf('/') + 1));
            if (!file.isFile() || (f.size > 0 && file.length() != f.size)) {
                return false;
            }
        }
        CadenceVoices.release();
        File target = new File(dir(context), code(language));
        File old = new File(dir(context), code(language) + ".old");
        deleteRecursive(old);
        if (!dir(context).isDirectory() && !dir(context).mkdirs()) {
            return false;
        }
        if (target.exists() && !target.renameTo(old)) {
            return false;
        }
        if (!staging.renameTo(target)) {
            old.renameTo(target);
            return false;
        }
        deleteRecursive(old);
        return true;
    }

    /**
     * Removes one package. Its voices are no longer the chosen ones: the choices that named them go back to the
     * defaults (Zayd, BDL), and the voice chosen for numbers or emojis to "by the text".
     */
    static boolean delete(Context context, String language) {
        Context app = context.getApplicationContext();
        cancel(language);
        CadenceVoices.release();
        boolean ok = deleteRecursive(new File(dir(app), code(language)));
        deleteRecursive(staging(app, language));
        try {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(app);
            SharedPreferences.Editor editor = prefs.edit();
            for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
                Object value = e.getValue();
                CadenceVoices.Spec spec = value instanceof String ? CadenceVoices.find((String) value) : null;
                if (spec != null && spec.language.equals(language)) {
                    editor.remove(e.getKey());
                }
            }
            editor.apply();
        } catch (Throwable ignored) {
        }
        changed(app);
        return ok;
    }

    /** The voice lists and the speech service see the change at once. */
    private static void changed(Context context) {
        FasihCache.invalidate();
        try {
            LocalBroadcastManager.getInstance(context).sendBroadcast(new Intent(RHVoiceService.ACTION_CONFIG_CHANGE));
        } catch (Throwable ignored) {
        }
    }

    private static String sha256(File file) {
        try (java.io.InputStream in = new java.io.BufferedInputStream(new java.io.FileInputStream(file), 1 << 16)) {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[1 << 16];
            int n;
            while ((n = in.read(buffer)) > 0) {
                md.update(buffer, 0, n);
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : md.digest()) {
                hex.append(String.format(Locale.ROOT, "%02x", b));
            }
            return hex.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static boolean deleteRecursive(File file) {
        if (file == null || !file.exists()) {
            return true;
        }
        File[] children = file.isDirectory() ? file.listFiles() : null;
        if (children != null) {
            for (File child : children) {
                deleteRecursive(child);
            }
        }
        return file.delete();
    }
}
