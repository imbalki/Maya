package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Pure JVM tests for N5 task-screen logic: state badges, buttons, pause ownership, plain failure words, privacy. */
public class MayaTaskLogicTest {
    private static MayaChats.TaskInfo info(MayaChats.TaskState state, boolean running, boolean paused,
                                           MayaChats.PauseKind pauseKind, int waitingCards) {
        return new MayaChats.TaskInfo("c1", "Send photos", state, running, paused, pauseKind,
                state == MayaChats.TaskState.INTERRUPTED, "Finding chat",
                Collections.singletonList("Opened WhatsApp"), waitingCards,
                "OpenCode", "model", 100L, 200L, 300L, "");
    }

    @Test
    public void neverShowsDoneForNonDoneStates() {
        MayaChats.TaskState[] notDone = {
                MayaChats.TaskState.IDLE,
                MayaChats.TaskState.RUNNING,
                MayaChats.TaskState.WAITING,
                MayaChats.TaskState.PAUSED,
                MayaChats.TaskState.PLANNED,
                MayaChats.TaskState.STOPPED,
                MayaChats.TaskState.FAILED,
                MayaChats.TaskState.INTERRUPTED,
                MayaChats.TaskState.UNKNOWN
        };
        for (MayaChats.TaskState st : notDone) {
            MayaTaskLogic.Badge b = MayaTaskLogic.badgeFor(st, MayaChats.PauseKind.NONE, false, false, false);
            assertFalse("Must never show Done for " + st, MayaTaskLogic.isDoneBadge(b));
        }
        assertFalse(MayaTaskLogic.isDoneBadge(
                MayaTaskLogic.badgeFor(MayaChats.TaskState.DONE, MayaChats.PauseKind.NONE, true, false, false)));
        assertFalse(MayaTaskLogic.isDoneBadge(
                MayaTaskLogic.badgeFor(MayaChats.TaskState.DONE, MayaChats.PauseKind.OWN, false, true, true)));
        assertTrue(MayaTaskLogic.isDoneBadge(
                MayaTaskLogic.badgeFor(MayaChats.TaskState.DONE, MayaChats.PauseKind.NONE, false, false, false)));
    }

    @Test
    public void runningTaskShowsPauseStopWatchAddAndDetails() {
        MayaTaskLogic.TaskButtons b = MayaTaskLogic.buttonsFor(
                info(MayaChats.TaskState.RUNNING, true, false, MayaChats.PauseKind.NONE, 0));
        assertEquals(MayaTaskLogic.Badge.WORKING, b.badge);
        assertEquals(MayaTaskLogic.PauseAction.PAUSE, b.pauseAction);
        assertTrue(b.showStop);
        assertTrue(b.showWatch);
        assertTrue(b.showAddInstruction);
        assertTrue(b.showDetails);
        assertFalse(b.showOpenWaitingCard);
        assertFalse(b.showSeeWhy);
        assertFalse(b.showSeeConversation);
        assertEquals(MayaLook.POSE_WORK, MayaTaskLogic.birdiePoseFor(b.badge));
    }

    @Test
    public void ownPauseOffersResumeButOtherPauseNeverDoes() {
        MayaTaskLogic.TaskButtons own = MayaTaskLogic.buttonsFor(
                info(MayaChats.TaskState.PAUSED, true, true, MayaChats.PauseKind.OWN, 0));
        assertEquals(MayaTaskLogic.Badge.PAUSED_OWN, own.badge);
        assertEquals(MayaTaskLogic.PauseAction.RESUME, own.pauseAction);
        assertTrue(own.showStop);
        assertEquals(MayaTaskLogic.PauseAction.RESUME, MayaTaskLogic.watchActionFor(
                info(MayaChats.TaskState.PAUSED, true, true, MayaChats.PauseKind.OWN, 0)));

        MayaTaskLogic.TaskButtons other = MayaTaskLogic.buttonsFor(
                info(MayaChats.TaskState.PAUSED, true, true, MayaChats.PauseKind.OTHER, 0));
        assertEquals(MayaTaskLogic.Badge.PAUSED_OTHER, other.badge);
        assertEquals(MayaTaskLogic.PauseAction.NONE, other.pauseAction);
        assertTrue(other.showStop);
        assertEquals(MayaTaskLogic.PauseAction.NONE, MayaTaskLogic.watchActionFor(
                info(MayaChats.TaskState.PAUSED, true, true, MayaChats.PauseKind.OTHER, 0)));
    }

