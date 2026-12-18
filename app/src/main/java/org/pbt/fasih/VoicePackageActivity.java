package org.pbt.fasih;

import android.content.Context;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * One Cadence voice package (Arabic or English): what it is, its size and state, its voices with a sample of each,
 * and the button that downloads it or, once it is downloaded, deletes it. The samples are part of the app.
 */
public class VoicePackageActivity extends AppCompatActivity implements CadencePackage.Listener {
    static final String EXTRA_LANGUAGE = "language";

    private String language;
    private TextView statusView;
    private TextView progressText;
    private ProgressBar progressBar;
    private MaterialButton actionButton;
    private MaterialButton cancelButton;
    private final Map<String, MaterialButton> sampleButtons = new HashMap<>();
    private final Map<String, MaterialButton> useButtons = new HashMap<>();
    private MaterialButton exportButton;
    private MediaPlayer player;
    private String playingId;

    static Intent intent(Context context, String language) {
        return new Intent(context, VoicePackageActivity.class).putExtra(EXTRA_LANGUAGE, language);
    }

    /** The package's name: "Arabic Cadence voice package" or "English Cadence voice package". */
    static String packageName(Context context, String language) {
        return context.getString(CadencePackage.ARABIC.equals(language)
                ? R.string.cadence_package_name_ar : R.string.cadence_package_name_en);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        language = CadencePackage.language(getIntent().getStringExtra(EXTRA_LANGUAGE));
        if (language == null) {
            finish();
            return;
        }
        setContentView(R.layout.activity_voice_package);

        MaterialToolbar toolbar = findViewById(R.id.vp_toolbar);
        if (toolbar != null) {
            toolbar.setTitle(packageName(this, language));
            setSupportActionBar(toolbar);
            toolbar.setNavigationOnClickListener(v -> finish());
            PlayButtonHelper.forceToolbarWhiteTitle(toolbar);
        }
        setTitle(packageName(this, language));
        ((TextView) findViewById(R.id.vp_description)).setText(getString(CadencePackage.ARABIC.equals(language)
                ? R.string.cadence_description_ar : R.string.cadence_description_en, getString(R.string.cadence_team)));
        ((TextView) findViewById(R.id.vp_size)).setText(getString(R.string.cadence_size,
                Formatter.formatShortFileSize(this, CadencePackage.totalSize(this, language))));
        statusView = findViewById(R.id.vp_status);
        progressText = findViewById(R.id.vp_progress_text);
        progressBar = findViewById(R.id.vp_progress);
        actionButton = findViewById(R.id.vp_action);
        cancelButton = findViewById(R.id.vp_cancel);
        exportButton = findViewById(R.id.vp_export);
        exportButton.setOnClickListener(v -> {
            stopSample();
            VoicePackUi.export(this, java.util.Collections.singletonList(
                    VoicePackUi.cadencePackageItem(this, language)));
        });

        List<CadenceVoices.Spec> voices = CadenceVoices.voicesOf(language);
        TextView heading = findViewById(R.id.vp_voices_heading);
        heading.setText(getString(R.string.cadence_voices, voices.size()));
        ViewCompat.setAccessibilityHeading(heading, true);
        addVoices((LinearLayout) findViewById(R.id.vp_voices), voices);

        actionButton.setOnClickListener(v -> onAction());
        cancelButton.setOnClickListener(v -> CadencePackage.cancel(language));
    }

    @Override
    protected void onResume() {
        super.onResume();
        CadencePackage.addListener(this);
        refresh();
    }

    @Override
    protected void onPause() {
        CadencePackage.removeListener(this);
        stopSample();
        super.onPause();
    }

