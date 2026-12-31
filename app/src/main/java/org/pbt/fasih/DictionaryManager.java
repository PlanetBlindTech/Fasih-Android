package org.pbt.fasih;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The dictionaries of Fasih:
 * 1. Default Dictionary (Assets: Dictionaries/Default-dic.json) - Chars, Diacritics, Symbols, Currencies, Abbreviations, Phrase Rules.
 * 2. Custom User Dictionary (Files: user_dictionary.json) - User custom pronunciations & flexible Arabic regex matching.
 * 3. Emoji Dictionary (Assets: Dictionaries/emojis.json) - High-performance prefix-tree (Trie) emoji replacement.
 */
public final class DictionaryManager {

    private static final String TAG = "DictionaryManager";
    private static final String DEFAULT_DIC_ASSET = "Dictionaries/Default-dic.json";
    private static final String EMOJI_ASSET = "Dictionaries/emojis.json";
    private static final String USER_DIC_FILE = "user-dic.json";
    private static final String USER_DIC_DIR = "Dictionaries";

    public static final String PREF_READ_EMOJIS = "read_emojis";

    public static class CompiledRule {
        final String original;
        final String replacement;
        final Pattern pattern;
        final char filterChar;
        /**
         * Pieces of the key that every match contains, in the form {@link #canonicalBare} gives a
         * text (see {@link #anchorsOf}); empty when the key has none. A text whose canonical form
         * lacks one of them cannot match, so the rule is skipped without running its pattern.
         */
        final String[] anchors;

        CompiledRule(String orig, String repl, Pattern pattern) {
            this.original = orig;
            this.replacement = repl;
            this.pattern = pattern;

            char found = 0;
            String clean = orig.replaceAll("[\\u064B-\\u065F\\u0670\\u0640]", "").trim();
            for (int i = 0; i < clean.length(); i++) {
                char c = clean.charAt(i);
                if ("بتثجحخدذرزسشصضطظعغفقكلمنهة".indexOf(c) != -1) {
                    found = c;
                    break;
                }
            }
            this.filterChar = found;
            this.anchors = anchorsOf(orig);
        }
    }

    /** The marks {@link FasihPrepHelper#buildFlexibleRegexFasih} lets appear between the letters of a key. */
    static boolean isFlexibleMark(char c) {
        return (c >= '\u064B' && c <= '\u065F') || c == '\u0670' || c == '\u0640';
    }

    /**
     * One letter for each group of letters a rule pattern treats as the same: the patterns of
     * {@link FasihPrepHelper#buildFlexibleRegexFasih} let ا match ٱ, أ and إ match ا, ي match ى,
     * و match ؤ and ئ match ء. Whenever a pattern letter matches a text letter, both map to the
     * same letter here.
     */
    static char canonicalLetter(char c) {
        switch (c) {
            case 'ٱ': case 'أ': case 'إ':
                return 'ا';
            case 'ى':
                return 'ي';
            case 'ؤ':
                return 'و';
            case 'ئ':
                return 'ء';
            default:
                return c;
        }
    }

