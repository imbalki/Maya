package app.maya;

import java.util.Calendar;
import java.util.List;

final class AlarmCheck {
    private AlarmCheck() {}
    static long nextTime(long now, int hour, int minute, List<Integer> days) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY, hour); c.set(Calendar.MINUTE, minute);
        c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        for (int i = 0; i < 8; i++) {
            if (c.getTimeInMillis() > now && (days.isEmpty() || days.contains(c.get(Calendar.DAY_OF_WEEK)))) return c.getTimeInMillis();
            c.add(Calendar.DAY_OF_YEAR, 1);
        }
        return -1;
    }
    static boolean matches(long expected, long reported) {
        return expected > 0 && reported > 0 && expected / 60000 == reported / 60000;
    }
}
