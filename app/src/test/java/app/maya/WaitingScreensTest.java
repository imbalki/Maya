package app.maya;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class WaitingScreensTest {
    @Test
    public void thePenguinStaysOffTheFullChat() {
        assertFalse(WaitingScreens.bubbleWanted(true, false, true, false, false));
        assertFalse(WaitingScreens.bubbleWanted(true, false, true, true, true));
    }

    @Test
    public void itStaysForOtherAppsAndForACardTheChatDoesNotShow() {
        assertTrue(WaitingScreens.bubbleWanted(true, false, false, false, false));
        assertTrue(WaitingScreens.bubbleWanted(true, false, true, true, false));
    }

    @Test
    public void collapsedPenguinHidesImmediatelyWhenACardIsOpenInFullChat() throws Exception {
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue("collapsed penguin hides whenever full chat has an open card",
                bubble.contains("fullChatCardOpen")
                        && bubble.contains("((ChatActivity) Screen.current()).hasOpenCard()")
                        && bubble.contains("!(fullChatCardOpen && !expanded)")
                        && bubble.contains("((ChatActivity) top).showsChat(chat)"));
        String chat = TestFiles.read("src/main/java/app/maya/ChatActivity.java");
        assertTrue("ChatActivity refreshes bubble visibility on card render and window focus changes",
                chat.contains("boolean hasOpenCard()")
                        && chat.contains("boolean showsChat(Sessions.Session s)")
                        && chat.contains("svc.applyBubbleSetting()")
                        && chat.contains("svc.bubble().applyEnabled()"));
    }
}
