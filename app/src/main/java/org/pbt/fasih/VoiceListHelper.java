package org.pbt.fasih;

import android.content.Context;
import android.text.TextUtils;
import android.view.View;
import android.widget.Toast;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class VoiceListHelper {
    public static final int ACTION_ID_UPDATE = 0x7f0a7001;
    public static final int ACTION_ID_SAMPLE = 0x7f0a7002;
    public static final int ACTION_ID_DELETE = 0x7f0a7003;
    public static final int ACTION_ID_CANCEL_DOWNLOAD = 0x7f0a7004;
    public static final int ACTION_ID_USE = 0x7f0a7005;
    public static final int ACTION_ID_EXPORT = 0x7f0a7006;
    public static final int ACTION_ID_EDIT = 0x7f0a7007;

    /** The voice the person added that a row stands for, or null for Fasih's own. */
    static AddedVoices.Voice addedOf(VoiceCatalogData.VoiceSpec voice) {
        NeuralVoices.Spec s = voice == null ? null : NeuralVoices.find(voice.id);
        return s == null ? null : s.added;
    }

    private VoiceListHelper() {
    }

    public static String resolveVoiceQuality(Context context, VoiceCatalogData.VoiceSpec voice) {
        if (voice == null) {
            return "";
        }
        String q = voice.quality != null ? voice.quality.trim().toLowerCase(Locale.ROOT) : "";
        if ("compact".equals(q) || "premium".equals(q) || "official".equals(q) || CadenceVoices.QUALITY.equals(q)
                || NeuralVoices.QUALITY.equals(q)) {
            return q;
        }
        if (CadenceVoices.isCadence(voice)) {
            return CadenceVoices.QUALITY;
        }
        if (context != null) {
            try {
                File dir = VoiceCatalog.getVoiceFolder(context, voice);
                if (dir != null && dir.isDirectory()) {
                    if (UnitsPackageHelper.isUnitVoiceDir(dir)) {
                        return "premium";
                    }
                    if (new File(dir, "variants").isDirectory()) {
                        return "compact";
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        String idLow = voice.id != null ? voice.id.toLowerCase(Locale.ROOT) : "";
        String nameLow = voice.nameEn != null ? voice.nameEn.toLowerCase(Locale.ROOT) : "";
        if (idLow.endsWith("-premium") || nameLow.contains("(premium)") || nameLow.endsWith(" premium")) {
            return "premium";
        }
        if (nameLow.contains("(compact)")) {
            return "compact";
        }
        return "";
    }

    /** Whether any voice of the list has {@code quality} ("compact", "premium", "neural"). */
    static boolean hasQuality(Context context, List<VoiceCatalogData.VoiceSpec> voices, String quality) {
        for (int i = 0; voices != null && i < voices.size(); i++) {
            if (quality.equals(resolveVoiceQuality(context, voices.get(i)))) {
                return true;
            }
        }
        return false;
    }

    public static String resolveVoiceGender(Context context, VoiceCatalogData.VoiceSpec voice) {
        if (voice == null) {
            return "";
        }
        String g = voice.gender != null ? voice.gender.trim().toLowerCase(Locale.ROOT) : "";
        if ("male".equals(g) || "female".equals(g)) {
            return g;
        }
        if (context != null) {
            try {
                File dir = VoiceCatalog.getVoiceFolder(context, voice);
                if (dir != null) {
                    File vi = new File(dir, "voice.info");
                    if (vi.isFile()) {
                        String fg = VoiceCatalog.readVoiceInfoField(vi, "gender", "");
                        if (fg != null) {
                            String norm = fg.trim().toLowerCase(Locale.ROOT);
                            if ("male".equals(norm) || "female".equals(norm)) {
                                return norm;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return "";
    }

    public static boolean isArabicVoice(VoiceCatalogData.LanguageSpec langSpec, VoiceCatalogData.VoiceSpec voice) {
        if (langSpec != null) {
            return langSpec.isArabic;
        }
        if (voice == null || TextUtils.isEmpty(voice.languageId)) {
            return false;
        }
        return "Arabic".equalsIgnoreCase(voice.languageId) || "Arabic_fasih".equalsIgnoreCase(voice.languageId);
    }

    public static String resolveInstalledEngineName(
            Context context,
            VoiceCatalogData.LanguageSpec langSpec,
            VoiceCatalogData.VoiceSpec voice) {
        if (context == null || voice == null) {
            return "";
        }
        try {
            File dir = VoiceCatalog.getVoiceFolder(context, voice);
            if (dir != null) {
                File vi = new File(dir, "voice.info");
                if (vi.isFile()) {
                    String nm = VoiceCatalog.readVoiceInfoField(vi, "name", "");
                    if (!TextUtils.isEmpty(nm)) {
                        return nm.trim();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            List<VoiceCatalog.InstalledVoice> installedList = isArabicVoice(langSpec, voice)
                    ? VoiceCatalog.getInstalledArabicVoices(context)
                    : VoiceCatalog.getInstalledSecondaryVoices(context);
            if (installedList != null) {
                for (int i = 0; i < installedList.size(); i++) {
                    VoiceCatalog.InstalledVoice iv = installedList.get(i);
                    if (iv == null) {
                        continue;
                    }
                    if ((!TextUtils.isEmpty(iv.folderId) && iv.folderId.equalsIgnoreCase(voice.id))
                            || (!TextUtils.isEmpty(iv.engineName) && iv.engineName.equalsIgnoreCase(voice.id))
                            || (!TextUtils.isEmpty(voice.nameEn) && !TextUtils.isEmpty(iv.engineName)
                                    && iv.engineName.equalsIgnoreCase(voice.nameEn))) {
                        return iv.engineName;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return voice.id != null ? voice.id : "";
    }

    public static boolean isCurrentDefaultVoice(
            Context context,
            VoiceCatalogData.LanguageSpec langSpec,
            VoiceCatalogData.VoiceSpec voice) {
        if (context == null || voice == null || !VoiceCatalog.isVoiceInstalled(context, voice)) {
            return false;
        }
        boolean arabic = isArabicVoice(langSpec, voice);
        // While a bilingual voice is the primary one, no secondary voice is in use, so none is "current".
        if (!arabic && VoiceCatalog.isBilingualVoice(context, VoiceSelectorHelper.getDefaultPrimaryVoice(context))) {
            return false;
        }
        String current = arabic
                ? VoiceSelectorHelper.getDefaultPrimaryVoice(context)
                : VoiceSelectorHelper.resolveSecondaryVoice(context);
        if (TextUtils.isEmpty(current)) {
            return false;
        }
        String engineName = resolveInstalledEngineName(context, langSpec, voice);
        if (!TextUtils.isEmpty(engineName) && current.equalsIgnoreCase(engineName)) {
            return true;
        }
        if (!TextUtils.isEmpty(voice.id) && current.equalsIgnoreCase(voice.id)) {
            return true;
        }
        return !TextUtils.isEmpty(voice.nameEn) && current.equalsIgnoreCase(voice.nameEn);
    }

    public static boolean useVoiceAsDefault(
            VoicesListActivity activity,
            VoiceCatalogData.LanguageSpec langSpec,
            VoiceCatalogData.VoiceSpec voice) {
        if (activity == null || voice == null || !VoiceCatalog.isVoiceInstalled(activity, voice)) {
            return false;
        }
        boolean arabic = isArabicVoice(langSpec, voice);
        String engineName = resolveInstalledEngineName(activity, langSpec, voice);
        if (TextUtils.isEmpty(engineName)) {
            return false;
        }
        if (!useEngineVoiceAsDefault(activity, arabic, engineName)) {
            return false;
        }
        activity.refreshAfterSelectionChange();
        return true;
    }

    /** True when {@code engineName} is the voice in use for its language (the primary or the secondary voice). */
    static boolean isCurrentDefaultEngineVoice(Context context, boolean arabic, String engineName) {
        if (context == null || TextUtils.isEmpty(engineName)) {
            return false;
        }
        if (!arabic && VoiceCatalog.isBilingualVoice(context, VoiceSelectorHelper.getDefaultPrimaryVoice(context))) {
            return false;
        }
        String current = arabic
                ? VoiceSelectorHelper.getDefaultPrimaryVoice(context)
                : VoiceSelectorHelper.resolveSecondaryVoice(context);
        return !TextUtils.isEmpty(current) && current.equalsIgnoreCase(engineName);
    }

    /**
     * "Use the voice": {@code engineName} becomes the primary voice (Arabic) or the secondary voice (another
     * language), as from the voice list. Says so in a short message; false when it cannot be used now.
     */
    static boolean useEngineVoiceAsDefault(android.app.Activity activity, boolean arabic, String engineName) {
        if (activity == null || TextUtils.isEmpty(engineName)) {
            return false;
        }
        if (!arabic && VoiceCatalog.isBilingualVoice(activity, VoiceSelectorHelper.getDefaultPrimaryVoice(activity))) {
            // A bilingual primary voice reads everything itself: the secondary voice is used again only with a
            // regular Arabic voice, so the last one comes back (or the first one installed).
            String regular = VoiceSelectorHelper.regularPrimaryToRestore(activity);
            if (regular == null) {
                Toast.makeText(activity, R.string.voice_needs_regular_arabic, Toast.LENGTH_LONG).show();
                return false;
            }
            VoiceSelectorHelper.saveDefaultVoice(activity, false, engineName);
            VoiceSelectorHelper.saveDefaultVoice(activity, true, regular);
        } else {
            VoiceSelectorHelper.saveDefaultVoice(activity, arabic, engineName);
        }
        Toast.makeText(activity, R.string.voice_set_default_toast, Toast.LENGTH_SHORT).show();
        return true;
    }

    public static void bindVoicePopup(
            final VoicesListActivity activity,
            View view,
            final VoiceCatalogData.VoiceSpec voice,
            final String displayName,
            final boolean updateAvail,
            final boolean canSample,
            final boolean isPlaying,
            final boolean installed) {
        if (view == null) {
            return;
        }
        boolean isActive = voice != null && VoiceDownloadService.getActiveTask(voice.id) != null;
        if (activity == null || voice == null || (!isActive && !updateAvail && !canSample && !installed && addedOf(voice) == null)) {
            view.setOnLongClickListener(null);
            view.setLongClickable(false);
            return;
        }
        view.setLongClickable(true);
        view.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                VoiceActionDialogHelper.showActionsDialog(
                        activity, v, voice, displayName, updateAvail, canSample, isPlaying, installed);
                return true;
            }
        });
    }

    public static boolean performVoiceAction(
            VoicesListActivity activity,
            int actionId,
            VoiceCatalogData.VoiceSpec voice,
            String displayName,
            boolean updateAvail,
            boolean canSample,
            boolean installed) {
        if (activity == null || voice == null) {
            return false;
        }
        if (actionId == ACTION_ID_CANCEL_DOWNLOAD) {
            VoiceDownloadService.TaskInfo active = VoiceDownloadService.getActiveTask(voice.id);
            boolean wasUpdate = active != null && active.isUpdate;
            VoiceDownloadService.cancelDownload(activity, voice.id);
            Toast.makeText(
                    activity,
                    wasUpdate ? R.string.voice_update_cancelled : R.string.voice_download_cancelled,
                    Toast.LENGTH_SHORT).show();
            activity.onVoiceDeleted();
            return true;
        }
        if (actionId == ACTION_ID_USE && installed) {
            VoiceCatalogData.LanguageSpec langSpec = activity.getLanguageSpecForHelper();
            if (!isCurrentDefaultVoice(activity, langSpec, voice)) {
                return useVoiceAsDefault(activity, langSpec, voice);
            }
            return false;
        }
        if (actionId == ACTION_ID_UPDATE && updateAvail) {
            activity.startVoiceDownloadFromHelper(voice, true);
            return true;
        }
        if (actionId == ACTION_ID_SAMPLE && canSample) {
            VoiceManagerHelper.VoiceSampleController ctrl = activity.getSampleControllerForHelper();
            if (ctrl != null) {
                boolean here = installed || voice.sampleUrl != null && voice.sampleUrl.startsWith("/");
                if (!here && !VoiceCatalog.isNetworkAvailable(activity)) {
                    Toast.makeText(activity, R.string.voice_internet_required, Toast.LENGTH_SHORT).show();
                } else {
                    VoiceCatalogData.VoiceSpec target = voice;
                    if (installed && !voice.hasSample) {
                        target = new VoiceCatalogData.VoiceSpec(
                                voice.id, voice.nameEn, voice.nameAr, voice.languageId, voice.voiceDirLang,
                                voice.version, voice.dataUrl, voice.dataMd5, voice.sha256,
                                voice.sizeBytes, voice.sampleUrl, true, voice.hasConsonantRepair);
                        target.versionName = voice.versionName;
                        target.gender = voice.gender;
                        target.quality = voice.quality;
                        target.requiresLanguage = voice.requiresLanguage;
                    }
                    ctrl.toggleSample(activity.getLanguageSpecForHelper(), target);
                }
            }
            return true;
        }
        if ((actionId == ACTION_ID_EXPORT || actionId == ACTION_ID_DELETE) && CadenceVoices.isCadence(voice)) {
            return false;
        }
        // a voice the person added is theirs to change, export or delete also while its language's package is not here
        boolean own = addedOf(voice) != null;
        if (actionId == ACTION_ID_EDIT && own) {
            activity.startActivity(AddedVoiceActivity.forVoice(activity, addedOf(voice)));
            return true;
        }
        if (actionId == ACTION_ID_EXPORT && (installed || own)) {
            VoiceCatalog.InstalledVoice voiceToExport = VoicePackUi.installedVoiceOf(activity, voice);
            if (voiceToExport != null) {
                java.util.List<VoiceCatalog.InstalledVoice> one = new java.util.ArrayList<>();
                one.add(voiceToExport);
                VoicePackUi.export(activity, one);
            }
            return true;
        }
        if (actionId == ACTION_ID_DELETE && (installed || own)) {
            activity.confirmDeleteVoiceFromHelper(voice, displayName);
            return true;
        }
        return false;
    }

    public static void sortInstalledVoicesFirst(Context context, List<VoiceCatalogData.VoiceSpec> voices) {
        if (context == null || voices == null || voices.size() <= 1) {
            return;
        }
        List<VoiceCatalogData.VoiceSpec> own = new ArrayList<>();       // what the person added comes before all
        List<VoiceCatalogData.VoiceSpec> inst = new ArrayList<>();
        List<VoiceCatalogData.VoiceSpec> uninst = new ArrayList<>();
        for (int i = 0; i < voices.size(); i++) {
            VoiceCatalogData.VoiceSpec v = voices.get(i);
            if (addedOf(v) != null) {
                own.add(v);
            } else if (VoiceCatalog.isVoiceInstalled(context, v)) {
                inst.add(v);
            } else {
                uninst.add(v);
            }
        }
        voices.clear();
        voices.addAll(own);
        voices.addAll(inst);
        voices.addAll(uninst);
    }
}
