package org.pbt.fasih;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * "Import data": the one entry for every file Fasih can take, from "Open with" or from the main menu. It looks
 * at the file itself and hands it on: a Fasih backup to Backup and restore, any other zip, an NVDA add-on or a Phonon
 * voice to the voice import, a pronunciation rules file to the rules, and a list of words to the dictionary.
 */
public class DataImportActivity extends AppCompatActivity {
    private boolean started;
    /** The system's file picker is open: its answer may come to a new instance of this screen. */
    private boolean picking;
    /** Reading and recognising the file, off the main thread: a cloud provider may first download it whole. */
    private static final java.util.concurrent.ExecutorService READER = java.util.concurrent.Executors.newCachedThreadPool();
    private static final long BUSY_DELAY_MS = 700L;

    private final ActivityResultLauncher<String[]> picker = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), uri -> {
                picking = false;
                if (uri == null) {
                    finish();
                } else {
                    handle(uri);
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            started = savedInstanceState.getBoolean("started", false);
            picking = savedInstanceState.getBoolean("picking", false);
        }
        if (started) {
            if (!picking) {
                finish();       // the import belonged to the instance that is gone: no invisible screen is left behind
            }
            return;
        }
        started = true;
        Intent intent = getIntent();
        Uri uri = intent == null ? null : intent.getData();
        if (uri == null && intent != null && Intent.ACTION_SEND.equals(intent.getAction())) {
            uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        }
        if (uri != null) {
            handle(uri);
            return;
        }
        try {
            picking = true;
            picker.launch(new String[]{"*/*"});
        } catch (Throwable t) {
            finish();
        }
    }

    private void handle(final Uri uri) {
        final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        final java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean(false);
        final VoicePackUi.Busy[] busy = new VoicePackUi.Busy[1];
        // Said only when it takes a while: a local file is recognised at once.
        final Runnable showBusy = () -> {
            if (VoicePackUi.alive(this)) {
                busy[0] = new VoicePackUi.Busy(this, R.string.restore_reading, false, cancelled);
                busy[0].dialog.setOnDismissListener(d -> {
                    if (cancelled.get()) {
                        finish();
                    }
                });
            }
        };
        main.postDelayed(showBusy, BUSY_DELAY_MS);
        READER.execute(() -> {
            final int kind = kindOf(uri);
            main.post(() -> {
                main.removeCallbacks(showBusy);
                if (busy[0] != null) {
                    busy[0].close();
                }
                if (!cancelled.get() && VoicePackUi.alive(this)) {
                    open(uri, kind);
                }
            });
        });
    }

    private void open(Uri uri, int kind) {
        Class<?> target = kind == KIND_DICTIONARY ? DictionaryActivity.class
                : kind == KIND_RULES ? PronunciationRulesActivity.class
                : kind == KIND_BACKUP ? BackupRestoreActivity.class : null;
        if (target != null) {
            try {
                startActivity(new Intent(this, target)
                        .setAction(Intent.ACTION_VIEW)
                        .setData(uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            } catch (Throwable ignored) {
            }
            finish();
        } else if (kind == KIND_PACK) {
            VoicePackUi.importPack(this, uri, installed -> {
                if (installed > 0) {
                    try {
                        startActivity(new Intent(this, MainActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
                    } catch (Throwable ignored) {
                    }
                }
                finish();
            });
        } else {
            Toast.makeText(this, R.string.import_data_unknown, Toast.LENGTH_LONG).show();
            finish();
        }
    }

    private static final int KIND_UNKNOWN = 0;
    private static final int KIND_DICTIONARY = 1;
    private static final int KIND_PACK = 2;
    private static final int KIND_RULES = 3;
    private static final int KIND_BACKUP = 4;
    private static final int MAX_JSON = 4 * 1024 * 1024;

    /**
     * The file's content decides: a zip whose first entry is fasih-backup.json is a backup and any other zip a
     * voice pack or NVDA add-on; JSON that names itself a rules file is one, and a JSON list or a speech
     * dictionary of NVDA is a dictionary.
     */
    private int kindOf(Uri uri) {
        int kind = sniff(uri);
        if (kind == KIND_PACK && isBackup(uri)) {
            return KIND_BACKUP;
        }
        if (kind == KIND_RULES && !isRules(uri)) {
            return KIND_UNKNOWN;
        }
        return kind;
    }

    private boolean isBackup(Uri uri) {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            if (is == null) {
                return false;
            }
            try (ZipInputStream zip = new ZipInputStream(is)) {
                ZipEntry entry = zip.getNextEntry();
                return entry != null && BackupHelper.ENTRY.equals(entry.getName());
            }
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean isRules(Uri uri) {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            if (is == null) {
                return false;
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = is.read(buffer)) > 0) {
                bytes.write(buffer, 0, n);
                if (bytes.size() > MAX_JSON) {
                    return false;
                }
            }
            String json = new String(bytes.toByteArray(), StandardCharsets.UTF_8).trim();
            if (json.startsWith("\uFEFF")) {
                json = json.substring(1).trim();
            }
            if (!json.startsWith("{")) {
                return false;
            }
            return PronunciationRules.FILE_TYPE.equals(new JSONObject(json).optString("type"));
        } catch (Throwable t) {
            return false;
        }
    }

    /** One of NVDA's own speech dictionaries (.dic), a text file. */
    private boolean isNvdaDictionary(Uri uri) {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            return is != null && NvdaDictionary.isOne(DictionaryManager.readUtf8(is, DictionaryManager.MAX_IMPORT_BYTES));
        } catch (Exception | OutOfMemoryError e) {
            return false;
        }
    }

    private int sniff(Uri uri) {
        byte[] head = new byte[64];
        int n = 0;
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            if (is == null) {
                return KIND_UNKNOWN;
            }
            while (n < head.length) {
                int r = is.read(head, n, head.length - n);
                if (r < 0) {
                    break;
                }
                n += r;
            }
        } catch (Throwable t) {
            return KIND_UNKNOWN;
        }
        if (AddedVoices.looksLikeOne(head, n)) {
            return KIND_PACK;                       // a Phonon voice: the voice import knows what to do with it
        }
        if (n >= 2 && head[0] == 'P' && head[1] == 'K') {
            return KIND_PACK;
        }
        int i = 0;
        if (n >= 3 && (head[0] & 0xFF) == 0xEF && (head[1] & 0xFF) == 0xBB && (head[2] & 0xFF) == 0xBF) {
            i = 3;
        }
        while (i < n && (head[i] == ' ' || head[i] == '\t' || head[i] == '\r' || head[i] == '\n')) {
            i++;
        }
        if (i < n && head[i] == '[') {
            return KIND_DICTIONARY;
        }
        if (i < n && head[i] == '{') {
            return KIND_RULES;
        }
        return isNvdaDictionary(uri) ? KIND_DICTIONARY : KIND_UNKNOWN;
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean("started", started);
        outState.putBoolean("picking", picking);
    }
}
