package org.pbt.fasih;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.preference.PreferenceManager;
import android.text.TextUtils;
import android.util.Log;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * The neural voices: Khaled, the four of Mixer TTS, Linda for English, and the Phonon voices in fifteen languages
 * ({@link PhononCatalog}), and the Tiny Voca voices in twenty ({@link TinyCatalog}). They get the text as Fasih prepared it for
 * any voice, cut at its marks, and are spoken by {@link NeuralEngine}; {@link NeuralPackage} has their files.
 */
final class NeuralVoices {
    private static final String TAG = "NeuralVoices";
    static final String QUALITY = "neural";
    /** The word after the names of the Phonon voices, the same in every interface language. */
    static final String PHONON = "Phonon";
    /** The same for the Tiny Voca voices. */
    static final String TINY = "Tiny Voca";
    private static final int RATE = 24000;                 // Fasih's own voices': no change of rate between two voices

    static final class Spec {
        final String id;
        final String pack;
        final int speaker;
        final String nameEn;
        final String nameAr;
        final boolean female;
        final boolean arabic;
        final String sample;
        /** The Phonon language this voice is of, or null for the other neural voices. */
        final PhononCatalog.Pack phonon;
        /** The Tiny Voca model this voice is of, or null for the other neural voices, and what its author calls it. */
        final TinyCatalog.Pack tiny;
        final String style;
        /** The voice the person added, which this is in one of its languages; null for Fasih's own. */
        final AddedVoices.Voice added;
        /** The country of its accent ("US", "GB", "ES", "MX"), "*" for the voice of a story's character, else "". */
        final String place;
        private final String systemName;
        /**
         * Measured: this speaker has never learnt a comma or a question mark, and says a sound at them ("Khaledz," for
         * خالد،), over 100 ms long where the others have none; after a full stop he ends well.
         */
        final boolean endsOnlyWithFullStop;
        /**
         * Its speed against the engine's own voices at the same setting, as for the Cadence voices: measured on eight
         * sentences at three speeds, Khaled took 1.16 times as long as Samar, Jamal, Khaled and Murad, Nawwar 1.22 and
         * Ruqayya 1.2 times; Qais, Zaynab and Linda (whose file has its own) are level with them.
         */
        final float speed;

        Spec(String id, String pack, int speaker, String nameEn, String nameAr, boolean female, boolean arabic) {
            this(id, pack, speaker, nameEn, nameAr, female, arabic, false, 1f);
        }

        Spec(String id, String pack, int speaker, String nameEn, String nameAr, boolean female, boolean arabic,
                boolean endsOnlyWithFullStop, float speed) {
            this.speed = speed;
            this.endsOnlyWithFullStop = endsOnlyWithFullStop;
            this.id = id;
            this.pack = pack;
            this.speaker = speaker;
            this.nameEn = nameEn;
            this.nameAr = nameAr;
            this.female = female;
            this.arabic = arabic;
            this.sample = nameEn + ".mp3";
            this.phonon = null;
            this.tiny = null;
            this.added = null;
            this.style = "";
            this.place = "";
            this.systemName = nameEn + " (Neural)";
        }

        /** A neural voice that the online catalogue added. */
        Spec(NeuralCatalog.Pack p, NeuralCatalog.Voice v) {
            speed = v.speed;
            endsOnlyWithFullStop = v.endsOnlyWithFullStop;
            id = v.id + "-Neural";
            pack = p.key;
            speaker = v.speaker;
            nameEn = v.nameEn;
            nameAr = v.nameAr;
            female = v.female;
            arabic = "Arabic".equals(p.language);
            sample = v.id + ".mp3";
            phonon = null;
            tiny = null;
            added = null;
            style = "";
            place = "";
            systemName = nameEn + " (Neural)";
        }

        /** A Phonon voice: a line of {@link PhononCatalog#voices}. */
        Spec(PhononCatalog.Pack phonon, int speaker, String[] line) {
            this.phonon = phonon;
            this.speaker = speaker;
            pack = NeuralPackage.phononPack(phonon.code);
            id = line[1] + "-" + PHONON;
            sample = line[1] + ".mp3";
            nameEn = line[2];
            nameAr = line[3];
            female = "f".equals(line[4]);
            place = line[5];
            speed = Float.parseFloat(line[6]);
            arabic = "Arabic".equals(phonon.language);
            endsOnlyWithFullStop = false;
            systemName = nameEn + " (" + PHONON + ")";
            tiny = null;
            added = null;
            style = "";
        }

        /** A Phonon voice that the person added, in one of its languages. */
        Spec(AddedVoices.Voice voice, PhononCatalog.Pack phonon) {
            this.phonon = phonon;
            added = voice;
            speaker = -1;
            pack = NeuralPackage.phononPack(phonon.code);
            id = voice.id(phonon.code);
            sample = "";
            nameEn = voice.name;
            nameAr = voice.name;
            female = voice.female;
            place = "";
            speed = voice.speed(phonon.code);
            arabic = "Arabic".equals(phonon.language);
            endsOnlyWithFullStop = false;
            systemName = addedSystemName(voice.name, phonon);
            tiny = null;
            style = "";
        }

        /** A Tiny Voca voice: its measured speed is in its file. */
        Spec(TinyCatalog.Pack tiny, TinyCatalog.Voice v) {
            this.tiny = tiny;
            phonon = null;
            added = null;
            speaker = v.speaker;
            pack = NeuralPackage.tinyPack(tiny.key);
            id = v.code + "-TinyVoca";
            sample = v.code + ".mp3";
            nameEn = v.code;
            nameAr = v.code;
            female = "f".equals(v.gender);
            style = v.style;
            place = "";
            speed = 1f;
            arabic = "Arabic".equals(tiny.language);
            endsOnlyWithFullStop = false;
            systemName = nameEn + " (" + TINY + ")";
        }

        /** Persian, Urdu and Kurdish: they can be the main voice too, and read by their own rules, not those of Arabic. */
        boolean ownRules() {
            return tiny != null && ("Persian".equals(tiny.language) || "Urdu".equals(tiny.language) || tiny.language.startsWith("Kurdish-"));
        }

        String language() {
            return tiny != null ? tiny.language : phonon != null ? phonon.language : arabic ? "Arabic" : "English";
        }

        /** Its accent: its country's code, or "" when its language says it all. */
        String country() {
            return "*".equals(place) ? "" : place;
        }

        /** The name in Android's voice list and in requests, the same in every interface language. */
        String systemName() {
            return systemName;
        }
    }

