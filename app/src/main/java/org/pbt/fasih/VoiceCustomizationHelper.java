package org.pbt.fasih;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import java.util.ArrayList;
import java.util.List;

/**
 * The voices preferred for numbers, signs, emojis and other letters (the cards of the voice customization screen),
 * the app's own rate and pitch limits, and the validation of user dictionary entries.
 */
public final class VoiceCustomizationHelper {
    static final String CONTEXT_AUTO = "context_auto";
    static final String PREF_NUMBERS_VOICE = "voice_for_numbers";
    private static final String PREF_EMOJIS_VOICE = "voice_for_emojis";

    /** One choice of the voice pickers: a voice (engine name) or reading by context. */
    private static final class VoiceOption {
        final String key;
        final String label;

        VoiceOption(String key, String label) {
            this.key = key;
            this.label = label;
        }
    }

    private VoiceCustomizationHelper() {
    }

    /** Kept for callers; the settings are read when needed. */
    public static void syncSettings(Context context) {
    }

    private static boolean screenReaderControlsRateAndPitch(Context context) {
        if (context != null) {
            try {
                return PreferenceManager.getDefaultSharedPreferences(context).getBoolean("allow_screen_reader_rate_pitch", true);
            } catch (Throwable ignored) {
            }
        }
        return true;
    }

    /** The screen reader's rate when it controls the rate, else the app's; limited to 0.2–8. */
    public static double calculatePrimaryRate(Context context, double appRate, double requestRate) {
        double rate = screenReaderControlsRateAndPitch(context) ? requestRate : appRate * appRateBoost(context);
        return Math.min(8.0, Math.max(0.2, rate));
    }

    /** {@link VoiceSettings#RATE_BOOST_FACTOR} while "double the speech rate" is on, else 1. */
    private static double appRateBoost(Context context) {
        if (context != null) {
            try {
                if (PreferenceManager.getDefaultSharedPreferences(context).getBoolean("rate_boost", false)) {
                    return VoiceSettings.RATE_BOOST_FACTOR;
                }
            } catch (Throwable ignored) {
            }
        }
        return 1.0;
    }

    /** The screen reader's pitch when it controls the pitch, else the app's; limited to 0.3–2.5. */
    public static double calculatePrimaryPitch(Context context, double appPitch, double requestPitch) {
        double pitch = screenReaderControlsRateAndPitch(context) ? requestPitch : appPitch;
        return Math.min(2.5, Math.max(0.3, pitch));
    }

    public static String formatEnglishDigitsIfNeeded(String text) {
        return text == null ? null : ArabicTextNormalizer.foldDigits(text);
    }

    /** Adds a dictionary entry after checking it; shows why when it is refused. */
    public static boolean tryAddEntry(Context context, DictionaryManager.UserDict dict, String original, String replacement) {
        return tryAddEntry(context, dict, original, replacement, false);
    }

    /** Adds an entry, plain or regular expression, after checking it; shows why when it is refused. */
    public static boolean tryAddEntry(Context context, DictionaryManager.UserDict dict, String original,
                                      String replacement, boolean regex) {
        return tryAddEntry(context, dict, original, replacement, regex, false);
    }

    /** Adds an entry of any of the three kinds (replace, regular expression, never spoken). */
    public static boolean tryAddEntry(Context context, DictionaryManager.UserDict dict, String original,
                                      String replacement, boolean regex, boolean ignore) {
        String from = original != null ? original.trim() : "";
        String to = ignore ? "" : regex ? RegexRuleHelper.cleanReplacement(replacement) : (replacement != null ? replacement.trim() : "");
        if (!isValidEntry(context, dict, from, to, -1, regex, ignore)) {
            return false;
        }
        if (dict != null) {
            dict.add(from, to, regex, ignore);
        }
        return true;
    }

    /** Changes entry {@code index} after checking it; shows why when it is refused. */
    public static boolean tryUpdateEntry(Context context, DictionaryManager.UserDict dict, int index,
                                         String original, String replacement) {
        return tryUpdateEntry(context, dict, index, original, replacement, false);
    }