    @Test
    public void waitingFailedStoppedInterruptedAndDoneButtonsMatchState() {
        MayaTaskLogic.TaskButtons waiting = MayaTaskLogic.buttonsFor(
                info(MayaChats.TaskState.WAITING, true, false, MayaChats.PauseKind.NONE, 1));
        assertEquals(MayaTaskLogic.Badge.WAITING, waiting.badge);
        assertTrue(waiting.showOpenWaitingCard);
        assertEquals(MayaTaskLogic.PauseAction.NONE, waiting.pauseAction);
        assertTrue(waiting.showStop);

        MayaTaskLogic.TaskButtons failed = MayaTaskLogic.buttonsFor(
                info(MayaChats.TaskState.FAILED, false, false, MayaChats.PauseKind.NONE, 0));
        assertEquals(MayaTaskLogic.Badge.FAILED, failed.badge);
        assertTrue(failed.showSeeWhy);
        assertFalse(failed.showStop);
        assertFalse(failed.showWatch);

        MayaTaskLogic.TaskButtons stopped = MayaTaskLogic.buttonsFor(
                info(MayaChats.TaskState.STOPPED, false, false, MayaChats.PauseKind.NONE, 0));
        assertEquals(MayaTaskLogic.Badge.STOPPED, stopped.badge);
        assertTrue(stopped.showSeeWhy);
        assertFalse(stopped.showContinue);

        MayaTaskLogic.TaskButtons interrupted = MayaTaskLogic.buttonsFor(
                info(MayaChats.TaskState.INTERRUPTED, false, false, MayaChats.PauseKind.NONE, 0));
        assertEquals(MayaTaskLogic.Badge.INTERRUPTED, interrupted.badge);
        assertTrue(interrupted.showContinue);
        assertFalse(interrupted.showStop);

        MayaTaskLogic.TaskButtons done = MayaTaskLogic.buttonsFor(
                info(MayaChats.TaskState.DONE, false, false, MayaChats.PauseKind.NONE, 0));
        assertEquals(MayaTaskLogic.Badge.DONE, done.badge);
        assertTrue(done.showSeeConversation);
        assertFalse(done.showSeeWhy);
        assertFalse(done.showStop);
    }

