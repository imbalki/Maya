package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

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
}
