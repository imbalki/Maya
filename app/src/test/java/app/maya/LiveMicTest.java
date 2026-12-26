package app.maya;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Live voice's own recording: it reads only while its chat is in front, whatever the order of start and stop. */
public class LiveMicTest {
    private final LiveMic mic = new LiveMic();
    private boolean held;

    private LiveMic.Take begin() {
        return mic.begin(() -> !held);
    }

    private void hold() {
        held = true;
        mic.stop();
    }

    @Test
    public void doesNotOpenWhileHeld() {
        held = true;
        assertNull(begin());
        held = false;
        assertNotNull(begin());
    }

    @Test
    public void heldWhileOpeningNeverReads() {
        LiveMic.Take t = begin();
        hold();
        assertFalse(mic.goesOn(t));
        held = false; // back before it had opened: that one stays over, a new one starts
        assertFalse(mic.goesOn(t));
        LiveMic.Take next = begin();
        assertNotNull(next);
        mic.done(t);
        assertTrue("the old one's end leaves the new one on", mic.goesOn(next));
    }

    @Test
    public void heldBetweenTheCheckAndTheStart() {
        boolean[] first = {true};
        assertNull(mic.begin(() -> {
            if (!first[0]) return !held;
            first[0] = false;
            hold(); // right after it was allowed
            return true;
        }));
        held = false;
        assertNotNull("nothing is left behind", begin());
    }

    @Test
    public void heldStopsReadingEvenBeforeStop() {
        LiveMic.Take t = begin();
        assertTrue(mic.goesOn(t));
        held = true;
        assertFalse(mic.goesOn(t));
    }

    @Test
    public void oneAtATime() {
        LiveMic.Take t = begin();
        assertNull(begin());
        mic.done(t);
        assertNotNull(begin());
    }
}
