package app.maya;

import android.content.Context;
import android.os.SystemClock;

/**
 * Live voice while the person has control of the phone (see MayaService.pause): the phone's own recogniser listens for
 * {@link HandBackWords} only, whichever voice the call uses. Everything else that is said is dropped here: it isn't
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

    private HandBackEars() {
    }

    static boolean open() {
        return run != null;
    }

    static boolean can(Context c) {
        return !off && Voice.micAllowed(c) && android.speech.SpeechRecognizer.isRecognitionAvailable(c);
    }

    /** A few times a second while live voice is on; speaking: Maya's voice is audible, so it doesn't hear itself. */
    static void tick(Context c, boolean speaking) {
        if (!HandBack.taken() || CodexLive.held()) {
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
                case FINISH:
                    finishAt = now;
                    Voice.finishTapToTalk(run);
                    break;
                case DEAD:
                case OVER:
                    close();
                    nothing(TapToTalk.ERR_CLIENT, now);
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
        Voice.StartResult r = Voice.listenLive(c, new Voice.TapListener() {
            private String heard = "";

            private boolean mine() {
                return id == runs && run != null;
            }

            @Override
            public void onReady() {
                if (mine()) readyAt = SystemClock.elapsedRealtime();
            }

            @Override
            public void onPartial(String text) {
                if (mine() && text != null) heard = text;
            }

            @Override
            public void onFinal(String text) {
                if (!mine()) return;
                run = null;
                words(LiveTurns.words(text, heard));
            }

            @Override
            public void onError(int error) {
                if (!mine()) return;
                run = null;
                if (heard.isEmpty()) nothing(error, SystemClock.elapsedRealtime());
                else words(heard);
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
        });
        if (r.started()) run = r.token;
        else nothing(TapToTalk.ERR_CLIENT, SystemClock.elapsedRealtime());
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
