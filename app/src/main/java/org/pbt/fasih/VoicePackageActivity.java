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
 * One voice package (Cadence for Arabic or English, Mixer TTS, Phonon in a language, some voices of Tiny Voca): what it is, its size and state, the button that
 * downloads it or, once it is downloaded, those that export and delete it, then its voices with a sample of each. The samples are part of the
 * app, or on the internet for Phonon and Tiny Voca.
 */
public class VoicePackageActivity extends AppCompatActivity implements VoicePackage.Listener {
    static final String EXTRA_PACKAGE = "package";
    private static final int REQ_POST_NOTIFICATIONS = 9102;

    private VoicePackage pack;
    private TextView statusView;
    private TextView progressText;
    private ProgressBar progressBar;
    private MaterialButton actionButton;
    private MaterialButton updateButton;
    private MaterialButton backgroundButton;
    private MaterialButton cancelButton;
    private final Map<String, MaterialButton> sampleButtons = new HashMap<>();
    private final Map<String, MaterialButton> useButtons = new HashMap<>();
    private MaterialButton exportButton;
    private MediaPlayer player;
    private String playingId;

    static Intent intent(Context context, VoicePackage pack) {
        return new Intent(context, VoicePackageActivity.class).putExtra(EXTRA_PACKAGE, pack.id());
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        pack = VoicePackage.of(getIntent().getStringExtra(EXTRA_PACKAGE));
        if (pack == null) {
            finish();
            return;
        }
        setContentView(R.layout.activity_voice_package);

        MaterialToolbar toolbar = findViewById(R.id.vp_toolbar);
        if (toolbar != null) {
            toolbar.setTitle(pack.name(this));
            setSupportActionBar(toolbar);
            toolbar.setNavigationOnClickListener(v -> finish());
            PlayButtonHelper.forceToolbarWhiteTitle(toolbar);
        }
        showWords();
        statusView = findViewById(R.id.vp_status);
        progressText = findViewById(R.id.vp_progress_text);
        progressBar = findViewById(R.id.vp_progress);
        actionButton = findViewById(R.id.vp_action);
        updateButton = findViewById(R.id.vp_update);
        backgroundButton = findViewById(R.id.vp_background);
        cancelButton = findViewById(R.id.vp_cancel);
        exportButton = findViewById(R.id.vp_export);
        exportButton.setOnClickListener(v -> {
            stopSample();
            VoicePackUi.export(this, java.util.Collections.singletonList(pack.asItem(this)));
        });

        ViewCompat.setAccessibilityHeading(findViewById(R.id.vp_voices_heading), true);
        showVoices();

        actionButton.setOnClickListener(v -> onAction());
        updateButton.setOnClickListener(v -> startDownload());
        backgroundButton.setOnClickListener(v -> onBackground());
        cancelButton.setOnClickListener(v -> PackageDownloadService.cancel(this, pack));
    }

