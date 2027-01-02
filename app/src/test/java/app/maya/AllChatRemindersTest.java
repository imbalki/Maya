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

/** Fault 7: list and cancel scheduled reminders in every chat, only on the user's own request, with candidates to ask. */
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
    public void listAndMatchesCoverEveryChatButNotWhenRestricted() {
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

        assertFalse(Schedules.restrictedReminderRun(one, false));
        assertTrue(Schedules.restrictedReminderRun(one, true));
        one.scheduledRun = true;
        assertTrue(Schedules.restrictedReminderRun(one, false));
        one.scheduledRun = false;
        one.parent = "parent";
        assertTrue("helper/team child chats stay in their own chat", Schedules.restrictedReminderRun(one, false));

        Sessions.Session normal = chat("chat-n", "Normal", a);
        assertEquals(2, Schedules.visibleChats(all, normal, false).size());
        assertEquals(1, Schedules.visibleChats(Arrays.asList(normal, one), one, true).size());
        String own = Schedules.listFor(one, all, true);
        assertTrue(own, own.contains("abc123"));
        assertFalse("restricted list hides other chats", own.contains("def456"));
    }

    @Test
    public void cancelOnlyWhenTheUsersOwnRequestSaysSoAndQuestionsNeverCancel() {
        assertTrue(Schedules.explicitCancelRequest("Cancel the reminder to call Sam"));
        assertTrue(Schedules.explicitCancelRequest("delete my reminder please"));
        assertTrue(Schedules.explicitCancelRequest("remove it"));
        assertFalse(Schedules.explicitCancelRequest("What reminders do I have?"));
        assertFalse(Schedules.explicitCancelRequest("Change the reminder to 6 pm"));
        assertFalse("page text alone is not a user request", Schedules.explicitCancelRequest(""));
        assertFalse("cancel my order is not about a reminder", Schedules.explicitCancelRequest("cancel my order"));

        Schedules.Later a = later("water123", 1_800_000_000_000L, "Drink water", true);
        Schedules.Later b = later("walk123", 1_800_000_100_000L, "Walk the dog", true);
        Sessions.Session one = chat("chat-one", "Daily", a, b);
        List<Sessions.Session> all = Arrays.asList(one);

        List<Schedules.Scheduled> exact = Schedules.matches(all, "water123");
        assertEquals(1, exact.size());
        assertSame(a, exact.get(0).later);

        List<Schedules.Scheduled> multi = Schedules.matches(all, "daily");
        assertEquals("both reminders match the chat words", 2, multi.size());
        List<Schedules.Scheduled> byWords = Schedules.matches(all, "drink water");
        assertEquals(1, byWords.size());
        String candidates = Schedules.candidatesReply(multi, "daily");
        assertTrue(candidates, candidates.contains("Nothing was cancelled"));
        assertTrue(candidates, candidates.contains("Ask the user which one"));

        String none = Schedules.noMatchReply("nope");
        assertTrue(none, none.contains("couldn't find it"));
        assertTrue(none, none.contains("Nothing was cancelled"));
        assertTrue(none, none.contains("Clock or Calendar"));

        String payload = Schedules.confirmPayload(exact.get(0));
        assertTrue(payload.startsWith(Schedules.CONFIRM_PREFIX));
        String summary = Schedules.cancelCardSummary(exact.get(0));
        assertTrue(summary, summary.contains("Drink water"));
        assertNotNull(summary);

        String line = Schedules.cancelledLine(exact.get(0));
        assertTrue(line, line.contains("Cancelled water123"));
        assertTrue(line, line.contains("reminder"));
        assertTrue(line, line.contains("Daily"));
        assertTrue(line, line.contains("Clock and Calendar were not touched"));
    }

    @Test
    public void toolsRequireOwnRequestOrApprovalCardAndBlockCrossChatRestrictedRuns() throws Exception {
        String sched = TestFiles.read("src/main/java/app/maya/Schedules.java");
        assertTrue(sched.contains("explicitCancelRequest(hub.ownRequest(s))"));
        assertTrue(sched.contains("restrictedReminderRun(s, Triggers.ruleRun(chat))"));
        assertTrue(sched.contains("visibleChats(hub.sessions.all, s, restricted)"));
        assertTrue(sched.contains("found.size() > 1"));
        assertTrue(sched.contains("confirmedCancel("));
        assertFalse("model's boolean is no longer trusted", sched.contains("user_requested"));

        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue(hub.contains("String ownRequest(Sessions.Session s)"));

        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue(tools.contains("Schedules.CONFIRM_PREFIX"));
        assertTrue(tools.contains("MayaCards.next(MayaCards.Action.DELETE)"));
        assertTrue(tools.contains("Schedules.confirmedCancel(svc, chat, targetChat, targetId)"));
        assertTrue(tools.contains("cancel, delete or remove a reminder"));
        assertFalse(tools.contains("user_requested"));
        assertTrue(tools.contains("touch Clock alarms or Calendar events"));

        String chats = TestFiles.read("src/main/java/app/maya/MayaChats.java");
        assertTrue(chats.contains("later.id"));
        assertTrue(chats.contains("final String laterId;"));
    }
}
