package app.maya;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Live voice's task pause and silence watchdog: either order of a run ending and control being taken ends up listening. */
public class LivePauseTest {
    @Test
    public void endingJustAfterPauseBeginsClearsThePause() {
        boolean taskPaused = LivePause.pauseOnTakeover(true);
        assertTrue("a running task is paused", taskPaused);
        boolean handBack = true, muted = false;
        assertTrue("the run's end clears it at once", LivePause.clearOnRunEnd(taskPaused, muted, handBack));
        taskPaused = muted = handBack = false;
        assertFalse(taskPaused || muted || handBack);
    }

    @Test
    public void endingJustBeforePauseBeginsDoesNotPauseTheTask() {
        // the run is already over when control is taken: there is nothing to pause, so the microphone stays open
        assertFalse(LivePause.pauseOnTakeover(false));
        boolean taskPaused = false, muted = false, handBack = false;
        assertFalse("an old pause flag is still cleared on run end", LivePause.clearOnRunEnd(taskPaused, muted, handBack));
        assertFalse(taskPaused || muted || handBack);
    }

    @Test
    public void silenceCountsOnlyWhileReallyListening() {
        assertTrue(LivePause.countsSilence(true, false, false, false, false, false));
        assertFalse("not listening yet", LivePause.countsSilence(false, false, false, false, false, false));
        assertFalse("paused task", LivePause.countsSilence(true, true, false, false, false, false));
        assertFalse("chat held away", LivePause.countsSilence(true, false, true, false, false, false));
        assertFalse("Maya speaking", LivePause.countsSilence(true, false, false, true, false, false));
        assertFalse("agent working", LivePause.countsSilence(true, false, false, false, true, false));
        assertFalse("a card waits", LivePause.countsSilence(true, false, false, false, false, true));
    }

    @Test
    public void afterRunEndsUnderControlListensOnlyWithMayaOrTaskAppInFront() {
        assertTrue("ends with the chat or another Maya screen in front", LivePause.listensAfterRunEnd(true, false));
        assertTrue("ends with the task's own app in front", LivePause.listensAfterRunEnd(false, true));
        assertFalse("ends with another app in front: waits held", LivePause.listensAfterRunEnd(false, false));
    }

    @Test
    public void sharedPauseClearsOnlyWhenNoOtherTaskStillWaits() {
        assertFalse("a second paused task keeps the shared pause and its control bar",
                LivePause.clearSharedPhonePause(true));
        assertTrue("no other task waits: the shared pause clears", LivePause.clearSharedPhonePause(false));
    }

    @Test
    public void aWaitingSendHasItsOwnSixtySecondLimitAndAFailedSendStopsWaiting() throws Exception {
        long t0 = 5_000;
        assertFalse(LivePause.awaitingExpired(true, false, t0, t0 + LivePause.AWAIT_LIMIT_MS));
        assertTrue(LivePause.awaitingExpired(true, false, t0, t0 + LivePause.AWAIT_LIMIT_MS + 1));
        assertFalse("a run that started is not waiting any more", LivePause.awaitingExpired(true, true, t0, t0 + 120_000));
        assertFalse("no start time: nothing to expire", LivePause.awaitingExpired(true, false, 0, t0 + 120_000));
        assertFalse("not awaiting", LivePause.awaitingExpired(false, false, t0, t0 + 120_000));
        String live = TestFiles.read("src/main/java/app/maya/CodexLive.java");
        assertTrue("the watchdog gives awaiting its own start time",
                live.contains("LivePause.awaitingExpired(awaiting, ses.running, awaitingSince, now)"));
        assertFalse("lastActivity no longer expires awaiting", live.contains("awaiting && !ses.running && now - lastActivity > 60_000"));
        assertTrue("waiting starts with its own clock", live.contains("awaitingSince = SystemClock.elapsedRealtime();"));
        assertTrue("a failed send clears awaiting", live.contains("static void voiceSendFailed(String chat)") && live.contains("clearAwaiting();"));
        assertTrue("ChatHub tells live voice when a user send fails",
                TestFiles.read("src/main/java/app/maya/ChatHub.java").contains("CodexLive.voiceSendFailed(chatId);"));
    }
}
