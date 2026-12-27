package org.pbt.fasih;

import android.content.Context;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.List;

/**
 * The filters of a language's voice list. Every group is used together with the others: a voice is
 * shown when it matches all of them (download state, gender, quality, and bilingual when it is on).
 */
final class VoiceFilter {
    static final int ANY = 0;

    static final int DOWNLOADED = 1;
    static final int NOT_DOWNLOADED = 2;

    static final int MALE = 1;
    static final int FEMALE = 2;

    static final int COMPACT = 1;
    static final int PREMIUM = 2;
    static final int NEURAL = 3;

    private static final String STATE_KEY = "state_voice_filter";

    int download = ANY;
    int gender = ANY;
    int quality = ANY;
    boolean bilingual;

    boolean isAll() {
        return download == ANY && gender == ANY && quality == ANY && !bilingual;
    }

    void reset() {
        download = ANY;
        gender = ANY;
        quality = ANY;
        bilingual = false;
    }

    boolean matches(Context context, VoiceCatalogData.VoiceSpec voice) {
        if (voice == null) {
            return false;
        }
        if (download != ANY) {
            boolean installed = VoiceCatalog.isVoiceInstalled(context, voice);
            if (installed != (download == DOWNLOADED)) {
                return false;
            }
        }
        if (gender != ANY && !(gender == MALE ? "male" : "female").equals(VoiceListHelper.resolveVoiceGender(context, voice))) {
            return false;
        }
        if (quality != ANY && !qualityName(quality).equals(VoiceListHelper.resolveVoiceQuality(context, voice))) {
            return false;
        }
        return !bilingual || isBilingual(context, voice);
    }

    /** The quality of a filter as the voices have it. */
    static String qualityName(int quality) {
        return quality == COMPACT ? "compact" : quality == PREMIUM ? "premium" : NeuralVoices.QUALITY;
    }

    static boolean isBilingual(Context context, VoiceCatalogData.VoiceSpec voice) {
        return voice != null && (voice.bilingual || VoiceCatalog.isBilingualVoice(context, voice.id));
    }

    static boolean anyBilingual(Context context, List<VoiceCatalogData.VoiceSpec> voices) {
        for (VoiceCatalogData.VoiceSpec voice : voices) {
            if (isBilingual(context, voice)) {
                return true;
            }
        }
        return false;
    }

    /** "All", or the filters that are on, in the order of the dialog. */
    String describe(Context context) {
        if (isAll()) {
            return context.getString(R.string.voice_filter_all);
        }
        List<String> parts = new ArrayList<>();
        if (download != ANY) {
            parts.add(context.getString(download == DOWNLOADED ? R.string.voice_filter_opt_downloaded
                    : R.string.voice_filter_opt_not_downloaded));
        }
        if (gender != ANY) {
            parts.add(context.getString(gender == MALE ? R.string.voice_filter_opt_male : R.string.voice_filter_opt_female));
        }
        if (quality != ANY) {
            parts.add(quality == COMPACT ? "Compact" : quality == PREMIUM ? "Premium" : NeuralVoices.qualityWord(context));
        }
        if (bilingual) {
            parts.add(context.getString(R.string.voice_bilingual_badge));
        }
        String text = parts.get(0);
        for (int i = 1; i < parts.size(); i++) {
            text = context.getString(R.string.voice_filter_join, text, parts.get(i));
        }
        return text;
    }

    void save(Bundle out) {
        out.putIntArray(STATE_KEY, new int[]{download, gender, quality, bilingual ? 1 : 0});
    }

    void restore(Bundle in) {
        int[] v = in != null ? in.getIntArray(STATE_KEY) : null;
        if (v == null || v.length != 4) {
            return;
        }
        download = v[0] >= ANY && v[0] <= NOT_DOWNLOADED ? v[0] : ANY;
        gender = v[1] >= ANY && v[1] <= FEMALE ? v[1] : ANY;
        quality = v[2] >= ANY && v[2] <= NEURAL ? v[2] : ANY;
        bilingual = v[3] == 1;
    }
}