    /** {@code text} without diacritics and tatweel, its letters in {@link #canonicalLetter} form. */
    static String canonicalBare(CharSequence text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!isFlexibleMark(c)) {
                out.append(canonicalLetter(c));
            }
        }
        return out.toString();
    }

    /**
     * The runs of Arabic-block characters of a key, between its spaces and other characters, in
     * {@link #canonicalBare} form. In the key's pattern only diacritics and tatweel may come between
     * two letters of a run, and each letter matches only letters of its own group, so every match,
     * in canonical form, contains each run.
     */
    static String[] anchorsOf(String key) {
        if (key == null) {
            return new String[0];
        }
        String bare = canonicalBare(key.trim());
        List<String> runs = new ArrayList<>();
        int runStart = -1;
        for (int i = 0; i <= bare.length(); i++) {
            char c = i < bare.length() ? bare.charAt(i) : ' ';
            boolean arabic = c >= '\u0600' && c <= '\u06FF';
            if (arabic && runStart < 0) {
                runStart = i;
            } else if (!arabic && runStart >= 0) {
                runs.add(bare.substring(runStart, i));
                runStart = -1;
            }
        }
        return runs.toArray(new String[0]);
    }

    private static final Map<String, String> charNames = new HashMap<>();
    private static final Map<String, String> diacriticNames = new HashMap<>();
    private static final Map<String, String> symbols = new HashMap<>();
    private static final Map<String, String> currencies = new HashMap<>();
    private static final Map<String, String> abbreviations = new HashMap<>();
    private static final Map<String, String> phraseRules = new HashMap<>();
    private static final Pattern LATIN_WORD = Pattern.compile("[A-Za-z][A-Za-z .'-]*");
    private static final Pattern ARABIC_LETTER = Pattern.compile("[\\u0600-\\u06FF]");
    /** Swapped whole on a reload, so a reader never sees a list being filled. */
    private static volatile List<CompiledRule> defaultCompiledRules = new ArrayList<>();
    /** Every word/phrase rule of the default dictionary (cp, reading), before the user's changes. */
    private static volatile List<String[]> defaultWordRules = new ArrayList<>();
    /** The rules as read, duplicates included, in file order (the order the rules are applied in). */
    private static volatile List<String[]> defaultRuleSource = new ArrayList<>();
    /** The default entries left out at the last load (stopped, or replaced by the user). */
    private static volatile java.util.Set<String> loadedSkip = new java.util.HashSet<>();

    private static volatile boolean isDefaultLoaded = false;
    private static final Object defaultLock = new Object();

    /** Reads a whole stream as UTF-8 (decoded at the end, so no character is split between reads). */
    static String readUtf8(InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /** Largest dictionary file accepted for import; anything bigger is not a Fasih dictionary. */
    static final int MAX_IMPORT_BYTES = 8 * 1024 * 1024;

    /**
     * Like {@link #readUtf8(InputStream)}, but stops with an IOException as soon as the stream
     * passes {@code maxBytes}, so an unrelated huge file cannot exhaust the app's memory.
     */
    static String readUtf8(InputStream in, int maxBytes) throws java.io.IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        long total = 0;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new java.io.IOException("File too large: more than " + maxBytes + " bytes");
            }
            out.write(buffer, 0, read);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    public static void loadDefault(Context context) {
        EmojiPipelineHelper.setAppContext(context);
        if (isDefaultLoaded || context == null) return;
        synchronized (defaultLock) {
            if (isDefaultLoaded) return;
            try (InputStream is = context.getAssets().open(DEFAULT_DIC_ASSET);
                 InputStreamReader reader = new InputStreamReader(is, StandardCharsets.UTF_8)) {

                StringBuilder sb = new StringBuilder();
                char[] buf = new char[8192];
                int read;
                while ((read = reader.read(buf)) != -1) {
                    sb.append(buf, 0, read);
                }

                JSONArray arr = new JSONArray(sb.toString());
                int count = arr.length();
                List<Map.Entry<String, String>> rulesToCompile = new ArrayList<>();
                for (int i = 0; i < count; i++) {
                    JSONObject obj = arr.getJSONObject(i);
                    String cp = obj.optString("cp");
                    String tts = obj.optString("tts");
                    String type = obj.optString("type", "char");

                    if (cp == null || cp.isEmpty() || tts == null || tts.isEmpty()) continue;

                    switch (type) {
                        case "phrase":
                        case "word": {
                            // Fasih adapts some entries to its voices (or drops them: null).
                            String adapted = FasihPrepHelper.adaptDefaultDictEntry(cp, tts);
                            if (adapted == null) break;
                            // A Latin word given in Arabic letters (la = لا, boy, earth, manchester) is left to
                            // the English or French voice; in Arabic letters it broke French "la" and English text
                            if (cp.length() > 1 && LATIN_WORD.matcher(cp).matches()
                                    && ARABIC_LETTER.matcher(adapted).find()) break;
                            phraseRules.put(cp, adapted);
                            String cleanCp = cp.replaceAll("[\\u064B-\\u065F\\u0670\\u0640]", "").trim();
                            if (cleanCp.length() > 1 && !cp.equals(adapted)) {
                                rulesToCompile.add(new java.util.AbstractMap.SimpleEntry<>(cp, adapted));
                            }
                            break;
                        }
                        case "abbreviation":
                            abbreviations.put(cp, tts);
                            break;
                        case "currency":
                            currencies.put(cp, tts);
                            break;
                        case "symbol":
                            symbols.put(cp, tts);
                            break;
                        case "diacritic":
                            diacriticNames.put(cp, tts);
                            break;
                        case "char":
                        default:
                            charNames.put(cp, tts);
                            break;
                    }
                }

                FasihPrepHelper.addFasihExtraWordRules(phraseRules, rulesToCompile);
                List<String[]> source = new ArrayList<>();
                // The list for the default dictionary screen: one row per term, the reading applied first.
                Map<String, String> byTerm = new java.util.LinkedHashMap<>();
                for (Map.Entry<String, String> entry : rulesToCompile) {
                    source.add(new String[]{entry.getKey(), entry.getValue()});
                    if (!byTerm.containsKey(entry.getKey())) {
                        byTerm.put(entry.getKey(), entry.getValue());
                    }
                }
                List<String[]> all = new ArrayList<>();
                for (Map.Entry<String, String> entry : byTerm.entrySet()) {
                    all.add(new String[]{entry.getKey(), entry.getValue()});
                }
                defaultRuleSource = source;
                defaultWordRules = all;
                compileDefaultRules(context);

                isDefaultLoaded = true;
                Log.i(TAG, "Default dictionary loaded: " + defaultCompiledRules.size() + " active speech rules, " + count + " total entries.");
            } catch (Exception e) {
                Log.e(TAG, "Error loading Default-dic.json", e);
            }
        }
    }

    /** Builds the default speech rules, leaving out the entries the user stopped or replaced. */
    private static void compileDefaultRules(Context context) {
        java.util.Set<String> skip = DefaultDictHelper.skipKeys(context);
        List<String[]> source = new ArrayList<>(defaultRuleSource);
        source.sort((a, b) -> Integer.compare(b[0].length(), a[0].length()));
        List<CompiledRule> compiled = new ArrayList<>();
        for (String[] rule : source) {
            if (skip.contains(rule[0])) continue;
            Pattern p = FasihPrepHelper.defaultRuleRegex(rule[0]);
            if (p != null) {
                compiled.add(new CompiledRule(rule[0], rule[1], p));
            }
        }
        defaultCompiledRules = compiled;
        loadedSkip = skip;
    }

    /**
     * After a change to the default dictionary choices or to the user dictionary: rebuilds the
     * default speech rules if the entries to leave out are not the ones of the last load.
     */
    public static void refreshDefaultRules(Context context) {
        if (context == null || !isDefaultLoaded) return;
        synchronized (defaultLock) {
            try {
                if (!DefaultDictHelper.skipKeys(context).equals(loadedSkip)) {
                    compileDefaultRules(context);
                }
            } catch (Exception e) {
                Log.e(TAG, "Error refreshing the default dictionary", e);
            }
        }
    }

    /** The plain replace entries of the user dictionary file, as canonical bare text. */
    static java.util.Set<String> userPlainTerms(Context context) {
        java.util.Set<String> terms = new java.util.HashSet<>();
        if (context == null) return terms;
        File file;
        try {
            file = new File(new File(context.getFilesDir(), USER_DIC_DIR), USER_DIC_FILE);
        } catch (Throwable t) {
            return terms;
        }
        if (!file.exists()) return terms;
        try (FileInputStream fis = new FileInputStream(file)) {
            String json = readUtf8(fis);
            if (json.trim().isEmpty()) return terms;
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                if (obj.optBoolean("regex", false) || obj.optBoolean("ignore", false)) continue;
                UserEntry entry = new UserEntry(obj.optString("original", ""), obj.optString("replacement", ""));
                if (entry.isComplete()) {
                    terms.add(canonicalBare(entry.getOriginal()));
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to read the user dictionary terms", e);
        }
        return terms;
    }

    /** Every word/phrase rule of the default dictionary as {term, reading}, the user's changes aside. */
    public static List<String[]> getDefaultWordRules() { return defaultWordRules; }

    /** Applies the default rules without touching protected spans (numbers, user placeholders). */
    public static String applyDefaultRulesProtected(String text) {
        return NumberRoutingHelper.applyDefaultRulesProtected(text, defaultCompiledRules, isDefaultLoaded);
    }

    public static Map<String, String> getCharNames() { return charNames; }
    public static Map<String, String> getDiacriticNames() { return diacriticNames; }
    public static Map<String, String> getSymbols() { return symbols; }
    public static Map<String, String> getCurrencies() { return currencies; }

    // The names of emojis
    // Shared with EmojiPipelineHelper, which does the variation-selector aware matching.
    static class TrieNode {
        Map<Character, TrieNode> children;
        String tts;
    }

    static final TrieNode emojiRoot = new TrieNode();
    static final Map<String, String> allEmojiAndSymbols = new HashMap<>();
    static volatile boolean isEmojiLoaded = false;
    private static final Object emojiLock = new Object();

    public static void initEmojiAsync(Context context) {
        EmojiPipelineHelper.setAppContext(context);
        if (isEmojiLoaded) return;
        new Thread(() -> loadEmoji(context)).start();
    }

    /**
     * Determines whether a given character sequence represents a genuine Emoji
     * or a Country Flag (to be spoken in continuous speech when enabled), as
     * opposed to technical symbols, mathematical operators, geometric shapes,
     * currencies, or keyboard keys (which should ONLY be spoken in single-char
     * spelling or keyboard typing mode).
     */
    public static boolean isGenuineEmojiOrFlag(String cp) {
        return EmojiPipelineHelper.isGenuineEmojiOrFlag(cp);
    }

    public static void loadEmoji(Context context) {
        if (isEmojiLoaded || context == null) return;
        synchronized (emojiLock) {
            if (isEmojiLoaded) return;
            try (InputStream is = context.getAssets().open(EMOJI_ASSET);
                 InputStreamReader reader = new InputStreamReader(is, StandardCharsets.UTF_8)) {

                StringBuilder sb = new StringBuilder();
                char[] buf = new char[8192];
                int read;
                while ((read = reader.read(buf)) != -1) {
                    sb.append(buf, 0, read);
                }

                JSONArray arr = new JSONArray(sb.toString());
                int count = arr.length();
                int emojiCount = 0;
                for (int i = 0; i < count; i++) {
                    JSONObject obj = arr.getJSONObject(i);
                    String cp = obj.optString("cp");
                    String tts = obj.optString("tts");
                    if (cp != null && !cp.isEmpty() && tts != null && !tts.isEmpty()) {
                        allEmojiAndSymbols.put(cp, tts);

                        if (isGenuineEmojiOrFlag(cp)) {
                            insertEmoji(cp, tts);
                            emojiCount++;
                        }
                    }
                }
                isEmojiLoaded = true;
                Log.i(TAG, "Emoji dictionary loaded: " + emojiCount + " continuous emojis/flags, " + count + " total symbols.");
            } catch (Exception e) {
                Log.e(TAG, "Failed to load emojis.json", e);
            }
        }
    }

    private static void insertEmoji(String cp, String tts) {
        TrieNode current = emojiRoot;
        for (int i = 0; i < cp.length(); i++) {
            char ch = cp.charAt(i);
            if (current.children == null) {
                current.children = new HashMap<>();
            }
            TrieNode next = current.children.get(ch);
            if (next == null) {
                next = new TrieNode();
                current.children.put(ch, next);
            }
            current = next;
        }
        current.tts = tts;
    }

    public static String replaceEmojis(String text) {
        return EmojiPipelineHelper.replaceEmojis(text);
    }

    public static String getEmojiOrSymbolName(String text) {
        return EmojiPipelineHelper.getEmojiOrSymbolName(text);
    }

    // The user's own dictionary
    public static class UserEntry {
        private final String original;
        private final String replacement;
        /** The original is a regular expression; its replacement may use $1 and may be empty. */
        private final boolean regex;
        /** The original is never spoken: no replacement, whatever the text around it. */
        private final boolean ignore;

        public UserEntry(String original, String replacement) {
            this(original, replacement, false);
        }

        public UserEntry(String original, String replacement, boolean regex) {
            this(original, replacement, regex, false);
        }

        public UserEntry(String original, String replacement, boolean regex, boolean ignore) {
            this.original = original != null ? original.trim() : "";
            this.ignore = ignore && !regex;
            this.replacement = this.ignore ? "" : regex ? RegexRuleHelper.cleanReplacement(replacement)
                    : (replacement != null ? replacement.trim() : "");
            this.regex = regex;
        }

        public String getOriginal() { return original; }
        public String getReplacement() { return replacement; }
        public boolean isRegex() { return regex; }
        public boolean isIgnore() { return ignore; }

        /** Whether the entry has everything it needs to be kept. */
        boolean isComplete() {
            return !original.isEmpty() && (regex || ignore || !replacement.isEmpty());
        }
    }

    public static class IndexedUserEntry {
        private final int index;
        private final UserEntry entry;

        public IndexedUserEntry(int index, UserEntry entry) {
            this.index = index;
            this.entry = entry;
        }

        public int getIndex() { return index; }
        public UserEntry getEntry() { return entry; }
    }

    public static final class UserDict {
        private final File file;
        private final List<UserEntry> entries = new ArrayList<>();
        private long lastLoadedModifiedTime = 0;
        /** The file could not be read: it is kept beside the new one instead of being replaced. */
        private boolean damaged;

        public UserDict(Context context) {
            File dir = new File(context.getFilesDir(), USER_DIC_DIR);
            if (!dir.exists()) {
                dir.mkdirs();
            }
            this.file = new File(dir, USER_DIC_FILE);
            File oldFile = new File(context.getFilesDir(), "user_dictionary.json");
            if (oldFile.exists() && !this.file.exists()) {
                oldFile.renameTo(this.file);
            }
            load();
        }

        public synchronized void checkAndReload() {
            if (file != null && file.exists()) {
                long currentModified = file.lastModified();
                if (currentModified != lastLoadedModifiedTime) {
                    load();
                }
            }
        }

        public synchronized void load() {
            entries.clear();
            damaged = false;
            if (file == null || !file.exists()) {
                lastLoadedModifiedTime = 0;
                return;
            }
            lastLoadedModifiedTime = file.lastModified();
            try (FileInputStream fis = new FileInputStream(file)) {
                String json = readUtf8(fis);
                if (json.trim().isEmpty()) return;
                JSONArray arr = new JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.getJSONObject(i);
                    UserEntry entry = new UserEntry(obj.optString("original", ""),
                            obj.optString("replacement", ""), obj.optBoolean("regex", false), obj.optBoolean("ignore", false));
                    if (entry.isComplete()) {
                        entries.add(entry);
                    }
                }
            } catch (Exception e) {
                damaged = true;
                Log.e(TAG, "Failed to load user dictionary", e);
            } finally {
                rebuildCompiledRules();
            }
        }

        /** False when the file could not be written: it is then as it was. */
        private synchronized boolean save() {
            try {
                JSONArray arr = new JSONArray();
                for (UserEntry entry : entries) {
                    JSONObject obj = new JSONObject();
                    obj.put("original", entry.getOriginal());
                    obj.put("replacement", entry.getReplacement());
                    if (entry.isRegex()) {
                        obj.put("regex", true);
                    }
                    if (entry.isIgnore()) {
                        obj.put("ignore", true);
                    }
                    arr.put(obj);
                }
                // Written to a temporary file first: an interrupted save never loses the dictionary.
                File tmp = new File(file.getPath() + ".tmp");
                try (FileOutputStream fos = new FileOutputStream(tmp)) {
                    fos.write(arr.toString(2).getBytes(StandardCharsets.UTF_8));
                    fos.getFD().sync();
                }
                if (damaged) {
                    file.renameTo(new File(file.getPath() + ".damaged"));
                    damaged = false;
                }
                if (!tmp.renameTo(file)) {
                    file.delete();
                    if (!tmp.renameTo(file)) {
                        throw new java.io.IOException("Could not replace " + file);
                    }
                }
                lastLoadedModifiedTime = file.lastModified();
                return true;
            } catch (Exception e) {
                Log.e(TAG, "Failed to save user dictionary", e);
                return false;
            } finally {
                rebuildCompiledRules();
            }
        }

        public synchronized List<UserEntry> getAll() {
            checkAndReload();
            return new ArrayList<>(entries);
        }

        public synchronized void add(String original, String replacement, boolean regex, boolean ignore) {
            UserEntry entry = new UserEntry(original, replacement, regex, ignore);
            if (!entry.isComplete()) {
                return;
            }
            checkAndReload();
            entries.add(entry);
            save();
        }

        public synchronized void update(int index, String original, String replacement, boolean regex, boolean ignore) {
            checkAndReload();
            if (index >= 0 && index < entries.size()) {
                UserEntry entry = new UserEntry(original, replacement, regex, ignore);
                if (!entry.isComplete()) {
                    return;
                }
                entries.set(index, entry);
                save();
            }
        }

        public synchronized void delete(int index) {
            checkAndReload();
            if (index >= 0 && index < entries.size()) {
                entries.remove(index);
                save();
            }
        }

        public synchronized void clearAll() {
            entries.clear();
            save();
        }

        /**
         * The entries become those of {@code list} (null or empty: none). False, with nothing changed, when it holds
         * entries and none of them is usable, or when the file could not be written.
         */
        synchronized boolean replaceAll(JSONArray list) {
            List<UserEntry> read = new ArrayList<>();
            java.util.Set<String> known = new java.util.HashSet<>();
            int count = list == null ? 0 : list.length();
            for (int i = 0; i < count; i++) {
                JSONObject obj = list.optJSONObject(i);
                if (obj == null) {
                    continue;
                }
                UserEntry entry = new UserEntry(obj.optString("original", ""), obj.optString("replacement", ""),
                        obj.optBoolean("regex", false), obj.optBoolean("ignore", false));
                if (entry.isComplete() && (!entry.isRegex() || RegexRuleHelper.compile(entry.getOriginal()) != null)
                        && known.add(identity(entry))) {
                    read.add(entry);
                }
            }
            if (count > 0 && read.isEmpty()) {
                return false;
            }
            checkAndReload();
            List<UserEntry> before = new ArrayList<>(entries);
            entries.clear();
            entries.addAll(read);
            if (save()) {
                return true;
            }
            entries.clear();
            entries.addAll(before);
            rebuildCompiledRules();
            return false;
        }

        public File getFile() {
            return file;
        }

        /**
         * Adds the entries of a dictionary: one of this app or of Fasih for NVDA (a JSON list of "original" and
         * "replacement", or "cp" and "tts"), or one of NVDA's own ({@link NvdaDictionary}). Entries already here are not
         * added again.
         *
         * @param left gets, in its first place, how many entries could not be used
         * @return how many were added, or -1 when it is no dictionary, or none of its entries can be used
         */
        public int importEntries(InputStream inputStream, int[] left) {
            try {
                String text = readUtf8(inputStream, MAX_IMPORT_BYTES);
                if (text.startsWith("\uFEFF")) {
                    text = text.substring(1);
                }
                List<UserEntry> read = new ArrayList<>();
                if (text.trim().startsWith("[")) {
                    JSONArray arr = new JSONArray(text.trim());
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject obj = arr.optJSONObject(i);
                        if (obj != null && !isForPerson(obj)) {
                            continue;
                        }
                        UserEntry entry = obj == null ? null : entryOf(obj);
                        if (entry != null) {
                            read.add(entry);
                        } else {
                            left[0]++;
                        }
                    }
                } else if (NvdaDictionary.isOne(text)) {
                    NvdaDictionary dictionary = NvdaDictionary.read(text);
                    read.addAll(dictionary.entries);
                    left[0] = dictionary.left;
                }
                return read.isEmpty() ? -1 : addAll(read);
            } catch (Exception | OutOfMemoryError e) {
                Log.e(TAG, "Failed to import dictionary", e);
                return -1;
            }
        }

        private synchronized int addAll(List<UserEntry> read) {
            checkAndReload();
            java.util.Set<String> known = new java.util.HashSet<>();
            for (UserEntry e : entries) {
                known.add(identity(e));
            }
            int before = entries.size();
            for (UserEntry entry : read) {
                if (known.add(identity(entry))) {
                    entries.add(entry);
                }
            }
            int added = entries.size() - before;
            if (added > 0 && !save()) {
                entries.subList(before, entries.size()).clear();
                rebuildCompiledRules();
                return -1;
            }
            return added;
        }

        /**
         * The built-in dictionaries (ours and that of Fasih for NVDA) also name letters, marks and signs. Among a person's
         * entries those would be said in every text («سؤال؟» with "question mark"), so only their words are taken.
         */
        private static boolean isForPerson(JSONObject obj) {
            if (obj.has("original") || !obj.has("cp")) {
                return true;
            }
            String type = obj.optString("type", "word");
            String word = obj.optString("cp", "").trim();
            return (type.equals("word") || type.equals("phrase")) && word.length() > 1
                    && word.matches("(?s).*\\p{L}.*");
        }

        /** The entry written in {@code obj}, or null when it is none that can be used. */
        private static UserEntry entryOf(JSONObject obj) {
            UserEntry entry = new UserEntry(obj.optString("original", obj.optString("cp", "")),
                    obj.optString("replacement", obj.optString("tts", "")), obj.optBoolean("regex", false),
                    obj.optBoolean("ignore", false));
            return entry.isComplete() && (!entry.isRegex() || RegexRuleHelper.compile(entry.getOriginal()) != null) ? entry : null;
        }

        /** Compiled form of the entries, rebuilt whenever they change (see UserDictEngine). */
        private UserDictEngine.RuleSet engineRules = UserDictEngine.RuleSet.EMPTY;

        public synchronized List<IndexedUserEntry> search(String query) {
            checkAndReload();
            List<IndexedUserEntry> result = new ArrayList<>();
            if (query == null || query.trim().isEmpty()) {
                for (int i = 0; i < entries.size(); i++) {
                    result.add(new IndexedUserEntry(i, entries.get(i)));
                }
                return result;
            }
            String q = query.trim().toLowerCase(Locale.ROOT);
            String folded = VoiceSearch.fold(q);
            for (int i = 0; i < entries.size(); i++) {
                UserEntry e = entries.get(i);
                if (VoiceSearch.has(e.getOriginal(), q, folded) || VoiceSearch.has(e.getReplacement(), q, folded)) {
                    result.add(new IndexedUserEntry(i, e));
                }
            }
            return result;
        }

        private static String identity(UserEntry e) {
            return (e.isRegex() ? "r" : e.isIgnore() ? "i" : "p") + e.getOriginal() + '\u0000' + e.getReplacement();
        }

        private void rebuildCompiledRules() {
            engineRules = UserDictEngine.compileRules(entries);
        }

        public synchronized String applyReplacements(String text) {
            if (text == null || text.isEmpty()) {
                return text;
            }
            checkAndReload();
            return UserDictEngine.applyProtected(text, engineRules);
        }
    }
}
