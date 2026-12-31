package org.pbt.fasih;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Copies the bundled engine data (language rules, the Zayd voice and the English BDL voice)
 * from the APK assets into the app's files directory, where the native engine reads them.
 */
public final class AssetExtractor {
    private static final String TAG = "ArabicTTS.Assets";

    /**
     * Bumped whenever the bundled data layout changes. A different stored value forces every
     * rule file to be refreshed from the APK on the next start.
     */
    // 210000: the English dictionary of Fasih 2.1 (cmulex.fst, 249,509 words)
    // 220000: Fasih 2.2 language data: 0 read as صفر (Arabic_fasih numbers, spell, key) and the English dictionary's
    //         days of the week
    // 221000: Fasih 2.21 g2p.fst: hamzat al-wasl after two prefixes (ووالله، فبالله) and the long a of وَالِد، بَالِغ
    // 222000: Fasih 2.22 English dictionary (cmulex.fst): weekday names, more words
    // 310000: Fasih 3.1: Arabic_fasih g2p.fst (كُلَّهُ without the long vowel of the Name, بُيُوت), the tune of exclamations
    //         (pitch-mod.dt, Arabic and English) and the English dictionary with the keys of the new homographs
    private static final int ASSET_SCHEMA_VERSION = 310000;

    /**
     * Files of the bilingual language (ArabicEnglish) that later Fasih versions changed, each the same file as one
     * bundled here: its path in the package, the bundled file it is the same as, and the SHA-256 and size of each
     * earlier copy it replaces ("sha:size", several separated by "|"; an installed package keeps working with any).
     */
    private static final String[][] BILINGUAL_UPDATES = {
            // Hamzat al-wasl after two prefixes, the long a of وَالِد and بَالِغ; 2.23: the name of God joined to
            // the word before it, Qur'anic spellings, the wasl alif after the article's lam, li- before هذا and ذلك
            {"g2p.fst", "Arabic_fasih/g2p.fst",
                    "4070a660f10d43c00d4793c03621840651237121c3d28c84e66cd2a8c7c6fa4c:146425"
                            + "|fe4470ee3f0292eb3e45d609ada567d87b36a9a05a72c91517744354c5b72185:243100"
                            + "|0e01a9edeedfe69c40c3356cd7673f07230ceea72682474f0f4e99b66357975d:299065"
                            + "|92d73001a7af6ccd50e1b2b5e9d04f8879ef99261029e2b489d8a629c19c954c:300688"},
            // Weekday names without a secondary stress the voices do not know, more English words
            {"en/cmulex.fst", "English/cmulex.fst", "9196a8fe7e12db4699e3327aca3e6c2c4bd0f0c0e8de81e81787a68046e52993:14558604"
                            + "|aa3091f174587cbdc0e55e67f2a95eb1bca665119c087f9dc4d4916fd527d45f:14559234"},
            // An exclamation has a tune of its own
            {"pitch-mod.dt", "Arabic_fasih/pitch-mod.dt", "b71d30ce2633c8d9dc5c9a6bfade697d9cc3d020c6a382a2af95ffffc87bf54d:112"},
    };
    /** The ArabicEnglish version the bundled files above make up. */
    private static final String BILINGUAL_VERSION = "3.1";

    private AssetExtractor() {
    }

