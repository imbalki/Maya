package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Voice's phone recognizer: {@link ShownWords} for the open part, {@link MicRules#join} for finished
 * segments ({@code Voice} {@code onSegmentResults} / {@code onResults}). No Android.
 */
public class VoicePathTest {

    /** Voice.onPartialResults / onSegmentResults / onResults, in that order. */
    private static final class Path {
        final ShownWords shown = new ShownWords();
        String segments = "";

        String partial(String raw) {
            String t = shown.partial(raw);
            return MicRules.join(segments, t);
        }

        String segment(String raw) {
            String t = shown.result(raw);
            if (!t.trim().isEmpty()) segments = MicRules.join(segments, t.trim());
            return MicRules.join(segments, shown.open());
        }

        String results(String raw) {
            String t = shown.finalResult(raw);
            return MicRules.join(segments, t == null ? "" : t);
        }
    }

    @Test
    public void oneTwoAndThreeSegmentsAreTheTextOnce() {
        assertEquals("hello there", heard(new String[]{"hello there"}));
        assertEquals("hello there how are you", heard(new String[]{"hello there", "how are you"}));
        assertEquals("hello there how are you on Friday",
                heard(new String[]{"hello there", "how are you", "on Friday"}));
    }

    @Test
    public void aLossInTheFirstMiddleOrLastSegmentKeepsTheWordsOnce() {
        Path first = new Path();
        first.partial("please book a table for eight people");
        first.partial("please book a table");
        first.segment("please book a table");
        first.partial("on Friday");
        assertEquals("please book a table for eight people on Friday", first.results("on Friday"));
        assertTrue(first.shown.lost());

        Path mid = new Path();
        mid.segment("please book a table");
        mid.partial("for eight people tonight");
        mid.partial("for eight");
        mid.segment("for eight");
        mid.partial("on Friday");
        assertEquals("please book a table for eight people tonight on Friday", mid.results("on Friday"));
        assertTrue(mid.shown.lost());

        Path last = new Path();
        last.segment("please book a table");
        last.partial("for eight people tonight");
        assertEquals("please book a table for eight people tonight", last.results("for eight"));
        assertTrue(last.shown.lost());
    }

    @Test
    public void twoMissingWordsStayLost() {
        Path p = new Path();
        p.partial("what is the capital of Australia");
        p.partial("what is the capital");
        assertTrue(p.shown.lost());
        assertEquals("what is the capital of Australia", p.results("what is the capital"));
        assertTrue(p.shown.lost());
    }

    @Test
    public void aLateFinalKeepsBothPartsOnce() {
        Path p = new Path();
        p.partial("and also how much does a ticket cost");
        p.partial("please tell me which day is crowded");
        assertEquals("and also how much does a ticket cost please tell me which day is crowded",
                p.results("and also how much does a ticket cost"));
        assertTrue(p.shown.lost());
    }

    @Test
    public void oneSmallFunctionWordAndNumbersAboveTwelveAreNotALoss() {
        Path and = new Path();
        and.partial("tea and coffee after dinner tonight");
        assertEquals("tea coffee after dinner tonight", and.results("tea coffee after dinner tonight"));
        assertFalse(and.shown.lost());

        Path n = new Path();
        n.partial("book a table for twenty five people");
        assertEquals("book a table for 25 people", n.results("book a table for 25 people"));
        assertFalse(n.shown.lost());
    }

    @Test
    public void voiceJoinsFinishedSegmentsThenTheLastResult() throws Exception {
        String voice = TestFiles.read("src/main/java/app/maya/Voice.java");
        int seg = voice.indexOf("segments[0] = MicRules.join(segments[0], t.trim())");
        int fin = voice.indexOf("t = shown.finalResult(t)");
        int join = voice.indexOf("t = MicRules.join(segments[0], t == null ? \"\" : t)");
        assertTrue(seg > 0 && fin > seg && join > fin);
        String shown = TestFiles.read("src/main/java/app/maya/ShownWords.java");
        int finalAt = shown.indexOf("String finalResult(String text) {");
        int end = shown.indexOf("\n    }", finalAt);
        String body = shown.substring(finalAt, end);
        assertFalse("joining finished segments stays in Voice and TapToTalk", body.contains("done"));
        assertFalse(body.contains("committed"));
    }

    private static String heard(String[] segs) {
        Path p = new Path();
        for (int i = 0; i < segs.length; i++) {
            p.partial(segs[i]);
            if (i < segs.length - 1) p.segment(segs[i]);
        }
        String out = p.results(segs[segs.length - 1]);
        assertFalse(p.shown.lost());
        return out;
    }