    private static final List<Spec> FASIH = Arrays.asList(
            new Spec("Khaled-Neural", NeuralPackage.KHALED, 0, "Khaled", "خالد", false, true, false, 1.16f),
            new Spec("Nawwar-Neural", NeuralPackage.MIXER, 0, "Nawwar", "نَوّار", false, true, true, 1.22f),
            new Spec("Qais-Neural", NeuralPackage.MIXER, 1, "Qais", "قَيس", false, true),
            new Spec("Ruqayya-Neural", NeuralPackage.MIXER, 2, "Ruqayya", "رُقَيَّة", true, true, false, 1.2f),
            new Spec("Zaynab-Neural", NeuralPackage.MIXER, 3, "Zaynab", "زَيْنَب", true, true),
            new Spec("Linda-Neural", NeuralPackage.LINDA, 0, "Linda", "Linda", true, false));

    /** All of them, by the names they are known by and by their packages; another one when the online catalogue brought more. */
    private static final class Index {
        final List<Spec> specs;
        final Map<String, Spec> byName = new HashMap<>();
        final Map<String, List<Spec>> byPack = new HashMap<>();

        Index() {
        List<Spec> all = new ArrayList<>(FASIH);
        for (NeuralCatalog.Pack p : NeuralCatalog.PACKS.values()) {
            for (NeuralCatalog.Voice v : p.voices) {
                all.add(new Spec(p, v));
            }
        }
        Map<String, Integer> count = new HashMap<>();
        Map<String, PhononCatalog.Pack> phonon = PhononCatalog.PACKS;
        for (String[] line : PhononCatalog.voices()) {
            Integer speaker = count.get(line[0]);
            count.put(line[0], speaker == null ? 1 : speaker + 1);
            all.add(new Spec(phonon.get(line[0]), speaker == null ? 0 : speaker, line));
        }
        for (TinyCatalog.Pack p : TinyCatalog.PACKS.values()) {
            for (TinyCatalog.Voice v : p.voices) {
                all.add(new Spec(p, v));
            }
        }
        specs = Collections.unmodifiableList(all);
        for (Spec s : all) {
            byName.put(s.id.toLowerCase(Locale.ROOT), s);
            byName.put(s.systemName().toLowerCase(Locale.ROOT), s);
            List<Spec> pack = byPack.get(s.pack);
            if (pack == null) {
                byPack.put(s.pack, pack = new ArrayList<>());
            }
            pack.add(s);
        }
        }
    }

    private static volatile Index index = new Index();

    /** To be called when {@link PublishedVoices} changed the catalogues. */
    static void rebuild() {
        index = new Index();
        withNeural = null;
    }

    static List<Spec> specs() {
        return index.specs;
    }

    private NeuralVoices() {
    }

    // Who they are

    /** The voice of this id or system name, or null. */
    static Spec find(String name) {
        if (name == null) {
            return null;
        }
        String n = name.trim().toLowerCase(Locale.ROOT);
        Spec s = index.byName.get(n);
        return s != null ? s : AddedVoices.find(n);
    }

    /** "Sara (Phonon, English)": it may be there in several languages, and each needs a name of its own. */
    static String addedSystemName(String name, PhononCatalog.Pack language) {
        return name + " (" + PHONON + ", " + language.language + ")";
    }

    static boolean isNeural(String name) {
        return find(name) != null;
    }

    static boolean isNeural(VoiceCatalogData.VoiceSpec spec) {
        return spec != null && isNeural(spec.id);
    }

    /** True for a voice the speech engine does not know: a neural or a Cadence one. */
    static boolean isOutsideEngine(String name) {
        return CadenceVoices.isCadence(name) || isNeural(name);
    }

    static boolean isPhonon(String name) {
        Spec s = find(name);
        return s != null && s.phonon != null;
    }

    /** The names of signs and emoji that an installed voice of the language {@code code} has in its file, or null. */
    static String signs(Context context, String code) {
        String looked = "";
        for (Spec s : specs()) {
            if (s.tiny != null && !s.pack.equals(looked) && code.equals(SymbolNames.code(s.language())) && isReady(context, s)) {
                looked = s.pack;
                try {
                    String signs = TinyVoice.signs(NeuralPackage.voiceFile(context, s.pack));
                    if (signs != null) {
                        return signs;
                    }
                } catch (java.io.IOException e) {
                    Log.w(TAG, "No names of signs in " + s.pack, e);
                }
            }
        }
        return null;
    }

    static boolean isTiny(String name) {
        Spec s = find(name);
        return s != null && s.tiny != null;
    }

    /** True for a voice of a language written in Arabic letters that is not Arabic, and reads them itself. */
    static boolean hasOwnRules(String name) {
        Spec s = find(name);
        return s != null && s.ownRules();
    }

    static List<Spec> voicesOf(String pack) {
        List<Spec> voices = index.byPack.get(pack);
        return voices != null ? Collections.unmodifiableList(voices) : Collections.<Spec>emptyList();
    }

    /** The voice of a package that has only one, else null. */
    static String singleVoiceId(String pack) {
        List<Spec> voices = voicesOf(pack);
        return voices.size() == 1 ? voices.get(0).id : null;
    }

    /** "ar3، إخباري، Tiny Voca": the voice's name, its style, that it reads English too, and the engine. */
    static String tinyLabel(Context context, Spec s, boolean engine) {
        String separator = context.getString(R.string.voice_label_separator);
        StringBuilder b = new StringBuilder(baseName(context, s));
        for (String part : new String[]{TinyWords.style(context, s.style),
                readsEnglish(context, s) ? context.getString(R.string.voice_bilingual_badge) : "", engine ? TINY : ""}) {
            if (!part.isEmpty()) {
                b.append(separator).append(part);
            }
        }
        return b.toString();
    }

    /** Where its sample is, unless the app has it. */
    static String sampleUrl(Spec s) {
        String own = PublishedVoices.ofVoice(s.id).sampleUrl;
        return own != null ? own : NeuralPackage.sampleUrl(s.pack, s.sample);
    }

    static String baseName(Context context, Spec s) {
        String own = PublishedVoices.ofVoice(s.id).words.name(context);
        return !own.isEmpty() ? own : VoiceCatalog.isArabicLocale(context) ? s.nameAr : s.nameEn;
    }

    /** "خالد (عَصَبِيّ)", "Khaled (Neural)", "زَيْنَب (Phonon)": as the others have Compact or Premium. */
    static String displayName(Context context, Spec s) {
        return baseName(context, s) + " (" + qualityWord(context, s) + ")";
    }

    static String qualityWord(Context context, Spec s) {
        return s.tiny != null ? TINY : s.phonon != null ? PHONON : qualityWord(context);
    }

    /** "المملكة المتحدة" for a voice with that accent, "Character voice" for a story's character, else "". */
    static String placeName(Context context, Spec s) {
        if ("*".equals(s.place)) {
            return context.getString(R.string.phonon_character);
        }
        return s.place.isEmpty() ? "" : new Locale("", s.place).getDisplayCountry(UnitsPackageHelper.getAppLocale(context));
    }

