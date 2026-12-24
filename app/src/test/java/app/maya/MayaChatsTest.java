package app.maya;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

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
        assertEquals("", MayaChats.readStepOutput(null, "chat/run/w1.json", "out"));
        assertEquals(MayaChats.PauseKind.NONE, MayaChats.pauseKind(null));

        MayaChats.Status status = MayaChats.status(null);
        assertFalse(status.serviceOn);
        assertFalse(status.agentReady);
        assertFalse(status.paused);
        assertEquals(MayaChats.PauseKind.NONE, status.pauseKind);
        assertEquals(0, status.runningCount);
        assertEquals(0, status.waitingCardCount);
        assertFalse(status.emptyReason.isEmpty());
    }

    @Test
    public void pauseOwnershipOnlyResumesOurOwnUninterruptedPause() {
        MayaChats.PauseOwnership owner = new MayaChats.PauseOwnership();
        assertEquals(MayaChats.PauseKind.NONE, owner.kind(false, 0));
        assertFalse(owner.canResume(false, 0));

        // External pause (touch, call, browser or bubble): never ours to resume.
        assertEquals(MayaChats.PauseKind.OTHER, owner.kind(true, 1));
        assertFalse(owner.canResume(true, 1));

        // Our pause: we may resume while token matches.
        owner.markOwned(2);
        assertEquals(MayaChats.PauseKind.OWN, owner.kind(true, 2));
        assertTrue(owner.canResume(true, 2));

        // Resumed elsewhere, then paused again for safety: ownership must be gone.
        assertEquals(MayaChats.PauseKind.NONE, owner.kind(false, 0));
        assertEquals(MayaChats.PauseKind.OTHER, owner.kind(true, 3));
        assertFalse(owner.canResume(true, 3));

        // Even if the same numeric token were ever observed after clearing, it is not ours.
        assertEquals(MayaChats.PauseKind.OTHER, owner.kind(true, 2));
        assertFalse(owner.canResume(true, 2));

        // Pure helper sanity checks.
        assertEquals(MayaChats.PauseKind.OWN, MayaChats.resolvePauseKind(true, 7, 7));
        assertEquals(MayaChats.PauseKind.OTHER, MayaChats.resolvePauseKind(true, 7, 8));
        assertEquals(MayaChats.PauseKind.NONE, MayaChats.resolvePauseKind(false, 7, 7));
        assertFalse(MayaChats.canResumePause(true, 0, 1));
        assertTrue(MayaChats.canResumePause(true, 4, 4));
    }

    @Test
    public void autoWaitingIsWaitingAndUnknownOutcomeNeverReadsAsDone() {
        assertEquals(MayaChats.TaskState.WAITING,
                MayaChats.resolveTaskState(false, false, true, false, false, "", true, false));
        assertEquals(MayaChats.TaskState.UNKNOWN,
                MayaChats.resolveTaskState(false, false, false, false, false, "unexpected", true, false));
        assertEquals(MayaChats.TaskState.UNKNOWN,
                MayaChats.resolveTaskState(false, false, false, false, false, "cancelled", true, false));
        assertEquals(MayaChats.TaskState.DONE,
                MayaChats.resolveTaskState(false, false, false, false, false, "done", true, false));
        assertEquals(MayaChats.TaskState.DONE,
                MayaChats.resolveTaskState(false, false, false, false, false, "success", true, false));
        assertEquals(MayaChats.TaskState.DONE,
                MayaChats.resolveTaskState(false, false, false, false, false, "", true, false));
    }

    @Test
    public void visibilityRulesHideIncognitoAndChildChatsEverywhere() {
        // Incognito is hidden even when running, auto-waiting, or planned.
        assertFalse(MayaChats.isVisibleInLists(false, true, false, true, false, true, false));
        assertFalse(MayaChats.isVisibleInLists(false, true, false, false, true, true, false));
        assertFalse(MayaChats.isVisibleInLists(false, true, false, false, false, false, true));
        assertFalse(MayaChats.isVisibleInLists(false, true, false, false, false, true, false));
        assertFalse(MayaChats.isSearchable(false, true, true));

        // Child chats are hidden from lists, Activity, and Search.
        assertFalse(MayaChats.isVisibleInLists(true, false, false, true, false, true, false));
        assertFalse(MayaChats.isVisibleInLists(true, false, false, false, false, false, true));
        assertFalse(MayaChats.isVisibleInLists(true, false, false, false, false, true, false));
        assertFalse(MayaChats.isSearchable(true, false, true));

        // Normal top-level chats follow expected rules.
        assertTrue(MayaChats.isVisibleInLists(false, false, false, true, false, false, false));
        assertTrue(MayaChats.isVisibleInLists(false, false, true, false, true, true, false));
        assertTrue(MayaChats.isVisibleInLists(false, false, true, false, false, false, true));
        assertFalse(MayaChats.isVisibleInLists(false, false, true, false, false, true, false));
        assertTrue(MayaChats.isSearchable(false, false, true));
        assertFalse(MayaChats.isSearchable(false, false, false));

        // Search excludes hidden child chats even if title and message match.
        MayaChats.SearchDoc child = new MayaChats.SearchDoc("child1", "Milk child", true, false, false,
                900L, MayaChats.TaskState.DONE, Collections.singletonList(
                msg(MayaChats.EntryKind.USER, "milk task")));
        MayaChats.SearchDoc visible = new MayaChats.SearchDoc("top1", "Milk list", false, false, false,
                100L, MayaChats.TaskState.DONE, Collections.singletonList(
                msg(MayaChats.EntryKind.USER, "buy milk")));
        List<MayaChats.SearchHit> hits = MayaChats.searchDocs(
                Arrays.asList(child, visible), "milk", Locale.ENGLISH);
        assertEquals(1, hits.size());
        assertEquals("top1", hits.get(0).chatId);
    }

    @Test
    public void waitingExtraListenersDoNotReplaceBuddyListener() {
        Runnable buddy = () -> {
        };
        Runnable maya = () -> {
        };
        Runnable previous = Waiting.listener;
        try {
            Waiting.listener = buddy;
            Waiting.addListener(maya);
            assertSame(buddy, Waiting.listener);
            Waiting.removeListener(maya);
            assertSame(buddy, Waiting.listener);
        } finally {
            Waiting.listener = previous;
        }
    }

    @Test
    public void pendingReplyCannotBeOpenedOrApprovedAsBubbleCard() {
        MayaChats.WaitingCard reply = new MayaChats.WaitingCard(
                MayaChats.CardKind.PENDING_REPLY, "chat1", "Sender", "Draft text", "SMS", false);
        assertFalse(MayaChats.openWaitingCard(null, reply));
        assertFalse(MayaChats.openWaitingReply(null, reply));
        assertFalse(MayaChats.openWaitingReply(null, null));
        MayaChats.WaitingCard approval = new MayaChats.WaitingCard(
                MayaChats.CardKind.APPROVAL, "chat1", "Sender", "Send?", "SMS", true);
        assertFalse("Only pending replies go to the waiting-replies screen",
                MayaChats.openWaitingReply(null, approval));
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
    public void activityGateExcludesPrivateAndHiddenChatsFromEveryGroup() {
        // Running, auto-waiting, finished-with-messages and planned private chats are all excluded.
        assertFalse(MayaChats.isVisibleInActivity(false, true, false, true, false, true, true));
        assertFalse(MayaChats.isVisibleInActivity(false, true, false, false, true, true, true));
        assertFalse(MayaChats.isVisibleInActivity(false, true, false, false, false, true, true));
        assertFalse(MayaChats.isVisibleInActivity(false, true, false, false, false, false, true));
        // Hidden child chats (parent set) are excluded from every group too.
        assertFalse(MayaChats.isVisibleInActivity(true, false, false, true, false, true, true));
        assertFalse(MayaChats.isVisibleInActivity(true, false, false, false, true, true, true));
        assertFalse(MayaChats.isVisibleInActivity(true, false, false, false, false, true, true));
        assertFalse(MayaChats.isVisibleInActivity(true, false, false, false, false, false, true));
        // Ordinary chats still appear in running, auto-waiting, finished and planned groups.
        assertTrue(MayaChats.isVisibleInActivity(false, false, false, true, false, false, false));
        assertTrue(MayaChats.isVisibleInActivity(false, false, false, false, true, false, false));
        assertTrue(MayaChats.isVisibleInActivity(false, false, false, false, false, true, false));
        assertTrue(MayaChats.isVisibleInActivity(false, false, false, false, false, false, true));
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
    public void failedAndNotDoneStepsNeverCountAsDone() {
        MayaChats.MsgInput done = step("Opening WhatsApp", false, false, false, "");
        MayaChats.MsgInput notDone = new MayaChats.MsgInput(MayaChats.EntryKind.STEP, "Tap the send button",
                false, true, false, false, false, "");
        MayaChats.MsgInput workFailed = new MayaChats.MsgInput(MayaChats.EntryKind.STEP, "Send the message",
                false, false, false, false, false, "", true);
        MayaChats.MsgInput running = step("Typing a message", false, false, true, "");
        MayaChats.MsgInput thought = step("thinking text", true, false, false, "");
        MayaChats.MsgInput oldTurn = step("Old step", false, false, false, "");
        List<MayaChats.MsgInput> msgs = Arrays.asList(
                msg(MayaChats.EntryKind.USER, "send it"),
                done, notDone, workFailed, running, thought);

        // A tick means done: only the genuinely finished step is in stepsDone.
        assertEquals(Collections.singletonList("Opening WhatsApp"), MayaChats.stepsDoneText(msgs));
        // Failed or not-done steps have their own list for the screens to mark with their own words.
        assertEquals(Arrays.asList("Tap the send button", "Send the message"),
                MayaChats.stepsFailedText(msgs));

        List<MayaChats.MsgInput> withOld = Arrays.asList(
                msg(MayaChats.EntryKind.USER, "first"),
                oldTurn,
                msg(MayaChats.EntryKind.USER, "second"),
                done, notDone);
        assertEquals(Collections.singletonList("Opening WhatsApp"), MayaChats.stepsDoneText(withOld));
        assertEquals(Collections.singletonList("Tap the send button"), MayaChats.stepsFailedText(withOld));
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

    @Test
    public void pauseOwnershipRejectsSameTokenOnRestartedServiceInstance() {
        Object service1 = new Object();
        Object service2 = new Object();
        MayaChats.PauseOwnership owner = new MayaChats.PauseOwnership();

        owner.markOwned(service1, 1);
        assertEquals(MayaChats.PauseKind.OWN, owner.kind(service1, true, 1));
        assertTrue(owner.canResume(service1, true, 1));

        // Service restarted: new instance hands out token 1 again -> must NOT match old ownership.
        assertEquals(MayaChats.PauseKind.OTHER, owner.kind(service2, true, 1));
        assertFalse(owner.canResume(service2, true, 1));
        // Even checking service1 again after mismatch is cleared.
        assertFalse(owner.canResume(service1, true, 1));

        assertEquals(MayaChats.PauseKind.OWN, MayaChats.resolvePauseKind(service1, service1, true, 3, 3));
        assertEquals(MayaChats.PauseKind.OTHER, MayaChats.resolvePauseKind(service1, service2, true, 3, 3));
        assertEquals(MayaChats.PauseKind.NONE, MayaChats.resolvePauseKind(service1, service1, false, 3, 3));
        assertFalse(MayaChats.canResumePause(service1, null, true, 3, 3));
    }

    @Test
    public void privateCardsKeepRowWithPlainTitleAndNoLeakedDetailsIncludingMembers() {
        java.util.Map<String, Boolean> incog = new java.util.HashMap<>();
        java.util.Map<String, String> parent = new java.util.HashMap<>();
        incog.put("priv", true);
        incog.put("member", false);
        parent.put("member", "priv");
        incog.put("helper", false);
        parent.put("helper", "member");
        incog.put("normal", false);
        incog.put("normalChild", false);
        parent.put("normalChild", "normal");
        // Cycle guard
        parent.put("cycA", "cycB");
        parent.put("cycB", "cycA");
        incog.put("cycA", false);
        incog.put("cycB", false);

        assertTrue(MayaChats.isPrivateChain("priv", incog, parent));
        assertTrue(MayaChats.isPrivateChain("member", incog, parent));
        // A helper two levels below the private chat is still private.
        assertTrue(MayaChats.isPrivateChain("helper", incog, parent));
        assertFalse(MayaChats.isPrivateChain("normal", incog, parent));
        assertFalse(MayaChats.isPrivateChain("normalChild", incog, parent));
        assertFalse(MayaChats.isPrivateChain("cycA", incog, parent));
        assertFalse(MayaChats.isPrivateChain(null, incog, parent));
        // Unknown chat ids are not private in the chain check (screens treat unknown as secure themselves).
        assertFalse(MayaChats.isPrivateChain("missing", incog, parent));
        assertFalse(MayaChats.isPrivateChain("", incog, parent));

        MayaChats.WaitingCard privCard = MayaChats.makeWaitingCard(
                MayaChats.CardKind.APPROVAL, "member", "Secret Alice", "Send password 123", "Laptop", true, true);
        assertTrue(privCard.isPrivate);
        assertEquals("member", privCard.chatId);
        assertEquals(MayaChats.PRIVATE_CARD_TITLE, privCard.title);
        assertEquals("", privCard.text);
        assertEquals("", privCard.from);
        assertTrue(privCard.canOpenInBubble);

        MayaChats.WaitingCard publicCard = MayaChats.makeWaitingCard(
                MayaChats.CardKind.APPROVAL, "normal", "Grocery chat", "Buy milk?", "Phone", true, false);
        assertFalse(publicCard.isPrivate);
        assertEquals("Grocery chat", publicCard.title);
        assertEquals("Buy milk?", publicCard.text);
        assertEquals("Phone", publicCard.from);
    }

    @Test
    public void stepOutputPrefersInMemoryOverStaleOrMissingFile() {
        assertEquals("chat1", MayaChats.stepRefChatId("chat1/1234/w5.json"));
        assertNull(MayaChats.stepRefChatId("../secret/w1.json"));
        assertNull(MayaChats.stepRefChatId("/abs/w1.json"));
        assertNull(MayaChats.stepRefChatId("chat1\\w1.json"));
        assertNull(MayaChats.stepRefChatId("noslash"));
        assertNull(MayaChats.stepRefChatId(""));

        // In-memory wins over both missing and stale disk files.
        assertEquals("live output", MayaChats.resolveStepOutput(true, "live output", false, ""));
        assertEquals("live output", MayaChats.resolveStepOutput(true, "live output", true, "stale disk"));
        assertEquals("", MayaChats.resolveStepOutput(true, "", true, "stale disk"));
        // File used only when not in memory.
        assertEquals("disk output", MayaChats.resolveStepOutput(false, "", true, "disk output"));
        assertEquals("", MayaChats.resolveStepOutput(false, "", false, ""));

        // Three-state contract: IN_MEMORY, NOT_IN_MEMORY, TIMED_OUT (null = not ready, ask again; "" = no output).
        assertEquals("live output", MayaChats.resolveStepOutput(
                MayaChats.LiveOutputState.IN_MEMORY, "live output", true, "stale disk"));
        assertEquals("", MayaChats.resolveStepOutput(
                MayaChats.LiveOutputState.IN_MEMORY, "", true, "stale disk"));
        assertEquals("disk output", MayaChats.resolveStepOutput(
                MayaChats.LiveOutputState.NOT_IN_MEMORY, "", true, "disk output"));
        assertEquals("", MayaChats.resolveStepOutput(
                MayaChats.LiveOutputState.NOT_IN_MEMORY, "", false, ""));
        assertNull(MayaChats.resolveStepOutput(
                MayaChats.LiveOutputState.TIMED_OUT, "", true, "stale disk"));
        assertNull(MayaChats.resolveStepOutput(
                MayaChats.LiveOutputState.TIMED_OUT, "", false, ""));
    }

    @Test
    public void stepOutputNeverReadsDiskOnMainThread() {
        // Main thread with memory: returns live value (even if empty or disk has stale copy).
        assertEquals("live output", MayaChats.resolveStepOutput(
                true, MayaChats.LiveOutputState.IN_MEMORY, "live output", true, "stale disk"));
        assertEquals("", MayaChats.resolveStepOutput(
                true, MayaChats.LiveOutputState.IN_MEMORY, "", true, "stale disk"));
        // Main thread without memory: returns null ("read this from a background thread") without touching disk.
        assertNull(MayaChats.resolveStepOutput(
                true, MayaChats.LiveOutputState.NOT_IN_MEMORY, "", true, "disk output"));
        assertNull(MayaChats.resolveStepOutput(
                true, MayaChats.LiveOutputState.NOT_IN_MEMORY, "", false, ""));
        // Background thread without memory: reads disk copy, or "" when missing.
        assertEquals("disk output", MayaChats.resolveStepOutput(
                false, MayaChats.LiveOutputState.NOT_IN_MEMORY, "", true, "disk output"));
        assertEquals("", MayaChats.resolveStepOutput(
                false, MayaChats.LiveOutputState.NOT_IN_MEMORY, "", false, ""));
        // Time-out: returns null on background or main thread without touching disk.
        assertNull(MayaChats.resolveStepOutput(
                false, MayaChats.LiveOutputState.TIMED_OUT, "", true, "stale disk"));
        assertNull(MayaChats.resolveStepOutput(
                true, MayaChats.LiveOutputState.TIMED_OUT, "", true, "stale disk"));
    }

    @Test
    public void waitingDispatchIsolatesThrowsAndSkipsRemovedListeners() {
        List<String> calls = new ArrayList<>();
        Runnable previous = Waiting.listener;
        Runnable buddy = () -> calls.add("buddy");
        Runnable throwing = () -> {
            calls.add("throwing");
            throw new IllegalStateException("boom");
        };
        final Runnable[] removedDuringDispatch = new Runnable[1];
        Runnable remover = () -> {
            calls.add("remover");
            Waiting.removeListener(removedDuringDispatch[0]);
        };
        removedDuringDispatch[0] = () -> calls.add("removed");
        Runnable survivor = () -> calls.add("survivor");
        try {
            Waiting.listener = buddy;
            Waiting.addListener(throwing);
            Waiting.addListener(remover);
            Waiting.addListener(removedDuringDispatch[0]);
            Waiting.addListener(survivor);

            // Remove one listener before dispatch happens: it must not be called.
            Runnable removedBefore = () -> calls.add("removedBefore");
            Waiting.addListener(removedBefore);
            Waiting.removeListener(removedBefore);

            Waiting.dispatchCurrentListeners();
            assertEquals(Arrays.asList("buddy", "throwing", "remover", "survivor"), calls);
        } finally {
            Waiting.removeListener(throwing);
            Waiting.removeListener(remover);
            Waiting.removeListener(removedDuringDispatch[0]);
            Waiting.removeListener(survivor);
            Waiting.listener = previous;
        }
    }

    @Test
    public void pendingReplyCountsAsWaitingBeforeStateAndChatIdsAreCollected() {
        MayaChats.WaitingCard reply = MayaChats.makeWaitingCard(MayaChats.CardKind.PENDING_REPLY,
                "c1", "Sender", "Draft", "SMS", false, false, "rule1|SMS|Sender", 10L);
        MayaChats.WaitingCard privateReply = MayaChats.makeWaitingCard(MayaChats.CardKind.PENDING_REPLY,
                "priv", "Sender", "Draft", "SMS", false, true, "rule2|SMS|Sender", 20L);
        MayaChats.WaitingCard approval = MayaChats.makeWaitingCard(MayaChats.CardKind.APPROVAL,
                "c3", "Title", "text", "from", true, false);
        MayaChats.WaitingCard emptyChat = MayaChats.makeWaitingCard(MayaChats.CardKind.PENDING_REPLY,
                "  ", "Sender", "Draft", "SMS", false, false, "rule3|SMS|Sender", 30L);
        Set<String> ids = MayaChats.pendingReplyChats(
                Arrays.asList(reply, null, privateReply, approval, emptyChat));
        assertEquals(2, ids.size());
        assertTrue(ids.contains("c1"));
        assertTrue(ids.contains("priv"));
        assertTrue(MayaChats.pendingReplyChats(null).isEmpty());

        // Pending reply plus DONE, FAILED or RUNNING history resolves to WAITING before rows are built.
        assertEquals(MayaChats.TaskState.WAITING, MayaChats.activitySessionState(false, false, true,
                false, false, false, "done", true, false));
        assertEquals(MayaChats.TaskState.WAITING, MayaChats.activitySessionState(false, false, true,
                false, false, false, "failed", true, false));
        assertEquals(MayaChats.TaskState.WAITING, MayaChats.activitySessionState(true, false, true,
                false, false, false, "", true, false));
        assertEquals(MayaChats.TaskState.WAITING, MayaChats.activitySessionState(false, false, true,
                true, false, false, "", true, false));
        // Without a pending reply the same histories stay truthful.
        assertEquals(MayaChats.TaskState.RUNNING, MayaChats.activitySessionState(true, false, false,
                false, false, false, "", true, false));
        assertEquals(MayaChats.TaskState.DONE, MayaChats.activitySessionState(false, false, false,
                false, false, false, "done", true, false));
        assertEquals(MayaChats.TaskState.FAILED, MayaChats.activitySessionState(false, false, false,
                false, false, false, "failed", true, false));
        assertEquals(MayaChats.TaskState.WAITING, MayaChats.activitySessionState(false, true, false,
                false, false, false, "done", true, false));
    }

    @Test
    public void waitingReplyOpensOnlyWhenTheExactReplyIsStillWaiting() {
        FakeContext fake = new FakeContext();
        Waiting.Item live = new Waiting.Item();
        live.key = "rule1|SMS|Sender";
        live.pkg = "com.example.sms";
        live.app = "SMS";
        live.who = "Sender";
        live.chat = "c1";
        live.draft = "On my way";
        live.at = 500L;

        MayaChats.WaitingCard card = MayaChats.makeWaitingCard(MayaChats.CardKind.PENDING_REPLY,
                "c1", "Sender", "On my way", "SMS", false, false, "rule1|SMS|Sender", 500L);
        assertEquals("rule1|SMS|Sender", card.waitKey);
        assertEquals(500L, card.waitAt);
        assertTrue(MayaChats.waitingReplyStillLive(card, live));

        // Live reply: opens Buddy's waiting screen once and never sends or changes anything.
        assertTrue(MayaChats.openWaitingReplyIfLive(fake, card, live));
        assertEquals(1, fake.starts);
        assertNotNull(fake.lastIntent);

        // Removed (sent or skipped): lookup right before opening finds nothing, so nothing opens.
        fake.reset();
        assertFalse(MayaChats.openWaitingReply(fake, card));
        assertEquals(0, fake.starts);
        assertNull(fake.lastIntent);
        assertFalse(MayaChats.waitingReplyStillLive(card, null));
        assertFalse(MayaChats.openWaitingReplyIfLive(fake, card, null));
        assertEquals(0, fake.starts);

        // Replaced by a newer run in the same conversation: same key, newer time and different draft.
        Waiting.Item replacement = new Waiting.Item();
        replacement.key = live.key;
        replacement.pkg = live.pkg;
        replacement.app = live.app;
        replacement.who = live.who;
        replacement.chat = live.chat;
        replacement.draft = "See you soon";
        replacement.at = 900L;
        assertFalse(MayaChats.waitingReplyStillLive(card, replacement));
        assertFalse(MayaChats.openWaitingReplyIfLive(fake, card, replacement));
        assertEquals(0, fake.starts);
        // Changed draft at the same time or a different key is also not the same reply.
        Waiting.Item changedDraft = new Waiting.Item();
        changedDraft.key = live.key;
        changedDraft.draft = "Different";
        changedDraft.at = live.at;
        assertFalse(MayaChats.waitingReplyStillLive(card, changedDraft));
        Waiting.Item wrongKey = new Waiting.Item();
        wrongKey.key = "other";
        wrongKey.draft = live.draft;
        wrongKey.at = live.at;
        assertFalse(MayaChats.waitingReplyStillLive(card, wrongKey));
        // A card built before keys were carried (or an approval card) never opens the waiting screen.
        MayaChats.WaitingCard keyless = new MayaChats.WaitingCard(MayaChats.CardKind.PENDING_REPLY,
                "c1", "Sender", "On my way", "SMS", false);
        assertFalse(MayaChats.openWaitingReplyIfLive(fake, keyless, live));
        assertFalse(MayaChats.openWaitingReply(fake, keyless));
        assertEquals(0, fake.starts);

        // The replacement's own card opens only against the replacement item.
        MayaChats.WaitingCard replacedCard = MayaChats.makeWaitingCard(MayaChats.CardKind.PENDING_REPLY,
                "c1", "Sender", "See you soon", "SMS", false, false, "rule1|SMS|Sender", 900L);
        assertFalse(MayaChats.openWaitingReplyIfLive(fake, replacedCard, live));
        assertTrue(MayaChats.openWaitingReplyIfLive(fake, replacedCard, replacement));
        assertEquals(1, fake.starts);

        // Private pending reply keeps its redacted row and still checks the hidden draft via the key.
        MayaChats.WaitingCard privateCard = MayaChats.makeWaitingCard(MayaChats.CardKind.PENDING_REPLY,
                "priv", "Sender", "Secret draft", "SMS", false, true, "rule9|SMS|Sender", 700L);
        Waiting.Item privateLive = new Waiting.Item();
        privateLive.key = "rule9|SMS|Sender";
        privateLive.draft = "Secret draft";
        privateLive.at = 700L;
        assertEquals(MayaChats.PRIVATE_CARD_TITLE, privateCard.title);
        assertEquals("", privateCard.text);
        assertEquals("", privateCard.from);
        assertEquals("rule9|SMS|Sender", privateCard.waitKey);
        fake.reset();
        assertTrue(MayaChats.openWaitingReplyIfLive(fake, privateCard, privateLive));
        assertEquals(1, fake.starts);
    }

    /** Minimal non-null Context for JVM tests: only application context and startActivity are used. */
    private static final class FakeContext extends ContextWrapper {
        int starts;
        Intent lastIntent;

        FakeContext() {
            super(null);
        }

        void reset() {
            starts = 0;
            lastIntent = null;
        }

        @Override
        public Context getApplicationContext() {
            return this;
        }

        @Override
        public void startActivity(Intent intent) {
            starts++;
            lastIntent = intent;
        }
    }

    private static List<String> ids(List<MayaChats.ActivityItem> items) {
        List<String> out = new ArrayList<>(items.size());
        for (MayaChats.ActivityItem item : items) out.add(item.chatId);
        return out;
    }
}
