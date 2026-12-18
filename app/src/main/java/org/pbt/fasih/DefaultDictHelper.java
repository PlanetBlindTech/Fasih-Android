package org.pbt.fasih;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The user's choices on the default dictionary: entries stopped, and entries replaced by a copy in
 * the user dictionary (made from the default dictionary screen). Entries the user added themselves
 * in the user dictionary are never counted as replaced and never removed from here.
 */
public final class DefaultDictHelper {
    private static final String PREF_DISABLED = "default_dict_disabled";
    private static final String PREF_EDITED = "default_dict_edited";

    public static final int STATE_ORIGINAL = 0;
    public static final int STATE_EDITED = 1;
    public static final int STATE_DISABLED = 2;

    private static final Object LOCK = new Object();

    private DefaultDictHelper() {
    }

    private static SharedPreferences prefs(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
    }

    private static Set<String> read(Context context, String key) {
        try {
            Set<String> saved = prefs(context).getStringSet(key, null);
            return saved == null ? new HashSet<>() : new HashSet<>(saved);
        } catch (Throwable t) {
            return new HashSet<>();
        }
    }

    private static void write(Context context, String key, Set<String> values) {
        prefs(context).edit().putStringSet(key, new HashSet<>(values)).commit();
    }

    public static Set<String> disabled(Context context) {
        synchronized (LOCK) {
            return read(context, PREF_DISABLED);
        }
    }

    /**
     * The terms whose copy made from the default dictionary screen is still in the user dictionary.
     * A copy the user deleted or renamed elsewhere is forgotten, so the default entry reads again.
     */
    public static Set<String> edited(Context context) {
        synchronized (LOCK) {
            Set<String> edited = read(context, PREF_EDITED);
            if (edited.isEmpty()) {
                return edited;
            }
            Set<String> userTerms = DictionaryManager.userPlainTerms(context);
            Set<String> kept = new HashSet<>();
            for (String term : edited) {
                if (userTerms.contains(DictionaryManager.canonicalBare(term))) {
                    kept.add(term);
                }
            }
            if (kept.size() != edited.size()) {
                write(context, PREF_EDITED, kept);
            }
            return kept;
        }
    }

    /** The default entries the speech rules leave out. */
    public static Set<String> skipKeys(Context context) {
        if (context == null) {
            return new HashSet<>();
        }
        Set<String> skip = disabled(context);
        skip.addAll(edited(context));
        return skip;
    }

    public static void setDisabled(Context context, String term, boolean disabled) {
        synchronized (LOCK) {
            Set<String> set = read(context, PREF_DISABLED);
            if (disabled ? set.add(term) : set.remove(term)) {
                write(context, PREF_DISABLED, set);
            }
        }
    }

    public static void setEdited(Context context, String term, boolean edited) {
        synchronized (LOCK) {
            Set<String> set = read(context, PREF_EDITED);
            if (edited ? set.add(term) : set.remove(term)) {
                write(context, PREF_EDITED, set);
            }
        }
    }

    public static boolean hasChanges(Context context) {
        return !disabled(context).isEmpty() || !edited(context).isEmpty();
    }

    /** The index in the user dictionary of the plain entry for {@code term}, or -1. */
    public static int userIndexOf(DictionaryManager.UserDict dict, String term) {
        if (dict == null || term == null) {
            return -1;
        }
        String bare = DictionaryManager.canonicalBare(term);
        List<DictionaryManager.UserEntry> all = dict.getAll();
        for (int i = 0; i < all.size(); i++) {
            DictionaryManager.UserEntry entry = all.get(i);
            if (!entry.isRegex() && !entry.isIgnore()
                    && DictionaryManager.canonicalBare(entry.getOriginal()).equals(bare)) {
                return i;
            }
        }
        return -1;
    }

    /** Removes the user dictionary copy of an edited entry (only one made from this screen). */
    public static void removeCopy(Context context, DictionaryManager.UserDict dict, String term) {
        if (!edited(context).contains(term)) {
            return;
        }
        int index = userIndexOf(dict, term);
        if (index >= 0) {
            dict.delete(index);
        }
        setEdited(context, term, false);
    }

    /** Back to the original: stopped entries read again and the copies made here are removed. */
    public static void restoreAll(Context context, DictionaryManager.UserDict dict) {
        for (String term : edited(context)) {
            int index = userIndexOf(dict, term);
            if (index >= 0) {
                dict.delete(index);
            }
        }
        synchronized (LOCK) {
            write(context, PREF_EDITED, new HashSet<>());
            write(context, PREF_DISABLED, new HashSet<>());
        }
    }
}
