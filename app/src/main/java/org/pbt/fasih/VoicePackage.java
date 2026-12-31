package org.pbt.fasih;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Voices that come together, outside the speech engine's own folders: Cadence (Arabic and English) and the neural
 * voices. One object for each, so the voice list, the package screen, exports, backups and imports treat them alike.
 * Khaled and Linda are packages of one voice: the lists show them as ordinary voices ({@link #isSingleVoice}).
 */
abstract class VoicePackage {
    /** A voice of the package, as its screen shows it. */
    static final class Member {
        final String id;
        final String name;
        final boolean female;
        final boolean arabic;
        /** The country of its accent, or that it is a character's voice; else "". */
        final String place;
        /** All that its row says, when that is more than the name, whose voice it is and the place; else null. */
        final String label;

        Member(String id, String name, boolean female, boolean arabic) {
            this(id, name, female, arabic, "");
        }

        Member(String id, String name, boolean female, boolean arabic, String place) {
            this(id, name, female, arabic, place, null);
        }

        Member(String id, String name, boolean female, boolean arabic, String place, String label) {
            this.label = label;
            this.place = place;
            this.id = id;
            this.name = name;
            this.female = female;
            this.arabic = arabic;
        }
    }

    /** The progress of a package's download and its end, on the main thread; {@code failure} is 0 when cancelled. */
    interface Listener {
        void onProgress(String packageId, int percent);

        void onFinished(String packageId, boolean installed, int failure);

        /** Whether this screen tells about the package: the end of a download no screen told is kept for one that does. */
        default boolean follows(String packageId) {
            return false;
        }
    }

    /** Downloads that ended while no screen of theirs was in front: 0, or why they failed (main thread only). */
    private static final java.util.Map<String, Integer> UNTOLD = new java.util.LinkedHashMap<>();

    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile List<VoicePackage> ALL = make();

    /** To be called when {@link PublishedVoices} changed the catalogues. */
    static void rebuild() {
        ALL = make();
    }

    /** Two objects of one package are the same: the list may have been made again since a screen took one. */
    @Override
    public final boolean equals(Object other) {
        return other instanceof VoicePackage && ((VoicePackage) other).id().equals(id());
    }

    @Override
    public final int hashCode() {
        return id().hashCode();
    }

    private static List<VoicePackage> make() {
        List<VoicePackage> all = new ArrayList<>(Arrays.asList(
                new Neural(NeuralPackage.MIXER), new Cadence(CadencePackage.ARABIC), new Cadence(CadencePackage.ENGLISH),
                new Neural(NeuralPackage.KHALED), new Neural(NeuralPackage.LINDA)));
        for (String key : NeuralCatalog.PACKS.keySet()) {
            if (!key.equals(NeuralPackage.MIXER)) {
                all.add(new Neural(key));
            }
        }
        for (String code : PhononCatalog.PACKS.keySet()) {
            all.add(new Neural(NeuralPackage.phononPack(code)));
        }
        for (TinyCatalog.Group g : TinyCatalog.GROUPS) {
            all.add(new Neural(g));
        }
        return Collections.unmodifiableList(all);
    }

    static void addListener(Listener listener) {
        LISTENERS.addIfAbsent(listener);
        for (String id : new ArrayList<>(UNTOLD.keySet())) {
            if (listener.follows(id)) {
                int failure = UNTOLD.remove(id);
                listener.onFinished(id, failure == 0, failure);
            }
        }
    }

    static void removeListener(Listener listener) {
        LISTENERS.remove(listener);
    }

    static void notifyProgress(final String packageId, final int percent) {
        MAIN.post(() -> {
            PackageDownloadService.onProgress(packageId, percent);
            for (Listener l : LISTENERS) {
                l.onProgress(packageId, percent);
            }
        });
    }

    static void notifyFinished(final String packageId, final boolean installed, final int failure) {
        MAIN.post(() -> {
            boolean told = PackageDownloadService.onFinished(packageId, installed, failure);
            UNTOLD.remove(packageId);
            for (Listener l : LISTENERS) {
                told |= l.follows(packageId);
                l.onFinished(packageId, installed, failure);
            }
            if (!told && (installed || failure != 0)) {
                UNTOLD.put(packageId, installed ? 0 : failure);
            }
        });
    }

    static List<VoicePackage> all() {
        return ALL;
    }

    /** The package with this id ("cadence-ar", "neural-mixer"), or null. */
    static VoicePackage of(String id) {
        for (VoicePackage p : ALL) {
            if (p.id().equalsIgnoreCase(id)) {
                return p;
            }
        }
        if (id != null && id.startsWith(ADDED)) {
            AddedVoices.Voice v = AddedVoices.get(id.substring(ADDED.length()));
            return v == null ? null : new Added(v);
        }
        return null;
    }

    private static final String ADDED = "added-";

    /** A Phonon voice that the person added, as an item to export and to import. */
    static VoicePackage ofAdded(AddedVoices.Voice voice) {
        return new Added(voice);
    }

    /** The voice the person added that this item is, or null for a package. */
    AddedVoices.Voice added() {
        return null;
    }

    static boolean isId(String id) {
        return of(id) != null;
    }

    /** The package that the voice {@code name} came with, or null for one that is no part of a package. */
    static VoicePackage ofVoice(String name) {
        CadenceVoices.Spec cadence = CadenceVoices.find(name);
        if (cadence != null) {
            return of(CadencePackage.id(cadence.language));
        }
        NeuralVoices.Spec neural = NeuralVoices.find(name);
        if (neural != null) {
            for (VoicePackage p : ALL) {
                if (p.holds(neural.pack)) {
                    return p.isSingleVoice() ? null : p;
                }
            }
        }
        return null;
    }

    /** The few words that tell its voices from others in a list: "Phonon", "Cadence", "Mixer TTS", "Tiny Voca". */
    String shortName(Context context) {
        return fullName(context);
    }

    /** Whether the voice file {@code file} is one of its own. */
    boolean holds(String file) {
        return false;
    }

    /** The packages shown as rows of their own in the voice list of {@code languageId}. */
    static List<VoicePackage> rowsOf(String languageId) {
        List<VoicePackage> out = new ArrayList<>();
        for (VoicePackage p : ALL) {
            if (!p.isSingleVoice() && p.language().equalsIgnoreCase(languageId) && p.isSupported()) {
                if (!p.isWithdrawn()) {
                    out.add(p);
                }
            }
        }
        List<Integer> orders = new ArrayList<>();
        for (VoicePackage p : out) {
            orders.add(p.order());
        }
        return PublishedVoices.inOrder(out, orders);
    }

    /** True for a package that the online catalogue no longer offers and that is not on this phone. */
    boolean isWithdrawn() {
        return false;
    }

    /** Its place in the list by the online catalogue, or -1. */
    int order() {
        return -1;
    }

    /** What its row says of it: downloading, downloaded, downloaded with an update waiting, or not downloaded. */
    final String state(Context context) {
        return isDownloading() ? context.getString(R.string.cadence_row_downloading, progress())
                : hasUpdate(context) ? context.getString(R.string.package_state_update)
                : context.getString(isInstalled(context) ? R.string.cadence_state_downloaded : R.string.cadence_state_not_downloaded);
    }

    /** The installed package as an item of the export, backup and pack lists. */
    VoiceCatalog.InstalledVoice asItem(Context context) {
        String name = fullName(context);
        return new VoiceCatalog.InstalledVoice(id(), id(), language(), isArabic(), name, name, id());
    }

    boolean isArabic() {
        return "Arabic".equals(language());
    }

    abstract String id();

    /** Its language in the voice manager: "Arabic", "English". */
    abstract String language();

    abstract String name(Context context);

    /** Its name where nothing around it says what it is: a message, a list of packages of every kind. */
    String fullName(Context context) {
        return name(context);
    }

    /** What is asked before it is deleted; it names the voices the person added that need it. */
    final String deleteQuestion(Context context) {
        String question = context.getString(R.string.cadence_delete_message, fullName(context));
        List<String> names = new ArrayList<>();
        for (NeuralVoices.Spec s : AddedVoices.specs()) {
            if (NeuralPackage.id(s.pack).equals(id())) {
                names.add(s.nameEn);
            }
        }
        return names.isEmpty() ? question : question + "\n" + context.getString(R.string.added_voice_package_stops,
                android.text.TextUtils.join(context.getString(R.string.voice_label_separator), names));
    }

    /** Whether it is one of the Tiny Voca packages, which have a screen of their own in the lists. */
    boolean isTiny() {
        return false;
    }

    abstract String description(Context context);

    /** Its name as a file. */
    abstract String fileName();

    /** "neural" for the neural voices, else "". */
    abstract String quality();

    abstract boolean isSingleVoice();

    abstract boolean isSupported();

    abstract boolean isInstalled(Context context);

    /** True when it is on the phone and the online catalogue has a newer file of it. */
    boolean hasUpdate(Context context) {
        return false;
    }

    abstract long totalSize(Context context);

    abstract boolean isDownloading();

    abstract int progress();

    abstract void download(Context context);

    abstract void cancel();

    abstract boolean delete(Context context);

    abstract List<Member> members(Context context);

    /** A sample inside the app, or null. */
    abstract String sampleAsset(String voiceId);

    abstract String sampleUrl(Context context, String voiceId);

    /** Its folder inside an export or a backup; the first of them when it has several. */
    abstract String exportPath();

    /** {folder in the archive, folder on the phone}. */
    abstract List<String[]> exportParts(Context context);

    /** The other folders of the archive that installing it needs. */
    List<File> alsoNeeded(Context context, File stage) {
        return Collections.emptyList();
    }

    /** Installs it from its folder in an unpacked archive. */
    abstract boolean installFrom(Context context, File root);

    private static final class Cadence extends VoicePackage {
        private final String language;

        Cadence(String language) {
            this.language = language;
        }

        @Override
        String id() {
            return CadencePackage.id(language);
        }

        @Override
        String language() {
            return language;
        }

        @Override
        String name(Context context) {
            return context.getString(isArabic() ? R.string.cadence_package_name_ar : R.string.cadence_package_name_en);
        }

        @Override
        String description(Context context) {
            return context.getString(isArabic() ? R.string.cadence_description_ar : R.string.cadence_description_en,
                    context.getString(R.string.cadence_team));
        }

        @Override
        String shortName(Context context) {
            return CadenceVoices.LABEL;
        }

        @Override
        String fileName() {
            // "Cadence Arabic", "Cadence English": the engine, then the language, in every interface language
            return "Cadence " + language;
        }

        @Override
        String quality() {
            return "";
        }

        @Override
        boolean isSingleVoice() {
            return false;
        }

        @Override
        boolean isSupported() {
            return CadenceVoices.offersPackage(language);
        }

        @Override
        boolean isInstalled(Context context) {
            return CadencePackage.isInstalled(context, language);
        }

        @Override
        long totalSize(Context context) {
            return CadencePackage.totalSize(context, language);
        }

        @Override
        boolean isDownloading() {
            return CadencePackage.isDownloading(language);
        }

        @Override
        int progress() {
            return CadencePackage.progress(language);
        }

        @Override
        void download(Context context) {
            CadencePackage.download(context, language);
        }

        @Override
        void cancel() {
            CadencePackage.cancel(language);
        }

        @Override
        boolean delete(Context context) {
            return CadencePackage.delete(context, language);
        }

        @Override
        List<Member> members(Context context) {
            List<Member> out = new ArrayList<>();
            for (CadenceVoices.Spec s : CadenceVoices.voicesOf(language)) {
                out.add(new Member(s.id, CadenceVoices.baseName(CadenceVoices.displayName(context, s)),
                        "female".equals(s.gender), s.isArabic()));
            }
            return out;
        }

        @Override
        String sampleAsset(String voiceId) {
            return CadencePackage.sampleAsset(voiceId);
        }

        @Override
        String sampleUrl(Context context, String voiceId) {
            return CadencePackage.sampleUrl(context, voiceId);
        }

        @Override
        String exportPath() {
            return CadencePackage.exportPath(language);
        }

        @Override
        List<String[]> exportParts(Context context) {
            return Collections.singletonList(new String[]{exportPath(),
                    CadencePackage.installedDir(context, language).getAbsolutePath()});
        }

        @Override
        boolean installFrom(Context context, File root) {
            return CadencePackage.installFrom(context, language, root);
        }
    }

    private static final class Added extends VoicePackage {
        private final AddedVoices.Voice voice;

        Added(AddedVoices.Voice voice) {
            this.voice = voice;
        }

        @Override
        AddedVoices.Voice added() {
            return voice;
        }

        @Override
        String id() {
            return ADDED + voice.key;
        }

        /** The first of its languages; the lists name them all. */
        @Override
        String language() {
            return PhononCatalog.PACKS.get(voice.languages.get(0)).language;
        }

        @Override
        String name(Context context) {
            return voice.name;
        }

        @Override
        String fullName(Context context) {
            String separator = context.getString(R.string.voice_label_separator);
            return voice.name + separator + NeuralVoices.PHONON + separator + voice.languageNames(context);
        }

        @Override
        String description(Context context) {
            return "";
        }

        @Override
        String fileName() {
            return voice.name + " " + NeuralVoices.PHONON;
        }

        @Override
        String quality() {
            return NeuralVoices.PHONON;
        }

        @Override
        boolean isSingleVoice() {
            return true;
        }

        @Override
        boolean isSupported() {
            return NeuralEngine.isSupported();
        }

        @Override
        boolean isInstalled(Context context) {
            return AddedVoices.get(voice.key) != null;
        }

        @Override
        long totalSize(Context context) {
            return 0;
        }

        @Override
        boolean isDownloading() {
            return false;
        }

        @Override
        int progress() {
            return 0;
        }

        @Override
        void download(Context context) {
        }

        @Override
        void cancel() {
        }

        @Override
        boolean delete(Context context) {
            return AddedVoices.delete(context, voice.key);
        }

        @Override
        List<Member> members(Context context) {
            return Collections.singletonList(new Member(voice.id(voice.languages.get(0)), voice.name, voice.female, isArabic()));
        }

        @Override
        String sampleAsset(String voiceId) {
            return null;
        }

        @Override
        String sampleUrl(Context context, String voiceId) {
            return null;
        }

        @Override
        String exportPath() {
            return AddedVoices.exportPath(voice.key);
        }

        @Override
        List<String[]> exportParts(Context context) {
            return Collections.singletonList(new String[]{exportPath(), AddedVoices.folder(context, voice.key).getAbsolutePath()});
        }

        @Override
        boolean installFrom(Context context, File root) {
            return AddedVoices.installFrom(context, root, voice.key, null);
        }
    }

    private static final class Neural extends VoicePackage {
        private final String pack;

        private final PhononCatalog.Pack phonon;
        private final TinyCatalog.Group tiny;
        /** Its voice files: one, or several for some of the Tiny Voca packages, whose own name {@code pack} then is. */
        private final List<String> files;

        Neural(String pack) {
            this.pack = pack;
            tiny = null;
            phonon = NeuralPackage.phonon(pack);
            files = Collections.singletonList(pack);
        }

        Neural(TinyCatalog.Group group) {
            tiny = group;
            phonon = null;
            files = new ArrayList<>();
            for (TinyCatalog.Pack p : group.packs) {
                files.add(NeuralPackage.tinyPack(p.key));
            }
            pack = files.size() == 1 ? files.get(0)
                    : NeuralPackage.tinyPack(group.language.toLowerCase(java.util.Locale.ROOT) + (group.kind.isEmpty() ? "" : "-" + group.kind));
        }

        @Override
        boolean isTiny() {
            return tiny != null;
        }

        @Override
        boolean holds(String file) {
            return files.contains(file);
        }

        @Override
        String shortName(Context context) {
            return tiny != null ? NeuralVoices.TINY : phonon != null ? NeuralVoices.PHONON
                    : NeuralPackage.MIXER.equals(pack) ? "Mixer TTS" : name(context);
        }

        @Override
        String fullName(Context context) {
            if (isSingleVoice()) {
                return VoicePackHelper.listName(context, name(context)) + context.getString(R.string.voice_label_separator)
                        + VoiceCatalog.getLocalizedLanguageName(context, language());
            }
            return tiny != null ? context.getString(R.string.tiny_full_name, name(context)) : name(context);
        }

        @Override
        String id() {
            return NeuralPackage.id(pack);
        }

        @Override
        String language() {
            return tiny != null ? tiny.language : phonon != null ? phonon.language : own() != null ? own().language
                    : NeuralPackage.LINDA.equals(pack) ? "English" : "Arabic";
        }

        @Override
        boolean isWithdrawn() {
            Context context = FasihCache.app();
            return edit().hidden && context != null && !isInstalled(context) && !isDownloading();
        }

        @Override
        int order() {
            return edit().order;
        }

        /** What the online catalogue says of a neural package it added, else null. */
        private NeuralCatalog.Pack own() {
            return phonon != null || tiny != null ? null : NeuralCatalog.of(pack);
        }

        private PublishedVoices.Edit edit() {
            return PublishedVoices.ofPackage(pack);
        }

        @Override
        String name(Context context) {
            String own = isSingleVoice() ? "" : edit().words.name(context);
            if (!own.isEmpty()) {
                return own;
            }
            if (tiny != null) {
                return TinyWords.name(context, tiny);
            }
            if (phonon != null) {
                return PhononText.name(context, phonon);
            }
            return isSingleVoice() ? NeuralVoices.displayName(context, NeuralVoices.voicesOf(pack).get(0))
                    : own() != null && !NeuralPackage.MIXER.equals(pack) ? own().more.words.name(context) : context.getString(R.string.neural_mixer_name);
        }

        @Override
        String description(Context context) {
            String own = edit().words.description(context);
            return !own.isEmpty() ? own : tiny != null ? TinyWords.description(context, tiny) : phonon != null ? PhononText.description(context, phonon)
                    : own() != null && !own().more.words.description(context).isEmpty() ? own().more.words.description(context)
                    : own() != null && !NeuralPackage.MIXER.equals(pack) ? "" : context.getString(R.string.neural_mixer_description);
        }

        @Override
        String fileName() {
            if (tiny != null) {
                return "Tiny Voca " + tiny.language + (tiny.kind.isEmpty() ? "" : " " + tiny.kind);
            }
            if (phonon != null) {
                return "Phonon " + phonon.language;
            }
            return isSingleVoice() ? NeuralVoices.voicesOf(pack).get(0).nameEn + " Neural"
                    : NeuralPackage.MIXER.equals(pack) ? "Mixer TTS" : "Neural " + pack;
        }

        @Override
        String quality() {
            return NeuralVoices.QUALITY;
        }

        @Override
        boolean isSingleVoice() {
            return phonon == null && tiny == null && !NeuralPackage.MIXER.equals(pack)
                    && (own() == null || own().voices.size() == 1);
        }

        @Override
        boolean isSupported() {
            return NeuralEngine.isSupported();
        }

        @Override
        boolean isInstalled(Context context) {
            for (String file : files) {
                if (!NeuralPackage.isInstalled(context, file)) {
                    return false;
                }
            }
            return true;
        }

        @Override
        boolean hasUpdate(Context context) {
            boolean newer = false;
            for (String file : files) {
                newer |= NeuralPackage.hasUpdate(context, file);
            }
            return newer && isInstalled(context);
        }

        @Override
        long totalSize(Context context) {
            long size = 0;
            for (String file : files) {
                size += NeuralPackage.totalSize(context, file);
            }
            return size;
        }

        @Override
        boolean isDownloading() {
            return NeuralPackage.isDownloading(pack);
        }

        @Override
        int progress() {
            return NeuralPackage.progress(pack);
        }

        @Override
        void download(Context context) {
            NeuralPackage.download(context, pack, files);
        }

        @Override
        void cancel() {
            NeuralPackage.cancel(pack);
        }

        @Override
        boolean delete(Context context) {
            NeuralPackage.cancel(pack);
            boolean ok = true;
            for (String file : files) {
                ok &= NeuralPackage.delete(context, file);
            }
            return ok;
        }

        @Override
        List<Member> members(Context context) {
            List<Member> out = new ArrayList<>();
            // the voices the person added to it, before its own
            for (NeuralVoices.Spec s : phonon != null ? AddedVoices.specs() : Collections.<NeuralVoices.Spec>emptyList()) {
                if (s.phonon.code.equals(phonon.code)) {
                    out.add(new Member(s.id, s.nameEn, s.female, s.arabic, context.getString(R.string.added_voice_mark)));
                }
            }
            List<Member> own = new ArrayList<>();
            List<Integer> orders = new ArrayList<>();
            for (String file : files) {
                for (NeuralVoices.Spec s : NeuralVoices.voicesOf(file)) {
                    PublishedVoices.Edit edit = PublishedVoices.ofVoice(s.id);
                    if (edit.hidden && !NeuralVoices.isReady(context, s)) {
                        continue;
                    }
                    own.add(new Member(s.id, NeuralVoices.baseName(context, s), s.female, s.arabic || s.ownRules(),
                            NeuralVoices.placeName(context, s), s.tiny != null ? NeuralVoices.tinyLabel(context, s, false) : null));
                    orders.add(edit.order);
                }
            }
            out.addAll(PublishedVoices.inOrder(own, orders));
            return out;
        }

        @Override
        String sampleAsset(String voiceId) {
            NeuralVoices.Spec s = NeuralVoices.find(voiceId);
            return s == null || PublishedVoices.ofVoice(s.id).sampleUrl != null || phonon != null || tiny != null || isSingleVoice() ? null : NeuralPackage.sampleAsset(s.sample);
        }

        @Override
        String sampleUrl(Context context, String voiceId) {
            NeuralVoices.Spec s = NeuralVoices.find(voiceId);
            if (s != null && s.added != null) {
                File sample = AddedVoices.sample(context, s.added.key, s.phonon.code);
                return sample == null ? null : sample.getAbsolutePath();
            }
            return s == null ? null : NeuralVoices.sampleUrl(s);
        }

        @Override
        String exportPath() {
            return NeuralPackage.exportPath(files.get(0));
        }

        @Override
        List<String[]> exportParts(Context context) {
            List<String[]> parts = new ArrayList<>();
            for (String file : files) {
                parts.addAll(NeuralPackage.exportParts(context, file));
            }
            return parts;
        }

        @Override
        List<File> alsoNeeded(Context context, File stage) {
            List<File> more = new ArrayList<>();
            File vocoder = NeuralPackage.vocoderRoot(context, files.get(0), stage);
            if (vocoder != null) {
                more.add(vocoder);
            }
            for (String file : files.subList(1, files.size())) {
                more.add(new File(stage, NeuralPackage.exportPath(file)));
            }
            return more;
        }

        @Override
        boolean installFrom(Context context, File root) {
            if (NeuralPackage.isDownloading(pack)) {
                return false;
            }
            for (String file : files) {
                if (!NeuralPackage.installFrom(context, file, new File(root.getParentFile(), new File(NeuralPackage.exportPath(file)).getName()))) {
                    return false;
                }
            }
            return true;
        }
    }
}
