package org.pbt.fasih;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The language in which signs, punctuation and emoji are named: that of the text around them, and the interface's for
 * those with no text around ("Rawi + Barq" is "Rawi plus Barq", «راوي + برق» is «راوي زائد برق»). Arabic names come from
 * Fasih's dictionaries; the names in the language of the secondary voice from here (assets/symbols, made from Unicode
 * CLDR, and a few shorter words of our own for the signs met most), or from the voice's own file: a voice of a language
 * that the app has no table for brings the names of all signs and emoji with it.
 */
final class SymbolNames {
    private static final int ARABIC = BilingualSegmenter.SCRIPT_ARABIC;
    private static final int FOREIGN = BilingualSegmenter.SCRIPT_SECONDARY;

    private SymbolNames() {
    }

    // Which language

    /** Ends a clause when a space or the end of the text follows: "John: أهلا 😂" are two. */
    private static final String CLAUSE_MARKS = ".,\u060C;\u061B:!?\u061F\u2026";

    private static boolean endsClause(String text, int i) {
        char c = text.charAt(i);
        return c == '\n' || CLAUSE_MARKS.indexOf(c) >= 0 && (i + 1 == text.length() || Character.isWhitespace(text.charAt(i + 1)));
    }

    /**
     * The language of what stands at [start, end) in {@code text}: that of the words on its two sides when they agree,
     * else the one most words of its clause are in. With as many of each, a sign between two words follows the word
     * before it, and one at the end of the clause the interface ({@code none}). A clause without words follows the text
     * before it, else the text after it; a text without words, the interface.
     */
    static int scriptAt(String text, int start, int end, int none) {
        int from = start;
        while (from > 0 && !endsClause(text, from - 1)) {
            from--;
        }
        int to = end;
        while (to < text.length() && !endsClause(text, to)) {
            to++;
        }
        String before = text.substring(from, start);
        String after = text.substring(end, to);
        int left = BilingualSegmenter.lastLetterScript(before);
        int right = BilingualSegmenter.firstLetterScript(after);
        if (left != 0 || right != 0) {
            return left == right ? left : mostWords(before + " " + after, left != 0 && right != 0 ? left : none);
        }
        int near = BilingualSegmenter.lastLetterScript(text.substring(0, from));
        if (near == 0) {
            near = BilingualSegmenter.firstLetterScript(text.substring(to));
        }
        return near != 0 ? near : none;
    }

    /**
     * The language of a mark that ends a clause or a sentence, a full stop or a comma, at {@code at}: it belongs to the
     * sentence and not to the word it is written against ("أحب Linux." has an Arabic full stop).
     */
    static int scriptOfEnd(String text, int at, int none) {
        int from = at;
        while (from > 0 && !endsClause(text, from - 1)) {
            from--;
        }
        String clause = text.substring(from, at);
        int left = BilingualSegmenter.lastLetterScript(clause);
        if (left == 0) {
            return scriptAt(text, at, at + 1, none);
        }
        int to = Math.min(text.length(), at + 1);
        while (to < text.length() && text.charAt(to) != '\n' && !Character.isLetter(text.charAt(to))) {
            to++;
        }
        int right = to < text.length() ? BilingualSegmenter.firstLetterScript(text.substring(to, to + 1)) : 0;
        return left == right ? left : mostWords(clause, none);
    }

    private static final String OPENING = "([{\u00AB\u201C\u201E";
    private static final String CLOSING = ")]}\u00BB\u201D\u201C";
    private static final int LONGEST_PAIR = 400;

    /**
     * The language of a bracket or a quotation mark: both of a pair have that of what is between them, so that one is
     * never opened in one language and closed in the other. 0 for a mark without its pair, or around no words.
     */
    static int scriptOfPair(String text, int at) {
        char c = text.charAt(at);
        int other = -1;
        if (c == '"') {
            int line = text.lastIndexOf('\n', at - 1) + 1;
            int before = 0;
            for (int i = line; i < at; i++) {
                before += text.charAt(i) == '"' ? 1 : 0;
            }
            other = before % 2 == 0 ? text.indexOf('"', at + 1) : text.lastIndexOf('"', at - 1);
        } else {
            int kind = OPENING.indexOf(c);
            if (kind >= 0) {
                other = mate(text, at, 1, c, CLOSING.charAt(kind));
            }
            kind = CLOSING.indexOf(c);
            if (other < 0 && kind >= 0) {
                other = mate(text, at, -1, c, OPENING.charAt(kind));
            }
        }
        if (other < 0 || Math.abs(other - at) > LONGEST_PAIR) {
            return 0;
        }
        String inside = text.substring(Math.min(at, other) + 1, Math.max(at, other));
        int first = BilingualSegmenter.firstLetterScript(inside);
        return inside.indexOf('\n') >= 0 || first == 0 ? 0 : mostWords(inside, first);
    }

