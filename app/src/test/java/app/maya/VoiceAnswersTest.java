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
    private static final List<String> ALWAYS_CONFIRM = Arrays.asList("Yes, always", "Just this time", "Don't send");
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
    public void spokenYesApprovesMessageMailCallThisOnce() {
        for (MayaCards.Action a : Arrays.asList(MayaCards.Action.MESSAGE, MayaCards.Action.MAIL, MayaCards.Action.CALL)) {
            assertEquals(a.name(), VoiceAnswers.Result.APPROVE_ONCE, VoiceAnswers.decide(a, null, "yes"));
            assertEquals(a.name(), VoiceAnswers.Result.PICK_THIS_TIME, VoiceAnswers.decide(a, CONTACT, "yes"));
            assertEquals(a.name(), VoiceAnswers.Result.PICK_THIS_TIME, VoiceAnswers.decide(a, CONTACT, "this time"));
            assertEquals(a.name(), VoiceAnswers.Result.PICK_THIS_TIME, VoiceAnswers.decide(a, ALWAYS_CONFIRM, "yes"));
            assertTrue(a.name(), VoiceAnswers.spokenYesAllowed(a));
        }
        assertEquals("This time", VoiceAnswers.thisTimeOption(CONTACT));
        assertEquals("Just this time", VoiceAnswers.thisTimeOption(ALWAYS_CONFIRM));
    }

    @Test
    public void spokenYesOnPayDeletePostCommandUnclearNeedsATap() {
        assertEquals(VoiceAnswers.Result.NONE, VoiceAnswers.decide(MayaCards.Action.PAYMENT, null, "yes"));
        assertEquals(VoiceAnswers.Result.NONE, VoiceAnswers.decide(MayaCards.Action.PAYMENT, CONTACT, "yes"));
        assertFalse(VoiceAnswers.spokenYesAllowed(MayaCards.Action.PAYMENT));
        assertEquals(VoiceAnswers.Result.NONE, VoiceAnswers.decide(MayaCards.Action.UNSEEN, null, "yes"));
        assertEquals(VoiceAnswers.Result.NONE, VoiceAnswers.decide(MayaCards.Action.UNSEEN, CONTACT, "yes"));
        assertFalse(VoiceAnswers.spokenYesAllowed(MayaCards.Action.UNSEEN));
        for (MayaCards.Action a : Arrays.asList(MayaCards.Action.DELETE,
                MayaCards.Action.PUBLIC_POST, MayaCards.Action.COMMAND, MayaCards.Action.UNCLEAR)) {
            assertEquals(a.name(), VoiceAnswers.Result.TAP_REQUIRED, VoiceAnswers.decide(a, null, "yes"));
            assertEquals(a.name(), VoiceAnswers.Result.TAP_REQUIRED, VoiceAnswers.decide(a, CONTACT, "yes"));
            assertFalse(a.name(), VoiceAnswers.spokenYesAllowed(a));
        }
    }

    @Test
    public void spokenNoAlwaysWorks() {
        for (MayaCards.Action a : MayaCards.Action.values()) {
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
        assertEquals("Don't send", VoiceAnswers.denyOption(ALWAYS_CONFIRM, "no"));
    }

    @Test
    public void aTextOrACallIsAnsweredOnItsFullCardOnly() throws Exception {
        assertTrue(VoiceAnswers.onlyOnCard(MayaCards.Action.CALL, false));
        assertTrue(VoiceAnswers.onlyOnCard(MayaCards.Action.CALL, true));
        assertTrue(VoiceAnswers.onlyOnCard(MayaCards.Action.MESSAGE, false));
        assertFalse(VoiceAnswers.onlyOnCard(MayaCards.Action.MESSAGE, true));
        assertFalse(VoiceAnswers.onlyOnCard(MayaCards.Action.QUESTION, false));
        String note = NamelessSpotTest.read("src/main/java/app/maya/Triggers.java");
        assertTrue(note.contains("quiet ? c.getString(R.string.maya_needs_ok)"));
        assertTrue("no answers", note.contains("!cardId.isEmpty() && !quiet"));
        String bubble = NamelessSpotTest.read("src/main/java/app/maya/Bubble.java");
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
        assertEquals(VoiceAnswers.Result.NONE, r);
        assertEquals("Please tap to confirm", VoiceAnswers.TAP_PLEASE);
        assertNotEquals("Approved.", VoiceAnswers.TAP_PLEASE);
        assertFalse(VoiceAnswers.originMayApprove(MayaCards.Action.PAYMENT, CardAnswer.Origin.SPOKEN, true));
        assertFalse(VoiceAnswers.originMayApprove(MayaCards.Action.PAYMENT, CardAnswer.Origin.TAP, true));
        List<String> pay = Arrays.asList("Done", "That's not paying");
        assertEquals("That's not paying", VoiceAnswers.denyOption(pay, "no"));
        assertEquals(VoiceAnswers.Result.DENY, VoiceAnswers.decide(MayaCards.Action.PAYMENT, pay, "no"));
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
        for (MayaCards.Action a : Arrays.asList(MayaCards.Action.MESSAGE, MayaCards.Action.MAIL, MayaCards.Action.CALL)) {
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
}
