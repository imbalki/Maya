package app.maya;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;

import java.util.ArrayList;

/** Speech in (Android's recognizer) and speech out (text-to-speech) for chats. Main thread only. */
final class Voice {
    interface Listener {
        void onPartial(String text);

        void onFinal(String text);

        /** Stopped without a result (silence, error, cancelled). message may be null. */
        void onEnd(String message);

        /** Microphone loudness, 0..1, many times a second while recording. */
        default void onLevel(float level) {
        }

        /** What's happening when not simply recording ("Starting Claude…", "Transcribing…"); null: recording. */
        default void onStatus(String status) {
        }
    }

    /**
     * The mic is held or locked (ManualMic). No pause or longest recording ends the listening
     * then: only the user's send does; and it counts as listening between the phone recognizer's restarts.
     */
    static boolean held;

    /** {@link #held} changes: KeepAwake looks again (an Undo of a take still coming ends it with no listener told). */
    static void setHeld(boolean on) {
        if (held == on) return;
        held = on;
        screenHold();
    }

    private static SpeechRecognizer recognizer;
    /** The phone's recognizer hears Maya's own recording, from the tap (Android 13+). */
    private static MicServer.Capture phoneCap;
    private static android.os.ParcelFileDescriptor phoneIn;
    /** The recognizer's latest words: fed Maya's audio, its final result comes empty, so these are the words. */
    private static String phonePartial = "";
    private static long phonePartialAt;
    private static Listener current;
    /** The recognizer runs for live voice (LiveTalk): not dictation, so no screen takes it for its own or ends it. */
    private static boolean liveRun;
    /** The live run ended by itself: keep its SpeechRecognizer bound for the next run at once. */
    private static boolean liveIdle;
    private static TextToSpeech tts;
    private static boolean ttsReady;
    /** The engine package {@link #tts} was created with: when the phone's default changes, it is recreated. */
    private static String boundEngine;
    /** Counts recreated engines: a stale instance's callback (shut down mid-start) must not touch the new one. */
    private static int ttsGen;
    /**
     * The voice chosen once when the engine was ready: the same one from the first word on, and the same one next
     * time when the engine and voice still exist. A reply clearly in another language changes only the language for
     * that reply; the next one gets this voice again.
     */
    private static android.speech.tts.Voice baseVoice;
    private static java.util.Locale baseLocale;

    private Voice() {
    }

