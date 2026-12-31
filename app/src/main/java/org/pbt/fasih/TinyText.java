package org.pbt.fasih;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Text for the Tiny Voca voices: the sounds of a text ({@link TinyArabic} for Arabic, eSpeak NG's reading for the other
 * languages, the letters themselves for Uzbek, pinyin for Chinese) written in the symbols of one model, as the numbers it
 * reads. Every model names its own symbols; a sound it has none for is said with the nearest it has. After Riad Assoum's
 * tinyvoca_text.py and tinyvoca.py (GPL 3).
 */
final class TinyText {
    /** eSpeak NG's reading of a text: its sounds in IPA, or by its own names, "_" between them; "" when it has none. */
    interface Reader {
        String sounds(String language, String text, boolean names);
    }

    private static final String BOS = "<bos>";
    private static final String EOS = "<eos>";
    private static final String SP = "<sp>";
    /** The models read at most 512 at once. */
    private static final int MAX_TOKENS = 480;

    private static final Map<String, String> NEAR = table("ɹ=r;r=ɹ ɾ ʁ;ɾ=r ɹ ʁ;ʁ=r ɹ;ɻ=ɹ r;ʀ=ʁ r;ɽ=ɾ r;ɭ=l;ɫ=l;ʎ=l+j;g=ɡ;ɡ=g k;ɣ=ɡ;x=χ h k;χ=x h;ç=x ʃ h;ħ=h;ʕ=ʔ;ʔ=;"
            + "θ=s t;ð=z d;β=v b;ʋ=v w;v=ʋ f;w=ʋ v u;ɥ=j;ɲ=n+j;ŋ=n;ɳ=n;ɱ=m;ʂ=ʃ;ʐ=ʒ;ɕ=ʃ;ʑ=ʒ;ʃ=ʂ ɕ s;ʒ=ʐ ʑ ʃ z;tʃ=tɕ t+ʃ;"
            + "dʒ=dʑ d+ʒ;tɕ=tʃ;dʑ=dʒ;ts=t+s;dz=d+z;ɟ=ɡʲ ɡ dʒ;c=kʲ k tʃ;ʈ=t;ɖ=d;ɸ=f;ʝ=j;ʍ=w;ɬ=l;pf=p+f;q=k;sˤ=s;dˤ=d;"
            + "tˤ=t;ðˤ=zˤ ð z;zˤ=ðˤ z;lˤ=l;p=b;tʃ:=tʃ;h=x ɦ;ɦ=h;a=æ ɑ ɐ aː ɑː;aː=a ɑː;ɑ=a ɑː;ɑː=ɑ aː a;ɐ=ʌ ə a;æ=ɛ a;"
            + "ʌ=ɐ a ə;ə=ɐ ʌ e;ɚ=ə+ɹ ə+r;ɜː=ɜ œ ə+ɹ ə;ɜ=ɜː ə ɛ;ɝ=ɜː ɚ;e=eː eɪ ɛ;eː=e eɪ;ɛ=e æ;ɛː=ɛ eː;i=iː ɪ;iː=i;ɪ=i;"
            + "ᵻ=ɪ i;o=oː oʊ ɔ;oː=o oʊ ɔː;ɔ=ɔː o;ɔː=ɔ oː o;ɒ=ɔ ɑː ɑ;u=uː ʊ;uː=u;ʊ=u;y=yː uː u i;yː=y;ʏ=y ɪ;ø=øː œ ɜː ə;"
            + "øː=ø;œ=ø ɜː ɛ;ɯ=ɨ ɯː i;ɯː=ɯ;ɨ=ɪ ɯ i;ʉ=uː u;ɤ=ə o;ɵ=ʊ ø;eɪ=e+ɪ e+j eː e;aɪ=a+ɪ a+j;ɔɪ=ɔ+ɪ ɔ+j o+j;"
            + "oʊ=o+ʊ oː o;aʊ=a+ʊ a+w;əʊ=oʊ o;iə=i+ə;ʊə=ʊ+ə;eə=ɛ+ə;ɑ̃=ɑ+n a+n;ɔ̃=ɔ+n o+n;ɛ̃=ɛ+n e+n;œ̃=ɛ̃ œ+n;"
            + "ɐ̃=ɐ+n a+n;ẽ=e+n;ĩ=i+n;õ=o+n;ũ=u+n;n̩=ə+n n;l̩=əl ə+l l;m̩=ə+m m;əl=ə+l l;");
    /** eSpeak's sound, then the one the models of that language were trained with. */
    private static final Map<String, Map<String, String>> LANGUAGE = new HashMap<>();
    private static final Map<String, String> UZBEK = table("sh=ʃ;ch=tʃ;ng=ŋ;o'=o;g'=ɣ;'=ʔ;a=a;b=b;d=d;e=e;f=f;g=ɡ;h=h;i=i;j=dʒ;k=k;l=l;m=m;n=n;o=ɒ;p=p;q=q;r=r;s=s;"
            + "t=t;u=u;v=v;x=x;y=j;z=z;c=s;w=v;");
    private static final Map<String, String> UZBEK_CYRILLIC = table("ш=sh;ч=ch;ў=o';ғ=g';ъ=';ь=;а=a;б=b;в=v;г=g;д=d;е=e;ё=yo;ж=j;з=z;и=i;й=y;к=k;л=l;м=m;н=n;о=o;п=p;р=r;с=s;"
            + "т=t;у=u;ф=f;х=x;ц=s;э=e;ю=yu;я=ya;қ=q;ҳ=h;");

