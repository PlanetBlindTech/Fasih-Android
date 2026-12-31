package org.pbt.fasih;

import android.content.Context;
import android.text.TextUtils;

import java.util.LinkedHashSet;
import java.util.Set;

/** The words of the Tiny Voca packages: their names, what is said of them, and the styles of their voices. */
final class TinyWords {
    private TinyWords() {
    }

    /** "إخباري", "news": what the author calls the voice, or "". */
    static String style(Context context, String style) {
        int id;
        switch (style) {
            case "assistant": id = R.string.tiny_style_assistant; break;
            case "news": id = R.string.tiny_style_news; break;
            case "story": id = R.string.tiny_style_story; break;
            case "promo": id = R.string.tiny_style_promo; break;
            case "calm": id = R.string.tiny_style_calm; break;
            case "brisk": id = R.string.tiny_style_brisk; break;
            case "neutral": id = R.string.tiny_style_neutral; break;
            case "conversation": id = R.string.tiny_style_conversation; break;
            case "happy": id = R.string.tiny_style_happy; break;
            case "sad": id = R.string.tiny_style_sad; break;
            case "anger": id = R.string.tiny_style_anger; break;
            case "fear": id = R.string.tiny_style_fear; break;
            case "surprise": id = R.string.tiny_style_surprise; break;
            case "disgust": id = R.string.tiny_style_disgust; break;
            default: return "";
        }
        return context.getString(id);
    }

    /** The language after a voice's name in the lists: the dialect, or "" for formal Arabic, which the letters of its name say. */
    static String languageInList(Context context, TinyCatalog.Pack p) {
        switch (p.family) {
            case "ar": return "";
            case "sa": return context.getString(R.string.tiny_saudi);
            case "lv": return context.getString(R.string.tiny_levantine);
            case "eg": return context.getString(R.string.tiny_egyptian);
            default: return VoiceCatalog.getLocalizedLanguageName(context, p.language);
        }
    }

    /** The language's name; in Arabic one that can follow "الأصوات" where Android's cannot ("الغاندا"). */
    private static String languageName(Context context, String language) {
        if (VoiceCatalog.isArabicLocale(context)) {
            switch (language) {
                case "Brazilian-Portuguese": return "البرتغالية البرازيلية";
                case "Luganda": return "اللوغندية";
                case "Malay": return "الملايوية";
                case "Swahili": return "السواحيلية";
                case "Sinhala": return "السنهالية";
            }
        }
        return VoiceCatalog.getLocalizedLanguageName(context, language);
    }

    /** "الأصوات الروائية", "الأصوات الإنجليزية متعددة الأساليب", "الأصوات الإسبانية". */
    static String name(Context context, TinyCatalog.Group g) {
        String own = g.words == null ? "" : g.words.name(context);
        if (!own.isEmpty()) {
            return own;
        }
        String language = languageName(context, g.language);
        if (g.packs.get(0).more != null && !TinyCatalog.BUILT_IN.containsKey(g.packs.get(0).key)) {
            // added online without a name of its own: its author tells it from the app's own package of that language
            return context.getString(R.string.tiny_voices_of, language) + " (" + g.packs.get(0).author + ")";
        }
        switch (g.kind) {
            case "formal": return context.getString(R.string.tiny_voices_of, context.getString(R.string.tiny_msa));
            case "saudi": return context.getString(R.string.tiny_voices_of, context.getString(R.string.tiny_saudi));
            case "levantine": return context.getString(R.string.tiny_voices_of, context.getString(R.string.tiny_levantine));
            case "egyptian": return context.getString(R.string.tiny_voices_of, context.getString(R.string.tiny_egyptian));
            case "narrators": return context.getString(R.string.tiny_narrators);
            case "bilingual": return context.getString(R.string.tiny_bilingual);
            case "styles": return "Arabic".equals(g.language) ? context.getString(R.string.tiny_styles) : context.getString(R.string.tiny_styles_of, language);
            case "quality": return context.getString(R.string.tiny_quality_of, language);
            case "varied": return context.getString(R.string.tiny_varied_of, language);
            default: return context.getString(R.string.tiny_voices_of, language);
        }
    }

    /** Whose it is and what it is built on, what its voices are, and a warning when it has no clear licence. */
    static String description(Context context, TinyCatalog.Group g) {
        Set<String> authors = new LinkedHashSet<>();
        boolean unclear = false;
        for (TinyCatalog.Pack p : g.packs) {
            authors.add(p.author);
            unclear |= p.license.isEmpty() || p.license.equals("other");
        }
        StringBuilder b = new StringBuilder(context.getString(R.string.tiny_about,
                TextUtils.join(context.getString(R.string.voice_label_separator), authors)));
        String own = g.words == null ? "" : g.words.description(context);
        add(b, own.isEmpty() ? voices(context, g) : own);
        if (g.language.equals("Persian") || g.language.equals("Urdu")) {
            add(b, context.getString(R.string.tiny_has_main));
        }
        if (unclear) {
            add(b, context.getString(R.string.tiny_no_license));
        }
        return b.toString();
    }

    /** "تضم صوتين إسبانيين: أحدهما نسائي والآخر رجالي." */
    private static String voices(Context context, TinyCatalog.Group g) {
        switch (g.kind) {
            case "formal": return context.getString(R.string.tiny_has_formal);
            case "styles": return context.getString(R.string.tiny_has_styles);
            case "narrators": return context.getString(R.string.tiny_has_narrators);
            case "bilingual": return context.getString(R.string.tiny_has_bilingual);
            case "levantine": return context.getString(R.string.tiny_has_levantine);
            case "egyptian": return context.getString(R.string.tiny_has_egyptian);
            case "saudi":
                for (TinyCatalog.Pack p : g.packs) {
                    if (!p.isDialect()) {
                        return context.getString(R.string.tiny_has_saudi, p.voices.get(0).code);
                    }
                }
                break;
        }
        int count = 0;
        int female = 0;
        int male = 0;
        for (TinyCatalog.Pack p : g.packs) {
            for (TinyCatalog.Voice v : p.voices) {
                count++;
                female += v.gender.equals("f") ? 1 : 0;
                male += v.gender.equals("m") ? 1 : 0;
            }
        }
        if (g.language.equals("Hindi")) {
            return context.getString(R.string.tiny_has_emotions);
        } else if (count == 1 && male == 1) {
            return context.getString(R.string.tiny_has_one_male);
        } else if (count == 2 && female == 1 && male == 1) {
            String language = languageName(context, g.language);
            return context.getString(R.string.tiny_has_pair, VoiceCatalog.isArabicLocale(context) ? dual(language) : language);
        } else if (count == 4 && female == 2 && male == 2) {
            return context.getString(R.string.tiny_has_two_two);
        }
        return context.getResources().getQuantityString(R.plurals.tiny_voices, count, count);
    }

    /** "الإسبانية" becomes "إسبانيين", to follow "صوتين". */
    static String dual(String language) {
        StringBuilder b = new StringBuilder();
        for (String word : language.split(" ")) {
            String w = word.startsWith("ال") ? word.substring(2) : word;
            b.append(b.length() == 0 ? "" : " ").append(w.endsWith("ة") ? w.substring(0, w.length() - 1) + "ين" : w);
        }
        return b.toString();
    }

    private static void add(StringBuilder b, String sentence) {
        b.append(' ').append(sentence);
    }

}