    /** The voice's locale for Android's voice list: English of its own country, or null when its language says it all. */
    static Locale localeOf(String name) {
        Spec s = find(name);
        Locale l = s == null || s.country().isEmpty() ? null : UnitsPackageHelper.localeForLanguage(s.language());
        return l == null ? null : new Locale(l.getLanguage(), s.country());
    }

    private static volatile String lastWord = "Neural";

    static String qualityWord(Context context) {
        String word = context.getString(R.string.voice_quality_neural);
        lastWord = word;
        return word;
    }

    /** {@code name} without "(Neural)", "(Phonon)" or "(Tiny Voca)", in the interface language or in English. */
    static String withoutQuality(String name) {
        for (String word : new String[]{lastWord, "Neural", PHONON, TINY}) {
            String end = "(" + word + ")";
            if (name.endsWith(end)) {
                return name.substring(0, name.length() - end.length()).trim();
            }
        }
        return name;
    }

    /** Whether what the voice needs is on the phone. */
    static boolean isReady(Context context, Spec s) {
        return NeuralPackage.isInstalled(context, s.pack) && (s.added == null ? isInFile(context, s) : NeuralPackage.hasMatrix(context, s.phonon.code));
    }

    /** False for a voice that was added to its package online while the phone still has the package's older file. */
    private static boolean isInFile(Context context, Spec s) {
        NeuralCatalog.Pack own = s.phonon != null || s.tiny != null ? null : NeuralCatalog.of(s.pack);
        PublishedVoices.More more = s.phonon != null ? s.phonon.more : s.tiny != null ? s.tiny.more : own != null ? own.more : null;
        return more == null || more.earlier.isEmpty() || NeuralPackage.hasVoice(context, s.pack, voicesOf(s.pack).indexOf(s));
    }

    /** The downloaded neural voices of one side: the Arabic ones, or the others. */
    static List<VoiceCatalog.InstalledVoice> installed(Context context, boolean arabic) {
        List<VoiceCatalog.InstalledVoice> out = new ArrayList<>();
        if (context == null || !NeuralPackage.anyInstalled(context) || !NeuralEngine.isSupported()) {
            return out;
        }
        String pack = null;
        boolean there = false;
        String language = null;
        List<Spec> specs = new ArrayList<>(specs());
        specs.addAll(AddedVoices.specs());
        for (Spec s : specs) {
            if (s.arabic != arabic) {
                continue;
            }
            if (!s.pack.equals(pack)) {
                pack = s.pack;
                there = NeuralPackage.isInstalled(context, pack);
                language = there ? VoiceCatalog.getLocalizedLanguageName(context, s.language()) : null;
            }
            if (!there || (s.added != null ? !NeuralPackage.hasMatrix(context, s.phonon.code) : !isInFile(context, s))) {
                continue;
            }
            String name = displayName(context, s);
            out.add(new VoiceCatalog.InstalledVoice(s.id, s.id, s.language(), arabic,
                    arabic ? name : name + " (" + language + ")", name + " - " + language, s.systemName()));
        }
        return out;
    }

    private static final class WithNeural {
        final List<VoiceCatalogData.LanguageSpec> from;
        final String state;
        final List<VoiceCatalogData.LanguageSpec> to;

        WithNeural(List<VoiceCatalogData.LanguageSpec> from, String state, List<VoiceCatalogData.LanguageSpec> to) {
            this.from = from;
            this.state = state;
            this.to = to;
        }
    }

    private static volatile WithNeural withNeural;

    /**
     * The catalog's languages with Khaled and Linda among their voices, after the voice's Premium version (or at the
     * end); Mixer TTS, Phonon and Tiny Voca are packages, with rows of their own. The languages that only these speak come after
     * the catalog's. As they are on a phone that cannot run them.
     */
    static List<VoiceCatalogData.LanguageSpec> addTo(Context context, List<VoiceCatalogData.LanguageSpec> languages) {
        if (context == null || languages == null || !NeuralEngine.isSupported()) {
            return languages;
        }
        StringBuilder state = new StringBuilder(qualityWord(context)).append(AddedVoices.revision());
        for (String pack : NeuralPackage.ALL) {
            state.append('|').append(NeuralPackage.isInstalled(context, pack));
        }
        WithNeural known = withNeural;
        if (known != null && known.from == languages && known.state.contentEquals(state)) {
            return known.to;
        }
        List<VoiceCatalogData.LanguageSpec> out = new ArrayList<>(languages.size());
        for (VoiceCatalogData.LanguageSpec l : languages) {
            List<VoiceCatalogData.VoiceSpec> voices = null;
            for (Spec s : specs()) {
                if (s.phonon != null || s.tiny != null || singleVoiceId(s.pack) == null || !s.language().equalsIgnoreCase(l.id)
                        || PublishedVoices.ofVoice(s.id).hidden && !NeuralPackage.isInstalled(context, s.pack)) {
                    continue;
                }
                if (voices == null) {
                    voices = new ArrayList<>(l.voices);
                }
                int at = voices.size();
                for (int i = 0; i < voices.size(); i++) {
                    String id = voices.get(i).id;
                    if (id.equalsIgnoreCase(s.id)) {
                        at = -1;
                        break;
                    }
                    if (id.equalsIgnoreCase(s.nameEn) || id.equalsIgnoreCase(s.nameEn + "-Premium")) {
                        at = i + 1;
                    }
                }
                if (at >= 0) {
                    voices.add(at, catalogSpec(context, s));
                }
            }
            out.add(voices == null ? l : new VoiceCatalogData.LanguageSpec(l.id, l.nameEn, l.nameAr, l.dataUrl, l.dataMd5,
                    l.isArabic, voices));
        }
        Set<String> more = new java.util.LinkedHashSet<>();
        for (PhononCatalog.Pack p : PhononCatalog.PACKS.values()) {
            more.add(p.language);
        }
        for (TinyCatalog.Pack p : TinyCatalog.PACKS.values()) {
            more.add(p.language);
        }
        for (String language : more) {
            boolean listed = false;
            for (VoiceCatalogData.LanguageSpec l : out) {
                listed |= l.id.equalsIgnoreCase(language);
            }
            Locale locale = listed ? null : UnitsPackageHelper.localeForLanguage(language);
            if (locale != null) {
                out.add(new VoiceCatalogData.LanguageSpec(language, language, language.equals("Kurdish-Sorani") ? "الكردية السورانية" : language.equals("Kurdish-Badini") ? "الكردية البادينية" : locale.getDisplayLanguage(new Locale("ar")),
                        null, null, false, new ArrayList<VoiceCatalogData.VoiceSpec>()));
            }
        }
        for (Spec s : AddedVoices.specs()) {
            for (int i = 0; i < out.size(); i++) {
                VoiceCatalogData.LanguageSpec l = out.get(i);
                if (l.id.equalsIgnoreCase(s.language())) {
                    List<VoiceCatalogData.VoiceSpec> voices = new ArrayList<>(l.voices);
                    voices.add(addedSpec(context, s));
                    out.set(i, new VoiceCatalogData.LanguageSpec(l.id, l.nameEn, l.nameAr, l.dataUrl, l.dataMd5, l.isArabic, voices));
                    break;
                }
            }
        }
        withNeural = new WithNeural(languages, state.toString(), out);
        return out;
    }

