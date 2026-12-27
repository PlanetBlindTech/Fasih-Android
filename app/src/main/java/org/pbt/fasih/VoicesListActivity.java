package org.pbt.fasih;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.appbar.MaterialToolbar;
import androidx.appcompat.app.AppCompatActivity;
import java.util.ArrayList;
import java.util.List;

public class VoicesListActivity extends AppCompatActivity implements VoiceManagerHelper.SampleStateListener, VoiceDownloadService.Listener {
    public static final String EXTRA_LANG_ID = "extra_lang_id";

    private VoiceAdapter adapter;
    private final List<VoiceCatalogData.VoiceSpec> allVoices = new ArrayList<>();
    private volatile boolean destroyed = false;
    private TextView emptyFilterView;
    private TextView filterButton;
    /** What the search box holds, or "". */
    private String query = "";
    private final VoiceFilter filter = new VoiceFilter();
    private String langId;
    private VoiceCatalogData.LanguageSpec languageSpec;
    private ListView listView;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private VoiceManagerHelper.VoiceSampleController sampleController;
    private final List<VoiceCatalogData.VoiceSpec> voices = new ArrayList<>();
    /** The voice packages shown as the first rows (a row type of their own). */
    private final List<VoicePackage> packages = new ArrayList<>();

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
        setContentView(R.layout.activity_voices_list);

        if (savedInstanceState != null) {
            this.filter.restore(savedInstanceState);
        }

        Intent intent = getIntent();
        this.langId = intent != null ? intent.getStringExtra(EXTRA_LANG_ID) : null;
        if (TextUtils.isEmpty(this.langId)) {
            this.langId = "Arabic";
        }