    /**
     * The bilingual language (ArabicEnglish) shares files with the bundled languages, and Fasih 2.21, 2.22 and 2.23
     * changed only such files. An installed copy gets the bundled ones in place of the earlier ones, and its package
     * marker the new version, so the voices that use it get the fixes without a new download.
     */
    static void refreshBilingualG2p(File languagesDir) {
        File dir = new File(languagesDir, "ArabicEnglish");
        File marker = new File(dir, ".fasih_package");
        if (!dir.isDirectory() || !marker.isFile()) {
            return;
        }
        boolean allCurrent = true;
        for (String[] u : BILINGUAL_UPDATES) {
            File target = new File(dir, u[0]);
            File fresh = new File(languagesDir, u[1]);
            if (!target.isFile() || !fresh.isFile()) {
                allCurrent = false;
                continue;
            }
            if (target.length() == fresh.length()) {
                continue;                                   // already this version (sizes of the two differ)
            }
            String knownSha = null;
            for (String old : u[2].split("\\|")) {
                int c = old.indexOf(':');
                if (target.length() == Long.parseLong(old.substring(c + 1))) {
                    knownSha = old.substring(0, c);
                }
            }
            if (knownSha == null) {
                allCurrent = false;                         // not a copy this version knows: left as it is
                continue;
            }
            File tmp = new File(target.getParentFile(), target.getName() + ".new");
            try {
                if (!knownSha.equals(sha256Hex(target))) {
                    allCurrent = false;
                    continue;
                }
                try (InputStream in = new java.io.FileInputStream(fresh);
                     java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                    out.getFD().sync();
                }
                if (tmp.length() != fresh.length() || !tmp.renameTo(target)) {
                    tmp.delete();
                    allCurrent = false;
                    continue;
                }
                Log.i(TAG, "ArabicEnglish " + u[0] + " updated to " + BILINGUAL_VERSION);
            } catch (Throwable t) {
                tmp.delete();
                allCurrent = false;
                Log.w(TAG, "Cannot update the ArabicEnglish " + u[0], t);
            }
        }
        if (!allCurrent) {
            return;
        }
        try {
            String was = marker.length() < 64 ? readMarker(marker) : "";
            if (!was.isEmpty() && VoiceVersionHelper.compareVersions(BILINGUAL_VERSION, was) > 0) {
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(marker)) {
                    out.write(BILINGUAL_VERSION.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Cannot update the ArabicEnglish package marker", t);
        }
    }

    private static String readMarker(File marker) throws IOException {
        byte[] b = new byte[(int) marker.length()];
        try (InputStream in = new java.io.FileInputStream(marker)) {
            int off = 0;
            while (off < b.length) {
                int n = in.read(b, off, b.length - off);
                if (n < 0) break;
                off += n;
            }
            return new String(b, 0, off, java.nio.charset.StandardCharsets.UTF_8).trim();
        }
    }

    private static String sha256Hex(File file) throws IOException, java.security.NoSuchAlgorithmException {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        try (InputStream in = new java.io.FileInputStream(file)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) {
            sb.append(String.format(java.util.Locale.ROOT, "%02x", b));
        }
        return sb.toString();
    }

    /** The name a bundled file is written under: the build packs the largest ones ("voice.data.fz", see {@link PackedData}). */
    static String targetName(String assetName) {
        return assetName != null && assetName.endsWith(PackedData.SUFFIX)
                ? assetName.substring(0, assetName.length() - PackedData.SUFFIX.length()) : assetName;
    }

    /** Writes the bundled file {@code assetPath}, packed or not, to {@code target}. */
    static void copyAsset(AssetManager assetManager, String assetPath, File target) throws IOException {
        if (assetPath.endsWith(PackedData.SUFFIX)) {
            try (Unpacker unpacker = new Unpacker()) {
                unpacker.add(assetManager, assetPath, target);
                unpacker.finish();
            }
            return;
        }
        File partial = partial(target);
        try (InputStream in = assetManager.open(assetPath);
             OutputStream out = new FileOutputStream(partial)) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }
        putInPlace(partial, target);
    }

    /** Files are written next to their place and renamed, so the engine never reads half a file. */
    private static File partial(File target) {
        return new File(target.getPath() + ".part");
    }

    private static void putInPlace(File partial, File target) throws IOException {
        if (!partial.renameTo(target)) {
            partial.delete();
            throw new IOException("Cannot rename " + partial);
        }
    }

    /** Unpacks the large files, all at the same time and each on several threads; they are in place after {@link #finish}. */
    private static final class Unpacker implements Closeable {
        private final ExecutorService threads = Executors.newFixedThreadPool(
                Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors())), r -> new Thread(r, "Fasih-Unpack"));
        private final List<Future<?>> work = new ArrayList<>();
        private final Map<File, RandomAccessFile> files = new LinkedHashMap<>();
        private final List<ParcelFileDescriptor> descriptors = new ArrayList<>();

