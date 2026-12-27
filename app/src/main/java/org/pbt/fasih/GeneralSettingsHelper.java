package org.pbt.fasih;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.TextView;
import com.google.android.material.appbar.MaterialToolbar;

/** The general (or, when the secondary voice has its own settings, primary voice) settings screen. */
public final class GeneralSettingsHelper {

    private GeneralSettingsHelper() {
    }

    /** Tells the speech service that a setting changed. */
    public static void notifyChange(Activity activity) {
        if (activity == null) {
            return;
        }
        try {
            LocalBroadcastManager.getInstance(activity).sendBroadcast(new Intent(RHVoiceService.ACTION_CONFIG_CHANGE));
        } catch (Throwable ignored) {
        }
    }

    public static void setup(final Activity activity) {
        if (activity == null) {
            return;
        }
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
        Runnable changed = () -> notifyChange(activity);
        updateToolbar(activity);
        SettingsBinder.bindSlider(activity, R.id.seek_speed, prefs, "language.ara.rate_int", 50, "language.ara.rate", 50, changed);
        SettingsBinder.bindSwitch(activity, R.id.switch_rate_boost, prefs, "rate_boost", false, changed);
        SettingsBinder.bindSlider(activity, R.id.seek_pitch, prefs, "language.ara.pitch_int", 50, "language.ara.pitch", 50, changed);
        SettingsBinder.bindSlider(activity, R.id.seek_volume, prefs, "language.ara.volume_int", 100, "language.ara.volume", 0, changed);
        SettingsBinder.bindScreenReaderControl(activity, R.id.switch_allow_screen_reader_rate_pitch, prefs,
                "allow_screen_reader_rate_pitch", changed);
        ConsonantRepairHelper.setupCard(activity);
        PieceLimit.bind(activity);
        BatteryOptimizationHelper.bind(activity);
        SettingsActivityHelper.setup(activity);
        bindPerVoiceSwitch(activity);
        updatePerVoiceVisibility(activity);
        // Turning automatic checks back on checks again on the next start instead of waiting a day.
        SettingsBinder.bindSwitch(activity, R.id.switch_auto_check_updates, prefs, UpdateHelper.PREF_AUTO_CHECK_UPDATES, true,
                () -> {
                    if (prefs.getBoolean(UpdateHelper.PREF_AUTO_CHECK_UPDATES, true)) {
                        prefs.edit().remove(UpdateHelper.PREF_LAST_AUTO_CHECK_MS).apply();
                    }
                });
    }

    public static boolean isSeparateSecondaryActive(Activity activity) {
        if (activity == null || VoiceCatalog.getInstalledSecondaryVoices(activity).isEmpty()
                || VoiceCatalog.isBilingualPrimary(activity)) {
            return false;
        }
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
        return prefs.getBoolean("use_bilingual", true) && prefs.getBoolean("separate_secondary_settings", false)
                && !VoiceSettings.isEnabled(activity);
    }

    /** Settings each voice has of its own while "independent settings for each voice" is on. */
    private static final int[] VOICE_TUNABLE = {
            R.id.switch_allow_screen_reader_rate_pitch, R.id.card_seek_speed, R.id.card_seek_pitch,
            R.id.seek_volume, R.id.seek_high_pass, R.id.card_advanced_settings,
            R.id.switch_use_48khz, R.id.switch_boost_volume,
    };

    private static void bindPerVoiceSwitch(final Activity activity) {
        CompoundButton toggle = activity.findViewById(R.id.switch_per_voice_settings);
        if (toggle == null) {
            return;
        }
        toggle.setChecked(VoiceSettings.isEnabled(activity));
        toggle.setOnCheckedChangeListener((button, checked) -> {
            if (checked) {
                VoiceSettings.enable(activity);
                // The two options exclude each other.
                CompoundButton separate = activity.findViewById(R.id.switch_separate_secondary);
                if (separate != null && separate.isChecked()) {
                    separate.setChecked(false);
                }
            } else {
                VoiceSettings.disable(activity);
            }
            updateToolbar(activity);
            notifyChange(activity);
        });
    }

    /**
     * While each voice has its own settings, the general screen hides them (they are set in "Voice
     * settings") together with "separate settings for the secondary voice"; otherwise they are
     * shown as usual.
     */
    static void updatePerVoiceVisibility(Activity activity) {
        if (activity == null || activity.findViewById(R.id.switch_per_voice_settings) == null) {
            return;
        }
        boolean perVoice = VoiceSettings.isEnabled(activity);
        if (perVoice) {
            for (int id : VOICE_TUNABLE) {
                setCardVisible(activity, id, false);
            }
            setCardVisible(activity, R.id.switch_separate_secondary, false);
            return;
        }
        for (int id : VOICE_TUNABLE) {
            if (id != R.id.card_seek_speed && id != R.id.card_seek_pitch && id != R.id.card_advanced_settings) {
                setCardVisible(activity, id, true);
            }
        }
        CompoundButton allow = activity.findViewById(R.id.switch_allow_screen_reader_rate_pitch);
        boolean showRateAndPitch = allow == null || !allow.isChecked();
        setCardVisible(activity, R.id.card_seek_speed, showRateAndPitch);
        setCardVisible(activity, R.id.card_seek_pitch, showRateAndPitch);
        FasihQualityHelper.updateGeneralSettingsCard(activity);
        SettingsActivityHelper.updateSecondaryVisibility(activity);
    }

    /** Shows or hides the card that holds {@code viewId}. */
    private static void setCardVisible(Activity activity, int viewId, boolean visible) {
        View view = activity.findViewById(viewId);
        View card = view;
        while (card != null && !(card instanceof com.google.android.material.card.MaterialCardView)) {
            card = card.getParent() instanceof View ? (View) card.getParent() : null;
        }
        View target = card != null ? card : view;
        if (target != null) {
            target.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    public static void updateToolbar(Activity activity) {
        if (activity == null) {
            return;
        }
        boolean separate = isSeparateSecondaryActive(activity);
        MaterialToolbar toolbar = activity.findViewById(R.id.settings_toolbar);
        if (toolbar != null) {
            toolbar.setTitle(separate ? R.string.primary_voice_settings : R.string.general_settings);
        }
        ConsonantRepairHelper.updateCard(activity);
        SettingsActivityHelper.updateSecondaryVisibility(activity);
        updatePerVoiceVisibility(activity);
    }

    public static void updateSettingsActivityUi(Activity activity) {
        if (activity == null) {
            return;
        }
        boolean separate = isSeparateSecondaryActive(activity);
        TextView title = activity.findViewById(R.id.tv_general_settings_title);
        if (title != null) {
            title.setText(separate ? R.string.primary_voice_settings : R.string.general_settings);
        }
        View secondaryCard = activity.findViewById(R.id.card_secondary_settings);
        if (secondaryCard != null) {
            secondaryCard.setVisibility(separate ? View.VISIBLE : View.GONE);
        }
        View voicesCard = activity.findViewById(R.id.btn_voices_settings);
        if (voicesCard != null) {
            voicesCard.setVisibility(VoiceSettings.isEnabled(activity) ? View.VISIBLE : View.GONE);
        }
    }
}
