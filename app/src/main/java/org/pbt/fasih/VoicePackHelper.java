package org.pbt.fasih;

import android.content.Context;
import android.os.StatFs;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Voice packs: a zip with the voices (and the language data they need) laid out as the app keeps
 * them, plus a manifest. Exports are made from the installed voices; imports accept the app's own
 * packs, the official RHVoice voice and language packages and the Fasih add-on archives, and put the
 * voices in place as if they had been downloaded.
 */
final class VoicePackHelper {
    static final String MANIFEST = "fasih-voices.json";
    static final String EXPORT_DIR = "voicepacks";
    private static final int MAX_ENTRIES = 60000;
    private static final long MAX_UNPACKED = 6L * 1024 * 1024 * 1024;
    private static final long SPACE_MARGIN = 64L * 1024 * 1024;

    interface Progress {
        void onProgress(int percent);
    }

    static final class PackException extends IOException {
        static final int SPACE = 1;
        static final int INVALID = 2;
        final int kind;

        PackException(int kind, String message) {
            super(message);
            this.kind = kind;
        }
    }

    private VoicePackHelper() {
    }

    /** The folder of an installed voice. */
    static File folderOf(Context context, VoiceCatalog.InstalledVoice voice) {
        File dataDir = VoiceCatalog.getDataDir(context);
        String dir = voice.isArabic ? "Arabic" : voice.langDirName;
        return new File(dataDir, "voices/" + dir + "/" + voice.folderId);
    }

    /** "Zayd (Compact)" / "Zayd Premium" → "Zayd". */
    static String baseName(String name) {
        if (name == null) {
            return "";
        }
        String n = NeuralVoices.withoutQuality(name.replaceAll("(?i)\\s*\\((compact|premium|cadence)\\)\\s*$", "").trim());
        n = n.replaceAll("(?i)[ _-]+premium$", "").trim();
        return n;
    }

    static boolean isPremiumFolder(File folder) {
        return UnitsPackageHelper.isUnitVoiceDir(folder);
    }

