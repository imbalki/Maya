package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Spoken yes / no / once (S3). TODO(fluent-speaker-check): Hindi and Tamil words need a fluent speaker's check.
 */
public class VoiceAnswersTest {

    private static final List<String> CONTACT = Arrays.asList("This time", "Always", "Never");
    private static final List<String> QUESTION = Arrays.asList("Done", "I can't");

    @Test
    public void englishHindiTamilYesNoOnce() {
        for (String yes : Arrays.asList("yes", "yeah", "yep", "ok", "okay", "sure", "approve",
                "haan", "haa", "ji haan", "हाँ", "हां", "जी हाँ",
                "aam", "aama", "sari", "ஆம்", "ஆமா", "சரி")) {
            assertEquals(yes, VoiceAnswers.Heard.YES, VoiceAnswers.parse(yes));
        }
        for (String no : Arrays.asList("no", "nope", "nah", "don't", "cancel", "deny", "stop",
                "nahi", "nahin", "mat", "नहीं", "नही", "मत",
                "illai", "vendam", "இல்லை", "வேண்டாம்")) {
            assertEquals(no, VoiceAnswers.Heard.NO, VoiceAnswers.parse(no));
        }
        for (String once : Arrays.asList("this time", "just this time", "once", "just once",
                "is baar", "ek baar", "sirf is baar", "इस बार", "एक बार",
                "intha murai", "oru murai", "இந்த முறை", "ஒரு முறை")) {
            assertEquals(once, VoiceAnswers.Heard.ONCE, VoiceAnswers.parse(once));
        }
    }

    @Test
    public void yesButChangeItIsNotAYes() {
        assertEquals(VoiceAnswers.Heard.NOT_A_YES, VoiceAnswers.parse("yes but change it"));
        assertEquals(VoiceAnswers.Heard.NOT_A_YES, VoiceAnswers.parse("yes but send it tomorrow"));
        assertEquals(VoiceAnswers.Heard.NOT_A_YES, VoiceAnswers.parse("haan lekin change"));
        assertEquals(VoiceAnswers.Result.NONE,
                VoiceAnswers.decide(MayaCards.Action.MESSAGE, null, "yes but change it"));
    }

    @Test
    public void spokenNoAlwaysWorks() {
        for (MayaCards.Action a : MayaCards.Action.values()) {
            if (a == MayaCards.Action.LINUX_TOOLS) { // tap only: spoken words leave it standing
                assertEquals(a.name(), VoiceAnswers.Result.TAP_REQUIRED, VoiceAnswers.decide(a, null, "no"));
                continue;
            }
            assertEquals(a.name(), VoiceAnswers.Result.DENY, VoiceAnswers.decide(a, null, "no"));
            assertEquals(a.name(), VoiceAnswers.Result.DENY, VoiceAnswers.decide(a, CONTACT, "no"));
        }
        for (String no : Arrays.asList("no", "nope", "don't", "never mind", "nahi", "stop")) {
            assertEquals(VoiceAnswers.Result.DENY, VoiceAnswers.decide(MayaCards.Action.MESSAGE, CONTACT, no));
            assertNull("only this time: " + no, VoiceAnswers.denyOption(CONTACT, no));
            assertEquals("Don't", VoiceAnswers.denyOption(Arrays.asList("This time", "Don't", "Never"), no));
        }
        assertEquals("Never", VoiceAnswers.denyOption(CONTACT, "Never!"));
        assertEquals("Never", VoiceAnswers.denyOption(Arrays.asList("This time", "Don't", "Never"), "never"));
    }

    @Test
    public void aTextOrACallIsAnsweredOnItsFullCardOnly() throws Exception {
        assertTrue(VoiceAnswers.onlyOnCard(MayaCards.Action.CALL, false));
        assertTrue(VoiceAnswers.onlyOnCard(MayaCards.Action.CALL, true));
        assertTrue(VoiceAnswers.onlyOnCard(MayaCards.Action.MESSAGE, false));
        assertFalse(VoiceAnswers.onlyOnCard(MayaCards.Action.MESSAGE, true));
        assertFalse(VoiceAnswers.onlyOnCard(MayaCards.Action.QUESTION, false));
        String note = TestFiles.read("src/main/java/app/maya/Triggers.java");
        assertTrue(note.contains("quiet ? c.getString(R.string.maya_needs_ok)"));
        assertTrue("no answers", note.contains("!cardId.isEmpty() && !quiet"));
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        int at = bubble.indexOf("boolean answerFromNotice(");
        assertTrue("nor from an old one", bubble.substring(at, at + 400).contains("Triggers.onlyOnCard("));
    }