    static boolean micAllowed(Context c) {
        return c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Asks for the microphone, saying first which answer to give: one given "Only this time" ends when Maya has been
     * out of sight for a minute, which Android does by stopping Maya, a task that is running included (issue #54).
     */
    static void askMic(android.app.Activity a, int code) {
        android.widget.Toast.makeText(a, R.string.voice_mic_while_using, android.widget.Toast.LENGTH_LONG).show();
        a.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, code);
    }

    static boolean listening() {
        return held || current != null && !liveRun || ClaudeDictation.active() || CodexDictation.active() || Parakeet.active();
    }

    /** An engine is listening now (not only {@link #held} between two runs of one). */
    static boolean engineListening() {
        return current != null && !liveRun || ClaudeDictation.active() || CodexDictation.active() || Parakeet.active();
    }

    /** Listening now goes through the phone's recognizer, which ends by itself on a pause. */
    static boolean endsByItself(Context c) {
        String e = Prefs.voiceEngine(c), lang = Prefs.voiceLang(c);
        if ("claude".equals(e)) return !ClaudeDictation.supports(lang);
        if ("chatgpt".equals(e)) return false;
        if ("parakeet".equals(e)) return !Parakeet.supports(lang);
        return true;
    }

    /** Languages offered for voice: {BCP-47 tag, name}. */
    static final String[][] LANGUAGES = {
            {"en-US", "English"}, {"en-IN", "English (India)"}, {"hi-IN", "हिन्दी"}, {"ta-IN", "தமிழ்"},
            {"fr-FR", "Français"}, {"de-DE", "Deutsch"}, {"ar-TN", "العربية · تونس"},
            {"ar-SA", "العربية"}, {"es-ES", "Español"}, {"it-IT", "Italiano"}, {"pt-PT", "Português"},
            {"nl-NL", "Nederlands"}, {"tr-TR", "Türkçe"}, {"ru-RU", "Русский"}, {"ja-JP", "日本語"},
    };

    static String languageName(String tag) {
        for (String[] l : LANGUAGES) if (l[0].equals(tag)) return l[1];
        return tag;
    }

    /** Warm up the chosen engine (a chat or the bubble opened) so the first tap on the mic is quick. */
    static void prepare(Context c) {
        String engine = Prefs.voiceEngine(c), lang = Prefs.voiceLang(c);
        if ("claude".equals(engine) && ClaudeDictation.supports(lang)) ClaudeDictation.prepare(c, lang);
        else if ("chatgpt".equals(engine)) CodexDictation.prepare(c);
        else if ("parakeet".equals(engine) && Parakeet.supports(lang)) Parakeet.prepare(c);
    }

    /** This language is heard by the phone's recognizer, not the chosen engine (which doesn't have it). */
    static boolean phoneFor(Context c, String tag) {
        String e = Prefs.voiceEngine(c);
        return ("claude".equals(e) && !ClaudeDictation.supports(tag)) || ("parakeet".equals(e) && !Parakeet.supports(tag));
    }

    /** Start listening. Returns an error message, or null when started. */
    static String listen(Context c, Listener given) {
        return listen(c, given, false);
    }

    /**
     * Queue, with Claude's dictation: if the only listening is earlier recordings still being
     * written, this one doesn't cancel them but waits in line (recording from now), its words coming after theirs.
     */
    static String listen(Context c, Listener given, boolean queue) {
        return listen(c, given, queue, null);
    }

    /** audio: a recording kept by {@link #detach} (Redo), written instead of listening to the microphone. */
    static String listen(Context c, Listener given, boolean queue, MicServer.Capture audio) {
        if (!micAllowed(c)) return c.getString(R.string.voice_mic_needed);
        if (CodexLive.on()) return c.getString(R.string.live_mic_busy); // the call has the microphone
        if (!(queue && queues(c) && ClaudeDictation.onlyWriting())) stopListening();
        interrupted = false;
        silenceOutputs();
        final Listener e = endpoint(c, given), l = holdingScreen(e); // (e: what endpoint() watches, for unwatchOnError)
        screenHold(); // On while it listens, off when it's done (see KeepAwake)
        SpeechPause.listen(c); // before the microphone starts, so it hears the user and not the video (#56)
        String lang = Prefs.voiceLang(c);
        // Claude's dictation (on the user's Claude plan) for the languages it supports; otherwise the phone's
        if ("claude".equals(Prefs.voiceEngine(c)) && ClaudeDictation.supports(lang)) {
            return unwatchOnError(e, ClaudeDictation.listen(c, lang, l, given, audio));
        }
        if ("chatgpt".equals(Prefs.voiceEngine(c))) return unwatchOnError(e, CodexDictation.listen(c, l));
        // Parakeet on this phone, for the languages it has (its pause is the microphone's loudness: it shows no words
        // while the user talks, so endpoint()'s words rule never ends it)
        if ("parakeet".equals(Prefs.voiceEngine(c)) && Parakeet.supports(lang)) return unwatchOnError(e, Parakeet.listen(c, l));
        if (!SpeechRecognizer.isRecognitionAvailable(c)) return unwatchOnError(e, c.getString(R.string.voice_no_recognizer));
        current = l;
        // Maya's own recording for the mic by hand; hands-free listening (cards, talk, notes) as before, on the
        // recognizer's own microphone
        startPhone(c, l, lang, (held || KeepHearing.current != null) && ownAudio(c));
        return null;
    }

    /** Callback for {@link #startTapToTalk} carrying raw SpeechRecognizer error codes. Main thread. */
    interface TapListener {
        void onReady();

        void onPartial(String text);

        void onFinal(String text);

        void onError(int errorCode);

        void onEndOfSpeech();

        void onLevel(float level);

        /** Raw microphone loudness in dB from onRmsChanged (no fixed range). */
        default void onRms(float rmsDb) {
        }

        /** Cancelled externally (for example by CodexLive starting or Voice.stopListening()). */
        void onCancelled();

        /** A final segment of a segmented session (Android 13+); listening stays open. */
        default void onSegment(String text) {
        }

        /** The recognizer heard speech begin, or end. */
        default void onSpeech(boolean began) {
        }

        /** The on-device session failed at once; spoke: Maya's recording already held speech. */
        default void onFedFailed(boolean spoke) {
        }

        /** The segmented session ended (stop was asked, or the recogniser ended it). */
        default void onEndSegmented() {
        }
    }

    /** Gentle pause hints for tap-to-talk (recognizers may ignore them, per Android docs). */
    static final long TAP_MIN_LENGTH_MS = 5_000L;
    static final long TAP_POSSIBLY_COMPLETE_MS = 2_500L;
    static final long TAP_COMPLETE_SILENCE_MS = 3_500L;

    /** Typed result of trying to start the phone's speech recognizer for tap-to-talk. */
    enum StartStatus {
        STARTED,
        NO_SERVICE,
        BUSY,
        ERROR,
        MIC_DENIED,
        LIVE_VOICE_BUSY
    }

    static final class StartResult {
        final Object token;
        final StartStatus status;
        final String detail;
        /** How the run listens (see SpeechDoubt). */
        String way = SpeechDoubt.RUNS;

        StartResult(Object token, StartStatus status, String detail) {
            this.token = token;
            this.status = status == null ? StartStatus.ERROR : status;
            this.detail = detail == null ? "" : detail;
        }

        boolean started() {
            return status == StartStatus.STARTED && token != null;
        }
    }

    /** Adds language, mixed-speech (API 34+) and optional gentle pause extras to a speech intent. */
    static Intent buildSpeechIntent(String lang, ArrayList<String> langs, boolean gentlePauses) {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang);
        // Per Android docs, both EXTRA_ENABLE_LANGUAGE_DETECTION and EXTRA_ENABLE_LANGUAGE_SWITCH
        // (and their allowed-language extras) were introduced in API 34 (Android 14).
        if (langs != null && langs.size() > 1 && android.os.Build.VERSION.SDK_INT >= 34) {
            i.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, langs)
                    .putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, langs);
        }
        if (gentlePauses) {
            i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, TAP_MIN_LENGTH_MS)
                    .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, TAP_POSSIBLY_COMPLETE_MS)
                    .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, TAP_COMPLETE_SILENCE_MS);
        }
        return i;
    }

    /** Classifies an exception thrown while creating or starting SpeechRecognizer. */
    static StartStatus classifyStartException(Throwable e) {
        if (e instanceof SecurityException) return StartStatus.MIC_DENIED;
        String msg = e == null || e.getMessage() == null ? "" : e.getMessage().toLowerCase(java.util.Locale.ROOT);
        if (msg.contains("busy") || msg.contains("in use")) return StartStatus.BUSY;
        return StartStatus.ERROR;
    }

    /**
     * Plain-Java gate for the phone recognizer's callbacks in a tap-to-talk run. Voice's real
     * RecognitionListener checks this gate on every callback, so tests drive the same condition:
     * a callback is delivered only for the current run and only while that run is still active
     * (LISTENING, or FINISHING while waiting for the final result after Stop/end of speech).
     * Once the run is cancelled/destroyed (timeout, Stop during the wait, new session, Buddy's
     * voice starting, or a final/error already handled), {@link #acceptsTerminalCallback} returns
     * false and no callback changes the words.
     */
    static final class TapGate {
        enum State {
            IDLE,
            LISTENING,
            FINISHING
        }

        private Object run;
        private State state = State.IDLE;

        Object start() {
            Object r = new Object();
            start(r);
            return r;
        }

        void start(Object r) {
            run = r;
            state = State.LISTENING;
        }

        State state() {
            return state;
        }

        boolean active() {
            return state != State.IDLE;
        }

        /** Ready, partial, RMS and level callbacks: only while actively listening (not finishing). */
        boolean acceptsListeningCallback(Object r) {
            return r != null && r == run && state == State.LISTENING;
        }

        /** Final and error callbacks: while listening or while finishing (waiting for the final). */
        boolean acceptsTerminalCallback(Object r) {
            return r != null && r == run && (state == State.LISTENING || state == State.FINISHING);
        }

        /** Recognizer reports end of speech: leaves LISTENING and waits for the final result. */
        boolean onEndOfSpeech(Object r) {
            if (!acceptsListeningCallback(r)) return false;
            state = State.FINISHING;
            return true;
        }

        /** Stop (or 60 s cap) asks the recognizer to finish; it stays active while waiting for the final. */
        boolean onFinishRequested(Object r) {
            if (!acceptsTerminalCallback(r)) return false;
            state = State.FINISHING;
            return true;
        }

        /** Cancel/destroy of this run (wait timeout, tap on Stop during wait, new session): drops callbacks. */
        boolean close(Object r) {
            if (r == null || r != run) return false;
            run = null;
            state = State.IDLE;
            return true;
        }

        /** Any stop of the shared phone recognizer (Voice.stopListening/finish, Buddy voice starting). */
        void closeAll() {
            run = null;
            state = State.IDLE;
        }
    }

    private static final TapGate tapGate = new TapGate();

    /**
     * Starts the phone's own speech recognizer for Maya's tap-to-talk API, sharing {@link #current} so
     * {@link #listening()}, KeepAwake, SpeechPause and CodexLive never hold the mic at the same time.
     * Returns a typed {@link StartResult} distinguishing missing service from busy/error/denied. Main thread.
     */
    static StartResult startTapToTalkDetailed(Context c, String lang, ArrayList<String> langs, final TapListener tap) {
        return released(startRun(c, lang, langs, tap, false, false, null, false));
    }

    /** Starts listening on the same SpeechRecognizer already used for the support probe, so nothing destroys it between. */
    static StartResult startTapToTalkDetailedOn(Context c, SpeechRecognizer existing, String lang, ArrayList<String> langs,
                                                 final TapListener tap) {
        return released(startRun(c, lang, langs, tap, false, false, existing, false));
    }

    /** Tap to talk, asking for one session over the pauses (see {@link #sessionFor}). */
    static StartResult startTapSession(Context c, SpeechRecognizer existing, String lang, ArrayList<String> langs,
                                       final TapListener tap) {
        return released(startRun(c, lang, langs, tap, false, false, existing, true));
    }

    /** Longer than any tapped listening, so only Maya's own rules end the session. */
    private static final int SESSION_MIN_MS = (int) TapToTalk.MAX_SESSION_MS + 10_000;

    /**
     * The one place that chooses how a tapped microphone listens: one segmented session (Android 13+), unless this
     * recognizer is known to read Maya's own recording, or the session failed on two taps with this version of it.
     */
    static boolean sessionFor(Context c) {
        return android.os.Build.VERSION.SDK_INT >= 33 && !(knownToReadPipe(c) && ownAudio(c))
                && ownPrefs(c).getInt("session " + recognizerId(c), 0) < 2;
    }

    /** Not known of any recognizer yet: to be switched on for one that is measured to read the pipe. */
    private static boolean knownToReadPipe(Context c) {
        return false;
    }

    static void sessionFailed(Context c) {
        String key = "session " + recognizerId(c);
        ownPrefs(c).edit().putInt(key, ownPrefs(c).getInt(key, 0) + 1).apply();
    }

    static void sessionWorked(Context c) {
        ownPrefs(c).edit().remove("session " + recognizerId(c)).apply();
    }

    /** The on-device recogniser's failures in a row since Maya started; after two, it's left alone till the next. */
    private static int fedFailures;

    /**
     * The first choice (Android 13+): the on-device recogniser, hearing Maya's own recording in one segmented session.
     * Only where it is there and has every language of this listening.
     */
    static boolean fedSessionFor(Context c, String lang, java.util.List<String> langs) {
        return fedFailures < 2 && OnDeviceSpeech.usable(c, lang, langs);
    }

    static void fedWorked() {
        fedFailures = 0;
    }

    /** Tap to talk on the on-device recogniser with Maya's recording. existing (the default service's) isn't used. */
    static StartResult startFedSession(Context c, SpeechRecognizer existing, String lang, ArrayList<String> langs,
                                       final TapListener tap) {
        destroyExisting(existing);
        return released(startRun(c, lang, langs, tap, false, true, null, true, true));
    }

    @android.annotation.TargetApi(33)
    private static void askFedSession(Intent i) {
        i.putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE);
    }

    @android.annotation.TargetApi(33)
    private static void askOneSession(Intent i) {
        i.putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, SESSION_MIN_MS);
    }

    // ------------------------------------------------------------------ the mic by hand: may words be missing?

    private static final SpeechDoubt phoneDoubt = new SpeechDoubt();
    /** Ends a mic-by-hand session that didn't answer a stop; null without one. */
    private static SessionWait phoneSessionWait;
    private static boolean phoneWaiting;

    /**
     * Plain-Java finish timer for {@code Voice}'s own segmented sessions: waits up to
     * {@link TapToTalk#FINISHING_TIMEOUT_MS}, then allows one {@link TapToTalk#FINISHING_EXTRA_MS}
     * extension when a plain session still has open speech. Never extends twice, never outlives the
     * listening, and Stop, a call, or locking the phone end it at once.
     */
    static final class SessionWait {
        interface Hooks {
            Object postDelayed(Runnable r, long delayMs);
            void cancel(Object handle);
            boolean canExtend();
            boolean blocked();
            void watchLock(Runnable onLocked);
            void unwatchLock();
            void finishNow(boolean interruptedByEnv);
        }

        private final Hooks hooks;
        private boolean armed, extended, closed;
        private Object timer, pollTimer;

        SessionWait(Hooks hooks) {
            this.hooks = hooks;
        }

        boolean isArmed() {
            return armed && !closed;
        }

        boolean isExtended() {
            return extended && !closed;
        }

        /** First finish request starts the 6 s wait; a second one during the wait ends it at once. */
        void finish(boolean immediate) {
            if (closed) return;
            if (immediate || armed) {
                endNow(false);
                return;
            }
            armed = true;
            schedule(TapToTalk.FINISHING_TIMEOUT_MS);
        }

        /** Stop / cancel / session already ended: drop all timers and watchers without running finishNow. */
        void close() {
            if (closed) return;
            closed = true;
            cancelTimers();
        }

        private void schedule(long waitMs) {
            cancelTimers();
            timer = hooks.postDelayed(this::onTimeout, waitMs);
            if (extended) startEnvWatch();
        }

        private void onTimeout() {
            timer = null;
            if (closed) return;
            if (!extended) {
                if (hooks.blocked()) {
                    endNow(true);
                    return;
                }
                if (hooks.canExtend()) {
                    extended = true;
                    schedule(TapToTalk.FINISHING_EXTRA_MS);
                    return;
                }
            }
            endNow(false);
        }

        private void startEnvWatch() {
            hooks.watchLock(() -> {
                if (!closed) endNow(true);
            });
            schedulePoll();
        }

        private void schedulePoll() {
            if (closed) return;
            pollTimer = hooks.postDelayed(() -> {
                pollTimer = null;
                if (closed) return;
                if (hooks.blocked()) {
                    endNow(true);
                    return;
                }
                schedulePoll();
            }, 150L);
        }

        private void endNow(boolean interruptedByEnv) {
            if (closed) return;
            closed = true;
            cancelTimers();
            hooks.finishNow(interruptedByEnv);
        }

        private void cancelTimers() {
            if (timer != null) {
                hooks.cancel(timer);
                timer = null;
            }
            if (pollTimer != null) {
                hooks.cancel(pollTimer);
                pollTimer = null;
            }
            hooks.unwatchLock();
        }
    }

    private static void closePhoneSessionWait() {
        if (phoneSessionWait != null) {
            phoneSessionWait.close();
            phoneSessionWait = null;
        }
    }

    private static boolean phoneCallOrLocked(Context app) {
        if (app == null) return false;
        try {
            android.app.KeyguardManager km = app.getSystemService(android.app.KeyguardManager.class);
            if (km != null && km.isKeyguardLocked()) return true;
        } catch (Exception ignored) {
        }
        try {
            android.media.AudioManager am = (android.media.AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am != null && TapToTalk.isCallAudioMode(am.getMode())) return true;
        } catch (Exception ignored) {
        }
        return false;
    }

    /** A new tapped listening: nothing doubted yet. */
    static void newListening() {
        phoneDoubt.reset();
    }

    static void resumedListening() {
        phoneDoubt.resumed();
    }

    /** Why the words of this listening may be incomplete; null: no reason. */
    static String doubt() {
        return phoneDoubt.decide();
    }

    /** How the mic by hand listened and whether it doubts, for the log. */
    static String micSummary() {
        return phoneDoubt.summary();
    }

    static int doubtMessage(String words) {
        return words == null || words.trim().isEmpty() ? R.string.maya_voice_missed_all : R.string.maya_voice_missed_some;
    }

    /** The phone's recognizer was started and isn't ready to hear yet. */
    static boolean notReady() {
        return phoneWaiting;
    }

    /** A run that didn't start leaves no recording of Maya's open. */
    private static StartResult released(StartResult r) {
        if (!r.started()) releaseTapAudio();
        return r;
    }

    /** The phone recognizer's last error in a mic-by-hand run, for the log. */
    static int lastError;

    private static void destroyExisting(SpeechRecognizer r) {
        if (r == null) return;
        try {
            r.destroy();
        } catch (Exception ignored) {
        }
    }

    /**
     * One turn of live voice (LiveTalk): the same run, in the languages from Settings, ending at the recognizer's own
     * pause (a short yes needn't wait). Ended with {@link #finishTapToTalk} or {@link #cancelTapToTalk}.
     */
    static StartResult listenLive(Context c, TapListener tap) {
        return startRun(c, Prefs.voiceLang(c), new ArrayList<>(java.util.Arrays.asList(Prefs.voiceLangs(c).split(","))),
                tap, true, false, null, false, false, true);
    }

    /** onDevice: with the recogniser that works on the phone itself (only where {@link #onDevice} says there is one). */
    static StartResult listenLive(Context c, TapListener tap, boolean onDevice) {
        return startRun(c, Prefs.voiceLang(c), new ArrayList<>(java.util.Arrays.asList(Prefs.voiceLangs(c).split(","))), tap, true, onDevice, null, false);
    }

    /** Live voice on Android 13+: one long segmented session that stays open over pauses (falls back if unsupported). */
    static StartResult listenLiveSegmented(Context c, TapListener tap) {
        return startRun(c, Prefs.voiceLang(c), new ArrayList<>(java.util.Arrays.asList(Prefs.voiceLangs(c).split(","))), tap, true, false, null, true);
    }

    static boolean liveFedSessionFor(Context c) {
        return fedSessionFor(c, Prefs.voiceLang(c), java.util.Arrays.asList(Prefs.voiceLangs(c).split(",")));
    }

    static boolean livePipeFor(Context c) {
        return ownAudio(c);
    }

    static StartResult listenLiveFed(Context c, TapListener tap) {
        return startRun(c, Prefs.voiceLang(c), new ArrayList<>(java.util.Arrays.asList(Prefs.voiceLangs(c).split(","))),
                tap, true, true, null, true, true);
    }

    static boolean onDevice(Context c) {
        return android.os.Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(c);
    }

    private static StartResult startRun(Context c, String lang, ArrayList<String> langs, final TapListener tap, boolean live,
                                        boolean onDevice, SpeechRecognizer existing, final boolean segmented) {
        return startRun(c, lang, langs, tap, live, onDevice, existing, segmented, false);
    }

    private static StartResult startRun(Context c, String lang, ArrayList<String> langs, final TapListener tap, boolean live,
                                        boolean onDevice, SpeechRecognizer existing, final boolean segmented,
                                        final boolean fed) {
        return startRun(c, lang, langs, tap, live, onDevice, existing, segmented, fed, false);
    }

    private static StartResult startRun(Context c, String lang, ArrayList<String> langs, final TapListener tap, boolean live,
                                        boolean onDevice, SpeechRecognizer existing, final boolean segmented,
                                        final boolean fed, boolean bridgeLive) {
        if (c == null || tap == null) {
            destroyExisting(existing);
            return new StartResult(null, StartStatus.ERROR, "no context");
        }
        if (!live && CodexLive.on()) {
            destroyExisting(existing);
            return new StartResult(null, StartStatus.LIVE_VOICE_BUSY, "live voice active");
        }
        if (!micAllowed(c)) {
            destroyExisting(existing);
            return new StartResult(null, StartStatus.MIC_DENIED, "no permission");
        }
        if (!onDevice && !SpeechRecognizer.isRecognitionAvailable(c)) {
            destroyExisting(existing);
            return new StartResult(null, StartStatus.NO_SERVICE, "not available");
        }
        boolean own = fed || !segmented && (!live || bridgeLive) && ownAudio(c);
        if (live && !own) releaseLiveAudio();
        boolean reuse = live && existing == null && liveIdle && recognizer != null;
        if (reuse) {
            liveIdle = false; // same SpeechRecognizer, new run/listener below
        } else {
            stopListening(live && own);
        }
        silenceOutputs();
        final Context app = c.getApplicationContext();
        final Object run = new Object();
        final long startedAt = android.os.SystemClock.uptimeMillis();
        tapGate.start(run);
        phoneRun = run;
        final Listener bridge = new Listener() {
            @Override public void onPartial(String text) {}
            @Override public void onFinal(String text) {}
            @Override
            public void onEnd(String message) {
                tap.onCancelled();
                screenHold();
            }
        };
        current = bridge;
        liveRun = live;
        screenHold();
        SpeechPause.listen(app);
        if (existing != null) {
            recognizer = existing;
            liveIdle = false;
        } else if (!reuse) {
            try {
                recognizer = onDevice && onDevice(app) ? SpeechRecognizer.createOnDeviceSpeechRecognizer(app)
                        : SpeechRecognizer.createSpeechRecognizer(app);
                liveIdle = false;
            } catch (Exception e) {
                finish();
                screenHold();
                return new StartResult(null, classifyStartException(e), e.getMessage());
            }
        }
        if (recognizer == null) {
            finish();
            screenHold();
            return new StartResult(null, StartStatus.ERROR, "null recognizer");
        }
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onReadyForSpeech(Bundle b) {
                if (!tapGate.acceptsListeningCallback(run)) return;
                if (own) tapReadyAt = android.os.SystemClock.uptimeMillis();
                tap.onReady();
            }

            @Override
            public void onPartialResults(Bundle b) {
                if (live ? !tapGate.acceptsTerminalCallback(run) : !tapGate.acceptsListeningCallback(run)) return;
                String t = best(b);
                if (own && t != null && !t.trim().isEmpty()) tapWords = true;
                if (t != null) tap.onPartial(t);
            }

            @Override
            public void onResults(Bundle b) {
                if (!tapGate.acceptsTerminalCallback(run)) return;
                String t = best(b);
                if (!live) markTapAudio(false);
                finish(live);
                screenHold();
                tap.onFinal(t == null ? "" : t.trim());
            }

            @Override
            public void onError(int error) {
                if (!tapGate.acceptsTerminalCallback(run)) return;
                if (fed && !live && !tapWords && (tapReadyAt == 0
                        || android.os.SystemClock.uptimeMillis() - startedAt < SpeechDoubt.SESSION_QUICK_MS)) {
                    fedTapFailed(tap);
                    return;
                }
                if (!live) markTapAudio(false);
                finish(live);
                screenHold();
                tap.onError(error);
            }

            @Override
            public void onRmsChanged(float rms) {
                if (live ? !tapGate.acceptsTerminalCallback(run) : !tapGate.acceptsListeningCallback(run)) return;
                if (own && tapCap != null) return; // (Maya's own recording gives the loudness)
                tap.onLevel(Math.max(0f, Math.min(1f, (rms + 2f) / 12f)));
                if (!live) tap.onRms(rms);
            }

            @Override
            public void onBeginningOfSpeech() {
                if ((!live || tapCap == null) && tapGate.acceptsTerminalCallback(run)) tap.onSpeech(true);
            }
            @Override public void onBufferReceived(byte[] buf) {}
            @Override
            public void onEndOfSpeech() {
                if ((!live || tapCap == null) && tapGate.acceptsTerminalCallback(run)) tap.onSpeech(false);
                if (segmented) return; // the session stays open over pauses
                if (!tapGate.onEndOfSpeech(run)) return;
                if (!live) markTapAudio(true);
                tap.onEndOfSpeech();
            }
            @Override
            public void onSegmentResults(Bundle b) {
                if (!tapGate.acceptsTerminalCallback(run)) return;
                String t = best(b);
                if (fed && t != null && !t.trim().isEmpty()) {
                    tapWords = true;
                    fedWorked();
                }
                tap.onSegment(t == null ? "" : t.trim());
            }
            @Override
            public void onEndOfSegmentedSession() {
                if (!tapGate.acceptsTerminalCallback(run)) return;
                if (fed) markTapAudio(false);
                finish(live);
                screenHold();
                tap.onEndSegmented();
            }
            @Override public void onEvent(int type, Bundle b) {}
        });
        try {
            android.content.Intent intent = SpeechHints.withHints(buildSpeechIntent(lang, langs, !live && !segmented), c);
            if (live && segmented && !fed && android.os.Build.VERSION.SDK_INT >= 33) {
                intent.putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION,
                        RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS);
                intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1_000);
            }
            boolean session = !live && segmented && android.os.Build.VERSION.SDK_INT >= 33;
            if (session && !fed) askOneSession(intent);
            if (fed) {
                feedTap(app, intent, run, tap, true, live);
                if (tapCap == null || tapIn == null) { // (no recording: the default service instead)
                    finish();
                    screenHold();
                    return new StartResult(null, StartStatus.ERROR, "no recording");
                }
                askFedSession(intent);
            }
            // Maya's own recording, as for the mic by hand: the next run starts with no beep and no gap
            if (!segmented && own) feedTap(app, intent, run, tap, false, live);
            recognizer.startListening(intent);
            tapSessionRun = fed ? run : null;
            StartResult started = new StartResult(run, StartStatus.STARTED, "");
            if (fed) started.way = SpeechDoubt.FED_SESSION;
            else if (session) started.way = SpeechDoubt.SESSION;
            else if (tapCap != null && tapIn != null) started.way = SpeechDoubt.FED;
            return started;
        } catch (Exception e) {
            finish();
            screenHold();
            return new StartResult(null, classifyStartException(e), e.getMessage());
        }
    }

    /** Backwards-compatible wrapper returning the run token or null. Main thread. */
    static Object startTapToTalk(Context c, String lang, ArrayList<String> langs, final TapListener tap) {
        StartResult res = startTapToTalkDetailed(c, lang, langs, tap);
        return res.started() ? res.token : null;
    }

    /** Tap-to-talk's one recording across a session's recognizer runs (Android 13+), and where the next run starts. */
    private static MicServer.Capture tapCap;
    private static Object tapSessionRun;
    private static android.os.ParcelFileDescriptor tapIn;
    private static TapListener tapEars;
    private static int tapFrom;
    private static long tapReadyAt;
    private static boolean tapWords, tapMarked;
    private static boolean liveCapture;
    private static boolean liveCaptureCut;
    private static int tapCaptureId;
    private static LiveSession.FeedCursor feedCursor;
    private static FedPipe fedPipe;
    private static boolean liveTailDelivered;
    private static java.util.concurrent.atomic.AtomicLong liveSpeechAt;

    /** What Maya's own recording heard in the fed session now running: speech or not. */
    private static EndOfSpeech fedEars;

    private static void feedTap(final Context app, Intent intent, final Object run, final TapListener tap,
                                final boolean session, final boolean live) {
        closeTapIn();
        tapEars = tap;
        tapWords = tapMarked = false;
        tapReadyAt = 0;
        if (tapCap == null || !tapCap.recording && !(live && liveCaptureCut)) {
            if (tapCap != null) tapCap.end();
            tapFrom = 0;
            liveCapture = live;
            feedCursor = new LiveSession.FeedCursor();
            fedEars = new EndOfSpeech(0, android.os.SystemClock.elapsedRealtime());
            EndOfSpeech activity = fedEars;
            java.util.concurrent.atomic.AtomicLong speechAt = new java.util.concurrent.atomic.AtomicLong();
            liveSpeechAt = live ? speechAt : null;
            final int captureId = ++tapCaptureId;
            // VOICE_RECOGNITION is the same source as tap-to-talk. LiveTalk closes it before TTS and waits
            // for the echo gap before reopening; there is no simultaneous speaker output to cancel.
            tapCap = MicServer.capture(app, v -> {
                long at = android.os.SystemClock.elapsedRealtime();
                boolean speech = live && activity.hears(v, at);
                if (speech) speechAt.set(at);
                ends.post(() -> {
                    if (captureId != tapCaptureId) return;
                    if (speech) LiveTalk.capturedSpeech(at);
                    if (!live) activity.hears(v, at);
                    if (tapEars != null && tapGate.acceptsListeningCallback(phoneRun)) tapEars.onLevel(v);
                });
            });
        }
        final MicServer.Capture k = tapCap;
        if (k == null) return; // (the recognizer opens the microphone itself)
        try {
            android.os.ParcelFileDescriptor[] p = android.os.ParcelFileDescriptor.createPipe();
            tapIn = p[0];
            try {
                android.system.Os.fcntlInt(p[1].getFileDescriptor(), 1031 /* F_SETPIPE_SZ */, 4096);
            } catch (Exception ignored) {
            }
            if (live || session) {
                try {
                    android.system.Os.fcntlInt(p[1].getFileDescriptor(), android.system.OsConstants.F_SETFL,
                            android.system.OsConstants.O_NONBLOCK);
                } catch (android.system.ErrnoException e) {
                    p[1].close();
                    throw e;
                }
                FedPipe pump = new FedPipe(k, feedCursor, p[1]);
                fedPipe = pump;
                new Thread(pump, "tap-pump").start();
            } else {
                final java.io.OutputStream out = new android.os.ParcelFileDescriptor.AutoCloseOutputStream(p[1]);
                final int from = tapFrom;
                new Thread(() -> MicServer.pump(k, out, from, true), "tap-pump").start();
            }
        } catch (java.io.IOException | android.system.ErrnoException e) {
            clearTapAudio();
            return;
        }
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, tapIn)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1);
        if (session) watchFedTap(run, tap, k, live);
        else watchTapPipe(app, run, tap, k);
    }

    /** One writer at a time. The read end stays open in Maya so any unread PCM can be recovered on close. */
    private static final class FedPipe implements Runnable {
        private final MicServer.Capture capture;
        private final LiveSession.FeedCursor cursor;
        private final android.os.ParcelFileDescriptor writer;
        private boolean closed;
        private int endChunk = Integer.MAX_VALUE;

        FedPipe(MicServer.Capture capture, LiveSession.FeedCursor cursor, android.os.ParcelFileDescriptor writer) {
            this.capture = capture;
            this.cursor = cursor;
            this.writer = writer;
        }

        @Override public void run() {
            synchronized (capture.chunks) {
                try {
                    while (!closed && capture.on) {
                        if (cursor.chunk >= endChunk) break;
                        if (cursor.chunk >= capture.chunks.size()) {
                            if (!capture.recording) break;
                            capture.chunks.wait(100);
                            continue;
                        }
                        byte[] chunk = capture.chunks.get(cursor.chunk);
                        try {
                            int n = android.system.Os.write(writer.getFileDescriptor(), chunk,
                                    cursor.offset, chunk.length - cursor.offset);
                            cursor.written(capture.chunks, n);
                            capture.writing = 0;
                        } catch (android.system.ErrnoException e) {
                            if (e.errno != android.system.OsConstants.EAGAIN) break;
                            if (capture.writing == 0) capture.writing = android.os.SystemClock.uptimeMillis();
                            capture.chunks.wait(20);
                        }
                    }
                } catch (java.io.IOException | InterruptedException ignored) {
                } finally {
                    close();
                }
            }
        }

        /** Send EOF at the current boundary without closing the microphone. */
        void seal() {
            synchronized (capture.chunks) {
                endChunk = capture.chunks.size();
                capture.chunks.notifyAll();
            }
        }

        private void close() {
            if (closed) return;
            closed = true;
            capture.writing = 0;
            try {
                writer.close();
            } catch (java.io.IOException ignored) {
            }
            capture.chunks.notifyAll();
        }

        boolean detach(android.os.ParcelFileDescriptor reader, boolean keep) {
            synchronized (capture.chunks) {
                close();
                // With the only writer closed, draining cannot wait for new audio.
                try (java.io.InputStream in = new android.os.ParcelFileDescriptor.AutoCloseInputStream(reader)) {
                    if (!keep) return false;
                    byte[] tail = new byte[4096];
                    int bytes;
                    while ((bytes = in.read(tail)) > 0) cursor.unread(capture.chunks, bytes);
                    return cursor.chunk >= endChunk;
                } catch (java.io.IOException ignored) {
                    return false;
                }
            }
        }
    }

    /** The on-device session that never gets ready, or doesn't read the pipe: over to the default service. */
    private static void watchFedTap(final Object run, final TapListener tap, final MicServer.Capture k, boolean live) {
        final long startedAt = android.os.SystemClock.uptimeMillis();
        ends.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (phoneRun != run || tapCap != k || !k.recording || tapWords) return;
                long sinceWrite = k.writing == 0 ? 0 : android.os.SystemClock.uptimeMillis() - k.writing;
                if (live ? sinceWrite > 2_500 : unread(k, tapReadyAt, startedAt)) {
                    fedTapFailed(tap);
                    return;
                }
                ends.postDelayed(this, 100);
            }
        }, 100);
    }

    private static boolean unread(MicServer.Capture k, long readyAt, long startedAt) {
        long w = k.writing, now = android.os.SystemClock.uptimeMillis();
        if (readyAt == 0) return now - startedAt > SpeechDoubt.SESSION_QUICK_MS;
        return w != 0 && now - Math.max(w, readyAt) > 1000;
    }

    private static void fedTapFailed(TapListener tap) {
        fedFailures++;
        boolean spoke = fedEars != null && fedEars.spoke();
        if (!liveCapture) releaseTapAudio();
        finish(); // live voice can attach the default service to the same recording if it reads the pipe
        screenHold();
        tap.onFedFailed(spoke);
    }

    /**
     * A recognizer that opens its own microphone leaves the pipe unread: the run ends as a passing error and the
     * next ones use its microphone. Sooner than watchPipe's, before the two-recorders rule ends the session.
     */
    private static void watchTapPipe(final Context app, final Object run, final TapListener tap,
                                     final MicServer.Capture k) {
        ends.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (phoneRun != run || tapCap != k || !k.recording) return;
                long w = k.writing, now = android.os.SystemClock.uptimeMillis();
                if (w != 0 && tapReadyAt != 0 && now - Math.max(w, tapReadyAt) > 1000) {
                    ownPrefs(app).edit().putInt(recognizerId(app), 2).apply();
                    clearTapAudio();
                    finish();
                    screenHold();
                    tap.onError(SpeechRecognizer.ERROR_CLIENT);
                    return;
                }
                ends.postDelayed(this, 100);
            }
        }, 100);
    }

    /** Where the next run starts in the recording: after what this one has heard, so nothing is lost or heard twice. */
    private static void markTapAudio(boolean endOfSpeech) {
        MicServer.Capture k = tapCap;
        if (k == null || tapMarked || fedPipe != null) return;
        tapMarked = endOfSpeech;
        int size;
        synchronized (k.chunks) {
            size = k.chunks.size();
        }
        // (no word yet: the last second again, in case one had just begun)
        tapFrom = endOfSpeech || tapWords ? size : Math.max(tapFrom, size - 25);
    }

    private static void closeTapIn() {
        if (tapIn == null) return;
        if (fedPipe != null) {
            liveTailDelivered = fedPipe.detach(tapIn, tapCap != null && tapCap.on);
            fedPipe = null;
        } else {
            try {
                tapIn.close();
            } catch (java.io.IOException ignored) {
            }
        }
        tapIn = null;
    }

    /** The tap-to-talk session is over: the microphone is let go. */
    static void releaseTapAudio() {
        if (!liveCapture) clearTapAudio();
    }

    private static void clearTapAudio() {
        if (tapCap != null) tapCap.end();
        tapCap = null;
        tapEars = null;
        tapFrom = 0;
        liveCapture = false;
        liveCaptureCut = false;
        liveSpeechAt = null;
        liveTailDelivered = false;
        tapCaptureId++;
        closeTapIn();
    }

    static void releaseLiveAudio() {
        if (liveCapture) clearTapAudio();
    }

    static boolean liveRecording() {
        return liveCapture && tapCap != null && tapCap.recording;
    }

    static boolean liveAudioWaiting() {
        return liveCapture && tapCap != null && tapCap.on;
    }

    static boolean liveTailDelivered() {
        return liveTailDelivered;
    }

    static long liveSpeechAt() {
        return liveSpeechAt == null ? 0 : liveSpeechAt.get();
    }

    static void stopLiveCapture() {
        if (liveAudioWaiting()) {
            liveCaptureCut = true;
            tapCap.stop();
        }
    }

    /** Stops the specified tap-to-talk recognizer run gracefully so it can deliver its final result. Main thread. */
    static void finishTapToTalk(Object run) {
        if (run != null && phoneRun == run && recognizer != null && tapGate.onFinishRequested(run)) {
            if (liveRun && fedPipe != null) {
                fedPipe.seal();
                if (tapSessionRun != run) ends.postDelayed(() -> {
                    if (phoneRun == run && recognizer != null) recognizer.stopListening();
                }, 750);
                return;
            }
            if (tapCap != null && tapCap.recording) { // its stream ends once all of it is in; then the result comes
                tapCap.stop();
                if (tapSessionRun == run) return; // (the pipe closes after its last bytes, and the session ends)
                ends.postDelayed(() -> {
                    if (phoneRun == run && recognizer != null) recognizer.stopListening();
                }, 2000);
                return;
            }
            try {
                recognizer.stopListening();
            } catch (Exception ignored) {
            }
        }
    }

    /** Cancels the specified tap-to-talk recognizer run immediately and releases the mic. Main thread. */
    static void cancelTapToTalk(Object run) {
        if (tapGate.close(run)) {
            phoneRun = null;
            if (recognizer != null) {
                try {
                    recognizer.cancel();
                } catch (Exception ignored) {
                }
            }
            finish();
            screenHold();
        }
    }

    /** Which recognizer run is the current one (an abandoned one's callbacks are dropped). */
    private static Object phoneRun;

    /**
     * The phone's recognizer. own: it hears Maya's recording, from the tap (Android 13+), through a small pipe; if
     * it doesn't read it (it opened its own microphone instead), it's started again on its own microphone.
     */
    private static void startPhone(final Context c, final Listener l, final String lang, boolean own) {
        startPhone(c, l, lang, own, 0);
    }

    /** failures: how often a session just failed for this listening; after two, it's today's runs. */
    private static void startPhone(final Context c, final Listener l, final String lang, boolean own,
                                   final int failures) {
        startPhone(c, l, lang, own, failures, false);
    }

    /** noFed: the on-device session just failed for this listening. */
    private static void startPhone(final Context c, final Listener l, final String lang, boolean own,
                                   final int failures, final boolean noFed) {
        final Object run = new Object();
        // the mic by hand: the words heard stand when the recognizer ends with no result (fed Maya's audio, its final
        // result comes empty). Hands-free (a card's answer, talk, a note), a rejected guess answers nothing, as before
        final boolean keepHeard = held || KeepHearing.current != null;
        // a tapped microphone: one session over the pauses, where it works
        final ArrayList<String> langs = new ArrayList<>(java.util.Arrays.asList(Prefs.voiceLangs(c).split(",")));
        boolean wantFed = keepHeard && !noFed && fedSessionFor(c, lang, langs);
        final boolean oneSession = keepHeard && failures < 2 && sessionFor(c);
        if (wantFed) own = true;
        else if (oneSession) own = false;
        else if (failures > 0) own = ownAudio(c);
        phoneRun = run;
        closePhoneSessionWait();
        final String[] segments = {""};
        final ShownWords shown = new ShownWords();
        final boolean[] speech = {false};
        final long startedAt = android.os.SystemClock.uptimeMillis();
        // Recording starts now, in Maya; the recognizer gets it all once it's up (no first words lost)
        if (own) {
            fedEars = new EndOfSpeech(0, startedAt);
            phoneCap = MicServer.capture(c.getApplicationContext(), v -> ends.post(() -> {
                if (current == l && fedEars != null) fedEars.hears(v, android.os.SystemClock.uptimeMillis());
                if (current == l) l.onLevel(v);
            }));
            if (phoneCap != null) {
                try {
                    android.os.ParcelFileDescriptor[] p = android.os.ParcelFileDescriptor.createPipe();
                    phoneIn = p[0];
                    try { // small: one that doesn't read it is found out quickly (the audio waits in the capture meanwhile)
                        android.system.Os.fcntlInt(p[1].getFileDescriptor(), 1031 /* F_SETPIPE_SZ */, 4096);
                    } catch (Exception ignored) {
                    }
                    final MicServer.Capture k = phoneCap;
                    final java.io.OutputStream out = new android.os.ParcelFileDescriptor.AutoCloseOutputStream(p[1]);
                    final boolean fedPump = wantFed;
                    new Thread(() -> {
                        MicServer.pump(k, out, 0, !fedPump);
                        if (fedPump) return; // (the pipe is closed: the session ends by itself)
                        final long in = android.os.SystemClock.uptimeMillis();
                        ends.post(new Runnable() { // all of it in (after Pause or Send): once its words settle, it finishes
                            @Override
                            public void run() {
                                if (current != l || phoneCap != k || k.recording || recognizer == null) return;
                                long now = android.os.SystemClock.uptimeMillis();
                                if (now - phonePartialAt < 400 && now - in < 2000) {
                                    ends.postDelayed(this, 100);
                                    return;
                                }
                                recognizer.stopListening();
                            }
                        });
                    }, "phone-pump").start();
                    if (!wantFed) watchPipe(c, l, lang, run, k);
                } catch (java.io.IOException e) {
                    phoneCap.end();
                    phoneCap = null;
                }
            }
        }
        final boolean fed = wantFed && phoneCap != null && phoneIn != null;
        final boolean session = fed || oneSession;
        phoneFed = fed;
        try {
            phonePartial = "";
            phoneWaiting = phoneCap == null;
            l.onStatus(phoneCap != null ? null : c.getString(R.string.maya_voice_one_moment));
            phoneDoubt.run(fed ? SpeechDoubt.FED_SESSION : session ? SpeechDoubt.SESSION
                    : phoneCap != null ? SpeechDoubt.FED : SpeechDoubt.RUNS);
            recognizer = fed && android.os.Build.VERSION.SDK_INT >= 33
                    ? SpeechRecognizer.createOnDeviceSpeechRecognizer(c.getApplicationContext())
                    : SpeechRecognizer.createSpeechRecognizer(c.getApplicationContext());
            recognizer.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onPartialResults(Bundle b) {
                    if (phoneRun != run) return; // (abandoned: started again on its own microphone)
                    String t = best(b);
                    if (t != null && !t.trim().isEmpty() && current == l) {
                        t = shown.partial(t);
                        if (shown.lost()) phoneDoubt.disappeared();
                        else phoneDoubt.reappeared();
                        if (!t.equals(phonePartial)) phonePartialAt = android.os.SystemClock.uptimeMillis();
                        phonePartial = t;
                        phoneDoubt.partial(t);
                    }
                    if (t != null && current == l) l.onPartial(MicRules.join(segments[0], t));
                }

                @Override
                public void onSegmentResults(Bundle b) {
                    if (phoneRun != run) return;
                    String t = best(b);
                    if (t != null && !t.trim().isEmpty()) {
                        if (fed) fedWorked();
                        else sessionWorked(c);
                    }
                    t = shown.result(t);
                    if (shown.lost()) phoneDoubt.disappeared();
                    else phoneDoubt.reappeared();
                    phoneDoubt.result(t, android.os.SystemClock.uptimeMillis());
                    phonePartial = shown.open(); // (a newer part still open)
                    if (t.trim().isEmpty()) return;
                    segments[0] = MicRules.join(segments[0], t.trim());
                    if (current == l) l.onPartial(MicRules.join(segments[0], phonePartial));
                }

                @Override
                public void onEndOfSegmentedSession() {
                    if (phoneRun != run) return;
                    phoneDoubt.closed();
                    String all = MicRules.join(segments[0], phonePartial);
                    finish();
                    if (!all.trim().isEmpty()) l.onFinal(all.trim());
                    else l.onEnd(c.getString(R.string.voice_didnt_catch));
                }

                @Override
                public void onResults(Bundle b) {
                    if (phoneRun != run) return; // (abandoned: started again on its own microphone)
                    String raw = best(b);
                    String t = raw;
                    if ((t == null || t.trim().isEmpty()) && keepHeard && !phonePartial.trim().isEmpty()) t = phonePartial;
                    else if (t != null && !t.trim().isEmpty()) {
                        t = shown.finalResult(t);
                        if (shown.lost()) phoneDoubt.disappeared();
                        else phoneDoubt.reappeared();
                    }
                    if (session) phoneDoubt.way(SpeechDoubt.RUNS); // (the service ignored the request)
                    phoneDoubt.result(raw, android.os.SystemClock.uptimeMillis());
                    t = MicRules.join(segments[0], t == null ? "" : t);
                    finish();
                    if (t != null && !t.trim().isEmpty()) l.onFinal(t.trim());
                    else l.onEnd(c.getString(R.string.voice_didnt_catch));
                }

                @Override
                public void onError(int error) {
                    if (phoneRun != run) return; // (abandoned: started again on its own microphone)
                    lastError = error;
                    String said = MicRules.join(segments[0], phonePartial);
                    if (fed && said.trim().isEmpty() && (phoneReadyAt == 0
                            || android.os.SystemClock.uptimeMillis() - startedAt < SpeechDoubt.SESSION_QUICK_MS)) {
                        fedPhoneFailed(c, l, lang, failures);
                        return;
                    }
                    if (session && !fed && !speech[0] && said.trim().isEmpty() && !SpeechDoubt.sessionExcuses(error)
                            && android.os.SystemClock.uptimeMillis() - startedAt < SpeechDoubt.SESSION_QUICK_MS) {
                        if (failures + 1 >= 2) sessionFailed(c);
                        retryPhone(c, l, lang, run, failures + 1);
                        return;
                    }
                    phoneDoubt.failed(error != SpeechRecognizer.ERROR_NO_MATCH
                            && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT);
                    finish();
                    if (session && !said.trim().isEmpty()) {
                        l.onFinal(said.trim()); // (parts already heard stand, whatever ended the session)
                        return;
                    }
                    if (keepHeard && !said.trim().isEmpty()
                            && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                        l.onFinal(said.trim()); // (heard, then "no match" at the end of Maya's audio: the words stand)
                        return;
                    }
                    l.onEnd(error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                            ? c.getString(R.string.voice_didnt_catch) : error == SpeechRecognizer.ERROR_CLIENT ? null
                            : c.getString(R.string.voice_error, error));
                }

                @Override
                public void onReadyForSpeech(Bundle b) {
                    if (phoneRun != run) return; // (abandoned: started again on its own microphone)
                    phoneReadyAt = android.os.SystemClock.uptimeMillis();
                    phoneDoubt.ready(phoneReadyAt);
                    phoneWaiting = false;
                    if (current == l) l.onStatus(null);
                }

                @Override
                public void onRmsChanged(float rms) { // raw dB (varies by recogniser); 0..1 clamp is for the waves only
                    if (phoneRun != run) return; // (abandoned: started again on its own microphone)
                    if (current == l && phoneCap == null) {
                        float level = Math.max(0f, Math.min(1f, (rms + 2f) / 12f));
                        if (phoneSessionWait == null || !phoneSessionWait.isArmed()) {
                            phoneDoubt.level(rms, android.os.SystemClock.uptimeMillis());
                        }
                        l.onLevel(level);
                    }
                }

                @Override
                public void onBeginningOfSpeech() {
                    if (phoneRun != run) return;
                    speech[0] = true;
                    phoneDoubt.began(android.os.SystemClock.uptimeMillis());
                }
                @Override public void onBufferReceived(byte[] buf) {}
                @Override
                public void onEndOfSpeech() {
                    if (phoneRun != run) return; // (abandoned: started again on its own microphone)
                    phoneDoubt.ended(android.os.SystemClock.uptimeMillis());
                    if (current == l && !session) l.onStatus(c.getString(R.string.voice_finishing));
                }
                @Override public void onEvent(int type, Bundle b) {}
            });
            Intent i = SpeechHints.withHints(buildSpeechIntent(lang, langs, false), c);
            if (phoneIn != null) {
                i.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, phoneIn)
                        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT)
                        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
                        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1);
            }
            phoneReadyAt = 0;
            if (session && android.os.Build.VERSION.SDK_INT >= 33) {
                if (fed) askFedSession(i);
                else askOneSession(i);
                final Context app = c.getApplicationContext();
                phoneSessionWait = new SessionWait(new SessionWait.Hooks() {
                    private android.content.BroadcastReceiver lockReceiver;

                    @Override
                    public Object postDelayed(Runnable r, long delayMs) {
                        ends.postDelayed(r, delayMs);
                        return r;
                    }

                    @Override
                    public void cancel(Object handle) {
                        if (handle instanceof Runnable) ends.removeCallbacks((Runnable) handle);
                    }

                    @Override
                    public boolean canExtend() {
                        return !fed && !interrupted && phoneDoubt.openSpeech();
                    }

                    @Override
                    public boolean blocked() {
                        return interrupted || phoneCallOrLocked(app);
                    }

                    @Override
                    public void watchLock(final Runnable onLocked) {
                        unwatchLock();
                        try {
                            lockReceiver = new android.content.BroadcastReceiver() {
                                @Override
                                public void onReceive(Context ctx, Intent intent) {
                                    if (intent != null && Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                                        onLocked.run();
                                    }
                                }
                            };
                            app.registerReceiver(lockReceiver, new android.content.IntentFilter(Intent.ACTION_SCREEN_OFF));
                        } catch (Exception ignored) {
                            lockReceiver = null;
                        }
                    }

                    @Override
                    public void unwatchLock() {
                        if (lockReceiver != null) {
                            try {
                                app.unregisterReceiver(lockReceiver);
                            } catch (Exception ignored) {
                            }
                            lockReceiver = null;
                        }
                    }

                    @Override
                    public void finishNow(boolean interruptedByEnv) { // (a stop it didn't answer: what was heard goes out, doubted)
                        if (phoneRun != run || current != l) return;
                        if (interruptedByEnv) interrupted = true;
                        phoneDoubt.failed(true);
                        String all = MicRules.join(segments[0], phonePartial);
                        finish();
                        if (!all.trim().isEmpty()) l.onFinal(all.trim());
                        else l.onEnd(c.getString(R.string.voice_didnt_catch));
                    }
                });
            }
            recognizer.startListening(i);
            if (fed) watchFedPhone(c, l, lang, run, phoneCap, failures);
        } catch (Exception e) { // nothing listens: Maya's own recording is let go too
            finish();
            screenHold();
            ends.post(() -> l.onEnd(c.getString(R.string.voice_error, SpeechRecognizer.ERROR_CLIENT)));
        }
    }

    private static long phoneReadyAt;
    /** The mic by hand now runs the on-device session. */
    private static boolean phoneFed;

    private static void watchFedPhone(final Context c, final Listener l, final String lang, final Object run,
                                      final MicServer.Capture k, final int failures) {
        final long startedAt = android.os.SystemClock.uptimeMillis();
        ends.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (phoneRun != run || current != l || phoneCap != k || !k.recording || !phonePartial.isEmpty()) return;
                if (unread(k, phoneReadyAt, startedAt)) {
                    fedPhoneFailed(c, l, lang, failures);
                    return;
                }
                ends.postDelayed(this, 100);
            }
        }, 100);
    }

    /** Over to the default service, once for this listening; speech it cannot get is a doubt. */
    private static void fedPhoneFailed(Context c, Listener l, String lang, int failures) {
        fedFailures++;
        if (fedEars != null && fedEars.spoke()) phoneDoubt.lost();
        phoneDoubt.failed(false);
        boolean stillListening = phoneCap != null && phoneCap.recording;
        phoneRun = null; // (its callbacks dropped)
        closePhoneSessionWait();
        if (recognizer != null) {
            recognizer.destroy();
            recognizer = null;
        }
        if (phoneCap != null) {
            phoneCap.end();
            phoneCap = null;
        }
        closePhoneIn();
        if (stillListening) {
            startPhone(c, l, lang, false, failures, true);
        } else { // (stopped meanwhile: nothing more to listen to)
            finish();
            l.onEnd(c.getString(R.string.voice_didnt_catch));
        }
    }

    /** A session that failed at once: a short wait, then again. A stop meanwhile ends the listening. */
    private static void retryPhone(final Context c, final Listener l, final String lang, final Object run,
                                   final int failures) {
        phoneDoubt.failed(false);
        if (recognizer != null) {
            recognizer.destroy();
            recognizer = null;
        }
        closePhoneSessionWait();
        phoneSessionWait = new SessionWait(new SessionWait.Hooks() {
            @Override public Object postDelayed(Runnable r, long delayMs) { ends.postDelayed(r, delayMs); return r; }
            @Override public void cancel(Object handle) { if (handle instanceof Runnable) ends.removeCallbacks((Runnable) handle); }
            @Override public boolean canExtend() { return false; }
            @Override public boolean blocked() { return false; }
            @Override public void watchLock(Runnable onLocked) {}
            @Override public void unwatchLock() {}
            @Override
            public void finishNow(boolean interruptedByEnv) {
                if (phoneRun != run || current != l) return;
                finish();
                l.onEnd(c.getString(R.string.voice_didnt_catch));
            }
        });
        ends.postDelayed(() -> {
            if (phoneRun == run && current == l) startPhone(c, l, lang, false, failures);
        }, 400);
    }

    /**
     * Does the recognizer read Maya's audio? Its pipe is tiny, so if nobody reads, Maya's write
     * waits. Over 2 s waiting, counted only once the recognizer says it's ready (a cold start is no proof), means it
     * opened its own microphone: this run goes on there at once; twice (two runs) and this recognizer always does.
     */
    private static void watchPipe(final Context c, final Listener l, final String lang, final Object run, final MicServer.Capture k) {
        ends.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (phoneRun != run || current != l || phoneCap != k || !k.on) return;
                long w = k.writing, now = android.os.SystemClock.uptimeMillis();
                if (w != 0 && phoneReadyAt != 0 && now - Math.max(w, phoneReadyAt) > 2000) {
                    notReading(c);
                    phoneRun = null; // (its callbacks dropped)
                    if (recognizer != null) {
                        recognizer.destroy();
                        recognizer = null;
                    }
                    k.end();
                    phoneCap = null;
                    closePhoneIn();
                    startPhone(c, l, lang, false);
                    return;
                }
                ends.postDelayed(this, 250);
            }
        }, 250);
    }

    /** The recognizer chosen in Android's settings, and its version: what a "doesn't read Maya's audio" is about. */
    private static String recognizerId(Context c) {
        String comp = android.provider.Settings.Secure.getString(c.getContentResolver(), "voice_recognition_service");
        if (comp == null || comp.isEmpty()) return "default";
        try {
            String pkg = android.content.ComponentName.unflattenFromString(comp).getPackageName();
            return comp + "@" + c.getPackageManager().getPackageInfo(pkg, 0).getLongVersionCode();
        } catch (Exception e) {
            return comp;
        }
    }

    private static android.content.SharedPreferences ownPrefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("voice_own_audio", Context.MODE_PRIVATE);
    }

    /** Maya's audio for the phone's recognizer: Android 13+, unless it was found twice not to read it. */
    private static boolean ownAudio(Context c) {
        return android.os.Build.VERSION.SDK_INT >= 33 && ownPrefs(c).getInt(recognizerId(c), 0) < 2;
    }

    private static void notReading(Context c) {
        String id = recognizerId(c);
        ownPrefs(c).edit().putInt(id, ownPrefs(c).getInt(id, 0) + 1).apply();
    }

    private static void closePhoneIn() {
        if (phoneIn != null) {
            try {
                phoneIn.close();
            } catch (java.io.IOException ignored) {
            }
            phoneIn = null;
        }
    }

    /** The listening that endpoint() watches now: an earlier one's timer must not end a later one. */
    private static Listener watched;
    private static final android.os.Handler ends = new android.os.Handler(android.os.Looper.getMainLooper());

    /**
     * The screen stays on while Maya listens. Nothing held it: a long message outlasted
     * the screen timeout, and the screen going off ended the listening (the panel closes, the chat pauses) with the
     * words lost. KeepAwake holds it while listening() (unlocked only); this asks it to look again, after the engine
     * has taken or dropped the listening (posted).
     */
    static void screenHold() {
        ends.post(() -> {
            MayaService s = MayaService.get();
            if (s != null) s.keepAwake().update();
        });
    }

    /** The listener, telling KeepAwake when the listening ends (with words or without). */
    private static Listener holdingScreen(final Listener l) {
        return new Listener() {
            @Override
            public void onPartial(String text) {
                l.onPartial(text);
            }

            @Override
            public void onFinal(String text) {
                l.onFinal(text);
                screenHold();
            }

            @Override
            public void onEnd(String message) {
                l.onEnd(message);
                screenHold();
            }

            @Override
            public void onLevel(float level) {
                l.onLevel(level);
            }

            @Override
            public void onStatus(String status) {
                l.onStatus(status);
            }
        };
    }

    /**
     * Maya's own end of listening (issue #60), on top of the engine's: done once the words heard so far haven't
     * changed for the chosen pause after the user started speaking, or at the longest recording. Noise around (music,
     * a car) keeps the engine listening, as it waits for quiet; it doesn't make new words, so this pause still ends.
     */
    private static Listener endpoint(Context c, final Listener l) {
        final long pause = Prefs.voicePauseMs(c), max = Prefs.voiceMaxMs(c);
        if (pause <= 0 && max <= 0) return l; // Auto: the engine decides, as before
        final long started = android.os.SystemClock.elapsedRealtime();
        // Parakeet's words come a piece at a time (15 s or more each): no pause between them is the user's, so only
        // the longest recording applies (its own pause is the microphone's loudness)
        final boolean words = !silentWhileListening(c);
        final Listener[] me = new Listener[1];
        final String[] last = {""};
        final long[] changed = {0};
        final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (watched != me[0]) return;
                long now = android.os.SystemClock.elapsedRealtime();
                boolean pauseDone = !held && words && pause > 0 && !last[0].trim().isEmpty() && now - changed[0] >= pause;
                if ((!held && max > 0 && now - started >= max) || pauseDone) {
                    watched = null;
                    finishListening(); // what was heard goes out, as a tap would send it
                    return;
                }
                ends.postDelayed(this, 200);
            }
        };
        me[0] = new Listener() {
            @Override
            public void onPartial(String text) {
                String t = text == null ? "" : text;
                if (!t.equals(last[0])) {
                    last[0] = t;
                    changed[0] = android.os.SystemClock.elapsedRealtime();
                }
                l.onPartial(text);
            }

            @Override
            public void onFinal(String text) {
                if (watched == me[0]) watched = null;
                l.onFinal(text);
            }

            @Override
            public void onEnd(String message) {
                if (watched == me[0]) watched = null;
                l.onEnd(message);
            }

            @Override
            public void onLevel(float level) {
                l.onLevel(level);
            }

            @Override
            public void onStatus(String status) {
                l.onStatus(status);
            }
        };
        watched = me[0];
        ends.postDelayed(tick, 200);
        return me[0];
    }

    /** Listening didn't start (error): endpoint()'s timer has nothing to end. */
    private static String unwatchOnError(Listener l, String error) {
        if (error != null && watched == l) watched = null;
        return error;
    }

    /** Stop listening now; whatever was heard so far is delivered as the final result. */
    static void finishListening() {
        if (liveRun) return; // (live voice ends its own turns)
        if (KeepHearing.current != null) KeepHearing.current.finishAsked();
        if (ClaudeDictation.active()) {
            ClaudeDictation.finish();
            return;
        }
        if (CodexDictation.active()) {
            CodexDictation.finish();
            return;
        }
        if (Parakeet.active()) {
            Parakeet.finish();
            return;
        }
        if (phoneCap != null && phoneFed) { // (the pipe closes after its last bytes, and the session ends)
            phoneCap.stop();
            if (phoneSessionWait != null) phoneSessionWait.finish(false);
            return;
        }
        if (phoneCap != null) { // (its own audio: the stream ends once all of it is in; the recognizer then finishes)
            phoneCap.stop();
            final SpeechRecognizer r = recognizer;
            ends.postDelayed(() -> {
                if (recognizer == r && r != null) r.stopListening(); // (in case it waits for more)
            }, 4500); // (after the trailing silence and the words settling)
            return;
        }
        if (phoneSessionWait != null && phoneSessionWait.isArmed()) {
            phoneSessionWait.finish(true);
            return;
        }
        if (phoneSessionWait != null) phoneDoubt.stopAsked(android.os.SystemClock.uptimeMillis());
        if (recognizer != null) recognizer.stopListening();
        if (phoneSessionWait != null) phoneSessionWait.finish(recognizer == null);
    }

    /**
     * The listening was interrupted (screen off, panel closed, chat left), not cancelled by
     * the user: what was heard so far is kept as a draft in the box instead of being thrown away or sent.
     */
    private static boolean interrupted;

    static boolean interrupted() {
        return interrupted;
    }

    static void interruptListening() {
        if (liveRun) return; // (CodexLive stops it when its chat is left)
        interrupted = true;
        finishListening();
    }

    /** True once after an interrupted listening: its final text goes to the box as a draft, not sent. */
    static boolean takeInterrupted() {
        boolean was = interrupted;
        interrupted = false;
        return was;
    }

    /** The engine shows no words while it listens (Parakeet): the box shows the dots instead. */
    static boolean silentWhileListening(Context c) {
        return "parakeet".equals(Prefs.voiceEngine(c)) && Parakeet.supports(Prefs.voiceLang(c));
    }

    /** Listening goes through Claude's dictation, which can queue recordings (see listen). */
    static boolean queues(Context c) {
        return "claude".equals(Prefs.voiceEngine(c)) && ClaudeDictation.supports(Prefs.voiceLang(c));
    }

    /** Stop only the recording started with this listener (Claude's queue). False: none. */
    static MicServer.Capture detach(Listener given) {
        MicServer.Capture k = ClaudeDictation.detach(given);
        screenHold(); // (its listener isn't told: the screen is let go here)
        return k;
    }

    static boolean cancel(Listener given) {
        return ClaudeDictation.cancel(given);
    }

    static void stopListening() {
        stopListening(false);
    }

    private static void stopListening(boolean keepLiveAudio) {
        if (!keepLiveAudio) releaseLiveAudio();
        if (ClaudeDictation.active()) {
            ClaudeDictation.cancel();
            return;
        }
        if (CodexDictation.active()) {
            CodexDictation.cancel();
            return;
        }
        if (Parakeet.active()) {
            Parakeet.cancel();
            return;
        }
        Listener l = current;
        if (recognizer != null) {
            try {
                recognizer.cancel();
            } catch (Exception ignored) {
            }
        }
        finish();
        if (l != null) l.onEnd(null);
    }

    private static void finish() {
        finish(false);
    }

    /** Keep a live recognizer bound for the next run at once; every other finish destroys it. */
    private static void finish(boolean keepForLive) {
        boolean keep = keepForLive && liveRun && recognizer != null;
        if (fedPipe != null) closeTapIn();
        tapGate.closeAll();
        phoneRun = null;
        closePhoneSessionWait();
        phoneWaiting = false;
        current = null;
        liveRun = false;
        if (phoneCap != null) {
            phoneCap.end();
            phoneCap = null;
        }
        if (phoneIn != null) {
            try {
                phoneIn.close();
            } catch (java.io.IOException ignored) {
            }
            phoneIn = null;
        }
        if (recognizer != null) {
            if (keep) {
                liveIdle = true;
            } else {
                SpeechRecognizer r = recognizer;
                recognizer = null;
                liveIdle = false;
                try {
                    r.destroy();
                } catch (Exception ignored) {
                }
            }
        } else {
            liveIdle = false;
        }
    }

    /** Live voice stopped: let go of a kept recognizer too. */
    static void dropLiveRecognizer() {
        if (!liveIdle) return;
        liveIdle = false;
        SpeechRecognizer r = recognizer;
        recognizer = null;
        if (r != null) {
            try {
                r.destroy();
            } catch (Exception ignored) {
            }
        }
    }

    private static String best(Bundle b) {
        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return r == null || r.isEmpty() ? null : r.get(0);
    }

    // ------------------------------------------------------------- speaking

    static void speak(Context c, String text) {
        speakFor(c, null, text);
    }

    /** A reply of this chat (chat may be null: a card or question): a newer reply replaces an older one still queued. */
    static void speakFor(Context c, String chat, String text) {
        // (taken before any post: a stop while this waits drops it)
        final int stop = chat == null ? Hush.count() : Hush.reply(chat);
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            // (a reply on a chat's worker thread: whether Maya listens is known on the main thread)
            final Context app = c.getApplicationContext();
            ends.post(() -> {
                if (Hush.stale(stop)) return;
                speakForOnMain(app, chat, text, stop);
            });
            return;
        }
        speakForOnMain(c, chat, text, stop);
    }

    private static void speakForOnMain(Context c, String chat, String text, int stop) {
        if (Hush.stale(stop)) return;
        if (chat != null) dropSuperseded(); // (the older reply of this chat, waiting or being read)
        if (LiveTalk.on()) { // (Read aloud during live voice: in its turn, never over the microphone)
            LiveTalk.say(text);
            return;
        }
        // never over the user's voice (issue #149): the microphone would hear it, and the user is talking. What comes
        // while Maya listens isn't read (it's in the chat); listening itself stops what was being read (see listen)
        if (listening() || liveRun) return;
        lastSaid = text;
        String clean = spoken(c, text);
        if (clean.isEmpty()) return;
        SpeechPause.begin(c);
        if (GraceSpeech.chosen(c)) {
            graceSpeak(c, clean, stop, null);
            return;
        }
        if ("elevenlabs".equals(Prefs.speechEngine(c)) && ElevenLabs.signedIn(c)) {
            final Context app = c.getApplicationContext();
            final int said = stop; // (stopped since: the phone's voice doesn't read it instead)
            ElevenLabs.speak(app, clean, stop, t -> { // the phone's voice if ElevenLabs' fails (its error shows)
                if (Hush.stale(said)) return;
                SpeechPause.begin(app);
                phoneSpeak(app, t, said);
            });
            return;
        }
        if ("chatgpt".equals(Prefs.speechEngine(c)) && SetupState.planSignedIn(c, "codex")) {
            final Context app = c.getApplicationContext();
            final int said = stop; // (stopped since: the phone's voice doesn't read it instead)
            CodexSpeech.speak(app, clean, stop, t -> { // the phone's voice if ChatGPT's fails
                if (Hush.stale(said)) return;
                SpeechPause.begin(app); // what was paused stays so while that voice gets ready
                phoneSpeak(app, t, said);
            });
            return;
        }
        phoneSpeak(c, clean, stop);
    }

    /** How a reading goes: it's audible; it has finished or was stopped (ok), or it failed. Main thread, each once. */
    interface Spoken {
        void started();

        void finished(boolean ok);
    }

    /** Who hears about the reading under way (live voice), or null; its parts' ids begin with spokenId. */
    private static Spoken spokenTo;
    private static String spokenId, spokenLast;

    /**
     * Reads this with a voice on this phone (Grace when chosen, else the phone's own) whatever account voices the
     * speech settings name: live voice without an account (LiveTalk). Main thread.
     */
    static void speakPhone(Context c, String text, Spoken to) {
        final int stop = Hush.count();
        lastSaid = text;
        String clean = spoken(c, text);
        if (clean.isEmpty()) {
            to.finished(true);
            return;
        }
        spokenTo = startsOnce(to);
        spokenId = spokenLast = null;
        boolean grace = GraceSpeech.chosen(c);
        if (GraceRules.Job.peek() == null) GraceRules.Job.lock(grace);
        if (!grace) GraceRules.Job.stayPhone();
        spokenByPhone = GraceRules.Job.phone() || !grace;
        if (GraceRules.GRACE.equals(GraceRules.Job.peek()) && grace) graceSpeak(c, clean, stop, spokenTo);
        else phoneSpeak(c, clean, stop);
    }

    /** started() is heard once, also when the phone's voice goes on after Grace. */
    private static Spoken startsOnce(Spoken to) {
        return new Spoken() {
            private boolean begun;

            @Override
            public void started() {
                if (begun) return;
                begun = true;
                to.started();
            }

            @Override
            public void finished(boolean ok) {
                to.finished(ok);
            }
        };
    }

    /** Grace reads it; the phone's voice takes over where Grace can't (see GraceReply). Main thread. */
    private static void graceSpeak(Context c, String clean, int stop, Spoken mine) {
        final Context app = c.getApplicationContext();
        GraceSpeech.speak(app, clean, stop, new GraceSpeech.Listener() {
            @Override
            public void started() {
                if (mine != null && spokenTo == mine) mine.started();
            }

            @Override
            public void finished() {
                if (mine != null && spokenTo == mine) spokenEnded(true);
            }

            @Override
            public void phone(String rest) {
                if (Hush.stale(stop)) return;
                if (rest.isEmpty()) {
                    finished();
                    return;
                }
                SpeechPause.begin(app);
                if (mine != null && spokenTo == mine) spokenByPhone = true;
                phoneSpeak(app, rest, stop);
            }
        });
    }

    /** The phone's own voice is reading, or about to. */
    static boolean phoneBusy() {
        // (queuedSaid: between two pieces the engine can say it isn't speaking)
        return !waitingSay.isEmpty() || sayPending > 0 || !queuedSaid.isEmpty() || phoneAudible();
    }

    static boolean phoneAudible() {
        return tts != null && ttsReady && tts.isSpeaking();
    }

    /** Set when a reading with a listener is in the phone's voice (and not Grace's). Main thread. */
    private static boolean spokenByPhone;
    /** Goes up when Grace takes over from a silent phone voice: what was on its way to the phone voice doesn't come. */
    private static volatile int phoneDrops;

    /**
     * Grace goes ahead of a phone voice that never said it ended: nothing of the phone voice may sound after. Only
     * the phone voice: no other output is stopped and Hush's count stays. Main thread.
     */
    static void dropPhoneSpeech() {
        phoneDrops++; // (posted by a chat's thread, not yet run)
        sayGen++; // (its language still being found)
        sayPending = 0;
        waitingSay.clear(); // (the engine still starting)
        queuedSaid.clear();
        if (spokenByPhone) spokenEnded(false); // (an earlier reading's listener; never the one Grace now reads)
        if (tts != null && ttsReady) tts.stop();
    }

    private static void spokenEnded(boolean ok) {
        Spoken to = spokenTo;
        spokenTo = null;
        spokenId = spokenLast = null;
        spokenByPhone = false;
        if (to != null) to.finished(ok);
    }

    /** The engine's own word on each part (its last part's end is after the sound; isSpeaking can be early). */
    private static final android.speech.tts.UtteranceProgressListener progress = new android.speech.tts.UtteranceProgressListener() {
        private void on(String id, Runnable r) {
            ends.post(() -> {
                if (id != null && spokenTo != null && spokenId != null && id.startsWith(spokenId)) r.run();
            });
        }

        @Override
        public void onStart(String id) {
            on(id, () -> spokenTo.started());
        }

        @Override
        public void onDone(String id) {
            ends.post(() -> queuedSaid.remove(id));
            on(id, () -> {
                if (id.equals(spokenLast)) spokenEnded(true);
            });
        }

        @Override
        public void onStop(String id, boolean interrupted) { // (something else stopped it)
            ends.post(() -> queuedSaid.remove(id));
            on(id, () -> spokenEnded(false));
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onError(String id) {
            ends.post(() -> queuedSaid.remove(id));
            on(id, () -> spokenEnded(false));
        }

        @Override
        public void onError(String id, int error) {
            ends.post(() -> queuedSaid.remove(id));
            on(id, () -> spokenEnded(false));
        }
    };

    /** The phone's voice hangs or failed: let go, so the next reading starts it anew. Main thread. */
    static void dropPhoneVoice() {
        silenceOutputs();
        ttsGen++;
        TextToSpeech old = tts;
        tts = null;
        ttsReady = false;
        boundEngine = null;
        baseVoice = null;
        baseLocale = null;
        if (old != null) {
            try {
                old.shutdown();
            } catch (Exception ignored) {
            }
        }
    }

    /** The reply as it's read out: without markup, code and web addresses. */
    private static String spoken(Context c, String text) {
        // the words spoken in place of code and links are plain text, not regex replacement syntax
        String code = " " + java.util.regex.Matcher.quoteReplacement(c.getString(R.string.voice_code_omitted)) + " ";
        String link = java.util.regex.Matcher.quoteReplacement(c.getString(R.string.voice_link));
        return text.replaceAll("```[\\s\\S]*?```", code)
                .replaceAll("[*_`#>|]", "")
                .replaceAll("\\[(.*?)\\]\\(.*?\\)", "$1")
                .replaceAll("https?://\\S+", link)
                .trim();
    }

    private static void phoneSpeak(Context c, String clean, int stop) {
        if (Hush.stale(stop)) return;
        final Context app = c.getApplicationContext();
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            // a reply arrives on the chat's worker thread: every TextToSpeech call and its callback stay on one thread
            final int drops = phoneDrops;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (Hush.stale(stop) || drops != phoneDrops) return;
                phoneSpeak(app, clean, stop);
            });
            return;
        }
        appCtx = app;
        String wanted = wantedEngine(app);
        if (tts != null && !java.util.Objects.equals(boundEngine, wanted)) {
            // the phone's default engine changed (Marmalade picked after Maya started, say): follow it now
            ttsGen++; // (its start callback, if still on its way, is about the engine we're dropping)
            try {
                tts.shutdown();
            } catch (Exception ignored) {
            }
            tts = null;
            ttsReady = false;
            queuedSaid.clear(); // (the old engine's: it won't report on them)
        }
        if (tts == null) {
            boundEngine = wanted;
            waiting(clean, stop);
            final boolean pinned = !Prefs.ttsEngine(app).isEmpty();
            final int gen = ++ttsGen;
            tts = wanted == null
                    ? new TextToSpeech(app, status -> initPhoneTts(app, status, pinned, gen))
                    : new TextToSpeech(app, status -> initPhoneTts(app, status, pinned, gen), wanted);
        } else if (ttsReady) {
            say(clean, stop);
        } else {
            waiting(clean, stop);
        }
    }

    /** Text waiting for the engine to start: {text, ticket} each, so a newer reply drops only its own chat's. */
    private static final java.util.List<Object[]> waitingSay = new ArrayList<>();

    private static void waiting(String clean, int stop) {
        for (java.util.Iterator<Object[]> it = waitingSay.iterator(); it.hasNext(); )
            if (Hush.stale((int) it.next()[1])) it.remove();
        waitingSay.add(new Object[]{clean, stop});
    }

    /** What was waiting, taken out of the list. */
    private static java.util.List<Object[]> takeWaiting() {
        java.util.List<Object[]> out = new ArrayList<>(waitingSay);
        waitingSay.clear();
        return out;
    }

    /** Parts handed to the phone's voice and not yet heard to the end: utterance id to {text, ticket}. */
    private static final java.util.LinkedHashMap<String, Object[]> queuedSaid = new java.util.LinkedHashMap<>();

    /**
     * A newer reply made an older one stale: the phone's voice can't take one out of its queue, so it is emptied and
     * what is still wanted goes back in. (ElevenLabs and ChatGPT's voice skip stale readings themselves.) Main thread.
     */
    private static void dropSuperseded() {
        boolean old = false;
        for (Object[] q : queuedSaid.values()) old |= Hush.stale((int) q[1]);
        if (!old || tts == null) return;
        java.util.List<Object[]> keep = new ArrayList<>();
        for (Object[] q : queuedSaid.values()) if (!Hush.stale((int) q[1])) keep.add(q);
        queuedSaid.clear();
        tts.stop();
        for (Object[] q : keep) say((String) q[0], (int) q[1]);
    }

    private static android.content.SharedPreferences ttsPrefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("voice_tts", Context.MODE_PRIVATE);
    }

    /**
     * The remembered voice wins only when the actual engine is the same, the engine's default voice has not changed
     * since it was saved, and that voice still exists; otherwise the engine's default voice is used. A network voice
     * that exists is kept too.
     */
    static String voiceChoice(String actualEngine, String savedEngine, String savedVoice, String savedDefault,
                              java.util.Collection<String> available, String defaultVoice) {
        String ae = actualEngine == null ? "" : actualEngine;
        String se = savedEngine == null ? "" : savedEngine;
        String d = defaultVoice == null ? "" : defaultVoice;
        String sd = savedDefault == null ? "" : savedDefault;
        if (!ae.equals(se) || !d.equals(sd)) return defaultVoice;
        if (savedVoice != null && !savedVoice.isEmpty() && available != null && available.contains(savedVoice))
            return savedVoice;
        return defaultVoice;
    }

    /** Only a successful setVoice counts as selecting the voice. */
    static boolean voiceSet(int result) {
        return result == TextToSpeech.SUCCESS;
    }

    /** Without a base voice actually set, skip voice switching and speak with the engine's own voice. */
    static boolean canSwitchBaseVoice(boolean baseSelected) {
        return baseSelected;
    }

    /** Whether this whole reply should temporarily use another language; no base voice means no switching. */
    static boolean switchForReply(boolean baseSelected, String text, String baseLang, String detectedLang) {
        return canSwitchBaseVoice(baseSelected) && shouldSwitchLanguage(text, baseLang, detectedLang);
    }

    /**
     * Language changes only when the whole reply is clearly in another language: not for a short reply, a single
     * word or name, a number, or text in the base language.
     */
    static boolean shouldSwitchLanguage(String text, String baseLang, String detectedLang) {
        if (text == null || baseLang == null || detectedLang == null) return false;
        String b = baseLang.trim().toLowerCase(java.util.Locale.ROOT);
        String d = detectedLang.trim().toLowerCase(java.util.Locale.ROOT);
        if (b.isEmpty() || d.isEmpty() || b.equals(d)) return false;
        String t = text.trim();
        if (t.isEmpty()) return false;
        int letters = 0, words = 0;
        boolean inWord = false;
        for (int i = 0; i < t.length(); ) {
            int cp = t.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isLetter(cp)) {
                letters++;
                if (!inWord) {
                    words++;
                    inWord = true;
                }
            } else {
                inWord = false;
            }
        }
        boolean noSpaces = d.equals("ja") || d.equals("zh") || d.equals("ko") || d.equals("th");
        return noSpaces ? letters >= 8 : letters >= 18 && words >= 3;
    }

    /** The engine package actually bound by this TextToSpeech instance (AOSP keeps getCurrentEngine hidden). */
    private static String actualEngine(TextToSpeech t) {
        if (t == null) return "";
        try {
            Object e = TextToSpeech.class.getMethod("getCurrentEngine").invoke(t);
            return e instanceof String ? (String) e : "";
        } catch (Exception ignored) {
            return "";
        }
    }

    private static boolean setVoiceResult(android.speech.tts.Voice v) {
        if (v == null || tts == null) return false;
        try {
            return voiceSet(tts.setVoice(v));
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Choose the voice once when the engine is ready and set it before the first reply. */
    private static void chooseBaseVoice(Context c) {
        baseVoice = null;
        baseLocale = null;
        android.content.SharedPreferences sp = ttsPrefs(c);
        String savedEngine = sp.getString("engine", "");
        String savedName = sp.getString("voice", "");
        String savedDefault = sp.getString("default", "");
        java.util.Set<android.speech.tts.Voice> voices = null;
        try {
            voices = tts.getVoices();
        } catch (Exception ignored) {
        }
        java.util.Map<String, android.speech.tts.Voice> byName = new java.util.HashMap<>();
        if (voices != null) {
            for (android.speech.tts.Voice v : voices) {
                if (v != null && v.getName() != null) byName.put(v.getName(), v);
            }
        }
        android.speech.tts.Voice def = null;
        try {
            def = tts.getDefaultVoice();
        } catch (Exception ignored) {
        }
        if (def == null) {
            try {
                def = tts.getVoice();
            } catch (Exception ignored) {
            }
        }
        String engine = actualEngine(tts);
        String defName = def == null ? null : def.getName();
        String chosen = voiceChoice(engine, savedEngine, savedName, savedDefault, byName.keySet(), defName);
        String explicit = chosen != null && !chosen.equals(defName) ? chosen : null;
        java.util.List<TtsVoices.Voice> facts = new java.util.ArrayList<>();
        if (voices != null) {
            for (android.speech.tts.Voice v : voices) {
                if (v == null || v.getName() == null) continue;
                java.util.Locale l = v.getLocale();
                java.util.Set<String> f = null;
                try {
                    f = v.getFeatures();
                } catch (Exception ignored) {
                }
                boolean notInstalled = f != null && (f.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
                        || f.contains("notInstalled"));
                boolean network = false;
                try {
                    network = v.isNetworkConnectionRequired();
                } catch (Exception ignored) {
                }
                facts.add(new TtsVoices.Voice(v.getName(), l == null ? "" : l.getLanguage(),
                        l == null ? "" : l.getCountry(), v.getQuality(), network, notInstalled,
                        v.getName().equals(defName)));
            }
        }
        java.util.Locale baseLocaleHint = def != null && def.getLocale() != null ? def.getLocale()
                : tts.getLanguage();
        String language = baseLocaleHint == null ? java.util.Locale.getDefault().getLanguage() : baseLocaleHint.getLanguage();
        String country = personCountry(language);
        String pickedName = TtsVoices.pickVoice(facts, language, country, explicit, defName);
        android.speech.tts.Voice pick = pickedName == null ? null : byName.get(pickedName);
        if (pick == null) pick = def;
        if (pick == null) return; // no voice could be selected: speak with the engine's own voice
        boolean ok = setVoiceResult(pick);
        if (!ok) { // the remembered voice failed: take the engine's default voice and stay with it
            android.speech.tts.Voice fallback = def;
            if (fallback == null) {
                try {
                    fallback = tts.getDefaultVoice();
                } catch (Exception ignored) {
                }
            }
            if (fallback != null && !fallback.equals(pick)) {
                pick = fallback;
                ok = setVoiceResult(pick);
            }
        }
        if (!ok) return; // setVoice refused: skip switching and speak with whatever engine has
        baseVoice = pick;
        baseLocale = pick.getLocale();
        String name = pick.getName();
        if (name != null && !name.isEmpty()) {
            sp.edit().putString("engine", actualEngine(tts)).putString("voice", name)
                    .putString("default", defName == null ? "" : defName).apply();
        }
    }

    /** Set and check the chosen voice again; false means do not speak in the wrong voice. */
    private static boolean restoreBaseVoice() {
        if (baseVoice == null || tts == null) return false;
        try {
            if (baseVoice.equals(tts.getVoice())) return true;
            return voiceSet(tts.setVoice(baseVoice));
        } catch (Exception ignored) {
            return false;
        }
    }

    private static void initPhoneTts(Context app, int status, boolean pinned, int gen) {
        if (gen != ttsGen) return; // (a newer instance was made meanwhile)
        ttsReady = status == TextToSpeech.SUCCESS && tts != null;
        baseVoice = null;
        baseLocale = null;
        if (ttsReady) {
            try {
                tts.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            } catch (Exception ignored) {
            }
            tts.setOnUtteranceProgressListener(progress);
            chooseBaseVoice(app); // one voice, set before the first word
            for (Object[] w : takeWaiting()) say((String) w[0], (int) w[1]); // (say drops the stale ones)
            return;
        }
        final java.util.List<Object[]> texts = takeWaiting();
        if (!pinned) { // (the phone's own default failed too: nothing more to try)
            ends.post(() -> { // (posted: this can come from within the engine's constructor)
                if (gen == ttsGen) spokenEnded(false);
            });
            return;
        }
        // the engine the user pinned can't speak (uninstalled, or its data missing): drop it and read with the phone's
        // default instead, once this failed instance is out of the way
        Prefs.setTtsEngine(app, "");
        final int said = sayGen; // (stopped meanwhile: the reply isn't read after all)
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            if (gen != ttsGen) return;
            try {
                if (tts != null) tts.shutdown();
            } catch (Exception ignored) {
            }
            tts = null;
            ttsReady = false;
            boundEngine = null;
            if (said == sayGen) for (Object[] w : texts) phoneSpeak(app, (String) w[0], (int) w[1]); // (stale ones drop)
        });
    }

    /** The person's own country for the language (phone locale first, then the engine's default voice). */
    private static String personCountry(String language) {
        try {
            android.os.LocaleList phone = android.os.LocaleList.getDefault();
            for (int i = 0; i < phone.size(); i++) {
                java.util.Locale l = phone.get(i);
                if (language.equals(l.getLanguage()) && !l.getCountry().isEmpty()) return l.getCountry();
            }
        } catch (Exception ignored) {
        }
        try {
            android.speech.tts.Voice def = tts.getDefaultVoice();
            if (def != null && def.getLocale() != null && language.equals(def.getLocale().getLanguage())) {
                return def.getLocale().getCountry();
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    /** The engine Maya should speak with: a bindable pinned engine, else the phone's default if bindable, else Google. */
    static String wantedEngine(Context c) {
        String pinned = Prefs.ttsEngine(c);
        if (pinned != null && !pinned.isEmpty()) {
            if (!engineInstalled(c, pinned) || !TtsVoices.bindableEngine(pinned)) {
                Prefs.setTtsEngine(c, ""); // (uninstalled, or an engine this app can't bind)
                pinned = "";
            }
        }
        return TtsVoices.pickEngine(pinned, systemEngine(c), enginePackages(c));
    }

    private static java.util.List<String> enginePackages(Context c) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String[] e : engines(c)) if (e != null && e.length > 0) out.add(e[0]);
        return out;
    }

    private static boolean engineInstalled(Context c, String pkg) {
        try {
            c.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** The package of the phone's default TTS engine, or null when it can't be read. */
    static String systemEngine(Context c) {
        try {
            String e = android.provider.Settings.Secure.getString(c.getContentResolver(), "tts_default_synth");
            return e == null || e.isEmpty() ? null : e;
        } catch (Exception ignored) {
            return null;
        }
    }

    /** The phone's installed TTS engines, for the voice settings: {package, name}. */
    static java.util.List<String[]> engines(Context c) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            java.util.List<android.content.pm.ResolveInfo> found = pm.queryIntentServices(
                    new android.content.Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0);
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (android.content.pm.ResolveInfo ri : found) {
                if (ri.serviceInfo == null) continue;
                String pkg = ri.serviceInfo.packageName;
                if (pkg != null && TtsVoices.bindableEngine(pkg) && seen.add(pkg)) out.add(new String[]{pkg, engineLabel(c, pkg)});
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** An installed TTS engine's name for people ("Marmalade TTS"), else its package. */
    static String engineLabel(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return "";
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            CharSequence name = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            if (name != null && name.length() > 0) return name.toString();
        } catch (Exception ignored) {
        }
        return pkg;
    }

    /** The user's region for a language ("BR" for pt), or "": from the TTS engine's own voice, then the phone's languages. */
    private static String region(String language) {
        try {
            android.speech.tts.Voice def = tts.getDefaultVoice();
            if (def != null && language.equals(def.getLocale().getLanguage()) && !def.getLocale().getCountry().isEmpty())
                return def.getLocale().getCountry();
        } catch (Exception ignored) { // (some engines throw before a voice is loaded)
        }
        android.os.LocaleList phone = android.os.LocaleList.getDefault();
        for (int i = 0; i < phone.size(); i++) {
            java.util.Locale l = phone.get(i);
            if (language.equals(l.getLanguage()) && !l.getCountry().isEmpty()) return l.getCountry();
        }
        return "";
    }

    /**
     * Speak in the reply's own language, keeping the voice the user chose in the phone's text-to-speech settings (a
     * Marmalade alias, say): only a reply in another language changes the language, and the engine picks its own voice
     * for it (in the user's region: pt-BR, not pt-PT, issue #84). Maya never picks a voice itself: that overrode the
     * user's, which is how Marmalade's own alias/per-app voice was lost.
     */
    private static void say(String text, int stop) {
        if (Hush.stale(stop)) return;
        final Context c = appCtx;
        final int gen = sayGen;
        sayPending++;
        languageThread.execute(() -> {
            java.util.Locale loc = c == null ? null : detectLanguage(c, text);
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                // (stopped while its language was being found: it doesn't come after all, and Stop counted it out)
                if (gen != sayGen) return;
                sayPending--; // (a superseded reply was counted in too)
                if (Hush.stale(stop)) return;
                // (listening began while the language was being found, or the engine started: not over the user)
                if (tts == null || !ttsReady || listening() || liveRun || Hush.stale(stop)) {
                    spokenEnded(false);
                    return;
                }
                boolean switching = canSwitchBaseVoice(baseVoice != null && baseLocale != null);
                java.util.Locale base = baseLocale != null ? baseLocale
                        : baseVoice != null ? baseVoice.getLocale() : null;
                boolean foreign = switchForReply(switching, text,
                        base == null ? null : base.getLanguage(),
                        loc == null ? null : loc.getLanguage());
                if (foreign) {
                    java.util.Locale now = null;
                    try {
                        android.speech.tts.Voice v = tts.getVoice();
                        if (v == null) v = tts.getDefaultVoice();
                        if (v != null) now = v.getLocale();
                    } catch (Exception ignored) {
                    }
                    if (now == null) {
                        try {
                            now = tts.getLanguage();
                        } catch (Exception ignored) {
                        }
                    }
                    boolean same = now != null && now.getLanguage() != null
                            && now.getLanguage().equals(loc.getLanguage());
                    if (!same) {
                        java.util.Locale target = loc;
                        if (tts.isLanguageAvailable(target) >= TextToSpeech.LANG_AVAILABLE) {
                            String region = region(loc.getLanguage());
                            target = region.isEmpty() ? loc : new java.util.Locale(loc.getLanguage(), region);
                            int set = tts.setLanguage(target);
                            if (set < TextToSpeech.LANG_AVAILABLE) restoreBaseVoice();
                        } else {
                            restoreBaseVoice();
                        }
                    }
                } else if (switching) {
                    restoreBaseVoice(); // back to the one chosen voice, set and checked again
                }
                // (no base voice or a failed restore still speaks with whatever voice the engine has)
                // (longer than the engine takes in one go, it would read nothing at all)
                java.util.List<String> parts = pieces(text, PIECE);
                String id = "maya-" + System.nanoTime() + "-";
                if (spokenTo != null) {
                    spokenId = id;
                    spokenLast = id + (parts.size() - 1);
                }
                if (Hush.stale(stop)) return;
                boolean taken = true;
                for (int i = 0; i < parts.size() && taken; i++) {
                    if (Hush.stale(stop)) return;
                    taken = tts.speak(parts.get(i), TextToSpeech.QUEUE_ADD, new Bundle(), id + i) == TextToSpeech.SUCCESS;
                    if (taken) queuedSaid.put(id + i, new Object[]{parts.get(i), stop});
                }
                if (!taken) spokenEnded(false);
            });
        });
    }

    /** One thread, so readings reach the phone's voice in the order they were asked. */
    private static final java.util.concurrent.ExecutorService languageThread =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "tts-language"));
    private static Context appCtx;
    /** Goes up at each stop: a reply whose language was still being found then isn't read (say). Main thread. */
    private static int sayGen, sayPending;
    /** The text last given to speak, as given. */
    private static volatile String lastSaid;

    static String lastSaid() {
        return lastSaid;
    }

    private static final int PIECE = 3000; // (Android's own limit is 4000: TextToSpeech.getMaxSpeechInputLength)

    /** The text in parts of at most max characters, cut after a sentence, a line or a word where there is one. */
    static java.util.List<String> pieces(String text, int max) {
        java.util.List<String> out = new ArrayList<>();
        String rest = text.trim();
        while (rest.length() > max) {
            int cut = 0;
            for (int i = max - 1; i > max / 2 && cut == 0; i--) {
                char c = rest.charAt(i), after = rest.charAt(i + 1);
                if (c == '\n' || c == '।' || (c == '.' || c == '!' || c == '?') && Character.isWhitespace(after)) cut = i + 1;
            }
            if (cut == 0) cut = rest.lastIndexOf(' ', max - 1) + 1;
            if (cut <= 0) cut = Character.isHighSurrogate(rest.charAt(max - 1)) ? max - 1 : max;
            String part = rest.substring(0, cut).trim();
            if (!part.isEmpty()) out.add(part);
            rest = rest.substring(cut).trim();
        }
        if (!rest.isEmpty()) out.add(rest);
        return out;
    }

    static java.util.Locale detectLanguage(Context c, String text) {
        try {
            android.view.textclassifier.TextClassificationManager m =
                    c.getSystemService(android.view.textclassifier.TextClassificationManager.class);
            android.view.textclassifier.TextLanguage r = m.getTextClassifier().detectLanguage(
                    new android.view.textclassifier.TextLanguage.Request.Builder(text).build());
            if (r.getLocaleHypothesisCount() > 0 && r.getConfidenceScore(r.getLocale(0)) > 0.75f) {
                return r.getLocale(0).toLocale();
            }
        } catch (Exception ignored) {
        }
        String byScript = languageOfScript(text); // (many phones' classifier doesn't know: the letters do)
        return byScript == null ? null : new java.util.Locale(byScript);
    }

    /** Tamil or Hindi from the letters it's written in, else null. */
    static String languageOfScript(String text) {
        return MayaLook.containsTamil(text) ? "ta" : MayaLook.containsDevanagari(text) ? "hi" : null;
    }

    /** Maya is reading something aloud (phone voice or ChatGPT's). */
    static boolean isSpeaking() {
        return CodexSpeech.active() || ElevenLabs.active() || GraceSpeech.active() || !waitingSay.isEmpty() || sayPending > 0
                || (tts != null && ttsReady && tts.isSpeaking());
    }

    /** The person acted, or speech is stopped: stop every output and bump the stop counter. */
    static void stopSpeaking() {
        Hush.stop();
        silenceOutputs();
    }

    /** Stops phone, ElevenLabs and ChatGPT speech without counting it as a person's action. */
    private static void silenceOutputs() {
        sayGen++;
        sayPending = 0; // (the ones still finding their language belong to the stopped reading)
        waitingSay.clear();
        queuedSaid.clear();
        CodexSpeech.stop();
        ElevenLabs.stop();
        GraceSpeech.stop();
        if (tts != null && ttsReady) tts.stop();
        spokenEnded(true);
    }

    /**
     * A reply's read-aloud button: reads it, or stops it while it is being read (from this button, or read by itself
     * with "Read replies aloud" on; also a second tap while its language is still being found).
     */
    static void toggle(Context c, String text) {
        boolean same = isSpeaking() && text.equals(lastSaid());
        stopSpeaking();
        if (!same) speak(c, text);
    }
}
