package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LiveQuestionWordsTest {
    private static final MayaCards.Action QUESTION = MayaCards.Action.QUESTION;
    private static final List<String> OPTIONS = Arrays.asList("128", "256", "512");

    @Test public void typedAndSpokenWordsAnswerOnTheFirstTry() {
        for (boolean spoken : new boolean[]{false, true}) {
            assertEquals(LiveHold.Reply.CHOICE, LiveHold.cardReply(QUESTION, OPTIONS, "256", spoken));
            assertEquals(LiveHold.Reply.WORDS, LiveHold.cardReply(QUESTION, OPTIONS, "384", spoken));
            assertEquals(LiveHold.Reply.WORDS, LiveHold.cardReply(QUESTION, OPTIONS, "256, and check the other shop too", spoken));
            assertEquals(LiveHold.Reply.WORDS, LiveHold.cardReply(QUESTION, OPTIONS, "Actually, check refurbished too", spoken));
            assertEquals(LiveHold.Reply.REPLACE, LiveHold.cardReply(QUESTION, OPTIONS, "Stop this job and find a recipe", spoken));
            assertEquals(LiveHold.Reply.REPEAT, LiveHold.cardReply(QUESTION, OPTIONS, "um", spoken));
        }
        assertNull(LiveHold.choice(OPTIONS, "256, and check the other shop too", true));
        assertEquals("256", LiveHold.choice(OPTIONS, "256", true));
        assertTrue(LiveHold.reworkAnswer("ANSWER (typed by the user): “256, and check the other shop too”")
                .contains("“256, and check the other shop too” These are the user's own words and may add to or change"));
    }

    @Test public void approvalCardsNeverReceiveAnswersFromTheQuestionPath() {
        List<String> actionOptions = Arrays.asList("Approve", "Send it", "256");
        for (MayaCards.Action action : Arrays.asList(null, MayaCards.Action.UNCLEAR, MayaCards.Action.MESSAGE,
                MayaCards.Action.PAYMENT, MayaCards.Action.DELETE, MayaCards.Action.COMMAND, MayaCards.Action.LINUX_TOOLS)) {
            for (String words : Arrays.asList("yes", "ok", "approve", "send it", "256", "384",
                    "256, and check the other shop too", "Actually, check refurbished too", "Stop this job and find a recipe")) {
                assertFalse(LiveHold.question(action, actionOptions));
                assertFalse(LiveHold.fitsKeptAnswer(action, "Which number?", actionOptions, words));
                assertEquals(LiveHold.Reply.UNUSED, LiveHold.cardReply(action, actionOptions, words, false));
                assertEquals(LiveHold.Reply.UNUSED, LiveHold.cardReply(action, actionOptions, words, true));
            }
        }
        assertFalse("even the QUESTION action can be carried in a confirm card", LiveHold.question(QUESTION, null));
        assertFalse(LiveHold.question(QUESTION, java.util.Collections.emptyList()));
        assertEquals(LiveHold.Reply.UNUSED, LiveHold.cardReply(QUESTION, null, "yes", true));
    }

    @Test public void aRecentFitIsTakenOnceAndTheOtherWordsBecomeNotes() {
        LiveHold.KeptWords kept = new LiveHold.KeptWords();
        kept.add("128", 100);
        kept.add("check both shops", 11_000);
        kept.add("two hundred and fifty six", 12_000);
        assertNull(kept.takeAnswer(16_000, MayaCards.Action.PAYMENT, "How many?", OPTIONS));
        assertEquals("two hundred and fifty six", kept.takeAnswer(16_000, QUESTION, "How many?", OPTIONS));
        assertNull(kept.takeAnswer(16_000, QUESTION, "How many?", OPTIONS));
        assertEquals("128", kept.takeNote(16_000, false));
        assertNull(kept.takeNote(16_000, false));
        assertEquals("check both shops", kept.takeNote(16_000, true));
        assertNull(kept.takeNote(16_000, true));
        kept.add("512", 18_000);
        assertEquals("512", kept.takeAnswer(24_000, QUESTION, "Which size?", OPTIONS));
        assertNull(kept.takeNote(24_000, true));
    }
}
