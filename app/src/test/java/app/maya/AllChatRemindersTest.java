package app.maya;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** Fault 7: list and cancel scheduled reminders in every chat, only on the user's request, with an Activity Cancel button. */
public class AllChatRemindersTest {
    private static Sessions.Session chat(String id, String title, Schedules.Later... later) {
        Sessions.Session s = new Sessions.Session(id, "opencode");
        s.title = title;
        s.later.addAll(Arrays.asList(later));
        return s;
    }

    private static Schedules.Later later(String id, long at, String text, boolean remind) {
        Schedules.Later l = new Schedules.Later(id, at, text);
        l.remind = remind;
        return l;
    }

    @Test
    public void listAndFindCoverEveryChat() {
        Schedules.Later a = later("abc123", 1_800_000_000_000L, "Drink water", true);
        Schedules.Later b = later("def456", 1_800_000_100_000L, "Check the price", false);
        Sessions.Session one = chat("chat-one", "Daily", a);
        Sessions.Session two = chat("chat-two", "Shopping", b);
        List<Sessions.Session> all = Arrays.asList(one, two);

        String list = Schedules.listAll(all);
        assertTrue(list, list.contains("abc123"));
        assertTrue(list, list.contains("Drink water"));
        assertTrue(list, list.contains("def456"));
        assertTrue(list, list.contains("Shopping"));
        assertTrue(list, list.contains("[reminder]"));
        assertTrue(list, list.contains("[message]"));

        assertEquals(2, Schedules.allLater(all).size());
        assertSame(b, Schedules.findLater(all, "def456").later);
        assertSame(two, Schedules.findLater(all, "def456").chat);
        assertNull(Schedules.findLater(all, "missing"));
        assertNull(Schedules.findLater(all, " "));
        assertTrue(Schedules.listAll(new ArrayList<Sessions.Session>()).contains("No scheduled"));
    }

    @Test
    public void cancelNeedsAnExplicitUserRequestAndNamesWhatWasCancelled() {
        Schedules.Later a = later("abc123", 1_800_000_000_000L, "Drink water", true);
        Sessions.Session one = chat("chat-one", "Daily", a);
        Schedules.Scheduled found = Schedules.findLater(Arrays.asList(one), "abc123");
        assertNotNull(found);

        String refused = Schedules.cancelRefusal("abc123", false, true);
        assertNotNull("no cancel without a user request", refused);
        assertTrue(refused, refused.contains("Only cancel"));
        assertTrue(refused, refused.contains("Clock or Calendar"));
        assertNull(Schedules.cancelRefusal("abc123", true, true));

        String missing = Schedules.cancelRefusal("nope", true, false);
        assertNotNull(missing);
        assertTrue(missing, missing.contains("couldn't find it"));
        assertTrue(missing, missing.contains("ask the user which reminder"));
        assertTrue(missing, missing.contains("do not touch Clock or Calendar"));

        String line = Schedules.cancelledLine(found);
        assertTrue(line, line.contains("Cancelled abc123"));
        assertTrue(line, line.contains("reminder"));
        assertTrue(line, line.contains("Daily"));
        assertTrue(line, line.contains("Drink water"));
        assertTrue(line, line.contains("Clock and Calendar were not touched"));
    }

    @Test
    public void toolsAndActivityScreensWireAllChatListCancelAndCancelButtons() throws Exception {
        String sched = TestFiles.read("src/main/java/app/maya/Schedules.java");
        assertTrue(sched.contains("listAll(hub.sessions.all)"));
        assertTrue(sched.contains("findLater(hub.sessions.all, id)"));
        assertTrue(sched.contains("cancelRefusal(id, asked, found != null)"));
        assertTrue(sched.contains("cancelLaterById(c, found.chat.id, found.later.id)"));
        assertTrue(sched.contains("cancelledLine(found)"));
        assertTrue(sched.contains("a.optBoolean(\"user_requested\", false)"));

        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue(tools.contains("in all chats"));
        assertTrue(tools.contains("user_requested"));
        assertTrue(tools.contains("Never cancel on your own"));
        assertTrue(tools.contains("never touch Clock alarms or Calendar events"));

        String chats = TestFiles.read("src/main/java/app/maya/MayaChats.java");
        assertTrue(chats.contains("later.id"));
        assertTrue(chats.contains("final String laterId;"));

        String activity = TestFiles.read("src/main/java/app/maya/MayaActivityActivity.java");
        assertTrue(activity.contains("Schedules.cancelLaterById("));
        assertTrue(activity.contains("item.laterId"));
        assertTrue(activity.contains("h.cancel"));

        String task = TestFiles.read("src/main/java/app/maya/MayaTaskActivity.java");
        assertTrue(task.contains("btns.showCancelPlanned"));
        assertTrue(task.contains("Schedules.cancelAllLater("));
        assertTrue(TestFiles.read("src/main/java/app/maya/MayaTaskLogic.java").contains("showCancelPlanned"));
    }
}
