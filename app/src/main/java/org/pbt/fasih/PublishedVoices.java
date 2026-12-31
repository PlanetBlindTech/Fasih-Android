package org.pbt.fasih;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * The Phonon, Tiny Voca and neural packages of the online catalogue (catalog/voices.json: "phononPackages", "tinyVocaPackages", "neuralPackages" and
 * "tinyVocaGroups"), so that new voices need no new version of the app. {@link PhononCatalog} and {@link TinyCatalog} are what
 * the app came with; an entry of the catalogue is used only when the app does not have its package, or has it with a lower
 * "revision". So the entries of the app's own packages change nothing, and an entry with anything wrong in it is left out alone.
 *
 * How the packages, voices and languages that are already there are shown can be changed without touching their files:
 * "packageEdits", "voiceEdits" and "languageEdits" ({@link Edit}); the last also has the "locale" of a new language. What they do not say stays as the app has it.
 *
 * What the catalogue adds is kept in a small file of its own, read when the process starts: the speech service must know a
 * downloaded voice at once and without a connection.
 */
final class PublishedVoices {
    private static final String TAG = "PublishedVoices";
    private static final String FILE = "published_voices.json";
    private static final int LARGEST = 2 << 20;

    /** What a package says besides what those of the app say. */
    static final class More {
        final int revision;
        /** Where our recipe is, or null for its usual place in the repository. */
        final String recipeUrl;
        /** The folder of the samples, with its last "/", or null for the usual one. */
        final String samplesUrl;
        /** Phonon: the voices, as {@link PhononCatalog#voices} gives them. */
        final List<String[]> lines = new ArrayList<>();
        /** Phonon: {name, SHA-256, size, address} of the matrix for the voices a person adds, or null. */
        final String[] matrix;
        /** SHA-256 of the package's earlier files, and how many of its voices each has. */
        final Map<String, Integer> earlier = new HashMap<>();
        final Words words;
        final boolean liveliness;

        More(JSONObject o) throws JSONException {
            revision = o.optInt("revision", 1);
            recipeUrl = o.has("recipe") ? address(o.getJSONObject("recipe"), "url", true) : null;
            samplesUrl = address(o, "samplesUrl", true);
            JSONObject m = o.optJSONObject("addedVoicesMatrix");
            matrix = m == null ? null : new String[]{o.getString("id"), sha(m), String.valueOf(size(m)), address(m, "url", false)};
            JSONArray e = o.optJSONArray("earlier");
            for (int i = 0; e != null && i < e.length(); i++) {
                earlier.put(sha(e.getJSONObject(i)), e.getJSONObject(i).getInt("voices"));
            }
            words = new Words(o);
            liveliness = o.optBoolean("liveliness", true);
        }

        /** How many voices a file has; of one that is not known, as many as the smallest. */
        int voicesIn(String sha) {
            Integer n = earlier.get(sha);
            return n != null ? n : Collections.min(earlier.values());
        }
    }

    /** "names" and "descriptions": a text for each interface language, {"ar": "...", "en": "..."}; English for those it lacks. */
    static final class Words {
        private final JSONObject names;
        private final JSONObject descriptions;

        Words(JSONObject o) {
            names = o.optJSONObject("names");
            descriptions = o.optJSONObject("descriptions");
        }

        String name(Context context) {
            return in(context, names);
        }

        String description(Context context) {
            return in(context, descriptions);
        }

        private static String in(Context context, JSONObject texts) {
            if (texts == null) {
                return "";
            }
            String own = texts.optString(UnitsPackageHelper.getAppLocale(context).getLanguage(), "").trim();
            return own.isEmpty() ? texts.optString("en", "").trim() : own;
        }
    }

