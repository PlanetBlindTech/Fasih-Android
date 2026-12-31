package org.pbt.fasih;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * "Diacritize Arabic text" (More options): Arabic text typed, pasted or read from a text file, diacritized with
 * the type and model chosen here, as the add-on's Tools > Fasih > Diacritize text does it. The type and the model
 * are remembered for this screen only; the reading settings of the app are not touched.
 */
public class DiacritizeActivity extends AppCompatActivity {

    private static final String PREF_MODE = "diacritize_tool_mode";
    private static final String PREF_MODEL = "diacritize_tool_model";
    /** A file with more text than this is not put into the box (a screen reader slows down in a huge box). */
    private static final int BOX_LIMIT = 20000;
    /**
     * Text worth diacritizing: an Arabic word of two letters or more (marks and tatweel between its
     * letters allowed). Latin text, digits and a lone letter are given back as they are, so they
     * do not enable the button.
     */
    private static final java.util.regex.Pattern ARABIC_WORD = java.util.regex.Pattern.compile(
            "[\u0621-\u063F\u0641-\u064A\u0671](?:[\u064B-\u0652\u0670\u0640]*[\u0621-\u063F\u0641-\u064A\u0671])+");
    private static final long MAX_FILE_BYTES = 20L * 1024 * 1024;
    private static final int[] MODES = {DiacritizeTextHelper.MODE_FULL, DiacritizeTextHelper.MODE_PARTIAL,
            DiacritizeTextHelper.MODE_ENDINGS, DiacritizeTextHelper.MODE_SUKOON};

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    private SharedPreferences prefs;
    private EditText input;
    private View inputLayout;
    private MaterialButton goButton;
    private View fileRow;
    private TextView fileLabel;
    private TextView busy;

    private String fileText;
    private String fileName;
    private boolean working;
    /** Whether the box holds text worth diacritizing (checked as it is typed). */
    private boolean boxHasArabic;
    private volatile ArabicDiacritizer diacritizer;
    private volatile String diacritizerModel;

