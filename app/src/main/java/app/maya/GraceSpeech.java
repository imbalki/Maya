package app.maya;

import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.res.Configuration;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.maya.g2p.G2p;
import app.maya.g2p.Source;

/**
 * Replies read by Grace, a voice that runs on this phone (KittenTTS 2 nano, inside the app). One background thread
 * owns the model and reads one reply at a time; {@link GraceReply} decides when the phone's voice takes over.
 */
final class GraceSpeech {
    private static final String TAG = "MayaVoice", DIR = "grace/";
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "maya-grace");
        t.setDaemon(true);
        return t;
    });
    private static final GraceRules.Strikes strikes = new GraceRules.Strikes();

    /** Who is told how a reading goes, on the main thread. */
    interface Listener {
        /** Grace's sound began. */
        void started();

        /** Grace's sound ended. */
        void finished();

        /** The phone's voice reads this instead. */
        void phone(String rest);
    }

    /** Readings asked for and not ended, and the count of stops (a reading of an earlier one is dead). */
    private static volatile int pending, generation;
    private static volatile Reading current;
    private static volatile long lastUsed;
    private static Boolean available;

    /** The worker thread's own. */
    private static GraceModel model;
    private static G2p g2p;
    private static boolean watchingMemory;

    private GraceSpeech() {
    }

    /** Whether this build carries Grace: the runtime's class and the model. */
    static synchronized boolean available(Context c) {
        if (available == null) {
            try (InputStream in = c.getAssets().open(DIR + "model.onnx")) {
                Class.forName("app.maya.OrtGrace", false, GraceSpeech.class.getClassLoader());
                Class.forName("ai.onnxruntime.OrtEnvironment", false, GraceSpeech.class.getClassLoader());
                available = true;
            } catch (Throwable e) {
                available = false;
            }
        }
        return available;
    }

    /** Failed three times in a row: the phone's voice until Maya restarts. */
    static boolean off() {
        return strikes.off();
    }

    /** Whether replies go to Grace now. */
    static boolean chosen(Context c) {
        return GraceRules.GRACE.equals(Prefs.speechEngine(c)) && !strikes.off();
    }

    /** The user started speaking: load now, so the answer doesn't wait for it. */
    static void warm(Context c) {
        if (!chosen(c)) return;
        final Context app = c.getApplicationContext();
        lastUsed = SystemClock.elapsedRealtime();
        worker.execute(() -> {
            try {
                load(app);
            } catch (Throwable e) { // (the reading that needs it falls back and counts it)
                Log.w(TAG, "grace did not load: " + e.getClass().getSimpleName());
            }
        });
    }

    /** Main thread. */
    static boolean active() {
        return pending > 0;
    }

    /** Silence, at once: what plays is cut, what is being made is given up, what waits is dropped. Main thread. */
    static void stop() {
        generation++;
        pending = 0;
        Reading r = current;
        if (r != null) r.cut();
    }

    /** Reads this after what is being read. ticket is Hush's: stopped or superseded, nothing of it is heard. */
    static void speak(Context c, String text, int ticket, Listener listener) {
        final Reading r = new Reading(c.getApplicationContext(), text, ticket, generation, listener);
        boolean idle = pending == 0 && !Voice.phoneBusy();
        pending++;
        if (idle) r.watch(); // "2.5 s of asking"; behind another reply, from when its turn comes
        worker.execute(r);
    }

    private static final class Reading implements Runnable, GraceReply.Synth, GraceReply.End {
        final Context app;
        final String text;
        final int ticket, gen;
        final Listener listener;
        final long asked = SystemClock.elapsedRealtime();
        private final GracePlayer player;
        private final Runnable deadline = this::late;
        private volatile GraceReply reply;
        private volatile GraceModel using;
        private volatile long firstSound = -1;
        private volatile boolean watched, late, closed;

        Reading(Context app, String text, int ticket, int gen, Listener listener) {
            this.app = app;
            this.text = text;
            this.ticket = ticket;
            this.gen = gen;
            this.listener = listener;
            this.player = new GracePlayer(GraceSpeech::openTrack, () -> {
                firstSound = SystemClock.elapsedRealtime() - asked;
                main.post(() -> {
                    if (gen == generation && listener != null) listener.started();
                });
            });
        }

        private boolean dead() {
            return gen != generation || Hush.stale(ticket);
        }

        void watch() {
            watched = true;
            main.postDelayed(deadline, GraceRules.FIRST_SOUND_MS);
        }

        private void late() {
            late = true;
            GraceReply g = reply;
            if (g != null) g.tooSlow();
            else if (!dead() && !closed) { // still loading: wait is over, stay silent, never the phone for slowness
                closed = true;
                main.removeCallbacks(deadline);
                pending--;
                if (listener != null) listener.finished();
            }
        }

        void cut() {
            main.removeCallbacks(deadline);
            player.cut();
            GraceModel m = using;
            if (m != null) m.cancel();
        }

        @Override
        public void run() {
            try {
                // never over a phone voice still reading (an earlier reply that fell back, or another language)
                long quietSince = SystemClock.elapsedRealtime();
                while (!dead() && !closed && Voice.phoneBusy()) {
                    long now = SystemClock.elapsedRealtime();
                    if (Voice.phoneAudible()) quietSince = now;
                    else if (GraceRules.lost(now - quietSince)) {
                        silencePhoneVoice();
                        break;
                    }
                    SystemClock.sleep(50);
                }
                if (dead() || closed) return;
                current = this;
                if (!watched) watch();
                if (!GraceRules.english(text, detected())) {
                    main.post(() -> {
                        if (closed || gen != generation) return;
                        closed = true;
                        main.removeCallbacks(deadline);
                        hand(text, "language");
                    });
                    return;
                }
                if (strikes.off()) {
                    main.post(() -> {
                        if (closed || gen != generation) return;
                        closed = true;
                        main.removeCallbacks(deadline);
                        hand(text, "off");
                    });
                    return;
                }
                GraceReply g = new GraceReply(text, this, player, () -> dead() || closed, this);
                reply = g;
                if (late) g.tooSlow();
                else g.run();
            } catch (Throwable e) { // (nothing may end this thread, or leave the reply unsaid)
                Log.w(TAG, "grace failed: " + e.getClass().getSimpleName());
                main.post(() -> {
                    if (closed || gen != generation) return;
                    closed = true;
                    main.removeCallbacks(deadline);
                    strikes.failed();
                    if (firstSound < 0) hand(text, "run");
                    else {
                        pending--;
                        if (listener != null) listener.finished();
                    }
                });
            } finally {
                lastUsed = SystemClock.elapsedRealtime();
                current = null;
                player.close();
                main.removeCallbacks(deadline);
                main.post(this::done);
                main.postDelayed(GraceSpeech::unloadIfIdle, GraceRules.IDLE_MS);
            }
        }

        /** The phone voice's waiting and queued speech is gone, on the main thread, before Grace makes a sound. */
        private void silencePhoneVoice() {
            java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            main.post(() -> {
                if (!dead() && !closed) Voice.dropPhoneSpeech();
                done.countDown();
            });
            try {
                while (!done.await(50, java.util.concurrent.TimeUnit.MILLISECONDS) && !dead() && !closed) {
                    // (the main thread is busy)
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                closed = true;
            }
        }

        private String detected() {
            java.util.Locale l = Voice.detectLanguage(app, text);
            return l == null ? null : l.getLanguage();
        }

        /** After the reading's thread is through with it: stopped ones end here, the others have ended already. */
        private void done() {
            if (closed || gen != generation) return;
            closed = true;
            pending--;
            if (listener != null) listener.finished(); // (superseded: ended without a sound of its own)
        }

        /** The phone's voice takes it. Main thread; the count drops after, so there is no quiet moment between. */
        private void hand(String rest, String why) {
            if (gen != generation) return;
            Log.i(TAG, "engine=phone why=" + why + " firstSoundMs=" + firstSound);
            if ("files".equals(why) || "load".equals(why) || "run".equals(why) || "speaker".equals(why)) {
                GraceRules.Job.stayPhone();
            }
            if (Hush.stale(ticket)) listener.finished(); // (superseded: it ends here)
            else listener.phone(rest);
            pending--;
        }

        @Override
        public void ready() throws Exception {
            using = load(app);
        }

        @Override
        public float[] say(String chunk, boolean first) throws Exception {
            return speakText((GraceModel) using, chunk, first);
        }

        @Override
        public void cancel() {
            GraceModel m = using;
            if (m != null) m.cancel();
        }

        @Override
        public void finished() {
            strikes.worked();
            Log.i(TAG, "engine=grace firstSoundMs=" + firstSound + " underruns=" + player.underruns());
            main.post(() -> {
                if (closed || gen != generation) return;
                closed = true;
                pending--;
                if (listener != null) listener.finished();
            });
        }

        @Override
        public void phone(String rest, String why) {
            strikes.failed();
            int underruns = player.underruns();
            if (firstSound >= 0) Log.i(TAG, "engine=grace firstSoundMs=" + firstSound + " underruns=" + underruns);
            main.post(() -> {
                if (closed || gen != generation) return;
                closed = true;
                main.removeCallbacks(deadline);
                hand(rest, why);
            });
        }
    }

    private static float[] speakText(GraceModel m, String text, boolean first) throws Exception {
        long[] ids = g2p.ids(g2p.phonemes(g2p.normalize(text)));
        if (ids.length <= 3) return new float[0];
        if (ids.length > 500) { // (long numbers spell out longer than the model takes)
            int k = text.lastIndexOf(' ', text.length() / 2);
            if (k <= 0) k = text.length() / 2;
            float[] a = speakText(m, text.substring(0, k), first), b = speakText(m, text.substring(k), false);
            float[] out = java.util.Arrays.copyOf(a, a.length + b.length);
            System.arraycopy(b, 0, out, a.length, b.length);
            return out;
        }
        return m.say(ids, first);
    }

    /** Worker thread. */
    private static GraceModel load(Context app) throws Exception {
        lastUsed = SystemClock.elapsedRealtime();
        if (model != null) return model;
        Source files = name -> app.getAssets().open(DIR + name);
        G2p words = new G2p(files, true);
        java.lang.reflect.Constructor<?> make = Class.forName("app.maya.OrtGrace")
                .getDeclaredConstructor(byte[].class, byte[].class);
        GraceModel m = (GraceModel) make.newInstance(Source.read(files, "model.onnx"), Source.read(files, "voice.bin"));
        g2p = words;
        model = m;
        if (!watchingMemory) {
            watchingMemory = true;
            app.registerComponentCallbacks(new ComponentCallbacks2() {
                @Override
                @SuppressWarnings("deprecation")
                public void onTrimMemory(int level) {
                    // really short of memory, not merely in the background: Maya mostly speaks from there
                    if (level == TRIM_MEMORY_RUNNING_LOW || level == TRIM_MEMORY_RUNNING_CRITICAL
                            || level >= TRIM_MEMORY_COMPLETE) worker.execute(GraceSpeech::unload);
                }

                @Override
                public void onLowMemory() {
                    worker.execute(GraceSpeech::unload);
                }

                @Override
                public void onConfigurationChanged(Configuration c) {
                }
            });
        }
        main.postDelayed(GraceSpeech::unloadIfIdle, GraceRules.IDLE_MS);
        return m;
    }

    private static void unloadIfIdle() {
        if (GraceRules.unloadDue(SystemClock.elapsedRealtime(), lastUsed, pending)) worker.execute(GraceSpeech::unload);
    }

    /** Worker thread, so never under a reading. */
    private static void unload() {
        if (model != null) model.close();
        model = null;
        g2p = null;
    }

    private static GracePlayer.Track openTrack() {
        AudioFormat format = new AudioFormat.Builder().setSampleRate(GraceReply.RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build();
        int min = AudioTrack.getMinBufferSize(GraceReply.RATE, AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_FLOAT);
        final AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(format).setBufferSizeInBytes(Math.max(min, GraceReply.RATE / 5 * 4))
                .setTransferMode(AudioTrack.MODE_STREAM).build();
        return new GracePlayer.Track() {
            @Override
            public void play() {
                if (android.os.Build.VERSION.SDK_INT >= 31) track.setStartThresholdInFrames(GraceReply.RATE / 50);
                track.play();
            }

            @Override
            public int write(float[] audio, int from, int length) {
                return track.write(audio, from, length, AudioTrack.WRITE_BLOCKING);
            }

            @Override
            public void pause() {
                track.pause();
            }

            @Override
            public void flush() {
                track.flush();
            }

            @Override
            public void stop() {
                track.stop();
            }

            @Override
            public void release() {
                track.release();
            }

            @Override
            public long head() {
                return track.getPlaybackHeadPosition();
            }

            @Override
            public int underruns() {
                return track.getUnderrunCount();
            }
        };
    }
}
