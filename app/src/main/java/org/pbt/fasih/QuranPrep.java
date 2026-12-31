package org.pbt.fasih;

import java.util.Arrays;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * quran_prep.py of Fasih for NVDA 3.1 (Riad Assoum), ported line by line: Qur'anic text (the Uthmani script of Tanzil
 * and of the King Fahd Complex, the mushafs of India and Pakistan, the mushaf of Warsh, and ordinary vowelled spelling)
 * becomes ordinary fully vowelled spelling that says the same thing; and a word its writer vowelled in full is kept as
 * written. The patterns are those of the Python file, written out by a script (each is named after its line there).
 */
final class QuranPrep {
    private QuranPrep() {
    }

    private static Pattern c(String regex) {
        return Pattern.compile(regex, UnicodeRegex.FLAG);
    }

    private static Pattern d(String regex) {
        return Pattern.compile(regex, UnicodeRegex.FLAG | Pattern.DOTALL);
    }

    private interface Repl {
        String of(Matcher m);
    }

    private static String sub(Pattern p, String s, Repl r) {
        Matcher m = p.matcher(s);
        if (!m.find()) {
            return s;
        }
        StringBuilder out = new StringBuilder(s.length() + 16);
        int pos = 0;
        do {
            out.append(s, pos, m.start()).append(r.of(m));
            pos = m.end();
        } while (m.find());
        return out.append(s, pos, s.length()).toString();
    }

