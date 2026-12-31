package org.pbt.fasih;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

public class DictionaryActivity extends AppCompatActivity implements DictionaryItemActions {

    private static final String TAG = "DictionaryActivity";

    private DictionaryManager.UserDict dictionary;
    private EntryAdapter adapter;
    private RecyclerView rvEntries;
    private TextView tvEmpty;
    private String currentSearchQuery = "";
    private List<DictionaryManager.IndexedUserEntry> displayedEntries = new ArrayList<>();

    private final ActivityResultLauncher<Intent> importLauncher =
        registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                Uri uri = result.getData().getData();
                if (uri != null) {
                    handleImportUri(uri);
                }
            }
        });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_dictionary);

        dictionary = new DictionaryManager.UserDict(this);

        MaterialToolbar toolbar = findViewById(R.id.dictionary_toolbar);
        if (toolbar != null) {
            setSupportActionBar(toolbar);
            if (getSupportActionBar() != null) {
                getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            }
            toolbar.setNavigationOnClickListener(v -> finish());
        }

        rvEntries = findViewById(R.id.rv_entries);
        tvEmpty = findViewById(R.id.tv_empty);
        MaterialButton btnAdd = findViewById(R.id.btn_add_entry);

        adapter = new EntryAdapter(this::showEntryOptionsDialog);
        rvEntries.setLayoutManager(new LinearLayoutManager(this));
        rvEntries.setAdapter(adapter);

        if (btnAdd != null) {
            btnAdd.setOnClickListener(v -> showAddDialog());
        }

        refreshList();

        handleIncomingIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // The default dictionary screen may have added or removed entries.
        if (adapter != null) {
            refreshList();
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.dictionary_options, menu);
        MenuItem searchItem = menu.findItem(R.id.action_search);
        if (searchItem != null) {
            androidx.appcompat.widget.SearchView searchView = (androidx.appcompat.widget.SearchView) searchItem.getActionView();
            if (searchView != null) {
                searchView.setQueryHint(getString(R.string.dict_search_hint));
                searchView.setOnQueryTextListener(new androidx.appcompat.widget.SearchView.OnQueryTextListener() {
                    @Override
                    public boolean onQueryTextSubmit(String query) {
                        currentSearchQuery = query != null ? query.trim() : "";
                        refreshList();
                        return true;
                    }

                    @Override
                    public boolean onQueryTextChange(String newText) {
                        currentSearchQuery = newText != null ? newText.trim() : "";
                        refreshList();
                        return true;
                    }
                });
                searchItem.setOnActionExpandListener(new MenuItem.OnActionExpandListener() {
                    @Override
                    public boolean onMenuItemActionExpand(MenuItem item) {
                        return true;
                    }

                    @Override
                    public boolean onMenuItemActionCollapse(MenuItem item) {
                        currentSearchQuery = "";
                        refreshList();
                        return true;
                    }
                });
            }
        }
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_default_dictionary) {
            startActivity(new Intent(this, DefaultDictionaryActivity.class));
            return true;
        } else if (id == R.id.action_export) {
            exportDictionary();
            return true;
        } else if (id == R.id.action_import) {
            openImportPicker();
            return true;
        } else if (id == R.id.action_delete_all) {
            confirmDeleteAll();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void exportDictionary() {
        File file = dictionary.getFile();
        if (file == null || !file.exists() || file.length() == 0) {
            Toast.makeText(this, R.string.dict_export_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        List<DictionaryManager.UserEntry> all = dictionary.getAll();
        if (all.isEmpty()) {
            Toast.makeText(this, R.string.dict_export_empty, Toast.LENGTH_SHORT).show();
            return;
        }

        try {
            Uri contentUri = FileProvider.getUriForFile(this,
                    getApplicationContext().getPackageName() + ".fileprovider", file);

            Intent shareIntent = new Intent(Intent.ACTION_SEND);
            shareIntent.setType("application/json");
            shareIntent.putExtra(Intent.EXTRA_STREAM, contentUri);
            shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(shareIntent, getString(R.string.dict_export)));
        } catch (Exception e) {
            Log.e(TAG, "Export failed", e);
            Toast.makeText(this, R.string.dict_import_fail, Toast.LENGTH_SHORT).show();
        }
    }

    private void openImportPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");                               // no phone knows a type for NVDA's .dic; the content decides
        try {
            importLauncher.launch(intent);
        } catch (Exception e) {
            Log.e(TAG, "Cannot open file picker", e);
        }
    }

    /** Read whole on a worker thread first (a cloud provider may download it), then added to the dictionary. */
    private void handleImportUri(final Uri uri) {
        final android.content.Context app = getApplicationContext();
        final DictionaryManager.UserDict target = dictionary;
        new Thread(() -> {
            int added = -1;
            final int[] left = {0};
            try (InputStream is = app.getContentResolver().openInputStream(uri)) {
                if (is != null) {
                    byte[] text = DictionaryManager.readUtf8(is, DictionaryManager.MAX_IMPORT_BYTES)
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    added = target.importEntries(new java.io.ByteArrayInputStream(text), left);
                }
            } catch (Exception | OutOfMemoryError e) {
                Log.e(TAG, "Import failed", e);
            }
            final int count = added;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (count >= 0) {
                    notifyDictionaryChanged();
                    if (!isFinishing() && !isDestroyed()) {
                        refreshList();
                    }
                }
                String said = app.getString(count < 0 ? R.string.dict_import_fail : R.string.dict_import_success);
                if (count >= 0 && left[0] > 0) {
                    said += ". " + app.getString(R.string.dict_import_left, left[0]);
                }
                Toast.makeText(app, said, count < 0 || left[0] > 0 ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
            });
        }, "fasih-dict-import").start();
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        Uri data = intent.getData();
        if (Intent.ACTION_VIEW.equals(action) && data != null) {
            handleImportUri(data);
            intent.setAction(null);
            intent.setData(null);
        }
    }

    private void confirmDeleteAll() {
        List<DictionaryManager.UserEntry> all = dictionary.getAll();
        if (all.isEmpty()) {
            Toast.makeText(this, R.string.dict_export_empty, Toast.LENGTH_SHORT).show();
            return;
        }

        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dict_delete_all)
            .setMessage(R.string.dict_delete_all_confirm)
            .setPositiveButton(R.string.dict_delete, (dialog, which) -> {
                dictionary.clearAll();
                refreshList();
                notifyDictionaryChanged();
                Toast.makeText(this, R.string.dict_cleared, Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton(R.string.dict_cancel, null)
            .show();
    }

    private void refreshList() {
        displayedEntries = dictionary.search(currentSearchQuery != null ? currentSearchQuery : "");
        adapter.submitList(displayedEntries);
        if (displayedEntries.isEmpty()) {
            rvEntries.setVisibility(View.GONE);
            tvEmpty.setVisibility(View.VISIBLE);
        } else {
            rvEntries.setVisibility(View.VISIBLE);
            tvEmpty.setVisibility(View.GONE);
        }
    }

    private void notifyDictionaryChanged() {
        try {
            LocalBroadcastManager.getInstance(this).sendBroadcast(new Intent(RHVoiceService.ACTION_CONFIG_CHANGE));
        } catch (Exception ignored) {}
    }

    private void showAddDialog() {
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_dictionary_entry, null);
        TextInputEditText etOriginal = dialogView.findViewById(R.id.et_original);
        TextInputEditText etReplacement = dialogView.findViewById(R.id.et_replacement);
        DictionaryDialogHelper.bindEntryType(dialogView, DictionaryDialogHelper.lastType(this), true);

        // The save button is bound after show() so an invalid entry keeps the dialog open.
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dict_add)
            .setView(dialogView)
            .setPositiveButton(R.string.dict_save, null)
            .setNegativeButton(R.string.dict_cancel, null)
            .create();
        dialog.show();
        DictionaryDialogHelper.bindAddSave(this, dialog, etOriginal, etReplacement, dictionary);
    }

    private void showEditDialog(int realIndex, DictionaryManager.UserEntry entry) {
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_dictionary_entry, null);
        TextInputEditText etOriginal = dialogView.findViewById(R.id.et_original);
        TextInputEditText etReplacement = dialogView.findViewById(R.id.et_replacement);

        etOriginal.setText(entry.getOriginal());
        etReplacement.setText(entry.getReplacement());
        DictionaryDialogHelper.bindEntryType(dialogView, DictionaryDialogHelper.typeOf(entry), false);

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dict_edit)
            .setView(dialogView)
            .setPositiveButton(R.string.dict_save, null)
            .setNegativeButton(R.string.dict_cancel, null)
            .create();
        dialog.show();
        DictionaryDialogHelper.bindEditSave(this, dialog, etOriginal, etReplacement, dictionary, realIndex);
    }

    /** Called by {@link DictionaryDialogHelper} after an entry was added or updated. */
    public void onDictionarySaved() {
        refreshList();
        notifyDictionaryChanged();
    }

    @Override
    public void editAt(int displayPosition) {
        if (displayPosition < 0 || displayPosition >= displayedEntries.size()) return;
        DictionaryManager.IndexedUserEntry indexed = displayedEntries.get(displayPosition);
        showEditDialog(indexed.getIndex(), indexed.getEntry());
    }

    @Override
    public void deleteAt(int displayPosition) {
        if (displayPosition < 0 || displayPosition >= displayedEntries.size()) return;
        dictionary.delete(displayedEntries.get(displayPosition).getIndex());
        refreshList();
        notifyDictionaryChanged();
        Toast.makeText(this, R.string.dict_deleted, Toast.LENGTH_SHORT).show();
    }

    private void showEntryOptionsDialog(int displayPosition) {
        if (displayPosition < 0 || displayPosition >= displayedEntries.size()) return;
        DictionaryManager.IndexedUserEntry indexed = displayedEntries.get(displayPosition);
        int realIndex = indexed.getIndex();
        DictionaryManager.UserEntry entry = indexed.getEntry();

        CharSequence[] options = new CharSequence[]{
            getString(R.string.dict_edit),
            getString(R.string.dict_delete)
        };

        new MaterialAlertDialogBuilder(this)
            .setTitle(entry.getOriginal())
            .setItems(options, (dialog, which) -> {
                if (which == 0) {
                    showEditDialog(realIndex, entry);
                } else if (which == 1) {
                    dictionary.delete(realIndex);
                    refreshList();
                    notifyDictionaryChanged();
                }
            })
            .setNegativeButton(R.string.dict_cancel, null)
            .show();
    }

    public interface OnItemLongClickListener {
        void onItemLongClick(int position);
    }

    public static class EntryAdapter extends RecyclerView.Adapter<EntryAdapter.VH> {
        private final OnItemLongClickListener listener;
        private List<DictionaryManager.IndexedUserEntry> items = new ArrayList<>();

        public EntryAdapter(OnItemLongClickListener listener) {
            this.listener = listener;
            // An entry keeps its row when the list is filled again, so a screen reader stays where it was.
            setHasStableIds(true);
        }

        /** The number given to an entry: by its text, and by its order among entries with the same text. */
        private final java.util.Map<String, Long> known = new java.util.HashMap<>();
        private long[] ids = new long[0];

        public void submitList(List<DictionaryManager.IndexedUserEntry> newItems) {
            this.items = new ArrayList<>(newItems);
            java.util.Map<String, Integer> seen = new java.util.HashMap<>();
            ids = new long[items.size()];
            for (int i = 0; i < ids.length; i++) {
                String text = items.get(i).getEntry().getOriginal();
                Integer before = seen.get(text);
                int order = before == null ? 0 : before;
                seen.put(text, order + 1);
                String key = order + "\u0000" + text;
                Long id = known.get(key);
                if (id == null) {
                    id = (long) known.size();
                    known.put(key, id);
                }
                ids[i] = id;
            }
            notifyDataSetChanged();
        }

        @Override
        public long getItemId(int position) {
            return position >= 0 && position < ids.length ? ids[position] : RecyclerView.NO_ID;
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_dictionary_entry, parent, false);
            return new VH(view, listener);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            DictionaryManager.UserEntry entry = items.get(position).getEntry();
            android.content.Context context = holder.itemView.getContext();
            holder.tvOriginal.setText(entry.isRegex()
                    ? context.getString(R.string.dict_regex_item, entry.getOriginal()) : entry.getOriginal());
            String replacement = entry.getReplacement();
            holder.tvReplacement.setText("← " + (entry.isIgnore() ? context.getString(R.string.dict_ignored)
                    : entry.isRegex() && replacement.trim().isEmpty()
                    ? context.getString(R.string.dict_regex_removes) : replacement));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        public static class VH extends RecyclerView.ViewHolder {
            final TextView tvOriginal;
            final TextView tvReplacement;

            VH(View view, OnItemLongClickListener listener) {
                super(view);
                tvOriginal = view.findViewById(R.id.tv_original);
                tvReplacement = view.findViewById(R.id.tv_replacement);
                DictionaryItemHelper.bindViewHolder(view, this, listener);
            }
        }
    }
}
