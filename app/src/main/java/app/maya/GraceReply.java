package app.maya;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * One reply read by Grace, and when the phone's voice takes over instead: never both at once, never the same words
 * twice, and nothing at all once it was stopped. No Android here; {@link GraceSpeech} supplies the model and speaker.
 */
final class GraceReply {
    static final int RATE = 24_000;

    interface Synth {
        /** Loads what is needed; throws when the files are missing or broken. */
        void ready() throws Exception;

        float[] say(String text, boolean first) throws Exception;

        /** Gives up the run under way, from any thread. */
        void cancel();
    }

    interface Sound {
        /** Queues audio and returns; it plays while the next stretch is being made. */
        void play(float[] audio) throws Exception;

        /** Waits until all queued audio was heard. False when stopped meanwhile; throws when the speaker failed. */
        boolean drain(BooleanSupplier stopped) throws Exception;

        /** Samples heard so far. */
        long heard();

        void cut();
    }

    interface End {
        /** Grace read it all. */
        void finished();

        /** The phone's voice reads {@code rest}. {@code why} is for the log: files, load, run, slow or speaker. */
        void phone(String rest, String why);
    }

    private final List<GraceRules.Chunk> chunks;
    private final Synth synth;
    private final Sound sound;
    private final BooleanSupplier stopped;
    private final End end;
    private final List<Long> ends = new ArrayList<>();
    private boolean sounding, gaveUp;

    GraceReply(String text, Synth synth, Sound sound, BooleanSupplier stopped, End end) {
        this.chunks = GraceRules.chunks(text);
        this.synth = synth;
        this.sound = sound;
        this.stopped = stopped;
        this.end = end;
    }

    /** No sound in time: the whole reply goes to the phone's voice. From any thread; true when this call did it. */
    boolean tooSlow() {
        synchronized (this) {
            if (sounding || gaveUp || stopped.getAsBoolean()) return false;
            gaveUp = true;
            // (inside the lock: the reading's thread can't end before the hand-over is on its way)
            end.phone(GraceRules.rest(chunks, 0), "slow");
        }
        synth.cancel();
        return true;
    }

    /** Reads it, on the calling thread. */
    void run() {
        if (given()) return;
        try {
            synth.ready();
        } catch (java.io.IOException e) {
            fail(0, "files");
            return;
        } catch (Throwable e) { // (a missing native library is an Error)
            fail(0, "load");
            return;
        }
        long total = 0;
        for (int k = 0; k < chunks.size(); k++) {
            if (given()) return;
            float[] audio;
            try {
                audio = synth.say(chunks.get(k).text, chunks.get(k).first);
            } catch (Throwable e) {
                fail(k, "run");
                return;
            }
            int gap = GraceRules.gapMs(chunks, k) * (RATE / 1000);
            if (audio.length == 0) { // (nothing to say in it)
                ends.add(total);
                continue;
            }
            if (gap > 0) audio = java.util.Arrays.copyOf(audio, audio.length + gap);
            synchronized (this) {
                if (given()) return;
                sounding = true;
            }
            try {
                sound.play(audio);
            } catch (Throwable e) {
                broke();
                return;
            }
            total += audio.length;
            ends.add(total);
        }
        try {
            if (!sound.drain(stopped)) return;
        } catch (Throwable e) {
            broke();
            return;
        }
        if (!given()) end.finished();
    }

    private synchronized boolean given() {
        return gaveUp || stopped.getAsBoolean();
    }

    /** Stretch k couldn't be made: what Grace made plays out, then the phone's voice goes on from k. */
    private void fail(int k, String why) {
        synchronized (this) {
            if (given()) return;
            gaveUp = true;
        }
        if (sounding) {
            try {
                if (!sound.drain(stopped)) return;
            } catch (Throwable e) {
                sound.cut();
            }
        }
        if (!stopped.getAsBoolean()) end.phone(GraceRules.rest(chunks, k), why);
    }

    /** The speaker failed: the phone's voice goes on from the sentence after the one being heard. */
    private void broke() {
        synchronized (this) {
            if (given()) return;
            gaveUp = true;
        }
        long heard = sound.heard();
        sound.cut();
        int from = 0;
        if (heard > 0) {
            while (from < ends.size() && ends.get(from) <= heard) from++; // the stretch being heard
            from++;
            while (from < chunks.size() && !chunks.get(from).first) from++;
        }
        end.phone(GraceRules.rest(chunks, from), "speaker");
    }
}