    private static final Pattern R31 = c("([\u064B-\u0650\u0656\u0657\u065E\u0670\u08F0-\u08F2])\u0651");
    private static final Pattern R32 = c("([\u06E2\u06ED])([\u0652\u06E1])");
    private static final Pattern R33 = c("\u0626\u0652(?=[\u0627\u0649\u064B-\u0650])");
    private static final Pattern R34 = c("\u064A\u0652\u0654(?=[\u0627\u064B-\u0650])");
    private static final Pattern R35 = c("(?<=\u0650)\u064A((?:[\u064E-\u0650]?\u0653|\u0653[\u064E-\u0650]?))\u0654");
    private static final Pattern R37 = c("\u0640(?:\u064E\u0654|\u0654\u064E)\u0627");
    private static final Pattern R38 = c("\u0640([\u064B-\u0653\u0656\u0657\u065E\u0670\u06DF\u06E1\u06E2\u06EA\u06EC\u06ED\u08F0-\u08F2]*)[\u0654\u0655]");
    private static final Pattern R39 = c("\u0627([\u064B-\u0653\u0656\u0657\u065E\u0670\u06DF\u06E1\u06E2\u06EA\u06EC\u06ED\u08F0-\u08F2]*)\u0655");
    private static final Pattern R41 = c("([\u0627\u0648\u064A\u0649])([\u064B-\u0653\u0656\u0657\u065E\u0670\u06DF\u06E1\u06E2\u06EA\u06EC\u06ED\u08F0-\u08F2]*)[\u0654\u0655]");
    private static final Pattern R42 = c("(?<=\u0631)\u064E\u0652?\u0670\u0654[\u0652\u06E1]?(?=\u062A\u064F)");
    private static final Pattern R43 = c("\u064E\u0670\u0654");
    private static final Pattern R44 = c("([\u064B-\u0652])[\u0654\u0655]");
    private static final Pattern R46 = c("\u0626\u064E?\u0670");
    private static final Pattern R47 = c("\u0623\u064E?\u0653");
    private static final Pattern R53 = c("[\u0615\u08DD-\u08DF]");
    private static final Pattern R54 = c("[\u0610-\u0614\u0616\u0617\u0658\u08D3-\u08DC\u08E0-\u08E2]");
    private static final Pattern R55 = c("(?<![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])\u06E8|(?<=[\u064B-\u064D])\u06E8|\u06E8(?=\\s)");
    private static final Pattern R56 = c("(\u0644[\u064E\u0650]?\u0644)\u0651\u0670(?=\u0647)");
    private static final Pattern R57 = c("(?<![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])\u0627\u0650?\u06E8");
    private static final Pattern R58 = c("\u0647\u0657(?![\u0621-\u063A\u0641-\u064A\u0671])");
    private static final Pattern R59 = c("\u0647\u0656(?![\u0621-\u063A\u0641-\u064A\u0671])");
    private static final Pattern R60 = c("\u0657\u0648?");
    private static final Pattern R61 = c("\u0656[\u064A\u0649]?");
    private static final Pattern R62 = c("\u0627\u0670(?:[\u064A\u0649](?![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652\u0670]))?");
    private static final Pattern R63 = c("\u0627\u0656\u064A?");
    private static final Pattern R64 = c("(?<=[\u064E\u0652])\u0627\u064B");
    private static final Pattern R65 = c("\u0670[\u064A\u0649]\u0652?(?![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652\u0670])");
    private static final Pattern R66 = c("\u0670[\u064A\u0649](?=[\u0621-\u063A\u0641-\u064A\u0671])");
    private static final Pattern R67 = c("\u0670\u0648(?![\u064B-\u0652\u0670])\u0627?");
    private static final Pattern R68 = c("(?<=[\u064E\u064B])\u064A(?![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])");
    private static final Pattern R69 = c("\u064E?\u0670");
    private static final Pattern R70 = c("(\u064F)\u0648\u0652");
    private static final Pattern R71 = c("(\u0650)\u064A\u0652");
    private static final Pattern R72 = c("(?<![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])\u0627\u064E(?=\u0644(?:\u0651[\u064E\u0670]?[\u0630\u062A]|\u0644?\u0651\u064E?\u0647|\u0644\u0651|[\u0621-\u063A\u0641-\u064A\u0671]\u0651))");
    private static final Pattern R73 = c("(?<=[\u064E\u0650])\u0627(?=\u064A[\u0652\u06E1])");
    private static final Pattern R74 = c("\u0627(?=[\u064C\u064E\u064F\u0652])");
    private static final Pattern R75 = c("\u0627(?=[\u064D\u0650])");
    private static final Pattern R76 = c("(?<![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])(\u0644\u064E)\u0627?\u0625\u0650?\u0627(?=\u0644\u064E)");
    private static final Pattern R105 = c("\u0621\u0650\u064A\u0652(?![\u0621-\u063A\u0641-\u064A\u0671])");
    private static final Pattern R106 = c("(?<=\u0621\u064E)\u0627\u0670\u06EC");
    private static final Pattern R107 = c("\u0633\u06EC(\u064A|(?=\u0626))");
    private static final Pattern R110 = c("[^\u0621-\u064A]");
    private static final Pattern R112 = c("(?<!\\S)[^\\s\u06DA]{2,16}");
    private static final Pattern R114 = c("(\u0627\u0644|\u0644\u0650\u0644|[\u0648\u0641\u0628\u0643][\u064E\u0650]\u0627\u0644)\u06EC\u0644\u06EA\u064A\u0652");
    private static final Pattern R115 = c("\u0627([\u064E-\u0650]?)(\u06EC?)\u0644\u06EA\u064A\u0652|(?<=\u0627)\u0644\u06EA\u064A\u0652");
    private static final Pattern R116 = c("(?<=\u0670)\u06EA");
    private static final Pattern R117 = c("(?<=[\u0621-\u063A\u0641-\u064A\u0671\u0651])(?<!\u0627)\u06EA");
    private static final Pattern R118 = c("\u0627\u064E(?=[\u06E2\u06DA]|\\s|$)");
    private static final Pattern R120 = c("([\u0627\u064A])([\u064B\u08F0])(?![\u0621-\u063A\u0641-\u064A\u0671])");
    private static final Pattern R122 = c("(\u0627[\u064E-\u0650]?[\u06EC\u0671]?\u0644|(?<![\u0621-\u063A\u0641-\u064A\u0671])(?:[\u0648\u0641]\u064E)?\u0644\u0651?[\u064E\u0650]\u0644)(?=(?:\u0630[\u064E\u0650]|\u062A\u0650|\u0647\u0650|\u064A\u0652)|\u0670)");
    private static final Pattern R123 = c("(?<=\u06EC\u0644)\u0634(?=\u064E)");
    private static final Pattern R124 = c("(?<![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])((?:\u0623\u064E)?[\u0648\u0641\u0628\u0643][\u064E\u0650](?:\u0628\u0650)?)\u0627\u0644(?=\u0651?[\u064E-\u0650]\u0627(?!\u0644\u064E?\u0647))");
    private static final Pattern R125 = c("(?<![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])([\u0648\u0641\u0628\u0643][\u064E\u0650])\u0627[\u064E-\u0650]?\u06EC(?=\u0644)");
    private static final Pattern R127 = c("((?:(?<![\u0621-\u064A\u064E-\u0650])\u0627|\u0671|\u0627(?=[\u064E-\u0650]?\u06EC))[\u064E-\u0650]?\u06EC?\u0644|(?<![\u0621-\u063A\u0641-\u064A\u0671])(?:[\u0648\u0641]\u064E)?\u0644\u0650\u0644|(?<![\u0621-\u063A\u0641-\u064A\u0671])\u0648\u064E\u0644\u064E\u0644)(\u0651?[\u064F\u0650])\u0627");
    private static final Pattern R128 = c("((?:(?<![\u0621-\u064A\u064E-\u0650])\u0627|\u0671|\u0627(?=[\u064E-\u0650]?\u06EC))[\u064E-\u0650]?\u06EC?\u0644\u064E|(?<![\u0621-\u063A\u0641-\u064A\u0671])(?:[\u0648\u0641]\u064E)?[\u0644\u0650]*\u0644\u0650\u0644\u064E|(?<![\u0621-\u063A\u0641-\u064A\u0671])\u0648\u064E\u0644\u064E\u0644\u064E)\u0627(?!\u0653?(?:\\s|$|[\u06DA]))(?!\u062E\u0650\u0631|\u062E\u064E\u0631|\u0632\u0650\u0641|\u064A\u0670|\u064A\u064E|\u0645\u0650\u0646|\u0641\u0650\u0644|\u062B\u0650\u0645|\u0645\u0650\u0631|\u0643\u0650\u0644|\u0635\u064E\u0627\u0644|\u0635\u064E\u0627|\u0641\u064E\u0627\u0642|\u0630\u064E\u0627\u0646|\u0646\u064E|\u0670|\u0644\u0670)");
    private static final Pattern R130 = c("\u0627\u064E\u06DF(?=\u0646\u0632\u0650\u0644\u064E|\u0644\u0652\u0642\u0650\u064A\u064E|\u0634\u0652\u0647\u0650\u062F\u064F\u0648\u0627)");
    private static final Pattern R131 = c("\u0627\u0648\u0652\u06DF\u0646|\u0627\u064E\u0648\u0652\u06DF\u0646");
    private static final Pattern R132 = c("([\u0623\u0627]\u064E)\u06DF(?=\u0630\u064E|\u0646\u0651|\u0644\u064E\u0670\u0647)");
    private static final Pattern R133 = c("(?<!\\S)\u0627\u0648\u0652(?=\u0644\u064E\u0670)");
    private static final Pattern R135 = c("(?<!\\S)\u0627[\u064E-\u0650]?\u06EA(?=\u0644\u064E(?:\u064A|\u0627)|\u0644\u0651|\u0646\u0651|\u0630\u064E\u0627|[\u0646\u0630][\u064E\u0650\u0652]?(?:\\s|$)|\u062E\u0652\u0648\u064E|\u0628\u0652\u0631\u064E\u0670)");
    private static final Pattern R136 = c("(?<!\\S)\u0627[\u064E-\u0650]?\u06EC(?=\u0644\u064E(?:\u0622|\u0627)(?![\u0621-\u063A\u0641-\u064A\u0671])|\u0646\u0652\\s|[\u0621-\u063A\u0641-\u064A\u0671](?<!\u0644))");
    private static final Pattern R137 = c("(?<!\\S)\u0627[\u064E\u064F]?[\u06DF\u06EC]?\u0644\u064E(?=\\s+(?:\u0644\u064F\u0648\u0637|\u0641\u0650\u0631\u0652\u0639\u064E\u0648\u0652\u0646))");
    private static final Pattern R139 = c("(\\s+)");
    private static final Pattern R143 = c("\u0627([\u064E-\u0650]?)([\u06EA\u06EC\u06DF]?)(\u0670?)(.*)");
    private static final Pattern R147 = c("^([\u0648\u0641\u0628][\u064E\u0650])\u0627(?=\u0644\u0644)");
    private static final Pattern R149 = c("^\u0653?\u0644\u0644\u0651\u064E(?=\u0647)");
    private static final Pattern R151 = c("([\u064B-\u064D\u08F0-\u08F2])[\u0627\u0649]?$");
    private static final Pattern R154 = c("\u0644\u0651|\u0646[\u064E\u0650\u0652]?(?:[^\\p{L}\\p{N}_]|$)");
    private static final Pattern R154a = c("\u0621[\u064E-\u0650]$");
    private static final Pattern R156 = c("\u0645\u064E\u0651(?:[^\\p{L}\\p{N}_]|$)|\u0645\u0651\u064E\u0629");
    private static final Pattern R172 = c("([\u0621-\u063A\u0641-\u064A\u0671])\u0651?([\u064E-\u0650\u0652])\u0627?$");
    private static final Pattern R180 = c("\u0627$");
    private static final Pattern R180a = c("^\u0653?\u0644(?=[\u0621-\u063A\u0641-\u064A\u0671]\u0651)");
    private static final Pattern R185 = c("[\u064E-\u0650](?=\u0627?$)");
    private static final Pattern R186 = c("\u0621[\u064E-\u0650]$");
    private static final Pattern R186a = c("[\u0621-\u063A\u0641-\u064A\u0671][\u064B-\u0652]");
    private static final Pattern R191 = c("(?<=[\u064E-\u0650])\u0627(?=[\u064E\u064F])");
    private static final Pattern R199 = c("(?:\\s+|(?<=[\u064B\u064C\u064D\u08F0-\u08F2\u064E\u0627\u0646\u0644\u0652\u06E1\u0647]))\u06DC(?=[\\s\u06D6-\u06DA]|$)");
    private static final Pattern R200 = c("\\s*[\u06D7\u06D8\u06DA]");
    private static final Pattern GO_ON = c("[\u06D7\u06DA]");
    private static final Pattern R201 = c("(?:\\s*\u0002)+");
    private static final Pattern R210 = c("[\u0621-\u064A\u0671]");
    private static final Pattern R211 = c("[\u064B-\u0652\u0656\u0657\u065E\u0670\u06E1\u08F0-\u08F2]");
    private static final Pattern R216 = c("[^\u0621-\u064A]");
    private static final Pattern R222 = c("(?<![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])[\u0621-\u064A\u0651\u0670]{1,8}(?![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])");
    private static final Pattern R231 = c("(\\s*(?:[^\\s]+\\s+){3}[\u0627\u0671]\u0644\u0631[\u0651\u064E]*\u062D\u0650\u064A\u0645\u0650?)?((?:\\s*(?<![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])[\u0627-\u064A]{1,5}(?![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652]))+)");
    private static final Pattern R251 = c("((?:[\u0627\u0671]\u064E?|(?<![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])(?:[\u0648\u0641]\u064E)?\u0644\u0650)[\u06EC\u06EA]?\u0644)\u0644(?=\u0647[\u064B-\u0652]*(?:[^\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652]|$|\u0645))");
    private static final Pattern R253 = c("(?<![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])((?:[\u0648\u0641]\u064E)?\u0644\u0650\u0644)(?=\u0647\u0650(?:[^\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652]|$))");
    private static final Pattern R257 = c("[\u0671\u06E1\u08F0-\u08F2]");
    private static final Pattern R260 = c("([\u064E-\u0650])(\u0654?\u0627?\\s+\u0627?)\u0650?\u06E8");
    private static final Pattern R262 = c("\u06D6([\u06E5\u06E6])");
    private static final Pattern R269 = c("(?<=\u0644\u0653\u0645)[\u064E\u0651]+(?=\u0653)");
    private static final Pattern R270 = c("(?<![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])[\u0627-\u064A\u0651\u0670]{1,5}\u0653[\u0627-\u064A\u0651\u0653\u0670]*(?![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])");
    private static final Pattern R271 = c("[\u0651\u0653\u0670]");
    private static final Pattern R272 = c("(?<![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])\u0627\u0650(?=\u0644\u064E?\u0670\u0647)");
    private static final Pattern R276 = c("([\u064B\u08F0\u0657])\\s+([\u0649\u0627])(?![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])");
    private static final Pattern R277 = c("\u064E?\u0627([\u064B\u08F0])(?![\u0621-\u063A\u0641-\u064A\u0671])");
    private static final Pattern R278 = c("(?<=[\u0621-\u063A\u0641-\u064A\u0671])\u064A([\u064B\u08F0])(?![\u0621-\u063A\u0641-\u064A\u0671])");
    private static final Pattern R279 = c("\u0648\u0653(?=\u0627)");
    private static final Pattern R281 = c("(\u064F\u0648|\u0648[\u0652\u06E1])\u0627[\u06DF\u0652](?![\u0621-\u063A\u0641-\u064A\u0671])");
    private static final Pattern R282 = c("[\u0621-\u063A\u0641-\u064A\u0671]\u06DF|\u0627\u0652");
    private static final Pattern R284 = c("(?<=\u064F)\u0648\u0652(?=[\u0621-\u063A\u0641-\u064A\u0671])|(?<=\u0625\u0650)\u064A\u0652|(?<=\u064A[\u06E1\u0652])\u064A\u0652");
    private static final Pattern R287 = c("\u0635([\u064B-\u0652\u06E1]*)\u06DC(?=[\u064B-\u0652\u06E1]*[\u0621-\u063A\u0641-\u064A\u0671])");
    private static final Pattern R288 = c("\u06DC(?=\u0635)|(?<=\u0635)\u06DC|\u06E3");
    private static final Pattern R289 = c("[\u06EA\u065C][\u0649\u064A]\u0670?(?=\u0647)");
    private static final Pattern R290 = c("[\u06EA-\u06EC\u065C]");
    private static final Pattern R293 = c("\u0627\u06E0(?=\\s*(?:[\u0002.]|[\u06DD-\u06DE\u06E9\\d\\s]*$))");
    private static final Pattern R294 = c("[\u0621-\u063A\u0641-\u064A\u0671]\u06E0");
    private static final Pattern R300 = c("\u0627\u0653");
    private static final Pattern R302 = c("(?<=\u0652)(?:\u06E7\u0650|\u0650\u06E7)");
    private static final Pattern R303 = c("(?<=\u0650)(?:\u06E7\u0651\u0650|\u0651\u0650\u06E7)");
    private static final Pattern R305 = c("(\u0647[\u064F\u0650])[\u06E5-\u06E7](?=\\s*(?:[\u0002.]|[\u06DD-\u06DE\u06E9\\d\\s]*$))");
    private static final Pattern R307 = c("(?<=[\u0628-\u0646]\u0650)\u06E6(?=\\s*(?:[\u0002.]|[\u06DD-\u06DE\u06E9\\d\\s]*$))");
    private static final Pattern R309 = c("[\u06E6\u06E7]");
    private static final Pattern R311 = c("(\u0644[\u064E\u0650]?\u0644\u0651)\u064E?\u0670(?=\u0647)");
    private static final Pattern R312 = c("(?<!\u064E)\u0649\u0670(?![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])");
    private static final Pattern R313 = c("(?<!\u064E)(?:\u0649\u0670(?=[\u0621-\u063A\u0641-\u064A\u0671])|\u0648\u0670(?=\u0629))");
    private static final Pattern R314 = c("\u064E?\u0670[\u064A\u0649](?![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652\u0670])");
    private static final Pattern R315 = c("\u064E?\u0670[\u064A\u0649](?=[\u0621-\u063A\u0641-\u064A\u0671])");
    private static final Pattern R316 = c("\u0623\u064E\u0627(?=\u0630\u0652)");
    private static final Pattern R318 = c("(?<=\u064E)\u064A(?![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652\u0670])");
    private static final Pattern R319 = c("(?<=\u064E)[\u0649\u064A]\u0670");
    private static final Pattern R320 = c("(?<=\u064E)\u0648\u0670\u0627?");
    private static final Pattern R321 = c("\u0627\u0670");
    private static final Pattern R322 = c("\u064E?\u0670");
    private static final Pattern R323 = c("(?<=\u064E)\u0649(?=[\u0621-\u063A\u0641-\u064A\u0671])");
    private static final Pattern R324 = c("\u0621\u064E\u0627(?=[\u0621-\u063A\u0641-\u064A\u0671])");
    private static final Pattern R325 = c("(?<=\u0650)\u0649|\u0649(?=[\u064C-\u0652])");
    private static final Pattern R326 = c("\u0649(?=\u064B\u0627)");
    private static final Pattern R327 = c("(?<=\u064A\u0652)[\u0649\u064A](?=[\u0621-\u063A\u0641-\u064A\u0671])");
    private static final Pattern R328 = c("\u064A\u0652?(?=\u064A\u0651)");
    private static final Pattern R329 = c("(?<=[\u0633\u0644]\u064E\u0623\u064F)\u0648(?=\u0631\u0650\u064A|\u0635\u064E\u0644\u0651)");
    private static final Pattern R330 = c("\u0623\u064F\u0648\u0652?(?=\u0644(?:\u064E\u0627[\u0626\u0621\u062A]|\u064F\u0648|\u0650\u064A))");
    private static final Pattern R331 = c("\u0622\u0627?\u0644\u0644\u0651\u064E(?=\u0647)");
    private static final Pattern R332 = c("\u0622\u0627?\u0644(?=[\u0621-\u063A\u0641-\u064A\u0671]\u0651)");
    private static final Pattern R333 = c("(?<=\u0644\u064E)\u0644(?=[\u062A-\u0646]\u0651)(?!\u0644)");
    private static final Pattern R334 = c("(?<=[\u064C\u064D])\u0627(?![\u0621-\u063A\u0641-\u064A\u0671])|(?<=\u0624\u064F)\u0627(?![\u0621-\u063A\u0641-\u064A\u0671])");
    private static final Pattern R335 = c("\u064A\u064E\u0633\u064F\u0626\u064F");
    private static final Pattern R337 = c("[\u06D6-\u06ED]");
    private static final Pattern R342 = c("([\u064B-\u0650])(?:[\u06E2\u06ED][\u0627\u0649]?|[\u0627\u0649][\u06E2\u06ED])(?=\\s+\u0628)");
    private static final Pattern R344 = c("([\u064E-\u0650])[\u06E2\u06ED](?=[\u0627\u0649]?(?:[\\s\u0002]|$))");
    private static final Pattern R345 = c("\u0646\u0652?[\u06E2\u06ED](?=\\s*\u0628)");
    private static final Pattern R347 = c("\u0646\u06E2");
    private static final Pattern R348 = c("[\u06E2\u06ED]");
    private static final Pattern R348a = c("\u0646\u06E2");
    private static final Pattern R351 = c("([\u064B-\u064D])[\u0627\u0649]?([ \u00A0]{1,2})([\u0644\u0631\u0645\u0646])\u0651");
    private static final Pattern R353 = c("(?<=[\u064E-\u0650])([\u0628-\u063A\u0641-\u0647])\u0652?([ \u00A0]{1,2})([\u0628-\u0647])\u0651");
    private static final Pattern R355 = c("(?<=[\u064B-\u0652])[\u062A\u062F\u0630]\u0652?(?=\u062A\u0651)|(?<=[\u064B-\u0652])\u0647\u0652?(?=\u0647\u0651)|(?<=[\u064B-\u0652])\u0642\u0652?(?=\u0643\u0651)|(?<=[\u064B-\u0652])\u0643\u0652?(?=\u0643\u0651)");
    private static final Pattern R356 = c("(\u0637\u0652?\u062A)\u0651");
    private static final Pattern R357 = c("(?<![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])([\u0621-\u063A\u0641-\u064A\u0671])\u0651");
    private static final Pattern R359 = c("[\u06D6-\u06ED]");
    private static final Pattern R365 = c("(?<=[\u064E-\u0650])\u0646(?=[\u062A-\u0643])");
    private static final Pattern R368 = c("(?<![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])((?:[\u0648\u0641\u0623\u0644\u0628][\u064E\u0650])?(?:[\u0645\u0639\u0623\u0644]\u064E|[\u0645\u0625]\u0650|\u0644\u064E[\u0670\u0627]?\u0643\u0650)\u0646)(?=\\s+[\u0621-\u0626\u0628-\u064A])");
    private static final Pattern R370 = c("(?<=[\u064E-\u0650])\u0646(?=\\s+[\u0621-\u0626\u0628-\u064A])");
    private static final Pattern R373 = c("((?:\u0647[\u064F\u0650]|\u0643\u064F|\u062A\u064F)\u0645)(?=\\s+[\u0621-\u0626\u0628-\u064A])");
    private static final Pattern R376 = c("([\u064B-\u064D])[\u0627\u0649]?(?=[ \u00A0]{1,2}(?:\u0671|\u0627(?![\u064B-\u0652])))");
    private static final Pattern R377 = c("(?<![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])((?:[\u0648\u0641]\u064E)?\u0644\u064E)\u0627(?=[\u0621-\u0647]\u0652[\u0621-\u063A\u0641-\u064A\u0671]|\u062A\u0651)");
    private static final Pattern R380 = c("([\u0627\u0623]\u0621?)\u064B(?=\\s*(?:\u0002|$))");
    private static final Pattern R381 = c("([\u0621-\u063A\u0641-\u064A\u0671][\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652]*)(?=\u0002)");
    private static final Pattern R382 = c("(?<=\\S)  +(?=\\S)");
    private static final Pattern R410 = c("[\u0621-\u063A\u0641-\u064A\u0671][\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652]*");
    private static final Pattern R420 = c("[^\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652\u0670]");
    private static final Pattern R423 = c("(?:[\u0648\u0641]\u064E?)?(?:\u0647[\u064F\u0650]|(?:\u0644\u064E\u0642|\u0628\u064E\u0642|\u0631\u064E\u0636|\u0646\u064E\u0633|\u062E\u064E\u0641|\u062E\u064E\u0634|\u062D\u064E\u0638|\u0641\u064E\u0646)\u0650)[\u0648\u064A]");
    private static final Pattern R463 = c("[\u064B-\u0652\u0670]");
    private static final Pattern SIGNS = c("[\u0610-\u0617\u0653-\u065E\u0670\u0671\u06D6-\u06ED\u08D3-\u08E2\u08F0-\u08F2]");
    private static final Pattern ASIAN = d("[\u0610-\u0617\u0658\u08D3-\u08E2]|\u0627[\u0656\u0670]|\u0627[\u064E-\u0650](?=.*\u06E1)|\u06E1.*\u0627[\u064E-\u0650]|\u0650\u064A\u06E1|\u064F\u0648\u06E1|\u0647[\u0656\u0657]");
    private static final Pattern WARSH = c("\u0627[\u064E-\u0650]?[\u06EA\u06EC]|[\u0627\u0623][\u064E-\u0650]\u06DF|(?<![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])\u0627\u06DF(?=[\u0621-\u063A\u0641-\u064A\u0671])|\u0627\u064E\u06E2|[\u0628-\u064A]\u0651?\u06EA(?!\u0649)|[\u0628-\u0646]\u0651?[\u064E-\u0650]\u0651?\u0653");
    private static final Pattern WARSH_ALIF = c("^[^\u0621-\u063A\u0641-\u064A\u0671]*\u0627(?:[\u064F\u0650]|\u064E(?!\u0644(?:\u0652|[\u0621-\u063A\u0641-\u064A\u0671])))|[\u064B-\u0650\u08F0-\u08F2][\u0627\u0649]?\u0652?\u06D6?\\s+\u0627(?:[\u064F\u0650\u0670]|\u064E(?!\u0644(?:\u0652|[\u0621-\u063A\u0641-\u064A\u0671])))|[\u064E-\u0650]\u0627\u064E|\u0644\u0630[\u064E\u0650]|\u0627\u0644\u064A\u0652|\u0644\u0651?\u0650\u0651?\u0644\u0647\u0650|(?<![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652])(?:[\u0648\u0641\u0623]\u064E)?(?:[\u0648\u0641\u0628\u0643][\u064E\u0650])?\u0627\u0644[\u064E\u064F]\u0627[\u0621-\u063A\u0641-\u064A\u0671]");
    private static final Pattern MUSHAF = c("[\u06D6\u06E5\u06E6\u08F0-\u08F2]|\u064E\u064A\u0670|[\u0648\u064A\u0649\u0670]\u0653|\u064E\u0627\u0653(?:[\u0621\u0626\u0624\u0623\u0625\\s])");
    private static final Pattern MUSHAF_SPELLING = d("\u0671.*[\u0653\u0670\u06D6-\u06DC\u06E2\u06ED]|[\u0653\u0670\u06D6-\u06DC\u06E2\u06ED].*\u0671|[\u06D2\u06D3\u06DF\u06E1\u06E4-\u06E6\u06EA-\u06EC\u08F0-\u08F2]");
    private static final Pattern NOT_WARSH = c("[\u0610-\u0617\u0656-\u0658\u0671\u06D7-\u06DA\u06E1\u08D3-\u08E2]");
    private static final Pattern QURANIC = d("[\u0610-\u0617\u0656-\u0658\u065C\u065E\u06D6-\u06ED\u08D3-\u08E2\u08F0-\u08F2]|\u0671.*\u0670|\u0670.*\u0671");
    private static final Pattern NOT_WORDS = c("(?<![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652\u0670])(?:\u0643\u0647\u064A\u0639\u0635|\u0639\u0633\u0642|\u0637\u0647)(?![\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652\u0670])");
    private static final Pattern WORD = c("[\u0621-\u063A\u0641-\u064A\u0671][\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652\u0670]*");
    private static final Pattern R299A = c("(?<=\u064E)(?:\u0627\u0653|\u0622(?=\u0653))");
    private static final Pattern R299B = c("(?<=\u064E)(?:\u0627\u0653|\u0622(?=\u0653))(?<!\u0628\u064F\u0631\u064E\u0627\u0653)(?<!\u0648\u064E\u0646\u064E\u0627\u0653)(?=[\u0621\u0626\u0624\u0002]|[\u0621-\u063A\u0641-\u064A\u0671]\u0651|(?<!\u0648\u0651\u064E\u0627\u0653)(?<!\u0631\u064E\u0627\u0653)(?:[^\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652]|$))");
    private static final Pattern R299C = c("(?<=\u064E)(?:\u0627\u0653|\u0622(?=\u0653))(?<!\u0628\u064F\u0631\u064E\u0627\u0653)(?<!\u0648\u064E\u0646\u064E\u0627\u0653)(?=[\u0621\u0626\u0624\u0002]|[\u0621-\u063A\u0641-\u064A\u0671]\u0651|(?<!\u0648\u0651\u064E\u0627\u0653)(?<!\u0631\u064E\u0627\u0653)(?:(?<=[\u0645\u0646\u0647\u0630\u064A]\u064E\u0627\u0653)|(?<=\u0651\u064E\u0627\u0653)|(?<=\u0644\u064E\u0627\u0653)(?<!\u0645\u064E\u0644\u064E\u0627\u0653))(?:[^\u0621-\u063A\u0641-\u064A\u0671\u064B-\u0652]|$))");

