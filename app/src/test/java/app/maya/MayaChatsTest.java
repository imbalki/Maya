package app.maya;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.*;

/** Unit tests for MayaChats' pure-Java logic: order, states, failure reasons, listener removal and empty states. */
public class MayaChatsTest {
    private static MayaChats.MsgInput msg(MayaChats.EntryKind kind, String text) {
        return new MayaChats.MsgInput(kind, text, false, false, false, false, false, "");
    }

    private static MayaChats.MsgInput cutError(String text) {
        return new MayaChats.MsgInput(MayaChats.EntryKind.ERROR, text, true, false, false, false, false, "");
    }

    private static MayaChats.MsgInput step(String text, boolean thought, boolean noteLine,
                                           boolean running, String ranEnd) {
        return new MayaChats.MsgInput(MayaChats.EntryKind.STEP, text, false, false, thought, noteLine, running, ranEnd);
    }

    @Test
    public void emptyStatesAndNullContextNeverCrash() {
        assertNull(MayaChats.read(null, "chat"));
        assertNull(MayaChats.runningTask(null));
        assertNull(MayaChats.runningTaskInfo(null));
        assertNull(MayaChats.currentChatId(null));
        assertNull(MayaChats.chat(null, "chat"));
        assertNull(MayaChats.task(null, "chat"));
        assertNull(MayaChats.taskDetail(null, "chat"));
        assertNull(MayaChats.failure(null, "chat"));

        assertFalse(MayaChats.send(null, "chat", "hello"));
        assertFalse(MayaChats.sendRequest(null, "hello").accepted);
        assertFalse(MayaChats.sendMessage(null, "chat", "hello").accepted);
        assertFalse(MayaChats.addInstruction(null, "chat", "wait").accepted);
        assertFalse(MayaChats.continueTask(null, "chat").accepted);
        assertFalse(MayaChats.dismissInterrupted(null, "chat"));
        assertFalse(MayaChats.stop(null, "chat"));
        assertEquals(0, MayaChats.stopAll(null));
        assertFalse(MayaChats.pause(null));
        assertFalse(MayaChats.resume(null));
        assertFalse(MayaChats.isPaused(null));
        assertEquals(0, MayaChats.waitingCardCount(null));
        assertFalse(MayaChats.openWaitingCard(null, null));

        assertTrue(MayaChats.chats(null).isEmpty());
        assertTrue(MayaChats.waitingCards(null).isEmpty());
        assertTrue(MayaChats.transcript(null, "chat").isEmpty());
        assertTrue(MayaChats.stepDetails(null, "chat").isEmpty());
        assertTrue(MayaChats.recentRuns(null, "chat").isEmpty());
        assertTrue(MayaChats.search(null, "query").isEmpty());
        assertTrue(MayaChats.activity(null).isEmpty());
        assertEquals("", MayaChats.stepOutput(null, "chat", 0, "out"));

        MayaChats.Status status = MayaChats.status(null);
        assertFalse(status.serviceOn);
        assertFalse(status.agentReady);
        assertFalse(status.paused);
        assertEquals(0, status.runningCount);
        assertEquals(0, status.waitingCardCount);
        assertFalse(status.emptyReason.isEmpty());
    }

    @Test
    public void pendingReplyCannotBeOpenedOrApprovedAsBubbleCard() {
        MayaChats.WaitingCard reply = new MayaChats.WaitingCard(
                MayaChats.CardKind.PENDING_REPLY, "chat1", "Sender", "Draft text", "SMS", false);
        assertFalse(MayaChats.openWaitingCard(null, reply));
    }

