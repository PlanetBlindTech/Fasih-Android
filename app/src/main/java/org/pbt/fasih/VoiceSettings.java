package org.pbt.fasih;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import java.util.List;
import java.util.Locale;

/**
 * "Independent settings for each voice": every installed voice can have its own speed, pitch,
 * volume, filters, punctuation level and quality settings, used only while that voice speaks.
 *
 * <p>A voice's own values are kept under {@code pv.<voice folder>.<name>}. A voice without its own
 * value for a setting uses the general one, so a voice installed later starts from the general
 * settings. Turning the option on gives every installed voice the values it was using until then
 * (a secondary voice with its own settings keeps those), so nothing sounds different until the
 * user changes something.</p>
 *
 * <p>This option and "separate settings for the secondary voice" exclude each other: turning this
 * one on turns the other off, and the other is hidden while this one is on.</p>
 */
final class VoiceSettings {
    static final String PREF_ENABLED = "per_voice_settings";
    static final String EXTRA_VOICE = "per_voice_id";

    static final String ALLOW_SR = "allow_sr";
    static final String RATE = "rate";
    /** "Double the speech rate": the speed slider times {@link #RATE_BOOST_FACTOR}, as the add-on's rate boost. */
    static final String RATE_BOOST = "rate_boost";
    static final double RATE_BOOST_FACTOR = 2.5;
    static final String PITCH = "pitch";
    static final String VOLUME = "volume";
    static final String HIGH_PASS = "high_pass";
    static final String BOOST = "boost";
    static final String USE_48K = "use_48k";
    static final String PUNCTUATION = "punctuation";
    static final String CLARITY = "clarity";
    static final String BREATHINESS = "breathiness";
    static final String MODULATION = "modulation";
    static final String REPAIR = "repair";

    private static final char BOOL = 'b';
    private static final char INT = 'i';
    private static final char STRING = 's';

    /** name, type, general key, secondary-voice key (or null), default. */
    private static final Object[][] SETTINGS = {
            {ALLOW_SR, BOOL, "allow_screen_reader_rate_pitch", "sec_allow_screen_reader_rate_pitch", true},
            {RATE, INT, "language.ara.rate_int", "sec_speech_rate", 50},
            {RATE_BOOST, BOOL, "rate_boost", "sec_rate_boost", false},
            {PITCH, INT, "language.ara.pitch_int", "sec_speech_pitch", 50},
            {VOLUME, INT, "language.ara.volume_int", "sec_speech_volume", 100},
            {HIGH_PASS, INT, "high_pass_filter", "sec_high_pass_filter", 0},
            {BOOST, BOOL, "boost_volume", "sec_boost_volume", false},
            {USE_48K, BOOL, "use_48khz", "sec_use_48khz", false},
            {PUNCTUATION, STRING, SymbolReadingHelper.PREF_LEVEL, SymbolReadingHelper.PREF_SECONDARY_LEVEL,
                    SymbolReadingHelper.DEFAULT_LEVEL},
            {CLARITY, INT, FasihQualityHelper.PREF_CLARITY, FasihQualityHelper.PREF_SEC_CLARITY,
                    FasihQualityHelper.DEFAULT_CLARITY},
            {BREATHINESS, STRING, FasihQualityHelper.PREF_BREATHINESS, FasihQualityHelper.PREF_SEC_BREATHINESS,
                    FasihQualityHelper.DEFAULT_BREATHINESS},
            {MODULATION, BOOL, FasihQualityHelper.PREF_MODULATION, FasihQualityHelper.PREF_SEC_MODULATION,
                    FasihQualityHelper.DEFAULT_MODULATION},
            {REPAIR, BOOL, FasihQualityHelper.PREF_REPAIR, null, FasihQualityHelper.DEFAULT_REPAIR},
    };

    private static volatile Context appContext;

    private VoiceSettings() {
    }

    /** Lets the speech service's audio path read the settings without a context at hand. */
    static void init(Context context) {
        if (context != null) {
            appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        }
    }

    private static SharedPreferences prefs(Context context) {
        Context use = context != null ? context : appContext;
        return use == null ? null : PreferenceManager.getDefaultSharedPreferences(use);
    }

    static boolean isEnabled(Context context) {
        try {
            SharedPreferences prefs = prefs(context);
            return prefs != null && prefs.getBoolean(PREF_ENABLED, false);
        } catch (Throwable t) {
            return false;
        }
    }

    private static Object[] spec(String name) {
        for (Object[] row : SETTINGS) {
            if (row[0].equals(name)) {
                return row;
            }
        }
        throw new IllegalArgumentException(name);
    }