    private static int mate(String text, int at, int step, char own, char wanted) {
        int depth = 0;
        for (int i = at + step; i >= 0 && i < text.length() && Math.abs(i - at) <= LONGEST_PAIR && text.charAt(i) != '\n'; i += step) {
            char c = text.charAt(i);
            if (c == wanted && depth-- == 0) {
                return i;
            }
            if (c == own && own != wanted) {
                depth++;
            }
        }
        return -1;
    }

    /** The language of a sign inside a word written in both (المستندات/Files/صور): one for all the signs of the word. */
    static int scriptInWord(String text, int at) {
        int from = at;
        while (from > 0 && !Character.isWhitespace(text.charAt(from - 1))) {
            from--;
        }
        int to = at + 1;
        while (to < text.length() && !Character.isWhitespace(text.charAt(to))) {
            to++;
        }
        return mostWords(text.substring(from, to), BilingualSegmenter.firstLetterScript(text.substring(from, to)));
    }

    /** The language most words of {@code clause} are in; {@code even} when there are as many of each. */
    private static int mostWords(String clause, int even) {
        int arabic = 0;
        int foreign = 0;
        int last = 0;
        for (int i = 0; i < clause.length(); i++) {
            char c = clause.charAt(i);
            int script = BilingualSegmenter.isArabicChar(c) ? ARABIC : BilingualSegmenter.isLatinLetter(c) ? FOREIGN : 0;
            if (script != 0 && script != last) {
                if (script == ARABIC) {
                    arabic++;
                } else {
                    foreign++;
                }
            }
            last = script;
        }
        return arabic > foreign ? ARABIC : foreign > arabic ? FOREIGN : even;
    }

    /** True when foreign text has a voice of its own, or a bilingual one; else an Arabic voice reads all there is. */
    static boolean foreignIsRead(Context context) {
        if (context == null) {
            return true;
        }
        try {
            String primary = VoiceSelectorHelper.resolveVoice(context, null);
            if (VoiceCatalog.isBilingualVoice(context, primary)) {
                return true;
            }
            if (VoiceSelectorHelper.requestReadsAll()) {
                return false;
            }
            String secondary = VoiceSelectorHelper.resolveSecondaryVoice(context);
            return secondary != null && !secondary.isEmpty() && BilingualHelper.isBilingual(context);
        } catch (Throwable t) {
            return false;
        }
    }

    /** True when text without letters belongs to the foreign voice here. */
    static boolean foreignContext(Context context) {
        return BilingualSegmenter.getContextScript() == FOREIGN && foreignIsRead(context);
    }

    /** Whose words the signs are named in: "primary", "secondary", or by the text around them. */
    static final String PREF_VOICE = "voice_for_symbols";
    static final String PRIMARY = "primary";
    static final String SECONDARY = "secondary";

    /** The language of the voice chosen for the signs wherever they stand; 0 when it follows the text, or there is one voice. */
    static int chosenScript(Context context) {
        if (context == null) {
            return 0;
        }
        try {
            String chosen = PreferenceManager.getDefaultSharedPreferences(context).getString(PREF_VOICE, "");
            if (!PRIMARY.equals(chosen) && !SECONDARY.equals(chosen) || !canChoose(context)) {
                return 0;
            }
            return SECONDARY.equals(chosen) ? FOREIGN : ARABIC;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** True when there are two voices to choose from: a bilingual voice names the signs itself. */
    static boolean canChoose(Context context) {
        return foreignIsRead(context) && !VoiceCatalog.isBilingualVoice(context, VoiceSelectorHelper.resolveVoice(context, null));
    }

    /** {@link #chosenScript} for a text of signs alone; 0 for one with letters, digits or emoji, which have choices of their own. */
    static int chosenScriptOf(Context context, String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) {
                return 0;
            }
            i += Character.charCount(cp);
        }
        return EmojiPipelineHelper.hasEmoji(text) ? 0 : chosenScript(context);
    }