    /** Joins a pattern's groups that may be absent. */
    private static String g(Matcher m, int i) {
        String s = m.group(i);
        return s == null ? "" : s;
    }

    private static final String FATHA = "\u064E";
    private static final String DAMMA = "\u064F";
    private static final String KASRA = "\u0650";
    private static final String SUKUN = "\u0652";
    /** A pause made from a sign, until the end: the writer's own commas are left as they are. */
    private static final String PAUSE = "\u0002";
    private static final String STOP_SIGN = "\u06DA";

    /** The letters that open some suras (الٓمٓ، كٓهيعٓصٓ، يسٓ) are said by their names. */
    private static String letterName(char c) {
        switch (c) {
            case 'ا': return "أَلِفْ";
            case 'ل': return "لَامْ";
            case 'م': return "مِيمْ";
            case 'ص': return "صَادْ";
            case 'ر': return "رَا";
            case 'ك': return "كَافْ";
            case 'ه': return "هَا";
            case 'ي': return "يَا";
            case 'ع': return "عَيْنْ";
            case 'ط': return "طَا";
            case 'س': return "سِينْ";
            case 'ح': return "حَا";
            case 'ق': return "قَافْ";
            default: return "نُونْ";
        }
    }

    private static Set<String> words(String s) {
        return new HashSet<>(Arrays.asList(s.split(" ")));
    }

