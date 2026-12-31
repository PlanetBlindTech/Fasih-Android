package org.pbt.fasih;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** The dialogs of voice-pack export and import. */
final class VoicePackUi {
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private VoicePackUi() {
    }

    /** Called when an import has finished (even when nothing was installed). */
    interface Done {
        void onDone(int installed);
    }

    static boolean alive(Activity activity) {
        return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    }

    static final class Busy {
        final AlertDialog dialog;
        final ProgressBar bar;
        final TextView status;

        Busy(Activity activity, int messageRes, boolean determinate, AtomicBoolean cancelled) {
            LinearLayout box = new LinearLayout(activity);
            box.setOrientation(LinearLayout.VERTICAL);
            int pad = (int) (20 * activity.getResources().getDisplayMetrics().density);
            box.setPadding(pad, pad, pad, 0);
            TextView text = new TextView(activity);
            text.setText(messageRes);
            text.setTextSize(16);
            box.addView(text, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
            bar.setIndeterminate(!determinate);
            bar.setMax(100);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = pad / 2;
            box.addView(bar, lp);
            // What is being done now ("Bassam (2 of 5)"), read out by screen readers when it changes.
            status = new TextView(activity);
            status.setTextSize(14);
            status.setVisibility(android.view.View.GONE);
            androidx.core.view.ViewCompat.setAccessibilityLiveRegion(status,
                    androidx.core.view.ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sp.topMargin = pad / 2;
            box.addView(status, sp);
            dialog = new MaterialAlertDialogBuilder(activity)
                    .setView(box)
                    .setCancelable(false)
                    .setNegativeButton(R.string.cancel, (d, w) -> cancelled.set(true))
                    .create();
            dialog.show();
        }

        void progress(final int percent) {
            MAIN.post(() -> {
                if (bar != null) {
                    if (bar.isIndeterminate()) {
                        bar.setIndeterminate(false);
                    }
                    bar.setProgress(percent);
                }
            });
        }

        /** A step whose length is not known (a download without a size): the bar moves without a percentage. */
        void indeterminate() {
            MAIN.post(() -> {
                if (bar != null) {
                    bar.setIndeterminate(true);
                }
            });
        }

        void status(final CharSequence text) {
            MAIN.post(() -> {
                if (status != null && !TextUtils.equals(status.getText(), text)) {
                    status.setText(text);
                    status.setVisibility(android.view.View.VISIBLE);
                }
            });
        }

        void close() {
            MAIN.post(() -> {
                try {
                    dialog.dismiss();
                } catch (Throwable ignored) {
                }
            });
        }
    }

    static void message(Activity activity, CharSequence text, Runnable after) {
        if (!alive(activity)) {
            if (after != null) {
                after.run();
            }
            return;
        }
        new MaterialAlertDialogBuilder(activity)
                .setMessage(text)
                .setPositiveButton(android.R.string.ok, null)
                .setOnDismissListener(d -> {
                    if (after != null) {
                        after.run();
                    }
                })
                .show();
    }

    static void toast(Activity activity, CharSequence text) {
        if (activity != null) {
            Toast.makeText(activity.getApplicationContext(), text, Toast.LENGTH_LONG).show();
        }
    }

    /** All the installed voices, Arabic first. */
    static List<VoiceCatalog.InstalledVoice> installedVoices(Context context) {
        List<VoiceCatalog.InstalledVoice> all = new ArrayList<>();
        for (VoiceCatalog.InstalledVoice voice : VoiceCatalog.getInstalledAllVoices(context)) {
            if (VoiceCatalog.isVoiceFolderValid(VoicePackHelper.folderOf(context, voice))) {
                all.add(voice);
            }
        }
        // the voices that come outside the engine's folders: the Cadence packages, the neural voices
        for (VoicePackage p : VoicePackage.all()) {
            if (p.isInstalled(context)) {
                all.add(p.asItem(context));
            }
        }
        for (AddedVoices.Voice v : AddedVoices.all()) {
            all.add(VoicePackage.ofAdded(v).asItem(context));
        }
        return all;
    }

    static VoiceCatalog.InstalledVoice installedVoiceOf(Context context, VoiceCatalogData.VoiceSpec spec) {
        if (spec == null) {
            return null;
        }
        NeuralVoices.Spec neural = NeuralVoices.find(spec.id);
        if (neural != null && neural.added != null) {
            return VoicePackage.ofAdded(neural.added).asItem(context);
        }
        for (VoiceCatalog.InstalledVoice voice : installedVoices(context)) {
            if (voice.folderId.equalsIgnoreCase(neural != null ? NeuralPackage.id(neural.pack) : spec.id)) {
                return voice;
            }
        }
        return null;
    }

    static void exportAll(Activity activity) {
        List<VoiceCatalog.InstalledVoice> voices = installedVoices(activity);
        if (voices.isEmpty()) {
            toast(activity, activity.getString(R.string.voice_pack_nothing_to_export));
            return;
        }
        export(activity, voices);
    }

    /** "Create a voice pack": the person ticks the voices to put in it. */
    static void createPack(final Activity activity) {
        final List<VoiceCatalog.InstalledVoice> voices = installedVoices(activity);
        if (voices.isEmpty()) {
            toast(activity, activity.getString(R.string.voice_pack_nothing_to_export));
            return;
        }
        chooseVoices(activity, voices, new boolean[voices.size()], R.string.voice_pack_select_export,
                R.string.voice_pack_export_btn, true, chosen -> {
                    if (chosen.isEmpty()) {
                        toast(activity, activity.getString(R.string.voice_pack_nothing_selected));
                    } else {
                        export(activity, chosen);
                    }
                });
    }

    interface Chosen {
        void onChosen(List<VoiceCatalog.InstalledVoice> chosen);
    }

    /**
     * The list of voices to tick, with "Select all" / "Deselect all" beside Cancel and OK (on the side the
     * interface language puts it). {@code checked} holds the starting ticks and is kept up to date.
     * With {@code needOne} the main button works only while a voice is ticked.
     */
    static void chooseVoices(final Activity activity, final List<VoiceCatalog.InstalledVoice> voices,
                             final boolean[] checked, int titleRes, int positiveRes, final boolean needOne,
                             final Chosen done) {
        CharSequence[] labels = new CharSequence[voices.size()];
        java.util.Map<String, VoiceCatalogData.VoiceSpec> specs = VoicePackHelper.specsById(activity);
        for (int i = 0; i < voices.size(); i++) {
            labels[i] = VoiceSelectorHelper.pickerLabel(activity, voices.get(i), specs);
        }
        final AlertDialog[] shown = new AlertDialog[1];
        // The title, then "Select all" above the list (a screen reader reaches it before the voices).
        float density = activity.getResources().getDisplayMetrics().density;
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding((int) (24 * density), (int) (20 * density), (int) (24 * density), 0);
        TextView title = new TextView(activity);
        title.setText(titleRes);
        title.setTextSize(20);
        title.setTextColor(androidx.core.content.ContextCompat.getColor(activity, R.color.on_surface));
        androidx.core.view.ViewCompat.setAccessibilityHeading(title, true);
        header.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final android.widget.Button all = new com.google.android.material.button.MaterialButton(activity, null,
                androidx.appcompat.R.attr.borderlessButtonStyle);
        all.setText(allChecked(checked) ? R.string.deselect_all : R.string.select_all);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ap.topMargin = (int) (8 * density);
        ap.gravity = android.view.Gravity.START;
        header.addView(all, ap);
        shown[0] = new MaterialAlertDialogBuilder(activity)
                .setCustomTitle(header)
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> {
                    checked[which] = isChecked;
                    updateChooserButtons(shown[0], all, checked, needOne);
                })
                .setPositiveButton(positiveRes, (d, w) -> {
                    List<VoiceCatalog.InstalledVoice> chosen = new ArrayList<>();
                    for (int i = 0; i < checked.length; i++) {
                        if (checked[i]) {
                            chosen.add(voices.get(i));
                        }
                    }
                    done.onChosen(chosen);
                })
                .setNegativeButton(R.string.cancel, null)
                .create();
        // It ticks or unticks every voice.
        all.setOnClickListener(v -> {
            boolean tick = !allChecked(checked);
            android.widget.ListView list = shown[0].getListView();
            for (int i = 0; i < checked.length; i++) {
                checked[i] = tick;
                if (list != null) {
                    list.setItemChecked(i, tick);
                }
            }
            updateChooserButtons(shown[0], all, checked, needOne);
            all.announceForAccessibility(activity.getString(tick ? R.string.all_selected : R.string.all_deselected));
        });
        shown[0].setTitle(titleRes);        // the window's name, which a screen reader says as it opens
        shown[0].setOnShowListener(d -> updateChooserButtons(shown[0], all, checked, needOne));
        shown[0].show();
    }