    @Test
    public void onlyAPlainNoWhereNewWordsAreAsked() {
        for (String no : Arrays.asList("no", "Stop.", "cancel", "Don't send it", "no please", "Please cancel this text", "never mind",
                "Nevermind", "Ji, cancel", "forget it", "No, don't send the message", "ok stop")) assertTrue(no, VoiceAnswers.onlyNo(no));
        for (String text : Arrays.asList("No, I can't come", "stop by at five", "not today", "", "cancel the booking",
                "don't send the parcel", "never mind the rain, come", "please cancel this text subscription")) assertFalse(text, VoiceAnswers.onlyNo(text));
    }

    @Test
    public void writtenWordsThatMeanNo() {
        for (String no : Arrays.asList("no", "No, leave it", "don't", "please don't", "forget it, don't send it", "Cancel that please now"))
            assertTrue(no, VoiceAnswers.refuses(no));
        for (String other : Arrays.asList("say I'm not coming today", "make it shorter", "yes", ""))
            assertFalse(other, VoiceAnswers.refuses(other));
    }

    @Test
    public void ordinaryQuestionsCanBeAnsweredAloud() {
        assertEquals(VoiceAnswers.Result.NONE, VoiceAnswers.decide(MayaCards.Action.QUESTION, QUESTION, "yes"));
        assertEquals(VoiceAnswers.Result.APPROVE_ONCE, VoiceAnswers.decide(MayaCards.Action.QUESTION, null, "yes"));
        assertEquals(VoiceAnswers.Result.DENY, VoiceAnswers.decide(MayaCards.Action.QUESTION, QUESTION, "no"));
        assertTrue(VoiceAnswers.originMayApprove(MayaCards.Action.QUESTION, CardAnswer.Origin.SPOKEN, true));
        assertTrue(VoiceAnswers.originMayApprove(MayaCards.Action.QUESTION, CardAnswer.Origin.TYPED, true));
    }

    @Test
    public void liveVoiceNeverSaysApprovedWhenTheCardRefused() {
        VoiceAnswers.Result r = VoiceAnswers.decide(MayaCards.Action.PAYMENT, null, "yes");
        assertEquals(VoiceAnswers.Result.TAP_REQUIRED, r);
        assertEquals("Please tap to confirm", VoiceAnswers.TAP_PLEASE);
        assertNotEquals("Approved.", VoiceAnswers.TAP_PLEASE);
        assertFalse(VoiceAnswers.originMayApprove(MayaCards.Action.PAYMENT, CardAnswer.Origin.SPOKEN, true));
        assertTrue(VoiceAnswers.originMayApprove(MayaCards.Action.PAYMENT, CardAnswer.Origin.TAP, true));
        assertEquals(VoiceAnswers.Result.DENY, VoiceAnswers.decide(MayaCards.Action.PAYMENT, null, "no"));
    }

    @Test
    public void emptyAndNullAreNone() {
        assertEquals(VoiceAnswers.Heard.NONE, VoiceAnswers.parse(null));
        assertEquals(VoiceAnswers.Heard.NONE, VoiceAnswers.parse(""));
        assertEquals(VoiceAnswers.Heard.NONE, VoiceAnswers.parse("   "));
        assertEquals(VoiceAnswers.Result.NONE, VoiceAnswers.decide(MayaCards.Action.MESSAGE, null, "maybe later"));
        assertNull(VoiceAnswers.thisTimeOption(QUESTION));
    }

    @Test
    public void spokenYesApprovesMessageAndCallThisOnce() {
        for (MayaCards.Action a : Arrays.asList(MayaCards.Action.MESSAGE, MayaCards.Action.CALL)) {
            assertEquals(a.name(), VoiceAnswers.Result.APPROVE_ONCE, VoiceAnswers.decide(a, null, "yes"));
            assertEquals(a.name(), VoiceAnswers.Result.PICK_THIS_TIME, VoiceAnswers.decide(a, CONTACT, "yes"));
            assertEquals(a.name(), VoiceAnswers.Result.PICK_THIS_TIME, VoiceAnswers.decide(a, CONTACT, "this time"));
            assertTrue(a.name(), VoiceAnswers.spokenYesAllowed(a));
        }
        assertEquals("This time", VoiceAnswers.thisTimeOption(CONTACT));
    }