    static {
        LANGUAGE.put("hi", table("c=tʃ;cː=tʃ;cʰ=tʃʰ;ɟ=dʒ;ɟː=dʒ;ɟʰ=dʒʱ;t=t̪;tː=t̪;tʰ=t̪ʰ;d=d̪;dː=d̪;dʰ=d̪ʱ;bʰ=bʱ;ɡʰ=ɡʱ;ɖʰ=ɖʱ;r.=ɽ;r.ʰ=ɽʱ;"
                + "ɽʰ=ɽʱ;h=ɦ;ʌ=ə;ɛ̃=ɛː;ɛ=ɛː;ɔ=ɔː;a=aː;i=iː;u=uː;cʰcʰ=tʃ+tʃʰ;kː=k;r=ɾ;"));
        LANGUAGE.put("fr", table("x=;"));       // Ahmed: eSpeak writes x for its h, and the models have no such sound (it became k)
        LANGUAGE.put("de", table("ɔø=ɔɪ;"));
        LANGUAGE.put("ur", table("r.=ɽ;r.ʰ=ɽʰ;ɛ=ɛː;ẽ=eː;t̪=t;d̪=d;"));
        LANGUAGE.put("fa", table("i=iː;u=uː;ɑ=ɑː;eː=e;oː=o;"));
        LANGUAGE.put("sw", table("a=ɐ;e=ɛ;o=ɔ;u=uː;r=ɾ;ɟ=dʒ;ɲ=n+j;x=h;"));
        LANGUAGE.put("lg", table("a=ɐ;e=ɛ;o=ɔ;u=uː;r=ɾ;ɟ=dʒ;ɲ=n+j;x=h;c=tʃ;"));
    }

    private final Symbols symbols;
    private final String language;
    private final TinyArabic.Dialect dialect;
    private final Reader reader;
    private final String espeak;
    private final boolean bilingual;
    private final Map<String, String> pinyin;
    /** Kurdish in Arabic letters has rules of its own; null for any other language. */
    private final TinyKurdish kurdish;
    private TinyHebrew hebrew;
    /** The rules of the voice's own file, when it has them. */
    private TinyRules rules;
    /** The level of what is no sound: the model hears a sentence's language there (0 for all others). */
    private int ground;
    private final int count;

    /**
     * symbols: the model's, in order; espeak: eSpeak's name of the language that is read by it, or null; pinyin: for Chinese,
     * eSpeak's names of a syllable's sounds and the syllable.
     */
    TinyText(List<String> symbols, String language, String espeak, TinyArabic.Dialect dialect, Map<String, String> pinyin, Reader reader) {
        this.language = language.split("-")[0];
        this.symbols = new Symbols(symbols, LANGUAGE.get(this.language));
        this.espeak = espeak;
        this.dialect = dialect;
        this.pinyin = pinyin;
        this.reader = reader;
        count = this.symbols.id.size();
        kurdish = "ckb".equals(this.language) || "ku".equals(this.language) ? new TinyKurdish("ku".equals(this.language), reader) : null;
        bilingual = isArabic() && espeak != null && symbols.containsAll(Arrays.asList("ɹ", "æ", "ɪ", "p"));
    }

    /** aliases: "symbol the app knows, the model's name of it" on each line, or null. */
    void setRules(TinyRules rules, String aliases, int ground) {
        this.rules = rules;
        this.ground = ground;
        for (String l : aliases == null ? new String[0] : aliases.split("\n")) {
            int k = l.indexOf(' ');
            Integer id = symbols.id.get(l.substring(k + 1));
            if (id != null) {
                symbols.id.put(l.substring(0, k), id);
                if (k == 1) {
                    symbols.marks.add(id);
                }
            }
        }
        for (char c : "()\"'—".toCharArray()) {
            Integer k = symbols.id.get(String.valueOf(c));
            if (k != null) {
                symbols.marks.add(k);
            }
        }
    }

    /** Hebrew: its letters have a reader of their own. */
    void setHebrew(TinyHebrew hebrew) {
        this.hebrew = hebrew;
        for (char c : "()—".toCharArray()) {
            Integer k = symbols.id.get(String.valueOf(c));
            if (k != null) {
                symbols.marks.add(k);
            }
        }
    }

    boolean isArabic() {
        return "ar".equals(language);
    }

    TinyArabic.Dialect dialect() {
        return dialect;
    }

    /**
     * The numbers the model reads for a text, in as many parts as it takes; ends: the text ends here, so it closes with a full
     * stop where it has no mark of its own, and with a comma where it goes on.
     */
    List<String> ids(String text, boolean inDialect, boolean ends) {
        List<String> out = new ArrayList<>();
        List<List<TinyArabic.Piece>> parts = splitLong(pieces(text, inDialect));
        for (int k = 0; k < parts.size(); k++) {
            String ids = tokens(parts.get(k), ends && k == parts.size() - 1 ? "." : ",");
            if (!ids.isEmpty()) {
                out.add(ids);
            }
        }
        return out;
    }

