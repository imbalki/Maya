package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import app.maya.g2p.G2p;

/** Grace, the voice inside the app: who reads, when the phone's voice takes over, and that a stop is final. */
public class GraceTest {
    private static final String THREE = "One is here. Two is here. Three is here.";

    /** A model that makes 100 samples a stretch and can fail or be stopped at a chosen one. */
    private static final class Fake implements GraceReply.Synth, GraceReply.Sound, GraceReply.End, BooleanSupplier {
        final List<String> made = new ArrayList<>(), events = new ArrayList<>();
        Exception readyFails;
        int failAt = -1, stopAt = -1, speakerFailsAt = -1;
        long heard;
        boolean stopped, cut, cancelled;
        Runnable whileMaking;
        private int played;

        @Override
        public boolean getAsBoolean() {
            return stopped;
        }

        @Override
        public void ready() throws Exception {
            if (readyFails != null) throw readyFails;
        }

        @Override
        public float[] say(String text, boolean first) throws Exception {
            if (whileMaking != null) whileMaking.run();
            if (made.size() == failAt || cancelled) throw new IllegalStateException();
            if (made.size() == stopAt) stopped = true;
            made.add(text);
            return new float[100];
        }

        @Override
        public void cancel() {
            cancelled = true;
        }

        @Override
        public void play(float[] audio) throws Exception {
            if (played == speakerFailsAt) throw new IllegalStateException();
            played++;
            events.add("play");
        }

        @Override
        public boolean drain(BooleanSupplier over) {
            events.add("drain");
            return !over.getAsBoolean();
        }

        @Override
        public long heard() {
            return heard;
        }

        @Override
        public void cut() {
            cut = true;
        }

        @Override
        public void finished() {
            events.add("finished");
        }

        @Override
        public void phone(String rest, String why) {
            events.add("phone " + why + ": " + rest);
        }

        GraceReply reply(String text) {
            return new GraceReply(text, this, this, this, this);
        }

        List<String> run(String text) {
            reply(text).run();
            return events;
        }
    }

    private static List<String> list(String... s) {
        return java.util.Arrays.asList(s);
    }

    @Test
    public void graceIsTheVoiceOfThoseWhoNeverChose() {
        assertEquals("grace", GraceRules.engine(null, true));
        assertEquals("phone", GraceRules.engine(null, false));
        assertEquals("phone", GraceRules.engine("phone", true));
        assertEquals("chatgpt", GraceRules.engine("chatgpt", true));
        assertEquals("elevenlabs", GraceRules.engine("elevenlabs", true));
        assertEquals("grace", GraceRules.engine("grace", true));
        assertEquals("phone", GraceRules.engine("grace", false));
    }

    @Test
    public void onlyEnglishGoesToGrace() {
        assertTrue(GraceRules.english("Your alarm is set for 7.", "en"));
        assertTrue(GraceRules.english("Your alarm is set.", null));
        assertTrue(GraceRules.english("About 5 µm, café style.", "en"));
        assertTrue(GraceRules.english("Ravi Kumar", "fi")); // (two words are not enough to say)
        assertFalse(GraceRules.english("சரி, அலாரம் வைத்தேன்.", "ta"));
        assertFalse(GraceRules.english("अलार्म लगा दिया।", null));
        assertFalse(GraceRules.english("I sent it to அம்மா just now.", "en"));
        assertFalse(GraceRules.english("He puesto la alarma a las siete.", "es"));
        assertFalse(GraceRules.english("Maine alarm laga diya hai.", "hi"));
    }