    public static boolean tryUpdateEntry(Context context, DictionaryManager.UserDict dict, int index,
                                         String original, String replacement, boolean regex) {
        return tryUpdateEntry(context, dict, index, original, replacement, regex, false);
    }

    public static boolean tryUpdateEntry(Context context, DictionaryManager.UserDict dict, int index,
                                         String original, String replacement, boolean regex, boolean ignore) {
        String from = original != null ? original.trim() : "";
        String to = ignore ? "" : regex ? RegexRuleHelper.cleanReplacement(replacement) : (replacement != null ? replacement.trim() : "");
        if (!isValidEntry(context, dict, from, to, index, regex, ignore)) {
            return false;
        }
        if (dict != null) {
            dict.update(index, from, to, regex, ignore);
        }
        return true;
    }

    /**
     * Both fields filled, the replacement different from the term, and no other entry (other than
     * {@code skipIndex}) for the same term, written the same way or differing only in diacritics.
     */
    private static boolean isValidEntry(Context context, DictionaryManager.UserDict dict, String from, String to,
                                        int skipIndex, boolean regex, boolean ignore) {
        if (from.isEmpty() || (to.isEmpty() && !regex && !ignore)) {
            toast(context, R.string.dict_err_empty_fields);
            return false;
        }
        if (!ignore && from.equals(to)) {
            toast(context, R.string.dict_err_same_text);
            return false;
        }
        if (regex) {
            int problem = RegexRuleHelper.check(from, to);
            if (problem != RegexRuleHelper.OK) {
                toast(context, problem == RegexRuleHelper.ERR_SLOW ? R.string.dict_err_regex_slow
                        : problem == RegexRuleHelper.ERR_GROUP ? R.string.dict_err_regex_group
                        : R.string.dict_err_regex_invalid);
                return false;
            }
        }
        List<DictionaryManager.UserEntry> entries = dict != null ? dict.getAll() : null;
        if (entries == null) {
            return true;
        }
        String normalized = regex ? "" : UserDictEngine.normalizeForDuplicateCheck(from);
        for (int i = 0; i < entries.size(); i++) {
            DictionaryManager.UserEntry entry = entries.get(i);
            if (i == skipIndex || entry == null || entry.isRegex() != regex) {
                continue;
            }
            boolean duplicate = from.equals(entry.getOriginal())
                    || (!normalized.isEmpty() && normalized.equals(UserDictEngine.normalizeForDuplicateCheck(entry.getOriginal())));
            if (duplicate) {
                toast(context, R.string.dict_err_duplicate);
                return false;
            }
        }
        return true;
    }

    private static void toast(Context context, int message) {
        if (context != null) {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
        }
    }

    /** "By context" first, then every installed voice. */
    private static List<VoiceOption> buildVoiceOptions(Context context) {
        List<VoiceOption> options = new ArrayList<>();
        options.add(new VoiceOption(CONTEXT_AUTO, context != null
                ? context.getString(R.string.voice_context_auto) : "Read according to text context (default)"));
        if (context != null) {
            java.util.Map<String, VoiceCatalogData.VoiceSpec> specs = VoicePackHelper.specsById(context);
            for (VoiceCatalog.InstalledVoice voice : VoiceCatalog.getInstalledAllVoices(context)) {
                options.add(new VoiceOption(voice.engineName, VoiceSelectorHelper.pickerLabel(context, voice, specs)));
            }
        }
        return options;
    }

    /** The label of a stored choice; an unknown or missing voice shows as "by context". */
    public static String getDisplayName(Context context, String key) {
        List<VoiceOption> options = buildVoiceOptions(context);
        if (key != null && !CONTEXT_AUTO.equalsIgnoreCase(key)) {
            for (int i = 1; i < options.size(); i++) {
                if (options.get(i).key.equalsIgnoreCase(key)) {
                    return options.get(i).label;
                }
            }
        }
        return options.get(0).label;
    }

    /** Tells the speech service that a setting changed. */
    public static void notifyChange(Activity activity) {
        if (activity == null) {
            return;
        }
        try {
            LocalBroadcastManager.getInstance(activity).sendBroadcast(new Intent(RHVoiceService.ACTION_CONFIG_CHANGE));
        } catch (Throwable ignored) {
        }
    }