    private static final Set<String> OPENING = words("الم المص الر المر كهيعص طه طسم طس يس ص حم عسق ق ن");

    /** The vowel of a tanween, and back. */
    private static String tan(char c) {
        return c == '\u064B' || c == '\u08F0' ? FATHA : c == '\u064C' || c == '\u08F1' ? DAMMA
                : c == '\u064D' || c == '\u08F2' ? KASRA : String.valueOf(c);
    }

    private static String untan(char c) {
        return c == '\u064E' ? "\u064B" : c == '\u064F' ? "\u064C" : "\u064D";
    }

    /** One spelling for each letter: shadda before its haraka, and the hamza with its seat in one character. */
    private static String compose(String t) {
        t = R31.matcher(t).replaceAll("\u0651$1");
        t = R32.matcher(t).replaceAll("$2$1").replace("\u0653\u0670", "\u0670\u0653");
        t = R33.matcher(t).replaceAll("\u064A\u0652\u0626");
        t = R34.matcher(t).replaceAll("\u064A\u0652\u0626");
        t = sub(R35, t, m -> "\u064A\u0626" + m.group(1).replace("\u0653", ""));
        t = R37.matcher(t).replaceAll("\u0622");
        t = R38.matcher(t).replaceAll("\u0626$1");
        t = R39.matcher(t).replaceAll("\u0625$1");
        t = sub(R41, t, m -> {
            char seat = m.group(1).charAt(0);
            return (seat == '\u0627' ? "\u0623" : seat == '\u0648' ? "\u0624" : "\u0626") + m.group(2);
        });
        t = R42.matcher(t).replaceAll("\u064E\u0623\u0652");
        t = R43.matcher(t).replaceAll("\u0622");
        t = R44.matcher(t).replaceAll("\u0621$1");
        t = t.replace("\u0654", "\u0621").replace("\u0655", "").replace("\u0640", "");
        t = R46.matcher(t).replaceAll("\u0622");
        t = R47.matcher(t).replaceAll("\u0622");
        return t;
    }

