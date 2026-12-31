package org.pbt.fasih;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * "Text diacritized": the result of the diacritization screen, with copy and share. Back and the
 * up button return to the diacritization screen. The text comes in a file of the app's cache, so
 * a result of any length is passed safely and survives the screen being recreated.
 */
public class DiacritizeResultActivity extends AppCompatActivity {

    static final String EXTRA_FROM_FILE = "from_file";
    static final String EXTRA_FILE_NAME = "file_name";
    private static final String RESULT_DIR = "diacritized";
    private static final String RESULT_FILE = "last_result.txt";
    /** Longer results are shared as a text file: Android refuses very long shared text. */
    private static final int SHARE_TEXT_LIMIT = 50000;
    /** The text is shown in pieces of about this length, so a long result scrolls smoothly. */
    private static final int PIECE = 1500;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<String> pieces = new ArrayList<>();
    private String result;
    private boolean fromFile;
    private String fileName;

    /** Where the diacritization screen leaves the result for this screen. */
    static File resultFile(Context context) {
        return new File(new File(context.getCacheDir(), RESULT_DIR), RESULT_FILE);
    }

    /** Saves the result for this screen (on a worker thread). */
    static void saveResult(Context context, String text) throws java.io.IOException {
        File file = resultFile(context);
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            throw new java.io.IOException("no folder");
        }
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_diacritize_result);
        KeyboardInsetsHelper.keepAboveKeyboard(findViewById(R.id.diacritize_result_root));
        fromFile = getIntent().getBooleanExtra(EXTRA_FROM_FILE, false);
        fileName = getIntent().getStringExtra(EXTRA_FILE_NAME);
        int title = fromFile ? R.string.diacritize_done_file : R.string.diacritize_done_text;
        setTitle(title);
        MaterialToolbar toolbar = findViewById(R.id.diacritize_result_toolbar);
        if (toolbar != null) {
            toolbar.setTitle(title);
            setSupportActionBar(toolbar);
            toolbar.setNavigationOnClickListener(v -> finish());
        }
        View copy = findViewById(R.id.btn_copy_result);
        // A file's result is shared as a file, as before: too long for the clipboard.
        copy.setVisibility(fromFile ? View.GONE : View.VISIBLE);
        copy.setOnClickListener(v -> copyResult());
        findViewById(R.id.btn_share_result).setOnClickListener(v -> shareResult());
        final RecyclerView list = findViewById(R.id.rv_diacritize_result);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(new PieceAdapter());
        final Context app = getApplicationContext();
        new Thread(() -> {
            String text = null;
            try (FileInputStream in = new FileInputStream(resultFile(app))) {
                text = DictionaryManager.readUtf8(in);
            } catch (Throwable t) {
                android.util.Log.w("Fasih.DiacritizeResultActivity", "The result could not be read", t);
            }
            final String loaded = text;
            final List<String> parts = loaded == null ? new ArrayList<>() : split(loaded);
            main.post(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (loaded == null) {
                    Toast.makeText(this, R.string.diacritize_failed, Toast.LENGTH_LONG).show();
                    finish();
                    return;
                }
                result = loaded;
                pieces.clear();
                pieces.addAll(parts);
                if (list.getAdapter() != null) {
                    list.getAdapter().notifyDataSetChanged();
                }
            });
        }, "fasih-diacritize-result").start();
    }

    /** The text in pieces cut at line ends (else at spaces), that join back to the exact text. */
    static List<String> split(String text) {
        List<String> out = new ArrayList<>();
        int start = 0;
        int n = text.length();
        while (start < n) {
            int end = Math.min(n, start + PIECE);
            if (end < n) {
                int cut = text.lastIndexOf('\n', end);
                if (cut <= start) {
                    cut = text.lastIndexOf(' ', end);
                }
                if (cut > start) {
                    end = cut + 1;
                }
            }
            out.add(text.substring(start, end));
            start = end;
        }
        return out;
    }

    /** A piece without the line break it was cut after (the next piece starts a new line anyway). */
    private static String shown(String piece) {
        return piece.endsWith("\n") ? piece.substring(0, piece.length() - 1) : piece;
    }

    private void copyResult() {
        if (result == null) {
            return;
        }
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText(getString(R.string.diacritize_tool_title), result));
                Toast.makeText(this, R.string.diacritize_copied, Toast.LENGTH_SHORT).show();
                return;
            }
        } catch (Throwable ignored) {
        }
        Toast.makeText(this, R.string.diacritize_failed, Toast.LENGTH_LONG).show();
    }

    private void shareResult() {
        if (result == null) {
            return;
        }
        try {
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            if (!fromFile && result.length() <= SHARE_TEXT_LIMIT) {
                share.putExtra(Intent.EXTRA_TEXT, result);
            } else {
                File file = new File(resultFile(this).getParentFile(), shareFileName());
                try (FileOutputStream out = new FileOutputStream(file)) {
                    out.write(result.getBytes(StandardCharsets.UTF_8));
                }
                Uri uri = FileProvider.getUriForFile(this, getApplicationContext().getPackageName() + ".fileprovider", file);
                share.putExtra(Intent.EXTRA_STREAM, uri);
                share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            startActivity(Intent.createChooser(share, getString(R.string.diacritize_share)));
        } catch (Throwable t) {
            Toast.makeText(this, R.string.diacritize_failed, Toast.LENGTH_LONG).show();
        }
    }

    /** The shared file's name: the imported file's name, else a plain one; only safe characters. */
    private String shareFileName() {
        String base = fileName != null ? fileName.replaceAll("(?i)\\.(txt|docx)$", "") : "";
        base = base.replaceAll("[^\\p{L}\\p{N} ._-]", "").trim();
        if (base.isEmpty() || base.equals(RESULT_FILE.replace(".txt", ""))) {
            base = "Fasih";
        }
        return base + " - diacritized.txt";
    }

    private final class PieceAdapter extends RecyclerView.Adapter<PieceAdapter.VH> {
        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new VH(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_diacritize_result, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            holder.text.setText(shown(pieces.get(position)));
        }

        @Override
        public int getItemCount() {
            return pieces.size();
        }

        final class VH extends RecyclerView.ViewHolder {
            final TextView text;

            VH(View view) {
                super(view);
                text = (TextView) view;
            }
        }
    }
}
