package org.pbt.fasih;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The default dictionary: its entries can be edited (a copy goes to the user dictionary and is read
 * instead), stopped, and restored one by one or all together. Tap edits; a long press and the
 * screen reader actions offer edit, stop and restore.
 */
public class DefaultDictionaryActivity extends AppCompatActivity {

    private static final int ACTION_EDIT = 1;
    private static final int ACTION_DISABLE = 2;
    private static final int ACTION_RESTORE = 3;

    /** One row: the default term and reading, and what the user made of it. */
    static final class Row {
        final String term;
        final String original;
        String reading;
        int state;
        /** Its place in the whole dictionary: the row keeps it, so a screen reader stays where it was. */
        long id;
        // For the search: in lower case, and without diacritics or hamzas (VoiceSearch.fold).
        final String lowerTerm;
        final String bareTerm;
        private String searched;
        private String lowerReading;
        private String bareReading;

        Row(String term, String original) {
            this.term = term;
            this.original = original;
            this.reading = original;
            this.lowerTerm = term.toLowerCase(Locale.ROOT);
            this.bareTerm = VoiceSearch.fold(term);
        }

        /** Whether the term or its reading has {@code q} (in lower case), or {@code bare} (without diacritics). */
        boolean matches(String q, String bare) {
            if (q.isEmpty()) {
                return true;
            }
            if (!reading.equals(searched)) {
                lowerReading = reading.toLowerCase(Locale.ROOT);
                bareReading = VoiceSearch.fold(reading);
                searched = reading;
            }
            return lowerTerm.contains(q) || lowerReading.contains(q)
                    || !bare.isEmpty() && (bareTerm.contains(bare) || bareReading.contains(bare));
        }
    }

