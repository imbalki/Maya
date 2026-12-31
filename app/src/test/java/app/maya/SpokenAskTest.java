package app.maya;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** A spoken request is read aloud; a typed one, or dictated words changed by hand, is not. */
public class SpokenAskTest {
    @Test
    public void typedWordsAndDraftsPutBackStayTyped() throws Exception {
        SpokenAsk.used();
        SpokenAsk.heard("please call", "please call mum");
        assertFalse("typed words in it", SpokenAsk.matches("please call mum"));
        SpokenAsk.heard("", "call mum");
        SpokenAsk.heard("call mum", "call mum now");
        SpokenAsk.heard("call mum", "call mum now please");
        assertTrue("spoken, then more spoken", SpokenAsk.matches("call mum now please"));
        String mic = TestFiles.read("src/main/java/app/maya/ManualMic.java");
        assertTrue(mic.contains("typed = !sessionBefore.isEmpty() && !SpokenAsk.matches(sessionBefore);"));
        assertTrue(mic.contains("typed = true; // (a draft put back is not spoken)\n            put(before);"));
        assertFalse(mic.contains("edits.isEmpty() ? text"));
    }

    @Test
    public void onlyTheWordsAsHeardCountAsSpoken() throws Exception {
        SpokenAsk.used();
        assertFalse("typed", SpokenAsk.matches("what time is it"));
        SpokenAsk.heard("what time is it");
        assertTrue(SpokenAsk.matches("what time is it "));
        assertTrue("under a quote", SpokenAsk.matches("> earlier\n\nwhat time is it"));
        assertFalse("changed with the keyboard", SpokenAsk.matches("what time is it in Paris"));
        SpokenAsk.used();
        assertFalse("sent once", SpokenAsk.matches("what time is it"));
        String prefs = TestFiles.read("src/main/java/app/maya/Prefs.java");
        assertTrue("a new key, off", prefs.contains("getBoolean(\"speak_typed\", false)"));
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue(hub.contains("SpokenAsk.aloud(app, ses) && !CodexLive.on()"));
        assertTrue(hub.contains("ses.spokenAsk = SpokenAsk.matches(text);"));
    }

    @Test
    public void liveVoiceSendMarksSpokenAskBeforeSendAndLaterTypedStaysSilent() throws Exception {
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        int start = hub.indexOf("String sendSpokenByVoice(Sessions.Session ses, String text, String afterCut) {");
        assertTrue(start > 0);
        String body = hub.substring(start, hub.indexOf("\n    }", start));
        int spokenAt = body.indexOf("ses.spokenAsk = true;");
        int sendAt = body.indexOf("sendWithKind(");
        assertTrue("sendSpokenByVoice sets ses.spokenAsk = true before sendWithKind",
                spokenAt > 0 && sendAt > spokenAt);

        SpokenAsk.used();
        assertFalse("later typed message does not match SpokenAsk", SpokenAsk.matches("check status"));
    }
}
