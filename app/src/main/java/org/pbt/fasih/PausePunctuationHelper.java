package org.pbt.fasih;

import android.content.Context;
import android.preference.PreferenceManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Splits text into speakable chunks at punctuation and line breaks and plans
 * the pause after each chunk, so long text is read with natural phrasing
 * instead of one breath.
 *
 * <p>{@link #prepareAndRegister} stores the pauses per player in a session;
 * chunks that must not get a pausal ending, or whose emoji should go to the
 * secondary voice, are remembered by string identity.</p>
 */
public final class PausePunctuationHelper {
    public static final int PAUSE_EMOJI_MS = 130;
    public static final int PAUSE_MEDIUM_MS = 300;
    public static final int PAUSE_PARAGRAPH_MS = 720;

    /** Longest stretch searched for the closing bracket or quote. */
    private static final int MAX_BRACKET_SCAN = 280;
    /** How far around an emoji to look for Latin-only context. */
    private static final int CONTEXT_SCAN = 40;
    private static final int MAX_TRACKED_CHUNKS = 512;

    /** URLs and e-mail addresses are never split. */
    private static final Pattern PAT_PROTECTED = Pattern.compile(
            "(?:https?://|ftp://|www\\.)[^\\s<>()\\[\\]{}\"«»]+"
                    // an address starts where its run of letters starts (and the run is not given back): the same
                    // matches, but a long run of digits is no longer tried again from each of its characters
                    + "|(?<![A-Za-z0-9._%+\\-])[A-Za-z0-9._%+\\-]++@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}");
    /** Fasih 3.1: what the English front end reads as one thing: "July 4, 2024", "5 p.m. tomorrow", "Dr. Smith", "No. 5". */
    private static final Pattern PAT_KEPT = Pattern.compile("\\b(?:January|February|March|April|May|June|July|August|September|October|November|December|Jan|Feb|Mar|Apr|Jun|Jul|Aug|Sept?|Oct|Nov|Dec)"
                    + "\\.?\\s\\d{1,2}(?:st|nd|rd|th)?,(?=\\s(?:1[1-9]|20)\\d\\d(?!\\d))"
                    + "|(?<=\\d\\s?)[AaPp]\\.\\s?[Mm]\\.(?=\\s+[a-z])"
                    + "|\\bMM?\\.(?=\\s+(?:[A-Z][a-z]|l[ea]\\b|l'))"
                    + "|\\b(?:Dr|Prof|Mr|Mrs|Ms|(?<![A-Z][a-z]{0,15}\\s)St)\\.(?=\\s+[A-Z])|\\b(?:St|Ave|Rd|Blvd)\\.(?=\\s+[a-z])|\\b(?:[Vv]s|[Aa]pprox)\\.(?=\\s+[A-Za-z0-9])"
                    + "|\\b(?:[Nn]o|Fig|Vol|pp?|ca)\\.(?=\\s?\\d)|\\b(?:e\\.g|i\\.e)\\.(?=\\s+[A-Za-z0-9])");

    private static final Object LOCK = new Object();
    private static final Map<Object, PauseSession> SESSIONS = new WeakHashMap<>();
    /** Chunks that must keep their final vowel (identity keys). */
    private static final Map<String, Boolean> NO_SUKUN_CHUNKS = new IdentityHashMap<>();
    /** Chunks whose emoji are read by the secondary voice (identity keys). */
    private static final Map<String, Boolean> PREFER_SECONDARY_EMOJI = new IdentityHashMap<>();
    private static final ThreadLocal<Integer> SUPPRESS_SUKUN_DEPTH = new ThreadLocal<Integer>() {
        @Override
        protected Integer initialValue() {
            return 0;
        }
    };

    public static final class ChunkPlan {
        public final String text;
        public int pauseAfterMs;
        public final boolean suppressPausalEnding;
        public final boolean preferSecondaryEmoji;

        public ChunkPlan(String text, int pauseAfterMs, boolean suppressPausalEnding, boolean preferSecondaryEmoji) {
            this.text = text;
            this.pauseAfterMs = pauseAfterMs;
            this.suppressPausalEnding = suppressPausalEnding;
            this.preferSecondaryEmoji = preferSecondaryEmoji;
        }
    }

    private static final class PauseSession {
        final int[] pausesMs;

        PauseSession(int[] pausesMs) {
            this.pausesMs = pausesMs;
        }
    }

    private PausePunctuationHelper() {
    }

    /** The word that stands for the rest of a text that goes on in another request. */
    private static final String THE_REST = "\u0643\u0644\u0645\u0629";

    /** The plan of a text that goes on after its end: its last chunk has the pause that comes before the next one. */
    private static List<ChunkPlan> planOpen(String text, boolean readEmojis) {
        List<ChunkPlan> plans = new ArrayList<>(planSegments(text + " " + THE_REST, readEmojis));
        int last = plans.size() - 1;
        if (last < 1 || !THE_REST.equals(plans.get(last).text)) {
            return planSegments(text, readEmojis);          // cut where there is no pause
        }
        plans.remove(last);
        return plans;
    }

    /**
     * Plans the chunks of {@code text}, registers their pauses for
     * {@code player} and returns the chunk strings in reading order.
     */
    public static ArrayList<String> prepareAndRegister(Object player, String text, Context context) {
        boolean readEmojis = true;
        if (context != null) {
            EmojiPipelineHelper.setAppContext(context);
            try {
                readEmojis = PreferenceManager.getDefaultSharedPreferences(context).getBoolean("read_emojis", true);
            } catch (Throwable t) {
                readEmojis = true;
            }
        }
        text = AddonNumbers.abbreviationsFirst(text);
        double rate = BilingualHelper.lastSpokenRate;
        List<ChunkPlan> plans = LongTextSafetyHelper.splitOverlongChunks(ConvertSettings.goesOn()
                ? planOpen(text, readEmojis) : planSegments(text, readEmojis));
        ArrayList<String> chunks = new ArrayList<>(plans.size());
        int[] pauses = new int[plans.size()];
        synchronized (LOCK) {
            if (NO_SUKUN_CHUNKS.size() > MAX_TRACKED_CHUNKS) {
                NO_SUKUN_CHUNKS.clear();
            }
            if (PREFER_SECONDARY_EMOJI.size() > MAX_TRACKED_CHUNKS) {
                PREFER_SECONDARY_EMOJI.clear();
            }
            for (int i = 0; i < plans.size(); i++) {
                ChunkPlan plan = plans.get(i);
                // A fresh String instance: the maps below are keyed by identity.
                String chunk = new String(plan.text);
                chunks.add(chunk);
                LongTextSafetyHelper.transferPlanContextToChunkString(plan, chunk);
                pauses[i] = scalePauseMs(plan.pauseAfterMs, rate);
                if (plan.suppressPausalEnding) {
                    NO_SUKUN_CHUNKS.put(chunk, Boolean.TRUE);
                }
                if (plan.preferSecondaryEmoji) {
                    PREFER_SECONDARY_EMOJI.put(chunk, Boolean.TRUE);
                }
            }
            if (player != null) {
                SESSIONS.put(player, new PauseSession(pauses));
            }
        }
        return chunks;
    }

    public static int getPauseAfterChunk(Object player, int index) {
        if (player == null || index < 0) {
            return 0;
        }
        synchronized (LOCK) {
            PauseSession session = SESSIONS.get(player);
            if (session == null || index >= session.pausesMs.length) {
                return 0;
            }
            return session.pausesMs[index];
        }
    }

    public static void clearSession(Object player) {
        if (player == null) {
            return;
        }
        synchronized (LOCK) {
            SESSIONS.remove(player);
        }
    }

    /**
     * Pauses shrink at faster speech rates (rate^0.72), down to 45/60 ms, and grow
     * a little at slower ones (at most ×1.3). At normal speed a pause is exactly as
     * long as the person chose, however short or long.
     */
    public static int scalePauseMs(int pauseMs, double rate) {
        if (pauseMs <= 0) {
            return 0;
        }
        if (Double.isNaN(rate) || Double.isInfinite(rate) || rate <= 0.0) {
            rate = 1.0;
        }
        double scaled;
        if (rate >= 1.0) {
            scaled = pauseMs / Math.pow(rate, 0.72);
        } else {
            scaled = pauseMs * Math.min(1.3, 1.0 / Math.pow(Math.max(0.5, rate), 0.45));
        }
        int rounded = (int) Math.round(scaled);
        int floor = pauseMs <= PAUSE_EMOJI_MS ? 45 : 60;
        return Math.max(Math.min(floor, pauseMs), rounded);
    }

    public static boolean shouldPreferSecondaryEmoji(String chunk) {
        if (chunk == null) {
            return false;
        }
        synchronized (LOCK) {
            return Boolean.TRUE.equals(PREFER_SECONDARY_EMOJI.get(chunk));
        }
    }

    // Pausal-ending suppression while a chunk is processed

    /**
     * Marks the start of processing {@code chunk}.
     *
     * @return the value to pass to {@link #exitChunk(boolean)}
     */
    public static boolean enterChunkTracked(String chunk) {
        boolean suppress = false;
        if (chunk != null) {
            LongTextSafetyHelper.enterChunkContext(chunk);
            synchronized (LOCK) {
                if (NO_SUKUN_CHUNKS.remove(chunk) != null) {
                    suppress = true;
                }
            }
        }
        if (suppress) {
            SUPPRESS_SUKUN_DEPTH.set(SUPPRESS_SUKUN_DEPTH.get() + 1);
        }
        return suppress;
    }

    public static void exitChunk(boolean suppressed) {
        LongTextSafetyHelper.exitChunkContext();
        if (!suppressed) {
            return;
        }
        int depth = SUPPRESS_SUKUN_DEPTH.get();
        SUPPRESS_SUKUN_DEPTH.set(depth <= 1 ? 0 : depth - 1);
    }

    public static boolean isSuppressSukunActive() {
        Integer depth = SUPPRESS_SUKUN_DEPTH.get();
        return depth != null && depth > 0;
    }

    /** A Qur'anic pause mark (ۖ ۗ ۘ ۙ ۚ ۛ ۜ) or Mushaf sign (۞ ۩) written on its own, after a space or at the start. */
    private static final java.util.regex.Pattern QURAN_MARK = java.util.regex.Pattern.compile(
            "(^|[ \\t\u00A0]+)([\u06D6-\u06DC\u06DE\u06E9])(?=$|[\\s\u060C,.\u061B;:!?\u061F)\\]\u00BB\uFD3E\uFD3F])",
            java.util.regex.Pattern.MULTILINE);

    /** The end-of-verse sign with its number, and the blanks and closing bracket about it. */
    private static final java.util.regex.Pattern VERSE_NUMBER = java.util.regex.Pattern.compile(
            "[ \\t\u00A0]*\u06DD[ \\t\u00A0]*([0-9\u0660-\u0669\u06F0-\u06F9]{1,3})(?![0-9\u0660-\u0669\u06F0-\u06F9])");

    /** The same marks attached to the end of a word ("رَبِّهِمْۖ"). */
    private static final java.util.regex.Pattern QURAN_ATTACHED_MARK = java.util.regex.Pattern.compile(
            "(?<=[\u0621-\u064A\u064B-\u065F\u0670\u06D6-\u06DC\u06DF-\u06E8\u06EA-\u06ED\u08F0-\u08F2])([\u06D6-\u06DC\u06DE\u06E9])"
                    + "(?=$|[\\s\u06D6-\u06DC\u060C,.\u061B;:!?\u061F)\\]\u00BB\uFD3E\uFD3F])", java.util.regex.Pattern.MULTILINE);

    /**
     * Fasih Android: Qur'anic marks written on their own follow the "Qur'anic marks" rules, all off by default
     * (otherwise they would be named as lone characters): a pause mark is left out, or named; with
     * "pause at the pause marks" ۗ and ۚ pause like a comma, ۘ and ۜ always, ۖ (better go on), ۙ (no stop) and ۛ never; ۞ and ۩ are
     * left out unless they are to be read. A mark attached to its word keeps the Uthmani reading (a pause at ۘ, and at ۗ ۚ with "pause at the pause marks")
     * unless "treat attached marks like separate ones" is on; a mark asked for alone (letter by letter) is still named.
     */
    /**
     * The Qur'an's signs that are to be named (pause signs, the quarter of a hizb, the prostration), as the user chose;
     * null when none is. {@link AddonText#uthmani} keeps them: it wrote the text of a verse without them.
     */
    static java.util.regex.Matcher quranNamed(String text) {
        boolean names = PronunciationRules.on(PronunciationRules.QURAN_PAUSE_NAMES);
        boolean mushaf = PronunciationRules.on(PronunciationRules.QURAN_MUSHAF);
        if (!names && !mushaf) {
            return null;
        }
        // in a mushaf of Warsh ۖ is another sign, that of its own stops: it has not the name صلى
        String signs = (names ? QuranPrep.isWarsh(text) ? "\u06D7-\u06DC" : "\u06D6-\u06DC" : "") + (mushaf ? "\u06DE\u06E9" : "");
        return RegexCache.of("(?m)" + (PronunciationRules.on(PronunciationRules.QURAN_ATTACHED)
                ? "(?<=^|[ \\t\u00A0\u0621-\u064A\u064B-\u065F\u0670\u06D6-\u06DC\u06DF-\u06E8\u06EA-\u06ED\u08F0-\u08F2])" : "(?<=^|[ \\t\u00A0])")
                + "([" + signs + "])(?=$|[\\s\u06D6-\u06DC\u060C,.\u061B;:!?\u061F)\\]\u00BB\uFD3E\uFD3F])").matcher(text);
    }

    /** A sign that is to be named, between two pauses: its name is not joined to the words of the verse (وأطعنَ ٱلوقف). */
    static String quranName(char sign) {
        return "\u060C " + sign + "\u060C";
    }

    static String quranMarks(String text) {
        if (text.indexOf('\u06DD') >= 0) {
            // the number of a verse stands on its own; beside the next word it was taken for a count of it
            // («الكوثر ۝١ فصلّ» was read «فصل واحد»)
            text = VERSE_NUMBER.matcher(text).replaceAll("\u060C $1\u060C");
        }
        boolean any = false;
        for (int i = 0; i < text.length() && !any; i++) {
            char c = text.charAt(i);
            any = c >= '\u06D6' && c <= '\u06DC' || c == '\u06DE' || c == '\u06E9';
        }
        if (!any) {
            return text;
        }
        if (PronunciationRules.on(PronunciationRules.QURAN_ATTACHED)) {
            // a mark attached to the end of its word is treated like one written after a space
            text = QURAN_ATTACHED_MARK.matcher(text).replaceAll(" $1");
        }
        java.util.regex.Matcher m = QURAN_MARK.matcher(text);
        if (!m.find()) {
            return text;
        }
        boolean names = PronunciationRules.on(PronunciationRules.QURAN_PAUSE_NAMES);
        boolean pause = PronunciationRules.on(PronunciationRules.QURAN_PAUSE);
        boolean mushaf = PronunciationRules.on(PronunciationRules.QURAN_MUSHAF);
        StringBuffer sb = new StringBuffer(text.length());
        do {
            char mark = m.group(2).charAt(0);
            String out;
            if (mark == '\u06DE' || mark == '\u06E9') {
                out = mushaf ? m.group() : m.group(1).isEmpty() ? "" : " ";
            } else {
                // always at م and the saktah; at قلى and ج when chosen; never at صلى لا ∴ (as QuranPrep.stops)
                boolean stop = mark == '\u06D8' || mark == '\u06DC' || pause && (mark == '\u06D7' || mark == '\u06DA');
                String comma = stop ? "\u060C" : "";
                out = names ? quranName(mark) : comma.isEmpty() ? (m.group(1).isEmpty() ? "" : " ") : comma;
            }
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(out));
        } while (m.find());
        m.appendTail(sb);
        return names ? oneComma(sb.toString()) : sb.toString();
    }

    /** Two signs side by side (ۜۗ): one comma between their names. */
    static String oneComma(String text) {
        return RegexCache.of("\u060C(?:[ \\t]*\u060C)+").matcher(text).replaceAll("\u060C");
    }

    /** The visible end of a masked card or account number: "****1234", "xxxx 5678", "•••• 4321". */
    private static final java.util.regex.Pattern MASKED = java.util.regex.Pattern.compile(
            "(?<![\\p{L}\\d])((?:\\*{3,}|[\u2022\u25CF]{3,}|[xX]{4,})[ \\-]?)(\\d{2,6})(?![\\d.,:/]\\d|\\d)");

    /**
     * Fasih Android: the digits after a mask are read one by one, not as one number (the stars would otherwise act as
     * a separator); the mask itself stays as it is.
     */
    static String maskedDigits(String text) {
        if (text.indexOf('*') < 0 && text.indexOf('x') < 0 && text.indexOf('X') < 0
                && text.indexOf('\u2022') < 0 && text.indexOf('\u25CF') < 0) {
            return text;
        }
        java.util.regex.Matcher m = MASKED.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuffer sb = new StringBuffer(text.length() + 16);
        do {
            StringBuilder spaced = new StringBuilder();
            for (char c : m.group(2).toCharArray()) {
                spaced.append(spaced.length() > 0 ? " " : "").append(c);
            }
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(m.group(1) + " " + spaced));
        } while (m.find());
        m.appendTail(sb);
        return sb.toString();
    }

    /** A list letter at the start of a line, then ")" or "-" and a space: "أ) النص", "ب- النص". */
    private static final java.util.regex.Pattern LIST_LABEL = java.util.regex.Pattern.compile(
            "(?m)^([ \\t]*)([\u0623\u0628\u062C\u062F\u0647\u0648\u0632\u062D\u0637\u064A])[)\\-](?=[ \\t]+[\\p{L}\\d])");

    /**
     * With "read list letters" on, a list letter is read by its name before the text is split ("ألف، النص"), so
     * the bracket does not leave it alone to be named as a lone character ("همزة على الألف").
     */
    static String listLabels(String text) {
        if (text.indexOf(')') < 0 && text.indexOf('-') < 0 || !PronunciationRules.on(PronunciationRules.LIST_LETTERS)) {
            return text;
        }
        java.util.regex.Matcher m = LIST_LABEL.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuffer sb = new StringBuffer(text.length() + 16);
        do {
            String name = AddonNumbers.listLetterName(m.group(2));
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(
                    name != null ? m.group(1) + name + "\u060C" : m.group()));
        } while (m.find());
        m.appendTail(sb);
        return sb.toString();
    }

    public static List<ChunkPlan> planSegments(String text, boolean splitEmoji) {
        if (text == null) {
            return Collections.emptyList();
        }
        String s = KeyboardDiacriticHelper.expandStandaloneMarksInContext(
                quranMarks(maskedDigits(listLabels(text.replace("\r\n", "\n").replace('\r', '\n')))));
        if (s.trim().isEmpty()) {
            return Collections.emptyList();
        }
        List<int[]> protectedSpans = findProtectedSpans(s);
        List<ChunkPlan> plans = new ArrayList<>();
        StringBuilder buf = new StringBuilder();
        int len = s.length();
        boolean inQuote = false;
        int i = 0;
        while (i < len) {
            int protectedEnd = findProtectedSpanEnd(protectedSpans, i);
            if (protectedEnd > i) {
                buf.append(s, i, protectedEnd);
                i = protectedEnd;
                continue;
            }
            char c = s.charAt(i);

            if (c == '\n') {
                int[] cluster = consumeBoundaryCluster(s, i, PronunciationRules.pauseMs(PronunciationRules.NEWLINE), true);
                String mode = PronunciationRules.pauseMode(PronunciationRules.NEWLINE);
                if (PronunciationRules.MODE_CONNECT.equals(mode) && isSingleLineBreak(s, i, cluster[0])) {
                    // The user joins lines: the line goes on as if there were a space.
                    buf.append(' ');
                    i++;
                    continue;
                }
                flushBuffer(plans, buf, cluster[1], PronunciationRules.MODE_KEEP.equals(mode), false);
                i = cluster[0];
                continue;
            }

            // Divider line (-----, *****, ...).
            int dividerEnd = checkDividerRunEnd(s, i, len);
            if (dividerEnd > i) {
                int pause = (i > 0 && s.charAt(i - 1) == '\n') ? PAUSE_PARAGRAPH_MS : PAUSE_MEDIUM_MS;
                int[] cluster = consumeBoundaryCluster(s, dividerEnd, pause, true);
                flushBuffer(plans, buf, cluster[1], false, false);
                i = cluster[0];
                continue;
            }

            // Emoji run: becomes its own chunk.
            if (splitEmoji) {
                int emojiEnd = EmojiPipelineHelper.findEmojiRunEnd(s, i);
                if (emojiEnd > i) {
                    if (isSpeakableChunk(buf.toString())) {
                        flushBuffer(plans, buf, PAUSE_EMOJI_MS, true, false);
                    } else {
                        buf.setLength(0);
                    }
                    String emoji = s.substring(i, emojiEnd);
                    boolean latinContext = hasLatinOnlyContext(s, i, emojiEnd);
                    int j = emojiEnd;
                    while (j < len && isHorizontalSpace(s.charAt(j))) {
                        j++;
                    }
                    int pause;
                    if (j < len) {
                        pause = PAUSE_EMOJI_MS;
                        i = j;
                        int[] cluster = consumeBoundaryCluster(s, j, 0, true);
                        if (cluster[0] > j && cluster[1] > 0) {
                            pause = Math.max(PAUSE_EMOJI_MS, cluster[1]);
                            i = cluster[0];
                        }
                    } else {
                        i = len;
                        pause = 0;
                    }
                    plans.add(new ChunkPlan(emoji, pause, false, latinContext));
                    continue;
                }
            }

            int ellipsisEnd = checkEllipsisEnd(s, i, len);
            if (ellipsisEnd > i) {
                String mode = PronunciationRules.pauseMode(PronunciationRules.ELLIPSIS);
                if (PronunciationRules.MODE_CONNECT.equals(mode)) {
                    buf.append(' ');
                    i = ellipsisEnd;
                    continue;
                }
                int[] cluster = consumeBoundaryCluster(s, ellipsisEnd,
                        PronunciationRules.pauseMs(PronunciationRules.ELLIPSIS), true);
                flushBuffer(plans, buf, cluster[1], PronunciationRules.MODE_KEEP.equals(mode), false);
                i = cluster[0];
                continue;
            }

            // Sentence end: . ! ? ؟ ۔
            if (c == '.' || c == '!' || c == '?' || c == '؟' || c == '۔') {
                char prev = i > 0 ? s.charAt(i - 1) : 0;
                int next = i + 1;
                char after = next < len ? s.charAt(next) : 0;
                boolean decimalPoint = c == '.' && isAnyDigit(after)
                        && (isAnyDigit(prev) || prev == 0 || Character.isWhitespace(prev) || "$\u00A3\u20AC(+-".indexOf(prev) >= 0);   // .5
                boolean latinAbbrev = c == '.' && isAsciiLetter(prev) && isAsciiLetter(after);
                // A dot between Arabic letters right after a one-letter word (e.g. "د.محمد").
                boolean arabicAbbrev = c == '.' && i >= 1 && isArabicLetter(prev) && isArabicLetter(after)
                        && (i == 1 || !isArabicLetter(s.charAt(i - 2)));
                // A one-letter title before a name ("د. محمد", "م. علي"): the add-on reads it as a word.
                boolean titleAbbrev = false;
                if (c == '.' && !arabicAbbrev && (prev == 'د' || prev == 'م' || prev == 'أ' || prev == 'ت' || prev == 'ش')
                        && (i == 1 || !isArabicLetter(s.charAt(i - 2)))) {
                    int j = next;
                    while (j < len && isHorizontalSpace(s.charAt(j))) {
                        j++;
                    }
                    titleAbbrev = j > next && j < len && isArabicLetter(s.charAt(j));
                }
                if (decimalPoint || latinAbbrev || arabicAbbrev || titleAbbrev) {
                    buf.append(c);
                    i = next;
                    continue;
                }
                boolean listItem = c == '.' && isAnyDigit(prev) && !isAnyDigit(after) && isOnlyDigits(buf.toString());
                if (listItem && latinListItem(buf, s, next)) {
                    // "1. Open file": the number stays with its English item, for the English voice
                    buf.append(c);
                    i = next;
                    continue;
                }
                String mark = c == '!' ? PronunciationRules.EXCLAMATION
                        : (c == '?' || c == '؟') ? PronunciationRules.QUESTION : PronunciationRules.PERIOD;
                String mode = listItem ? PronunciationRules.MODE_STOP : PronunciationRules.pauseMode(mark);
                if (PronunciationRules.MODE_CONNECT.equals(mode)) {
                    // Read on without stopping: the mark is left out so the voice does not stop either.
                    buf.append(' ');
                    i = next;
                    continue;
                }
                buf.append(c == '۔' ? '.' : c);
                int[] cluster = consumeBoundaryCluster(s, next, listItem
                        ? PronunciationRules.pauseMs(PronunciationRules.LIST) : PronunciationRules.pauseMs(mark), true);
                flushBuffer(plans, buf, cluster[1], PronunciationRules.MODE_KEEP.equals(mode), false);
                i = cluster[0];
                continue;
            }

            // Semicolon / colon (but not a time like 10:30).
            if (c == '؛' || c == ';' || c == ':') {
                char prev = i > 0 ? s.charAt(i - 1) : 0;
                i++;
                char after = i < len ? s.charAt(i) : 0;
                if (c != ':' || !isAnyDigit(prev) || !isAnyDigit(after)) {
                    String mark = c == ':' ? PronunciationRules.COLON : PronunciationRules.SEMICOLON;
                    String mode = PronunciationRules.pauseMode(mark);
                    if (PronunciationRules.MODE_CONNECT.equals(mode)) {
                        buf.append(' ');
                        continue;
                    }
                    buf.append(c);
                    int[] cluster = consumeBoundaryCluster(s, i, PronunciationRules.pauseMs(mark), true);
                    flushBuffer(plans, buf, cluster[1], PronunciationRules.MODE_KEEP.equals(mode), false);
                    i = cluster[0];
                } else {
                    buf.append(c);
                }
                continue;
            }

            // Comma (but not a thousands separator like 1,000).
            if (c == '،' || c == ',') {
                char prev = i > 0 ? s.charAt(i - 1) : 0;
                i++;
                char after = i < len ? s.charAt(i) : 0;
                if (!isAnyDigit(prev) || !isAnyDigit(after)) {
                    String mode = PronunciationRules.pauseMode(PronunciationRules.COMMA);
                    if (PronunciationRules.MODE_CONNECT.equals(mode)) {
                        buf.append(' ');
                        continue;
                    }
                    buf.append(c);
                    int[] cluster = consumeBoundaryCluster(s, i, PronunciationRules.pauseMs(PronunciationRules.COMMA), true);
                    flushBuffer(plans, buf, cluster[1], PronunciationRules.MODE_KEEP.equals(mode), false);
                    i = cluster[0];
                } else {
                    buf.append(c);
                }
                continue;
            }

            // Dashes: — always pauses, – and - only when they are not a numeric range.
            if (c == '—' || c == '–' || c == '-') {
                char prev = i > 0 ? s.charAt(i - 1) : ' ';
                int next = i + 1;
                char after = next < len ? s.charAt(next) : ' ';
                boolean numericRange = isAnyDigit(prev) && isAnyDigit(after);
                if (!numericRange && c == '-') {
                    int left = i - 1;
                    while (left >= 0 && isHorizontalSpace(s.charAt(left))) {
                        left--;
                    }
                    int right = next;
                    while (right < len && isHorizontalSpace(s.charAt(right))) {
                        right++;
                    }
                    if (left >= 0 && right < len && isAnyDigit(s.charAt(left)) && isAnyDigit(s.charAt(right))) {
                        numericRange = true;
                    }
                }
                boolean pauses = c == '—'
                        || (c == '–' && !numericRange)
                        || (c == '-' && !numericRange
                            && (Character.isWhitespace(prev) || prev == 0)
                            && (Character.isWhitespace(after) || after == 0));
                String dashMode = pauses ? PronunciationRules.pauseMode(PronunciationRules.DASH) : null;
                if (pauses && PronunciationRules.MODE_CONNECT.equals(dashMode)) {
                    buf.append(' ');
                    i = next;
                    continue;
                }
                if (pauses) {
                    int[] cluster = consumeBoundaryCluster(s, next, PronunciationRules.pauseMs(PronunciationRules.DASH), true);
                    if (isSpeakableChunk(buf.toString())) {
                        flushBuffer(plans, buf, cluster[1], PronunciationRules.MODE_KEEP.equals(dashMode), false);
                    } else {
                        buf.setLength(0);
                    }
                    i = cluster[0];
                    continue;
                }
            }

            // Opening quote or bracket.
            if (isOpenQuoteOrBracket(c, s, i, inQuote)) {
                String bracketMode = PronunciationRules.pauseMode(PronunciationRules.BRACKET);
                int prefixAt = prefixBefore(s, buf, i);
                if (PronunciationRules.MODE_CONNECT.equals(bracketMode)) {
                    inQuote |= c == '"';
                    if (prefixAt >= 0) {
                        i = joinPrefix(s, buf, prefixAt, i + 1);
                        continue;
                    }
                    buf.append(' ');                 // read on: the brackets are not said and make no pause
                    i++;
                    continue;
                }
                int close = findClosingBracketOrQuote(s, i, c);
                if (prefixAt >= 0 && shouldSplitBracket(s, i, c, close, splitEmoji)) {
                    // «محمد و(علي)»: the prefix goes with the word in the brackets; by itself it was said as a letter's name
                    String prefix = buf.substring(prefixAt);
                    buf.setLength(prefixAt);
                    if (isSpeakableChunk(buf.toString())) {
                        flushBuffer(plans, buf, PronunciationRules.pauseMs(PronunciationRules.BRACKET),
                                PronunciationRules.MODE_KEEP.equals(bracketMode), false);
                    } else {
                        buf.setLength(0);
                    }
                    buf.append(prefix);
                    inQuote |= c == '"';
                    i = joinPrefix(s, buf, 0, i + 1);
                    continue;
                }
                if (shouldSplitBracket(s, i, c, close, splitEmoji)) {
                    if (c == '"') {
                        inQuote = true;
                    }
                    if (isSpeakableChunk(buf.toString())) {
                        flushBuffer(plans, buf, PronunciationRules.pauseMs(PronunciationRules.BRACKET),
                                PronunciationRules.MODE_KEEP.equals(bracketMode), false);
                    } else {
                        buf.setLength(0);
                    }
                    i++;
                    while (i < len && isHorizontalSpace(s.charAt(i))) {
                        i++;
                    }
                } else if (close > i) {
                    // Short bracketed text: read it inline without the brackets.
                    String inner = s.substring(i + 1, close).trim();
                    if (!inner.isEmpty()) {
                        if (buf.length() > 0 && !Character.isWhitespace(buf.charAt(buf.length() - 1))) {
                            buf.append(' ');
                        }
                        buf.append(inner);
                        if (isOnlyDigits(inner) && followedByDigit(s, close + 1)) {
                            buf.append('،');            // "(5) 1990": the item's number does not count the thousand after it
                        }
                    }
                    i = close + 1;
                } else {
                    i++;
                }
                continue;
            }

            // Closing quote or bracket.
            if (c == ')' && latinListItem(buf, s, i + 1)) {
                buf.append(c);           // "2) Save": the number stays with its English item
                i++;
                continue;
            }
            if (isClosingBracketOrQuote(c, inQuote)) {
                if (c == '"') {
                    inQuote = false;
                }
                String bracketMode = PronunciationRules.pauseMode(PronunciationRules.BRACKET);
                if (PronunciationRules.MODE_CONNECT.equals(bracketMode)) {
                    if (i + 1 < len && Character.isLetterOrDigit(s.charAt(i + 1))) {
                        buf.append(' ');
                    }
                    i++;
                    continue;
                }
                int j = i + 1;
                while (j < len && isHorizontalSpace(s.charAt(j))) {
                    j++;
                }
                char mark = findFirstSentenceMarkInCluster(s, j);
                if (mark != 0) {
                    buf.append(mark);
                }
                if (j < len && s.charAt(j) == '\n') {
                    int[] cluster = consumeBoundaryCluster(s, j, PronunciationRules.pauseMs(PronunciationRules.NEWLINE), true);
                    flushBuffer(plans, buf, cluster[1], false, false);
                    i = cluster[0];
                } else {
                    int[] cluster = consumeBoundaryCluster(s, j, PronunciationRules.pauseMs(PronunciationRules.BRACKET), true);
                    if (cluster[0] < len && isSpeakableChunk(buf.toString())) {
                        flushBuffer(plans, buf, cluster[1], PronunciationRules.MODE_KEEP.equals(bracketMode) && mark == 0, false);
                        i = cluster[0];
                    } else if (cluster[0] >= len) {
                        i = len;
                    } else {
                        i = cluster[0];
                    }
                }
                continue;
            }

            buf.append(c);
            i++;
        }
        if (buf.length() > 0) {
            flushBuffer(plans, buf, 0, false, false);
        }

        // Drop chunks with nothing to say, keeping the longest pause they carried.
        List<ChunkPlan> result = new ArrayList<>(plans.size());
        for (int k = 0; k < plans.size(); k++) {
            ChunkPlan plan = plans.get(k);
            if (isSpeakableChunk(plan.text)) {
                result.add(plan);
            } else if (!result.isEmpty() && plan.pauseAfterMs > 0) {
                ChunkPlan last = result.get(result.size() - 1);
                if (plan.pauseAfterMs > last.pauseAfterMs) {
                    last.pauseAfterMs = plan.pauseAfterMs;
                }
            }
        }
        if (!result.isEmpty()) {
            result.get(result.size() - 1).pauseAfterMs = 0;
        }
        return result;
    }

    /**
     * Skips the run of spaces, line breaks and punctuation that follows a
     * boundary and returns {@code {end, pauseMs}}: the index after the run and
     * the longest pause any mark in it asks for.
     */
    private static int[] consumeBoundaryCluster(String text, int start, int pauseMs, boolean allowNewlines) {
        int len = text.length();
        int pos = start;
        int pause = pauseMs;
        int newlines = 0;
        while (pos < len) {
            char c = text.charAt(pos);
            if (isHorizontalSpace(c)) {
                pos++;
                continue;
            }
            if (c == '\n') {
                if (!allowNewlines) {
                    break;
                }
                newlines++;
                pause = Math.max(pause, newlines < 2 ? PronunciationRules.pauseMs(PronunciationRules.NEWLINE)
                        : PronunciationRules.pauseMs(PronunciationRules.PARAGRAPH));
                pos++;
                continue;
            }
            int dividerEnd = checkDividerRunEnd(text, pos, len);
            if (dividerEnd > pos) {
                pause = Math.max(pause, newlines > 0 ? PAUSE_PARAGRAPH_MS : PAUSE_MEDIUM_MS);
                pos = dividerEnd;
                continue;
            }
            int ellipsisEnd = checkEllipsisEnd(text, pos, len);
            if (ellipsisEnd > pos) {
                pause = Math.max(pause, PronunciationRules.pauseMs(PronunciationRules.ELLIPSIS));
                pos = ellipsisEnd;
                continue;
            }
            if (c == '.' || c == '۔') {
                pause = Math.max(pause, PronunciationRules.pauseMs(PronunciationRules.PERIOD));
            } else if (c == '!') {
                pause = Math.max(pause, PronunciationRules.pauseMs(PronunciationRules.EXCLAMATION));
            } else if (c == '?' || c == '؟') {
                pause = Math.max(pause, PronunciationRules.pauseMs(PronunciationRules.QUESTION));
            } else if (c == '؛' || c == ';') {
                pause = Math.max(pause, PronunciationRules.pauseMs(PronunciationRules.SEMICOLON));
            } else if (c == ':') {
                pause = Math.max(pause, PronunciationRules.pauseMs(PronunciationRules.COLON));
            } else if (c == '،' || c == ',') {
                pause = Math.max(pause, PronunciationRules.pauseMs(PronunciationRules.COMMA));
            } else if (c == ')' || c == ']' || c == '}' || c == '»' || c == '”') {
                pause = Math.max(pause, PronunciationRules.MODE_CONNECT.equals(PronunciationRules.pauseMode(PronunciationRules.BRACKET))
                        ? 0 : PronunciationRules.pauseMs(PronunciationRules.BRACKET));
            } else if (c == '—' || c == '–') {
                pause = Math.max(pause, PAUSE_EMOJI_MS);
            } else if (c == '-') {
                // A hyphen only belongs to the cluster when a space or the end follows it.
                int next = pos + 1;
                if (next < len && !Character.isWhitespace(text.charAt(next))) {
                    break;
                }
                pause = Math.max(pause, PronunciationRules.pauseMs(PronunciationRules.DASH));
                pos = next;
                continue;
            } else {
                break;
            }
            pos++;
        }
        return new int[]{pos, pause};
    }

    private static void flushBuffer(List<ChunkPlan> plans, StringBuilder buf, int pauseMs,
                                    boolean suppressPausalEnding, boolean preferSecondaryEmoji) {
        String text = buf.toString().trim();
        buf.setLength(0);
        if (!text.isEmpty()) {
            plans.add(new ChunkPlan(text, pauseMs, suppressPausalEnding, preferSecondaryEmoji));
        }
    }

    /** True when {@code s[start, end)} holds one line break and nothing but spaces besides. */
    private static boolean isSingleLineBreak(String s, int start, int end) {
        int breaks = 0;
        for (int k = start; k < end && k < s.length(); k++) {
            char ch = s.charAt(k);
            if (ch == '\n') {
                breaks++;
            } else if (!isHorizontalSpace(ch)) {
                return false;
            }
        }
        return breaks == 1;
    }

    private static boolean isSpeakableChunk(String text) {
        if (text == null) {
            return false;
        }
        String trimmed = text.trim();
        return !trimmed.isEmpty() && !EmojiPipelineHelper.isPunctuationOnly(trimmed);
    }

    /** URL and e-mail spans, without trailing punctuation. */
    private static List<int[]> findProtectedSpans(String text) {
        List<int[]> spans = new ArrayList<>();
        Matcher matcher = PAT_PROTECTED.matcher(text);
        while (matcher.find()) {
            int start = matcher.start();
            int end = matcher.end();
            while (end > start && isTrailingPunctuation(text.charAt(end - 1))) {
                end--;
            }
            if (end > start) {
                spans.add(new int[]{start, end});
            }
        }
        if (text.indexOf('.') >= 0 || text.indexOf(',') >= 0) {
            matcher = PAT_KEPT.matcher(text);
            while (matcher.find()) {
                spans.add(new int[]{matcher.start(), matcher.end()});
            }
        }
        return spans;
    }

    private static boolean isTrailingPunctuation(char c) {
        switch (c) {
            case '.': case ',': case '،': case ';': case '؛': case ':':
            case '!': case '?': case '؟': case '…':
            case ')': case ']': case '}': case '"': case '«': case '»':
                return true;
            default:
                return false;
        }
    }

    private static int findProtectedSpanEnd(List<int[]> spans, int pos) {
        for (int i = 0; i < spans.size(); i++) {
            int[] span = spans.get(i);
            if (pos >= span[0] && pos < span[1]) {
                return span[1];
            }
        }
        return -1;
    }

    /**
     * A divider line: four or more dots, three or more slashes, or three or
     * more of the same character from - = * # _ \ &lt; &gt;.
     *
     * @return the end of the run, or -1
     */
    private static int checkDividerRunEnd(String text, int pos, int len) {
        char c = text.charAt(pos);
        int minRun;
        if (c == '.') {
            minRun = 4;
        } else if (c == '/' || isDividerChar(c)) {
            minRun = 3;
        } else {
            return -1;
        }
        int end = pos;
        while (end < len && text.charAt(end) == c) {
            end++;
        }
        return end - pos >= minRun ? end : -1;
    }

    private static boolean isDividerChar(char c) {
        return c == '-' || c == '=' || c == '*' || c == '#' || c == '_' || c == '\\' || c == '<' || c == '>';
    }

    /**
     * "…" (with any dots or further "…" after it) or exactly three dots.
     *
     * @return the end of the ellipsis, or -1
     */
    private static int checkEllipsisEnd(String text, int pos, int len) {
        char c = text.charAt(pos);
        if (c == '…') {
            int end = pos + 1;
            while (end < len && (text.charAt(end) == '…' || text.charAt(end) == '.')) {
                end++;
            }
            return end;
        }
        if (c == '.') {
            int end = pos;
            while (end < len && text.charAt(end) == '.') {
                end++;
            }
            if (end - pos == 3) {
                return end;
            }
        }
        return -1;
    }

    /** The first sentence mark in the cluster at {@code pos} (ignoring spaces), or 0. */
    private static char findFirstSentenceMarkInCluster(String text, int pos) {
        int len = text.length();
        while (pos < len) {
            char c = text.charAt(pos);
            if (isHorizontalSpace(c)) {
                pos++;
                continue;
            }
            switch (c) {
                case '.': case '!': case '?': case '؟':
                case '،': case ',': case '؛': case ';': case ':':
                    return c;
                case '۔':
                    return '.';
                default:
                    return 0;
            }
        }
        return 0;
    }

    private static boolean followedByDigit(String s, int at) {
        int k = at;
        while (k < s.length() && isHorizontalSpace(s.charAt(k))) {
            k++;
        }
        return k > at && k < s.length() && isAnyDigit(s.charAt(k));
    }

    private static final Pattern NAMES_WAW = Pattern.compile("(?:^|[^\u0621-\u064A])(?:\u0627\u0644)?\u062D\u0631\u0641\\s*$");

    /**
     * Where in {@code buf} the prefix و ف ب ل ك starts that belongs to the word in the bracket at {@code at} of
     * {@code s} («الحج» و«الصيام», also with a space after و and ف); -1 when there is none.
     */
    private static int prefixBefore(String s, StringBuilder buf, int at) {
        int k = at - 1;
        while (k >= 0 && isHorizontalSpace(s.charAt(k))) {
            k--;
        }
        boolean apart = k < at - 1;
        if (k >= 0 && s.charAt(k) >= '\u064B' && s.charAt(k) <= '\u0650') {
            k--;                                      // its vowel
        }
        if (k < 0 || (apart ? "\u0648\u0641" : "\u0648\u0641\u0628\u0644\u0643").indexOf(s.charAt(k)) < 0) {
            return -1;
        }
        char before = k > 0 ? s.charAt(k - 1) : ' ';
        if (!Character.isWhitespace(before) && "\u060C,;:\u061B.!?\u061F)]}\u00BB\u201D".indexOf(before) < 0) {
            return -1;
        }
        int start = buf.length() - (at - k);
        if (start < 0 || !buf.substring(start).equals(s.substring(k, at)) || NAMES_WAW.matcher(buf.substring(0, start)).find()) {
            return -1;
        }
        int letters = 0;
        int first = at + 1;
        while (first < s.length() && isHorizontalSpace(s.charAt(first))) {
            first++;
        }
        for (int w = first; w < s.length(); w++) {
            char c = s.charAt(w);
            if (isArabicLetter(c) || c == '\u0671' || isAsciiLetter(c)) {
                letters++;
            } else if (c < '\u064B' || c > '\u0652') {
                break;
            }
        }
        return letters >= 2 ? start : -1;
    }

    /**
     * Leaves the prefix at {@code prefixAt} of {@code buf} ready for the word at {@code word} of {@code s}, and says
     * where that goes on. The word after و and ف stays a word of its own, so it is vowelled as before.
     */
    private static int joinPrefix(String s, StringBuilder buf, int prefixAt, int word) {
        char prefix = buf.charAt(prefixAt);
        while (word < s.length() && isHorizontalSpace(s.charAt(word))) {
            word++;
        }
        if (prefix == '\u0648' || prefix == '\u0641') {
            if (!isHorizontalSpace(buf.charAt(buf.length() - 1))) {
                buf.append(' ');
            }
        } else if (prefix == '\u0644' && s.startsWith("\u0627\u0644", word)) {
            return s.startsWith("\u0644", word + 2) ? word + 2 : word + 1;       // ل(الرياض) is للرياض, ل(اللغة) is للغة
        }
        return word;
    }

    private static boolean isOpenQuoteOrBracket(char c, String text, int pos, boolean inQuote) {
        if (c == '(' || c == '[' || c == '{' || c == '«' || c == '“') {
            return true;
        }
        if (c != '"' || inQuote) {
            return false;
        }
        // A straight quote opens only after a space or an opening punctuation mark.
        char prev = pos > 0 ? text.charAt(pos - 1) : ' ';
        return Character.isWhitespace(prev) || prev == '(' || prev == '[' || prev == ':' || prev == '،' || prev == ',';
    }

    private static boolean isClosingBracketOrQuote(char c, boolean inQuote) {
        if (c == ')' || c == ']' || c == '}' || c == '»' || c == '”') {
            return true;
        }
        return c == '"' && inQuote;
    }

    private static char matchingCloser(char open) {
        switch (open) {
            case '"':
                return '"';
            case '(':
                return ')';
            case '[':
                return ']';
            case '{':
                return '}';
            case '«':
                return '»';
            case '“':
                return '”';
            default:
                return 0;
        }
    }

    /** Index of the matching closer within the same line, or -1. */
    private static int findClosingBracketOrQuote(String text, int openPos, char open) {
        char closer = matchingCloser(open);
        if (closer == 0) {
            return -1;
        }
        int limit = Math.min(text.length(), openPos + MAX_BRACKET_SCAN);
        for (int i = openPos + 1; i < limit; i++) {
            char c = text.charAt(i);
            if (c == closer) {
                return i;
            }
            if (c == '\n') {
                break;
            }
        }
        return -1;
    }

    /**
     * Brackets become their own chunk when they hold a phrase (3+ characters
     * or several words) or emoji; short ones like "(1)" stay inline.
     */
    private static boolean shouldSplitBracket(String text, int openPos, char open, int closePos, boolean splitEmoji) {
        if (closePos < 0) {
            return text.length() - openPos > 3;
        }
        String inner = text.substring(openPos + 1, closePos).trim();
        if (inner.isEmpty()) {
            return false;
        }
        if (splitEmoji && EmojiPipelineHelper.hasEmoji(inner)) {
            return true;
        }
        if (inner.length() >= 3) {
            return true;
        }
        for (int i = 0; i < inner.length(); i++) {
            if (Character.isWhitespace(inner.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when the text around an emoji (up to the sentence end, 40
     * characters each way) has Latin letters and no Arabic ones.
     */
    private static boolean hasLatinOnlyContext(String text, int start, int end) {
        boolean latin = false;
        for (int i = start - 1, n = 0; i >= 0 && n < CONTEXT_SCAN; i--, n++) {
            char c = text.charAt(i);
            if (isArabicLetter(c)) {
                return false;
            }
            if (isAsciiLetter(c)) {
                latin = true;
            }
            if (isSentenceStop(c)) {
                break;
            }
        }
        for (int i = end, n = 0; i < text.length() && n < CONTEXT_SCAN; i++, n++) {
            char c = text.charAt(i);
            if (isArabicLetter(c)) {
                return false;
            }
            if (isAsciiLetter(c)) {
                latin = true;
            }
            if (isSentenceStop(c)) {
                break;
            }
        }
        return latin;
    }

    private static boolean isSentenceStop(char c) {
        return c == '\n' || c == '.' || c == '؟' || c == '?' || c == '!';
    }

    /** A short list number like "1." or "١٢." (up to four digits). */
    /**
     * A list number ({@code buf}, one to three digits on its own) whose item,
     * after the "." or ")" just read, starts with a Latin letter: the two are kept in one piece so the English voice
     * reads "1. Open file" whole, instead of «واحد» and then "Open file".
     */
    private static boolean latinListItem(StringBuilder buf, String s, int next) {
        String number = buf.toString().trim();
        if (number.isEmpty() || number.length() > 3 || !isOnlyDigits(number)) {
            return false;
        }
        int j = next;
        int len = s.length();
        if (j >= len || !isHorizontalSpace(s.charAt(j))) {
            return false;
        }
        while (j < len && isHorizontalSpace(s.charAt(j))) {
            j++;
        }
        return j < len && isAsciiLetter(s.charAt(j));
    }

    private static boolean isOnlyDigits(String text) {
        if (text == null) {
            return false;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty() || trimmed.length() > 4) {
            return false;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            if (!isAnyDigit(trimmed.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAnyDigit(char c) {
        return (c >= '0' && c <= '9') || (c >= '٠' && c <= '٩') || (c >= '۰' && c <= '۹');
    }

    private static boolean isArabicLetter(char c) {
        return (c >= 'ء' && c <= 'ي') || c == 'ٰ' || c == 'ٱ';
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    private static boolean isHorizontalSpace(char c) {
        return c == ' ' || c == '\t' || c == ' ' || c == '‏' || c == '‎';
    }
}
