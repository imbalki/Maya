package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Linux tools asked for first (C5): only a tap turns them on, then one carry-on message of Maya's own. */
public class LinuxToolsAskTest {
    @Test
    public void onlyATapOnTurnOnTurnsThemOn() {
        assertTrue(LinuxToolsAsk.turnsOn(new CardAnswer.Answer(true, "Turn on", CardAnswer.Origin.TAP), "Turn on"));
        assertFalse(LinuxToolsAsk.turnsOn(new CardAnswer.Answer(true, "Turn on", CardAnswer.Origin.SPOKEN), "Turn on"));
        assertFalse(LinuxToolsAsk.turnsOn(new CardAnswer.Answer(true, "Turn on", CardAnswer.Origin.TYPED), "Turn on"));
        assertFalse(LinuxToolsAsk.turnsOn(new CardAnswer.Answer(true, "Turn on", CardAnswer.Origin.REMOTE), "Turn on"));
        assertFalse(LinuxToolsAsk.turnsOn(new CardAnswer.Answer(true, "Not now", CardAnswer.Origin.TAP), "Turn on"));
        assertFalse(LinuxToolsAsk.turnsOn(null, "Turn on"));
    }

    @Test
    public void carryOnOnlyAfterAnAskedJobWhenToolsComeOn() {
        assertTrue(LinuxToolsAsk.shouldCarryOn(true, false, true));
        assertFalse("already on needs nothing", LinuxToolsAsk.shouldCarryOn(true, true, true));
        assertFalse("turning off never carries on", LinuxToolsAsk.shouldCarryOn(true, true, false));
        assertFalse("no waiting job: the person turned them on for themselves", LinuxToolsAsk.shouldCarryOn(false, false, true));
    }

    @Test
    public void carryOnWaitsForARunningTurnAndSkipsStoppedOrFailedOnes() {
        assertTrue(LinuxToolsAsk.sendNow(false));
        assertFalse(LinuxToolsAsk.sendNow(true));
        assertTrue(LinuxToolsAsk.sendAfterRun(null));
        assertTrue(LinuxToolsAsk.sendAfterRun(""));
        assertFalse(LinuxToolsAsk.sendAfterRun("stopped"));
        assertFalse(LinuxToolsAsk.sendAfterRun("failed"));
    }

    @Test
    public void promptIsTheAgreedMessage() {
        assertEquals("Linux tools are on now. Carry on with what the user asked.", LinuxToolsAsk.PROMPT);
    }
}
