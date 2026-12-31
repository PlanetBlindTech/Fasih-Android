package org.pbt.fasih;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * What a Phonon voice's file does not say, asked of the person: its name, whether it is a man's or a woman's, and the
 * languages it is to speak. For a file just opened, and to change it later. The main button works once all three are there;
 * "Listen to a sample" once a chosen language's package is on the phone.
 */
public class AddedVoiceActivity extends AppCompatActivity {
    private static final String EXTRA_FILE = "file";
    private static final String EXTRA_KEY = "key";
    private static final String FILE_PREFIX = "added_voice_";

    private final Handler main = new Handler(Looper.getMainLooper());
    /** Codes of {@link PhononCatalog#PACKS}, in its order. */
    private final List<String> chosen = new ArrayList<>();
    /** What listening found out already: kept with the voice when it is added. */
    private final Map<String, AddedVoices.Trial> trials = new HashMap<>();
    private EditText nameField;
    private RadioGroup gender;
    private MaterialButton languages;
    private MaterialButton listen;
    private MaterialButton done;
    private AddedVoices.Voice voice;
    private float[] frames;
    private MediaPlayer player;
    private AtomicBoolean preparing;
    private boolean saving;

    /** The screen for a voice just read from a file; null when it cannot be kept for it. */
    static Intent forFile(Context context, float[] frames) {
        try {
            File dir = context.getCacheDir();
            File[] old = dir.listFiles();
            for (int i = 0; old != null && i < old.length; i++) {
                if (old[i].getName().startsWith(FILE_PREFIX)) {
                    old[i].delete();
                }
            }
            File file = new File(dir, FILE_PREFIX + AddedVoices.keyOf(frames));
            AddedVoices.write(file, frames);
            return new Intent(context, AddedVoiceActivity.class).putExtra(EXTRA_FILE, file.getAbsolutePath());
        } catch (Throwable t) {
            return null;
        }
    }

