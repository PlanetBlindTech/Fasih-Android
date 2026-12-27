package org.pbt.fasih;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.text.InputType;
import android.widget.EditText;
import android.widget.TextView;

/**
 * (the add-on 3.0's "Longest piece of a sentence") a sentence longer than this many characters is given
 * to the voice in pieces, cut at a sentence end, a comma or a space; 0 gives every sentence whole, however long
 * (speech can then take longer to start). 400 at first, 0 to 4000 in steps of 50; it also applies to Convert text to
 * audio.
 */
final class PieceLimit {
    static final String PREF = "piece_limit";
    static final int DEFAULT = 400;
    static final int MAX = 4000;
    static final int STEP = 50;

    private PieceLimit() {
    }

    static int get(Context context) {
        try {
            return clamp(PreferenceManager.getDefaultSharedPreferences(context).getInt(PREF, DEFAULT));
        } catch (Throwable t) {
            return DEFAULT;
        }
    }

    static int clamp(int v) {
        v = Math.max(0, Math.min(MAX, v));
        return Math.round(v / (float) STEP) * STEP;
    }

    static void bind(final Activity activity) {
        final TextView label = activity.findViewById(R.id.tv_piece_limit);
        android.view.View card = activity.findViewById(R.id.card_piece_limit);
        if (label == null || card == null) {
            return;
        }
        show(activity, label);
        card.setOnClickListener(v -> {
            NamedField field = new NamedField(activity, activity.getString(R.string.piece_limit_title));
            final EditText input = field.input;
            input.setInputType(InputType.TYPE_CLASS_NUMBER);
            input.setText(String.valueOf(get(activity)));
            input.setSelectAllOnFocus(true);
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(activity)
                    .setView(field.view)
                    .setPositiveButton(android.R.string.ok, (d, w) -> {
                        int value;
                        try {
                            value = Integer.parseInt(input.getText().toString().trim());
                        } catch (NumberFormatException e) {
                            value = get(activity);
                        }
                        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
                        prefs.edit().putInt(PREF, clamp(value)).apply();
                        show(activity, label);
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        });
    }

    private static void show(Activity activity, TextView label) {
        label.setText(activity.getString(R.string.piece_limit_title) + ": " + get(activity));
    }
}
