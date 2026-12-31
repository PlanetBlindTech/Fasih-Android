package org.pbt.fasih;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Signs and shortened words whose reading is in the Arabic words around them (نعم/لا، السيد/ة، ش.م.م). */
final class ArabicSigns {
    private static final String W = "[\u0621-\u064A\u0671][\u0621-\u0652\u0670\u0671]*";
    private static final String BEFORE = "(?<![\u0621-\u0652\u0670\u0671A-Za-z0-9_.])";
    private static final String AFTER = "(?![\u0621-\u0652\u0670\u0671A-Za-z0-9_])";
    private static final Pattern TITLE_SLASH = Pattern.compile(BEFORE + "([وفبلك]?(?:ال|لل)(?:سيد|سيدة|سادة|سيدات|آنسة|أستاذ|استاذ|أستاذة|استاذة|دكتور|دكتورة|مهندس|مهندسة|شيخ|أخ|اخ|أخت|اخت|حاج|حاجة|محامي|مدير))\\s*/\\s*(?=(?:" + W + "){2})(?!ة)");
    private static final Pattern FEMALE = Pattern.compile("(?<![\u0621-\u0652])(" + W + ")\\s?/\\s?(ة|ات)" + AFTER);
    private static final Pattern AND_OR = Pattern.compile(BEFORE + "و\\s?/\\s?أو" + AFTER);
    private static final Pattern WORDS_SLASH = Pattern.compile("(?<=[\u0621-\u0652\u0640])\\s?/\\s?(?=[\u0621-\u064A]{2})"
            + "(?!(?:ال)?(?:ساعة|ساعه|ثانية|ثانيه|دقيقة|دقيقه|يوم|أسبوع|شهر|سنة|سا|مل|لتر|كغ|كغم|كجم|كلغ|غم|سم|مم|كم|ديسلتر|ديسيبل|هكتار|فدان|ميل|جم|مول|مول)(?![\u0621-\u0652]))");
    private static final Pattern LONE_NEAR_SLASH = Pattern.compile("(?:^|[^\u0621-\u0652])[\u0621-\u064A]\\s?/");
    private static final Pattern AMPERSAND = Pattern.compile("(?<=[\u0621-\u0652])\\s*&\\s*(?=[\u0621-\u064A]{2})");
    private static final Pattern ETC = Pattern.compile("(?<![\u0621-\u0652])(و?)الخ" + AFTER);
    private static final Pattern SAID = Pattern.compile(BEFORE + "صلعم" + AFTER);

    private static final String[][] SHORT = {
            {"ش\\.\\s?ذ\\.\\s?م\\.\\s?م", "شركة ذات مسؤولية محدودة"}, {"ذ\\.\\s?م\\.\\s?م", "ذات مسؤولية محدودة"},
            {"ش\\.\\s?م\\.\\s?م", "شركة مساهمة مصرية"}, {"ش\\.\\s?م\\.\\s?ل", "شركة مساهمة لبنانية"},
            {"ش\\.\\s?م\\.\\s?ع", "شركة مساهمة عامة"}, {"ش\\.\\s?م\\.\\s?ك", "شركة مساهمة كويتية"},
            {"ق\\.\\s?ظ", "قبل الظهر"}, {"ب\\.\\s?ظ", "بعد الظهر"}, {"هـ?\\.\\s?ش", "هجري شمسي"},
            {"كجم|كغم|كلغ|كغ", "كيلوغرام"}, {"ملغ|ملغم|مجم", "ميليغرام"}, {"ملم", "ميليمتر"}, {"كلم", "كيلومتر"}};
    /** Currency signs with no amount beside them; those with one have their own rules. */
    private static final String[][] MONEY = {
            {"د\\.\\s?ج", "دينار جزائري"}, {"د\\.\\s?م", "درهم مغربي"}, {"د\\.\\s?ت", "دينار تونسي"}, {"د\\.\\s?ل", "دينار ليبي"},
            {"د\\.\\s?أ", "دينار أردني"}, {"د\\.\\s?ع", "دينار عراقي"}, {"د\\.\\s?ب", "دينار بحريني"}, {"ج\\.\\s?س", "جنيه سوداني"},
            {"ل\\.\\s?ل", "ليرة لبنانية"}, {"ل\\.\\s?س", "ليرة سورية"}, {"ر\\.\\s?ق", "ريال قطري"}, {"ر\\.\\s?ع", "ريال عماني"}};
    private static final Pattern[] SHORT_PATTERNS = compiled(SHORT);
    private static final Pattern[] MONEY_PATTERNS = compiled(MONEY);

    private ArabicSigns() { }

    private static Pattern[] compiled(String[][] table) {
        Pattern[] p = new Pattern[table.length];
        for (int i = 0; i < p.length; i++) {
            // nor beside a number: those are units and amounts, which agree with it
            p[i] = Pattern.compile("(?<![\u0621-\u0652\u0670\u0671A-Za-z0-9\u0660-\u0669_.])(?<![0-9\u0660-\u0669.,\uE000-\uF8FF]\\s{1,2})(?:" + table[i][0] + ")"
                    + (table[i][0].indexOf('.') >= 0 ? "(?:\\.(?!\\s*[\u0621-\u064A]\\.))?" : "") + "(?!\\.?[\u0621-\u0652\u0670\u0671A-Za-z0-9_/])(?!\\s?[0-9\u0660-\u0669])");
        }
        return p;
    }

    static String plain(String text) {
        if (text == null || text.length() < 2) {
            return text;
        }
        try {
            if (text.indexOf('/') >= 0 && text.trim().length() > 2) {
                text = AND_OR.matcher(text).replaceAll("وأو");
                text = TITLE_SLASH.matcher(text).replaceAll("$1 ");
                Matcher m = FEMALE.matcher(text);
                StringBuffer b = new StringBuffer();
                while (m.find()) {
                    m.appendReplacement(b, Matcher.quoteReplacement(m.group(1) + " أو " + m.group(1) + m.group(2)));
                }
                text = m.appendTail(b).toString();
                if (!LONE_NEAR_SLASH.matcher(text).find()) {        // س/ص: a fraction, or the letters of a unit
                    text = WORDS_SLASH.matcher(text).replaceAll("، ");
                }
            }
            if (text.indexOf('&') >= 0) {
                text = AMPERSAND.matcher(text).replaceAll(" و");
            }
            text = ETC.matcher(text).replaceAll("إلخ");
            text = SAID.matcher(text).replaceAll("صلى الله عليه وسلم");
            for (int i = 0; i < SHORT_PATTERNS.length; i++) {
                text = SHORT_PATTERNS[i].matcher(text).replaceAll(SHORT[i][1]);
            }
            if (text.indexOf('.') >= 0) {
                for (int i = 0; i < MONEY_PATTERNS.length; i++) {
                    text = MONEY_PATTERNS[i].matcher(text).replaceAll(MONEY[i][1]);
                }
            }
            return text;
        } catch (RuntimeException e) {
            return text;
        }
    }
}