    /** How the catalogue wants a package, a voice or a language to be shown: all of it can be missing. */
    static final class Edit {
        static final Edit NONE = new Edit(new JSONObject());
        final Words words;
        /** Its place among the others: they have 10, 20, 30... as they stand; -1 when it stays where it is. */
        final int order;
        /** No longer offered; whoever has it keeps it. */
        final boolean hidden;
        /** Another address for a voice's sample, or null. */
        final String sampleUrl;

        Edit(JSONObject o) {
            words = new Words(o);
            order = o.optInt("order", -1);
            hidden = o.optBoolean("hidden", false);
            String url = o.optString("sampleUrl", "").trim();
            sampleUrl = url.startsWith("https://") ? url : null;
        }
    }

    private static final String[] EDITS = {"packageEdits", "voiceEdits", "languageEdits"};
    private static volatile List<Map<String, Edit>> edits = Arrays.asList(Collections.<String, Edit>emptyMap(),
            Collections.<String, Edit>emptyMap(), Collections.<String, Edit>emptyMap());
    private static JSONObject editsInUse = new JSONObject();

    /** By the package's name: "phonon-ar", "tiny-arabic-styles", "neural-mixer" without its "neural-". */
    static Edit ofPackage(String pack) {
        return edit(0, pack);
    }

    /** By the voice's id: "Ammar-Phonon", "ar3-TinyVoca", "Khaled-Neural". */
    static Edit ofVoice(String id) {
        return edit(1, id);
    }

    static Edit ofLanguage(String language) {
        return edit(2, language);
    }

    private static Edit edit(int kind, String name) {
        Map<String, Edit> all = edits.get(kind);
        Edit e = all.isEmpty() || name == null ? null : all.get(name.toLowerCase(Locale.ROOT));
        return e == null ? Edit.NONE : e;
    }

    /** The three lists of edits of a catalogue; an edit with something wrong in it is left out alone. */
    private static JSONObject takeEdits(JSONObject root) throws JSONException {
        JSONObject out = new JSONObject();
        for (String kind : EDITS) {
            JSONObject all = root.optJSONObject(kind);
            JSONObject own = new JSONObject();
            for (Iterator<String> i = all == null ? Collections.<String>emptyIterator() : all.keys(); i.hasNext(); ) {
                String name = i.next();
                JSONObject o = all.optJSONObject(name);
                if (o != null && o.optInt("minAppVersion", 0) <= BuildConfig.VERSION_CODE) {
                    own.put(name, o);
                }
            }
            if (own.length() > 0) {
                out.put(kind, own);
            }
        }
        return out;
    }

    private static void useEdits(JSONObject all) {
        List<Map<String, Edit>> next = new ArrayList<>();
        for (String kind : EDITS) {
            Map<String, Edit> map = new HashMap<>();
            JSONObject o = all.optJSONObject(kind);
            for (Iterator<String> i = o == null ? Collections.<String>emptyIterator() : o.keys(); i.hasNext(); ) {
                String name = i.next();
                if (o.optJSONObject(name) != null) {
                    map.put(name.toLowerCase(Locale.ROOT), new Edit(o.optJSONObject(name)));
                    String locale = o.optJSONObject(name).optString("locale", "");
                    if (TAG_OF_LANGUAGE.matcher(locale).matches()) {
                        UnitsPackageHelper.addLanguage(name, locale);
                    }
                }
            }
            next.add(map);
        }
        edits = next;
        editsInUse = all;
    }

    /** {@code items} by the places the catalogue gives them ({@code orders}: -1 for one that stays). */
    static <T> List<T> inOrder(List<T> items, final List<Integer> orders) {
        boolean any = false;
        final int[] place = new int[items.size()];
        List<Integer> index = new ArrayList<>();
        for (int i = 0; i < place.length; i++) {
            any |= orders.get(i) >= 0;
            place[i] = orders.get(i) >= 0 ? orders.get(i) : 10 * (i + 1);
            index.add(i);
        }
        if (!any) {
            return items;
        }
        Collections.sort(index, (a, b) -> Integer.compare(place[a], place[b]));
        List<T> out = new ArrayList<>();
        for (int i : index) {
            out.add(items.get(i));
        }
        return out;
    }

