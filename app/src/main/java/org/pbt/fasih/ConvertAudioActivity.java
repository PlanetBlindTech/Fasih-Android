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
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Convert text to audio: pasted text, or an imported book or document, read by Fasih and made into a
 * WAV, M4A or (Android 10 and later) Opus file. The conversion runs in {@link BackgroundJobService}; when it is
 * done, "Conversion complete" ({@link ConvertResultActivity}) plays, saves or shares the file, which is kept until
 * the next conversion or until this page is left. "Convert with independent settings" reads with the voices and settings chosen here, without changing
 * the app's own.
 */
public class ConvertAudioActivity extends AppCompatActivity implements BackgroundJobService.Listener {
    /** Convert pages that exist now (main thread only): an old one can still be closing when a new one opens. */
    private static int livePages;
    private static final int BOX_LIMIT = 20000;
    /** The format last chosen (MP3 until one is chosen). */
    private static final String PREF_FORMAT = "convert_audio_format";
    private static final String PREF_BATTERY_ASKED = "convert_battery_asked";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private EditText input;
    private View inputLayout;
    private View fileRow;
    private TextView fileLabel;
    private MaterialButton convertButton;
    private String fileText;
    private String[] formats;
    private int format;
    private ConvertSettings settings;
    private boolean reading;
    private AlertDialog progressDialog;
    private ProgressBar progressBar;
    private TextView progressText;