    /** The folder name of the installed voice known as {@code voice}, in lower case. */
    static String idOf(Context context, String voice) {
        if (voice == null || voice.trim().isEmpty()) {
            return null;
        }
        String wanted = voice.trim();
        Context use = context != null ? context : appContext;
        if (use != null) {
            try {
                for (VoiceCatalog.InstalledVoice installed : VoiceCatalog.getInstalledAllVoices(use)) {
                    if (installed.isNamed(wanted)) {
                        return installed.folderId.toLowerCase(Locale.ROOT);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return wanted.replaceAll("(?i)\\s*\\((?:compact|premium)\\)$", "").toLowerCase(Locale.ROOT);
    }

    /** The preference key of setting {@code name} for the voice with folder id {@code id}. */
    static String key(String id, String name) {
        return "pv." + id.toLowerCase(Locale.ROOT) + "." + name;
    }

    // Reading: the voice's own value, else the general one

    static int getInt(Context context, String voiceId, String name) {
        SharedPreferences prefs = prefs(context);
        Object[] spec = spec(name);
        int fallback = (Integer) spec[4];
        if (prefs == null) {
            return fallback;
        }
        try {
            if (voiceId != null && prefs.contains(key(voiceId, name))) {
                return prefs.getInt(key(voiceId, name), fallback);
            }
            return generalInt(prefs, spec);
        } catch (Throwable t) {
            return fallback;
        }
    }

    static boolean getBoolean(Context context, String voiceId, String name) {
        SharedPreferences prefs = prefs(context);
        Object[] spec = spec(name);
        boolean fallback = (Boolean) spec[4];
        if (prefs == null) {
            return fallback;
        }
        try {
            if (voiceId != null && prefs.contains(key(voiceId, name))) {
                return prefs.getBoolean(key(voiceId, name), fallback);
            }
            return prefs.getBoolean((String) spec[2], fallback);
        } catch (Throwable t) {
            return fallback;
        }
    }

    static String getString(Context context, String voiceId, String name) {
        SharedPreferences prefs = prefs(context);
        Object[] spec = spec(name);
        String fallback = (String) spec[4];
        if (prefs == null) {
            return fallback;
        }
        try {
            if (voiceId != null && prefs.contains(key(voiceId, name))) {
                return prefs.getString(key(voiceId, name), fallback);
            }
            return prefs.getString((String) spec[2], fallback);
        } catch (Throwable t) {
            return fallback;
        }
    }

    /**
     * A general slider value; older installs may only have the engine's text value (slider plus
     * offset) for speed, pitch and volume.
     */
    private static int generalInt(SharedPreferences prefs, Object[] spec) {
        String intKey = (String) spec[2];
        int fallback = (Integer) spec[4];
        if (prefs.contains(intKey)) {
            return prefs.getInt(intKey, fallback);
        }
        if (intKey.startsWith("language.ara.") && intKey.endsWith("_int")) {
            String engineKey = intKey.substring(0, intKey.length() - 4);
            int offset = engineKey.endsWith("volume") ? 0 : 50;
            try {
                String text = prefs.getString(engineKey, null);
                if (text != null) {
                    return Math.max(0, Math.min(100, (int) Math.round(Double.parseDouble(text.trim())) - offset));
                }
            } catch (Throwable ignored) {
            }
        }
        return fallback;
    }

    // Turning the option on and off

    /**
     * Turns the option on: "separate settings for the secondary voice" goes off, and every
     * installed voice without values of its own gets the ones it has been using.
     */
    static void enable(Context context) {
        SharedPreferences prefs = prefs(context);
        if (prefs == null) {
            return;
        }
        boolean separate = prefs.getBoolean("use_bilingual", true)
                && prefs.getBoolean("separate_secondary_settings", false);
        SharedPreferences.Editor editor = prefs.edit();
        List<VoiceCatalog.InstalledVoice> voices = VoiceCatalog.getInstalledAllVoices(context);
        for (VoiceCatalog.InstalledVoice voice : voices) {
            String id = voice.folderId.toLowerCase(Locale.ROOT);
            boolean useSecondary = separate && !voice.isArabic;
            for (Object[] spec : SETTINGS) {
                String name = (String) spec[0];
                String own = key(id, name);
                if (prefs.contains(own)) {
                    continue;
                }
                String source = useSecondary && spec[3] != null ? (String) spec[3] : (String) spec[2];
                char type = (Character) spec[1];
                try {
                    if (type == INT) {
                        editor.putInt(own, source.equals(spec[2]) ? generalInt(prefs, spec)
                                : prefs.getInt(source, (Integer) spec[4]));
                    } else if (type == BOOL) {
                        editor.putBoolean(own, prefs.getBoolean(source, (Boolean) spec[4]));
                    } else {
                        editor.putString(own, prefs.getString(source, (String) spec[4]));
                    }
                } catch (Throwable ignored) {
                    // A value of an unexpected type: the voice uses the general value.
                }
            }
        }
        editor.putBoolean("separate_secondary_settings", false);
        editor.putBoolean(PREF_ENABLED, true);
        editor.apply();
        FasihQualityHelper.scheduleApply(context);
    }

    /**
     * Gives the voice its own copy of every setting it still takes from the general ones, so its
     * screen shows and changes exactly what it uses.
     */
    static void ensureOwn(Context context, String voiceId) {
        SharedPreferences prefs = prefs(context);
        if (prefs == null || voiceId == null) {
            return;
        }
        SharedPreferences.Editor editor = prefs.edit();
        boolean changed = false;
        for (Object[] spec : SETTINGS) {
            String name = (String) spec[0];
            String own = key(voiceId, name);
            if (prefs.contains(own)) {
                continue;
            }
            char type = (Character) spec[1];
            if (type == INT) {
                editor.putInt(own, getInt(context, voiceId, name));
            } else if (type == BOOL) {
                editor.putBoolean(own, getBoolean(context, voiceId, name));
            } else {
                editor.putString(own, getString(context, voiceId, name));
            }
            changed = true;
        }
        if (changed) {
            editor.apply();
        }
    }

    /**
     * Gives one voice the settings that Fasih came with, its advanced ones too; the other voices and the general
     * settings are not touched. {@code engineName} and {@code folder} tell which advanced settings it has.
     */
    static void restoreDefaults(Context context, String voiceId, String engineName, java.io.File folder) {
        SharedPreferences prefs = prefs(context);
        if (prefs == null || voiceId == null) {
            return;
        }
        SharedPreferences.Editor editor = prefs.edit();
        for (Object[] spec : SETTINGS) {
            String own = key(voiceId, (String) spec[0]);
            char type = (Character) spec[1];
            if (type == INT) {
                editor.putInt(own, (Integer) spec[4]);
            } else if (type == BOOL) {
                editor.putBoolean(own, (Boolean) spec[4]);
            } else {
                editor.putString(own, (String) spec[4]);
            }
        }
        NeuralVoices.Spec neural = NeuralVoices.find(engineName);
        if (neural != null) {
            NeuralVoices.putDefaults(editor, neural);
        }
        KhaledLetters.putDefault(editor, neural != null || folder == null ? engineName : folder.getName());
        editor.apply();
        if (PremiumSettingsActivity.isPremiumFolder(folder)) {
            PremiumSettingsActivity.restoreDefaults(folder);
        }
        FasihQualityHelper.scheduleApply(context);
    }

    /** Turns the option off; the voices' own values are kept for the next time it is turned on. */
    static void disable(Context context) {
        SharedPreferences prefs = prefs(context);
        if (prefs == null) {
            return;
        }
        prefs.edit().putBoolean(PREF_ENABLED, false).apply();
        FasihQualityHelper.scheduleApply(context);
    }

    /** Rate, pitch and volume for {@code voice}, from its own settings and the request. */
    static double[] speechParameters(String voice, double requestRate, double requestPitch, double requestVolume) {
        String id = idOf(null, voice);
        double rate;
        double pitch;
        if (getBoolean(null, id, ALLOW_SR)) {
            rate = requestRate;
            pitch = requestPitch;
        } else {
            rate = (getInt(null, id, RATE) + 50) / 100.0;
            if (getBoolean(null, id, RATE_BOOST)) {
                rate *= RATE_BOOST_FACTOR;
            }
            pitch = (getInt(null, id, PITCH) + 50) / 100.0;
        }
        double volume = getInt(null, id, VOLUME) / 100.0 * requestVolume;
        return new double[]{
                Math.min(8.0, Math.max(0.2, rate)),
                Math.min(2.5, Math.max(0.3, pitch)),
                Math.min(4.0, Math.max(0.0, volume))};
    }

    /** The speed {@code voice} speaks at: its own while every voice has its settings, else {@code general}. */
    static double rateOf(Context context, String voice, double general) {
        return isEnabled(context) && ConvertSettings.active() == null
                ? speechParameters(voice, BilingualHelper.lastRequestRate, 1.0, 1.0)[0] : general;
    }

    /** The quality settings a voice folder should have while the option is on. */
    static FasihQualityHelper.QualityState qualityState(Context context, String folderName, boolean arabic) {
        String id = folderName.toLowerCase(Locale.ROOT);
        return new FasihQualityHelper.QualityState(getInt(context, id, CLARITY), getString(context, id, BREATHINESS),
                arabic && getBoolean(context, id, REPAIR), getBoolean(context, id, MODULATION));
    }
}
