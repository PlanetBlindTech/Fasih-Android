package org.pbt.fasih;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

/**
 * Per-utterance audio chain: volume boost / high-pass filtering
 * ({@link PcmProcessor}) followed by optional resampling to 48 kHz
 * ({@link StreamingPcmResampler}).
 *
 * When "separate secondary settings" is on, the secondary (non-Arabic) voice
 * gets its own boost, high-pass and 48 kHz settings. The voice that is
 * currently speaking is published in {@link #activeVoice}.
 */
public final class AudioFilter {
    private static final int OUTPUT_RATE_48K = 48000;
    private static final int GAIN_NORMAL = 50;

    /** Name of the voice currently being synthesised (set by the service). */
    public static volatile String activeVoice;

    private final PcmProcessor processor;
    private final PcmProcessor secProcessor;
    private final StreamingPcmResampler resampler;
    private final boolean separateSecondary;
    private final boolean use48khz;
    private final boolean boostPrimary;
    private final boolean boostSecondary;
    /** Each voice has its own boost and high-pass ("independent settings for each voice"). */
    private final boolean perVoice;
    private final Context context;
    private final int sampleRate;
    private final java.util.Map<String, PcmProcessor> voiceProcessors = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String, Boolean> voiceBoost = new java.util.concurrent.ConcurrentHashMap<>();

    /** Whether "boost volume" is on for {@code voice} (the secondary voice may have its own switch). */
    public boolean isBoosted(String voice) {
        if (perVoice && voice != null) {
            Boolean boost = voiceBoost.get(voice);
            if (boost == null) {
                boost = VoiceSettings.getBoolean(context, VoiceSettings.idOf(context, voice), VoiceSettings.BOOST);
                voiceBoost.put(voice, boost);
            }
            return boost;
        }
        return voice != null && !BilingualHelper.isArabicVoice(voice) ? boostSecondary : boostPrimary;
    }

    private PcmProcessor processorFor(String voice) {
        PcmProcessor own = voiceProcessors.get(voice);
        if (own == null) {
            int highPass = VoiceSettings.getInt(context, VoiceSettings.idOf(context, voice), VoiceSettings.HIGH_PASS);
            own = new PcmProcessor(sampleRate, 1, GAIN_NORMAL, highPass);
            voiceProcessors.put(voice, own);
        }
        return own;
    }

    /** {@code firstVoice}: the voice about to speak; null takes the one that spoke last. */
    AudioFilter(Context context, int sampleRate, String firstVoice) {
        boolean boostVolume = false;
        int highPass = 0;
        boolean wants48khz = false;
        boolean separate = false;
        boolean secBoostVolume = false;
        int secHighPass = 0;
        boolean secWants48khz = false;
        if (context != null) {
            try {
                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
                boostVolume = prefs.getBoolean("boost_volume", false);
                highPass = prefs.getInt("high_pass_filter", 0);
                wants48khz = prefs.getBoolean("use_48khz", false);
                separate = prefs.getBoolean("separate_secondary_settings", false);
                secBoostVolume = prefs.getBoolean("sec_boost_volume", false);
                secHighPass = prefs.getInt("sec_high_pass_filter", 0);
                secWants48khz = prefs.getBoolean("sec_use_48khz", false);
            } catch (Throwable ignored) {
                // Keep the defaults for whatever could not be read.
            }
        }
        ConvertSettings own = ConvertSettings.active();
        if (own != null) {
            highPass = own.highPass;
            wants48khz = own.use48k;
            separate = false;
        }
        this.context = context;
        this.sampleRate = sampleRate;
        this.perVoice = context != null && own == null && VoiceSettings.isEnabled(context);
        if (perVoice) {
            separate = false;
        }
        this.separateSecondary = separate;
        // Volume boost is part of loudness normalization (Player); these only filter.
        this.boostPrimary = boostVolume;
        this.boostSecondary = separate ? secBoostVolume : boostVolume;
        this.processor = new PcmProcessor(sampleRate, 1, GAIN_NORMAL, highPass);
        this.secProcessor = new PcmProcessor(sampleRate, 1, GAIN_NORMAL, secHighPass);

        String voice = firstVoice != null && !firstVoice.isEmpty() ? firstVoice : activeVoice;
        if (perVoice) {
            String speaking = voice != null ? voice : VoiceSelectorHelper.resolveVoice(context, null);
            wants48khz = VoiceSettings.getBoolean(context, VoiceSettings.idOf(context, speaking), VoiceSettings.USE_48K);
        } else if (separate && voice != null && !BilingualHelper.isArabicVoice(voice)) {
            wants48khz = secWants48khz;
        }
        this.use48khz = wants48khz;
        this.resampler = wants48khz
                ? new StreamingPcmResampler(sampleRate, 1, OUTPUT_RATE_48K, 1)
                : null;
    }

    public short[] finish() {
        if (!use48khz || resampler == null) {
            return new short[0];
        }
        return resampler.finish();
    }

    public int getEffectiveSampleRate(int sampleRate) {
        return use48khz ? OUTPUT_RATE_48K : sampleRate;
    }

    public short[] process(short[] samples, String voice) {
        if (samples == null || samples.length == 0) {
            return samples;
        }
        short[] out;
        if (perVoice && voice != null) {
            out = processorFor(voice).process(samples);
        } else {
            boolean secondary = separateSecondary && voice != null && !BilingualHelper.isArabicVoice(voice);
            out = (secondary ? secProcessor : processor).process(samples);
        }
        if (use48khz && resampler != null) {
            return resampler.process(out);
        }
        return out;
    }
}
