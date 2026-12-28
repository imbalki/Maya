package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Live voice speaks one short card line, never the whole card, and approvals still take a tap. */
public class LiveCardTest {
    private static int words(String s) {
        return s.trim().isEmpty() ? 0 : s.trim().split("\\s+").length;
    }

    private static void shortLine(String line) {
        assertTrue("too long: " + line.length() + " " + line, line.length() <= LiveCard.MAX_CHARS);
        assertTrue("too many words: " + words(line) + " " + line, words(line) <= LiveCard.MAX_WORDS);
    }

    @Test
    public void approvalUsesShortSayOrFirstSentenceWithAmountAndRealButton() {
        String card = "Two flights from Springfield to Riverton tomorrow morning, total 13,607 rupees including taxes "
                + "and fees, and a hotel for two nights near the station.";
        String said = LiveCard.approval(card, "Two flights, 13,607 rupees.", "Approve");
        assertEquals("Two flights, 13,607 rupees. Tap Approve on the screen.", said);
        shortLine(said);

        String made = LiveCard.approval(card, "This say is far too long to be read aloud before asking for a tap on the "
                + "card because it goes on and on", "Approve");
        assertTrue(made, made.endsWith("Tap Approve on the screen."));
        assertTrue("amount kept: " + made, made.contains("13,607"));
        assertTrue("the whole card is not read", made.length() < card.length());
        shortLine(made);

        shortLine(LiveCard.approval("Pay the shop", null, "Pay now"));
        assertTrue(LiveCard.approval("Pay the shop", null, "Pay now").contains("Tap Pay now on the screen."));
    }

    @Test
    public void cardsWithTheirOwnChoicesNameThisTimeOrYourChoice() throws Exception {
        assertEquals("This time", LiveCard.approvalButton(Arrays.asList("This time", "Always", "Never"), "Approve"));
        assertEquals("your choice", LiveCard.approvalButton(Arrays.asList("12345", "67890"), "Approve"));
        assertEquals("Approve", LiveCard.approvalButton(null, "Approve"));
        assertTrue(LiveCard.approval("Which number?", null, LiveCard.approvalButton(Arrays.asList("12345", "67890"), "Approve"))
                .endsWith("Tap your choice on the screen."));
        String live = TestFiles.read("src/main/java/app/maya/CodexLive.java");
        assertTrue("cardLine names a non-question card's own button",
                live.contains("LiveCard.approvalButton(options, c.getString(R.string.chat_approve))"));
        assertTrue("agentWaiting fallback also uses options",
                live.contains("LiveCard.approvalButton(inputOptions(input), app.getString(R.string.chat_approve))"));
    }

    @Test
    public void questionKeepsShortOptionsOnlyAndThenListens() {
        String q = "Which colour do you want for the new phone case that ships tomorrow?";
        String yesNo = LiveCard.question(q, Arrays.asList("Red", "Blue"), null, "Say your answer, or tap it.");
        assertTrue(yesNo, yesNo.contains("Options: Red, Blue."));
        assertTrue(yesNo, yesNo.endsWith("Say your answer, or tap it."));
        shortLine(yesNo);

        String many = LiveCard.question(q, Arrays.asList("One", "Two", "Three", "Four"), null, "Say your answer, or tap it.");
        assertFalse(many, many.contains("Options:"));
        shortLine(many);
        String longOption = LiveCard.question(q, Arrays.asList("Keep the first one", "No"), null, "Say your answer, or tap it.");
        assertFalse(longOption, longOption.contains("Options:"));
        String three = LiveCard.question("Pick one", Arrays.asList("Yes", "No", "Later"), null, "Say your answer, or tap it.");
        assertTrue(three, three.contains("Options: Yes, No, Later."));
        shortLine(three);

        assertEquals("Which one? Say your answer, or tap it.",
                LiveCard.question("Which one?", Collections.singletonList("Only"), "Which one?", "Say your answer, or tap it."));
        assertTrue(LiveCard.question(q, Arrays.asList("Red", "Blue"), "Red or blue?", "Say your answer, or tap it.")
                .startsWith("Red or blue? Say your answer"));
    }

    @Test
    public void confirmAndAskToolsOfferSayAndLiveVoiceUsesIt() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue(tools.contains(".put(\"say\", strProp("));
        assertTrue(tools.split("put\\(\"say\", strProp\\(", -1).length >= 3);
        String service = TestFiles.read("src/main/java/app/maya/MayaService.java");
        assertTrue(service.contains("askConfirm(final String summary, boolean canAuto, final String say)"));
        assertTrue(service.contains("askQuestion(final String question, final java.util.List<String> options, boolean handsOn,"));
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue(bubble.contains("String pendingSay()"));
        String talk = TestFiles.read("src/main/java/app/maya/LiveTalk.java");
        int at = talk.indexOf("private static void readCard(");
        assertTrue(talk.substring(at, talk.indexOf("\n    }", at)).contains("CodexLive.cardLine(b, c)"));
        String live = TestFiles.read("src/main/java/app/maya/CodexLive.java");
        assertTrue(live.contains("LiveCard.question("));
        assertTrue(live.contains("LiveCard.approval("));
        at = live.indexOf("private static boolean answerCard(");
        String answer = live.substring(at, live.indexOf("\n    }", at));
        assertTrue("an approval card always asks for a tap", answer.contains("VoiceAnswers.TAP_PLEASE"));
        assertFalse("a spoken yes never approves an approval card", answer.contains("answerFromLive(")
                || answer.contains("pickFromLive(") || answer.contains("APPROVE_ONCE"));
    }
}
