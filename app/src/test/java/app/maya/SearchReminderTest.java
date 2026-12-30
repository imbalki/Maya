package app.maya;

import static org.junit.Assert.assertEquals;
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
        assertTrue("webfetch and read_shop_page shops are counted from the page's address",
                hub.contains("pageReading(id,") && hub.contains("ShopPage.TOOL.equals(lower)"));
        assertTrue("a screen read after open counts as a shop result", hub.contains("screenRead()"));
        assertTrue(hub.contains("screenReadTool"));
        assertTrue("phone tool answers carry it too", TestFiles.read("src/main/java/app/maya/Tools.java").contains("takeSearchReminder"));
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue("first priced shop screen is said at once", tools.contains("takeFirstShop"));
        int reminderAt = tools.indexOf("takeSearchReminder");
        int firstAt = tools.indexOf("takeFirstShop");
        assertTrue("first shop follows the reminder on the same tool result", reminderAt >= 0 && firstAt > reminderAt);
        assertFalse("an answer is never hidden for a price nudge", hub.contains("takeNudge"));
        assertTrue("unconfirmed shop price is a line under the saved answer",
                hub.contains("formatShopAnswer(text)") && hub.contains("ses.search.answered(text)"));
        assertTrue(hub.indexOf("formatShopAnswer(text)") < hub.indexOf("ses.search.answered(text)"));
        assertTrue(hub.indexOf("ses.search.answered(text)") < hub.indexOf("sessions.add(ses, kind, text, files)"));
        assertTrue("shopping look-ups mark the page-reads argument",
                hub.contains("shoppingLookUp(request)") && hub.contains("n + \"s\""));
        String watch = TestFiles.read("src/main/java/app/maya/SearchWatch.java");
        assertFalse("SearchWatch never ends a run or throws", watch.contains("throw "));
        assertFalse(watch.contains("takeNudge"));
        assertTrue(watch.contains("UNCONFIRMED"));
        assertTrue(watch.contains("return markUnconfirmed(shortText);"));
    }

    @Test
    public void instructionsSayWhenToStopLooking() throws Exception {
        for (String path : new String[]{"linux/system-prompt.md", "linux/lite-prompt.md", "linux/browser-prompt.md"}) {
            String p = TestFiles.read(path);
            assertTrue(path, p.contains("3 minutes"));
            assertFalse(path, p.contains("After about 3 minutes or 2 shops"));
            assertTrue(path, p.contains("keep looking"));
            assertTrue(path, p.contains("what you have found") && p.contains("what you could not check"));
            assertTrue(path, p.contains("long or complete") || p.contains("long or complete search"));
            assertTrue(path, p.contains("app action"));
            String lower = p.toLowerCase(java.util.Locale.ROOT);
            assertFalse(path, lower.contains("do not stop the search") || lower.contains("never stop the search")
                    || lower.contains("if neither brings") || lower.contains("without a useful answer"));
        }
        assertEquals("You have been searching for a while. Stop here for now: give what you have found in a short "
                + "answer, say what you could not check, and ask whether to keep looking.", SearchWatch.REMINDER);
        assertEquals("You have two shops. Answer now with what you have; do not ask whether to keep looking.",
                SearchWatch.TWO_SHOPS_REMINDER);
        assertTrue(TestFiles.read("linux/system-prompt.md").contains(SearchWatch.REMINDER));
    }
}
