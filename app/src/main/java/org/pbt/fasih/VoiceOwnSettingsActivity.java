package org.pbt.fasih;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.View;
import android.widget.Button;

import androidx.appcompat.app.AppCompatActivity;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.google.android.material.appbar.MaterialToolbar;

import java.io.File;

/**
 * The settings of one voice ("independent settings for each voice"): the same settings as the
 * general screen, used only while this voice speaks, and a sample read with them.
 */
public class VoiceOwnSettingsActivity extends AppCompatActivity {
    private String voiceId;
    private String folderId;
    private String engineName;
    private String languageDir;
    private boolean arabic;

    private TextToSpeech tts;
    private boolean ttsReady;
    private boolean pendingSample;
    private String currentUtterance;
    private int utteranceCounter;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        voiceId = intent != null ? intent.getStringExtra(VoiceSettings.EXTRA_VOICE) : null;
        if (voiceId == null) {
            finish();
            return;
        }
        folderId = intent.getStringExtra(VoicesSettingsActivity.EXTRA_VOICE_FOLDER);
        engineName = intent.getStringExtra(VoicesSettingsActivity.EXTRA_VOICE_ENGINE);
        languageDir = intent.getStringExtra(VoicesSettingsActivity.EXTRA_VOICE_LANGUAGE);
        arabic = intent.getBooleanExtra(VoicesSettingsActivity.EXTRA_VOICE_ARABIC, false);
        String title = intent.getStringExtra(VoicesSettingsActivity.EXTRA_VOICE_TITLE);

