package org.pbt.fasih;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What an import or a download that was cut short (the app closed, the phone switched off) can leave behind:
 * half-unpacked packs, and downloads nobody came back to. Looked at once, at start. (The voices and languages
 * themselves: {@link AssetExtractor#removeLeftovers}.)
 */
final class LeftoverFiles {
    private static final String TAG = "Fasih.Leftovers";
    private static final Pattern STAGE = Pattern.compile("(?:stage|langstage)_.*_(\\d+)");
    /** An unfinished download is kept this long for its next attempt. */
    private static final long KEEP_PARTIAL_MS = 14L * 24 * 60 * 60 * 1000;

    private LeftoverFiles() {
    }

    /** Runs on a worker thread; what was made since {@code startedAt} belongs to work going on now. */
    static void sweep(Context context, long startedAt) {
        try {
            sweepStages(context.getCacheDir(), startedAt);
            sweepDownloads(new File(context.getFilesDir(), "voice_dl"), startedAt);
            AddedVoices.sweep(context);
        } catch (Throwable t) {
            Log.w(TAG, "Sweep failed", t);
        }
    }

    private static void sweepStages(File cache, long startedAt) {
        File[] files = cache == null ? null : cache.listFiles();
        for (int i = 0; files != null && i < files.length; i++) {
            String name = files[i].getName();
            if (name.startsWith("voice_import_") && number(name.substring("voice_import_".length())) < startedAt) {
                VoiceManagerHelper.deleteRecursive(files[i]);
            }
        }
    }

    static void sweepDownloads(File dir, long startedAt) {
        File[] files = dir.listFiles();
        for (int i = 0; files != null && i < files.length; i++) {
            File file = files[i];
            Matcher m = STAGE.matcher(file.getName());
            boolean old = file.isDirectory()
                    ? m.matches() && number(m.group(1)) < startedAt
                    || file.getName().startsWith("fasih_") && file.lastModified() < startedAt - KEEP_PARTIAL_MS
                    : file.lastModified() > 0 && file.lastModified() < startedAt - KEEP_PARTIAL_MS;
            if (old) {
                VoiceManagerHelper.deleteRecursive(file);
            }
        }
    }

    /** A time in a name; one that cannot be read counts as now, so its file is left alone. */
    private static long number(String digits) {
        try {
            return Long.parseLong(digits);
        } catch (NumberFormatException e) {
            return Long.MAX_VALUE;
        }
    }
}
