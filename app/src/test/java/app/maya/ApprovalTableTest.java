package app.maya;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * S3 table: every card kind against every way of answering, plus ordinary steps that must stay silent.
 * Live voice uses {@link CardAnswer.Origin#SPOKEN} and {@link VoiceAnswers}; CodexLive must not say Approved
 * when {@link VoiceAnswers.Result#TAP_REQUIRED}.
 */
public class ApprovalTableTest {

    private static final List<String> CONTACT = Arrays.asList("This time", "Always", "Never");

    /** Whether an approving answer from this origin is accepted for this kind. Paying never, from any origin. */
    private static boolean expectedApprove(MayaCards.Action action, CardAnswer.Origin origin) {
        if (action == MayaCards.Action.PAYMENT || action == MayaCards.Action.UNSEEN) return false;
        switch (origin) {
            case TAP:
                return true;
            case SPOKEN:
                return action == MayaCards.Action.MESSAGE || action == MayaCards.Action.MAIL
                        || action == MayaCards.Action.CALL || action == MayaCards.Action.QUESTION;
            case NOTIFICATION:
                return true;
            case TYPED:
                return action == MayaCards.Action.QUESTION;
            case REMOTE:
                return true;
            case AUTOMATIC:
                return action == MayaCards.Action.MESSAGE || action == MayaCards.Action.MAIL;
            case UNKNOWN:
                return false;
            default:
                return false;
        }
    }

    @Test
    public void everyKindAgainstEveryOrigin() {
        for (MayaCards.Action action : MayaCards.Action.values()) {
            for (CardAnswer.Origin origin : CardAnswer.Origin.values()) {
                assertTrue(action + " " + origin + " deny always allowed",
                        VoiceAnswers.originMayApprove(action, origin, false));
                assertEquals(action + " " + origin + " approve",
                        expectedApprove(action, origin),
                        VoiceAnswers.originMayApprove(action, origin, true));
            }
            // Live voice is the same origin as spoken (CodexLive.answerCard asks VoiceAnswers).
            assertEquals(action + " live voice",
                    expectedApprove(action, CardAnswer.Origin.SPOKEN),
                    VoiceAnswers.originMayApprove(action, CardAnswer.Origin.SPOKEN, true));
        }
    }

    @Test
    public void spokenAndLiveVoiceYesNoOncePerKind() {
        for (MayaCards.Action action : MayaCards.Action.values()) {
            VoiceAnswers.Result spokenYes = VoiceAnswers.decide(action, null, "yes");
            VoiceAnswers.Result liveYes = VoiceAnswers.decide(action, CONTACT, "yes");
            VoiceAnswers.Result spokenNo = VoiceAnswers.decide(action, null, "no");
            assertEquals(action + " spoken no", VoiceAnswers.Result.DENY, spokenNo);
            if (action == MayaCards.Action.MESSAGE || action == MayaCards.Action.MAIL
                    || action == MayaCards.Action.CALL) {
                assertEquals(action + " spoken yes", VoiceAnswers.Result.APPROVE_ONCE, spokenYes);
                assertEquals(action + " live yes on contact card", VoiceAnswers.Result.PICK_THIS_TIME, liveYes);
            } else if (action == MayaCards.Action.QUESTION) {
                assertEquals(action + " spoken yes on bare question", VoiceAnswers.Result.APPROVE_ONCE, spokenYes);
                assertEquals(action + " live yes on options", VoiceAnswers.Result.NONE, liveYes);
            } else if (action == MayaCards.Action.PAYMENT || action == MayaCards.Action.UNSEEN) {
                assertEquals(action + " spoken yes never taps Approve", VoiceAnswers.Result.NONE, spokenYes);
                assertEquals(action + " live yes never taps Approve", VoiceAnswers.Result.NONE, liveYes);
            } else {
                assertEquals(action + " spoken yes needs tap", VoiceAnswers.Result.TAP_REQUIRED, spokenYes);
                assertEquals(action + " live yes needs tap", VoiceAnswers.Result.TAP_REQUIRED, liveYes);
            }
        }
    }

    @Test
    public void typedRemoteNotificationAutomaticPairedBrowser() {
        assertTrue(VoiceAnswers.originMayApprove(MayaCards.Action.MESSAGE, CardAnswer.Origin.TYPED, false));
        assertFalse(VoiceAnswers.originMayApprove(MayaCards.Action.MESSAGE, CardAnswer.Origin.TYPED, true));
        assertFalse(VoiceAnswers.originMayApprove(MayaCards.Action.PAYMENT, CardAnswer.Origin.NOTIFICATION, true));
        assertFalse(VoiceAnswers.originMayApprove(MayaCards.Action.PAYMENT, CardAnswer.Origin.REMOTE, true));
        assertFalse(VoiceAnswers.originMayApprove(MayaCards.Action.PAYMENT, CardAnswer.Origin.TAP, true));
        assertTrue(VoiceAnswers.originMayApprove(MayaCards.Action.PUBLIC_POST, CardAnswer.Origin.REMOTE, true));
        assertTrue(VoiceAnswers.originMayApprove(MayaCards.Action.MESSAGE, CardAnswer.Origin.AUTOMATIC, true));
        assertFalse(VoiceAnswers.originMayApprove(MayaCards.Action.CALL, CardAnswer.Origin.AUTOMATIC, true));
        assertFalse(VoiceAnswers.originMayApprove(MayaCards.Action.PAYMENT, CardAnswer.Origin.AUTOMATIC, true));
        assertFalse(VoiceAnswers.originMayApprove(MayaCards.Action.COMMAND, CardAnswer.Origin.AUTOMATIC, true));
        assertFalse(VoiceAnswers.originMayApprove(MayaCards.Action.UNCLEAR, CardAnswer.Origin.UNKNOWN, true));
    }

    @Test
    public void automaticOnlyARuleCountdownAndNeverAnOrdinaryChat() {
        // A notification rule's countdown the person set may approve a message or mail.
        assertTrue(VoiceAnswers.countdownMayApprove(MayaCards.Action.MESSAGE, 10, true));
        assertTrue(VoiceAnswers.countdownMayApprove(MayaCards.Action.MAIL, 5, true));
        // No other card can approve itself, including a message card from an ordinary chat.
        assertFalse(VoiceAnswers.countdownMayApprove(MayaCards.Action.MESSAGE, 10, false));
        assertFalse(VoiceAnswers.countdownMayApprove(MayaCards.Action.MAIL, 30, false));
        assertFalse(VoiceAnswers.countdownMayApprove(MayaCards.Action.MESSAGE, 0, true));
        assertFalse(VoiceAnswers.countdownMayApprove(MayaCards.Action.CALL, 10, true));
        assertFalse(VoiceAnswers.countdownMayApprove(MayaCards.Action.PAYMENT, 10, true));
        assertFalse(VoiceAnswers.countdownMayApprove(MayaCards.Action.DELETE, 10, true));
        assertFalse(VoiceAnswers.countdownMayApprove(MayaCards.Action.PUBLIC_POST, 10, true));
        assertFalse(VoiceAnswers.countdownMayApprove(MayaCards.Action.COMMAND, 10, true));
        assertFalse(VoiceAnswers.countdownMayApprove(MayaCards.Action.UNCLEAR, 10, true));
        assertFalse(VoiceAnswers.countdownMayApprove(MayaCards.Action.QUESTION, 10, true));
        for (MayaCards.Action a : MayaCards.Action.values()) {
            assertFalse(a + " ordinary chat", VoiceAnswers.countdownMayApprove(a, 15, false));
            assertFalse(a + " zero countdown", VoiceAnswers.countdownMayApprove(a, 0, true));
        }
    }

    @Test
    public void notificationNeverOffersApproveBeforeAndroid12() {
        for (MayaCards.Action a : Arrays.asList(MayaCards.Action.DELETE, MayaCards.Action.PUBLIC_POST,
                MayaCards.Action.COMMAND, MayaCards.Action.UNCLEAR, MayaCards.Action.PAYMENT,
                MayaCards.Action.MESSAGE, MayaCards.Action.MAIL, MayaCards.Action.CALL)) {
            assertFalse(a + " sdk 30", VoiceAnswers.notificationMayOfferApprove(a, 30));
            assertFalse(a + " sdk 23", VoiceAnswers.notificationMayOfferApprove(a, 23));
        }
        assertTrue(VoiceAnswers.notificationMayOfferApprove(MayaCards.Action.DELETE, 31));
        assertTrue(VoiceAnswers.notificationMayOfferApprove(MayaCards.Action.PUBLIC_POST, 31));
        assertTrue(VoiceAnswers.notificationMayOfferApprove(MayaCards.Action.COMMAND, 31));
        assertTrue(VoiceAnswers.notificationMayOfferApprove(MayaCards.Action.UNCLEAR, 31));
        assertTrue(VoiceAnswers.notificationMayOfferApprove(MayaCards.Action.MESSAGE, 31));
        assertFalse(VoiceAnswers.notificationMayOfferApprove(MayaCards.Action.PAYMENT, 31));
        assertFalse(VoiceAnswers.notificationMayOfferApprove(MayaCards.Action.PAYMENT, 34));
        assertFalse(VoiceAnswers.notificationMayOfferApprove(MayaCards.Action.UNSEEN, 31));
        assertFalse(VoiceAnswers.notificationMayOfferApprove(MayaCards.Action.UNSEEN, 34));
    }

    @Test
    public void paymentCardNeverOffersApprove() throws Exception {
        Path p = Paths.get("app/src/main/res/values/strings_maya_safety.xml");
        if (!Files.isRegularFile(p)) p = Paths.get("src/main/res/values/strings_maya_safety.xml");
        assertTrue("strings_maya_safety.xml", Files.isRegularFile(p));
        String xml = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
        for (String name : Arrays.asList("maya_pay_yourself", "maya_pay_done", "maya_pay_not",
                "maya_unseen_yourself", "maya_unseen_done")) {
            int start = xml.indexOf("name=\"" + name + "\"");
            assertTrue(name, start > 0);
            int gt = xml.indexOf('>', start);
            int end = xml.indexOf("</string>", gt);
            String body = xml.substring(gt + 1, end);
            assertFalse(name + " offers Approve: " + body, body.toLowerCase().contains("approve"));
        }
        assertTrue(xml.contains("You pay in the store app"));
        assertTrue(xml.contains("Maya never pays"));
        assertTrue(xml.contains("Maya can\\'t read what is here") || xml.contains("Maya can't read what is here"));
    }

    @Test
    public void everyKindAgainstEveryPlaceOffersApproveOrNot() throws Exception {
        for (MayaCards.Action action : MayaCards.Action.values()) {
            boolean handsOn = action == MayaCards.Action.PAYMENT || action == MayaCards.Action.UNSEEN;
            boolean bubble = VoiceAnswers.offersApprove(action, VoiceAnswers.Place.BUBBLE);
            boolean chat = VoiceAnswers.offersApprove(action, VoiceAnswers.Place.CHAT);
            boolean web = VoiceAnswers.offersApprove(action, VoiceAnswers.Place.WEB);
            boolean note = VoiceAnswers.offersApprove(action, VoiceAnswers.Place.NOTIFICATION, 31);
            boolean waiting = VoiceAnswers.offersApprove(action, VoiceAnswers.Place.WAITING);
            assertEquals(action + " bubble", VoiceAnswers.originMayApprove(action, CardAnswer.Origin.TAP, true), bubble);
            assertEquals(action + " chat", VoiceAnswers.originMayApprove(action, CardAnswer.Origin.TAP, true), chat);
            assertEquals(action + " web", VoiceAnswers.originMayApprove(action, CardAnswer.Origin.REMOTE, true), web);
            assertEquals(action + " notification", VoiceAnswers.notificationMayOfferApprove(action, 31), note);
            assertFalse(action + " waiting list never Approve", waiting);
            if (handsOn) {
                assertFalse(action + " bubble", bubble);
                assertFalse(action + " chat", chat);
                assertFalse(action + " web", web);
                assertFalse(action + " notification", note);
            } else if (action != MayaCards.Action.QUESTION) {
                assertTrue(action + " bubble offers Approve", bubble);
                assertTrue(action + " chat offers Approve", chat);
                assertTrue(action + " web offers Approve", web);
                assertTrue(action + " notification sdk 31", note);
            }
            assertFalse(action + " notification sdk 30",
                    VoiceAnswers.offersApprove(action, VoiceAnswers.Place.NOTIFICATION, 30));
            assertTrue(action + " deny still allowed on TAP",
                    VoiceAnswers.originMayApprove(action, CardAnswer.Origin.TAP, false));
            assertTrue(action + " deny still allowed on REMOTE",
                    VoiceAnswers.originMayApprove(action, CardAnswer.Origin.REMOTE, false));
            if (handsOn) {
                assertEquals(VoiceAnswers.WEB_ON_PHONE, VoiceAnswers.webAnswerError(action, true, false));
                assertEquals("applied is success, whatever card comes next",
                        "", VoiceAnswers.webAnswerError(action, true, true));
                assertEquals("", VoiceAnswers.webAnswerError(action, false, true));
            } else {
                assertEquals("", VoiceAnswers.webAnswerError(action, true, true));
                assertEquals(VoiceAnswers.CARD_GONE, VoiceAnswers.webAnswerError(action, true, false));
                assertEquals("", VoiceAnswers.webAnswerError(action, false, true));
            }
        }
        String payKey = VoiceAnswers.chatApprovalKey("c1", "pay", null, false, MayaCards.Action.PAYMENT);
        String msgKey = VoiceAnswers.chatApprovalKey("c1", "pay", null, false, MayaCards.Action.MESSAGE);
        assertTrue(payKey.contains("PAYMENT"));
        assertTrue(msgKey.contains("MESSAGE"));
        assertFalse(payKey.equals(msgKey));

        String chatSrc = source("app/src/main/java/app/maya/ChatActivity.java");
        assertTrue(chatSrc.contains("VoiceAnswers.offersApprove(kind, VoiceAnswers.Place.CHAT)"));
        assertTrue(chatSrc.contains("VoiceAnswers.chatApprovalKey"));
        assertTrue(chatSrc.contains("pendingAction()"));
        assertTrue("Deny stays on a hands-on card", chatSrc.contains("chat_deny"));
        assertTrue("Change stays on a hands-on card", chatSrc.contains("chat_change"));
        String bubbleSrc = source("app/src/main/java/app/maya/Bubble.java");
        assertTrue(bubbleSrc.contains("VoiceAnswers.offersApprove(card.action, VoiceAnswers.Place.BUBBLE)"));
        String webSrc = source("app/src/main/java/app/maya/WebDevices.java");
        assertTrue(webSrc.contains("VoiceAnswers.offersApprove(bubble.pendingAction(), VoiceAnswers.Place.WEB)"));
        assertTrue(webSrc.contains("VoiceAnswers.webAnswerError"));
        assertTrue("answer captures pending before apply",
                webSrc.contains("MayaCards.Action pending = b.pendingAction();"));
        assertTrue("captured pending is used for the answer",
                webSrc.contains("VoiceAnswers.webAnswerError(pending, wantApprove, applied)"));
        int captureAt = webSrc.indexOf("MayaCards.Action pending = b.pendingAction();");
        int applyAt = webSrc.indexOf("b.answerFromRemote(cardId, wantApprove)");
        assertTrue("pending is read once before the answer is applied",
                captureAt >= 0 && applyAt > captureAt);
        String html = source("app/src/main/assets/web/index.html");
        assertTrue(html.contains("card.approve !== false"));
        assertTrue(html.contains("card.approve === false"));
        assertTrue(html.contains("T.web_on_phone"));
        String noteSrc = source("app/src/main/java/app/maya/Triggers.java");
        assertTrue(noteSrc.contains("VoiceAnswers.offersApprove(action, VoiceAnswers.Place.NOTIFICATION"));
        String waitSrc = source("app/src/main/java/app/maya/WaitingActivity.java");
        assertFalse("waiting list has no Approve", waitSrc.contains("chat_approve") || waitSrc.contains("card_approve"));
        assertTrue(waitSrc.contains("waiting_skip"));
        assertTrue(waitSrc.contains("waiting_send"));
    }

    private static String source(String path) throws Exception {
        Path p = Paths.get(path);
        if (!Files.isRegularFile(p) && path.startsWith("app/")) p = Paths.get(path.substring(4));
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    @Test
    public void alwaysNeedsTwoPhysicalTapsAndNeverSpoken() {
        assertTrue(ApprovalRules.canConfirmAlways(CardAnswer.Origin.TAP));
        for (CardAnswer.Origin o : CardAnswer.Origin.values()) {
            if (o == CardAnswer.Origin.TAP) continue;
            assertFalse(o.name(), ApprovalRules.canConfirmAlways(o));
            assertEquals(o.name(), ApprovalRules.AfterAlways.TAP_REQUIRED,
                    ApprovalRules.afterAlways(ApprovalRules.YES_ALWAYS, CardAnswer.Origin.TAP, o));
        }
        assertEquals(VoiceAnswers.Result.NONE,
                VoiceAnswers.decide(MayaCards.Action.MESSAGE, CONTACT, "yes always"));
    }

    @Test
    public void nullUnknownAndOldCardNeverAnswerANewOne() {
        assertEquals(ApprovalRules.Step.ASK, ApprovalRules.decide(null, null, false));
        assertEquals(ApprovalRules.Step.ASK, ApprovalRules.decide(ApprovalRules.Kind.UNKNOWN, SendRules.Choice.ALWAYS, true));
        assertEquals(MayaCards.Action.UNCLEAR, MayaCards.takeNext());
        String shown = CardAnswer.newCardId();
        String old = CardAnswer.newCardId();
        for (CardAnswer.Origin origin : CardAnswer.Origin.values()) {
            assertFalse(origin.name(), CardAnswer.accepts(shown, old, origin, 1000L, 5000L));
        }
    }

    @Test
    public void ordinaryStepsStaySilent() {
        assertEquals(ApprovalRules.Step.GO, ApprovalRules.decide(ApprovalRules.Kind.OTHER, null, false));
        // Open / back / search / type / scroll-like labels in ordinary and social apps
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "com.google.android.keep", false, null,
                        Arrays.asList("Back"), null, false, false, false, false));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "com.google.android.keep", false, null,
                        Arrays.asList("Search"), null, false, false, false, false));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "com.google.android.keep", false, null,
                        Arrays.asList("Open"), null, false, false, false, false));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "com.whatsapp", false, SendRules.Channel.WHATSAPP,
                        Arrays.asList("Emoji"), "com.whatsapp:id/emoji_picker_btn", false, true, false, false));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(true, "com.google.android.keep", false, null,
                        Arrays.asList(), null, true, false, false, false));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "com.instagram.android", false, null,
                        Arrays.asList("Home"), null, false, false, false, false));
        assertFalse(SafetyMode.slideAction(Arrays.asList("Swipe to refresh")));
        assertFalse(SafetyMode.publicPostTap(Arrays.asList("Send")));
        assertFalse(SafetyMode.payTap(Arrays.asList("Send")));
        assertFalse(SafetyMode.deleteTap(Arrays.asList("Send"), "com.whatsapp"));
    }

    @Test
    public void cardsKnowTheirActionKind() {
        assertEquals(MayaCards.Action.CALL, MayaCards.of(ApprovalRules.Kind.CALL, null));
        assertEquals(MayaCards.Action.MESSAGE, MayaCards.of(ApprovalRules.Kind.SEND, SendRules.Channel.SMS));
        assertEquals(MayaCards.Action.MESSAGE, MayaCards.of(ApprovalRules.Kind.SEND, SendRules.Channel.WHATSAPP));
        assertEquals(MayaCards.Action.MAIL, MayaCards.of(ApprovalRules.Kind.SEND, SendRules.Channel.MAIL));
        assertEquals(MayaCards.Action.PAYMENT, MayaCards.of(ApprovalRules.Kind.PAY, null));
        assertEquals(MayaCards.Action.DELETE, MayaCards.of(ApprovalRules.Kind.DELETE, null));
        assertEquals(MayaCards.Action.PUBLIC_POST, MayaCards.of(ApprovalRules.Kind.PUBLIC_POST, null));
        assertEquals(MayaCards.Action.COMMAND, MayaCards.of(ApprovalRules.Kind.COMMAND, null));
        assertEquals(MayaCards.Action.UNCLEAR, MayaCards.of(ApprovalRules.Kind.UNKNOWN, null));
        assertEquals(MayaCards.Action.QUESTION, MayaCards.of(ApprovalRules.Kind.OTHER, null));
        assertEquals(MayaCards.Action.UNCLEAR, MayaCards.of(null, null));
        assertEquals(MayaCards.Action.PAYMENT, MayaCards.ofKept(SafetyMode.Kept.PAY));
        assertEquals(MayaCards.Action.PUBLIC_POST, MayaCards.ofKept(SafetyMode.Kept.PUBLIC_POST));
        assertEquals(MayaCards.Action.UNSEEN, MayaCards.ofKept(SafetyMode.Kept.UNSEEN));
        assertFalse(MayaCards.allowsAlways(MayaCards.Action.UNSEEN));
        MayaCards.takeNext();
        MayaCards.next(MayaCards.Action.COMMAND);
        assertTrue(MayaCards.hasNext());
        assertEquals(MayaCards.Action.COMMAND, MayaCards.peek());
        assertEquals(MayaCards.Action.COMMAND, MayaCards.peek());
        assertEquals(MayaCards.Action.COMMAND, MayaCards.takeNext());
        assertFalse(MayaCards.hasNext());
        assertEquals(null, MayaCards.peek());
        assertEquals(MayaCards.Action.UNCLEAR, MayaCards.takeNext());
    }
}