    // ------------------------------------------------------------------ Voice's plain session through SpeechDoubt + SessionWait

    private static final class WaitTask {
        final long dueMs;
        final Runnable task;
        boolean cancelled;

        WaitTask(long dueMs, Runnable task) {
            this.dueMs = dueMs;
            this.task = task;
        }
    }

    /** Plain-Java harness driving Voice.startPhone's SpeechDoubt + Voice.SessionWait path. */
    private static final class VoicePhoneRig {
        long now = 1_000L;
        final boolean fed;
        final boolean session;
        final SpeechDoubt doubt = new SpeechDoubt();
        final ShownWords shown = new ShownWords();
        final List<WaitTask> tasks = new ArrayList<>();
        String segments = "";
        String phonePartial = "";
        String deliveredFinal;
        boolean deliveredEnd;
        boolean interrupted;
        boolean callOrLocked;
        boolean lockWatched;
        Runnable onLocked;
        int finishCalls;
        Voice.SessionWait wait;

        VoicePhoneRig(String way) {
            this.fed = SpeechDoubt.FED_SESSION.equals(way);
            this.session = SpeechDoubt.SESSION.equals(way) || this.fed;
            doubt.reset();
            doubt.run(way);
            doubt.ready(now);
            if (session) {
                wait = new Voice.SessionWait(new Voice.SessionWait.Hooks() {
                    @Override
                    public Object postDelayed(Runnable r, long delayMs) {
                        WaitTask t = new WaitTask(now + delayMs, r);
                        tasks.add(t);
                        return t;
                    }

                    @Override
                    public void cancel(Object handle) {
                        if (handle instanceof WaitTask) ((WaitTask) handle).cancelled = true;
                    }

                    @Override
                    public boolean canExtend() {
                        return !fed && !interrupted && doubt.openSpeech();
                    }

                    @Override
                    public boolean blocked() {
                        return interrupted || callOrLocked;
                    }

                    @Override
                    public void watchLock(Runnable r) {
                        lockWatched = true;
                        onLocked = r;
                    }

                    @Override
                    public void unwatchLock() {
                        lockWatched = false;
                        onLocked = null;
                    }

                    @Override
                    public void finishNow(boolean interruptedByEnv) {
                        finishCalls++;
                        if (interruptedByEnv) interrupted = true;
                        doubt.failed(true);
                        String all = MicRules.join(segments, phonePartial);
                        closeWait();
                        if (!all.trim().isEmpty()) deliveredFinal = all.trim();
                        else deliveredEnd = true;
                    }
                });
            }
        }

        void rms(float rms) {
            if (wait == null || !wait.isArmed()) doubt.level(rms, now);
        }

        void feedRms(long durationMs, long stepMs, float rmsDb) {
            for (long t = 0; t < durationMs; t += stepMs) {
                rms(rmsDb);
                advanceBy(stepMs);
            }
        }

        void speak(long durationMs, long stepMs) {
            rms(-2f);
            advanceBy(stepMs);
            for (long t = 0; t < durationMs; t += stepMs) {
                rms(10f);
                advanceBy(stepMs);
            }
            rms(-2f);
        }

        void segment(String raw) {
            String t = shown.result(raw);
            if (shown.lost()) doubt.disappeared();
            else doubt.reappeared();
            doubt.result(t, now);
            phonePartial = shown.open();
            if (!t.trim().isEmpty()) segments = MicRules.join(segments, t.trim());
        }

        void endSegmented() {
            doubt.closed();
            String all = MicRules.join(segments, phonePartial);
            closeWait();
            if (!all.trim().isEmpty()) deliveredFinal = all.trim();
            else deliveredEnd = true;
        }

        void results(String raw) {
            String t = raw;
            if ((t == null || t.trim().isEmpty()) && !phonePartial.trim().isEmpty()) t = phonePartial;
            else if (t != null && !t.trim().isEmpty()) {
                t = shown.finalResult(t);
                if (shown.lost()) doubt.disappeared();
                else doubt.reappeared();
            }
            if (session) doubt.way(SpeechDoubt.RUNS);
            doubt.result(raw, now);
            t = MicRules.join(segments, t == null ? "" : t);
            closeWait();
            if (!t.trim().isEmpty()) deliveredFinal = t.trim();
            else deliveredEnd = true;
        }