    /**
     * One row per voice: its name and gender, then "Listen to a sample" (the sample inside the app) and, once the
     * package is downloaded, "Use the voice" (the voice in use for its language has none).
     */
    private void addVoices(LinearLayout container, List<CadenceVoices.Spec> voices) {
        for (final CadenceVoices.Spec spec : voices) {
            String name = CadenceVoices.baseName(CadenceVoices.displayName(this, spec));
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowParams.topMargin = dp(12);
            row.setLayoutParams(rowParams);

            TextView label = new TextView(this);
            label.setText(name + getString(R.string.voice_label_separator)
                    + getString("female".equals(spec.gender) ? R.string.cadence_female : R.string.cadence_male));
            label.setTextAppearance(this, android.R.style.TextAppearance_Medium);
            label.setTextColor(getResources().getColor(R.color.on_surface));
            row.addView(label, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout buttons = new LinearLayout(this);
            buttons.setOrientation(LinearLayout.HORIZONTAL);
            buttons.setGravity(Gravity.CENTER_VERTICAL);
            MaterialButton sample = new MaterialButton(this, null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            sample.setAllCaps(false);
            sample.setOnClickListener(v -> toggleSample(spec));
            LinearLayout.LayoutParams sampleParams = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            buttons.addView(sample, sampleParams);
            MaterialButton use = new MaterialButton(this, null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            use.setAllCaps(false);
            use.setText(R.string.voice_action_use);
            use.setOnClickListener(v -> {
                if (VoiceListHelper.useEngineVoiceAsDefault(this, spec.isArabic(), spec.id)) {
                    refresh();
                }
            });
            LinearLayout.LayoutParams useParams = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            useParams.setMarginStart(dp(8));
            buttons.addView(use, useParams);
            row.addView(buttons, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));

            sampleButtons.put(spec.id, sample);
            useButtons.put(spec.id, use);
            setSampleLabel(spec.id, false);
            container.addView(row);
        }
    }

    private void setSampleLabel(String id, boolean playing) {
        MaterialButton button = sampleButtons.get(id);
        if (button != null) {
            button.setText(playing ? R.string.voice_action_stop_sample : R.string.voice_action_listen_sample);
        }
    }

    private void refresh() {
        boolean installed = CadencePackage.isInstalled(this, language);
        boolean downloading = CadencePackage.isDownloading(language);
        statusView.setText(getString(R.string.cadence_status, getString(installed
                ? R.string.cadence_state_downloaded : R.string.cadence_state_not_downloaded)));
        for (Map.Entry<String, MaterialButton> e : useButtons.entrySet()) {
            CadenceVoices.Spec spec = CadenceVoices.find(e.getKey());
            boolean current = spec != null && VoiceListHelper.isCurrentDefaultEngineVoice(this, spec.isArabic(), spec.id);
            e.getValue().setVisibility(installed && !current ? View.VISIBLE : View.GONE);
        }
        exportButton.setVisibility(installed && !downloading ? View.VISIBLE : View.GONE);
        progressText.setVisibility(downloading ? View.VISIBLE : View.GONE);
        progressBar.setVisibility(downloading ? View.VISIBLE : View.GONE);
        cancelButton.setVisibility(downloading ? View.VISIBLE : View.GONE);
        actionButton.setVisibility(downloading ? View.GONE : View.VISIBLE);
        actionButton.setText(installed ? R.string.cadence_delete : R.string.cadence_download);
        if (downloading) {
            showProgress(CadencePackage.progress(language));
        }
    }

    private void showProgress(int percent) {
        progressBar.setProgress(percent);
        progressText.setText(getString(R.string.cadence_downloading, percent));
    }

    private void onAction() {
        if (CadencePackage.isInstalled(this, language)) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.cadence_delete)
                    .setMessage(getString(R.string.cadence_delete_message, packageName(this, language)))
                    .setPositiveButton(R.string.cadence_delete, (d, w) -> {
                        CadencePackage.delete(this, language);
                        Toast.makeText(this, R.string.cadence_deleted, Toast.LENGTH_SHORT).show();
                        refresh();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
            return;
        }
        if (!VoiceCatalog.isNetworkAvailable(this)) {
            Toast.makeText(this, R.string.voice_internet_required, Toast.LENGTH_SHORT).show();
            return;
        }
        stopSample();
        CadencePackage.download(this, language);
        refresh();
        progressText.announceForAccessibility(progressText.getText());
    }

    @Override
    public void onProgress(String packageLanguage, int percent) {
        if (language.equals(packageLanguage)) {
            showProgress(percent);
        }
    }

    @Override
    public void onFinished(String packageLanguage, boolean installed, int failure) {
        if (!language.equals(packageLanguage)) {
            return;
        }
        if (installed) {
            Toast.makeText(this, R.string.cadence_downloaded, Toast.LENGTH_LONG).show();
        } else if (failure == VoiceManagerHelper.FAIL_NO_SPACE) {
            Toast.makeText(this, R.string.voice_pack_no_space, Toast.LENGTH_LONG).show();
        } else if (failure != 0) {
            Toast.makeText(this, R.string.cadence_download_failed, Toast.LENGTH_LONG).show();
        }
        refresh();
    }

    /** Plays the voice's sample from the app; from the internet only if the app has no copy of it. */
    private void toggleSample(CadenceVoices.Spec spec) {
        if (spec.id.equals(playingId)) {
            stopSample();
            return;
        }
        stopSample();
        AssetFileDescriptor asset = null;
        String assetPath = CadencePackage.sampleAsset(spec.id);
        if (assetPath != null) {
            try {
                asset = getAssets().openFd(assetPath);
            } catch (Throwable ignored) {
                asset = null;
            }
        }
        String url = null;
        if (asset == null) {
            url = CadencePackage.sampleUrl(this, spec.id);
            if (url == null || !VoiceCatalog.isNetworkAvailable(this)) {
                Toast.makeText(this, R.string.voice_internet_required, Toast.LENGTH_SHORT).show();
                return;
            }
        }
        try {
            final MediaPlayer mp = new MediaPlayer();
            player = mp;
            playingId = spec.id;
            setSampleLabel(spec.id, true);
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            mp.setOnPreparedListener(p -> {
                if (player == p) {
                    p.start();
                }
            });
            mp.setOnCompletionListener(p -> {
                if (player == p) {
                    stopSample();
                }
            });
            mp.setOnErrorListener((p, what, extra) -> {
                if (player == p) {
                    stopSample();
                    Toast.makeText(this, R.string.voice_sample_failed, Toast.LENGTH_SHORT).show();
                }
                return true;
            });
            if (asset != null) {
                mp.setDataSource(asset.getFileDescriptor(), asset.getStartOffset(), asset.getLength());
            } else {
                mp.setDataSource(url);
            }
            mp.prepareAsync();
        } catch (Throwable t) {
            stopSample();
            Toast.makeText(this, R.string.voice_sample_failed, Toast.LENGTH_SHORT).show();
        } finally {
            if (asset != null) {
                try {
                    asset.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void stopSample() {
        MediaPlayer mp = player;
        player = null;
        String id = playingId;
        playingId = null;
        if (mp != null) {
            try {
                mp.release();
            } catch (Throwable ignored) {
            }
        }
        if (id != null) {
            setSampleLabel(id, false);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
