package org.pbt.fasih;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.TextView;

import java.util.Locale;

/**
 * "Improve the sound of some letters", in the advanced settings of the voice Khaled and of no other: the ص and س of each
 * of its three qualities ({@link HissFilter}), and the ر of Khaled Neural, held a little longer. Each quality keeps its own
 * choice, off at first.
 */
final class KhaledLetters {
    static final int NONE = 0;
    static final int COMPACT = 1;
    static final int PREMIUM = 2;
    static final int NEURAL = 3;
    private static final String[] KEYS = {null, "khaled_letters.compact", "khaled_letters.premium", "khaled_letters.neural"};
    /** How loud its vowels are as they come from the engine, measured on 36 sentences of each. */
    private static final double[] VOWELS = {0, 19.9, 20.0, 18.8};
    static final String NEURAL_ID = "Khaled-Neural";
    /** Listened to: 1.4 times as long, and never under six frames of the model (70 ms). */
    static final float LONGER_R = 1.4f;
    static final float LEAST_R = 6f;

    private KhaledLetters() {
    }

    /** Which Khaled {@code voice} is, by any of its names, or {@link #NONE}. */
    static int qualityOf(String voice) {
        if (voice == null || voice.length() < 6 || !voice.regionMatches(true, 0, "khaled", 0, 6)) {
            return NONE;
        }
        NeuralVoices.Spec neural = NeuralVoices.find(voice);
        if (neural != null) {
            return NEURAL_ID.equals(neural.id) ? NEURAL : NONE;
        }
        String name = RegexCache.of("[\\s()_-]+").matcher(voice.toLowerCase(Locale.ROOT)).replaceAll(" ").trim();
        return "khaled".equals(name) || "khaled compact".equals(name) ? COMPACT : "khaled premium".equals(name) ? PREMIUM : NONE;
    }

    static boolean isOn(Context context, int quality) {
        try {
            return quality != NONE && context != null
                    && PreferenceManager.getDefaultSharedPreferences(context).getBoolean(KEYS[quality], false);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Off again for {@code voice}, when it is one of Khaled's. */
    static void putDefault(SharedPreferences.Editor editor, String voice) {
        int quality = qualityOf(voice);
        if (quality != NONE) {
            editor.remove(KEYS[quality]);
        }
    }

    /** The filter for what {@code voice} says now; null for every other voice, and while the option is off. */
    static HissFilter filterFor(Context context, String voice) {
        int quality = qualityOf(voice);
        return isOn(context, quality) ? new HissFilter(VOWELS[quality]) : null;
    }

    /** Shows the option on a screen of advanced settings when that is Khaled's. */
    static void bind(android.app.Activity screen, String voice) {
        View card = screen.findViewById(R.id.card_khaled_letters);
        CompoundButton toggle = screen.findViewById(R.id.switch_khaled_letters);
        TextView desc = screen.findViewById(R.id.tv_khaled_letters_desc);
        if (card == null || toggle == null || desc == null) {
            return;
        }
        final int quality = qualityOf(voice);
        card.setVisibility(quality == NONE ? View.GONE : View.VISIBLE);
        if (quality == NONE) {
            toggle.setOnCheckedChangeListener(null);
            return;
        }
        desc.setText(quality == NEURAL ? R.string.khaled_letters_desc_neural : R.string.khaled_letters_desc);
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(screen);
        toggle.setChecked(isOn(screen, quality));
        toggle.setOnCheckedChangeListener((button, checked) -> prefs.edit().putBoolean(KEYS[quality], checked).apply());
    }
}