    @Test
    public void plainFailureTranslatesErrorsAndStripsCodes() {
        MayaTaskLogic.PlainFailure http = MayaTaskLogic.plainFailure(new MayaChats.FailureInfo(
                "c1", "Task", "HTTP 429 rate limit exceeded", "status=429", "failed", false, false, 1L));
        assertFalse(http.explanation.contains("429"));
        assertTrue(http.headline.toLowerCase().contains("busy"));

        MayaTaskLogic.PlainFailure otp = MayaTaskLogic.plainFailure(new MayaChats.FailureInfo(
                "c1", "Bank", "App asked for a verification code", "", "failed", false, false, 1L));
        assertTrue(otp.headline.toLowerCase().contains("code"));

        MayaTaskLogic.PlainFailure auth = MayaTaskLogic.plainFailure(new MayaChats.FailureInfo(
                "c1", "Task", "Error 401 unauthorized api key", "", "failed", false, false, 1L));
        assertFalse(auth.explanation.contains("401"));
        assertTrue(auth.headline.toLowerCase().contains("sign-in"));

        MayaTaskLogic.PlainFailure stopped = MayaTaskLogic.plainFailure(new MayaChats.FailureInfo(
                "c1", "Task", "Stopped", "", "stopped", false, false, 1L));
        assertTrue(stopped.stoppedByUser);
        assertTrue(stopped.headline.toLowerCase().contains("stopped"));
        assertFalse(stopped.explanation.contains("Nothing else was changed"));

        MayaTaskLogic.PlainFailure interrupted = MayaTaskLogic.plainFailure(new MayaChats.FailureInfo(
                "c1", "Task", "Killed", "", "interrupted", true, true, 1L));
        assertTrue(interrupted.interrupted);

        MayaTaskLogic.PlainFailure unknown = MayaTaskLogic.plainFailure(new MayaChats.FailureInfo(
                "c1", "Task", "SocketTimeoutException status 504 exit code 127", "", "failed", false, false, 1L));
        assertFalse(unknown.explanation.contains("504"));
        assertFalse(unknown.explanation.contains("127"));
        assertFalse(unknown.explanation.contains("Exception"));

        MayaTaskLogic.PlainFailure fallback = MayaTaskLogic.plainFailure(new MayaChats.FailureInfo(
                "c1", "Task", "HTTP 504 exit code 127 WeirdException", "", "failed", false, false, 1L));
        assertFalse(fallback.explanation.contains("504"));
        assertFalse(fallback.explanation.contains("127"));
        assertFalse(fallback.explanation.contains("Exception"));
    }

    @Test
    public void incognitoNeverShowsPictures() {
        MayaChats.StepDetail step = new MayaChats.StepDetail(
                0, "screenshot", "Screen", "Looked at screen", "", false, false, 10L, "",
                "/data/pic.jpg", "", true);
        List<MayaChats.StepDetail> steps = Collections.singletonList(step);
        assertEquals("", MayaTaskLogic.latestStepPicture(true, steps));
        assertEquals("/data/pic.jpg", MayaTaskLogic.latestStepPicture(false, steps));
        assertFalse(MayaTaskLogic.canShowWatchPicture(true, "/data/pic.jpg"));
        assertTrue(MayaTaskLogic.canShowWatchPicture(false, "/data/pic.jpg"));

        MayaChats.RunRecord run = new MayaChats.RunRecord(1L, 2L, 1L, "done", "opencode",
                Collections.singletonList(new MayaChats.StepRecord(1, 1L, 0L, "step", "", "/data/1.jpg")));
        assertEquals("", MayaTaskLogic.latestRunPicture(true, Collections.singletonList(run)));
        assertEquals("/data/1.jpg", MayaTaskLogic.latestRunPicture(false, Collections.singletonList(run)));
    }

    @Test
    public void actionGuardPreventsDoubleFire() {
        MayaTaskLogic.ActionGuard guard = new MayaTaskLogic.ActionGuard();
        assertTrue(guard.tryAcquire());
        assertFalse(guard.tryAcquire());
        guard.release();
        assertTrue(guard.tryAcquire());
    }

    @Test
    public void chatIdAndLastUserMessageHelpersWork() {
        assertEquals("abc", MayaTaskLogic.resolveChatId("abc", "old"));
        assertEquals("old", MayaTaskLogic.resolveChatId("", "old"));
        assertEquals("", MayaTaskLogic.resolveChatId(null, "  "));

        List<MayaChats.Message> msgs = Arrays.asList(
                new MayaChats.Message(0, MayaChats.EntryKind.USER, "First request", "", "", "", false, false, false, false, false, "", 0, 0, false, 0, ""),
                new MayaChats.Message(1, MayaChats.EntryKind.MAYA, "Reply", "", "", "", false, false, false, false, false, "", 0, 0, false, 0, ""),
                new MayaChats.Message(2, MayaChats.EntryKind.USER, "Second request", "", "", "", false, false, false, false, false, "", 0, 0, false, 0, "")
        );
        assertEquals("Second request", MayaTaskLogic.lastUserMessage(msgs));
    }

