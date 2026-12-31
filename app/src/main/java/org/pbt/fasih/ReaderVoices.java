package org.pbt.fasih;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The Arabic voices that a screen reader's own voice control was set to (TalkBack's "TTS voice", its reading control for
 * voices, and the like).
 *
 * <p>Screen readers follow the voice chosen in Fasih: they name a voice in every request, but mostly the one that
 * Android was handed as the default of the language, of the day they started. A voice counts as their choice only when
 * they named it themselves (setVoice), not when Android loaded the default (setLanguage). The last who chose wins: a voice
 * picked in Fasih afterwards is used again, and naming the same voice once more, as a reader does whenever it starts,
 * is no new choice.
 */
final class ReaderVoices {
    /** A file of its own: it speaks of the apps of this phone and goes into no backup. */
    private static final String FILE = "screen_reader_voices";
    private static final String CHOSEN = "chosen.";
    private static final String LAST = "last.";
    /** What a reader never heard of names as it starts was set in it long before: it is noted, and changes nothing. */
    static final long STARTING_MS = 5000;

    private static final Map<Integer, Long> FIRST_SEEN = new ConcurrentHashMap<>();
    private static final Map<Integer, String> LOADED = new ConcurrentHashMap<>();

    private ReaderVoices() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    private static Set<String> chosen(SharedPreferences prefs, int uid) {
        return new HashSet<>(prefs.getStringSet(CHOSEN + uid, new HashSet<String>()));
    }

    /** The reader asked something of Fasih: from now on it is starting, unless it was known already. */
    static void seen(int uid, long now) {
        if (!FIRST_SEEN.containsKey(uid)) {
            FIRST_SEEN.put(uid, now);
        }
    }

    /** Android loads {@code voice} as the default of a language: requests that name it follow Fasih. */
    static synchronized void handed(Context context, int uid, String voice) {
        String name = voice.toLowerCase(Locale.ROOT);
        LOADED.put(uid, name);
        SharedPreferences prefs = prefs(context);
        Set<String> chosen = chosen(prefs, uid);
        if (chosen.remove(name)) {
            prefs.edit().putStringSet(CHOSEN + uid, chosen).apply();
        }
    }

    /**
     * The reader named {@code voice} itself. True when that is a new choice: not what is loaded already (setVoice with what
     * getVoice gave), not what it named the last time, and not a first word while it starts.
     */
    static synchronized boolean named(Context context, int uid, String side, String voice, long now) {
        String name = voice.toLowerCase(Locale.ROOT);
        seen(uid, now);
        if (name.equals(LOADED.put(uid, name))) {
            return false;
        }
        SharedPreferences prefs = prefs(context);
        String key = LAST + uid + "." + side;
        String last = prefs.getString(key, null);
        if (name.equals(last)) {
            return false;
        }
        prefs.edit().putString(key, name).apply();
        return last != null || now - FIRST_SEEN.get(uid) > STARTING_MS;
    }

    static synchronized void choose(Context context, int uid, String voice) {
        SharedPreferences prefs = prefs(context);
        Set<String> chosen = chosen(prefs, uid);
        if (chosen.add(voice.toLowerCase(Locale.ROOT))) {
            prefs.edit().putStringSet(CHOSEN + uid, chosen).apply();
        }
    }

    static boolean isChosen(Context context, int uid, String voice) {
        return chosen(prefs(context), uid).contains(voice.toLowerCase(Locale.ROOT));
    }

    /** Whether some reader was set to {@code voice}: it is prepared ahead when it is loaded. */
    static boolean isChosenByAny(Context context, String voice) {
        String name = voice.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, ?> e : prefs(context).getAll().entrySet()) {
            if (e.getKey().startsWith(CHOSEN) && e.getValue() instanceof Set && ((Set<?>) e.getValue()).contains(name)) {
                return true;
            }
        }
        return false;
    }

    /** The person picked the main voice in Fasih: every reader follows it again. */
    static synchronized void followFasih(Context context) {
        SharedPreferences prefs = prefs(context);
        SharedPreferences.Editor editor = prefs.edit();
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith(CHOSEN)) {
                editor.remove(key);
            }
        }
        editor.apply();
    }
}
