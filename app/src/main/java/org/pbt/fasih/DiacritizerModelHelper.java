package org.pbt.fasih;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.util.Log;
import com.planetblindtech.barq.barq;

public final class DiacritizerModelHelper {
    public static final String MODEL_BARQ = "barq";
    public static final String MODEL_RAWI = "rawi";
    /** Rawi, with Barq's word wherever Rawi is unsure (the default, as in Fasih for NVDA 2.1). */
    public static final String MODEL_RAWI_BARQ = "rawi_barq";
    public static final String PREF_DIACRITIZER_MODEL = "diacritizer_model";
    /** Set once Rawi users have been moved to Rawi + Barq; after that every choice is kept. */
    private static final String PREF_RAWI_BARQ_MOVED = "diacritizer_rawi_barq_moved";
    /** Set when a Rawi failure moved the setting to Barq; a user who then picks Rawi again is not moved a second time. */
    private static final String PREF_RAWI_AUTO_SWITCHED = "diacritizer_rawi_auto_switched";
    /** Order of the choices in the picker. */
    static final String[] PICKER_MODELS = {MODEL_RAWI_BARQ, MODEL_RAWI, MODEL_BARQ};
    private static final String TAG = "ArabicDiacritizer";

    private DiacritizerModelHelper() {
    }

