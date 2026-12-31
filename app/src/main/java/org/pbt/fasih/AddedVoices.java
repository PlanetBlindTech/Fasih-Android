package org.pbt.fasih;

import android.content.Context;
import android.content.Intent;
import android.text.TextUtils;
import android.util.Log;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Phonon voices that the person added: cloned or designed at Gradium and downloaded there ("Download for Phonon"), or
 * exported by another Fasih. Such a file is not a model but one voice's few seconds of sound as the model keeps it, 256 KB;
 * the package of a language ({@link PhononCatalog}) speaks with it, any language's. Each has a folder of its own,
 * added_voices/&lt;key&gt;, with the voice, what the person said of it ({@link #INFO}) and a sample for each language.
 * The key is made from the voice's numbers, so the same voice has the same key on every phone, and the settings of a backup
 * find it again.
 */
final class AddedVoices {
    private static final String TAG = "AddedVoices";
    private static final String DIR = "added_voices";
    /** The folder of these voices in an export or a backup. */
    static final String EXPORT_DIR = "phonon-voices";
    static final String INFO = "voice.json";
    private static final String SOUND = "voice.safetensors";
    private static final String TYPE = "fasih-phonon-voice";
    private static final int FORMAT = 1;

    /** The numbers of one step of the recording, and the most steps the engine takes. */
    private static final int WIDTH = 512;
    private static final int MOST_STEPS = 1024;
    private static final int MOST_HEADER = 1 << 20;
    static final int MOST_NAME = 40;

    /** Before it is measured: the middle of the built-in voices' levels. */
    private static final float USUAL_GAIN = -5.5f;

    private AddedVoices() {
    }

    static final class Voice {
        final String key;
        final String name;
        final boolean female;
        /** Codes of {@link PhononCatalog#PACKS}: "ar", "en"... */
        final List<String> languages;
        /** By language: its level in dB, and how much faster it must go to keep up with the others. */
        final Map<String, float[]> measured;
        /** Names it had before: a screen reader may have kept one. */
        final List<String> formerNames;

        Voice(String key, String name, boolean female, List<String> languages, Map<String, float[]> measured, List<String> formerNames) {
            this.key = key;
            this.name = name;
            this.female = female;
            this.languages = Collections.unmodifiableList(languages);
            this.measured = Collections.unmodifiableMap(measured);
            this.formerNames = Collections.unmodifiableList(formerNames);
        }

        float gain(String code) {
            float[] m = measured.get(code);
            return m == null ? USUAL_GAIN : m[0];
        }

        float speed(String code) {
            float[] m = measured.get(code);
            return m == null ? 1f : m[1];
        }

        String id(String code) {
            return "Added-" + key + "-" + code;
        }

        /** "العربية، الإنجليزية". */
        String languageNames(Context context) {
            return AddedVoices.languageNames(context, languages);
        }

        boolean anyLanguageHere(Context context) {
            return languages.size() > missing(context).size();
        }

        /** Its languages whose package is not on the phone. */
        List<String> missing(Context context) {
            List<String> out = new ArrayList<>();
            for (String code : languages) {
                if (!NeuralPackage.isInstalled(context, NeuralPackage.phononPack(code))) {
                    out.add(code);
                }
            }
            return out;
        }
    }

    /** Brings what a voice lacks in the languages whose package is here, and shows it in the lists. Not for the main thread. */
    static void complete(Context context, Voice v) {
        Context app = context.getApplicationContext();
        boolean brought = false;
        for (String code : v.languages) {
            if (NeuralPackage.isInstalled(app, NeuralPackage.phononPack(code)) && !NeuralPackage.hasMatrix(app, code)) {
                brought |= NeuralPackage.bringMatrix(app, code, new AtomicBoolean(false));
            }
        }
        if (brought) {
            tell(app);
        }
    }

    /** Whether a voice has a package on the phone that only waits for its matrix. */
    static boolean waits(Context context, Voice v) {
        for (String code : v.languages) {
            if (NeuralPackage.isInstalled(context, NeuralPackage.phononPack(code)) && !NeuralPackage.hasMatrix(context, code)) {
                return true;
            }
        }
        return false;
    }

    static String languageNames(Context context, List<String> codes) {
        List<String> names = new ArrayList<>();
        for (String code : codes) {
            names.add(VoiceCatalog.getLocalizedLanguageName(context, PhononCatalog.PACKS.get(code).language));
        }
        return TextUtils.join(context.getString(R.string.voice_label_separator), names);
    }

    // The voices on the phone

    private static final class State {
        final List<Voice> voices;
        final Map<String, NeuralVoices.Spec> byName = new HashMap<>();
        final List<NeuralVoices.Spec> specs = new ArrayList<>();

        State(List<Voice> voices) {
            this.voices = voices;
            for (Voice v : voices) {
                for (String code : v.languages) {
                    NeuralVoices.Spec s = new NeuralVoices.Spec(v, PhononCatalog.PACKS.get(code));
                    specs.add(s);
                    put(s.id, s);
                    put(s.systemName(), s);
                }
            }
            // the names it was known by before come last: they never take the place of a voice that has them now
            for (NeuralVoices.Spec s : specs) {
                for (String name : s.added.formerNames) {
                    put(NeuralVoices.addedSystemName(name, s.phonon), s);
                }
            }
        }

        private void put(String name, NeuralVoices.Spec s) {
            String n = name.trim().toLowerCase(Locale.ROOT);
            if (!byName.containsKey(n)) {
                byName.put(n, s);
            }
        }
    }

    private static final State NONE = new State(Collections.<Voice>emptyList());
    private static volatile State state;
    private static final Object LOCK = new Object();
    private static volatile int revision;

    private static State state() {
        State s = state;
        if (s != null) {
            return s;
        }
        Context app = FasihCache.app();
        if (app == null) {
            return NONE;                            // asked too early: read when there is an app
        }
        synchronized (LOCK) {
            if (state == null) {
                state = read(app);
            }
            return state;
        }
    }

    private static State read(Context app) {
        List<Voice> voices = new ArrayList<>();
        try {
            File[] folders = dir(app).listFiles();
            for (int i = 0; folders != null && i < folders.length; i++) {
                String name = folders[i].getName();
                if (!folders[i].isDirectory() || name.endsWith(".tmp")) {
                    continue;
                }
                Voice v = readInfo(folders[i], name);
                if (v != null && new File(folders[i], SOUND).length() > WIDTH * 4L) {
                    voices.add(v);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "The added voices could not be read", t);
        }
        Collections.sort(voices, (a, b) -> a.name.compareToIgnoreCase(b.name));
        return voices.isEmpty() ? NONE : new State(Collections.unmodifiableList(voices));
    }

    /** The voice of this name or id, in lower case; null when it is none of them. */
    static NeuralVoices.Spec find(String lowerCaseName) {
        State s = state();
        return s.byName.isEmpty() ? null : s.byName.get(lowerCaseName);
    }

    static List<NeuralVoices.Spec> specs() {
        return state().specs;
    }

    static List<Voice> all() {
        return state().voices;
    }

    static Voice get(String key) {
        for (Voice v : all()) {
            if (v.key.equals(key)) {
                return v;
            }
        }
        return null;
    }

    /** Changes with every change to these voices. */
    static int revision() {
        return revision;
    }

    private static File dir(Context context) {
        return new File(context.getFilesDir(), DIR);
    }

    static File folder(Context context, String key) {
        return new File(dir(context), key);
    }

    /** Its sample in a language, or null while there is none. */
    static File sample(Context context, String key, String code) {
        File f = new File(folder(context, key), sampleName(code));
        return f.length() > 1000 ? f : null;
    }

    private static String sampleName(String code) {
        return "sample-" + code + ".mp3";
    }

    // What the person says of a voice

    static Voice readInfo(File folder, String key) {
        try {
            File file = new File(folder, INFO);
            if (!file.isFile() || file.length() > 64 * 1024 || !isKey(key)) {
                return null;
            }
            JSONObject o = new JSONObject(new String(bytes(new FileInputStream(file), 64 * 1024), StandardCharsets.UTF_8));
            if (!TYPE.equals(o.optString("type"))) {
                return null;
            }
            String name = cleanName(o.optString("name", ""));
            Set<String> languages = new LinkedHashSet<>();
            JSONArray codes = o.optJSONArray("languages");
            for (int i = 0; codes != null && i < codes.length(); i++) {
                String code = codes.optString(i, "");
                if (NeuralPackage.takesAdded(code)) {
                    languages.add(code);
                }
            }
            if (name.isEmpty() || languages.isEmpty()) {
                return null;
            }
            Map<String, float[]> measured = new HashMap<>();
            JSONObject levels = o.optJSONObject("levels");
            for (String code : languages) {
                JSONArray m = levels == null ? null : levels.optJSONArray(code);
                if (m != null && m.length() == 2) {
                    float gain = (float) m.optDouble(0, Double.NaN);
                    float speed = (float) m.optDouble(1, Double.NaN);
                    if (gain >= LOWEST_GAIN && gain <= HIGHEST_GAIN && speed >= SLOWEST && speed <= FASTEST) {
                        measured.put(code, new float[]{gain, speed});
                    }
                }
            }
            List<String> former = new ArrayList<>();
            JSONArray names = o.optJSONArray("formerNames");
            for (int i = 0; names != null && i < names.length() && former.size() < 10; i++) {
                String n = cleanName(names.optString(i, ""));
                if (!n.isEmpty()) {
                    former.add(n);
                }
            }
            return new Voice(key, name, "female".equals(o.optString("gender")), new ArrayList<>(languages), measured, former);
        } catch (Throwable t) {
            Log.w(TAG, "An added voice could not be read: " + key, t);
            return null;
        }
    }

    private static void writeInfo(File folder, Voice v) throws IOException {
        try {
            JSONObject o = new JSONObject();
            o.put("type", TYPE);
            o.put("format", FORMAT);
            o.put("id", v.key);
            o.put("engine", "Phonon");
            o.put("name", v.name);
            o.put("gender", v.female ? "female" : "male");
            o.put("languages", new JSONArray(v.languages));
            JSONObject levels = new JSONObject();
            for (Map.Entry<String, float[]> e : v.measured.entrySet()) {
                levels.put(e.getKey(), new JSONArray().put((double) e.getValue()[0]).put((double) e.getValue()[1]));
            }
            o.put("levels", levels);
            o.put("formerNames", new JSONArray(v.formerNames));
            replace(new File(folder, INFO), o.toString(1).getBytes(StandardCharsets.UTF_8));
        } catch (org.json.JSONException e) {
            throw new IOException(e);
        }
    }

    /** Written beside and then put in place, so a phone that goes off in the middle leaves the old file or the new one. */
    private static void replace(File file, byte[] data) throws IOException {
        File next = new File(file.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(next)) {
            out.write(data);
            out.getFD().sync();
        }
        if (!next.renameTo(file)) {
            next.delete();
            throw new IOException("could not write " + file.getName());
        }
    }

    /** What the person typed, on one line, without signs that the lists and the settings use themselves. */
    static String cleanName(String typed) {
        String n = typed == null ? "" : typed.replaceAll("[\\p{Cntrl}|/\\\\\u200E\u200F\u202A-\u202E\u2066-\u2069]", " ")
                .replaceAll("\\s+", " ").trim();
        if (n.length() > MOST_NAME) {
            n = n.substring(0, Character.isHighSurrogate(n.charAt(MOST_NAME - 1)) ? MOST_NAME - 1 : MOST_NAME).trim();
        }
        return n;
    }

    /** Another added voice with this name, or null; {@code key}: the voice that asks. */
    static Voice named(String name, String key) {
        for (Voice v : all()) {
            if (!v.key.equals(key) && VoiceSearch.fold(v.name).equals(VoiceSearch.fold(name))) {
                return v;
            }
        }
        return null;
    }

    private static boolean isTaken(String name, String key) {
        if (named(name, key) != null) {
            return true;
        }
        String folded = VoiceSearch.fold(name);
        for (NeuralVoices.Spec s : NeuralVoices.specs()) {
            if (s.phonon != null && (VoiceSearch.fold(s.nameAr).equals(folded) || VoiceSearch.fold(s.nameEn).equals(folded))) {
                return true;
            }
        }
        return false;
    }

    /** {@code name}, or "name 2", "name 3" when another Phonon voice has it: two voices are never known by one name. */
    private static String ownName(String name, String key) {
        String n = name;
        for (int i = 2; isTaken(n, key) && i < 1000; i++) {
            String end = " " + i;
            n = (name.length() + end.length() > MOST_NAME ? name.substring(0, MOST_NAME - end.length()).trim() : name) + end;
        }
        return n;
    }

    // Adding, changing, deleting

    /** Puts a new voice in place under a name of its own. */
    static Voice add(Context context, float[] frames, String name, boolean female, List<String> languages) throws IOException {
        Context app = context.getApplicationContext();
        String key = keyOf(frames);
        final Voice added;
        synchronized (LOCK) {
            Voice v = new Voice(key, ownName(cleanName(name), key), female, new ArrayList<>(languages), new HashMap<String, float[]>(), new ArrayList<String>());
            File next = newFolder(app, key);
            write(new File(next, SOUND), frames);
            writeInfo(next, v);
            put(app, next, key);
            reload(app);
            added = v;
        }
        tell(app);
        settle(app);
        return added;
    }

    static void change(Context context, String key, String name, boolean female, List<String> languages) throws IOException {
        Context app = context.getApplicationContext();
        List<String> gone = new ArrayList<>();
        synchronized (LOCK) {
            Voice old = get(key);
            if (old == null) {
                throw new IOException("the voice is no longer there");
            }
            String now = cleanName(name);
            now = now.equals(old.name) ? now : ownName(now, key);
            List<String> former = new ArrayList<>(old.formerNames);
            former.remove(now);
            if (!now.equals(old.name) && !former.contains(old.name)) {
                former.add(0, old.name);
            }
            Map<String, float[]> measured = new HashMap<>();
            for (String code : languages) {
                if (old.measured.containsKey(code)) {
                    measured.put(code, old.measured.get(code));
                }
            }
            for (String code : old.languages) {
                if (!languages.contains(code)) {
                    gone.add(old.id(code));
                    new File(folder(app, key), sampleName(code)).delete();
                }
            }
            writeInfo(folder(app, key), new Voice(key, now, female, new ArrayList<>(languages), measured, former.subList(0, Math.min(10, former.size()))));
            reload(app);
        }
        forget(app, gone);
        settle(app);
    }

    static boolean delete(Context context, String key) {
        Context app = context.getApplicationContext();
        List<String> gone = new ArrayList<>();
        boolean ok;
        synchronized (LOCK) {
            Voice v = get(key);
            if (v == null) {
                return true;
            }
            for (String code : v.languages) {
                gone.add(v.id(code));
            }
            // renamed first: whatever happens to the rest, the voice is gone at once and whole
            File out = new File(dir(app), key + ".tmp");
            VoiceManagerHelper.deleteRecursive(out);
            ok = folder(app, key).renameTo(out) || VoiceManagerHelper.deleteRecursive(folder(app, key));
            VoiceManagerHelper.deleteRecursive(out);
            reload(app);
        }
        forget(app, gone);
        return ok;
    }

    /** The choices that named these voices go back to others. */
    private static void forget(Context app, final List<String> ids) {
        if (!ids.isEmpty()) {
            NeuralPackage.forgetChoices(app, value -> {
                for (String id : ids) {
                    if (id.equalsIgnoreCase(value)) {
                        return true;
                    }
                }
                return false;
            });
        }
        tell(app);
    }

    private static File newFolder(Context app, String key) throws IOException {
        File next = new File(dir(app), key + ".tmp");
        VoiceManagerHelper.deleteRecursive(next);
        if (!next.mkdirs()) {
            throw new IOException("no folder for the voice");
        }
        return next;
    }

    private static void put(Context app, File next, String key) throws IOException {
        File place = folder(app, key);
        VoiceManagerHelper.deleteRecursive(place);
        if (!next.renameTo(place)) {
            VoiceManagerHelper.deleteRecursive(next);
            throw new IOException("the voice could not be put in place");
        }
    }

    /** Called with the lock held; {@link #tell} comes after it, without the lock: the lists have a lock of their own. */
    private static void reload(Context app) {
        state = read(app);
        revision++;
        FRAMES.clear();
    }

    /** To be called when {@link PublishedVoices} changed the catalogues: read again when they are asked for. */
    static void rebuild() {
        synchronized (LOCK) {
            if (state != null) {
                state = null;
                revision++;
            }
        }
    }

    private static void tell(Context app) {
        FasihCache.invalidate();
        ScriptVoices.settle(app);
        try {
            LocalBroadcastManager.getInstance(app).sendBroadcast(new Intent(RHVoiceService.ACTION_CONFIG_CHANGE));
        } catch (Throwable ignored) {
        }
    }

    // Exporting and importing

    static String exportPath(String key) {
        return EXPORT_DIR + "/" + key;
    }

    /** The voices of an unpacked archive: their folders, by key. */
    static List<Voice> inside(File stage) {
        List<Voice> out = new ArrayList<>();
        File[] folders = new File(stage, EXPORT_DIR).listFiles();
        for (int i = 0; folders != null && i < folders.length; i++) {
            Voice v = folders[i].isDirectory() ? readInfo(folders[i], folders[i].getName()) : null;
            if (v != null && new File(folders[i], SOUND).isFile()) {
                out.add(v);
            }
        }
        return out;
    }

    /** Installs a voice from its folder in an unpacked archive; {@code replaces}: the key of the voice whose place it takes, or null. */
    static boolean installFrom(Context context, File root, String key, String replaces) {
        Context app = context.getApplicationContext();
        try {
            float[] frames = read(new FileInputStream(new File(root, SOUND)));
            Voice v = readInfo(root, key);
            if (v == null || !key.equals(keyOf(frames))) {
                return false;                       // damaged on the way, or not the voice it says it is
            }
            String name = v.name;
            if (replaces != null && !replaces.equals(key)) {
                delete(app, replaces);
            }
            synchronized (LOCK) {
                File next = newFolder(app, key);
                write(new File(next, SOUND), frames);
                writeInfo(next, new Voice(key, ownName(name, key), v.female, v.languages, v.measured, v.formerNames));
                for (String code : v.languages) {
                    File sample = new File(root, sampleName(code));
                    if (sample.length() > 1000 && sample.length() < 2 << 20) {
                        CadencePackage.copy(sample, new File(next, sampleName(code)));
                    }
                }
                put(app, next, key);
                reload(app);
            }
            // the matrices that came with it, when it was exported with its packages
            for (String code : v.languages) {
                if (!NeuralPackage.hasMatrix(app, code)) {
                    NeuralPackage.takeMatrix(app, code, new File(root.getParentFile().getParentFile(),
                            NeuralPackage.exportPath(NeuralPackage.phononPack(code)) + "/" + NeuralPackage.matrixFile(app, code).getName()));
                }
            }
            complete(app, v);
            tell(app);
            settle(app);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "An added voice could not be imported: " + key, t);
            return false;
        }
    }

    /** A sample inside an unpacked archive, or null. */
    static File sampleIn(File root, Voice v) {
        for (String code : v.languages) {
            File f = new File(root, sampleName(code));
            if (f.length() > 1000) {
                return f;
            }
        }
        return null;
    }

    // The voice file: safetensors with one tensor, "speaker_wavs", 1 x 512 x steps

    /** Whether a file begins as a safetensors file: the length of its description, then the description. */
    static boolean looksLikeOne(byte[] head, int n) {
        if (n < 10 || head[8] != '{') {
            return false;
        }
        long length = ByteBuffer.wrap(head, 0, 8).order(ByteOrder.LITTLE_ENDIAN).getLong();
        return length >= 2 && length <= 16L << 20;
    }

    static boolean looksLikeOne(File file) {
        byte[] head = new byte[16];
        try (InputStream in = new FileInputStream(file)) {
            int n = 0;
            for (int r; n < head.length && (r = in.read(head, n, head.length - n)) > 0; ) {
                n += r;
            }
            return looksLikeOne(head, n);
        } catch (IOException e) {
            return false;
        }
    }

    /** The voice of a file, its steps one after the other; an exception for anything that is not one whole voice. Closes the stream. */
    static float[] read(InputStream stream) throws IOException {
        try (InputStream in = stream) {
            ByteBuffer first = ByteBuffer.wrap(exactly(in, 8)).order(ByteOrder.LITTLE_ENDIAN);
            long length = first.getLong();
            if (length < 2 || length > MOST_HEADER) {
                throw new IOException("not a voice file");
            }
            JSONObject header = new JSONObject(new String(exactly(in, (int) length), StandardCharsets.UTF_8));
            JSONObject t = header.optJSONObject("speaker_wavs");
            if (t == null) {
                throw new IOException("no speaker_wavs in the file");
            }
            JSONArray shape = t.getJSONArray("shape");
            int axis = shape.length() == 3 && shape.getInt(0) == 1 ? 1 : shape.length() == 2 ? 0 : -1;
            int steps = axis < 0 || shape.getInt(axis) != WIDTH ? 0 : shape.getInt(axis + 1);
            String type = t.getString("dtype");
            int size = "F32".equals(type) ? 4 : "F16".equals(type) || "BF16".equals(type) ? 2 : 0;
            JSONArray offsets = t.getJSONArray("data_offsets");
            long from = offsets.getLong(0);
            long bytes = offsets.getLong(1) - from;
            if (steps < 1 || steps > MOST_STEPS || size == 0 || from < 0 || from > 64L << 20 || bytes != (long) size * WIDTH * steps) {
                throw new IOException("another kind of voice: " + type + " " + shape);
            }
            skip(in, from);
            ByteBuffer b = ByteBuffer.wrap(exactly(in, (int) bytes)).order(ByteOrder.LITTLE_ENDIAN);
            float[] frames = new float[WIDTH * steps];
            double power = 0;
            for (int c = 0; c < WIDTH; c++) {
                for (int s = 0; s < steps; s++) {
                    float x = size == 4 ? b.getFloat() : "BF16".equals(type) ? Float.intBitsToFloat((b.getShort() & 0xFFFF) << 16) : half(b.getShort());
                    if (!(Math.abs(x) <= 100f)) {
                        throw new IOException("damaged voice");
                    }
                    frames[s * WIDTH + c] = x;
                    power += (double) x * x;
                }
            }
            if (power < 0.001 * frames.length) {
                throw new IOException("empty voice");
            }
            return frames;
        } catch (org.json.JSONException | RuntimeException e) {
            throw new IOException("not a voice file", e);
        }
    }

    static void write(File file, float[] frames) throws IOException {
        int steps = frames.length / WIDTH;
        StringBuilder header = new StringBuilder("{\"speaker_wavs\":{\"dtype\":\"F32\",\"shape\":[1," + WIDTH + "," + steps + "],\"data_offsets\":[0," + 4L * frames.length + "]}}");
        while (header.length() % 8 != 0) {
            header.append(' ');
        }
        ByteBuffer b = ByteBuffer.allocate(8 + header.length() + 4 * frames.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putLong(header.length()).put(header.toString().getBytes(StandardCharsets.US_ASCII));
        for (int c = 0; c < WIDTH; c++) {
            for (int s = 0; s < steps; s++) {
                b.putFloat(frames[s * WIDTH + c]);
            }
        }
        replace(file, b.array());
    }

    private static float half(short h) {
        int e = h >> 10 & 31;
        int m = h & 1023;
        float v = e == 0 ? m * 0x1p-24f : e == 31 ? Float.NaN : (float) ((1024 + m) * Math.pow(2, e - 25));
        return h < 0 ? -v : v;
    }

    private static boolean isKey(String key) {
        return key != null && key.matches("[0-9a-f]{16}");
    }

    static String keyOf(float[] frames) {
        try {
            ByteBuffer b = ByteBuffer.allocate(4 * frames.length).order(ByteOrder.LITTLE_ENDIAN);
            b.asFloatBuffer().put(frames);
            byte[] sum = MessageDigest.getInstance("SHA-256").digest(b.array());
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                s.append(String.format(Locale.ROOT, "%02x", sum[i]));
            }
            return s.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] exactly(InputStream in, int n) throws IOException {
        byte[] out = new byte[n];
        for (int at = 0; at < n; ) {
            int r = in.read(out, at, n - at);
            if (r < 0) {
                throw new IOException("the file is cut short");
            }
            at += r;
        }
        return out;
    }

    private static void skip(InputStream in, long n) throws IOException {
        byte[] buffer = new byte[8192];
        while (n > 0) {
            int r = in.read(buffer, 0, (int) Math.min(n, buffer.length));
            if (r < 0) {
                throw new IOException("the file is cut short");
            }
            n -= r;
        }
    }

    private static byte[] bytes(InputStream stream, int most) throws IOException {
        try (InputStream in = stream) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) > 0; ) {
                out.write(buffer, 0, n);
                if (out.size() > most) {
                    throw new IOException("too large");
                }
            }
            return out.toByteArray();
        }
    }

    // Speaking

    private static final Map<String, float[]> FRAMES = new ConcurrentHashMap<>();

    /** The voice's numbers for the engine; the last voices' are kept. */
    static float[] frames(Context context, String key) throws IOException {
        float[] f = FRAMES.get(key);
        if (f == null) {
            f = read(new FileInputStream(new File(folder(context, key), SOUND)));
            if (FRAMES.size() > 7) {
                FRAMES.clear();
            }
            FRAMES.put(key, f);
        }
        return f;
    }

    /**
     * The voice as the model of a language takes it: {@link #frames} times that model's own matrix ({@link NeuralPackage#matrixFile},
     * the model's "speaker_wavs.output_proj"; the voices inside the packages were multiplied when they were made).
     */
    static float[] framesFor(Context context, String key, String code) throws IOException {
        String name = key + "-" + code;
        float[] f = FRAMES.get(name);
        if (f == null) {
            f = projected(context, frames(context, key), code);
            FRAMES.put(name, f);
        }
        return f;
    }

    private static float[] projected(Context context, float[] frames, String code) throws IOException {
        File file = NeuralPackage.matrixFile(context, code);
        byte[] m;
        try (InputStream in = new org.tukaani.xz.XZInputStream(new java.io.BufferedInputStream(new FileInputStream(file)))) {
            m = exactly(in, 2 * WIDTH * WIDTH);
        } catch (IOException e) {
            file.delete();                          // damaged since: it is brought again
            throw e;
        }
        float[] matrix = new float[WIDTH * WIDTH];
        for (int i = 0; i < matrix.length; i++) {
            matrix[i] = Float.intBitsToFloat((m[i] & 255) << 24 | (m[matrix.length + i] & 255) << 16);
        }
        float[] out = new float[frames.length];
        for (int at = 0; at < frames.length; at += WIDTH) {
            for (int r = 0; r < WIDTH; r++) {
                int row = r * WIDTH;
                float a = 0;
                float b = 0;
                float c = 0;
                float d = 0;
                for (int i = 0; i < WIDTH; i += 4) {
                    a += matrix[row + i] * frames[at + i];
                    b += matrix[row + i + 1] * frames[at + i + 1];
                    c += matrix[row + i + 2] * frames[at + i + 2];
                    d += matrix[row + i + 3] * frames[at + i + 3];
                }
                out[at + r] = a + b + c + d;
            }
        }
        return out;
    }

    // Measuring: every voice as loud and as fast as Fasih's others

    private static final float LOWEST_GAIN = -25f;
    private static final float HIGHEST_GAIN = 15f;
    private static final float SLOWEST = 0.7f;
    private static final float FASTEST = 1.4f;
    private static final int RATE = 24000;
    /** The level of Fasih's neural voices. */
    private static final double LEVEL = -25.5;

    /** What the voice needs from the internet, once for each language, could not be brought. */
    static final class NoConnection extends IOException {
        NoConnection() {
            super("the model's matrix is not here and could not be downloaded");
        }
    }

    static final class Trial {
        final short[] sound;
        final float gain;
        final float speed;

        Trial(short[] sound, float gain, float speed) {
            this.sound = sound;
            this.gain = gain;
            this.speed = speed;
        }
    }

    /**
     * Speaks the sample sentence of a language with a voice, in an engine of its own: the one that speaks for the screen
     * reader is never kept waiting. Null when it was cancelled; an exception when it cannot be done.
     */
    static Trial tryOut(Context context, String code, float[] frames, final AtomicBoolean cancelled) throws IOException {
        PhononCatalog.Pack p = PhononCatalog.PACKS.get(code);
        if (!NeuralPackage.bringMatrix(context, code, cancelled)) {
            if (cancelled.get()) {
                return null;
            }
            throw new NoConnection();
        }
        String text = VoiceCatalog.getSampleTextForLanguage(p.language);
        List<String> parts = "Arabic".equals(p.language) ? NeuralPhrasing.phononParts(text) : Collections.singletonList(text);
        NeuralEngine engine = new NeuralEngine(NeuralPackage.voiceFile(context, NeuralPackage.phononPack(code)).getAbsolutePath(), null);
        try {
            int speaker = engine.guest("", projected(context, frames, code), 0f);
            final ShortSink sound = new ShortSink(20 * RATE);
            double seconds = 0;
            for (int i = 0; i < parts.size(); i++) {
                if (i > 0) {
                    sound.sound(new short[RATE / 1000 * NeuralPhrasing.pauseMs(1.0)]);
                }
                final int from = sound.size;
                int result = engine.speak(parts.get(i), speaker, 1f, 1f, NeuralVoices.DEFAULT_MAX_PACE / 10f, NeuralVoices.DEFAULT_DENOISE, RATE,
                        NeuralEngine.HOLD_UNTIL_SAFE, samples -> !cancelled.get() && sound.sound(samples));
                if (cancelled.get()) {
                    return null;
                }
                if (result < 0) {
                    throw new IOException(engine.lastError());
                }
                seconds += spoken(sound.data, from, sound.size) / (double) RATE;
            }
            double loud = Loudness.of(sound.data, sound.size, RATE);
            if (Double.isNaN(loud) || seconds < 0.5) {
                throw new IOException("the voice said nothing");
            }
            float gain = (float) Math.max(LOWEST_GAIN, Math.min(HIGHEST_GAIN, LEVEL - loud));
            float speed = (float) (seconds / p.sampleSeconds);
            // one sentence tells a voice's pace to a tenth or so; only what is well outside of that is put right
            speed = Math.abs(speed - 1) <= 0.12f ? 1f : Math.max(0.8f, Math.min(1.3f, speed));
            short[] out = new short[sound.size];
            double factor = Math.pow(10, gain / 20);
            for (int i = 0; i < out.length; i++) {
                out[i] = (short) Math.max(-32768, Math.min(32767, Math.round(sound.data[i] * factor)));
            }
            return new Trial(out, Math.round(gain * 10) / 10f, Math.round(speed * 100) / 100f);
        } finally {
            engine.close();
        }
    }

    private static final class ShortSink {
        short[] data;
        int size;
        private final int most;

        ShortSink(int most) {
            this.most = most;
            data = new short[Math.min(most, 1 << 17)];
        }

        boolean sound(short[] s) {
            int n = Math.min(s.length, most - size);
            if (size + n > data.length) {
                data = java.util.Arrays.copyOf(data, Math.min(most, Math.max(size + n, data.length * 2)));
            }
            System.arraycopy(s, 0, data, size, n);
            size += n;
            return size < most;
        }
    }

    /** From the first sound to the last. */
    private static int spoken(short[] x, int from, int to) {
        int a = from;
        while (a < to && Math.abs(x[a]) <= 327) {
            a++;
        }
        int b = to;
        while (b > a && Math.abs(x[b - 1]) <= 327) {
            b--;
        }
        return b - a;
    }

    static void writeSample(File file, short[] sound) throws IOException {
        File next = new File(file.getPath() + ".tmp");
        AudioFileWriter out = AudioFileWriter.open(next, AudioFileWriter.mp3Available() ? AudioFileWriter.MP3 : AudioFileWriter.WAV, RATE);
        try {
            out.write(sound, sound.length);
            out.close();
        } catch (IOException | RuntimeException e) {
            out.abandon();
            next.delete();
            throw e;
        }
        if (!next.renameTo(file)) {
            next.delete();
            throw new IOException("no sample");
        }
    }

    private static final ExecutorService MEASURER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(() -> {
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            } catch (Throwable ignored) {
            }
            r.run();
        }, "Fasih-Added-Voices");
        t.setDaemon(true);
        return t;
    });
    /** Tried while the app runs, so one that cannot be measured is not tried again and again. */
    private static final Set<String> TRIED = Collections.synchronizedSet(new HashSet<String>());

    /** Measures, in the background, what has not been measured yet and can be now: a voice just added, a package just downloaded. */
    static void settle(Context context) {
        final Context app = context.getApplicationContext();
        if (!NeuralEngine.isSupported()) {
            return;
        }
        for (final Voice v : all()) {
            for (final String code : v.languages) {
                if ((v.measured.containsKey(code) && sample(app, v.key, code) != null && NeuralPackage.hasMatrix(app, code))
                        || !NeuralPackage.isInstalled(app, NeuralPackage.phononPack(code)) || !TRIED.add(v.key + code)) {
                    continue;
                }
                MEASURER.execute(() -> {
                    try {
                        if (!NeuralPackage.isInstalled(app, NeuralPackage.phononPack(code))) {
                            TRIED.remove(v.key + code);
                            return;
                        }
                        if (!NeuralPackage.hasMatrix(app, code)) {
                            if (!NeuralPackage.bringMatrix(app, code, new AtomicBoolean(false))) {
                                TRIED.remove(v.key + code);
                                waitForNetwork(app);
                                return;
                            }
                            tell(app);              // now it can speak
                        }
                        Voice now = get(v.key);
                        if (now != null && (!now.measured.containsKey(code) || sample(app, v.key, code) == null)) {
                            Trial t = tryOut(app, code, frames(app, v.key), new AtomicBoolean(false));
                            keep(app, v.key, code, t);
                        }
                    } catch (Throwable t) {
                        Log.w(TAG, "An added voice could not be measured: " + v.key + " " + code, t);
                    }
                });
            }
        }
    }

    private static final AtomicBoolean WAITING = new AtomicBoolean(false);

    /** Goes on with what the voices still lack as soon as the phone is on the internet again. */
    private static void waitForNetwork(final Context app) {
        if (!WAITING.compareAndSet(false, true)) {
            return;
        }
        try {
            final android.net.ConnectivityManager manager = (android.net.ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            manager.registerNetworkCallback(new android.net.NetworkRequest.Builder()
                    .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), new android.net.ConnectivityManager.NetworkCallback() {
                private boolean over;

                @Override
                public synchronized void onAvailable(android.net.Network network) {
                    if (over) {
                        return;
                    }
                    over = true;
                    try {
                        manager.unregisterNetworkCallback(this);
                    } catch (Throwable ignored) {
                    }
                    // not at once: a connection takes a moment to work, and one that does not work is not asked again and again
                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                        WAITING.set(false);
                        settle(app);
                    }, RETRY_MS);
                }
            });
        } catch (Throwable t) {
            WAITING.set(false);
        }
    }

    private static final long RETRY_MS = 20000;

    /** Keeps what a trial found, unless the voice has gone or changed its languages since. */
    static void keep(Context app, String key, String code, Trial t) throws IOException {
        synchronized (LOCK) {
            Voice v = get(key);
            if (v == null || !v.languages.contains(code)) {
                return;
            }
            Map<String, float[]> measured = new HashMap<>(v.measured);
            if (!measured.containsKey(code)) {
                measured.put(code, new float[]{t.gain, t.speed});
            }
            writeSample(new File(folder(app, key), sampleName(code)), t.sound);
            writeInfo(folder(app, key), new Voice(v.key, v.name, v.female, v.languages, measured, v.formerNames));
            TRIED.add(key + code);
            state = read(app);
            revision++;
        }
        FasihCache.invalidate();
    }

    /** A package was deleted: its voices are measured again only if they never were. */
    static void packageGone(String code) {
        for (Voice v : all()) {
            TRIED.remove(v.key + code);
        }
    }

    /** What a delete or an add that was cut short left behind. */
    static void sweep(Context context) {
        File[] folders = dir(context).listFiles();
        for (int i = 0; folders != null && i < folders.length; i++) {
            if (folders[i].getName().endsWith(".tmp")) {
                synchronized (LOCK) {
                    VoiceManagerHelper.deleteRecursive(folders[i]);
                }
            }
        }
    }
}
