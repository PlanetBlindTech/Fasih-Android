package org.pbt.fasih;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Tiny Voca voices: one file for each model, written on the phone from the model where its author publishes it and a
 * small recipe of ours. Written by a script when the recipes were made: a recipe and its line here belong together. The groups are
 * written by hand.
 */
final class TinyCatalog {
    static final class Voice {
        /** "ar3": the name it has everywhere, the same in every interface language. */
        final String code;
        /** "f", "m", or "" when its author does not say. */
        final String gender;
        /** "news", "story"... or "". */
        final String style;
        final int speaker;

        Voice(String line) {
            String[] f = line.split(",", -1);
            code = f[0];
            gender = f[1];
            style = f[2];
            speaker = Integer.parseInt(f[3]);
        }
    }

    static final class Pack {
        final String key;
        /** Its language in the voice manager: "Arabic", "German"... */
        final String language;
        /** What its voices' names begin with: "ar" for formal Arabic, "sa", "lv" and "eg" for the dialects, "en"... */
        final String family;
        final String author;
        /** "" when its author states none. */
        final String license;
        /** What its Arabic voices read besides Arabic: "en", "fr" for both English and French, or "". */
        final String also;
        final String sha256;
        final long size;
        final String recipeSha;
        final long recipeSize;
        final String url;
        final String urlSha;
        final long urlSize;
        /** {address, SHA-256, size} of the files that follow the model in its recipe: the reader of a language's letters (Hebrew). */
        final List<String[]> alongside = new ArrayList<>();
        final List<Voice> voices = new ArrayList<>();
        /** What the online catalogue says of a package it added or renewed ({@link PublishedVoices}); null for one that is as it came with the app. */
        final PublishedVoices.More more;

        Pack(String key, String language, String family, String author, String license, String also,
             String sha256, long size, String recipeSha, long recipeSize, String url, String urlSha, long urlSize, String voices) {
            this(null, key, language, family, author, license, also, sha256, size, recipeSha, recipeSize, url, urlSha, urlSize, voices);
        }

        Pack(PublishedVoices.More more, String key, String language, String family, String author, String license, String also,
             String sha256, long size, String recipeSha, long recipeSize, String url, String urlSha, long urlSize, String voices) {
            this.more = more;
            this.key = key;
            this.language = language;
            this.family = family;
            this.author = author;
            this.license = license;
            this.also = also;
            this.sha256 = sha256;
            this.size = size;
            this.recipeSha = recipeSha;
            this.recipeSize = recipeSize;
            this.url = url;
            this.urlSha = urlSha;
            this.urlSize = urlSize;
            for (String v : voices.split(" ")) {
                this.voices.add(new Voice(v));
            }
        }

        /** The Egyptian model takes no wish about its tune. */
        boolean hasLiveliness() {
            return !key.equals("arzn") && (more == null || more.liveliness);
        }

        boolean isDialect() {
            return family.equals("sa") && !also.isEmpty() || family.equals("lv") || family.equals("eg");
        }
    }

    /** What a person downloads and sees as one package: the models of one language whose voices are of one kind. */
    static final class Group {
        /** What its voices are: "formal", "styles", "narrators"..., or "" for those of a language that need no more than its name. */
        final String kind;
        final String language;
        final List<Pack> packs = new ArrayList<>();
        /** Its name and description in the online catalogue, by the interface's language; null when the app has them. */
        final PublishedVoices.Words words;

        Group(String kind, String... keys) {
            this.kind = kind;
            this.words = null;
            for (String key : keys) {
                packs.add(PACKS.get(key));
            }
            language = packs.get(0).language;
        }

        Group(String kind, PublishedVoices.Words words, List<Pack> packs) {
            this.kind = kind;
            this.words = words;
            this.packs.addAll(packs);
            language = packs.get(0).language;
        }
    }

    /** By key. */
    static volatile Map<String, Pack> PACKS = new LinkedHashMap<>();
    /** Those that came with the app. */
    static final Map<String, Pack> BUILT_IN = PACKS;
    /** In the order of the lists. */
    static volatile List<Group> GROUPS = new ArrayList<>();
    static final List<Group> BUILT_IN_GROUPS = GROUPS;

