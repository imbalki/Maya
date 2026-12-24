package app.maya;

import org.junit.Test;

import static org.junit.Assert.*;

/** S0's compile-only API stubs must fail closed until their owning pieces implement them. */
public class S0StubsTest {
    @Test
    public void cardsAskAndSpokenYesOnlyForMessageMailCall() {
        assertEquals(MayaCards.Decision.ASK, MayaCards.approval(null));
        for (MayaCards.Action action : MayaCards.Action.values()) {
            assertEquals(MayaCards.Decision.ASK, MayaCards.approval(action));
            boolean spoken = action == MayaCards.Action.MESSAGE || action == MayaCards.Action.MAIL
                    || action == MayaCards.Action.CALL;
            assertEquals(action.name(), spoken, VoiceAnswers.spokenYesAllowed(action));
        }
        assertFalse(VoiceAnswers.spokenYesAllowed(null));
    }

    @Test
    public void externalActionsDoNothing() {
        assertNull(ContactNames.exactName(null, "shortened"));
        assertNull(ScreenshotFile.save(null, null));
        assertFalse(ScreenshotFile.share(null, null, "target"));
        assertFalse(PlaceCall.place(null, "destination"));
        assertFalse(TextBack.send(null, "destination", "message"));
        assertFalse(MayaChats.send(null, "chat", "message"));
        assertFalse(MayaChats.stop(null, "chat"));
        assertNull(MayaChats.read(null, "chat"));
        assertNull(MayaChats.runningTask(null));
        assertNull(StoreLinks.playStoreLink("package"));
    }

    @Test
    public void accountsSpeechAndModelsStayOff() {
        assertFalse(KiloAuth.signedIn(null));
        assertFalse(KiloAuth.startSignIn(null));
        assertFalse(SarvamSpeech.available(null));
        assertFalse(OpenRouterSpeech.available(null));
        assertFalse(WhisperPhone.available(null));
        assertFalse(LiveTalk.start(null));
        assertFalse(WakeWord.start(null));
        assertFalse(LiteRtEngine.available(null));
        MayaLook.apply(null);
    }
}