    private static volatile boolean read;
    /** The entries in use, by "phonon-ar" or "tiny-ar21". */
    private static Map<String, JSONObject> inUse = new LinkedHashMap<>();
    private static JSONArray groupsInUse = new JSONArray();
    private static String madeFrom = "";
    private static final Map<String, String> SAMPLE_TEXTS = new ConcurrentHashMap<>();

    private PublishedVoices() {
    }

    /** False when what the catalogue added could not be read: nothing may then be thought unknown. */
    static boolean isRead() {
        return read;
    }

    /** The sample sentence of a language that came with the catalogue, or null. */
    static String sampleText(String language) {
        return SAMPLE_TEXTS.isEmpty() ? null : SAMPLE_TEXTS.get(language.toLowerCase(Locale.ROOT));
    }

    // Keeping

    private static File file(Context context) {
        return new File(context.getFilesDir(), FILE);
    }

    /** Which catalogue and which version of the app the kept file was made from. */
    private static String source(Context context) {
        return BuildConfig.VERSION_CODE + " " + FasihCache.catalogKey(context);
    }

    /** At the start of the process, before any voice is looked for. */
    static synchronized void start(Context context) {
        File f = file(context);
        if (!f.isFile()) {
            read = true;                                    // nothing was ever added
            return;
        }
        try {
            if (f.length() > LARGEST) {
                throw new IOException("too large");
            }
            JSONObject o = new JSONObject(text(f));
            Map<String, JSONObject> kept = new LinkedHashMap<>();
            JSONArray packages = o.getJSONArray("packages");
            for (int i = 0; i < packages.length(); i++) {
                JSONObject p = packages.getJSONObject(i);
                kept.put(p.getString("pack"), p);
            }
            madeFrom = o.optString("source", "");
            JSONArray groups = o.optJSONArray("groups");
            JSONObject shown = o.optJSONObject("edits");
            useEdits(shown == null ? new JSONObject() : shown);
            if (!kept.isEmpty()) {
                use(kept, groups == null ? new JSONArray() : groups);
            }
            read = true;
        } catch (Throwable t) {
            Log.w(TAG, "What the catalogue added could not be read", t);
        }
    }

    /** After an update of the app, or when the catalogue was downloaded by a version that did not know these packages. */
    static void refreshIfStale(Context context) {
        boolean stale;
        synchronized (PublishedVoices.class) {
            stale = !read || !source(context).equals(madeFrom);
        }
        if (stale) {
            refresh(context);
        }
    }

    /** Takes what the catalogue on the phone adds; not for the main thread. */
    static synchronized void refresh(Context context) {
        try {
            String source = source(context);
            String json = UnitsPackageHelper.readCatalogJson(context);
            if (json == null) {
                return;
            }
            JSONObject root = new JSONObject(json);
            Map<String, JSONObject> next = new LinkedHashMap<>();
            take(root.optJSONArray("phononPackages"), "phonon-", next);
            take(root.optJSONArray("tinyVocaPackages"), "tiny-", next);
            take(root.optJSONArray("neuralPackages"), OWN, next);
            for (Map.Entry<String, JSONObject> e : inUse.entrySet()) {
                JSONObject now = next.get(e.getKey());
                if (now != null) {
                    remember(e.getValue(), now);
                } else if (isUsed(context, e.getKey())) {
                    next.put(e.getKey(), e.getValue());     // gone from the catalogue, but the person has it
                }
            }
            JSONArray groups = root.optJSONArray("tinyVocaGroups");
            groups = groups == null ? new JSONArray() : groups;
            Map<String, JSONObject> before = inUse;
            String was = text(before, groupsInUse) + editsInUse;
            useEdits(takeEdits(root));
            Map<String, JSONObject> used = use(next, groups);
            boolean changed = !was.equals(text(used, groupsInUse) + editsInUse);
            if (changed || !read || !source.equals(madeFrom)) {
                save(context, source);
            }
            read = true;
            if (changed) {
                NeuralVoices.rebuild();
                FasihCache.invalidate();
            }
        } catch (Throwable t) {
            Log.w(TAG, "The catalogue's Phonon and Tiny Voca packages could not be read", t);
        }
    }

