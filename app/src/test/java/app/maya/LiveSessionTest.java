package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Task 6: scripted recogniser that allows only one open session and refuses a second start with busy (8) until
 * the first has ended. Three minutes of talk with pauses and every close-and-reopen case must see no refused start.
 */
public class LiveSessionTest {
    /** Scripted service: one open session; a start while open is refused as busy. */
    private static final class Scripted {
        final LiveSession session = new LiveSession();
        final LiveRunner flow = new LiveRunner();
        long now = 0, segStart = 0, pendingAt = -1;
        boolean serviceOpen, runOpen, segmented, segmentedFailed;
        int starts, refusedStarts;

        void listen() {
            if (pendingAt >= 0) return;
            if (runOpen) closeMic();
            long wait = session.reopenDelay(now);
            if (wait > 0) {
                pendingAt = now + wait;
                return;
            }
            startNow();
        }

        void closeMic() {
            pendingAt = -1;
            if (runOpen) {
                serviceOpen = false; // cancel + destroy lets the service end the old session
                runOpen = false;
                session.closedByUs(now);
            }
        }

        void startNow() {
            starts++;
            if (serviceOpen) { // the scripted service refuses a second start with busy
                refusedStarts++;
                return;
            }
            serviceOpen = runOpen = true;
            segmented = !segmentedFailed;
            segStart = now;
            session.opened();
        }

        void advance(long ms) {
            long end = now + ms;
            while (now < end) {
                long step = Math.min(50, end - now);
                now += step;
                if (pendingAt >= 0 && now >= pendingAt) {
                    pendingAt = -1;
                    long wait = session.reopenDelay(now);
                    if (wait > 0) pendingAt = now + wait;
                    else startNow();
                }
            }
        }

        void assertNoRefused(String where) {
            assertEquals(where + ": never sees a refused start", 0, refusedStarts);
        }
    }

    @Test
    public void threeMinutesOfTalkWithPausesKeepsOneHealthySegmentedSession() {
        Scripted s = new Scripted();
        s.listen();
        assertTrue(s.runOpen && s.segmented);
        for (int i = 0; i < 36; i++) { // 3 minutes: a segment, then a 5 s pause
            s.now += 2_000;
            s.flow.startRun(s.now);
            s.flow.onSegment(s.now, "word" + i);
            s.now += 3_000;
            s.advance(0);
            s.assertNoRefused("minute " + (i / 12 + 1));
        }
        assertEquals("no 60 s rollover restarted the session", 1, s.starts);
        assertTrue("the segmented session stayed open", s.serviceOpen);
    }

    @Test
    public void everyCloseAndReopenCaseNeverGetsARefusedStart() {
        for (String where : new String[]{"card arriving and answered", "tap to interrupt",
                "pause and go on", "after an answer was read out"}) {
            Scripted s = new Scripted();
            s.listen();
            assertTrue(s.runOpen);
            s.closeMic();
            s.listen(); // worst case: reopens in the same tick
            assertTrue(where + ": waits about 300 ms instead of opening on the dying session",
                    s.pendingAt == s.now + LiveSession.REOPEN_MS);
            s.advance(LiveSession.REOPEN_MS - 1);
            assertEquals(where + ": still waiting just before the delay", 1, s.starts);
            s.advance(1);
            assertTrue(where + ": opened on the fresh recogniser", s.runOpen);
            assertEquals(where + ": one start happened", 2, s.starts);
            s.assertNoRefused(where);
        }
    }

    @Test
    public void segmentedFailureNeedsTwoQuickEmptySessionsAndHealthyEndsDoNotFail() {
        LiveSession s = new LiveSession();
        assertFalse("one quick empty is not enough", s.segmentedEnded(false, false, 1_000));
        assertTrue("two quick empty sessions in a row give up segmented mode", s.segmentedEnded(false, false, 1_000));
        s.reset();
        assertFalse("a session with a word is healthy", s.segmentedEnded(false, true, 500));
        assertFalse("a long silent session is healthy", s.segmentedEnded(false, false, 5_000));
        assertFalse("a person's finish is not a failure", s.segmentedEnded(true, false, 500));
        assertFalse("after a healthy one, one quick empty is still allowed", s.segmentedEnded(false, false, 500));
    }

    @Test
    public void busyAfterOurOwnCloseIsToleratedUntilFifteenSeconds() {
        LiveSession s = new LiveSession();
        s.closedByUs(1_000);
        assertTrue("busy follows our own close", s.busyAfterOwnClose());
        assertFalse(s.busyTooLong(1_000, true));
        assertFalse(s.busyTooLong(10_000, true));
        assertFalse(s.busyTooLong(15_999, true));
        assertTrue("still busy after about 15 s ends the call", s.busyTooLong(16_000, true));
        s.clearBusy();
        assertTrue(LiveSession.freshRecogniser(LiveSession.ERR_BUSY));
        assertTrue(LiveSession.freshRecogniser(LiveSession.ERR_SERVER_GONE));
        assertFalse(LiveSession.freshRecogniser(TapToTalk.ERR_NO_MATCH));
    }

    @Test
    public void delayedOpenStopsForSpeechCardPauseOrEndedCall() throws Exception {
        assertTrue(LiveSession.mayOpenAfterDelay(false, false, false, false, false));
        assertFalse("ended call", LiveSession.mayOpenAfterDelay(true, false, false, false, false));
        assertFalse("paused call", LiveSession.mayOpenAfterDelay(false, true, false, false, false));
        assertFalse("Maya is speaking", LiveSession.mayOpenAfterDelay(false, false, true, false, false));
        assertFalse("a card came up", LiveSession.mayOpenAfterDelay(false, false, false, true, false));
        assertFalse("a run is already open", LiveSession.mayOpenAfterDelay(false, false, false, false, true));
        String talk = TestFiles.read("src/main/java/app/maya/LiveTalk.java");
        assertTrue(talk.contains("LiveSession.mayOpenAfterDelay("));
        assertTrue(talk.contains("// the next tick decides"));
    }

    @Test
    public void liveTalkUsesSessionRulesAndNoSegmentedRollover() throws Exception {
        String talk = TestFiles.read("src/main/java/app/maya/LiveTalk.java");
        assertTrue(talk.contains("LiveSession.REOPEN_MS") || talk.contains("session.reopenDelay("));
        assertTrue(talk.contains("LiveSession.freshRecogniser(error)"));
        assertTrue(talk.contains("session.segmentedEnded("));
        assertTrue(talk.contains("session.busyTooLong("));
        assertTrue("only a quiet system-microphone run can hit the 60 s rollover",
                talk.contains("if (!segmentedRun && flow.mayRollOver(now))"));
        assertTrue("single max asks the recogniser to stop", talk.contains("stopAtLimit();"));
        assertTrue(talk.contains("Voice.dropLiveRecognizer();"));
        assertTrue(talk.contains("scheduleOpen(c, s"));
    }
}
