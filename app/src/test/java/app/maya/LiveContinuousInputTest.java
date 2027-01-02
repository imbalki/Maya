package app.maya;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LiveContinuousInputTest {
    private static final int FRAME_MS = 40;

    /** A clocked capture independent of the fake service, with a pipe that can be left partly unread. */
    private static final class Conversation {
        final Random random = new Random(461);
        final List<String> messages = new ArrayList<>();
        long now = 1_000;

        void request(int seconds) {
            LiveRunner flow = new LiveRunner();
            flow.reset();
            LiveSession.FeedCursor cursor = new LiveSession.FeedCursor();
            List<byte[]> recording = new ArrayList<>();
            List<String> wordsAtFrame = new ArrayList<>();
            ByteArrayOutputStream delivered = new ByteArrayOutputStream();
            ByteArrayOutputStream expectedAudio = new ByteArrayOutputStream();
            ArrayDeque<Byte> pipe = new ArrayDeque<>();
            List<String> expectedWords = new ArrayList<>();
            List<String> sessionWords = new ArrayList<>();
            int reopenedAt = 0, endsAt = 30 + random.nextInt(40), restarts = 0, bufferedEnds = 0;
            boolean open = false;
            int talkingFrames = seconds * 1000 / FRAME_MS;
            for (int frame = 0; frame < talkingFrames + 150; frame++, now += FRAME_MS) {
                boolean speaking = frame < talkingFrames && (frame % 150 < 100 || frame >= talkingFrames - 12);
                String word = speaking && frame % 10 == 0 ? (frame % 30 == 0 ? "same" : "word") : null;
                if (word != null) expectedWords.add(word);
                wordsAtFrame.add(word);
                byte[] sound = {(byte) (frame >> 8), (byte) frame, (byte) (speaking ? 1 : 0), (byte) ~frame};
                recording.add(sound);
                expectedAudio.write(sound, 0, sound.length);
                if (speaking) flow.onSpeech(now);
                if (!open && frame == reopenedAt) {
                    flow.startRun(now);
                    flow.exactAudio(true);
                    flow.onReady(now);
                    open = true;
                }
                if (!open) continue;
                // A real pipe can contain both the end of one frame and several complete unread frames.
                while (cursor.chunk < recording.size() && pipe.size() < 18) {
                    byte[] next = recording.get(cursor.chunk);
                    int n = Math.min(next.length - cursor.offset, 18 - pipe.size());
                    for (int i = 0; i < n; i++) pipe.addLast(next[cursor.offset + i]);
                    cursor.written(recording, n);
                }
                boolean finish = flow.readyToFinish(now, 0);
                boolean spontaneous = frame == endsAt;
                int take = spontaneous ? random.nextInt(pipe.size() + 1) : pipe.size();
                int previousWords = sessionWords.size();
                for (int i = 0; i < take; i++) {
                    delivered.write(pipe.removeFirst());
                    if (delivered.size() % sound.length != 0) continue;
                    String decoded = wordsAtFrame.get(delivered.size() / sound.length - 1);
                    if (decoded != null) sessionWords.add(decoded);
                }
                String text = String.join(" ", sessionWords);
                if (sessionWords.size() != previousWords) flow.onPartial(now, text);
                if (spontaneous) {
                    if (!pipe.isEmpty()) bufferedEnds++;
                    cursor.unread(recording, pipe.size());
                    pipe.clear();
                    assertFalse(flow.onLiveFinal(now, text, 0, false, false).send());
                    sessionWords.clear();
                    open = false;
                    restarts++;
                    reopenedAt = frame + 2 + random.nextInt(7);
                    endsAt = reopenedAt + 5 + random.nextInt(55);
                } else if (finish && cursor.chunk == recording.size() && !flow.readyToFinish(now, 0)) {
                    // A changed partial arrived while trying to finish; give it its own quiet period.
                    assertFalse(flow.onLiveFinal(now, text, 0, false, true).send());
                    sessionWords.clear();
                } else if (finish && cursor.chunk == recording.size()) {
                    assertTrue("a two-second pause must never send a request", frame >= talkingFrames);
                    flow.finishedDecoding();
                    LiveRunner.Result result = flow.onLiveFinal(now, text, 0, false, true);
                    assertTrue(result.send());
                    assertEquals(String.join(" ", expectedWords), result.words);
                    assertArrayEquals("every captured byte reaches one recogniser, in order",
                            expectedAudio.toByteArray(), delivered.toByteArray());
                    assertTrue(restarts > 12);
                    assertTrue(bufferedEnds > 5);
                    messages.add(result.words);
                    return;
                }
            }
            throw new AssertionError("request never finished");
        }
    }

    @Test public void fiveLongRequestsSurviveRandomSessionEndsAndTwoSecondPauses() {
        Conversation call = new Conversation();
        for (int seconds : new int[]{41, 44, 49, 55, 65}) call.request(seconds);
        assertEquals(5, call.messages.size());
    }

    @Test public void speechWithoutWordsAndChangedPartialsBothResetTheQuiet() {
        LiveRunner flow = new LiveRunner();
        flow.reset();
        flow.startRun(1_000);
        flow.onPartial(1_100, "look up the train");
        flow.onSpeech(3_500);
        assertFalse(flow.readyToFinish(5_999, 500));
        assertTrue(flow.readyToFinish(6_000, 500));
        assertFalse("recent speech still has no text", flow.onLiveFinal(6_000, "", 500, false, true).send());
        flow.startRun(6_050);
        flow.onPartial(6_100, "at the station");
        flow.onPartial(8_499, "at the next station");
        assertFalse(flow.readyToFinish(10_998, 500));
        flow.onPartial(10_999, "");
        assertFalse(flow.readyToFinish(11_000, 500));
        assertFalse(flow.readyToFinish(15_998, 5_000));
        assertTrue(flow.readyToFinish(15_999, 5_000));
        flow.onPartial(16_000, "in the");
        assertFalse(flow.readyToFinish(22_999, 0));
        assertTrue(flow.readyToFinish(23_000, 0));
    }

    @Test public void minuteLimitDoesNotStopRecognitionWhileThePersonIsStillSpeaking() {
        LiveRunner flow = new LiveRunner();
        flow.reset();
        flow.startRun(1_000);
        flow.onReady(1_100);
        long limit = 1_100 + LiveTurns.LISTEN_MAX_MS;
        flow.onSpeech(limit - 20);
        assertEquals(LiveTurns.Mic.FINISH, LiveTurns.mic(limit, 1_000, 1_100, 0));
        assertFalse(flow.mayRollOver(limit));
        assertFalse(flow.readyToFinish(limit, 0));
    }

    @Test public void continuousInputUsesTheTapRecorderAndOnlyLiveTalkOwnsItsLifetime() throws Exception {
        String voice = TestFiles.read("src/main/java/app/maya/Voice.java");
        String talk = TestFiles.read("src/main/java/app/maya/LiveTalk.java");
        assertTrue(talk.contains("Voice.listenLiveFed(c, ears)"));
        assertTrue(voice.contains("feedTap(app, intent, run, tap, true, live)"));
        assertTrue(voice.contains("if (!liveCapture) clearTapAudio();"));
        assertTrue(talk.contains("Voice.releaseLiveAudio();"));
        assertTrue(voice.contains("(!live || bridgeLive) && ownAudio(c)"));
    }
}