    private final ActivityResultLauncher<Intent> openFile =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), r -> {
                if (r.getResultCode() == RESULT_OK && r.getData() != null && r.getData().getData() != null) {
                    readFile(r.getData().getData());
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_diacritize);
        // Android 15+: the diacritize button stays above the keyboard.
        KeyboardInsetsHelper.keepAboveKeyboard(findViewById(R.id.diacritize_root));
        MaterialToolbar toolbar = findViewById(R.id.settings_toolbar);
        if (toolbar != null) {
            setSupportActionBar(toolbar);
            toolbar.setNavigationOnClickListener(v -> finish());
        }
        prefs = PreferenceManager.getDefaultSharedPreferences(this);
        input = findViewById(R.id.diacritize_input);
        inputLayout = findViewById(R.id.diacritize_input_layout);
        goButton = findViewById(R.id.btn_diacritize);
        fileRow = findViewById(R.id.layout_diacritize_file);
        fileLabel = findViewById(R.id.tv_diacritize_file);
        busy = findViewById(R.id.tv_diacritize_busy);

        PlayButtonHelper.applyActionColors(goButton);
        findViewById(R.id.btn_import_text_file).setOnClickListener(v -> pickFile());
        findViewById(R.id.btn_remove_text_file).setOnClickListener(v -> removeFile());
        goButton.setOnClickListener(v -> start());
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                boxHasArabic = hasArabicWord(s);
                updateButton();
            }
        });
        bindPickers();
        updateButton();
        LongTextState.restore(this, input, "diacritize", savedInstanceState);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        LongTextState.save(this, input, "diacritize", outState);
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onDestroy() {
        cancelled.set(true);
        worker.execute(() -> {
            // Read here, after any work still going on: a model loaded meanwhile is released too.
            final ArabicDiacritizer d = diacritizer;
            diacritizer = null;
            if (d != null) {
                try {
                    d.release();
                } catch (Throwable ignored) {
                }
            }
        });
        worker.shutdown();
        super.onDestroy();
    }

    private int mode() {
        int m = prefs.getInt(PREF_MODE, DiacritizeTextHelper.MODE_FULL);
        for (int i = 0; i < MODES.length; i++) {
            if (MODES[i] == m) {
                return i;
            }
        }
        return 0;
    }

    private int model() {
        String m = prefs.getString(PREF_MODEL, DiacritizerModelHelper.MODEL_RAWI_BARQ);
        for (int i = 0; i < DiacritizerModelHelper.PICKER_MODELS.length; i++) {
            if (DiacritizerModelHelper.PICKER_MODELS[i].equals(m)) {
                return i;
            }
        }
        return 0;
    }

    private void bindPickers() {
        String[] modes = {getString(R.string.diacritize_type_full), getString(R.string.diacritize_type_partial),
                getString(R.string.diacritize_type_endings), getString(R.string.diacritize_type_sukoon)};
        PickerButton.bind(this, findViewById(R.id.btn_diacritize_type), findViewById(R.id.tv_diacritize_type_label),
                findViewById(R.id.tv_diacritize_type_value), R.string.diacritize_type_title, modes, mode(), i -> {
                    prefs.edit().putInt(PREF_MODE, MODES[i]).apply();
                    bindPickers();
                });
        String[] models = {getString(R.string.diacritizer_model_rawi_barq), getString(R.string.diacritizer_model_rawi),
                getString(R.string.diacritizer_model_barq)};
        PickerButton.bind(this, findViewById(R.id.btn_diacritize_model), findViewById(R.id.tv_diacritize_model_label),
                findViewById(R.id.tv_diacritize_model_value), R.string.select_diacritizer_model_title, models, model(), i -> {
                    prefs.edit().putString(PREF_MODEL, DiacritizerModelHelper.PICKER_MODELS[i]).apply();
                    bindPickers();
                });
    }

    /** Whether {@code text} holds an Arabic word of two letters or more. */
    static boolean hasArabicWord(CharSequence text) {
        return text != null && ARABIC_WORD.matcher(text).find();
    }

    private boolean hasInput() {
        // A file is only kept when it has Arabic text (checked when it is read).
        return fileText != null || boxHasArabic;
    }

    private void updateButton() {
        boolean enabled = !working && hasInput();
        goButton.setEnabled(enabled);
        goButton.setAlpha(enabled ? 1.0f : 0.8f);
        findViewById(R.id.btn_import_text_file).setEnabled(!working);
        findViewById(R.id.btn_remove_text_file).setEnabled(!working);
        findViewById(R.id.btn_diacritize_type).setEnabled(!working);
        findViewById(R.id.btn_diacritize_model).setEnabled(!working);
        input.setEnabled(!working);
    }

    private void pickFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/*",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/octet-stream"});
        try {
            openFile.launch(intent);
        } catch (Throwable t) {
            Toast.makeText(this, R.string.diacritize_file_error, Toast.LENGTH_LONG).show();
        }
    }

    private void readFile(final Uri uri) {
        final Context app = getApplicationContext();
        working = true;
        updateButton();
        worker.execute(() -> {
            String text = null;
            String name = displayName(app, uri);
            boolean arabic = false;
            try {
                text = readText(app, uri, name);
                arabic = hasArabicWord(text);
            } catch (Throwable t) {
                android.util.Log.w("Fasih.DiacritizeActivity", "The file could not be read", t);
            }
            final String loaded = text;
            final boolean hasArabic = arabic;
            final String shown = name;
            main.post(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                working = false;
                if (loaded == null) {
                    Toast.makeText(this, R.string.diacritize_file_error, Toast.LENGTH_LONG).show();
                } else if (!hasArabic) {
                    Toast.makeText(this, R.string.diacritize_file_no_arabic, Toast.LENGTH_LONG).show();
                } else if (loaded.length() <= BOX_LIMIT) {
                    removeFile();
                    input.setText(loaded);
                    input.setSelection(0);
                    input.requestFocus();
                } else {
                    fileText = loaded;
                    fileName = shown;
                    fileLabel.setText(getString(R.string.diacritize_file_label, shown));
                    fileRow.setVisibility(View.VISIBLE);
                    inputLayout.setVisibility(View.GONE);
                    fileLabel.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED);
                }
                updateButton();
            });
        });
    }

    private void removeFile() {
        fileText = null;
        fileName = null;
        fileRow.setVisibility(View.GONE);
        inputLayout.setVisibility(View.VISIBLE);
        updateButton();
    }

    private static String displayName(Context context, Uri uri) {
        try (Cursor c = context.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.trim().isEmpty()) {
                    return n.trim();
                }
            }
        } catch (Throwable ignored) {
        }
        String last = uri.getLastPathSegment();
        return last != null ? last : "";
    }

    /** fasihVoices._read_text_file: a .docx's paragraphs, or a text file in UTF-8, UTF-16 or Windows Arabic. */
    static String readText(Context context, Uri uri, String name) throws Exception {
        byte[] raw;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) {
                return null;
            }
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[64 * 1024];
            int n;
            long total = 0;
            while ((n = in.read(b)) > 0) {
                total += n;
                if (total > MAX_FILE_BYTES) {
                    return null;
                }
                buf.write(b, 0, n);
            }
            raw = buf.toByteArray();
        }
        boolean zip = raw.length > 4 && raw[0] == 'P' && raw[1] == 'K';
        if (zip || (name != null && name.toLowerCase(java.util.Locale.ROOT).endsWith(".docx"))) {
            String docx = readDocx(raw);
            if (docx != null) {
                return docx;
            }
            if (zip) {
                return null;
            }
        }
        return decodeText(raw);
    }

    /** Text in UTF-8 (with or without its mark), UTF-16 (with its mark), else Windows Arabic. */
    static String decodeText(byte[] raw) {
        if (raw.length >= 3 && (raw[0] & 0xFF) == 0xEF && (raw[1] & 0xFF) == 0xBB && (raw[2] & 0xFF) == 0xBF) {
            return new String(raw, 3, raw.length - 3, StandardCharsets.UTF_8);
        }
        if (raw.length >= 2 && ((raw[0] & 0xFF) == 0xFF && (raw[1] & 0xFF) == 0xFE
                || (raw[0] & 0xFF) == 0xFE && (raw[1] & 0xFF) == 0xFF)) {
            return new String(raw, StandardCharsets.UTF_16);
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString();
        } catch (CharacterCodingException notUtf8) {
            return new String(raw, Charset.forName("windows-1256"));
        }
    }

    private static final java.util.regex.Pattern DOCX_NOT_TEXT = java.util.regex.Pattern.compile(
            "<w:(delText|delInstrText|instrText)\\b[^>]*>.*?</w:\\1>|<mc:Fallback\\b.*?</mc:Fallback>",
            java.util.regex.Pattern.DOTALL);

    private static String readDocx(byte[] raw) {
        try (ZipInputStream z = new ZipInputStream(new java.io.ByteArrayInputStream(raw))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                if (!"word/document.xml".equals(e.getName())) {
                    continue;
                }
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] b = new byte[64 * 1024];
                int n;
                while ((n = z.read(b)) > 0) {
                    buf.write(b, 0, n);
                    if (buf.size() > MAX_FILE_BYTES) {
                        return null;
                    }
                }
                String xml = new String(buf.toByteArray(), StandardCharsets.UTF_8);
                // Deleted text of tracked changes, and the codes of Word's fields (table of contents, PAGEREF, PAGE,
                // HYPERLINK...), are not the document's text: only a field's result is (2.2). Nor is the copy of a text box
        // Word keeps for older readers (mc:Fallback), which would say the box twice.
                xml = DOCX_NOT_TEXT.matcher(xml).replaceAll("").replaceAll(">\\s*\\n\\s*<", "><");
                xml = xml.replace("</w:p>", "\n").replace("<w:tab/>", "\t").replaceAll("<[^>]+>", "");
                return android.text.Html.fromHtml(xml.replace("\n", "<br>").replace("\t", "&#9;")).toString()
                        .replace(" ", " ");
            }
        } catch (Throwable t) {
            android.util.Log.w("Fasih.DiacritizeActivity", "The Word file could not be read", t);
        }
        return null;
    }

    private void start() {
        if (working || !hasInput()) {
            return;
        }
        final String text = fileText != null ? fileText : input.getText().toString();
        final boolean fromFile = fileText != null;
        final int mode = MODES[mode()];
        final String model = DiacritizerModelHelper.PICKER_MODELS[model()];
        final Context app = getApplicationContext();
        working = true;
        updateButton();
        busy.setVisibility(View.VISIBLE);
        final String name = fileName;
        worker.execute(() -> {
            String out = null;
            try {
                ArabicDiacritizer d = diacritizer;
                if (d == null || !model.equals(diacritizerModel)) {
                    if (d != null) {
                        d.release();
                    }
                    d = new ArabicDiacritizer(app, model);
                    diacritizer = d;
                    diacritizerModel = model;
                }
                // background priority: speech that plays meanwhile keeps the processor first
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                out = DiacritizeTextHelper.diacritize(d, text, mode, cancelled);
                if (out != null) {
                    DiacritizeResultActivity.saveResult(app, out);
                }
            } catch (Throwable ignored) {
                out = null;
            }
            final String done = out;
            main.post(() -> finished(done, fromFile, name));
        });
    }

    private void finished(String out, boolean fromFile, String name) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        working = false;
        busy.setVisibility(View.GONE);
        updateButton();
        if (out == null) {
            Toast.makeText(this, R.string.diacritize_failed, Toast.LENGTH_LONG).show();
            return;
        }
        Intent show = new Intent(this, DiacritizeResultActivity.class);
        show.putExtra(DiacritizeResultActivity.EXTRA_FROM_FILE, fromFile);
        show.putExtra(DiacritizeResultActivity.EXTRA_FILE_NAME, name);
        startActivity(show);
    }
}