    /** The catalog's entry for an installed voice, or null. */
    private static VoiceCatalogData.VoiceSpec specOf(Context context, VoiceCatalog.InstalledVoice voice) {
        try {
            for (VoiceCatalogData.LanguageSpec language : VoiceCatalog.getLanguages(context)) {
                for (VoiceCatalogData.VoiceSpec spec : language.voices) {
                    if (spec.id.equalsIgnoreCase(voice.folderId)) {
                        return spec;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** The English name (without quality) and quality ("premium", "compact") of an installed voice. */
    static String[] nameAndQuality(Context context, VoiceCatalog.InstalledVoice voice) {
        return nameAndQuality(context, voice, null);
    }

    /** The catalog's entries by id in lower case, for naming many voices with one reading of the catalog. */
    static Map<String, VoiceCatalogData.VoiceSpec> specsById(Context context) {
        Map<String, VoiceCatalogData.VoiceSpec> out = new java.util.HashMap<>();
        try {
            for (VoiceCatalogData.LanguageSpec language : VoiceCatalog.getLanguages(context)) {
                for (VoiceCatalogData.VoiceSpec spec : language.voices) {
                    String id = spec.id.toLowerCase(Locale.ROOT);
                    if (!out.containsKey(id)) {
                        out.put(id, spec);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** As above; {@code specs}: {@link #specsById}, or null to look the voice up. */
    static String[] nameAndQuality(Context context, VoiceCatalog.InstalledVoice voice,
                                   Map<String, VoiceCatalogData.VoiceSpec> specs) {
        CadenceVoices.Spec cadence = CadenceVoices.find(voice.engineName);
        if (cadence != null) {
            return new String[]{CadenceVoices.baseName(cadence.nameEn), CadenceVoices.QUALITY};
        }
        NeuralVoices.Spec neural = NeuralVoices.find(voice.engineName);
        if (neural != null) {
            return new String[]{neural.nameEn, neural.tiny != null ? NeuralVoices.TINY : neural.phonon != null ? NeuralVoices.PHONON : NeuralVoices.QUALITY};
        }
        VoiceCatalogData.VoiceSpec spec = specs != null ? specs.get(voice.folderId.toLowerCase(Locale.ROOT))
                : specOf(context, voice);
        String name = spec != null && !TextUtils.isEmpty(spec.nameEn) ? spec.nameEn : null;
        if (name == null) {
            String saved = VoiceVersionHelper.lookupSavedOrDefaultVoiceName(context, voice.folderId, false);
            name = !TextUtils.isEmpty(saved) ? saved : voice.engineName;
        }
        File folder = folderOf(context, voice);
        String quality = isPremiumFolder(folder) ? "premium"
                : spec != null && !TextUtils.isEmpty(spec.quality) ? spec.quality : voice.isArabic ? "compact" : "";
        return new String[]{baseName(name), quality};
    }

    /**
     * "زيد (Premium)", as the catalogue writes it, the way every list says it: "زيد، Premium". Only what tells the quality or
     * the package is changed, not brackets that belong to a name.
     */
    static String listName(Context context, String name) {
        int open = name == null ? -1 : name.lastIndexOf(" (");
        if (open <= 0 || !name.endsWith(")")) {
            return name;
        }
        String word = name.substring(open + 2, name.length() - 1);
        boolean known = word.equalsIgnoreCase(NeuralVoices.qualityWord(context));
        for (String w : new String[]{"Compact", "Premium", CadenceVoices.LABEL, "Neural", NeuralVoices.PHONON, NeuralVoices.TINY}) {
            known |= word.equalsIgnoreCase(w);
        }
        return known ? name.substring(0, open).trim() + context.getString(R.string.voice_label_separator) + word : name;
    }

    static String safeFileName(String name) {
        String n = name == null ? "" : name.replaceAll("[^\\p{L}\\p{N} ._-]", " ").replaceAll("\\s+", " ").trim();
        return n.isEmpty() ? "Fasih Voices" : n;
    }

    private static boolean isBundledLanguage(Context context, String language) {
        try {
            String[] files = context.getAssets().list("data/languages/" + language);
            return files != null && files.length > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private static long sizeOf(File file) {
        if (file.isFile()) {
            return file.length();
        }
        long total = 0;
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                total += sizeOf(child);
            }
        }
        return total;
    }

    static long usableSpace(File dir) {
        try {
            File probe = dir;
            while (probe != null && !probe.exists()) {
                probe = probe.getParentFile();
            }
            return probe == null ? Long.MAX_VALUE : new StatFs(probe.getAbsolutePath()).getAvailableBytes();
        } catch (Throwable t) {
            return Long.MAX_VALUE;
        }
    }

    /**
     * Writes a pack with {@code voices} into the cache and returns it: each voice's folder exactly as the app
     * keeps it ("Zayd/voice.info", "Zayd/24000/voice.data"...), nothing added. A fasih-voice.json that came with
     * an imported voice is in its folder, so it goes out with it.
     */
    static File export(Context context, List<VoiceCatalog.InstalledVoice> voices, String baseFileName,
                       AtomicBoolean cancelled, Progress progress) throws IOException {
        File dir = new File(context.getCacheDir(), EXPORT_DIR);
        VoiceManagerHelper.deleteRecursive(dir);
        dir.mkdirs();
        List<String[]> parts = exportParts(context, voices);
        long total = 0;
        for (String[] part : parts) {
            total += sizeOf(new File(part[1]));
        }
        if (usableSpace(dir) < total + SPACE_MARGIN) {
            throw new PackException(PackException.SPACE, "space");
        }
        File out = new File(dir, safeFileName(baseFileName) + ".zip");
        try (OutputStream stream = new FileOutputStream(out)) {
            writePack(parts, total, stream, cancelled, progress);
        } catch (IOException e) {
            out.delete();
            throw e;
        }
        if (cancelled != null && cancelled.get()) {
            out.delete();
            return null;
        }
        return out;
    }

    /**
     * Writes the pack straight into {@code stream} (a place the person chose to save it), with no copy
     * in the app's storage. Returns false when it was cancelled.
     */
    static boolean exportTo(Context context, List<VoiceCatalog.InstalledVoice> voices, OutputStream stream,
                            AtomicBoolean cancelled, Progress progress) throws IOException {
        List<String[]> parts = exportParts(context, voices);
        long total = 0;
        for (String[] part : parts) {
            total += sizeOf(new File(part[1]));
        }
        writePack(parts, total, stream, cancelled, progress);
        return cancelled == null || !cancelled.get();
    }

    /** {zip folder, absolute folder} of every voice to export. */
    private static List<String[]> exportParts(Context context, List<VoiceCatalog.InstalledVoice> voices) throws IOException {
        List<String[]> parts = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (VoiceCatalog.InstalledVoice voice : voices) {
            VoicePackage pack = VoicePackage.of(voice.folderId);
            if (pack != null) {
                // its folders as the app keeps them: "cadence/ar", "neural/khaled" with "neural/vocos22"
                if (pack.isInstalled(context)) {
                    for (String[] part : pack.exportParts(context)) {
                        if (names.add(part[0].toLowerCase(Locale.ROOT))) {
                            parts.add(part);
                        }
                    }
                }
                continue;
            }
            File folder = folderOf(context, voice);
            if (!VoiceCatalog.isVoiceFolderValid(folder)) {
                continue;
            }
            String name = voice.folderId;
            if (!names.add(name.toLowerCase(Locale.ROOT))) {
                // two voices with one folder name in different languages: the second keeps its language too
                name = (voice.isArabic ? "Arabic" : voice.langDirName) + "-" + voice.folderId;
                names.add(name.toLowerCase(Locale.ROOT));
            }
            parts.add(new String[]{name, folder.getAbsolutePath()});
        }
        if (parts.isEmpty()) {
            throw new PackException(PackException.INVALID, "no voices");
        }
        // The language data the voices need, when the app does not carry it: the pack then imports offline.
        File dataDir = VoiceCatalog.getDataDir(context);
        Set<String> languages = new HashSet<>();
        for (VoiceCatalog.InstalledVoice voice : voices) {
            if (VoicePackage.isId(voice.folderId)) {
                continue;
            }
            String language = VoiceCatalog.readVoiceInfoField(new File(folderOf(context, voice), "voice.info"), "language", "");
            if (language.isEmpty() || !languages.add(language.toLowerCase(Locale.ROOT))
                    || isBundledLanguage(context, language) || !VoiceManagerHelper.isLanguageInstalled(dataDir, language)) {
                continue;
            }
            parts.add(new String[]{"languages/" + language, new File(dataDir, "languages/" + language).getAbsolutePath()});
        }
        return parts;
    }

    /** Files that are compressed already (the recorded audio of premium voices): stored, not deflated again. */
    private static boolean isCompressed(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".opa") || n.endsWith(".opus") || n.endsWith(".ogg") || n.endsWith(".mp3")
                || n.endsWith(".m4a") || n.endsWith(".fnv") || n.endsWith(".zip") || n.endsWith(".gz");
    }

    /**
     * A backup: {@code first} (its name and bytes) as the archive's first entry, then the voices, if any,
     * laid out exactly as in a voice pack, so the voice import reads the same file. False when cancelled.
     */
    static boolean exportBackupTo(Context context, List<VoiceCatalog.InstalledVoice> voices, String firstName,
                                  byte[] firstBytes, OutputStream stream, AtomicBoolean cancelled,
                                  Progress progress) throws IOException {
        List<String[]> parts = voices == null || voices.isEmpty() ? new ArrayList<String[]>() : exportParts(context, voices);
        long total = 0;
        for (String[] part : parts) {
            total += sizeOf(new File(part[1]));
        }
        writePack(parts, total, stream, cancelled, progress, firstName, firstBytes);
        return cancelled == null || !cancelled.get();
    }

    private static void writePack(List<String[]> parts, long total, OutputStream stream, AtomicBoolean cancelled,
                                  Progress progress) throws IOException {
        writePack(parts, total, stream, cancelled, progress, null, null);
    }

    private static void writePack(List<String[]> parts, long total, OutputStream stream, AtomicBoolean cancelled,
                                  Progress progress, String firstName, byte[] firstBytes) throws IOException {
        long[] done = {0};
        final long grand = Math.max(1, total);
        ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(stream, 1 << 16));
        zip.setLevel(1);
        if (firstName != null && firstBytes != null) {
            zip.putNextEntry(new ZipEntry(firstName));
            zip.write(firstBytes);
            zip.closeEntry();
        }
        for (String[] part : parts) {
            addTree(zip, new File(part[1]), part[0], cancelled, done, grand, progress);
        }
        zip.finish();
        zip.flush();
    }

    private static void addTree(ZipOutputStream zip, File file, String path, AtomicBoolean cancelled, long[] done,
                                long total, Progress progress) throws IOException {
        if (cancelled != null && cancelled.get()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    addTree(zip, child, path + "/" + child.getName(), cancelled, done, total, progress);
                }
            }
            return;
        }
        String name = file.getName();
        if (name.endsWith(".tmp") || name.endsWith(".part")) {
            return;
        }
        // Level 0 writes the bytes as they are (still in a deflate stream, so no checksum pass is needed first).
        zip.setLevel(isCompressed(name) ? 0 : 1);
        zip.putNextEntry(new ZipEntry(path));
        byte[] buffer = new byte[1 << 16];
        try (InputStream in = new BufferedInputStream(new FileInputStream(file), 1 << 16)) {
            int n;
            while ((n = in.read(buffer)) > 0) {
                if (cancelled != null && cancelled.get()) {
                    break;
                }
                zip.write(buffer, 0, n);
                done[0] += n;
                if (progress != null) {
                    progress.onProgress((int) Math.min(99, done[0] * 100 / total));
                }
            }
        }
        zip.closeEntry();
    }

    // Import: reading a pack

    static final int NEW = 0;
    static final int SAME = 1;
    static final int DIFFERENT = 2;
    static final int BAD = 3;

    static final class Candidate {
        String id;
        String dirLang;
        String language;
        String nameEn;
        String nameAr;
        String quality = "";
        String gender = "";
        String versionName = "1";
        String installedVersion = "";
        boolean versionKnown;
        boolean bilingual;
        boolean repair;
        boolean arabic;
        boolean fasihArabic;
        File root;
        int status = NEW;
        /** For BAD: the language data the voice needs and the pack lacks, or "" when the voice is incomplete. */
        String missingLanguage = "";
        /** A language the voice needs that is neither here nor in the pack, but can be downloaded from the catalog. */
        String downloadLanguage = "";
        /** The fasih-voice.json that came with the voice (trainers' packs), kept in its folder; or null. */
        File meta;
        /** For voices outside the engine's folders ("cadence/ar", "neural/khaled" in the pack): their package; else null. */
        VoicePackage pack;
        /** For a voice the person added: the key of the voice whose place it takes, or null. */
        String replaces;
    }

    static final class Analysis {
        /** A voice file as Gradium gives it, zipped by itself: what there is to know of it is asked. */
        File rawVoice;
        File stage;
        final List<Candidate> voices = new ArrayList<>();
        /** Language data folders in the pack, by language name. */
        final Map<String, File> languages = new LinkedHashMap<>();
        /** The archive, when its large files were left in it until the voices are chosen; or null. */
        ZipIndex source;
        /** A language the install could not download (its voices were left out); or null. */
        String failedLanguage;
        /** How many voices the install put in place, and could not; the last one put in place. */
        int installed;
        int failed;
        Candidate lastInstalled;

        /** Lets go of the archive and the staging folder. */
        void release() {
            ZipIndex s = source;
            source = null;
            if (s != null) {
                s.close();
            }
            if (stage != null) {
                VoiceManagerHelper.deleteRecursive(stage);
            }
        }
    }

    /** What the import is doing, for the line under the progress bar. */
    interface Steps {
        void voice(Candidate c, int index, int count);

        void preparing(Candidate c);

        void language(String language);
    }

    /**
     * Reads the pack at {@code uri} and works out what is in it. A local archive is read by its index: only the
     * small files are unpacked now, the large ones (the voices' data) wait in the archive until the voices are
     * chosen, so this takes seconds whatever the pack's size. Anything else is unpacked as a stream, with
     * {@code progress} when its size is known.
     */
    static Analysis analyze(Context context, android.net.Uri uri, AtomicBoolean cancelled, Progress progress)
            throws IOException {
        ZipIndex index = openIndex(context, uri);
        if (index != null) {
            File stage = newStage(context);
            Analysis analysis = new Analysis();
            analysis.stage = stage;
            analysis.source = index;
            try {
                unpackIndexed(index, stage, cancelled);
                if (cancelled != null && cancelled.get()) {
                    throw new PackException(PackException.INVALID, "cancelled");
                }
                analyzeStage(context, analysis);
                return analysis;
            } catch (IOException | RuntimeException e) {
                analysis.release();
                throw e;
            }
        }
        long size = documentSize(context, uri);
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new PackException(PackException.INVALID, "no stream");
            }
            return analyze(context, size > 0 && progress != null ? new CountingInputStream(in, size, progress) : in, cancelled);
        }
    }

    private static File newStage(Context context) {
        File stage = new File(context.getCacheDir(), "voice_import_" + System.currentTimeMillis());
        VoiceManagerHelper.deleteRecursive(stage);
        stage.mkdirs();
        return stage;
    }

    /** The archive's index when the document is a seekable zip file; null otherwise (read as a stream then). */
    private static ZipIndex openIndex(Context context, android.net.Uri uri) {
        android.os.ParcelFileDescriptor pfd = null;
        try {
            pfd = context.getContentResolver().openFileDescriptor(uri, "r");
            if (pfd == null) {
                return null;
            }
            final android.os.ParcelFileDescriptor owned = pfd;
            final FileInputStream in = new FileInputStream(pfd.getFileDescriptor());
            java.nio.channels.FileChannel channel = in.getChannel();
            if (channel.size() < 22) {
                in.close();
                owned.close();
                return null;
            }
            return ZipIndex.open(channel, () -> {
                try {
                    in.close();
                } finally {
                    owned.close();
                }
            });
        } catch (Throwable t) {
            if (pfd != null) {
                try {
                    pfd.close();
                } catch (Throwable ignored) {
                }
            }
            return null;
        }
    }

    private static long documentSize(Context context, android.net.Uri uri) {
        try (android.database.Cursor c = context.getContentResolver().query(uri,
                new String[]{android.provider.OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) {
                return c.getLong(0);
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    /** Counts the bytes read from a stream of known size, as a percentage. */
    private static final class CountingInputStream extends java.io.FilterInputStream {
        private final long size;
        private final Progress progress;
        private long read;
        private int last = -1;

        CountingInputStream(InputStream in, long size, Progress progress) {
            super(in);
            this.size = size;
            this.progress = progress;
        }

        private void count(long n) {
            if (n > 0) {
                read += n;
                int percent = (int) Math.min(99, read * 100 / size);
                if (percent != last) {
                    last = percent;
                    progress.onProgress(percent);
                }
            }
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                count(1);
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            count(n);
            return n;
        }
    }

    // Large files left in the archive until they are needed

    /** Files from this size are left in the archive while the pack is read. */
    private static final long DEFER_MIN = 512L * 1024;
    /**
     * Stand-in for a file left in the archive: a marker, the entry and its size, padded to this length (larger than
     * every "is it a real model" size check, so the folder looks complete while the pack is examined).
     */
    private static final int PLACEHOLDER_LEN = 16384;
    private static final byte[] PLACEHOLDER_MAGIC = "FASIH-DEFERRED-ENTRY-1".getBytes(StandardCharsets.US_ASCII);

    /** Unpacks the small files of an indexed archive and stand-ins for the large ones. */
    private static void unpackIndexed(ZipIndex index, File stage, AtomicBoolean cancelled) throws IOException {
        String stageRoot = stage.getCanonicalPath() + File.separator;
        if (index.entries.size() > MAX_ENTRIES) {
            throw new PackException(PackException.INVALID, "too many entries");
        }
        long total = 0;
        int files = 0;
        byte[] buffer = new byte[1 << 16];
        for (ZipIndex.Entry entry : index.entries) {
            if (cancelled != null && cancelled.get()) {
                return;
            }
            String name = entry.name.replace('\\', '/');
            if (name.isEmpty() || name.startsWith("__MACOSX/") || name.endsWith("/.DS_Store")) {
                continue;
            }
            File target = new File(stage, name);
            String canonical = target.getCanonicalPath();
            if (!(canonical + File.separator).startsWith(stageRoot)) {
                throw new PackException(PackException.INVALID, "unsafe path");
            }
            if (name.endsWith("/")) {
                target.mkdirs();
                continue;
            }
            files++;
            total += entry.size;
            if (total > MAX_UNPACKED) {
                throw new PackException(PackException.INVALID, "too large");
            }
            File parent = target.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            if (usableSpace(stage) < SPACE_MARGIN) {
                throw new PackException(PackException.SPACE, "space");
            }
            // The add-on's compact model (variants/...) is copied while the pack is examined: it comes now.
            boolean defer = entry.size >= DEFER_MIN && !name.contains("variants/");
            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(target), 1 << 16)) {
                if (defer) {
                    writePlaceholder(out, entry);
                    continue;
                }
                try (InputStream in = index.open(entry)) {
                    long left = entry.size;
                    int n;
                    while (left > 0 && (n = in.read(buffer, 0, (int) Math.min(buffer.length, left))) > 0) {
                        out.write(buffer, 0, n);
                        left -= n;
                    }
                    if (left > 0) {
                        throw new PackException(PackException.INVALID, "short entry");
                    }
                }
            }
        }
        if (files == 0) {
            throw new PackException(PackException.INVALID, "empty");
        }
    }

    private static void writePlaceholder(OutputStream out, ZipIndex.Entry entry) throws IOException {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(PLACEHOLDER_LEN);
        b.put(PLACEHOLDER_MAGIC).putInt(entry.index).putLong(entry.size);
        out.write(b.array());
    }

    /** The archive entry a stand-in stands for, or null for a real file. */
    private static ZipIndex.Entry placeholderEntry(ZipIndex index, File file) {
        if (index == null || !file.isFile() || file.length() != PLACEHOLDER_LEN) {
            return null;
        }
        byte[] head = new byte[PLACEHOLDER_MAGIC.length + 12];
        try (InputStream in = new FileInputStream(file)) {
            int off = 0;
            while (off < head.length) {
                int n = in.read(head, off, head.length - off);
                if (n < 0) {
                    return null;
                }
                off += n;
            }
        } catch (IOException e) {
            return null;
        }
        for (int i = 0; i < PLACEHOLDER_MAGIC.length; i++) {
            if (head[i] != PLACEHOLDER_MAGIC[i]) {
                return null;
            }
        }
        java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(head, PLACEHOLDER_MAGIC.length, 12);
        int idx = b.getInt();
        long size = b.getLong();
        if (idx < 0 || idx >= index.entries.size()) {
            return null;
        }
        ZipIndex.Entry entry = index.entries.get(idx);
        return entry.size == size ? entry : null;
    }

    /** The bytes still waiting in the archive for the files under {@code dir}. */
    static long deferredBytes(Analysis analysis, File dir) {
        if (analysis.source == null || dir == null) {
            return 0;
        }
        long total = 0;
        File[] children = dir.listFiles();
        if (children != null) {
            for (File child : children) {
                if (child.isDirectory()) {
                    total += deferredBytes(analysis, child);
                } else {
                    ZipIndex.Entry entry = placeholderEntry(analysis.source, child);
                    if (entry != null) {
                        total += entry.size;
                    }
                }
            }
        }
        return total;
    }

    /** Running total of the work of an import, shown as one percentage. */
    static final class Work {
        final long total;
        long done;
        final Progress progress;
        private int last = -1;

        Work(long total, Progress progress) {
            this.total = Math.max(1, total);
            this.progress = progress;
        }

        void add(long n) {
            done += n;
            int percent = (int) Math.min(99, done * 100 / total);
            if (progress != null && percent != last) {
                last = percent;
                progress.onProgress(percent);
            }
        }
    }

    /** Takes the large files under {@code dir} out of the archive, in place of their stand-ins. */
    static void materialize(Analysis analysis, File dir, AtomicBoolean cancelled, Work work) throws IOException {
        if (analysis.source == null || dir == null) {
            return;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        byte[] buffer = new byte[1 << 16];
        for (File child : children) {
            if (cancelled != null && cancelled.get()) {
                return;
            }
            if (child.isDirectory()) {
                materialize(analysis, child, cancelled, work);
                continue;
            }
            ZipIndex.Entry entry = placeholderEntry(analysis.source, child);
            if (entry == null) {
                continue;
            }
            File part = new File(child.getPath() + ".part");
            boolean ok = false;
            try {
                try (InputStream in = analysis.source.open(entry);
                     OutputStream out = new BufferedOutputStream(new FileOutputStream(part), 1 << 16)) {
                    long left = entry.size;
                    int n;
                    while (left > 0 && (n = in.read(buffer, 0, (int) Math.min(buffer.length, left))) > 0) {
                        if (cancelled != null && cancelled.get()) {
                            return;
                        }
                        out.write(buffer, 0, n);
                        left -= n;
                        if (work != null) {
                            work.add(n);
                        }
                    }
                    if (left > 0) {
                        throw new PackException(PackException.INVALID, "short entry");
                    }
                }
                if (!child.delete() || !part.renameTo(child)) {
                    throw new IOException("cannot replace " + child);
                }
                ok = true;
            } catch (IOException e) {
                if (isNoSpace(e)) {
                    throw new PackException(PackException.SPACE, "space");
                }
                throw e;
            } finally {
                if (!ok) {
                    part.delete();
                }
            }
        }
    }

    private static boolean isNoSpace(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            String m = c.getMessage();
            if (m != null && (m.contains("ENOSPC") || m.contains("No space"))) {
                return true;
            }
        }
        return false;
    }

    /** Unpacks a zip into a new staging folder and works out what is in it. */
    static Analysis analyze(Context context, InputStream raw, AtomicBoolean cancelled) throws IOException {
        File stage = newStage(context);
        Analysis analysis = new Analysis();
        analysis.stage = stage;
        try {
            unpack(raw, stage, cancelled);
            if (cancelled != null && cancelled.get()) {
                throw new PackException(PackException.INVALID, "cancelled");
            }
            analyzeStage(context, analysis);
            return analysis;
        } catch (IOException | RuntimeException e) {
            VoiceManagerHelper.deleteRecursive(stage);
            throw e;
        }
    }

    /** Works out what the unpacked pack in {@code analysis.stage} holds. */
    private static void analyzeStage(Context context, Analysis analysis) {
        File stage = analysis.stage;
        {
            JSONObject manifest = readManifest(stage);
            Map<String, JSONObject> described = new LinkedHashMap<>();
            JSONArray listed = manifest == null ? null : manifest.optJSONArray("voices");
            for (int i = 0; listed != null && i < listed.length(); i++) {
                JSONObject entry = listed.optJSONObject(i);
                if (entry != null) {
                    described.put(entry.optString("id", "").toLowerCase(Locale.ROOT), entry);
                }
            }
            unwrapAddonLayouts(stage, 0);
            List<File> infos = new ArrayList<>();
            List<File> languageInfos = new ArrayList<>();
            find(stage, 0, infos, languageInfos);
            File dataDir = VoiceCatalog.getDataDir(context);
            for (File languageInfo : languageInfos) {
                File dir = languageInfo.getParentFile();
                String name = VoiceCatalog.readVoiceInfoField(languageInfo, "name", dir.getName());
                String parent = dir.getParentFile() == null ? "" : dir.getParentFile().getName();
                if ("languages".equalsIgnoreCase(parent)) {
                    name = dir.getName();
                }
                if (!isSafeFolderName(name)) {
                    continue;
                }
                if (!analysis.languages.containsKey(name)) {
                    analysis.languages.put(name, dir);
                }
            }
            Set<String> seen = new HashSet<>();
            for (File info : infos) {
                File root = info.getParentFile();
                File meta = voiceMeta(stage, root);
                Candidate candidate = candidateFor(context, stage, root, info, described, readJson(meta), analysis, dataDir);
                if (candidate != null) {
                    candidate.meta = meta;
                }
                if (candidate != null && seen.add(candidate.dirLang.toLowerCase(Locale.ROOT) + "/" + candidate.id.toLowerCase(Locale.ROOT))) {
                    analysis.voices.add(candidate);
                }
            }
            // Cadence packages and neural voices, checked file by file when they are installed
            List<VoicePackage> packages = new ArrayList<>(VoicePackage.all());
            if (NeuralEngine.isSupported()) {
                for (AddedVoices.Voice v : AddedVoices.inside(stage)) {
                    packages.add(VoicePackage.ofAdded(v));
                }
            }
            for (VoicePackage p : packages) {
                File root = new File(stage, p.exportPath());
                String[] inside = root.isDirectory() ? root.list() : null;
                if (inside == null || inside.length == 0) {
                    continue;
                }
                Candidate c = new Candidate();
                c.id = p.id();
                c.pack = p;
                // a package shows its own name; a single voice its name, quality and language, as any voice
                c.dirLang = p.isSingleVoice() ? p.language() : "";
                c.language = "";
                c.nameEn = p.isSingleVoice() ? p.members(context).get(0).name : p.fullName(context);
                c.nameAr = c.nameEn;
                c.quality = p.isSingleVoice() ? p.quality() : "";
                c.root = root;
                c.arabic = p.isArabic();
                c.status = p.isInstalled(context) ? SAME : NEW;
                analysis.voices.add(c);
            }
            if (analysis.voices.isEmpty() && analysis.languages.isEmpty()) {
                analysis.rawVoice = rawVoice(stage, 0);
            }
        }
    }

    private static File rawVoice(File dir, int depth) {
        File[] files = dir.listFiles();
        for (int i = 0; files != null && i < files.length; i++) {
            File found = files[i].isDirectory() ? depth < 4 ? rawVoice(files[i], depth + 1) : null
                    : files[i].getName().toLowerCase(Locale.ROOT).endsWith(".safetensors") && AddedVoices.looksLikeOne(files[i]) ? files[i] : null;
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /** The trainers' description of a voice: fasih-voice.json in its folder or in a folder above it, in the pack. */
    static final String VOICE_META = "fasih-voice.json";

    private static File voiceMeta(File stage, File root) {
        File dir = root;
        for (int i = 0; i < 3 && dir != null; i++) {
            File meta = new File(dir, VOICE_META);
            if (meta.isFile()) {
                return meta;
            }
            if (dir.equals(stage)) {
                break;
            }
            dir = dir.getParentFile();
        }
        return null;
    }

    private static JSONObject readManifest(File stage) {
        return readJson(new File(stage, MANIFEST));
    }

    private static JSONObject readJson(File file) {
        if (file == null) {
            return null;
        }
        try {
            if (!file.isFile() || file.length() > 4 * 1024 * 1024) {
                return null;
            }
            byte[] bytes = new byte[(int) file.length()];
            try (InputStream in = new FileInputStream(file)) {
                int off = 0;
                while (off < bytes.length) {
                    int n = in.read(bytes, off, bytes.length - off);
                    if (n < 0) {
                        break;
                    }
                    off += n;
                }
            }
            return new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        } catch (Throwable t) {
            return null;
        }
    }

    private static void unpack(InputStream raw, File stage, AtomicBoolean cancelled) throws IOException {
        String stageRoot = stage.getCanonicalPath() + File.separator;
        int entries = 0;
        long written = 0;
        byte[] buffer = new byte[1 << 16];
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(raw, 1 << 16))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (cancelled != null && cancelled.get()) {
                    return;
                }
                if (++entries > MAX_ENTRIES) {
                    throw new PackException(PackException.INVALID, "too many entries");
                }
                String name = entry.getName().replace('\\', '/');
                if (name.isEmpty() || name.startsWith("__MACOSX/") || name.endsWith("/.DS_Store")) {
                    continue;
                }
                File target = new File(stage, name);
                String canonical = target.getCanonicalPath();
                if (!(canonical + File.separator).startsWith(stageRoot)) {
                    throw new PackException(PackException.INVALID, "unsafe path");
                }
                if (entry.isDirectory()) {
                    target.mkdirs();
                    continue;
                }
                File parent = target.getParentFile();
                if (parent != null) {
                    parent.mkdirs();
                }
                if (usableSpace(stage) < SPACE_MARGIN) {
                    throw new PackException(PackException.SPACE, "space");
                }
                try (OutputStream out = new BufferedOutputStream(new FileOutputStream(target), 1 << 16)) {
                    int n;
                    while ((n = zip.read(buffer)) > 0) {
                        written += n;
                        if (written > MAX_UNPACKED) {
                            throw new PackException(PackException.INVALID, "too large");
                        }
                        out.write(buffer, 0, n);
                    }
                }
            }
        }
        if (entries == 0) {
            throw new PackException(PackException.INVALID, "empty");
        }
    }

    /** The add-on's compact archives keep the model in variants/base.data next to data/: make data/ a voice folder. */
    private static void unwrapAddonLayouts(File dir, int depth) {
        if (depth > 4 || !dir.isDirectory()) {
            return;
        }
        if (new File(dir, "variants/base.data").isFile() && new File(dir, "data/voice.info").isFile()) {
            FasihQualityHelper.unwrapFasihArchiveLayout(dir);
        }
        File[] children = dir.listFiles();
        if (children != null) {
            for (File child : children) {
                if (child.isDirectory()) {
                    unwrapAddonLayouts(child, depth + 1);
                }
            }
        }
    }

    private static void find(File dir, int depth, List<File> voiceInfos, List<File> languageInfos) {
        if (depth > 8) {
            return;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        boolean voiceHere = false;
        for (File child : children) {
            if (child.isFile() && "voice.info".equals(child.getName())) {
                voiceInfos.add(child);
                voiceHere = true;
            } else if (child.isFile() && "language.info".equals(child.getName())) {
                languageInfos.add(child);
            }
        }
        for (File child : children) {
            // A voice's own folders (24000, variants) hold no other voices.
            if (child.isDirectory() && !(voiceHere && ("variants".equals(child.getName()) || child.getName().matches("\\d+")))) {
                find(child, depth + 1, voiceInfos, languageInfos);
            }
        }
    }

    /**
     * True for a language name that can be a folder of the app: one plain name. A pack's own files say the name, so
     * nothing like "../../shared_prefs" may pass.
     */
    static boolean isSafeFolderName(String name) {
        if (name == null || name.isEmpty() || name.length() > 80 || name.charAt(0) == '.' || !name.equals(name.trim())) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (!Character.isLetterOrDigit(c) && Character.getType(c) != Character.NON_SPACING_MARK
                    && Character.getType(c) != Character.COMBINING_SPACING_MARK && "_-. ()+'&".indexOf(c) < 0) {
                return false;
            }
        }
        return true;
    }

    /** {@code name} as a folder right inside {@code parent}, and nowhere else. */
    static File folderIn(File parent, String name) throws IOException {
        File child = new File(parent, name == null ? "" : name);
        if (!isSafeFolderName(name) || !parent.getCanonicalFile().equals(child.getCanonicalFile().getParentFile())) {
            throw new PackException(PackException.INVALID, "unsafe folder name");
        }
        return child;
    }

    private static String clean(String raw) {
        String id = raw == null ? "" : raw.replaceAll("[^A-Za-z0-9_.-]", "_").replaceAll("^[._-]+", "");
        return id;
    }

    /** The catalog's entry with this id, in any language, or null. */
    private static VoiceCatalogData.VoiceSpec catalogSpec(Context context, String id) {
        try {
            for (VoiceCatalogData.LanguageSpec language : VoiceCatalog.getLanguages(context)) {
                for (VoiceCatalogData.VoiceSpec spec : language.voices) {
                    if (spec.id.equalsIgnoreCase(id)) {
                        return spec;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String text(JSONObject json, String key) {
        return json == null ? "" : json.optString(key, "").trim();
    }

    private static Candidate candidateFor(Context context, File stage, File root, File info,
                                          Map<String, JSONObject> described, JSONObject meta, Analysis analysis,
                                          File dataDir) {
        String language = VoiceCatalog.readVoiceInfoField(info, "language", "");
        if (!isSafeFolderName(language)) {
            return null;
        }
        String voiceName = VoiceCatalog.readVoiceInfoField(info, "name", "");
        // voices/<language>/<voice> as the app lays them out
        String layoutLang = null;
        String layoutId = null;
        File up1 = root.getParentFile();
        File up2 = up1 == null ? null : up1.getParentFile();
        if (up2 != null && "voices".equalsIgnoreCase(up2.getName())) {
            layoutLang = isSafeFolderName(up1.getName()) ? up1.getName() : null;
            layoutId = root.getName();
        }
        String id = clean(layoutId);
        if (id.isEmpty()) {
            id = clean(text(meta, "id"));
        }
        if (id.isEmpty()) {
            id = clean(VoiceCatalog.readVoiceInfoField(info, "file_name", ""));
        }
        if (id.isEmpty() && !root.equals(stage) && !root.getName().matches("(?i)data|voice|voices|stage|pack|pk")) {
            id = clean(root.getName());
        }
        if (id.isEmpty()) {
            id = clean(voiceName.trim().replaceAll("\\s+", "-"));    // "Adam Premium" -> "Adam-Premium", as in the catalog
        }
        if (id.isEmpty()) {
            return null;
        }
        // A voice of the catalog keeps the catalog's id and names.
        VoiceCatalogData.VoiceSpec known = catalogSpec(context, id);
        if (known != null) {
            id = known.id;
        }
        Candidate c = new Candidate();
        c.id = id;
        c.root = root;
        c.language = language;
        JSONObject entry = described.get(id.toLowerCase(Locale.ROOT));
        c.arabic = language.toLowerCase(Locale.ROOT).startsWith("arabic") || "Arabic".equalsIgnoreCase(layoutLang);
        c.dirLang = c.arabic ? "Arabic" : layoutLang != null ? layoutLang : language;
        // Names: the pack's own description, then the catalog, then voice.info.
        String nameEn = entry != null ? entry.optString("nameEn", "") : "";
        if (nameEn.isEmpty()) {
            nameEn = text(meta, "name");
        }
        if (nameEn.isEmpty() && known != null) {
            nameEn = known.nameEn;
        }
        if (nameEn.isEmpty()) {
            nameEn = !voiceName.isEmpty() ? voiceName : id;
        }
        c.nameEn = baseName(nameEn);
        String nameAr = entry != null ? entry.optString("nameAr", "") : "";
        if (nameAr.isEmpty()) {
            nameAr = text(meta, "name_ar");
        }
        if (nameAr.isEmpty() && known != null && !TextUtils.isEmpty(known.nameAr)) {
            nameAr = known.nameAr;
        }
        c.nameAr = nameAr.isEmpty() ? c.nameEn : baseName(nameAr);
        // Quality: as described, else from the files (recorded units are premium; the add-on's variants compact).
        boolean premium = isPremiumFiles(root);
        String quality = entry != null ? entry.optString("quality", "") : "";
        if (quality.isEmpty()) {
            quality = text(meta, "quality");
        }
        if (quality.isEmpty() && known != null && !TextUtils.isEmpty(known.quality)) {
            quality = known.quality;
        }
        c.quality = !quality.isEmpty() ? quality.toLowerCase(Locale.ROOT)
                : premium ? "premium" : c.arabic || new File(root, "variants/base.data").isFile() ? "compact" : "";
        String gender = entry != null ? entry.optString("gender", "") : "";
        if (gender.isEmpty()) {
            gender = text(meta, "gender");
        }
        c.gender = (!gender.isEmpty() ? gender : VoiceCatalog.readVoiceInfoField(info, "gender", "")).toLowerCase(Locale.ROOT);
        String version = entry != null ? entry.optString("version", "") : "";
        if (version.isEmpty()) {
            version = text(meta, "version");
        }
        if (version.isEmpty() && known != null && !TextUtils.isEmpty(known.versionName)) {
            version = known.versionName;            // a catalog voice: its catalog version, as when downloaded
        }
        if (version.isEmpty()) {
            String format = VoiceCatalog.readVoiceInfoField(info, "format", "");
            String revision = VoiceCatalog.readVoiceInfoField(info, "revision", "");
            version = !format.isEmpty() && !revision.isEmpty() ? format + "." + revision : revision;
        }
        c.versionKnown = !version.isEmpty();
        c.versionName = VoiceVersionHelper.normalizeVersionString(version);
        c.bilingual = entry != null ? entry.optBoolean("bilingual", false) : "ArabicEnglish".equalsIgnoreCase(language);
        c.repair = entry != null ? entry.optBoolean("repair", false) : new File(root, "variants/repair.patch").isFile();
        // A foreign Arabic voice made for the add-on (variants or units) needs the add-on's language.
        c.fasihArabic = c.arabic && "Arabic".equalsIgnoreCase(language)
                && (new File(root, "variants").isDirectory() || premium);

        boolean complete = VoiceCatalog.isVoiceFolderValid(root)
                || (new File(root, "units.bin.q").isFile() && new File(root, "audio.opa").length() > 1000)
                || new File(root, "variants/base.data").length() > 10000;
        if (!complete) {
            c.status = BAD;
            return c;
        }
        String needed = c.fasihArabic ? "Arabic_fasih" : language;
        boolean bundled = isBundledLanguage(context, needed);
        boolean present = VoiceManagerHelper.isLanguageInstalled(dataDir, needed)
                || containsIgnoreCase(analysis.languages.keySet(), needed);
        if (!bundled && !present) {
            if (VoiceManagerHelper.canDownloadLanguage(context, needed)) {
                c.downloadLanguage = needed;          // fetched from the catalog when the voice is installed
            } else {
                c.status = BAD;
                c.missingLanguage = needed;
                return c;
            }
        }
        File installed = new File(dataDir, "voices/" + c.dirLang + "/" + c.id);
        if (VoiceCatalog.isVoiceFolderValid(installed)) {
            c.installedVersion = VoiceVersionHelper.getInstalledVersionStringById(context, c.id);
            boolean sameQuality = isPremiumFolder(installed) == premium;
            c.status = sameQuality && c.versionKnown
                    && VoiceVersionHelper.compareVersions(c.versionName, c.installedVersion) == 0 ? SAME : DIFFERENT;
        }
        return c;
    }

    /** Recorded units (units.bin, units.bin.q, units.bin.t) or their audio (audio.opa): a premium voice. */
    static boolean isPremiumFiles(File root) {
        return new File(root, "units.bin").isFile() || new File(root, "units.bin.q").isFile()
                || new File(root, "units.bin.t").isFile() || new File(root, "audio.opa").isFile();
    }

    private static boolean containsIgnoreCase(Set<String> set, String value) {
        for (String item : set) {
            if (item.equalsIgnoreCase(value)) {
                return true;
            }
        }
        return false;
    }

    // Import: putting voices in place

    /** Work counted for the steps of a voice that are not copying: the same as copying this many bytes. */
    private static final long STEP_WEIGHT = 4L * 1024 * 1024;

    /** The pack's own folder of {@code language}, or null. */
    private static File packLanguage(Analysis analysis, String language) {
        File found = null;
        for (Map.Entry<String, File> e : analysis.languages.entrySet()) {
            if (e.getKey().equalsIgnoreCase(language)) {
                found = e.getValue();
            }
        }
        return found;
    }

    private static long quantizedUnitsBytes(Analysis analysis, File root) {
        File q = new File(root, "units.bin.q");
        if (!q.isFile()) {
            return 0;
        }
        ZipIndex.Entry entry = placeholderEntry(analysis.source, q);
        return entry != null ? entry.size : q.length();
    }

    /**
     * Installs the chosen voices (and the language data they need). Returns how many were installed. The
     * percentage follows the bytes taken out of the archive and each voice's preparation; {@code steps} names
     * what is being done. A voice whose language cannot be downloaded is left out, the others go on
     * ({@link Analysis#failedLanguage}); so is a voice that is damaged in the pack ({@link Analysis#failed}).
     */
    static int install(Context context, Analysis analysis, List<Candidate> chosen, AtomicBoolean cancelled,
                       Progress progress, Steps steps) throws IOException {
        File dataDir = VoiceCatalog.getDataDir(context);
        analysis.installed = 0;
        analysis.failed = 0;
        // What has to be done, to show one percentage, and the room it needs.
        long total = 0;
        long room = 0;
        Set<String> plannedLanguages = new HashSet<>();
        for (Candidate c : chosen) {
            long bytes = deferredBytes(analysis, c.root);
            if (c.pack != null) {
                for (File also : c.pack.alsoNeeded(context, analysis.stage)) {
                    bytes += deferredBytes(analysis, also);
                }
            }
            long q = quantizedUnitsBytes(analysis, c.root);
            total += bytes + q + STEP_WEIGHT;
            room += bytes + q * 2;
            String needed = c.fasihArabic ? "Arabic_fasih" : c.language;
            File packLanguage = packLanguage(analysis, needed);
            if (packLanguage != null && !VoiceManagerHelper.isLanguageInstalled(dataDir, needed)
                    && plannedLanguages.add(needed.toLowerCase(Locale.ROOT))) {
                long lang = deferredBytes(analysis, packLanguage);
                total += lang;
                room += lang;
            }
        }
        if (dataDir != null && usableSpace(dataDir) < room + SPACE_MARGIN) {
            throw new PackException(PackException.SPACE, "space");
        }
        Work work = new Work(total, progress);
        try {
            for (int i = 0; i < chosen.size(); i++) {
                if (cancelled != null && cancelled.get()) {
                    break;
                }
                Candidate c = chosen.get(i);
                try {
                if (steps != null) {
                    steps.voice(c, i + 1, chosen.size());
                }
                if (c.pack != null) {
                    materialize(analysis, c.root, cancelled, work);
                    for (File also : c.pack.alsoNeeded(context, analysis.stage)) {
                        if (also.isDirectory()) {
                            materialize(analysis, also, cancelled, work);
                        }
                    }
                    if (cancelled != null && cancelled.get()) {
                        break;
                    }
                    if (c.pack.added() != null ? AddedVoices.installFrom(context, c.root, c.pack.added().key, c.replaces)
                            : c.pack.installFrom(context, c.root)) {
                        analysis.installed++;
                        analysis.lastInstalled = c;
                    } else {
                        analysis.failed++;
                    }
                    work.add(STEP_WEIGHT);
                    continue;
                }
                long voiceBytes = deferredBytes(analysis, c.root);
                long q = quantizedUnitsBytes(analysis, c.root);
                String needed = c.fasihArabic ? "Arabic_fasih" : c.language;
                if (!VoiceManagerHelper.isLanguageInstalled(dataDir, needed)) {
                    File packLanguage = packLanguage(analysis, needed);
                    if (packLanguage != null) {
                        materialize(analysis, packLanguage, cancelled, work);
                        if (cancelled != null && cancelled.get()) {
                            break;
                        }
                        VoiceManagerHelper.replaceDirectoryAtomically(packLanguage, folderIn(new File(dataDir, "languages"), needed));
                        EmojiCleanupHelper.cleanupInjectedFallbackEmojisInDir(dataDir);
                    } else if (!c.downloadLanguage.isEmpty()) {
                        if (steps != null) {
                            steps.language(needed);
                        }
                        if (!VoiceManagerHelper.downloadLanguageIfMissing(context, needed, cancelled)) {
                            if (cancelled != null && cancelled.get()) {
                                break;
                            }
                            analysis.failedLanguage = needed;
                            work.add(voiceBytes + q + STEP_WEIGHT);
                            continue;
                        }
                        if (steps != null) {
                            steps.voice(c, i + 1, chosen.size());
                        }
                    } else {
                        VoiceManagerHelper.ensureBundledLanguageIfMissing(context, dataDir, needed);
                    }
                }
                materialize(analysis, c.root, cancelled, work);
                if (cancelled != null && cancelled.get()) {
                    break;
                }
                if (steps != null) {
                    steps.preparing(c);
                }
                VoiceCatalogData.VoiceSpec spec = specFor(c);
                if (c.meta != null && !c.meta.getParentFile().equals(c.root)) {
                    // the trainer's description goes with the voice, and out again when it is exported
                    copySmallFile(c.meta, new File(c.root, VOICE_META));
                }
                UnitsPackageHelper.adaptExtractedVoicePackage(c.root, spec);
                File target = folderIn(folderIn(new File(dataDir, "voices"), c.dirLang), c.id);
                VoiceManagerHelper.replaceDirectoryAtomically(c.root, target);
                if (!VoiceCatalog.isVoiceFolderValid(target)) {
                    VoiceManagerHelper.deleteRecursive(target);
                    analysis.failed++;
                    work.add(q + STEP_WEIGHT);
                    continue;
                }
                VoiceManagerHelper.prepareBaseAndApplyConsonantRepair(context, target);
                VoiceVersionHelper.saveInstalledVoiceFromSpec(context, spec);
                analysis.installed++;
                analysis.lastInstalled = c;
                work.add(q + STEP_WEIGHT);
                } catch (IOException | RuntimeException e) {
                    if (isNoSpace(e) || e instanceof PackException && ((PackException) e).kind == PackException.SPACE) {
                        throw new PackException(PackException.SPACE, "space");
                    }
                    android.util.Log.w("Fasih.VoicePack", "Voice left out: " + c.id, e);
                    analysis.failed++;              // the other voices go on
                }
            }
        } finally {
            FasihCache.invalidate();
            if (analysis.installed > 0) {
                VoiceManagerHelper.notifyEngineReload(context);     // also when a later voice failed
            }
        }
        return analysis.installed;
    }

    private static void copySmallFile(File from, File to) {
        if (from.length() > 1024 * 1024) {
            return;
        }
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
        } catch (IOException t) {
            android.util.Log.w("Fasih.VoicePackHelper", "The file was not copied", t);
        }
    }

    /** Installs the language data folders of a pack that holds no voices. Returns their names. */
    static List<String> installLanguages(Context context, Analysis analysis) throws IOException {
        File dataDir = VoiceCatalog.getDataDir(context);
        List<String> names = new ArrayList<>();
        try {
            for (Map.Entry<String, File> e : analysis.languages.entrySet()) {
                materialize(analysis, e.getValue(), null, null);
                VoiceManagerHelper.replaceDirectoryAtomically(e.getValue(), folderIn(new File(dataDir, "languages"), e.getKey()));
                names.add(e.getKey());
            }
            if (!names.isEmpty()) {
                EmojiCleanupHelper.cleanupInjectedFallbackEmojisInDir(dataDir);
            }
        } finally {
            FasihCache.invalidate();
        }
        if (!names.isEmpty()) {
            VoiceManagerHelper.notifyEngineReload(context);
        }
        return names;
    }

    private static VoiceCatalogData.VoiceSpec specFor(Candidate c) {
        String languageId = c.arabic ? (c.fasihArabic ? "Arabic_fasih" : c.language) : c.dirLang;
        VoiceCatalogData.VoiceSpec spec = new VoiceCatalogData.VoiceSpec(c.id, c.nameEn, c.nameAr, languageId, c.dirLang,
                VoiceVersionHelper.extractMajorInt(c.versionName), "", null, null, 0L, null, true, c.repair);
        spec.versionName = c.versionName;
        spec.gender = c.gender;
        spec.quality = c.quality;
        spec.bilingual = c.bilingual;
        spec.targetVoiceInfoLang = c.fasihArabic ? "Arabic_fasih" : c.language;
        return spec;
    }

    /** "Name, Quality, Language" for lists and messages, as on the main screen's voice buttons. */
    static String label(Context context, String name, String quality, String languageId) {
        String separator = context.getString(R.string.voice_label_separator);
        StringBuilder sb = new StringBuilder(name);
        String q = qualityLabel(context, quality);
        String l = VoiceCatalog.getLocalizedLanguageName(context, languageId);
        if (!q.isEmpty()) {
            sb.append(separator).append(q);
        }
        if (!TextUtils.isEmpty(l)) {
            sb.append(separator).append(l);
        }
        return sb.toString();
    }

    /**
     * The message after one voice is imported: 'تم استيراد الصوت العربي "زيد" بجودة Premium' in Arabic,
     * 'Arabic voice "Zayd" (Premium) imported' in English; without a known quality, without that part.
     */
    static String importedMessage(Context context, Candidate c) {
        if (c.pack != null && c.pack.added() != null) {
            // under the name it has now: another voice may have had this one
            AddedVoices.Voice here = AddedVoices.get(c.pack.added().key);
            return context.getString(R.string.added_voice_imported, (here != null ? here : c.pack.added()).name);
        }
        if (c.pack != null && !c.pack.isSingleVoice()) {
            return context.getString(R.string.cadence_imported, c.pack.fullName(context));
        }
        String name = baseName(shownName(context, c));
        String q = qualityLabel(context, c.quality);
        String lang = VoiceCatalog.getLocalizedLanguageName(context, c.arabic ? "Arabic" : c.dirLang);
        if (TextUtils.isEmpty(lang)) {
            lang = "";
        }
        String ui = context.getResources().getConfiguration().locale.getLanguage();
        if (c.bilingual) {
            // 'تم استيراد الصوت العربي - الإنجليزي "بسّام" بجودة Premium'
            lang = context.getString(R.string.voice_bilingual_import_lang);
        } else if ("ar".equals(ui)) {
            // the language as an adjective of "الصوت": العربية -> العربي, الفرنسية -> الفرنسي
            if (lang.endsWith("\u0629")) {
                lang = lang.substring(0, lang.length() - 1);
            }
        } else if (!"en".equals(ui) && !"lb".equals(ui) && !lang.isEmpty()) {
            lang = lang.substring(0, 1).toLowerCase(context.getResources().getConfiguration().locale) + lang.substring(1);
        }
        return q.isEmpty() ? context.getString(R.string.voice_imported_message, lang, name)
                : context.getString(R.string.voice_imported_message_quality, lang, name, q);
    }

    /** The name to show for a voice being imported: its Arabic name in an Arabic interface. */
    static String shownName(Context context, Candidate c) {
        return VoiceCatalog.isArabicLocale(context) && !TextUtils.isEmpty(c.nameAr) ? c.nameAr : c.nameEn;
    }

    static String qualityLabel(Context context, String quality) {
        if ("premium".equalsIgnoreCase(quality)) {
            return "Premium";
        }
        if ("compact".equalsIgnoreCase(quality)) {
            return "Compact";
        }
        if (CadenceVoices.isCadenceQuality(quality)) {
            return CadenceVoices.LABEL;
        }
        if (NeuralVoices.PHONON.equalsIgnoreCase(quality)) {
            return NeuralVoices.PHONON;
        }
        if (NeuralVoices.TINY.equalsIgnoreCase(quality)) {
            return NeuralVoices.TINY;
        }
        if (NeuralVoices.QUALITY.equalsIgnoreCase(quality)) {
            return NeuralVoices.qualityWord(context);
        }
        return "";
    }
}
