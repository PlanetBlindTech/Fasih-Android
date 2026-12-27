package org.pbt.fasih;

import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.preference.PreferenceManager;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.core.view.ViewCompat;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * "Customize pronunciation rules". Opened without a section it lists the sections (pauses and joining, punctuation
 * marks, dates, numbers, symbols) with "more options" to export, import and restore the defaults; opened with
 * {@link #EXTRA_SECTION} it shows the rules of that section. A rule that does not apply in the current settings is
 * hidden, so no two settings can contradict each other. Each punctuation mark is one row ("الفاصلة: وقف بالسكون لمدة
 * 200 ملي ثانية") whose dialog chooses what happens at the mark and, while it pauses, for how long.
 */
public class PronunciationRulesActivity extends AppCompatActivity {
    private static final String TAG = "PronunciationRules";
    static final String EXTRA_SECTION = "org.pbt.fasih.rules_section";
    private static final long MAX_IMPORT_BYTES = 256 * 1024;

    private static final class Row {
        final PronunciationRules.Rule rule;
        final View card;
        final TextView title;
        final CompoundButton toggle;

        Row(PronunciationRules.Rule rule, View card, TextView title, CompoundButton toggle) {
            this.rule = rule;
            this.card = card;
            this.title = title;
            this.toggle = toggle;
        }
    }

    /** A punctuation mark's row: its title and the line that says what happens at it. */
    private static final class MarkRow {
        final PronunciationRules.Mark mark;
        final TextView summary;

        MarkRow(PronunciationRules.Mark mark, TextView summary) {
            this.mark = mark;
            this.summary = summary;
        }
    }

    private final List<Row> rows = new ArrayList<>();
    private final List<MarkRow> markRows = new ArrayList<>();
    private SharedPreferences prefs;
    private boolean refreshing;
    /** The section shown, or null for the list of sections. */
    private String section;

    private final ActivityResultLauncher<Intent> importLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null && result.getData().getData() != null) {
                    importFrom(result.getData().getData());
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_pronunciation_rules);
        MaterialToolbar toolbar = findViewById(R.id.settings_toolbar);
        if (toolbar != null) {
            setSupportActionBar(toolbar);
            toolbar.setNavigationOnClickListener(v -> finish());
        }
        prefs = PreferenceManager.getDefaultSharedPreferences(this);
        section = getIntent() != null ? getIntent().getStringExtra(EXTRA_SECTION) : null;
        if (section != null && indexOfGroup(section) < 0) {
            section = null;
        }
        if (section != null && toolbar != null) {
            toolbar.setTitle(groupTitle(section));
            setTitle(groupTitle(section));
        }
        if (section == null) {
            buildSections();
        } else if (PronunciationRules.GROUP_PUNCTUATION.equals(section)) {
            buildMarks();
        } else {
            build();
        }
        refresh();
        // A rules file opened from "Import data": imported as if it had been picked here
        Intent opened = getIntent();
        if (savedInstanceState == null && opened != null && Intent.ACTION_VIEW.equals(opened.getAction())
                && opened.getData() != null) {
            importFrom(opened.getData());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // "Sukoon at sentence endings" can also be changed on the preprocessing screen.
        refresh();
    }

    private static int indexOfGroup(String group) {
        for (int i = 0; i < PronunciationRules.GROUPS.length; i++) {
            if (PronunciationRules.GROUPS[i].equals(group)) {
                return i;
            }
        }
        return -1;
    }

    /** The main screen: one card per section, each opening its own screen. */
    private void buildSections() {
        ViewGroup container = findViewById(R.id.rules_container);
        if (container == null) {
            return;
        }
        LayoutInflater inflater = LayoutInflater.from(this);
        for (final String group : PronunciationRules.GROUPS) {
            View card = inflater.inflate(R.layout.item_rule_choice, container, false);
            TextView title = card.findViewById(R.id.rule_title);
            title.setText(groupTitle(group));
            card.setOnClickListener(v -> startActivity(new Intent(this, PronunciationRulesActivity.class)
                    .putExtra(EXTRA_SECTION, group)));
            container.addView(card);
        }
    }

    /** The punctuation screen: one row per mark. */
    private void buildMarks() {
        ViewGroup container = findViewById(R.id.rules_container);
        if (container == null) {
            return;
        }
        LayoutInflater inflater = LayoutInflater.from(this);
        for (final PronunciationRules.Mark mark : PronunciationRules.marks()) {
            View card = inflater.inflate(R.layout.item_rule_choice, container, false);
            TextView title = card.findViewById(R.id.rule_title);
            title.setText(getString(mark.titleRes));
            TextView summary = card.findViewById(R.id.rule_summary);
            summary.setVisibility(View.VISIBLE);
            card.setOnClickListener(v -> showMark(mark));
            markRows.add(new MarkRow(mark, summary));
            container.addView(card);
        }
    }

    /** The rules of one section. */
    private void build() {
        ViewGroup container = findViewById(R.id.rules_container);
        if (container == null) {
            return;
        }
        LayoutInflater inflater = LayoutInflater.from(this);
        for (final PronunciationRules.Rule rule : PronunciationRules.all()) {
            if (!rule.group.equals(section)) {
                continue;
            }
            if (rule.isSwitch) {
                View card = inflater.inflate(R.layout.item_rule_switch, container, false);
                CompoundButton toggle = card.findViewById(R.id.rule_switch);
                toggle.setText(rule.title.get(this));
                setSummary(card, rule);
                toggle.setOnCheckedChangeListener((button, checked) -> {
                    if (refreshing) {
                        return;
                    }
                    prefs.edit().putBoolean(rule.key, checked).apply();
                    changed();
                });
                rows.add(new Row(rule, card, null, toggle));
                container.addView(card);
            } else {
                View card = inflater.inflate(R.layout.item_rule_choice, container, false);
                TextView title = card.findViewById(R.id.rule_title);
                setSummary(card, rule);
                card.setOnClickListener(v -> showChoices(rule));
                rows.add(new Row(rule, card, title, null));
                container.addView(card);
            }
        }
    }

    private String groupTitle(String group) {
        switch (group) {
            case PronunciationRules.GROUP_PAUSES:
                return getString(R.string.rules_group_pauses);
            case PronunciationRules.GROUP_PUNCTUATION:
                return getString(R.string.rules_section_punctuation);
            case PronunciationRules.GROUP_DATES:
                return getString(R.string.rules_section_dates);
            case PronunciationRules.GROUP_NUMBERS:
                return getString(R.string.rules_section_numbers);
            case PronunciationRules.GROUP_QURAN:
                return getString(R.string.rules_section_quran);
            default:
                return getString(R.string.rules_section_symbols);
        }
    }

    private void setSummary(View card, PronunciationRules.Rule rule) {
        TextView summary = card.findViewById(R.id.rule_summary);
        if (summary != null && rule.summary != null) {
            summary.setText(rule.summary.get(this));
            summary.setVisibility(View.VISIBLE);
        }
    }

    /** Values, labels and visibility follow the current settings. */
    private void refresh() {
        refreshing = true;
        try {
            PronunciationRules.Values values = PronunciationRules.values(prefs);
            for (Row row : rows) {
                boolean visible = row.rule.visible.test(values);
                row.card.setVisibility(visible ? View.VISIBLE : View.GONE);
                if (row.toggle != null) {
                    row.toggle.setChecked(values.bool(row.rule.key));
                } else if (row.title != null) {
                    row.title.setText(row.rule.title.get(this) + ": " + currentLabel(row.rule, values));
                }
            }
            for (MarkRow row : markRows) {
                row.summary.setText(markState(row.mark, values));
            }
        } finally {
            refreshing = false;
        }
    }

    /** The label of the stored value; a value not offered now shows as the one it behaves like. */
    private String currentLabel(PronunciationRules.Rule rule, PronunciationRules.Values values) {
        String[][] options = rule.options.get(this, values);
        String value = values.str(rule.key);
        int index = indexOf(options[0], value);
        if (index < 0 && PronunciationRules.MODE_KEEP.equals(value)) {
            index = indexOf(options[0], PronunciationRules.MODE_STOP);
        }
        if (index < 0 && PronunciationRules.isPauseLengthKey(rule.key)) {
            int custom = PronunciationRules.parseCustomMs(value);
            if (custom > 0) {
                return getString(R.string.rule_ms, custom);        // a typed length
            }
        }
        if (index < 0) {
            index = Math.max(0, indexOf(options[0], (String) rule.defaultValue));
        }
        return options[1][index];
    }

    private static int indexOf(String[] values, String value) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(value)) {
                return i;
            }
        }
        return -1;
    }

    private void showChoices(final PronunciationRules.Rule rule) {
        showChoices(rule, null);
    }

    /** The choices of a rule; {@code after} runs once a value is stored (it updates the mark dialog). */
    private void showChoices(final PronunciationRules.Rule rule, final Runnable after) {
        PronunciationRules.Values values = PronunciationRules.values(prefs);
        final String[][] options = rule.options.get(this, values);
        String value = values.str(rule.key);
        int selected = indexOf(options[0], value);
        if (selected < 0 && PronunciationRules.MODE_KEEP.equals(value)) {
            selected = indexOf(options[0], PronunciationRules.MODE_STOP);
        }
        final boolean custom = PronunciationRules.isPauseLengthKey(rule.key);
        final String[] labels;
        if (custom) {
            // The last choice is "custom": it asks for the length in milliseconds.
            labels = java.util.Arrays.copyOf(options[1], options[1].length + 1);
            labels[labels.length - 1] = getString(R.string.rule_custom);
            if (selected < 0 && PronunciationRules.parseCustomMs(value) > 0) {
                selected = labels.length - 1;
            }
        } else {
            labels = options[1];
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(rule.title.get(this))
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    if (custom && which == labels.length - 1) {
                        dialog.dismiss();
                        askCustomLength(rule, PronunciationRules.parseCustomMs(prefs.getString(rule.key, "")), after);
                        return;
                    }
                    if (which >= 0 && which < options[0].length) {
                        prefs.edit().putString(rule.key, options[0][which]).apply();
                        changed();
                        if (after != null) {
                            after.run();
                        }
                    }
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.dict_cancel, null)
                .show();
    }

    /** What happens at a mark: "وقف بالسكون لمدة 200 ملي ثانية", "وصل دون وقف", "وقف لمدة 720 ملي ثانية". */
    private String markState(PronunciationRules.Mark mark, PronunciationRules.Values values) {
        PronunciationRules.Rule length = PronunciationRules.find(PronunciationRules.msKey(mark.name));
        String ms = currentLabel(length, values);
        if (!mark.hasMode) {
            return getString(R.string.rule_pause_for, getString(R.string.rule_mode_stop), ms);
        }
        PronunciationRules.Rule mode = PronunciationRules.find(PronunciationRules.modeKey(mark.name));
        String modeLabel = currentLabel(mode, values);
        if (PronunciationRules.MODE_CONNECT.equals(values.str(mode.key))) {
            return modeLabel;
        }
        return getString(R.string.rule_pause_for, modeLabel, ms);
    }

    /**
     * A mark's dialog: what happens at the mark, and below it the length of the pause, shown only while the mark
     * pauses. A mark with a length only (paragraph, list number) goes straight to the lengths.
     */
    private void showMark(final PronunciationRules.Mark mark) {
        final PronunciationRules.Rule length = PronunciationRules.find(PronunciationRules.msKey(mark.name));
        if (!mark.hasMode) {
            showChoices(length);
            return;
        }
        final PronunciationRules.Rule mode = PronunciationRules.find(PronunciationRules.modeKey(mark.name));
        PronunciationRules.Values values = PronunciationRules.values(prefs);
        final String[][] options = mode.options.get(this, values);
        String value = values.str(mode.key);
        int selected = indexOf(options[0], value);
        if (selected < 0 && PronunciationRules.MODE_KEEP.equals(value)) {
            selected = indexOf(options[0], PronunciationRules.MODE_STOP);
        }
        if (selected < 0) {
            selected = 0;
        }
        float density = getResources().getDisplayMetrics().density;
        int pad = (int) (24 * density);
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setPadding(pad, (int) (8 * density), pad, 0);
        TextView question = new TextView(this);
        question.setText(R.string.rule_mark_what);
        question.setTextSize(15);
        question.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        ViewCompat.setAccessibilityHeading(question, true);
        box.addView(question);
        final android.widget.RadioGroup group = new android.widget.RadioGroup(this);
        group.setOrientation(android.widget.RadioGroup.VERTICAL);
        for (int i = 0; i < options[1].length; i++) {
            com.google.android.material.radiobutton.MaterialRadioButton radio =
                    new com.google.android.material.radiobutton.MaterialRadioButton(this);
            radio.setId(View.generateViewId());
            radio.setText(options[1][i]);
            radio.setTag(options[0][i]);
            radio.setMinHeight((int) (48 * density));
            group.addView(radio);
            if (i == selected) {
                radio.setChecked(true);
            }
        }
        box.addView(group);
        final com.google.android.material.button.MaterialButton lengthButton =
                new com.google.android.material.button.MaterialButton(this, null,
                        com.google.android.material.R.attr.materialButtonOutlinedStyle);
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (8 * density);
        box.addView(lengthButton, lp);
        final Runnable update = () -> {
            PronunciationRules.Values now = PronunciationRules.values(prefs);
            boolean pauses = !PronunciationRules.MODE_CONNECT.equals(now.str(mode.key));
            lengthButton.setVisibility(pauses ? View.VISIBLE : View.GONE);
            lengthButton.setText(getString(R.string.rule_pause_length) + ": " + currentLabel(length, now));
        };
        update.run();
        group.setOnCheckedChangeListener((g, checkedId) -> {
            View radio = g.findViewById(checkedId);
            if (radio == null || !(radio.getTag() instanceof String)) {
                return;
            }
            prefs.edit().putString(mode.key, (String) radio.getTag()).apply();
            changed();
            update.run();
        });
        lengthButton.setOnClickListener(v -> showChoices(length, update));
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(box);
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(mark.titleRes))
                .setView(scroll)
                .setPositiveButton(R.string.ok, null)
                .show();
    }

    /** Asks for a pause length in milliseconds and stores it when it is a whole number in range. */
    private void askCustomLength(final PronunciationRules.Rule rule, int current, final Runnable after) {
        NamedField field = new NamedField(this, rule.title.get(this) + getString(R.string.voice_label_separator)
                + getString(R.string.rule_custom_hint, PronunciationRules.CUSTOM_MS_MIN, PronunciationRules.CUSTOM_MS_MAX));
        final android.widget.EditText input = field.input;
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        if (current > 0) {
            input.setText(String.valueOf(current));
            input.setSelection(input.getText().length());
        }
        final androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setView(field.view)
                .setPositiveButton(R.string.dict_save, null)
                .setNegativeButton(R.string.dict_cancel, null)
                .create();
        dialog.show();
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            int ms = PronunciationRules.parseCustomMs(input.getText().toString());
            if (ms < 0) {
                android.widget.Toast.makeText(this, getString(R.string.rule_custom_invalid,
                        PronunciationRules.CUSTOM_MS_MIN, PronunciationRules.CUSTOM_MS_MAX), android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            prefs.edit().putString(rule.key, String.valueOf(ms)).apply();
            changed();
            if (after != null) {
                after.run();
            }
            dialog.dismiss();
        });
    }

    /** A rule changed: the screen, the reading and the speech service follow. */
    private void changed() {
        refresh();
        PronunciationRules.reload(this);
        try {
            LocalBroadcastManager.getInstance(this).sendBroadcast(new Intent(RHVoiceService.ACTION_CONFIG_CHANGE));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        if (section != null) {
            return false;                                   // "more options" belongs to the main screen
        }
        getMenuInflater().inflate(R.menu.pronunciation_rules_options, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_rules_export) {
            exportRules();
            return true;
        }
        if (id == R.id.action_rules_import) {
            openImportPicker();
            return true;
        }
        if (id == R.id.action_rules_reset) {
            confirmReset();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void exportRules() {
        try {
            File dir = new File(getFilesDir(), "Rules");
            if (!dir.isDirectory() && !dir.mkdirs()) {
                throw new java.io.IOException("Cannot create " + dir);
            }
            File file = new File(dir, "fasih-pronunciation-rules.json");
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(PronunciationRules.export(this).getBytes(StandardCharsets.UTF_8));
            }
            Uri uri = FileProvider.getUriForFile(this, getApplicationContext().getPackageName() + ".fileprovider", file);
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("application/json");
            share.putExtra(Intent.EXTRA_STREAM, uri);
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(share, getString(R.string.rules_export)));
        } catch (Exception e) {
            Log.e(TAG, "Export failed", e);
            Toast.makeText(this, R.string.rules_export_fail, Toast.LENGTH_LONG).show();
        }
    }

    private void openImportPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "application/octet-stream", "text/plain"});
        try {
            importLauncher.launch(intent);
        } catch (Exception e) {
            Log.e(TAG, "Cannot open file picker", e);
        }
    }

    /** The file is read on a worker thread: a cloud provider may first download it. */
    private void importFrom(final Uri uri) {
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            String text = null;
            try (InputStream in = app.getContentResolver().openInputStream(uri)) {
                if (in == null) {
                    throw new java.io.IOException("No stream");
                }
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int read;
                while ((read = in.read(chunk)) > 0) {
                    buffer.write(chunk, 0, read);
                    if (buffer.size() > MAX_IMPORT_BYTES) {
                        throw new java.io.IOException("File too large");
                    }
                }
                text = new String(buffer.toByteArray(), StandardCharsets.UTF_8);
            } catch (Exception e) {
                Log.e(TAG, "Import failed", e);
            }
            final String json = text;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> importText(json));
        }, "fasih-rules-import").start();
    }

    private void importText(String json) {
        if (json == null || PronunciationRules.importRules(this, json) < 0) {
            Toast.makeText(getApplicationContext(), R.string.rules_import_fail, Toast.LENGTH_LONG).show();
            return;
        }
        changed();
        Toast.makeText(getApplicationContext(), R.string.rules_import_done, Toast.LENGTH_SHORT).show();
    }

    private void confirmReset() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.rules_reset)
                .setMessage(R.string.rules_reset_confirm)
                .setPositiveButton(R.string.rules_reset_action, (dialog, which) -> {
                    PronunciationRules.restoreDefaults(this);
                    changed();
                    Toast.makeText(this, R.string.rules_reset_done, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.dict_cancel, null)
                .show();
    }
}