    /** The card, its text and its title of every writing system, in the order of {@link ScriptVoices#KEYS}; those after them share a title and have their cards made when needed. */
    private static final int[][] SCRIPT_CARDS = {
            {R.id.card_cyrillic_voice, R.id.tv_cyrillic_voice_title, R.string.voice_for_cyrillic_title},
            {R.id.card_devanagari_voice, R.id.tv_devanagari_voice_title, R.string.voice_for_devanagari_title},
            {R.id.card_korean_voice, R.id.tv_korean_voice_title, R.string.voice_for_korean_title},
            {R.id.card_japanese_voice, R.id.tv_japanese_voice_title, R.string.voice_for_japanese_title},
            {R.id.card_georgian_voice, R.id.tv_georgian_voice_title, R.string.voice_for_georgian_title},
            {R.id.card_greek_voice, R.id.tv_greek_voice_title, R.string.voice_for_greek_title},
            {R.id.card_sinhala_voice, R.id.tv_sinhala_voice_title, R.string.voice_for_sinhala_title},
            {R.id.card_chinese_voice, R.id.tv_chinese_voice_title, R.string.voice_for_chinese_title},
            {R.id.card_hebrew_voice, R.id.tv_hebrew_voice_title, R.string.voice_for_hebrew_title}};

    /** The installed voices of a writing system, then "none". */
    private static List<VoiceOption> scriptOptions(Context context, int k) {
        List<VoiceOption> options = new ArrayList<>();
        java.util.Map<String, VoiceCatalogData.VoiceSpec> specs = VoicePackHelper.specsById(context);
        for (VoiceCatalog.InstalledVoice voice : ScriptVoices.installed(context, k)) {
            options.add(new VoiceOption(voice.engineName, VoiceSelectorHelper.pickerLabel(context, voice, specs)));
        }
        options.add(new VoiceOption(ScriptVoices.NONE, context.getString(R.string.voice_for_script_none)));
        return options;
    }

    private static void showScriptDialog(Activity activity, int k) {
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle(scriptTitle(activity, k));
        String chosen = ScriptVoices.chosen(activity, k);
        showVoiceChoice(activity, builder, ScriptVoices.KEYS[k], scriptOptions(activity, k), chosen != null ? chosen : ScriptVoices.NONE);
    }

    private static String scriptTitle(Context context, int k) {
        return k < SCRIPT_CARDS.length ? context.getString(SCRIPT_CARDS[k][2])
                : context.getString(R.string.voice_for_script_title, new java.util.Locale(ScriptVoices.system(k)).getDisplayLanguage(UnitsPackageHelper.getAppLocale(context)));
    }

    /** The card of a writing system; for one without a place in the screen it is made once a voice reads it. */
    private static View scriptCard(final Activity activity, final int k, boolean make) {
        if (k < SCRIPT_CARDS.length) {
            return activity.findViewById(SCRIPT_CARDS[k][0]);
        }
        View last = activity.findViewById(SCRIPT_CARDS[SCRIPT_CARDS.length - 1][0]);
        if (last == null || !(last.getParent() instanceof android.view.ViewGroup)) {
            return null;
        }
        android.view.ViewGroup list = (android.view.ViewGroup) last.getParent();
        String tag = ScriptVoices.KEYS[k];
        View card = list.findViewWithTag(tag);
        if (card == null && make) {
            card = LayoutInflater.from(activity).inflate(R.layout.item_script_voice, list, false);
            card.setTag(tag);
            card.setOnClickListener(v -> showScriptDialog(activity, k));
            list.addView(card);
        }
        return card;
    }

