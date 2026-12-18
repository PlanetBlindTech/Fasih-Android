package org.pbt.fasih;

import android.os.Build;
import android.view.View;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * From Android 15 an app that targets it is drawn behind the keyboard and the navigation bar, and
 * "adjustResize" no longer makes room for the keyboard on its own. This keeps a screen's bottom
 * (the text box, its action button) above the keyboard and the navigation bar, as before.
 */
public final class KeyboardInsetsHelper {
    private KeyboardInsetsHelper() {
    }

    /** Pads {@code view}'s bottom by the keyboard, or by the navigation bar when no keyboard is shown. */
    public static void keepAboveKeyboard(View view) {
        if (view == null || Build.VERSION.SDK_INT < 35) {
            // Older versions still resize the window for the keyboard.
            return;
        }
        final int basePadding = view.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(view, (v, insets) -> {
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            int bottom = Math.max(ime.bottom, bars.bottom);
            if (v.getPaddingBottom() != basePadding + bottom) {
                v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), basePadding + bottom);
            }
            return insets;
        });
        ViewCompat.requestApplyInsets(view);
    }
}
