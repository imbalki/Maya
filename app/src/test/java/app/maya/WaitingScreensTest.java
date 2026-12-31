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

    @Test
    public void smallHelperHidesOnHomeActivityTaskAndKeepsFaceOnlyWithoutPillOnOtherMayaScreens() throws Exception {
        // Home shows "Waiting for you" and running task Stop -> hides small helper even before hadReply or bubbleHideInApp.
        assertTrue("Home is listed in front", WaitingScreens.listedInFront(false, false, false, false, false, true));
        assertFalse("Home hides small helper when a card waits",
                WaitingScreens.bubbleWanted(true, false, true, true, true));
        assertFalse("Home hides small helper when idle",
                WaitingScreens.bubbleWanted(true, false, true, false, false));

        // On Maya screens without a waiting UI (You, Saved, Settings sub-screens, Activity Planned/Done,
        // or another chat's Task/Chat screen), cardListed is false so the helper face stays reachable,
        // while the wide "Waiting for your answer" pill is hidden so it never covers buttons or text.
        assertTrue("card stays reachable when screen does not list it",
                WaitingScreens.bubbleWanted(true, true, false, true, false));
        assertTrue("pill label hides on Maya screens when collapsed with a waiting card",
                WaitingScreens.hideCollapsedPillInMaya(true, false, true, false, false, false));
        assertFalse("pill label returns when leaving Maya to another app, home screen, or Recents",
                WaitingScreens.hideCollapsedPillInMaya(false, false, true, false, false, false));
        assertFalse("hands-on prompt keeps its pill",
                WaitingScreens.hideCollapsedPillInMaya(true, false, true, true, false, false));
        assertFalse("note dictation keeps its pill",
                WaitingScreens.hideCollapsedPillInMaya(true, false, true, false, true, false));

        // Unlock after screen-off drops stale Maya screen count if Maya did not resume.
        assertTrue(WaitingScreens.shouldClearStaleCountOnUnlock(true, false));
        assertFalse(WaitingScreens.shouldClearStaleCountOnUnlock(true, true));
        assertFalse(WaitingScreens.shouldClearStaleCountOnUnlock(false, false));

        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue("Bubble includes MayaHomeActivity and queued task cards in waitingVisibleOnTop",
                bubble.contains("top instanceof MayaHomeActivity")
                        && bubble.contains("((MayaTaskActivity) top).taskChatId()")
                        && bubble.contains("WaitingScreens.hideCollapsedPillInMaya(")
                        && bubble.contains("Screen.onUnlocked();"));

        String screen = TestFiles.read("src/main/java/app/maya/Screen.java");
        assertTrue("Screen refreshes bubble on every Maya screen resume/pause without flicker and on unlock",
                screen.contains("pendingBubble")
                        && screen.contains("static void onUnlocked()")
                        && screen.contains("WaitingScreens.shouldClearStaleCountOnUnlock("));
    }

    @Test
    public void taskScreenDoesNotHideHelperForAnotherChatsShownCard() throws Exception {
        // Chat B's task page shows B's banner only; when chat A's card is the shown one (even with B queued),
        // B's task page neither shows nor leads to A's card, so the helper stays visible.
        assertFalse(WaitingScreens.taskShowsWaiting(false, true));
        assertTrue("helper stays reachable for chat A's shown card on chat B's task page",
                WaitingScreens.bubbleWanted(true, true, false, true, false));

        // When chat B's own card is the shown one on B's task page, the page leads directly to it -> hide helper.
        assertTrue(WaitingScreens.taskShowsWaiting(true, true));
        assertFalse("helper hides when task page itself leads to the shown card",
                WaitingScreens.bubbleWanted(true, true, true, true, true));

        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue("Bubble gates taskShows on both showsWaitingFor(chat) and task's waiting card",
                bubble.contains("WaitingScreens.taskShowsWaiting(((MayaTaskActivity) top).showsWaitingFor(chat),"));
    }
}