    static {
        add("ar21", "Arabic", "ar", "oddadmix", "apache-2.0", "",
                "efbf5e9529d67a95128343616f23f5a63d318ccbc5a40dd58c4b44868c394b05", 18415936L,
                "627c9fa181b57c6d72b2ace4d73b97ac5218bb350bcc7530c60345a759dcf0c7", 6041L,
                "https://huggingface.co/oddadmix/tiny-voca-arabic-v2.1/resolve/4f367b2eaa60e9c6670cbd808b931d793bbcc983/onnx/model.onnx",
                "5e4d26c9188345142080dd84f1382678e8ec066798bdf36607a42ad23ab2d1ca", 21374796L,
                "ar1,f,assistant,0 ar2,m,assistant,1 ar3,f,news,2 ar4,m,news,3 ar5,f,story,4 ar6,m,story,5 ar7,f,promo,6 ar8,m,promo,7");
        add("ar2", "Arabic", "ar", "abdullah", "apache-2.0", "",
                "6f9ff546b2ae374b203e0cc51c1d44e4d30a3361dcd2a1017828eac2b7d46c37", 18424768L,
                "8b4764b914a724a48f3b8815ad52ba8212c5e15703915e2dbc25518ee960dc37", 6272L,
                "https://huggingface.co/abdullah/tiny-voca-ar-v2/resolve/9e734029b6f3c8e706c3869a1337cf23ae6189cb/onnx/model-optimized.onnx",
                "d4fef7050cdfc63969cae340a7d139652d51b1bcf2bc4973cc66f7076f82fe44", 21362944L,
                "ar9,m,calm,0 ar10,m,brisk,1");
        add("ar1", "Arabic", "ar", "oddadmix", "apache-2.0", "",
                "4aed03b1d11dc7e24cc11f6cbbd67bcc453c97dafa2310d48d3cd83622556d1c", 18405056L,
                "d75ac81a2fbc1053440e0aeb7104fbc24bf3a1f5aa67b4d944d6676cc9e79882", 5939L,
                "https://huggingface.co/oddadmix/tiny-voca-arabic/resolve/a0123ed20dacf837d3fbfe686523bf563f4c5d84/onnx/model.onnx",
                "1eb04ad05ec96808eac3cb761ddb7fc0e17edb636deb3263ccb13d99f725ab8f", 21364044L,
                "ar11,f,,0");
        add("msa", "Arabic", "ar", "kadzaki", "apache-2.0", "",
                "8a2c691df50ca7c5ffb9b2d7df84d9cde833208e296556e714454aa027ed4aab", 18405056L,
                "220e70135df06b3c641a0e6c3e1bfd61d9deeaefe3617b1f5aca9c8f5cf3af3f", 5951L,
                "https://huggingface.co/kadzaki/tiny-voca-msa/resolve/d65cce2960f1f17e700d88ee600f3609185405df/onnx/model.onnx",
                "199d39e9c1298468ab652f4ceeca9b65f15bc225fb64e0ae0622a71c05add778", 21358121L,
                "ar12,f,,0");
        add("arab", "Arabic", "ar", "abdullah", "apache-2.0", "",
                "d3aeb138140b8b88fe42e2ccbcbe9e2c9f72b3b00656f3b82c509e475c9a149a", 18429888L,
                "2957907686dd92c0a2eed731910bfb624e68579df803ba413f789aa70ce69db8", 6060L,
                "https://huggingface.co/abdullah/tiny-voca-ar/resolve/dcdf56c10c536d4df74576f036b512c0d212e17f/onnx/model.onnx",
                "e15b25eb8164fc5e575472f58c6edf4fa141245cf8faa254427c232a449944e9", 21388681L,
                "ar13,f,,0 ar14,m,,1");
        add("arcs", "Arabic", "ar", "oddadmix", "apache-2.0", "en",
                "cf01255ffae32205620595d47e9d31011558f2ea3b1572d268303ca84574ef91", 18706356L,
                "f6de5590d96f992e9beb150fa7abf74980d681b75e37c0b56c5917cc8989ff7b", 153997L,
                "https://huggingface.co/oddadmix/tiny-voca-arabic-code-switching/resolve/3b44d63ef4e4c81ba412dbeb81afed1ea909e807/onnx/model.onnx",
                "2960677732a056f6d67dd583ec5d3debe450aee05f88f351cecb80c1e037fbae", 21398986L,
                "ar15,m,,0 ar16,f,,1");
        add("sacsn", "Arabic", "sa", "oddadmix", "apache-2.0", "en",
                "5b1b53b8472be7755ce9ecc507eeacb0265874cd13ce38eca491e2b4af029208", 36089355L,
                "9bdf021c3a2abcf0b81be6d9c487e73f00e7bd131999c1824f0b5112d789c0c3", 3142055L,
                "https://huggingface.co/oddadmix/tiny-voca-neural-saudi-code-switching/resolve/e43cdcacff35b1bbd5a64b87d29523e10277d963/onnx/model.onnx",
                "0993f2510f8c240756be01c91b878cf691fa54021571e05b4677e4f2918841ea", 27486351L,
                "sa1,m,,0 sa2,f,,1");
        add("sacs", "Arabic", "sa", "oddadmix", "apache-2.0", "en",
                "3cb8cf2b9dc4d8aebfeb57d93dccd1bad4dece86a1f3abf049f171ff37495aa2", 31563275L,
                "787ccea22753fe2a437dd11bba27b808d432a41054595e6ab937109974da46e2", 3140179L,
                "https://huggingface.co/oddadmix/tiny-voca-saudi-code-switching/resolve/19df6ee389dd68a922084120cceba32c51cfab29/onnx/model.onnx",
                "14d1e6d8675d86c67dfba65e960dfac582a9602e3e3891cd8c4b309144fac502", 21399756L,
                "sa3,m,,0 sa4,f,,1");
        add("arsa", "Arabic", "sa", "Messam174", "apache-2.0", "",
                "c3c748cef7a43b36a4aa7ede3445e10db1d3eea6e3b21f869e4c79d94ed420ad", 18405056L,
                "9780320fb583e9bd0d1fcdc6b3224e2c5dea6ab80d85b3263a115cc889c98864", 5955L,
                "https://huggingface.co/Messam174/tiny-voca-arabic-TTS-saudi/resolve/6ec34ec160c4c1d9aed056ea3bcbaaeabb570312/onnx/model.onnx",
                "e9bee7ebe5ef07b7488e58fd201da6ba9c810c1f36262920066a0d128ea564fb", 21358121L,
                "sa5,f,,0");
        add("levn", "Arabic", "lv", "oddadmix", "apache-2.0", "fr",
                "e3f7f3cfe03d27ce4e1731a8608ac2fc9d6befd5cb6409094fd69be3f1be1eca", 36161419L,
                "4e41996adc7a5cf8f7f0b288e552bbfd01a2f50801ba0538f5f552278e0ca357", 3173518L,
                "https://huggingface.co/oddadmix/tiny-voca-neural-levantine-code-switching/resolve/93f7e81a68d6e23e170ef2da92b5568778fd2e09/onnx/model.onnx",
                "bb1be0bd7bac8fc0ad43a1d3cf7b55886640c618e9b0dea6bfa20a1444fc410f", 27496361L,
                "lv1,m,,0 lv2,f,,1");
        add("arzn", "Arabic", "eg", "oddadmix", "apache-2.0", "en",
                "fae5312768475a758889be3685852e560d71a5dbf23fa75e470edb824640109e", 32544033L,
                "41e983d5d3b0b5d89e02ad777818df726568638b3afec1fdfdb04d08bf32c645", 2312219L,
                "https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/resolve/608ae27657690b44f18559a44f68b743e7c5604e/tiny-voca-neural-egyptian-fp32.onnx",
                "f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64", 27285164L,
                "eg1,m,,0 eg2,f,,1");
        add("en", "English", "en", "n4ze3m", "apache-2.0", "",
                "1e89d73fb7467abced7ac785f53e734f617cc67ae69874db27d5785ca34dedee", 18698036L,
                "57edb66614c7b824f1ead3f62ea2f28865f4426805d0f2d8e40edba862ad16c1", 153686L,
                "https://huggingface.co/n4ze3m/tiny-voca/resolve/5fe06641d0afecb3c04bc9faca2cf64d9b2b1600/onnx/model.onnx",
                "fe6d918791a15b82e37465981d7f27a070e46b46635e5a3482fc8dff87a1ae46", 21386372L,
                "en1,f,,0 en2,m,,1");
        add("en8", "English", "en", "oddadmix", "apache-2.0", "",
                "4070f44bfaae98c29c4009486ccee8c73b47dcfb6d2842fc515a04ebe08bb136", 18707316L,
                "38a2cce03673b40a2390f6372795d439b6c641f0bf115b0d0df3b3c4cdba4bd7", 153762L,
                "https://huggingface.co/oddadmix/tiny-voca-english/resolve/fdc1245c29917d7fc71192ebf7103370ca2a3195/onnx/model.onnx",
                "2c84805b5982956c35f26095d3649449bbff40f4c6a018bc1e02354c716a7adf", 21395588L,
                "en3,f,assistant,0 en4,m,assistant,1 en5,f,news,2 en6,m,news,3 en7,f,story,4 en8,m,story,5 en9,f,promo,6 en10,m,promo,7");
        add("enhd", "English", "en", "mlntcandy", "apache-2.0", "",
                "25eec7533910200cf5aef9f7c39d43a83549ec086c8000fbbf4f175dd7b5c55e", 20082612L,
                "91112be8d19f6a39a319459396d5b8b1072bb8fffda263d7bb1c28e4b0f4a2a0", 153453L,
                "https://huggingface.co/mlntcandy/tiny-voca-hd/resolve/0b7e79e10095a7130b4fe7eff89f0df309604fce/onnx/model.onnx",
                "ff54403e54fd10700b1f2ea218a5c0757221f0b3859ae7438cf3cd1a16a8ed51", 30628254L,
                "en11,f,,0 en12,m,,1");
        add("fr", "French", "fr", "ymelka", "apache-2.0", "",
                "3c8b2826380632074c0d9cbca2f8d282d62e4060f58204106f6880897262948a", 11055860L,
                "d76f3928190e595eca79b16579fbb2d27e13b3eb77cc5db2f3a046157f968c84", 185900L,
                "https://huggingface.co/ymelka/tiny-voca-french/resolve/cb6769a5aca83a76a1a620aa0691aba74a0bd80d/onnx/model.onnx",
                "c809d6ce787ad0606f07cc0da3be91ce004df12910a074b8684e94c83b83f2c6", 12720653L,
                "fr1,f,,0 fr2,m,,1 fr3,f,,2 fr4,m,,3 fr5,,,4");
        add("fr2", "French", "fr", "DanielSuncost", "apache-2.0", "",
                "875260e5ac5d2174c8f5f166d59d995f02681f14a1a49d6b9cb2e7239af9184c", 18747764L,
                "b5f40137effcf8794bc2c8c9e4656ca13ce3dc78d6ead6bb7eb6a6c29e25de7b", 185662L,
                "https://huggingface.co/DanielSuncost/tiny-voca-fr/resolve/d64bedcddfbe06f6d7f74f127fef29499a58e0c0/onnx/model.onnx",
                "698249cf63768ecd6011d9ddc4137ed16b4d2856a3bc3ba1ab7e1e4e153fc727", 21368019L,
                "fr6,f,,0 fr7,m,,1");
        add("de8", "German", "de", "Fraunhofer-IEM", "apache-2.0", "",
                "c228452094a0715f5872a3f570168cf4cbb80ce3fbe768e0d44a868a19849d8e", 18921332L,
                "2fb0d21964a2beff0d19b72ac62a21121f78446a420611892ba3d2ec754ade68", 261551L,
                "https://github.com/riadassoum/Fasih/releases/download/voices/tinyvoca-de8.onnx",
                "4af99367d1a10abae87d149ddce6d0c59be117948394aa8e022313ed2f79747f", 21379091L,
                "de1,f,,0 de2,f,,1 de3,m,,2 de4,m,,3");
        add("de64", "German", "de", "Fraunhofer-IEM", "apache-2.0", "",
                "a3509ef392e21d320d666989309d1fc88eff57402aeca74f4f2ba6e220aec148", 19007860L,
                "e1da1d887de0d21752b358f7b804cd06578eeeb85ddf040f0b7f8cdf2d2e06c7", 261772L,
                "https://github.com/riadassoum/Fasih/releases/download/voices/tinyvoca-de64.onnx",
                "b44751d3d0c705b7cd7a7a8bbc5e9dc08b852aa4d5a3d72101f2550baf937d9b", 21465111L,
                "de5,f,,0 de6,f,,1 de7,f,,2 de8,f,,3 de9,f,,4 de10,f,,5 de11,f,,6 de12,f,,7 de13,f,,8 de14,f,,9 de15,f,,10 de16,f,,11 de17,f,,12 de18,f,,13 de19,f,,14 de20,f,,15"
                + " de21,m,,16 de22,m,,17 de23,m,,18 de24,m,,19 de25,m,,20 de26,m,,21 de27,m,,22 de28,m,,23 de29,m,,24 de30,m,,25 de31,m,,26 de32,m,,27 de33,m,,28 de34,m,,29 de35,m,,30 de36,m,,31");
        add("es", "Spanish", "es", "marcosmaceo", "apache-2.0", "",
                "22fa131badb52bdd8725389b43ffe3cdf06dd42b80c55143aeb13704c2b5e3c2", 18740276L,
                "17ea847bb7560ea069c5b315a60df64d3e6c03f81be790cc6b55c941bdf3edb3", 176646L,
                "https://huggingface.co/marcosmaceo/tiny-voca-es/resolve/9898eaef9b245d7a5240156eed919ee1bd2a9b84/tiny-voca-es.onnx",
                "b4a9ca3becb9c7e6138c96ca8f7dceae760ccccf9305fbea9a6990667ff23a6c", 21383998L,
                "es1,f,,0 es2,m,,1");
        add("ptbr", "Brazilian-Portuguese", "br", "Haple", "apache-2.0", "",
                "4d4baee3bbd9fed36cd7617ab8e35f71b169804bd243f5ef890a7c8ba6145cd5", 18887028L,
                "e464ed1c03ef34af84270df4c4d7d3b97781399132254c5fb9b611bdfb64d0a6", 252467L,
                "https://huggingface.co/Haple/tiny-voca-ptbr-kokoro/resolve/596401fc87f1635f73326872001e370d3aedab9b/model/tiny-voca-ptbr.onnx",
                "f6819ce8cd6eebf5cee2f5a9911c017fe348373fcb1dd42fe56ef885561eecde", 21374289L,
                "br1,f,,0 br2,m,,1");
        add("ptbr2", "Brazilian-Portuguese", "br", "semfence", "cc-by-4.0", "",
                "de04fd222b40f8ef9ea9eba7c546b9dc6366fc1dec62bfd7c09155ba649d14a0", 18876916L,
                "564aa899dc34d149b21e8a17096874e0cbc9b98230bc8e7fd7eddbf70b115588", 252428L,
                "https://huggingface.co/semfence/tiny-voca-ptbr/resolve/f231cbe318c9f972e27fd8dad5d8ebcfb40a672f/onnx/model.onnx",
                "0ac1ffc83e508973513182ed79d4626556e35bcffcccd99ee066dde6d2c77e5b", 21370200L,
                "br3,f,,0 br4,m,,1");
        add("pt", "Portuguese", "pt", "joserui", "apache-2.0", "",
                "19a8eef662366de7415f040c971027d2b006656b7aec088eb1996c987fdc4c58", 18875380L,
                "e2e0c8b57e4f52fce45c9e7e1eeb797d69bee6b379763333996ab17cfaf028d0", 252429L,
                "https://huggingface.co/joserui/tiny-voca-pt-pt/resolve/faba20309ed835125782d9fd72f70de0c0da9a63/onnx/model.onnx",
                "bf12f20419b6485d986063348c497ad99bc0bf3d64339c8429e3c078ed0abf88", 21368660L,
                "pt1,f,,0 pt2,m,,1");
        add("tr", "Turkish", "tr", "oddadmix", "apache-2.0", "",
                "c0df833bff539a780606c677eec14ec2b67ec195cfa60365d85977e4592a475f", 18726068L,
                "eb57fd22629691bde7be0a527c969bce2afd8f7d5642d00d61db7e56fcb71156", 175371L,
                "https://huggingface.co/oddadmix/tiny-voca-turkish/resolve/857b4d0948d654a0f9d486d87d8c1c0a98ca8775/onnx/model.onnx",
                "cd6b6e023e63e777131a095fa47dd9dc86289dbc9435ba4024aedb6679c5d346", 21371959L,
                "tr1,m,,0 tr2,f,,1");
        add("ru", "Russian", "ru", "egnch", "apache-2.0", "",
                "433962be59cf758d9704d8ba9615f81a73829f3ee8f932d16d417850c1485668", 27235572L,
                "254740018c4887807cb4f3563842cbdf0c68c12850984ec5a31774b9f4baf7e5", 4884814L,
                "https://huggingface.co/egnch/tiny-voca-ru/resolve/406538817cc365e55b6571c12b81ca74e4cb878c/onnx/model.onnx",
                "52427c7cba5cd0ae92634d93fd52ed7fb42935617bb3393f0d89a9d069210f42", 21398935L,
                "ru1,f,,0 ru2,m,,1");
        add("nl", "Dutch", "nl", "xxy998", "", "",
                "41e22e24a1f1ce084a3b2995dc9fd5bb56ded6f9901ea4c56d587f1d7d7f5f85", 18856244L,
                "ea23240a4087977f1d6703c5ad614dd640b26b128c3e2c09d14e09ae4c46b476", 221044L,
                "https://huggingface.co/xxy998/tiny-voca-nl/resolve/ba761f35b72b76d473af2f1daea079944601c69f/onnx/model.onnx",
                "e892f027d2d378748bfcd1b061894219f513f2e42490aeeccb3c779e0387483c", 22469180L,
                "nl1,m,,0");
        add("da", "Danish", "da", "gowombat", "apache-2.0", "",
                "ed9772c0da13d9998937a00cadea6278d4c53d6ef227c237861d3cc52a36598e", 28496628L,
                "c87c3cd2213ce9e1d25e1cd06081d96292f625cb0f96dd5a8af0093756107e60", 472892L,
                "https://huggingface.co/gowombat/tiny-voca-da/resolve/25da95097d92c6aa6e9b133ff67d99b86c53804c/onnx/model.onnx",
                "81007c67563d18fca5412820aecf87ba1f62429d7999662809c5a8e73fdde54d", 28029436L,
                "da1,,,0");
        add("sw", "Swahili", "sw", "adoamesh", "cc-by-sa-4.0", "",
                "6b77352638679dfe1174ecc82dc6f2485e380e5ae8ee0617aeec80200be956ca", 18753652L,
                "2e7b0090a6cf54612bc8ebf65787159c866cc007b0aa6194ab89d19999e1717b", 173211L,
                "https://huggingface.co/adoamesh/tiny-voca-swahili/resolve/e1b97760bc6897b2dd6aae4cacd350197bc0ee85/swahili.onnx",
                "e65a03efa18e291550bd3718b9c54a742974d81728e48c65ba78e1e721404739", 21394052L,
                "sw1,,,0 sw2,,,1 sw3,,,2 sw4,,,3 sw5,,,4 sw6,,,5 sw7,,,6");
        add("ms", "Malay", "ms", "doktorsiapa", "other", "",
                "b0d59cbc046367691d948940b806a44b5316614fd2b2380b4c15611c53495145", 18752692L,
                "b38d6c581671303b7b2540043844907e6bb548d0bde7d75ef6f8198a24c2a9c7", 179848L,
                "https://huggingface.co/doktorsiapa/tinyvoca-ms-husein-m2/resolve/eb92e349058b6a49492ab940fae783bd25c4a6d9/onnx/model.onnx",
                "297c799daed91dba4f93d378e075313c50eb58f677b9725ddfabb9277b2a2823", 21366795L,
                "ms1,f,,0 ms2,m,,1");
        add("si", "Sinhala", "si", "eminduperera", "gpl-3.0", "",
                "45508fabdeb4f6c02bea6ed4488d8a7becfe77705fc005b232e876dc98209dfb", 18781172L,
                "f87955b9a54f04c341170267f3f2bf0f4f2e80c9b157a00b9870c3006d7ca135", 176611L,
                "https://huggingface.co/eminduperera/tiny-voca-sinhala/resolve/c54a456ed65ac8173a666a69b81d99c4ac882dd6/tiny-voca-si.onnx",
                "6003a2017de8e42907fc445e00656d35d23dd2594986c042f2c95ec3c9b229c0", 21384062L,
                "si1,m,,0 si2,f,,1");
        add("lg", "Luganda", "lg", "henryhale", "cc-by-sa-4.0", "",
                "146aab9adbff7f18eb03cd92c1f397b021425e6cea47bc12da5504e7fa654217", 18745844L,
                "c552456e81ccfc2a510d0c35ba3656c4ce0b56951101407beba7e7ee2cbd93ac", 173153L,
                "https://huggingface.co/henryhale/tiny-voca-lg/resolve/e9af16e91b2839fed080035fba85af0e058ea9c8/model.onnx",
                "a5a6235e1dbfaf068324ff586c5f079c0052adc5987aae94482f8cbe0abeba9d", 21386372L,
                "lg1,f,,0 lg2,m,,1");
        add("zh", "Chinese", "zh", "huyyxy", "", "",
                "d92db9275ab6fd2103a7cbccbb19c9b4934776bb7f2a6a37acdfe58636df7161", 20427316L,
                "0f2d4c4ae874687b6577c1d0ad3dfa7807a1a80ffc0319c1f06bcda5f1ca8b81", 693844L,
                "https://huggingface.co/huyyxy/tiny-voca-mix/resolve/dfde6144d25ba49da9a2f14e95dc0ea26dabf1b2/v0.3.0/best/announcers.onnx",
                "c1cf7e327d9c39bec712bbf73a5b5a9c5089046d6757b58e30cdaeb2d31125f4", 21546047L,
                "zh1,m,,0 zh2,f,,1");
        add("el", "Greek", "el", "ComputationalLinguisticsPlatform", "cc-by-4.0", "",
                "c36b00dcdc42faa1fca0673063cd33f400caf8de5d12ca65d9a6e596bca21b13", 18744820L,
                "97a4648f504da45c1ee3d5b1e66cc086e12b8b4609d1688c9ab6c97c00521c9f", 178783L,
                "https://github.com/riadassoum/Fasih/releases/download/voices/tinyvoca-el.onnx",
                "b136ccf708ee5bbe0a96794082cd7acc15a9c2f214908039da6017f49682c43b", 21339843L,
                "el1,m,,0 el2,f,,1");
        add("uz", "Uzbek", "uz", "Inomjonov", "apache-2.0", "",
                "1df303e3c75fbe80efc3fc865b54df941570c94f2ee29d658129701af9e43252", 18399104L,
                "fb815fa990618dd6332620013b44a89e44f0fff4c4ad5eccfa8fb40666402d55", 6142L,
                "https://github.com/riadassoum/Fasih/releases/download/voices/tinyvoca-uz.onnx",
                "00299ecd52e5c6612e3e85e8063401c0255e5ff11fbff831790b8c4efb09fa4b", 21337537L,
                "uz1,m,,0");
        add("fa", "Persian", "fa", "oddadmix", "apache-2.0", "",
                "871d9db7eafb42bdcced88dfb998f97f23e7d63a0637f7cb47c1f8131ff60f2b", 18958644L,
                "727958f01fa152e8427beb21fb3aaffc947c396db262005e697ebf6e5d85adbb", 313863L,
                "https://github.com/riadassoum/Fasih/releases/download/voices/tinyvoca-fa.onnx",
                "ead7f6fcc3e949c65ac750796fc5447e784c9975a8f3dfb3c320027b04b497ef", 21333683L,
                "fa1,m,,0 fa2,f,,1");
        add("ur", "Urdu", "ur", "oddadmix", "apache-2.0", "",
                "ea6cb86553545eaef59687aed1ec28e696f0414852de2d3b69ffc359d6ec5b19", 18817972L,
                "993502883e33860d92cfafb832559af7691c0efb78dba77f76a02df8e1328541", 215360L,
                "https://github.com/riadassoum/Fasih/releases/download/voices/tinyvoca-ur.onnx",
                "63ef09eac4504fadf30d4575dc7242fe1c6b6234eea76fed011695f7ebef6222", 21352165L,
                "ur1,m,,0 ur2,f,,1");
        add("hi", "Hindi", "hi", "RL10x", "cc-by-4.0", "",
                "40e6efddf6f82fb54c7e64c001403f7598ce4c0032d11a4a4fcbf50b5975b6af", 39487604L,
                "cf523c14653fc98fc4b33d0ba161d95c98b4ea96b08f3d1d6c10556e0c5f3818", 181171L,
                "https://github.com/riadassoum/Fasih/releases/download/voices/tinyvoca-hi.onnx",
                "eea6356f721079dcb5c627974deb0d6ac1f637f9ec24fc8e9877db519dc260c3", 42086009L,
                "hi1,f,neutral,0 hi2,f,conversation,1 hi3,f,happy,2 hi4,f,sad,3 hi5,f,anger,4 hi6,f,fear,5 hi7,f,surprise,6 hi8,f,disgust,7");
        GROUPS.add(new Group("formal", "ar1", "msa", "arab"));
        GROUPS.add(new Group("styles", "ar21"));
        GROUPS.add(new Group("narrators", "ar2"));
        GROUPS.add(new Group("bilingual", "arcs"));
        GROUPS.add(new Group("saudi", "sacsn", "sacs", "arsa"));
        GROUPS.add(new Group("levantine", "levn"));
        GROUPS.add(new Group("egyptian", "arzn"));
        GROUPS.add(new Group("", "en"));
        GROUPS.add(new Group("styles", "en8"));
        GROUPS.add(new Group("quality", "enhd"));
        GROUPS.add(new Group("", "fr2"));
        GROUPS.add(new Group("varied", "fr"));
        GROUPS.add(new Group("", "de8"));
        GROUPS.add(new Group("varied", "de64"));
        GROUPS.add(new Group("", "ptbr", "ptbr2"));
        java.util.Set<Pack> grouped = new java.util.HashSet<>();
        for (Group g : GROUPS) {
            grouped.addAll(g.packs);
        }
        for (Pack p : PACKS.values()) {
            if (!grouped.contains(p)) {
                GROUPS.add(new Group("", p.key));
            }
        }
    }

    private TinyCatalog() {
    }

    /** The app's packages with those the online catalogue renewed in their place, and the ones it added, with their groups, after them. */
    static void publish(Map<String, Pack> published, List<Group> added) {
        Map<String, Pack> all = new LinkedHashMap<>(BUILT_IN);
        all.putAll(published);
        List<Group> groups = new ArrayList<>();
        for (Group g : BUILT_IN_GROUPS) {
            List<Pack> packs = new ArrayList<>();
            for (Pack p : g.packs) {
                packs.add(all.get(p.key));
            }
            groups.add(packs.equals(g.packs) ? g : new Group(g.kind, null, packs));
        }
        groups.addAll(added);
        PACKS = all;
        GROUPS = groups;
    }

    private static void add(String key, String language, String family, String author, String license, String also,
            String sha256, long size, String recipeSha, long recipeSize, String url, String urlSha, long urlSize, String voices) {
        PACKS.put(key, new Pack(key, language, family, author, license, also, sha256, size, recipeSha, recipeSize,
                url, urlSha, urlSize, voices));
    }
}