    private static boolean isUsed(Context context, String pack) {
        return NeuralPackage.voiceFile(context, pack.startsWith(OWN) ? pack.substring(OWN.length()) : pack).isFile();
    }

    private static String text(Map<String, JSONObject> packages, JSONArray groups) {
        return new JSONArray(packages.values()).toString() + (packages.isEmpty() ? "" : groups.toString());
    }

    private static void save(Context context, String source) throws JSONException, IOException {
        JSONObject o = new JSONObject();
        o.put("source", source);
        o.put("packages", new JSONArray(inUse.values()));
        o.put("edits", editsInUse);
        o.put("groups", inUse.isEmpty() ? new JSONArray() : groupsInUse);
        File f = file(context);
        File next = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(next)) {
            out.write(o.toString().getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        if (!next.renameTo(f)) {
            next.delete();
            throw new IOException("not kept");
        }
        madeFrom = source;
    }

    private static String text(File f) throws IOException {
        byte[] b = new byte[(int) f.length()];
        try (java.io.DataInputStream in = new java.io.DataInputStream(new FileInputStream(f))) {
            in.readFully(b);
        }
        return new String(b, StandardCharsets.UTF_8);
    }

    // Reading the entries

    /** The entries that this version can use, and that are newer than what it has. */
    private static void take(JSONArray entries, String prefix, Map<String, JSONObject> out) {
        for (int i = 0; entries != null && i < entries.length(); i++) {
            JSONObject o = entries.optJSONObject(i);
            String id = o == null ? "" : o.optString("id", "");
            if (!ID.matcher(id).matches() || o.optInt("minAppVersion", 0) > BuildConfig.VERSION_CODE || out.containsKey(prefix + id)) {
                continue;
            }
            if (o.optInt("revision", 1) <= ownRevision(prefix + id)) {
                continue;
            }
            try {
                JSONObject p = new JSONObject(o.toString());
                p.put("pack", prefix + id);
                out.put(prefix + id, p);
            } catch (JSONException e) {
                Log.w(TAG, "Not taken: " + id, e);
            }
        }
    }

    /** Before the name of a package of {@link NeuralCatalog}, among the entries kept. */
    private static final String OWN = "own-";
    /** The voices that the app's Mixer TTS has, by their places in its file. */
    private static final List<String> MIXER = Arrays.asList("Nawwar", "Qais", "Ruqayya", "Zaynab");

    /** 1 for a package that came with the app, 0 for one it does not have. */
    private static int ownRevision(String pack) {
        if (pack.startsWith(OWN)) {
            return pack.equals(OWN + NeuralPackage.MIXER) ? 1 : 0;
        }
        return pack.startsWith("phonon-") ? PhononCatalog.BUILT_IN.containsKey(pack.substring(7)) ? 1 : 0
                : TinyCatalog.BUILT_IN.containsKey(pack.substring(5)) ? 1 : 0;
    }

    /** The file that was the package's until now goes among its earlier ones, with the number of its voices. */
    private static void remember(JSONObject before, JSONObject now) throws JSONException {
        JSONArray earlier = now.optJSONArray("earlier");
        earlier = earlier == null ? new JSONArray() : earlier;
        Set<String> there = new HashSet<>();
        there.add(now.optString("sha256").toLowerCase(Locale.ROOT));
        for (int i = 0; i < earlier.length(); i++) {
            there.add(earlier.getJSONObject(i).optString("sha256").toLowerCase(Locale.ROOT));
        }
        JSONArray older = before.optJSONArray("earlier");
        List<JSONObject> all = new ArrayList<>();
        for (int i = 0; older != null && i < older.length(); i++) {
            all.add(older.getJSONObject(i));
        }
        all.add(new JSONObject().put("sha256", before.getString("sha256")).put("voices", before.getJSONArray("voices").length()));
        for (JSONObject e : all) {
            if (there.add(e.getString("sha256").toLowerCase(Locale.ROOT))) {
                earlier.put(e);
            }
        }
        if (earlier.length() > 0) {
            now.put("earlier", earlier);
        }
    }

    private static final Pattern ID = Pattern.compile("[a-z0-9]{1,24}");
    private static final Pattern LANGUAGE = Pattern.compile("[A-Z][A-Za-z-]{1,39}");
    private static final Pattern TAG_OF_LANGUAGE = Pattern.compile("[a-z]{2,3}(?:-[A-Z]{2})?");
    private static final Pattern PHONON_VOICE = Pattern.compile("[A-Za-z0-9_]{1,40}");
    private static final Pattern PLACE = Pattern.compile("(?:[A-Z]{2}|\\*)?");
    private static final Pattern STYLE = Pattern.compile("[a-z]{0,20}");

    /** Makes the packages, leaves out those with something wrong, and gives them to the whole app; returns those in use. */
    private static Map<String, JSONObject> use(Map<String, JSONObject> entries, JSONArray groups) {
        Map<String, JSONObject> used = new LinkedHashMap<>();
        Map<String, PhononCatalog.Pack> phonon = new LinkedHashMap<>();
        Map<String, TinyCatalog.Pack> tiny = new LinkedHashMap<>();
        Map<String, NeuralCatalog.Pack> neural = new LinkedHashMap<>();
        Set<String> names = new HashSet<>();
        for (String[] line : PhononCatalog.builtInVoices()) {
            names.add(line[0] + "|" + line[1]);
            taken(names, line[1] + "-" + NeuralVoices.PHONON, line[2] + " (" + NeuralVoices.PHONON + ")");
        }
        for (String name : new String[]{"Khaled", "Nawwar", "Qais", "Ruqayya", "Zaynab", "Linda"}) {
            taken(names, name + "-Neural", name + " (Neural)");
        }
        for (TinyCatalog.Pack p : TinyCatalog.BUILT_IN.values()) {
            for (TinyCatalog.Voice v : p.voices) {
                taken(names, v.code + "-TinyVoca", v.code);
            }
        }
        for (Map.Entry<String, JSONObject> e : entries.entrySet()) {
            JSONObject o = e.getValue();
            if (o.optInt("revision", 1) <= ownRevision(e.getKey())) {
                continue;                                   // the app has it itself since its last update
            }
            Set<String> own = new HashSet<>();
            try {
                String language = o.getString("language");
                if (!LANGUAGE.matcher(language).matches()) {
                    throw new JSONException("language " + language);
                }
                if (UnitsPackageHelper.localeForLanguage(language) == null) {
                    String tag = o.optString("locale", "");
                    if (!TAG_OF_LANGUAGE.matcher(tag).matches()) {
                        throw new JSONException("no locale for " + language);
                    }
                    UnitsPackageHelper.addLanguage(language, tag);
                }
                if (e.getKey().startsWith("phonon-")) {
                    phonon.put(o.getString("id"), phonon(o, language, names, own));
                } else if (e.getKey().startsWith(OWN)) {
                    neural.put(o.getString("id"), neural(o, language, names, own));
                } else {
                    tiny.put(o.getString("id"), tiny(o, language, names, own));
                }
                String sample = o.optString("sampleText", "").trim();
                if (!sample.isEmpty() && sample.length() <= 300) {
                    SAMPLE_TEXTS.put(language.toLowerCase(Locale.ROOT), sample);
                }
                names.addAll(own);
                used.put(e.getKey(), o);
            } catch (Throwable t) {
                Log.w(TAG, "Left out: " + e.getKey(), t);
            }
        }
        boolean nothing = used.isEmpty() && inUse.isEmpty();
        inUse = used;
        groupsInUse = groups;
        if (!nothing) {
            PhononCatalog.publish(phonon);
            NeuralCatalog.publish(neural);
            TinyCatalog.publish(tiny, groups(groups, tiny));
            NeuralPackage.rebuild();
            NeuralVoices.rebuild();
            VoicePackage.rebuild();
            AddedVoices.rebuild();
        }
        return used;
    }

    private static boolean taken(Set<String> names, String id, String name) {
        return !names.add(id.toLowerCase(Locale.ROOT)) | !names.add("=" + name.toLowerCase(Locale.ROOT));
    }

    private static void free(Set<String> names, Set<String> own, String id, String name) throws JSONException {
        if (names.contains(id.toLowerCase(Locale.ROOT)) || names.contains("=" + name.toLowerCase(Locale.ROOT)) || taken(own, id, name)) {
            throw new JSONException("another voice is called " + name);
        }
    }

    private static PhononCatalog.Pack phonon(JSONObject o, String language, Set<String> names, Set<String> own) throws JSONException {
        String code = o.getString("id");
        More more = new More(o);
        PhononCatalog.Pack had = PhononCatalog.BUILT_IN.get(code);
        List<String> before = new ArrayList<>();
        if (had != null) {
            for (String[] line : PhononCatalog.builtInVoices()) {
                if (line[0].equals(code)) {
                    before.add(line[1]);
                }
            }
            same(had.language, language);
        }
        JSONArray voices = o.getJSONArray("voices");
        for (int i = 0; i < voices.length(); i++) {
            JSONObject v = voices.getJSONObject(i);
            String id = v.getString("id");
            String name = v.getString("nameEn").trim();
            String place = v.optString("place", "");
            float speed = Float.parseFloat(v.optString("speed", "1"));
            if (!PHONON_VOICE.matcher(id).matches() || name.isEmpty() || !PLACE.matcher(place).matches() || !(speed >= 0.3f && speed <= 3f)) {
                throw new JSONException("voice " + id);
            }
            if (i >= before.size()) {
                free(names, own, id + "-" + NeuralVoices.PHONON, name + " (" + NeuralVoices.PHONON + ")");
            } else if (!before.get(i).equals(id)) {
                throw new JSONException("the voices must stay in their order: " + id);
            }
            String nameAr = v.optString("nameAr", "").trim();
            more.lines.add(new String[]{code, id, name, nameAr.isEmpty() ? name : nameAr, gender(v), place, String.valueOf(speed)});
        }
        enough(voices, before.size(), had == null ? null : had.sha256, more);
        JSONArray model = o.getJSONArray("model");
        if (model.length() == 0) {
            throw new JSONException("no model");
        }
        Object[] parts = new Object[3 * model.length()];
        for (int i = 0; i < model.length(); i++) {
            JSONObject m = model.getJSONObject(i);
            parts[3 * i] = address(m, "url", false);
            parts[3 * i + 1] = sha(m);
            parts[3 * i + 2] = size(m);
        }
        String entry = o.optString("entry", "").trim();
        double seconds = o.optDouble("sampleSeconds", 2.5);
        if (!(seconds > 0.3 && seconds < 30)) {
            throw new JSONException("sampleSeconds");
        }
        JSONObject recipe = o.getJSONObject("recipe");
        return new PhononCatalog.Pack(seconds, more, code, language, sha(o), size(o), sha(recipe), size(recipe), entry.isEmpty() ? null : entry, parts);
    }

    /** One file for Fasih's own neural engine, with the vocoder that all of these share. */
    private static NeuralCatalog.Pack neural(JSONObject o, String language, Set<String> names, Set<String> own) throws JSONException {
        String key = o.getString("id");
        boolean mixer = key.equals(NeuralPackage.MIXER);
        if (key.equals(NeuralPackage.KHALED) || key.equals(NeuralPackage.LINDA) || key.startsWith("vocos") || key.startsWith("phonon") || key.startsWith("tiny")
                || !language.equals("Arabic") && (mixer || !language.equals("English"))) {
            throw new JSONException("package " + key + " in " + language);
        }
        More more = new More(o);
        JSONObject file = o.getJSONObject("file");
        NeuralCatalog.Pack pack = new NeuralCatalog.Pack(key, language, address(file, "url", false), sha(o), size(o), more);
        List<String> before = mixer ? MIXER : Collections.<String>emptyList();
        JSONArray voices = o.getJSONArray("voices");
        for (int i = 0; i < voices.length(); i++) {
            JSONObject v = voices.getJSONObject(i);
            String id = v.getString("id");
            if (i < before.size()) {
                if (!before.get(i).equals(id)) {
                    throw new JSONException("the voices must stay in their order: " + id);
                }
                continue;
            }
            String name = v.getString("nameEn").trim();
            float speed = Float.parseFloat(v.optString("speed", "1"));
            if (!PHONON_VOICE.matcher(id).matches() || name.isEmpty() || !(speed >= 0.3f && speed <= 3f)) {
                throw new JSONException("voice " + id);
            }
            free(names, own, id + "-Neural", name + " (Neural)");
            String nameAr = v.optString("nameAr", "").trim();
            pack.voices.add(new NeuralCatalog.Voice(id, i, name, nameAr.isEmpty() ? name : nameAr, "f".equals(gender(v)),
                    v.optBoolean("endsOnlyWithFullStop", false), speed));
        }
        enough(voices, before.size(), mixer ? NeuralPackage.MIXER_SHA : null, more);
        if (more.samplesUrl == null || !mixer && voices.length() > 1 && (o.optJSONObject("names") == null || o.optJSONObject("names").optString("en").trim().isEmpty())) {
            throw new JSONException("no samplesUrl or no names");
        }
        return pack;
    }

    private static TinyCatalog.Pack tiny(JSONObject o, String language, Set<String> names, Set<String> own) throws JSONException {
        String key = o.getString("id");
        More more = new More(o);
        TinyCatalog.Pack had = TinyCatalog.BUILT_IN.get(key);
        if (had != null) {
            same(had.language, language);
        }
        int before = had == null ? 0 : had.voices.size();
        JSONArray voices = o.getJSONArray("voices");
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < voices.length(); i++) {
            JSONObject v = voices.getJSONObject(i);
            String code = v.getString("id");
            String style = v.optString("style", "");
            int speaker = v.getInt("speaker");
            if (!ID.matcher(code).matches() || !STYLE.matcher(style).matches() || speaker < 0) {
                throw new JSONException("voice " + code);
            }
            if (i >= before) {
                free(names, own, code + "-TinyVoca", code);
            } else if (!had.voices.get(i).code.equals(code) || had.voices.get(i).speaker != speaker) {
                throw new JSONException("the voices must stay in their order: " + code);
            }
            String gender = v.optString("gender", "");
            all.append(i == 0 ? "" : " ").append(code).append(',').append(gender.isEmpty() ? "" : gender(v)).append(',').append(style).append(',').append(speaker);
        }
        enough(voices, before, had == null ? null : had.sha256, more);
        JSONObject recipe = o.getJSONObject("recipe");
        JSONArray files = o.optJSONArray("model");          // one file, or the model and what is read beside it
        JSONObject model = files != null ? files.getJSONObject(0) : o.getJSONObject("model");
        String family = o.optString("family", "");
        if (!ID.matcher(family).matches()) {
            throw new JSONException("family");
        }
        TinyCatalog.Pack pack = new TinyCatalog.Pack(more, key, language, family, o.getString("author"), o.optString("license", ""),
                o.optString("also", ""), sha(o), size(o), sha(recipe), size(recipe), address(model, "url", false), sha(model), size(model), all.toString());
        for (int i = 1; files != null && i < files.length(); i++) {
            JSONObject f = files.getJSONObject(i);
            pack.alongside.add(new String[]{address(f, "url", false), sha(f), String.valueOf(size(f))});
        }
        return pack;
    }