    /** The spelling of the mushafs of India and Pakistan. */
    private static String asian(String t) {
        t = R53.matcher(t).replaceAll("\u06DA");
        t = R54.matcher(t).replaceAll("").replace("\u06E1", SUKUN);
        t = R55.matcher(t).replaceAll("");
        t = R56.matcher(t).replaceAll("$1\u0651\u064E");
        t = R57.matcher(t).replaceAll("\u0627");
        t = R58.matcher(t).replaceAll("\u0647\u064F\u06E5");
        t = R59.matcher(t).replaceAll("\u0647\u0650\u06E6");
        t = R60.matcher(t).replaceAll("\u064F\u0648");
        t = R61.matcher(t).replaceAll("\u0650\u064A");
        t = R62.matcher(t).replaceAll("\u0622");
        t = R63.matcher(t).replaceAll("\u0625\u0650\u064A");
        t = R64.matcher(t).replaceAll("\u0623\u064B");
        t = R65.matcher(t).replaceAll("\u064E\u0649");
        t = R66.matcher(t).replaceAll("\u064E\u0627");
        t = R67.matcher(t).replaceAll("\u064E\u0627");
        t = R68.matcher(t).replaceAll("\u0649");
        t = R69.matcher(t).replaceAll("\u064E\u0627");
        t = R70.matcher(t).replaceAll("$1\u0648");
        t = R71.matcher(t).replaceAll("$1\u064A");
        t = R72.matcher(t).replaceAll("\u0627");
        t = R73.matcher(t).replaceAll("");
        t = R74.matcher(t).replaceAll("\u0623");
        t = R75.matcher(t).replaceAll("\u0625");
        t = R76.matcher(t).replaceAll("$1\u0625\u0650");
        return t;
    }

