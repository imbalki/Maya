package app.maya;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.BooleanSupplier;

/**
 * One reply's speaker: audio is queued and a thread of its own feeds the track. No Android here; the track is opened
 * through {@link Opener}. Only {@link #play} and {@link #drain} throw; everything else is safe in any state, a track
 * that half opened included.
 */
final class GracePlayer implements GraceReply.Sound {
    /** What is used of an AudioTrack. */
    interface Track {
        void play();

        /** Blocks while full; the samples taken, or negative when it failed. */
        int write(float[] audio, int from, int length);

        void pause();

        void flush();

        /** Plays out what is buffered. */
        void stop();

        void release();

        long head();

        int underruns();
    }

    interface Opener {
        Track open() throws Exception;
    }

    private static final float[] END = new float[0];

    private final Opener opener;
    private final Runnable onStart;
    private final LinkedBlockingQueue<float[]> queue = new LinkedBlockingQueue<>();
    private Track track;
    private Thread writer;
    private volatile boolean stopped, broken;
    private volatile long queued;
    private boolean began;

    GracePlayer(Opener opener, Runnable onStart) {
        this.opener = opener;
        this.onStart = onStart;
    }

    @Override
    public void play(float[] audio) throws Exception {
        synchronized (this) {
            if (stopped) return;
            if (broken) throw new IllegalStateException("speaker");
            if (track == null) open();
        }
        queued += audio.length;
        queue.add(audio);
    }

    /** All or nothing: a track that won't play, or has no writer, is released at once. */
    private void open() throws Exception {
        Track t = null;
        try {
            t = opener.open();
            t.play();
            track = t;
            Thread w = new Thread(this::write, "maya-grace-speaker");
            w.start();
            writer = w;
        } catch (Throwable e) {
            broken = true;
            track = null;
            release(t);
            throw new IllegalStateException("speaker", e);
        }
    }

    private void write() {
        final Track t;
        synchronized (this) {
            t = track;
        }
        if (t == null) return;
        try {
            while (!stopped) {
                float[] a = queue.take();
                if (a == END) break;
                int off = 0;
                while (off < a.length && !stopped) {
                    int n = t.write(a, off, Math.min(2400, a.length - off));
                    if (n < 0) {
                        broken = true;
                        return;
                    }
                    off += n;
                    if (!began) began(t);
                    if (n == 0) Thread.sleep(2);
                }
            }
            if (!stopped) t.stop();
        } catch (InterruptedException ignored) {
        } catch (RuntimeException e) {
            broken = true;
        }
    }

    private void began(Track t) throws InterruptedException {
        for (int i = 0; i < 500 && !stopped && t.head() == 0; i++) Thread.sleep(2);
        if (stopped) return;
        began = true;
        onStart.run();
    }

    @Override
    public boolean drain(BooleanSupplier over) throws InterruptedException {
        final Track t;
        final Thread w;
        synchronized (this) {
            t = track;
            w = writer;
        }
        if (broken) throw new IllegalStateException("speaker");
        if (t == null || w == null) return !stopped && !over.getAsBoolean();
        queue.add(END);
        long limit = System.nanoTime() + (queued * 1000 / GraceReply.RATE + 3000) * 1_000_000L;
        while (!broken) {
            if (stopped || over.getAsBoolean()) {
                cut();
                return false;
            }
            long head = t.head();
            // (some phones reset the position after stop())
            if (!w.isAlive() && (head >= queued || head == 0 && began)) break;
            if (System.nanoTime() - limit > 0) broken = true;
            else Thread.sleep(10);
        }
        if (broken) throw new IllegalStateException("speaker");
        Thread.sleep(150); // the speaker's own path: the microphone reopens after this
        return !stopped && !over.getAsBoolean();
    }

    @Override
    public synchronized long heard() {
        try {
            return track == null ? 0 : track.head();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    @Override
    public synchronized void cut() {
        stopped = true;
        queue.add(END);
        silence(track);
    }

    synchronized int underruns() {
        try {
            return track == null ? 0 : track.underruns();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** The reading's thread, at its end. */
    void close() {
        final Thread w;
        synchronized (this) {
            cut();
            w = writer;
        }
        if (w != null) {
            try {
                w.join(1000);
            } catch (InterruptedException ignored) {
            }
        }
        synchronized (this) {
            release(track);
            track = null;
            writer = null;
        }
    }

    private static void silence(Track t) {
        if (t == null) return;
        try {
            t.pause();
            t.flush();
        } catch (RuntimeException ignored) {
        }
    }

    private static void release(Track t) {
        if (t == null) return;
        try {
            t.release();
        } catch (RuntimeException ignored) {
        }
    }
}
