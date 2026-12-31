package org.pbt.fasih;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Phonon voices of Gradium: one file for each language, with all its voices, written on the phone from the model where
 * it is published and a small recipe of ours. Written by a script when the recipes were made: a recipe and its line here
 * belong together.
 */
final class PhononCatalog {
    static final class Pack {
        /** "ar", "en"... */
        final String code;
        /** Its language in the voice manager: "Arabic", "German"... */
        final String language;
        final String sha256;
        final long size;
        final String recipeSha;
        final long recipeSize;
        /** The model's name in the archive that is downloaded, or null when it is no archive. */
        final String entry;
        /** Where the model is, whole or in parts; "@" stands for the voices' folder of our repository. */
        final String[] url;
        final String[] urlSha;
        final long[] urlSize;
        /** How long its voices speak the language's sample sentence, the middle of them all: the pace of an added voice is told by it. */
        final double sampleSeconds;
        /** What the online catalogue says of a package it added or renewed ({@link PublishedVoices}); null for one that is as it came with the app. */
        final PublishedVoices.More more;

        Pack(String code, String language, String sha256, long size, String recipeSha, long recipeSize, String entry,
             Object... model) {
            this(Double.parseDouble(SAMPLE_SECONDS.split(code + "=")[1].split(" ")[0]), null, code, language, sha256, size, recipeSha,
                    recipeSize, entry, model);
        }

        Pack(double sampleSeconds, PublishedVoices.More more, String code, String language, String sha256, long size, String recipeSha,
             long recipeSize, String entry, Object... model) {
            this.sampleSeconds = sampleSeconds;
            this.more = more;
            this.recipeSha = recipeSha;
            this.recipeSize = recipeSize;
            this.entry = entry;
            this.code = code;
            this.language = language;
            this.sha256 = sha256;
            this.size = size;
            url = new String[model.length / 3];
            urlSha = new String[url.length];
            urlSize = new long[url.length];
            for (int i = 0; i < url.length; i++) {
                url[i] = (String) model[3 * i];
                urlSha[i] = (String) model[3 * i + 1];
                urlSize[i] = (Long) model[3 * i + 2];
            }
        }
    }

    /** Measured with every voice of each package (neural/py/phonon/sample_seconds.json). */
    private static final String SAMPLE_SECONDS = "ar=3.99 en=2.39 fr=2.52 de=2.43 es=2.11 pt=2.67 it=2.34 nl=2.57 pl=2.53 sv=2.72 no=2.42 fi=2.71 hi=2.64 "
            + "ko=2.35 ja=2.96";

    /** By language code, in the order of the lists. */
    static volatile Map<String, Pack> PACKS = new LinkedHashMap<>();
    /** Those that came with the app. */
    static final Map<String, Pack> BUILT_IN = PACKS;