    /**
     * The text of a Warsh mushaf with its words spelled as they are said, in the Uthmani spelling the rest reads. A
     * dropped hamza whose vowel the letter before it takes (قَدَ اَفْلَحَ: qadaflaḥa) joins the two words; for a voice that
     * wants ordinary spelling (assimilate off) the hamza is put back instead.
     */
    private static String warsh(String t, boolean assimilate) {
        t = t.replace("\u200F", "").replace("\u06DE", "");
        t = t.replace("\u06D6", STOP_SIGN);
        t = R105.matcher(t).replaceAll("\u0621\u0650");
        t = R106.matcher(t).replaceAll("\u0627");
        t = R107.matcher(t).replaceAll("\u0633\u0650\u064A");
        t = sub(R112, t, m -> {
            String w = R110.matcher(m.group()).replaceAll("").replace("\u0623", "\u0627");
            return OPENING.contains(w) && (m.group().indexOf('\u0653') >= 0 || w.equals("\u0637\u0647")) ? open(w) : m.group();
        });
        t = R114.matcher(t).replaceAll("$1");
        t = sub(R115, t, m -> (m.group(1) != null ? "\u0627" + m.group(1) + g(m, 2) : "") + "\u0644\u0651\u064E\u0627\u064A\u0652");
        t = R116.matcher(t).replaceAll("");
        t = R117.matcher(t).replaceAll("\u064E");
        t = R118.matcher(t).replaceAll("\u064E\u0627");
        t = sub(R120, t, m -> m.group(2) + (m.group(1).equals("\u0627") ? "\u0627" : "\u0649"));
        t = R122.matcher(t).replaceAll("$1\u0651\u064E");
        t = R123.matcher(t).replaceAll("\u0634\u0651");
        t = R124.matcher(t).replaceAll("$1\u0671\u0644");
        t = R125.matcher(t).replaceAll("$1\u0671");
        t = R127.matcher(t).replaceAll("$1$2");
        t = R128.matcher(t).replaceAll("$1");
        t = R130.matcher(t).replaceAll("\u0623\u064E\u0623\u064F");
        t = R131.matcher(t).replaceAll("\u0627\u064E\u0624\u064F\u0646");
        t = R132.matcher(t).replaceAll("$1\u0626\u0650");
        t = R133.matcher(t).replaceAll("\u0623\u064F\u0648");
        t = t.replace("\u0623\u064E\u06DF", "\u0623\u064E\u0624\u064F");
        t = R135.matcher(t).replaceAll("\u0625\u0650");
        t = R136.matcher(t).replaceAll("\u0623\u064E");
        t = R137.matcher(t).replaceAll("\u0622\u0644\u064E");
        List<String> out = new ArrayList<>();
        String prev = "";
        for (String w : splitKeeping(t)) {
            if (w.isEmpty()) {
                out.add(w);
                continue;
            }
            if (isSpace(w)) {
                out.add(w);
                continue;
            }
            Matcher m = R143.matcher(w);
            boolean start = prev.isEmpty() || out.get(out.size() - 1).indexOf('\n') >= 0
                    || (STOP_SIGN + "\u060C.\u061B\u061F:").indexOf(prev.charAt(prev.length() - 1)) >= 0;
            if (m.lookingAt()) {
                String har = m.group(1);
                String dot = m.group(2);
                String dag = m.group(3);
                String rest = m.group(4);
                rest = R147.matcher(rest).replaceAll("$1\u0671");
                if (!dag.isEmpty()) {
                    rest = R149.matcher(rest).replaceAll("\u0644\u0644\u0651\u064E\u0627");
                }
                boolean wasl = !dot.isEmpty() && (!har.isEmpty() || !dot.equals("\u06DF"));
                Matcher tan = R151.matcher(prev);
                boolean hasTan = tan.find();
                if (dot.equals("\u06DF") && har.isEmpty()) {
                    har = DAMMA;
                }
                if (har.isEmpty() && dot.isEmpty() && dag.isEmpty() && R154.matcher(rest).lookingAt() && R154a.matcher(prev).find()) {
                    har = KASRA;
                }
                String said = har.equals(FATHA) ? "\u0623\u064E" : har.equals(DAMMA) ? "\u0623\u064F" : "\u0625\u0650";
                if (wasl && R156.matcher(rest).lookingAt() && dot.equals("\u06DF")) {
                    w = "\u0623\u064F" + rest;
                } else if (start && (wasl || !har.isEmpty() || !dag.isEmpty())) {
                    w = (wasl && rest.startsWith("\u0644") ? "\u0671" : wasl
                            ? dot.equals("\u06EC") ? "\u0623\u064E" : dot.equals("\u06EA") ? "\u0625\u0650" : "\u0623\u064F"
                            : !dag.isEmpty() ? "\u0622" : said) + rest;
                } else if (wasl) {
                    if (hasTan && !har.isEmpty()) {
                        String t0 = tan(tan.group(1).charAt(0));
                        if (rest.startsWith("\u0644\u0651\u064F")) {
                            out.set(out.size() - 2, prev.substring(0, tan.start()) + t0 + "\u0644\u0652");
                            w = "\u0644\u064F" + rest.substring(3);
                        } else {
                            out.set(out.size() - 2, prev.substring(0, tan.start()) + t0 + "\u0646" + har);
                            w = "\u0671" + rest;
                        }
                    } else {
                        w = "\u0671" + rest;
                    }
                } else if (!har.isEmpty() || !dag.isEmpty()) {
                    Matcher bare = R172.matcher(prev);
                    boolean hasBare = bare.find();
                    if (hasTan && assimilate) {
                        prev = prev.substring(0, tan.start()) + tan(tan.group(1).charAt(0)) + "\u0646" + (har.isEmpty() ? FATHA : har)
                                + (dag.isEmpty() ? "" : "\u0627") + rest;
                        out.remove(out.size() - 1);
                        out.set(out.size() - 1, prev);
                        continue;
                    }
                    if (hasBare && !bare.group(1).equals("\u0621") && assimilate) {
                        // خَلَوِاْ اِلَيٰ: the waw takes the vowel, its alif is silent
                        prev = R180.matcher(prev).replaceAll("") + (dag.isEmpty() ? rest : "\u0627" + R180a.matcher(rest).replaceAll(""));
                        out.remove(out.size() - 1);
                        out.set(out.size() - 1, prev);
                        continue;
                    }
                    w = (dag.isEmpty() ? said : "\u0622") + rest;
                    if (hasBare && !hasTan && !bare.group(1).equals("\u0621")) {
                        out.set(out.size() - 2, R185.matcher(prev).replaceAll(SUKUN));
                    }
                } else if (R186.matcher(prev).find() && R186a.matcher(rest).lookingAt() && !rest.startsWith("\u0644")) {
                    w = "\u0623\u064E" + rest;
                }
            }
            out.add(w);
            prev = w;
        }
        StringBuilder b = new StringBuilder(t.length());
        for (String s : out) {
            b.append(s);
        }
        t = b.toString().replace("\u06EC", "").replace("\u06EA", "");
        t = R191.matcher(t).replaceAll("\u0623");
        return t;
    }

    /** re.split("(\\s+)"): the words and, between them, the spaces. */
    private static List<String> splitKeeping(String t) {
        List<String> out = new ArrayList<>();
        Matcher m = R139.matcher(t);
        int pos = 0;
        while (m.find()) {
            out.add(t.substring(pos, m.start()));
            out.add(m.group());
            pos = m.end();
        }
        out.add(t.substring(pos));
        return out;
    }

    private static boolean isSpace(String w) {
        for (int i = 0; i < w.length(); i++) {
            char ch = w.charAt(i);
            if (!Character.isWhitespace(ch) && !Character.isSpaceChar(ch) && ch != '\u0085') {
                return false;
            }
        }
        return true;
    }

    /**
     * Pause signs: a pause at م, where going on changes the meaning, and at a saktah; at قلى and ج, where one may stop, only when
     * {@code mayStop} (the rule "pause at the Qur'anic pause marks"); none at صلى لا ∴, where the reading goes on.
     */
    private static String stops(String t, boolean mayStop) {
        t = R199.matcher(t).replaceAll(PAUSE);
        t = mayStop ? t : GO_ON.matcher(t).replaceAll("");
        t = R200.matcher(t).replaceAll(PAUSE);
        return R201.matcher(t).replaceAll(PAUSE);
    }

    private static int count(Pattern p, String t) {
        Matcher m = p.matcher(t);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    /** A text in the spelling of a mushaf of Warsh: there ۖ is the sign of a stop, not «going on is better». */
    static boolean isWarsh(String text) {
        text = text.replace("\u0622", "\u0627\u0653").replace("\u06D3", "\u06D2\u0654");
        String t = sub(R260, text, m -> untan(m.group(1).charAt(0)) + m.group(2));
        boolean yeh = t.indexOf('\u06D2') >= 0;
        t = R262.matcher(t).replaceAll("$1\u06D6");
        return warshSpelling(compose(yeh && !NOT_WARSH.matcher(t).find() ? t.replace('\u06D2', '\u064A') : t), yeh);
    }

    private static boolean warshSpelling(String t, boolean yeh) {
        return !NOT_WARSH.matcher(t).find() && (yeh || WARSH.matcher(t).find()
                || !t.contains("\u0628\u0650\u0627\u064E") && WARSH_ALIF.matcher(t).find() && MUSHAF.matcher(t).find());
    }

    static boolean vowelled(String t) {
        int letters = count(R210, t);
        return letters > 1 && count(R211, t) >= 0.5 * letters;
    }

    private static String open(String t) {
        return sub(R222, t, m -> {
            String w = R216.matcher(m.group()).replaceAll("");
            if (w.equals("\u0637\u0633\u0645")) {
                return "طَا سِيمْ مِيمْ";                          // its n is said as the m after it
            }
            if (w.equals("\u0637\u0647")) {
                return "طَاهَا";
            }
            if (!OPENING.contains(w)) {
                return m.group();
            }
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < w.length(); i++) {
                b.append(i > 0 ? " " : "").append(letterName(w.charAt(i)));
            }
            return b.toString();
        });
    }

    /** In the ordinary spelling (الم ذَلِكَ) the opening letters are known by their place: first, or after the basmalah. */
    private static String start(String t) {
        Matcher m = R231.matcher(t);
        return m.lookingAt() ? t.substring(0, m.start(2)) + open(m.group(2)) + t.substring(m.end(2)) : t;
    }

