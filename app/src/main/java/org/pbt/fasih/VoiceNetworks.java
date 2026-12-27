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
        final File folder;
        final String label;

        Entry(File folder, String label) {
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
                out.add(new Entry(folder, VoiceSelectorHelper.pickerLabel(context, v)));
            }
        }
        return out;
    }

    /** False while the main voice is a neural one and no other voice in use is Premium: the networks would change nothing. */
    static boolean matterNow(Context context) {
        if (!NeuralVoices.isNeural(VoiceSelectorHelper.getDefaultPrimaryVoice(context)) || VoiceSettings.isEnabled(context)) {
            return true;
        }
        android.content.SharedPreferences prefs = android.preference.PreferenceManager.getDefaultSharedPreferences(context);
        for (String voice : new String[]{VoiceSelectorHelper.resolveSecondaryVoice(context),
                prefs.getString("voice_for_numbers", null), prefs.getString("voice_for_emojis", null)}) {
            if (voice != null && (FasihQualityHelper.premiumFolder(context, voice, true) != null
                    || FasihQualityHelper.premiumFolder(context, voice, false) != null)) {
                return true;
            }
        }
        for (String voice : ScriptVoices.inUse(context)) {
            if (FasihQualityHelper.premiumFolder(context, voice, false) != null) {
                return true;
            }
        }
        return false;
    }

    static boolean isOn(File folder) {
        return new File(folder, ON_FILE).isFile() && hasNetwork(folder);
    }

    /**
     * The networks the engine uses (NET_VERSION in us_core.cpp). 2, Riad 3.0: learned four times longer; 3, Riad 3.1:
     * learned with the exact pitch at the units' edges. One learned before is learned again.
     */
    static final int NET_VERSION = 3;
    private static final int NET_MAGIC = 0x314E4A46;   // "FJN1"

    /** A network the engine will use: learned, and by the current way of learning. */
    static boolean hasNetwork(File folder) {
        return netVersion(folder) == NET_VERSION;
    }

    /** A network learned by an earlier version of Fasih, which the engine no longer uses until it is learned again. */
    static boolean hasOldNetwork(File folder) {
        int v = netVersion(folder);
        return v > 0 && v < NET_VERSION;
    }

    /** The version written in join.fasihnet, 0 when there is none or it cannot be read. */
    private static int netVersion(File folder) {
        File f = new File(folder, NET_FILE);
        if (f.length() <= 1024) {
            return 0;
        }
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] h = new byte[8];
            int n = 0;
            while (n < 8) {
                int r = in.read(h, n, 8 - n);
                if (r < 0) {
                    return 0;
                }
                n += r;
            }
            java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(h).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            return b.getInt(0) == NET_MAGIC ? b.getInt(4) : 0;
        } catch (Exception e) {
            return 0;
        }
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
