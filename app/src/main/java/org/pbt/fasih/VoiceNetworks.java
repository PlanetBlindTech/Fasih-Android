package org.pbt.fasih;

import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Fasih 2.2's voice networks: a Premium voice can get a small neural network, learned once from its own recordings,
 * that the engine uses to choose the recorded pieces it joins. The network is kept with the voice (join.fasihnet);
 * join.on in the voice's folder switches it on, and the engine picks the switch up within two seconds.
 */
final class VoiceNetworks {
    static final String NET_FILE = "join.fasihnet";
    static final String ON_FILE = "join.on";

    private VoiceNetworks() {
    }

    /** An installed Premium voice and its folder. */
    static final class Entry {
        final VoiceCatalog.InstalledVoice voice;
        final File folder;
        final String label;

        Entry(VoiceCatalog.InstalledVoice voice, File folder, String label) {
            this.voice = voice;
            this.folder = folder;
            this.label = label;
        }
    }

    /** The installed Premium (unit-selection) voices, in the order of the voice lists. */
    static List<Entry> premiumVoices(Context context) {
        List<Entry> out = new ArrayList<>();
        File dataDir = VoiceCatalog.getDataDir(context);
        if (dataDir == null) {
            return out;
        }
        for (VoiceCatalog.InstalledVoice v : VoiceCatalog.getInstalledAllVoices(context)) {
            if (v == null || v.folderId == null || v.langDirName == null) {
                continue;
            }
            File folder = new File(new File(new File(dataDir, "voices"), v.langDirName), v.folderId);
            if (new File(folder, "units.bin").isFile()) {
                out.add(new Entry(v, folder, VoiceSelectorHelper.pickerLabel(context, v)));
            }
        }
        return out;
    }

    static boolean isOn(File folder) {
        return new File(folder, ON_FILE).isFile() && hasNetwork(folder);
    }

    static boolean hasNetwork(File folder) {
        return new File(folder, NET_FILE).length() > 1024;
    }

    /** Switches the network on (it must have been learned) or off; what was learned is kept either way. */
    static boolean setOn(File folder, boolean on) {
        File flag = new File(folder, ON_FILE);
        try {
            if (on) {
                return hasNetwork(folder) && (flag.isFile() || flag.createNewFile());
            }
            return !flag.exists() || flag.delete();
        } catch (Exception e) {
            return false;
        }
    }

    /** Learns the voice's network now (a minute or several); null when stopped or when it could not be learned. */
    static double[] learn(File folder, TTSEngine.LearnListener listener) {
        try {
            double[] result = TTSEngine.learnJoinNet(folder.getAbsolutePath(), listener);
            if (result == null) {
                new File(folder, NET_FILE + ".part").delete();
            }
            return result;
        } catch (Throwable t) {
            new File(folder, NET_FILE + ".part").delete();
            return null;
        }
    }
}