    /** {@link #foreignContext}, unless {@code text} is signs alone and a voice was chosen for these. */
    static boolean foreignContextOf(Context context, String text) {
        int chosen = chosenScriptOf(context, text);
        return chosen != 0 ? chosen == FOREIGN : foreignContext(context);
    }

    /** The language folder of the voice that reads foreign text ("English", "French"...). */
    static String foreignLanguage(Context context) {
        try {
            if (context == null || VoiceCatalog.isBilingualVoice(context, VoiceSelectorHelper.resolveVoice(context, null))) {
                return "English";
            }
            String language = LatinTextNormalizer.languageOfVoice(context, VoiceSelectorHelper.resolveSecondaryVoice(context));
            return language != null ? language : "English";
        } catch (Throwable t) {
            return "English";
        }
    }

    // The names

    /** Language folder → its file and the words of {@link #OWN}. */
    private static final String[][] CODES = {
            {"english", "en"}, {"englishgb", "en"}, {"french", "fr"}, {"german", "de"}, {"spanish", "es"},
            {"brazilian-portuguese", "pt"}, {"portuguese", "pt"}, {"italian", "it"}, {"dutch", "nl"}, {"polish", "pl"},
            {"swedish", "sv"}, {"norwegian", "no"}, {"finnish", "fi"}, {"hindi", "hi"}, {"korean", "ko"},
            {"japanese", "ja"}, {"russian", "ru"}, {"ukrainian", "uk"}, {"belarusian", "be"}, {"albanian", "sq"},
            {"czech", "cs"}, {"georgian", "ka"}, {"kyrgyz", "ky"}, {"macedonian", "mk"}, {"nepali", "ne"},
            {"serbian", "sr"}, {"croatian", "hr"}, {"slovak", "sk"}, {"turkmen", "tk"}, {"uzbek", "uz"},
            {"vietnamese", "vi"}, {"romanian", "ro"}, {"turkish", "tr"}, {"danish", "da"}, {"swahili", "sw"}, {"malay", "ms"},
            {"sinhala", "si"}, {"chinese", "zh"}, {"greek", "el"}, {"persian", "fa"}, {"urdu", "ur"},
            {"kurdish-sorani", "ckb"}, {"kurdish-badini", "ku"}, {"hebrew", "he"}};

    /** The code of a language folder whose signs and emoji have names; null for the others. */
    static String codeOrNull(String language) {
        String code = code(language);
        return code.equals("en") && (language == null || !language.toLowerCase(Locale.ROOT).startsWith("english")) ? null : code;
    }

    /** Whether signs and emoji have names in the language of {@code code}. */
    static boolean hasNames(String code) {
        for (String[] c : CODES) {
            if (c[1].equals(code)) {
                return true;
            }
        }
        return UnitsPackageHelper.isAddedCode(code);
    }

    /** The code of a language folder; English for a language without names of its own. */
    static String code(String language) {
        if (language != null) {
            String l = language.toLowerCase(Locale.ROOT);
            for (String[] c : CODES) {
                if (c[0].equals(l)) {
                    return c[1];
                }
            }
            String added = UnitsPackageHelper.addedCode(l);
            if (added != null) {
                return added;
            }
        }
        return "en";
    }

