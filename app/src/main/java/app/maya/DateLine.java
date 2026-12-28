package app.maya;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The phone's clock in words, given to the AI with every request (the built-in Linux has no time zone, and models
 * work weekdays out wrongly). Never shown in the chat.
 */
final class DateLine {
    private DateLine() {
    }

    static String now() {
        return line(System.currentTimeMillis(), TimeZone.getDefault());
    }

    static String line(long at, TimeZone zone) {
        SimpleDateFormat full = format("EEEE d MMMM yyyy, HH:mm", zone), day = format("EEEE d MMMM", zone);
        StringBuilder next = new StringBuilder();
        Calendar c = new GregorianCalendar(zone, Locale.US);
        c.setTimeInMillis(at);
        c.set(Calendar.HOUR_OF_DAY, 12); // (a clock change never skips a day)
        for (int i = 0; i < 7; i++) {
            c.add(Calendar.DAY_OF_MONTH, 1);
            next.append(i == 0 ? "" : ", ").append(day.format(c.getTime()));
        }
        return "[Phone clock, for you only: it is " + full.format(new Date(at)) + ", " + zone.getID() + " (UTC"
                + offset(zone.getOffset(at), false) + "). Next 7 days: " + next + ".]";
    }

    /** TZ for the Linux processes: the POSIX form (no zone files there), whose sign runs the other way. */
    static String tz(long at, TimeZone zone) {
        int ms = zone.getOffset(at);
        return "<" + offset(ms, false).replace(":", "") + ">" + offset(ms, true);
    }

    private static String offset(int ms, boolean reversed) {
        int minutes = Math.abs(ms) / 60_000;
        boolean minus = reversed ? ms > 0 : ms < 0;
        return String.format(Locale.US, "%s%02d:%02d", minus ? "-" : "+", minutes / 60, minutes % 60);
    }

    private static SimpleDateFormat format(String pattern, TimeZone zone) {
        SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
        f.setTimeZone(zone);
        return f;
    }
}
