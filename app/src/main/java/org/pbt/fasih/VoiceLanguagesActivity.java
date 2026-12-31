package org.pbt.fasih;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.TextView;
import com.google.android.material.appbar.MaterialToolbar;
import androidx.appcompat.app.AppCompatActivity;
import java.util.ArrayList;
import java.util.List;

public class VoiceLanguagesActivity extends AppCompatActivity {
    /** The group where voices are shared. */
    private static final String VOICES_TELEGRAM = "https://t.me/Fasih_Voices";
    private LanguageAdapter adapter;
    private final List<VoiceCatalogData.LanguageSpec> languages = new ArrayList<>();
    private ListView listView;

    private final ActivityResultLauncher<Intent> importLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null && result.getData().getData() != null) {
                    VoicePackUi.importPack(this, result.getData().getData(), installed -> reloadLanguages());
                }
            });

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.voice_languages_options, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_pack_import) {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            // every file: some file managers know no type for an add-on or a Phonon voice, and would not let it be chosen
            try {
                importLauncher.launch(intent);
            } catch (Exception ignored) {
            }
            return true;
        }
        if (id == R.id.action_pack_export_all) {
            VoicePackUi.exportAll(this);
            return true;
        }
        if (id == R.id.action_pack_create) {
            VoicePackUi.createPack(this);
            return true;
        }
        if (id == R.id.action_voices_telegram) {
            // the Telegram app opens the group itself; without it, the browser does
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(VOICES_TELEGRAM)));
            } catch (Exception ignored) {
            }
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        // The "save as" screen of a voice pack export.
        if (!VoicePackUi.onActivityResult(this, requestCode, resultCode, data)) {
            super.onActivityResult(requestCode, resultCode, data);
        }
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_voice_languages);

        MaterialToolbar toolbar = (MaterialToolbar) findViewById(R.id.vm_toolbar);
        if (toolbar != null) {
            toolbar.setTitle(R.string.choose_language_title);
            setSupportActionBar(toolbar);
            toolbar.setNavigationOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    finish();
                }
            });
            PlayButtonHelper.forceToolbarWhiteTitle(toolbar);
        }

        this.listView = (ListView) findViewById(R.id.vm_list);
        this.adapter = new LanguageAdapter();
        if (this.listView != null) {
            this.listView.setAdapter(this.adapter);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        AssetExtractor.whenReady(this, this::reloadLanguages);
        reloadLanguages();
        CatalogAutoRefreshHelper.refreshOnResume(this, () -> {
            if (!isFinishing() && !isDestroyed()) {
                reloadLanguages();
            }
        });
    }

    private void reloadLanguages() {
        this.languages.clear();
        List<VoiceCatalogData.LanguageSpec> loaded = VoiceCatalog.getLanguages(this);
        if (loaded != null) {
            this.languages.addAll(loaded);
            VoiceSortHelper.sortLanguagesWithInstalledFirst(this, this.languages);
        }
        if (this.adapter != null) {
            this.adapter.notifyDataSetChanged();
        }
    }

    private class LanguageAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return VoiceLanguagesActivity.this.languages.size();
        }

        @Override
        public Object getItem(int position) {
            return VoiceLanguagesActivity.this.languages.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) {
                convertView = LayoutInflater.from(VoiceLanguagesActivity.this)
                        .inflate(R.layout.item_voice_card, parent, false);
            }
            final VoiceCatalogData.LanguageSpec lang = VoiceLanguagesActivity.this.languages.get(position);
            String titleStr = VoiceCatalog.getLocalizedLanguageName(VoiceLanguagesActivity.this, lang.id);
            TextView titleTv = (TextView) convertView.findViewById(R.id.vm_item_title);
            TextView subTv = (TextView) convertView.findViewById(R.id.vm_item_subtitle);
            if (titleTv != null) {
                titleTv.setText(titleStr);
            }
            if (subTv != null) {
                subTv.setText("");
                subTv.setVisibility(View.GONE);
            }
            convertView.setContentDescription(titleStr);
            convertView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Intent i = new Intent(VoiceLanguagesActivity.this, VoicesListActivity.class);
                    i.putExtra(VoicesListActivity.EXTRA_LANG_ID, lang.id);
                    VoiceLanguagesActivity.this.startActivity(i);
                }
            });
            return convertView;
        }
    }
}