    List<TinyArabic.Piece> pieces(String text, boolean inDialect) {
        if (isArabic()) {
            TinyArabic.Dialect d = inDialect ? dialect : null;
            if (!bilingual) {
                return TinyArabic.pieces(text, d);
            }
            List<TinyArabic.Piece> out = new ArrayList<>();
            int pos = 0;
            Matcher m = LATIN_RUN.matcher(text);
            while (m.find()) {
                String before = text.substring(pos, m.start());
                if (!isBlank(before)) {
                    out.addAll(TinyArabic.pieces(before, d));
                }
                out.addAll(joinArticle(out, latin(m.group())));
                pos = m.end();
            }
            String rest = text.substring(pos);
            if (!isBlank(rest)) {
                out.addAll(TinyArabic.pieces(rest, d));
            }
            return out;
        }
        if (kurdish != null) {
            return kurdish.pieces(text);
        }
        if (rules != null) {
            return rules.pieces(text);
        }
        if (hebrew != null) {
            return hebrew.pieces(westernDigits(text));
        }
        if ("uz".equals(language)) {
            return uzbek(text);
        }
        List<TinyArabic.Piece> out = new ArrayList<>();
        for (String[] clause : clauses(westernDigits(text))) {
            if ("zh".equals(language)) {
                chinese(clause[0], out);
            } else {
                out.addAll(ipaWords(read(espeak, clause[0], false)));
            }
            if (!clause[1].isEmpty()) {
                out.add(new TinyArabic.Piece(clause[1].charAt(0)));
            }
        }
        return out;
    }

    private String read(String lang, String text, boolean names) {
        String s = reader == null || lang == null ? null : reader.sounds(lang, text, names);
        return s == null ? "" : s;
    }

