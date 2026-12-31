package org.pbt.fasih;

import android.content.Context;

/** The words of the Phonon packages: their names and what is said of them, for each language, and its letters. */
final class PhononText {
    /** "French" as Arabic says it of a voice (صوت فرنسي); the feminine for voices adds ة. */
    private static final String[][] ARABIC_ADJECTIVES = {
            {"en", "إنجليزي"}, {"fr", "فرنسي"}, {"de", "ألماني"}, {"es", "إسباني"}, {"pt", "برتغالي"}, {"it", "إيطالي"},
            {"nl", "هولندي"}, {"pl", "بولندي"}, {"sv", "سويدي"}, {"no", "نرويجي"}, {"fi", "فنلندي"}, {"hi", "هندي"},
            {"ko", "كوري"}, {"ja", "ياباني"}};

    /** a to z as each language calls them (French: {@link FrPrep#letterName}): given the letter itself, the voices say a sound or nothing. */
    private static final String[][] LETTERS = {
            {"German", "a,be,ce,de,e,eff,ge,ha,i,jott,ka,ell,emm,enn,o,pe,ku,err,ess,te,u,vau,we,ix,ypsilon,zett"},
            {"Spanish", "a,be,ce,de,e,efe,ge,hache,i,jota,ka,ele,eme,ene,o,pe,cu,erre,ese,te,u,uve,uve doble,equis,i griega,zeta"},
            {"Brazilian-Portuguese", "á,bê,cê,dê,é,efe,gê,agá,i,jota,cá,ele,eme,ene,ó,pê,quê,erre,esse,tê,u,vê,dáblio,xis,ípsilon,zê"},
            {"Italian", "a,bi,ci,di,e,effe,gi,acca,i,i lunga,cappa,elle,emme,enne,o,pi,cu,erre,esse,ti,u,vu,doppia vu,ics,ipsilon,zeta"}};

    private PhononText() {
    }

    /** The name in {@code language} of a text that is one letter, or null for any other text or language. */
    static String letterName(String text, String language) {
        String t = text == null ? "" : text.trim();
        char c = t.length() == 1 ? Character.toLowerCase(t.charAt(0)) : 0;
        if (c >= 'a' && c <= 'z') {
            for (String[] names : LETTERS) {
                if (names[0].equalsIgnoreCase(language)) {
                    return names[1].split(",")[c - 'a'];
                }
            }
        }
        return null;
    }

    static String name(Context context, PhononCatalog.Pack p) {
        String own = p.more == null ? "" : p.more.words.name(context);
        return !own.isEmpty() ? own : context.getString(R.string.phonon_name, VoiceCatalog.getLocalizedLanguageName(context, p.language));
    }

    static String description(Context context, PhononCatalog.Pack p) {
        String voices = p.more == null ? "" : p.more.words.description(context);
        if (!voices.isEmpty()) {
            return context.getString(R.string.phonon_about) + " " + voices;
        }
        if ("ar".equals(p.code) && p.more == null) {
            voices = context.getString(R.string.phonon_voices_ar);
        } else {
            int women = 0;
            int all = 0;
            for (NeuralVoices.Spec s : NeuralVoices.voicesOf(NeuralPackage.phononPack(p.code))) {
                all++;
                women += s.female ? 1 : 0;
            }
            voices = context.getString(R.string.phonon_voices, all, women, all - women);
            if (VoiceCatalog.isArabicLocale(context)) {
                voices = inArabic(p.code, all, voices);
            }
        }
        return context.getString(R.string.phonon_about) + " " + voices
                + ("en".equals(p.code) ? "" : " " + context.getString(R.string.phonon_end_free));
    }

    /** "تضم 15 صوتًا: ..." → "تضم 15 صوتًا فرنسيًا: ...", and "تضم 6 صوتًا: ..." → "تضم 6 أصوات إيطالية: ...". */
    static String inArabic(String code, int count, String voices) {
        for (String[] a : ARABIC_ADJECTIVES) {
            if (a[0].equals(code)) {
                return voices.replace(" صوتًا:", count <= 10 ? " أصوات " + a[1] + "ة:" : " صوتًا " + a[1] + "ًا:");
            }
        }
        return voices;
    }
}
