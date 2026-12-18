package org.pbt.fasih;

import android.content.Context;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * The picker buttons (voices, diacritizer model, diacritization type): a dim title line and the current
 * choice in bold, read as one button. A tap opens a single-choice list that closes on a choice; Back or
 * a tap outside closes it without a change.
 */
final class PickerButton {

    interface OnChosen {
        void chosen(int index);
    }

    private PickerButton() {
    }

    static void bind(final Context context, View button, TextView label, TextView value, final int titleRes,
                     final String[] labels, final int selected, final OnChosen onChosen) {
        if (context == null || button == null || labels == null) {
            return;
        }
        String title = context.getString(titleRes);
        final int current = labels.length == 0 ? -1 : Math.max(0, Math.min(selected, labels.length - 1));
        String shown = current < 0 ? "" : labels[current];
        if (label != null) {
            label.setText(title);
        }
        if (value != null) {
            value.setText(shown);
        }
        // Read as one button: "Select primary voice, Zayd, Compact, Arabic".
        button.setContentDescription(shown.isEmpty() ? title
                : title + context.getString(R.string.voice_label_separator) + shown);
        ViewCompat.setAccessibilityDelegate(button, new AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull View host, @NonNull AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(android.widget.Button.class.getName());
            }
        });
        button.setOnClickListener(v -> {
            if (labels.length == 0) {
                return;
            }
            new MaterialAlertDialogBuilder(v.getContext())
                    .setTitle(titleRes)
                    .setSingleChoiceItems(labels, current, (dialog, which) -> {
                        dialog.dismiss();
                        if (which != current && onChosen != null) {
                            onChosen.chosen(which);
                        }
                    })
                    .show();
        });
    }
}
