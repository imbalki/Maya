package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/** Notification rules stay off until S8 (review finding 4). */
public class RulesGateTest {

    @Test
    public void oneDefaultOffGate() {
        assertFalse(Rules.READY);
        assertFalse(Rules.ready());
        assertEquals("Notification rules are not available yet.", Rules.NOT_YET);
    }

    @Test
    public void noCountdownOrInstantWhileTheGateIsOff() {
        assertEquals(0, Triggers.countdown(null));
        assertEquals(0, Triggers.countdown("any-chat"));
        assertFalse(Triggers.instant(null));
        assertFalse(Triggers.instant("any-chat"));
        assertFalse(Triggers.canRecheck(null, null));
        assertFalse(Triggers.ruleRun(null));
        assertFalse(Triggers.ruleRun("any-chat"));
    }
}