    @Test
    public void taskStatePrecedenceMatchesScreenExpectations() {
        assertEquals(MayaChats.TaskState.WAITING,
                MayaChats.resolveTaskState(true, true, true, false, "", true, false));
        assertEquals(MayaChats.TaskState.PAUSED,
                MayaChats.resolveTaskState(true, false, true, false, "", true, false));
        assertEquals(MayaChats.TaskState.RUNNING,
                MayaChats.resolveTaskState(true, false, false, false, "", true, false));
        assertEquals(MayaChats.TaskState.WAITING,
                MayaChats.resolveTaskState(false, true, false, true, "failed", true, false));
        assertEquals(MayaChats.TaskState.INTERRUPTED,
                MayaChats.resolveTaskState(false, false, false, true, "failed", true, false));
        assertEquals(MayaChats.TaskState.STOPPED,
                MayaChats.resolveTaskState(false, false, false, false, "stopped", true, false));
        assertEquals(MayaChats.TaskState.FAILED,
                MayaChats.resolveTaskState(false, false, false, false, "failed", true, false));
        assertEquals(MayaChats.TaskState.DONE,
                MayaChats.resolveTaskState(false, false, false, false, "", true, true));
        assertEquals(MayaChats.TaskState.PLANNED,
                MayaChats.resolveTaskState(false, false, false, false, "", false, true));
        assertEquals(MayaChats.TaskState.IDLE,
                MayaChats.resolveTaskState(false, false, false, false, "", false, false));
    }

    @Test
    public void effectiveOutcomeReadsPersistedMarkersOnlyAfterLastUserMessage() {
        List<MayaChats.MsgInput> oldFailure = Arrays.asList(
                msg(MayaChats.EntryKind.USER, "first"),
                cutError("old failure"),
                step("done", false, false, false, "failed"),
                msg(MayaChats.EntryKind.USER, "second"),
                msg(MayaChats.EntryKind.MAYA, "all good")
        );
        assertEquals("", MayaChats.effectiveOutcome(null, oldFailure));
        assertEquals("stopped", MayaChats.effectiveOutcome("stopped", oldFailure));

        List<MayaChats.MsgInput> cutAfterUser = Arrays.asList(
                msg(MayaChats.EntryKind.USER, "send note"),
                cutError("Helper stopped unexpectedly")
        );
        assertEquals("failed", MayaChats.effectiveOutcome(null, cutAfterUser));

        List<MayaChats.MsgInput> nonCutError = Arrays.asList(
                msg(MayaChats.EntryKind.USER, "hi"),
                msg(MayaChats.EntryKind.MAYA, "done"),
                msg(MayaChats.EntryKind.ERROR, "Transient send warning")
        );
        assertEquals("", MayaChats.effectiveOutcome(null, nonCutError));
    }

    @Test
    public void failureReasonCoversFailedStoppedInterruptedAndHungRuns() {
        List<MayaChats.MsgInput> failedMsgs = Arrays.asList(
                msg(MayaChats.EntryKind.USER, "open com.whatsapp"),
                step("Opening com.whatsapp", false, false, false, "failed"),
                cutError("Couldn't open com.whatsapp\nExit code 137")
        );
        MayaChats.FailureInfo failed = MayaChats.classifyFailure(
                "c1", "WhatsApp task", false, null, false, null, failedMsgs, 100L,
                "Interrupted", "Failed fallback", "Stopped fallback");
        assertNotNull(failed);
        assertEquals("failed", failed.outcome);
        assertFalse(failed.interrupted);
        assertFalse(failed.canContinue);
        assertEquals("Couldn't open WhatsApp", failed.reason);
        assertTrue(failed.detail.contains("Exit code 137"));

        List<MayaChats.MsgInput> interruptedMsgs = Arrays.asList(
                msg(MayaChats.EntryKind.USER, "make a note"),
                step("Android closed Maya while working", false, false, false, "")
        );
        MayaChats.FailureInfo interrupted = MayaChats.classifyFailure(
                "c2", "Note task", false, null, true, null, interruptedMsgs, 200L,
                "Interrupted fallback", "Failed fallback", "Stopped fallback");
        assertNotNull(interrupted);
        assertEquals("interrupted", interrupted.outcome);
        assertTrue(interrupted.interrupted);
        assertTrue(interrupted.canContinue);
        assertEquals("Android closed Maya while working", interrupted.reason);

        MayaChats.FailureInfo stopped = MayaChats.classifyFailure(
                "c3", "Stopped task", false, "stopped", false, null,
                Collections.<MayaChats.MsgInput>emptyList(), 300L,
                "Interrupted", "Failed", "Stopped before finishing.");
        assertNotNull(stopped);
        assertEquals("stopped", stopped.outcome);
        assertEquals("Stopped before finishing.", stopped.reason);

        MayaChats.FailureInfo hung = MayaChats.classifyFailure(
                "c4", "Hung task", true, null, false, "No answer from model\nTimed out",
                Collections.<MayaChats.MsgInput>emptyList(), 400L,
                "Interrupted", "Failed", "Stopped");
        assertNotNull(hung);
        assertEquals("No answer from model", hung.reason);

        assertNull(MayaChats.classifyFailure(
                "c5", "Running task", true, null, false, null,
                Collections.<MayaChats.MsgInput>emptyList(), 500L,
                "Interrupted", "Failed", "Stopped"));
    }