    /**
     * The text in ordinary spelling. waqf: words before a pause sign take their pausal form, as at a sentence's end.
     * assimilate: مِن رَّبِّهِمْ is spelled as said, مِرْ رَبِّهِمْ (else only its shadda goes: مِنْ رَبِّهِمْ).
     */
    static String toPlain(String text, boolean waqf, boolean assimilate, boolean mayStop) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        text = sub(NOT_WORDS, text, m -> open(m.group()));
        String alone = ends(text);
        if (alone.equals("\u0627\u0644\u0645\u0635") || alone.equals("\u0637\u0633\u0645")) {
            text = open(text);                                     // alone, a sura's first verse; in a sentence, words
        }
        final boolean signs = SIGNS.matcher(text).find();
        final boolean full = vowelled(text);
        if (!signs && !full) {
            return text;
        }
        text = R251.matcher(text).replaceAll("$1\u0644\u0651\u064E");
        text = R253.matcher(text).replaceAll("$1\u0651\u064E");
        final boolean mushaf = MUSHAF_SPELLING.matcher(text).find();
        final boolean quranic = QURANIC.matcher(text).find();
        final boolean kfc = R257.matcher(text).find();
        text = text.replace("\u0622", "\u0627\u0653").replace("\u06D3", "\u06D2\u0654");
        String t = sub(R260, text, m -> untan(m.group(1).charAt(0)) + m.group(2));
        final boolean yeh = t.indexOf('\u06D2') >= 0;
        t = R262.matcher(t).replaceAll("$1\u06D6");
        t = compose(yeh && !NOT_WARSH.matcher(t).find() ? t.replace('\u06D2', '\u064A') : t);
        final boolean warsh = warshSpelling(t, yeh);
        if (warsh) {
            t = warsh(t, assimilate);
        }
        t = R269.matcher(t).replaceAll("");
        t = sub(R270, t, m -> OPENING.contains(R271.matcher(m.group()).replaceAll("")) ? open(m.group().replace("\u0653", "")) : m.group());
        t = R272.matcher(t).replaceAll("\u0625\u0650");
        final boolean asian = !warsh && t.indexOf('\u0671') < 0 && ASIAN.matcher(t).find();
        if (asian) {
            t = asian(t);
        }
        t = R276.matcher(t).replaceAll("$1$2");
        t = R277.matcher(t).replaceAll("$1\u0627");
        t = R278.matcher(t).replaceAll("$1\u0649");
        t = R279.matcher(t).replaceAll("\u0648");
        t = R281.matcher(t).replaceAll("$1\u0627");
        t = R282.matcher(t).replaceAll("");
        if (kfc) {
            t = R284.matcher(t).replaceAll("");
        }
        t = t.replace("\u06DF", "");
        t = R287.matcher(t).replaceAll("\u0633$1");
        t = R288.matcher(t).replaceAll("");
        t = R289.matcher(t).replaceAll("\u0650\u064A");
        t = R290.matcher(t).replaceAll("");
        t = stops(t, mayStop);
        t = R293.matcher(t).replaceAll("\u0627");
        t = R294.matcher(t).replaceAll("");
        StringBuilder tr = new StringBuilder(t.length());
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            switch (ch) {
                case '\u06E1': tr.append('\u0652'); break;
                case '\u08F0': case '\u0657': tr.append('\u064B'); break;
                case '\u08F1': case '\u065E': tr.append('\u064C'); break;
                case '\u08F2': case '\u0656': tr.append('\u064D'); break;
                case '\u06D6': case '\u06D9': case '\u06DB': case '\u06DC': case '\u06E4': break;
                case '\u06DD': case '\u06DE': case '\u06E9': tr.append(' '); break;
                default: tr.append(ch);
            }
        }
        t = tr.toString();
        t = (mushaf || warsh || asian ? R299A : signs ? R299B : R299C).matcher(t).replaceAll("\u0627");
        t = R300.matcher(t).replaceAll("\u0622").replace("\u0653", "");
        t = R302.matcher(t).replaceAll("\u064A\u0650");
        t = R303.matcher(t).replaceAll("\u064A\u0651\u0650");
        if (waqf) {
            t = R305.matcher(t).replaceAll("$1");
            if (warsh) {
                t = R307.matcher(t).replaceAll("");
            }
        }
        t = t.replace("\u06E5", "\u0648").replace("\u06E8", "\u0646\u0652");
        t = R309.matcher(t).replaceAll("\u064A");
        t = R311.matcher(t).replaceAll("$1\u064E");
        t = R312.matcher(t).replaceAll("\u0649");
        t = R313.matcher(t).replaceAll("\u064E\u0627");
        t = R314.matcher(t).replaceAll("\u064E\u0649");
        t = R315.matcher(t).replaceAll("\u064E\u0627");
        t = R316.matcher(t).replaceAll("\u0623\u064E");
        if (full && quranic) {
            t = R318.matcher(t).replaceAll("\u0649");
        }
        t = R319.matcher(t).replaceAll("\u0649");
        t = R320.matcher(t).replaceAll("\u0627");
        t = R321.matcher(t).replaceAll("\u0622");
        t = R322.matcher(t).replaceAll("\u064E\u0627");
        t = R323.matcher(t).replaceAll("\u0627");
        t = R324.matcher(t).replaceAll("\u0622");
        t = R325.matcher(t).replaceAll("\u064A");
        t = R326.matcher(t).replaceAll("\u064A");
        t = R327.matcher(t).replaceAll("");
        t = R328.matcher(t).replaceAll("");
        t = R329.matcher(t).replaceAll("");
        t = R330.matcher(t).replaceAll("\u0623\u064F");
        t = R331.matcher(t).replaceAll("\u0622\u0644\u0651\u064E\u0627");
        t = R332.matcher(t).replaceAll("\u0622");
        t = R333.matcher(t).replaceAll("");
        t = R334.matcher(t).replaceAll("");
        t = R335.matcher(t).replaceAll("\u064A\u064E\u0633\u064F\u0648\u0621\u064F");
        if (!full) {
            return R337.matcher(t).replaceAll("").replace(PAUSE, "\u060C");
        }
        t = start(t);
        // iqlab, a small م over ن or beside a tanween: m before ب, and only the sign of an ordinary n elsewhere
        if (assimilate) {
            t = sub(R342, t, m -> tan(m.group(1).charAt(0)) + "\u0645\u0652");
        }
        t = sub(R344, t, m -> untan(m.group(1).charAt(0)));
        t = R345.matcher(t).replaceAll("\u0646\u06E2");
        if (assimilate) {
            t = R347.matcher(t).replaceAll("\u0645\u0652");
        }
        t = R348.matcher(R348a.matcher(t).replaceAll("\u0646\u0652")).replaceAll("");
        // assimilation, marked by a shadda on the next word's first letter
        if (assimilate && PronunciationRules.on(PronunciationRules.IDGHAM)) {
            t = sub(R351, t, m -> tan(m.group(1).charAt(0)) + m.group(3) + SUKUN + m.group(2) + m.group(3));
            t = sub(R353, t, m -> m.group(3) + SUKUN + m.group(2) + m.group(3));
            t = R355.matcher(t).replaceAll("");
            t = R356.matcher(t).replaceAll("$1");
        }
        t = R357.matcher(t).replaceAll("$1");
        // a consonant left without a mark has a sukun (أَنفُسَكُم): nothing is left for a diacritizer to guess
        t = R359.matcher(t).replaceAll("");
        if (quranic) {
            t = fillSukun(t);
        } else {
            t = sub(WORD, t, m -> {
                String w = R365.matcher(m.group()).replaceAll("\u0646\u0652");
                return complete(w, false) ? w : m.group();
            });
            t = R368.matcher(t).replaceAll("$1\u0652");
            // وَأَذِّن، أَمَّن: a last n without its sukun, in a text whose every other letter is marked
            String filled = R370.matcher(t).replaceAll("\u0646\u0652");
            if (!filled.equals(t) && spaces(filled) >= 3 && allWritten(filled)) {
                t = filled;
            }
            t = R373.matcher(t).replaceAll("$1\u0652");
        }
        // hamzat al-wasl after a tanween (عَدْنٍ ٱلَّتِي: ʿadnini-llatī), and after لَ (لَٱنفَضُّوا۟ in the ordinary spelling)
        if (assimilate) {
            t = sub(R376, t, m -> tan(m.group(1).charAt(0)) + "\u0646\u0650");
        }
        t = R377.matcher(t).replaceAll("$1\u0671");
        if (waqf) {
            if (signs) {
                t = R380.matcher(t).replaceAll("$1\u064E\u0627");
            }
            t = sub(R381, t, m -> AddonText.waqfWord(m.group(1)));
        }
        return R382.matcher(t.replace(PAUSE, "\u060C")).replaceAll(" ");
    }

    private static String ends(String text) {
        String strip = " \t\r\n.:\u060C";
        int a = 0;
        int b = text.length();
        while (a < b && strip.indexOf(text.charAt(a)) >= 0) {
            a++;
        }
        while (b > a && strip.indexOf(text.charAt(b - 1)) >= 0) {
            b--;
        }
        return text.substring(a, b);
    }

    private static int spaces(String t) {
        int n = 0;
        for (int i = 0; i < t.length(); i++) {
            if (t.charAt(i) == ' ') {
                n++;
            }
        }
        return n;
    }

    private static boolean isMark(char ch) {
        return ch >= '\u064B' && ch <= '\u0652';
    }

    private static boolean hasMark(String w) {
        for (int i = 0; i < w.length(); i++) {
            if (isMark(w.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /** A shadda on the letter after the lam at {@code i}, with a mark: the article before a sun letter. */
    private static boolean sunLam(String w, int i) {
        return w.charAt(i) == '\u0644' && i + 2 < w.length() && isMark(w.charAt(i + 2))
                && (w.charAt(i + 2) == '\u0651' || i + 3 < w.length() && w.charAt(i + 3) == '\u0651');
    }

    /** The letter of a long u or i: و after a damma or a tanween, ي after a kasra. */
    private static boolean longLetter(char ch, char before) {
        return ch == '\u0648' && (before == '\u064F' || before >= '\u064B' && before <= '\u064D')
                || ch == '\u064A' && before == '\u0650';
    }

    private static String fillSukun(final String t) {
        return sub(R410, t, m -> {
            String w = m.group();
            if (!hasMark(w)) {
                return w;
            }
            StringBuilder out = new StringBuilder(w.length() + 4);
            int n = w.length();
            for (int i = 0; i < n; i++) {
                char ch = w.charAt(i);
                out.append(ch);
                if ("\u0627\u0649\u0671\u0622".indexOf(ch) >= 0 || isMark(ch) || i + 1 < n && isMark(w.charAt(i + 1))) {
                    continue;
                }
                if (longLetter(ch, i > 0 ? w.charAt(i - 1) : ' ') || ch == '\u0629' || sunLam(w, i) || i == 0) {
                    continue;
                }
                if (i == n - 1 && m.end() < t.length() && t.charAt(m.end()) == '\u060C') {
                    continue;                                     // already in its pausal form
                }
                out.append('\u0652');
            }
            return out.toString();
        });
    }

    private static boolean isHaraka(char ch) {
        return ch >= '\u064B' && ch <= '\u0650';
    }

    /**
     * Whether the writer vowelled every letter of this word that takes a mark: then it is read as written. last: the word
     * comes before a pause, where its last letter can go without one.
     */
    static boolean complete(String word, boolean last) {
        String w = R420.matcher(word).replaceAll("");
        if (!hasMark(w)) {
            return false;
        }
        if (!last && R423.matcher(w).matches()) {
            return false;                                         // هُو، لَقِي: the fatha of هُوَ، لَقِيَ is missing
        }
        int n = w.length();
        for (int i = 0; i < n; i++) {
            char ch = w.charAt(i);
            // Python's w[i - 1] at the first letter is the word's last one
            if (ch == '\u0651' && !(i + 1 < n && isHaraka(w.charAt(i + 1)) || isHaraka(w.charAt(i > 0 ? i - 1 : n - 1)))
                    && !(last && i == n - 1)) {
                return false;                                     // ثُمّ: its vowel is still to come
            }
            if (isMark(ch) || "\u0627\u0649\u0671\u0622\u0670".indexOf(ch) >= 0) {
                continue;
            }
            if (i + 1 < n ? isMark(w.charAt(i + 1)) || w.charAt(i + 1) == '\u0670' : last) {
                continue;
            }
            int j = i - 1;
            while (j >= 0 && w.charAt(j) == '\u0651') {
                j--;
            }
            if (longLetter(ch, j >= 0 ? w.charAt(j) : ' ') || sunLam(w, i)) {
                continue;
            }
            return false;
        }
        return true;
    }

    /** Common words that some writers vowel without their shadda (ثُمَ، مُحَمَدٌ): the diacritizer gives it back. */
    private static final Set<String> SHADDA = words("ثم حتى كل محمد إلا الذي التي الذين والذي والتي والذين وكل وحتى مدرس المدرس");

    private static boolean written(String text, Matcher m, boolean vow) {
        char after = m.end() < text.length() ? text.charAt(m.end()) : '\n';
        return complete(m.group(), vow && "\u060C\u061B\u061F,.:;!?\n".indexOf(after) >= 0);
    }

    private static boolean allWritten(String text) {
        boolean vow = vowelled(text);
        Matcher m = WORD.matcher(text);
        while (m.find()) {
            if (!written(text, m, vow)) {
                return false;
            }
        }
        return true;
    }

    private static String bare(String w) {
        return R463.matcher(w).replaceAll("").replace("\u0671", "\u0627");
    }

    /**
     * The diacritizer's text with every word its writer had vowelled in full put back as written: it is there to vowel
     * what has no marks, and it changed some that had them (مُبِينٌ to مُبِيَّنٌ, ٱلصُّورِ to ٱلصُّوَرِ, إِنْ to إِنَّ).
     */
    static String keepWritten(String before, String after) {
        return keepWritten(before, after, false);
    }

    /**
     * endings: a word written without the vowel of its last letter (التَّشْغِيل, as most phrases of the default dictionary
     * end) takes the diacritizer's, for a person who switched the sukoon at a pause off.
     */
    static String keepWritten(String before, String after, boolean endings) {
        if (before == null || after == null || !hasMark(before)) {
            return after;
        }
        boolean vow = vowelled(before);
        List<String> old = new ArrayList<>();
        List<Boolean> done = new ArrayList<>();
        boolean any = false;
        Matcher b = WORD.matcher(before);
        while (b.find()) {
            old.add(b.group());
            boolean w = written(before, b, vow);
            done.add(w);
            any |= w;
        }
        if (!any) {
            return after;
        }
        StringBuilder out = new StringBuilder(after.length() + 8);
        int k = 0;
        int pos = 0;
        Matcher m = WORD.matcher(after);
        while (m.find()) {
            String key = bare(m.group());
            for (int j = k; j < Math.min(k + 4, old.size()); j++) {
                String plain = bare(old.get(j));
                if (plain.equals(key)) {
                    if (done.get(j) && !(SHADDA.contains(plain) && old.get(j).indexOf('\u0651') < 0)) {
                        out.append(after, pos, m.start())
                                .append(endings ? withEnding(old.get(j), m.group()) : old.get(j));
                        pos = m.end();
                    }
                    k = j + 1;
                    break;
                }
            }
        }
        return out.append(after, pos, after.length()).toString();
    }

    private static final Pattern LAST_VOWEL = Pattern.compile("([\u064B-\u0650])\u0651?$");
    private static final Pattern LAST_BARE = Pattern.compile(
            "(?:[\u0621\u0623-\u0626\u0628-\u063A\u0641-\u0647]|(?<![\u064B-\u0650])\u0651)$");

    /** {@code written} with the last vowel of {@code given}, when it has none itself; a sukoon its writer put there stays. */
    private static String withEnding(String written, String given) {
        Matcher vowel = LAST_VOWEL.matcher(given);
        return LAST_BARE.matcher(written).find() && vowel.find() ? written + vowel.group(1) : written;
    }
}