    private static VoiceCatalogData.VoiceSpec catalogSpec(Context context, Spec s) {
        String word = qualityWord(context);
        String url = sampleUrl(s);
        String own = PublishedVoices.ofVoice(s.id).words.name(context);
        VoiceCatalogData.VoiceSpec v = new VoiceCatalogData.VoiceSpec(s.id, (own.isEmpty() ? s.nameEn : own) + " (" + word + ")",
                (own.isEmpty() ? s.nameAr : own) + " (" + word + ")", s.language(), s.language(), 1, url, null, null,
                NeuralPackage.downloadSize(context, s.pack), url, true, false);
        v.versionName = "1.0";
        v.gender = s.female ? "female" : "male";
        v.quality = QUALITY;
        return v;
    }

    /** A voice the person added, in a language's list; its sample is a file on the phone. */
    private static VoiceCatalogData.VoiceSpec addedSpec(Context context, Spec s) {
        java.io.File sample = AddedVoices.sample(context, s.added.key, s.phonon.code);
        String name = s.nameEn + " (" + PHONON + ")";
        String url = sample == null ? null : sample.getAbsolutePath();
        VoiceCatalogData.VoiceSpec v = new VoiceCatalogData.VoiceSpec(s.id, name, name, s.language(), s.language(), 1, "", null, null,
                0L, url, url != null, false);
        v.versionName = "1.0";
        v.gender = s.female ? "female" : "male";
        v.quality = QUALITY;
        return v;
    }

    // Their advanced settings, each voice its own

    static final String DENOISE = "denoise";
    static final String MAX_PACE = "max_pace";
    static final String WHOLE = "whole";
    static final int DEFAULT_DENOISE = 10;
    /** In tenths: how much faster the model itself may speak, 10 to 20; beyond it the sound is sped up. */
    static final int DEFAULT_MAX_PACE = 15;

    static String key(Spec s, String name) {
        return "neural." + s.id.toLowerCase(Locale.ROOT) + "." + name;
    }

    private static int number(Context context, Spec s, String name, int fallback, int low, int high) {
        try {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
            return Math.max(low, Math.min(high, prefs.getInt(key(s, name), fallback)));
        } catch (Throwable t) {
            return fallback;
        }
    }

    static int denoise(Context context, Spec s) {
        return number(context, s, DENOISE, DEFAULT_DENOISE, 0, 100);
    }

    static int maxPace(Context context, Spec s) {
        return number(context, s, MAX_PACE, DEFAULT_MAX_PACE, 10, 20);
    }

    static boolean whole(Context context, Spec s) {
        try {
            return PreferenceManager.getDefaultSharedPreferences(context).getBoolean(key(s, WHOLE), false);
        } catch (Throwable t) {
            return false;
        }
    }

    // The settings that the voices of a package share, until every voice has settings of its own

    /** Where the shared setting {@code name} of the voice is kept: its own place while every voice has its own settings. */
    static String placeOf(Context context, Spec s, String name) {
        return VoiceSettings.isEnabled(context) ? key(s, name) : name;
    }

    /** Where it is read from: a voice that was never changed has what they all have. */
    private static String readFrom(SharedPreferences prefs, Context context, Spec s, String name) {
        String own = placeOf(context, s, name);
        return prefs.contains(own) ? own : name;
    }

    /** The advanced settings of one voice as they were at first. What the voices share gets a value of the voice's own. */
    static void putDefaults(SharedPreferences.Editor editor, Spec s) {
        editor.remove(key(s, DENOISE)).remove(key(s, MAX_PACE)).remove(key(s, WHOLE));
        if (s.tiny != null) {
            editor.putInt(key(s, TINY_LIVELINESS), 100).putBoolean(key(s, TINY_DIALECT), true)
                    .putString(key(s, TINY_MARKS), MARKS_OWN).putBoolean(key(s, TINY_ENGLISH), true);
        } else if (s.phonon != null) {
            editor.putString(key(s, PHONON_MARKS), MARKS_DIACRITIZER);
        }
    }