    /** A card for every writing system that an installed voice reads and the secondary voice does not. */
    private static void updateScriptCards(Activity activity) {
        for (int k = 0; k < ScriptVoices.KEYS.length; k++) {
            boolean show = ScriptVoices.canChoose(activity, k);
            View card = scriptCard(activity, k, show);
            if (card == null) {
                continue;
            }
            card.setVisibility(show ? View.VISIBLE : View.GONE);
            TextView title = k < SCRIPT_CARDS.length ? activity.<TextView>findViewById(SCRIPT_CARDS[k][1]) : card.<TextView>findViewById(R.id.tv_script_voice_title);
            if (!show || title == null) {
                continue;
            }
            String chosen = ScriptVoices.chosen(activity, k);
            String label = activity.getString(R.string.voice_for_script_none);
            for (VoiceOption option : scriptOptions(activity, k)) {
                label = option.key.equalsIgnoreCase(chosen) ? option.label : label;
            }
            title.setText(scriptTitle(activity, k) + ": " + label);
        }
    }

    /** Binds the cards of the voice customization screen. */
    public static void setupVoiceCards(final Activity activity) {
        if (activity == null) {
            return;
        }
        View numbers = activity.findViewById(R.id.card_numbers_voice);
        if (numbers != null) {
            numbers.setOnClickListener(v -> showNumbersDialog(activity));
        }
        View symbols = activity.findViewById(R.id.card_symbols_voice);
        if (symbols != null) {
            symbols.setOnClickListener(v -> showSymbolsDialog(activity));
        }
        View emojis = activity.findViewById(R.id.card_emojis_voice);
        if (emojis != null) {
            emojis.setOnClickListener(v -> showEmojisDialog(activity));
        }
        for (int k = 0; k < SCRIPT_CARDS.length; k++) {
            final int system = k;
            View card = activity.findViewById(SCRIPT_CARDS[k][0]);
            if (card != null) {
                card.setOnClickListener(v -> showScriptDialog(activity, system));
            }
        }
        updateVoiceCards(activity);
    }

    private static View buildNoteHeader(Activity activity, int title, int body) {
        View header = LayoutInflater.from(activity).inflate(R.layout.dialog_note_header, null);
        TextView titleView = header.findViewById(R.id.tv_dialog_note_title);
        if (titleView != null) {
            titleView.setText(title);
            androidx.core.view.ViewCompat.setAccessibilityHeading(titleView, true);
        }
        TextView bodyView = header.findViewById(R.id.tv_dialog_note_body);
        if (bodyView != null) {
            bodyView.setText(body);
        }
        return header;
    }

    /** The voice for emojis; its title explains the screen reader setting this needs. */
    public static void showEmojisDialog(Activity activity) {
        if (activity == null) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setCustomTitle(buildNoteHeader(activity, R.string.emojis_voice_title, R.string.emoji_voice_dialog_note));
        showVoiceChoice(activity, builder, PREF_EMOJIS_VOICE, emojiOptions(activity),
                PreferenceManager.getDefaultSharedPreferences(activity).getString(PREF_EMOJIS_VOICE, CONTEXT_AUTO),
                activity.getString(R.string.emojis_voice_title));
    }

    /** A voice of their own, which has them in its language; without one they are in the phone's language, wherever they stand. */
    private static List<VoiceOption> emojiOptions(Context context) {
        List<VoiceOption> options = buildVoiceOptions(context);
        options.set(0, new VoiceOption(CONTEXT_AUTO, context.getString(R.string.voice_phone_language)));
        return options;
    }

    private static String labelOf(List<VoiceOption> options, String key) {
        for (VoiceOption option : options) {
            if (option.key.equalsIgnoreCase(key)) {
                return option.label;
            }
        }
        return options.get(0).label;
    }

    public static void showNumbersDialog(Activity activity) {
        if (activity == null) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle(R.string.numbers_voice_title);
        showVoiceChoice(activity, builder, PREF_NUMBERS_VOICE);
    }

    /** The voice for signs and punctuation, the main or the secondary one: their names are in its language. */
    static void showSymbolsDialog(Activity activity) {
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle(R.string.symbols_voice_title);
        showVoiceChoice(activity, builder, SymbolNames.PREF_VOICE, symbolOptions(activity));
    }

    private static List<VoiceOption> symbolOptions(Context context) {
        List<VoiceOption> options = new ArrayList<>();
        options.add(new VoiceOption(CONTEXT_AUTO, context.getString(R.string.voice_context_auto)));
        options.add(new VoiceOption(SymbolNames.PRIMARY, context.getString(R.string.voice_primary)));
        options.add(new VoiceOption(SymbolNames.SECONDARY, context.getString(R.string.voice_secondary)));
        return options;
    }