    /** Stands for letters that no voice here reads. */
    static final String OTHER_LANGUAGE = "other language";
    /** Shorter than CLDR's: plus, and, at, hashtag, space, new line; and what is said of text in other letters. */
    private static final String[] OWN_SIGNS = {"+", "&", "@", "hashtag", " ", "\n", OTHER_LANGUAGE};
    private static final String[][] OWN = {
            {"en", "plus", "and", "at", "hashtag", "space", "new line",
                    "text in another language"},
            {"fr", "plus", "et", "arobase", "hashtag", "espace", "nouvelle ligne",
                    "texte dans une autre langue"},
            {"de", "plus", "und", "at", "Hashtag", "Leerzeichen", "neue Zeile",
                    "Text in einer anderen Sprache"},
            {"es", "más", "y", "arroba", "hashtag", "espacio", "nueva línea",
                    "texto en otro idioma"},
            {"pt", "mais", "e", "arroba", "hashtag", "espaço", "nova linha",
                    "texto em outro idioma"},
            {"it", "più", "e", "chiocciola", "hashtag", "spazio", "nuova riga",
                    "testo in un'altra lingua"},
            {"nl", "plus", "en", "apenstaartje", "hashtag", "spatie", "nieuwe regel",
                    "tekst in een andere taal"},
            {"pl", "plus", "i", "małpa", "hashtag", "spacja", "nowa linia",
                    "tekst w innym języku"},
            {"sv", "plus", "och", "snabel-a", "hashtag", "mellanslag", "ny rad",
                    "text på ett annat språk"},
            {"no", "pluss", "og", "krøllalfa", "hashtag", "mellomrom", "ny linje",
                    "tekst på et annet språk"},
            {"fi", "plus", "ja", "ät", "hashtag", "välilyönti", "rivinvaihto",
                    "tekstiä toisella kielellä"},
            {"hi", "प्लस", "और", "ऐट", "हैशटैग", "स्पेस", "नई पंक्ति",
                    "दूसरी भाषा का पाठ"},
            {"ko", "더하기", "앤드", "골뱅이", "해시태그", "스페이스", "줄 바꿈",
                    "다른 언어의 텍스트"},
            {"ja", "プラス", "アンド", "アット", "ハッシュタグ", "スペース", "改行",
                    "別の言語のテキスト"},
            {"ru", "плюс", "и", "собака", "хэштег", "пробел", "новая строка",
                    "текст на другом языке"},
            {"uk", "плюс", "і", "собака", "хештег", "пробіл", "новий рядок",
                    "текст іншою мовою"},
            {"be", "плюс", "і", "сабака", "хэштэг", "прабел", "новы радок",
                    "тэкст на іншай мове"},
            {"sq", "plus", "dhe", "at", "hashtag", "hapësirë", "rresht i ri",
                    "tekst në një gjuhë tjetër"},
            {"cs", "plus", "a", "zavináč", "hashtag", "mezera", "nový řádek",
                    "text v jiném jazyce"},
            {"ka", "პლუს", "და", "ეთი", "ჰეშთეგი", "ჰარი", "ახალი ხაზი",
                    "ტექსტი სხვა ენაზე"},
            {"ky", "плюс", "жана", "ат", "хэштег", "боштук", "жаңы сап",
                    "башка тилдеги текст"},
            {"mk", "плус", "и", "ет", "хаштаг", "празно место", "нов ред",
                    "текст на друг јазик"},
            {"ne", "प्लस", "र", "एट", "ह्यासट्याग", "स्पेस", "नयाँ लाइन",
                    "अर्को भाषाको पाठ"},
            {"sr", "плус", "и", "ет", "хештег", "размак", "нови ред",
                    "текст на другом језику"},
            {"hr", "plus", "i", "et", "hashtag", "razmak", "novi redak",
                    "tekst na drugom jeziku"},
            {"sk", "plus", "a", "zavináč", "hashtag", "medzera", "nový riadok",
                    "text v inom jazyku"},
            {"tk", "plýus", "we", "at", "hashtag", "boşluk", "täze setir",
                    "başga dildäki tekst"},
            {"uz", "plyus", "va", "kuchukcha", "heshteg", "probel", "yangi qator",
                    "boshqa tildagi matn"},
            {"vi", "cộng", "và", "a còng", "hashtag", "dấu cách", "dòng mới",
                    "văn bản bằng ngôn ngữ khác"},
            {"ro", "plus", "și", "a rond", "hashtag", "spațiu", "rând nou",
                    "text într-o altă limbă"},
            {"tr", "artı", "ve", "et", "hashtag", "boşluk", "yeni satır",
                    "başka bir dilde metin"},
            {"da", "plus", "og", "snabel-a", "hashtag", "mellemrum", "ny linje",
                    "tekst på et andet sprog"},
            {"sw", "jumlisha", "na", "at", "hashtag", "nafasi", "mstari mpya",
                    "maandishi ya lugha nyingine"},
            {"ms", "tambah", "dan", "alias", "tanda pagar", "ruang", "baris baharu",
                    "teks dalam bahasa lain"},
            {"si", "එකතු කිරීම", "සහ", "ඇට්", "හෑෂ් ටැග්", "හිස්තැන", "නව පේළිය",
                    "වෙනත් භාෂාවක පෙළ"},
            {"zh", "加", "和", "艾特", "话题标签", "空格", "换行",
                    "其他语言的文字"},
            {"el", "συν", "και", "παπάκι", "χάσταγκ", "κενό", "νέα γραμμή",
                    "κείμενο σε άλλη γλώσσα"},
            {"fa", "به‌علاوه", "و", "ات", "هشتگ", "فاصله", "خط جدید",
                    "متن به زبان دیگر"},
            {"ur", "جمع", "اور", "ایٹ", "ہیش ٹیگ", "خالی جگہ", "نئی سطر",
                    "دوسری زبان کا متن"},
            {"ckb", "کۆ", "و", "ئەت", "هاشتاگ", "بۆشایی", "دێڕی نوێ",
                    "دەق بە زمانێکی تر"},
            {"ku", "زێدە", "و", "ئەت", "هاشتاگ", "ڤالاهی", "ڕێزا نوی",
                    "دەق ب زمانەکێ دی"},
            {"he", "פלוס", "ו", "שטרודל", "האשטאג", "רווח", "שורה חדשה",
                    "טקסט בשפה אחרת"}};

