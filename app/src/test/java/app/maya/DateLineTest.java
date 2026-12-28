package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.TimeZone;

/** The AI is told the phone's weekday, date, time and zone, and the week ahead. */
public class DateLineTest {
    @Test
    public void theLineAndTheZone() throws Exception {
        TimeZone india = TimeZone.getTimeZone("Asia/Kolkata");
        long at = 1798533300000L; // 29 December 2026, 08:35 UTC
        String line = DateLine.line(at, india);
        assertTrue(line, line.contains("it is Tuesday 29 December 2026, 14:05, Asia/Kolkata (UTC+05:30)"));
        assertTrue(line, line.contains("Next 7 days: Wednesday 30 December, Thursday 31 December, Friday 1 January"));
        assertTrue(line, line.endsWith("Tuesday 5 January.]"));
        assertEquals("<+0530>-05:30", DateLine.tz(at, india));
        assertEquals("<-0500>+05:00", DateLine.tz(at, TimeZone.getTimeZone("America/New_York")));
        assertTrue(TestFiles.read("linux/maya-run").contains("MSG=\"$MSG\n\n$MAYA_NOW\""));
    }
}