    @Test
    public void payingDeletingAndUnclearStepsNeedATap() {
        for (MayaCards.Action a : Arrays.asList(MayaCards.Action.PAYMENT, MayaCards.Action.DELETE, MayaCards.Action.COMMAND,
                MayaCards.Action.UNCLEAR)) {
            assertEquals(a.name(), VoiceAnswers.Result.TAP_REQUIRED, VoiceAnswers.decide(a, null, "yes"));
            assertEquals(a.name(), VoiceAnswers.Result.TAP_REQUIRED, VoiceAnswers.decide(a, CONTACT, "yes"));
            assertFalse(a.name(), VoiceAnswers.spokenYesAllowed(a));
        }
        for (CardAnswer.Origin o : CardAnswer.Origin.values()) {
            assertEquals(o.name(), o == CardAnswer.Origin.TAP, VoiceAnswers.originMayApprove(MayaCards.Action.PAYMENT, o, true));
            assertTrue(o.name(), VoiceAnswers.originMayApprove(MayaCards.Action.PAYMENT, o, false));
        }
    }

    @Test
    public void wholeUtteranceYesOnceAndNeverEmbedded() {
        assertEquals(VoiceAnswers.Heard.YES, VoiceAnswers.parse("yes"));
        assertEquals(VoiceAnswers.Heard.YES, VoiceAnswers.parse("yes please"));
        assertEquals(VoiceAnswers.Heard.YES, VoiceAnswers.parse("please yes"));
        assertEquals(VoiceAnswers.Heard.YES, VoiceAnswers.parse("yes Maya"));
        assertEquals(VoiceAnswers.Heard.YES, VoiceAnswers.parse("Maya yes"));
        assertEquals(VoiceAnswers.Heard.ONCE, VoiceAnswers.parse("this time"));
        assertEquals(VoiceAnswers.Heard.ONCE, VoiceAnswers.parse("this time please"));
        assertEquals(VoiceAnswers.Heard.NO, VoiceAnswers.parse("not this time"));
        assertEquals(VoiceAnswers.Heard.NOT_A_YES, VoiceAnswers.parse("I said yes yesterday"));
        assertEquals(VoiceAnswers.Heard.NOT_A_YES, VoiceAnswers.parse("yes but change it"));
        assertEquals(VoiceAnswers.Heard.NOT_A_YES, VoiceAnswers.parse("is it ok"));
        assertEquals(VoiceAnswers.Heard.NOT_A_YES, VoiceAnswers.parse("ok wait"));
        assertEquals(VoiceAnswers.Heard.NOT_A_YES, VoiceAnswers.parse("this time last year"));
        for (MayaCards.Action a : Arrays.asList(MayaCards.Action.MESSAGE, MayaCards.Action.CALL)) {
            assertEquals(a.name(), VoiceAnswers.Result.DENY, VoiceAnswers.decide(a, CONTACT, "not this time"));
            assertEquals(a.name(), VoiceAnswers.Result.NONE, VoiceAnswers.decide(a, CONTACT, "I said yes yesterday"));
            assertEquals(a.name(), VoiceAnswers.Result.NONE, VoiceAnswers.decide(a, CONTACT, "this time last year"));
            assertEquals(a.name(), VoiceAnswers.Result.PICK_THIS_TIME, VoiceAnswers.decide(a, CONTACT, "yes please"));
            assertEquals(a.name(), VoiceAnswers.Result.PICK_THIS_TIME, VoiceAnswers.decide(a, CONTACT, "this time"));
        }
        assertNull(VoiceAnswers.matchingOption(CONTACT, "not this time"));
        assertNull(VoiceAnswers.matchingOption(CONTACT, "I want this time please send it"));
        assertEquals("This time", VoiceAnswers.matchingOption(CONTACT, "this time"));
        assertEquals("This time", VoiceAnswers.matchingOption(CONTACT, "This time"));
        assertEquals("Always", VoiceAnswers.matchingOption(CONTACT, "Always"));
        assertEquals("This time", VoiceAnswers.matchingOption(CONTACT, "first"));
        assertNull(VoiceAnswers.matchingOption(CONTACT, "the first time last year"));
        // Hindi: negation is never a yes; whole haan / is baar still are.
        assertEquals(VoiceAnswers.Heard.NO, VoiceAnswers.parse("is baar nahi"));
        assertEquals(VoiceAnswers.Heard.NO, VoiceAnswers.parse("इस बार नहीं"));
        assertEquals(VoiceAnswers.Heard.YES, VoiceAnswers.parse("haan"));
        assertEquals(VoiceAnswers.Heard.YES, VoiceAnswers.parse("haan ji"));
        assertEquals(VoiceAnswers.Heard.ONCE, VoiceAnswers.parse("is baar"));
        assertEquals(VoiceAnswers.Heard.NOT_A_YES, VoiceAnswers.parse("kal haan kaha tha"));
        assertNull(VoiceAnswers.matchingOption(CONTACT, "is baar nahi"));
        // Tamil: illai never a yes; aam / intha murai whole phrases still are.
        assertEquals(VoiceAnswers.Heard.NO, VoiceAnswers.parse("intha murai illai"));
        assertEquals(VoiceAnswers.Heard.NO, VoiceAnswers.parse("இந்த முறை இல்லை"));
        assertEquals(VoiceAnswers.Heard.YES, VoiceAnswers.parse("aam"));
        assertEquals(VoiceAnswers.Heard.ONCE, VoiceAnswers.parse("intha murai"));
        assertEquals(VoiceAnswers.Heard.NOT_A_YES, VoiceAnswers.parse("aam but wait"));
        assertNull(VoiceAnswers.matchingOption(CONTACT, "intha murai illai"));
    }

