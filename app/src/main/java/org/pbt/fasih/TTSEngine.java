/* Copyright (C) 2013, 2014, 2016, 2017, 2021, 2022  Olga Yakovleva <olga@rhvoice.org> */

/* This program is free software: you can redistribute it and/or modify */
/* it under the terms of the GNU Lesser General Public License as published by */
/* the Free Software Foundation, either version 2.1 of the License, or */
/* (at your option) any later version. */

/* This program is distributed in the hope that it will be useful, */
/* but WITHOUT ANY WARRANTY; without even the implied warranty of */
/* MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the */
/* GNU Lesser General Public License for more details. */

/* You should have received a copy of the GNU Lesser General Public License */
/* along with this program.  If not, see <https://www.gnu.org/licenses/>. */

package org.pbt.fasih;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class TTSEngine {
    private long data;

    private static native void onClassInit();

    private native void onInit(String data_path, String config_path, String[] resource_paths, String pkgPath, Logger logger) throws RHVoiceException;

    private native void onShutdown();

    private native VoiceInfo[] doGetVoices();

    private native void doSpeak(String text, SynthesisParameters params, TTSClient client) throws RHVoiceException;

    private native boolean doReleaseVoice(String name);

    /** Progress of a voice network being learned (0 to 1); returning false stops the work. */
    public interface LearnListener {
        boolean onProgress(double fraction);
    }

    /**
     * Learns a Premium voice's join network into join.fasihnet in {@code voiceDir}. Returns {accuracy with
     * the network, without it}, or null when it was stopped, failed, or did not learn better than the plain cost.
     */
    private static native double[] doLearnJoinNet(String voiceDir, LearnListener listener);

    static double[] learnJoinNet(String voiceDir, LearnListener listener) {
        return doLearnJoinNet(voiceDir, listener);
    }

    static {
        System.loadLibrary("RHVoice_jni");
        onClassInit();
    }

    public TTSEngine(String data_path, String config_path, String[] resource_paths, String pkgPath, Logger logger) throws RHVoiceException {
        onInit(data_path, config_path, resource_paths, pkgPath, logger);
    }

    public TTSEngine(String data_path, String config_path, List<String> resource_paths, String pkgPath, Logger logger) throws RHVoiceException {
        this(data_path, config_path, resource_paths.toArray(new String[resource_paths.size()]), pkgPath, logger);
    }

    public TTSEngine() throws RHVoiceException {
        this("", "", new String[0], "", null);
    }

    public void shutdown() {
        onShutdown();
    }

    /** The voices loaded in memory (those this engine has spoken with), each with the time it last began to speak. */
    private final Map<String, Long> usedVoices = new HashMap<>();

    private void noteVoices(String profile) {
        if (profile == null) {
            return;
        }
        synchronized (usedVoices) {
            for (String part : profile.split("\\+")) {
                String name = part.trim().toLowerCase(Locale.ROOT);
                if (!name.isEmpty()) {
                    usedVoices.put(name, android.os.SystemClock.uptimeMillis());
                }
            }
        }
    }

    /** A copy of {@link #usedVoices}, names in lower case. */
    public Set<String> usedVoices() {
        synchronized (usedVoices) {
            return new HashSet<>(usedVoices.keySet());
        }
    }

    /** How long ago each of {@link #usedVoices} last began to speak, in milliseconds. */
    Map<String, Long> silentFor() {
        long now = android.os.SystemClock.uptimeMillis();
        Map<String, Long> out = new HashMap<>();
        synchronized (usedVoices) {
            for (Map.Entry<String, Long> e : usedVoices.entrySet()) {
                out.put(e.getKey(), now - e.getValue());
            }
        }
        return out;
    }

    /**
     * Frees the memory of one of {@link #usedVoices}; it loads again when it next speaks. Only for whoever holds the
     * engine: never while it speaks.
     */
    void releaseVoice(String name) {
        doReleaseVoice(name);
        synchronized (usedVoices) {
            usedVoices.remove(name);
        }
    }

    public List<VoiceInfo> getVoices() {
        return Arrays.asList(doGetVoices());
    }

    public static String sanitizeUtf16(String text) {
        if (text == null || text.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(text.length());
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char ch = text.charAt(i);
            if (Character.isHighSurrogate(ch)) {
                if (i + 1 < len && Character.isLowSurrogate(text.charAt(i + 1))) {
                    sb.append(ch);
                    sb.append(text.charAt(i + 1));
                    i++;
                } else {
                    sb.append(' ');
                }
            } else if (Character.isLowSurrogate(ch)) {
                sb.append(' ');
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    public void speak(String text, SynthesisParameters params, TTSClient client) throws RHVoiceException {
        if (params.getVoiceProfile() == null)
            throw new RHVoiceException("Voice not set");
        String sanitized = sanitizeUtf16(text);
        if (sanitized.trim().isEmpty()) return;
        noteVoices(params.getVoiceProfile());
        try {
            doSpeak(sanitized, params, client);
        } catch (RHVoiceException e) {
            if (e.getMessage() != null && e.getMessage().contains("Invalid UTF-16")) {
                String fallbackClean = sanitized.replaceAll("[\\uD800-\\uDFFF]", " ");
                if (!fallbackClean.trim().isEmpty()) {
                    doSpeak(fallbackClean, params, client);
                    return;
                }
            }
            throw e;
        }
    }
}
