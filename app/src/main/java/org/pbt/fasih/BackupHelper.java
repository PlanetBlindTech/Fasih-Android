package org.pbt.fasih;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * "Backup and restore": the settings, the dictionary and the custom pronunciation rules as one JSON
 * entry ({@link #ENTRY}) at the start of a zip archive, followed by any voices laid out as in a voice
 * pack, so the usual voice import reads the same archive.
 */
final class BackupHelper {
    static final String ENTRY = "fasih-backup.json";
    private static final String TYPE = "fasih-backup";
    private static final int VERSION = 1;

    static final String PART_SETTINGS = "settings";
    static final String PART_DICTIONARY = "dictionary";
    static final String PART_RULES = "rules";

    private static final String PREF_DICT_DISABLED = "default_dict_disabled";
    private static final String PREF_DICT_EDITED = "default_dict_edited";

    /** Stored values that are the app's own bookkeeping, not the person's settings. */
    private static final Set<String> NOT_SETTINGS = new HashSet<>(java.util.Arrays.asList(
            "extracted_version", "last_seen_ts", "started", "external_voice_choices",
            VoiceSelectorHelper.PREF_SCREEN_READER_CHOICES, "ignored_update_version_code",
            "last_auto_update_check_ms", "snoozed_update_version_code", "snooze_update_until_ms",
            "last_copied_crash_hash", "last_copied_crash_version_code", "diacritizer_rawi_barq_moved",
            "dictionary_last_entry_type", PREF_DICT_DISABLED, PREF_DICT_EDITED));
    private static final String[] NOT_SETTINGS_PREFIXES = {"ver_", "pending_crash_"};

    private BackupHelper() {
    }

    private static SharedPreferences prefs(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
    }

    /** True for a stored value that belongs to "Settings" (not a rule, not the dictionary, not bookkeeping). */
    static boolean isSetting(String key) {
        if (key == null || NOT_SETTINGS.contains(key) || PronunciationRules.find(key) != null
                || PronunciationRules.isObsolete(key) || PronunciationRules.PREF_CUSTOM.equals(key)) {
            return false;
        }
        for (String prefix : NOT_SETTINGS_PREFIXES) {
            if (key.startsWith(prefix)) {
                return false;
            }
        }
        return true;
    }

    static byte[] build(Context context, boolean settings, boolean dictionary, boolean rules, int voices)
            throws Exception {
        JSONObject root = new JSONObject();
        root.put("type", TYPE);
        root.put("version", VERSION);
        root.put("app", BuildConfig.VERSION_NAME);
        if (settings) {
            root.put(PART_SETTINGS, settingsJson(context));
        }
        if (dictionary) {
            root.put(PART_DICTIONARY, dictionaryJson(context));
        }
        if (rules) {
            root.put(PART_RULES, new JSONObject(PronunciationRules.export(context)));
        }
        root.put("voices", voices);
        return root.toString(1).getBytes(StandardCharsets.UTF_8);
    }

    private static JSONObject settingsJson(Context context) throws Exception {
        JSONObject out = new JSONObject();
        for (Map.Entry<String, ?> e : prefs(context).getAll().entrySet()) {
            if (!isSetting(e.getKey()) || e.getValue() == null) {
                continue;
            }
            Object v = e.getValue();
            JSONObject item = new JSONObject();
            if (v instanceof Boolean) {
                item.put("t", "b");
            } else if (v instanceof Integer) {
                item.put("t", "i");
            } else if (v instanceof Long) {
                item.put("t", "l");
            } else if (v instanceof Float) {
                item.put("t", "f");
                v = ((Float) v).doubleValue();
            } else if (v instanceof String) {
                item.put("t", "s");
            } else if (v instanceof Set) {
                item.put("t", "ss");
                JSONArray arr = new JSONArray();
                for (Object s : (Set<?>) v) {
                    arr.put(String.valueOf(s));
                }
                v = arr;
            } else {
                continue;
            }
            item.put("v", v);
            out.put(e.getKey(), item);
        }
        return out;
    }

    private static JSONObject dictionaryJson(Context context) throws Exception {
        JSONObject out = new JSONObject();
        JSONArray user = new JSONArray();
        for (DictionaryManager.UserEntry entry : new DictionaryManager.UserDict(context).getAll()) {
            JSONObject obj = new JSONObject();
            obj.put("original", entry.getOriginal());
            obj.put("replacement", entry.getReplacement());
            if (entry.isRegex()) {
                obj.put("regex", true);
            }
            if (entry.isIgnore()) {
                obj.put("ignore", true);
            }
            user.put(obj);
        }
        out.put("user", user);
        out.put("disabled", new JSONArray(stringSet(context, PREF_DICT_DISABLED)));
        out.put("edited", new JSONArray(stringSet(context, PREF_DICT_EDITED)));
        return out;
    }

    private static Set<String> stringSet(Context context, String key) {
        try {
            Set<String> saved = prefs(context).getStringSet(key, null);
            return saved == null ? new HashSet<String>() : new HashSet<>(saved);
        } catch (Throwable t) {
            return new HashSet<>();
        }
    }

    /** What a backup holds. */
    static final class Contents {
        JSONObject root;
        boolean settings;
        boolean dictionary;
        boolean rules;
        int voices;
    }

    /**
     * The backup at the start of {@code in}, or null when the archive does not start with one (a plain
     * voice pack, or not an archive). Only the first entry is read, however large the archive is.
     */
    static Contents read(InputStream in) {
        try (ZipInputStream zip = new ZipInputStream(in)) {
            ZipEntry entry = zip.getNextEntry();
            if (entry == null || !ENTRY.equals(entry.getName())) {
                return null;
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[1 << 14];
            int n;
            while ((n = zip.read(buffer)) > 0) {
                bytes.write(buffer, 0, n);
                if (bytes.size() > 16 * 1024 * 1024) {
                    return null;
                }
            }
            JSONObject root = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            if (!TYPE.equals(root.optString("type")) || root.optInt("version", 0) < 1) {
                return null;
            }
            Contents c = new Contents();
            c.root = root;
            c.settings = root.optJSONObject(PART_SETTINGS) != null;
            c.dictionary = root.optJSONObject(PART_DICTIONARY) != null;
            c.rules = root.optJSONObject(PART_RULES) != null;
            c.voices = Math.max(0, root.optInt("voices", 0));
            return c;
        } catch (Throwable t) {
            return null;
        }
    }

    /** The settings become exactly those of the backup. */
    static void restoreSettings(Context context, JSONObject settings) {
        SharedPreferences p = prefs(context);
        SharedPreferences.Editor editor = p.edit();
        for (String key : new ArrayList<>(p.getAll().keySet())) {
            if (isSetting(key)) {
                editor.remove(key);
            }
        }
        Iterator<String> keys = settings.keys();
        boolean customRule = false;
        while (keys.hasNext()) {
            String key = keys.next();
            JSONObject item = settings.optJSONObject(key);
            if (item == null) {
                continue;
            }
            if (PronunciationRules.wasSetting(key)) {
                // phone numbers and the time, settings in backups made before 1.1 (34), are rules now
                PronunciationRules.Rule rule = PronunciationRules.find(key);
                String value = "s".equals(item.optString("t")) ? item.optString("v", null) : null;
                if (rule != null && value != null && java.util.Arrays.asList(rule.allValues).contains(value)) {
                    editor.putString(key, value);
                    customRule |= !rule.defaultValue.equals(value);
                }
                continue;
            }
            if (!isSetting(key)) {
                continue;
            }
            try {
                String t = item.optString("t");
                if ("b".equals(t)) {
                    editor.putBoolean(key, item.getBoolean("v"));
                } else if ("i".equals(t)) {
                    editor.putInt(key, item.getInt("v"));
                } else if ("l".equals(t)) {
                    editor.putLong(key, item.getLong("v"));
                } else if ("f".equals(t)) {
                    editor.putFloat(key, (float) item.getDouble("v"));
                } else if ("s".equals(t)) {
                    editor.putString(key, item.getString("v"));
                } else if ("ss".equals(t)) {
                    JSONArray arr = item.getJSONArray("v");
                    Set<String> set = new HashSet<>();
                    for (int i = 0; i < arr.length(); i++) {
                        set.add(arr.getString(i));
                    }
                    editor.putStringSet(key, set);
                }
            } catch (Throwable t) {
                android.util.Log.w("Fasih.BackupHelper", "A value of the backup was not restored", t);
                // a value of the wrong kind is left at its default
            }
        }
        if (customRule) {
            editor.putBoolean(PronunciationRules.PREF_CUSTOM, true);
        }
        editor.commit();
    }

    /** Only the chosen voices of the backup's settings (after its voices were imported). */
    static void restoreVoiceChoices(Context context, JSONObject settings) {
        SharedPreferences.Editor editor = prefs(context).edit();
        java.util.List<String> keys = new java.util.ArrayList<>(java.util.Arrays.asList("selected_voice", "selected_secondary_voice",
                "voice_for_numbers", "voice_for_emojis"));
        keys.addAll(java.util.Arrays.asList(ScriptVoices.KEYS));
        for (String key : keys) {
            JSONObject item = settings.optJSONObject(key);
            if (item != null && "s".equals(item.optString("t")) && item.opt("v") instanceof String) {
                editor.putString(key, item.optString("v"));
            }
        }
        editor.commit();
    }

    /** The dictionary becomes exactly that of the backup. */
    static void restoreDictionary(Context context, JSONObject dictionary) throws IOException {
        DictionaryManager.UserDict dict = new DictionaryManager.UserDict(context);
        JSONArray user = dictionary.optJSONArray("user");
        // read whole before anything is replaced: a damaged list leaves the person's own dictionary as it was
        if (!dict.replaceAll(user)) {
            throw new IOException("the dictionary of the backup could not be read or kept");
        }
        SharedPreferences.Editor editor = prefs(context).edit();
        editor.putStringSet(PREF_DICT_DISABLED, toSet(dictionary.optJSONArray("disabled")));
        editor.putStringSet(PREF_DICT_EDITED, toSet(dictionary.optJSONArray("edited")));
        editor.commit();
    }

    private static Set<String> toSet(JSONArray arr) {
        Set<String> set = new HashSet<>();
        for (int i = 0; arr != null && i < arr.length(); i++) {
            String s = arr.optString(i, null);
            if (s != null) {
                set.add(s);
            }
        }
        return set;
    }

    static boolean restoreRules(Context context, JSONObject rules) {
        return PronunciationRules.importRules(context, rules.toString()) >= 0;
    }

    static void resetSettings(Context context) {
        SharedPreferences p = prefs(context);
        SharedPreferences.Editor editor = p.edit();
        for (String key : new ArrayList<>(p.getAll().keySet())) {
            if (isSetting(key)) {
                editor.remove(key);
            }
        }
        editor.commit();
    }

    static void resetDictionary(Context context) {
        new DictionaryManager.UserDict(context).clearAll();
        prefs(context).edit().remove(PREF_DICT_DISABLED).remove(PREF_DICT_EDITED).commit();
    }

    static void resetRules(Context context) {
        PronunciationRules.restoreDefaults(context);
    }

    /** Everything that reads the settings picks up the new values. */
    static void changed(Context context) {
        PronunciationRules.reload(context);
        try {
            LocalBroadcastManager.getInstance(context).sendBroadcast(new Intent(RHVoiceService.ACTION_CONFIG_CHANGE));
        } catch (Throwable ignored) {
        }
    }
}
