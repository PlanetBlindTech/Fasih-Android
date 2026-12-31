package org.pbt.fasih;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.speech.tts.Voice;
import android.text.TextUtils;
import android.view.View;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Chooses the primary (Arabic) and secondary voices and binds the voice pickers of the main screen.
 *
 * <p>The user's default primary voice is stored in {@link #PREF_PRIMARY_VOICE}. Apps that pick a voice
 * themselves through {@link TextToSpeech#setVoice} get that voice for their own requests only; the
 * default never changes because of another app.
 */
public final class VoiceSelectorHelper {
    private static final String DEFAULT_PRIMARY = "Zayd";
    private static final String DEFAULT_SECONDARY = "Bdl";
    private static final String PREF_PRIMARY_VOICE = "selected_voice";
    private static final String PREF_SECONDARY_VOICE = "selected_secondary_voice";
    /** Voices that another app selected explicitly (not the default handed out by setLanguage). */
    private static final String PREF_EXTERNAL_CHOICES = "external_voice_choices";
    static final String PREF_SCREEN_READER_CHOICES = "screen_reader_voice_choices";
    /** The last primary voice that is not bilingual: it comes back when a foreign voice is chosen. */
    private static final String PREF_LAST_REGULAR_PRIMARY = "last_regular_primary_voice";

    /** Primary voice of the request being spoken, when an app chose it explicitly; otherwise null. */
    private static volatile String requestPrimaryVoice;

    private VoiceSelectorHelper() {
    }

    private static List<String> getInstalledSecondaryVoices(Context context) {
        List<String> names = new ArrayList<>();
        if (VoiceCatalog.getDataDir(context) == null) {
            names.add(DEFAULT_SECONDARY);
            return names;
        }
        for (VoiceCatalog.InstalledVoice voice : VoiceCatalog.getInstalledSecondaryVoices(context)) {
            names.add(voice.engineName);
        }
        return names;
    }

    public static String resolveSecondaryVoice(Context context) {
        String voice = findSecondaryVoice(context);
        BilingualSegmenter.setSecondaryVoice(voice);
        return voice;
    }

    private static String findSecondaryVoice(Context context) {
        if (context == null) {
            return DEFAULT_SECONDARY;
        }
        try {
            List<String> installed = getInstalledSecondaryVoices(context);
            if (installed.isEmpty()) {
                return "";
            }
            ConvertSettings own = ConvertSettings.active();
            if (own != null && own.secondary != null) {
                for (String name : installed) {
                    if (name.equalsIgnoreCase(own.secondary.trim())) {
                        return name;
                    }
                }
            }
            String saved = PreferenceManager.getDefaultSharedPreferences(context)
                    .getString(PREF_SECONDARY_VOICE, DEFAULT_SECONDARY);
            if (saved != null && !saved.trim().isEmpty()) {
                for (String name : installed) {
                    if (name.equalsIgnoreCase(saved.trim())) {
                        return name;
                    }
                }
            }
            for (String name : installed) {
                if (DEFAULT_SECONDARY.equalsIgnoreCase(name)) {
                    return name;
                }
            }
            return installed.get(0);
        } catch (Throwable t) {
            return DEFAULT_SECONDARY;
        }
    }

    /** Engine name of the installed Arabic voice that {@code name} refers to, or null. */
    private static String matchInstalledArabic(List<VoiceCatalog.InstalledVoice> installed, String name) {
        if (name == null || installed == null) {
            return null;
        }
        String wanted = name.trim();
        if (wanted.isEmpty()) {
            return null;
        }
        for (VoiceCatalog.InstalledVoice voice : installed) {
            if (voice.isNamed(wanted)) {
                return voice.engineName;
            }
        }
        for (VoiceCatalogData.VoiceSpec spec : VoiceCatalogData.getDefaultArabicVoices()) {
            if (spec.id.equalsIgnoreCase(wanted) || spec.nameAr.equals(wanted) || spec.nameEn.equalsIgnoreCase(wanted)) {
                for (VoiceCatalog.InstalledVoice voice : installed) {
                    if (voice.engineName.equalsIgnoreCase(spec.id) || voice.folderId.equalsIgnoreCase(spec.id)) {
                        return voice.engineName;
                    }
                }
            }
        }
        return null;
    }

    /** The installed Persian, Urdu or Kurdish voice that {@code name} refers to, or null: a main voice that reads by its own rules. */
    private static String ownRuled(Context context, String name) {
        NeuralVoices.Spec s = NeuralVoices.find(name);
        return s != null && s.ownRules() && NeuralEngine.isSupported() && NeuralPackage.isInstalled(context, s.pack) ? s.id : null;
    }

    private static String matchKnownArabicFallback(String name) {
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        String wanted = name.trim();
        for (VoiceCatalogData.VoiceSpec spec : VoiceCatalogData.getDefaultArabicVoices()) {
            if (spec.id.equalsIgnoreCase(wanted) || spec.nameAr.equals(wanted) || spec.nameEn.equalsIgnoreCase(wanted)) {
                return spec.id;
            }
        }
        return null;
    }

    /** The user's default primary voice, as chosen in Fasih (never affected by other apps). */
    public static String getDefaultPrimaryVoice(Context context) {
        ConvertSettings own = ConvertSettings.active();
        if (own != null && context != null) {
            try {
                String match = ownRuled(context, own.primary);
                if (match == null) {
                    match = matchInstalledArabic(VoiceCatalog.getInstalledArabicVoices(context), own.primary);
                }
                if (match != null) {
                    return match;
                }
            } catch (Throwable ignored) {
            }
        }
        if (context != null) {
            try {
                List<VoiceCatalog.InstalledVoice> installed = VoiceCatalog.getInstalledArabicVoices(context);
                if (!installed.isEmpty()) {
                    String saved = PreferenceManager.getDefaultSharedPreferences(context).getString(PREF_PRIMARY_VOICE, null);
                    String match = ownRuled(context, saved);
                    if (match == null) {
                        match = matchInstalledArabic(installed, saved);
                    }
                    return match != null ? match : installed.get(0).engineName;
                }
            } catch (Throwable ignored) {
            }
        }
        return DEFAULT_PRIMARY;
    }

    /**
     * The primary voice to speak with. {@code requested} is the voice name carried by a synthesis
     * request; it wins only when an app selected it explicitly (see {@link #recordLoadedVoice}).
     * Apps that only called setLanguage carry the default name of that moment, so the user's current
     * default is used for them even after it changes. With a null name this returns the voice of the
     * request being spoken, if any, else the default.
     */
    public static String resolveVoice(Context context, String requested) {
        return resolveVoice(context, requested, NO_UID);
    }

    /** As {@link #resolveVoice(Context, String)} for a request from the app with {@code callerUid}. */
    public static String resolveVoice(Context context, String requested, int callerUid) {
        if (requested == null) {
            String current = requestPrimaryVoice;
            if (current != null) {
                return current;
            }
        }
        if (context != null) {
            try {
                List<VoiceCatalog.InstalledVoice> installed = VoiceCatalog.getInstalledArabicVoices(context);
                if (!installed.isEmpty()) {
                    String explicit = matchInstalledArabic(installed, requested);
                    if (explicit != null && (isScreenReader(context, callerUid)
                            ? ReaderVoices.isChosen(context, callerUid, explicit)
                            : isExternalChoice(context, explicit, callerUid))) {
                        return explicit;
                    }
                    return getDefaultPrimaryVoice(context);
                }
            } catch (Throwable ignored) {
            }
        }
        String fallback = matchKnownArabicFallback(requested);
        return fallback != null ? fallback : DEFAULT_PRIMARY;
    }

    /** As {@link #requestedSecondaryVoice(Context, String, String)} for the app with {@code callerUid}. */
    public static String requestedSecondaryVoice(Context context, String requested, String text, int callerUid) {
        if (context == null || requested == null || requested.trim().isEmpty()) {
            return null;
        }
        try {
            VoiceCatalog.InstalledVoice voice = VoiceCatalog.secondaryVoiceNamed(context, requested);
            if (voice == null) {
                return null;
            }
            if (hasArabicLetters(text) && NeuralVoices.hasOwnRules(voice.engineName)) {
                return voice.engineName;                // a text in Persian or Urdu, for an app that says so: Arabic's rules are not theirs
            }
            if (hasArabicLetters(text) && (isScreenReader(context, callerUid)
                    || !isExternalChoice(context, voice.engineName, callerUid))) {
                return null;
            }
            if (isScreenReader(context, callerUid) && bilingualPrimaryTakes(context, voice, callerUid)) {
                return null;
            }
            // A phone or a screen reader in another language asks for that language's default voice (the
            // English one on an English phone). That is no choice of the user's: the text goes to the secondary voice
            // chosen in Fasih, as on an Arabic phone. Only a voice the screen reader itself was set to by name, or one
            // another app chose, reads the text.
            // With no secondary voice ever chosen in Fasih there is nothing to follow: the voice asked for reads the text.
            if (isScreenReader(context, callerUid)) {
                if (!screenReaderChose(context, voice, callerUid) && !keepsLanguageDefault(context, text)) {
                    return null;
                }
            } else if (!isExternalChoice(context, voice.engineName, callerUid) && isLanguageDefault(context, voice)
                    && !keepsLanguageDefault(context, text)) {
                return null;
            }
            if (voice.engineName.equalsIgnoreCase(resolveSecondaryVoice(context))) {
                return null;                            // the user's own secondary voice: the usual path reads it
            }
            return voice.engineName;
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * True when the voice asked for as a language's default is to read {@code text}: no secondary voice was ever
     * chosen in Fasih, so BDL would only be Fasih's own default and not what the person set or was used to hear.
     * A number alone still goes to the voice chosen for the numbers, and nothing changes with bilingual reading off.
     */
    private static boolean keepsLanguageDefault(Context context, String text) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        if (prefs.contains(PREF_SECONDARY_VOICE) || ConvertSettings.active() != null || !BilingualHelper.isBilingual(context)) {
            return false;
        }
        return !LoneNumber.isAlone(text) || VoiceCustomizationHelper.CONTEXT_AUTO.equalsIgnoreCase(
                prefs.getString(VoiceCustomizationHelper.PREF_NUMBERS_VOICE, VoiceCustomizationHelper.CONTEXT_AUTO));
    }

    private static boolean hasArabicLetters(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '\u0621' && c <= '\u064A' || c >= '\u066E' && c <= '\u06D3' || c >= '\u0750' && c <= '\u077F') {
                return true;
            }
        }
        return false;
    }

    /**
     * As {@link #isExplicitArabicRequest(Context, String)} for the app with {@code callerUid}. An enabled screen
     * reader always follows the user's setup in Fasih. Another app that chose a voice by name gets that voice
     * for the whole text, even the user's own primary voice, when Android tells which app is asking.
     */
    public static boolean isExplicitArabicRequest(Context context, String requested, int callerUid) {
        if (context == null || requested == null || requested.trim().isEmpty()) {
            return false;
        }
        try {
            String match = matchInstalledArabic(VoiceCatalog.getInstalledArabicVoices(context), requested);
            if (match == null || isScreenReader(context, callerUid)) {
                return false;
            }
            // Without the caller's identity, the user's own primary voice asked for by name (screen readers do
            // this all the time) is the user's setup, not an app's choice.
            if (callerUid == NO_UID && match.equalsIgnoreCase(getDefaultPrimaryVoice(context))) {
                return false;
            }
            return isExternalChoice(context, match, callerUid);
        } catch (Throwable t) {
            return false;
        }
    }

    private static volatile boolean requestReadsAll;

    /** True while an app's named voice speaks: that voice reads the whole text, Arabic or foreign. */
    public static boolean requestReadsAll() {
        return requestReadsAll;
    }

    public static void setRequestReadsAll(boolean value) {
        requestReadsAll = value;
    }

    /** The voice handed to each app as a default, and when: Android asks for it and loads it one after the other. */
    private static final java.util.Map<Integer, Object[]> HANDED = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile String handedDefault;
    private static volatile long handedDefaultAt;

    /** The voice handed out as the default of a language: a request that carries it is not a choice by the app. */
    public static void noteHandedDefault(String name) {
        handedDefault = name;
        handedDefaultAt = android.os.SystemClock.uptimeMillis();
        int uid = callingUid();
        if (uid != NO_UID && name != null) {
            HANDED.put(uid, new Object[]{name, handedDefaultAt});
        }
    }

    /** An app asks for the voices or the language: a screen reader that does so for the first time is starting. */
    static void noteContact() {
        int uid = callingUid();
        if (uid != NO_UID) {
            ReaderVoices.seen(uid, android.os.SystemClock.uptimeMillis());
        }
    }

    /** Whether {@code name}, loaded now by the app, is the default it was just handed (setLanguage). */
    private static boolean isHanded(int uid, String name) {
        Object[] handed = HANDED.get(uid);
        if (handed == null || name == null || !name.trim().equalsIgnoreCase((String) handed[0])
                || android.os.SystemClock.uptimeMillis() - (Long) handed[1] >= 3000) {
            return false;
        }
        HANDED.remove(uid);
        return true;
    }

    /** The voice to prepare for a voice that an app has loaded: the one it will be read with. */
    static String loadedVoice(Context context, String name) {
        try {
            VoiceCatalog.InstalledVoice voice = VoiceCatalog.findInstalled(context, name);
            if (voice != null && ReaderVoices.isChosenByAny(context, voice.engineName)) {
                return voice.engineName;
            }
        } catch (Throwable ignored) {
        }
        return resolveVoice(context, name);
    }

    /** True for the names onGetDefaultVoiceNameFor can return: the user's default and the latest voice of each language. */
    private static boolean isLanguageDefault(Context context, VoiceCatalog.InstalledVoice voice) {
        if (voice.isArabic) {
            return voice.engineName.equalsIgnoreCase(getDefaultPrimaryVoice(context));
        }
        java.util.Locale locale = UnitsPackageHelper.localeForLanguage(voice.langDirName);
        VoiceCatalog.InstalledVoice latest = locale == null ? null
                : VoiceCatalog.latestVoiceForLanguage(context, locale.getLanguage());
        return latest != null && latest.engineName.equalsIgnoreCase(voice.engineName);
    }

    /**
     * From onIsValidVoiceName, which setVoice() always passes through: a voice named here, and not the one
     * just handed out as a language default, is a choice by the app. It runs on the caller's binder thread,
     * so the choice is kept for that app only.
     */
    public static void recordValidatedVoice(Context context, String name) {
        int uid = callingUid();
        if (isScreenReader(context, uid)) {
            recordScreenReaderVoice(context, name, uid, isHanded(uid, name));
            return;
        }
        String pending = handedDefault;
        if (pending != null && pending.equalsIgnoreCase(name == null ? "" : name.trim())
                && android.os.SystemClock.uptimeMillis() - handedDefaultAt < 3000) {
            handedDefault = null;                       // setLanguage(): the default being loaded
            return;
        }
        record(context, name, false, uid);
    }

    /**
     * Called from onLoadVoice. setLanguage loads the default of the language; setVoice loads the voice the app
     * chose. A loaded voice that is not a default of some language is therefore an explicit choice by that app.
     * From Android 7 every request names its app and onIsValidVoiceName has already kept the choice for it;
     * onLoadVoice runs on the speech thread, where the app is unknown, so it records nothing there.
     */
    public static void recordLoadedVoice(Context context, String name) {
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            return;
        }
        record(context, name, true, NO_UID);
    }

    /** No app identity: requests before Android 7, and Fasih's own. */
    static final int NO_UID = -1;

    /** The app of the binder call being served, or {@link #NO_UID} for Fasih itself. */
    static int callingUid() {
        return appUid(android.os.Binder.getCallingUid());
    }

    /** {@code uid} as an app identity: {@link #NO_UID} for Fasih itself or an unknown app. */
    static int appUid(int uid) {
        return uid <= 0 || uid == android.os.Process.myUid() ? NO_UID : uid;
    }

    private static volatile Set<Integer> screenReaderUids = new HashSet<>();
    private static volatile long screenReaderUidsAt = -1;

    /** True for an enabled screen reader (an accessibility service with spoken feedback). */
    static boolean isScreenReader(Context context, int uid) {
        if (uid == NO_UID || context == null) {
            return false;
        }
        long now = android.os.SystemClock.uptimeMillis();
        if (screenReaderUidsAt < 0 || now - screenReaderUidsAt > 5000) {
            Set<Integer> uids = new HashSet<>();
            try {
                android.view.accessibility.AccessibilityManager am = (android.view.accessibility.AccessibilityManager)
                        context.getApplicationContext().getSystemService(Context.ACCESSIBILITY_SERVICE);
                if (am != null) {
                    for (android.accessibilityservice.AccessibilityServiceInfo info : am.getEnabledAccessibilityServiceList(
                            android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_SPOKEN)) {
                        if (info != null && info.getResolveInfo() != null && info.getResolveInfo().serviceInfo != null
                                && info.getResolveInfo().serviceInfo.applicationInfo != null) {
                            uids.add(info.getResolveInfo().serviceInfo.applicationInfo.uid);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            screenReaderUids = uids;
            screenReaderUidsAt = now;
        }
        return screenReaderUids.contains(uid);
    }

    /** As {@link #isScreenReader}; before Android 7, which does not tell the app, true while a screen reader is on. */
    static boolean isFromScreenReader(Context context, int uid) {
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            return isScreenReader(context, uid);
        }
        isScreenReader(context, Integer.MAX_VALUE);       // brings the list up to date
        return !screenReaderUids.isEmpty();
    }

    private static String choiceKey(String engineName, int uid) {
        String name = engineName.toLowerCase(java.util.Locale.ROOT);
        return uid == NO_UID ? name : name + "@" + uid;
    }

    private static void record(Context context, String name, boolean skipDefaults, int uid) {
        if (context == null || name == null) {
            return;
        }
        try {
            VoiceCatalog.InstalledVoice voice = null;
            for (VoiceCatalog.InstalledVoice candidate : VoiceCatalog.getInstalledAllVoices(context)) {
                if (candidate.isNamed(name.trim())) {
                    voice = candidate;
                    break;
                }
            }
            if (voice == null || skipDefaults && isLanguageDefault(context, voice)) {
                return;
            }
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
            Set<String> choices = new HashSet<>(prefs.getStringSet(PREF_EXTERNAL_CHOICES, new HashSet<String>()));
            if (choices.add(choiceKey(voice.engineName, uid))) {
                prefs.edit().putStringSet(PREF_EXTERNAL_CHOICES, choices).apply();
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * A voice that a screen reader loads: the default of a language ({@code handed}), which follows the choices made in
     * Fasih, or one that the person set in the reader itself, with its own control for voices.
     */
    private static void recordScreenReaderVoice(Context context, String name, int uid, boolean handed) {
        try {
            VoiceCatalog.InstalledVoice voice = VoiceCatalog.findInstalled(context, name == null ? null : name.trim());
            if (voice == null) {
                return;
            }
            if (handed) {
                ReaderVoices.handed(context, uid, voice.engineName);
                if (!voice.isArabic) {
                    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
                    Set<String> choices = new HashSet<>(prefs.getStringSet(PREF_SCREEN_READER_CHOICES, new HashSet<String>()));
                    if (isLanguageDefault(context, voice) && choices.remove(choiceKey(voice.engineName, uid))) {
                        prefs.edit().putStringSet(PREF_SCREEN_READER_CHOICES, choices).apply();
                    }
                }
                return;
            }
            boolean chosen = ReaderVoices.named(context, uid, voice.isArabic ? "Arabic" : voice.langDirName, voice.engineName,
                    android.os.SystemClock.uptimeMillis());
            if (!voice.isArabic) {
                recordScreenReaderChoice(context, name, uid, chosen);
            } else if (chosen) {
                ReaderVoices.choose(context, uid, voice.engineName);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * A non-Arabic voice a screen reader chose by name (a screen reader with its own voice for each language).
     * Kept apart from the choices of other apps: it only decides whether the screen reader's English text
     * goes to that voice or to the user's bilingual voice.
     */
    private static void recordScreenReaderChoice(Context context, String name, int uid, boolean chosen) {
        try {
            for (VoiceCatalog.InstalledVoice candidate : VoiceCatalog.getInstalledSecondaryVoices(context)) {
                if (candidate.isNamed(name.trim())) {
                    if (!chosen && isLanguageDefault(context, candidate)) {
                        return;                         // the default it was handed, not a choice
                    }
                    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
                    Set<String> choices = new HashSet<>(prefs.getStringSet(PREF_SCREEN_READER_CHOICES, new HashSet<String>()));
                    if (choices.add(choiceKey(candidate.engineName, uid))) {
                        prefs.edit().putStringSet(PREF_SCREEN_READER_CHOICES, choices).apply();
                    }
                    return;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * True when a screen reader's text in {@code voice} (the default it was handed for English, e.g. with an
     * English interface) belongs to the user's bilingual primary voice: Bassam reads English himself, so a
     * wholly English text goes to him as Arabic text with English in it already does. A voice the screen
     * reader itself chose by name keeps the text.
     */
    private static boolean bilingualPrimaryTakes(Context context, VoiceCatalog.InstalledVoice voice, int uid) {
        if (!"English".equalsIgnoreCase(voice.langDirName) && !"EnglishGB".equalsIgnoreCase(voice.langDirName)
                || !VoiceCatalog.isBilingualVoice(context, getDefaultPrimaryVoice(context))) {
            return false;
        }
        Set<String> chosen = PreferenceManager.getDefaultSharedPreferences(context)
                .getStringSet(PREF_SCREEN_READER_CHOICES, null);
        return chosen == null || !chosen.contains(choiceKey(voice.engineName, uid));
    }

    private static boolean screenReaderChose(Context context, VoiceCatalog.InstalledVoice voice, int uid) {
        Set<String> chosen = PreferenceManager.getDefaultSharedPreferences(context)
                .getStringSet(PREF_SCREEN_READER_CHOICES, null);
        return chosen != null && chosen.contains(choiceKey(voice.engineName, uid));
    }

    /** True when the app with {@code uid} (or, with no identity, some app) chose {@code voice} by name. */
    private static boolean isExternalChoice(Context context, String voice, int uid) {
        Set<String> choices = PreferenceManager.getDefaultSharedPreferences(context)
                .getStringSet(PREF_EXTERNAL_CHOICES, null);
        return choices != null && choices.contains(choiceKey(voice, uid));
    }

    /** Sets (or clears with null) the primary voice for the request that is being spoken. */
    public static void setRequestPrimaryVoice(String voice) {
        requestPrimaryVoice = voice;
    }

    // Voice pickers on the main screen

    /** Fills the voice buttons of the main screen as things stand. */
    public static void updateSecondaryVisibility(Activity activity) {
        if (activity != null) {
            bindPickers(activity);
        }
    }

    /** One choice of a voice button's list: the engine name and the label shown. */
    private static final class Choice {
        final String engineName;
        final String label;

        Choice(String engineName, String label) {
            this.engineName = engineName;
            this.label = label;
        }
    }

    /**
     * "Zayd, Compact, Arabic" / "Arthur, Premium, English": the voice's name, its quality when known and its
     * language, with the interface language's list separator; for a voice of a package, {@link #nameAndDetails}.
     */
    static boolean isBilingualInstalled(Context context, VoiceCatalog.InstalledVoice voice) {
        return voice != null && ("ArabicEnglish".equalsIgnoreCase(voice.langDirName)
                || VoiceCatalog.isBilingualVoice(context, voice.engineName));
    }

    static String pickerLabel(Context context, VoiceCatalog.InstalledVoice voice) {
        return pickerLabel(context, voice, null);
    }

    /** {@code specs}: {@link VoicePackHelper#specsById} when many voices are named, or null. */
    static String pickerLabel(Context context, VoiceCatalog.InstalledVoice voice,
                              java.util.Map<String, VoiceCatalogData.VoiceSpec> specs) {
        if (VoicePackage.isId(voice.folderId)) {
            return voice.displayName;
        }
        String[] ofPackage = nameAndDetails(context, voice);
        if (ofPackage != null) {
            return ofPackage[0] + context.getString(R.string.voice_label_separator) + ofPackage[1];
        }
        String[] nameQuality = VoicePackHelper.nameAndQuality(context, voice, specs);
        String name = voice.isArabic ? VoicePackHelper.baseName(voice.displayName) : nameQuality[0];
        if (TextUtils.isEmpty(name)) {
            name = voice.engineName;
        }
        String quality = "premium".equalsIgnoreCase(nameQuality[1]) ? "Premium"
                : "compact".equalsIgnoreCase(nameQuality[1]) ? "Compact"
                : CadenceVoices.isCadenceQuality(nameQuality[1]) ? CadenceVoices.LABEL
                : NeuralVoices.PHONON.equals(nameQuality[1]) ? NeuralVoices.PHONON
                : NeuralVoices.QUALITY.equals(nameQuality[1]) ? NeuralVoices.qualityWord(context) : null;
        // A voice that reads Arabic and English itself: "بسّام، Premium، ثنائي اللغة (عربي، إنجليزي)".
        String language = isBilingualInstalled(context, voice) ? context.getString(R.string.voice_bilingual_label)
                : VoiceCatalog.getLocalizedLanguageName(context, voice.langDirName);
        String separator = context.getString(R.string.voice_label_separator);
        StringBuilder label = new StringBuilder(name);
        if (quality != null) {
            label.append(separator).append(quality);
        }
        if (!TextUtils.isEmpty(language)) {
            label.append(separator).append(language);
        }
        return label.toString();
    }

    /**
     * A voice of a package, the way every list says it: its name, then "its language, its country, its package"
     * ("عمار" and "العربية، Phonon"). Null for a voice that is no part of a package.
     */
    static String[] nameAndDetails(Context context, VoiceCatalog.InstalledVoice voice) {
        VoicePackage pack = VoicePackage.ofVoice(voice.engineName);
        if (pack == null) {
            return null;
        }
        NeuralVoices.Spec s = NeuralVoices.find(voice.engineName);
        CadenceVoices.Spec cadence = CadenceVoices.find(voice.engineName);
        String name = cadence != null ? CadenceVoices.baseName(CadenceVoices.displayName(context, cadence))
                : s.tiny != null ? NeuralVoices.tinyLabel(context, s, false) : NeuralVoices.baseName(context, s);
        String language = s != null && s.tiny != null ? TinyWords.languageInList(context, s.tiny) : "";
        if (language.isEmpty()) {
            language = VoiceCatalog.getLocalizedLanguageName(context, voice.langDirName);
        }
        StringBuilder details = new StringBuilder();
        for (String part : new String[]{language, s == null ? "" : NeuralVoices.placeName(context, s), pack.shortName(context)}) {
            if (!TextUtils.isEmpty(part)) {
                details.append(details.length() == 0 ? "" : context.getString(R.string.voice_label_separator)).append(part);
            }
        }
        return new String[]{name, details.toString()};
    }

    private static List<Choice> primaryChoices(Context context, java.util.Map<String, VoiceCatalogData.VoiceSpec> specs) {
        List<Choice> out = new ArrayList<>();
        for (VoiceCatalog.InstalledVoice voice : VoiceCatalog.getInstalledMainVoices(context)) {
            out.add(new Choice(voice.engineName, pickerLabel(context, voice, specs)));
        }
        return out;
    }

    /** The non-Arabic voices; a bilingual voice is never a secondary voice (it reads its English itself). */
    private static List<Choice> secondaryChoices(Context context, java.util.Map<String, VoiceCatalogData.VoiceSpec> specs) {
        List<Choice> out = new ArrayList<>();
        if (VoiceCatalog.getDataDir(context) == null) {
            out.add(new Choice(DEFAULT_SECONDARY, "BDL"));
            return out;
        }
        for (VoiceCatalog.InstalledVoice voice : VoiceCatalog.getInstalledSecondaryVoices(context)) {
            out.add(new Choice(voice.engineName, pickerLabel(context, voice, specs)));
        }
        return out;
    }

    private static int indexOf(List<Choice> choices, String engineName) {
        for (int i = 0; i < choices.size(); i++) {
            if (choices.get(i).engineName.equalsIgnoreCase(engineName == null ? "" : engineName)) {
                return i;
            }
        }
        return -1;
    }

    /** Fills both voice buttons and shows the secondary one only when it is used. */
    private static void bindPickers(final Activity activity) {
        java.util.Map<String, VoiceCatalogData.VoiceSpec> specs = VoicePackHelper.specsById(activity);
        final List<Choice> primary = primaryChoices(activity, specs);
        final List<Choice> secondary = secondaryChoices(activity, specs);
        String primaryVoice = getDefaultPrimaryVoice(activity);
        // A bilingual primary voice (Bassam) reads the foreign text itself: there is no secondary voice to choose.
        boolean showSecondary = !VoiceCatalog.isBilingualVoice(activity, primaryVoice)
                && BilingualHelper.isBilingual(activity) && !secondary.isEmpty();

        View secondaryLayout = activity.findViewById(R.id.layout_secondary_voice);
        if (secondaryLayout != null) {
            secondaryLayout.setVisibility(showSecondary ? View.VISIBLE : View.GONE);
        }
        int primaryTitle = showSecondary ? R.string.select_primary_voice_title : R.string.select_voice_title;
        int p = indexOf(primary, primaryVoice);
        bindButton(activity, R.id.btn_primary_voice, R.id.tv_primary_voice_label, R.id.tv_primary_voice_value,
                primaryTitle, primary, p >= 0 ? p : 0, position -> {
                    saveChoice(activity, PREF_PRIMARY_VOICE, primary.get(position).engineName);
                    bindPickers(activity);
                });
        if (showSecondary) {
            int s2 = indexOf(secondary, resolveSecondaryVoice(activity));
            bindButton(activity, R.id.btn_secondary_voice, R.id.tv_secondary_voice_label, R.id.tv_secondary_voice_value,
                    R.string.select_secondary_voice_title, secondary, s2 >= 0 ? s2 : 0, position -> {
                        saveChoice(activity, PREF_SECONDARY_VOICE, secondary.get(position).engineName);
                        bindPickers(activity);
                    });
        }
    }

    /**
     * The voice buttons of "convert with independent settings": the same lists as the app's own voice buttons,
     * but a choice changes only the convert page's settings.
     */
    static void bindConvertPickers(final Activity activity, final ConvertSettings settings) {
        java.util.Map<String, VoiceCatalogData.VoiceSpec> specs = VoicePackHelper.specsById(activity);
        final List<Choice> primary = primaryChoices(activity, specs);
        final List<Choice> secondary = secondaryChoices(activity, specs);
        int p = indexOf(primary, settings.primary);
        if (p < 0) {
            p = Math.max(0, indexOf(primary, getDefaultPrimaryVoice(activity)));
            settings.primary = primary.isEmpty() ? null : primary.get(p).engineName;
        }
        boolean showSecondary = !VoiceCatalog.isBilingualVoice(activity, settings.primary)
                && BilingualHelper.isBilingual(activity) && !secondary.isEmpty();
        View secondaryLayout = activity.findViewById(R.id.layout_cv_secondary_voice);
        if (secondaryLayout != null) {
            secondaryLayout.setVisibility(showSecondary ? View.VISIBLE : View.GONE);
        }
        bindButton(activity, R.id.btn_cv_primary_voice, R.id.tv_cv_primary_voice_label, R.id.tv_cv_primary_voice_value,
                showSecondary ? R.string.select_primary_voice_title : R.string.select_voice_title, primary, p,
                position -> {
                    settings.primary = primary.get(position).engineName;
                    settings.save(activity);
                    bindConvertPickers(activity, settings);
                });
        if (showSecondary) {
            int s2 = indexOf(secondary, settings.secondary);
            if (s2 < 0) {
                s2 = Math.max(0, indexOf(secondary, resolveSecondaryVoice(activity)));
                settings.secondary = secondary.get(s2).engineName;
            }
            bindButton(activity, R.id.btn_cv_secondary_voice, R.id.tv_cv_secondary_voice_label,
                    R.id.tv_cv_secondary_voice_value, R.string.select_secondary_voice_title, secondary, s2,
                    position -> {
                        settings.secondary = secondary.get(position).engineName;
                        settings.save(activity);
                        bindConvertPickers(activity, settings);
                    });
        }
    }

    private interface OnChosen {
        void chosen(int index);
    }

    private static void bindButton(final Activity activity, int buttonId, int labelId, int valueId, final int titleRes,
                                   final List<Choice> choices, final int selected, final OnChosen onChosen) {
        String[] labels = new String[choices.size()];
        for (int i = 0; i < choices.size(); i++) {
            labels[i] = choices.get(i).label;
        }
        PickerButton.bind(activity, activity.findViewById(buttonId), activity.findViewById(labelId),
                activity.findViewById(valueId), titleRes, labels, selected, onChosen::chosen);
    }

    /**
     * The regular Arabic voice to come back to while a bilingual voice is the primary one: the last regular
     * voice chosen if still installed, else the first regular voice of the primary list; null when there is none.
     */
    static String regularPrimaryToRestore(Context context) {
        if (context == null) {
            return null;
        }
        try {
            List<VoiceCatalog.InstalledVoice> installed = VoiceCatalog.getInstalledArabicVoices(context);
            String last = matchInstalledArabic(installed,
                    PreferenceManager.getDefaultSharedPreferences(context).getString(PREF_LAST_REGULAR_PRIMARY, null));
            if (last != null && !VoiceCatalog.isBilingualVoice(context, last)) {
                return last;
            }
            for (VoiceCatalog.InstalledVoice voice : installed) {
                if (!VoiceCatalog.isBilingualVoice(context, voice.engineName)) {
                    return voice.engineName;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** Makes {@code voice} the default primary (Arabic) or secondary voice, as the pickers do. */
    public static void saveDefaultVoice(Context context, boolean primary, String voice) {
        if (context != null && voice != null) {
            saveChoice(context, primary ? PREF_PRIMARY_VOICE : PREF_SECONDARY_VOICE, voice);
        }
    }

    /** Stores a picker choice and tells the speech service when it actually changed. */
    private static void saveChoice(Context context, String key, String voice) {
        try {
            if (PREF_PRIMARY_VOICE.equals(key)) {
                ReaderVoices.followFasih(context);
            }
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
            if (!voice.equalsIgnoreCase(prefs.getString(key, ""))) {
                SharedPreferences.Editor editor = prefs.edit().putString(key, voice);
                if (PREF_PRIMARY_VOICE.equals(key)) {
                    // Remember the regular (not bilingual) voice that is left or chosen.
                    String old = getDefaultPrimaryVoice(context);
                    if (!VoiceCatalog.isBilingualVoice(context, voice)) {
                        editor.putString(PREF_LAST_REGULAR_PRIMARY, voice);
                    } else if (old != null && !VoiceCatalog.isBilingualVoice(context, old)) {
                        editor.putString(PREF_LAST_REGULAR_PRIMARY, old);
                    }
                }
                if (PREF_PRIMARY_VOICE.equals(key)) {
                    // The new default is no longer "another app's choice": a screen reader that cached it
                    // through setLanguage must follow the next default the user picks.
                    Set<String> choices = new HashSet<>(prefs.getStringSet(PREF_EXTERNAL_CHOICES, new HashSet<String>()));
                    if (choices.remove(voice.toLowerCase(java.util.Locale.ROOT))) {
                        editor.putStringSet(PREF_EXTERNAL_CHOICES, choices);
                    }
                }
                editor.apply();
                LocalBroadcastManager.getInstance(context).sendBroadcast(new Intent(RHVoiceService.ACTION_CONFIG_CHANGE));
            }
        } catch (Throwable ignored) {
        }
    }
}