        MaterialToolbar toolbar = (MaterialToolbar) findViewById(R.id.vm_toolbar);
        if (toolbar != null) {
            String langTitle = VoiceCatalog.getLocalizedLanguageName(this, this.langId);
            toolbar.setTitle(langTitle);
            setSupportActionBar(toolbar);
            toolbar.setNavigationOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    finish();
                }
            });
            PlayButtonHelper.forceToolbarWhiteTitle(toolbar);
        }

        this.filterButton = (TextView) findViewById(R.id.vm_filter_btn);
        if (this.filterButton != null) {
            this.filterButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showFilterDialog();
                }
            });
        }
        this.emptyFilterView = (TextView) findViewById(R.id.vm_filter_empty);
        androidx.core.view.ViewCompat.setAccessibilityLiveRegion(this.emptyFilterView,
                androidx.core.view.ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);

        this.sampleController = new VoiceManagerHelper.VoiceSampleController(this, this);
        this.listView = (ListView) findViewById(R.id.vm_list);
        this.adapter = new VoiceAdapter();
        if (this.listView != null) {
            this.listView.setAdapter(this.adapter);
        }
        updateFilterButtonLabel();        // the list itself is filled in onResume
    }

    /** "Search", as in the dictionary: what is found shows at once while typing. */
    @Override
    public boolean onCreateOptionsMenu(android.view.Menu menu) {
        getMenuInflater().inflate(R.menu.voices_list, menu);
        android.view.MenuItem item = menu.findItem(R.id.action_search);
        androidx.appcompat.widget.SearchView box = (androidx.appcompat.widget.SearchView) item.getActionView();
        box.setQueryHint(getString(R.string.voice_search_hint));
        box.setOnQueryTextListener(new androidx.appcompat.widget.SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String text) {
                box.clearFocus();       // the keyboard goes, the results stay
                return true;
            }

            @Override
            public boolean onQueryTextChange(String text) {
                search(text);
                return true;
            }
        });
        item.setOnActionExpandListener(new android.view.MenuItem.OnActionExpandListener() {
            @Override
            public boolean onMenuItemActionExpand(android.view.MenuItem i) {
                return true;
            }

            @Override
            public boolean onMenuItemActionCollapse(android.view.MenuItem i) {
                search("");
                return true;
            }
        });
        return true;
    }

    private void search(String text) {
        String now = text == null ? "" : text.trim();
        if (!now.equals(this.query)) {
            this.query = now;
            applyActiveFilter();
        }
    }

    @Override
    public void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (outState != null) {
            this.filter.save(outState);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        VoiceDownloadService.addListener(this);
        VoicePackage.addListener(this.packageListener);
        AssetExtractor.whenReady(this, this::loadLanguageAndVoices);
        loadLanguageAndVoices();
        CatalogAutoRefreshHelper.refreshOnResume(this, new Runnable() {
            @Override
            public void run() {
                if (!VoicesListActivity.this.destroyed && !isFinishing() && !isDestroyed()) {
                    loadLanguageAndVoices();
                }
            }
        });
    }

    @Override
    public void onPause() {
        VoiceDownloadService.removeListener(this);
        VoicePackage.removeListener(this.packageListener);
        if (this.sampleController != null) {
            this.sampleController.stop();
        }
        super.onPause();
    }

    @Override
    public void onDestroy() {
        this.destroyed = true;
        this.mainHandler.removeCallbacksAndMessages(null);
        VoiceDownloadService.removeListener(this);
        if (this.sampleController != null) {
            this.sampleController.release();
        }
        super.onDestroy();
    }

    @Override
    public void onSampleStateChanged(String voiceId, boolean failed) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            final String vId = voiceId;
            final boolean f = failed;
            this.mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    onSampleStateChanged(vId, f);
                }
            });
            return;
        }
        if (!this.destroyed && !isFinishing() && !isDestroyed() && this.adapter != null) {
            this.adapter.notifyDataSetChanged();
            if (failed) {
                Toast.makeText(this, R.string.voice_sample_failed, Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override
    public void onDownloadStateChanged(final VoiceDownloadService.TaskInfo task) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            this.mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    onDownloadStateChanged(task);
                }
            });
            return;
        }
        if (this.destroyed || isFinishing() || isDestroyed() || task == null) {
            return;
        }
        if (task.finished || task.cancelledFlag) {
            loadLanguageAndVoices();
            return;
        }
        updateVisibleRowForTask(task);
    }

    private void updateVisibleRowForTask(VoiceDownloadService.TaskInfo task) {
        if (this.listView == null || task == null || task.voiceId == null) {
            return;
        }
        int childCount = this.listView.getChildCount();
        for (int i = 0; i < childCount; i++) {
            View child = this.listView.getChildAt(i);
            Object tag = child.getTag();
            if (tag instanceof String && task.voiceId.equalsIgnoreCase((String) tag)) {
                VoiceCatalogData.VoiceSpec matched = findVoiceInList(task.voiceId);
                if (matched != null && this.adapter != null) {
                    this.adapter.bindRow(child, matched);
                }
                return;
            }
        }
    }

    private VoiceCatalogData.VoiceSpec findVoiceInList(String voiceId) {
        if (voiceId == null) {
            return null;
        }
        for (int i = 0; i < this.voices.size(); i++) {
            VoiceCatalogData.VoiceSpec vs = this.voices.get(i);
            if (vs != null && voiceId.equalsIgnoreCase(vs.id)) {
                return vs;
            }
        }
        return null;
    }

    private void updateFilterButtonLabel() {
        if (this.filterButton == null) {
            return;
        }
        String fullLabel = getString(R.string.voice_filter_button_format, this.filter.describe(this));
        this.filterButton.setText(fullLabel);
        this.filterButton.setContentDescription(fullLabel);
    }

    /**
     * The filters, by group: download state, gender, quality, and "bilingual". They work together;
     * "Apply" shows the voices matching all of them, "All" clears them and shows every voice.
     * Back closes the dialog without changing anything.
     */
    private void showFilterDialog() {
        if (this.destroyed || isFinishing() || isDestroyed()) {
            return;
        }
        final View view = getLayoutInflater().inflate(R.layout.dialog_voice_filter, null);
        final android.widget.RadioGroup download = view.findViewById(R.id.rg_filter_download);
        final android.widget.RadioGroup gender = view.findViewById(R.id.rg_filter_gender);
        final android.widget.RadioGroup quality = view.findViewById(R.id.rg_filter_quality);
        final android.widget.CompoundButton bilingual = view.findViewById(R.id.sw_filter_bilingual);
        int[] titles = {R.id.tv_filter_download_title, R.id.tv_filter_gender_title, R.id.tv_filter_quality_title};
        for (int id : titles) {
            View title = view.findViewById(id);
            if (title != null) {
                androidx.core.view.ViewCompat.setAccessibilityHeading(title, true);
            }
        }
        // A group the list cannot use is not offered.
        boolean bothQualities = qualitiesInList() > 1;
        quality.setVisibility(bothQualities ? View.VISIBLE : View.GONE);
        view.findViewById(R.id.tv_filter_quality_title).setVisibility(bothQualities ? View.VISIBLE : View.GONE);
        view.findViewById(R.id.rb_quality_compact).setVisibility(hasQuality(VoiceFilter.COMPACT) ? View.VISIBLE : View.GONE);
        view.findViewById(R.id.rb_quality_premium).setVisibility(hasQuality(VoiceFilter.PREMIUM) ? View.VISIBLE : View.GONE);
        view.findViewById(R.id.rb_quality_neural).setVisibility(hasQuality(VoiceFilter.NEURAL) ? View.VISIBLE : View.GONE);
        boolean anyBilingual = VoiceFilter.anyBilingual(this, this.allVoices);
        bilingual.setVisibility(anyBilingual ? View.VISIBLE : View.GONE);

        download.check(this.filter.download == VoiceFilter.DOWNLOADED ? R.id.rb_download_yes
                : this.filter.download == VoiceFilter.NOT_DOWNLOADED ? R.id.rb_download_no : R.id.rb_download_all);
        gender.check(this.filter.gender == VoiceFilter.MALE ? R.id.rb_gender_male
                : this.filter.gender == VoiceFilter.FEMALE ? R.id.rb_gender_female : R.id.rb_gender_all);
        quality.check(this.filter.quality == VoiceFilter.COMPACT ? R.id.rb_quality_compact
                : this.filter.quality == VoiceFilter.PREMIUM ? R.id.rb_quality_premium
                : this.filter.quality == VoiceFilter.NEURAL ? R.id.rb_quality_neural : R.id.rb_quality_all);
        bilingual.setChecked(this.filter.bilingual);

        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.voice_filter_label)
                .setView(view)
                .setPositiveButton(R.string.voice_filter_apply, (dialog, which) -> {
                    int d = download.getCheckedRadioButtonId();
                    int g = gender.getCheckedRadioButtonId();
                    int q = quality.getCheckedRadioButtonId();
                    this.filter.download = d == R.id.rb_download_yes ? VoiceFilter.DOWNLOADED
                            : d == R.id.rb_download_no ? VoiceFilter.NOT_DOWNLOADED : VoiceFilter.ANY;
                    this.filter.gender = g == R.id.rb_gender_male ? VoiceFilter.MALE
                            : g == R.id.rb_gender_female ? VoiceFilter.FEMALE : VoiceFilter.ANY;
                    this.filter.quality = !bothQualities ? VoiceFilter.ANY : q == R.id.rb_quality_compact ? VoiceFilter.COMPACT
                            : q == R.id.rb_quality_premium ? VoiceFilter.PREMIUM
                            : q == R.id.rb_quality_neural ? VoiceFilter.NEURAL : VoiceFilter.ANY;
                    this.filter.bilingual = anyBilingual && bilingual.isChecked();
                    applyActiveFilter();
                })
                .setNeutralButton(R.string.voice_filter_all, (dialog, which) -> {
                    this.filter.reset();
                    applyActiveFilter();
                })
                .show();
    }

    private void applyActiveFilter() {
        this.voices.clear();
        for (int i = 0; i < this.allVoices.size(); i++) {
            VoiceCatalogData.VoiceSpec v = this.allVoices.get(i);
            if (this.filter.matches(this, v) && VoiceSearch.matches(this, this.query, v)) {
                this.voices.add(v);
            }
        }
        updateFilterButtonLabel();
        this.packages.clear();
        boolean tiny = false;
        for (VoicePackage p : VoicePackage.rowsOf(this.langId)) {
            // one row stands for all the Tiny Voca packages, but a search finds each of them
            if (packageMatchesFilter(p) && !(p.isTiny() && tiny) && VoiceSearch.matches(this, this.query, p)) {
                this.packages.add(p);
                tiny |= p.isTiny() && this.query.isEmpty();
            }
        }
        boolean isEmpty = this.voices.isEmpty() && this.packages.isEmpty();
        if (this.emptyFilterView != null) {
            this.emptyFilterView.setText(this.query.isEmpty() ? R.string.voice_filter_empty : R.string.voice_search_empty);
            this.emptyFilterView.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        }
        if (this.listView != null) {
            this.listView.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        }
        if (this.adapter != null) {
            this.adapter.notifyDataSetChanged();
        }
    }

    private boolean hasQuality(int quality) {
        if (VoiceListHelper.hasQuality(this, this.allVoices, VoiceFilter.qualityName(quality))) {
            return true;
        }
        for (VoicePackage p : VoicePackage.rowsOf(this.langId)) {
            if (VoiceFilter.qualityName(quality).equals(p.quality())) {
                return true;
            }
        }
        return false;
    }

    /** How many of the qualities the filter knows (Compact, Premium, neural) this list has. */
    private int qualitiesInList() {
        return (hasQuality(VoiceFilter.COMPACT) ? 1 : 0) + (hasQuality(VoiceFilter.PREMIUM) ? 1 : 0)
                + (hasQuality(VoiceFilter.NEURAL) ? 1 : 0);
    }

    /**
     * Whether a package's row is shown: when no filter on gender or bilingual voices is set, and those on quality and
     * download match it.
     */
    private boolean packageMatchesFilter(VoicePackage p) {
        if (this.filter.gender != VoiceFilter.ANY || this.filter.bilingual || (this.filter.quality != VoiceFilter.ANY
                && !VoiceFilter.qualityName(this.filter.quality).equals(p.quality()))) {
            return false;
        }
        return this.filter.download == VoiceFilter.ANY
                || (this.filter.download == VoiceFilter.DOWNLOADED) == p.isInstalled(this);
    }

    /** "أصوات Tiny Voca، انقر لعرض التفاصيل": their packages are on a screen of their own, or the only one opens. */
    private void bindTinyRow(View row) {
        TextView title = row.findViewById(R.id.vm_item_title);
        title.setText(R.string.tiny_engine);
        TextView details = row.findViewById(R.id.vm_item_subtitle);
        details.setVisibility(View.VISIBLE);
        details.setText(R.string.cadence_tap_details);
        row.setTag(null);
        row.setContentDescription(getString(R.string.tiny_engine) + getString(R.string.voice_label_separator) + getString(R.string.cadence_tap_details));
        row.setOnClickListener(v -> startActivity(TinyVocaActivity.intent(this, this.langId)));
        row.setOnLongClickListener(null);
        row.setLongClickable(false);
        androidx.core.view.ViewCompat.setAccessibilityDelegate(row, null);
    }

    private void bindPackageRow(View row, final VoicePackage pack) {
        if (pack.isTiny() && this.query.isEmpty()) {
            bindTinyRow(row);
            return;
        }
        String name = pack.fullName(this);
        String separator = getString(R.string.voice_label_separator);
        String state = pack.isDownloading()
                ? getString(R.string.cadence_row_downloading, pack.progress())
                : getString(pack.isInstalled(this)
                        ? R.string.cadence_state_downloaded : R.string.cadence_state_not_downloaded);
        String details = state + separator + getString(R.string.cadence_tap_details);
        TextView titleTv = (TextView) row.findViewById(R.id.vm_item_title);
        TextView subTv = (TextView) row.findViewById(R.id.vm_item_subtitle);
        if (titleTv != null) {
            titleTv.setText(name);
        }
        if (subTv != null) {
            subTv.setVisibility(View.VISIBLE);
            subTv.setText(details);
        }
        row.setTag(pack.id());
        row.setContentDescription(name + separator + details);
        row.setOnClickListener(v -> startActivity(VoicePackageActivity.intent(this, pack)));
        // the package's actions, as on a voice: long press (and TalkBack's actions)
        row.setLongClickable(true);
        row.setOnLongClickListener(v -> {
            showPackageActions(pack);
            return true;
        });
        // The same actions in TalkBack's actions menu, each by its own name.
        androidx.core.view.ViewCompat.setAccessibilityDelegate(row, new androidx.core.view.AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host,
                    androidx.core.view.accessibility.AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                // Only the named actions: a plain "long press" item would repeat them.
                info.setLongClickable(false);
                info.removeAction(androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK);
                List<String> labels = new ArrayList<>();
                packageActions(pack, labels, new ArrayList<>());
                for (int i = 0; i < labels.size() && i < PACKAGE_ACTION_IDS.length; i++) {
                    info.addAction(new androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                            PACKAGE_ACTION_IDS[i], labels.get(i)));
                }
            }

            @Override
            public boolean performAccessibilityAction(View host, int action, Bundle args) {
                List<Runnable> actions = new ArrayList<>();
                packageActions(pack, new ArrayList<>(), actions);
                for (int i = 0; i < actions.size() && i < PACKAGE_ACTION_IDS.length; i++) {
                    if (action == PACKAGE_ACTION_IDS[i]) {
                        actions.get(i).run();
                        return true;
                    }
                }
                return super.performAccessibilityAction(host, action, args);
            }
        });
    }

    private static final int[] PACKAGE_ACTION_IDS = {R.id.action_cadence_package_1, R.id.action_cadence_package_2};

    /**
     * A package's actions from the list: "Download the package" (or "Cancel the download" while it
     * downloads), or, once downloaded, "Delete the package" and "Export the package".
     */
    private void showPackageActions(final VoicePackage pack) {
        final List<String> labels = new ArrayList<>();
        final List<Runnable> actions = new ArrayList<>();
        packageActions(pack, labels, actions);
        new AlertDialog.Builder(this)
                .setTitle(pack.fullName(this))
                .setItems(labels.toArray(new CharSequence[0]), (d, which) -> actions.get(which).run())
                .show();
    }

    /** The package's actions as they stand now (the same for the long press and for TalkBack's actions). */
    private void packageActions(final VoicePackage pack, List<String> labels, List<Runnable> actions) {
        if (pack.isDownloading()) {
            labels.add(getString(R.string.cadence_cancel_download));
            actions.add(() -> pack.cancel());
        } else if (pack.isInstalled(this)) {
            labels.add(getString(R.string.cadence_delete));
            actions.add(() -> confirmPackageDelete(pack));
            labels.add(getString(R.string.cadence_export));
            actions.add(() -> VoicePackUi.export(this, java.util.Collections.singletonList(pack.asItem(this))));
        } else {
            labels.add(getString(R.string.cadence_download));
            actions.add(() -> {
                if (!VoiceCatalog.isNetworkAvailable(this)) {
                    Toast.makeText(this, R.string.voice_internet_required, Toast.LENGTH_SHORT).show();
                    return;
                }
                pack.download(this);
                refreshPackageRow(pack);
            });
        }
    }

    private void confirmPackageDelete(final VoicePackage pack) {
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
                                loadLanguageAndVoices();
                            }
                        });
                    }, "Fasih-Delete").start();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** A package's row again, in place (keeps TalkBack where it is). */
    private void refreshPackageRow(VoicePackage pack) {
        for (int i = 0; this.listView != null && i < this.listView.getChildCount(); i++) {
            View row = this.listView.getChildAt(i);
            if (row != null && pack.id().equals(row.getTag())) {
                bindPackageRow(row, pack);
                return;
            }
        }
    }

    private final VoicePackage.Listener packageListener = new VoicePackage.Listener() {
        @Override
        public boolean follows(String packageId) {
            VoicePackage pack = VoicePackage.of(packageId);
            return pack != null && pack.language().equalsIgnoreCase(VoicesListActivity.this.langId);
        }

        @Override
        public void onProgress(String packageId, int percent) {
            VoicePackage pack = VoicePackage.of(packageId);
            if (pack != null) {
                refreshPackageRow(pack);
            }
        }

        @Override
        public void onFinished(String packageId, boolean installed, int failure) {
            VoicePackage pack = VoicePackage.of(packageId);
            if (pack == null || !pack.language().equalsIgnoreCase(VoicesListActivity.this.langId)) {
                return;
            }
            if (installed) {
                Toast.makeText(VoicesListActivity.this, R.string.cadence_downloaded, Toast.LENGTH_LONG).show();
            } else if (failure == VoiceManagerHelper.FAIL_NO_SPACE) {
                Toast.makeText(VoicesListActivity.this, R.string.voice_pack_no_space, Toast.LENGTH_LONG).show();
            } else if (failure != 0) {
                Toast.makeText(VoicesListActivity.this, R.string.cadence_download_failed, Toast.LENGTH_LONG).show();
            }
            loadLanguageAndVoices();
        }
    };

    private void loadLanguageAndVoices() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            this.mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    loadLanguageAndVoices();
                }
            });
            return;
        }
        if (this.destroyed || isFinishing() || isDestroyed()) {
            return;
        }
        this.languageSpec = VoiceCatalog.findLanguage(this, this.langId);
        this.allVoices.clear();
        if (this.languageSpec != null && this.languageSpec.voices != null) {
            this.allVoices.addAll(this.languageSpec.voices);
        }
        VoiceVersionHelper.appendInstalledOrphanVoices(this, this.langId, this.allVoices);
        CadenceVoices.adjustList(this.langId, this.allVoices);
        VoiceListHelper.sortInstalledVoicesFirst(this, this.allVoices);
        // Filters the list can no longer use (a quality or bilingual voices gone) are cleared.
        if (this.filter.quality != VoiceFilter.ANY && (qualitiesInList() < 2 || !hasQuality(this.filter.quality))) {
            this.filter.quality = VoiceFilter.ANY;
        }
        if (this.filter.bilingual && !VoiceFilter.anyBilingual(this, this.allVoices)) {
            this.filter.bilingual = false;
        }
        MaterialToolbar toolbar = (MaterialToolbar) findViewById(R.id.vm_toolbar);
        if (toolbar != null) {
            toolbar.setTitle(VoiceCatalog.getLocalizedLanguageName(this, this.langId));
            PlayButtonHelper.forceToolbarWhiteTitle(toolbar);
        }
        applyActiveFilter();
    }

    void onVoiceDeleted() {
        loadLanguageAndVoices();
    }

    public void refreshAfterSelectionChange() {
        if (this.destroyed || isFinishing() || isDestroyed()) {
            return;
        }
        if (this.adapter != null) {
            this.adapter.notifyDataSetChanged();
        }
    }

    public void startVoiceDownloadFromHelper(VoiceCatalogData.VoiceSpec voice, boolean isUpdate) {
        startVoiceDownload(voice, isUpdate);
    }

    public VoiceManagerHelper.VoiceSampleController getSampleControllerForHelper() {
        return this.sampleController;
    }

    public VoiceCatalogData.LanguageSpec getLanguageSpecForHelper() {
        return this.languageSpec;
    }

    public void confirmDeleteVoiceFromHelper(VoiceCatalogData.VoiceSpec voice, String displayName) {
        confirmDeleteVoice(voice, displayName);
    }

    private boolean canHaveSample(VoiceCatalogData.VoiceSpec voice, boolean installed) {
        if (voice == null) {
            return false;
        }
        if (voice.hasSample && !TextUtils.isEmpty(voice.sampleUrl)) {
            return true;
        }
        return installed;
    }

    private void startVoiceDownload(VoiceCatalogData.VoiceSpec voice, boolean isUpdate) {
        if (voice == null || CadenceVoices.isCadence(voice)) {
            return;
        }
        AddedVoices.Voice added = VoiceListHelper.addedOf(voice);
        if (added != null) {
            AddedVoiceActivity.offerPackages(this, added, () -> { });
            return;
        }
        if (this.sampleController != null) {
            this.sampleController.stop();
        }
        VoiceDownloadService.TaskInfo active = VoiceDownloadService.getActiveTask(voice.id);
        if (active != null) {
            Intent i = new Intent(this, VoiceDownloadActivity.class);
            i.putExtra(VoiceDownloadActivity.EXTRA_LANG_ID, this.langId);
            i.putExtra(VoiceDownloadActivity.EXTRA_VOICE_ID, voice.id);
            i.putExtra(VoiceDownloadActivity.EXTRA_IS_UPDATE, active.isUpdate);
            startActivity(i);
            return;
        }
        if (!VoiceCatalog.isNetworkAvailable(this)) {
            Toast.makeText(this, R.string.voice_internet_required, Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(this, VoiceDownloadActivity.class);
        i.putExtra(VoiceDownloadActivity.EXTRA_LANG_ID, this.langId);
        i.putExtra(VoiceDownloadActivity.EXTRA_VOICE_ID, voice.id);
        i.putExtra(VoiceDownloadActivity.EXTRA_IS_UPDATE, isUpdate);
        startActivity(i);
    }

    private void confirmDeleteVoice(final VoiceCatalogData.VoiceSpec voice, String displayName) {
        if (voice == null || this.languageSpec == null) {
            return;
        }
        if (this.languageSpec != null && this.languageSpec.isArabic && !NeuralVoices.isNeural(voice)) {
            if (CadenceVoices.engineVoiceCount(VoiceCatalog.getInstalledArabicVoices(this)) <= 1) {
                new AlertDialog.Builder(this)
                        .setMessage(R.string.voice_delete_last_arabic_error)
                        .setPositiveButton(R.string.ok, null)
                        .show();
                return;
            }
        }
        AddedVoices.Voice added = VoiceListHelper.addedOf(voice);
        String question = getString(R.string.voice_delete_dialog_msg, displayName);
        if (added != null && added.languages.size() > 1) {
            question += "\n" + getString(R.string.added_voice_delete_all, added.languageNames(this));
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.voice_delete_dialog_title)
                .setMessage(question)
                .setPositiveButton(R.string.voice_action_delete, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final VoiceCatalogData.LanguageSpec language = VoicesListActivity.this.languageSpec;
                        new Thread(() -> {
                            int res = VoiceManagerHelper.deleteVoice(getApplicationContext(), language, voice);
                            runOnUiThread(() -> deleted(res));
                        }, "Fasih-Delete").start();
                    }

                    private void deleted(int res) {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (res == VoiceManagerHelper.DELETE_ERR_LAST_ARABIC) {
                            new AlertDialog.Builder(VoicesListActivity.this)
                                    .setMessage(R.string.voice_delete_last_arabic_error)
                                    .setPositiveButton(R.string.ok, null)
                                    .show();
                        } else if (res == VoiceManagerHelper.DELETE_OK) {
                            Toast.makeText(VoicesListActivity.this, R.string.voice_deleted_toast, Toast.LENGTH_SHORT).show();
                            onVoiceDeleted();
                        } else {
                            Toast.makeText(VoicesListActivity.this, R.string.voice_pack_failed, Toast.LENGTH_LONG).show();
                            onVoiceDeleted();       // the list as it is now: some of its files may be gone
                        }
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private class VoiceAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return VoicesListActivity.this.voices.size() + offset();
        }

        private int offset() {
            return VoicesListActivity.this.packages.size();
        }

        @Override
        public int getViewTypeCount() {
            return 2;
        }

        @Override
        public int getItemViewType(int position) {
            return position < offset() ? 1 : 0;
        }

        @Override
        public Object getItem(int position) {
            return position < offset() ? VoicesListActivity.this.packages.get(position).id()
                    : VoicesListActivity.this.voices.get(position - offset());
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) {
                convertView = LayoutInflater.from(VoicesListActivity.this)
                        .inflate(R.layout.item_voice_card, parent, false);
            }
            if (position < offset()) {
                bindPackageRow(convertView, VoicesListActivity.this.packages.get(position));
                return convertView;
            }
            VoiceCatalogData.VoiceSpec voice = VoicesListActivity.this.voices.get(position - offset());
            bindRow(convertView, voice);
            return convertView;
        }

        /**
         * Catalog voices carry their quality in the name ("زيد (Premium)"); an imported voice keeps it apart,
         * so it is added the same way here when the name does not have it yet.
         */
        private String withQuality(String name, VoiceCatalogData.VoiceSpec voice) {
            String q = voice.quality == null ? "" : voice.quality.trim();
            String shown = VoicePackHelper.qualityLabel(VoicesListActivity.this, q);
            if (shown.isEmpty() || name.toLowerCase(java.util.Locale.ROOT).contains(shown.toLowerCase(java.util.Locale.ROOT))) {
                return name;
            }
            return name + getString(R.string.voice_label_separator) + shown;
        }

        void bindRow(View row, final VoiceCatalogData.VoiceSpec voice) {
            if (row == null || voice == null) {
                return;
            }
            row.setTag(voice.id);
            String locName = VoiceCatalog.isArabicLocale(VoicesListActivity.this)
                    ? (!TextUtils.isEmpty(voice.nameAr) ? voice.nameAr : voice.nameEn)
                    : voice.nameEn;
            if (TextUtils.isEmpty(locName)) {
                locName = voice.id;
            }
            if (voice.bilingual) {
                // "بسّام، Premium، ثنائي اللغة (عربي، إنجليزي)"
                String separator = getString(R.string.voice_label_separator);
                String quality = VoiceListHelper.resolveVoiceQuality(VoicesListActivity.this, voice);
                StringBuilder label = new StringBuilder(VoicePackHelper.baseName(locName));
                if ("premium".equals(quality) || "compact".equals(quality)) {
                    label.append(separator).append("premium".equals(quality) ? "Premium" : "Compact");
                }
                locName = label.append(separator).append(getString(R.string.voice_bilingual_label)).toString();
            } else {
                AddedVoices.Voice added = VoiceListHelper.addedOf(voice);
                locName = added != null ? added.name + getString(R.string.voice_label_separator) + NeuralVoices.PHONON
                        + getString(R.string.voice_label_separator) + getString(R.string.added_voice_mark)
                        : withQuality(VoicePackHelper.listName(VoicesListActivity.this, locName), voice);
            }
            final boolean own = VoiceListHelper.addedOf(voice) != null;
            final String displayName = locName;
            final VoiceDownloadService.TaskInfo active = VoiceDownloadService.getActiveTask(voice.id);
            final boolean installed = VoiceCatalog.isVoiceInstalled(VoicesListActivity.this, voice);
            final boolean updateAvail = installed && VoiceCatalog.hasUpdateAvailable(VoicesListActivity.this, voice);
            final boolean canSample = active == null && canHaveSample(voice, installed);
            String playingId = VoicesListActivity.this.sampleController != null
                    ? VoicesListActivity.this.sampleController.getPlayingVoiceId()
                    : null;
            final boolean isPlaying = canSample && playingId != null && playingId.equalsIgnoreCase(voice.id);

            final String desc;
            if (active != null) {
                if (active.queued) {
                    desc = VoicesListActivity.this.getString(
                            active.isUpdate ? R.string.voice_state_queued_update : R.string.voice_state_queued_download,
                            displayName);
                } else {
                    desc = VoicesListActivity.this.getString(
                            active.isUpdate ? R.string.voice_state_updating : R.string.voice_state_downloading,
                            displayName,
                            active.progress);
                }
            } else {
                int stateRes;
                if (!installed) {
                    stateRes = own ? NeuralPackage.isInstalled(VoicesListActivity.this, NeuralVoices.find(voice.id).pack)
                            ? R.string.added_voice_state_connect : R.string.added_voice_state_needs : R.string.voice_state_not_downloaded;
                } else if (updateAvail) {
                    stateRes = R.string.voice_state_update_available;
                } else {
                    stateRes = R.string.voice_state_downloaded;
                }
                desc = VoicesListActivity.this.getString(stateRes, displayName);
            }

            TextView titleTv = (TextView) row.findViewById(R.id.vm_item_title);
            TextView subTv = (TextView) row.findViewById(R.id.vm_item_subtitle);
            if (titleTv != null) {
                titleTv.setText(displayName);
            }
            // a bilingual voice says so in its name (above)
            String shown = desc;
            if (subTv != null) {
                subTv.setVisibility(View.VISIBLE);
                subTv.setText(shown);
            }
            row.setContentDescription(shown);

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    VoiceDownloadService.TaskInfo curActive = VoiceDownloadService.getActiveTask(voice.id);
                    if (curActive != null) {
                        startVoiceDownload(voice, curActive.isUpdate);
                    } else if (!installed) {
                        startVoiceDownload(voice, false);
                    } else if (updateAvail) {
                        startVoiceDownload(voice, true);
                    }
                }
            });

            VoiceListHelper.bindVoicePopup(
                    VoicesListActivity.this,
                    row,
                    voice,
                    displayName,
                    active == null && updateAvail,
                    canSample,
                    isPlaying,
                    active == null && installed);

            row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override
                public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setContentDescription(desc);
                    VoiceDownloadService.TaskInfo curActive = VoiceDownloadService.getActiveTask(voice.id);
                    if (curActive != null) {
                        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                                VoiceListHelper.ACTION_ID_CANCEL_DOWNLOAD,
                                VoicesListActivity.this.getString(
                                        curActive.isUpdate ? R.string.cancel_update_btn : R.string.cancel_download_btn)));
                        VoiceActionDialogHelper.configureLongClickA11y(info, true);
                        return;
                    }
                    boolean canUse = installed && !VoiceListHelper.isCurrentDefaultVoice(
                            VoicesListActivity.this, VoicesListActivity.this.languageSpec, voice);
                    if (updateAvail) {
                        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                                VoiceListHelper.ACTION_ID_UPDATE,
                                VoicesListActivity.this.getString(R.string.voice_action_update)));
                    }
                    if (canSample) {
                        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                                VoiceListHelper.ACTION_ID_SAMPLE,
                                VoicesListActivity.this.getString(
                                        isPlaying ? R.string.voice_action_stop_sample : R.string.voice_action_listen_sample)));
                    }
                    boolean removable = own || installed && !CadenceVoices.isCadence(voice);
                    if (own) {
                        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                                VoiceListHelper.ACTION_ID_EDIT,
                                VoicesListActivity.this.getString(R.string.added_voice_edit)));
                    }
                    if (removable) {
                        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                                VoiceListHelper.ACTION_ID_DELETE,
                                VoicesListActivity.this.getString(R.string.voice_action_delete)));
                    }
                    if (canUse) {
                        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                                VoiceListHelper.ACTION_ID_USE,
                                VoicesListActivity.this.getString(R.string.voice_action_use)));
                    }
                    if (removable) {
                        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                                VoiceListHelper.ACTION_ID_EXPORT,
                                VoicesListActivity.this.getString(R.string.voice_action_export)));
                    }
                    VoiceActionDialogHelper.configureLongClickA11y(info, canUse || updateAvail || canSample || installed || own);
                }

                @Override
                public boolean performAccessibilityAction(View host, int action, Bundle args) {
                    if (action == 0x20 && host != null && host.performLongClick()) {
                        return true;
                    }
                    VoiceDownloadService.TaskInfo curActive = VoiceDownloadService.getActiveTask(voice.id);
                    if (VoiceListHelper.performVoiceAction(
                            VoicesListActivity.this,
                            action,
                            voice,
                            displayName,
                            curActive == null && updateAvail,
                            curActive == null && canSample,
                            curActive == null && installed)) {
                        return true;
                    }
                    return super.performAccessibilityAction(host, action, args);
                }
            });
        }
    }
}