        void error(int code) {
            doubt.failed(code != TapToTalk.ERR_NO_MATCH && code != TapToTalk.ERR_SPEECH_TIMEOUT);
            String said = MicRules.join(segments, phonePartial);
            closeWait();
            if (session && !said.trim().isEmpty()) deliveredFinal = said.trim();
            else deliveredEnd = true;
        }

        void finishListening() {
            if (wait != null && wait.isArmed()) {
                wait.finish(true);
                return;
            }
            if (wait != null) {
                if (!fed) doubt.stopAsked(now);
                wait.finish(false);
            }
        }

        void stopListening() {
            closeWait();
            deliveredEnd = true;
        }

        void closeWait() {
            if (wait != null) {
                wait.close();
                wait = null;
            }
        }

        boolean hasPendingTimers() {
            for (WaitTask t : tasks) if (!t.cancelled) return true;
            return false;
        }

        void advanceBy(long deltaMs) {
            long target = now + deltaMs;
            while (true) {
                WaitTask next = null;
                for (WaitTask t : tasks) {
                    if (!t.cancelled && t.dueMs <= target) {
                        if (next == null || t.dueMs < next.dueMs) next = t;
                    }
                }
                if (next == null) break;
                now = next.dueMs;
                next.cancelled = true;
                next.task.run();
            }
            now = target;
        }
    }

