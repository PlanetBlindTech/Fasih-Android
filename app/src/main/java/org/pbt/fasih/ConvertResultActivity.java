package org.pbt.fasih;

import android.content.Context;
import android.content.Intent;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * "Conversion complete": the converted file, with Play (Pause while playing), Save and Share. Back returns to the
 * convert page; the file is kept until the next conversion or until the convert page is left.
 */
public class ConvertResultActivity extends AppCompatActivity {
    static final String PREF_RESULT = "convert_result_path";
    /** Set when a conversion ends; cleared once this page has shown its file. */
    static final String PREF_UNSEEN = "convert_result_unseen";
    /** Result pages that exist now (main thread only). */
    private static int livePages;

    /** Whether a page showing the converted file is open. */
    static boolean isOpen() {
        return livePages > 0;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private File result;
    private MediaPlayer player;
    /** Fasih's own WAV player, used when Android's declines the file. */
    private WavPlayer wavPlayer;
    private MaterialButton playButton;

    private final ActivityResultLauncher<Intent> saveFile = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), r -> {
                if (r.getResultCode() == RESULT_OK && r.getData() != null && r.getData().getData() != null) {
                    saveTo(r.getData().getData());
                }
            });

    /** The converted file, or null when there is none. */
    static File current(Context context) {
        String saved = PreferenceManager.getDefaultSharedPreferences(context).getString(PREF_RESULT, null);
        File f = saved != null ? new File(saved) : null;
        return f != null && f.isFile() ? f : null;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        livePages++;
        setContentView(R.layout.activity_convert_result);
        MaterialToolbar toolbar = findViewById(R.id.convert_result_toolbar);
        if (toolbar != null) {
            setSupportActionBar(toolbar);
            toolbar.setNavigationOnClickListener(v -> finish());
        }
        setTitle(R.string.convert_finished);
        result = current(this);
        if (result == null) {
            finish();
            return;
        }
        PreferenceManager.getDefaultSharedPreferences(this).edit().putBoolean(PREF_UNSEEN, false).apply();
        BackgroundJobService.clearEnd(this, BackgroundJobService.KIND_CONVERT);
        ((TextView) findViewById(R.id.tv_convert_result_name)).setText(result.getName());
        final TextView durationView = findViewById(R.id.tv_convert_result_duration);
        final File clip = result;
        worker.execute(() -> {
            long ms = clipMs(clip);
            if (ms > 0) {
                runOnUiThread(() -> {
                    if (!isFinishing()) {
                        durationView.setText(getString(R.string.convert_duration,
                                durationText(getResources(), Math.max(1L, (ms + 500) / 1000))));
                        durationView.setVisibility(android.view.View.VISIBLE);
                    }
                });
            }
        });
        playButton = findViewById(R.id.btn_convert_play);
        playButton.setOnClickListener(v -> togglePlay());
        findViewById(R.id.btn_convert_save).setOnClickListener(v -> askWhere());
        findViewById(R.id.btn_convert_share).setOnClickListener(v -> share());
    }

    /** A length in words («12 دقيقة و58 ثانية»): written 12:58, a voice reads it as a time of day. */
    static String durationText(android.content.res.Resources res, long seconds) {
        int[] parts = {(int) (seconds / 3600), (int) (seconds / 60 % 60), (int) (seconds % 60)};
        int[] names = {R.plurals.convert_duration_hours, R.plurals.convert_duration_minutes, R.plurals.convert_duration_seconds};
        String text = null;
        for (int i = 0; i < parts.length; i++) {
            if (parts[i] > 0) {
                String part = res.getQuantityString(names[i], parts[i], parts[i]);
                text = text == null ? part : res.getString(R.string.convert_duration_and, text, part);
            }
        }
        return text != null ? text : res.getQuantityString(R.plurals.convert_duration_seconds, 0, 0);
    }

    /** How long the converted clip plays, in ms; 0 when it cannot be read. */
    static long clipMs(File f) {
        if (f == null || !f.isFile()) {
            return 0;
        }
        if (f.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".wav")) {
            return wavMs(f);        // read from its header: the system player can decline some WAV files
        }
        android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
        try {
            r.setDataSource(f.getAbsolutePath());
            String d = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (d != null && Long.parseLong(d.trim()) > 0) {
                return Long.parseLong(d.trim());
            }
        } catch (Throwable ignored) {
        } finally {
            try {
                r.release();
            } catch (Throwable ignored) {
            }
        }
        android.media.MediaExtractor ex = new android.media.MediaExtractor();
        try {
            ex.setDataSource(f.getAbsolutePath());
            if (ex.getTrackCount() > 0) {
                android.media.MediaFormat mf = ex.getTrackFormat(0);
                if (mf.containsKey(android.media.MediaFormat.KEY_DURATION)) {
                    return mf.getLong(android.media.MediaFormat.KEY_DURATION) / 1000;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            ex.release();
        }
        return 0;
    }

    /** The length of a PCM WAV from its "fmt " byte rate and "data" size. */
    static long wavMs(File f) {
        try (java.io.RandomAccessFile in = new java.io.RandomAccessFile(f, "r")) {
            byte[] h = new byte[12];
            in.readFully(h);
            if (h[0] != 'R' || h[1] != 'I' || h[2] != 'F' || h[3] != 'F' || h[8] != 'W' || h[9] != 'A') {
                return 0;
            }
            long byteRate = 0;
            byte[] c = new byte[8];
            while (in.getFilePointer() + 8 <= in.length()) {
                in.readFully(c);
                long size = (c[4] & 0xFFL) | (c[5] & 0xFFL) << 8 | (c[6] & 0xFFL) << 16 | (c[7] & 0xFFL) << 24;
                String id = new String(c, 0, 4, java.nio.charset.StandardCharsets.US_ASCII);
                long next = in.getFilePointer() + size + (size & 1);
                if ("fmt ".equals(id) && size >= 16) {
                    byte[] fmt = new byte[16];
                    in.readFully(fmt);
                    byteRate = (fmt[8] & 0xFFL) | (fmt[9] & 0xFFL) << 8 | (fmt[10] & 0xFFL) << 16 | (fmt[11] & 0xFFL) << 24;
                } else if ("data".equals(id)) {
                    long data = Math.min(size, in.length() - in.getFilePointer());
                    return byteRate > 0 ? data * 1000 / byteRate : 0;
                }
                in.seek(next);
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    @Override
    protected void onStop() {
        pause();
        super.onStop();
    }

    /** False, after saying so and closing the page, when the converted file no longer exists. */
    private boolean fileThere() {
        if (result != null && result.isFile()) {
            return true;
        }
        release();
        Toast.makeText(this, R.string.convert_file_gone, Toast.LENGTH_LONG).show();
        finish();
        return false;
    }

    @Override
    protected void onDestroy() {
        livePages--;
        release();
        if (wavPlayer != null) {
            wavPlayer.release();
            wavPlayer = null;
        }
        worker.shutdown();
        super.onDestroy();
    }

    private void togglePlay() {
        if (wavPlayer != null) {
            if (wavPlayer.isPlaying()) {
                pause();
            } else {
                wavPlayer.play(this::playedToEnd);
                playButton.setText(R.string.convert_pause);
            }
            return;
        }
        if (player != null && player.isPlaying()) {
            pause();
            return;
        }
        if (player == null && !fileThere()) {
            return;
        }
        try {
            if (player == null) {
                MediaPlayer mp = new MediaPlayer();
                try {
                    mp.setDataSource(result.getAbsolutePath());
                    mp.setOnCompletionListener(m -> {
                        // From the start again next time.
                        release();
                    });
                    mp.setOnErrorListener((m, what, extra) -> {
                        release();
                        failed("MediaPlayer error " + what + " / " + extra, null);
                        return true;
                    });
                    mp.prepare();
                } catch (Throwable t) {
                    mp.release();
                    throw t;
                }
                player = mp;
            }
            player.start();
            playButton.setText(R.string.convert_pause);
        } catch (Throwable t) {
            release();
            failed("MediaPlayer: " + t, t);
        }
    }

    /**
     * Android's player declined the file. A WAV file (complete and correct, checked after converting) is then
     * played by Fasih itself; anything else is reported with all that can be read of the file.
     */
    private void failed(String why, Throwable t) {
        if (AudioFileWriter.WAV.equals(ext()) && wavPlayer == null) {
            try {
                wavPlayer = new WavPlayer(result);
                wavPlayer.play(this::playedToEnd);
                playButton.setText(R.string.convert_pause);
                return;
            } catch (Throwable t2) {
                wavPlayer = null;
                why = why + "\nWavPlayer: " + t2;
            }
        }
        Toast.makeText(this, R.string.convert_play_failed, Toast.LENGTH_LONG).show();
        CrashReporter.reportProblem(this, "ConvertResultActivity.play",
                why + "\n" + MediaReport.describe(result) + (t != null ? "\n" + android.util.Log.getStackTraceString(t) : ""));
    }

    private void playedToEnd() {
        main.post(() -> {
            if (wavPlayer != null) {
                wavPlayer.release();
                wavPlayer = null;
            }
            if (playButton != null) {
                playButton.setText(R.string.play);
            }
        });
    }

    private void pause() {
        if (wavPlayer != null) {
            wavPlayer.pause();
        }
        if (player != null) {
            try {
                if (player.isPlaying()) {
                    player.pause();
                }
            } catch (Throwable ignored) {
            }
        }
        if (playButton != null) {
            playButton.setText(R.string.play);
        }
    }

    private void release() {
        if (player != null) {
            try {
                player.release();
            } catch (Throwable ignored) {
            }
            player = null;
        }
        if (playButton != null) {
            playButton.setText(R.string.play);
        }
    }

    private String ext() {
        String n = result.getName();
        int dot = n.lastIndexOf('.');
        return dot >= 0 ? n.substring(dot + 1) : AudioFileWriter.WAV;
    }

    private void askWhere() {
        if (!fileThere()) {
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(AudioFileWriter.mimeOf(ext()));
        intent.putExtra(Intent.EXTRA_TITLE, result.getName());
        try {
            saveFile.launch(intent);
        } catch (Throwable t) {
            Toast.makeText(this, R.string.convert_failed, Toast.LENGTH_LONG).show();
        }
    }

    private void saveTo(Uri target) {
        final File from = result;
        final Context app = getApplicationContext();
        worker.execute(() -> {
            boolean ok;
            try (InputStream in = new FileInputStream(from);
                 OutputStream os = VoicePackUi.openForWriting(app, target)) {
                if (os == null) {
                    throw new java.io.IOException("no output");
                }
                byte[] b = new byte[256 * 1024];
                int n;
                while ((n = in.read(b)) > 0) {
                    os.write(b, 0, n);
                }
                ok = true;
            } catch (Throwable t) {
                ok = false;
            }
            if (!ok) {
                VoicePackUi.deleteQuietly(app, target);     // no half-written file is left behind
            }
            final boolean saved = ok;
            main.post(() -> Toast.makeText(app, saved ? R.string.convert_done : R.string.convert_failed,
                    Toast.LENGTH_LONG).show());
        });
    }

    private void share() {
        if (!fileThere()) {
            return;
        }
        try {
            Uri uri = FileProvider.getUriForFile(this, getApplicationContext().getPackageName() + ".fileprovider", result);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType(AudioFileWriter.mimeOf(ext()));
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, getString(R.string.diacritize_share)));
        } catch (Throwable t) {
            Toast.makeText(this, R.string.convert_failed, Toast.LENGTH_LONG).show();
        }
    }
}