    /** Only packages that the catalogue added can be in its groups; each that is in none is a group of its own. */
    private static List<TinyCatalog.Group> groups(JSONArray entries, Map<String, TinyCatalog.Pack> tiny) {
        List<TinyCatalog.Group> out = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (TinyCatalog.Group g : TinyCatalog.BUILT_IN_GROUPS) {
            ids.add(g.language + "|" + g.kind);
        }
        Set<String> grouped = new HashSet<>();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject o = entries.optJSONObject(i);
            JSONArray keys = o == null ? null : o.optJSONArray("packages");
            String kind = o == null ? "" : o.optString("kind", "");
            List<TinyCatalog.Pack> packs = new ArrayList<>();
            boolean right = keys != null && keys.length() > 0 && STYLE.matcher(kind).matches();
            for (int k = 0; right && k < keys.length(); k++) {
                String key = keys.optString(k, "");
                TinyCatalog.Pack p = tiny.get(key);
                right = p != null && !TinyCatalog.BUILT_IN.containsKey(key) && !grouped.contains(key) && !packs.contains(p)
                        && (packs.isEmpty() || packs.get(0).language.equals(p.language));
                packs.add(p);
            }
            if (right && (packs.size() == 1 || ids.add(packs.get(0).language + "|" + kind))) {
                out.add(new TinyCatalog.Group(kind, new Words(o), packs));
                for (TinyCatalog.Pack p : packs) {
                    grouped.add(p.key);
                }
            }
        }
        for (TinyCatalog.Pack p : tiny.values()) {
            if (!grouped.contains(p.key) && !TinyCatalog.BUILT_IN.containsKey(p.key)) {
                out.add(new TinyCatalog.Group("", p.more.words, Collections.singletonList(p)));
            }
        }
        return out;
    }

    private static void enough(JSONArray voices, int before, String shaBefore, More more) throws JSONException {
        if (voices.length() == 0 || voices.length() < before) {
            throw new JSONException("voices are missing");
        }
        if (shaBefore != null) {
            more.earlier.put(shaBefore.toLowerCase(Locale.ROOT), before);
        }
    }

    private static void same(String had, String language) throws JSONException {
        if (!had.equals(language)) {
            throw new JSONException("another language: " + language);
        }
    }

    private static String gender(JSONObject v) throws JSONException {
        String g = v.getString("gender");
        if (!g.equals("f") && !g.equals("m")) {
            throw new JSONException("gender " + g);
        }
        return g;
    }

    private static final Pattern SHA = Pattern.compile("[0-9a-f]{64}");

    private static String sha(JSONObject o) throws JSONException {
        String s = o.getString("sha256").trim().toLowerCase(Locale.ROOT);
        if (!SHA.matcher(s).matches()) {
            throw new JSONException("sha256");
        }
        return s;
    }

    private static long size(JSONObject o) throws JSONException {
        long n = o.getLong("sizeBytes");
        if (n <= 0 || n > 1L << 31) {
            throw new JSONException("sizeBytes");
        }
        return n;
    }

    private static String address(JSONObject o, String key, boolean mayLack) throws JSONException {
        String url = o.optString(key, "").trim();
        if (url.isEmpty() && mayLack) {
            return null;
        }
        if (!url.startsWith("https://") || key.equals("samplesUrl") && !url.endsWith("/")) {
            throw new JSONException(key + " " + url);
        }
        return url;
    }
}
