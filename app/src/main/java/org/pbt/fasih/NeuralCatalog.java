package org.pbt.fasih;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The neural voices of Fasih's own engine that the online catalogue adds to Khaled, Mixer TTS and Linda ("neuralPackages"):
 * packages of their own, Arabic or English, and more voices for Mixer TTS. None came with the app.
 */
final class NeuralCatalog {
    static final class Pack {
        final String key;
        final String language;
        final String url;
        final String sha256;
        final long size;
        final PublishedVoices.More more;
        /** Those the app does not have, in the order of their places in the file; the first one's place. */
        final List<Voice> voices = new ArrayList<>();

        Pack(String key, String language, String url, String sha256, long size, PublishedVoices.More more) {
            this.key = key;
            this.language = language;
            this.url = url;
            this.sha256 = sha256;
            this.size = size;
            this.more = more;
        }
    }

    static final class Voice {
        final String id;
        final int speaker;
        final String nameEn;
        final String nameAr;
        final boolean female;
        final boolean endsOnlyWithFullStop;
        final float speed;

        Voice(String id, int speaker, String nameEn, String nameAr, boolean female, boolean endsOnlyWithFullStop, float speed) {
            this.id = id;
            this.speaker = speaker;
            this.nameEn = nameEn;
            this.nameAr = nameAr;
            this.female = female;
            this.endsOnlyWithFullStop = endsOnlyWithFullStop;
            this.speed = speed;
        }
    }

    /** By key, in the order of the catalogue; {@link NeuralPackage#MIXER} may be one of them. */
    static volatile Map<String, Pack> PACKS = Collections.emptyMap();

    private NeuralCatalog() {
    }

    static void publish(Map<String, Pack> published) {
        PACKS = Collections.unmodifiableMap(new LinkedHashMap<>(published));
    }

    static Pack of(String pack) {
        return pack == null ? null : PACKS.get(pack);
    }
}
