package org.pbt.fasih;

import android.content.Context;
import android.text.format.DateFormat;

import java.util.Calendar;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The part of the day of a time that a screen reader sends with no word beside it, as the status bar shows it: "10:29"
 * may be of the morning or of the evening, unless the phone uses the 24-hour clock, where the evening is 22:29.
 */
final class PhoneClock {
    private static final String EDGE = "[\\s\u200E\u200F\u061C\u202A-\u202E\u2066-\u2069]*";
    private static final Pattern ALONE = Pattern.compile(EDGE + "([0-9]{1,2}):([0-9]{2})" + EDGE + "\\.?" + EDGE);
    private static final Pattern WITH_SECONDS = Pattern.compile("^" + EDGE + "[0-9]{1,2}:[0-9]{2}:[0-9]{2}(?![0-9:])");

    /** The hours 1 to 12 of the request being read are those of a 24-hour clock. */
    private static volatile boolean is24;

    private PhoneClock() {
    }

    static boolean is24() {
        return is24;
    }

    /** For each request, before its text is prepared. A sound file is never made by the clock of the phone. */
    static void begin(Context context, String text, boolean converting) {
        boolean known = false;
        try {
            if (!converting && text != null && text.length() < 200 && text.indexOf(':') >= 0) {
                String ascii = AddonNumbers.toAsciiDigits(text);
                if (mayBeClock(ascii) && DateFormat.is24HourFormat(context)) {
                    Calendar now = Calendar.getInstance();
                    known = isClock(ascii, now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE));
                }
            }
        } catch (Throwable t) {
            known = false;
        }
        is24 = known;
    }

    private static boolean mayBeClock(String text) {
        return ALONE.matcher(text).matches() || WITH_SECONDS.matcher(text).find();
    }

    /**
     * On a phone with the 24-hour clock: a time alone, or a time and the battery. "9:29", without its zero, may as well
     * be the length of a recording, and is the time only when it is that of the phone now or a minute ago.
     */
    static boolean isClock(String text, int nowMinutes) {
        Matcher m = ALONE.matcher(text);
        if (m.matches()) {
            int minutes = Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2));
            return m.group(1).length() == 2 || nowMinutes == minutes || nowMinutes == minutes + 1;
        }
        m = WITH_SECONDS.matcher(text);
        return m.find() && AddonNumbers.clockBeforeBattery(text, 0, m.end());
    }
}