    private static boolean isBlank(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (!isSpace(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isSpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\u0085';
    }

    /** The digits of Persian, Urdu and Arabic, as eSpeak reads them in every language. */
    private static String westernDigits(String text) {
        StringBuilder b = null;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            int d = c >= '\u06F0' && c <= '\u06F9' ? c - '\u06F0' : c >= '\u0660' && c <= '\u0669' ? c - '\u0660' : -1;
            if (d >= 0) {
                if (b == null) {
                    b = new StringBuilder(text);
                }
                b.setCharAt(i, (char) ('0' + d));
            }
        }
        return b == null ? text : b.toString();
    }

    // ---- the model's symbols

    private static Map<String, String> table(String s) {
        Map<String, String> out = new HashMap<>();
        for (String e : s.split(";")) {
            int k = e.indexOf('=');
            out.put(e.substring(0, k), e.substring(k + 1));
        }
        return out;
    }

    private static String nfd(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) >= 0xC0) {
                return Normalizer.normalize(s, Normalizer.Form.NFD);
            }
        }
        return s;
    }

    private static final Pattern SPACES = Pattern.compile(" ");

    static final class Symbols {
        final Map<String, Integer> id = new HashMap<>();
        private final Map<String, String> extra = new HashMap<>();
        private final Map<String, List<String>> memo = new HashMap<>();
        private final boolean geminates;
        private final boolean back;
        private final int longest;
        final Set<Integer> marks = new HashSet<>();
        /** The English sounds a Chinese model names apart ("en/th"), as a table of their own, or null. */
        final Symbols english;

        Symbols(List<String> names, Map<String, String> own) {
            int most = 0;
            List<String> en = new ArrayList<>();
            for (int k = 0; k < names.size(); k++) {
                String s = nfd(names.get(k));
                id.put(s, k);
                most = Math.max(most, s.codePointCount(0, s.length()));
                if (s.startsWith("en/")) {
                    en.add(s.substring(3));
                }
            }
            longest = most;
            geminates = id.containsKey("bː");
            back = id.containsKey("ɑ") && id.containsKey("ħ") && id.containsKey("sˤ");
            if (own != null) {
                for (Map.Entry<String, String> e : own.entrySet()) {
                    boolean all = true;
                    for (String x : e.getValue().split("\\+")) {
                        all &= x.isEmpty() || has(x);
                    }
                    if (all) {
                        extra.put(nfd(e.getKey()), e.getValue());
                    }
                }
            }
            for (char c : ",.?!;:…，。？！；：".toCharArray()) {
                Integer k = id.get(String.valueOf(c));
                if (k != null) {
                    marks.add(k);
                }
            }
            english = en.size() > 30 ? new Symbols(en, null) : null;
        }

        boolean has(String s) {
            return id.containsKey(nfd(s));
        }

        /** The symbols of one sound: its own, the nearest the model has, or its parts; none when it has nothing near. */
        List<String> say(String sound) {
            sound = nfd(sound);
            List<String> got = memo.get(sound);
            if (got == null) {
                got = find(sound, Collections.<String>emptySet());
                memo.put(sound, got);
            }
            return got;
        }

        private static String[] near(String s) {
            String o = NEAR.get(Normalizer.normalize(s, Normalizer.Form.NFC));
            if (o == null) {
                o = NEAR.get(s);
            }
            return o == null || o.isEmpty() ? new String[0] : SPACES.split(o);
        }

        private List<String> find(String s, Set<String> seen) {
            String own = extra.get(s);
            if (own != null) {
                List<String> out = new ArrayList<>();
                for (String x : own.split("\\+")) {
                    if (!x.isEmpty()) {
                        out.add(nfd(x));
                    }
                }
                return out;
            }
            if (id.containsKey(s)) {
                return Collections.singletonList(s);
            }
            if (s.isEmpty() || seen.contains(s)) {
                return Collections.emptyList();
            }
            seen = new HashSet<>(seen);
            seen.add(s);
            for (String option : near(s)) {
                List<String> got = new ArrayList<>();
                for (String part : option.split("\\+")) {
                    part = nfd(part);
                    if (!id.containsKey(part)) {
                        got.clear();
                        break;
                    }
                    got.add(part);
                }
                if (!got.isEmpty()) {
                    return got;
                }
            }
            // without its fine marks (length, palatalization, aspiration, nasality), then letter by letter
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < s.length(); i++) {
                if (!combining(s.charAt(i)) && "ːʲʰˤˠʷ̯ˑ".indexOf(s.charAt(i)) < 0) {
                    b.append(s.charAt(i));
                }
            }
            String plain = b.toString();
            if (!plain.isEmpty() && !plain.equals(s)) {
                List<String> got = find(plain, seen);
                if (!got.isEmpty()) {
                    return got;
                }
            }
            if (s.equals("h") || s.equals("ɦ")) {
                return Collections.emptyList();     // French, Portuguese: an English h is not heard there either, and x led to k
            }
            String options = NEAR.get(s);
            for (String option : options == null || options.isEmpty() ? new String[0] : SPACES.split(options)) {
                List<String> got = new ArrayList<>();
                for (String part : option.split("\\+")) {
                    got.addAll(find(nfd(part), seen));
                }
                if (!got.isEmpty()) {
                    return got;
                }
            }
            List<String> out = new ArrayList<>();
            int n = s.length();
            if (n > 1) {
                for (int k = 0; k < n; ) {
                    int size = Math.min(longest, Math.min(n - k, n - 1));
                    while (size > 0 && !id.containsKey(s.substring(k, k + size))) {
                        size--;
                    }
                    if (size > 0) {
                        out.add(s.substring(k, k + size));
                        k += size;
                    } else {
                        if (!combining(s.charAt(k)) && "ːʲʰˤˠʷˑ".indexOf(s.charAt(k)) < 0) {
                            out.addAll(find(s.substring(k, k + 1), seen));
                        }
                        k++;
                    }
                }
            }
            return out;
        }
    }

    /** Whether a mark stands on the letter before it (its canonical combining class is not 0). */
    private static boolean combining(char c) {
        return c >= '\u0300' && Character.getType(c) == Character.NON_SPACING_MARK && c != '\u034F';
    }

    private static final Set<String> VOWELS = new HashSet<>(Arrays.asList("a", "i", "u", "aː", "iː", "uː", "e", "eː", "o", "oː", "ɑ", "ɑː"));
    private static final Set<String> BACK_AFTER = new HashSet<>(Arrays.asList("sˤ", "dˤ", "tˤ", "ðˤ", "zˤ", "q", "lˤ", "x", "ɣ", "r"));
    private static final Set<String> EMPHATIC = new HashSet<>(Arrays.asList("sˤ", "dˤ", "tˤ", "ðˤ", "zˤ", "q", "lˤ"));

    /**
     * A word's sounds in the model's symbols, each with its stress. An Arabic word's doubled consonants are one symbol where the
     * model has them, and the a near heavy letters is the back one where it tells them apart.
     */
    private void write(TinyArabic.Piece p, List<String> to, List<Integer> levels) {
        List<String> w = p.sounds;
        for (int k = 0; k < w.size(); k++) {
            String s = w.get(k);
            int level = p.level(k);
            if (p.symbols) {
                to.add(nfd(s));
                levels.add(level);
                continue;
            }
            if (p.arabic()) {
                String next = k + 1 < w.size() ? w.get(k + 1) : "";
                if (symbols.back && (s.equals("a") || s.equals("aː"))) {
                    if (BACK_AFTER.contains(k > 0 ? w.get(k - 1) : "") || EMPHATIC.contains(next)) {
                        s = s.equals("a") ? "ɑ" : "ɑː";
                    }
                }
                if (symbols.geminates && !VOWELS.contains(s) && next.equals(s)) {
                    String twin = (s.equals("lˤ") ? "l" : s) + "ː";
                    if (symbols.has(twin)) {
                        to.add(nfd(twin));
                        levels.add(0);
                        k++;
                        continue;
                    }
                }
            }
            List<String> said = symbols.say(s);
            for (int j = 0; j < said.size(); j++) {
                to.add(said.get(j));
                levels.add(j == 0 ? level : 0);
            }
        }
    }

    /** The numbers of the symbols, each with its stress (number + stress x how many symbols there are), spaces between. */
    private String tokens(List<TinyArabic.Piece> pieces, String end) {
        StringBuilder b = new StringBuilder();
        int base = ground * count;
        Integer space = symbols.id.get(SP);
        int last = symbols.id.get(BOS);
        b.append(last + base);
        boolean said = false;
        List<String> w = new ArrayList<>();
        List<Integer> levels = new ArrayList<>();
        for (TinyArabic.Piece p : pieces) {
            if (p.mark != 0) {
                Integer mark = markOf(p.mark);
                if (mark != null && said && last != mark) {
                    b.append(' ').append(mark + base);
                    last = mark;
                }
                continue;
            }
            w.clear();
            levels.clear();
            write(p, w, levels);
            if (w.isEmpty()) {
                continue;
            }
            if (said && space != null && !symbols.marks.contains(last)) {
                b.append(' ').append(space + base);
            }
            for (int i = 0; i < w.size(); i++) {
                last = symbols.id.get(w.get(i));
                b.append(' ').append(last + levels.get(i) * count);
            }
            said = true;
        }
        if (!said) {
            return "";
        }
        if (!symbols.marks.contains(last)) {
            Integer mark = null;
            for (String m : ",".equals(end) ? new String[]{",", "，", ".", "。"} : new String[]{".", "。"}) {
                if (mark == null) {
                    mark = symbols.id.get(m);
                }
            }
            b.append(' ').append((mark != null ? mark : symbols.id.get(EOS)) + base);
        }
        return b.append(' ').append(symbols.id.get(EOS) + base).toString();
    }

    private static final String NARROW = ",.?!;:";
    private static final String WIDE = "，。？！；：";

    private Integer markOf(char c) {
        String near = c == '…' ? "." : c == ';' || c == ':' ? "," : c == '!' ? "." : ".";
        for (char x : (c + near).toCharArray()) {
            Integer k = symbols.id.get(String.valueOf(x));
            if (k == null && NARROW.indexOf(x) >= 0) {
                k = symbols.id.get(String.valueOf(WIDE.charAt(NARROW.indexOf(x))));
            }
            if (k != null) {
                return k;
            }
        }
        return null;
    }

    /** How many of the model's numbers a piece takes: a sound that the model has no symbol of its own for takes two or more. */
    private int size(TinyArabic.Piece p) {
        if (p.mark != 0) {
            return 1;
        }
        List<String> symbols = new ArrayList<>();
        write(p, symbols, new ArrayList<Integer>());
        return 1 + Math.max(symbols.size(), p.sounds.size());
    }

    /** The pieces of a very long text in parts a model can read at once, cut after a mark where there is one. */
    private List<List<TinyArabic.Piece>> splitLong(List<TinyArabic.Piece> pieces) {
        List<List<TinyArabic.Piece>> parts = new ArrayList<>();
        List<TinyArabic.Piece> cur = new ArrayList<>();
        int size = 0;
        for (TinyArabic.Piece whole : pieces) {
            for (TinyArabic.Piece p : whole.sounds.size() < MAX_TOKENS / 8 ? Collections.singletonList(whole) : cutWord(whole)) {
                int n = size(p);
                while (!cur.isEmpty() && size + n > MAX_TOKENS) {
                    int k = cur.size() - 1;
                    for (int j = cur.size() - 1; j > cur.size() / 2; j--) {
                        if (cur.get(j).mark != 0) {
                            k = j;
                            break;
                        }
                    }
                    parts.add(new ArrayList<>(cur.subList(0, k + 1)));
                    cur = new ArrayList<>(cur.subList(k + 1, cur.size()));
                    size = 0;
                    for (TinyArabic.Piece q : cur) {
                        size += size(q);
                    }
                }
                cur.add(p);
                size += n;
            }
        }
        if (!cur.isEmpty()) {
            parts.add(cur);
        }
        return parts;
    }

    /** A "word" that no model reads at once (a letter held down, a code of hundreds of characters) in pieces that it reads. */
    private List<TinyArabic.Piece> cutWord(TinyArabic.Piece p) {
        if (size(p) <= MAX_TOKENS) {
            return Collections.singletonList(p);
        }
        int half = p.sounds.size() / 2;
        List<TinyArabic.Piece> out = new ArrayList<>(cutWord(p.part(0, half)));
        out.addAll(cutWord(p.part(half, p.sounds.size())));
        return out;
    }

    // ---- eSpeak's IPA

    /** eSpeak's (en) … (fr) switches. */
    private static final Pattern SWITCH = Pattern.compile("\\((?:_?[a-z0-9]_?){2,3}(?:-(?:_?[a-z0-9]_?)+)*\\)");

    private static List<List<Object[]>> ipaUnits(String ipa) {
        List<List<Object[]>> words = new ArrayList<>();
        for (String w : RegexCache.of("\\s+").split(SWITCH.matcher(ipa).replaceAll(""))) {
            List<Object[]> units = new ArrayList<>();
            for (String unit : w.split("_")) {
                int stress = 0;
                if (unit.indexOf('ˈ') >= 0) {
                    stress = 1;
                } else if (unit.indexOf('ˌ') >= 0) {
                    stress = 2;
                }
                StringBuilder b = new StringBuilder();
                for (int i = 0; i < unit.length(); i++) {
                    char c = unit.charAt(i);
                    if ("ˈˌ()-|‖ˑ".indexOf(c) < 0 && Character.getType(c) != Character.FORMAT) {
                        b.append(c);
                    }
                }
                unit = b.toString();
                if (!units.isEmpty() && !unit.isEmpty()) {
                    String before = (String) units.get(units.size() - 1)[0];
                    if (before.equals("ⁿ") || before.equals("ᵐ") || before.equals("ᵑ")) {
                        units.remove(units.size() - 1);
                        unit = before + unit;               // a consonant that opens with a nasal is one sound (Sinhala)
                    }
                }
                if (!unit.isEmpty()) {
                    units.add(new Object[]{unit, stress});
                }
            }
            if (!units.isEmpty()) {
                words.add(units);
            }
        }
        return words;
    }

    private static TinyArabic.Piece piece(List<Object[]> units, boolean symbols) {
        List<String> sounds = new ArrayList<>(units.size());
        int[] levels = new int[units.size()];
        for (int i = 0; i < levels.length; i++) {
            sounds.add((String) units.get(i)[0]);
            levels[i] = (Integer) units.get(i)[1];
        }
        return new TinyArabic.Piece(sounds, levels, symbols);
    }

    /** eSpeak's IPA with its sounds kept apart -> the words. */
    static List<TinyArabic.Piece> ipaWords(String ipa) {
        List<TinyArabic.Piece> out = new ArrayList<>();
        for (List<Object[]> w : ipaUnits(ipa)) {
            out.add(piece(w, false));
        }
        return out;
    }

    private static final Pattern CLAUSE = Pattern.compile("([,;:.?!…،؛؟。、，？！；：।॥—]+)");
    private static final String MARKS_IN = "،؛؟。、，？！；：।॥";
    private static final String MARKS_OUT = ",;?.,,?!;:..";
    private static final String EDGES = " \"'()[]{}«»“”‘";

    private static String strip(String s) {
        int a = 0;
        int b = s.length();
        while (a < b && EDGES.indexOf(s.charAt(a)) >= 0) {
            a++;
        }
        while (b > a && EDGES.indexOf(s.charAt(b - 1)) >= 0) {
            b--;
        }
        return s.substring(a, b);
    }

    private static boolean anyLetter(String s) {
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            if (alnum(c)) {
                return true;
            }
            i += Character.charCount(c);
        }
        return false;
    }

    private static boolean alnum(int c) {
        int t = Character.getType(c);
        return Character.isLetter(c) || t == Character.DECIMAL_DIGIT_NUMBER || t == Character.LETTER_NUMBER || t == Character.OTHER_NUMBER;
    }

    private static final Pattern ANY_SPACE = Pattern.compile("[\\s\u0085\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000]+");

    /** {text, closing mark}: a text for eSpeak, cut where a mark makes a pause (never inside 3.5, 10:30 or U.S.A). */
    static List<String[]> clauses(String given) {
        String text = ANY_SPACE.matcher(Normalizer.normalize(given, Normalizer.Form.NFC)).replaceAll(" ").trim();
        List<String[]> out = new ArrayList<>();
        int start = 0;
        Matcher m = CLAUSE.matcher(text);
        while (m.find()) {
            int a = m.start();
            int b = m.end();
            String run = m.group();
            if (run.length() == 1 && ".,:".indexOf(run.charAt(0)) >= 0 && b < text.length() && a > 0
                    && alnum(text.codePointBefore(a)) && alnum(text.codePointAt(b))) {
                continue;
            }
            String piece = strip(text.substring(start, a));
            char mark = 0;
            char first = 0;
            for (int i = 0; i < run.length(); i++) {
                int k = MARKS_IN.indexOf(run.charAt(i));
                char c = k >= 0 ? MARKS_OUT.charAt(k) : run.charAt(i);
                first = first == 0 ? c : first;
                if (".?!".indexOf(c) >= 0 && (mark == 0 || ".?!".indexOf(c) < ".?!".indexOf(mark))) {
                    mark = c;
                }
            }
            mark = mark == 0 ? first : mark;
            start = b;
            if (anyLetter(piece)) {
                out.add(new String[]{piece, String.valueOf(mark == '—' ? ',' : mark)});
            } else if (!out.isEmpty() && ".?!".indexOf(mark) >= 0) {
                out.get(out.size() - 1)[1] = String.valueOf(mark);
            }
        }
        String piece = strip(text.substring(start));
        if (anyLetter(piece)) {
            out.add(new String[]{piece, ""});
        }
        return out;
    }

    // ---- an Arabic voice that also speaks English (and French)

    private static final Pattern LATIN_RUN = Pattern.compile("([A-Za-z\u00C0-\u024F][A-Za-z0-9\u00C0-\u024F'’.&+/\\-]*"
            + "(?:[ \u00A0]+[A-Za-z0-9\u00C0-\u024F][A-Za-z0-9\u00C0-\u024F'’.&+/\\-]*)*)");
    private static final String WORD = "[A-Za-z0-9_\u00C0-\u024F]";
    private static final Pattern FRENCH = Pattern.compile("[àâçéèêëîïôûùœæ]|(?<!" + WORD + ")(?:[ldnsjmtc]|qu)['’]|(?<!" + WORD + ")(?:le|la|les|des|du|un|"
            + "une|et|est|pour|dans|avec|sur|au|aux|merci|bonjour|beaucoup|je|tu|nous|vous)(?!" + WORD + ")", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Set<String> SUN = new HashSet<>(Arrays.asList("t", "d", "s", "z", "n", "l", "ɹ", "r", "ʁ", "ʃ", "ʒ", "θ", "ð"));

    static boolean isFrench(String text) {
        return FRENCH.matcher(text).find();
    }

    /** Whether the voice says French too. */
    boolean saysFrench() {
        return bilingual && symbols.has("œ̃");
    }

    private List<TinyArabic.Piece> latin(String text) {
        return ipaWords(read(saysFrench() && isFrench(text) ? "fr" : "en-us", text, false));
    }

    /** «الـ meeting»: the Arabic article written before a Latin word is one word with it (it-team, il-meeting). */
    private static List<TinyArabic.Piece> joinArticle(List<TinyArabic.Piece> pieces, List<TinyArabic.Piece> words) {
        TinyArabic.Piece last = pieces.isEmpty() ? null : pieces.get(pieces.size() - 1);
        if (words.isEmpty() || last == null || last.mark != 0 || !last.arabic()) {
            return words;
        }
        List<String> w = last.sounds;
        int n = w.size();
        boolean article = n == 1 && w.get(0).equals("l");
        if (n >= 2 && n <= 5 && w.get(n - 1).equals("l")) {
            String v = w.get(n - 2);
            article = (v.equals("a") || v.equals("i") || v.equals("e")) && (n == 2 || Arrays.asList("ʔ", "w", "b", "f", "k", "l", "ʕ").contains(w.get(n - 3)));
        }
        if (!article) {
            return words;
        }
        pieces.remove(pieces.size() - 1);
        TinyArabic.Piece first = words.get(0);
        List<String> sounds = new ArrayList<>(w.subList(0, n - 1));
        sounds.add(SUN.contains(first.sounds.get(0)) ? first.sounds.get(0) : "l");
        int[] levels = new int[n + first.sounds.size()];
        for (int i = 0; i < first.sounds.size(); i++) {
            levels[n + i] = first.level(i);
        }
        sounds.addAll(first.sounds);
        words.set(0, new TinyArabic.Piece(sounds, levels, false));
        return words;
    }

    // ---- Uzbek

    private static final Pattern UZBEK_WORD = Pattern.compile("[\\p{L}\\p{M}\\p{Nl}\\p{No}]+(?:'[\\p{L}\\p{M}\\p{Nl}\\p{No}]*)*");

    private static final String[] UZBEK_ONES = {"", "bir", "ikki", "uch", "to'rt", "besh", "olti", "yetti", "sakkiz", "to'qqiz"};
    private static final String[] UZBEK_TENS = {"", "o'n", "yigirma", "o'ttiz", "qirq", "ellik", "oltmish", "yetmish", "sakson", "to'qson"};
    private static final String[] UZBEK_THOUSANDS = {"", " ming", " million", " milliard", " trillion"};
    private static final Pattern NUMBER = Pattern.compile("(\\d+)(?:[.,](\\d+))?");

    /** A number in Uzbek words: digits are no letters, and would not be said at all. */
    static String uzbekNumber(String digits) {
        digits = RegexCache.of("^0+(?=\\d)").matcher(digits).replaceFirst("");
        StringBuilder b = new StringBuilder();
        if (digits.equals("0")) {
            return "nol";
        }
        if (digits.length() > 15) {                         // no amount: digit by digit
            for (char c : digits.toCharArray()) {
                b.append(b.length() > 0 ? " " : "").append(c == '0' ? "nol" : UZBEK_ONES[c - '0']);
            }
            return b.toString();
        }
        long n = Long.parseLong(digits);
        long unit = 1_000_000_000_000L;
        for (int k = 4; k >= 0; k--, unit /= 1000) {
            int part = (int) (n / unit % 1000);
            if (part == 0) {
                continue;
            }
            String said = (part >= 100 ? UZBEK_ONES[part / 100] + " yuz " : "") + UZBEK_TENS[part / 10 % 10] + " " + UZBEK_ONES[part % 10];
            b.append(b.length() > 0 ? " " : "").append(said.trim().replace("  ", " ")).append(UZBEK_THOUSANDS[k]);
        }
        return b.toString();
    }

    private static String uzbekNumbers(String text) {
        Matcher m = NUMBER.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuffer b = new StringBuffer();
        do {
            String said = uzbekNumber(m.group(1)) + (m.group(2) == null ? "" : " butun " + uzbekNumber(m.group(2)));
            m.appendReplacement(b, Matcher.quoteReplacement(" " + said + " "));
        } while (m.find());
        return m.appendTail(b).toString();
    }

    /** Uzbek is written as it is said: letters straight to sounds, the stress on the last vowel. */
    private List<TinyArabic.Piece> uzbek(String text) {
        List<TinyArabic.Piece> out = new ArrayList<>();
        text = uzbekNumbers(westernDigits(text));
        for (String[] clause : clauses(RegexCache.of("[ʻʼ‘’`´]").matcher(text).replaceAll("'"))) {
            Matcher m = UZBEK_WORD.matcher(clause[0].toLowerCase(Locale.ROOT));
            while (m.find()) {
                StringBuilder latin = new StringBuilder();
                for (char c : m.group().toCharArray()) {
                    String x = UZBEK_CYRILLIC.get(String.valueOf(c));
                    latin.append(x != null ? x : String.valueOf(c));
                }
                String w = latin.toString();
                List<String> ph = new ArrayList<>();
                int stressed = -1;
                for (int k = 0; k < w.length(); ) {
                    String s = k + 2 <= w.length() ? UZBEK.get(w.substring(k, k + 2)) : null;
                    int n = s != null ? 2 : 1;
                    if (s == null) {
                        s = UZBEK.get(w.substring(k, k + 1));
                    }
                    if (s != null) {
                        ph.add(s);
                        if ("aeiouɒ".contains(s)) {
                            stressed = ph.size() - 1;
                        }
                    }
                    k += n;
                }
                if (!ph.isEmpty()) {
                    int[] levels = new int[ph.size()];
                    if (stressed >= 0) {
                        levels[stressed] = 1;
                    }
                    out.add(new TinyArabic.Piece(ph, levels, false));
                }
            }
            if (!clause[1].isEmpty()) {
                out.add(new TinyArabic.Piece(clause[1].charAt(0)));
            }
        }
        return out;
    }

    // ---- Chinese

    private static final Pattern RUNS = Pattern.compile("[A-Za-z\u00C0-\u024F][A-Za-z\u00C0-\u024F'’\\-]*(?:\\s+[A-Za-z\u00C0-\u024F][A-Za-z\u00C0-\u024F'’\\-]*)*"
            + "|[^A-Za-z\u00C0-\u024F]+");
    private static final Pattern TONED = Pattern.compile("^(.*?)-?(\\d+)$");
    private static final Pattern INITIAL = Pattern.compile("^(zh|ch|sh|[bpmfdtnlgkhjqxrzcs])?(.*)$");
    private static final Map<String, String> AFTER_Y = table("yi=i;yin=in;ying=ing;yu=v;yue=ve;yuan=van;yun=vn;you=iu;yong=iong");
    private static final Map<String, String> AFTER_W = table("wu=u;wei=ui;wen=un;weng=ueng");
    private static final Map<String, String> FULL = table("iu=iou;ui=uei;un=uen");

    /** Latin words by the English sounds a Chinese model has beside its own, the rest by its pinyin. */
    private void chinese(String clause, List<TinyArabic.Piece> out) {
        Matcher m = RUNS.matcher(clause);
        while (m.find()) {
            String run = m.group().trim();
            if (!anyLetter(run)) {
                continue;
            }
            char c = run.charAt(0);
            boolean latin = c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '\u00C0' && c <= '\u024F';
            if (latin && symbols.english != null) {
                for (List<Object[]> w : ipaUnits(read(espeak, run, false))) {
                    List<Object[]> said = new ArrayList<>();
                    for (Object[] u : w) {
                        List<String> xs = symbols.english.say((String) u[0]);
                        for (int j = 0; j < xs.size(); j++) {
                            said.add(new Object[]{"en/" + xs.get(j), j == 0 ? u[1] : 0});
                        }
                    }
                    if (!said.isEmpty()) {
                        out.add(piece(said, true));
                    }
                }
            } else {
                for (List<Object[]> w : syllables(read(espeak, run, true))) {
                    List<Object[]> said = chineseWord(w);
                    if (!said.isEmpty()) {
                        out.add(piece(said, true));
                    }
                }
            }
        }
    }

    /** eSpeak's own names of a Chinese text's sounds ("X_@214_n_X_'Au214__|") -> {syllable, tone}, a list a word. */
    private List<List<Object[]>> syllables(String names) {
        List<List<Object[]>> words = new ArrayList<>();
        for (String w : RegexCache.of("\\s+").split(names.replace('|', ' '))) {
            List<String> units = new ArrayList<>();
            for (String x : RegexCache.of("[',%=]").matcher(w).replaceAll("").split("_")) {
                if (!x.isEmpty()) {
                    units.add(x);
                }
            }
            List<Object[]> out = new ArrayList<>();
            StringBuilder onset = new StringBuilder();
            for (int k = 0; k < units.size(); k++) {
                Matcher m = TONED.matcher(units.get(k));
                if (!m.find()) {
                    onset.append(units.get(k)).append('_');
                    continue;
                }
                String key = onset + m.group(1) + "#";
                String t = m.group(2);
                int tone = t.equals("55") ? 1 : t.equals("35") ? 2 : t.equals("214") ? 3 : t.equals("51") ? 4 : 5;
                onset.setLength(0);
                String coda = k + 1 < units.size() ? units.get(k + 1) : "";
                if (!coda.equals("n") && !coda.equals("N")) {
                    coda = "";
                }
                if (coda.equals("n") && k + 2 < units.size() && Character.isDigit(units.get(k + 2).charAt(units.get(k + 2).length() - 1))
                        && pinyin.containsKey(key)) {
                    coda = "";                              // the n opens the next syllable
                }
                String syllable = coda.isEmpty() ? null : pinyin.get(key + "_" + coda);
                if (syllable != null) {
                    k++;
                } else {
                    syllable = pinyin.get(key);
                }
                if (syllable != null) {
                    out.add(new Object[]{syllable, tone});
                }
            }
            if (!out.isEmpty()) {
                words.add(out);
            }
        }
        return words;
    }

    /** A word's syllables as this model writes pinyin: an initial, then a final with its tone in its name (a1) or beside it. */
    private List<Object[]> chineseWord(List<Object[]> syllables) {
        boolean toned = symbols.has("a1") || symbols.has("zh/a1");
        String pre = symbols.has("zh/a1") ? "zh/" : "";
        List<Object[]> out = new ArrayList<>();
        for (Object[] y : syllables) {
            String s = ((String) y[0]).replace('ü', 'v');
            int tone = (Integer) y[1];
            String initial = "";
            String last;
            if (s.charAt(0) == 'y') {
                last = AFTER_Y.containsKey(s) ? AFTER_Y.get(s) : "i" + s.substring(1);
            } else if (s.charAt(0) == 'w') {
                last = AFTER_W.containsKey(s) ? AFTER_W.get(s) : "u" + s.substring(1);
            } else {
                Matcher m = INITIAL.matcher(s);
                m.find();
                initial = m.group(1) == null ? "" : m.group(1);
                last = m.group(2);
            }
            if ((initial.equals("j") || initial.equals("q") || initial.equals("x")) && last.startsWith("u")) {
                last = "v" + last.substring(1);
            }
            if (!initial.isEmpty() && symbols.has(pre + initial)) {
                out.add(new Object[]{pre + initial, toned ? 0 : tone});
            }
            if (toned) {
                if (symbols.has(pre + last + tone)) {
                    out.add(new Object[]{pre + last + tone, 0});
                }
            } else {
                String full = (FULL.containsKey(last) ? FULL.get(last) : last).replace('v', 'ü');
                if (symbols.has(full)) {
                    out.add(new Object[]{full, tone});
                }
            }
        }
        return out;
    }
}
