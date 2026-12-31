package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

/** Questions that may go on without an answer, and spoken answers. */
public class AskRulesTest {
    private static final List<String> TOWNS = Arrays.asList("Springfield North", "Springfield South");

    @Test
    public void aLookUpMayGoOn() {
        assertTrue(AskRules.mayGoOn("Which town's weather?", TOWNS, "Springfield North", false));
        assertTrue(AskRules.mayGoOn("Trains today or tomorrow?", Arrays.asList("Today", "Tomorrow"), "Today", false));
    }

    @Test
    public void onlyWholeWordsCount() {
        for (String q : new String[]{"Pine Street or Oak Street?", "The pink one or the red one?", "Which postcode?", "Which bookshelf?",
                "Spring or autumn?", "Which context?"}) {
            assertTrue(q, AskRules.mayGoOn(q, TOWNS, "Springfield North", false));
        }
        for (String q : new String[]{"Which PIN?", "Is it cancelled?", "Is it being transferred?", "Two payments or one?", "Emailed already?"}) {
            assertFalse(q, AskRules.mayGoOn(q, TOWNS, "Springfield North", false));
        }
    }

    @Test
    public void goingOnByItselfUsesUpAnEarlierYes() throws Exception {
        Guard.approved("Turn on Bluetooth");
        Guard.screenTaken();
        assertFalse(Guard.takeApproval(false));
        Guard.approved("Turn on Bluetooth");
        assertTrue("it was there to use", Guard.takeApproval(false));
        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java").replace("\r", "");
        String ask = svc.substring(svc.indexOf("String askWithFallback("), svc.indexOf("return \"NO ANSWER in \""));
        assertTrue(ask.contains("Guard.screenTaken();"));
        assertTrue("only while it can be seen", ask.contains("!bubble.cardSeen(card.get())"));
    }

    @Test
    public void theAnswerMustBeOneOfTheOptions() {
        assertFalse(AskRules.mayGoOn("Which town's weather?", TOWNS, "Springfield", false));
        assertFalse(AskRules.mayGoOn("Which town's weather?", TOWNS, "", false));
        assertFalse(AskRules.mayGoOn("Which town's weather?", TOWNS, "Springfield North", true));
    }

    @Test
    public void neverForPayingDeletingOrMessaging() {
        List<String> yesNo = Arrays.asList("Yes", "No");
        for (String q : new String[]{"Pay 500 now?", "Shall I place the order?", "Buy the blue one?", "Go to checkout?", "Add it to the cart?",
                "Delete these photos?", "Remove the old note?", "Should I be deleting these?", "Send this to Sam?", "Is this message ok?",
                "Call Sam now?", "Which Sam should I text?", "Reply to the email?", "Post it?", "Book the table?", "paise bhejo?",
                "हटाएं?", "भेजें?", "அனுப்பு?", "नीचे भुगतान करें?"}) {
            assertFalse(q, AskRules.mayGoOn(q, yesNo, "Yes", false));
        }
        for (String o : new String[]{"Send it", "Delete it", "Pay now", "Order both", "Call them"})
            assertFalse(o, AskRules.mayGoOn("What next?", Arrays.asList("Wait", o), "Wait", false));
    }

    @Test
    public void theTimeStandsStillWhileThePhoneIsUsed() {
        AskRules.Clock c = new AskRules.Clock();
        assertFalse(c.over(0, false));
        assertFalse(c.over(40_000, false));
        assertFalse(c.over(400_000, true));
        assertFalse(c.over(404_000, false));
        assertTrue(c.over(405_000, false));
        assertFalse("not while they touch it", c.over(406_000, true));
    }

    @Test
    public void spokenAnswers() {
        List<String> o = Arrays.asList("Keep 512 GB", "1 TB (+100)", "2 TB (+300)");
        assertEquals(o.get(0), AskRules.spoken(o, "keep 512 GB"));
        assertEquals(o.get(0), AskRules.spoken(o, "512 please"));
        assertEquals(o.get(1), AskRules.spoken(o, "the second one"));
        assertEquals(o.get(2), AskRules.spoken(o, "I want 2 TB"));
        assertNull("either", AskRules.spoken(o, "the TB one"));
        assertNull("their own words", AskRules.spoken(o, "what does the bigger one cost"));
        assertNull(AskRules.spoken(o, "not the 512"));
        List<String> yn = Arrays.asList("Yes", "No");
        assertEquals("Yes", AskRules.spoken(yn, "yes please"));
        assertEquals("No", AskRules.spoken(yn, "No."));
        assertEquals("Basic is fine", AskRules.spoken(Arrays.asList("Basic is fine", "Go bigger"), "basic"));
        assertNull("a no isn't picked from a part of it", AskRules.spoken(Arrays.asList("Don't open", "Try the other app"), "open"));
    }

    @Test
    public void noiseIsNoAnswer() {
        assertTrue(AskRules.noise("hmm"));
        assertTrue(AskRules.noise(" "));
        assertFalse(AskRules.noise("hmm the red one"));
    }