    static {
        add("ar", "Arabic", "ca2bd92d8cd921799648dff4b8b678579c3e71895f621a2f27c7972734848f24", 121125184L,
                "9637f91695c006e313262a4c9639972591e2a697f8052461376e374660911420", 2022059L, "model.safetensors",
                "https://github.com/OnjLouis/phononNVDA/releases/download/language-packs-v1/phonon-ar.zip",
                "ffa63f9eb6c6b9aeefd621bb8b0d2e3daa4c26d27fafeae54f62c798849a2ae2", 105007720L);
        add("en", "English", "1d44b74dfe6af217e70d5a4599a04062e0132257e1f3fbacfe55c0d64990814d", 111434624L,
                "ff784ceb7050b7b2e0535dea8a8d73bf1a41ae549e187a23ba4be9cfafa2ce0b", 11204892L, null,
                "https://huggingface.co/gradium/phonon-31m-en/resolve/a924866d9e6e2ad91fc3c797d3ef28587f021026/model.safetensors",
                "8a04cf833cfe69b67c2ec968b2d31244655b9accc84ade9c0ebcc176f2074607", 102823920L);
        add("fr", "French", "ff1e40a8ac2f4eb7b07871a6c9e9a3021d382ac2eb5af0a9a9e3d1beaa1e51e4", 123421376L,
                "9245db12bc9701c89f70cc23f5c5e28e75eaa36efc996b9b20b5bb5fca2a0867", 4318251L, null,
                "@Neural/Phonon/phonon-40m-multilingual.safetensors.1",
                "80f75ab9bea4fe97759d0abdf7186173ca100b3032b66cdec1eaca19ae8eb6a1", 60856644L,
                "@Neural/Phonon/phonon-40m-multilingual.safetensors.2",
                "523c9346bd5c1861404522afbe0afe380b1f80d1b8dd035d89701daab08a7276", 60856644L);
        add("de", "German", "ac24bab7532a20255d7431569d165d21bf7f51565b9e57de426a79a7cab156db", 122909248L,
                "98922a01a1b059007f693dee47c0f93de1d3e082162e50c0883b5afe6d0d8a5a", 3806123L, null,
                "@Neural/Phonon/phonon-40m-multilingual.safetensors.1",
                "80f75ab9bea4fe97759d0abdf7186173ca100b3032b66cdec1eaca19ae8eb6a1", 60856644L,
                "@Neural/Phonon/phonon-40m-multilingual.safetensors.2",
                "523c9346bd5c1861404522afbe0afe380b1f80d1b8dd035d89701daab08a7276", 60856644L);
        add("es", "Spanish", "a17bb6364b9765ed9a9674bc01b11783c19ba82116aef84263f9eb8feb34b476", 125981888L,
                "15e7c83af2736c65f824a949ad970e32ca2adc283f300a361662cc66440c2542", 6878763L, null,
                "@Neural/Phonon/phonon-40m-multilingual.safetensors.1",
                "80f75ab9bea4fe97759d0abdf7186173ca100b3032b66cdec1eaca19ae8eb6a1", 60856644L,
                "@Neural/Phonon/phonon-40m-multilingual.safetensors.2",
                "523c9346bd5c1861404522afbe0afe380b1f80d1b8dd035d89701daab08a7276", 60856644L);
        add("pt", "Brazilian-Portuguese", "ad03138b913ae5fbd6d218c43e885406a2c620218744975dbeb44ab35ce57c44", 122653184L,
                "261fb4d5c8057f05694ac519d13f32067a4a362f43afa96ff6eb0ddb0e674321", 3550059L, null,
                "@Neural/Phonon/phonon-40m-multilingual.safetensors.1",
                "80f75ab9bea4fe97759d0abdf7186173ca100b3032b66cdec1eaca19ae8eb6a1", 60856644L,
                "@Neural/Phonon/phonon-40m-multilingual.safetensors.2",
                "523c9346bd5c1861404522afbe0afe380b1f80d1b8dd035d89701daab08a7276", 60856644L);
        add("it", "Italian", "fa09f060b8648fa57a874757ec3dfcd7b9a0c1208bbe62b5bc2fab4dc47a1613", 121117248L,
                "265d80554f640274d3130d1af73176dfd01d74a71a83da4b17d529a52da13239", 2014123L, "model.safetensors",
                "https://github.com/OnjLouis/phononNVDA/releases/download/language-packs-v1/phonon-it.zip",
                "71f14e2eef76833c97525aa16ccf06afe7dd541e507aeb126d42768bbcd79336", 104829570L);
        add("nl", "Dutch", "239ed713001cafd8161bce7692281f03a1f47918c08f550e9c99d7f27879afc8", 121116544L,
                "68d25acd1b1409e669efef98d0293bb533b7f1e40b86255fa7fab26ec4702c96", 2013419L, "model.safetensors",
                "https://github.com/OnjLouis/phononNVDA/releases/download/language-packs-v1/phonon-nl.zip",
                "bf954884f1149aa8a9834a888be7834e9a4a5f066b350fcedf7cf920abb46fe7", 104916131L);
        add("pl", "Polish", "b770c779cdb786710da38f998844bd68ed1af07f71633898e6f854550d1d69ae", 121117888L,
                "157eda7d77f32f42c1c759a55987ead96cdb659861924d65293ac0a4c44b0528", 2014763L, "model.safetensors",
                "https://github.com/OnjLouis/phononNVDA/releases/download/language-packs-v1/phonon-pl.zip",
                "6c9638c57c7ffd0a27f4bbf9b4882170c95eddab205ba038933aea9b5255ba83", 104999166L);
        add("sv", "Swedish", "a668e6b46dc4bb77f160e6dc318b049f248fb017baf1f0aa15ec066361777d5d", 121117056L,
                "95c158f61853549af637643c7fb6dfa3d0aa0e26007cb0b1db30c1ed5f4164a8", 2013931L, "model.safetensors",
                "https://github.com/OnjLouis/phononNVDA/releases/download/language-packs-v1/phonon-sv.zip",
                "e8b6f8cc672672e957573a95bffe0a0cacf673aa83dbe083c8ed5da28fdf3cd7", 104998197L);
        add("no", "Norwegian", "83eb2c1607da8fcb86bdb4cb04fe19fd562c8789869d338f828261e0260a5bf3", 120860864L,
                "3fcb34b94710efe9de65f22b19be48aadabecb11145b177ec0b1be7f67fc5e49", 1757739L, "model.safetensors",
                "https://github.com/OnjLouis/phononNVDA/releases/download/language-packs-v1/phonon-no.zip",
                "f4c4f50003ce893b8a3e6bcb2d226d9e5424bbdbd063873927fd897c74288940", 104745431L);
        add("fi", "Finnish", "08aac7d56325609b990f79f8abcdb12ab30b7d03076ee2b848f8b9cc8dcf0a50", 120862016L,
                "7dd92828b997932491d8bf46390644859c5425d898241b8e1b43b3efc6f59b9a", 1758891L, "model.safetensors",
                "https://github.com/OnjLouis/phononNVDA/releases/download/language-packs-v1/phonon-fi.zip",
                "4e3c27dc9849b5849af4609ab0e31bc3b389d064cfac6c34b45c866ccef754d2", 104755239L);
        add("hi", "Hindi", "d0c690b7b839c25da22c7ea280bf04ae3a42f191b0ecc608319135bb29c65517", 121134400L,
                "6b31b3db9713f2ac5b9b7e13f0bbca81fb732135e31828abf365d09827301b72", 2031275L, "model.safetensors",
                "https://github.com/OnjLouis/phononNVDA/releases/download/language-packs-v1/phonon-hi.zip",
                "28e2d464bd29b8da21355158048a3c16186f3f40de78b5a0cc1af94f71dcc76d", 105004256L);
        add("ko", "Korean", "1e65243cab4aa5442136b3014ec3dc6f927e0b5dabe5b97cb3d2339b664c3523", 121115264L,
                "92c48f19a6325801e3def85c6f529f1e0b45c3338e5af43a3f19aef699dbeda1", 2012139L, "model.safetensors",
                "https://github.com/OnjLouis/phononNVDA/releases/download/language-packs-v1/phonon-ko.zip",
                "11c3a4e13e67b3e6bb0a79849d54421eee3ebb4aa48295443b7663c34180dd0f", 104990532L);
        add("ja", "Japanese", "54d25c32b0f215facee0c2cef069355c6d8a60804e951d7256c73da05653f0d0", 121112512L,
                "b900455c0dec1d56d10c9bfb70cc713a07208a158c62e135a720a886c5364e21", 2009387L, "model.safetensors",
                "https://github.com/OnjLouis/phononNVDA/releases/download/language-packs-v1/phonon-ja.zip",
                "df8744099cdb01569e80cb9bf37afe557b934ca4ee10ca7f5d66e6443701f7d2", 104985227L);
    }