    @Test
    public void developerNotesAndRefusalMessagesAreClean() {
        String notes = MayaTaskLogic.developerNotes("open_app", "Photos", "ok");
        assertTrue(notes.contains("open_app"));
        assertTrue(notes.contains("Photos"));
        assertEquals("Fallback", MayaTaskLogic.refusalMessage("NullPointerException at Foo", "Fallback"));
        assertEquals("Fallback", MayaTaskLogic.refusalMessage("HTTP 500", "Fallback"));
    }

    @Test
    public void stepNotesRetriesOnNullAndCachesSettledFields() {
        final int[] cmdCalls = {0};
        final int[] outCalls = {0};
        final int[] sleeps = {0};
        MayaTaskLogic.StepNotesResult res = MayaTaskLogic.readStepNotesWithRetry(
                true,
                "fallback",
                key -> {
                    if ("cmd".equals(key)) {
                        cmdCalls[0]++;
                        return "ls -la";
                    }
                    if ("out".equals(key)) {
                        outCalls[0]++;
                        return outCalls[0] < 2 ? null : "file.txt";
                    }
                    return "";
                },
                4,
                10L,
                new MayaTaskLogic.RetryControl() {
                    @Override public boolean shouldStop() { return false; }
                    @Override public boolean pauseBeforeRetry(long delayMs) { sleeps[0]++; return true; }
                });
        assertEquals(MayaTaskLogic.StepNotesStatus.READY, res.status);
        assertEquals("ls -la", res.cmd);
        assertEquals("file.txt", res.out);
        assertEquals(1, cmdCalls[0]); // settled on first try, never re-read
        assertEquals(2, outCalls[0]);
        assertEquals(1, sleeps[0]);
    }

    @Test
    public void stepNotesRetriesWhenDiffReturnsNullAndFallsBackOnlyOnRealEmpty() {
        final int[] diffCalls = {0};
        MayaTaskLogic.StepNotesResult withDiff = MayaTaskLogic.readStepNotesWithRetry(
                true,
                "fallback",
                key -> {
                    if ("cmd".equals(key)) return "git diff";
                    if ("out".equals(key)) return "";
                    diffCalls[0]++;
                    return diffCalls[0] == 1 ? null : "+line";
                },
                3,
                10L,
                new MayaTaskLogic.RetryControl() {
                    @Override public boolean shouldStop() { return false; }
                    @Override public boolean pauseBeforeRetry(long delayMs) { return true; }
                });
        assertEquals(MayaTaskLogic.StepNotesStatus.READY, withDiff.status);
        assertEquals("+line", withDiff.out);
        assertEquals(2, diffCalls[0]);

        MayaTaskLogic.StepNotesResult reallyEmpty = MayaTaskLogic.readStepNotesWithRetry(
                true,
                "step summary",
                key -> "",
                3,
                10L,
                null);
        assertEquals(MayaTaskLogic.StepNotesStatus.READY, reallyEmpty.status);
        assertEquals("step summary", reallyEmpty.out);
    }

    @Test
    public void stepNotesReturnsStillLoadingWhenNullPersistsNeverEmpty() {
        final int[] sleeps = {0};
        MayaTaskLogic.StepNotesResult res = MayaTaskLogic.readStepNotesWithRetry(
                true,
                "step summary",
                key -> null,
                3,
                10L,
                new MayaTaskLogic.RetryControl() {
                    @Override public boolean shouldStop() { return false; }
                    @Override public boolean pauseBeforeRetry(long delayMs) { sleeps[0]++; return true; }
                });
        assertEquals(MayaTaskLogic.StepNotesStatus.STILL_LOADING, res.status);
        assertEquals(2, sleeps[0]);
    }

