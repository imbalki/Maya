package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

/** Live voice with the phone's own voice: whose turn it is (LiveTurns), and the parts of a long reply (Voice). */
public class LiveTurnsTest {
    private static final long GAP = LiveTurns.ECHO_GAP_MS;
    private final LiveTurns t = new LiveTurns();

    /** Nothing heard yet, no card. */
    private LiveTurns.Do next(long now, boolean mic, boolean speaking, boolean working) {
        return t.next(now, mic, speaking, false, 0, 0, working, false, false);
    }

    private LiveTurns.Do card(long now, boolean mic, boolean speaking, boolean isNew) {
        return t.next(now, mic, speaking, false, 0, 0, true, isNew, !isNew);
    }

    @Test
    public void aWholeTurnSpeaksThenListensAgain() {
        assertEquals(LiveTurns.Do.NOTHING, next(0, false, false, false));
        assertEquals(LiveTurns.Do.LISTEN, next(GAP, false, false, false));
        assertEquals(LiveTurns.Do.NOTHING, next(GAP + 250, true, false, false));
        t.heard();
        assertEquals("the agent works: the microphone stays closed", LiveTurns.Do.NOTHING, next(5000, false, false, true));
        t.say("The answer");
        assertEquals(LiveTurns.Do.SPEAK, next(6000, false, false, true));
        assertEquals("The answer", t.take());
        assertEquals(LiveTurns.Do.NOTHING, next(6250, false, true, false));
        assertEquals(LiveTurns.Do.NOTHING, next(9000, false, false, false));
        assertEquals(LiveTurns.Do.LISTEN, next(9000 + GAP, false, false, false));
    }

    @Test
    public void neverListensWhileSpeakingNorJustAfter() {
        for (long now = 0; now < 60_000; now += 250) {
            assertEquals(LiveTurns.Do.NOTHING, next(now, false, true, false));
            assertEquals("an open microphone closes", LiveTurns.Do.STOP_LISTENING, next(now, true, true, false));
        }
        assertEquals(LiveTurns.Do.NOTHING, next(60_000, false, false, false));
        assertEquals("a dip between two words isn't the end", LiveTurns.Do.NOTHING, next(60_250, false, true, false));
        assertEquals(LiveTurns.Do.NOTHING, next(60_000 + GAP, false, false, false));
        assertEquals(LiveTurns.Do.LISTEN, next(60_000 + 2 * GAP, false, false, false));
        // not even for a tap or a card
        t.tap(false, true, false);
        assertEquals(LiveTurns.Do.NOTHING, card(70_000, false, true, false));
    }

    @Test
    public void aReplyClosesTheMicrophoneFirstButNeverOverThePersonsWords() {
        t.say("News");
        assertEquals(LiveTurns.Do.NOTHING, t.next(1000, true, false, true, 100, 0, true, true, false));
        assertEquals(LiveTurns.Do.STOP_LISTENING, next(1000, true, false, true));
        assertEquals(LiveTurns.Do.SPEAK, next(1250, false, false, true));
    }

    @Test
    public void aTapInterruptsTheVoice() {
        t.say("one");
        t.say("two");
        t.take();
        assertEquals(LiveTurns.Do.STOP_SPEAKING, t.tap(false, true, false));
        assertNull("what was still to be read is dropped", t.take());
        assertEquals(LiveTurns.Do.NOTHING, next(1000, false, false, true));
        assertEquals("the person's turn, though the agent works", LiveTurns.Do.LISTEN, next(1000 + GAP, false, false, true));
    }

    @Test
    public void aTapWhileTheAgentWorksListensOnce() {
        next(0, false, false, true);
        assertEquals(LiveTurns.Do.NOTHING, next(5000, false, false, true));
        assertEquals(LiveTurns.Do.NOTHING, t.tap(false, false, false));
        assertEquals(LiveTurns.Do.LISTEN, next(5250, false, false, true));
        t.nothingHeard(TapToTalk.ERR_NO_MATCH, 5000, 10_000);
        assertEquals(LiveTurns.Do.NOTHING, next(20_000, false, false, true));
    }

    @Test
    public void aTapWhileTalkingSendsTheWords() {
        assertEquals(LiveTurns.Do.FINISH, t.tap(true, false, true));
        assertEquals("nothing said yet: it goes on listening", LiveTurns.Do.NOTHING, t.tap(true, false, false));
    }

    @Test
    public void aPauseInTheWordsEndsTheTurnEvenInNoise() {
        assertEquals(LiveTurns.Do.NOTHING, t.next(9000, true, false, true, LiveTurns.PAUSE_MS - 1, 0, false, false, false));
        assertEquals(LiveTurns.Do.FINISH, t.next(9000, true, false, true, LiveTurns.PAUSE_MS, 0, false, false, false));
        assertEquals("the pause chosen in Settings", LiveTurns.Do.FINISH, t.next(9000, true, false, true, 1000, 1000, false, false, false));
    }

