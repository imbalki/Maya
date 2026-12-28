package app.maya;

import android.content.Context;
import android.os.SystemClock;

/**
 * Live voice while the person has control of the phone (see MayaService.pause): the phone's own recogniser listens for
 * {@link HandBackWords} only, whichever voice the call uses: on the phone itself where it can, and only by a whole
 * final result. Everything else that is said is dropped here: it isn't
 * shown, kept, logged or sent to anyone. Main thread only.
 */
final class HandBackEars {
    private static Object run;
    /** Counts the recogniser's runs: an old one's callback changes nothing. */
    private static int runs;
    private static long runAt, readyAt, finishAt, notBefore, quietSince = -1;
    private static MicRules.Retries retries = new MicRules.Retries();
    /** The recogniser kept failing in this takeover: the bar's buttons are left. */
    private static boolean off;
    /** The language the phone's on-device recogniser turned out not to have: then the one live voice uses listens. */
    private static String notOnDevice;
    private static boolean deviceRun;

    private HandBackEars() {
    }

    static boolean open() {
        return run != null;
    }

    static boolean can(Context c) {
        return !off && Voice.micAllowed(c) && (android.speech.SpeechRecognizer.isRecognitionAvailable(c) || device(c));
    }

    private static boolean device(Context c) {
        return Voice.onDevice(c) && !Prefs.voiceLang(c).equals(notOnDevice);
    }

    /** A few times a second while live voice is on; speaking: Maya's voice is audible, so it doesn't hear itself. */
    static void tick(Context c, boolean speaking) {
        if (!HandBack.taken() || CodexLive.held() || !CodexLive.taskPaused()) {
            stop();
            return;
        }
        if (off) return;
        long now = SystemClock.elapsedRealtime();
        if (speaking) {
            quietSince = -1;
            close();
            return;
        }
        if (quietSince < 0) quietSince = now;
        if (run != null) {
            switch (LiveTurns.mic(now, runAt, readyAt, finishAt)) {
                case FINISH: // too long for these words: not cut off and taken for whole, but begun anew
                    close();
                    break;
                case DEAD:
                case OVER:
                    close();
                    failed(c, TapToTalk.ERR_CLIENT, now);
                    break;
                default:
                    break;
            }
            return;
        }
        if (now - quietSince >= LiveTurns.ECHO_GAP_MS && now >= notBefore) listen(c);
    }

    /** Control was handed back, or live voice ended: the microphone closes, and the next takeover starts afresh. */
    static void stop() {
        close();
        quietSince = -1;
        notBefore = 0;
        off = false;
        retries = new MicRules.Retries();
    }

    private static void close() {
        Object r = run;
        run = null;
        runs++;
        if (r != null) Voice.cancelTapToTalk(r);
    }

    private static void listen(Context c) {
        final int id = ++runs;
        readyAt = finishAt = 0;
        runAt = SystemClock.elapsedRealtime();
        deviceRun = device(c);
        Voice.StartResult r = Voice.listenLive(c, new Voice.TapListener() {
            private boolean mine() {
                return id == runs && run != null;
            }

            @Override
            public void onReady() {
                if (mine()) readyAt = SystemClock.elapsedRealtime();
            }

            @Override
            public void onPartial(String text) { // (half a sentence may turn into its opposite)
            }

            @Override
            public void onFinal(String text) {
                if (!mine()) return;
                run = null;
                words(text == null ? "" : text.trim());
            }

            @Override
            public void onError(int error) {
                if (!mine()) return;
                run = null;
                failed(c, error, SystemClock.elapsedRealtime());
            }

            @Override
            public void onEndOfSpeech() {
                if (mine()) finishAt = SystemClock.elapsedRealtime();
            }

            @Override
            public void onLevel(float level) {
            }

            @Override
            public void onCancelled() {
                if (mine()) run = null;
            }
        }, deviceRun);
        if (r.started()) run = r.token;
        else failed(c, TapToTalk.ERR_CLIENT, SystemClock.elapsedRealtime());
    }

    /** An error: any but silence from the on-device recogniser means the other one is used from now on. */
    private static void failed(Context c, int error, long now) {
        if (deviceRun && TapToTalk.mapError(error).state != TapToTalk.State.NOTHING_HEARD) {
            notOnDevice = Prefs.voiceLang(c);
            notBefore = now + 300;
        } else nothing(error, now);
    }

    private static void words(String said) {
        MayaService svc = MayaService.get();
        if (svc == null || !HandBack.taken()) return;
        if (said.isEmpty()) {
            nothing(0, SystemClock.elapsedRealtime());
            return;
        }
        retries.reset();
        svc.handBackBar().said(HandBackWords.said(said, svc.handBackBar().asking()));
    }

    private static void nothing(int error, long now) {
        boolean silent = error == 0 || TapToTalk.mapError(error).state == TapToTalk.State.NOTHING_HEARD;
        notBefore = now + (silent ? 300 : 1_000);
        if (retries.again(silent, now - runAt)) return;
        off = true;
        CodexLive.refresh(); // (the live bar no longer says that words work)
    }
}
