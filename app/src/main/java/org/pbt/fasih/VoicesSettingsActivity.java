package org.pbt.fasih;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;

import java.io.File;
import java.util.List;
import java.util.Locale;

/**
 * "Voice settings": the installed voices, each opening its own settings screen. Shown while
 * "independent settings for each voice" is on.
 */
public class VoicesSettingsActivity extends AppCompatActivity {
    static final String EXTRA_VOICE_TITLE = "per_voice_title";
    static final String EXTRA_VOICE_ARABIC = "per_voice_arabic";
    static final String EXTRA_VOICE_LANGUAGE = "per_voice_language";
    static final String EXTRA_VOICE_ENGINE = "per_voice_engine";
    static final String EXTRA_VOICE_FOLDER = "per_voice_folder";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_voices_settings);
        MaterialToolbar toolbar = findViewById(R.id.settings_toolbar);
        if (toolbar != null) {
            setSupportActionBar(toolbar);
            toolbar.setNavigationOnClickListener(v -> finish());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!VoiceSettings.isEnabled(this)) {
            finish();
            return;
        }
        fillList();
    }

    private void fillList() {
        ViewGroup container = findViewById(R.id.voices_container);
        View empty = findViewById(R.id.tv_voices_empty);
        if (container == null) {
            return;
        }
        container.removeAllViews();
        List<VoiceCatalog.InstalledVoice> voices = VoiceCatalog.getInstalledAllVoices(this);
        if (empty != null) {
            empty.setVisibility(voices.isEmpty() ? View.VISIBLE : View.GONE);
        }
        LayoutInflater inflater = LayoutInflater.from(this);
        for (final VoiceCatalog.InstalledVoice voice : voices) {
            View row = inflater.inflate(R.layout.item_voice_settings, container, false);
            final String name = nameOf(voice);
            String details = detailsOf(this, voice);
            TextView title = row.findViewById(R.id.tv_voice_name);
            TextView subtitle = row.findViewById(R.id.tv_voice_details);
            title.setText(name);
            subtitle.setText(details);
            row.setContentDescription(TextUtils.isEmpty(details) ? name : name + separator(this) + details);
            row.setOnClickListener(v -> {
                Intent intent = new Intent(this, VoiceOwnSettingsActivity.class);
                intent.putExtra(VoiceSettings.EXTRA_VOICE, voice.folderId.toLowerCase(Locale.ROOT));
                intent.putExtra(EXTRA_VOICE_TITLE, name);
                intent.putExtra(EXTRA_VOICE_ARABIC, voice.isArabic);
                intent.putExtra(EXTRA_VOICE_LANGUAGE, voice.langDirName);
                intent.putExtra(EXTRA_VOICE_ENGINE, voice.engineName);
                intent.putExtra(EXTRA_VOICE_FOLDER, voice.folderId);
                startActivity(intent);
            });
            container.addView(row);
        }
    }

    /** The voice's name without its language or quality. */
    static String nameOf(VoiceCatalog.InstalledVoice voice) {
        String name = voice.isArabic ? voice.displayName : voice.systemName;
        name = name.replaceAll("(?i)\\s*\\((?:compact|premium)\\)$", "");
        if (!voice.isArabic) {
            int open = name.lastIndexOf(" (");
            if (open > 0 && name.endsWith(")")) {
                name = name.substring(0, open);
            }
        }
        return name.trim();
    }

    /** "Quality، language", as far as they are known. */
    static String detailsOf(Context context, VoiceCatalog.InstalledVoice voice) {
        String quality = qualityOf(context, voice);
        String language = VoiceSelectorHelper.isBilingualInstalled(context, voice)
                ? context.getString(R.string.voice_bilingual_label)
                : VoiceCatalog.getLocalizedLanguageName(context, voice.langDirName);
        if (TextUtils.isEmpty(quality)) {
            return language != null ? language : "";
        }
        return TextUtils.isEmpty(language) ? quality : quality + separator(context) + language;
    }

    private static String separator(Context context) {
        return VoiceCatalog.isArabicLocale(context) ? "، " : ", ";
    }

    private static String qualityOf(Context context, VoiceCatalog.InstalledVoice voice) {
        File dataDir = VoiceCatalog.getDataDir(context);
        File folder = dataDir == null ? null : new File(new File(dataDir, "voices/" + voice.langDirName), voice.folderId);
        if (folder != null && UnitsPackageHelper.isUnitVoiceDir(folder)) {
            return "Premium";
        }
        String lower = voice.systemName.toLowerCase(Locale.ROOT);
        if (lower.endsWith("(premium)")) {
            return "Premium";
        }
        if (lower.endsWith("(compact)") || voice.isArabic) {
            return "Compact";
        }
        return "";
    }
}