    private static void showVoiceChoice(final Activity activity, AlertDialog.Builder builder, final String prefKey) {
        showVoiceChoice(activity, builder, prefKey, buildVoiceOptions(activity));
    }

    private static void showVoiceChoice(final Activity activity, AlertDialog.Builder builder, final String prefKey,
                                        final List<VoiceOption> options) {
        showVoiceChoice(activity, builder, prefKey, options,
                PreferenceManager.getDefaultSharedPreferences(activity).getString(prefKey, CONTEXT_AUTO));
    }

    private static void showVoiceChoice(final Activity activity, AlertDialog.Builder builder, final String prefKey,
                                        final List<VoiceOption> options, String current) {
        showVoiceChoice(activity, builder, prefKey, options, current, null);
    }

    /** {@code windowName}: what a screen reader says as the dialog opens, when its title is a view of its own. */
    private static void showVoiceChoice(final Activity activity, AlertDialog.Builder builder, final String prefKey,
                                        final List<VoiceOption> options, String current, String windowName) {
        CharSequence[] labels = new CharSequence[options.size()];
        int selected = 0;
        for (int i = 0; i < options.size(); i++) {
            labels[i] = options.get(i).label;
            if (options.get(i).key.equalsIgnoreCase(current)) {
                selected = i;
            }
        }
        builder.setSingleChoiceItems(labels, selected, (dialog, which) -> {
            if (which >= 0 && which < options.size()) {
                PreferenceManager.getDefaultSharedPreferences(activity).edit()
                        .putString(prefKey, options.get(which).key).apply();
                updateVoiceCards(activity);
                notifyChange(activity);
            }
            if (dialog != null) {
                dialog.dismiss();
            }
        });
        builder.setNegativeButton(R.string.cancel, null);
        AlertDialog shown = builder.create();
        if (windowName != null) {
            shown.setTitle(windowName);
        }
        shown.show();
    }

    /** Shows the current choices; the emoji voice only while emojis are read, that of signs only with a secondary voice. */
    public static void updateVoiceCards(Activity activity) {
        if (activity == null) {
            return;
        }
        updateScriptCards(activity);
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
        View emojisCard = activity.findViewById(R.id.card_emojis_voice);
        if (emojisCard != null) {
            emojisCard.setVisibility(prefs.getBoolean(DictionaryManager.PREF_READ_EMOJIS, true) ? View.VISIBLE : View.GONE);
        }
        TextView numbersTitle = activity.findViewById(R.id.tv_numbers_voice_title);
        if (numbersTitle != null) {
            numbersTitle.setText(activity.getString(R.string.numbers_voice_title) + ": "
                    + getDisplayName(activity, prefs.getString(PREF_NUMBERS_VOICE, CONTEXT_AUTO)));
        }
        View symbolsCard = activity.findViewById(R.id.card_symbols_voice);
        if (symbolsCard != null) {
            boolean two = SymbolNames.canChoose(activity);
            symbolsCard.setVisibility(two ? View.VISIBLE : View.GONE);
            TextView symbolsTitle = activity.findViewById(R.id.tv_symbols_voice_title);
            if (two && symbolsTitle != null) {
                String chosen = prefs.getString(SymbolNames.PREF_VOICE, CONTEXT_AUTO);
                List<VoiceOption> options = symbolOptions(activity);
                String label = options.get(0).label;
                for (VoiceOption option : options) {
                    label = option.key.equals(chosen) ? option.label : label;
                }
                symbolsTitle.setText(activity.getString(R.string.symbols_voice_title) + ": " + label);
            }
        }
        TextView emojisTitle = activity.findViewById(R.id.tv_emojis_voice_title);
        if (emojisTitle != null) {
            emojisTitle.setText(activity.getString(R.string.emojis_voice_title) + ": "
                    + labelOf(emojiOptions(activity), prefs.getString(PREF_EMOJIS_VOICE, CONTEXT_AUTO)));
        }
    }
}
