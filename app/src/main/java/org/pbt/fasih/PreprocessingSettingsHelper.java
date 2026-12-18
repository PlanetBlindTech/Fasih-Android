package org.pbt.fasih;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.Spinner;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

/**
 * Binds the "text preprocessing and diacritization settings" screen: diacritization and its model,
 * the punctuation level, emojis, the voices for numbers and emojis, and "use custom pronunciation
 * rules" with the entry to those rules.
 */
public final class PreprocessingSettingsHelper {

    private PreprocessingSettingsHelper() {
    }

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

        CompoundButton diacritize = activity.findViewById(R.id.switch_diacritize_arabic);
        if (diacritize != null) {
            diacritize.setChecked(prefs.getBoolean("diacritize_arabic", true));
            diacritize.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton button, boolean checked) {
                    prefs.edit().putBoolean("diacritize_arabic", checked).apply();
                    updateUi(activity);
                    notifyChange(activity);
                }
            });
        }

        DiacritizerModelHelper.setupModelButton(activity, R.string.diacritizer_model_rawi_barq,
                R.string.diacritizer_model_rawi, R.string.diacritizer_model_barq);

        CompoundButton shortBarq = activity.findViewById(R.id.switch_short_text_barq);
        if (shortBarq != null) {
            shortBarq.setChecked(DiacritizerModelHelper.isShortTextBarqOn(activity));
            // the explanation is read with the switch, not as a separate item
            shortBarq.setContentDescription(activity.getString(R.string.short_text_barq_title) + ". "
                    + activity.getString(R.string.short_text_barq_summary));
            shortBarq.setOnCheckedChangeListener((button, checked) -> {
                prefs.edit().putBoolean(DiacritizerModelHelper.PREF_SHORT_TEXT_BARQ, checked).apply();
                notifyChange(activity);
            });
        }

        Runnable changed = () -> notifyChange(activity);
        // the general level; each voice keeps its own while "independent settings for each voice" is on
        PunctuationLevelSetting.bind(activity, SymbolReadingHelper.PREF_LEVEL, changed);
        SettingsBinder.bindSwitch(activity, R.id.switch_read_emojis, prefs, DictionaryManager.PREF_READ_EMOJIS, true,
                () -> {
                    VoiceCustomizationHelper.updateVoiceCards(activity);
                    notifyChange(activity);
                });
        VoiceCustomizationHelper.setupVoiceCards(activity);

        CompoundButton custom = activity.findViewById(R.id.switch_custom_rules);
        if (custom != null) {
            custom.setChecked(PronunciationRules.isCustom(prefs));
            // the explanation is read with the switch, not as a separate item
            custom.setContentDescription(activity.getString(R.string.custom_rules_title) + ". "
                    + activity.getString(R.string.custom_rules_summary));
            custom.setOnCheckedChangeListener((button, checked) -> {
                prefs.edit().putBoolean(PronunciationRules.PREF_CUSTOM, checked).commit();
                PronunciationRules.reload(activity);
                updateUi(activity);
                notifyChange(activity);
            });
        }
        View rules = activity.findViewById(R.id.btn_pronunciation_rules);
        if (rules != null) {
            rules.setOnClickListener(v -> activity.startActivity(new Intent(activity, PronunciationRulesActivity.class)));
        }
        updateUi(activity);
    }

    /**
     * The model card only while diacritization is on, the punctuation level only while the voices
     * do not each have their own, the emoji voice only while emojis are read, and the entry to the
     * rules only while the custom rules are used.
     */
    public static void updateUi(Activity activity) {
        if (activity == null) {
            return;
        }
        int visibility = PreferenceManager.getDefaultSharedPreferences(activity).getBoolean("diacritize_arabic", true)
                ? View.VISIBLE : View.GONE;
        View modelCard = activity.findViewById(R.id.card_diacritizer_model);
        if (modelCard != null) {
            modelCard.setVisibility(visibility);
        }
        // short texts by Barq: offered only when Rawi or Rawi + Barq is chosen (with Barq it changes nothing)
        int shortVisibility = DiacritizerModelHelper.isBarqSelected(activity) ? View.GONE : View.VISIBLE;
        View shortSwitch = activity.findViewById(R.id.switch_short_text_barq);
        if (shortSwitch != null) {
            shortSwitch.setVisibility(shortVisibility);
        }
        View shortSummary = activity.findViewById(R.id.tv_short_text_barq_summary);
        if (shortSummary != null) {
            shortSummary.setVisibility(shortVisibility);
        }
        View punctuation = activity.findViewById(R.id.card_punctuation_level);
        if (punctuation != null) {
            punctuation.setVisibility(VoiceSettings.isEnabled(activity) ? View.GONE : View.VISIBLE);
        }
        VoiceCustomizationHelper.updateVoiceCards(activity);
        View rules = activity.findViewById(R.id.btn_pronunciation_rules);
        if (rules != null) {
            rules.setVisibility(PronunciationRules.isCustom(PreferenceManager.getDefaultSharedPreferences(activity))
                    ? View.VISIBLE : View.GONE);
        }
    }
}
