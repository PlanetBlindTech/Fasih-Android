package org.pbt.fasih;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * "Customize pronunciation rules": every rule the reading follows that a user may want to change,
 * described once here (key, kind, default, allowed values, label, explanation and when it applies).
 * The settings screen, export, import and "restore defaults" are all built from this list, and
 * the reading code asks {@link #on}, {@link #pauseMs}, {@link #pauseMode} and {@link #choice} for the values.
 * While "use custom pronunciation rules" ({@link #PREF_CUSTOM}) is off, every rule reads as its
 * default and the stored values are kept for when it is turned on again.
 *
 * <p>Conflicts cannot arise: a rule that only makes sense with another one is hidden while that
 * one does not allow it (a pause length while the mark is read without a pause, the US date order
 * while dates are not read), and choices are offered only where they differ in effect ("pause and
 * keep the vowel" appears only while words are given a sukoon at pauses).</p>
 */
final class PronunciationRules {
    static final String FILE_TYPE = "fasih-pronunciation-rules";
    static final int FILE_VERSION = 1;

    /** "Use custom pronunciation rules" (text preprocessing settings); also the "custom" field of a rules file. */
    static final String PREF_CUSTOM = "custom_pronunciation_rules";

    // Pause behaviour at a mark.
    static final String MODE_STOP = "stop";
    static final String MODE_KEEP = "keep";
    static final String MODE_CONNECT = "connect";

    // Marks with a behaviour and a length, and boundaries with a length only.
    static final String COMMA = "comma";
    static final String PERIOD = "period";
    static final String QUESTION = "question";
    static final String EXCLAMATION = "exclamation";
    static final String SEMICOLON = "semicolon";
    static final String COLON = "colon";
    static final String ELLIPSIS = "ellipsis";
    static final String DASH = "dash";
    static final String BRACKET = "bracket";
    static final String NEWLINE = "newline";
    static final String PARAGRAPH = "paragraph";
    static final String LIST = "list";

    static final String PAUSE_SUKOON = "pause_sukoon";
    /** The ends of the words inside a sentence; its last word has PAUSE_SUKOON. */
    static final String ENDINGS = "rule.word_endings";
    static final String ENDINGS_FULL = "full";
    static final String ENDINGS_LIGHT = "light";
    static final String ENDINGS_SUKOON = "sukoon";
    /** Two switches that became {@link #ENDINGS}. */
    private static final String WAS_FULL_CASE = "full_case_endings";
    private static final String WAS_SUKOON_ALL = "rule.sukoon_all";
    static final String NUMBER_CASE = "rule.number_case";
    static final String CODES = "rule.codes";
    static final String PHRASE_BREAKS = "rule.phrase_breaks";
    static final String PHRASE_AMOUNT = "rule.phrase_breaks.amount";
    static final String WASL = "rule.wasl";
    /** أردتُ said أرتُّ, and مِن رَّبِّهِم of a mushaf said مِرَّبِّهِم. */
    static final String IDGHAM = "rule.idgham";
    static final String TITLE_DR = "rule.title_dr";
    static final String DATES = "rule.dates";
    static final String DATES_US = "rule.dates_us";
    /** The names of the Gregorian months: {@link MonthNames}. */
    static final String MONTHS = "rule.months";
    static final String ROMAN = "rule.roman";
    static final String CURRENCY_CODES = "rule.currency_codes";
    static final String DEGREES = "rule.degrees";
    static final String DURATIONS = "rule.durations";
    static final String DECORATED = "rule.decorated";
    static final String OTHER_SCRIPT = "rule.other_script";
    static final String HONORIFICS = "rule.honorifics";
    static final String HIJRI = "rule.hijri";
    static final String PROOFREADING = "rule.proofreading";
    static final String TAMYIZ = "rule.tamyiz";
    static final String DUAL = "rule.dual";
    static final String PAGE_PART = "rule.page_part";
    static final String NEGATIVE = "rule.negative";
    static final String RANGES = "rule.ranges";
    static final String UNITS = "rule.units";
    static final String LIST_LETTERS = "rule.list_letters";
    static final String QURAN_PAUSE_NAMES = "rule.quran_pause_names";
    static final String QURAN_PAUSE = "rule.quran_pause";
    static final String QURAN_MUSHAF = "rule.quran_mushaf";
    static final String QURAN_ATTACHED = "rule.quran_attached";

    static final String AMOUNT_FEW = "few";
    static final String AMOUNT_NORMAL = "normal";
    static final String AMOUNT_MANY = "many";

    // The sections of the rules screen, in order.
    static final String GROUP_PAUSES = "pauses";
    static final String GROUP_PUNCTUATION = "punctuation";
    static final String GROUP_DATES = "dates";
    static final String GROUP_NUMBERS = "numbers";
    static final String GROUP_SYMBOLS = "symbols";
    static final String GROUP_QURAN = "quran";
    static final String[] GROUPS = {GROUP_PAUSES, GROUP_PUNCTUATION, GROUP_DATES, GROUP_NUMBERS, GROUP_SYMBOLS, GROUP_QURAN};

    /** The shortest and longest pause a person can type as a custom length, in milliseconds. */
    static final int CUSTOM_MS_MIN = 10;
    static final int CUSTOM_MS_MAX = 5000;

    /** Whether {@code key} is the length of a pause (the one rule that also takes a typed value). */
    static boolean isPauseLengthKey(String key) {
        return key != null && key.startsWith("rule.pause.") && key.endsWith(".ms");
    }

    /** A typed pause length, or -1 when {@code text} is not a whole number in range. */
    static int parseCustomMs(String text) {
        try {
            int ms = Integer.parseInt(text.trim());
            return ms >= CUSTOM_MS_MIN && ms <= CUSTOM_MS_MAX ? ms : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Lengths offered for every pause, besides the mark's own default. */
    private static final int[] STANDARD_MS = {50, 100, 150, 200, 300, 400, 500, 600, 800, 1000, 1200};

    /** Mark, its default length, and whether it has a behaviour (pause, keep the vowel, join). */
    private static final Object[][] MARKS = {
            {COMMA, 200, true, R.string.rule_mark_comma},
            {PERIOD, 430, true, R.string.rule_mark_period},
            {QUESTION, 430, true, R.string.rule_mark_question},
            {EXCLAMATION, 430, true, R.string.rule_mark_exclamation},
            {SEMICOLON, 300, true, R.string.rule_mark_semicolon},
            {COLON, 300, true, R.string.rule_mark_colon},
            {ELLIPSIS, 300, true, R.string.rule_mark_ellipsis},
            {DASH, 150, true, R.string.rule_mark_dash},
            {BRACKET, 130, true, R.string.rule_mark_bracket},
            {NEWLINE, 500, true, R.string.rule_mark_newline},
            {PARAGRAPH, 720, false, R.string.rule_mark_paragraph},
            {LIST, 160, false, R.string.rule_mark_list},
    };

    /** A punctuation mark of the rules screen: its name, and whether it has a behaviour besides its length. */
    static final class Mark {
        final String name;
        final boolean hasMode;
        final int titleRes;

        Mark(Object[] row) {
            name = (String) row[0];
            hasMode = (Boolean) row[2];
            titleRes = (Integer) row[3];
        }
    }

    /** The marks in the order of the screen. */
    static List<Mark> marks() {
        List<Mark> out = new ArrayList<>();
        for (Object[] row : MARKS) {
            out.add(new Mark(row));
        }
        return out;
    }

    interface Values {
        boolean bool(String key);

        String str(String key);
    }

    interface Condition {
        boolean test(Values values);
    }

    interface Text {
        String get(Context context);
    }

    /** Values and their labels for a choice, given the current settings. */
    interface Options {
        String[][] get(Context context, Values values);
    }

    static final class Rule {
        final String key;
        final String group;
        final boolean isSwitch;
        final Object defaultValue;
        final Text title;
        final Text summary;
        final Options options;
        final Condition visible;
        /** Every value a choice can store (for checking imported files). */
        final String[] allValues;

        Rule(String key, String group, boolean isSwitch, Object defaultValue, Text title, Text summary,
             Options options, Condition visible, String[] allValues) {
            this.key = key;
            this.group = group;
            this.isSwitch = isSwitch;
            this.defaultValue = defaultValue;
            this.title = title;
            this.summary = summary;
            this.options = options;
            this.visible = visible;
            this.allValues = allValues;
        }
    }

    private static final List<Rule> RULES = buildRules();

    static List<Rule> all() {
        return RULES;
    }

    private static Text res(final int id) {
        return context -> context.getString(id);
    }

    private static Rule toggle(String key, String group, boolean def, int title, int summary, Condition visible) {
        return new Rule(key, group, true, def, res(title), summary != 0 ? res(summary) : null, null,
                visible, null);
    }

    static String modeKey(String mark) {
        return "rule.pause." + mark + ".mode";
    }

    static String msKey(String mark) {
        return "rule.pause." + mark + ".ms";
    }

    private static int[] lengthsFor(int defaultMs) {
        TreeSet<Integer> set = new TreeSet<>();
        for (int ms : STANDARD_MS) {
            set.add(ms);
        }
        set.add(defaultMs);
        int[] out = new int[set.size()];
        int i = 0;
        for (int ms : set) {
            out[i++] = ms;
        }
        return out;
    }

    private static List<Rule> buildRules() {
        List<Rule> rules = new ArrayList<>();
        Condition always = v -> true;

        rules.add(toggle(PAUSE_SUKOON, GROUP_PAUSES, true, R.string.pause_sukoon_title,
                R.string.pause_sukoon_summary, always));
        rules.add(toggle(PHRASE_BREAKS, GROUP_PAUSES, true, R.string.rule_phrase_breaks,
                R.string.rule_phrase_breaks_summary, always));
        rules.add(new Rule(PHRASE_AMOUNT, GROUP_PAUSES, false, AMOUNT_NORMAL, res(R.string.rule_phrase_amount), null,
                (context, values) -> new String[][]{
                        {AMOUNT_FEW, AMOUNT_NORMAL, AMOUNT_MANY},
                        {context.getString(R.string.rule_amount_few), context.getString(R.string.rule_amount_normal),
                                context.getString(R.string.rule_amount_many)}},
                v -> v.bool(PHRASE_BREAKS), new String[]{AMOUNT_FEW, AMOUNT_NORMAL, AMOUNT_MANY}));
        rules.add(toggle(WASL, GROUP_PAUSES, true, R.string.rule_wasl, R.string.rule_wasl_summary, always));
        rules.add(toggle(IDGHAM, GROUP_PAUSES, true, R.string.rule_idgham, R.string.rule_idgham_summary, always));
        rules.add(new Rule(ENDINGS, GROUP_PAUSES, false, ENDINGS_FULL, res(R.string.rule_endings), res(R.string.rule_endings_summary),
                (context, values) -> new String[][]{
                        {ENDINGS_FULL, ENDINGS_LIGHT, ENDINGS_SUKOON},
                        {context.getString(R.string.rule_endings_full), context.getString(R.string.rule_endings_light),
                                context.getString(R.string.rule_endings_sukoon)}},
                always, new String[]{ENDINGS_FULL, ENDINGS_LIGHT, ENDINGS_SUKOON}));
        rules.add(toggle(PROOFREADING, GROUP_PAUSES, false, R.string.rule_proofreading, R.string.rule_proofreading_summary,
                always));

        // Punctuation marks: what happens at each one and how long the pause is (one row per mark on the screen).
        for (Object[] mark : MARKS) {
            final String name = (String) mark[0];
            final int defaultMs = (Integer) mark[1];
            final boolean hasMode = (Boolean) mark[2];
            final int nameRes = (Integer) mark[3];
            if (hasMode) {
                rules.add(new Rule(modeKey(name), GROUP_PUNCTUATION, false, MODE_STOP, res(nameRes), null,
                        (context, values) -> {
                            if (values.bool(PAUSE_SUKOON)) {
                                return new String[][]{
                                        {MODE_STOP, MODE_KEEP, MODE_CONNECT},
                                        {context.getString(R.string.rule_mode_stop_sukoon),
                                                context.getString(R.string.rule_mode_keep),
                                                context.getString(R.string.rule_mode_connect)}};
                            }
                            // Without the sukoon "keep the vowel" is what any pause does.
                            return new String[][]{
                                    {MODE_STOP, MODE_CONNECT},
                                    {context.getString(R.string.rule_mode_stop),
                                            context.getString(R.string.rule_mode_connect)}};
                        }, always, new String[]{MODE_STOP, MODE_KEEP, MODE_CONNECT}));
            }
            final int[] lengths = lengthsFor(defaultMs);
            final String[] lengthValues = new String[lengths.length];
            for (int i = 0; i < lengths.length; i++) {
                lengthValues[i] = String.valueOf(lengths[i]);
            }
            rules.add(new Rule(msKey(name), GROUP_PUNCTUATION, false, String.valueOf(defaultMs),
                    context -> context.getString(R.string.rule_pause_length_of, context.getString(nameRes)),
                    LIST.equals(name) ? res(R.string.rule_mark_list_summary) : null,
                    (context, values) -> {
                        String[] labels = new String[lengths.length];
                        for (int i = 0; i < lengths.length; i++) {
                            String label = context.getString(R.string.rule_ms, lengths[i]);
                            labels[i] = lengths[i] == defaultMs
                                    ? context.getString(R.string.rule_default_suffix, label) : label;
                        }
                        return new String[][]{lengthValues, labels};
                    },
                    hasMode ? v -> !MODE_CONNECT.equals(v.str(modeKey(name))) : always, lengthValues));
        }

        rules.add(toggle(DATES, GROUP_DATES, true, R.string.rule_dates, R.string.rule_dates_summary, always));
        rules.add(toggle(DATES_US, GROUP_DATES, true, R.string.rule_dates_us, R.string.rule_dates_us_summary,
                v -> v.bool(DATES)));
        rules.add(new Rule(MONTHS, GROUP_DATES, false, MonthNames.WRITTEN, res(R.string.rule_months), null,
                (context, values) -> new String[][]{MonthNames.STYLES,
                        {context.getString(R.string.rule_months_written), context.getString(R.string.rule_months_arabic),
                                context.getString(R.string.rule_months_english)}},
                always, MonthNames.STYLES));
        rules.add(toggle(DURATIONS, GROUP_DATES, true, R.string.rule_durations, R.string.rule_durations_summary, always));
        rules.add(toggle(HIJRI, GROUP_DATES, false, R.string.rule_hijri, R.string.rule_hijri_summary,
                v -> v.bool(DATES)));
        rules.add(new Rule(AddonNumbers.PREF_TIME_READING, GROUP_DATES, false, AddonNumbers.TIME_LITERAL,
                res(R.string.time_reading_title), null,
                (context, values) -> new String[][]{AddonNumbers.TIME_STYLES,
                        {context.getString(R.string.time_reading_literal), context.getString(R.string.time_reading_natural)}},
                always, AddonNumbers.TIME_STYLES));

        rules.add(toggle(NUMBER_CASE, GROUP_NUMBERS, true, R.string.rule_number_case, R.string.rule_number_case_summary, always));
        rules.add(toggle(DUAL, GROUP_NUMBERS, true, R.string.rule_dual, R.string.rule_dual_summary, always));
        rules.add(toggle(TAMYIZ, GROUP_NUMBERS, true, R.string.rule_tamyiz, R.string.rule_tamyiz_summary, always));
        rules.add(toggle(NEGATIVE, GROUP_NUMBERS, true, R.string.rule_negative, R.string.rule_negative_summary, always));
        rules.add(toggle(RANGES, GROUP_NUMBERS, true, R.string.rule_ranges, R.string.rule_ranges_summary, always));
        rules.add(toggle(ROMAN, GROUP_NUMBERS, true, R.string.rule_roman, R.string.rule_roman_summary, always));
        rules.add(toggle(CODES, GROUP_NUMBERS, true, R.string.rule_codes, R.string.rule_codes_summary, always));
        rules.add(new Rule(PhoneNumberHelper.PREF_STYLE, GROUP_NUMBERS, false, PhoneNumberHelper.STYLE_DIGITS,
                res(R.string.phone_numbers_title), null,
                (context, values) -> new String[][]{PhoneNumberHelper.STYLES,
                        {context.getString(R.string.phone_numbers_digits), context.getString(R.string.phone_numbers_pairs),
                                context.getString(R.string.phone_numbers_groups), context.getString(R.string.phone_numbers_plain)}},
                always, PhoneNumberHelper.STYLES));
        rules.add(new Rule(OrdinaryNumbers.PREF_STYLE, GROUP_NUMBERS, false, OrdinaryNumbers.WHOLE,
                res(R.string.ordinary_numbers_title), res(R.string.ordinary_numbers_summary),
                (context, values) -> new String[][]{OrdinaryNumbers.STYLES,
                        {context.getString(R.string.ordinary_numbers_whole), context.getString(R.string.ordinary_numbers_digits),
                                context.getString(R.string.ordinary_numbers_from_four), context.getString(R.string.phone_numbers_pairs)}},
                always, OrdinaryNumbers.STYLES));

        rules.add(toggle(CURRENCY_CODES, GROUP_SYMBOLS, true, R.string.rule_currency_codes, R.string.rule_currency_codes_summary, always));
        rules.add(toggle(DEGREES, GROUP_SYMBOLS, true, R.string.rule_degrees, R.string.rule_degrees_summary, always));
        rules.add(toggle(UNITS, GROUP_SYMBOLS, true, R.string.rule_units, R.string.rule_units_summary, always));
        rules.add(toggle(PAGE_PART, GROUP_SYMBOLS, true, R.string.rule_page_part, R.string.rule_page_part_summary, always));
        rules.add(toggle(TITLE_DR, GROUP_SYMBOLS, true, R.string.rule_title_dr, R.string.rule_title_dr_summary, always));
        rules.add(toggle(LIST_LETTERS, GROUP_SYMBOLS, true, R.string.rule_list_letters, R.string.rule_list_letters_summary, always));
        rules.add(toggle(DECORATED, GROUP_SYMBOLS, true, R.string.rule_decorated, R.string.rule_decorated_summary, always));
        rules.add(toggle(HONORIFICS, GROUP_SYMBOLS, true, R.string.rule_honorifics, R.string.rule_honorifics_summary,
                always));
        rules.add(toggle(OTHER_SCRIPT, GROUP_SYMBOLS, true, R.string.rule_other_script, R.string.rule_other_script_summary,
                always));

        // Qur'anic marks written on their own (all off by default: not read, no pause).
        rules.add(toggle(QURAN_PAUSE_NAMES, GROUP_QURAN, false, R.string.rule_quran_pause_names, 0, always));
        rules.add(toggle(QURAN_PAUSE, GROUP_QURAN, false, R.string.rule_quran_pause, R.string.rule_quran_pause_summary, always));
        rules.add(toggle(QURAN_ATTACHED, GROUP_QURAN, false, R.string.rule_quran_attached, R.string.rule_quran_attached_summary, always));
        rules.add(toggle(QURAN_MUSHAF, GROUP_QURAN, false, R.string.rule_quran_mushaf, 0, always));
        return Collections.unmodifiableList(rules);
    }

    static Rule find(String key) {
        for (Rule rule : RULES) {
            if (rule.key.equals(key)) {
                return rule;
            }
        }
        return null;
    }

    /** The settings as {@link Values}: stored values, else the defaults. */
    static Values values(final SharedPreferences prefs) {
        return new Values() {
            @Override
            public boolean bool(String key) {
                Rule rule = find(key);
                boolean def = rule != null && rule.defaultValue instanceof Boolean && (Boolean) rule.defaultValue;
                try {
                    return prefs.getBoolean(key, def);
                } catch (Throwable t) {
                    return def;
                }
            }

            @Override
            public String str(String key) {
                Rule rule = find(key);
                String def = rule != null && rule.defaultValue instanceof String ? (String) rule.defaultValue : "";
                try {
                    return prefs.getString(key, def);
                } catch (Throwable t) {
                    return def;
                }
            }
        };
    }

    // What the reading code uses (a snapshot, updated when a setting changes)

    private static volatile Map<String, Object> snapshot = Collections.emptyMap();
    private static volatile boolean loaded;

    /** Reads the rules the first time they are asked for outside the speech service (converter, diacritizer). */
    private static Map<String, Object> current() {
        if (!loaded) {
            reload(FasihCache.app());
        }
        return snapshot;
    }

    /** Rules of earlier versions that are now always on (1.1 (11)): their stored values are dropped. */
    private static final String[] OBSOLETE = {"rule.math", "rule.hash_raqm", "rule.percent_before", "rule.data_units"};

    /** Rules that versions before 1.1 (34) kept with the other settings (and so in a backup's settings part). */
    private static final String[] WERE_SETTINGS = {PhoneNumberHelper.PREF_STYLE, AddonNumbers.PREF_TIME_READING};

    static boolean wasSetting(String key) {
        for (String k : WERE_SETTINGS) {
            if (k.equals(key)) {
                return true;
            }
        }
        return false;
    }

    /** Whether a stored rule differs from its default (an unreadable value counts as a change). */
    static boolean isChanged(SharedPreferences prefs, Rule rule) {
        if (!prefs.contains(rule.key)) {
            return false;
        }
        try {
            return rule.isSwitch ? prefs.getBoolean(rule.key, (Boolean) rule.defaultValue) != (Boolean) rule.defaultValue
                    : !rule.defaultValue.equals(prefs.getString(rule.key, (String) rule.defaultValue));
        } catch (Throwable t) {
            return true;
        }
    }

    private static boolean anyChanged(SharedPreferences prefs) {
        for (Rule rule : RULES) {
            if (isChanged(prefs, rule)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the custom rules are used. The first time (an update from a version without the
     * switch, or a fresh install) it is on only if some rule was already changed, so nobody's
     * reading changes with the update.
     */
    static boolean isCustom(SharedPreferences prefs) {
        try {
            joinEndings(prefs);
            if (!prefs.contains(PREF_CUSTOM)) {
                boolean custom = anyChanged(prefs);
                prefs.edit().putBoolean(PREF_CUSTOM, custom).apply();
                return custom;
            }
            return prefs.getBoolean(PREF_CUSTOM, false);
        } catch (Throwable t) {
            return false;
        }
    }

    /** The two old switches of the word endings, stored by an earlier version, as the one choice they became. */
    private static void joinEndings(SharedPreferences prefs) {
        if (!prefs.contains(WAS_FULL_CASE) && !prefs.contains(WAS_SUKOON_ALL)) {
            return;
        }
        SharedPreferences.Editor editor = prefs.edit();
        if (!prefs.contains(ENDINGS)) {
            Map<String, ?> all = prefs.getAll();
            String endings = endingsOf(all.get(WAS_FULL_CASE), all.get(WAS_SUKOON_ALL));
            if (!ENDINGS_FULL.equals(endings)) {
                editor.putString(ENDINGS, endings);
            }
        }
        editor.remove(WAS_FULL_CASE).remove(WAS_SUKOON_ALL).apply();
    }

    private static String endingsOf(Object fullCase, Object sukoonAll) {
        return Boolean.TRUE.equals(sukoonAll) ? ENDINGS_SUKOON : Boolean.FALSE.equals(fullCase) ? ENDINGS_LIGHT : ENDINGS_FULL;
    }

    static boolean isObsolete(String key) {
        if (WAS_FULL_CASE.equals(key) || WAS_SUKOON_ALL.equals(key)) {
            return true;
        }
        for (String old : OBSOLETE) {
            if (old.equals(key)) {
                return true;
            }
        }
        return false;
    }

    /** Reads the rules again; called on start, after a change on the rules screen and on config changes. */
    static void reload(Context context) {
        if (context == null) {
            return;
        }
        try {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
            SharedPreferences.Editor cleanup = null;
            for (String old : OBSOLETE) {
                if (prefs.contains(old)) {
                    cleanup = cleanup != null ? cleanup : prefs.edit();
                    cleanup.remove(old);
                }
            }
            if (cleanup != null) {
                cleanup.apply();
            }
            Map<String, Object> map = new HashMap<>();
            joinEndings(prefs);
            for (Rule rule : isCustom(prefs) ? RULES : Collections.<Rule>emptyList()) {
                if (prefs.contains(rule.key)) {
                    map.put(rule.key, rule.isSwitch ? (Object) prefs.getBoolean(rule.key, (Boolean) rule.defaultValue)
                            : prefs.getString(rule.key, (String) rule.defaultValue));
                }
            }
            snapshot = map;
            loaded = true;
        } catch (Throwable t) {
            android.util.Log.w("Fasih.PronunciationRules", "The rules could not be read: the previous ones are kept", t);
            // A value of an unexpected type: keep the previous rules.
        }
    }

    /** Whether the switch rule {@code key} is on. */
    static boolean on(String key) {
        Object value = current().get(key);
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        Rule rule = find(key);
        return rule == null || !(rule.defaultValue instanceof Boolean) || (Boolean) rule.defaultValue;
    }

    /** The value of the choice rule {@code key}. */
    static String choice(String key) {
        Object value = current().get(key);
        if (value instanceof String) {
            return (String) value;
        }
        Rule rule = find(key);
        return rule != null ? (String) rule.defaultValue : null;
    }

    /** The pause length after {@code mark} in milliseconds. */
    static int pauseMs(String mark) {
        try {
            int ms = Integer.parseInt(choice(msKey(mark)));
            return Math.max(0, Math.min(CUSTOM_MS_MAX, ms));
        } catch (Throwable t) {
            for (Object[] row : MARKS) {
                if (row[0].equals(mark)) {
                    return (Integer) row[1];
                }
            }
            return 0;
        }
    }

    /** {@link #MODE_STOP}, {@link #MODE_KEEP} or {@link #MODE_CONNECT} for {@code mark}. */
    static String pauseMode(String mark) {
        String mode = choice(modeKey(mark));
        return mode != null ? mode : MODE_STOP;
    }

    /** True when some mark is set to keep the vowel of the word before it. */
    static boolean keepsVowelAtAMark() {
        for (Object[] row : MARKS) {
            if ((Boolean) row[2] && MODE_KEEP.equals(pauseMode((String) row[0]))) {
                return true;
            }
        }
        return false;
    }

    /** The pause model's threshold for the chosen number of automatic pauses. */
    static double phraseThreshold() {
        String amount = choice(PHRASE_AMOUNT);
        if (AMOUNT_FEW.equals(amount)) {
            return 0.85;
        }
        if (AMOUNT_MANY.equals(amount)) {
            return 0.55;
        }
        return 0.7;
    }

    /** Every rule with its current value, as a file other devices can import. */
    static String export(Context context) throws org.json.JSONException {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        Values values = values(prefs);
        JSONObject rules = new JSONObject();
        for (Rule rule : RULES) {
            if (rule.isSwitch) {
                rules.put(rule.key, values.bool(rule.key));
            } else {
                rules.put(rule.key, values.str(rule.key));
            }
        }
        JSONObject root = new JSONObject();
        root.put("type", FILE_TYPE);
        root.put("version", FILE_VERSION);
        root.put("custom", isCustom(prefs));
        root.put("rules", rules);
        return root.toString(2);
    }

    /**
     * Replaces the rules with those of an exported file. Values that are not valid for their rule
     * and unknown names are skipped; rules the file does not mention return to their defaults. A file
     * of a version before 1.1 (34) has no "custom" field and cannot hold the rules that were settings
     * then: those keep the value the backup's settings gave them, and the custom rules are turned on
     * when anything differs from the defaults (otherwise the switch is left as it is).
     *
     * @return the number of rules taken from the file, or -1 when it is not a rules file
     */
    static int importRules(Context context, String json) {
        Map<String, Object> accepted = new HashMap<>();
        Boolean custom = null;
        try {
            JSONObject root = new JSONObject(json.trim());
            if (!FILE_TYPE.equals(root.optString("type")) || root.optInt("version", 0) < 1) {
                return -1;
            }
            JSONObject rules = root.optJSONObject("rules");
            if (rules == null) {
                return -1;
            }
            if (root.opt("custom") instanceof Boolean) {
                custom = root.getBoolean("custom");
            }
            if (!rules.has(ENDINGS) && (rules.has(WAS_FULL_CASE) || rules.has(WAS_SUKOON_ALL))) {
                rules.put(ENDINGS, endingsOf(rules.opt(WAS_FULL_CASE), rules.opt(WAS_SUKOON_ALL)));
            }
            Iterator<String> keys = rules.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Rule rule = find(key);
                if (rule == null) {
                    continue;
                }
                Object value = rules.get(key);
                if (rule.isSwitch && value instanceof Boolean) {
                    accepted.put(key, value);
                } else if (!rule.isSwitch && value != null) {
                    String text = String.valueOf(value);
                    for (String allowed : rule.allValues) {
                        if (allowed.equals(text)) {
                            accepted.put(key, text);
                            break;
                        }
                    }
                    if (!accepted.containsKey(key) && isPauseLengthKey(key) && parseCustomMs(text) > 0) {
                        accepted.put(key, String.valueOf(parseCustomMs(text)));
                    }
                }
            }
        } catch (Throwable t) {
            return -1;
        }
        if (accepted.isEmpty()) {
            return -1;
        }
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        SharedPreferences.Editor editor = prefs.edit();
        for (Rule rule : RULES) {
            Object value = accepted.get(rule.key);
            if (value instanceof Boolean) {
                editor.putBoolean(rule.key, (Boolean) value);
            } else if (value instanceof String) {
                editor.putString(rule.key, (String) value);
            } else if (custom != null || !wasSetting(rule.key)) {
                editor.remove(rule.key);
            }
        }
        editor.apply();
        if (custom != null || anyChanged(prefs)) {
            prefs.edit().putBoolean(PREF_CUSTOM, custom != null ? custom : true).apply();
        }
        reload(context);
        return accepted.size();
    }

    /** Every rule back to its default. */
    static void restoreDefaults(Context context) {
        SharedPreferences.Editor editor = PreferenceManager.getDefaultSharedPreferences(context).edit();
        for (Rule rule : RULES) {
            editor.remove(rule.key);
        }
        editor.apply();
        reload(context);
    }
}
