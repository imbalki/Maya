package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SpeechDoubtTest {

    private static SpeechDoubt run(String way) {
        SpeechDoubt d = new SpeechDoubt();
        d.run(way);
        d.ready(1000);
        return d;
    }

    @Test
    public void wholePartsGiveNoReason() {
        SpeechDoubt d = run(SpeechDoubt.SESSION);
        d.began(1000);
        d.ended(1000);
        d.result("");
        d.began(2000);
        d.partial("one");
        d.ended(3000);
        d.result("one");
        d.result("two");
        d.closed();
        assertNull(d.reason());
    }

    @Test
    public void speechWithoutWords() {
        SpeechDoubt d = run(SpeechDoubt.SESSION);
        d.began(2000);
        d.ended(3000);
        d.result("");
        assertEquals(SpeechDoubt.NO_WORDS, d.reason());
    }

    @Test
    public void wordsFromTwoRunsButNotOfMayasOwnRecording() {
        for (String way : new String[]{SpeechDoubt.RUNS, SpeechDoubt.FED}) {
            SpeechDoubt d = run(way);
            d.result("one");
            d.run(way);
            d.result("two");
            assertEquals(SpeechDoubt.RUNS.equals(way) ? SpeechDoubt.MANY_RUNS : null, d.reason());
        }
    }

    @Test
    public void speechJustAsARestartedRunBecomesReady() {
        SpeechDoubt d = run(SpeechDoubt.RUNS);
        d.began(1100);
        assertNull("the first run", d.reason());
        d.run(SpeechDoubt.RUNS);
        d.ready(5000);
        d.began(5600);
        assertEquals(SpeechDoubt.AT_RESTART, d.reason());
        d.reset();
        d.run(SpeechDoubt.RUNS);
        d.run(SpeechDoubt.RUNS);
        d.ready(5000);
        d.began(5800);
        assertNull(d.reason());
    }

    @Test
    public void errorWhileSpeaking() {
        SpeechDoubt d = run(SpeechDoubt.RUNS);
        d.began(2000);
        d.failed(false);
        assertEquals(SpeechDoubt.NO_FINAL, d.reason());

        SpeechDoubt quiet = run(SpeechDoubt.RUNS);
        quiet.failed(true);
        assertNull(quiet.reason());
    }

    @Test
    public void shownWordsThatComeBackAreNoLongerGone() {
        SpeechDoubt d = run(SpeechDoubt.RUNS);
        d.disappeared();
        assertEquals(SpeechDoubt.GONE, d.reason());
        d.reappeared();
        assertNull(d.reason());
        SpeechDoubt two = run(SpeechDoubt.RUNS);
        two.result("one");
        two.run(SpeechDoubt.RUNS);
        two.result("two");
        assertEquals(SpeechDoubt.MANY_RUNS, two.reason());
        two.reappeared();
        assertEquals(SpeechDoubt.MANY_RUNS, two.reason());
    }

    private static void speak(SpeechDoubt d, long start, long durationMs, long stepMs) {
        speak(d, start, durationMs, stepMs, -2f, 9f);
    }

    private static void speak(SpeechDoubt d, long start, long durationMs, long stepMs, float ambientDb, float speechDb) {
        d.level(ambientDb, start - stepMs);
        for (long t = 0; t < durationMs; t += stepMs) {
            d.level(speechDb, start + t);
        }
        d.level(ambientDb, start + durationMs);
    }

    private static long feedConst(SpeechDoubt d, long start, long durationMs, long stepMs, float db) {
        long t = start;
        for (; t < start + durationMs; t += stepMs) {
            d.level(db, t);
        }
        return t;
    }

    @Test
    public void plainSessionOpenSpeechDoubtsOnEveryEndingOrder() {
        // 1. Timer runs out after loud part 2 with no began() or partials.
        SpeechDoubt timedOut = run(SpeechDoubt.SESSION);
        timedOut.began(2000);
        timedOut.partial("first half");
        timedOut.ended(3000);
        timedOut.result("first half");
        assertFalse(timedOut.openSpeech());
        speak(timedOut, 3500, 400, 20);
        timedOut.stopAsked(4500);
        assertTrue(timedOut.openSpeech());
        timedOut.failed(true);
        assertEquals(SpeechDoubt.NO_WORDS, timedOut.decide());
        assertFalse(timedOut.openSpeech());

        // 2. Empty segment after loud part 2.
        SpeechDoubt empty = run(SpeechDoubt.SESSION);
        empty.result("first half");
        speak(empty, 3000, 400, 20);
        empty.result("");
        assertEquals(SpeechDoubt.NO_WORDS, empty.decide());

        // 3. End of session after loud part 2 with no result.
        SpeechDoubt closed = run(SpeechDoubt.SESSION);
        closed.result("first half");
        speak(closed, 3000, 400, 20);
        closed.closed();
        assertEquals(SpeechDoubt.NO_WORDS, closed.decide());

        // 4. onResults("") after a segment (way changed to RUNS after final words arrived).
        SpeechDoubt finalEmpty = run(SpeechDoubt.SESSION);
        finalEmpty.result("first half");
        speak(finalEmpty, 3000, 400, 20);
        finalEmpty.way(SpeechDoubt.RUNS);
        assertTrue("way changed to RUNS after a segment still counts as a plain session", finalEmpty.openSpeech());
        finalEmpty.result("");
        assertEquals(SpeechDoubt.NO_WORDS, finalEmpty.decide());

        // 5. No-match error after loud part 2.
        SpeechDoubt noMatch = run(SpeechDoubt.SESSION);
        noMatch.result("first half");
        speak(noMatch, 3000, 400, 20);
        noMatch.failed(false);
        assertEquals(SpeechDoubt.NO_WORDS, noMatch.decide());

        // 6. Late onBeginningOfSpeech within 100 ms of onEndOfSpeech.
        SpeechDoubt lateBegan = run(SpeechDoubt.SESSION);
        lateBegan.result("first half");
        speak(lateBegan, 3000, 400, 20);
        lateBegan.began(3350);
        lateBegan.ended(3400);
        lateBegan.result("");
        assertEquals(SpeechDoubt.NO_WORDS, lateBegan.decide());

        // 7. Second tap while still turning speech into words (no result/failed/closed before decide).
        SpeechDoubt cancelled = run(SpeechDoubt.SESSION);
        cancelled.result("first half");
        speak(cancelled, 3000, 400, 20);
        cancelled.stopAsked(3800);
        assertTrue(cancelled.openSpeech());
        assertEquals(SpeechDoubt.NO_WORDS, cancelled.decide());
    }

    @Test
    public void twoPausesWithUnansweredMiddlePartKeepsDoubt() {
        SpeechDoubt d = run(SpeechDoubt.SESSION);
        d.result("first part");
        speak(d, 3000, 400, 20);
        d.result("");
        assertEquals(SpeechDoubt.NO_WORDS, d.reason());
        speak(d, 5000, 400, 20);
        d.result("third part");
        d.closed();
        assertEquals(SpeechDoubt.NO_WORDS, d.decide());
    }

    @Test
    public void clickOnlyKnockSteadyNoiseAndSilenceDoNotDoubt() {
        // Click only: 3 loud callbacks within 150 ms before the tap.
        SpeechDoubt click3 = run(SpeechDoubt.SESSION);
        click3.result("first half");
        click3.level(-2f, 2000);
        click3.level(9f, 2900);
        click3.level(9f, 2940);
        click3.level(9f, 2980);
        click3.stopAsked(3000);
        assertFalse(click3.openSpeech());
        click3.closed();
        assertNull(click3.decide());

        // Click only: 10 loud callbacks within 150 ms before the tap.
        SpeechDoubt click10 = run(SpeechDoubt.SESSION);
        click10.result("first half");
        click10.level(-2f, 2000);
        for (int i = 0; i < 10; i++) click10.level(9f, 2860 + i * 14L);
        click10.stopAsked(3000);
        assertFalse(click10.openSpeech());
        click10.closed();
        assertNull(click10.decide());

        // Short knock in the pause (120 ms) well before the tap.
        SpeechDoubt knock = run(SpeechDoubt.SESSION);
        knock.result("first half");
        speak(knock, 2500, 120, 20);
        knock.stopAsked(4000);
        assertFalse(knock.openSpeech());
        knock.closed();
        assertNull(knock.decide());

        // Steady room noise for 1000 ms.
        SpeechDoubt steady = run(SpeechDoubt.SESSION);
        steady.result("first half");
        for (long t = 0; t < 1000; t += 20) steady.level(4f, 2000 + t);
        steady.stopAsked(3500);
        assertFalse(steady.openSpeech());
        steady.closed();
        assertNull(steady.decide());

        // Silence after part 1.
        SpeechDoubt quiet = run(SpeechDoubt.SESSION);
        quiet.result("first half");
        assertFalse(quiet.openSpeech());
        quiet.failed(true);
        assertNull(quiet.decide());

        // Words arriving for part 2 clear open speech.
        SpeechDoubt complete = run(SpeechDoubt.SESSION);
        complete.result("first half");
        speak(complete, 3000, 400, 20);
        assertTrue(complete.openSpeech());
        complete.result("second half");
        assertFalse(complete.openSpeech());
        complete.closed();
        assertNull(complete.decide());
    }

    @Test
    public void tenMsAndFortyMsCallbacksGiveTheSameResult() {
        for (long step : new long[]{10, 40}) {
            SpeechDoubt realSpeech = run(SpeechDoubt.SESSION);
            realSpeech.result("first half");
            speak(realSpeech, 3000, 320, step);
            realSpeech.stopAsked(4000);
            assertTrue("real speech at " + step + " ms", realSpeech.openSpeech());
            assertEquals(SpeechDoubt.NO_WORDS, realSpeech.decide());

            SpeechDoubt shortKnock = run(SpeechDoubt.SESSION);
            shortKnock.result("first half");
            speak(shortKnock, 3000, 160, step);
            shortKnock.stopAsked(4000);
            assertFalse("short knock at " + step + " ms", shortKnock.openSpeech());
            shortKnock.closed();
            assertNull(shortKnock.decide());

            SpeechDoubt click = run(SpeechDoubt.SESSION);
            click.result("first half");
            speak(click, 3880, 120, step);
            click.stopAsked(4000);
            assertFalse("click before tap at " + step + " ms", click.openSpeech());
            click.closed();
            assertNull(click.decide());
        }
    }

    @Test
    public void fedWaysAndPlainRunsKeepExistingLoudRules() {
        for (String way : new String[]{SpeechDoubt.FED, SpeechDoubt.FED_SESSION}) {
            SpeechDoubt d = run(way);
            d.result("first half");
            speak(d, 3000, 500, 20);
            d.loud();
            assertFalse(d.openSpeech());
            d.failed(true);
            assertEquals(SpeechDoubt.NO_WORDS, d.decide());

            SpeechDoubt empty = run(way);
            empty.result("first half");
            speak(empty, 3000, 500, 20);
            empty.loud();
            empty.result("");
            assertNull(empty.decide());
        }

        SpeechDoubt plainRun = run(SpeechDoubt.RUNS);
        plainRun.result("first half");
        speak(plainRun, 3000, 500, 20);
        plainRun.loud();
        assertFalse(plainRun.openSpeech());
        plainRun.failed(true);
        assertNull(plainRun.decide());

        // Single-run fallback when the service ignored SESSION (no segment received yet).
        SpeechDoubt singleRun = run(SpeechDoubt.SESSION);
        speak(singleRun, 2000, 500, 20);
        singleRun.partial("open maps");
        singleRun.way(SpeechDoubt.RUNS);
        singleRun.result("");
        assertFalse(singleRun.openSpeech());
        assertNull(singleRun.decide());
    }

    @Test
    public void dbSeriesAcrossBothRangesAndCadences() {
        // {minDb, maxDb, ambientDb, speechDb, fanRiseDb, midRoomDb, startupRoomDb, constDb}
        float[][] ranges = new float[][]{
                {-2f, 10f, -2f, 9f, 8f, 4f, 8f, 10f},
                {0f, 60f, 18f, 45f, 14f, 35f, 20f, 30f}
        };
        for (float[] r : ranges) {
            float lo = r[0], hi = r[1], ambient = r[2], speech = r[3];
            float fanRise = r[4], midRoom = r[5], startupRoom = r[6], constDb = r[7];
            for (long step : new long[]{10, 40}) {
                String tag = lo + ".." + hi + " dB @ " + step + " ms";

                // 1. Quiet room: complete sentence sends at once.
                SpeechDoubt quiet = run(SpeechDoubt.SESSION);
                long t = feedConst(quiet, 1000, 400, step, ambient);
                t = feedConst(quiet, t, 1200, step, speech);
                t = feedConst(quiet, t, 500, step, ambient);
                quiet.result("open maps", t);
                t = feedConst(quiet, t, 1000, step, ambient);
                quiet.stopAsked(t);
                assertFalse("quiet room " + tag, quiet.openSpeech());
                quiet.closed();
                assertNull("quiet room sends " + tag, quiet.decide());

                // 2. Breath (+4.5 dB) and continuous voice tail after the last words: not a new part.
                SpeechDoubt breathTail = run(SpeechDoubt.SESSION);
                t = feedConst(breathTail, 1000, 400, step, ambient);
                t = feedConst(breathTail, t, 800, step, speech);
                breathTail.result("open maps", t); // streaming result while voice still loud
                for (long e = 0; e < 360; e += step) {
                    breathTail.level(speech - (speech - ambient) * (e / 360f), t + e);
                }
                t += 360;
                t = feedConst(breathTail, t, 120, step, ambient);
                t = feedConst(breathTail, t, 500, step, ambient + 4.5f); // exhale into mic
                t = feedConst(breathTail, t, 400, step, ambient);
                breathTail.stopAsked(t);
                assertFalse("breath and tail " + tag, breathTail.openSpeech());
                breathTail.closed();
                assertNull("breath and tail sends " + tag, breathTail.decide());

                // 3. One cough of 200 ms: counted (200 ms) but below 300 ms, so sends at once.
                SpeechDoubt cough = run(SpeechDoubt.SESSION);
                t = feedConst(cough, 1000, 500, step, ambient);
                cough.result("open maps", t);
                t = feedConst(cough, t, 300, step, ambient);
                t = feedConst(cough, t, 200, step, hi);
                t = feedConst(cough, t, 500, step, ambient);
                cough.stopAsked(t);
                assertEquals("cough counted ms " + tag, 200, cough.openSpeechMs());
                assertFalse("cough 200 ms " + tag, cough.openSpeech());
                cough.closed();
                assertNull("cough sends " + tag, cough.decide());

                // 4a. Fan starting: ramps up over 1 s after words -> room level follows, sends at once.
                SpeechDoubt fanRamp = run(SpeechDoubt.SESSION);
                t = feedConst(fanRamp, 1000, 500, step, ambient);
                fanRamp.result("open maps", t);
                for (long e = 0; e < 1000; e += step) {
                    fanRamp.level(ambient + fanRise * (e / 1000f), t + e);
                }
                t += 1000;
                t = feedConst(fanRamp, t, 1000, step, ambient + fanRise);
                fanRamp.stopAsked(t);
                assertFalse("fan ramp " + tag, fanRamp.openSpeech());
                fanRamp.closed();
                assertNull("fan ramp sends " + tag, fanRamp.decide());

                // 4b. Fan starting: jumps up and runs ~1.2 s before words, stays on after -> learned, sends.
                SpeechDoubt fanStep = run(SpeechDoubt.SESSION);
                t = feedConst(fanStep, 1000, 300, step, ambient);
                t = feedConst(fanStep, t, 1200, step, ambient + fanRise);
                fanStep.result("open maps", t);
                t = feedConst(fanStep, t, 1000, step, ambient + fanRise);
                fanStep.stopAsked(t);
                assertFalse("fan step " + tag, fanStep.openSpeech());
                fanStep.closed();
                assertNull("fan step sends " + tag, fanStep.decide());

                // 5. Car noise with small waves (+/- 3 dB) and occasional single-frame dips: sends at once.
                SpeechDoubt car = run(SpeechDoubt.SESSION);
                float carBase = ambient + 5f;
                for (long e = 0; e < 800; e += step) {
                    car.level(carBase + 3f * (float) Math.sin(2.0 * Math.PI * e / 400.0), 1000 + e);
                }
                t = 1800;
                car.result("open maps", t);
                int frame = 0;
                for (long e = 0; e < 2000; e += step) {
                    float db = (++frame % 15 == 0) ? lo
                            : carBase + 3f * (float) Math.sin(2.0 * Math.PI * e / 400.0);
                    car.level(db, t + e);
                }
                t += 2000;
                car.stopAsked(t);
                assertFalse("car waves " + tag, car.openSpeech());
                car.closed();
                assertNull("car waves send " + tag, car.decide());

                // 6a. Steady music under the voice (+/- 2.5 dB + short 60 ms drum hits < 100 ms): sends at once.
                SpeechDoubt musicSteady = run(SpeechDoubt.SESSION);
                float musicBase = ambient + 4f;
                for (long e = 0; e < 800; e += step) {
                    musicSteady.level(musicBase + 2.5f * (float) Math.sin(2.0 * Math.PI * e / 320.0), 1000 + e);
                }
                t = feedConst(musicSteady, 1800, 900, step, hi);
                for (long e = 0; e < 500; e += step) {
                    musicSteady.level(musicBase + 2.5f * (float) Math.sin(2.0 * Math.PI * e / 320.0), t + e);
                }
                t += 500;
                musicSteady.result("open maps", t);
                for (long e = 0; e < 1600; e += step) {
                    float db = (e % 400 < 60) ? musicBase + 7f
                            : musicBase + 2.5f * (float) Math.sin(2.0 * Math.PI * e / 320.0);
                    musicSteady.level(db, t + e);
                }
                t += 1600;
                musicSteady.stopAsked(t);
                assertFalse("steady music with short beats " + tag, musicSteady.openSpeech());
                musicSteady.closed();
                assertNull("steady music sends " + tag, musicSteady.decide());

                // 6b. Loud sustained music swell/chorus (+8 dB for 400 ms) after voice: indistinguishable from
                // real speech in RMS alone, so it holds on purpose rather than risking a half-sent message.
                SpeechDoubt musicSwell = run(SpeechDoubt.SESSION);
                t = feedConst(musicSwell, 1000, 800, step, musicBase);
                musicSwell.result("open maps", t);
                t = feedConst(musicSwell, t, 300, step, musicBase);
                t = feedConst(musicSwell, t, 400, step, musicBase + 8f);
                t = feedConst(musicSwell, t, 500, step, musicBase);
                musicSwell.stopAsked(t);
                assertTrue("loud music swell holds safely " + tag, musicSwell.openSpeech());
                musicSwell.closed();
                assertEquals("loud music swell doubts " + tag, SpeechDoubt.NO_WORDS, musicSwell.decide());

                // 7. Real second part of 500 ms with late words for part 1; part 2's words then arrive -> sends.
                SpeechDoubt lateThenOk = run(SpeechDoubt.SESSION);
                t = feedConst(lateThenOk, 1000, 400, step, ambient);
                t = feedConst(lateThenOk, t, 2000, step, speech); // part 1
                t = feedConst(lateThenOk, t, 700, step, ambient); // pause >= 350 ms
                t = feedConst(lateThenOk, t, 440, step, speech - 1f); // part 2 already underway
                lateThenOk.result("call mom", t); // late result for part 1 must keep part 2 open
                assertTrue("part 2 stays open after late part 1 " + tag, lateThenOk.openSpeech());
                t = feedConst(lateThenOk, t, 60, step, speech - 1f); // rest of 500 ms part 2
                t = feedConst(lateThenOk, t, 400, step, ambient);
                assertTrue("full part 2 still open " + tag, lateThenOk.openSpeech());
                lateThenOk.result("at five", t);
                assertFalse("part 2 words clear open speech " + tag, lateThenOk.openSpeech());
                lateThenOk.stopAsked(t + 300);
                lateThenOk.closed();
                assertNull("complete two parts send " + tag, lateThenOk.decide());

                // 8. Real second part of 500 ms with late words for part 1; service drops part 2 -> held!
                SpeechDoubt lateDropped = run(SpeechDoubt.SESSION);
                t = feedConst(lateDropped, 1000, 400, step, ambient);
                t = feedConst(lateDropped, t, 2000, step, speech); // part 1
                t = feedConst(lateDropped, t, 700, step, ambient); // pause >= 350 ms
                t = feedConst(lateDropped, t, 500, step, speech - 1f); // part 2 (500 ms)
                t = feedConst(lateDropped, t, 100, step, ambient); // ended 100 ms ago (< 350 ms)
                lateDropped.result("call mom", t); // late result for part 1
                assertTrue("dropped part 2 stays open " + tag, lateDropped.openSpeech());
                lateDropped.stopAsked(t + 300);
                lateDropped.closed();
                assertEquals("dropped part 2 doubts " + tag, SpeechDoubt.NO_WORDS, lateDropped.decide());

                // 9a. One single low value mid-session does not reset the learned room level.
                SpeechDoubt singleLowMid = run(SpeechDoubt.SESSION);
                t = feedConst(singleLowMid, 1000, 500, step, midRoom);
                singleLowMid.result("open maps", t);
                t = feedConst(singleLowMid, t, 200, step, midRoom);
                singleLowMid.level(lo, t);
                t += step;
                t = feedConst(singleLowMid, t, 1000, step, midRoom);
                singleLowMid.stopAsked(t);
                assertFalse("single low mid " + tag, singleLowMid.openSpeech());
                assertEquals("room level unaffected by single low " + tag, midRoom, singleLowMid.roomDb(), 0.2f);
                singleLowMid.closed();
                assertNull("single low mid sends " + tag, singleLowMid.decide());

                // 9b. One single low value at startup followed by steady ambient adapts and sends.
                SpeechDoubt singleLowStart = run(SpeechDoubt.SESSION);
                t = 1000;
                singleLowStart.level(lo, t);
                t += step;
                t = feedConst(singleLowStart, t, 1600, step, startupRoom);
                singleLowStart.result("open maps", t);
                t = feedConst(singleLowStart, t, 1000, step, startupRoom);
                singleLowStart.stopAsked(t);
                assertFalse("single low start " + tag, singleLowStart.openSpeech());
                singleLowStart.closed();
                assertNull("single low start sends " + tag, singleLowStart.decide());

                // 10. Constant values: loudness says nothing, recogniser events still judge unanswered parts.
                SpeechDoubt constant = run(SpeechDoubt.SESSION);
                t = feedConst(constant, 1000, 1000, step, constDb);
                constant.result("open maps", t);
                t = feedConst(constant, t, 1000, step, constDb);
                constant.stopAsked(t);
                assertFalse("constant values " + tag, constant.openSpeech());
                constant.closed();
                assertNull("constant values send " + tag, constant.decide());

                SpeechDoubt constantUnanswered = run(SpeechDoubt.SESSION);
                t = feedConst(constantUnanswered, 1000, 1000, step, constDb);
                constantUnanswered.result("first half", t);
                constantUnanswered.began(t + 100);
                constantUnanswered.ended(t + 600);
                constantUnanswered.result("", t + 650);
                assertEquals("recogniser events still doubt under constant dB " + tag,
                        SpeechDoubt.NO_WORDS, constantUnanswered.decide());

                // 11. Firm tap (200 ms loud ending right at stopAsked): excluded by TAP_CLICK_MS, sends.
                SpeechDoubt firmTap = run(SpeechDoubt.SESSION);
                t = feedConst(firmTap, 1000, 600, step, ambient);
                firmTap.result("open maps", t);
                t = feedConst(firmTap, t, 600, step, ambient);
                t = feedConst(firmTap, t, 200, step, hi);
                firmTap.stopAsked(t);
                assertFalse("firm tap " + tag, firmTap.openSpeech());
                assertEquals("firm tap counted ms " + tag, 0, firmTap.openSpeechMs());
                firmTap.closed();
                assertNull("firm tap sends " + tag, firmTap.decide());
            }
        }
    }

    @Test
    public void summaryLogsOpenSpeechMsAndRoomDbWithoutWords() {
        // Unanswered speech: summary keeps the counted open speech ms and learned room dB after closed().
        SpeechDoubt doubted = run(SpeechDoubt.SESSION);
        long t = feedConst(doubted, 1000, 400, 40, 18f);
        doubted.result("secret private phrase", t);
        t = feedConst(doubted, t, 400, 40, 42f);
        t = feedConst(doubted, t, 400, 40, 18f);
        doubted.stopAsked(t);
        doubted.closed();
        String log = doubted.summary();
        assertTrue("log has way and doubt: " + log, log.contains("way session, doubt yes: " + SpeechDoubt.NO_WORDS));
        assertTrue("log has counted open speech ms: " + log, log.contains(", open speech 400 ms"));
        assertTrue("log has room dB: " + log, log.contains(", room ") && log.endsWith(" dB"));
        assertFalse("log never contains spoken words: " + log, log.contains("secret") || log.contains("private"));

        // No level callbacks at all: open speech 0 ms and room none.
        SpeechDoubt noLevels = run(SpeechDoubt.SESSION);
        noLevels.result("open maps");
        noLevels.closed();
        String noLevelLog = noLevels.summary();
        assertTrue("no-level log: " + noLevelLog,
                noLevelLog.contains("doubt no, open speech 0 ms, room none"));
        assertFalse("no words in no-level log: " + noLevelLog, noLevelLog.contains("open maps"));
    }
}
