package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** JVM tests for live voice reading long answers in short parts with a read-more offer. */
public class LiveSpeechTest {
    @Test
    public void speakableSkipsTablesLinksSpecListsAndMarks() {
        String answer = "## Result\n**The price is 250.**\n\n| Spec | Value |\n|---|---|\n| Size | 10 |\n\n"
                + "- Size: 10\n- Weight: 200 g\n1. Battery: 5 hours\n\n"
                + "See [the guide](https://example.org/secret?q=1) or https://example.net/x.\n`code` and *italics*.";
        String spoken = LiveSpeech.speakable(answer);
        assertTrue(spoken.startsWith("Result The price is 250."));
        assertTrue(spoken.contains("See the guide"));
        assertTrue(spoken.contains("code and italics"));
        assertFalse(spoken.contains("|"));
        assertFalse(spoken.contains("Size"));
        assertFalse(spoken.contains("Weight"));
        assertFalse(spoken.contains("Battery"));
        assertFalse(spoken.contains("http"));
        assertFalse(spoken.contains("example"));
        assertFalse(spoken.contains("**"));
        assertFalse(spoken.contains("#"));
        assertFalse(spoken.contains("`"));
        assertFalse(spoken.contains("*"));
        assertEquals("", LiveSpeech.speakable(null));
    }

    @Test
    public void longAnswerSplitsIntoShortPartsAndShortOneStaysOnePart() {
        StringBuilder b = new StringBuilder();
        for (int i = 1; i <= 12; i++) b.append("This is sentence number ").append(i).append(" of a made up answer. ");
        List<String> parts = LiveSpeech.chunks(b.toString());
        assertTrue(parts.size() > 1);
        assertTrue(parts.get(0).startsWith("This is sentence number 1"));
        for (String part : parts) {
            assertTrue("too long: " + part.length(), part.length() <= LiveSpeech.MAX_CHARS);
            int ends = 0;
            for (int i = 0; i < part.length(); i++) if (part.charAt(i) == '.') ends++;
            assertTrue("too many sentences: " + ends, ends <= LiveSpeech.MAX_SENTENCES);
        }
        List<String> shortAnswer = LiveSpeech.chunks("The bus leaves at nine.");
        assertEquals(1, shortAnswer.size());
        assertEquals("The bus leaves at nine.", shortAnswer.get(0));
        assertTrue(LiveSpeech.chunks("   ").isEmpty());
        assertTrue(LiveSpeech.speakable("https://example.org/only-a-link").isEmpty());
    }

    @Test
    public void onlyReadMoreYesOrGoOnAsksForTheNextPart() {
        assertTrue(LiveSpeech.wantsMore("read more"));
        assertTrue(LiveSpeech.wantsMore("Read more!"));
        assertTrue(LiveSpeech.wantsMore(" yes. "));
        assertTrue(LiveSpeech.wantsMore("GO ON"));
        assertFalse(LiveSpeech.wantsMore("yes please"));
        assertFalse(LiveSpeech.wantsMore("go on then"));
        assertFalse(LiveSpeech.wantsMore("read more later"));
        assertFalse(LiveSpeech.wantsMore("no"));
        assertFalse(LiveSpeech.wantsMore(""));
        assertFalse(LiveSpeech.wantsMore(null));
    }

    @Test
    public void readingMovesThroughPartsOnlyWhileFresh() {
        LiveSpeech.Reading r = new LiveSpeech.Reading(Arrays.asList("one", "two", "three"), 1_000);
        assertTrue(r.active(1_000));
        assertEquals("two", r.nextPart());
        assertTrue(r.active(1_000));
        assertEquals("three", r.nextPart());
        assertFalse(r.hasMore());
        assertFalse(r.active(1_000));
        r.fresh(2_000);
        assertEquals(2_000 + LiveSpeech.FOLLOW_UP_MS, r.expiresAt);
        LiveSpeech.Reading expiring = new LiveSpeech.Reading(Arrays.asList("one", "two"), 1_000);
        assertFalse(expiring.active(1_001));
        assertTrue(expiring.active(1_000));
    }