    private static boolean allChecked(boolean[] checked) {
        for (boolean c : checked) {
            if (!c) {
                return false;
            }
        }
        return checked.length > 0;
    }

    private static void updateChooserButtons(AlertDialog dialog, android.widget.Button all, boolean[] checked, boolean needOne) {
        if (dialog != null && needOne) {
            enableWhenChosen(dialog, checked);
        }
        if (all != null) {
            all.setText(allChecked(checked) ? R.string.deselect_all : R.string.select_all);
        }
    }

    /** The dialog's main button works only while at least one voice is ticked. */
    private static void enableWhenChosen(AlertDialog dialog, boolean[] checked) {
        if (dialog == null) {
            return;
        }
        boolean any = false;
        for (boolean c : checked) {
            any |= c;
        }
        android.widget.Button button = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
        if (button != null) {
            button.setEnabled(any);
        }
    }

    /** The request code of the system "save as" screen opened for a voice pack. */
    static final int REQUEST_SAVE_PACK = 0x5A7E;

    /** The voices waiting for the place the person chooses in the "save as" screen. */
    private static List<VoiceCatalog.InstalledVoice> pendingSave;

    private static String packFileName(Context app, List<VoiceCatalog.InstalledVoice> voices) {
        VoicePackage first = VoicePackage.of(voices.get(0).folderId);
        if (first != null && (voices.size() == 1 || first.added() != null && isWithItsPackages(voices, first.added()))) {
            return first.fileName();
        }
        if (voices.size() == 1) {
            String[] nq = VoicePackHelper.nameAndQuality(app, voices.get(0));
            String quality = VoicePackHelper.qualityLabel(app, nq[1]);
            return quality.isEmpty() ? nq[0] : nq[0] + " " + quality;
        }
        return "Fasih Voices";
    }

