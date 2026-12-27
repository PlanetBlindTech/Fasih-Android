package org.pbt.fasih;

import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Whether voices are installed, and installed voices and languages listed first. */
public final class VoiceSortHelper {

    private VoiceSortHelper() {
    }

    /** True when any voice of {@code language} is installed (for Arabic: any Arabic voice). */
    public static boolean hasAnyInstalledVoice(Context context, VoiceCatalogData.LanguageSpec language) {
        if (context == null || language == null) {
            return false;
        }
        if (language.isArabic && !VoiceCatalog.getInstalledArabicVoices(context).isEmpty()) {
            return true;
        }
        if (language.voices != null) {
            for (VoiceCatalogData.VoiceSpec voice : language.voices) {
                if (voice != null && VoiceCatalog.isVoiceInstalled(context, voice)) {
                    return true;
                }
            }
        }
        for (VoicePackage p : VoicePackage.rowsOf(language.id)) {
            if (p.isInstalled(context)) {
                return true;
            }
        }
        File dataDir = VoiceCatalog.getDataDir(context);
        if (dataDir != null && language.id != null) {
            File[] folders = new File(dataDir, "voices/" + language.id).listFiles();
            if (folders != null) {
                for (File folder : folders) {
                    if (VoiceCatalog.isVoiceFolderValid(folder)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * True when {@code voice} is installed: its expected folder is valid, or a valid folder in its
     * language folder (matched without regard to case) has its id as folder name or voice name.
     */
    public static boolean isVoiceInstalledRobust(Context context, VoiceCatalogData.VoiceSpec voice) {
        if (context == null || voice == null) {
            return false;
        }
        if (voice.voiceDirLang == null || voice.id == null) {
            return false;
        }
        // The installed voices are read from the folders once and kept (FasihCache), not for every voice of a list.
        List<VoiceCatalog.InstalledVoice> installed = "Arabic".equalsIgnoreCase(voice.voiceDirLang)
                ? VoiceCatalog.getInstalledArabicVoices(context) : VoiceCatalog.getInstalledSecondaryVoices(context);
        for (VoiceCatalog.InstalledVoice one : installed) {
            if (voice.voiceDirLang.equalsIgnoreCase(one.langDirName)
                    && (voice.id.equalsIgnoreCase(one.folderId) || voice.id.equalsIgnoreCase(one.engineName))) {
                return true;
            }
        }
        return false;
    }

    /** Moves languages with an installed voice to the front, keeping the order within each group. */
    public static void sortLanguagesWithInstalledFirst(Context context, List<VoiceCatalogData.LanguageSpec> languages) {
        if (context == null || languages == null || languages.size() <= 1) {
            return;
        }
        List<VoiceCatalogData.LanguageSpec> withVoices = new ArrayList<>();
        List<VoiceCatalogData.LanguageSpec> others = new ArrayList<>();
        for (VoiceCatalogData.LanguageSpec language : languages) {
            if (language != null) {
                (hasAnyInstalledVoice(context, language) ? withVoices : others).add(language);
            }
        }
        languages.clear();
        languages.addAll(withVoices);
        languages.addAll(others);
    }
}
