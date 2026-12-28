package app.maya;

import org.junit.Test;

import java.util.Arrays;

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

    @Test
    public void linuxToolsCardIsTapOnlyInVoice() throws Exception {
        assertEquals(VoiceAnswers.Result.TAP_REQUIRED, VoiceAnswers.decide(MayaCards.Action.LINUX_TOOLS,
                Arrays.asList("Turn on", "Not now"), "yes"));
        assertEquals(VoiceAnswers.Result.TAP_REQUIRED, VoiceAnswers.decide(MayaCards.Action.LINUX_TOOLS,
                Arrays.asList("Turn on", "Not now"), "no"));
        assertEquals(VoiceAnswers.Result.TAP_REQUIRED, VoiceAnswers.decide(MayaCards.Action.LINUX_TOOLS,
                Arrays.asList("Turn on", "Not now"), "Turn on"));
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue("the Linux tools card has its own tap-only kind",
                tools.contains("}, null, null, MayaCards.Action.LINUX_TOOLS, null);"));
        String live = TestFiles.read("src/main/java/app/maya/CodexLive.java");
        assertTrue("question options only for ordinary QUESTION cards",
                live.contains("return b.pendingAction() == MayaCards.Action.QUESTION ? b.pendingOptions() : null;"));
        assertTrue("live voice says the one short Linux tools line",
                live.contains("R.string.linux_tools_tap_only"));
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue("read-aloud does not listen for an answer to the Linux tools card",
                bubble.contains("card.action == MayaCards.Action.LINUX_TOOLS")
                        && bubble.contains("final boolean answer = Prefs.voiceCards(svc) && !tapOnly;"));
    }
}
