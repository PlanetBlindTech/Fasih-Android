package org.pbt.fasih;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;

import com.google.android.material.appbar.MaterialToolbar;

import java.util.ArrayList;
import java.util.List;

/** The Tiny Voca packages of one language: what they are, then a row for each, which opens the package's own screen. */
public class TinyVocaActivity extends AppCompatActivity implements VoicePackage.Listener {
    private static final String EXTRA_LANGUAGE = "language";

    private final List<VoicePackage> packages = new ArrayList<>();
    private final List<View> rows = new ArrayList<>();

    /** This screen, or the package's own when the language has only one. */
    static Intent intent(Context context, String language) {
        List<VoicePackage> all = packagesOf(language);
        return all.size() == 1 ? VoicePackageActivity.intent(context, all.get(0))
                : new Intent(context, TinyVocaActivity.class).putExtra(EXTRA_LANGUAGE, language);
    }

    static List<VoicePackage> packagesOf(String language) {
        List<VoicePackage> out = new ArrayList<>();
        for (VoicePackage p : VoicePackage.rowsOf(language)) {
            if (p.isTiny()) {
                out.add(p);
            }
        }
        return out;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        packages.addAll(packagesOf(getIntent().getStringExtra(EXTRA_LANGUAGE)));
        if (packages.isEmpty()) {
            finish();
            return;
        }
        setContentView(R.layout.activity_tiny_voca);
        MaterialToolbar toolbar = findViewById(R.id.tv_toolbar);
        toolbar.setTitle(R.string.tiny_engine);
        setSupportActionBar(toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        PlayButtonHelper.forceToolbarWhiteTitle(toolbar);
        setTitle(R.string.tiny_engine);
        ViewCompat.setAccessibilityHeading(findViewById(R.id.tv_packages_heading), true);
        showPackages();
    }

    private void showPackages() {
        LinearLayout list = findViewById(R.id.tv_packages);
        list.removeAllViews();
        rows.clear();
        for (final VoicePackage p : packages) {
            View row = getLayoutInflater().inflate(R.layout.item_voice_card, list, false);
            ((LinearLayout.LayoutParams) row.getLayoutParams()).topMargin = Math.round(12 * getResources().getDisplayMetrics().density);
            ((TextView) row.findViewById(R.id.vm_item_title)).setText(p.name(this));
            row.setOnClickListener(v -> startActivity(VoicePackageActivity.intent(this, p)));
            PackageActions.bind(this, row, p, this::refresh, this::refresh);
            rows.add(row);
            list.addView(row);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        VoicePackage.addListener(this);
        refresh();
        CatalogAutoRefreshHelper.refreshOnResume(this, () -> {
            if (!isFinishing() && !isDestroyed()) {
                showNews();
            }
        });
    }

    /** The rows again when the catalogue that has just come has other packages or other names; else they stay where they are. */
    private void showNews() {
        List<VoicePackage> now = packagesOf(getIntent().getStringExtra(EXTRA_LANGUAGE));
        boolean same = now.size() == packages.size();
        for (int i = 0; same && i < now.size(); i++) {
            same = now.get(i).equals(packages.get(i))
                    && now.get(i).name(this).contentEquals(((TextView) rows.get(i).findViewById(R.id.vm_item_title)).getText());
        }
        if (!now.isEmpty()) {
            packages.clear();
            packages.addAll(now);
            if (!same) {
                showPackages();
            }
        }
        refresh();
    }

    @Override
    protected void onPause() {
        VoicePackage.removeListener(this);
        super.onPause();
    }

    private void refresh() {
        for (int i = 0; i < rows.size(); i++) {
            VoicePackage p = packages.get(i);
            String state = p.state(this) + getString(R.string.voice_label_separator) + getString(R.string.cadence_tap_details);
            ((TextView) rows.get(i).findViewById(R.id.vm_item_subtitle)).setText(state);
            rows.get(i).setContentDescription(p.name(this) + getString(R.string.voice_label_separator) + state);
        }
    }

    @Override
    public boolean follows(String packageId) {
        return packages.contains(VoicePackage.of(packageId));
    }

    @Override
    public void onProgress(String packageId, int percent) {
        refresh();
    }

    @Override
    public void onFinished(String packageId, boolean installed, int failure) {
        if (!follows(packageId)) {
            return;
        }
        if (installed) {
            Toast.makeText(this, getString(R.string.notif_package_downloaded, VoicePackage.of(packageId).fullName(this)), Toast.LENGTH_LONG).show();
        } else if (failure == VoiceManagerHelper.FAIL_NO_SPACE) {
            Toast.makeText(this, R.string.voice_pack_no_space, Toast.LENGTH_LONG).show();
        } else if (failure != 0) {
            Toast.makeText(this, R.string.cadence_download_failed, Toast.LENGTH_LONG).show();
        }
        refresh();
    }
}
