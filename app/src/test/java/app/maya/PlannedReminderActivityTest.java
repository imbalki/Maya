package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** MUST 3: an Activity reminder opens as Planned with its day/time and cancels only that one id. */
public class PlannedReminderActivityTest {
    private static MayaChats.TaskInfo info(MayaChats.TaskState state) {
        return new MayaChats.TaskInfo("c1", "Old chat", state, false, false, MayaChats.PauseKind.NONE,
                false, "", Collections.singletonList("Old step"), 0, "OpenCode", "model", 100L, 200L, 300L, "");
    }

    @Test
    public void openedReminderShowsPlannedEvenWhenTheChatHasOlderMessages() {
        MayaChats.TaskInfo base = info(MayaChats.TaskState.DONE);
        Schedules.Later later = new Schedules.Later("rem123", 1_800_000_000_000L, "Call the plumber");
        later.remind = true;
        MayaChats.TaskInfo planned = MayaChats.plannedLater(base, later);
        assertNotNull(planned);
        assertEquals(MayaChats.TaskState.PLANNED, planned.state);
        assertEquals("Call the plumber", planned.title);
        assertFalse(planned.running);
        assertFalse(planned.paused);

        MayaTaskLogic.TaskButtons btns = MayaTaskLogic.buttonsFor(planned);
        assertEquals(MayaTaskLogic.Badge.PLANNED, btns.badge);
        assertTrue("Cancel reminder shows for the planned reminder", btns.showCancelPlanned);
        assertFalse("Done's See chat does not win", btns.showSeeConversation);
        assertFalse(btns.showStop);
        assertEquals(MayaTaskLogic.PauseAction.NONE, btns.pauseAction);
    }

    @Test
    public void cancellingRemovesOnlyThatReminderAndLeavesTheScheduleAndOthers() {
        Schedules.Plan plan = new Schedules.Plan();
        Sessions.Session chat = new Sessions.Session("c1", "opencode");
        chat.schedule = plan;
        Schedules.Later one = new Schedules.Later("one111", 1_800_000_000_000L, "One");
        Schedules.Later two = new Schedules.Later("two222", 1_800_000_100_000L, "Two");
        one.remind = true; two.remind = true;
        chat.later.addAll(Arrays.asList(one, two));

        assertSame(one, Schedules.laterInChat(chat, "one111"));
        assertNull(Schedules.laterInChat(chat, "missing"));
        Schedules.Later removed = Schedules.takeLater(chat, "one111");
        assertSame(one, removed);
        assertSame("the other reminder stays", two, chat.later.get(0));
        assertEquals(1, chat.later.size());
        assertSame("the recurring schedule is untouched", plan, chat.schedule);
    }

    @Test
    public void activityPassesTheReminderIdAndTaskScreenUsesExactCancel() throws Exception {
        String logic = TestFiles.read("src/main/java/app/maya/MayaTaskLogic.java");
        assertTrue(logic.contains("EXTRA_LATER_ID = \"later_id\""));

        String activity = TestFiles.read("src/main/java/app/maya/MayaActivityActivity.java");
        assertTrue(activity.contains("openTask(row.item.chatId, MayaActivityLogic.safe(row.item.laterId))"));
        assertTrue(activity.contains("i.putExtra(MayaTaskLogic.EXTRA_LATER_ID, laterId)"));

        String task = TestFiles.read("src/main/java/app/maya/MayaTaskActivity.java");
        assertTrue(task.contains("getStringExtra(MayaTaskLogic.EXTRA_LATER_ID)"));
        assertTrue(task.contains("Schedules.laterById(this, chatId, laterId)"));
        assertTrue(task.contains("MayaChats.plannedLater(info, plannedReminder)"));
        assertTrue(task.contains("R.string.maya_task_planned_when"));
        assertTrue(task.contains("Schedules.when(this, plannedReminder.at)"));
        assertTrue(task.contains("Schedules.cancelLaterById(this, chatId, laterId)"));
        assertFalse("never cancels every reminder in the chat", task.contains("cancelAllLater"));
        assertTrue(task.contains("if (plannedReminder != null)") && task.contains("btns.showCancelPlanned"));

        String sched = TestFiles.read("src/main/java/app/maya/Schedules.java");
        assertTrue(sched.contains("static Later laterInChat("));
        assertTrue(sched.contains("static Later takeLater("));
        assertTrue(sched.contains("static Later laterById("));
        assertFalse(sched.contains("cancelAllLater("));

        String chats = TestFiles.read("src/main/java/app/maya/MayaChats.java");
        assertTrue(chats.contains("static TaskInfo plannedLater("));
        assertTrue(TestFiles.read("src/main/res/values/strings_maya_screens.xml").contains("Planned for %1$s"));
    }
}
