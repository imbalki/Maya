package app.maya;

import org.junit.Test;

import static org.junit.Assert.*;

/** S0's compile-only API stubs must fail closed until their owning pieces implement them. */
public class S0StubsTest {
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

    @Test
    public void externalActionsDoNothing() {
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
}
