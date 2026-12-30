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

    @Test
    public void collapsedPenguinHidesOnlyForThisChatsCardNotAnotherChats() throws Exception {
        assertTrue("this chat itself shows its pending card -> hide collapsed penguin",
                WaitingScreens.fullChatCardHidesBubble(true, true, true));
        assertTrue("this chat shows its own waiting card with no other pending card -> hide collapsed penguin",
                WaitingScreens.fullChatCardHidesBubble(true, false, false));
        assertFalse("another chat has a pending card -> do not hide collapsed penguin",
                WaitingScreens.fullChatCardHidesBubble(true, true, false));
        assertFalse("no open card in full chat -> do not hide collapsed penguin",
                WaitingScreens.fullChatCardHidesBubble(false, true, true));

        // Combined with bubbleWanted: when another chat has a pending card, bubble remains wanted even if
        // the current full chat has an open card of its own (e.g. a waiting item).
        assertFalse(WaitingScreens.fullChatCardHidesBubble(true, true, false));
        assertTrue(WaitingScreens.bubbleWanted(true, false, true, true, false));

        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue("Bubble gates fullChatCardOpen on this chat showing the pending card",
                bubble.contains("WaitingScreens.fullChatCardHidesBubble(((ChatActivity) Screen.current()).hasOpenCard(),")
                        && bubble.contains("((ChatActivity) Screen.current()).showsChat(cardChat)"));
    }
}
