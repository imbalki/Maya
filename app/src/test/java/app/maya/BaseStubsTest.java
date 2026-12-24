package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

/** S0's empty classes must fail closed until their owning pieces replace these answers with real implementations. */
public class BaseStubsTest {
    @Test
    public void cardsAndVoiceNeverApprove() {
        assertEquals(MayaCards.Decision.ASK, MayaCards.approval(null));
        for (MayaCards.Action action : MayaCards.Action.values()) {
            assertEquals(MayaCards.Decision.ASK, MayaCards.approval(action));
            assertFalse(VoiceAnswers.spokenYesAllowed(action));
        }
    }

    @Test
    public void contactAndOutgoingActionsDoNothing() {
        assertNull(ContactNames.exactName(null, "partial"));
        assertFalse(PlaceCall.place(null, "sample"));
        assertFalse(TextBack.send(null, "sample", "sample"));
        assertFalse(ScreenshotFile.share(null, null, "sample"));
        assertFalse(MayaChats.send(null, "sample", "sample"));
    }

    @Test
    public void dataAndFilesStayUnavailable() {
        assertNull(ScreenshotFile.save(null, null));
        assertNull(StoreLinks.playStoreLink("sample"));
        assertNull(MayaChats.read(null, "sample"));
        assertNull(MayaChats.runningTask(null));
        assertFalse(MayaChats.stop(null, "sample"));
    }

    @Test
    public void servicesCannotStartOrReportReady() {
        assertFalse(KiloAuth.signedIn(null));
        assertFalse(KiloAuth.startSignIn(null));
        assertFalse(SarvamSpeech.available(null));
        assertFalse(OpenRouterSpeech.available(null));
        assertFalse(WhisperPhone.available(null));
        assertFalse(LiteRtEngine.available(null));
        assertFalse(LiveTalk.start(null));
        assertFalse(WakeWord.start(null));
    }
}
