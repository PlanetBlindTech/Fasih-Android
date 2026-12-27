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

    /** The screens whose bottom is kept clear already, so none is padded twice (main thread only). */
    private static final java.util.Map<View, Boolean> HANDLED = new java.util.WeakHashMap<>();

    /**
     * From Android 15 every screen is also drawn behind the navigation bar, which then covers the last row or button:
     * each of the app's screens that does not already keep clear of it gets room for it.
     */
    static void install(android.app.Application app) {
        if (Build.VERSION.SDK_INT < 35) {
            return;
        }
        app.registerActivityLifecycleCallbacks(new android.app.Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityStarted(android.app.Activity activity) {
                // Only Fasih's own screens, and not those that only host a dialog.
                android.view.ViewGroup content = activity.getClass().getName().startsWith("org.pbt.fasih.")
                        ? activity.findViewById(android.R.id.content) : null;
                View root = content != null ? content.getChildAt(0) : null;
                if (root != null) {
                    keepAboveNavigationBar(root);
                }
            }

            @Override
            public void onActivityCreated(android.app.Activity activity, android.os.Bundle state) {
            }

            @Override
            public void onActivityResumed(android.app.Activity activity) {
            }

            @Override
            public void onActivityPaused(android.app.Activity activity) {
            }

            @Override
            public void onActivityStopped(android.app.Activity activity) {
            }

            @Override
            public void onActivitySaveInstanceState(android.app.Activity activity, android.os.Bundle state) {
            }

            @Override
            public void onActivityDestroyed(android.app.Activity activity) {
            }
        });
    }

    private static void keepAboveNavigationBar(View view) {
        if (HANDLED.put(view, Boolean.TRUE) != null) {
            return;
        }
        final int basePadding = view.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(view, (v, insets) -> {
            int bottom = basePadding + insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
            if (v.getPaddingBottom() != bottom) {
                v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), bottom);
            }
            return insets;
        });
        ViewCompat.requestApplyInsets(view);
    }

    /** Pads {@code view}'s bottom by the keyboard, or by the navigation bar when no keyboard is shown. */
    public static void keepAboveKeyboard(View view) {
        if (view == null || Build.VERSION.SDK_INT < 35) {
            // Older versions still resize the window for the keyboard.
            return;
        }
        if (HANDLED.put(view, Boolean.TRUE) != null) {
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
