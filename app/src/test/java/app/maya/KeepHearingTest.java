package app.maya;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/** The bubble menu's tapped microphones go on through the recogniser's pauses. */
public class KeepHearingTest {

    private static final class Rig implements KeepHearing.Port, Voice.Listener {
        long now = 1000;
        int runs, finishes;
        Runnable tick;
        final List<String> finals = new ArrayList<>();
        final List<String> ends = new ArrayList<>();
        final KeepHearing ears = new KeepHearing(this, this, "nothing");

        @Override public String listen(Voice.Listener l) { runs++; return null; }
        @Override public void finish() { finishes++; }
        @Override public boolean interrupted() { return false; }
        @Override public long now() { return now; }
        @Override public void later(Runnable r, long ms) { tick = r; }
        @Override public void onPartial(String text) { }
        @Override public void onFinal(String text) { finals.add(text); }
        @Override public void onEnd(String message) { ends.add(message); }

        void pass(long ms) {
            now += ms;
            Runnable r = tick;
            tick = null;
            if (r != null) r.run();
        }
    }

    @Test
    public void joinsRunsAndEndsAfterSilence() {
        Rig r = new Rig();
        assertNull(r.ears.start());
        r.ears.onPartial("add milk");
        r.pass(1000);
        r.ears.onFinal("add milk");
        r.ears.onPartial("and bread");
        r.pass(2000);
        assertEquals(0, r.finishes);
        r.pass(1500);
        assertEquals(1, r.finishes);
        r.ears.onFinal("and bread");
        assertEquals("[add milk and bread]", r.finals.toString());
        assertEquals(2, r.runs);
        assertNull(KeepHearing.current);
    }

    @Test
    public void aCancelEndsItAtOnce() {
        Rig r = new Rig();
        r.ears.start();
        r.ears.onEnd(null);
        assertEquals(1, r.runs);
        assertEquals(1, r.ends.size());
        assertNull(KeepHearing.current);
    }

    @Test
    public void silentRunsStartAgainAndATapKeepsTheWords() {
        Rig r = new Rig();
        r.ears.start();
        r.ears.onFinal("note this");
        r.now += 2000;
        r.ears.onEnd("nothing");
        assertEquals(3, r.runs);
        r.ears.finishAsked();
        r.ears.onEnd("nothing");
        assertEquals("[note this]", r.finals.toString());
    }
}
