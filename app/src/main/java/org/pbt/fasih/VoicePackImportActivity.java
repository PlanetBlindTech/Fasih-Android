package org.pbt.fasih;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

/**
 * "Open with Fasih" for a voice pack: reads the pack, asks what to import and installs it, then
 * opens Fasih's main screen. When nothing was imported (cancelled, failed) it only closes.
 */
public class VoicePackImportActivity extends AppCompatActivity {
    private boolean started;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            started = savedInstanceState.getBoolean("started", false);
        }
        if (started) {
            return;
        }
        Intent intent = getIntent();
        Uri uri = intent == null ? null : intent.getData();
        if (uri == null && intent != null && Intent.ACTION_SEND.equals(intent.getAction())) {
            uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        }
        if (uri == null) {
            finish();
            return;
        }
        started = true;
        VoicePackUi.importPack(this, uri, installed -> {
            if (installed > 0) {
                try {
                    startActivity(new Intent(this, MainActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
                } catch (Throwable ignored) {
                }
            }
            finish();
        });
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean("started", started);
    }
}
