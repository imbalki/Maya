package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Quiet scheduled checks: one short line shown (fallback), one-time adds a recheck offer and still notifies. */
public class QuietCheckTest {
    @Test
    public void showsTheShortLineBeforeQuietOrTheFallback() {
        assertEquals("Checked 3 shops; no change yet.", QuietCheck.line("Checked 3 shops; no change yet.\n[QUIET]"));
        assertEquals("Nothing new yet.", QuietCheck.line("[QUIET]"));
        assertEquals("Nothing new yet.", QuietCheck.line("  \n[QUIET]"));
        assertEquals("Nothing new yet.", QuietCheck.line("[QUIET]\n"));
        assertEquals("Nothing new yet.", QuietCheck.line(null));
        assertEquals("Price unchanged.", QuietCheck.line("Price unchanged. [QUIET]"));
        assertEquals("First line only.", QuietCheck.line("First line only.\nSecond line\n[QUIET]"));
    }

    @Test
    public void aOneTimeCheckOffersAgainAndNotifiesWhileRepeatingStaysQuiet() {
        assertEquals("Nothing new yet.", QuietCheck.shown("[QUIET]", false));
        assertEquals("Nothing new yet.\nShall I check again?", QuietCheck.shown("[QUIET]", true));
        assertEquals("Checked; no change.\nShall I check again?", QuietCheck.shown("Checked; no change.\n[QUIET]", true));
        assertTrue("repeating quiet with nothing new stays without notification",
                QuietCheck.staysQuiet(true, true, true, false));
        assertFalse("a one-time check notifies even with nothing new",
                QuietCheck.staysQuiet(true, true, true, true));
        assertFalse("news notifies", QuietCheck.staysQuiet(true, false, true, false));
        assertFalse("a failure notifies", QuietCheck.staysQuiet(true, true, false, false));
        assertFalse("not a quiet run", QuietCheck.staysQuiet(false, true, true, false));
    }

    @Test
    public void schedulePromptAsksForTheLineAndNeverSchedulesAnotherWithoutYes() throws Exception {
        String sched = TestFiles.read("src/main/java/app/maya/Schedules.java");
        assertTrue(sched.contains("put one short line saying what you found"));
        assertTrue(sched.contains("Never schedule another check by yourself"));
        assertTrue(sched.contains("Shall I check again?"));
        assertTrue(sched.contains("s.oneTimeCheck = l != null;"));
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue(hub.contains("QuietCheck.shown(t, ses.oneTimeCheck)"));
        assertTrue(hub.contains("QuietCheck.shown(r, ses.oneTimeCheck)"));
        assertTrue(hub.contains("QuietCheck.staysQuiet(ses.quietRun, ses.quietSaid, ses.outcome == null, ses.oneTimeCheck)"));
        assertTrue("the shown line and offer go out in the end notification too",
                TestFiles.read("src/main/java/app/maya/KeepAwake.java").contains("ses.lastReply"));
        String prompt = TestFiles.read("linux/system-prompt.md");
        assertTrue(prompt.contains("Never schedule another check by yourself"));
        assertTrue(prompt.contains("Shall I check again?"));
        assertTrue(TestFiles.read("src/main/java/app/maya/Tools.java").contains("Never schedule another check by yourself"));
    }
}