    @Test
    public void questionCardVoiceMatchesSingleOptionOrHoldsUnmatchedWords() throws Exception {
        List<String> sizes = Arrays.asList("Small", "Large");
        assertEquals("Small", VoiceAnswers.questionOption(sizes, "Small"));
        assertEquals("Small", VoiceAnswers.questionOption(sizes, "first"));
        assertEquals("Small", VoiceAnswers.questionOption(sizes, "first please"));
        assertEquals("Large", VoiceAnswers.questionOption(sizes, "second"));
        assertEquals("Large", VoiceAnswers.questionOption(sizes, "the second one"));
        assertNull("bare yes has no clear yes-option among Small/Large",
                VoiceAnswers.questionOption(sizes, "yes"));

        // Clear single yes-option answers at once; two yes-options stay ambiguous.
        List<String> yesCheck = Arrays.asList("Yes, check it", "No");
        assertEquals("Yes, check it", VoiceAnswers.questionOption(yesCheck, "yes"));
        assertEquals("Yes, check it", VoiceAnswers.questionOption(yesCheck, "yeah"));
        assertEquals("Yes, check it", VoiceAnswers.questionOption(yesCheck, "haan"));
        assertNull("two yes-options are ambiguous",
                VoiceAnswers.questionOption(Arrays.asList("Yes, now", "Yes, later"), "yes"));

        // Unmatched words, TV talk, and half sentences must NOT match an option.
        for (String stray : new String[]{"fresh coffee is fine", "the match starts at eight", "maybe we should",
                "not small", "wait a second I think"}) {
            assertNull("must hold: " + stray, VoiceAnswers.questionOption(sizes, stray));
            assertFalse("spoken answerOption must refuse non-option: " + stray,
                    VoiceAnswers.optionAllowed(MayaCards.Action.QUESTION, sizes, stray, CardAnswer.Origin.SPOKEN));
        }
        assertTrue("spoken answerOption allows an exact option",
                VoiceAnswers.optionAllowed(MayaCards.Action.QUESTION, sizes, "Small", CardAnswer.Origin.SPOKEN));
        assertTrue("typed and tapped answers still work as before",
                VoiceAnswers.optionAllowed(MayaCards.Action.QUESTION, sizes, "Medium please", CardAnswer.Origin.TYPED));
        assertTrue(VoiceAnswers.optionAllowed(MayaCards.Action.QUESTION, sizes, "Medium please", CardAnswer.Origin.TAP));

        // Spoken confirmation line and ChatActivity redraw key
        assertEquals("I heard \u201cfresh coffee is fine\u201d. Tap Use this, or say it again.",
                VoiceAnswers.heardPrompt("fresh coffee is fine"));
        String k0 = VoiceAnswers.chatApprovalKey("c1", "Which size?", sizes, false, MayaCards.Action.QUESTION, null);
        String k1 = VoiceAnswers.chatApprovalKey("c1", "Which size?", sizes, false, MayaCards.Action.QUESTION, "fresh coffee is fine");
        assertNotEquals("ChatActivity redraws when heard words appear", k0, k1);

        // The old option guard still applies. Free words now use the question-only answer path.
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue(bubble.contains("VoiceAnswers.optionAllowed("));
        assertTrue(bubble.contains("holdSpokenAnswer("));
        assertFalse("listenForCard must not pass raw unmatched text to answerOption",
                bubble.contains("answerOption(card.id, text.trim(), CardAnswer.Origin.SPOKEN)"));
        String live = TestFiles.read("src/main/java/app/maya/CodexLive.java");
        assertTrue(live.contains("b.answerQuestionWords(card, words, CardAnswer.Origin.SPOKEN)"));
        assertFalse(live.contains("b.holdSpokenAnswer("));
        String talk = TestFiles.read("src/main/java/app/maya/LiveTalk.java");
        assertTrue(talk.contains("&& CodexLive.questionOptions(b) != null;"));
        assertTrue(bubble.contains("if (!LiveHold.question(pendingAction(), pendingOptions())) return false;"));
        assertTrue(bubble.contains("return submitChange(card, words, words, origin, false);"));
        String chat = TestFiles.read("src/main/java/app/maya/ChatActivity.java");
        assertTrue(chat.contains("R.string.card_heard"));
        assertTrue(chat.contains("R.string.card_use_this"));
        assertTrue(chat.contains("R.string.card_say_again"));
    }