    @Test
    public void stepNotesStopsImmediatelyWhenScreenLeavesOrSleepInterrupted() {
        final int[] calls = {0};
        MayaTaskLogic.StepNotesResult stopped = MayaTaskLogic.readStepNotesWithRetry(
                true,
                "",
                key -> {
                    calls[0]++;
                    return null;
                },
                4,
                10L,
                new MayaTaskLogic.RetryControl() {
                    @Override public boolean shouldStop() { return calls[0] > 0; }
                    @Override public boolean pauseBeforeRetry(long delayMs) { return true; }
                });
        assertEquals(MayaTaskLogic.StepNotesStatus.CANCELLED, stopped.status);

        MayaTaskLogic.StepNotesResult interrupted = MayaTaskLogic.readStepNotesWithRetry(
                true,
                "",
                key -> null,
                4,
                10L,
                new MayaTaskLogic.RetryControl() {
                    @Override public boolean shouldStop() { return false; }
                    @Override public boolean pauseBeforeRetry(long delayMs) { return false; }
                });
        assertEquals(MayaTaskLogic.StepNotesStatus.CANCELLED, interrupted.status);
    }

    @Test
    public void unknownStateIsNeverDoneAndShowsOnlySafeDetails() {
        MayaTaskLogic.TaskButtons unknown = MayaTaskLogic.buttonsFor(
                info(MayaChats.TaskState.UNKNOWN, false, false, MayaChats.PauseKind.NONE, 0));
        assertEquals(MayaTaskLogic.Badge.UNKNOWN, unknown.badge);
        assertFalse(MayaTaskLogic.isDoneBadge(unknown.badge));
        assertEquals(MayaTaskLogic.PauseAction.NONE, unknown.pauseAction);
        assertFalse(unknown.showStop);
        assertFalse(unknown.showContinue);
        assertFalse(unknown.showSeeWhy);
        assertFalse(unknown.showSeeConversation);
        assertTrue(unknown.showDetails);
        assertFalse(unknown.showOpenWaitingCard);
    }

    @Test
    public void secureShieldClearsOnlyForKnownNonPrivateChats() {
        assertTrue("unknown chat must stay secure", MayaLook.needsSecure(false, false));
        assertTrue("unknown private must stay secure", MayaLook.needsSecure(false, true));
        assertTrue("private chat must stay secure", MayaLook.needsSecure(true, true));
        assertFalse("known non-private chat may clear the shield", MayaLook.needsSecure(true, false));
    }

    @Test
    public void draftsSurviveRotationOnlyWhenNonPrivateAndKnown() {
        // Private chats, unknown chats and deleted chats never write draft text to saved state.
        assertFalse(MayaTaskLogic.draftSavedInSavedState(true, true));
        assertFalse(MayaTaskLogic.draftSavedInSavedState(false, false));
        assertFalse(MayaTaskLogic.draftSavedInSavedState(false, true));
        assertTrue(MayaTaskLogic.draftSavedInSavedState(true, false));

        assertNull(MayaTaskLogic.draftForSavedState(true, true, "secret draft"));
        assertNull(MayaTaskLogic.draftForSavedState(false, false, "secret draft"));
        assertNull(MayaTaskLogic.draftForSavedState(false, true, "secret draft"));
        assertEquals("hello there", MayaTaskLogic.draftForSavedState(true, false, "hello there"));
        assertEquals("", MayaTaskLogic.draftForSavedState(true, false, null));

        assertTrue(MayaTaskLogic.dialogShouldReopen(true, true));
        assertFalse(MayaTaskLogic.dialogShouldReopen(true, false));
        assertFalse(MayaTaskLogic.dialogShouldReopen(false, true));

        String taskKey = MayaTaskLogic.draftMemoryKey(MayaTaskLogic.DRAFT_SCREEN_TASK, "chat1");
        assertEquals("task_add|chat1", taskKey);
        assertTrue(!taskKey.equals(MayaTaskLogic.draftMemoryKey(MayaTaskLogic.DRAFT_SCREEN_TRANSCRIPT, "chat1")));
        assertTrue(!taskKey.equals(MayaTaskLogic.draftMemoryKey(MayaTaskLogic.DRAFT_SCREEN_FAILED, "chat1")));
        assertTrue(!taskKey.equals(MayaTaskLogic.draftMemoryKey(MayaTaskLogic.DRAFT_SCREEN_TASK, "chat2")));

        // In-memory store keeps the private draft only for this process; clearing removes it.
        MayaTaskLogic.DraftMemory memory = new MayaTaskLogic.DraftMemory();
        memory.put(taskKey, "my private words");
        assertTrue(memory.has(taskKey));
        assertEquals("my private words", memory.get(taskKey));
        memory.put(taskKey, "");
        assertFalse(memory.has(taskKey));
        memory.put(taskKey, "second words");
        memory.remove(taskKey);
        assertFalse(memory.has(taskKey));
        memory.put("a", "1");
        memory.put("b", "2");
        assertEquals(2, memory.size());
        memory.clear();
        assertEquals(0, memory.size());
    }

