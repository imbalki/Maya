package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

/** Words heard through a live-voice microphone are checked for room talk before acting. */
public class LiveRoomTalkTest {
    @Test
    public void spokenMessagesTellTheAgentToAskDidYouMeanMeAndUseNoTool() throws Exception {
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        int at = hub.indexOf("private static final String SPOKEN_ROOM");
        assertTrue(at >= 0);
        int method = hub.indexOf("String sendSpokenByVoice(Sessions.Session ses, String text, String afterCut)");
        int end = hub.indexOf("private String spokenNote;", method);
        assertTrue(method > at && end > method);
        String code = hub.substring(method, end);
        String words = hub.substring(at, method);
        assertTrue(words.contains("came through a microphone"));
        assertTrue(words.contains("someone else in the room"));
        assertTrue(words.contains("misheard"));
        assertTrue(words.contains("use no tool"));
        assertTrue(words.contains("ask only \\\"Did you mean me?\\\""));
        assertTrue(words.contains("wait for the answer"));
        assertTrue("the spoken message prompt carries the caveat", code.contains("+ SPOKEN_ROOM"));
        assertTrue("running chats get the same words with the note caveat",
                hub.contains("ses.notes.add(spokenNote == null ? text : text + spokenNote)"));
    }
}
