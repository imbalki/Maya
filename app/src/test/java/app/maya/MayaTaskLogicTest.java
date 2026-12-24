package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
}