    private static final String[][] ENGLISH = {
            {"#", "hash"}, {"*", "star"}, {"=", "equals"}, {"~", "tilde"}, {"|", "bar"}, {"^", "caret"},
            {"\\", "backslash"}, {"/", "slash"}, {"<", "less than"}, {">", "greater than"}, {"_", "underscore"},
            {"(", "left paren"}, {")", "right paren"}, {"[", "left bracket"}, {"]", "right bracket"},
            {"{", "left brace"}, {"}", "right brace"}, {"\"", "quote"}, {"«", "open quote"}, {"“", "open quote"},
            {"„", "open quote"}, {"»", "close quote"}, {"”", "close quote"}, {"-", "dash"}, {"–", "en dash"},
            {"—", "em dash"}, {".", "dot"}, {",", "comma"}, {"،", "comma"}, {"?", "question mark"},
            {"؟", "question mark"}, {"!", "exclamation mark"}, {":", "colon"}, {";", "semicolon"}, {"؛", "semicolon"},
            {"…", "dot dot dot"}, {"'", "apostrophe"}, {"‘", "open quote"}, {"’", "apostrophe"}, {"`", "backtick"},
            {"\t", "tab"}, {"•", "bullet"}, {"°", "degrees"}, {"→", "right arrow"}, {"←", "left arrow"},
            {"↑", "up arrow"}, {"↓", "down arrow"}, {"↔", "left right arrow"}, {"⇒", "right arrow"},
            {"⇐", "left arrow"}, {"⇔", "left right arrow"}, {"×", "times"}, {"÷", "divided by"},
            {"±", "plus or minus"}, {"≥", "greater than or equal to"}, {"≤", "less than or equal to"},
            {"≠", "not equal to"}, {"≈", "approximately"}, {"∞", "infinity"}, {"√", "square root"}, {"π", "pi"}, {"µ", "micro"},
            {"μ", "micro"}, {"№", "number"}, {"½", "one half"}, {"¼", "one quarter"}, {"¾", "three quarters"},
            {"²", "squared"}, {"³", "cubed"}, {"‰", "per mille"}, {"†", "dagger"}, {"©", "copyright"},
            {"®", "registered"}, {"™", "trademark"}, {"\u066A", "percent"}};

    private static final Map<String, Map<String, String>> FILES = new HashMap<>();

    /** The name of a sign or an emoji in {@code language}, or null when it has none. */
    static String name(String sign, String language) {
        String code = code(language);
        String own = shortName(sign, code);
        if (own != null) {
            return own;
        }
        String found = lookup("\n".equals(sign) ? "new line" : sign, code);
        if (found == null && !code.equals("en")) {
            // the Arabic marks have the name of the sign they stand for
            String western = "،".equals(sign) ? "," : "؟".equals(sign) ? "?" : "؛".equals(sign) ? ";" : "\u066A".equals(sign) ? "%" : null;
            found = western != null ? lookup(western, code) : null;
            if (found == null) {
                found = english(sign);
            }
            if (found == null) {
                found = lookup(sign, "en");
            }
        }
        return found;
    }

