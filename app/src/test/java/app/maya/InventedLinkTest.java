package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Fault 3: a link or amount the user never gave is asked about first, never put into a mail quietly. */
public class InventedLinkTest {
    private static final String LINK = "https://meet.example.org/room-42";
    private static final String QUESTION = "Use the meeting link from the 14 March 2026 message? " + LINK;

    @Test
    public void ungivenLinkOrAmountIsCaughtAndAGivenOnePasses() {
        String used = "Join here: " + LINK + " and bring Rs 2,500";
        assertNotNull("link from an old message is not given by 'the link'",
                References.firstNotGiven("Send the link to alice", used));
        assertTrue(References.firstNotGiven("Send the link to alice", used).contains("link " + LINK));
        assertNotNull("amount the user never said is caught",
                References.firstNotGiven("Send the details to alice", "The fee is Rs 2,500"));
        assertNotNull("user only said 'the amount'",
                References.firstNotGiven("Send the amount to alice", "The fee is Rs 2,500"));

        assertNull("the user gave that link and amount",
                References.firstNotGiven("Send " + LINK + " and the fee Rs 2,500", used));
        assertNull("user gave link without scheme",
                References.firstNotGiven("Send meet.example.org/room-42", "Join " + LINK));
        assertNull("user gave amount digits only",
                References.firstNotGiven("The amount is 2500", "The fee is Rs 2,500"));
        assertEquals(1, References.links(used).size());
        assertEquals(1, References.amounts(used).size());
    }

    @Test
    public void aYesOnTheQuestionCardConfirmsTheFoundValueAndANoDoesNot() {
        References.noteAnswer("chat-a", "run-a", QUESTION, "ANSWER: \u201cYes\u201d");
        String givenYes = References.given("chat-a", "run-a", "Send the link to alice");
        assertNull("yes to the shown link + source + date allows it",
                References.firstNotGiven(givenYes, "Join " + LINK));

        References.noteAnswer("chat-b", "run-b", QUESTION, "ANSWER: \u201cNo\u201d");
        String givenNo = References.given("chat-b", "run-b", "Send the link to alice");
        assertNotNull("no keeps the found link unconfirmed",
                References.firstNotGiven(givenNo, "Join " + LINK));

        References.noteAnswer("chat-c", "run-c", "Which link?",
                "ANSWER (typed by the user): \u201chttps://docs.example.org/new-room\u201d");
        String givenTyped = References.given("chat-c", "run-c", "Send the link to alice");
        assertNull("a typed link is given by the user",
                References.firstNotGiven(givenTyped, "Join https://docs.example.org/new-room"));
        assertNotNull("the old found link is still not given",
                References.firstNotGiven(givenTyped, "Join " + LINK));

        References.noteAnswer("chat-d", "run-d", QUESTION, "NO ANSWER: the user did not answer. Don't guess.");
        assertNotNull(References.firstNotGiven(References.given("chat-d", "run-d", "Send the link"),
                "Join " + LINK));
        References.clear("chat-a", "run-a");
        assertNotNull(References.firstNotGiven(References.given("chat-a", "run-a", "Send the link"),
                "Join " + LINK));
    }

    @Test
    public void mailOpeningChecksUnprovidedValuesBeforeShowingTheCardAndAskAnswersAreRecorded() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        int guard = tools.indexOf("References.firstNotGiven(References.given(chat, run, own), usedText)");
        int card = tools.indexOf("String answer = svc.askConfirm(card, false);");
        assertTrue("the unprovided-value check happens before the mail card", guard > 0 && card > guard);
        assertTrue(tools.contains("References.noteAnswer(McpServer.CALLER_CHAT.get(), McpServer.CALLER_RUN.get(),"));
        assertTrue(tools.contains("References.ASK_FIRST"));
        String told = McpServer.INSTRUCTIONS;
        assertTrue(told, told.contains("show it with where it came from and its date"));
        assertTrue(told, told.contains("Never put it in quietly"));
    }
}