    @Test
    public void aReplyIsCutBySentenceAndALongFirstOneAtItsComma() {
        List<GraceRules.Chunk> c = GraceRules.chunks("Dr. Rao will see you. It costs ₹2,340.50 today!\n- Bring the file");
        assertEquals(3, c.size());
        assertEquals("Dr. Rao will see you.", c.get(0).text);
        assertEquals("It costs ₹2,340.50 today!", c.get(1).text);
        c = GraceRules.chunks("I have set your alarm, and it will ring at seven tomorrow morning for you.");
        assertEquals("I have set your alarm,", c.get(0).text);
        assertFalse(c.get(1).first);
        assertEquals(100, GraceRules.gapMs(c, 0));
        // no comma or clause: the sentence stays whole, however long
        assertEquals(1, GraceRules.chunks("I have set your alarm and it will ring at seven tomorrow morning").size());
        // a short one with a comma stays whole too
        assertEquals(1, GraceRules.chunks("Okay, it is done.").size());
    }

    @Test
    public void graceReadsItAll() {
        assertEquals(list("play", "play", "play", "drain", "finished"), new Fake().run(THREE));
    }

    @Test
    public void missingFilesHandItToThePhone() {
        Fake f = new Fake();
        f.readyFails = new FileNotFoundException();
        assertEquals(list("phone files: One is here.\nTwo is here.\nThree is here."), f.run(THREE));
    }

    @Test
    public void aBrokenModelHandsItToThePhone() {
        Fake f = new Fake();
        f.readyFails = new IllegalStateException();
        assertEquals(list("phone load: One is here.\nTwo is here.\nThree is here."), f.run(THREE));
    }

    @Test
    public void aFailedRunGoesOnWithThePhoneAfterGracesSoundWithoutRepeating() {
        Fake f = new Fake();
        f.failAt = 1;
        assertEquals(list("play", "drain", "phone run: Two is here.\nThree is here."), f.run(THREE));
        f = new Fake();
        f.failAt = 0;
        assertEquals(list("phone run: One is here.\nTwo is here.\nThree is here."), f.run(THREE));
    }

    @Test
    public void aFailedSpeakerGoesOnFromTheNextSentence() {
        Fake f = new Fake();
        f.speakerFailsAt = 2;
        f.heard = 200; // (in the first sentence: its samples and the gap after it)
        assertEquals("phone speaker: Two is here.\nThree is here.", f.run(THREE).get(2));
        assertTrue(f.cut);
        f = new Fake();
        f.speakerFailsAt = 0;
        assertEquals("phone speaker: One is here.\nTwo is here.\nThree is here.", f.run(THREE).get(0));
    }

    @Test
    public void noSoundInTimeStaysSilentAndNeverHandsToThePhone() {
        Fake f = new Fake();
        GraceReply r = f.reply(THREE);
        f.whileMaking = () -> assertTrue(r.tooSlow());
        r.run();
        assertEquals(list(), f.events);
        assertTrue(f.cancelled);
        for (String e : f.events) assertFalse(e, e.startsWith("phone"));
    }

    @Test
    public void theTimeLimitDoesNothingOnceThereIsSound() {
        Fake f = new Fake();
        GraceReply r = f.reply(THREE);
        r.run();
        assertFalse(r.tooSlow());
    }

    @Test
    public void stoppedBeforeTheFirstSoundNothingIsSaid() {
        Fake f = new Fake();
        f.stopAt = 0;
        GraceReply r = f.reply(THREE);
        r.run();
        assertFalse(r.tooSlow()); // and no phone voice brings it back
        assertEquals(list(), f.events);
    }

    @Test
    public void stoppedInTheMiddleItDoesNotComeBack() {
        Fake f = new Fake();
        f.stopAt = 1;
        f.run(THREE);
        assertEquals(list("play"), f.events);
        f = new Fake();
        f.failAt = 1;
        f.whileMaking = new Stop(f);
        assertEquals(list("play"), f.run(THREE)); // (stopped as it failed: the phone's voice stays quiet too)
    }

    /** Stops the reply while its second stretch is being made. */
    private static final class Stop implements Runnable {
        private final Fake f;

        Stop(Fake f) {
            this.f = f;
        }

        @Override
        public void run() {
            if (f.made.size() == 1) f.stopped = true;
        }
    }

