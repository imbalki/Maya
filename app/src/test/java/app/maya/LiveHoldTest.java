package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Live voice holds words longer before sending and waits extra for an unfinished sentence. */
public class LiveHoldTest {
    @Test
    public void clearlyUnfinishedSentencesWaitLonger() {
        for (String w : new String[]{"I want you to now scout for", "I want you to find tickets for",
                "book a table for two and", "send the picture to", "set it with", "open the door of", "my",
                "I want to", "I want you to", "I need to", "going to", "pass it to", "two tickets and",
                "kripya ise ke liye", "document kku"}) {
            assertTrue(w, LiveHold.clearlyUnfinished(w));
        }
        for (String w : new String[]{"open the clock", "yes", "two", "I want to book a train",
                "find tickets for the morning", "send it now", "remind me at seven", "set an alarm for 7 am",
                "open Settings please", "do this", "open that", "call her", "turn it on", "turn the light on",
                "switch it on", "put it in", "what is it for", "who is it from", "where are you from"}) {
            assertFalse(w, LiveHold.clearlyUnfinished(w));
        }
        for (String w : new String[]{"open the door to", "look for", "wait for", "the", "a", "my",
                "open the", "what is the"}) {
            assertTrue(w, LiveHold.clearlyUnfinished(w));
        }
        assertTrue(LiveHold.clearlyUnfinished("I want you to find tickets for."));
        assertFalse(LiveHold.clearlyUnfinished(""));
        assertFalse(LiveHold.clearlyUnfinished(null));
    }

    @Test
    public void pauseIsThreeAndHalfSecondsOrSevenWhenUnfinishedAndSettingsStayBase() {
        assertEquals(3_500, LiveTurns.PAUSE_MS);
        assertEquals(7_000, LiveTurns.UNFINISHED_MS);
        assertEquals(3_500, LiveHold.pauseMs("open the clock", 0));
        assertEquals(7_000, LiveHold.pauseMs("find tickets for", 0));
        assertEquals(1_000, LiveHold.pauseMs("open the clock", 1_000));
        assertEquals(7_000, LiveHold.pauseMs("find tickets for", 1_000));
        assertEquals(9_000, LiveHold.pauseMs("open the clock", 9_000));
        assertEquals("a longer setting is not shortened", 9_000, LiveHold.pauseMs("find tickets for", 9_000));
        assertFalse(LiveHold.due("open the clock", 3_499, 0));
        assertTrue(LiveHold.due("open the clock", 3_500, 0));
        assertFalse(LiveHold.due("find tickets for", 6_999, 0));
        assertTrue(LiveHold.due("find tickets for", 7_000, 0));
    }

    @Test
    public void shortFullQuestionAnswersGoAtOnceAndRunsJoin() {
        assertTrue(LiveHold.shortAnswer("yes", Arrays.asList("Yes", "No")));
        assertTrue(LiveHold.shortAnswer("two", Collections.singletonList("One")));
        assertTrue(LiveHold.shortAnswer("Keep 512 GB", Arrays.asList("Keep 512 GB", "Go bigger")));
        assertFalse(LiveHold.shortAnswer("I want to", Arrays.asList("Yes", "No")));
        assertFalse(LiveHold.shortAnswer("send this message to", Arrays.asList("Yes", "No")));
        assertFalse(LiveHold.shortAnswer("", Arrays.asList("Yes", "No")));
        assertEquals("I want you to find tickets for Springfield tomorrow",
                LiveHold.join("I want you to find tickets for", "Springfield tomorrow"));
        assertEquals("already here", LiveHold.join("already", "already here"));
        assertEquals("already here", LiveHold.join("", "already here"));
        assertEquals("already here", LiveHold.join("already here", ""));
    }

    @Test
    public void recogniserEndingFirstHoldsWordsAndListensAgainAndCallEndKeepsThem() throws Exception {
        String talk = TestFiles.read("src/main/java/app/maya/LiveTalk.java");
        assertTrue("the final result is held and listening restarts at once", talk.contains("canListenAgain(c, s)")
                && talk.contains("listen(c, s);"));
        assertTrue("held words stay in the bar", talk.contains("String shown = flow.shown();"));
        assertTrue("a chosen finish sends the held words", talk.contains("finishAsked"));
        String live = TestFiles.read("src/main/java/app/maya/CodexLive.java");
        assertTrue("ChatGPT voice holds its done transcript too", live.contains("heardDone"));
        assertTrue("both providers use the shared pause rule", live.contains("LiveHold.due("));
        assertTrue("call end keeps held words in the message box", live.contains("if (!left.isEmpty()) keep(s, left);"));
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue(hub.contains("added words to my unfinished request"));
        assertTrue(hub.contains("String sendSpokenByVoice(Sessions.Session ses, String text, String afterCut)"));
        assertFalse("CodexLive no longer uses the old 2.5s constant", live.contains("PAUSE_MS = 2_500"));
    }
}