    private final ActivityResultLauncher<Intent> openFile = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), r -> {
                if (r.getResultCode() == RESULT_OK && r.getData() != null && r.getData().getData() != null) {
                    readFile(r.getData().getData());
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        livePages++;
        setContentView(R.layout.activity_convert_audio);
        MaterialToolbar toolbar = findViewById(R.id.settings_toolbar);
        if (toolbar != null) {
            setSupportActionBar(toolbar);
            toolbar.setNavigationOnClickListener(v -> finish());
        }
        setTitle(R.string.convert_title);
        input = findViewById(R.id.convert_input);
        inputLayout = findViewById(R.id.convert_input_layout);
        fileRow = findViewById(R.id.layout_convert_file);
        fileLabel = findViewById(R.id.tv_convert_file);
        convertButton = findViewById(R.id.btn_convert);
        findViewById(R.id.btn_convert_open).setOnClickListener(v -> pickFile());
        findViewById(R.id.btn_convert_remove_file).setOnClickListener(v -> {
            removeFile();
            showState();
        });
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence t, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence t, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(android.text.Editable e) {
                boolean has = !text().isEmpty();
                if (BackgroundJobService.running(BackgroundJobService.KIND_CONVERT) == null && !reading
                        && convertButton.isEnabled() != has) {
                    convertButton.setEnabled(has);
                }
            }
        });
        convertButton.setOnClickListener(v -> {
            if (BackgroundJobService.running(BackgroundJobService.KIND_CONVERT) != null) {
                showProgress();
            } else {
                convert();
            }
        });

        List<String> f = new ArrayList<>();
        if (AudioFileWriter.mp3Available()) {
            f.add(AudioFileWriter.MP3);
        }
        f.add(AudioFileWriter.M4A);
        f.add(AudioFileWriter.WAV);
        if (AudioFileWriter.opusAvailable()) {
            f.add(AudioFileWriter.OPUS);
        }
        formats = f.toArray(new String[0]);
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        format = Math.max(0, f.indexOf(prefs.getString(PREF_FORMAT, AudioFileWriter.MP3)));
        bindFormat();
        bindPauses();
        bindSettings();
        // The keyboard must not hide the options: the page scrolls above it.
        KeyboardInsetsHelper.keepAboveKeyboard(findViewById(R.id.convert_root));
        LongTextState.restore(this, input, "convert", savedInstanceState);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        LongTextState.save(this, input, "convert", outState);
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        BackgroundJobService.addListener(this);
        showState();
        // While the page was away its progress window was not told of the progress: bring it up to date now
        // (or close it, if the conversion ended meanwhile).
        BackgroundJobService.Job job = BackgroundJobService.running(BackgroundJobService.KIND_CONVERT);
        if (job != null) {
            onJobChanged(job);
        } else {
            dismissProgress();
        }
    }

    @Override
    protected void onStop() {
        BackgroundJobService.Job job = BackgroundJobService.running(BackgroundJobService.KIND_CONVERT);
        if (job != null) {
            // Left while converting: it goes on, and a notification tells when it is done.
            job.background = true;
        }
        BackgroundJobService.removeListener(this);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        dismissProgress();
        worker.shutdownNow();
        livePages--;
        if (isFinishing() && livePages <= 0 && !ConvertResultActivity.isOpen()
                && BackgroundJobService.running(BackgroundJobService.KIND_CONVERT) == null
                && !PreferenceManager.getDefaultSharedPreferences(this)
                .getBoolean(ConvertResultActivity.PREF_UNSEEN, false)) {
            // Leaving the page drops the converted file (it was played, saved or shared by now). Android may call this
            // seconds after the page was left: a file converted meanwhile and not shown yet, or one that a newer page
            // or the result page is showing, is kept.
            clearResult();
        }
        super.onDestroy();
    }

    private void bindFormat() {
        String[] labels = new String[formats.length];
        for (int i = 0; i < formats.length; i++) {
            labels[i] = AudioFileWriter.MP3.equals(formats[i]) ? "MP3" : AudioFileWriter.M4A.equals(formats[i]) ? "M4A"
                    : AudioFileWriter.OPUS.equals(formats[i]) ? "Opus" : "WAV";
        }
        PickerButton.bind(this, findViewById(R.id.btn_convert_format), findViewById(R.id.tv_convert_format_label),
                findViewById(R.id.tv_convert_format_value), R.string.convert_format_title, labels, format, i -> {
                    format = i;
                    PreferenceManager.getDefaultSharedPreferences(this).edit().putString(PREF_FORMAT, formats[i]).apply();
                    bindFormat();
                });
    }

    /** The silence between sentences and between paragraphs (kept for the next conversion). */
    private void bindPauses() {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        final String[] labels = new String[AudioConverter.PAUSE_CHOICES.length];
        for (int i = 0; i < labels.length; i++) {
            int ms = AudioConverter.PAUSE_CHOICES[i];
            labels[i] = ms == AudioConverter.VOICE_PAUSE ? getString(R.string.convert_pause_voice)
                    : getString(R.string.convert_pause_ms, ms);
        }
        int sentence = indexOfPause(AudioConverter.validPause(
                prefs.getInt(AudioConverter.PREF_SENTENCE_PAUSE, AudioConverter.DEFAULT_SENTENCE_PAUSE)));
        int paragraph = indexOfPause(AudioConverter.validPause(
                prefs.getInt(AudioConverter.PREF_PARAGRAPH_PAUSE, AudioConverter.DEFAULT_PARAGRAPH_PAUSE)));
        PickerButton.bind(this, findViewById(R.id.btn_convert_sentence_pause), findViewById(R.id.tv_convert_sentence_pause_label),
                findViewById(R.id.tv_convert_sentence_pause_value), R.string.convert_sentence_pause, labels, sentence, i -> {
                    prefs.edit().putInt(AudioConverter.PREF_SENTENCE_PAUSE, AudioConverter.PAUSE_CHOICES[i]).apply();
                    bindPauses();
                });
        PickerButton.bind(this, findViewById(R.id.btn_convert_paragraph_pause), findViewById(R.id.tv_convert_paragraph_pause_label),
                findViewById(R.id.tv_convert_paragraph_pause_value), R.string.convert_paragraph_pause, labels, paragraph, i -> {
                    prefs.edit().putInt(AudioConverter.PREF_PARAGRAPH_PAUSE, AudioConverter.PAUSE_CHOICES[i]).apply();
                    bindPauses();
                });
    }

    private static int indexOfPause(int ms) {
        for (int i = 0; i < AudioConverter.PAUSE_CHOICES.length; i++) {
            if (AudioConverter.PAUSE_CHOICES[i] == ms) {
                return i;
            }
        }
        return 0;
    }

    /** "Convert with independent settings": the box, and the settings shown under it while it is ticked. */
    private void bindSettings() {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        settings = ConvertSettings.load(this);
        CompoundButton box = findViewById(R.id.cb_convert_independent);
        View panel = findViewById(R.id.layout_cv_settings);
        box.setChecked(prefs.getBoolean(ConvertSettings.PREF_ON, false));
        panel.setVisibility(box.isChecked() ? View.VISIBLE : View.GONE);
        box.setOnCheckedChangeListener((b, checked) -> {
            prefs.edit().putBoolean(ConvertSettings.PREF_ON, checked).apply();
            panel.setVisibility(checked ? View.VISIBLE : View.GONE);
        });
        AssetExtractor.whenReady(this, () -> VoiceSelectorHelper.bindConvertPickers(this, settings));
        VoiceSelectorHelper.bindConvertPickers(this, settings);
        bindSlider(R.id.seek_cv_speed, settings.rate, v -> settings.rate = v);
        CompoundButton boost = findViewById(R.id.switch_cv_rate_boost);
        boost.setChecked(settings.rateBoost);
        boost.setOnCheckedChangeListener((b, checked) -> {
            settings.rateBoost = checked;
            settings.save(this);
        });
        bindSlider(R.id.seek_cv_pitch, settings.pitch, v -> settings.pitch = v);
        bindSlider(R.id.seek_cv_volume, settings.volume, v -> settings.volume = v);
        bindSlider(R.id.seek_cv_high_pass, settings.highPass, v -> settings.highPass = v);
        CompoundButton use48 = findViewById(R.id.switch_cv_48khz);
        use48.setChecked(settings.use48k);
        use48.setOnCheckedChangeListener((b, checked) -> {
            settings.use48k = checked;
            settings.save(this);
        });
    }

    private interface IntSetter {
        void set(int value);
    }

    private void bindSlider(int id, int value, IntSetter setter) {
        SeekBar bar = findViewById(id);
        bar.setProgress(value);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int v, boolean fromUser) {
                if (fromUser) {
                    setter.set(v);
                    settings.save(ConvertAudioActivity.this);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
    }

    private void pickFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            openFile.launch(intent);
        } catch (Throwable t) {
            Toast.makeText(this, R.string.convert_file_error, Toast.LENGTH_LONG).show();
        }
    }

    private void readFile(Uri uri) {
        final Context app = getApplicationContext();
        reading = true;
        showState();
        worker.execute(() -> {
            String name = displayName(app, uri);
            String text = null;
            try {
                text = BookTextReader.read(app, uri, name);
            } catch (Throwable t) {
                android.util.Log.w("Fasih.ConvertAudioActivity", "The file could not be read", t);
            }
            final String loaded = text;
            main.post(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                reading = false;
                showState();
                if (loaded == null) {
                    Toast.makeText(this, R.string.convert_file_error, Toast.LENGTH_LONG).show();
                } else if (loaded.length() <= BOX_LIMIT) {
                    removeFile();
                    input.setText(loaded);
                    input.setSelection(0);
                    input.requestFocus();
                } else {
                    fileText = loaded;
                    fileLabel.setText(getString(R.string.convert_file_label, name));
                    fileRow.setVisibility(View.VISIBLE);
                    inputLayout.setVisibility(View.GONE);
                    showState();
                    fileLabel.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED);
                }
            });
        });
    }

    private void removeFile() {
        fileText = null;
        fileRow.setVisibility(View.GONE);
        inputLayout.setVisibility(View.VISIBLE);
    }

    private static String displayName(Context context, Uri uri) {
        try (Cursor c = context.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) {
                return c.getString(0).trim();
            }
        } catch (Throwable ignored) {
        }
        String last = uri.getLastPathSegment();
        return last != null ? last : "";
    }

    private String text() {
        String t = fileText != null ? fileText : input.getText().toString();
        return t == null ? "" : t.trim();
    }

    private void convert() {
        final String text = text();
        if (text.isEmpty()) {
            Toast.makeText(this, R.string.convert_empty, Toast.LENGTH_LONG).show();
            return;
        }
        clearResult();
        final String ext = formats[format];
        final Context app = getApplicationContext();
        final File out = new File(AudioConverter.folder(app), AudioConverter.nameFor(app, text) + "." + ext);
        CompoundButton box = findViewById(R.id.cb_convert_independent);
        final ConvertSettings own = box.isChecked() ? settings : null;
        BackgroundJobService.Job job = new BackgroundJobService.Job(BackgroundJobService.KIND_CONVERT,
                getString(R.string.convert_busy), out.getName(), ConvertAudioActivity.class,
                getString(R.string.convert_finished), getString(R.string.convert_failed), j -> {
            boolean ok;
            try {
                ok = AudioConverter.run(app, text, ext, own, out, j);
            } catch (Throwable t) {
                if (!j.isCancelled()) {
                    // What went wrong goes to the error report (copied for the user to send).
                    CrashReporter.captureError(app, "AudioConverter (" + ext + ", " + text.length() + " characters)", t);
                }
                ok = false;
            }
            if (ok) {
                PreferenceManager.getDefaultSharedPreferences(app).edit()
                        .putString(ConvertResultActivity.PREF_RESULT, out.getAbsolutePath())
                        .putBoolean(ConvertResultActivity.PREF_UNSEEN, true).commit();
            }
            return ok;
        });
        if (!BackgroundJobService.start(this, job)) {
            Toast.makeText(this, R.string.convert_failed, Toast.LENGTH_LONG).show();
            return;
        }
        showState();
        showProgress();
    }

    /** The page as things stand: reading a file, converting (with its progress), or a converted file ready. */
    private void showState() {
        BackgroundJobService.Job job = BackgroundJobService.running(BackgroundJobService.KIND_CONVERT);
        boolean busy = job != null || reading;
        findViewById(R.id.btn_convert_open).setEnabled(!busy);
        findViewById(R.id.btn_convert_format).setEnabled(!busy);
        findViewById(R.id.btn_convert_sentence_pause).setEnabled(!busy);
        findViewById(R.id.btn_convert_paragraph_pause).setEnabled(!busy);
        findViewById(R.id.cb_convert_independent).setEnabled(!busy);
        input.setEnabled(!busy);
        // Nothing to convert: the button cannot be pressed (while converting it shows the progress).
        convertButton.setEnabled(!reading && (job != null || !text().isEmpty()));
        if (job != null) {
            convertButton.setText(getString(R.string.convert_busy) + " "
                    + getString(R.string.voice_networks_percent, job.percent));
        } else {
            convertButton.setText(R.string.convert_action);
        }
        if (job == null && !reading && PreferenceManager.getDefaultSharedPreferences(this)
                .getBoolean(ConvertResultActivity.PREF_UNSEEN, false) && ConvertResultActivity.current(this) != null) {
            // A conversion just ended (here, while the page was away, or from its notification): show its file.
            PreferenceManager.getDefaultSharedPreferences(this).edit()
                    .putBoolean(ConvertResultActivity.PREF_UNSEEN, false).apply();
            startActivity(new Intent(this, ConvertResultActivity.class));
        }
    }

    private void showProgress() {
        BackgroundJobService.Job job = BackgroundJobService.running(BackgroundJobService.KIND_CONVERT);
        if (job == null || progressDialog != null) {
            return;
        }
        View content = getLayoutInflater().inflate(R.layout.dialog_voice_network_learning, null);
        content.findViewById(R.id.vnl_message).setVisibility(View.GONE);
        progressBar = content.findViewById(R.id.vnl_progress);
        progressText = content.findViewById(R.id.vnl_percent);
        progressBar.setProgress(job.percent);
        progressText.setText(getString(R.string.voice_networks_percent, job.percent));
        progressDialog = new AlertDialog.Builder(this)
                .setTitle(R.string.convert_busy)
                .setView(content)
                .setCancelable(false)
                .setPositiveButton(R.string.convert_in_background, (d, w) -> {
                    job.background = true;
                    dismissProgress();
                    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
                    if (!BatteryOptimizationHelper.isIgnoring(this) && !prefs.getBoolean(PREF_BATTERY_ASKED, false)) {
                        // Once: Android slows an app in the background less when its battery use is not restricted.
                        prefs.edit().putBoolean(PREF_BATTERY_ASKED, true).apply();
                        BatteryOptimizationHelper.request(this);
                    } else {
                        BackgroundJobService.askForNotifications(this);
                    }
                })
                .setNegativeButton(R.string.cancel, (d, w) -> {
                    job.cancel();
                    dismissProgress();
                })
                .show();
    }

    private void dismissProgress() {
        if (progressDialog != null) {
            try {
                progressDialog.dismiss();
            } catch (Throwable ignored) {
            }
            progressDialog = null;
        }
        progressBar = null;
        progressText = null;
    }

    @Override
    public void onJobChanged(BackgroundJobService.Job job) {
        if (!BackgroundJobService.KIND_CONVERT.equals(job.kind) || isFinishing() || isDestroyed()) {
            return;
        }
        if (job.finished) {
            dismissProgress();
            showState();
            if (!job.ok && !job.isCancelled()) {
                Toast.makeText(this, R.string.convert_failed, Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (progressBar != null) {
            progressBar.setProgress(job.percent);
            progressText.setText(getString(R.string.voice_networks_percent, job.percent));
        }
        if (!job.isCancelled()) {
            convertButton.setText(getString(R.string.convert_busy) + " "
                    + getString(R.string.voice_networks_percent, job.percent));
        }
    }

    /** Drops the converted file: a new conversion is starting, or the page is left. */
    private void clearResult() {
        PreferenceManager.getDefaultSharedPreferences(this).edit()
                .remove(ConvertResultActivity.PREF_RESULT).remove(ConvertResultActivity.PREF_UNSEEN).apply();
        AudioConverter.deleteAll(AudioConverter.folder(getApplicationContext()));
        AudioConverter.deleteAll(new File(getCacheDir(), "converted"));     // where versions before 1.2 kept it
    }
}
