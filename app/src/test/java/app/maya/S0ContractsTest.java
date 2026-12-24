package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

/** Fail-safe contracts of the empty S0 classes, using missing input so no real phone action can occur. */
public class S0ContractsTest {
    @Test
    public void approvalsAndSpokenAnswersFailSafe() {
        assertEquals(MayaCards.Decision.ASK, MayaCards.decide(null));
        for (MayaCards.Action action : new MayaCards.Action[]{MayaCards.Action.PAY, MayaCards.Action.DELETE,
                MayaCards.Action.PUBLIC_POST, MayaCards.Action.PHONE_COMMAND}) {
            assertFalse(VoiceAnswers.spokenYesMayApprove(action));
        }
    }

    @Test
    public void phoneAndChatStubsDoNothingWithoutInput() {
        assertFalse(PlaceCall.place(null, null));
        assertFalse(TextBack.send(null, null, null));
        assertFalse(MayaChats.send(null, null, null));
        assertFalse(MayaChats.stop(null, null));
        assertNull(MayaChats.read(null, null));
        assertNull(MayaChats.runningTask(null));
        assertNull(ContactNames.exactName(null, null));
        assertNull(ScreenshotFile.save(null, null));
        assertNull(StoreLinks.playStore(null));
    }

    @Test
    public void unavailableServicesDoNotStart() {
        assertFalse(KiloAuth.signedIn(null));
        assertFalse(KiloAuth.signIn(null));
        assertFalse(SarvamSpeech.available(null));
        assertFalse(OpenRouterSpeech.available(null));
        assertFalse(WhisperPhone.available(null));
        assertFalse(LiveTalk.start(null));
        assertFalse(WakeWord.start(null));
        assertFalse(LiteRtEngine.available(null));
    }
}
