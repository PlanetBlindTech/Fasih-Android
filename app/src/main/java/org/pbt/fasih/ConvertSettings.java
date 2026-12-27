package org.pbt.fasih;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.preference.PreferenceManager;

/**
 * "Convert with independent settings": the voices, speed, pitch, volume, 48 kHz output and high-pass filter chosen
 * on the convert page. They travel with each conversion request and hold only while the engine reads that request,
 * so the app's own settings are never changed. The page remembers the last values.
 */
final class ConvertSettings {
    static final String EXTRA = "org.pbt.fasih.convert_settings";
    /** Marks every request of Convert text to audio (with or without its own settings). */
    static final String EXTRA_CONVERTING = "org.pbt.fasih.converting";
    private static final ThreadLocal<Boolean> CONVERTING = new ThreadLocal<>();
    /** The request is cut out of a longer text that goes on after it: the pause of its last mark belongs to its sound. */
    static final String EXTRA_GOES_ON = "org.pbt.fasih.goes_on";
    private static final ThreadLocal<Boolean> GOES_ON = new ThreadLocal<>();

    static boolean goesOn() {
        return Boolean.TRUE.equals(GOES_ON.get());
    }

    /** True on a thread working for a conversion request. */
    static boolean converting() {
        return Boolean.TRUE.equals(CONVERTING.get());
    }

    static void setConverting(boolean on) {
        if (on) {
            CONVERTING.set(Boolean.TRUE);
        } else {
            CONVERTING.remove();
        }
    }

    static final String PREF_ON = "convert_independent";
    private static final String P = "convert_";

    String primary;
    String secondary;
    /** Sliders as on the settings screen: speed and pitch 0..350 / 0..150 (50 = normal), volume 0..250 (100). */
    int rate = 50;
    int pitch = 50;
    int volume = 100;
    boolean rateBoost;
    boolean use48k;
    int highPass;

    private static final ThreadLocal<ConvertSettings> ACTIVE = new ThreadLocal<>();

    /** The settings of the request being read on this thread, or null. */
    static ConvertSettings active() {
        return ACTIVE.get();
    }

    /** Carries the settings to another thread working for the same request (null clears them). */
    static void use(ConvertSettings settings) {
        if (settings == null) {
            ACTIVE.remove();
        } else {
            ACTIVE.set(settings);
        }
    }

    /** Called when the engine starts a request: holds its settings until {@link #end}. */
    static void begin(Bundle params) {
        boolean conv = false;
        try {
            conv = params != null && params.getBoolean(EXTRA_CONVERTING, false);
        } catch (Throwable ignored) {
        }
        setConverting(conv);
        GOES_ON.remove();
        try {
            if (conv && params.getBoolean(EXTRA_GOES_ON, false)) {
                GOES_ON.set(Boolean.TRUE);
            }
        } catch (Throwable ignored) {
        }
        ConvertSettings s = null;
        if (params != null) {
            try {
                Bundle b = params.getBundle(EXTRA);
                if (b != null) {
                    s = new ConvertSettings();
                    s.primary = b.getString("primary");
                    s.secondary = b.getString("secondary");
                    s.rate = b.getInt("rate", 50);
                    s.pitch = b.getInt("pitch", 50);
                    s.volume = b.getInt("volume", 100);
                    s.rateBoost = b.getBoolean("rateBoost", false);
                    s.use48k = b.getBoolean("use48k", false);
                    s.highPass = b.getInt("highPass", 0);
                }
            } catch (Throwable ignored) {
                s = null;
            }
        }
        use(s);
    }

    static void end() {
        ACTIVE.remove();
        CONVERTING.remove();
        GOES_ON.remove();
    }

    Bundle toBundle() {
        Bundle b = new Bundle();
        b.putString("primary", primary);
        b.putString("secondary", secondary);
        b.putInt("rate", rate);
        b.putInt("pitch", pitch);
        b.putInt("volume", volume);
        b.putBoolean("rateBoost", rateBoost);
        b.putBoolean("use48k", use48k);
        b.putInt("highPass", highPass);
        return b;
    }

    double engineRate() {
        double r = (rate + 50) / 100.0 * (rateBoost ? VoiceSettings.RATE_BOOST_FACTOR : 1.0);
        return Math.min(8.0, Math.max(0.2, r));
    }

    double enginePitch() {
        return Math.min(2.5, Math.max(0.3, (pitch + 50) / 100.0));
    }

    double engineVolume() {
        return Math.min(4.0, Math.max(0.0, volume / 100.0));
    }

    /** The last values chosen on the page; the first time, the app's own. */
    static ConvertSettings load(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        ConvertSettings s = new ConvertSettings();
        s.primary = prefs.getString(P + "primary", VoiceSelectorHelper.getDefaultPrimaryVoice(context));
        s.secondary = prefs.getString(P + "secondary", VoiceSelectorHelper.resolveSecondaryVoice(context));
        s.rate = prefs.getInt(P + "rate", prefs.getInt("language.ara.rate_int", 50));
        s.pitch = prefs.getInt(P + "pitch", prefs.getInt("language.ara.pitch_int", 50));
        s.volume = prefs.getInt(P + "volume", prefs.getInt("language.ara.volume_int", 100));
        s.rateBoost = prefs.getBoolean(P + "rateBoost", prefs.getBoolean("rate_boost", false));
        s.use48k = prefs.getBoolean(P + "use48k", prefs.getBoolean("use_48khz", false));
        s.highPass = prefs.getInt(P + "highPass", prefs.getInt("high_pass_filter", 0));
        return s;
    }

    void save(Context context) {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putString(P + "primary", primary)
                .putString(P + "secondary", secondary)
                .putInt(P + "rate", rate)
                .putInt(P + "pitch", pitch)
                .putInt(P + "volume", volume)
                .putBoolean(P + "rateBoost", rateBoost)
                .putBoolean(P + "use48k", use48k)
                .putInt(P + "highPass", highPass)
                .apply();
    }
}