    @Test
    public void currentStepAndStepsDoneSkipThoughtsNotesAndPreviousTurns() {
        List<MayaChats.MsgInput> msgs = Arrays.asList(
                msg(MayaChats.EntryKind.USER, "old turn"),
                step("Old step", false, false, false, ""),
                msg(MayaChats.EntryKind.USER, "new turn"),
                step("thinking text", true, false, false, ""),
                step("Opening com.whatsapp", false, false, false, ""),
                step("Added while working", false, true, false, ""),
                step("Typing message", false, false, true, "")
        );
        assertEquals("Typing message", MayaChats.currentStepText(true, false, "", msgs));
        assertEquals("Waiting for your answer", MayaChats.currentStepText(true, true, "Typing", msgs));
        assertEquals("", MayaChats.currentStepText(false, false, "Typing", msgs));
        assertEquals(Collections.singletonList("Opening WhatsApp"), MayaChats.stepsDoneText(msgs));
    }

    @Test
    public void activityFeedOrdersRunningDoneAndPlannedProperly() {
        MayaChats.ActivityItem r1 = new MayaChats.ActivityItem(
                MayaChats.ActivityKind.RUNNING, "r1", "Later", "", MayaChats.TaskState.RUNNING, 200L, false, false, null);
        MayaChats.ActivityItem r2 = new MayaChats.ActivityItem(
                MayaChats.ActivityKind.RUNNING, "r2", "Waiting", "", MayaChats.TaskState.WAITING, 100L, false, true, null);
        MayaChats.ActivityItem d1 = new MayaChats.ActivityItem(
                MayaChats.ActivityKind.DONE, "d1", "Older", "", MayaChats.TaskState.DONE, 10L, false, false, null);
        MayaChats.ActivityItem d2 = new MayaChats.ActivityItem(
                MayaChats.ActivityKind.DONE, "d2", "Newer", "", MayaChats.TaskState.DONE, 50L, false, false, null);
        MayaChats.ActivityItem p1 = new MayaChats.ActivityItem(
                MayaChats.ActivityKind.PLANNED, "p1", "Paused", "", MayaChats.TaskState.PLANNED, 0L, true, false, null);
        MayaChats.ActivityItem p2 = new MayaChats.ActivityItem(
                MayaChats.ActivityKind.PLANNED, "p2", "Later today", "", MayaChats.TaskState.PLANNED, 900L, false, false, null);
        MayaChats.ActivityItem p3 = new MayaChats.ActivityItem(
                MayaChats.ActivityKind.PLANNED, "p3", "Soon", "", MayaChats.TaskState.PLANNED, 300L, false, false, null);

        MayaChats.ActivityFeed feed = MayaChats.buildActivityFeed(
                Arrays.asList(r1, r2),
                Collections.<MayaChats.ActivityItem>emptyList(),
                Arrays.asList(d1, d2),
                Arrays.asList(p1, p2, p3));

        assertEquals(Arrays.asList("r2", "r1"), ids(feed.running));
        assertEquals(Arrays.asList("d2", "d1"), ids(feed.done));
        assertEquals(Arrays.asList("p3", "p2", "p1"), ids(feed.planned));
    }