    private static SharedPreferences prefs(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context != null ? context : FasihCache.app());
    }

    static final String TINY_DIALECT = "tiny.dialect";
    static final String TINY_MARKS = "tiny.marks";
    static final String TINY_ENGLISH = "tiny.english";
    static final String TINY_LIVELINESS = "tiny.liveliness";
    /** Where the vowels of a dialect's words come from: its own lists, these and then the diacritizer, or that alone. */
    static final String MARKS_OWN = "own";
    static final String MARKS_BOTH = "both";
    static final String MARKS_DIACRITIZER = "diacritizer";

    private static boolean tinySwitch(Context context, Spec s, String name) {
        try {
            SharedPreferences prefs = prefs(context);
            return prefs.getBoolean(readFrom(prefs, context, s, name), true);
        } catch (Throwable t) {
            return true;
        }
    }

    static boolean readsDialect(Context context, Spec s) {
        return tinySwitch(context, s, TINY_DIALECT);
    }

    static String dialectMarks(Context context, Spec s) {
        try {
            SharedPreferences prefs = prefs(context);
            String from = prefs.getString(readFrom(prefs, context, s, TINY_MARKS), MARKS_OWN);
            return MARKS_BOTH.equals(from) || MARKS_DIACRITIZER.equals(from) ? from : MARKS_OWN;
        } catch (Throwable t) {
            return MARKS_OWN;
        }
    }

    /** Where the Arabic Phonon voices take the vowels from: Fasih's diacritizer, or the voice's own knowledge of the words. */
    static final String PHONON_MARKS = "phonon.marks";

    static String phononMarks(Context context, Spec s) {
        try {
            SharedPreferences prefs = prefs(context);
            return MARKS_OWN.equals(prefs.getString(readFrom(prefs, context, s, PHONON_MARKS), MARKS_DIACRITIZER)) ? MARKS_OWN : MARKS_DIACRITIZER;
        } catch (Throwable t) {
            return MARKS_DIACRITIZER;
        }
    }

    /** In per cent, 0 to 200: how much the voice rises and falls. */
    static int liveliness(Context context, Spec s) {
        try {
            SharedPreferences prefs = prefs(context);
            return Math.max(0, Math.min(200, prefs.getInt(readFrom(prefs, context, s, TINY_LIVELINESS), 100)));
        } catch (Throwable t) {
            return 100;
        }
    }

    /** True for an Arabic Tiny Voca voice that reads English itself, as the person left it to do. */
    static boolean readsEnglish(Context context, Spec s) {
        return s != null && s.tiny != null && s.arabic && !s.tiny.also.isEmpty() && tinySwitch(context, s, TINY_ENGLISH);
    }

    /** True for one that reads French as well. */
    static boolean readsFrench(String voice) {
        Spec s = find(voice);
        return s != null && s.tiny != null && s.tiny.also.equals("fr");
    }

    /** How Arabic text is prepared for the voice {@code voice}, if it is a Tiny Voca voice or a Phonon voice with its own vowels; null for any other. */
    static TinyReading reading(Context context, String voice) {
        Spec s = find(voice);
        if (s != null && s.phonon != null && s.arabic) {
            return MARKS_OWN.equals(phononMarks(context, s)) ? TinyReading.AS_TYPED : null;
        }
        if (s == null || s.tiny == null || !s.arabic) {
            return null;
        }
        if (!s.tiny.isDialect() || !readsDialect(context, s)) {
            return TinyReading.FORMAL;
        }
        return new TinyReading(dialectMarks(context, s), dialectOf(context, s));
    }

    private static final Map<String, TinyArabic.Dialect> DIALECTS = new ConcurrentHashMap<>();

    /** The lists of a dialect, from the voice's file; they are only mapped, so they stay. */
    private static TinyArabic.Dialect dialectOf(Context context, Spec s) {
        TinyArabic.Dialect d = DIALECTS.get(s.pack);
        if (d == null) {
            try {
                d = TinyVoice.open(NeuralPackage.voiceFile(context != null ? context : FasihCache.app(), s.pack), null).dialect();
                if (d != null) {
                    DIALECTS.put(s.pack, d);
                }
            } catch (Throwable t) {
                Log.w(TAG, "The lists of a dialect could not be read", t);
            }
        }
        return d;
    }

    /** What the text rules must know of a voice with a reading of its own. */
    static final class TinyReading {
        static final TinyReading FORMAL = new TinyReading(MARKS_DIACRITIZER, null);
        /** A Phonon voice that finds the vowels itself. */
        static final TinyReading AS_TYPED = new TinyReading(MARKS_OWN, null);
        private final String marks;
        private final TinyArabic.Dialect dialect;

        TinyReading(String marks, TinyArabic.Dialect dialect) {
            this.marks = marks;
            this.dialect = dialect;
        }

        /** Whether the voice is given the words with the letters they are written with, and joins them itself. */
        boolean keepsLetters() {
            return this == AS_TYPED;
        }

        /** Whether the diacritizer has a part in it. */
        boolean diacritize() {
            return this != AS_TYPED && (dialect == null || !MARKS_OWN.equals(marks));
        }

        /**
         * Fasih's prepared text made ready for the voice: every mark the person typed is there, and in a dialect the words that
         * its own lists have lose those of the diacritizer.
         */
        String fit(String typed, String given, boolean pausal) {
            if (this == AS_TYPED) {
                return TinyArabic.asTyped(typed, given, pausal);
            }
            TinyArabic.Plain plain = null;
            if (dialect != null) {
                final boolean only = MARKS_DIACRITIZER.equals(marks);
                plain = word -> only ? dialect.inOwn(word) : dialect.known(word);
            }
            return TinyArabic.withTyped(typed, given, pausal, plain);
        }
    }

    // Speaking

    static final int NOT_NEURAL = 0;
    static final int SPOKEN = 1;
    /** Nothing was heard: another voice should say it. */
    static final int FAILED = 2;

    /** One engine for Arabic and one for the other languages, as both take turns in a text. */
    private static final class Slot {
        volatile String pack;
        NeuralEngine engine;
        /** What turns text into the sounds of a Tiny Voca voice; null for the others. */
        TinyText reader;
        /** The files that could not be loaded, and when: not tried again for every sentence. */
        String failed;
        long failedAt;
        /** When it was last asked for or last spoke. */
        volatile long usedAt;
    }

    private static final Slot[] SLOTS = {new Slot(), new Slot(), new Slot()};
    private static final AtomicReferenceArray<NeuralEngine> SPEAKING = new AtomicReferenceArray<>(3);

    /**
     * The place of a voice in memory: the Arabic one, the secondary one, and one for letters of their own (Hindi, Korean,
     * Japanese, Persian...), which may be read beside the secondary voice in one sentence.
     */
    private static int side(Spec s) {
        return s.arabic ? 0 : (s.phonon != null || s.tiny != null)
                && (s.ownRules() || ScriptVoices.isCode(BilingualSegmenter.scriptCode(s.language()))) ? 2 : 1;
    }

    private static final Set<String> REPORTED = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private static volatile String lastFailure;
    private static volatile int stops;

    /** Speaks {@code text} with the neural voice {@code voice}, when it is one; its sound goes to {@code client}. */
    static int speak(Context context, String text, String voice, double rate, double pitch, final TTSClient client) {
        Spec s = find(voice);
        if (s == null) {
            return NOT_NEURAL;
        }
        if (client == null || text == null || text.trim().isEmpty()) {
            return SPOKEN;
        }
        if (context == null || !NeuralEngine.isSupported() || !isReady(context, s)) {
            return failed(context, s, "not available", "");
        }
        if (s.phonon != null || s.tiny != null) {
            text = NeuralPhrasing.sayable(text, s.arabic);
            if (text.isEmpty()) {
                return SPOKEN;
            }
        }
        final int stopsBefore = stops;
        if (s.tiny != null && (client instanceof SegmentFinishable && ((SegmentFinishable) client).isPartOfMore()
                || text.length() > NeuralPhrasing.ONE_BREATH)) {
            return speakTiny(context, s, text, rate, pitch, client, stopsBefore);
        }
        int side = side(s);
        synchronized (SLOTS[side]) {
            NeuralEngine engine;
            final int speaker;
            try {
                engine = engine(context, s, SLOTS[side]);
                speaker = speaker(context, s, engine);
            } catch (Throwable t) {
                return failed(context, s, "not loaded", String.valueOf(t.getMessage()));
            }
            if (stops != stopsBefore) {
                return SPOKEN;                              // stopped while the voice was being loaded
            }
            if (!client.setSampleRate(RATE)) {
                return failed(context, s, "sample rate refused", "");
            }
            final long[] heard = {0};
            final Throwable[] trouble = {null};
            int result = NeuralEngine.OK;
            SPEAKING.set(side, engine);
            try {
                if (KhaledLetters.NEURAL_ID.equals(s.id)) {
                    boolean longer = KhaledLetters.isOn(context, KhaledLetters.NEURAL);
                    engine.holdLetter(longer ? "ر" : null, KhaledLetters.LONGER_R, KhaledLetters.LEAST_R);
                }
                List<String> parts = s.tiny != null ? tinyParts(context, text, s, SLOTS[side].reader) : s.phonon != null ? s.arabic ? NeuralPhrasing.phononParts(text, MARKS_OWN.equals(phononMarks(context, s))) : Collections.singletonList(text)
                        : s.arabic ? NeuralPhrasing.parts(text, s.endsOnlyWithFullStop)
                        : Collections.singletonList(text);
                int again = -1;                             // the part being tried a second time
                for (int i = 0; i < parts.size() && stops == stopsBefore; i++) {
                    if (i > 0 && again != i && !client.playSpeech(new short[RATE / 1000 * NeuralPhrasing.pauseMs(rate)])) {
                        break;
                    }
                    final NeuralPhrasing.Gaps gaps = s.arabic ? new NeuralPhrasing.Gaps(RATE, rate, s.phonon != null)
                            : s.tiny != null ? new NeuralPhrasing.Gaps(RATE, rate) : null;
                    final long heardBefore = heard[0];
                    result = engine.speak(parts.get(i), speaker, clamp(rate * s.speed, 0.1, 10), clamp(pitch, 0.25, 4),
                            s.tiny != null ? 1.4f : maxPace(context, s) / 10f, s.tiny != null ? liveliness(context, s) / 2f : denoise(context, s), RATE,
                            whole(context, s) ? NeuralEngine.HOLD_WHOLE : NeuralEngine.HOLD_UNTIL_SAFE, samples -> {
                                if (stops != stopsBefore) {
                                    return false;
                                }
                                try {
                                    heard[0] += samples.length;
                                    return client.playSpeech(gaps != null ? gaps.shorten(samples) : samples);
                                } catch (Throwable t) {
                                    trouble[0] = t;         // an exception must not cross the library
                                    return false;
                                }
                            });
                    if (result < 0 && trouble[0] == null) {
                        // One part that fails must not take the rest of the text with it: tried once more when nothing of
                        // it was heard, and then the text goes on.
                        failed(context, s, "engine error " + result, engine.lastError());
                        if (again != i && heard[0] == heardBefore) {
                            again = i--;
                        }
                        continue;
                    }
                    if (result != NeuralEngine.OK || trouble[0] != null) {
                        break;                              // stopped by the listener, or in trouble
                    }
                    if (gaps != null) {
                        short[] end = gaps.end();
                        if (end.length > 0 && !client.playSpeech(end)) {
                            break;
                        }
                    }
                }
            } catch (Throwable t) {
                trouble[0] = t;
            } finally {
                SPEAKING.set(side, null);
                SLOTS[side].usedAt = android.os.SystemClock.uptimeMillis();
            }
            if (trouble[0] != null || result < 0) {
                int answer = failed(context, s, trouble[0] != null ? "speech failed" : "engine error " + result,
                        trouble[0] != null ? where(trouble[0]) : engine.lastError());
                return heard[0] > 0 ? SPOKEN : answer;
            }
        }
        return SPOKEN;
    }

    /** The sound of one part, made whole before any of it is heard; {@code result}: that of the engine. */
    private static final class Made {
        final List<short[]> sound = new ArrayList<>();
        int samples;
        int result = NeuralEngine.STOPPED;
        String notLoaded;
        String error = "";
    }

    /** A text of a Tiny Voca voice: its parts, and the sound of the first. */
    private static final class Plan {
        final String key;
        final java.util.concurrent.FutureTask<Made> first;
        volatile List<String> parts;

        Plan(final Context context, final Spec s, final String text, final double rate, final double pitch, final int stopsBefore) {
            key = keyOf(context, s, text, rate, pitch);
            first = new java.util.concurrent.FutureTask<>(() -> {
                parts = tinyPlan(context, s, text, rate, stopsBefore);
                return parts == null || parts.isEmpty() ? null : make(context, s, parts.get(0), rate, pitch, stopsBefore);
            });
        }

        static String keyOf(Context context, Spec s, String text, double rate, double pitch) {
            return s.id + '|' + rate + '|' + pitch + '|' + liveliness(context, s) + '|' + readsDialect(context, s) + '|' + dialectMarks(context, s)
                    + '|' + readsEnglish(context, s) + '|' + text;
        }
    }

    private static volatile Plan aheadPlan;
    /** One thread: there is one engine, which says one thing at a time. It ends when nothing was asked of it for a while. */
    private static final java.util.concurrent.ThreadPoolExecutor AHEAD = new java.util.concurrent.ThreadPoolExecutor(1, 1, 20,
            java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<>(), r -> new Thread(() -> {
                ArabicSymbolHelper.boostAudioThreadPriority();                 // soon somebody listens for what it makes
                r.run();
            }, "Fasih-SoundAhead"));

    static {
        AHEAD.allowCoreThreadTimeOut(true);
    }

    /** The sound of {@code text}, which is spoken next, begins to be made; {@link #speak} then finds it. */
    static void ahead(Context context, String text, String voice, double rate, double pitch) {
        Spec s = find(voice);
        if (s == null || s.tiny == null || context == null || text == null || !NeuralEngine.isSupported() || !isReady(context, s)) {
            return;
        }
        text = NeuralPhrasing.sayable(text, s.arabic);
        if (text.isEmpty() || SpeechRequests.isStale()) {
            return;
        }
        Plan plan = new Plan(context, s, text, rate, pitch, stops);
        if (SpeechRequests.isStale()) {
            return;                                         // stopped between the two: its number was read too late
        }
        aheadPlan = plan;
        AHEAD.execute(plan.first);
    }

    /** What the last sounds took to make, in ms for each symbol; 0: not known yet. */
    private static volatile double msEach;
    /** When the sound handed over so far has been heard, on the clock of uptimeMillis. */
    private static volatile long heardUntil;
    private static final int SHORTEST_PART = 60;

    /**
     * The parts of the text. When the sound before it ends long before the first of them could be ready, that one is cut
     * where a reader would take a breath: a short stop there instead of seconds of silence.
     */
    private static List<String> tinyPlan(Context context, Spec s, String text, double rate, int stopsBefore) {
        synchronized (SLOTS[side(s)]) {
            if (stops != stopsBefore) {
                return null;
            }
            TinyText reader;
            try {
                engine(context, s, SLOTS[side(s)]);
                reader = SLOTS[side(s)].reader;
            } catch (Throwable t) {
                return Collections.singletonList("");       // make() says why
            }
            List<String> parts = tinyParts(context, text, s, reader);
            double each = msEach;
            long left = heardUntil - android.os.SystemClock.uptimeMillis();
            if (!s.arabic || each <= 0 || left <= 0 || parts.isEmpty()) {
                return parts;
            }
            double takes = each * symbols(parts.get(0));
            double ready = left + NeuralPhrasing.pauseMs(rate) + 400;
            if (takes <= ready) {
                return parts;
            }
            String shorter = NeuralPhrasing.sooner(text, ready / takes, SHORTEST_PART);
            return shorter == null ? parts : tinyParts(context, shorter, s, reader);
        }
    }

    private static int symbols(String ids) {
        int n = 1;
        for (int i = 0; i < ids.length(); i++) {
            n += ids.charAt(i) == ' ' ? 1 : 0;
        }
        return n;
    }

    private static Made make(Context context, Spec s, String part, double rate, double pitch, final int stopsBefore) {
        final Made made = new Made();
        int side = side(s);
        synchronized (SLOTS[side]) {
            if (stops != stopsBefore) {
                return made;
            }
            NeuralEngine engine;
            int speaker;
            try {
                engine = engine(context, s, SLOTS[side]);
                speaker = speaker(context, s, engine);
            } catch (Throwable t) {
                made.notLoaded = String.valueOf(t.getMessage());
                return made;
            }
            SPEAKING.set(side, engine);
            try {
                if (stops != stopsBefore) {
                    return made;
                }
                long began = android.os.SystemClock.uptimeMillis();
                made.result = engine.speak(part, speaker, clamp(rate * s.speed, 0.1, 10), clamp(pitch, 0.25, 4), 1.4f,
                        liveliness(context, s) / 2f, RATE, NeuralEngine.HOLD_UNTIL_SAFE, samples -> {
                            made.sound.add(samples);
                            made.samples += samples.length;
                            return stops == stopsBefore;
                        });
                if (made.result < 0) {
                    made.error = engine.lastError();
                }
                int symbols = symbols(part);
                if (made.result == NeuralEngine.OK && symbols >= 40) {
                    double each = (android.os.SystemClock.uptimeMillis() - began) / (double) symbols;
                    msEach = msEach <= 0 ? each : 0.7 * msEach + 0.3 * each;
                }
            } finally {
                SPEAKING.set(side, null);
                SLOTS[side].usedAt = android.os.SystemClock.uptimeMillis();
            }
        }
        return made;
    }

    /**
     * A Tiny Voca voice in a text of several parts: each is made while the one before it is heard. (A text of one part goes
     * the direct way, and is heard as soon as before.)
     */
    private static int speakTiny(final Context context, final Spec s, String text, final double rate, final double pitch,
                                 TTSClient client, final int stopsBefore) {
        if (!client.setSampleRate(RATE)) {
            return failed(context, s, "sample rate refused", "");
        }
        boolean heard = false;
        String trouble = null;
        try {
            Plan plan = aheadPlan;
            if (plan != null && plan.key.equals(Plan.keyOf(context, s, text, rate, pitch))) {
                aheadPlan = null;
            } else {
                plan = new Plan(context, s, text, rate, pitch, stopsBefore);
                plan.first.run();
            }
            Made made = await(plan.first);
            List<String> parts = plan.parts;
            for (int i = 0; parts != null && i < parts.size() && stops == stopsBefore; i++) {
                if (made != null && made.result < 0 && made.notLoaded == null) {
                    trouble = "engine error " + made.result;
                    failed(context, s, trouble, made.error);
                    made = make(context, s, parts.get(i), rate, pitch, stopsBefore);      // once more, and then the text goes on
                }
                if (made != null && made.notLoaded != null) {
                    int answer = failed(context, s, "not loaded", made.notLoaded);
                    return heard ? SPOKEN : answer;
                }
                java.util.concurrent.FutureTask<Made> next = null;
                if (i + 1 < parts.size()) {
                    final String following = parts.get(i + 1);
                    next = new java.util.concurrent.FutureTask<>(() -> make(context, s, following, rate, pitch, stopsBefore));
                    AHEAD.execute(next);
                }
                if (made != null && made.result == NeuralEngine.OK && stops == stopsBefore) {
                    long now = android.os.SystemClock.uptimeMillis();
                    heardUntil = Math.max(now, heardUntil) + made.samples * 1000L / RATE;
                    NeuralPhrasing.Gaps gaps = s.arabic ? new NeuralPhrasing.Gaps(RATE, rate, false) : new NeuralPhrasing.Gaps(RATE, rate);
                    for (short[] samples : made.sound) {
                        if (stops != stopsBefore) {
                            return SPOKEN;
                        }
                        heard = true;
                        if (!client.playSpeech(gaps.shorten(samples))) {
                            return SPOKEN;
                        }
                    }
                    short[] end = gaps.end();
                    if (end.length > 0 && !client.playSpeech(end)
                            || next != null && !client.playSpeech(new short[RATE / 1000 * NeuralPhrasing.pauseMs(rate)])) {
                        return SPOKEN;
                    }
                }
                made = next == null ? null : await(next);
            }
        } catch (Throwable t) {
            int answer = failed(context, s, "speech failed", where(t));
            return heard ? SPOKEN : answer;
        }
        return heard || trouble == null || stops != stopsBefore ? SPOKEN : FAILED;
    }

    /** What the other thread made. A thread that is interrupted while it waits goes on waiting: a stop ends the making too. */
    private static Made await(java.util.concurrent.FutureTask<Made> task) throws Exception {
        boolean interrupted = false;
        try {
            while (true) {
                try {
                    return task.get();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** The symbols of a text for a Tiny Voca voice, in the parts between which Fasih makes the pause. */
    private static List<String> tinyParts(Context context, String text, Spec s, TinyText reader) {
        List<String> out = new ArrayList<>();
        List<String> parts = s.arabic ? NeuralPhrasing.tinyParts(text) : NeuralPhrasing.foreignParts(text);
        boolean dialect = s.arabic && readsDialect(context, s);
        for (int i = 0; i < parts.size(); i++) {
            out.addAll(reader.ids(parts.get(i), dialect, i == parts.size() - 1));
        }
        return out;
    }

    private static String where(Throwable t) {
        StackTraceElement[] at = t.getStackTrace();
        return t + (at.length > 0 ? " at " + at[0] : "");
    }

    private static float clamp(double v, double low, double high) {
        return (float) (Double.isNaN(v) ? 1.0 : Math.max(low, Math.min(high, v)));
    }

    /** Its number in the engine; a voice the person added is given to the engine first, unless it has it already. */
    private static int speaker(Context context, Spec s, NeuralEngine engine) throws java.io.IOException {
        if (s.added == null) {
            return s.speaker;
        }
        float gain = s.added.gain(s.phonon.code);
        String key = s.added.key + gain;
        int known = engine.guestOf(key);
        return known >= 0 ? known : engine.guest(key, AddedVoices.framesFor(context, s.added.key, s.phonon.code), gain);
    }

    /** The engine of a slot with the package's voice in it; the voice before it is let go first. */
    private static NeuralEngine engine(Context context, Spec s, Slot slot) throws java.io.IOException {
        slot.usedAt = android.os.SystemClock.uptimeMillis();
        if (slot.engine != null && s.pack.equals(slot.pack)) {
            return slot.engine;
        }
        if (slot.engine != null) {
            slot.engine.close();
            slot.engine = null;
            slot.reader = null;
            slot.pack = null;
        }
        java.io.File voice = NeuralPackage.voiceFile(context, s.pack);
        java.io.File vocoder = s.phonon != null || s.tiny != null ? null : NeuralPackage.vocoderFile(context);
        String files = voice.length() + ":" + voice.lastModified() + voice
                + (vocoder == null ? "" : "|" + vocoder.length() + ":" + vocoder.lastModified());
        long now = android.os.SystemClock.uptimeMillis();
        if (files.equals(slot.failed) && now - slot.failedAt < RETRY_MS && !ConvertSettings.converting()) {
            throw new java.io.IOException("could not be loaded a moment ago");
        }
        try {
            final NeuralEngine made = new NeuralEngine(voice.getAbsolutePath(), vocoder == null ? null : vocoder.getAbsolutePath());
            if (s.tiny != null) {
                try {
                    slot.reader = TinyVoice.open(voice, made::sounds, made::letters);
                } catch (java.io.IOException e) {
                    made.close();
                    throw e;
                }
            }
            slot.engine = made;
        } catch (java.io.IOException | RuntimeException e) {
            slot.failed = files;
            slot.failedAt = now;
            throw e;
        }
        slot.failed = null;
        slot.pack = s.pack;
        return slot.engine;
    }

    /** A voice that failed to load (a phone short of memory) is tried again after a minute. */
    private static final long RETRY_MS = 60_000;

    /** Stops what is being said, at once. */
    static void cancel() {
        stops++;
        aheadPlan = null;
        heardUntil = 0;
        for (int i = 0; i < SLOTS.length; i++) {
            NeuralEngine e = SPEAKING.get(i);
            if (e != null) {
                e.cancel();
            }
        }
    }

    static boolean isLoaded(String voice) {
        Spec s = find(voice);
        return s != null && s.pack.equals(SLOTS[side(s)].pack);
    }

    /** Loads the voice in the background, when it is a neural one, so its first word does not wait for it. */
    static void prepare(Context context, String voice) {
        final Spec s = find(voice);
        if (s == null || context == null || !NeuralEngine.isSupported() || !isReady(context, s)) {
            return;
        }
        Slot slot = SLOTS[side(s)];
        synchronized (slot) {
            try {
                NeuralEngine engine = engine(context, s, slot);
                if (s.phonon != null || s.tiny != null) {
                    engine.ready(speaker(context, s, engine));
                }
            } catch (Throwable t) {
                Log.w(TAG, "The voice could not be loaded ahead", t);
            }
        }
    }

    /** Frees the voices' memory: before their files change, and when the speech service lets go of its own engine. */
    static void release() {
        DIALECTS.clear();
        for (int i = 0; i < SLOTS.length; i++) {
            NeuralEngine speaking = SPEAKING.get(i);
            if (speaking != null) {
                speaking.cancel();
            }
            synchronized (SLOTS[i]) {
                if (SLOTS[i].engine != null) {
                    SLOTS[i].engine.close();
                    SLOTS[i].engine = null;
                    SLOTS[i].reader = null;
                    SLOTS[i].pack = null;
                }
            }
        }
    }

    /** True when a voice of a package is in memory. */
    static boolean anyLoaded() {
        for (Slot slot : SLOTS) {
            if (slot.pack != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * Frees the voices whose package holds none of {@code wanted} and that have been silent for {@code keptMs}, as the
     * ordinary ones are: a screen reader that stays bound kept them in memory for good after another voice was chosen.
     * True when such a voice is still there, to be looked at again.
     */
    static boolean freeUnused(Set<String> wanted, long keptMs) {
        Set<String> packs = new java.util.HashSet<>();
        for (String name : wanted) {
            Spec s = find(name);
            if (s != null) {
                packs.add(s.pack);
            }
        }
        boolean left = false;
        for (int i = 0; i < SLOTS.length; i++) {
            Slot slot = SLOTS[i];
            String pack = slot.pack;
            if (pack == null || packs.contains(pack)) {
                continue;
            }
            if (android.os.SystemClock.uptimeMillis() - slot.usedAt < keptMs || SPEAKING.get(i) != null) {
                left = true;
                continue;
            }
            synchronized (slot) {
                if (!pack.equals(slot.pack) || slot.engine == null
                        || android.os.SystemClock.uptimeMillis() - slot.usedAt < keptMs) {
                    left |= slot.pack != null;              // spoken with meanwhile
                    continue;
                }
                slot.engine.close();
                slot.engine = null;
                slot.reader = null;
                slot.pack = null;
                Log.i(TAG, "Package voice no longer in use freed: " + pack);
            }
        }
        return left;
    }

    /** What went wrong the last time a neural voice could not speak; read once (null when nothing did). */
    static String takeLastFailure() {
        String failure = lastFailure;
        lastFailure = null;
        return failure;
    }

    private static int failed(Context context, Spec s, String step, String details) {
        String message = s.id + ": " + step + (TextUtils.isEmpty(details) ? "" : " (" + details + ")");
        lastFailure = message;
        Log.w(TAG, message);
        if (REPORTED.add(s.id + "|" + step)) {              // the person hears of it once while the app runs
            try {
                CrashReporter.reportProblem(context != null ? context : FasihCache.app(), "NeuralVoices." + step,
                        message + "\nAndroid " + Build.VERSION.SDK_INT + ", " + Build.SUPPORTED_ABIS[0]);
            } catch (Throwable ignored) {
            }
        }
        return FAILED;
    }

    /** An ordinary voice to speak in place of a neural one that cannot: the first of its side, else Zayd or Bdl. */
    static String standIn(Context context, String voice) {
        Spec s = find(voice);
        return standIn(context, s == null || s.arabic, voice);
    }

    /** The same for any voice that gave no sound: never that voice itself. */
    static String standIn(Context context, boolean arabic, String silent) {
        try {
            for (VoiceCatalog.InstalledVoice v : arabic ? VoiceCatalog.getInstalledArabicVoices(context)
                    : VoiceCatalog.getInstalledSecondaryVoices(context)) {
                if (!isOutsideEngine(v.engineName) && !v.engineName.equalsIgnoreCase(silent) && (arabic || v.langDirName.toLowerCase(Locale.ROOT).startsWith("english"))) {
                    return v.engineName;
                }
            }
        } catch (Throwable ignored) {
        }
        return arabic ? "Zayd" : "Bdl";
    }
}
