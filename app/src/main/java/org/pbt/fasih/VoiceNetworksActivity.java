package org.pbt.fasih;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.List;

/**
 * Voice networks: one switch per installed Premium voice. Switching a voice on for the first time
 * learns its network from its recordings, one voice at a time, in a window with a progress bar, "Learn in the
 * background" and Cancel; the learning runs in {@link BackgroundJobService}, so it goes on when the window is sent
 * to the background or the page is left. After that the switch turns the network on and off at once, and what was
 * learned is kept with the voice.
 */
public class VoiceNetworksActivity extends AppCompatActivity implements BackgroundJobService.Listener {
    private AlertDialog learning;
    private ProgressBar dialogBar;
    private TextView dialogPercent;
    private String shownJobKey;
    /** The voices whose rows are on the page, in order. */
    private String shownVoices;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_voice_networks);
        MaterialToolbar toolbar = findViewById(R.id.vn_toolbar);
        if (toolbar != null) {
            setSupportActionBar(toolbar);
            toolbar.setNavigationOnClickListener(v -> finish());
        }
        setTitle(R.string.voice_networks_title);
    }

    @Override
    protected void onStart() {
        super.onStart();
        BackgroundJobService.addListener(this);
        BackgroundJobService.clearEnd(this, BackgroundJobService.KIND_LEARN);
        fill();
        // The learning window too, if it is still open: up to date, or closed if the learning ended meanwhile.
        BackgroundJobService.Job job = BackgroundJobService.running(BackgroundJobService.KIND_LEARN);
        if (job != null) {
            onJobChanged(job);
        } else {
            dismissDialog();
        }
    }

    @Override
    protected void onStop() {
        BackgroundJobService.Job job = BackgroundJobService.running(BackgroundJobService.KIND_LEARN);
        if (job != null) {
            // Left while learning: it goes on, and its end is told in a notification.
            job.background = true;
        }
        BackgroundJobService.removeListener(this);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        dismissDialog();
        super.onDestroy();
    }

    private void fill() {
        LinearLayout list = findViewById(R.id.vn_list);
        List<VoiceNetworks.Entry> voices = VoiceNetworks.premiumVoices(this);
        StringBuilder names = new StringBuilder();
        for (VoiceNetworks.Entry entry : voices) {
            names.append(entry.folder.getAbsolutePath()).append('|').append(entry.label).append('\n');
        }
        // The same voices: their rows stay and only change, so a screen reader keeps its place on the switch.
        boolean keep = names.toString().equals(shownVoices) && list.getChildCount() == voices.size();
        if (!keep) {
            list.removeAllViews();
        }
        shownVoices = names.toString();
        int at = 0;
        findViewById(R.id.vn_empty).setVisibility(voices.isEmpty() ? View.VISIBLE : View.GONE);
        BackgroundJobService.Job job = BackgroundJobService.running(BackgroundJobService.KIND_LEARN);
        float density = getResources().getDisplayMetrics().density;
        for (VoiceNetworks.Entry entry : voices) {
            boolean thisOne = job != null && entry.folder.getAbsolutePath().equals(job.key);
            LinearLayout row = keep ? (LinearLayout) list.getChildAt(at++) : new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            MaterialSwitch sw = keep ? (MaterialSwitch) row.getChildAt(0) : new MaterialSwitch(this);
            sw.setOnCheckedChangeListener(null);
            if (keep && row.getChildCount() > 1) {
                row.removeViews(1, row.getChildCount() - 1);
            }
            sw.setText(entry.label);
            sw.setTextColor(getResources().getColor(R.color.on_surface));
            sw.setTextSize(16);
            sw.setMinHeight(Math.round(56 * density));
            sw.setChecked(thisOne || VoiceNetworks.isOn(entry.folder));
            // One voice learns at a time; voices already learned still switch at once.
            sw.setEnabled(!thisOne && (job == null || VoiceNetworks.hasNetwork(entry.folder)));
            sw.setOnCheckedChangeListener((button, checked) -> {
                if (!checked) {
                    VoiceNetworks.setOn(entry.folder, false);
                    changed(this);
                } else if (VoiceNetworks.hasNetwork(entry.folder)) {
                    if (!VoiceNetworks.setOn(entry.folder, true)) {
                        sw.setChecked(false);
                    }
                    changed(this);
                } else if (!learn(entry)) {
                    sw.setChecked(false);
                }
            });
            if (!keep) {
                row.addView(sw, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            if (!thisOne && VoiceNetworks.hasOldNetwork(entry.folder)) {
                // learned by an earlier Fasih: switched off until it is learned again the new way
                TextView old = new TextView(this);
                old.setTextColor(getResources().getColor(R.color.on_surface_variant));
                old.setTextSize(15);
                old.setText(R.string.voice_networks_row_old);
                row.addView(old, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            if (thisOne) {
                LinearLayout status = new LinearLayout(this);
                status.setOrientation(LinearLayout.HORIZONTAL);
                status.setGravity(android.view.Gravity.CENTER_VERTICAL);
                TextView state = new TextView(this);
                state.setTag("vn_state");
                state.setTextColor(getResources().getColor(R.color.on_surface_variant));
                state.setTextSize(15);
                state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
                state.setText(getString(R.string.voice_networks_row_learning, job.percent));
                status.addView(state, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                MaterialButton cancel = new MaterialButton(this, null,
                        com.google.android.material.R.attr.borderlessButtonStyle);
                cancel.setText(R.string.cancel);
                cancel.setOnClickListener(v -> job.cancel());
                status.addView(cancel, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
                row.addView(status, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            if (!keep) {
                list.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
            }
        }
    }

    /** Starts learning the voice's network; false when another voice is learning. */
    private boolean learn(VoiceNetworks.Entry entry) {
        final Context app = getApplicationContext();
        final java.io.File folder = entry.folder;
        BackgroundJobService.Job job = new BackgroundJobService.Job(BackgroundJobService.KIND_LEARN,
                getString(R.string.voice_networks_learning_title, entry.label), folder.getAbsolutePath(), entry.label,
                VoiceNetworksActivity.class, getString(R.string.voice_networks_ready),
                getString(R.string.voice_networks_failed), j -> {
            double[] result = VoiceNetworks.learn(folder, fraction -> {
                j.progress(fraction);
                return !j.isCancelled();
            });
            if (result == null || j.isCancelled() || !VoiceNetworks.setOn(folder, true)) {
                return false;
            }
            changed(app);
            return true;
        });
        if (!BackgroundJobService.start(this, job)) {
            return false;
        }
        showDialog(job, entry.label);
        fill();
        return true;
    }

    private void showDialog(BackgroundJobService.Job job, String label) {
        View content = getLayoutInflater().inflate(R.layout.dialog_voice_network_learning, null);
        dialogBar = content.findViewById(R.id.vnl_progress);
        dialogPercent = content.findViewById(R.id.vnl_percent);
        dialogPercent.setText(getString(R.string.voice_networks_percent, job.percent));
        shownJobKey = job.key;
        learning = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.voice_networks_learning_title, label))
                .setView(content)
                .setCancelable(false)
                .setPositiveButton(R.string.voice_networks_background, (d, w) -> {
                    job.background = true;
                    BackgroundJobService.askForNotifications(this);
                    dismissDialog();
                })
                .setNegativeButton(R.string.cancel, (d, w) -> {
                    job.cancel();
                    dismissDialog();
                })
                .show();
    }

    private void dismissDialog() {
        if (learning != null) {
            try {
                learning.dismiss();
            } catch (Throwable ignored) {
            }
            learning = null;
        }
        dialogBar = null;
        dialogPercent = null;
        shownJobKey = null;
    }

    @Override
    public void onJobChanged(BackgroundJobService.Job job) {
        if (!BackgroundJobService.KIND_LEARN.equals(job.kind) || isFinishing() || isDestroyed()) {
            return;
        }
        if (job.finished) {
            boolean inDialog = job.key.equals(shownJobKey);
            dismissDialog();
            fill();
            if (job.ok) {
                Toast.makeText(this, R.string.voice_networks_ready, Toast.LENGTH_LONG).show();
            } else if (!job.isCancelled() && (inDialog || !job.background)) {
                Toast.makeText(this, R.string.voice_networks_failed, Toast.LENGTH_LONG).show();
            }
            BackgroundJobService.clearEnd(this, BackgroundJobService.KIND_LEARN);
            return;
        }
        if (job.isCancelled()) {
            return;
        }
        if (dialogBar != null && job.key.equals(shownJobKey)) {
            dialogBar.setProgress(job.percent);
            dialogPercent.setText(getString(R.string.voice_networks_percent, job.percent));
        }
        View state = findViewById(R.id.vn_list).findViewWithTag("vn_state");
        if (state instanceof TextView) {
            ((TextView) state).setText(getString(R.string.voice_networks_row_learning, job.percent));
        }
    }

    private static void changed(Context context) {
        try {
            LocalBroadcastManager.getInstance(context).sendBroadcast(new Intent(RHVoiceService.ACTION_CONFIG_CHANGE));
        } catch (Throwable ignored) {
        }
    }
}
