package org.pbt.fasih;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetManager;
import android.util.Log;

import org.tukaani.xz.XZInputStream;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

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
    private static final int ASSET_SCHEMA_VERSION = 223000;

    /**
     * Files of the bilingual language (ArabicEnglish) that later Fasih versions changed, each the same file as one
     * bundled here: its path in the package, the bundled file it is the same as, and the SHA-256 and size of each
     * earlier copy it replaces ("sha:size", several separated by "|"; an installed package keeps working with any).
     */
    private static final String[][] BILINGUAL_UPDATES = {
            // 2.21: hamzat al-wasl after two prefixes, the long a of وَالِد and بَالِغ; 2.23: the name of God joined to
            // the word before it, Qur'anic spellings, the wasl alif after the article's lam, li- before هذا and ذلك
            {"g2p.fst", "Arabic_fasih/g2p.fst",
                    "4070a660f10d43c00d4793c03621840651237121c3d28c84e66cd2a8c7c6fa4c:146425"
                            + "|fe4470ee3f0292eb3e45d609ada567d87b36a9a05a72c91517744354c5b72185:243100"},
            // 2.22: weekday names without a secondary stress the voices do not know, more English words
            {"en/cmulex.fst", "English/cmulex.fst", "9196a8fe7e12db4699e3327aca3e6c2c4bd0f0c0e8de81e81787a68046e52993:14558604"},
    };
    /** The ArabicEnglish version the bundled files above make up. */
    private static final String BILINGUAL_VERSION = "2.23";

    /**
     * The build stores the largest data files xz-compressed ("voice.data.xz"); they are written
     * out under their own name ("voice.data"). The xz check (CRC64) is verified at the end of
     * each file, so a damaged copy is never put in place.
     */
    static final String XZ_SUFFIX = ".xz";
    /** Memory the decoder may use, in KiB: the build caps the dictionary at 8 MiB. */
    private static final int XZ_MEMORY_LIMIT_KB = 16 * 1024;

    private AssetExtractor() {
    }

    /**
     * The bilingual language (ArabicEnglish) shares files with the bundled languages, and Fasih 2.21, 2.22 and 2.23
     * changed only such files. An installed copy gets the bundled ones in place of the earlier ones, and its package
     * marker the new version, so the voices that use it get the fixes without a new download.
     */
    private static void refreshBilingualG2p(File languagesDir) {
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
            if ("2.2".equals(was) || "2.21".equals(was) || "2.22".equals(was)) {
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

    /** The name a bundled file is written under: "voice.data.xz" becomes "voice.data". */
    static String targetName(String assetName) {
        return assetName != null && assetName.endsWith(XZ_SUFFIX)
                ? assetName.substring(0, assetName.length() - XZ_SUFFIX.length()) : assetName;
    }

    /**
     * Opens a bundled file with its original content, whether the APK stores it as it is or
     * xz-compressed; {@code assetPath} may name either form.
     */
    static InputStream openAsset(AssetManager assetManager, String assetPath) throws IOException {
        if (assetPath.endsWith(XZ_SUFFIX)) {
            return openXz(assetManager, assetPath);
        }
        try {
            return assetManager.open(assetPath);
        } catch (FileNotFoundException e) {
            return openXz(assetManager, assetPath + XZ_SUFFIX);
        }
    }

    private static InputStream openXz(AssetManager assetManager, String assetPath) throws IOException {
        InputStream raw = assetManager.open(assetPath);
        try {
            return new XZInputStream(new BufferedInputStream(raw, 65536), XZ_MEMORY_LIMIT_KB);
        } catch (IOException | RuntimeException e) {
            raw.close();
            throw e;
        }
    }

    private static boolean hasFile(File dir, String relativePath, long minLength) {
        File file = new File(dir, relativePath);
        return file.exists() && file.length() > minLength;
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
        boolean anyArabicVoice = CadenceVoices.engineVoiceCount(VoiceCatalog.getInstalledArabicVoices(context)) > 0;

        if (lastExtractedVersion == ASSET_SCHEMA_VERSION && languagesPresent && anyArabicVoice) {
            // Question intonation for the Arabic voices: data that copies extracted by earlier versions lack.
            // Only this file is added, so nothing else already in place is touched.
            copyIfMissing(context, targetDir, "languages/Arabic_fasih/pitch-mod.dt");
            ConsonantRepairHelper.syncIfNeeded(context);
            EmojiCleanupHelper.cleanupInjectedFallbackEmojis(context);
            return;
        }

        Log.i(TAG, "Extracting bundled TTS data assets to: " + targetDir.getAbsolutePath());
        boolean schemaChanged = lastExtractedVersion != ASSET_SCHEMA_VERSION;
        boolean firstInstall = schemaChanged && lastExtractedVersion < 0;
        try {
            cleanupLegacyZaydFiles(new File(targetDir, "voices/Arabic/Zayd/24000"));
            copyAssetFolder(context.getAssets(), "data/languages", new File(targetDir, "languages"), schemaChanged);
            refreshBilingualG2p(new File(targetDir, "languages"));

            File zaydDir = new File(targetDir, "voices/Arabic/Zayd");
            if (!anyArabicVoice || !VoiceCatalog.isVoiceFolderValid(zaydDir) || firstInstall) {
                copyAssetFolder(context.getAssets(), "data/voices/Arabic/Zayd", zaydDir, schemaChanged);
                VoiceCatalog.setInstalledVersion(context, "Zayd", 1);
            }

            File bdlDir = new File(targetDir, "voices/English/BDL");
            if (!VoiceCatalog.isVoiceFolderValid(bdlDir) || firstInstall) {
                copyAssetFolder(context.getAssets(), "data/voices/English/BDL", bdlDir, schemaChanged);
                VoiceVersionHelper.setInstalledVersionString(context, "BDL", "4.1");
            }

            // The voice folders changed underneath the in-memory voice lists.
            FasihCache.invalidate();
            UnitsPackageHelper.onAfterAssetCopy(context);
            ConsonantRepairHelper.syncIfNeeded(context);
            EmojiCleanupHelper.cleanupInjectedFallbackEmojis(context);
            prefs.edit().putInt("extracted_version", ASSET_SCHEMA_VERSION).apply();
            Log.i(TAG, "Assets extraction completed successfully");
        } catch (IOException e) {
            Log.e(TAG, "Failed to extract assets", e);
        } finally {
            FasihCache.invalidate();
        }
    }

    /** Copies the bundled file data/{@code relativePath} when the extracted copy does not have it. */
    private static void copyIfMissing(Context context, File targetDir, String relativePath) {
        File target = new File(targetDir, relativePath);
        if (target.isFile() && target.length() > 0) {
            return;
        }
        // Written next to it and renamed, so the engine never finds half a file.
        File partial = new File(target.getPath() + ".part");
        try {
            copyAssetFile(context.getAssets(), "data/" + relativePath, partial, true);
            if (!partial.renameTo(target)) {
                throw new IOException("Cannot rename " + partial);
            }
        } catch (IOException e) {
            Log.e(TAG, "Failed to add " + relativePath, e);
            if (partial.exists() && !partial.delete()) {
                Log.w(TAG, "Could not remove " + partial);
            }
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

    private static void copyAssetFolder(AssetManager assetManager, String assetPath, File targetDir, boolean overwrite) throws IOException {
        String[] assets = assetManager.list(assetPath);
        if (assets == null || assets.length == 0) {
            // It's a file, copy it
            copyAssetFile(assetManager, assetPath, targetDir, overwrite);
            return;
        }
        // It's a directory, create it and copy contents
        if (!targetDir.exists() && !targetDir.mkdirs() && !targetDir.isDirectory()) {
            throw new IOException("Failed to create directory: " + targetDir.getAbsolutePath());
        }
        for (String asset : assets) {
            copyAssetFolder(assetManager, assetPath + "/" + asset, new File(targetDir, targetName(asset)), overwrite);
        }
    }

    private static void copyAssetFile(AssetManager assetManager, String assetPath, File targetFile, boolean overwrite) throws IOException {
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
        // Written next to it and renamed, so the engine never reads half a file.
        File partial = new File(targetFile.getPath() + ".part");
        try (InputStream in = openAsset(assetManager, assetPath);
             OutputStream out = new FileOutputStream(partial)) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            out.flush();
        }
        if (!partial.renameTo(targetFile)) {
            partial.delete();
            throw new IOException("Cannot rename " + partial);
        }
    }
}