    static Intent forVoice(Context context, AddedVoices.Voice voice) {
        return new Intent(context, AddedVoiceActivity.class).putExtra(EXTRA_KEY, voice.key);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            String key = getIntent().getStringExtra(EXTRA_KEY);
            voice = key == null ? null : AddedVoices.get(key);
            frames = voice != null ? AddedVoices.frames(this, key)
                    : AddedVoices.read(new FileInputStream(new File(getIntent().getStringExtra(EXTRA_FILE))));
        } catch (Throwable t) {
            finish();                       // the voice was deleted, or the phone cleared the cache, since this screen was opened
            return;
        }
        setContentView(R.layout.activity_added_voice);
        MaterialToolbar toolbar = findViewById(R.id.av_toolbar);
        int title = voice != null ? R.string.added_voice_edit : R.string.added_voice_title;
        toolbar.setTitle(title);
        setSupportActionBar(toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        PlayButtonHelper.forceToolbarWhiteTitle(toolbar);
        setTitle(title);

        nameField = findViewById(R.id.av_name);
        nameField.setFilters(new InputFilter[]{new InputFilter.LengthFilter(AddedVoices.MOST_NAME)});
        gender = findViewById(R.id.av_gender);
        listen = findViewById(R.id.av_listen);
        done = findViewById(R.id.av_done);
        done.setText(voice != null ? R.string.dict_save : R.string.added_voice_add);
        findViewById(R.id.av_cancel).setOnClickListener(v -> finish());
        ViewCompat.setAccessibilityHeading(findViewById(R.id.av_gender_title), true);
        languages = findViewById(R.id.av_languages);
        languages.setOnClickListener(v -> chooseLanguages());
        KeyboardInsetsHelper.keepAboveKeyboard(findViewById(R.id.av_root));

        if (state != null) {
            nameField.setText(state.getString("name", ""));
            gender.check(state.getInt("gender", -1));
            ArrayList<String> before = state.getStringArrayList("languages");
            if (before != null) {
                chosen.addAll(before);
            }
        } else if (voice != null) {
            nameField.setText(voice.name);
            nameField.setSelection(nameField.length());
            gender.check(voice.female ? R.id.av_female : R.id.av_male);
            chosen.addAll(voice.languages);
        }

        nameField.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                refresh();
            }
        });
        gender.setOnCheckedChangeListener((group, id) -> refresh());
        listen.setOnClickListener(v -> onListen());
        done.setOnClickListener(v -> save());
        refresh();
    }

    /** The languages to tick, those on the phone first: with them the voice speaks at once. "Done" is always in sight below the list. */
    private void chooseLanguages() {
        final List<String> codes = new ArrayList<>();
        List<String> others = new ArrayList<>();
        for (String code : NeuralPackage.languagesForAdded()) {
            (isHere(code) ? codes : others).add(code);
        }
        codes.addAll(others);
        CharSequence[] names = new CharSequence[codes.size()];
        final boolean[] ticked = new boolean[names.length];
        for (int i = 0; i < names.length; i++) {
            String code = codes.get(i);
            names[i] = getString(R.string.voice_filter_join,
                    VoiceCatalog.getLocalizedLanguageName(this, PhononCatalog.PACKS.get(code).language),
                    getString(isHere(code) ? R.string.cadence_state_downloaded : R.string.cadence_state_not_downloaded));
            ticked[i] = chosen.contains(code);
        }
        final androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.added_voice_languages)
                .setMultiChoiceItems(names, ticked, (d, which, on) -> {
                    ticked[which] = on;
                    ((androidx.appcompat.app.AlertDialog) d).getButton(android.content.DialogInterface.BUTTON_POSITIVE).setEnabled(any(ticked));
                })
                .setPositiveButton(R.string.added_voice_done, (d, w) -> {
                    chosen.clear();
                    // in the catalogue's order, whichever was ticked first
                    for (String code : NeuralPackage.languagesForAdded()) {
                        if (ticked[codes.indexOf(code)]) {
                            chosen.add(code);
                        }
                    }
                    stopSample();
                    refresh();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setEnabled(any(ticked));
    }

    private static boolean any(boolean[] ticked) {
        for (boolean t : ticked) {
            if (t) {
                return true;
            }
        }
        return false;
    }

    private boolean isHere(String code) {
        return NeuralPackage.isInstalled(this, NeuralPackage.phononPack(code));
    }

    /** The chosen language the sample is spoken in, or null while none of them can be spoken yet. */
    private String sampleLanguage() {
        for (String code : chosen) {
            if (isHere(code)) {
                return code;
            }
        }
        return null;
    }

    private void refresh() {
        done.setEnabled(!saving && !AddedVoices.cleanName(nameField.getText().toString()).isEmpty()
                && gender.getCheckedRadioButtonId() != -1 && !chosen.isEmpty());
        String title = getString(R.string.added_voice_languages);
        languages.setText(chosen.isEmpty() ? title : title + ": " + AddedVoices.languageNames(this, chosen));
        listen.setEnabled(preparing != null || player != null || sampleLanguage() != null);
        listen.setText(preparing != null ? R.string.added_voice_preparing : player != null ? R.string.voice_action_stop_sample
                : R.string.voice_action_listen_sample);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (done != null) {
            refresh();                      // a package may have come, or gone, meanwhile
        }
    }

    @Override
    protected void onPause() {
        stopSample();
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (done != null) {
            out.putString("name", nameField.getText().toString());
            out.putInt("gender", gender.getCheckedRadioButtonId());
            out.putStringArrayList("languages", new ArrayList<>(chosen));
        }
    }

    // The sample

    private void onListen() {
        if (preparing != null || player != null) {
            stopSample();
            refresh();
            return;
        }
        final String code = sampleLanguage();
        if (code == null) {
            return;
        }
        if (trials.containsKey(code)) {
            play(trials.get(code));
            return;
        }
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        preparing = cancelled;
        refresh();
        listen.announceForAccessibility(getString(R.string.added_voice_preparing));
        final Context app = getApplicationContext();
        new Thread(() -> {
            AddedVoices.Trial found = null;
            int text = R.string.added_voice_no_sample;
            try {
                found = AddedVoices.tryOut(app, code, frames, cancelled);
            } catch (AddedVoices.NoConnection e) {
                text = R.string.voice_internet_required;
            } catch (Throwable t) {
                android.util.Log.w("AddedVoices", "No sample", t);
            }
            final int problem = text;
            final AddedVoices.Trial trial = found;
            main.post(() -> {
                if (trial != null) {
                    trials.put(code, trial);
                }
                if (cancelled.get() || isFinishing() || isDestroyed()) {
                    return;
                }
                preparing = null;
                if (trial == null) {
                    refresh();
                    Toast.makeText(app, problem, Toast.LENGTH_LONG).show();
                } else {
                    play(trial);
                }
            });
        }, "Fasih-Added-Sample").start();
    }

    private void play(AddedVoices.Trial trial) {
        try {
            File file = new File(getCacheDir(), FILE_PREFIX + "sample");
            AddedVoices.writeSample(file, trial.sound);
            player = start(file, this::sampleEnded);
        } catch (Throwable t) {
            stopSample();
            Toast.makeText(getApplicationContext(), R.string.added_voice_no_sample, Toast.LENGTH_LONG).show();
        }
        refresh();
    }

    private void sampleEnded() {
        stopSample();
        if (!isFinishing() && !isDestroyed()) {
            refresh();
        }
    }

    private void stopSample() {
        if (preparing != null) {
            preparing.set(true);
            preparing = null;
        }
        stop(player);
        player = null;
    }

    /** Plays a sound file; {@code ended} runs when it is over or cannot go on. */
    static MediaPlayer start(File file, final Runnable ended) throws java.io.IOException {
        MediaPlayer mp = new MediaPlayer();
        try {
            mp.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            mp.setOnCompletionListener(p -> ended.run());
            mp.setOnErrorListener((p, what, extra) -> {
                ended.run();
                return true;
            });
            mp.setDataSource(file.getAbsolutePath());
            mp.prepare();
            mp.start();
            return mp;
        } catch (java.io.IOException | RuntimeException e) {
            mp.release();
            throw e;
        }
    }

    static void stop(MediaPlayer mp) {
        if (mp != null) {
            try {
                mp.setOnCompletionListener(null);
                mp.setOnErrorListener(null);
                mp.release();
            } catch (Throwable ignored) {
            }
        }
    }

    // Keeping it

    private void save() {
        final String name = nameField.getText().toString();
        final boolean female = gender.getCheckedRadioButtonId() == R.id.av_female;
        final List<String> languages = new ArrayList<>(chosen);
        final Context app = getApplicationContext();
        final Map<String, AddedVoices.Trial> found = new HashMap<>(trials);
        saving = true;
        stopSample();
        refresh();
        new Thread(() -> {
            AddedVoices.Voice kept = null;
            int problem = 0;
            try {
                if (voice != null) {
                    AddedVoices.change(app, voice.key, name, female, languages);
                    kept = AddedVoices.get(voice.key);
                } else {
                    kept = AddedVoices.add(app, frames, name, female, languages);
                }
                AddedVoices.complete(app, kept);        // so it is in the lists when it is said to be added
                for (Map.Entry<String, AddedVoices.Trial> e : found.entrySet()) {
                    AddedVoices.keep(app, kept.key, e.getKey(), e.getValue());
                }
            } catch (Throwable t) {
                android.util.Log.w("AddedVoices", "Not kept", t);
                problem = VoicePackHelper.usableSpace(app.getFilesDir()) < 4L << 20 ? R.string.voice_pack_no_space : R.string.voice_pack_failed;
            }
            final AddedVoices.Voice result = problem == 0 ? kept : null;
            final int text = problem;
            main.post(() -> {
                saving = false;
                if (result == null) {
                    Toast.makeText(app, text, Toast.LENGTH_LONG).show();
                    if (!isFinishing() && !isDestroyed()) {
                        refresh();
                    }
                    return;
                }
                if (voice == null) {
                    Toast.makeText(app, app.getString(R.string.added_voice_added, result.name), Toast.LENGTH_LONG).show();
                }
                if (AddedVoices.waits(app, result) && VoiceCatalog.isNetworkAvailable(app)) {
                    Toast.makeText(app, app.getString(R.string.added_voice_connect, result.name), Toast.LENGTH_LONG).show();
                }
                if (!isFinishing() && !isDestroyed()) {
                    offerPackages(this, result, () -> {
                        if (voice == null) {
                            openMain(this);         // as after the import of any voice
                        }
                        finish();
                    });
                }
            });
        }, "Fasih-Added-Save").start();
    }

    /**
     * When the voice lacks the package of a language it is to speak: offers to download it. {@code after} runs in the end,
     * whatever the answer; the page of the download, if it was wanted, then opens over whatever {@code after} opened.
     */
    static void offerPackages(final Activity activity, AddedVoices.Voice voice, final Runnable after) {
        final List<VoicePackage> packages = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (String code : voice.missing(activity)) {
            VoicePackage p = VoicePackage.of(NeuralPackage.id(NeuralPackage.phononPack(code)));
            if (p != null && !p.isDownloading()) {
                packages.add(p);
                names.add(p.fullName(activity));
            }
        }
        if (AddedVoices.waits(activity, voice)) {
            AddedVoices.settle(activity);
            if (!VoiceCatalog.isNetworkAvailable(activity)) {
                Toast.makeText(activity.getApplicationContext(), activity.getString(R.string.added_voice_connect, voice.name), Toast.LENGTH_LONG).show();
            }
        }
        if (packages.isEmpty() || !VoicePackUi.alive(activity)) {
            after.run();
            return;
        }
        final boolean[] wanted = {false};
        new MaterialAlertDialogBuilder(activity)
                .setMessage(activity.getString(R.string.added_voice_need_package,
                        TextUtils.join(activity.getString(R.string.voice_label_separator), names)))
                .setPositiveButton(R.string.cadence_download, (d, w) -> {
                    if (!VoiceCatalog.isNetworkAvailable(activity)) {
                        Toast.makeText(activity.getApplicationContext(), R.string.voice_internet_required, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    for (VoicePackage p : packages) {
                        p.download(activity.getApplicationContext());
                        if (p != packages.get(0)) {         // the first one's page opens
                            PackageDownloadService.sendToBackground(activity, p);
                        }
                    }
                    wanted[0] = true;
                })
                .setNegativeButton(R.string.added_voice_later, null)
                .setOnDismissListener(d -> {
                    after.run();
                    if (wanted[0]) {
                        // its page shows how far the download is, and can cancel it
                        activity.startActivity(VoicePackageActivity.intent(activity, packages.get(0)));
                    }
                })
                .show();
    }

    /** Fasih's main screen, where an import ends. */
    static void openMain(Activity activity) {
        try {
            activity.startActivity(new Intent(activity, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        stopSample();
        if (isFinishing() && voice == null) {
            String file = getIntent().getStringExtra(EXTRA_FILE);
            if (file != null) {
                new File(file).delete();
            }
            new File(getCacheDir(), FILE_PREFIX + "sample").delete();
        }
        super.onDestroy();
    }
}
