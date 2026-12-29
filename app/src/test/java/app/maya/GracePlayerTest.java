package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** Grace's speaker when the track only half opens, and the phone's voice still being busy between two pieces. */
public class GracePlayerTest {
    private static final class Track implements GracePlayer.Track {
        boolean playFails, writeFails;
        volatile int released;
        volatile long head;

        @Override
        public void play() {
            if (playFails) throw new IllegalStateException();
        }

        @Override
        public int write(float[] audio, int from, int length) {
            if (writeFails) return -1;
            head += length;
            return length;
        }

        @Override
        public void pause() {
        }

        @Override
        public void flush() {
        }

        @Override
        public void stop() {
        }

        @Override
        public void release() {
            released++;
        }

        @Override
        public long head() {
            return head;
        }

        @Override
        public int underruns() {
            return 0;
        }
    }

    private static final class Ends implements GraceReply.End {
        final List<String> events = new ArrayList<>();

        @Override
        public void finished() {
            events.add("finished");
        }

        @Override
        public void phone(String rest, String why) {
            events.add("phone " + why + ": " + rest);
        }
    }

    private static final GraceReply.Synth SYNTH = new GraceReply.Synth() {
        @Override
        public void ready() {
        }

        @Override
        public float[] say(String text, boolean first) {
            return new float[100];
        }

        @Override
        public void cancel() {
        }
    };

    private static List<String> read(GracePlayer player) {
        Ends ends = new Ends();
        new GraceReply("Hello there.", SYNTH, player, () -> false, ends).run();
        player.close();
        return ends.events;
    }

    private static final List<String> TO_PHONE = java.util.Collections.singletonList("phone speaker: Hello there.");

    @Test
    public void aTrackThatWontPlayIsReleasedAndThePhoneReads() {
        Track t = new Track();
        t.playFails = true;
        GracePlayer p = new GracePlayer(() -> t, () -> {
        });
        assertEquals(TO_PHONE, read(p));
        assertEquals(1, t.released);
        p.cut(); // (and nothing is left to trip over)
        p.close();
        assertEquals(1, t.released);
        assertEquals(0, p.heard());
    }

    @Test
    public void aTrackThatWontOpenHandsItToThePhone() {
        assertEquals(TO_PHONE, read(new GracePlayer(() -> {
            throw new UnsupportedOperationException();
        }, () -> {
        })));
    }

    @Test
    public void aFailedWriteHandsItToThePhoneOnce() {
        Track t = new Track();
        t.writeFails = true;
        assertEquals(TO_PHONE, read(new GracePlayer(() -> t, () -> {
        })));
        assertEquals(1, t.released);
    }

    @Test
    public void aGoodTrackFinishesOnce() {
        Track t = new Track();
        assertEquals(java.util.Collections.singletonList("finished"), read(new GracePlayer(() -> t, () -> {
        })));
        assertEquals(1, t.released);
    }

    @Test
    public void closeCutAndDrainOfASpeakerNeverOpenedDoNothing() throws Exception {
        GracePlayer p = new GracePlayer(Track::new, () -> {
        });
        assertTrue(p.drain(() -> false));
        p.cut();
        assertFalse(p.drain(() -> false));
        p.close();
    }

    @Test
    public void thePhonesVoiceIsBusyWhileAPieceIsQueued() throws Exception {
        java.lang.reflect.Field f = Voice.class.getDeclaredField("queuedSaid");
        f.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object[]> queued = (java.util.Map<String, Object[]>) f.get(null);
        assertFalse(Voice.phoneBusy());
        queued.put("maya-1-0", new Object[]{"one", 0});
        assertTrue(Voice.phoneBusy());
        Voice.dropPhoneSpeech();
        assertFalse(Voice.phoneBusy());
    }

    @Test
    public void everyEndOfAnUtteranceTakesItOffTheQueue() throws Exception {
        String voice = TestFiles.read("src/main/java/app/maya/Voice.java").replace("\r\n", "\n");
        String listener = voice.substring(voice.indexOf("UtteranceProgressListener progress ="),
                voice.indexOf("static void dropPhoneVoice()"));
        // done, stopped and both kinds of error
        assertEquals(4, listener.split("queuedSaid\\.remove\\(id\\)", -1).length - 1);
    }

    @Test
    public void aSilentEngineDoesNotHoldGraceForEver() throws Exception {
        String grace = TestFiles.read("src/main/java/app/maya/GraceSpeech.java").replace("\r\n", "\n");
        assertTrue("Grace waits till the phone voice is silenced", grace.contains("silencePhoneVoice();")
                && grace.contains("done.await(") && grace.contains("Voice.dropPhoneSpeech();"));
        String said = TestFiles.read("src/main/java/app/maya/Voice.java").replace("\r\n", "\n");
        int from = said.indexOf("static void dropPhoneSpeech() {");
        String drop = said.substring(from, said.indexOf("\n    }", from));
        for (String gone : new String[]{"phoneDrops++", "sayGen++", "sayPending = 0", "waitingSay.clear()",
                "queuedSaid.clear()", "tts.stop()"}) assertTrue(gone, drop.contains(gone));
        for (String kept : new String[]{"Hush.", "GraceSpeech", "silenceOutputs", "stopSpeaking"}) {
            assertFalse(kept, drop.contains(kept));
        }
        assertFalse(GraceRules.lost(9_999));
        assertTrue(GraceRules.lost(10_000));
    }
}
