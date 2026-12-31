package org.pbt.fasih;

import android.content.Intent;
import android.os.Bundle;
import android.widget.CompoundButton;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;

import java.io.File;

/**
 * "Advanced settings" of a Premium voice: the voice improvements, phrase intonation and preparing the whole sentence
 * before speaking it. Each is a file in the voice's own folder (improvements.off, intonation.on, whole.on), which the engine reads within two
 * seconds, so each voice keeps its own choice and nothing else needs storing.
 */
public class PremiumSettingsActivity extends AppCompatActivity {
    static final String EXTRA_FOLDER = "org.pbt.fasih.extra.PREMIUM_FOLDER";
    static final String INTONATION_OFF = "intonation.off";   // before 1.2's final build: off when present (now unused)
    static final String INTONATION_ON = "intonation.on";     // phrase intonation is off unless this file is present
    static final String WHOLE_ON = "whole.on";
    static final String IMPROVEMENTS_OFF = "improvements.off";   // the improvements are on unless this file is present

    /** Opens the screen for the Premium voice in {@code folder}. */
    static Intent intentFor(android.content.Context context, File folder) {
        Intent intent = new Intent(context, PremiumSettingsActivity.class);
        intent.putExtra(EXTRA_FOLDER, folder.getAbsolutePath());
        return intent;
    }

    /** True when {@code folder} holds a Premium (unit-selection) voice. */
    static boolean isPremiumFolder(File folder) {
        return folder != null && new File(folder, "units.bin").isFile();
    }

    /** Its switches as they were at first. */
    static void restoreDefaults(File folder) {
        for (String flag : new String[]{IMPROVEMENTS_OFF, INTONATION_ON, WHOLE_ON}) {
            new File(folder, flag).delete();
        }
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_premium_settings);
        String path = getIntent() != null ? getIntent().getStringExtra(EXTRA_FOLDER) : null;
        final File folder = path != null ? new File(path) : null;
        if (!isPremiumFolder(folder)) {
            finish();
            return;
        }
        MaterialToolbar toolbar = findViewById(R.id.settings_toolbar);
        if (toolbar != null) {
            setSupportActionBar(toolbar);
            toolbar.setTitle(R.string.advanced_settings_title);
            toolbar.setNavigationOnClickListener(v -> finish());
        }
        new File(folder, INTONATION_OFF).delete();
        bind(R.id.switch_premium_improvements, new File(folder, IMPROVEMENTS_OFF), true);
        bind(R.id.switch_premium_intonation, new File(folder, INTONATION_ON), false);
        bind(R.id.switch_premium_whole_sentence, new File(folder, WHOLE_ON), false);
        KhaledLetters.bind(this, folder.getName());
    }

    /** A switch kept in a file: {@code inverted} when the file means "off" (intonation.off). */
    private void bind(int id, final File flag, final boolean inverted) {
        CompoundButton toggle = findViewById(id);
        if (toggle == null) {
            return;
        }
        toggle.setChecked(inverted != flag.exists());
        toggle.setOnCheckedChangeListener((button, checked) -> {
            boolean wantFile = inverted != checked;
            try {
                if (wantFile) {
                    if (!flag.exists() && !flag.createNewFile()) {
                        button.setChecked(!checked);
                    }
                } else if (flag.exists() && !flag.delete()) {
                    button.setChecked(!checked);
                }
            } catch (Exception e) {
                button.setChecked(!checked);
            }
        });
    }
}