    @Test
    public void chatAndVoiceUseLiveSpeechAndTellTheAgentAboutCallMessages() throws Exception {
        String chat = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        String live = TestFiles.read("src/main/java/app/maya/CodexLive.java");
        String prompt = TestFiles.read("linux/system-prompt.md");
        assertTrue(chat.contains("String sendSpokenByVoice(Sessions.Session ses, String text)"));
        assertTrue(chat.contains("[Live voice call]"));
        assertTrue(live.contains("LiveSpeech.chunks(text)"));
        assertTrue(live.contains("LiveSpeech.wantsMore(words)"));
        assertTrue(live.contains("sendSpokenByVoice(s, words, wasCut ? lastCut : null)"));
        assertTrue(live.contains("maya_live_read_more_offer"));
        assertTrue(prompt.contains("[Live voice call]"));
        assertTrue("live voice tracks prompt and card order", live.contains("new LiveSpeech.Order()"));
        assertTrue("read more only for the last prompt before speech", live.contains("order.readMore(reading.promptAt)"));
        assertTrue("card answers only when speech began after the card prompt", live.contains("order.answersCard(cardShownAt, cardPromptAt)"));
        assertTrue("a card that shows ends the offer even without agentWaiting", live.contains("syncCardState(ses);") && live.contains("if (cardUp) reading = null;"));
        assertTrue("late final transcript of a used utterance does nothing", live.contains("lateTranscript"));
        assertTrue("phone voice records its card prompt", TestFiles.read("src/main/java/app/maya/LiveTalk.java").contains("CodexLive.cardPromptSpoken(card);"));
    }

    @Test
    public void oneFinishedUtteranceIsUsedOnceForThePromptLastBeforeItBegan() {
        LiveSpeech.Order o = new LiveSpeech.Order();
        long offer = o.promptSpoken();
        o.begin();
        assertTrue(o.take());
        assertTrue("yes reads the next part of the offer", o.readMore(offer));
        assertFalse("late final of the same utterance does nothing", o.take());
        long next = o.promptSpoken();
        o.begin();
        assertFalse("an old offer is not read after a newer prompt", o.readMore(offer));
        assertTrue(o.readMore(next));
        LiveSpeech.Order before = new LiveSpeech.Order();
        long old = before.promptSpoken();
        before.begin();
        before.promptSpoken(); // a newer prompt while the person speaks
        assertTrue(before.take());
        assertFalse("an utterance begun before a newer prompt acts on the old one", before.readMore(old));
    }

    @Test
    public void aYesThatBeganBeforeACardOrQuestionNeverAnswersIt() {
        LiveSpeech.Order o = new LiveSpeech.Order();
        long offer = o.promptSpoken();
        o.begin(); // the person starts saying yes to the read-more offer
        long card = o.cardShown();
        long question = o.promptSpoken(); // the card appears and its question is spoken meanwhile
        assertTrue(o.take());
        assertFalse("the old yes does not read more after the card", o.readMore(offer));
        assertFalse("the old yes never answers the card", o.answersCard(card, question));
        o.begin(); // the card asks as usual, then the person answers
        assertTrue(o.take());
        assertTrue(o.answersCard(card, question));
    }

    @Test
    public void aCardThatShowsEndsTheOfferWithoutAgentWaiting() {
        LiveSpeech.Order o = new LiveSpeech.Order();
        long offer = o.promptSpoken();
        long card = o.cardShown(); // no promptSpoken: no agentWaiting event came
        o.begin();
        assertTrue(o.take());
        assertFalse("the shown card ended the offer", o.readMore(offer));
        assertTrue("a card shown before speech began may be answered", o.answersCard(card, 0));
        LiveSpeech.Order old = new LiveSpeech.Order();
        old.promptSpoken();
        old.begin();
        long shown = old.cardShown();
        assertTrue(old.take());
        assertFalse("a card shown after speech began is not answered by it", old.answersCard(shown, 0));
    }
}
