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
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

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
    static final String EXTRA_VOICE_DETAILS = "per_voice_details";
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
        AssetExtractor.whenReady(this, this::fillList);
        fillList();
    }

    /** The voices shown now: the rows are made again only when they change, so a screen reader keeps its place. */
    private String shown;

    private void fillList() {
        RecyclerView container = findViewById(R.id.voices_container);
        View empty = findViewById(R.id.tv_voices_empty);
        if (container == null) {
            return;
        }
        List<VoiceCatalog.InstalledVoice> voices = VoiceCatalog.getInstalledAllVoices(this);
        StringBuilder now = new StringBuilder();
        for (VoiceCatalog.InstalledVoice voice : voices) {
            now.append(voice.langDirName).append('/').append(voice.folderId).append('|').append(voice.engineName).append('|')
                    .append(voice.displayName).append('|').append(voice.systemName).append('\n');
        }
        if (now.toString().equals(shown)) {
            return;
        }
        shown = now.toString();
        if (empty != null) {
            empty.setVisibility(voices.isEmpty() ? View.VISIBLE : View.GONE);
        }
        if (container.getAdapter() == null) {
            container.setLayoutManager(new LinearLayoutManager(this));
        }
        container.setAdapter(new VoiceAdapter(voices));
    }

    /** A row of one voice. */
    private static final class Row extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView subtitle;

        Row(View view) {
            super(view);
            title = view.findViewById(R.id.tv_voice_name);
            subtitle = view.findViewById(R.id.tv_voice_details);
        }
    }

    /** The rows are made as they come on the screen: with every package there are over a hundred voices. */
    private final class VoiceAdapter extends RecyclerView.Adapter<Row> {
        private final List<VoiceCatalog.InstalledVoice> voices;

        VoiceAdapter(List<VoiceCatalog.InstalledVoice> voices) {
            this.voices = voices;
        }

        @Override
        public Row onCreateViewHolder(ViewGroup parent, int viewType) {
            return new Row(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_voice_settings, parent, false));
        }

        @Override
        public int getItemCount() {
            return voices.size();
        }

        @Override
        public void onBindViewHolder(Row row, int position) {
            final VoiceCatalog.InstalledVoice voice = voices.get(position);
            final String name = nameOf(VoicesSettingsActivity.this, voice);
            final String details = detailsOf(VoicesSettingsActivity.this, voice);
            row.title.setText(name);
            row.subtitle.setText(details);
            row.itemView.setContentDescription(TextUtils.isEmpty(details) ? name
                    : name + separator(VoicesSettingsActivity.this) + details);
            row.itemView.setOnClickListener(v -> open(voice, name, details));
        }
    }

    private void open(VoiceCatalog.InstalledVoice voice, String name, String details) {
        Intent intent = new Intent(this, VoiceOwnSettingsActivity.class);
        intent.putExtra(VoiceSettings.EXTRA_VOICE, voice.folderId.toLowerCase(Locale.ROOT));
        intent.putExtra(EXTRA_VOICE_TITLE, name);
        intent.putExtra(EXTRA_VOICE_DETAILS, details);
        intent.putExtra(EXTRA_VOICE_ARABIC, voice.isArabic);
        intent.putExtra(EXTRA_VOICE_LANGUAGE, voice.langDirName);
        intent.putExtra(EXTRA_VOICE_ENGINE, voice.engineName);
        intent.putExtra(EXTRA_VOICE_FOLDER, voice.folderId);
        startActivity(intent);
    }

    /** The voice's name without its language or quality. */
    static String nameOf(Context context, VoiceCatalog.InstalledVoice voice) {
        String[] ofPackage = VoiceSelectorHelper.nameAndDetails(context, voice);
        if (ofPackage != null) {
            return ofPackage[0];
        }
        String name = voice.isArabic ? voice.displayName : voice.systemName;
        name = VoicePackHelper.baseName(name);
        if (!voice.isArabic) {
            int open = name.lastIndexOf(" (");
            if (open > 0 && name.endsWith(")")) {
                name = name.substring(0, open);
            }
        }
        return name.trim();
    }

    /** "Quality، language", as far as they are known; "language، package" for a voice of a package. */
    static String detailsOf(Context context, VoiceCatalog.InstalledVoice voice) {
        String[] ofPackage = VoiceSelectorHelper.nameAndDetails(context, voice);
        if (ofPackage != null) {
            return ofPackage[1];
        }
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
        NeuralVoices.Spec neural = NeuralVoices.find(voice.engineName);
        if (neural != null) {
            return NeuralVoices.qualityWord(context, neural);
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
