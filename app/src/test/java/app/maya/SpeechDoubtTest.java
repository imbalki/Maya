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

    private static void speak(SpeechDoubt d, long start, long durationMs, long stepMs) {
        d.level(0f, start - stepMs);
        for (long t = 0; t < durationMs; t += stepMs) {
            d.level(0.9f, start + t);
        }
        d.level(0f, start + durationMs);
    }

    @Test
    public void plainSessionOpenSpeechDoubtsOnEveryEndingOrder() {
        // 1. Timer runs out after loud part 2 with no began() or partials.
        SpeechDoubt timedOut = run(SpeechDoubt.SESSION);
        timedOut.began(2000);
        timedOut.partial("first half");
        timedOut.ended(3000);
        timedOut.result("first half");
        assertFalse(timedOut.openSpeech());
        speak(timedOut, 3500, 400, 20);
        timedOut.stopAsked(4500);
        assertTrue(timedOut.openSpeech());
        timedOut.failed(true);
        assertEquals(SpeechDoubt.NO_WORDS, timedOut.decide());
        assertFalse(timedOut.openSpeech());

        // 2. Empty segment after loud part 2.
        SpeechDoubt empty = run(SpeechDoubt.SESSION);
        empty.result("first half");
        speak(empty, 3000, 400, 20);
        empty.result("");
        assertEquals(SpeechDoubt.NO_WORDS, empty.decide());

        // 3. End of session after loud part 2 with no result.
        SpeechDoubt closed = run(SpeechDoubt.SESSION);
        closed.result("first half");
        speak(closed, 3000, 400, 20);
        closed.closed();
        assertEquals(SpeechDoubt.NO_WORDS, closed.decide());

        // 4. onResults("") after a segment (way changed to RUNS after final words arrived).
        SpeechDoubt finalEmpty = run(SpeechDoubt.SESSION);
        finalEmpty.result("first half");
        speak(finalEmpty, 3000, 400, 20);
        finalEmpty.way(SpeechDoubt.RUNS);
        assertTrue("way changed to RUNS after a segment still counts as a plain session", finalEmpty.openSpeech());
        finalEmpty.result("");
        assertEquals(SpeechDoubt.NO_WORDS, finalEmpty.decide());

        // 5. No-match error after loud part 2.
        SpeechDoubt noMatch = run(SpeechDoubt.SESSION);
        noMatch.result("first half");
        speak(noMatch, 3000, 400, 20);
        noMatch.failed(false);
        assertEquals(SpeechDoubt.NO_WORDS, noMatch.decide());

        // 6. Late onBeginningOfSpeech within 100 ms of onEndOfSpeech.
        SpeechDoubt lateBegan = run(SpeechDoubt.SESSION);
        lateBegan.result("first half");
        speak(lateBegan, 3000, 400, 20);
        lateBegan.began(3350);
        lateBegan.ended(3400);
        lateBegan.result("");
        assertEquals(SpeechDoubt.NO_WORDS, lateBegan.decide());

        // 7. Second tap while still turning speech into words (no result/failed/closed before decide).
        SpeechDoubt cancelled = run(SpeechDoubt.SESSION);
        cancelled.result("first half");
        speak(cancelled, 3000, 400, 20);
        cancelled.stopAsked(3800);
        assertTrue(cancelled.openSpeech());
        assertEquals(SpeechDoubt.NO_WORDS, cancelled.decide());
    }

    @Test
    public void twoPausesWithUnansweredMiddlePartKeepsDoubt() {
        SpeechDoubt d = run(SpeechDoubt.SESSION);
        d.result("first part");
        speak(d, 3000, 400, 20);
        d.result("");
        assertEquals(SpeechDoubt.NO_WORDS, d.reason());
        speak(d, 5000, 400, 20);
        d.result("third part");
        d.closed();
        assertEquals(SpeechDoubt.NO_WORDS, d.decide());
    }

    @Test
    public void clickOnlyKnockSteadyNoiseAndSilenceDoNotDoubt() {
        // Click only: 3 loud callbacks within 150 ms before the tap.
        SpeechDoubt click3 = run(SpeechDoubt.SESSION);
        click3.result("first half");
        click3.level(0f, 2000);
        click3.level(0.9f, 2900);
        click3.level(0.9f, 2940);
        click3.level(0.9f, 2980);
        click3.stopAsked(3000);
        assertFalse(click3.openSpeech());
        click3.closed();
        assertNull(click3.decide());

        // Click only: 10 loud callbacks within 150 ms before the tap.
        SpeechDoubt click10 = run(SpeechDoubt.SESSION);
        click10.result("first half");
        click10.level(0f, 2000);
        for (int i = 0; i < 10; i++) click10.level(0.9f, 2860 + i * 14L);
        click10.stopAsked(3000);
        assertFalse(click10.openSpeech());
        click10.closed();
        assertNull(click10.decide());

        // Short knock in the pause (120 ms) well before the tap.
        SpeechDoubt knock = run(SpeechDoubt.SESSION);
        knock.result("first half");
        speak(knock, 2500, 120, 20);
        knock.stopAsked(4000);
        assertFalse(knock.openSpeech());
        knock.closed();
        assertNull(knock.decide());

        // Steady room noise for 1000 ms.
        SpeechDoubt steady = run(SpeechDoubt.SESSION);
        steady.result("first half");
        for (long t = 0; t < 1000; t += 20) steady.level(0.5f, 2000 + t);
        steady.stopAsked(3500);
        assertFalse(steady.openSpeech());
        steady.closed();
        assertNull(steady.decide());

        // Silence after part 1.
        SpeechDoubt quiet = run(SpeechDoubt.SESSION);
        quiet.result("first half");
        assertFalse(quiet.openSpeech());
        quiet.failed(true);
        assertNull(quiet.decide());

        // Words arriving for part 2 clear open speech.
        SpeechDoubt complete = run(SpeechDoubt.SESSION);
        complete.result("first half");
        speak(complete, 3000, 400, 20);
        assertTrue(complete.openSpeech());
        complete.result("second half");
        assertFalse(complete.openSpeech());
        complete.closed();
        assertNull(complete.decide());
    }

    @Test
    public void tenMsAndFortyMsCallbacksGiveTheSameResult() {
        for (long step : new long[]{10, 40}) {
            SpeechDoubt realSpeech = run(SpeechDoubt.SESSION);
            realSpeech.result("first half");
            speak(realSpeech, 3000, 320, step);
            realSpeech.stopAsked(4000);
            assertTrue("real speech at " + step + " ms", realSpeech.openSpeech());
            assertEquals(SpeechDoubt.NO_WORDS, realSpeech.decide());

            SpeechDoubt shortKnock = run(SpeechDoubt.SESSION);
            shortKnock.result("first half");
            speak(shortKnock, 3000, 160, step);
            shortKnock.stopAsked(4000);
            assertFalse("short knock at " + step + " ms", shortKnock.openSpeech());
            shortKnock.closed();
            assertNull(shortKnock.decide());

            SpeechDoubt click = run(SpeechDoubt.SESSION);
            click.result("first half");
            speak(click, 3880, 120, step);
            click.stopAsked(4000);
            assertFalse("click before tap at " + step + " ms", click.openSpeech());
            click.closed();
            assertNull(click.decide());
        }
    }

    @Test
    public void fedWaysAndPlainRunsKeepExistingLoudRules() {
        for (String way : new String[]{SpeechDoubt.FED, SpeechDoubt.FED_SESSION}) {
            SpeechDoubt d = run(way);
            d.result("first half");
            speak(d, 3000, 500, 20);
            d.loud();
            assertFalse(d.openSpeech());
            d.failed(true);
            assertEquals(SpeechDoubt.NO_WORDS, d.decide());

            SpeechDoubt empty = run(way);
            empty.result("first half");
            speak(empty, 3000, 500, 20);
            empty.loud();
            empty.result("");
            assertNull(empty.decide());
        }

        SpeechDoubt plainRun = run(SpeechDoubt.RUNS);
        plainRun.result("first half");
        speak(plainRun, 3000, 500, 20);
        plainRun.loud();
        assertFalse(plainRun.openSpeech());
        plainRun.failed(true);
        assertNull(plainRun.decide());

        // Single-run fallback when the service ignored SESSION (no segment received yet).
        SpeechDoubt singleRun = run(SpeechDoubt.SESSION);
        speak(singleRun, 2000, 500, 20);
        singleRun.partial("open maps");
        singleRun.way(SpeechDoubt.RUNS);
        singleRun.result("");
        assertFalse(singleRun.openSpeech());
        assertNull(singleRun.decide());
    }
}
