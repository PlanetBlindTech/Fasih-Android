package org.pbt.fasih;

import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Spinner;

import com.google.android.material.textfield.TextInputLayout;

/**
 * Binds the entry-type choice and the save button of the add/edit dictionary dialogs after they are
 * shown, so the dialog only closes when the entry was accepted (an invalid entry keeps it open).
 */
public final class DictionaryDialogHelper {
    /** Replace a word with another (the usual entry). */
    public static final int TYPE_REPLACE = 0;
    public static final int TYPE_REGEX = 1;
    /** Text that is never spoken. */
    public static final int TYPE_IGNORE = 2;

    private static final String PREF_LAST_TYPE = "dictionary_last_entry_type";

    private DictionaryDialogHelper() {
    }

    private static String textOf(EditText field) {
        if (field == null || field.getText() == null) {
            return "";
        }
        return field.getText().toString().trim();
    }

    /** The correction as typed: a regex correction keeps its spaces (one space may be the point). */
    private static String rawTextOf(EditText field) {
        if (field == null || field.getText() == null) {
            return "";
        }
        return field.getText().toString();
    }

    private static int typeOf(Dialog dialog) {
        Spinner spinner = dialog.findViewById(R.id.spinner_entry_type);
        int position = spinner == null ? TYPE_REPLACE : spinner.getSelectedItemPosition();
        return position == TYPE_REGEX || position == TYPE_IGNORE ? position : TYPE_REPLACE;
    }

    /** The type of an existing entry. */
    public static int typeOf(DictionaryManager.UserEntry entry) {
        return entry.isRegex() ? TYPE_REGEX : entry.isIgnore() ? TYPE_IGNORE : TYPE_REPLACE;
    }

    /** The type chosen the last time an entry was added (replace at the first use). */
    public static int lastType(Context context) {
        try {
            int saved = PreferenceManager.getDefaultSharedPreferences(context).getInt(PREF_LAST_TYPE, TYPE_REPLACE);
            return saved == TYPE_REGEX || saved == TYPE_IGNORE ? saved : TYPE_REPLACE;
        } catch (Throwable t) {
            return TYPE_REPLACE;
        }
    }

    /**
     * Fills the type list, selects {@code type}, and keeps the fields in step with it: the first
     * field's label, the second field (not needed for text that is never spoken) and the regex help.
     * {@code remember}: the choice becomes the one offered next time an entry is added.
     */
    public static void bindEntryType(final View dialogView, int type, final boolean remember) {
        if (dialogView == null) {
            return;
        }
        final Context context = dialogView.getContext();
        final Spinner spinner = dialogView.findViewById(R.id.spinner_entry_type);
        final TextInputLayout originalLayout = dialogView.findViewById(R.id.layout_original);
        final View replacementLayout = dialogView.findViewById(R.id.layout_replacement);
        final View help = dialogView.findViewById(R.id.tv_regex_help);
        final View listen = dialogView.findViewById(R.id.btn_listen_reading);
        DictionaryListen.bind(dialogView);
        if (spinner == null) {
            return;
        }
        final String[] labels = {
                context.getString(R.string.dict_type_replace),
                context.getString(R.string.dict_regex),
                context.getString(R.string.dict_type_ignore)};
        ArrayAdapter<String> adapter = new ArrayAdapter<>(context, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        applyType(originalLayout, replacementLayout, help, listen, type);
        spinner.setSelection(type, false);
        // the list says its own name with what is chosen; the text above it is only for the eye
        final String title = context.getString(R.string.dict_entry_type) + " ";
        spinner.setContentDescription(title + labels[type]);
        final View label = dialogView.findViewById(R.id.tv_entry_type_label);
        if (label != null) {
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                applyType(originalLayout, replacementLayout, help, listen, position);
                spinner.setContentDescription(title + labels[position]);
                if (remember) {
                    try {
                        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
                        prefs.edit().putInt(PREF_LAST_TYPE, position).apply();
                    } catch (Throwable ignored) {
                    }
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private static void applyType(TextInputLayout original, View replacement, View help, View listen, int type) {
        if (original != null) {
            original.setHint(type == TYPE_REGEX ? R.string.dict_regex_pattern
                    : type == TYPE_IGNORE ? R.string.dict_ignore_text : R.string.dict_original);
        }
        if (replacement != null) {
            replacement.setVisibility(type == TYPE_IGNORE ? View.GONE : View.VISIBLE);
        }
        if (help != null) {
            help.setVisibility(type == TYPE_REGEX ? View.VISIBLE : View.GONE);
        }
        if (listen != null) {
            // nothing is heard for text never spoken, and $1 of a pattern has no text of its own
            listen.setVisibility(type == TYPE_REPLACE ? View.VISIBLE : View.GONE);
        }
    }

    public static void bindAddSave(final DictionaryActivity activity, final Dialog dialog,
                                   final EditText etOriginal, final EditText etReplacement,
                                   final DictionaryManager.UserDict dictionary) {
        if (activity == null || dialog == null) {
            return;
        }
        View save = dialog.findViewById(android.R.id.button1);
        if (save == null) {
            return;
        }
        save.setOnClickListener(v -> {
            int type = typeOf(dialog);
            boolean regex = type == TYPE_REGEX;
            if (VoiceCustomizationHelper.tryAddEntry(activity, dictionary, textOf(etOriginal),
                    regex ? rawTextOf(etReplacement) : textOf(etReplacement), regex, type == TYPE_IGNORE)) {
                activity.onDictionarySaved();
                dialog.dismiss();
            }
        });
    }

    public static void bindEditSave(final DictionaryActivity activity, final Dialog dialog,
                                    final EditText etOriginal, final EditText etReplacement,
                                    final DictionaryManager.UserDict dictionary, final int realIndex) {
        if (activity == null || dialog == null) {
            return;
        }
        View save = dialog.findViewById(android.R.id.button1);
        if (save == null) {
            return;
        }
        save.setOnClickListener(v -> {
            int type = typeOf(dialog);
            boolean regex = type == TYPE_REGEX;
            if (VoiceCustomizationHelper.tryUpdateEntry(activity, dictionary, realIndex, textOf(etOriginal),
                    regex ? rawTextOf(etReplacement) : textOf(etReplacement), regex, type == TYPE_IGNORE)) {
                activity.onDictionarySaved();
                dialog.dismiss();
            }
        });
    }
}
