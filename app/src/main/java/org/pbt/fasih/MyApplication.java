package org.pbt.fasih;

import android.app.Application;
import android.util.Log;

import androidx.appcompat.app.AppCompatDelegate;

import com.google.android.material.color.DynamicColors;

import java.io.File;

public final class MyApplication extends Application {
    private static final String TAG = "ArabicTTS.App";

    @Override
    public void onCreate() {
        super.onCreate();

        // Nothing here may stop the app (and the speech service) from starting: each step that fails is
        // logged and skipped, and the crash reporter, set up first, keeps the report for the next launch.
        step("crash reporter", () -> CrashReporter.initialize(this));
        step("cache", () -> FasihCache.setApp(this));
        step("published voices", () -> PublishedVoices.start(this));
        step("text rules", () -> AddonText.init(this));
        step("diagnostics", () -> FasihDiagnostics.recordPreviousNativeExit(this));
        step("colors", () -> DynamicColors.applyToActivitiesIfAvailable(this));
        step("navigation bar", () -> KeyboardInsetsHelper.install(this));
        step("night mode", () -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES));

        final long startedNanos = System.nanoTime();
        final long startedMillis = System.currentTimeMillis();
        // In the background, so that the process starts at once for Android's settings and TalkBack.
        new Thread(() -> {
            try {
                step("unfinished installations", () -> AssetExtractor.removeLeftovers(this, startedNanos, startedMillis));
                step("unfinished downloads", () -> LeftoverFiles.sweep(this, startedMillis));
                AssetExtractor.copyAssets(this);
                removeOldFiles();
                DictionaryManager.loadDefault(this);
                DictionaryManager.initEmojiAsync(this);
                step("text rules (tables)", () -> AddonText.preload(this));
                step("published voices", () -> PublishedVoices.refreshIfStale(this));
                step("added voices", () -> AddedVoices.settle(this));
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "Background preloading completed successfully");
                }
            } catch (Throwable t) {
                Log.e(TAG, "Background initialization error", t);
            }
        }, "MyApplication-BgInit").start();
    }

    /** The voice list, certificates and job database that versions before this one kept; nothing reads them now. */
    private void removeOldFiles() {
        AssetExtractor.removeUnusedBdlFiles(this);
        deleteAll(new File(getFilesDir().getParentFile(), "app_packages"));
        for (String name : new String[]{"androidx.work.workdb", "androidx.work.workdb-shm", "androidx.work.workdb-wal"}) {
            new File(getNoBackupFilesDir(), name).delete();
            getDatabasePath(name).delete();
        }
    }

    private static void deleteAll(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteAll(child);
            }
        }
        file.delete();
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