    private PhononCatalog() {
    }

    private static void add(String code, String language, String sha256, long size, String recipeSha,
                            long recipeSize, String entry, Object... model) {
        PACKS.put(code, new Pack(code, language, sha256, size, recipeSha, recipeSize, entry, model));
    }

    /** {language code, id, name, Arabic name, "f" or "m", country or "*" for a character's voice, speed} of every voice. */
    static List<String[]> voices() {
        List<String[]> out = new ArrayList<>();
        Map<String, Pack> packs = PACKS;
        for (String[] line : builtInVoices()) {
            if (packs.get(line[0]).more == null) {
                out.add(line);
            }
        }
        for (Pack p : packs.values()) {
            if (p.more != null) {
                out.addAll(p.more.lines);
            }
        }
        return out;
    }

    static List<String[]> builtInVoices() {
        List<String[]> out = new ArrayList<>();
        for (String line : VOICES.split("\n")) {
            out.add(line.split("\\|", -1));
        }
        return out;
    }

    /** The app's packages with those the online catalogue renewed in their place, and the ones it added after them. */
    static void publish(Map<String, Pack> published) {
        Map<String, Pack> all = new LinkedHashMap<>(BUILT_IN);
        all.putAll(published);
        PACKS = all;
    }

    /** The last column is the voice's length of a text against the others', measured: it speaks that much faster. */
    private static final String VOICES = ""
            + "ar|Ammar|Ammar|عَمّار|m||1" + "\n"
            + "ar|Bilal|Bilal|بِلال|m||1" + "\n"
            + "ar|Suhaib|Suhaib|صُهَيْب|m||1" + "\n"
            + "ar|Asma|Asma|أَسْماء|f||1.10" + "\n"
            + "ar|Zainab|Zainab|زَيْنَب|f||1" + "\n"
            + "ar|Tala|Tala|تالا|f||1.12" + "\n"
            + "en|Zoey|Zoey|Zoey|f|US|1" + "\n"
            + "en|Juniper|Juniper|Juniper|f|US|1" + "\n"
            + "en|Everly|Everly|Everly|f|US|1" + "\n"
            + "en|Harper|Harper|Harper|f|US|1" + "\n"
            + "en|Hadley|Hadley|Hadley|f|US|1.10" + "\n"
            + "en|Delia|Delia|Delia|f|US|1" + "\n"
            + "en|Marlowe|Marlowe|Marlowe|f|US|1" + "\n"
            + "en|Brooklyn|Brooklyn|Brooklyn|f|US|1" + "\n"
            + "en|Easton|Easton|Easton|m|US|0.85" + "\n"
            + "en|Micah|Micah|Micah|m|US|1" + "\n"
            + "en|Trevor|Trevor|Trevor|m|US|1" + "\n"
            + "en|Russell|Russell|Russell|m|US|1" + "\n"
            + "en|Preston|Preston|Preston|m|US|1" + "\n"
            + "en|Miles|Miles|Miles|m|US|1" + "\n"
            + "en|Sterling|Sterling|Sterling|m|US|1" + "\n"
            + "en|Maeve|Maeve|Maeve|f|GB|1" + "\n"
            + "en|Freya|Freya|Freya|f|GB|1" + "\n"
            + "en|Pippa|Pippa|Pippa|f|GB|1" + "\n"
            + "en|Elodie_Rose|Elodie-Rose|Elodie-Rose|f|GB|1" + "\n"
            + "en|Imogen|Imogen|Imogen|f|GB|1" + "\n"
            + "en|Lottie|Lottie|Lottie|f|GB|1" + "\n"
            + "en|Bryony|Bryony|Bryony|f|GB|1" + "\n"
            + "en|Tilly|Tilly|Tilly|f|GB|1" + "\n"
            + "en|Alfie|Alfie|Alfie|m|GB|1" + "\n"
            + "en|Hugh|Hugh|Hugh|m|GB|1" + "\n"
            + "en|Edwin|Edwin|Edwin|m|GB|1" + "\n"
            + "en|Spencer|Spencer|Spencer|m|GB|1" + "\n"
            + "en|Toby|Toby|Toby|m|GB|1" + "\n"
            + "en|Teddy|Teddy|Teddy|m|GB|1" + "\n"
            + "en|Reuben|Reuben|Reuben|m|GB|1" + "\n"
            + "en|Captain_Silas_Blackwater|Captain Silas Blackwater|Captain Silas Blackwater|m|*|1" + "\n"
            + "en|Morwenna_of_the_Deep|Morwenna of the Deep|Morwenna of the Deep|f|*|1.24" + "\n"
            + "en|Old_Mortlake|Old Mortlake|Old Mortlake|m|*|1.12" + "\n"
            + "en|Azgorath|Azgorath|Azgorath|m|*|1.27" + "\n"
            + "en|Fennick_the_Young_Elf|Fennick the Young Elf|Fennick the Young Elf|m|*|1" + "\n"
            + "en|The_Thing_Under_the_Stairs|The Thing Under the Stairs|The Thing Under the Stairs|m|*|1.15" + "\n"
            + "en|Vyrmathrax_the_Ancient|Vyrmathrax the Ancient|Vyrmathrax the Ancient|m|*|1.21" + "\n"
            + "en|Grub_the_Ogre|Grub the Ogre|Grub the Ogre|m|*|1.15" + "\n"
            + "en|Master_Aldric|Master Aldric|Master Aldric|m|*|1.20" + "\n"
            + "en|The_Snow_Queen|The Snow Queen|The Snow Queen|f|*|1" + "\n"
            + "en|Sir_Bramwell|Sir Bramwell|Sir Bramwell|m|*|1.09" + "\n"
            + "en|Fairy_Godmother|Fairy Godmother|Fairy Godmother|f|*|1.23" + "\n"
            + "fr|Noemie|Noémie|Noémie|f||1" + "\n"
            + "fr|Coralie|Coralie|Coralie|f||1" + "\n"
            + "fr|Tiphaine|Tiphaine|Tiphaine|f||1" + "\n"
            + "fr|Maelys|Maëlys|Maëlys|f||1" + "\n"
            + "fr|Orianne|Orianne|Orianne|f||1" + "\n"
            + "fr|Solene|Solène|Solène|f||1" + "\n"
            + "fr|Ninon|Ninon|Ninon|f||1" + "\n"
            + "fr|Lilou|Lilou|Lilou|f||1" + "\n"
            + "fr|Helene|Hélène|Hélène|f||1.27" + "\n"
            + "fr|Augustin|Augustin|Augustin|m||1" + "\n"
            + "fr|Arnaud|Arnaud|Arnaud|m||1" + "\n"
            + "fr|Jules|Jules|Jules|m||1" + "\n"
            + "fr|Baptiste|Baptiste|Baptiste|m||1" + "\n"
            + "fr|Lucien|Lucien|Lucien|m||1" + "\n"
            + "fr|Marius|Marius|Marius|m||1" + "\n"
            + "de|Nele|Nele|Nele|f||1" + "\n"
            + "de|Jette|Jette|Jette|f||1" + "\n"
            + "de|Annika|Annika|Annika|f||1" + "\n"
            + "de|Jule|Jule|Jule|f||1" + "\n"
            + "de|Lotta|Lotta|Lotta|f||1" + "\n"
            + "de|Josefine|Josefine|Josefine|f||1" + "\n"
            + "de|Svea|Svea|Svea|f||1" + "\n"
            + "de|Anton|Anton|Anton|m||1" + "\n"
            + "de|Mirko|Mirko|Mirko|m||1" + "\n"
            + "de|Mats|Mats|Mats|m||1" + "\n"
            + "de|Henrik|Henrik|Henrik|m||1" + "\n"
            + "de|Leon|Leon|Leon|m||1" + "\n"
            + "de|Mika|Mika|Mika|m||1" + "\n"
            + "es|Noa|Noa|Noa|f|ES|1" + "\n"
            + "es|Lucia_Sol|Lucía-Sol|Lucía-Sol|f|ES|1" + "\n"
            + "es|Candela|Candela|Candela|f|ES|1" + "\n"
            + "es|Celia|Celia|Celia|f|ES|1" + "\n"
            + "es|Alba|Alba|Alba|f|ES|1" + "\n"
            + "es|Alicia|Alicia|Alicia|f|ES|1" + "\n"
            + "es|Nerea|Nerea|Nerea|f|ES|1" + "\n"
            + "es|Marcos|Marcos|Marcos|m|ES|1" + "\n"
            + "es|Borja|Borja|Borja|m|ES|1" + "\n"
            + "es|Iker|Iker|Iker|m|ES|1" + "\n"
            + "es|Nuno|Nuno|Nuno|m|ES|1" + "\n"
            + "es|Izan|Izan|Izan|m|ES|0.88" + "\n"
            + "es|Guillermo|Guillermo|Guillermo|m|ES|1" + "\n"
            + "es|Rebeca|Rebeca|Rebeca|f|MX|1" + "\n"
            + "es|Regina|Regina|Regina|f|MX|1.10" + "\n"
            + "es|Danae|Danae|Danae|f|MX|1" + "\n"
            + "es|Azucena|Azucena|Azucena|f|MX|1.24" + "\n"
            + "es|Jimena|Jimena|Jimena|f|MX|1" + "\n"
            + "es|Ximena|Ximena|Ximena|f|MX|1" + "\n"
            + "es|Lalo|Lalo|Lalo|m|MX|1" + "\n"
            + "es|Aldo|Aldo|Aldo|m|MX|1" + "\n"
            + "es|Yael|Yael|Yael|m|MX|1" + "\n"
            + "es|Ulises|Ulises|Ulises|m|MX|1" + "\n"
            + "es|Leonel|Leonel|Leonel|m|MX|1" + "\n"
            + "es|Nico|Nico|Nico|m|MX|1" + "\n"
            + "pt|Manuela_Lu|Manuela-Lu|Manuela-Lu|f||1" + "\n"
            + "pt|Isadora|Isadora|Isadora|f||1" + "\n"
            + "pt|Debora|Débora|Débora|f||1" + "\n"
            + "pt|Rafaela|Rafaela|Rafaela|f||1" + "\n"
            + "pt|Clarice|Clarice|Clarice|f||1.24" + "\n"
            + "pt|Flavia|Flávia|Flávia|f||1" + "\n"
            + "pt|Davi|Davi|Davi|m||1" + "\n"
            + "pt|Igor|Igor|Igor|m||1" + "\n"
            + "pt|Kaua|Kauã|Kauã|m||1" + "\n"
            + "pt|Vitor|Vitor|Vitor|m||1" + "\n"
            + "pt|Otavio|Otávio|Otávio|m||1.15" + "\n"
            + "pt|Marcelo|Marcelo|Marcelo|m||1.12" + "\n"
            + "it|Giulia|Giulia|Giulia|f||1" + "\n"
            + "it|Martina|Martina|Martina|f||1" + "\n"
            + "it|Francesca|Francesca|Francesca|f||1" + "\n"
            + "it|Luca|Luca|Luca|m||1" + "\n"
            + "it|Matteo|Matteo|Matteo|m||1" + "\n"
            + "it|Corrado|Corrado|Corrado|m||1" + "\n"
            + "nl|Ingrid|Ingrid|Ingrid|f||1" + "\n"
            + "nl|Eva|Eva|Eva|f||1" + "\n"
            + "nl|Annemiek|Annemiek|Annemiek|f||1" + "\n"
            + "nl|Thijs|Thijs|Thijs|m||1" + "\n"
            + "nl|Rutger|Rutger|Rutger|m||1" + "\n"
            + "nl|Maarten|Maarten|Maarten|m||1" + "\n"
            + "pl|Karolina|Karolina|Karolina|f||1" + "\n"
            + "pl|Marta|Marta|Marta|f||1" + "\n"
            + "pl|Natalia|Natalia|Natalia|f||1" + "\n"
            + "pl|Pawel|Paweł|Paweł|m||1" + "\n"
            + "pl|Lukasz|Łukasz|Łukasz|m||1" + "\n"
            + "pl|Michal|Michał|Michał|m||1" + "\n"
            + "sv|Lovisa|Lovisa|Lovisa|f||1" + "\n"
            + "sv|Maja|Maja|Maja|f||1" + "\n"
            + "sv|Saga|Saga|Saga|f||1" + "\n"
            + "sv|Mattias|Mattias|Mattias|m||1" + "\n"
            + "sv|Gustav|Gustav|Gustav|m||0.91" + "\n"
            + "sv|Fredrik|Fredrik|Fredrik|m||1" + "\n"
            + "no|Hanne|Hanne|Hanne|f||1" + "\n"
            + "no|Marte|Marte|Marte|f||1" + "\n"
            + "no|Eirik|Eirik|Eirik|m||1" + "\n"
            + "no|Morten|Morten|Morten|m||1" + "\n"
            + "no|Kjetil|Kjetil|Kjetil|m||1" + "\n"
            + "fi|Emmi|Emmi|Emmi|f||1" + "\n"
            + "fi|Aino|Aino|Aino|f||1" + "\n"
            + "fi|Sami|Sami|Sami|m||1" + "\n"
            + "fi|Petri|Petri|Petri|m||1" + "\n"
            + "fi|Juha|Juha|Juha|m||1" + "\n"
            + "hi|Neha|Neha|Neha|f||1" + "\n"
            + "hi|Priya|Priya|Priya|f||1" + "\n"
            + "hi|Shreya|Shreya|Shreya|f||1" + "\n"
            + "hi|Siddharth|Siddharth|Siddharth|m||1" + "\n"
            + "hi|Aditya|Aditya|Aditya|m||1" + "\n"
            + "hi|Rahul|Rahul|Rahul|m||1" + "\n"
            + "ko|Yerin|Yerin|Yerin|f||1" + "\n"
            + "ko|Mijin|Mijin|Mijin|f||1" + "\n"
            + "ko|Hyesun|Hyesun|Hyesun|f||1" + "\n"
            + "ko|Hyunwoo|Hyunwoo|Hyunwoo|m||1" + "\n"
            + "ko|Jinwoo|Jinwoo|Jinwoo|m||1" + "\n"
            + "ko|Kyungmin|Kyungmin|Kyungmin|m||1" + "\n"
            + "ja|Yui|Yui|Yui|f||1" + "\n"
            + "ja|Rina|Rina|Rina|f||1" + "\n"
            + "ja|Haruka|Haruka|Haruka|f||1" + "\n"
            + "ja|Kenji|Kenji|Kenji|m||1" + "\n"
            + "ja|Takumi|Takumi|Takumi|m||1" + "\n"
            + "ja|Haruto|Haruto|Haruto|m||1";
}