    @Test
    public void onlyTheAskToolGoesOnByItself() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertEquals("one place", 2, tools.split("AskRules\\.mayGoOn\\(", -1).length);
        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java").replace("\r", "");
        String card = svc.substring(svc.indexOf("private String card(String text"), svc.indexOf("static final class QuestionAnswer"));
        assertFalse("approval cards have no such time", card.contains("AskRules"));
    }

    @Test
    public void questionWaitTimeAndWordingMatch() throws Exception {
        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java");
        assertTrue(svc.contains("awaitAnswer(done, rule ? 60_000L : 5 * 60_000L, stepDone, why)"));
        assertTrue(svc.contains("within \" + (rule ? \"a minute\" : \"5 minutes\")"));
        assertTrue(svc.contains("\"caller gone\"") && svc.contains("\"step done\"") && svc.contains("\"time up\""));
        assertTrue(svc.contains("\"question closed: \" + why[0] + \", waited \" + waitedSec + \"s\""));
    }

    @Test
    public void skippedQuestionReplyHandlesFallbackLookUpSafetyApprovalAndStop() throws Exception {
        String withFallback = AskRules.skippedReply("Show all");
        assertTrue(AskRules.isSkippedReply(withFallback));
        assertTrue(withFallback.startsWith("NO ANSWER:"));
        assertTrue(withFallback.contains("skipped"));
        assertTrue(withFallback.contains("\u201cShow all\u201d"));
        assertTrue(withFallback.contains("do not ask it again"));
        assertTrue(withFallback.contains("not an approval"));

        // Known shopping look-up -> app chooses SKIPPED_SHOPPING directly for safe choices, SKIPPED_STOP for risky/hands-on.
        List<String> sizeOpts = Arrays.asList("UK 8", "UK 9", "Any");
        assertEquals(AskRules.SKIPPED_SHOPPING,
                AskRules.skippedReply(null, Boolean.TRUE, "Which shoe size?", sizeOpts, false));
        assertTrue(AskRules.SKIPPED_SHOPPING.contains("Go on with Any for this shopping or price look-up"));
        assertEquals(AskRules.SKIPPED_STOP,
                AskRules.skippedReply(null, Boolean.TRUE, "Type your password, then tap Done", Arrays.asList("Done", "I can't"), true));
        assertEquals(AskRules.SKIPPED_STOP,
                AskRules.skippedReply(null, Boolean.TRUE, "Sign in to ExampleShop?", Arrays.asList("Yes", "No"), false));
        assertEquals(AskRules.SKIPPED_STOP,
                AskRules.skippedReply(null, Boolean.TRUE, "Shall I place the order?", Arrays.asList("Yes", "No"), false));

        // Known non-shopping job (e.g. booking show time) -> app chooses SKIPPED_STOP directly.
        assertEquals(AskRules.SKIPPED_STOP,
                AskRules.skippedReply(null, Boolean.FALSE, "Which show time?", Arrays.asList("7:30 PM", "9:00 PM", "Any"), false));
        assertTrue(AskRules.SKIPPED_STOP.contains("Stop and ask in your reply"));
        assertTrue(AskRules.SKIPPED_STOP.contains("never an approval"));

        // Unknown job (outside caller, null) -> SKIPPED_NO_FALLBACK scopes Any strictly to shopping/price look-up choices.
        String plain = AskRules.skippedReply(null);
        assertEquals(AskRules.SKIPPED_NO_FALLBACK, plain);
        assertEquals(plain, AskRules.skippedReply("   "));
        assertTrue(AskRules.isSkippedReply(plain));
        assertTrue(plain.contains("Go on with Any only if this was a shopping or price look-up choice"));
        assertTrue(plain.contains("which variant each price is for"));
        assertTrue(plain.contains("do not ask it again"));
        assertTrue(plain.contains("For every other question"));
        assertTrue(plain.contains("booking, travel, paying, ordering, deleting, sending, calling, signing in, or a setting"));
        assertTrue(plain.contains("stop and ask in your reply"));
        assertTrue(plain.contains("never an approval"));

        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java").replace("\r", "");
        String card = svc.substring(svc.indexOf("private String card(String text"), svc.indexOf("static final class QuestionAnswer"));
        assertFalse("approval path is untouched by skip rule", card.contains("SKIPPED_") || card.contains("skippedReply"));
        assertTrue("approval deny path intact", card.contains("DENIED by the user. Do not do it; ask what they want instead."));

        String withFbFn = svc.substring(svc.indexOf("String askWithFallback("), svc.indexOf("QuestionAnswer askQuestionWithOrigin("));
        assertTrue("askWithFallback uses skippedReply(fallback, ...) when user skips",
                withFbFn.contains("AskRules.isSkippedReply(a.text)")
                        && withFbFn.contains("AskRules.skippedReply(fallback,"));

        String askFn = svc.substring(svc.indexOf("private QuestionAnswer askQuestionWithOrigin("));
        int stopAt = askFn.indexOf("Background.outsideStopped(key)");
        int skipAt = askFn.indexOf("AskRules.skippedReply(null, shopping");
        assertTrue("Stop on outside session stays checked before skip", stopAt > 0 && skipAt > stopAt);
        assertTrue("app checks shoppingLookUpState", askFn.contains("shoppingLookUpState(chat)"));

        // Skipping a question must ALWAYS clear an earlier yes (Guard.screenTaken()), including with SKIPPED_STOP.
        String skipBranch = askFn.substring(skipAt, askFn.indexOf("return new QuestionAnswer(reply", skipAt));
        assertTrue("skip always calls Guard.screenTaken()", skipBranch.contains("Guard.screenTaken();"));
        assertFalse("Guard.screenTaken() is not skipped on SKIPPED_STOP", skipBranch.contains("SKIPPED_STOP"));
        Guard.approved("Send message to Sam");
        Guard.screenTaken();
        assertFalse("earlier yes cleared on skip", Guard.takeApproval(false));
    }
}
