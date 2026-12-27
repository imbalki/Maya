package app.maya;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** JVM checks for the OpenCode free-limit card and the waiting question shown without the floating bubble. */
public class FreeLimitAndWaitingTest {
    private static String read(String path) throws Exception {
        File f = new File(path);
        if (!f.isFile() && path.startsWith("app/")) f = new File(path.substring(4));
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void freeLimitShowsModelTroubleCardWithThreePlainButtons() throws Exception {
        String strings = read("app/src/main/res/values/strings_maya_screens.xml");
        assertTrue(strings.contains("<string name=\"maya_model_free_limit\">This free model has reached its limit for now.</string>"));
        assertTrue(strings.contains("<string name=\"maya_model_add_provider\">Add a provider</string>"));

        String card = read("app/src/main/java/app/maya/ModelTroubleCard.java");
        assertTrue(card.contains("R.string.maya_failed_try_again"));
        assertTrue(card.contains("R.string.maya_model_choose_other"));
        assertTrue(card.contains("R.string.maya_model_add_provider"));
        assertTrue(card.contains("AddConnectionActivity.class"));
        assertTrue(card.contains("AddConnectionActivity.EXTRA_TAB, AddConnectionActivity.FREE"));

        String hub = read("app/src/main/java/app/maya/ChatHub.java");
        assertTrue(hub.contains("isOpenCodeFreeLimitFailure"));
        assertTrue(hub.contains("R.string.maya_model_free_limit"));
        assertTrue(hub.contains("rememberTroubleRetry"));
        assertTrue(hub.contains("addModelTroubleNote"));
        assertTrue(hub.contains("FreeModels.markLimited(failedModel"));

        String chat = read("app/src/main/java/app/maya/ChatActivity.java");
        assertTrue(chat.contains("retry_task"));
        assertTrue(chat.contains("retryAfterModelIfAsked"));
        assertTrue(chat.contains("chooseModel(true)"));

        String free = read("app/src/main/java/app/maya/FreeModels.java");
        assertTrue(free.contains("static boolean isOpenCodeFreeLimitFailure"));
        assertTrue(free.contains("static boolean isFreeOpenCodeModel"));
    }

    @Test
    public void waitingCardsShowOnMayaScreensWithoutTheFloatingBubble() throws Exception {
        assertFalse(WaitingScreens.listedInFront(false, false, false, false, false));
        assertTrue(WaitingScreens.listedInFront(true, false, false, false, false));
        assertTrue(WaitingScreens.listedInFront(false, true, false, false, false));
        assertTrue(WaitingScreens.listedInFront(false, false, true, false, false));
        assertTrue(WaitingScreens.listedInFront(false, false, false, true, false));
        assertTrue(WaitingScreens.listedInFront(false, false, false, false, true));

        String bubble = read("app/src/main/java/app/maya/Bubble.java");
        assertTrue(bubble.contains("waitingVisibleOnTop"));
        assertTrue(bubble.contains("hidingInMaya()"));
        assertTrue(bubble.contains("top instanceof SetupActivity"));
        assertTrue(bubble.contains("top instanceof MayaActivityActivity"));
        assertTrue(bubble.contains("top instanceof MayaTaskActivity"));
        assertTrue(bubble.contains("waitingVisibleOnTop(cardChat);"));

        String setup = read("app/src/main/java/app/maya/SetupActivity.java");
        assertTrue(setup.contains("renderWaitingBar"));
        assertTrue(setup.contains("MayaChats.waitingCards(this)"));
        assertTrue(setup.contains("MayaChats.openWaitingCard"));
        assertTrue(setup.contains("MayaChats.openWaitingReply"));
        assertTrue(setup.contains("R.string.bubble_pill_waiting_answer"));
        assertTrue(setup.contains("implements") && setup.contains("ChatHub.Listener"));
    }

    @Test
    public void newMessageAfterAFailureMakesTheOldCardSendNothingOld() throws Exception {
        Sessions.Session ses = new Sessions.Session("fresh-1", "opencode");
        ses.setRetryAfterModel("opencode/deepseek-v4.1-flash-free", "- Sent a message", "Send big friend a message");
        assertEquals(TroubleRetry.Attempt.SEND, TroubleRetry.attempt(ses, false));

        // The person ignores the card and sends a new message in the same chat: cleared at once.
        assertTrue(TroubleRetry.clearOnNewMessage(ses));
        assertFalse(ses.hasRetryAfterModel());
        assertEquals("", ses.retryAfterModel);
        assertEquals("", ses.retryAfterDone);
        assertEquals("", ses.retryAfterPrompt);
        assertEquals(TroubleRetry.Attempt.MOVED_ON, TroubleRetry.attempt(ses, false));
        // A second send of the same text sees nothing left to clear.
        assertFalse(TroubleRetry.clearOnNewMessage(ses));

        String hub = read("app/src/main/java/app/maya/ChatHub.java");
        assertTrue(hub.contains("private void clearRetryOnNewMessage"));
        assertTrue(hub.contains("TroubleRetry.clearOnNewMessage(ses)"));
        assertTrue(hub.contains("clearRetryOnNewMessage(ses);"));
        String chat = read("app/src/main/java/app/maya/ChatActivity.java");
        assertTrue(chat.contains("R.string.maya_model_card_moved_on"));
        assertTrue(chat.contains("TroubleRetry.attempt(ses, hub.busy(ses))"));
        String bubble = read("app/src/main/java/app/maya/Bubble.java");
        assertTrue(bubble.contains("TroubleRetry.attempt(chat, hub.busy(chat))"));
        String strings = read("app/src/main/res/values/strings_maya_screens.xml");
        assertTrue(strings.contains("<string name=\"maya_model_card_moved_on\">"));
    }

    @Test
    public void wordsAddedDuringFailedTaskRunNextThenOldCardSendsNothing() throws Exception {
        Sessions.Session ses = new Sessions.Session("fresh-words", "opencode");
        ses.setRetryAfterModel("opencode/deepseek-v4.1-flash-free", "- Sent a message", "Send big friend a message");
        // A message added while the failed task worked runs next through sendNoteAsMessage (LATE_NOTE).
        assertTrue(TroubleRetry.clearsOnNewMessage(FreeModels.SendGate.SenderKind.LATE_NOTE));
        assertTrue(TroubleRetry.clearOnNewMessage(ses));
        assertFalse(ses.hasRetryAfterModel());
        assertEquals(TroubleRetry.Attempt.MOVED_ON, TroubleRetry.attempt(ses, false));

        // Which other sender kinds move the chat on; Continue must not clear (Try again uses it).
        assertTrue(TroubleRetry.clearsOnNewMessage(FreeModels.SendGate.SenderKind.USER));
        assertTrue(TroubleRetry.clearsOnNewMessage(FreeModels.SendGate.SenderKind.SCHEDULED));
        assertTrue(TroubleRetry.clearsOnNewMessage(FreeModels.SendGate.SenderKind.MEMBER));
        assertFalse(TroubleRetry.clearsOnNewMessage(FreeModels.SendGate.SenderKind.CONTINUE));
        assertFalse(TroubleRetry.clearsOnNewMessage(FreeModels.SendGate.SenderKind.CARRY_ON));
        assertFalse(TroubleRetry.clearsOnNewMessage(FreeModels.SendGate.SenderKind.HELPER));
        assertFalse(TroubleRetry.clearsOnNewMessage(FreeModels.SendGate.SenderKind.RULE));
        assertFalse(TroubleRetry.clearsOnNewMessage(FreeModels.SendGate.SenderKind.RECHECK));
        assertFalse(TroubleRetry.clearsOnNewMessage(null));

        String hub = read("app/src/main/java/app/maya/ChatHub.java");
        int note = hub.indexOf("private void sendNoteAsMessage");
        int clear = hub.indexOf("clearRetryOnNewMessage(ses);", note);
        assertTrue("sendNoteAsMessage clears saved retry at its start", clear > note && clear - note < 200);
        assertTrue(hub.contains("TroubleRetry.clearsOnNewMessage(kindNow)"));
        assertTrue(hub.contains("clearRetryOnNewMessage(ses); // (the carried message moved the chat on)"));
        String team = read("app/src/main/java/app/maya/Team.java");
        assertTrue(team.contains("hub.clearRetryOnNewMessage(h)"));
    }

    @Test
    public void doubleTapSendsOnceAndLaterTapsSendNothing() {
        Sessions.Session ses = new Sessions.Session("fresh-2", "opencode");
        ses.setRetryAfterModel("opencode/deepseek-v4.1-flash-free", "", "Call big friend");
        assertEquals(TroubleRetry.Attempt.SEND, TroubleRetry.attempt(ses, false));
        // First tap accepted: the saved retry is cleared and the chat is busy; a quick second tap does nothing.
        ses.clearRetryAfterModel();
        assertEquals(TroubleRetry.Attempt.BUSY, TroubleRetry.attempt(ses, true));
        // Even after the run ends, the same old card sends no generic continuation.
        assertEquals(TroubleRetry.Attempt.MOVED_ON, TroubleRetry.attempt(ses, false));
    }

    @Test
    public void activityWithPlannedOrDoneKeepsTheBubble() throws Exception {
        assertTrue(MayaActivityLogic.listsWaiting(MayaActivityLogic.Filter.ALL));
        assertTrue(MayaActivityLogic.listsWaiting(MayaActivityLogic.Filter.WAITING));
        assertFalse(MayaActivityLogic.listsWaiting(MayaActivityLogic.Filter.PLANNED));
        assertFalse(MayaActivityLogic.listsWaiting(MayaActivityLogic.Filter.DONE));
        assertFalse(WaitingScreens.listedInFront(false, false, false,
                MayaActivityLogic.listsWaiting(MayaActivityLogic.Filter.PLANNED), false));
        assertFalse(WaitingScreens.listedInFront(false, false, false,
                MayaActivityLogic.listsWaiting(MayaActivityLogic.Filter.DONE), false));
        String activity = read("app/src/main/java/app/maya/MayaActivityActivity.java");
        assertTrue(activity.contains("MayaActivityLogic.listsWaiting(filter)"));
        assertTrue(activity.contains("svc.bubble().applyEnabled()"));
    }

    @Test
    public void screensThatShowWaitingOrKeepTheBubble() throws Exception {
        String screens = read("app/src/main/java/app/maya/Screen.java");
        assertTrue(screens.contains("static void activityResumed"));
        assertTrue(screens.contains("static Activity current()"));
        String app = read("app/src/main/java/app/maya/MayaApp.java");
        assertTrue(app.contains("Screen.activityResumed(a)"));
        assertTrue(app.contains("Screen.activityPaused(a)"));
        String activity = read("app/src/main/java/app/maya/MayaActivityActivity.java");
        assertTrue(activity.contains("boolean showsWaiting()"));
        String task = read("app/src/main/java/app/maya/MayaTaskActivity.java");
        assertTrue(task.contains("boolean showsWaitingFor"));
        String strings = read("app/src/main/res/values/strings_maya_screens.xml");
        assertTrue(strings.contains("<string name=\"maya_waiting_bar_body\">"));
        assertTrue(strings.contains("<string name=\"maya_waiting_bar_open_failed\">"));
    }
}