    /** The diacritizer in use: the one chosen in the settings. */
    /**
     * Rawi cannot run on this phone. The first time, the setting moves to Barq and true is returned; once the
     * user has chosen Rawi again after that, the setting is left as it is.
     */
    static boolean switchToBarqAfterRawiFailure(Context context) {
        if (context == null) {
            return false;
        }
        try {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
            if (prefs.getBoolean(PREF_RAWI_AUTO_SWITCHED, false) || MODEL_BARQ.equals(prefs.getString(PREF_DIACRITIZER_MODEL, ""))) {
                return false;
            }
            prefs.edit().putString(PREF_DIACRITIZER_MODEL, MODEL_BARQ).putBoolean(PREF_RAWI_BARQ_MOVED, true)
                    .putBoolean(PREF_RAWI_AUTO_SWITCHED, true).apply();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Set when a Barq failure moved the setting to Rawi; a user who then picks Barq again is not moved a second time. */
    private static final String PREF_BARQ_AUTO_SWITCHED = "diacritizer_barq_auto_switched";

    /**
     * Barq cannot run on this phone while it is the chosen model. The first time, the setting moves to Rawi and
     * true is returned. With Rawi + Barq chosen nothing is moved: Rawi alone diacritizes until Barq works.
     */
    static boolean switchToRawiAfterBarqFailure(Context context) {
        if (context == null) {
            return false;
        }
        try {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
            if (prefs.getBoolean(PREF_BARQ_AUTO_SWITCHED, false) || !MODEL_BARQ.equals(getChosenModel(context))) {
                return false;
            }
            prefs.edit().putString(PREF_DIACRITIZER_MODEL, MODEL_RAWI).putBoolean(PREF_RAWI_BARQ_MOVED, true)
                    .putBoolean(PREF_BARQ_AUTO_SWITCHED, true).apply();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Barq loaded: a later failure may move the setting to Rawi again. */
    static void barqLoaded(Context context) {
        if (context == null) {
            return;
        }
        try {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
            if (prefs.getBoolean(PREF_BARQ_AUTO_SWITCHED, false)) {
                prefs.edit().remove(PREF_BARQ_AUTO_SWITCHED).apply();
            }
        } catch (Throwable ignored) {
        }
    }

    /** Rawi loaded: a later failure may move the setting to Barq again. */
    static void rawiLoaded(Context context) {
        if (context == null) {
            return;
        }
        try {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
            if (prefs.getBoolean(PREF_RAWI_AUTO_SWITCHED, false)) {
                prefs.edit().remove(PREF_RAWI_AUTO_SWITCHED).apply();
            }
        } catch (Throwable ignored) {
        }
    }

    public static String getSelectedModel(Context context) {
        return getChosenModel(context);
    }

    /** The model chosen in the settings; Rawi + Barq when none was chosen. */
    public static String getChosenModel(Context context) {
        if (context == null) {
            return MODEL_RAWI_BARQ;
        }
        try {
            Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(app);
            String model = prefs.getString(PREF_DIACRITIZER_MODEL, MODEL_RAWI_BARQ);
            if (!prefs.getBoolean(PREF_RAWI_BARQ_MOVED, false)) {
                // Rawi was the default before Rawi + Barq: its users move to Rawi + Barq once, and can pick
                // Rawi again in the settings, which is then kept. A choice of Barq is never changed.
                SharedPreferences.Editor edit = prefs.edit().putBoolean(PREF_RAWI_BARQ_MOVED, true);
                if (model != null && MODEL_RAWI.equalsIgnoreCase(model.trim())) {
                    edit.putString(PREF_DIACRITIZER_MODEL, MODEL_RAWI_BARQ);
                    model = MODEL_RAWI_BARQ;
                }
                edit.apply();
            }
            return normalize(model);
        } catch (Throwable t) {
            return MODEL_RAWI_BARQ;
        }
    }

    private static String normalize(String model) {
        if (model != null) {
            String m = model.trim();
            if (MODEL_BARQ.equalsIgnoreCase(m)) return MODEL_BARQ;
            if (MODEL_RAWI.equalsIgnoreCase(m)) return MODEL_RAWI;
        }
        return MODEL_RAWI_BARQ;
    }

    public static boolean isBarqSelected(Context context) {
        return MODEL_BARQ.equals(getSelectedModel(context));
    }

    public static boolean isRawiBarqSelected(Context context) {
        return MODEL_RAWI_BARQ.equals(getSelectedModel(context));
    }

    /** Short texts go to Barq when Rawi or Rawi + Barq is chosen. On unless switched off. */
    public static final String PREF_SHORT_TEXT_BARQ = "short_text_barq";

    public static boolean isShortTextBarqOn(Context context) {
        try {
            return PreferenceManager.getDefaultSharedPreferences(context).getBoolean(PREF_SHORT_TEXT_BARQ, true);
        } catch (Throwable t) {
            return true;
        }
    }

    /** Cache keys include the model, so switching models does not reuse the other model's output. */
    public static String makeCacheKey(Context context, String text) {
        return getSelectedModel(context) + ":" + text;
    }

    /** The model picker button of the preprocessing screen (same look and behaviour as the voice buttons). */
    public static void setupModelButton(final Activity activity, int rawiBarqLabel, int rawiLabel, int barqLabel) {
        if (activity == null) {
            return;
        }
        final String[] labels = {activity.getString(rawiBarqLabel), activity.getString(rawiLabel), activity.getString(barqLabel)};
        String chosen = getChosenModel(activity);
        int selected = 0;
        for (int i = 0; i < PICKER_MODELS.length; i++) {
            if (PICKER_MODELS[i].equals(chosen)) selected = i;
        }
        PickerButton.bind(activity, activity.findViewById(R.id.btn_diacritizer_model),
                activity.findViewById(R.id.tv_diacritizer_model_label), activity.findViewById(R.id.tv_diacritizer_model_value),
                R.string.select_diacritizer_model_title, labels, selected, position -> {
                    if (position < 0 || position >= PICKER_MODELS.length) {
                        return;
                    }
                    String model = PICKER_MODELS[position];
                    try {
                        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
                        if (!model.equals(getChosenModel(activity))) {
                            prefs.edit().putString(PREF_DIACRITIZER_MODEL, model).putBoolean(PREF_RAWI_BARQ_MOVED, true).apply();
                            PreprocessingSettingsHelper.notifyChange(activity);
                        }
                    } catch (Throwable ignored) {
                    }
                    setupModelButton(activity, rawiBarqLabel, rawiLabel, barqLabel);
                    PreprocessingSettingsHelper.updateUi(activity);
                });
    }

    /** Why the last loadBarq returned null, for the error report. */
    static volatile String lastBarqError = "unknown";

    public static barq loadBarq(Context context) {
        if (context == null) {
            return null;
        }
        try {
            if (context.getApplicationContext() != null) {
                context = context.getApplicationContext();
            }
            barq engine = barq.fromAssets(context);
            if (engine != null && engine.isOpen()) {
                Log.i(TAG, "Barq Diacritizer loaded successfully (vocab=" + engine.getVocabSize() + ", neural=" + engine.hasNeuralIrab() + ")");
                return engine;
            }
            lastBarqError = engine == null ? "the Barq model cannot be opened" : "the Barq model is not open";
        } catch (Throwable t) {
            Log.e(TAG, "Error loading Barq diacritizer", t);
            lastBarqError = t.getClass().getName() + ": " + t.getMessage();
        }
        return null;
    }

    public static void closeBarq(barq engine) {
        if (engine != null) {
            try {
                engine.close();
            } catch (Throwable t) {
                Log.w(TAG, "Error releasing Barq resources", t);
            }
        }
    }

    public static boolean isBarqOpen(barq engine) {
        if (engine != null) {
            try {
                return engine.isOpen();
            } catch (Throwable t) {
                return false;
            }
        }
        return false;
    }

    public static String diacritizeBarq(barq engine, String text) {
        if (engine == null || text == null || text.isEmpty()) {
            return null;
        }
        try {
            return engine.diacritize(text);
        } catch (Throwable t) {
            Log.e(TAG, "Error during Barq diacritization", t);
            return null;
        }
    }

    /** Barq's reading of a text some of whose words carry marks of the writer's, every one of them kept; null: none. */
    static String diacritizeKeepingMarks(barq engine, String text) {
        if (!isBarqOpen(engine) || text == null || text.isEmpty()) {
            return null;
        }
        try {
            return engine.diacritizeKeepingMarks(text);
        } catch (Throwable t) {
            Log.e(TAG, "Error during Barq diacritization", t);
            return null;
        }
    }
}