    @Test
    public void sayAgainInLiveVoiceRestartsListeningOnceHeldWordsClear() throws Exception {
        // While a question card holds unmatched words, LiveTalk stops listening (cardWaiting = true).
        LiveTurns turns = new LiveTurns();
        long now = 10_000L;
        assertEquals(LiveTurns.Do.STOP_LISTENING,
                turns.next(now, true, false, false, 0, 1500, true, false, true));
        // Simulate an earlier recogniser error back-off before the owner taps "Say it again".
        turns.nothingHeard(TapToTalk.ERR_CLIENT, 500, now, true);
        assertEquals(LiveTurns.Do.NOTHING,
                turns.next(now + 100, false, false, false, 0, 1500, false, false, false));

        // After clearing held words and retrying, LiveTurns listens again immediately when not speaking.
        turns.retryNow();
        assertEquals(LiveTurns.Do.LISTEN,
                turns.next(now + 100, false, false, false, 0, 1500, false, false, false));

        // If Maya was speaking when "Say it again" was tapped, the short echo gap is still kept before listening.
        turns.voiceStopped();
        assertEquals(LiveTurns.Do.NOTHING,
                turns.next(now + 200, false, false, false, 0, 1500, false, false, false));
        assertEquals(LiveTurns.Do.LISTEN,
                turns.next(now + 200 + LiveTurns.ECHO_GAP_MS, false, false, false, 0, 1500, false, false, false));

        // Production wiring: Bubble.sayAgain restarts live listening, CodexLive delegates to LiveTalk,
        // LiveTalk checks canListenAgain and ticks, and ChatActivity's Say it again button calls Bubble.sayAgain.
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        String sayAgain = bubble.substring(bubble.indexOf("boolean sayAgain("), bubble.indexOf("private void paintHeard("));
        assertTrue("Bubble.sayAgain restarts live listening when live voice is on for this chat",
                sayAgain.contains("CodexLive.on(cardChat)") && sayAgain.contains("CodexLive.listenAgainForCard(cardChat)"));

        String live = TestFiles.read("src/main/java/app/maya/CodexLive.java");
        assertTrue("CodexLive.listenAgainForCard delegates to LiveTalk",
                live.contains("static void listenAgainForCard(") && live.contains("LiveTalk.listenAgainForCard(app, ses, awaiting);"));

        String talk = TestFiles.read("src/main/java/app/maya/LiveTalk.java");
        assertTrue("LiveTalk.listenAgainForCard uses canListenAgain and tick",
                talk.contains("static void listenAgainForCard(") && talk.contains("if (!canListenAgain(c, s)) return;")
                        && talk.contains("turns.retryNow();"));

        String chat = TestFiles.read("src/main/java/app/maya/ChatActivity.java");
        assertTrue("ChatActivity Say it again button goes through Bubble.sayAgain",
                chat.contains("svc.bubble().sayAgain(cardId);"));
    }
}
