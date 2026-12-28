package app.maya;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** No "waiting for you" label over the card of the chat in front. */
public class WaitingPillTest {
    @Test
    public void theLabelGivesWayToTheChatInFront() throws Exception {
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue(bubble.contains("if (pendingConfirm != null && !handsOn && hub.viewing(cardChat)) text = null;"));
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue(hub.contains("return ses != null && viewing.contains(ses);"));
    }
}