    @Test
    public void voicePlainSessionThroughSpeechDoubtRule() {
        // Timer runs out after 6 s + single 1.5 s extra wait: doubted, never runs twice.
        VoicePhoneRig timedOut = new VoicePhoneRig(SpeechDoubt.SESSION);
        timedOut.segment("first half");
        timedOut.speak(400, 20);
        timedOut.advanceBy(400);
        timedOut.finishListening();
        timedOut.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
        assertNull(timedOut.deliveredFinal);
        assertTrue(timedOut.wait.isExtended());
        timedOut.advanceBy(TapToTalk.FINISHING_EXTRA_MS - 1);
        assertNull(timedOut.deliveredFinal);
        timedOut.advanceBy(1);
        assertEquals("first half", timedOut.deliveredFinal);
        assertEquals(1, timedOut.finishCalls);
        assertFalse(timedOut.hasPendingTimers());
        assertFalse(timedOut.lockWatched);
        assertNotNull(timedOut.doubt.decide());

        // Empty segment, end of session, onResults(""), no-match error, late onBeginningOfSpeech, second tap.
        VoicePhoneRig empty = new VoicePhoneRig(SpeechDoubt.SESSION);
        empty.segment("first half");
        empty.speak(400, 20);
        empty.segment(null);
        empty.endSegmented();
        assertNotNull(empty.doubt.decide());

        VoicePhoneRig end = new VoicePhoneRig(SpeechDoubt.SESSION);
        end.segment("first half");
        end.speak(400, 20);
        end.endSegmented();
        assertNotNull(end.doubt.decide());

        VoicePhoneRig finalEmpty = new VoicePhoneRig(SpeechDoubt.SESSION);
        finalEmpty.segment("first half");
        finalEmpty.speak(400, 20);
        finalEmpty.results("");
        assertNotNull(finalEmpty.doubt.decide());

        VoicePhoneRig noMatch = new VoicePhoneRig(SpeechDoubt.SESSION);
        noMatch.segment("first half");
        noMatch.speak(400, 20);
        noMatch.error(TapToTalk.ERR_NO_MATCH);
        assertNotNull(noMatch.doubt.decide());

        VoicePhoneRig lateBegan = new VoicePhoneRig(SpeechDoubt.SESSION);
        lateBegan.segment("first half");
        lateBegan.speak(400, 20);
        lateBegan.doubt.began(lateBegan.now);
        lateBegan.advanceBy(50);
        lateBegan.doubt.ended(lateBegan.now);
        lateBegan.segment(null);
        lateBegan.endSegmented();
        assertNotNull(lateBegan.doubt.decide());

        VoicePhoneRig secondTap = new VoicePhoneRig(SpeechDoubt.SESSION);
        secondTap.segment("first half");
        secondTap.speak(400, 20);
        secondTap.advanceBy(400);
        secondTap.finishListening();
        secondTap.finishListening(); // second tap ends wait at once
        assertEquals("first half", secondTap.deliveredFinal);
        assertFalse(secondTap.hasPendingTimers());
        assertNotNull(secondTap.doubt.decide());

        // Two pauses with middle part unanswered -> doubt stays after third part.
        VoicePhoneRig middle = new VoicePhoneRig(SpeechDoubt.SESSION);
        middle.segment("first part");
        middle.speak(400, 20);
        middle.segment(null);
        middle.speak(400, 20);
        middle.segment("third part");
        middle.endSegmented();
        assertEquals("first part third part", middle.deliveredFinal);
        assertNotNull(middle.doubt.decide());

        // Click only (10 loud callbacks within 150 ms before tap), knock, and silence send at once without extra wait.
        VoicePhoneRig click = new VoicePhoneRig(SpeechDoubt.SESSION);
        click.segment("first half");
        click.rms(-2f);
        click.advanceBy(800);
        for (int i = 0; i < 10; i++) {
            click.rms(10f);
            click.advanceBy(14);
        }
        click.finishListening();
        click.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
        assertEquals("first half", click.deliveredFinal);
        assertNull(click.doubt.decide());

        VoicePhoneRig knock = new VoicePhoneRig(SpeechDoubt.SESSION);
        knock.segment("first half");
        knock.speak(120, 20);
        knock.advanceBy(500);
        knock.finishListening();
        knock.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
        assertEquals("first half", knock.deliveredFinal);
        assertNull(knock.doubt.decide());

        // Words arriving during the 1.5 s extra wait send complete and clean up timers.
        VoicePhoneRig wordsLate = new VoicePhoneRig(SpeechDoubt.SESSION);
        wordsLate.segment("first half");
        wordsLate.speak(400, 20);
        wordsLate.advanceBy(400);
        wordsLate.finishListening();
        wordsLate.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS + 500);
        assertTrue(wordsLate.wait.isExtended());
        wordsLate.segment("second half");
        wordsLate.endSegmented();
        assertEquals("first half second half", wordsLate.deliveredFinal);
        assertFalse(wordsLate.hasPendingTimers());
        assertFalse(wordsLate.lockWatched);
        assertNull(wordsLate.doubt.decide());
    }

    @Test
    public void voiceSessionWaitEndsAtOnceOnStopCallLockAndLeavesFedUnchanged() {
        // Stop (stopListening) during extra wait cancels immediately and never outlives listening.
        VoicePhoneRig stop = new VoicePhoneRig(SpeechDoubt.SESSION);
        stop.segment("first half");
        stop.speak(400, 20);
        stop.advanceBy(400);
        stop.finishListening();
        stop.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS + 100);
        assertTrue(stop.wait.isExtended());
        stop.stopListening();
        assertTrue(stop.deliveredEnd);
        assertFalse(stop.hasPendingTimers());
        assertFalse(stop.lockWatched);
        stop.advanceBy(TapToTalk.FINISHING_EXTRA_MS * 2);
        assertEquals(0, stop.finishCalls);

        // Call during extra wait ends at once and marks interrupted.
        VoicePhoneRig call = new VoicePhoneRig(SpeechDoubt.SESSION);
        call.segment("first half");
        call.speak(400, 20);
        call.advanceBy(400);
        call.finishListening();
        call.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS + 100);
        assertTrue(call.wait.isExtended());
        call.callOrLocked = true;
        call.advanceBy(150);
        assertEquals("first half", call.deliveredFinal);
        assertTrue(call.interrupted);
        assertFalse(call.hasPendingTimers());
        assertFalse(call.lockWatched);

        // Locking the phone during extra wait ends at once and marks interrupted.
        VoicePhoneRig lock = new VoicePhoneRig(SpeechDoubt.SESSION);
        lock.segment("first half");
        lock.speak(400, 20);
        lock.advanceBy(400);
        lock.finishListening();
        lock.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS + 100);
        assertTrue(lock.lockWatched);
        lock.onLocked.run();
        assertEquals("first half", lock.deliveredFinal);
        assertTrue(lock.interrupted);
        assertFalse(lock.hasPendingTimers());
        assertFalse(lock.lockWatched);

        // Fed session does not extend past FINISHING_TIMEOUT_MS.
        VoicePhoneRig fed = new VoicePhoneRig(SpeechDoubt.FED_SESSION);
        fed.segment("first half");
        fed.speak(400, 20);
        fed.finishListening();
        fed.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
        assertEquals("first half", fed.deliveredFinal);
        assertEquals(1, fed.finishCalls);
        assertFalse(fed.hasPendingTimers());
    }

    @Test
    public void voicePlainSessionLatePartOneAndOemRange() {
        for (float[] range : new float[][]{{-2f, 9f}, {18f, 45f}}) {
            float ambient = range[0], speech = range[1];
            // Late segment for part 1 keeps 500 ms part 2 open; if dropped, waits extra 1.5 s and doubts.
            VoicePhoneRig dropped = new VoicePhoneRig(SpeechDoubt.SESSION);
            dropped.feedRms(400, 40, ambient);
            dropped.feedRms(2000, 40, speech);
            dropped.feedRms(700, 40, ambient);
            dropped.feedRms(440, 40, speech - 1f);
            dropped.segment("call mom");
            dropped.feedRms(80, 40, speech - 1f);
            dropped.feedRms(400, 40, ambient);
            dropped.finishListening();
            dropped.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
            assertNull(dropped.deliveredFinal);
            assertTrue(dropped.wait.isExtended());
            dropped.advanceBy(TapToTalk.FINISHING_EXTRA_MS);
            assertEquals("call mom", dropped.deliveredFinal);
            assertEquals(SpeechDoubt.NO_WORDS, dropped.doubt.decide());
            String summary = dropped.doubt.summary();
            assertTrue("summary logs open speech ms: " + summary, summary.contains(", open speech "));
            assertTrue("summary logs room dB: " + summary, summary.contains(", room ") && summary.endsWith(" dB"));
            assertFalse("summary never logs words: " + summary, summary.contains("call mom"));

            // Same late segment, but part 2 arrives during extra wait -> complete and no doubt.
            VoicePhoneRig arrived = new VoicePhoneRig(SpeechDoubt.SESSION);
            arrived.feedRms(400, 40, ambient);
            arrived.feedRms(2000, 40, speech);
            arrived.feedRms(700, 40, ambient);
            arrived.feedRms(440, 40, speech - 1f);
            arrived.segment("call mom");
            arrived.feedRms(80, 40, speech - 1f);
            arrived.feedRms(400, 40, ambient);
            arrived.finishListening();
            arrived.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS + 300);
            assertTrue(arrived.wait.isExtended());
            arrived.segment("at five");
            arrived.endSegmented();
            assertEquals("call mom at five", arrived.deliveredFinal);
            assertNull(arrived.doubt.decide());
        }

        // OEM 0..60 dB range with startup 0 dB dropout: complete sentence sends without extra wait.
        VoicePhoneRig oem = new VoicePhoneRig(SpeechDoubt.SESSION);
        oem.rms(0f);
        oem.advanceBy(40);
        oem.feedRms(1600, 40, 20f);
        oem.segment("open maps");
        oem.feedRms(800, 40, 20f);
        oem.finishListening();
        oem.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
        assertEquals("open maps", oem.deliveredFinal);
        assertNull(oem.doubt.decide());
    }

    @Test
    public void voiceWiresEmptySegmentLevelsDoubtAndSessionWait() throws Exception {
        String voice = TestFiles.read("src/main/java/app/maya/Voice.java");
        String tap = TestFiles.read("src/main/java/app/maya/TapToTalk.java");
        assertTrue("startRun passes empty segment instead of dropping null",
                voice.contains("tap.onSegment(t == null ? \"\" : t.trim());"));
        assertTrue("startRun forwards raw dB to TapListener.onRms while keeping 0..1 onLevel",
                voice.contains("if (!live) tap.onRms(rms);"));
        assertTrue("startPhone feeds raw dB into phoneDoubt while keeping 0..1 clamp for UI waves",
                voice.contains("phoneDoubt.level(rms, android.os.SystemClock.uptimeMillis());")
                        && voice.contains("l.onLevel(level);"));
        assertTrue("startPhone passes timestamp into phoneDoubt.result",
                voice.contains("phoneDoubt.result(t, android.os.SystemClock.uptimeMillis());"));
        assertTrue("TapToTalk feeds raw dB onRms into doubt.level and passes timestamp into doubt.result",
                tap.contains("doubt.level(rmsDb, clock.nowMs());")
                        && tap.contains("doubt.result(words, clock.nowMs());"));
        assertTrue("Voice.doubt asks SpeechDoubt.decide once",
                voice.contains("return phoneDoubt.decide();"));
        assertTrue("finishListening marks stopAsked on phoneDoubt",
                voice.contains("phoneDoubt.stopAsked(android.os.SystemClock.uptimeMillis());"));
        assertTrue("startPhone session wait asks phoneDoubt.openSpeech",
                voice.contains("return !fed && !interrupted && phoneDoubt.openSpeech();"));
    }
}