    @Test
    public void aCardIsReadOutBeforeItsAnswerIsListenedFor() {
        t.say("I'll send this now");
        assertEquals("what was said before the card comes first", LiveTurns.Do.SPEAK, card(0, false, false, true));
        t.take();
        assertEquals(LiveTurns.Do.READ_CARD, card(250, false, false, true));
        assertEquals(LiveTurns.Do.NOTHING, card(500, false, true, false));
        assertEquals(LiveTurns.Do.NOTHING, card(750, false, false, false));
        assertEquals("the agent waits, so Maya listens", LiveTurns.Do.LISTEN, card(750 + GAP, false, false, false));
    }

    @Test
    public void aNewCardClosesASilentMicrophone() {
        assertEquals(LiveTurns.Do.STOP_LISTENING, card(0, true, false, true));
        assertEquals(LiveTurns.Do.NOTHING, card(0, true, false, false));
    }

    @Test
    public void aHalfHeardGuessNeverAnswersACard() {
        assertEquals("", LiveTurns.words("", "yes", true));
        assertEquals("", LiveTurns.words(null, "yes", true));
        assertEquals("yes", LiveTurns.words(" yes ", "yes but", true));
        assertEquals("open the clock", LiveTurns.words("", "open the clock ", false));
        assertEquals("", LiveTurns.words(null, null, false));
    }

    @Test
    public void silenceGoesOnButFailuresGiveUp() {
        for (int i = 0; i < 50; i++) {
            assertEquals(LiveTurns.After.AGAIN, t.nothingHeard(TapToTalk.ERR_SPEECH_TIMEOUT, 5000, i * 6000L));
        }
        for (int i = 0; i < MicRules.FAILS; i++) {
            assertEquals(LiveTurns.After.AGAIN, t.nothingHeard(TapToTalk.ERR_RECOGNIZER_BUSY, 10, 0));
        }
        assertEquals(LiveTurns.After.GIVE_UP, t.nothingHeard(TapToTalk.ERR_RECOGNIZER_BUSY, 10, 0));
    }

    @Test
    public void missingThingsAreSaidAtOnce() {
        assertEquals(LiveTurns.After.FIX_MICROPHONE, t.nothingHeard(TapToTalk.ERR_INSUFFICIENT_PERMISSIONS, 10, 0));
        assertEquals(LiveTurns.After.FIX_LANGUAGE, t.nothingHeard(TapToTalk.ERR_LANGUAGE_NOT_SUPPORTED, 10, 0));
        assertEquals(LiveTurns.After.FIX_LANGUAGE, t.nothingHeard(TapToTalk.ERR_LANGUAGE_UNAVAILABLE, 10, 0));
        for (int i = 0; i < MicRules.FAILS; i++) t.nothingHeard(TapToTalk.ERR_NETWORK, 3000, 0);
        assertEquals(LiveTurns.After.NO_INTERNET, t.nothingHeard(TapToTalk.ERR_NETWORK, 3000, 0));
    }

    @Test
    public void afterAnErrorItWaitsBeforeTryingAgain() {
        next(0, false, false, false);
        t.nothingHeard(TapToTalk.ERR_RECOGNIZER_BUSY, 10, 5000);
        assertEquals(LiveTurns.Do.NOTHING, next(5500, false, false, false));
        assertEquals(LiveTurns.Do.LISTEN, next(6000, false, false, false));
    }

    @Test
    public void thePhonesVoiceIsTheDefaultAndChatGptNeedsCodex() {
        assertFalse(LiveTurns.chatGpt("phone", true));
        assertFalse(LiveTurns.chatGpt("chatgpt", false));
        assertTrue(LiveTurns.chatGpt("chatgpt", true));
    }

    @Test
    public void aLongReplyIsReadInPartsWithNothingLost() {
        assertEquals(java.util.Collections.singletonList("Short."), Voice.pieces(" Short. ", 100));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 400; i++) b.append("Sentence number ").append(i).append(". ");
        List<String> parts = Voice.pieces(b.toString(), 300);
        assertTrue(parts.size() > 1);
        for (String p : parts) {
            assertTrue(p.length() <= 300);
            assertTrue("cut after a sentence: " + p, p.endsWith("."));
        }
        assertEquals(b.toString().trim(), String.join(" ", parts));
        StringBuilder x = new StringBuilder(); // no space anywhere
        for (int i = 0; i < 250; i++) x.append('x');
        assertEquals(x.toString(), String.join("", Voice.pieces(x.toString(), 100)));
    }

    @Test
    public void hindiAndTamilAreKnownByTheirLetters() {
        assertEquals("hi", Voice.languageOfScript("घड़ी खोल दी है"));
        assertEquals("ta", Voice.languageOfScript("கடிகாரம் திறந்தது"));
        assertNull(Voice.languageOfScript("The clock is open"));
    }
}