    /** № in the languages whose names of signs do not have it. */
    private static final String[][] NUMERO = {{"ru", "номер"}, {"uk", "номер"}, {"be", "нумар"}, {"ky", "номер"},
            {"mk", "број"}, {"sr", "број"}, {"ka", "ნომერი"}};

    private static String shortName(String sign, String code) {
        if ("№".equals(sign)) {
            for (String[] n : NUMERO) {
                if (n[0].equals(code)) {
                    return n[1];
                }
            }
        }
        for (int i = 0; i < OWN_SIGNS.length; i++) {
            if (OWN_SIGNS[i].equals(sign)) {
                for (String[] o : OWN) {
                    if (o[0].equals(code)) {
                        return o[i + 1];
                    }
                }
            }
        }
        return code.equals("en") ? english(sign) : null;
    }

    private static String english(String sign) {
        for (String[] e : ENGLISH) {
            if (e[0].equals(sign)) {
                return e[1];
            }
        }
        return null;
    }

    private static String lookup(String sign, String code) {
        String bare = EmojiPipelineHelper.stripVariationSelectors(sign);
        Map<String, String> names = file(code);
        String found = names.get(bare);
        if (found != null) {
            return found;
        }
        // a flag is its country's name; a colour of skin is left out
        if (bare.length() == 4) {
            int a = bare.codePointAt(0);
            int b = bare.codePointAt(2);
            if (a >= 0x1F1E6 && a <= 0x1F1FF && b >= 0x1F1E6 && b <= 0x1F1FF) {
                String region = "" + (char) ('A' + a - 0x1F1E6) + (char) ('A' + b - 0x1F1E6);
                String country = new Locale("", region).getDisplayCountry(new Locale(code));
                String flag = names.get("flag");
                return country == null || country.isEmpty() ? flag : (flag != null ? flag + ", " : "") + country;
            }
        }
        StringBuilder plain = new StringBuilder(bare.length());
        for (int i = 0; i < bare.length(); ) {
            int cp = bare.codePointAt(i);
            i += Character.charCount(cp);
            if (cp < 0x1F3FB || cp > 0x1F3FF) {
                plain.appendCodePoint(cp);
            }
        }
        if (plain.length() > 0 && plain.length() < bare.length()) {
            return names.get(plain.toString());
        }
        if (bare.endsWith("\u20E3") && bare.length() == 2) {
            String key = bare.substring(0, 1);
            return Character.isDigit(key.charAt(0)) ? key : shortName(key, code) != null ? shortName(key, code) : names.get(key);
        }
        return null;
    }

    /** After a voice is installed or deleted: it may bring the names of a language, or take them with it. */
    static void forget() {
        synchronized (FILES) {
            FILES.clear();
        }
    }

    private static Map<String, String> file(String code) {
        synchronized (FILES) {
            Map<String, String> names = FILES.get(code);
            if (names != null) {
                return names;
            }
            Context context = FasihCache.app();
            if (context == null) {
                return Collections.emptyMap();
            }
            names = new HashMap<>(4096);
            String brought = NeuralVoices.signs(context, code);
            if (brought == null) {
                brought = UnitsPackageHelper.languageSigns(context, code);
            }
            try (BufferedReader in = new BufferedReader(brought != null ? new java.io.StringReader(brought)
                    : new InputStreamReader(context.getAssets().open("symbols/" + code + ".tsv"), StandardCharsets.UTF_8))) {
                for (String line; (line = in.readLine()) != null; ) {
                    int tab = line.indexOf('\t');
                    if (tab > 0) {
                        names.put(line.substring(0, tab), line.substring(tab + 1));
                    }
                }
            } catch (java.io.IOException e) {
                android.util.Log.w("SymbolNames", "No names of signs for " + code);
            }
            FILES.put(code, names);
            return names;
        }
    }

    // A sign on its own: a key pressed, the character under the cursor

