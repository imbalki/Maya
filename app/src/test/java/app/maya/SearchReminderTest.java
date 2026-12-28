package app.maya;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The search reminder reaches Claude Code and OpenCode between steps, and phone tools, once, with the same words. */
public class SearchReminderTest {
    @Test
    public void reminderGoesThroughTheStepHookOnceAndNeverCutsTheJobOff() throws Exception {
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue(hub.contains("new SearchWatch(lastUserPrompt(ses), ses.runFrom)"));
        assertTrue(hub.contains("s.search.reminder(SystemClock.elapsedRealtime())"));
        assertTrue(hub.contains("s.search.reminderDelivered()"));
        assertTrue("one hand-over with the user's notes and the reminder", hub.contains("s.handHadReminder = reminder != null;"));
        assertTrue("a returned reminder is handed again", hub.contains("if (s.handHadReminder && s.search != null) s.search.reminderDelivered();"));
        assertTrue("search tools feed the watch", hub.contains("private static void noteSearchTool"));
        assertTrue(hub.contains("sawSearch()") && hub.contains("sawUrl(url)"));
        assertTrue("phone tool answers carry it too", TestFiles.read("src/main/java/app/maya/Tools.java").contains("takeSearchReminder"));
        assertFalse("SearchWatch never ends a run or throws",
                TestFiles.read("src/main/java/app/maya/SearchWatch.java").contains("throw "));
    }

    @Test
    public void instructionsSayWhenToStopLooking() throws Exception {
        for (String path : new String[]{"linux/system-prompt.md", "linux/lite-prompt.md", "linux/browser-prompt.md"}) {
            String p = TestFiles.read(path);
            assertTrue(path, p.contains("3 minutes") && p.contains("5 shops"));
            assertTrue(path, p.contains("keep looking"));
            assertTrue(path, p.contains("long or complete") || p.contains("long or complete search"));
            assertTrue(path, p.contains("app action"));
            assertTrue(path, p.contains("Do not stop the search yourself") || p.contains("do not stop the search yourself")
                    || p.contains("never stop the search yourself"));
        }
        assertTrue(SearchWatch.REMINDER.contains("Give your best answer now, or ask the user whether to keep looking"));
        assertTrue(SearchWatch.REMINDER.contains("Do not stop the search by yourself."));
        assertTrue(TestFiles.read("linux/system-prompt.md").contains(SearchWatch.REMINDER));
    }
}
