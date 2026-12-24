package app.maya;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.speech.RecognitionSupport;
import android.speech.RecognitionSupportCallback;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Tap-to-talk API for Maya's new screens (Home, chat, bubble), using the phone's own speech service
 * with no key and no account. No Android views are referenced here.
 *
 * <p>Privacy: spoken text is never logged or persisted. It lives only in memory until cleared or replaced
 * by the next session, and {@link Snapshot#autoSend} is always {@code false} so the person always reviews
 * and sends the text themselves.
 *
 * <p>Thread contract: all state mutations and public methods run on the main thread. Plain-Java helpers
 * and {@link Machine} are thread-agnostic and tested on the JVM without Android.
 */
final class TapToTalk {
    // ------------------------------------------------------------------ constants (plain Java)

    static final String LANG_EN_IN = "en-IN";
    static final String LANG_HI_IN = "hi-IN";
    static final String LANG_TA_IN = "ta-IN";

    /** The three v1 languages in plain order: English (India), Hindi, Tamil. */
    static final String[] SUPPORTED_LANGUAGES = {LANG_EN_IN, LANG_HI_IN, LANG_TA_IN};

    /** Second tap inside this window after starting is ignored so a quick double-tap does not cut speech off. */
    static final long DOUBLE_TAP_MS = 350L;

    /** Safety bound while waiting for the final result after Stop is tapped. */
    static final long FINISHING_TIMEOUT_MS = 3_000L;

    /** Call-state poll interval while listening (mirrors ManualMic without needing extra permissions). */
    private static final long CALL_POLL_MS = 500L;

    // SpeechRecognizer.ERROR_* integer values (kept in plain Java for JVM tests without Android stubs).
    static final int ERR_NETWORK_TIMEOUT = 1;
    static final int ERR_NETWORK = 2;
    static final int ERR_AUDIO = 3;
    static final int ERR_SERVER = 4;
    static final int ERR_CLIENT = 5;
    static final int ERR_SPEECH_TIMEOUT = 6;
    static final int ERR_NO_MATCH = 7;
    static final int ERR_RECOGNIZER_BUSY = 8;
    static final int ERR_INSUFFICIENT_PERMISSIONS = 9;
    static final int ERR_TOO_MANY_REQUESTS = 10;
    static final int ERR_SERVER_DISCONNECTED = 11;
    static final int ERR_LANGUAGE_NOT_SUPPORTED = 12;
    static final int ERR_LANGUAGE_UNAVAILABLE = 13;
    static final int ERR_CANNOT_CHECK_SUPPORT = 14;
    static final int ERR_CANNOT_LISTEN_TO_DOWNLOAD_EVENTS = 15;

    // AudioManager.MODE_* integer values (kept in plain Java for JVM tests).
    static final int AUDIO_MODE_NORMAL = 0;
    static final int AUDIO_MODE_RINGTONE = 1;
    static final int AUDIO_MODE_IN_CALL = 2;
    static final int AUDIO_MODE_IN_COMMUNICATION = 3;

    // ------------------------------------------------------------------ types

    enum State {
        READY,
        LISTENING,
        HEARD,
        WORKING,
        NOTHING_HEARD,
        NO_INTERNET,
        BUSY,
        LANGUAGE_MISSING,
        MIC_DENIED,
        MIC_DENIED_FOREVER,
        NO_SPEECH_SERVICE,
        ERROR
    }

    enum Action {
        NONE,
        START,
        STOP,
        RETRY,
        ASK_MIC,
        OPEN_APP_SETTINGS,
        OPEN_LANGUAGE_SETTINGS
    }

    enum LanguageSupport {
        READY,
        DOWNLOADING,
        NOT_DOWNLOADED,
        MISSING,
        UNKNOWN
    }

    enum MicPermission {
        GRANTED,
        CAN_ASK,
        DENIED_ONCE,
        DENIED_FOREVER
    }

    enum MixedSpeechLevel {
        NONE,
        DETECT,
        SWITCH
    }

    enum StopReason {
        USER_TAP,
        SCREEN_LEFT,
        CALL,
        AUDIO_FOCUS_LOST,
        PREEMPTED,
        ERROR
    }

    enum TapCommand {
        START,
        STOP,
        IGNORE_DOUBLE_TAP
    }

    /** Immutable snapshot given to screens. {@code autoSend} is always false. */
    static final class Snapshot {
        final State state;
        final String words;
        final String language;
        final int errorCode;
        final Action action;
        final String message;
        final boolean autoSend;
        final StopReason stopReason;
        final String fallbackFrom;

        Snapshot(State state, String words, String language, int errorCode, Action action,
                 String message, StopReason stopReason, String fallbackFrom) {
            this.state = state == null ? State.READY : state;
            this.words = words == null ? "" : words;
            this.language = language == null || language.isEmpty() ? LANG_EN_IN : language;
            this.errorCode = errorCode;
            this.action = action == null ? Action.NONE : action;
            this.message = message == null ? "" : message;
            this.autoSend = false;
            this.stopReason = stopReason;
            this.fallbackFrom = fallbackFrom;
        }

        boolean active() {
            return state == State.LISTENING || state == State.HEARD || state == State.WORKING;
        }
    }

    /** Result of mapping a SpeechRecognizer error code in plain Java. */
    static final class ErrorOutcome {
        final State state;
        final Action action;
        final int errorCode;

        ErrorOutcome(State state, Action action, int errorCode) {
            this.state = state;
            this.action = action;
            this.errorCode = errorCode;
        }
    }

    interface Listener {
        void onChanged(Snapshot snapshot);
    }

    interface SupportCallback {
        void onResult(String languageTag, LanguageSupport support);
    }

    // ------------------------------------------------------------------ plain-Java rules

    static String defaultLanguageTag(String localeLanguage, String localeCountry) {
        String lang = localeLanguage == null ? "" : localeLanguage.trim().toLowerCase(Locale.ROOT);
        if ("hi".equals(lang)) return LANG_HI_IN;
        if ("ta".equals(lang)) return LANG_TA_IN;
        return LANG_EN_IN;
    }

    static String normalizeLanguageTag(String tag) {
        if (tag == null) return LANG_EN_IN;
        String clean = tag.trim().replace('_', '-');
        if (clean.isEmpty()) return LANG_EN_IN;
        String lower = clean.toLowerCase(Locale.ROOT);
        if (lower.equals("en-in") || lower.equals("en")) return LANG_EN_IN;
        if (lower.equals("hi-in") || lower.equals("hi")) return LANG_HI_IN;
        if (lower.equals("ta-in") || lower.equals("ta")) return LANG_TA_IN;
        return clean;
    }

    static boolean isSupportedChoice(String tag) {
        String norm = normalizeLanguageTag(tag);
        for (String s : SUPPORTED_LANGUAGES) {
            if (s.equals(norm)) return true;
        }
        return false;
    }

    static MixedSpeechLevel mixedSpeechLevel(int sdkInt) {
        if (sdkInt >= 34) return MixedSpeechLevel.SWITCH;
        if (sdkInt >= 33) return MixedSpeechLevel.DETECT;
        return MixedSpeechLevel.NONE;
    }

    /**
     * Languages passed to the phone's recognizer. For Hindi or Tamil with mixed speech on, English (India) is
     * added so Android 13/14+ can detect or switch when the engine supports it.
     */
    static List<String> mixedLanguages(String primaryTag, boolean mixedEnabled) {
        String primary = normalizeLanguageTag(primaryTag);
        ArrayList<String> out = new ArrayList<>();
        out.add(primary);
        if (mixedEnabled && (LANG_HI_IN.equals(primary) || LANG_TA_IN.equals(primary))) {
            out.add(LANG_EN_IN);
        }
        return out;
    }

    static LanguageSupport classifyLanguageSupport(String requestedTag, boolean checked,
                                                   Collection<String> online,
                                                   Collection<String> installed,
                                                   Collection<String> supportedOnDevice,
                                                   Collection<String> pendingOnDevice) {
        if (!checked) return LanguageSupport.UNKNOWN;
        String want = normalizeLanguageTag(requestedTag).toLowerCase(Locale.ROOT);
        if (containsTag(installed, want) || containsTag(online, want)) return LanguageSupport.READY;
        if (containsTag(pendingOnDevice, want)) return LanguageSupport.DOWNLOADING;
        if (containsTag(supportedOnDevice, want)) return LanguageSupport.NOT_DOWNLOADED;
        return LanguageSupport.MISSING;
    }

    private static boolean containsTag(Collection<String> tags, String wantLower) {
        if (tags == null || tags.isEmpty()) return false;
        String wantBase = baseLang(wantLower);
        for (String raw : tags) {
            if (raw == null) continue;
            String t = raw.trim().replace('_', '-').toLowerCase(Locale.ROOT);
            if (t.equals(wantLower)) return true;
            // Accept bare base tag ("hi" or "ta"), never a different region like "en-US" for "en-IN".
            if (t.equals(wantBase) && !t.isEmpty()) return true;
        }
        return false;
    }

    private static String baseLang(String tag) {
        int dash = tag.indexOf('-');
        return dash < 0 ? tag : tag.substring(0, dash);
    }

    static MicPermission resolveMicPermission(boolean granted, boolean askedBefore, boolean shouldShowRationale) {
        if (granted) return MicPermission.GRANTED;
        if (!askedBefore) return MicPermission.CAN_ASK;
        return shouldShowRationale ? MicPermission.DENIED_ONCE : MicPermission.DENIED_FOREVER;
    }

    static ErrorOutcome mapError(int errorCode) {
        switch (errorCode) {
            case ERR_NETWORK_TIMEOUT:
            case ERR_NETWORK:
                return new ErrorOutcome(State.NO_INTERNET, Action.RETRY, errorCode);
            case ERR_NO_MATCH:
            case ERR_SPEECH_TIMEOUT:
                return new ErrorOutcome(State.NOTHING_HEARD, Action.RETRY, errorCode);
            case ERR_RECOGNIZER_BUSY:
            case ERR_TOO_MANY_REQUESTS:
                return new ErrorOutcome(State.BUSY, Action.RETRY, errorCode);
            case ERR_INSUFFICIENT_PERMISSIONS:
                return new ErrorOutcome(State.MIC_DENIED, Action.ASK_MIC, errorCode);
            case ERR_LANGUAGE_NOT_SUPPORTED:
            case ERR_LANGUAGE_UNAVAILABLE:
                return new ErrorOutcome(State.LANGUAGE_MISSING, Action.OPEN_LANGUAGE_SETTINGS, errorCode);
            case ERR_AUDIO:
            case ERR_SERVER:
            case ERR_SERVER_DISCONNECTED:
            case ERR_CANNOT_CHECK_SUPPORT:
            case ERR_CANNOT_LISTEN_TO_DOWNLOAD_EVENTS:
            case ERR_CLIENT:
            default:
                return new ErrorOutcome(State.ERROR, Action.RETRY, errorCode);
        }
    }

    static boolean isCallAudioMode(int audioMode, boolean startedInCommunication) {
        return audioMode == AUDIO_MODE_RINGTONE
                || audioMode == AUDIO_MODE_IN_CALL
                || (audioMode == AUDIO_MODE_IN_COMMUNICATION && !startedInCommunication);
    }

    static boolean isAudioFocusLost(int focusChange) {
        return focusChange == AudioManager.AUDIOFOCUS_LOSS
                || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT;
    }

    static Action defaultAction(State state) {
        if (state == null) return Action.START;
        switch (state) {
            case READY:
                return Action.START;
            case LISTENING:
            case HEARD:
            case WORKING:
                return Action.STOP;
            case MIC_DENIED:
                return Action.ASK_MIC;
            case MIC_DENIED_FOREVER:
                return Action.OPEN_APP_SETTINGS;
            case LANGUAGE_MISSING:
            case NO_SPEECH_SERVICE:
                return Action.OPEN_LANGUAGE_SETTINGS;
            case NOTHING_HEARD:
            case NO_INTERNET:
            case BUSY:
            case ERROR:
            default:
                return Action.RETRY;
        }
    }

    // ------------------------------------------------------------------ pure-Java state machine

    static final class Machine {
        private State state = State.READY;
        private Action action = Action.START;
        private String words = "";
        private String language = LANG_EN_IN;
        private int errorCode;
        private long sessionId;
        private long lastStartTapMs = -10_000L;
        private boolean stopRequested;
        private StopReason stopReason;
        private String fallbackFrom;

        TapCommand tap(long nowMs) {
            if (state == State.LISTENING || state == State.HEARD) {
                if (nowMs - lastStartTapMs < DOUBLE_TAP_MS) {
                    return TapCommand.IGNORE_DOUBLE_TAP;
                }
                return TapCommand.STOP;
            }
            if (state == State.WORKING) {
                return TapCommand.IGNORE_DOUBLE_TAP;
            }
            return TapCommand.START;
        }

        long beginSession(String lang, long nowMs) {
            sessionId++;
            language = normalizeLanguageTag(lang);
            words = "";
            errorCode = 0;
            stopRequested = false;
            stopReason = null;
            fallbackFrom = null;
            lastStartTapMs = nowMs;
            state = State.LISTENING;
            action = Action.STOP;
            return sessionId;
        }

        boolean isCurrent(long id) {
            return id == sessionId && (state == State.LISTENING || state == State.HEARD || state == State.WORKING);
        }

        boolean onReady(long id) {
            if (!isCurrent(id)) return false;
            return true;
        }

        boolean onPartial(long id, String text) {
            if (!isCurrent(id)) return false;
            String clean = text == null ? "" : text.trim();
            if (clean.isEmpty()) return false;
            words = clean;
            if (state == State.LISTENING) {
                state = State.HEARD;
                action = Action.STOP;
            }
            return true;
        }

        boolean onEndOfSpeech(long id) {
            if (!isCurrent(id)) return false;
            if (state == State.LISTENING || state == State.HEARD) {
                state = State.WORKING;
                action = Action.STOP;
                return true;
            }
            return false;
        }

        boolean requestFinish(long id) {
            if (!isCurrent(id)) return false;
            stopRequested = true;
            if (state == State.LISTENING || state == State.HEARD) {
                state = State.WORKING;
                action = Action.STOP;
            }
            return true;
        }

        boolean onFinishTimeout(long id) {
            if (!isCurrent(id) || state != State.WORKING) return false;
            sessionId++;
            stopRequested = false;
            if (!words.isEmpty()) {
                state = State.READY;
                action = Action.START;
            } else {
                state = State.NOTHING_HEARD;
                action = Action.RETRY;
            }
            return true;
        }

        boolean onFinal(long id, String text) {
            if (!isCurrent(id)) return false;
            sessionId++;
            stopRequested = false;
            String clean = text == null ? "" : text.trim();
            if (!clean.isEmpty()) {
                words = clean;
            }
            if (!words.isEmpty()) {
                state = State.READY;
                action = Action.START;
            } else {
                state = State.NOTHING_HEARD;
                action = Action.RETRY;
            }
            errorCode = 0;
            return true;
        }

        boolean onError(long id, int code) {
            if (!isCurrent(id)) return false;
            sessionId++;
            boolean wasStopRequested = stopRequested;
            stopRequested = false;
            if (code == ERR_CLIENT && wasStopRequested) {
                state = State.READY;
                action = Action.START;
                errorCode = 0;
                return true;
            }
            ErrorOutcome mapped = mapError(code);
            if (mapped.state == State.NOTHING_HEARD && !words.isEmpty()) {
                state = State.READY;
                action = Action.START;
                errorCode = 0;
                return true;
            }
            state = mapped.state;
            action = mapped.action;
            errorCode = mapped.errorCode;
            return true;
        }

        /** Immediately invalidates the session so any late callbacks are dropped. Keeps words heard so far. */
        boolean cancelNow(StopReason reason) {
            sessionId++;
            stopRequested = false;
            stopReason = reason;
            errorCode = 0;
            if (reason == StopReason.CALL || reason == StopReason.AUDIO_FOCUS_LOST) {
                state = State.BUSY;
                action = Action.RETRY;
            } else {
                state = State.READY;
                action = Action.START;
            }
            return true;
        }

        void setPrecheckState(State newState, Action newAction, StopReason reason) {
            sessionId++;
            stopRequested = false;
            stopReason = reason;
            errorCode = 0;
            state = newState == null ? State.READY : newState;
            action = newAction == null ? defaultAction(state) : newAction;
        }

        void setLanguage(String tag) {
            language = normalizeLanguageTag(tag);
            fallbackFrom = null;
        }

        void setFallbackNotice(String fromTag) {
            fallbackFrom = fromTag;
        }

        void clearWords() {
            words = "";
            errorCode = 0;
            stopReason = null;
            if (state == State.NOTHING_HEARD || state == State.ERROR || state == State.NO_INTERNET || state == State.BUSY) {
                state = State.READY;
                action = Action.START;
            }
        }

        long sessionId() {
            return sessionId;
        }

        State state() {
            return state;
        }

        String words() {
            return words;
        }

        String language() {
            return language;
        }

        Snapshot snapshot(String message) {
            return new Snapshot(state, words, language, errorCode, action, message, stopReason, fallbackFrom);
        }
    }

    // ------------------------------------------------------------------ Android facade (no views)

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final Machine machine = new Machine();
    private static final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private static Object activeRun;
    private static Context appCtx;
    private static AudioManager audioManager;
    private static AudioFocusRequest focusRequest;
    private static boolean startedInCommunication;
    private static boolean precheckLiveBusy;
    private static long activeFinishSession;

    private static final Runnable finishTimeout = () -> {
        if (machine.onFinishTimeout(activeFinishSession)) {
            cleanupSession();
            notifyChanged(appCtx);
        }
    };

    private static final Runnable callPoll = new Runnable() {
        @Override
        public void run() {
            if (!listening()) return;
            if (audioManager != null) {
                int mode = AUDIO_MODE_NORMAL;
                try {
                    mode = audioManager.getMode();
                } catch (Exception ignored) {
                }
                if (isCallAudioMode(mode, startedInCommunication)) {
                    cancel(appCtx, StopReason.CALL);
                    return;
                }
            }
            main.postDelayed(this, CALL_POLL_MS);
        }
    };

    private static final AudioManager.OnAudioFocusChangeListener focusListener = change -> {
        if (!listening()) return;
        if (isAudioFocusLost(change)) {
            cancel(appCtx, StopReason.AUDIO_FOCUS_LOST);
        }
    };

    private TapToTalk() {
    }

    /** Adds a listener for state and word changes. Always call {@link #removeListener} when the screen goes away. Main thread. */
    static void addListener(Listener l) {
        if (l != null) listeners.addIfAbsent(l);
    }

    /** Removes a previously added listener. Safe to call during notification or multiple times. Main thread. */
    static void removeListener(Listener l) {
        if (l != null) listeners.remove(l);
    }

    static Snapshot snapshot(Context c) {
        if (c != null) ensureLanguageLoaded(c);
        return machine.snapshot(resolveMessage(c, machine.snapshot("")));
    }

    static String words() {
        return machine.words();
    }

    static boolean listening() {
        return activeRun != null && machine.snapshot("").active();
    }

    /** The chosen tap-to-talk language (defaults from the phone's locale on first run, remembered in Prefs). */
    static String language(Context c) {
        if (c != null) ensureLanguageLoaded(c);
        return machine.language();
    }

    /** Sets and remembers the tap-to-talk language (English India, Hindi, or Tamil). */
    static void setLanguage(Context c, String tag) {
        String norm = normalizeLanguageTag(tag);
        if (!isSupportedChoice(norm)) return;
        machine.setLanguage(norm);
        if (c != null) {
            Context app = c.getApplicationContext();
            Prefs.setVoiceLang(app, norm);
            ArrayList<String> list = new ArrayList<>();
            list.add(norm);
            if (Prefs.voiceMixed(app) && (LANG_HI_IN.equals(norm) || LANG_TA_IN.equals(norm))) {
                list.add(LANG_EN_IN);
            }
            Prefs.setVoiceLangs(app, android.text.TextUtils.join(",", list));
            notifyChanged(app);
        }
    }

    static boolean mixedSpeech(Context c) {
        return c != null && Prefs.voiceMixed(c);
    }

    static void setMixedSpeech(Context c, boolean on) {
        if (c == null) return;
        Context app = c.getApplicationContext();
        Prefs.setVoiceMixed(app, on);
        setLanguage(app, language(app));
    }

    static MixedSpeechLevel mixedSpeechLevel() {
        return mixedSpeechLevel(Build.VERSION.SDK_INT);
    }

    /** Short privacy sentence for screens to show beside tap-to-talk. */
    static String privacyNote(Context c) {
        return c == null ? "" : c.getString(R.string.maya_voice_privacy_google);
    }

    /** Current microphone permission state without asking the user. */
    static MicPermission micPermission(Activity a) {
        if (a == null) return MicPermission.CAN_ASK;
        boolean granted = Voice.micAllowed(a);
        boolean asked = Prefs.micAsked(a);
        boolean rationale = !granted && a.shouldShowRequestPermissionRationale(android.Manifest.permission.RECORD_AUDIO);
        return resolveMicPermission(granted, asked, rationale);
    }

    /** Asks for microphone permission (call ONLY from a user tap, never at app/screen start). */
    static void requestMicPermission(Activity a, int requestCode) {
        if (a == null) return;
        Prefs.setMicAsked(a, true);
        Voice.askMic(a, requestCode);
    }

    /** Call from the Activity's permission callback so state updates honestly. */
    static void onMicPermissionResult(Activity a, boolean granted) {
        if (granted) {
            machine.setPrecheckState(State.READY, Action.START, null);
        } else {
            MicPermission p = micPermission(a);
            if (p == MicPermission.DENIED_FOREVER) {
                machine.setPrecheckState(State.MIC_DENIED_FOREVER, Action.OPEN_APP_SETTINGS, null);
            } else {
                machine.setPrecheckState(State.MIC_DENIED, Action.ASK_MIC, null);
            }
        }
        notifyChanged(a);
    }

    /** Convenience tap handler with double-tap debounce. Main thread. */
    static void tap(Context c) {
        long now = SystemClock.uptimeMillis();
        TapCommand cmd = machine.tap(now);
        if (cmd == TapCommand.IGNORE_DOUBLE_TAP) return;
        if (cmd == TapCommand.STOP) stop(c);
        else start(c);
    }

    /**
     * Starts listening with the phone's own speech service. Returns true when listening started.
     * Never asks for microphone permission itself (sets {@link State#MIC_DENIED} or {@link State#MIC_DENIED_FOREVER}).
     * Main thread.
     */
    static boolean start(Context c) {
        if (c == null) return false;
        Context app = c.getApplicationContext();
        appCtx = app;
        precheckLiveBusy = false;
        ensureLanguageLoaded(app);

        if (CodexLive.on()) {
            precheckLiveBusy = true;
            machine.setPrecheckState(State.BUSY, Action.NONE, StopReason.PREEMPTED);
            notifyChanged(app);
            return false;
        }
        if (!Voice.micAllowed(app)) {
            boolean permanentlyDenied = false;
            if (c instanceof Activity) {
                permanentlyDenied = micPermission((Activity) c) == MicPermission.DENIED_FOREVER;
            }
            if (permanentlyDenied) {
                machine.setPrecheckState(State.MIC_DENIED_FOREVER, Action.OPEN_APP_SETTINGS, null);
            } else {
                machine.setPrecheckState(State.MIC_DENIED, Action.ASK_MIC, null);
            }
            notifyChanged(app);
            return false;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(app)) {
            machine.setPrecheckState(State.NO_SPEECH_SERVICE, Action.OPEN_LANGUAGE_SETTINGS, null);
            notifyChanged(app);
            return false;
        }

        AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        int mode = AUDIO_MODE_NORMAL;
        if (am != null) {
            try {
                mode = am.getMode();
            } catch (Exception ignored) {
            }
            if (mode == AUDIO_MODE_RINGTONE || mode == AUDIO_MODE_IN_CALL) {
                machine.setPrecheckState(State.BUSY, Action.RETRY, StopReason.CALL);
                notifyChanged(app);
                return false;
            }
            startedInCommunication = mode == AUDIO_MODE_IN_COMMUNICATION;
        } else {
            startedInCommunication = false;
        }
        audioManager = am;

        String lang = machine.language();
        ArrayList<String> langs = new ArrayList<>(mixedLanguages(lang, Prefs.voiceMixed(app)));
        long now = SystemClock.uptimeMillis();
        final long id = machine.beginSession(lang, now);
        abandonAudioFocus();
        requestAudioFocus(am);

        Object run = Voice.startTapToTalk(app, lang, langs, new Voice.TapListener() {
            @Override
            public void onReady() {
                if (machine.onReady(id)) notifyChanged(app);
            }

            @Override
            public void onPartial(String text) {
                if (machine.onPartial(id, text)) notifyChanged(app);
            }

            @Override
            public void onFinal(String text) {
                main.removeCallbacks(finishTimeout);
                if (machine.onFinal(id, text)) {
                    cleanupSession();
                    notifyChanged(app);
                }
            }

            @Override
            public void onError(int errorCode) {
                main.removeCallbacks(finishTimeout);
                if (machine.onError(id, errorCode)) {
                    cleanupSession();
                    notifyChanged(app);
                }
            }

            @Override
            public void onEndOfSpeech() {
                if (machine.onEndOfSpeech(id)) {
                    activeFinishSession = id;
                    main.removeCallbacks(finishTimeout);
                    main.postDelayed(finishTimeout, FINISHING_TIMEOUT_MS);
                    notifyChanged(app);
                }
            }

            @Override
            public void onLevel(float level) {
                // Intentionally unused here; screens that show a meter can subscribe separately if needed.
            }

            @Override
            public void onCancelled() {
                main.removeCallbacks(finishTimeout);
                if (machine.isCurrent(id)) {
                    machine.cancelNow(StopReason.PREEMPTED);
                    cleanupSession();
                    notifyChanged(app);
                }
            }
        });
        if (run == null) {
            machine.setPrecheckState(State.NO_SPEECH_SERVICE, Action.OPEN_LANGUAGE_SETTINGS, StopReason.ERROR);
            cleanupSession();
            notifyChanged(app);
            return false;
        }
        activeRun = run;
        main.removeCallbacks(callPoll);
        main.postDelayed(callPoll, CALL_POLL_MS);
        notifyChanged(app);
        return true;
    }

    /** Second tap: stops listening gracefully so the recognizer delivers its final words. Main thread. */
    static void stop(Context c) {
        if (activeRun == null) return;
        long id = machine.sessionId();
        if (machine.requestFinish(id)) {
            activeFinishSession = id;
            main.removeCallbacks(finishTimeout);
            main.postDelayed(finishTimeout, FINISHING_TIMEOUT_MS);
            Voice.finishTapToTalk(activeRun);
            notifyChanged(c != null ? c : appCtx);
        }
    }

    /**
     * Immediately cancels listening and releases the microphone (call when leaving the screen, on a call,
     * or when another app takes focus). Words heard so far stay in memory for the user to edit. Main thread.
     */
    static void cancel(Context c, StopReason reason) {
        Object run = activeRun;
        activeRun = null;
        precheckLiveBusy = false;
        main.removeCallbacks(finishTimeout);
        main.removeCallbacks(callPoll);
        abandonAudioFocus();
        machine.cancelNow(reason == null ? StopReason.SCREEN_LEFT : reason);
        if (run != null) Voice.cancelTapToTalk(run);
        notifyChanged(c != null ? c : appCtx);
    }

    /** Clears kept words and resets error state to READY. Main thread. */
    static void clear(Context c) {
        precheckLiveBusy = false;
        machine.clearWords();
        notifyChanged(c != null ? c : appCtx);
    }

    /**
     * Checks whether the phone's speech service supports the given language (API 33+). On older Android versions,
     * or when the recognizer refuses to check, reports {@link LanguageSupport#UNKNOWN}. Main thread.
     */
    static void checkLanguageSupport(Context c, String langTag, final SupportCallback cb) {
        if (cb == null) return;
        final String norm = normalizeLanguageTag(langTag);
        if (c == null || !SpeechRecognizer.isRecognitionAvailable(c)) {
            cb.onResult(norm, LanguageSupport.MISSING);
            return;
        }
        if (Build.VERSION.SDK_INT < 33 || listening()) {
            cb.onResult(norm, LanguageSupport.UNKNOWN);
            return;
        }
        final Context app = c.getApplicationContext();
        final SpeechRecognizer probe;
        try {
            probe = SpeechRecognizer.createSpeechRecognizer(app);
        } catch (Exception e) {
            cb.onResult(norm, LanguageSupport.UNKNOWN);
            return;
        }
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, norm)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, norm);
        try {
            probe.checkRecognitionSupport(intent, main::post, new RecognitionSupportCallback() {
                @Override
                public void onSupportResult(RecognitionSupport rs) {
                    try {
                        LanguageSupport result = classifyLanguageSupport(
                                norm,
                                true,
                                rs.getOnlineLanguages(),
                                rs.getInstalledOnDeviceLanguages(),
                                rs.getSupportedOnDeviceLanguages(),
                                rs.getPendingOnDeviceLanguages());
                        cb.onResult(norm, result);
                    } finally {
                        safeDestroy(probe);
                    }
                }

                @Override
                public void onError(int error) {
                    safeDestroy(probe);
                    cb.onResult(norm, LanguageSupport.UNKNOWN);
                }
            });
        } catch (Exception e) {
            safeDestroy(probe);
            cb.onResult(norm, LanguageSupport.UNKNOWN);
        }
    }

    /**
     * Triggers download of a missing on-device speech pack where Android 13+ supports it, otherwise opens the
     * phone's voice/language settings screen. Main thread.
     */
    static void downloadLanguagePack(Context c, String langTag) {
        if (c == null) return;
        String norm = normalizeLanguageTag(langTag);
        if (Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isRecognitionAvailable(c) && !listening()) {
            SpeechRecognizer probe = null;
            try {
                probe = SpeechRecognizer.createSpeechRecognizer(c.getApplicationContext());
                Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, norm)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, norm);
                probe.triggerModelDownload(intent);
                final SpeechRecognizer toDestroy = probe;
                // Keep the probe bound briefly so the IPC download request is not torn down immediately.
                main.postDelayed(() -> safeDestroy(toDestroy), 5_000L);
                return;
            } catch (Exception ignored) {
                safeDestroy(probe);
                // Fall through to opening the phone's settings.
            }
        }
        openLanguageSettings(c);
    }

    /** Opens the phone's voice input settings, falling back to language settings, then general settings. */
    static void openLanguageSettings(Context c) {
        if (c == null) return;
        String[] actions = {
                Settings.ACTION_VOICE_INPUT_SETTINGS,
                Settings.ACTION_LOCALE_SETTINGS,
                Settings.ACTION_SETTINGS
        };
        for (String act : actions) {
            Intent i = new Intent(act);
            if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                c.startActivity(i);
                return;
            } catch (ActivityNotFoundException ignored) {
            }
        }
    }

    /** Opens Maya's app info page so the person can turn microphone access back on after permanent refusal. */
    static void openAppSettings(Context c) {
        if (c == null) return;
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", c.getPackageName(), null));
        if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            c.startActivity(i);
        } catch (ActivityNotFoundException ignored) {
            Intent fallback = new Intent(Settings.ACTION_SETTINGS);
            if (!(c instanceof Activity)) fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                c.startActivity(fallback);
            } catch (ActivityNotFoundException ignoredAgain) {
            }
        }
    }

    // ------------------------------------------------------------------ internals

    private static void ensureLanguageLoaded(Context c) {
        if (Prefs.hasVoiceLang(c)) {
            String stored = normalizeLanguageTag(Prefs.voiceLang(c));
            if (isSupportedChoice(stored) && !stored.equals(machine.language())) {
                machine.setLanguage(stored);
            }
            return;
        }
        Locale loc = Locale.getDefault();
        String inferred = defaultLanguageTag(loc.getLanguage(), loc.getCountry());
        if (!inferred.equals(machine.language())) {
            machine.setLanguage(inferred);
        }
    }

    private static void requestAudioFocus(AudioManager am) {
        if (am == null) return;
        try {
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build();
            focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                    .setAudioAttributes(attrs)
                    .setOnAudioFocusChangeListener(focusListener, main)
                    .build();
            am.requestAudioFocus(focusRequest);
        } catch (Exception ignored) {
        }
    }

    private static void abandonAudioFocus() {
        if (audioManager != null && focusRequest != null) {
            try {
                audioManager.abandonAudioFocusRequest(focusRequest);
            } catch (Exception ignored) {
            }
        }
        focusRequest = null;
    }

    private static void cleanupSession() {
        activeRun = null;
        main.removeCallbacks(finishTimeout);
        main.removeCallbacks(callPoll);
        abandonAudioFocus();
    }

    private static void safeDestroy(SpeechRecognizer r) {
        if (r == null) return;
        try {
            r.destroy();
        } catch (Exception ignored) {
        }
    }

    private static void notifyChanged(Context c) {
        Snapshot snap = machine.snapshot(resolveMessage(c, machine.snapshot("")));
        for (Listener l : listeners) {
            try {
                l.onChanged(snap);
            } catch (Exception ignored) {
            }
        }
    }

    private static String resolveMessage(Context c, Snapshot s) {
        if (c == null) return "";
        String langLabel = languageDisplayName(c, s.language);
        switch (s.state) {
            case READY:
                if (s.fallbackFrom != null && !s.fallbackFrom.isEmpty()) {
                    return c.getString(R.string.maya_voice_state_lang_fallback,
                            langLabel, languageDisplayName(c, s.fallbackFrom));
                }
                return c.getString(R.string.maya_voice_state_ready);
            case LISTENING:
                return c.getString(R.string.maya_voice_state_listening);
            case HEARD:
                return c.getString(R.string.maya_voice_state_heard);
            case WORKING:
                return c.getString(R.string.maya_voice_state_working);
            case NOTHING_HEARD:
                return c.getString(R.string.maya_voice_state_nothing_heard);
            case NO_INTERNET:
                return c.getString(R.string.maya_voice_state_no_internet);
            case BUSY:
                if (precheckLiveBusy) return c.getString(R.string.maya_voice_state_busy_live);
                if (s.stopReason == StopReason.CALL) return c.getString(R.string.maya_voice_state_busy_call);
                if (s.stopReason == StopReason.AUDIO_FOCUS_LOST) return c.getString(R.string.maya_voice_state_busy_other_app);
                return c.getString(R.string.maya_voice_state_busy);
            case LANGUAGE_MISSING:
                if (s.errorCode == ERR_LANGUAGE_NOT_SUPPORTED) {
                    return c.getString(R.string.maya_voice_state_lang_not_supported, langLabel);
                }
                return c.getString(R.string.maya_voice_state_lang_missing, langLabel);
            case MIC_DENIED:
                return c.getString(R.string.maya_voice_state_mic_denied);
            case MIC_DENIED_FOREVER:
                return c.getString(R.string.maya_voice_state_mic_denied_forever);
            case NO_SPEECH_SERVICE:
                return c.getString(R.string.maya_voice_state_no_service);
            case ERROR:
                if (s.errorCode == ERR_AUDIO) return c.getString(R.string.maya_voice_state_audio_error);
                if (s.errorCode == ERR_SERVER || s.errorCode == ERR_SERVER_DISCONNECTED) {
                    return c.getString(R.string.maya_voice_state_server_error);
                }
                return c.getString(R.string.maya_voice_state_error, s.errorCode);
            default:
                return "";
        }
    }

    private static String languageDisplayName(Context c, String tag) {
        String norm = normalizeLanguageTag(tag);
        if (LANG_EN_IN.equals(norm)) return c.getString(R.string.maya_voice_lang_en_in);
        if (LANG_HI_IN.equals(norm)) return c.getString(R.string.maya_voice_lang_hi_in);
        if (LANG_TA_IN.equals(norm)) return c.getString(R.string.maya_voice_lang_ta_in);
        return Voice.languageName(norm);
    }
}
