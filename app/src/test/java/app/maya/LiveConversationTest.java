package app.maya;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Scripted fake recogniser and clock: held words survive pauses, runs, errors, rollover and segmented sessions. */
public class LiveConversationTest {
    /** Drives production LiveRunner and LiveTurns with a fake clock and recogniser. */
    private static final class FakeRecognizer {
        long now = 1_000L;
        long pauseSetting = 0;
        boolean working;
        boolean quickAnswer;
        boolean open;
        final LiveRunner runner = new LiveRunner();
        final LiveTurns turns = new LiveTurns();
        final List<String> sent = new ArrayList<>();

        FakeRecognizer() {
            runner.reset();
            startRun();
        }

        void startRun() {
            open = true;
            runner.startRun(now);
            runner.onReady(now);
        }

        void partial(String text) {
            runner.onPartial(now, text);
        }

        void finalResult(String text) {
            long waitUsed = runner.wordsAt() > 0 ? now - runner.wordsAt() : 0;
            LiveRunner.Result r = runner.onFinal(now, text, pauseSetting, quickAnswer);
            open = false;
            handle(r, waitUsed);
        }

        void silentEnd() {
            long waitUsed = runner.wordsAt() > 0 ? now - runner.wordsAt() : 0;
            LiveRunner.Result r = runner.onSilent(now, pauseSetting, quickAnswer);
            open = false;
            handle(r, waitUsed);
        }

        void error(int code) {
            boolean silent = TapToTalk.mapError(code).state == TapToTalk.State.NOTHING_HEARD;
            if (silent) {
                long waitUsed = runner.wordsAt() > 0 ? now - runner.wordsAt() : 0;
                LiveRunner.Result r = runner.onError(now, true, pauseSetting, quickAnswer);
                open = false;
                handle(r, waitUsed);
                return;
            }
            LiveRunner.Result r = runner.onError(now, false, pauseSetting, quickAnswer);
            open = false;
            assertFalse(r.send());
            turns.nothingHeard(code, 100, now, true);
        }

        void handle(LiveRunner.Result r, long waitUsed) {
            if (r.send()) {
                sent.add(r.words);
                return;
            }
            if (r.restart() && allowed()) startRun();
        }

        boolean allowed() {
            return true;
        }

        void advance(long ms) {
            long target = now + ms;
            while (now < target) {
                now = Math.min(target, now + 100);
                tick();
            }
        }

        void tick() {
            if (!open) {
                LiveTurns.Do d = turns.next(now, false, false, runner.hasWords(), runner.shown(),
                        now - runner.wordsAt(), pauseSetting, working, false, false);
                if (d == LiveTurns.Do.LISTEN) startRun();
                return;
            }
            if (runner.maxDue(now)) {
                long waitUsed = runner.wordsAt() > 0 ? now - runner.wordsAt() : 0;
                LiveRunner.Result r = runner.onFinal(now, runner.partial(), pauseSetting, quickAnswer);
                open = false;
                handle(r, waitUsed);
                return;
            }
            if (runner.hasWords() && runner.due(now, pauseSetting, quickAnswer)) {
                long waitUsed = runner.wordsAt() > 0 ? now - runner.wordsAt() : 0;
                LiveRunner.Result r = runner.onFinal(now, runner.partial(), pauseSetting, quickAnswer);
                open = false;
                handle(r, waitUsed);
            }
        }
    }

    @Test
    public void talkThenThreeSecondPauseThenTalkIsOneRequest() {
        FakeRecognizer f = new FakeRecognizer();
        f.partial("book a cab");
        f.finalResult("book a cab");
        assertTrue("the recogniser ended first: a new run starts at once", f.open);
        f.advance(3_000);
        assertTrue("3 s pause is not the end", f.sent.isEmpty());
        f.partial("to the station");
        assertEquals("book a cab to the station", f.runner.shown());
        f.advance(3_500);
        assertEquals(Arrays.asList("book a cab to the station"), f.sent);
    }

    @Test
    public void unfinishedSentenceWaitsSevenSecondsAndJoinsTalk() {
        FakeRecognizer f = new FakeRecognizer();
        f.partial("I want you to find tickets for");
        f.finalResult("I want you to find tickets for");
        f.advance(6_000);
        assertTrue("6 s pause is not the end of an unfinished sentence", f.sent.isEmpty());
        f.partial("Springfield to Riverton tomorrow");
        assertEquals("I want you to find tickets for Springfield to Riverton tomorrow", f.runner.shown());
        f.advance(3_500);
        assertEquals(Arrays.asList("I want you to find tickets for Springfield to Riverton tomorrow"), f.sent);
    }