    /** Whether the rest of the list is nothing but the packages of the languages that the voice, its first, speaks. */
    private static boolean isWithItsPackages(List<VoiceCatalog.InstalledVoice> voices, AddedVoices.Voice added) {
        for (VoiceCatalog.InstalledVoice item : voices.subList(1, voices.size())) {
            boolean its = false;
            for (String code : added.languages) {
                its |= NeuralPackage.id(NeuralPackage.phononPack(code)).equals(item.folderId);
            }
            if (!its) {
                return false;
            }
        }
        return true;
    }

    /**
     * Export: "Save to device" (the system's "save as" screen) or "Share". A voice the person added goes alone or with the
     * packages that speak it, as chosen first.
     */
    static void export(final Activity activity, final List<VoiceCatalog.InstalledVoice> voices) {
        if (!alive(activity) || voices == null || voices.isEmpty()) {
            return;
        }
        VoicePackage only = voices.size() == 1 ? VoicePackage.of(voices.get(0).folderId) : null;
        if (only == null || only.added() == null || !only.added().anyLanguageHere(activity)) {
            exportThese(activity, voices);
            return;
        }
        final List<VoiceCatalog.InstalledVoice> with = new ArrayList<>(voices);
        for (String code : only.added().languages) {
            VoicePackage p = VoicePackage.of(NeuralPackage.id(NeuralPackage.phononPack(code)));
            if (p != null && p.isInstalled(activity)) {
                with.add(p.asItem(activity));
            }
        }
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.added_voice_export_content)
                .setItems(new CharSequence[]{activity.getString(R.string.added_voice_export_alone),
                        activity.getString(R.string.added_voice_export_with)}, (d, which) -> exportThese(activity, which == 0 ? voices : with))
                .show();
    }