        void add(AssetManager assetManager, String assetPath, File target) throws IOException {
            final ByteBuffer packed = read(assetManager, assetPath);
            final PackedData data = new PackedData(packed);
            RandomAccessFile file = new RandomAccessFile(partial(target), "rw");
            files.put(target, file);
            file.setLength(data.length);
            final FileChannel out = file.getChannel();
            final int fd = NativeUnpacker.canUnpack(packed) ? descriptor(file) : -1;
            for (int i = 0; i < data.parts(); i++) {
                final int part = i;
                work.add(threads.submit(() -> {
                    int failure = fd < 0 ? -1 : NativeUnpacker.unpack(packed, packed.capacity(), part, fd);
                    if (failure != 0) {
                        if (fd >= 0) {
                            Log.w(TAG, assetPath + " part " + part + " is unpacked again: " + failure);
                        }
                        data.unpack(part, out);
                    }
                    return null;
                }));
            }
        }

        private int descriptor(RandomAccessFile file) {
            try {
                ParcelFileDescriptor d = ParcelFileDescriptor.dup(file.getFD());
                descriptors.add(d);
                return d.getFd();
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "No descriptor for the native unpacker", e);
                return -1;
            }
        }

        /** The file as it lies in the APK, without a copy in memory. */
        private static ByteBuffer read(AssetManager assetManager, String assetPath) throws IOException {
            try (AssetFileDescriptor fd = assetManager.openFd(assetPath);
                 FileInputStream in = fd.createInputStream()) {
                return in.getChannel().map(FileChannel.MapMode.READ_ONLY, fd.getStartOffset(), fd.getLength());
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, assetPath + " is read into memory", e);
            }
            try (InputStream in = assetManager.open(assetPath)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(65536, in.available()));
                byte[] buffer = new byte[65536];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                return ByteBuffer.wrap(out.toByteArray());
            }
        }

        void finish() throws IOException {
            try {
                for (Future<?> w : work) {
                    w.get();
                }
            } catch (ExecutionException e) {
                throw new IOException("A bundled file could not be unpacked", e.getCause());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Unpacking was interrupted", e);
            }
            for (Map.Entry<File, RandomAccessFile> f : files.entrySet()) {
                f.getValue().close();
                putInPlace(partial(f.getKey()), f.getKey());
            }
            files.clear();
        }

        /** After {@link #finish} only the threads are left to end; after a failure also the unfinished files. */
        @Override
        public void close() {
            threads.shutdown();
            for (Future<?> w : work) {
                w.cancel(false);                            // those not begun yet
            }
            try {
                // A part being written after a failure has to end before its file is closed.
                threads.awaitTermination(1, TimeUnit.MINUTES);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            for (ParcelFileDescriptor d : descriptors) {
                try {
                    d.close();
                } catch (IOException ignored) {
                }
            }
            for (Map.Entry<File, RandomAccessFile> f : files.entrySet()) {
                try {
                    f.getValue().close();
                } catch (IOException ignored) {
                }
                partial(f.getKey()).delete();
            }
        }
    }

    private static boolean hasFile(File dir, String relativePath, long minLength) {
        File file = new File(dir, relativePath);
        return file.exists() && file.length() > minLength;
    }

    private static final Object READY_LOCK = new Object();
    private static final List<Runnable> WHEN_READY = new ArrayList<>();
    private static boolean ready;

    /**
     * Runs {@code refresh} on the main thread once the bundled voices are in place, if they are being unpacked now (the
     * first start after an installation): a screen opened meanwhile shows them without being opened again. Otherwise
     * nothing is run, since the screen already shows what there is.
     */
    static void whenReady(Activity activity, Runnable refresh) {
        SharedPreferences prefs = activity.getSharedPreferences("asset_extractor", Context.MODE_PRIVATE);
        synchronized (READY_LOCK) {
            if (ready || prefs.getInt("extracted_version", -1) == ASSET_SCHEMA_VERSION) {
                return;
            }
            WHEN_READY.add(() -> {
                if (!activity.isFinishing() && !activity.isDestroyed()) {
                    refresh.run();
                }
            });
        }
    }

    private static void setReady() {
        List<Runnable> waiting;
        synchronized (READY_LOCK) {
            ready = true;
            waiting = new ArrayList<>(WHEN_READY);
            WHEN_READY.clear();
        }
        if (!waiting.isEmpty()) {
            Handler main = new Handler(Looper.getMainLooper());
            for (Runnable refresh : waiting) {
                main.post(refresh);
            }
        }
    }

    /**
     * Makes sure the bundled data is present and current. The fast path (everything already
     * extracted for this schema) only checks a few files and resyncs the quality variants.
     */
    public static synchronized void copyAssets(Context context) {
        if (context == null) {
            return;
        }
        File targetDir = new File(context.getFilesDir(), "data");
        SharedPreferences prefs = context.getSharedPreferences("asset_extractor", Context.MODE_PRIVATE);
        int lastExtractedVersion = prefs.getInt("extracted_version", -1);

        boolean languagesPresent = hasFile(targetDir, "languages/Arabic/numbers.fst", 100)
                && hasFile(targetDir, "languages/Arabic_fasih/language.info", 10)
                && hasFile(targetDir, "languages/Arabic_fasih/g2p.fst", 10000)
                && hasFile(targetDir, "languages/Arabic_fasih/labelling.xml", 100)
                && hasFile(targetDir, "languages/English/language.info", 10);
        boolean schemaChanged = lastExtractedVersion != ASSET_SCHEMA_VERSION;
        boolean firstInstall = schemaChanged && lastExtractedVersion < 0;
        // After an installation nothing is looked for: that would read the whole voice catalog first.
        boolean anyArabicVoice = !firstInstall && !VoiceCatalog.getInstalledArabicVoices(context).isEmpty();

        if (lastExtractedVersion == ASSET_SCHEMA_VERSION && languagesPresent && anyArabicVoice) {
            // Question intonation for the Arabic voices: data that copies extracted by earlier versions lack.
            // Only this file is added, so nothing else already in place is touched.
            copyIfMissing(context, targetDir, "languages/Arabic_fasih/pitch-mod.dt");
            ConsonantRepairHelper.syncIfNeeded(context);
            EmojiCleanupHelper.cleanupInjectedFallbackEmojis(context);
            return;
        }

        Log.i(TAG, "Extracting bundled TTS data assets to: " + targetDir.getAbsolutePath());
        long start = System.currentTimeMillis();
        try (Unpacker unpacker = new Unpacker()) {
            cleanupLegacyZaydFiles(new File(targetDir, "voices/Arabic/Zayd/24000"));
            // The voices' data takes the longest: it starts first, and the rest is copied meanwhile.
            File zaydDir = new File(targetDir, "voices/Arabic/Zayd");
            // Deleted by the person, with another Arabic voice in its place, it stays deleted; a damaged copy is mended.
            boolean copyZayd = !anyArabicVoice || firstInstall || zaydDir.isDirectory() && !VoiceCatalog.isVoiceFolderValid(zaydDir);
            if (copyZayd) {
                copyAssetFolder(context.getAssets(), "data/voices/Arabic/Zayd", zaydDir, schemaChanged, unpacker);
            }

            File bdlDir = new File(targetDir, "voices/English/BDL");
            boolean copyBdl = !VoiceCatalog.isVoiceFolderValid(bdlDir) || firstInstall;
            if (copyBdl) {
                copyAssetFolder(context.getAssets(), "data/voices/English/BDL", bdlDir, schemaChanged, unpacker);
            }
            copyAssetFolder(context.getAssets(), "data/languages", new File(targetDir, "languages"), schemaChanged, unpacker);
            unpacker.finish();

            refreshBilingualG2p(new File(targetDir, "languages"));
            if (copyZayd) {
                VoiceCatalog.setInstalledVersion(context, "Zayd", 1);
            }
            if (copyBdl) {
                VoiceVersionHelper.setInstalledVersionString(context, "BDL", "4.1");
            }

            // The voice folders changed underneath the in-memory voice lists.
            FasihCache.invalidate();
            setReady();
            UnitsPackageHelper.onAfterAssetCopy(context);
            ConsonantRepairHelper.syncIfNeeded(context);
            EmojiCleanupHelper.cleanupInjectedFallbackEmojis(context);
            prefs.edit().putInt("extracted_version", ASSET_SCHEMA_VERSION).apply();
            Log.i(TAG, "Bundled data in place in " + (System.currentTimeMillis() - start) + " ms");
        } catch (IOException e) {
            Log.e(TAG, "Failed to extract assets", e);
        } finally {
            FasihCache.invalidate();
            setReady();
        }
    }

    /** Copies the bundled file data/{@code relativePath} when the extracted copy does not have it. */
    private static void copyIfMissing(Context context, File targetDir, String relativePath) {
        File target = new File(targetDir, relativePath);
        if (target.isFile() && target.length() > 0) {
            return;
        }
        try {
            copyAsset(context.getAssets(), "data/" + relativePath, target);
        } catch (IOException e) {
            Log.e(TAG, "Failed to add " + relativePath, e);
        }
    }

    /** Older builds kept extra quality files next to Zayd's voice data; only these two belong there. */
    private static void cleanupLegacyZaydFiles(File dir) {
        if (dir == null || !dir.isDirectory()) {
            return;
        }
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            String name = file.getName();
            if (!"voice.data".equals(name) && !"bpf.txt".equals(name)) {
                file.delete();
            }
        }
    }

    private static void copyAssetFolder(AssetManager assetManager, String assetPath, File targetDir, boolean overwrite,
                                        Unpacker unpacker) throws IOException {
        String[] assets = assetManager.list(assetPath);
        if (assets == null || assets.length == 0) {
            // It's a file, copy it
            copyAssetFile(assetManager, assetPath, targetDir, overwrite, unpacker);
            return;
        }
        // It's a directory, create it and copy contents
        if (!targetDir.exists() && !targetDir.mkdirs() && !targetDir.isDirectory()) {
            throw new IOException("Failed to create directory: " + targetDir.getAbsolutePath());
        }
        for (String asset : assets) {
            copyAssetFolder(assetManager, assetPath + "/" + asset, new File(targetDir, targetName(asset)), overwrite, unpacker);
        }
    }

    private static void copyAssetFile(AssetManager assetManager, String assetPath, File targetFile, boolean overwrite,
                                      Unpacker unpacker) throws IOException {
        // Rule and metadata files are always refreshed so fixes shipped in an update take effect;
        // large voice data is only copied when missing (or when the schema changed).
        String name = targetName(assetPath);
        boolean isRuleFile = name.endsWith(".info") || name.endsWith(".conf")
                || name.endsWith(".fst") || name.endsWith(".dt")
                || name.endsWith("graph.txt") || name.endsWith("phonemes.xml")
                || name.endsWith("labelling.xml") || name.endsWith("bpf.txt");
        if (!overwrite && !isRuleFile && targetFile.exists() && targetFile.length() > 0) {
            return;
        }

        File parent = targetFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Failed to create parent directory for file: " + targetFile.getAbsolutePath());
        }

        Log.d(TAG, "Copying asset: " + assetPath + " -> " + targetFile.getAbsolutePath());
        if (assetPath.endsWith(PackedData.SUFFIX)) {
            unpacker.add(assetManager, assetPath, targetFile);
        } else {
            copyAsset(assetManager, assetPath, targetFile);
        }
    }

    /**
     * What an installation that was cut short left in the languages and voices: the copy that was being replaced
     * (".old_French_123", or "French.bak_123" from earlier versions) goes back when nothing took its place, else it is
     * deleted, as are half-written languages (".French.tmp"). Only what is older than this start of the app is
     * touched: an installation may be running already.
     */
    static void removeLeftovers(Context context, long startedNanos, long startedMillis) {
        File data = new File(context.getFilesDir(), "data");
        File languages = new File(data, "languages");
        boolean restored = false;
        for (File f : foldersIn(languages)) {
            String name = f.getName();
            int bak = name.indexOf(".bak_");
            if (bak > 0 && isOlder(name.substring(bak + 5), startedMillis)) {
                restored |= putBackOrDelete(f, new File(languages, name.substring(0, bak)), VoiceCatalog.isLanguageFolderWhole(f));
            } else if (name.startsWith(".") && name.endsWith(".tmp") && f.lastModified() < startedMillis) {
                VoiceManagerHelper.deleteRecursive(f);
            }
        }
        for (File f : foldersIn(data)) {
            String name = f.getName();
            int stamp = name.lastIndexOf('_');
            if (name.startsWith(".old_") && stamp > 5 && isOlder(name.substring(stamp + 1), startedNanos)) {
                restored |= putBackOrDelete(f, new File(languages, name.substring(5, stamp)), VoiceCatalog.isLanguageFolderWhole(f));
            }
        }
        File[] voiceLanguages = foldersIn(new File(data, "voices"));
        for (File language : voiceLanguages) {
            String name = language.getName();
            int stamp = name.lastIndexOf('_');
            if (name.startsWith(".old_")) {
                // Its language is not in the name: it goes only when the voice that replaced it is there.
                for (File other : stamp > 5 && isOlder(name.substring(stamp + 1), startedNanos) ? voiceLanguages : new File[0]) {
                    if (VoiceCatalog.isVoiceFolderValid(new File(other, name.substring(5, stamp)))) {
                        VoiceManagerHelper.deleteRecursive(language);
                        break;
                    }
                }
                continue;
            }
            for (File voice : foldersIn(language)) {
                int bak = voice.getName().indexOf(".bak_");
                if (bak > 0 && isOlder(voice.getName().substring(bak + 5), startedMillis)) {
                    restored |= putBackOrDelete(voice, new File(language, voice.getName().substring(0, bak)),
                            VoiceCatalog.isVoiceFolderValid(voice));
                }
            }
        }
        if (restored) {
            VoiceManagerHelper.notifyEngineReload(context);
        }
    }

    private static File[] foldersIn(File dir) {
        File[] folders = dir.listFiles(File::isDirectory);
        return folders != null ? folders : new File[0];
    }

    private static boolean isOlder(String stamp, long started) {
        try {
            return Long.parseLong(stamp) < started;
        } catch (NumberFormatException e) {
            return false;                                   // not a name of ours
        }
    }

    /** True when {@code old} went back to its place. */
    private static boolean putBackOrDelete(File old, File place, boolean whole) {
        if (whole && !place.exists() && old.renameTo(place)) {
            FasihCache.invalidate();
            return true;
        }
        VoiceManagerHelper.deleteRecursive(old);
        return false;
    }

    /** Files of the BDL voice's old format, which versions before this one copied and the engine never reads. */
    static void removeUnusedBdlFiles(Context context) {
        File[] files = new File(context.getFilesDir(), "data/voices/English/BDL/24000").listFiles((dir, name) ->
                name.matches("(?:bap|dur|lf0|mgc)\\.(?:pdf|win\\d)|tree-(?:bap|dur|lf0|mgc)\\.inf"));
        if (files != null) {
            for (File file : files) {
                file.delete();
            }
        }
    }
}
