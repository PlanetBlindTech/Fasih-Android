package org.pbt.fasih;

import androidx.multidex.MultiDexApplication;
import android.content.Context;
import android.util.Log;
import com.google.android.material.color.DynamicColors;

public final class MyApplication extends MultiDexApplication {
    private static final String TAG = "ArabicTTS.App";

    public static void copyToClipboard(Context context, String label, String text) {
        CrashReporter.copyToClipboardDirect(context, label, text, false);
    }

    @Override
    public void onCreate() {
        super.onCreate();

        // Nothing here may stop the app (and the speech service) from starting: each step that fails is
        // logged and skipped, and the crash reporter, set up first, keeps the report for the next launch.
        step("crash reporter", () -> CrashReporter.initialize(this));
        step("cache", () -> FasihCache.setApp(this));
        step("text rules", () -> AddonText.init(this));
        step("repository", () -> Repository.initialize(this));
        step("diagnostics", () -> FasihDiagnostics.recordPreviousNativeExit(this));
        step("colors", () -> DynamicColors.applyToActivitiesIfAvailable(this));
        step("night mode", () -> androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
                androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES));

        // Run heavy asset extraction, repository initialization, and dictionary loading
        // in a dedicated background thread so process creation on the main UI thread
        // is instantaneous (<10ms), preventing any freeze in Android Settings or TalkBack.
        new Thread(() -> {
            try {
                AssetExtractor.copyAssets(this);
                Repository.preload(this);
                DictionaryManager.loadDefault(this);
                DictionaryManager.initEmojiAsync(this);
                step("text rules (tables)", () -> AddonText.preload(this));
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "Background preloading completed successfully");
                }
            } catch (Throwable t) {
                Log.e(TAG, "Background initialization error", t);
            }
        }, "MyApplication-BgInit").start();
    }

    private void step(String what, Runnable action) {
        try {
            action.run();
        } catch (Throwable t) {
            Log.e(TAG, "Start-up step failed: " + what, t);
            try {
                CrashReporter.reportProblem(this, "MyApplication." + what, String.valueOf(t));
            } catch (Throwable ignored) {
            }
        }
    }
}