    @Test
    public void failureScreenAppliesOnlyToFailedStoppedAndInterrupted() {
        MayaTaskLogic.Badge[] all = MayaTaskLogic.Badge.values();
        for (MayaTaskLogic.Badge badge : all) {
            boolean expected = badge == MayaTaskLogic.Badge.FAILED
                    || badge == MayaTaskLogic.Badge.STOPPED
                    || badge == MayaTaskLogic.Badge.INTERRUPTED;
            assertEquals("Failure screen for " + badge, expected, MayaTaskLogic.showsFailureScreen(badge));
        }
        // Every TaskState is covered: only genuinely failed, stopped or interrupted goes to TaskFailed.
        MayaChats.TaskState[] states = {
                MayaChats.TaskState.IDLE, MayaChats.TaskState.RUNNING, MayaChats.TaskState.WAITING,
                MayaChats.TaskState.PAUSED, MayaChats.TaskState.PLANNED, MayaChats.TaskState.DONE,
                MayaChats.TaskState.STOPPED, MayaChats.TaskState.FAILED,
                MayaChats.TaskState.INTERRUPTED, MayaChats.TaskState.UNKNOWN
        };
        for (MayaChats.TaskState state : states) {
            boolean running = state == MayaChats.TaskState.RUNNING || state == MayaChats.TaskState.WAITING
                    || state == MayaChats.TaskState.PAUSED;
            MayaTaskLogic.Badge badge = MayaTaskLogic.badgeFor(state, MayaChats.PauseKind.NONE,
                    state == MayaChats.TaskState.WAITING, state == MayaChats.TaskState.PAUSED, running);
            boolean expected = state == MayaChats.TaskState.FAILED || state == MayaChats.TaskState.STOPPED
                    || state == MayaChats.TaskState.INTERRUPTED;
            assertEquals("State " + state, expected, MayaTaskLogic.showsFailureScreen(badge));
        }
    }

    @Test
    public void tryAgainContinuesOnlyInterruptedAndEditsMessageOtherwise() {
        for (MayaTaskLogic.Badge badge : MayaTaskLogic.Badge.values()) {
            MayaTaskLogic.TryAgainAction expected = badge == MayaTaskLogic.Badge.INTERRUPTED
                    ? MayaTaskLogic.TryAgainAction.CONTINUE : MayaTaskLogic.TryAgainAction.EDIT_MESSAGE;
            assertEquals("Try again for " + badge, expected, MayaTaskLogic.tryAgainAction(badge));
        }
    }

    @Test
    public void privateWaitingCardHidesTitleAndTextWhileStayingOpenable() {
        MayaChats.WaitingCard card = MayaChats.makeWaitingCard(
                MayaChats.CardKind.APPROVAL, "priv1", "Secret chat", "Send bank PIN?", "BankApp", true, true);
        assertTrue(card.isPrivate);
        assertTrue(card.canOpenInBubble);
        assertEquals(MayaChats.PRIVATE_CARD_TITLE, card.title);
        assertEquals("", card.text);
        assertEquals("", card.from);
    }
}