    private static void exportThese(final Activity activity, final List<VoiceCatalog.InstalledVoice> voices) {
        CharSequence[] choices = {
                activity.getString(R.string.voice_pack_save_device),
                activity.getString(R.string.voice_pack_share)
        };
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.voice_pack_what_to_do)
                .setItems(choices, (d, which) -> {
                    if (which == 0) {
                        askWhereToSave(activity, voices);
                    } else {
                        exportAndShare(activity, voices);
                    }
                })
                .show();
    }

    private static void askWhereToSave(Activity activity, List<VoiceCatalog.InstalledVoice> voices) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/zip");
        intent.putExtra(Intent.EXTRA_TITLE,
                VoicePackHelper.safeFileName(packFileName(activity.getApplicationContext(), voices)) + ".zip");
        try {
            pendingSave = new ArrayList<>(voices);
            activity.startActivityForResult(intent, REQUEST_SAVE_PACK);
        } catch (Throwable t) {
            pendingSave = null;
            message(activity, activity.getString(R.string.voice_pack_failed), null);
        }
    }

    /**
     * The hosting screen passes its activity results here; true when it was the "save as" screen of a
     * voice pack. The pack is then written straight into the chosen file.
     */
    static boolean onActivityResult(final Activity activity, int requestCode, int resultCode, Intent data) {
        if (requestCode != REQUEST_SAVE_PACK) {
            return false;
        }
        final List<VoiceCatalog.InstalledVoice> voices = pendingSave;
        pendingSave = null;
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            return true; // the person went back without choosing a place
        }
        final Uri target = data.getData();
        if (voices == null || voices.isEmpty()) {
            // the app was closed while the "save as" screen was open: nothing to write any more
            deleteQuietly(activity, target);
            message(activity, activity.getString(R.string.voice_pack_failed), null);
            return true;
        }
        final Context app = activity.getApplicationContext();
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final Busy busy = new Busy(activity, R.string.voice_pack_exporting, true, cancelled);
        WORKER.execute(() -> {
            int error = 0;
            boolean finished = false;
            try (java.io.OutputStream out = openForWriting(app, target)) {
                if (out == null) {
                    throw new java.io.IOException("no stream");
                }
                finished = VoicePackHelper.exportTo(app, voices, out, cancelled, busy::progress);
            } catch (Throwable t) {
                error = isNoSpace(t) ? 1 : 2;
            }
            busy.close();
            final int failure = error;
            final boolean ok = finished && failure == 0;
            if (!ok) {
                deleteQuietly(app, target); // no half-written pack is left behind
            }
            MAIN.post(() -> {
                if (!alive(activity) || cancelled.get()) {
                    return;
                }
                if (!ok) {
                    message(activity, activity.getString(failure == 1 ? R.string.voice_pack_no_space : R.string.voice_pack_failed), null);
                    return;
                }
                toast(activity, activity.getString(R.string.voice_pack_saved));
            });
        });
        return true;
    }

    /** "wt" empties a file that already existed; a few providers only know "w". */
    static java.io.OutputStream openForWriting(Context context, Uri uri) throws java.io.IOException {
        try {
            return context.getContentResolver().openOutputStream(uri, "wt");
        } catch (IllegalArgumentException | java.io.FileNotFoundException e) {
            return context.getContentResolver().openOutputStream(uri, "w");
        }
    }

    private static boolean isNoSpace(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            String m = c.getMessage();
            if (m != null && (m.contains("ENOSPC") || m.contains("No space"))) {
                return true;
            }
        }
        return false;
    }

    static void deleteQuietly(Context context, Uri uri) {
        try {
            android.provider.DocumentsContract.deleteDocument(context.getContentResolver(), uri);
        } catch (Throwable ignored) {
        }
    }

    private static void exportAndShare(final Activity activity, final List<VoiceCatalog.InstalledVoice> voices) {
        final Context app = activity.getApplicationContext();
        final String fileName = packFileName(app, voices);
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final Busy busy = new Busy(activity, R.string.voice_pack_exporting, true, cancelled);
        WORKER.execute(() -> {
            File zip = null;
            int error = 0;
            try {
                zip = VoicePackHelper.export(app, voices, fileName, cancelled, busy::progress);
            } catch (VoicePackHelper.PackException e) {
                error = e.kind == VoicePackHelper.PackException.SPACE ? 1 : 2;
            } catch (Throwable t) {
                error = 2;
            }
            busy.close();
            final File result = zip;
            final int failure = error;
            MAIN.post(() -> {
                if (!alive(activity) || cancelled.get()) {
                    return;
                }
                if (failure != 0 || result == null) {
                    message(activity, activity.getString(failure == 1 ? R.string.voice_pack_no_space : R.string.voice_pack_failed), null);
                    return;
                }
                share(activity, result);
            });
        });
    }

    private static void share(Activity activity, File zip) {
        try {
            Uri uri = FileProvider.getUriForFile(activity, activity.getApplicationContext().getPackageName() + ".fileprovider", zip);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("application/zip");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.putExtra(Intent.EXTRA_TITLE, zip.getName());
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(Intent.createChooser(send, activity.getString(R.string.voice_pack_share_title)));
        } catch (Throwable t) {
            message(activity, activity.getString(R.string.voice_pack_failed), null);
        }
    }

    /**
     * Reads the pack at {@code uri}, asks what to import when there is a choice, and installs it.
     * {@code done} runs on the main thread at the end.
     */
    static void importPack(final Activity activity, final Uri uri, final Done done) {
        importPack(activity, uri, MODE_IMPORT, done);
    }

    /** Importing a pack (voice management). */
    static final int MODE_IMPORT = 0;
    /** Restoring a voice pack picked in the backup window: the same steps, worded as a restore. */
    static final int MODE_RESTORE_PACK = 1;
    /** Restoring the voices of a backup: worded as a restore; the backup window says when it is done. */
    static final int MODE_RESTORE_BACKUP = 2;

    static void importPack(final Activity activity, final Uri uri, final int mode, final Done done) {
        final Context app = activity.getApplicationContext();
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final Busy busy = new Busy(activity, mode == MODE_IMPORT ? R.string.voice_pack_reading : R.string.restore_reading, false, cancelled);
        WORKER.execute(() -> {
            VoicePackHelper.Analysis analysis = null;
            int error = 0;
            if (looksRaw(app, uri)) {
                openRaw(activity, busy, cancelled, () -> app.getContentResolver().openInputStream(uri), null, done);
                return;
            }
            try {
                analysis = VoicePackHelper.analyze(app, uri, cancelled, busy::progress);
            } catch (VoicePackHelper.PackException e) {
                error = e.kind == VoicePackHelper.PackException.SPACE ? 1 : 2;
            } catch (Throwable t) {
                error = 2;
            }
            busy.close();
            final VoicePackHelper.Analysis result = analysis;
            final int failure = error;
            MAIN.post(() -> {
                if (cancelled.get()) {
                    finish(result, done, 0);
                    return;
                }
                if (failure != 0 || result == null) {
                    finish(result, null, 0);
                    message(activity, activity.getString(failure == 1 ? R.string.voice_pack_no_space : R.string.voice_pack_incompatible),
                            () -> {
                                if (done != null) {
                                    done.onDone(0);
                                }
                            });
                    return;
                }
                decide(activity, result, mode, done);
            });
        });
    }

    /** Whether the file is a Phonon voice as Gradium gives it, not a pack. */
    private static boolean looksRaw(Context app, Uri uri) {
        byte[] head = new byte[16];
        int n = 0;
        try (java.io.InputStream in = app.getContentResolver().openInputStream(uri)) {
            for (int r; in != null && n < head.length && (r = in.read(head, n, head.length - n)) > 0; ) {
                n += r;
            }
        } catch (Throwable t) {
            return false;
        }
        return AddedVoices.looksLikeOne(head, n);
    }

    private interface Source {
        java.io.InputStream open() throws java.io.IOException;
    }

    /** Reads a Phonon voice (on the worker's thread) and opens the screen that asks for its name and languages. */
    private static void openRaw(final Activity activity, final Busy busy, final AtomicBoolean cancelled, Source source,
                                final VoicePackHelper.Analysis analysis, final Done done) {
        final Context app = activity.getApplicationContext();
        Intent screen = null;
        AddedVoices.Voice known = null;
        boolean valid = false;
        try {
            java.io.InputStream in = source.open();
            if (in != null && NeuralEngine.isSupported()) {
                float[] frames = AddedVoices.read(in);
                valid = true;
                known = AddedVoices.get(AddedVoices.keyOf(frames));
                screen = known != null ? null : AddedVoiceActivity.forFile(app, frames);
            }
        } catch (Throwable t) {
            android.util.Log.w("Fasih.VoicePack", "Not a Phonon voice", t);
        }
        busy.close();
        final Intent next = screen;
        final AddedVoices.Voice here = known;
        final boolean good = valid;
        MAIN.post(() -> {
            if (cancelled.get()) {
                finish(analysis, done, 0);
                return;
            }
            finish(analysis, null, 0);
            if (next != null && alive(activity)) {
                activity.startActivity(next);
                if (done != null) {
                    done.onDone(0);
                }
                return;
            }
            if (here != null) {
                showAdded(activity, here, done);
                return;
            }
            message(activity, activity.getString(!NeuralEngine.isSupported() ? R.string.voice_pack_incompatible
                            : good ? R.string.voice_pack_no_space : R.string.added_voice_invalid), () -> {
                        if (done != null) {
                            done.onDone(0);
                        }
                    });
        });
    }

    /**
     * A voice that is here already: under which name and in which languages, for it is only in the lists of those; and the
     * way to change or delete it, wherever it is.
     */
    private static void showAdded(final Activity activity, final AddedVoices.Voice voice, final Done done) {
        if (!alive(activity)) {
            if (done != null) {
                done.onDone(0);
            }
            return;
        }
        final Context app = activity.getApplicationContext();
        new MaterialAlertDialogBuilder(activity)
                .setMessage(activity.getString(R.string.added_voice_exists, voice.name, voice.languageNames(activity)))
                .setPositiveButton(R.string.added_voice_edit, (d, w) -> activity.startActivity(AddedVoiceActivity.forVoice(activity, voice)))
                .setNeutralButton(R.string.voice_action_delete, (d, w) -> WORKER.execute(() -> {
                    final boolean ok = AddedVoices.delete(app, voice.key);
                    MAIN.post(() -> android.widget.Toast.makeText(app, ok ? R.string.voice_deleted_toast : R.string.voice_pack_failed,
                            android.widget.Toast.LENGTH_LONG).show());
                }))
                .setNegativeButton(R.string.cancel, null)
                .setOnDismissListener(d -> {
                    if (done != null) {
                        done.onDone(0);
                    }
                })
                .show();
    }

    private static void finish(VoicePackHelper.Analysis analysis, Done done, int installed) {
        if (analysis != null) {
            WORKER.execute(analysis::release);
        }
        if (done != null) {
            done.onDone(installed);
        }
    }

    private static void decide(final Activity activity, final VoicePackHelper.Analysis analysis, final int mode, final Done done) {
        if (!alive(activity)) {
            finish(analysis, done, 0);
            return;
        }
        if (analysis.voices.isEmpty()) {
            if (analysis.rawVoice != null) {
                final AtomicBoolean cancelled = new AtomicBoolean(false);
                final Busy busy = new Busy(activity, R.string.voice_pack_reading, false, cancelled);
                WORKER.execute(() -> openRaw(activity, busy, cancelled, () -> {
                    // a zip keeps only its larger files for later; a voice's is small, and is here
                    return new java.io.FileInputStream(analysis.rawVoice);
                }, analysis, done));
            } else if (!analysis.languages.isEmpty()) {
                installLanguages(activity, analysis, mode, done);
            } else {
                finish(analysis, null, 0);
                message(activity, activity.getString(R.string.voice_pack_incompatible), () -> {
                    if (done != null) {
                        done.onDone(0);
                    }
                });
            }
            return;
        }
        final List<VoicePackHelper.Candidate> usable = new ArrayList<>();
        int same = 0;
        VoicePackHelper.Candidate firstBad = null;
        for (VoicePackHelper.Candidate c : analysis.voices) {
            if (c.status == VoicePackHelper.BAD) {
                if (firstBad == null) {
                    firstBad = c;
                }
            } else if (c.status == VoicePackHelper.SAME) {
                same++;
            } else {
                usable.add(c);
            }
        }
        if (usable.isEmpty()) {
            finish(analysis, null, 0);
            VoicePackage single = analysis.voices.size() == 1 && same == 1 ? analysis.voices.get(0).pack : null;
            AddedVoices.Voice added = single == null || single.added() == null || mode != MODE_IMPORT ? null : AddedVoices.get(single.added().key);
            if (added != null) {
                showAdded(activity, added, done);
                return;
            }
            String text;
            if (same > 0) {
                text = activity.getString(analysis.voices.size() == 1
                        ? (mode == MODE_IMPORT ? R.string.voice_pack_same_version : R.string.restore_same_version)
                        : (mode == MODE_RESTORE_BACKUP ? R.string.backup_all_same : R.string.voice_pack_all_same));
            } else if (firstBad != null && !firstBad.missingLanguage.isEmpty()) {
                text = activity.getString(R.string.voice_pack_need_language, firstBad.missingLanguage);
            } else {
                text = activity.getString(R.string.voice_pack_incompatible);
            }
            message(activity, text, () -> {
                if (done != null) {
                    done.onDone(0);
                }
            });
            return;
        }
        if (usable.size() == 1 && analysis.voices.size() == 1) {
            final VoicePackHelper.Candidate only = usable.get(0);
            if (only.pack != null && only.pack.added() != null && mode == MODE_IMPORT) {
                confirmAdded(activity, analysis, only, usable, done);
            } else if (only.status == VoicePackHelper.DIFFERENT) {
                new MaterialAlertDialogBuilder(activity)
                        .setMessage(activity.getString(R.string.voice_pack_exists_message,
                                VoicePackHelper.label(activity, VoicePackHelper.shownName(activity, only), only.quality, only.dirLang)))
                        .setPositiveButton(R.string.voice_pack_replace_btn, (d, w) -> installChosen(activity, analysis, usable, mode, done))
                        .setNegativeButton(R.string.cancel, null)
                        .setOnDismissListener(d -> {
                            if (!installStarted(analysis)) {
                                finish(analysis, done, 0);
                            }
                        })
                        .show();
            } else {
                installChosen(activity, analysis, usable, mode, done);
            }
            return;
        }
        // Several voices: every one is ticked, the person unticks what is not wanted.
        CharSequence[] labels = new CharSequence[usable.size()];
        final boolean[] checked = new boolean[usable.size()];
        for (int i = 0; i < usable.size(); i++) {
            VoicePackHelper.Candidate c = usable.get(i);
            String label = VoicePackHelper.label(activity, VoicePackHelper.shownName(activity, c), c.quality, c.dirLang);
            labels[i] = c.status == VoicePackHelper.DIFFERENT
                    ? activity.getString(R.string.voice_pack_item_replace, label) : label;
            checked[i] = true;
        }
        final AlertDialog[] shown = new AlertDialog[1];
        shown[0] = new MaterialAlertDialogBuilder(activity)
                .setTitle(mode == MODE_IMPORT ? R.string.voice_pack_select_import : R.string.restore_select)
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> {
                    checked[which] = isChecked;
                    enableWhenChosen(shown[0], checked);
                })
                .setPositiveButton(mode == MODE_IMPORT ? R.string.voice_pack_import_btn : R.string.backup_restore_btn, (d, w) -> {
                    List<VoicePackHelper.Candidate> chosen = new ArrayList<>();
                    for (int i = 0; i < checked.length; i++) {
                        if (checked[i]) {
                            chosen.add(usable.get(i));
                        }
                    }
                    if (chosen.isEmpty()) {
                        toast(activity, activity.getString(R.string.voice_pack_nothing_selected));
                    } else {
                        installChosen(activity, analysis, chosen, mode, done);
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .setOnDismissListener(d -> {
                    if (!installStarted(analysis)) {
                        finish(analysis, done, 0);
                    }
                })
                .show();
        enableWhenChosen(shown[0], checked);
    }

    /**
     * A voice another Fasih exported: what it is, its sample, and "Import"; nothing is to be typed. When a voice here has
     * its name: "Replace" or "Keep both".
     */
    private static void confirmAdded(final Activity activity, final VoicePackHelper.Analysis analysis, final VoicePackHelper.Candidate c,
                                     final List<VoicePackHelper.Candidate> usable, final Done done) {
        final AddedVoices.Voice voice = c.pack.added();
        final AddedVoices.Voice other = AddedVoices.named(voice.name, voice.key);
        final File sample = AddedVoices.sampleIn(c.root, voice);
        String separator = activity.getString(R.string.voice_label_separator);
        String about = voice.name + separator + activity.getString(voice.female ? R.string.cadence_female : R.string.cadence_male)
                + separator + voice.languageNames(activity);
        final android.media.MediaPlayer[] player = {null};
        MaterialAlertDialogBuilder b = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.added_voice_title)
                .setMessage(other == null ? about : about + "\n" + activity.getString(R.string.added_voice_same_name))
                .setNegativeButton(R.string.cancel, null)
                .setOnDismissListener(d -> {
                    AddedVoiceActivity.stop(player[0]);
                    player[0] = null;
                    if (!installStarted(analysis)) {
                        finish(analysis, done, 0);
                    }
                });
        if (other != null) {
            b.setPositiveButton(R.string.voice_pack_replace_btn, (d, w) -> {
                c.replaces = other.key;
                installChosen(activity, analysis, usable, MODE_IMPORT, done);
            });
            b.setNeutralButton(R.string.added_voice_keep_both, (d, w) -> installChosen(activity, analysis, usable, MODE_IMPORT, done));
        } else {
            b.setPositiveButton(R.string.voice_pack_import_btn, (d, w) -> installChosen(activity, analysis, usable, MODE_IMPORT, done));
            if (sample != null) {
                b.setNeutralButton(R.string.voice_action_listen_sample, null);
            }
        }
        final AlertDialog dialog = b.show();
        if (other == null && sample != null) {
            // set here so that listening does not close the window
            final android.widget.Button listen = dialog.getButton(DialogInterface.BUTTON_NEUTRAL);
            final Runnable stop = () -> {
                AddedVoiceActivity.stop(player[0]);
                player[0] = null;
                listen.setText(R.string.voice_action_listen_sample);
            };
            listen.setOnClickListener(v -> {
                if (player[0] != null) {
                    stop.run();
                    return;
                }
                try {
                    player[0] = AddedVoiceActivity.start(sample, stop);
                    listen.setText(R.string.voice_action_stop_sample);
                } catch (Throwable t) {
                    toast(activity, activity.getString(R.string.added_voice_no_sample));
                }
            });
        }
    }

    private static final java.util.Set<File> STARTED = java.util.Collections.synchronizedSet(new java.util.HashSet<File>());

    private static boolean installStarted(VoicePackHelper.Analysis analysis) {
        return STARTED.contains(analysis.stage);
    }

    private static void installChosen(final Activity activity, final VoicePackHelper.Analysis analysis,
                                      final List<VoicePackHelper.Candidate> chosen, final int mode, final Done done) {
        STARTED.add(analysis.stage);
        final Context app = activity.getApplicationContext();
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final Busy busy = new Busy(activity, mode == MODE_IMPORT ? R.string.voice_pack_importing : R.string.restore_working, true, cancelled);
        final VoicePackHelper.Steps steps = new VoicePackHelper.Steps() {
            private String nameOf(VoicePackHelper.Candidate c) {
                return VoicePackHelper.label(app, VoicePackHelper.shownName(app, c), c.quality, c.dirLang);
            }

            @Override
            public void voice(VoicePackHelper.Candidate c, int index, int count) {
                busy.status(count == 1 ? nameOf(c) : app.getString(R.string.voice_pack_step_voice, nameOf(c), index, count));
            }

            @Override
            public void preparing(VoicePackHelper.Candidate c) {
                busy.status(app.getString(R.string.voice_pack_step_prepare, nameOf(c)));
            }

            @Override
            public void language(String language) {
                busy.indeterminate();
                busy.status(app.getString(R.string.voice_pack_step_language, languageName(app, language)));
            }
        };
        WORKER.execute(() -> {
            int failure = 0;
            try {
                VoicePackHelper.install(app, analysis, chosen, cancelled, busy::progress, steps);
            } catch (VoicePackHelper.PackException e) {
                failure = e.kind == VoicePackHelper.PackException.SPACE ? 1 : 2;
            } catch (Throwable t) {
                failure = 2;
            }
            busy.close();
            final int count = analysis.installed;
            final int leftOut = analysis.failed;
            final String missingLanguage = analysis.failedLanguage;
            final int kind = failure != 0 ? failure : count == 0 && !cancelled.get() && missingLanguage == null ? 2 : 0;
            MAIN.post(() -> {
                STARTED.remove(analysis.stage);
                finish(analysis, null, count);
                if (kind != 0 || leftOut > 0 && count > 0) {
                    // What was put in place before (or beside) the failure is said too.
                    String text = activity.getString(kind == 1 ? R.string.voice_pack_no_space : R.string.voice_pack_failed);
                    if (count > 0) {
                        text = activity.getString(R.string.voice_pack_imported_many, count) + "\n" + text;
                    }
                    if (missingLanguage != null) {
                        text += "\n" + activity.getString(mode == MODE_IMPORT ? R.string.voice_pack_language_failed
                                : R.string.restore_language_failed, languageName(app, missingLanguage));
                    }
                    message(activity, text, () -> {
                        if (done != null) {
                            done.onDone(count);
                        }
                    });
                    return;
                }
                if (count > 0 && mode != MODE_RESTORE_BACKUP) {
                    // a backup's voices: the backup window says the backup was restored
                    String text = mode == MODE_RESTORE_PACK ? activity.getString(R.string.restore_voices_done)
                            : count == 1
                            ? VoicePackHelper.importedMessage(activity, analysis.lastInstalled != null ? analysis.lastInstalled : chosen.get(0))
                            : activity.getString(R.string.voice_pack_imported_many, count);
                    toast(activity, text);
                    announce(activity, text);
                }
                final AddedVoices.Voice added = count == 1 && mode == MODE_IMPORT && analysis.lastInstalled != null
                        && analysis.lastInstalled.pack != null && analysis.lastInstalled.pack.added() != null
                        ? AddedVoices.get(analysis.lastInstalled.pack.added().key) : null;
                if (added != null && !cancelled.get()) {
                    AddedVoiceActivity.offerPackages(activity, added, () -> {
                        if (done != null) {
                            done.onDone(count);
                        }
                    });
                    return;
                }
                if (missingLanguage != null && !cancelled.get()) {
                    message(activity, activity.getString(mode == MODE_IMPORT ? R.string.voice_pack_language_failed
                            : R.string.restore_language_failed, languageName(app, missingLanguage)), () -> {
                        if (done != null) {
                            done.onDone(count);
                        }
                    });
                    return;
                }
                if (done != null) {
                    done.onDone(count);
                }
            });
        });
    }

    private static void installLanguages(final Activity activity, final VoicePackHelper.Analysis analysis, final int mode, final Done done) {
        final Context app = activity.getApplicationContext();
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final Busy busy = new Busy(activity, mode == MODE_IMPORT ? R.string.voice_pack_importing : R.string.restore_working, false, cancelled);
        WORKER.execute(() -> {
            List<String> names = new ArrayList<>();
            try {
                names = VoicePackHelper.installLanguages(app, analysis);
            } catch (Throwable t) {
                android.util.Log.w("Fasih.VoicePackUi", "The languages were not installed", t);
            }
            busy.close();
            final List<String> installed = names;
            MAIN.post(() -> {
                finish(analysis, null, 0);
                if (installed.isEmpty()) {
                    message(activity, activity.getString(R.string.voice_pack_failed), () -> {
                        if (done != null) {
                            done.onDone(0);
                        }
                    });
                    return;
                }
                String text = activity.getString(mode == MODE_IMPORT ? R.string.voice_pack_imported_language : R.string.restore_language_done,
                        android.text.TextUtils.join(", ", installed));
                toast(activity, text);
                announce(activity, text);
                if (done != null) {
                    done.onDone(installed.size());
                }
            });
        });
    }

    /** The language's name in the interface language ("ArabicEnglish" as "Arabic - English"). */
    private static String languageName(Context context, String language) {
        if ("ArabicEnglish".equalsIgnoreCase(language)) {
            return context.getString(R.string.voice_bilingual_label);
        }
        String name = VoiceCatalog.getLocalizedLanguageName(context, language);
        return TextUtils.isEmpty(name) ? language : name;
    }

    private static void announce(Activity activity, CharSequence text) {
        try {
            View root = activity.getWindow().getDecorView();
            root.announceForAccessibility(text);
        } catch (Throwable ignored) {
        }
    }
}
