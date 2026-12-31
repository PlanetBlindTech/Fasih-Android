package org.pbt.fasih;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * "Backup and restore": create a backup (settings, dictionary, custom pronunciation rules and any
 * voices), restore one (a plain voice pack is imported as usual), and reset chosen parts to defaults.
 */
public class BackupRestoreActivity extends AppCompatActivity {
    private static final int REQUEST_SAVE_BACKUP = 0x5A7F;
    private static final int REQUEST_RESTORE = 0x5A80;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** What the backup being saved holds, while the system "save as" screen is open. */
    private static PendingBackup pending;

    private static final class PendingBackup {
        boolean settings;
        boolean dictionary;
        boolean rules;
        List<VoiceCatalog.InstalledVoice> voices = new ArrayList<>();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_backup_restore);
        MaterialToolbar toolbar = findViewById(R.id.settings_toolbar);
        if (toolbar != null) {
            setSupportActionBar(toolbar);
            toolbar.setNavigationOnClickListener(v -> finish());
        }
        findViewById(R.id.card_backup_create).setOnClickListener(v -> showCreate());
        findViewById(R.id.card_backup_restore).setOnClickListener(v -> pickRestoreFile());
        findViewById(R.id.card_backup_reset).setOnClickListener(v -> showReset());
        // A backup opened from "Import data": read it as if it had been picked here
        Intent opened = getIntent();
        if (savedInstanceState == null && opened != null && Intent.ACTION_VIEW.equals(opened.getAction())
                && opened.getData() != null) {
            readRestoreFile(opened.getData());
        }
    }

    // The dialog of items

    private static final class Items {
        View root;
        CompoundButton settings;
        CompoundButton dictionary;
        CompoundButton rules;
        CompoundButton voicesBox;
        TextView voicesRow;
        AlertDialog dialog;
        /** Voices ticked in the voice list (create only). */
        boolean extra;

        boolean any() {
            return settings.isChecked() || dictionary.isChecked() || rules.isChecked()
                    || voicesBox.getVisibility() == View.VISIBLE && voicesBox.isChecked();
        }
    }

    private Items inflateItems(int promptRes) {
        Items items = new Items();
        items.root = LayoutInflater.from(this).inflate(R.layout.dialog_backup_items, null);
        ((TextView) items.root.findViewById(R.id.tv_backup_prompt)).setText(promptRes);
        items.settings = items.root.findViewById(R.id.cb_backup_settings);
        items.dictionary = items.root.findViewById(R.id.cb_backup_dictionary);
        items.rules = items.root.findViewById(R.id.cb_backup_rules);
        items.voicesBox = items.root.findViewById(R.id.cb_backup_voices);
        items.voicesRow = items.root.findViewById(R.id.tv_backup_voices);
        return items;
    }

    /** The main button works only while something is chosen. */
    private void watch(final Items items, final Runnable extra) {
        CompoundButton.OnCheckedChangeListener update = (b, c) -> enablePositive(items, extra);
        items.settings.setOnCheckedChangeListener(update);
        items.dictionary.setOnCheckedChangeListener(update);
        items.rules.setOnCheckedChangeListener(update);
        items.voicesBox.setOnCheckedChangeListener(update);
    }

    private void enablePositive(Items items, Runnable unused) {
        if (items.dialog == null) {
            return;
        }
        android.widget.Button ok = items.dialog.getButton(DialogInterface.BUTTON_POSITIVE);
        if (ok != null) {
            ok.setEnabled(items.any() || items.extra);
        }
    }

    private void showCreate() {
        final Items items = inflateItems(R.string.backup_create_prompt);
        items.settings.setChecked(true);
        items.dictionary.setChecked(true);
        items.rules.setChecked(true);
        final List<VoiceCatalog.InstalledVoice> voices = VoicePackUi.installedVoices(this);
        final boolean[] chosen = new boolean[voices.size()];
        if (!voices.isEmpty()) {
            items.voicesRow.setVisibility(View.VISIBLE);
            setVoicesLabel(items.voicesRow, 0);
            View.OnClickListener open = v -> {
                // ticks change only with OK; Cancel keeps the previous choice
                final boolean[] working = chosen.clone();
                VoicePackUi.chooseVoices(this, voices, working,
                    R.string.backup_select_voices, R.string.ok, false, list -> {
                        System.arraycopy(working, 0, chosen, 0, chosen.length);
                        setVoicesLabel(items.voicesRow, list.size());
                        items.extra = !list.isEmpty();
                        enablePositive(items, null);
                    });
            };
            items.voicesRow.setOnClickListener(open);
            androidx.core.view.ViewCompat.setAccessibilityDelegate(items.voicesRow,
                    new androidx.core.view.AccessibilityDelegateCompat() {
                        @Override
                        public void onInitializeAccessibilityNodeInfo(View host,
                                androidx.core.view.accessibility.AccessibilityNodeInfoCompat info) {
                            super.onInitializeAccessibilityNodeInfo(host, info);
                            info.setClassName(android.widget.Button.class.getName());
                        }
                    });
            items.voicesRow.setOnLongClickListener(v -> {
                open.onClick(v);
                return true;
            });
        }
        watch(items, null);
        items.dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.backup_create)
                .setView(items.root)
                .setPositiveButton(R.string.backup_create_btn, (d, w) -> {
                    PendingBackup b = new PendingBackup();
                    b.settings = items.settings.isChecked();
                    b.dictionary = items.dictionary.isChecked();
                    b.rules = items.rules.isChecked();
                    for (int i = 0; i < chosen.length; i++) {
                        if (chosen[i]) {
                            b.voices.add(voices.get(i));
                        }
                    }
                    askWhere(b);
                })
                .setNegativeButton(R.string.cancel, null)
                .create();
        items.dialog.setOnShowListener(d -> enablePositive(items, null));
        items.dialog.show();
    }

    private void setVoicesLabel(TextView row, int count) {
        row.setText(getResources().getQuantityString(R.plurals.backup_voices_label, count, count));
    }

    private String backupFileName() {
        return "Fasih Backup " + new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date()) + ".zip";
    }

    private void askWhere(final PendingBackup backup) {
        CharSequence[] choices = {getString(R.string.voice_pack_save_device), getString(R.string.voice_pack_share)};
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.backup_create)
                .setItems(choices, (d, which) -> {
                    if (which == 0) {
                        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                        intent.addCategory(Intent.CATEGORY_OPENABLE);
                        intent.setType("application/zip");
                        intent.putExtra(Intent.EXTRA_TITLE, backupFileName());
                        try {
                            pending = backup;
                            startActivityForResult(intent, REQUEST_SAVE_BACKUP);
                        } catch (Throwable t) {
                            pending = null;
                            VoicePackUi.message(this, getString(R.string.backup_failed), null);
                        }
                    } else {
                        shareBackup(backup);
                    }
                })
                .show();
    }

    private interface Target {
        OutputStream open() throws Exception;
    }

    /** Writes the backup on the worker thread; {@code after} runs on the main thread with the outcome. */
    private void write(final PendingBackup backup, final Target target, final Done after) {
        final Context app = getApplicationContext();
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final VoicePackUi.Busy busy = new VoicePackUi.Busy(this, R.string.backup_saving, !backup.voices.isEmpty(), cancelled);
        WORKER.execute(() -> {
            int error = 0;
            boolean finished = false;
            try (OutputStream out = target.open()) {
                if (out == null) {
                    throw new java.io.IOException("no stream");
                }
                byte[] json = BackupHelper.build(app, backup.settings, backup.dictionary, backup.rules, backup.voices.size());
                finished = VoicePackHelper.exportBackupTo(app, backup.voices, BackupHelper.ENTRY, json, out,
                        cancelled, busy::progress);
            } catch (Throwable t) {
                error = isNoSpace(t) ? 1 : 2;
            }
            busy.close();
            final boolean ok = finished && error == 0;
            final int failure = error;
            MAIN.post(() -> after.done(ok && !cancelled.get(), cancelled.get(), failure));
        });
    }

    private interface Done {
        void done(boolean ok, boolean cancelled, int failure);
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

    private void failed(int failure) {
        VoicePackUi.message(this, getString(failure == 1 ? R.string.voice_pack_no_space : R.string.backup_failed), null);
    }

    private void shareBackup(final PendingBackup backup) {
        final File dir = new File(getCacheDir(), VoicePackHelper.EXPORT_DIR);
        VoiceManagerHelper.deleteRecursive(dir);
        dir.mkdirs();
        final File file = new File(dir, backupFileName());
        write(backup, () -> new FileOutputStream(file), (ok, cancelled, failure) -> {
            if (!ok) {
                file.delete();
                if (!cancelled && VoicePackUi.alive(this)) {
                    failed(failure);
                }
                return;
            }
            if (!VoicePackUi.alive(this)) {
                return;
            }
            try {
                Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", file);
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("application/zip");
                send.putExtra(Intent.EXTRA_STREAM, uri);
                send.putExtra(Intent.EXTRA_TITLE, file.getName());
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(send, getString(R.string.backup_create)));
            } catch (Throwable t) {
                failed(2);
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_SAVE_BACKUP) {
            final PendingBackup backup = pending;
            pending = null;
            if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
                return;
            }
            final Uri target = data.getData();
            if (backup == null) {
                deleteQuietly(target);
                failed(2);
                return;
            }
            final Context app = getApplicationContext();
            write(backup, () -> openForWriting(app, target), (ok, cancelled, failure) -> {
                if (!ok) {
                    deleteQuietly(target);
                    if (!cancelled && VoicePackUi.alive(this)) {
                        failed(failure);
                    }
                    return;
                }
                VoicePackUi.toast(this, getString(R.string.backup_saved));
            });
        } else if (requestCode == REQUEST_RESTORE) {
            if (resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
                readRestoreFile(data.getData());
            }
        }
    }

    private static OutputStream openForWriting(Context context, Uri uri) throws java.io.IOException {
        try {
            return context.getContentResolver().openOutputStream(uri, "wt");
        } catch (IllegalArgumentException | java.io.FileNotFoundException e) {
            return context.getContentResolver().openOutputStream(uri, "w");
        }
    }

    private void deleteQuietly(Uri uri) {
        try {
            android.provider.DocumentsContract.deleteDocument(getContentResolver(), uri);
        } catch (Throwable ignored) {
        }
    }

    private void pickRestoreFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQUEST_RESTORE);
        } catch (Throwable t) {
            VoicePackUi.message(this, getString(R.string.file_picker_failed), null);
        }
    }

    private void readRestoreFile(final Uri uri) {
        final Context app = getApplicationContext();
        WORKER.execute(() -> {
            BackupHelper.Contents contents = null;
            try (InputStream in = app.getContentResolver().openInputStream(uri)) {
                if (in != null) {
                    contents = BackupHelper.read(in);
                }
            } catch (Throwable t) {
                android.util.Log.w("Fasih.BackupRestoreActivity", "The backup could not be read", t);
            }
            final BackupHelper.Contents found = contents;
            MAIN.post(() -> {
                if (!VoicePackUi.alive(this)) {
                    return;
                }
                if (found == null) {
                    // Not a backup: a voice pack is restored with the same steps as an import, worded as a restore
                    // (anything else: "This file is not compatible.").
                    VoicePackUi.importPack(this, uri, VoicePackUi.MODE_RESTORE_PACK, null);
                } else {
                    showRestore(uri, found);
                }
            });
        });
    }

    private void showRestore(final Uri uri, final BackupHelper.Contents contents) {
        final Items items = inflateItems(R.string.backup_restore_prompt);
        items.settings.setChecked(contents.settings);
        items.settings.setVisibility(contents.settings ? View.VISIBLE : View.GONE);
        items.dictionary.setChecked(contents.dictionary);
        items.dictionary.setVisibility(contents.dictionary ? View.VISIBLE : View.GONE);
        items.rules.setChecked(contents.rules);
        items.rules.setVisibility(contents.rules ? View.VISIBLE : View.GONE);
        if (contents.voices > 0) {
            items.voicesBox.setVisibility(View.VISIBLE);
            items.voicesBox.setText(getResources().getQuantityString(R.plurals.backup_voices_label,
                    contents.voices, contents.voices));
            items.voicesBox.setChecked(true);
        }
        watch(items, null);
        items.dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.backup_restore)
                .setView(items.root)
                .setPositiveButton(R.string.backup_restore_btn, (d, w) -> restore(uri, contents,
                        items.settings.isChecked() && contents.settings,
                        items.dictionary.isChecked() && contents.dictionary,
                        items.rules.isChecked() && contents.rules,
                        contents.voices > 0 && items.voicesBox.isChecked()))
                .setNegativeButton(R.string.cancel, null)
                .create();
        items.dialog.setOnShowListener(d -> enablePositive(items, null));
        items.dialog.show();
    }

    private void restore(final Uri uri, final BackupHelper.Contents contents, final boolean settings,
                         final boolean dictionary, final boolean rules, final boolean voices) {
        final Context app = getApplicationContext();
        WORKER.execute(() -> {
            boolean ok = true;
            if (settings) {
                try {
                    BackupHelper.restoreSettings(app, contents.root.getJSONObject(BackupHelper.PART_SETTINGS));
                } catch (Throwable t) {
                    ok = false;
                }
            }
            if (dictionary) {
                try {
                    BackupHelper.restoreDictionary(app, contents.root.getJSONObject(BackupHelper.PART_DICTIONARY));
                } catch (Throwable t) {
                    ok = false;
                }
            }
            if (rules) {
                try {
                    ok &= BackupHelper.restoreRules(app, contents.root.getJSONObject(BackupHelper.PART_RULES));
                } catch (Throwable t) {
                    ok = false;
                }
            }
            if (settings || dictionary || rules) {
                BackupHelper.changed(app);
            }
            final boolean allOk = ok;
            MAIN.post(() -> {
                if (!VoicePackUi.alive(this)) {
                    return;
                }
                if (!voices) {
                    restored(allOk);
                    return;
                }
                VoicePackUi.importPack(this, uri, VoicePackUi.MODE_RESTORE_BACKUP, installed -> {
                    if (settings && installed > 0) {
                        // the voices chosen in the backup exist now
                        try {
                            BackupHelper.restoreVoiceChoices(app, contents.root.getJSONObject(BackupHelper.PART_SETTINGS));
                            BackupHelper.changed(app);
                        } catch (Throwable t) {
                            android.util.Log.w("Fasih.BackupRestoreActivity", "The voices chosen in the backup were not restored", t);
                        }
                    }
                    if (VoicePackUi.alive(this) && (settings || dictionary || rules)) {
                        restored(allOk);
                    } else if (VoicePackUi.alive(this) && installed > 0) {
                        // only the voices were restored: VoicePackUi left the message to this window
                        restored(true);
                    }
                });
            });
        });
    }

    private void restored(boolean ok) {
        if (ok) {
            VoicePackUi.toast(this, getString(R.string.backup_restored));
        } else {
            VoicePackUi.message(this, getString(R.string.backup_restore_failed), null);
        }
    }

    private void showReset() {
        final Items items = inflateItems(R.string.backup_reset_prompt);
        watch(items, null);
        items.dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.backup_reset)
                .setView(items.root)
                .setPositiveButton(R.string.backup_reset_btn, (d, w) -> {
                    final boolean settings = items.settings.isChecked();
                    final boolean dictionary = items.dictionary.isChecked();
                    final boolean rules = items.rules.isChecked();
                    final Context app = getApplicationContext();
                    WORKER.execute(() -> {
                        if (settings) {
                            BackupHelper.resetSettings(app);
                        }
                        if (dictionary) {
                            BackupHelper.resetDictionary(app);
                        }
                        if (rules) {
                            BackupHelper.resetRules(app);
                        }
                        BackupHelper.changed(app);
                        MAIN.post(() -> {
                            if (VoicePackUi.alive(this)) {
                                VoicePackUi.toast(this, getString(R.string.backup_reset_done));
                            }
                        });
                    });
                })
                .setNegativeButton(R.string.cancel, null)
                .create();
        items.dialog.setOnShowListener(d -> enablePositive(items, null));
        items.dialog.show();
    }
}