    @Test
    public void searchFindsTitleAndMessagesSkipsIncognitoAndOrdersNewestFirst() {
        MayaChats.SearchDoc older = new MayaChats.SearchDoc("c1", "Groceries", false, false, 100L,
                MayaChats.TaskState.DONE, Arrays.asList(
                msg(MayaChats.EntryKind.USER, "Buy milk"),
                msg(MayaChats.EntryKind.MAYA, "Added milk to your list")));
        MayaChats.SearchDoc newer = new MayaChats.SearchDoc("c2", "Milk reminder", true, false, 200L,
                MayaChats.TaskState.DONE, Collections.singletonList(
                msg(MayaChats.EntryKind.USER, "Remember tomorrow")));
        MayaChats.SearchDoc secret = new MayaChats.SearchDoc("c3", "Milk secret", false, true, 999L,
                MayaChats.TaskState.DONE, Collections.singletonList(
                msg(MayaChats.EntryKind.USER, "Private milk note")));
        MayaChats.SearchDoc empty = new MayaChats.SearchDoc("c4", "Milk empty", false, false, 1000L,
                MayaChats.TaskState.IDLE, Collections.<MayaChats.MsgInput>emptyList());

        List<MayaChats.SearchHit> hits = MayaChats.searchDocs(
                Arrays.asList(older, newer, secret, empty), "  milk ", Locale.ENGLISH);
        assertEquals(2, hits.size());
        assertEquals("c2", hits.get(0).chatId);
        assertTrue(hits.get(0).matchedInTitle);
        assertTrue(hits.get(0).archived);
        assertEquals(-1, hits.get(0).messageIndex);

        assertEquals("c1", hits.get(1).chatId);
        assertEquals(2, hits.get(1).matchCount);
        assertEquals(1, hits.get(1).messageIndex);
        assertFalse(hits.get(1).fromUser);
        assertTrue(hits.get(1).snippet.toLowerCase(Locale.ENGLISH).contains("milk"));

        assertTrue(MayaChats.searchDocs(Collections.singletonList(older), "   ", Locale.ENGLISH).isEmpty());

        StringBuilder longText = new StringBuilder();
        for (int i = 0; i < 40; i++) longText.append("word").append(i).append(' ');
        longText.append("targetphrase");
        for (int i = 0; i < 40; i++) longText.append(" after").append(i);
        String snippet = MayaChats.around(longText.toString(), "targetphrase", Locale.ENGLISH);
        assertTrue(snippet.startsWith("…"));
        assertTrue(snippet.endsWith("…"));
        assertTrue(snippet.contains("targetphrase"));
    }

    @Test
    public void buildActivityFeedHandlesNullLists() {
        MayaChats.ActivityFeed empty = MayaChats.buildActivityFeed(null, null, null, null);
        assertTrue(empty.isEmpty());
    }

    @Test
    public void listenerRegistryAttachesDetachesAndAllowsSelfRemoval() {
        final int[] active = {0};
        final int[] empty = {0};
        final List<String> calls = new ArrayList<>();
        final MayaChats.ListenerRegistry<MayaChats.Listener> reg = new MayaChats.ListenerRegistry<>(
                new Runnable() {
                    @Override
                    public void run() {
                        active[0]++;
                    }
                },
                new Runnable() {
                    @Override
                    public void run() {
                        empty[0]++;
                    }
                });

        final MayaChats.Listener[] self = new MayaChats.Listener[1];
        self[0] = new MayaChats.Listener() {
            @Override
            public void onChanged() {
                calls.add("self");
                reg.remove(self[0]);
            }
        };
        MayaChats.Listener other = new MayaChats.Listener() {
            @Override
            public void onChanged() {
                calls.add("other");
            }
        };

        assertTrue(reg.add(self[0]));
        assertFalse(reg.add(self[0]));
        assertTrue(reg.add(other));
        assertEquals(1, active[0]);
        assertEquals(2, reg.size());

        for (MayaChats.Listener l : reg.snapshot()) l.onChanged();
        assertEquals(Arrays.asList("self", "other"), calls);
        assertEquals(1, reg.size());
        assertEquals(0, empty[0]);

        assertTrue(reg.remove(other));
        assertFalse(reg.remove(other));
        assertEquals(0, reg.size());
        assertEquals(1, empty[0]);

        calls.clear();
        for (MayaChats.Listener l : reg.snapshot()) l.onChanged();
        assertTrue(calls.isEmpty());
    }

    private static List<String> ids(List<MayaChats.ActivityItem> items) {
        List<String> out = new ArrayList<>(items.size());
        for (MayaChats.ActivityItem item : items) out.add(item.chatId);
        return out;
    }
}