    @Test
    public void threeFailuresInARowSwitchGraceOff() {
        GraceRules.Strikes s = new GraceRules.Strikes();
        s.failed();
        s.failed();
        s.worked();
        s.failed();
        s.failed();
        assertFalse(s.off());
        s.failed();
        assertTrue(s.off());
        s.worked();
        assertTrue(s.off()); // until Maya is restarted
    }

    @Test
    public void theModelLeavesMemoryAfterFiveIdleMinutes() {
        assertFalse(GraceRules.unloadDue(299_999, 0, 0));
        assertTrue(GraceRules.unloadDue(300_000, 0, 0));
        assertFalse(GraceRules.unloadDue(900_000, 0, 1));
    }

    @Test
    public void thePhonemesAreTheOnesTestedOnThePhone() throws Exception {
        G2p g2p = new G2p(name -> new FileInputStream(new File("src/main/assets/grace", name)), true);
        int n = 0;
        for (String line : TestFiles.read("src/test/resources/grace/check.tsv").split("\r?\n")) {
            if (line.isEmpty()) continue;
            String[] p = line.split("\t");
            assertEquals(p[0], p[1], g2p.phonemes(g2p.normalize(p[0])));
            n++;
        }
        assertEquals(16, n);
    }

    @Test
    public void firstSoundWaitsLongerAndSlownessDoesNotHandToThePhone() throws Exception {
        assertTrue("wait longer for Grace than 2.5 s", GraceRules.FIRST_SOUND_MS >= 8_000);
        String speech = TestFiles.read("src/main/java/app/maya/GraceSpeech.java");
        String late = speech.substring(speech.indexOf("private void late("),
                speech.indexOf("void cut("));
        assertFalse("loading too slow does not hand to the phone", late.contains("hand(text, \"slow\")"));
        assertFalse("slowness is not a strike", late.contains("strikes.failed()"));
        assertTrue(late.contains("tooSlow()") && late.contains("finished()"));
        String hand = speech.substring(speech.indexOf("private void hand("),
                speech.indexOf("public void ready("));
        assertTrue("a real error locks the job on the phone", hand.contains("Job.stayPhone") || hand.contains("stayPhone("));
    }

    @Test
    public void aJobKeepsTheVoiceItBeganWith() throws Exception {
        GraceRules.Job.clear();
        assertEquals(GraceRules.GRACE, GraceRules.Job.lock(true));
        assertEquals(GraceRules.GRACE, GraceRules.Job.lock(false));
        assertFalse(GraceRules.Job.phone());
        GraceRules.Job.stayPhone();
        assertTrue(GraceRules.Job.phone());
        assertEquals(GraceRules.PHONE, GraceRules.Job.lock(true));
        GraceRules.Job.clear();
        assertEquals(GraceRules.PHONE, GraceRules.Job.lock(false));
        assertTrue(GraceRules.Job.phone());
        GraceRules.Job.clear();
        assertEquals(GraceRules.GRACE, GraceRules.Job.lock(true));
        assertFalse(GraceRules.Job.phone());
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        String start = hub.substring(hub.indexOf("private void startRun("), hub.indexOf("ses.runLog.clear()"));
        assertTrue("a new job picks its voice again", start.contains("Job.clear"));
        String voice = TestFiles.read("src/main/java/app/maya/Voice.java");
        String phone = voice.substring(voice.indexOf("static void speakPhone("),
                voice.indexOf("private static Spoken startsOnce("));
        assertTrue(phone.contains("Job.lock") || phone.contains("Job.phone"));
    }

    @Test
    public void graceIsWiredIntoEveryStop() throws Exception {
        String voice = TestFiles.read("src/main/java/app/maya/Voice.java");
        assertTrue(voice.contains("GraceSpeech.stop();"));
        assertTrue(voice.contains("|| GraceSpeech.active() ||"));
        assertTrue(TestFiles.read("src/main/java/app/maya/SpeechPause.java").contains("GraceSpeech.warm(c);"));
    }
}
