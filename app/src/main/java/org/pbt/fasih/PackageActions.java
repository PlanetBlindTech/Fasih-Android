package org.pbt.fasih;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What a long press on a voice package's row offers, as on a voice, and TalkBack's actions menu by name: "Download the
 * package" (or "Cancel the download" while it downloads), or, once downloaded, "Update the package" when the catalogue has a newer one, "Delete the package" and "Export the package".
 */
final class PackageActions {
    private static final int[] IDS = {R.id.action_cadence_package_1, R.id.action_cadence_package_2, R.id.action_cadence_package_3};

    private final Activity activity;
    private final VoicePackage pack;
    /** Shows the row again. */
    private final Runnable started;
    /** Shows the list again. */
    private final Runnable deleted;

    private PackageActions(Activity activity, VoicePackage pack, Runnable started, Runnable deleted) {
        this.activity = activity;
        this.pack = pack;
        this.started = started;
        this.deleted = deleted;
    }

    static void bind(Activity activity, View row, VoicePackage pack, Runnable started, Runnable deleted) {
        final PackageActions actions = new PackageActions(activity, pack, started, deleted);
        row.setLongClickable(true);
        row.setOnLongClickListener(v -> {
            actions.show();
            return true;
        });
        ViewCompat.setAccessibilityDelegate(row, new AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                // Only the named actions: a plain "long press" item would repeat them.
                info.setLongClickable(false);
                info.removeAction(AccessibilityActionCompat.ACTION_LONG_CLICK);
                List<String> labels = new ArrayList<>();
                actions.collect(labels, new ArrayList<>());
                for (int i = 0; i < labels.size() && i < IDS.length; i++) {
                    info.addAction(new AccessibilityActionCompat(IDS[i], labels.get(i)));
                }
            }

            @Override
            public boolean performAccessibilityAction(View host, int action, Bundle args) {
                List<Runnable> runs = new ArrayList<>();
                actions.collect(new ArrayList<>(), runs);
                for (int i = 0; i < runs.size() && i < IDS.length; i++) {
                    if (action == IDS[i]) {
                        runs.get(i).run();
                        return true;
                    }
                }
                return super.performAccessibilityAction(host, action, args);
            }
        });
    }

    private void show() {
        final List<String> labels = new ArrayList<>();
        final List<Runnable> runs = new ArrayList<>();
        collect(labels, runs);
        new AlertDialog.Builder(activity)
                .setTitle(pack.fullName(activity))
                .setItems(labels.toArray(new CharSequence[0]), (d, which) -> runs.get(which).run())
                .show();
    }

    /** The actions as they stand now. */
    private void collect(List<String> labels, List<Runnable> runs) {
        if (pack.isDownloading()) {
            labels.add(activity.getString(R.string.cadence_cancel_download));
            runs.add(() -> PackageDownloadService.cancel(activity, pack));
        } else if (pack.isInstalled(activity)) {
            if (pack.hasUpdate(activity)) {
                labels.add(activity.getString(R.string.package_update));
                runs.add(this::download);
            }
            labels.add(activity.getString(R.string.cadence_delete));
            runs.add(this::confirmDelete);
            labels.add(activity.getString(R.string.cadence_export));
            runs.add(() -> VoicePackUi.export(activity, Collections.singletonList(pack.asItem(activity))));
        } else {
            labels.add(activity.getString(R.string.cadence_download));
            runs.add(this::download);
        }
    }

    private void download() {
        if (!VoiceCatalog.isNetworkAvailable(activity)) {
            Toast.makeText(activity, R.string.voice_internet_required, Toast.LENGTH_SHORT).show();
            return;
        }
        pack.download(activity);
        PackageDownloadService.sendToBackground(activity, pack);             // it has no page of its own here
        started.run();
    }

    private void confirmDelete() {
        if (VoiceManagerHelper.isLastArabic(activity, pack)) {
            new AlertDialog.Builder(activity)
                    .setMessage(R.string.voice_delete_last_arabic_error)
                    .setPositiveButton(R.string.ok, null)
                    .show();
            return;
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.cadence_delete)
                .setMessage(pack.deleteQuestion(activity))
                .setPositiveButton(R.string.cadence_delete, (d, w) -> {
                    // Off the main thread: it waits for a voice that is loading or speaking.
                    new Thread(() -> {
                        pack.delete(activity.getApplicationContext());
                        activity.runOnUiThread(() -> {
                            Toast.makeText(activity.getApplicationContext(), R.string.cadence_deleted, Toast.LENGTH_SHORT).show();
                            if (!activity.isFinishing() && !activity.isDestroyed()) {
                                deleted.run();
                            }
                        });
                    }, "Fasih-Delete").start();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }
}