    @Test
    public void wordsInFirstMomentAfterRunEndedJoin() {
        FakeRecognizer f = new FakeRecognizer();
        f.partial("send a message");
        f.finalResult("send a message");
        f.advance(10);
        f.partial("to Sam");
        assertEquals("send a message to Sam", f.runner.shown());
        f.advance(3_500);
        assertEquals(Arrays.asList("send a message to Sam"), f.sent);
    }

    @Test
    public void errorInMiddleOfSentenceKeepsWordsAndJoinsAfterBackoff() {
        FakeRecognizer f = new FakeRecognizer();
        f.partial("send this to");
        f.error(TapToTalk.ERR_RECOGNIZER_BUSY);
        assertEquals("words survive a real error", "send this to", f.runner.shown());
        assertTrue(f.sent.isEmpty());
        f.advance(1_000);
        assertTrue("a new run starts after the error back-off", f.open);
        f.partial("Sam");
        assertEquals("send this to Sam", f.runner.shown());
        f.advance(3_500);
        assertEquals(Arrays.asList("send this to Sam"), f.sent);
    }

    @Test
    public void sixtySecondsOfTalkRollsOverAndKeepsAllWords() {
        FakeRecognizer f = new FakeRecognizer();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 60; i++) {
            if (i > 0) b.append(' ');
            b.append("w").append(i);
            f.now += 1_000;
            f.partial(b.toString());
            f.tick();
        }
        assertTrue("the 60 s run rolled over", f.open);
        assertEquals("no request was cut at 60 s", 0, f.sent.size());
        f.partial("w60");
        assertEquals(b + " w60", f.runner.shown());
        f.advance(3_500);
        assertEquals(1, f.sent.size());
        assertEquals(b + " w60", f.sent.get(0));
    }

    @Test
    public void finalWordsWithoutPartialWaitForTheNormalHold() {
        FakeRecognizer f = new FakeRecognizer();
        f.finalResult("open the clock");
        assertTrue("final words with no partial are held, not sent at once", f.sent.isEmpty());
        assertTrue("the next run starts and keeps listening", f.open);
        f.advance(3_499);
        assertTrue("still held just before the normal pause", f.sent.isEmpty());
        f.advance(1);
        assertEquals(Arrays.asList("open the clock"), f.sent);
    }

    @Test
    public void singleRunLimitHoldsWordsAndRolloverIsGone() throws Exception {
        String talk = TestFiles.read("src/main/java/app/maya/LiveTalk.java");
        String runner = TestFiles.read("src/main/java/app/maya/LiveRunner.java");
        assertTrue("the single-run limit stops without marking the person finished", talk.contains("stopAtLimit();"));
        assertFalse("the old rollover helper is gone from LiveTalk", talk.contains("private static void rollover("));
        assertFalse("the old rollover helper is gone from LiveRunner", runner.contains("rollover("));
    }

    @Test
    public void agentAnswerAndProgressLineWaitWhilePersonTalks() {
        LiveTurns t = new LiveTurns();
        t.say("Here is the answer");
        assertEquals("the microphone stays open and words held",
                LiveTurns.Do.NOTHING, t.next(1_000, true, false, true, "book a flight", 100, 0, false, false, false));
        assertEquals("held words are not spoken over", LiveTurns.Do.LISTEN,
                t.next(1_000, false, false, true, "book a flight", 100, 0, false, false, false));
        assertEquals("only after words are sent does the answer speak",
                LiveTurns.Do.SPEAK, t.next(5_000, false, false, false, "", 0, 0, false, false, false));
        LiveProgress p = new LiveProgress();
        p.start(0);
        assertTrue("a new step while working and quiet", p.due(40_000, true, false, false, false, true, "1|web"));
        assertFalse("no progress line while someone speaks", p.due(40_000, true, false, false, true, true, "1|web"));
    }

    @Test
    public void shortAnswerToQuestionGoesAtOnce() {
        FakeRecognizer f = new FakeRecognizer();
        f.quickAnswer = true;
        f.partial("yes");
        f.tick();
        assertEquals(Arrays.asList("yes"), f.sent);
        f = new FakeRecognizer();
        f.quickAnswer = true;
        f.partial("two");
        f.finalResult("two");
        assertEquals(Arrays.asList("two"), f.sent);
    }

    @Test
    public void segmentedSegmentsJoinAndCancelOrErrorKeepsWords() {
        LiveRunner r = new LiveRunner();
        r.reset();
        r.startRun(0);
        r.onPartial(10, "one");
        assertEquals("one two", r.onSegment(100, "one two"));
        r.onPartial(110, "three");
        assertEquals("one two three four", r.onSegment(200, "three four"));
        r.onPartial(210, "five");
        LiveRunner.Result c = r.onCancelled(300);
        assertEquals("one two three four five", c.words);
        assertEquals("one two three four five", r.shown());
        r.startRun(310);
        r.onPartial(320, "six");
        LiveRunner.Result e = r.onError(330, false, 0, false);
        assertEquals("one two three four five six", e.words);
        assertEquals("error keeps words held", "one two three four five six", r.shown());
        r.startRun(400);
        LiveRunner.Result s = r.onSilent(500, 0, false);
        assertTrue(s.kind == LiveRunner.Result.Kind.HOLD);
        assertEquals("one two three four five six", s.words);
    }

    @Test
    public void singleRunReopensAtOnceAndOnlyMayaVoiceWaitsEchoGap() {
        LiveTurns t = new LiveTurns();
        assertEquals("no initial echo gap", LiveTurns.Do.LISTEN,
                t.next(1_000, false, false, false, "", 0, 0, false, false, false));
        assertEquals(LiveTurns.Do.NOTHING, t.next(2_000, false, true, false, "", 0, 0, false, false, false));
        assertEquals("echo gap after Maya's own voice", LiveTurns.Do.NOTHING,
                t.next(2_500, false, false, false, "", 0, 0, false, false, false));
        assertEquals(LiveTurns.Do.LISTEN, t.next(3_000, false, false, false, "", 0, 0, false, false, false));

        LiveTurns u = new LiveTurns();
        assertEquals("plain silent end: no back-off", LiveTurns.After.AGAIN,
                u.nothingHeard(TapToTalk.ERR_NO_MATCH, 100, 2_000, true));
        assertEquals(LiveTurns.Do.LISTEN, u.next(2_000, false, false, false, "", 0, 0, false, false, false));
        assertEquals("real error keeps back-off", LiveTurns.After.AGAIN,
                u.nothingHeard(TapToTalk.ERR_RECOGNIZER_BUSY, 100, 3_000, true));
        assertEquals(LiveTurns.Do.NOTHING, u.next(3_500, false, false, false, "", 0, 0, false, false, false));
        assertEquals(LiveTurns.Do.LISTEN, u.next(4_000, false, false, false, "", 0, 0, false, false, false));
    }

    @Test
    public void segmentedSessionAndRecoveriesAreWiredAndLoggedWithoutWords() throws Exception {
        String voice = TestFiles.read("src/main/java/app/maya/Voice.java");
        assertTrue(voice.contains("RecognizerIntent.EXTRA_SEGMENTED_SESSION"));
        assertTrue(voice.contains("RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS"));
        assertTrue(voice.contains("onSegmentResults"));
        assertTrue(voice.contains("onEndOfSegmentedSession"));
        assertTrue(voice.contains("listenLiveSegmented"));
        String talk = TestFiles.read("src/main/java/app/maya/LiveTalk.java");
        assertTrue(talk.contains("segmentedFailed"));
        assertTrue(talk.contains("run ended: final"));
        assertTrue(talk.contains("run ended: silence"));
        assertTrue(talk.contains("run ended: error "));
        assertTrue(talk.contains("run ended: max"));
        assertTrue(talk.contains("run ended: cancelled"));
        assertTrue(talk.contains("sent after "));
        assertTrue(talk.contains("ready after "));
        String live = TestFiles.read("src/main/java/app/maya/CodexLive.java");
        assertTrue(live.contains("FOCUS_GRACE_MS"));
        assertTrue(live.contains("hold(true, \"focus lost\")"));
        assertTrue(live.contains("LiveTalk.holding()"));
    }
}
