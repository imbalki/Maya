package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SpeechDoubtTest {

    private static SpeechDoubt run(String way) {
        SpeechDoubt d = new SpeechDoubt();
        d.run(way);
        d.ready(1000);
        return d;
    }

    @Test
    public void wholePartsGiveNoReason() {
        SpeechDoubt d = run(SpeechDoubt.SESSION);
        d.began(1000);
        d.ended(1000);
        d.result("");
        d.began(2000);
        d.partial("one");
        d.ended(3000);
        d.result("one");
        d.result("two");
        d.closed();
        assertNull(d.reason());
    }

    @Test
    public void speechWithoutWords() {
        SpeechDoubt d = run(SpeechDoubt.SESSION);
        d.began(2000);
        d.ended(3000);
        d.result("");
        assertEquals(SpeechDoubt.NO_WORDS, d.reason());
    }

    @Test
    public void wordsFromTwoRunsButNotOfMayasOwnRecording() {
        for (String way : new String[]{SpeechDoubt.RUNS, SpeechDoubt.FED}) {
            SpeechDoubt d = run(way);
            d.result("one");
            d.run(way);
            d.result("two");
            assertEquals(SpeechDoubt.RUNS.equals(way) ? SpeechDoubt.MANY_RUNS : null, d.reason());
        }
    }

    @Test
    public void speechJustAsARestartedRunBecomesReady() {
        SpeechDoubt d = run(SpeechDoubt.RUNS);
        d.began(1100);
        assertNull("the first run", d.reason());
        d.run(SpeechDoubt.RUNS);
        d.ready(5000);
        d.began(5600);
        assertEquals(SpeechDoubt.AT_RESTART, d.reason());
        d.reset();
        d.run(SpeechDoubt.RUNS);
        d.run(SpeechDoubt.RUNS);
        d.ready(5000);
        d.began(5800);
        assertNull(d.reason());
    }

    @Test
    public void errorWhileSpeaking() {
        SpeechDoubt d = run(SpeechDoubt.RUNS);
        d.began(2000);
        d.failed(false);
        assertEquals(SpeechDoubt.NO_FINAL, d.reason());

        SpeechDoubt quiet = run(SpeechDoubt.RUNS);
        quiet.failed(true);
        assertNull(quiet.reason());
    }

    @Test
    public void shownWordsThatComeBackAreNoLongerGone() {
        SpeechDoubt d = run(SpeechDoubt.RUNS);
        d.disappeared();
        assertEquals(SpeechDoubt.GONE, d.reason());
        d.reappeared();
        assertNull(d.reason());
        SpeechDoubt two = run(SpeechDoubt.RUNS);
        two.result("one");
        two.run(SpeechDoubt.RUNS);
        two.result("two");
        assertEquals(SpeechDoubt.MANY_RUNS, two.reason());
        two.reappeared();
        assertEquals(SpeechDoubt.MANY_RUNS, two.reason());
    }

    @Test
    public void plainSessionLoudAfterPartDoubtsOnTimeoutAndEmptyAnswer() {
        // Timeout after loud part 2 with no began() or partials -> NO_FINAL.
        SpeechDoubt timedOut = run(SpeechDoubt.SESSION);
        timedOut.began(2000);
        timedOut.partial("first half");
        timedOut.ended(3000);
        timedOut.result("first half");
        assertFalse(timedOut.openSessionLoud());
        timedOut.loud();
        assertTrue(timedOut.openSessionLoud());
        timedOut.failed(true);
        assertEquals(SpeechDoubt.NO_FINAL, timedOut.reason());
        assertFalse(timedOut.openSessionLoud());

        // Empty segment after loud part 2 with no began() -> NO_WORDS.
        SpeechDoubt empty = run(SpeechDoubt.SESSION);
        empty.result("first half");
        empty.loud();
        empty.result("");
        assertEquals(SpeechDoubt.NO_WORDS, empty.reason());

        // Session closing after loud part 2 with no result -> NO_WORDS.
        SpeechDoubt closed = run(SpeechDoubt.SESSION);
        closed.result("first half");
        closed.loud();
        closed.closed();
        assertEquals(SpeechDoubt.NO_WORDS, closed.reason());

        // Silence after part 1 -> no extra wait and no doubt on timeout.
        SpeechDoubt quiet = run(SpeechDoubt.SESSION);
        quiet.result("first half");
        assertFalse(quiet.openSessionLoud());
        quiet.failed(true);
        assertNull(quiet.reason());

        // Answer with words after loud part 2 -> cleared and no doubt.
        SpeechDoubt complete = run(SpeechDoubt.SESSION);
        complete.result("first half");
        complete.loud();
        complete.result("second half");
        assertFalse(complete.openSessionLoud());
        complete.closed();
        assertNull(complete.reason());
    }

    @Test
    public void fedWaysAndPlainRunsKeepExistingLoudRules() {
        for (String way : new String[]{SpeechDoubt.FED, SpeechDoubt.FED_SESSION}) {
            SpeechDoubt d = run(way);
            d.result("first half");
            d.loud();
            assertFalse(d.openSessionLoud());
            d.failed(true);
            assertEquals(SpeechDoubt.NO_WORDS, d.reason());

            SpeechDoubt empty = run(way);
            empty.result("first half");
            empty.loud();
            empty.result("");
            assertNull(empty.reason());
        }

        SpeechDoubt plainRun = run(SpeechDoubt.RUNS);
        plainRun.result("first half");
        plainRun.loud();
        assertFalse(plainRun.openSessionLoud());
        plainRun.failed(true);
        assertNull(plainRun.reason());
    }
}