    /** As in {@link VoiceDownloadActivity}: asks to show notifications, then goes on whatever the answer. */
    private void onBackground() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, REQ_POST_NOTIFICATIONS);
            return;
        }
        continueInBackground();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_POST_NOTIFICATIONS) {
            continueInBackground();
        }
    }

    private void continueInBackground() {
        if (pack.isDownloading()) {                         // else it ended meanwhile, and this page says so
            PackageDownloadService.sendToBackground(this, pack);
            finish();
        }
    }

    /** {@link AddedVoices#revision} of the voices shown. */
    private int shown;

    private void showVoices() {
        shown = AddedVoices.revision();
        List<VoicePackage.Member> voices = pack.members(this);
        ((TextView) findViewById(R.id.vp_voices_heading)).setText(getString(R.string.cadence_voices, voices.size()));
        LinearLayout container = findViewById(R.id.vp_voices);
        container.removeAllViews();
        sampleButtons.clear();
        useButtons.clear();
        addVoices(container, voices);
    }

    @Override
    protected void onResume() {
        super.onResume();
        VoicePackage.addListener(this);
        PackageDownloadService.clearEnd(this, pack);
        if (shown != AddedVoices.revision()) {
            showVoices();                       // one was added, renamed or deleted meanwhile
        }
        refresh();
        CatalogAutoRefreshHelper.refreshOnResume(this, () -> {
            if (!isFinishing() && !isDestroyed()) {
                showNews();
            }
        });
    }

    /** What the page says of the package, as {@link #showNews} last wrote it. */
    private String said = "";

    /** The page again when the catalogue that has just come says something else of the package; else nothing moves. */
    private void showNews() {
        VoicePackage now = VoicePackage.of(pack.id());
        if (now == null || pack.isDownloading() || playingId != null) {
            return;
        }
        pack = now;
        if (!text().equals(said)) {
            showWords();
            showVoices();
        }
        refresh();
    }

    private String text() {
        StringBuilder b = new StringBuilder(pack.name(this)).append('\n').append(pack.description(this)).append(pack.totalSize(this));
        for (VoicePackage.Member m : pack.members(this)) {
            b.append('\n').append(m.id).append(m.name).append(m.label).append(m.place).append(m.female);
        }
        return b.toString();
    }

    private void showWords() {
        said = text();
        MaterialToolbar toolbar = findViewById(R.id.vp_toolbar);
        if (toolbar != null) {
            toolbar.setTitle(pack.name(this));
        }
        setTitle(pack.name(this));
        ((TextView) findViewById(R.id.vp_description)).setText(pack.description(this));
        ((TextView) findViewById(R.id.vp_size)).setText(getString(R.string.cadence_size,
                Formatter.formatShortFileSize(this, pack.totalSize(this))));
    }

    @Override
    protected void onPause() {
        VoicePackage.removeListener(this);
        stopSample();
        if (isFinishing()) {                                // left with Back: the download goes on, as a voice's does
            PackageDownloadService.sendToBackground(this, pack);
        }
        super.onPause();
    }

    /**
     * One row per voice: its name and gender, then "Listen to a sample" (the sample inside the app) and, once the
     * package is downloaded, "Use the voice" (the voice in use for its language has none).
     */
    private void addVoices(LinearLayout container, List<VoicePackage.Member> voices) {
        for (final VoicePackage.Member spec : voices) {
            String name = spec.name;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowParams.topMargin = dp(12);
            row.setLayoutParams(rowParams);

            TextView label = new TextView(this);
            label.setText(spec.label != null ? spec.label : name + getString(R.string.voice_label_separator)
                    + getString(spec.female ? R.string.cadence_female : R.string.cadence_male)
                    + (spec.place.isEmpty() ? "" : getString(R.string.voice_label_separator) + spec.place));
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
                if (VoiceListHelper.useEngineVoiceAsDefault(this, spec.arabic, spec.id)) {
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
        boolean installed = pack.isInstalled(this);
        boolean downloading = pack.isDownloading();
        // A button that goes away takes a screen reader's place with it: the one that replaces it gets it.
        View next = null;
        if ((actionButton.isAccessibilityFocused() || updateButton.isAccessibilityFocused()) && downloading) {
            next = backgroundButton;
        } else if ((cancelButton.isAccessibilityFocused() || backgroundButton.isAccessibilityFocused()) && !downloading) {
            next = actionButton;
        }
        statusView.setText(getString(R.string.cadence_status, getString(pack.hasUpdate(this) ? R.string.package_state_update : installed
                ? R.string.cadence_state_downloaded : R.string.cadence_state_not_downloaded)));
        for (Map.Entry<String, MaterialButton> e : useButtons.entrySet()) {
            boolean current = VoiceListHelper.isCurrentDefaultEngineVoice(this, pack.isArabic() || NeuralVoices.hasOwnRules(e.getKey()), e.getKey());
            if (e.getValue().isAccessibilityFocused() && (!installed || current)) {
                next = sampleButtons.get(e.getKey());
            }
            NeuralVoices.Spec s = NeuralVoices.find(e.getKey());
            e.getValue().setVisibility(installed && !current && (s == null || NeuralVoices.isReady(this, s)) ? View.VISIBLE : View.GONE);
        }
        exportButton.setVisibility(installed && !downloading ? View.VISIBLE : View.GONE);
        progressText.setVisibility(downloading ? View.VISIBLE : View.GONE);
        progressBar.setVisibility(downloading ? View.VISIBLE : View.GONE);
        backgroundButton.setVisibility(downloading && !PackageDownloadService.isInBackground(pack) ? View.VISIBLE : View.GONE);
        cancelButton.setVisibility(downloading ? View.VISIBLE : View.GONE);
        actionButton.setVisibility(downloading ? View.GONE : View.VISIBLE);
        updateButton.setVisibility(!downloading && pack.hasUpdate(this) ? View.VISIBLE : View.GONE);
        actionButton.setText(installed ? R.string.cadence_delete : R.string.cadence_download);
        if (downloading) {
            showProgress(pack.progress());
        }
        if (next != null) {
            final View focus = next;
            focus.post(() -> focus.performAccessibilityAction(
                    android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        }
    }

    private void showProgress(int percent) {
        progressBar.setProgress(percent);
        progressText.setText(getString(R.string.cadence_downloading, percent));
    }

    private void onAction() {
        if (pack.isInstalled(this)) {
            if (VoiceManagerHelper.isLastArabic(this, pack)) {
                new AlertDialog.Builder(this)
                        .setMessage(R.string.voice_delete_last_arabic_error)
                        .setPositiveButton(R.string.ok, null)
                        .show();
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle(R.string.cadence_delete)
                    .setMessage(pack.deleteQuestion(this))
                    .setPositiveButton(R.string.cadence_delete, (d, w) -> {
                        // Off the main thread: it waits for a voice that is loading or speaking.
                        new Thread(() -> {
                            pack.delete(getApplicationContext());
                            runOnUiThread(() -> {
                                Toast.makeText(getApplicationContext(), R.string.cadence_deleted, Toast.LENGTH_SHORT).show();
                                if (!isFinishing() && !isDestroyed()) {
                                    refresh();
                                }
                            });
                        }, "Fasih-Delete").start();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
            return;
        }
        startDownload();
    }

    private void startDownload() {
        if (!VoiceCatalog.isNetworkAvailable(this)) {
            Toast.makeText(this, R.string.voice_internet_required, Toast.LENGTH_SHORT).show();
            return;
        }
        stopSample();
        pack.download(this);
        refresh();
        progressText.announceForAccessibility(progressText.getText());
    }

    @Override
    public boolean follows(String packageId) {
        return pack != null && pack.id().equals(packageId);
    }

    @Override
    public void onProgress(String packageId, int percent) {
        if (pack.id().equals(packageId)) {
            showProgress(percent);
        }
    }

    @Override
    public void onFinished(String packageId, boolean installed, int failure) {
        if (!pack.id().equals(packageId)) {
            return;
        }
        PackageDownloadService.clearEnd(this, pack);        // this page says it
        if (installed) {
            Toast.makeText(this, getString(R.string.notif_package_downloaded, pack.fullName(this)), Toast.LENGTH_LONG).show();
        } else if (failure == VoiceManagerHelper.FAIL_NO_SPACE) {
            Toast.makeText(this, R.string.voice_pack_no_space, Toast.LENGTH_LONG).show();
        } else if (failure != 0) {
            Toast.makeText(this, R.string.cadence_download_failed, Toast.LENGTH_LONG).show();
        }
        refresh();
    }

    /** Plays the voice's sample from the app; from the internet only if the app has no copy of it. */
    private void toggleSample(VoicePackage.Member spec) {
        if (spec.id.equals(playingId)) {
            stopSample();
            return;
        }
        stopSample();
        AssetFileDescriptor asset = null;
        String assetPath = pack.sampleAsset(spec.id);
        if (assetPath != null) {
            try {
                asset = getAssets().openFd(assetPath);
            } catch (Throwable ignored) {
                asset = null;
            }
        }
        String url = null;
        if (asset == null) {
            url = pack.sampleUrl(this, spec.id);
            if (url == null && NeuralVoices.find(spec.id) != null && NeuralVoices.find(spec.id).added != null) {
                Toast.makeText(this, R.string.added_voice_preparing, Toast.LENGTH_SHORT).show();
                AddedVoices.settle(this);
                return;
            }
            if (url == null || !url.startsWith("/") && !VoiceCatalog.isNetworkAvailable(this)) {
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
        SamplePlayers.letGo(mp);
        if (id != null) {
            setSampleLabel(id, false);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