    /**
     * What a request that is one sign, one digit or a space is read as in a foreign context, or null when that is not
     * for the foreign voice: letters read themselves, and the letters and vowel marks of Arabic are always Arabic.
     */
    static String lone(String text, String language) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        if (text.trim().isEmpty()) {
            return name(text.indexOf('\n') >= 0 ? "\n" : text.indexOf('\t') >= 0 ? "\t" : " ", language);
        }
        String t = text.trim();
        if (t.length() == 1 && t.charAt(0) >= '0' && t.charAt(0) <= '9') {
            return t;
        }
        int first = t.codePointAt(0);
        for (int i = 0; i < t.length(); ) {
            int cp = t.codePointAt(i);
            int type = Character.getType(cp);
            if (Character.isLetterOrDigit(cp) || type == Character.PRIVATE_USE
                    || type == Character.NON_SPACING_MARK && cp >= 0x0600 && cp <= 0x08FF || cp == 0x0640) {
                return null;
            }
            i += Character.charCount(cp);
        }
        if (KeyboardDiacriticHelper.isEllipsis(t)) {
            return name("…", language);
        }
        String found = name(t, language);
        if (found == null && t.length() <= 6 && t.matches("(?=.*[?\u061F])(?=.*!)[?\u061F!]+")) {
            String question = name("?", language);
            String wonder = name("!", language);
            found = question != null && wonder != null ? question + ", " + wonder : null;
        }
        if (found == null) {
            // the same sign two or three times
            for (int i = 0; i < t.length(); i += Character.charCount(first)) {
                if (t.codePointAt(i) != first) {
                    return null;
                }
            }
            found = name(new String(Character.toChars(first)), language);
        }
        if (found == null) {
            String unicode = Character.getName(first);
            found = unicode != null ? unicode.toLowerCase(Locale.ROOT) : null;
        }
        return found;
    }

    /** What a letter by itself is called in a language that the online catalogue brought, when its package says so; else null. */
    static String addedLetterName(String text, String language) {
        String letter = text == null ? "" : text.trim();
        String code = letter.length() == 1 && Character.isLetter(letter.charAt(0)) && language != null
                ? UnitsPackageHelper.addedCode(language) : null;
        return code == null ? null : file(code).get(letter.toLowerCase(Locale.ROOT));
    }

    // Inside a foreign text

    /** Emoji by their names in {@code language}; those Fasih leaves unread in Arabic too stay as they are. */
    static String nameEmoji(Context context, String text, String language) {
        if (!EmojiPipelineHelper.hasEmoji(text)) {
            return text;
        }
        if (context != null) {
            try {
                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
                if (!prefs.getBoolean("read_emojis", true)) {
                    return text;
                }
            } catch (Throwable ignored) {
            }
        }
        StringBuilder out = new StringBuilder(text.length() + 32);
        for (int i = 0; i < text.length(); ) {
            int end = EmojiPipelineHelper.findEmojiRunEnd(text, i);
            if (end > i) {
                String emoji = text.substring(i, end);
                String name = emoji.equals(EmojiPipelineHelper.replaceEmojis(emoji)) ? null : name(emoji, language);
                if (name != null) {
                    apart(out, name, end < text.length() ? text.charAt(end) : ' ');
                } else {
                    out.append(emoji);
                }
                i = end;
                continue;
            }
            out.append(text.charAt(i++));
        }
        return out.toString();
    }

    /** Signs that Arabic text has read in the middle of a sentence whatever the punctuation level. */
    private static final String READ_IN_TEXT = "→←⇒×÷±°©®≥≤≠≈§∞√π½¼¾²³‰†№";

    /**
     * The signs a foreign voice would skip, in words: arithmetic between numbers ("5 + 3 = 8"), and the signs that
     * Arabic text has read too. Units and prices have been written out before; what is left is a sign by itself.
     */
    static String nameSigns(String text, String language) {
        StringBuilder out = null;
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            String name = null;
            int end = i + 1;
            if (READ_IN_TEXT.indexOf(c) >= 0) {
                name = readInText(text, i, c, language);
            } else if ("+=<>*^-".indexOf(c) >= 0) {
                int arrow = arrowEnd(text, i);
                if (arrow > 0) {
                    name = name("→", language);
                    end = arrow;
                } else {
                    name = arithmetic(text, i, c, language);
                }
            }
            if (name == null) {
                if (out != null) {
                    out.append(c);
                }
                continue;
            }
            if (out == null) {
                out = new StringBuilder(len + 32).append(text, 0, i);
            }
            apart(out, name, end < len ? text.charAt(end) : ' ');
            i = end - 1;
        }
        return out != null ? out.toString() : text;
    }

    private static String readInText(String text, int i, char c, String language) {
        char before = i > 0 ? text.charAt(i - 1) : ' ';
        boolean english = code(language).equals("en");
        if (c == '²' || c == '³') {
            return english && Character.isLetterOrDigit(before) ? name(String.valueOf(c), language) : null;
        }
        if (c == '½' || c == '¼' || c == '¾') {
            if (!english) {
                return null;
            }
            if (!Character.isDigit(before)) {
                return name(String.valueOf(c), language);
            }
            return c == '½' ? "and a half" : c == '¼' ? "and a quarter" : "and three quarters";
        }
        if (c == 'π' && (Character.isLetter(before) || i + 1 < text.length() && Character.isLetter(text.charAt(i + 1)))) {
            return null;                                   // a Greek word
        }
        if (c == '°' && english && before == '1' && (i < 2 || !Character.isDigit(text.charAt(i - 2)) && ".,".indexOf(text.charAt(i - 2)) < 0)) {
            return "degree";
        }
        return name(String.valueOf(c), language);
    }

    /** The end of "->", "-->" or "=>" standing between spaces, else 0. */
    private static int arrowEnd(String text, int i) {
        int k = i;
        while (k < text.length() && k - i < 3 && text.charAt(k) == text.charAt(i) && (text.charAt(i) == '-' || text.charAt(i) == '=')) {
            k++;
        }
        boolean arrow = k > i && k < text.length() && text.charAt(k) == '>'
                && (i == 0 || Character.isWhitespace(text.charAt(i - 1)))
                && (k + 1 == text.length() || Character.isWhitespace(text.charAt(k + 1)));
        return arrow ? k + 1 : 0;
    }

    private static String arithmetic(String text, int i, char c, String language) {
        int left = i - 1;
        while (left >= 0 && text.charAt(left) == ' ') {
            left--;
        }
        int right = i + 1;
        while (right < text.length() && text.charAt(right) == ' ') {
            right++;
        }
        boolean numberBefore = left >= 0 && (Character.isDigit(text.charAt(left)) || "%°)".indexOf(text.charAt(left)) >= 0);
        boolean numberAfter = right < text.length() && (Character.isDigit(text.charAt(right)) || text.charAt(right) == '-'
                && right + 1 < text.length() && Character.isDigit(text.charAt(right + 1)));
        if (!numberAfter) {
            return null;
        }
        if (numberBefore) {
            switch (c) {
                case '*':
                    return name("×", language);
                case '^':
                    return code(language).equals("en") ? "to the power of" : name("^", language);
                case '-':
                    return null;                           // "10-20", "2024-05-12": the voice's own reading
                default:
                    return name(String.valueOf(c), language);
            }
        }
        boolean sign = right == i + 1 && (i == 0 || Character.isWhitespace(text.charAt(i - 1)) || "(=<>".indexOf(text.charAt(i - 1)) >= 0);
        if (!sign) {
            return null;
        }
        if (c == '+') {
            return name("+", language);
        }
        if (c == '-') {
            int k = right;
            while (k < text.length() && (Character.isDigit(text.charAt(k)) || ".,".indexOf(text.charAt(k)) >= 0)) {
                k++;
            }
            if (k < text.length() && "-:/".indexOf(text.charAt(k)) >= 0) {
                return null;                               // a date, a time, a list's "-5-"
            }
            return code(language).equals("en") ? "minus" : lookup("−", code(language));
        }
        return null;
    }

    private static void apart(StringBuilder out, String name, char next) {
        if (out.length() > 0 && !Character.isWhitespace(out.charAt(out.length() - 1))) {
            out.append(' ');
        }
        out.append(name);
        if (Character.isLetterOrDigit(next) || Character.isSurrogate(next)) {
            out.append(' ');
        }
    }
}