    private DictionaryManager.UserDict dictionary;
    private final List<Row> allRows = new ArrayList<>();
    private final List<Row> shown = new ArrayList<>();
    private RowAdapter adapter;
    private RecyclerView list;
    private TextView empty;
    private MenuItem restoreAllItem;
    private String query = "";
    private boolean loaded;
    private volatile boolean destroyed;
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_default_dictionary);

        MaterialToolbar toolbar = findViewById(R.id.default_dictionary_toolbar);
        if (toolbar != null) {
            setSupportActionBar(toolbar);
            if (getSupportActionBar() != null) {
                getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            }
            toolbar.setNavigationOnClickListener(v -> finish());
        }
        list = findViewById(R.id.rv_default_entries);
        empty = findViewById(R.id.tv_default_empty);
        adapter = new RowAdapter();
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);

        final Context app = getApplicationContext();
        new Thread(() -> {
            DictionaryManager.loadDefault(app);
            final DictionaryManager.UserDict dict = new DictionaryManager.UserDict(app);
            final List<Row> rows = new ArrayList<>();
            for (String[] rule : DictionaryManager.getDefaultWordRules()) {
                Row row = new Row(rule[0], rule[1]);
                row.id = rows.size();
                rows.add(row);
            }
            main.post(() -> {
                if (destroyed) return;
                dictionary = dict;
                allRows.clear();
                allRows.addAll(rows);
                loaded = true;
                refresh();
            });
        }, "fasih-default-dict-screen").start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // The user dictionary may have changed on its own screen.
        if (loaded) {
            refresh();
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        super.onDestroy();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.default_dictionary_options, menu);
        restoreAllItem = menu.findItem(R.id.action_restore_default_dictionary);
        MenuItem searchItem = menu.findItem(R.id.action_default_search);
        if (searchItem != null) {
            androidx.appcompat.widget.SearchView searchView =
                    (androidx.appcompat.widget.SearchView) searchItem.getActionView();
            if (searchView != null) {
                searchView.setQueryHint(getString(R.string.dict_search_hint));
                searchView.setOnQueryTextListener(new androidx.appcompat.widget.SearchView.OnQueryTextListener() {
                    @Override
                    public boolean onQueryTextSubmit(String text) {
                        setQuery(text);
                        return true;
                    }

                    @Override
                    public boolean onQueryTextChange(String text) {
                        setQuery(text);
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
                        setQuery("");
                        return true;
                    }
                });
            }
        }
        updateRestoreAll();
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == R.id.action_restore_default_dictionary) {
            confirmRestoreAll();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void setQuery(String text) {
        query = text != null ? text.trim() : "";
        if (loaded) {
            filter();
        }
    }

    /** Reads the user's choices again, then shows the rows that match the search. */
    private void refresh() {
        Set<String> disabled = DefaultDictHelper.disabled(this);
        Set<String> edited = DefaultDictHelper.edited(this);
        List<DictionaryManager.UserEntry> userEntries = dictionary.getAll();
        for (Row row : allRows) {
            row.reading = row.original;
            if (disabled.contains(row.term)) {
                row.state = DefaultDictHelper.STATE_DISABLED;
            } else if (edited.contains(row.term)) {
                row.state = DefaultDictHelper.STATE_EDITED;
                int index = DefaultDictHelper.userIndexOf(dictionary, row.term);
                if (index >= 0 && index < userEntries.size()) {
                    row.reading = userEntries.get(index).getReplacement();
                }
            } else {
                row.state = DefaultDictHelper.STATE_ORIGINAL;
            }
        }
        filter();
        updateRestoreAll();
    }

    private void filter() {
        shown.clear();
        String q = query.toLowerCase(Locale.ROOT);
        String bare = VoiceSearch.fold(q);
        for (Row row : allRows) {
            if (row.matches(q, bare)) {
                shown.add(row);
            }
        }
        adapter.notifyDataSetChanged();
        boolean none = shown.isEmpty();
        list.setVisibility(none ? View.GONE : View.VISIBLE);
        empty.setVisibility(none ? View.VISIBLE : View.GONE);
    }

    private void updateRestoreAll() {
        if (restoreAllItem != null) {
            restoreAllItem.setEnabled(loaded && DefaultDictHelper.hasChanges(this));
        }
    }

    private void notifyChanged() {
        try {
            LocalBroadcastManager.getInstance(this).sendBroadcast(new Intent(RHVoiceService.ACTION_CONFIG_CHANGE));
        } catch (Exception ignored) {
        }
        // When the speech service is not running, the rules are rebuilt here for its next start.
        final Context app = getApplicationContext();
        new Thread(() -> DictionaryManager.refreshDefaultRules(app), "fasih-default-dict").start();
    }

    private Row rowAt(int position) {
        return position >= 0 && position < shown.size() ? shown.get(position) : null;
    }

    private void perform(int action, Row row) {
        if (row == null || dictionary == null) return;
        if (action == ACTION_EDIT) {
            showEditDialog(row);
        } else if (action == ACTION_DISABLE) {
            DefaultDictHelper.removeCopy(this, dictionary, row.term);
            DefaultDictHelper.setDisabled(this, row.term, true);
            done(row);
        } else if (action == ACTION_RESTORE) {
            DefaultDictHelper.removeCopy(this, dictionary, row.term);
            DefaultDictHelper.setDisabled(this, row.term, false);
            done(row);
        }
    }

    private void done(Row row) {
        refresh();
        notifyChanged();
        announceRow(row);
    }

    /** Says the row's new state, as the row itself is not read again by the screen reader. */
    private void announceRow(Row row) {
        if (list != null) {
            list.announceForAccessibility(describe(this, row));
        }
    }

    private void showEditDialog(final Row row) {
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_dictionary_entry, null);
        EditText etOriginal = dialogView.findViewById(R.id.et_original);
        final EditText etReplacement = dialogView.findViewById(R.id.et_replacement);
        hide(dialogView, R.id.tv_entry_type_label);
        hide(dialogView, R.id.spinner_entry_type);
        hide(dialogView, R.id.tv_regex_help);
        etOriginal.setText(row.term);
        etOriginal.setEnabled(false);
        etReplacement.setText(row.reading);
        DictionaryListen.bind(dialogView);

        final AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dict_edit)
                .setView(dialogView)
                .setPositiveButton(R.string.dict_save, null)
                .setNegativeButton(R.string.dict_cancel, null)
                .create();
        dialog.show();
        View save = dialog.findViewById(android.R.id.button1);
        if (save == null) return;
        save.setOnClickListener(v -> {
            String reading = etReplacement.getText() == null ? "" : etReplacement.getText().toString().trim();
            if (saveEdit(row, reading)) {
                dialog.dismiss();
                done(row);
            }
        });
    }

    /**
     * The edited reading goes to the user dictionary. The user's own entry for the term, if there
     * is one, is updated in place and stays theirs; otherwise a copy is added and marked as made here.
     */
    private boolean saveEdit(Row row, String reading) {
        int index = DefaultDictHelper.userIndexOf(dictionary, row.term);
        boolean ours = DefaultDictHelper.edited(this).contains(row.term);
        if (reading.equals(row.original) && (index < 0 || ours)) {
            // The original reading again: the entry is simply restored, no copy is kept.
            DefaultDictHelper.removeCopy(this, dictionary, row.term);
            DefaultDictHelper.setDisabled(this, row.term, false);
            return true;
        }
        boolean ok;
        if (index >= 0) {
            DictionaryManager.UserEntry entry = dictionary.getAll().get(index);
            ok = VoiceCustomizationHelper.tryUpdateEntry(this, dictionary, index, entry.getOriginal(), reading);
            if (ok && !ours) {
                // The user's own entry: the default entry is not marked as edited.
                DefaultDictHelper.setDisabled(this, row.term, false);
                return true;
            }
        } else {
            ok = VoiceCustomizationHelper.tryAddEntry(this, dictionary, row.term, reading);
        }
        if (ok) {
            DefaultDictHelper.setEdited(this, row.term, true);
            DefaultDictHelper.setDisabled(this, row.term, false);
        }
        return ok;
    }

    private static void hide(View root, int id) {
        View view = root.findViewById(id);
        if (view != null) {
            view.setVisibility(View.GONE);
        }
    }

    private void confirmRestoreAll() {
        if (!DefaultDictHelper.hasChanges(this) || dictionary == null) {
            updateRestoreAll();
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dict_default_restore_all)
                .setMessage(R.string.dict_default_restore_all_confirm)
                .setPositiveButton(R.string.rules_reset_action, (d, which) -> {
                    DefaultDictHelper.restoreAll(this, dictionary);
                    refresh();
                    notifyChanged();
                    Toast.makeText(this, R.string.dict_default_restored, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.dict_cancel, null)
                .show();
    }

    static String stateLabel(Context context, Row row) {
        if (row.state == DefaultDictHelper.STATE_EDITED) {
            return context.getString(R.string.dict_default_state_edited);
        }
        if (row.state == DefaultDictHelper.STATE_DISABLED) {
            return context.getString(R.string.dict_default_state_disabled);
        }
        return null;
    }

    static String describe(Context context, Row row) {
        String state = stateLabel(context, row);
        String text = row.term + ", " + row.reading;
        return state == null ? text : text + ", " + state;
    }

    /** The actions offered for a row: edit, stop (unless stopped), restore (if changed). */
    private List<int[]> actionsFor(Row row) {
        List<int[]> actions = new ArrayList<>();
        actions.add(new int[]{ACTION_EDIT, R.string.dict_edit});
        if (row.state != DefaultDictHelper.STATE_DISABLED) {
            actions.add(new int[]{ACTION_DISABLE, R.string.dict_default_disable});
        }
        if (row.state != DefaultDictHelper.STATE_ORIGINAL) {
            actions.add(new int[]{ACTION_RESTORE, R.string.dict_default_restore_one});
        }
        return actions;
    }

    private static int accessibilityId(int action) {
        return action == ACTION_EDIT ? R.id.action_default_dict_edit
                : action == ACTION_DISABLE ? R.id.action_default_dict_disable : R.id.action_default_dict_restore;
    }

    private void showPopup(View anchor, final Row row) {
        PopupMenu popup = new PopupMenu(anchor.getContext(), anchor);
        Menu menu = popup.getMenu();
        int order = 0;
        for (int[] action : actionsFor(row)) {
            menu.add(Menu.NONE, action[0], order++, action[1]);
        }
        popup.setOnMenuItemClickListener(item -> {
            perform(item.getItemId(), row);
            return true;
        });
        popup.show();
    }

    private final class RowAdapter extends RecyclerView.Adapter<RowAdapter.VH> {
        RowAdapter() {
            setHasStableIds(true);
        }

        @Override
        public long getItemId(int position) {
            Row row = rowAt(position);
            return row == null ? RecyclerView.NO_ID : row.id;
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_dictionary_entry, parent, false);
            return new VH(view);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            Row row = shown.get(position);
            Context context = holder.itemView.getContext();
            String state = stateLabel(context, row);
            holder.tvOriginal.setText(state == null ? row.term : row.term + " (" + state + ")");
            holder.tvReplacement.setText(row.reading);
            holder.tvReplacement.setAlpha(row.state == DefaultDictHelper.STATE_DISABLED ? 0.6f : 1f);
        }

        @Override
        public int getItemCount() {
            return shown.size();
        }

        final class VH extends RecyclerView.ViewHolder {
            final TextView tvOriginal;
            final TextView tvReplacement;

            VH(View view) {
                super(view);
                tvOriginal = view.findViewById(R.id.tv_original);
                tvReplacement = view.findViewById(R.id.tv_replacement);
                view.setOnClickListener(v -> perform(ACTION_EDIT, rowAt(getAdapterPosition())));
                view.setOnLongClickListener(v -> {
                    Row row = rowAt(getAdapterPosition());
                    if (row == null) return false;
                    showPopup(v, row);
                    return true;
                });
                view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                    @Override
                    public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                        super.onInitializeAccessibilityNodeInfo(host, info);
                        Row row = rowAt(getAdapterPosition());
                        if (info == null || row == null) return;
                        Context context = host.getContext();
                        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                                AccessibilityNodeInfo.ACTION_CLICK, context.getString(R.string.dict_edit)));
                        for (int[] action : actionsFor(row)) {
                            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                                    accessibilityId(action[0]), context.getString(action[1])));
                        }
                    }

                    @Override
                    public boolean performAccessibilityAction(View host, int action, Bundle args) {
                        Row row = rowAt(getAdapterPosition());
                        if (row != null) {
                            for (int[] item : actionsFor(row)) {
                                if (accessibilityId(item[0]) == action) {
                                    perform(item[0], row);
                                    return true;
                                }
                            }
                        }
                        return super.performAccessibilityAction(host, action, args);
                    }
                });
            }
        }
    }
}