        setContentView(R.layout.activity_secondary_settings);
        // This screen is about one voice: its texts say "the voice", not "the voices".
        android.widget.TextView use48 = findViewById(R.id.switch_use_48khz);
        if (use48 != null) {
            use48.setText(R.string.use_48khz_title_voice);
        }
        android.widget.TextView highPass = findViewById(R.id.tv_high_pass_desc);
        if (highPass != null) {
            highPass.setText(R.string.high_pass_desc_voice);
        }
        MaterialToolbar toolbar = findViewById(R.id.settings_toolbar);
        if (toolbar != null) {
            setSupportActionBar(toolbar);
            toolbar.setTitle(title != null ? title : voiceId);
            // which voice it is, as the list said it: several packages have voices of one name
            toolbar.setSubtitle(intent.getStringExtra(VoicesSettingsActivity.EXTRA_VOICE_DETAILS));
            toolbar.setNavigationOnClickListener(v -> finish());
        }
        if (title != null) {
            setTitle(title);
        }
        // The screen shows and changes exactly what the voice uses.
        VoiceSettings.ensureOwn(this, voiceId);
        bind();
    }

    private String key(String name) {
        return VoiceSettings.key(voiceId, name);
    }

    private void bind() {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        Runnable changed = this::notifyChange;
        PunctuationLevelSetting.bind(this, key(VoiceSettings.PUNCTUATION), changed);
        SettingsBinder.bindSlider(this, R.id.seek_speed, prefs, key(VoiceSettings.RATE), 50, null, 0, changed);
        SettingsBinder.bindSlider(this, R.id.seek_pitch, prefs, key(VoiceSettings.PITCH), 50, null, 0, changed);
        SettingsBinder.bindSlider(this, R.id.seek_volume, prefs, key(VoiceSettings.VOLUME), 100, null, 0, changed);
        SettingsBinder.bindSlider(this, R.id.seek_high_pass, prefs, key(VoiceSettings.HIGH_PASS), 0, null, 0, changed);
        SettingsBinder.bindSwitch(this, R.id.switch_use_48khz, prefs, key(VoiceSettings.USE_48K), false, changed);
        SettingsBinder.bindSwitch(this, R.id.switch_boost_volume, prefs, key(VoiceSettings.BOOST), false, changed);
        SettingsBinder.bindSwitch(this, R.id.switch_rate_boost, prefs, key(VoiceSettings.RATE_BOOST), false, changed);
        SettingsBinder.bindScreenReaderControl(this, R.id.switch_sec_allow_screen_reader_rate_pitch, prefs,
                key(VoiceSettings.ALLOW_SR), changed);
        bindAdvancedCard();
        Button sample = findViewById(R.id.btn_listen_sample);
        if (sample != null) {
            sample.setVisibility(View.VISIBLE);
            sample.setOnClickListener(v -> toggleSample());
        }
        Button reset = findViewById(R.id.btn_voice_reset);
        if (reset != null) {
            reset.setVisibility(View.VISIBLE);
            reset.setOnClickListener(v -> confirmReset());
        }
    }

    /** "Restore default settings": asked first; this voice's settings only. */
    private void confirmReset() {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.rules_reset)
                .setMessage(R.string.voice_reset_confirm)
                .setPositiveButton(R.string.rules_reset_action, (dialog, which) -> {
                    stopSample();
                    VoiceSettings.restoreDefaults(this, voiceId, engineName != null ? engineName : folderId, voiceFolder());
                    bind();
                    notifyChange();
                    android.widget.Toast.makeText(this, R.string.voice_reset_done, android.widget.Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** "Advanced settings" for a compact voice whose quality can be changed. */
    private void bindAdvancedCard() {
        View card = findViewById(R.id.card_advanced_settings);
        if (card == null) {
            return;
        }
        final NeuralVoices.Spec neural = NeuralVoices.find(engineName != null ? engineName : folderId);
        if (neural != null) {
            card.setVisibility(View.VISIBLE);
            card.setOnClickListener(v -> startActivity(NeuralSettingsActivity.intentFor(this, neural)));
            return;
        }
        File folder = voiceFolder();
        if (PremiumSettingsActivity.isPremiumFolder(folder)) {
            // A Premium voice's own advanced settings
            card.setVisibility(View.VISIBLE);
            card.setOnClickListener(v -> startActivity(PremiumSettingsActivity.intentFor(this, folder)));
            return;
        }
        boolean compatible = folder != null && FasihQualityHelper.isCompatibleVoiceDir(folder);
        card.setVisibility(compatible ? View.VISIBLE : View.GONE);
        if (!compatible) {
            card.setOnClickListener(null);
            return;
        }
        final boolean repair = arabic && ConsonantRepairHelper.isCompatibleVoice(this,
                engineName != null ? engineName : folderId);
        card.setOnClickListener(v -> {
            Intent intent = new Intent(this, AdvancedSettingsActivity.class);
            intent.putExtra(VoiceSettings.EXTRA_VOICE, voiceId);
            intent.putExtra(FasihQualityHelper.EXTRA_SHOW_REPAIR, repair);
            startActivity(intent);
        });
    }

    private File voiceFolder() {
        File dataDir = VoiceCatalog.getDataDir(this);
        if (dataDir == null || folderId == null || languageDir == null) {
            return null;
        }
        return new File(new File(new File(dataDir, "voices"), languageDir), folderId);
    }

    private void notifyChange() {
        try {
            LocalBroadcastManager.getInstance(this).sendBroadcast(new Intent(RHVoiceService.ACTION_CONFIG_CHANGE));
        } catch (Throwable ignored) {
        }
    }

    private void toggleSample() {
        if (currentUtterance != null) {
            stopSample();
            return;
        }
        if (tts == null) {
            pendingSample = true;
            setSampleButton(true);
            tts = new TextToSpeech(this, status -> mainHandler.post(() -> {
                if (status != TextToSpeech.SUCCESS) {
                    // Let go of it, so the next press tries again, and say why nothing is heard.
                    boolean wanted = pendingSample;
                    pendingSample = false;
                    setSampleButton(false);
                    if (tts != null) {
                        try {
                            tts.shutdown();
                        } catch (Throwable ignored) {
                        }
                        tts = null;
                    }
                    if (wanted) {
                        android.widget.Toast.makeText(getApplicationContext(), R.string.voice_sample_failed,
                                android.widget.Toast.LENGTH_LONG).show();
                    }
                    return;
                }
                ttsReady = true;
                if (pendingSample) {
                    pendingSample = false;
                    speakSample();
                }
            }), getPackageName());
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String utteranceId) {
                }

                @Override
                public void onDone(String utteranceId) {
                    mainHandler.post(() -> finishedSample(utteranceId));
                }

                @Override
                public void onError(String utteranceId) {
                    mainHandler.post(() -> finishedSample(utteranceId));
                }
            });
            return;
        }
        if (ttsReady) {
            speakSample();
        } else {
            // The speech engine is still starting: pressed again, the button takes the request back (or makes it again).
            pendingSample = !pendingSample;
            setSampleButton(pendingSample);
        }
    }

    private void speakSample() {
        if (tts == null) {
            return;
        }
        currentUtterance = "voice_settings_sample_" + (++utteranceCounter);
        Bundle params = new Bundle();
        params.putString(RHVoiceService.KEY_PARAM_TEST_VOICE, engineName != null ? engineName : folderId);
        setSampleButton(true);
        try {
            if (tts.speak(VoiceCatalog.getSampleTextForLanguage(languageDir), TextToSpeech.QUEUE_FLUSH, params,
                    currentUtterance) != TextToSpeech.SUCCESS) {
                finishedSample(currentUtterance);
            }
        } catch (Throwable t) {
            finishedSample(currentUtterance);
        }
    }

    private void finishedSample(String utteranceId) {
        if (utteranceId != null && utteranceId.equals(currentUtterance)) {
            currentUtterance = null;
            setSampleButton(false);
        }
    }

    private void stopSample() {
        currentUtterance = null;
        pendingSample = false;
        if (tts != null && ttsReady) {
            try {
                tts.stop();
            } catch (Throwable ignored) {
            }
        }
        setSampleButton(false);
    }

    private void setSampleButton(boolean playing) {
        Button sample = findViewById(R.id.btn_listen_sample);
        if (sample != null) {
            sample.setText(playing ? R.string.voice_action_stop_sample : R.string.voice_action_listen_sample);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopSample();
    }

    @Override
    protected void onDestroy() {
        if (tts != null) {
            try {
                tts.shutdown();
            } catch (Throwable ignored) {
            }
            tts = null;
        }
        super.onDestroy();
    }
}
