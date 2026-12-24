package app.maya;

import android.app.Activity;
import android.app.Application;
import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.AudioRecordingConfiguration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.speech.RecognitionSupport;
import android.speech.RecognitionSupportCallback;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Tap-to-talk API for Maya's new screens (Home, chat, bubble), using the phone's own speech service
 * with no key and no account. No Android views are referenced here.
 *
 * <p>Privacy: spoken text is never logged or persisted. It lives only in memory until cleared or replaced
 * by the next session, and {@link Snapshot#autoSend} is always {@code false} so the person always reviews
 * and sends the text themselves.
 *
 * <p>Lifecycle: every listening session MUST belong to a {@link SessionOwner}:
 * <ul>
 *   <li>Screens call {@link #owner(Activity)} once (or pass {@link #owner(Activity)} to {@link #tap(Activity)} /
 *       {@link #start(Activity)}). The session cancels automatically when that Activity pauses, stops, is
 *       destroyed, or the phone locks.</li>
 *   <li>The bubble (which has no Activity) creates a {@link BubbleOwner} via {@link #createBubbleOwner()} and
 *       calls {@link BubbleOwner#close()} when the bubble closes.</li>
 * </ul>
 *
 * <p>Watchdogs:
 * <ul>
 *   <li>{@link #SILENT_SERVICE_WATCHDOG_MS} (10 s) from session start if the speech service sends no callback.</li>
 *   <li>{@link #MAX_SESSION_MS} (60 s) total cap for a single tap-to-talk session.</li>
 *   <li>{@link #FINISHING_TIMEOUT_MS} (3 s) after asking the recognizer to finish on Stop / end-of-speech.</li>
 *   <li>{@link #SUPPORT_PROBE_TIMEOUT_MS} (2.5 s) for the API 33+ language support preflight probe.</li>
 * </ul>
 *
 * <p>Thread contract: all state mutations and public methods run on the main thread. Plain-Java helpers,
 * {@link Machine}, and {@link Controller} are thread-agnostic and tested on the JVM without Android.
 */
final class TapToTalk {
    // ------------------------------------------------------------------ constants (plain Java)

    static final String LANG_EN_IN = "en-IN";
    static final String LANG_HI_IN = "hi-IN";
    static final String LANG_TA_IN = "ta-IN";

    /** The three v1 languages in plain order: English (India), Hindi, Tamil. */
    static final String[] SUPPORTED_LANGUAGES = {LANG_EN_IN, LANG_HI_IN, LANG_TA_IN};

    /** Request code used when {@link #tap(Activity)} prompts for RECORD_AUDIO on the first tap. */
    static final int MIC_REQUEST_CODE = 4401;

    /** Second tap inside this window after starting is ignored so a quick double-tap does not cut speech off. */
    static final long DOUBLE_TAP_MS = 350L;

    /** Safety bound while waiting for the final result after Stop / end-of-speech. */
    static final long FINISHING_TIMEOUT_MS = 3_000L;

    /**
     * Watchdog from session start if the speech service never calls back (onReady/onPartial/onFinal/onError).
     * 10 s accommodates cold starts of Google/Samsung Speech Services without holding the mic indefinitely.
     */
    static final long SILENT_SERVICE_WATCHDOG_MS = 10_000L;

    /**
     * Longest allowed duration for a single tap-to-talk session from start.
     * 60 s gives slow speakers room for a full request while guaranteeing the mic always closes.
     */
    static final long MAX_SESSION_MS = 60_000L;

    /** Timeout for the API 33+ checkRecognitionSupport probe so a silent engine cannot leak a recognizer. */
    static final long SUPPORT_PROBE_TIMEOUT_MS = 2_500L;

    /** Cache TTL for language support probe results so normal taps do not wait on IPC every time. */
    static final long SUPPORT_CACHE_TTL_MS = 10 * 60_000L;

    /** Call / lock / capture poll interval while listening. */
    static final long CALL_POLL_MS = 500L;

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
    static final int AUDIO_MODE_CALL_SCREENING = 4;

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
        PHONE_LOCKED,
        CALL,
        AUDIO_FOCUS_LOST,
        OTHER_APP_RECORDING,
        LANGUAGE_CHANGED,
        SILENT_SERVICE,
        MAX_DURATION,
        PREEMPTED,
        ERROR
    }

    enum TapCommand {
        START,
        STOP,
        CANCEL,
        IGNORE_DOUBLE_TAP
    }

    /** Lifecycle owner for a tap-to-talk session (Activity screen or explicit BubbleOwner). */
    interface SessionOwner {
        boolean isActive();
        void addStopListener(Runnable onStop);
        void removeStopListener(Runnable onStop);
    }

    /** Explicit owner for the bubble (which has no Activity). Call {@link #close()} when the bubble closes. */
    static final class BubbleOwner implements SessionOwner {
        private boolean open = true;
        private final CopyOnWriteArrayList<Runnable> stopListeners = new CopyOnWriteArrayList<>();

        @Override
        public boolean isActive() {
            return open;
        }

        @Override
        public void addStopListener(Runnable onStop) {
            if (onStop == null) return;
            if (!open) {
                onStop.run();
                return;
            }
            stopListeners.addIfAbsent(onStop);
        }

        @Override
        public void removeStopListener(Runnable onStop) {
            if (onStop != null) stopListeners.remove(onStop);
        }

        /** Marks the bubble closed and immediately stops any active tap-to-talk session owned by it. */
        void close() {
            if (!open) return;
            open = false;
            for (Runnable r : stopListeners) {
                try {
                    r.run();
                } catch (Exception ignored) {
                }
            }
            stopListeners.clear();
        }
    }

    /** Immutable snapshot of an active audio recording configuration (plain Java for JVM tests). */
    static final class RecordingInfo {
        final int clientUid;
        final boolean silenced;

        RecordingInfo(int clientUid, boolean silenced) {
            this.clientUid = clientUid;
            this.silenced = silenced;
        }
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
        final LanguageSupport languageSupport;
        final boolean supportUnknown;
        final boolean startFailed;

        Snapshot(State state, String words, String language, int errorCode, Action action,
                 String message, StopReason stopReason, String fallbackFrom) {
            this(state, words, language, errorCode, action, message, stopReason, fallbackFrom,
                    LanguageSupport.UNKNOWN, false, false);
        }

        Snapshot(State state, String words, String language, int errorCode, Action action,
                 String message, StopReason stopReason, String fallbackFrom,
                 LanguageSupport languageSupport, boolean supportUnknown, boolean startFailed) {
            this.state = state == null ? State.READY : state;
            this.words = words == null ? "" : words;
            this.language = language == null || language.isEmpty() ? LANG_EN_IN : language;
            this.errorCode = errorCode;
            this.action = action == null ? Action.NONE : action;
            this.message = message == null ? "" : message;
            this.autoSend = false;
            this.stopReason = stopReason;
            this.fallbackFrom = fallbackFrom;
            this.languageSupport = languageSupport == null ? LanguageSupport.UNKNOWN : languageSupport;
            this.supportUnknown = supportUnknown;
            this.startFailed = startFailed;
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

    /**
     * Starting language for tap-to-talk when {@code tap_voice_lang} is not set yet:
     * uses the person's existing SINGLE Buddy voice choice if it is one of en-IN/hi-IN/ta-IN,
     * otherwise falls back to the phone's own language.
     */
    static String initialLanguageTag(String buddyVoiceLangsCsv, String buddyVoiceLang,
                                     String localeLanguage, String localeCountry) {
        String csv = buddyVoiceLangsCsv == null ? "" : buddyVoiceLangsCsv.trim();
        if (!csv.isEmpty()) {
            String[] parts = csv.split(",");
            List<String> nonEmpty = new ArrayList<>();
            for (String p : parts) {
                String clean = p == null ? "" : p.trim();
                if (!clean.isEmpty()) nonEmpty.add(clean);
            }
            if (nonEmpty.size() == 1) {
                String only = normalizeLanguageTag(nonEmpty.get(0));
                if (isSupportedChoice(only)) return only;
                if (buddyVoiceLang != null && !buddyVoiceLang.trim().isEmpty()) {
                    String single = normalizeLanguageTag(buddyVoiceLang);
                    if (isSupportedChoice(single)) return single;
                }
            }
        } else if (buddyVoiceLang != null && !buddyVoiceLang.trim().isEmpty()) {
            String single = normalizeLanguageTag(buddyVoiceLang);
            if (isSupportedChoice(single)) return single;
        }
        return defaultLanguageTag(localeLanguage, localeCountry);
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

    /**
     * Per Android docs, both EXTRA_ENABLE_LANGUAGE_DETECTION and EXTRA_ENABLE_LANGUAGE_SWITCH
     * (and their allowed-language extras) were introduced in API 34 (Android 14).
     * Older versions (including Android 13 / API 33) report {@link MixedSpeechLevel#NONE}.
     */
    static MixedSpeechLevel mixedSpeechLevel(int sdkInt) {
        if (sdkInt >= 34) return MixedSpeechLevel.SWITCH;
        return MixedSpeechLevel.NONE;
    }

    /**
     * Languages passed to the phone's recognizer. For Hindi or Tamil with mixed speech on, English (India) is
     * added so Android 14+ can detect or switch on a best-effort basis when the engine supports it.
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

    /** Refuses EVERY active call mode (ringing, cellular, VoIP, and call screening). */
    static boolean isCallAudioMode(int audioMode) {
        return audioMode == AUDIO_MODE_RINGTONE
                || audioMode == AUDIO_MODE_IN_CALL
                || audioMode == AUDIO_MODE_IN_COMMUNICATION
                || audioMode == AUDIO_MODE_CALL_SCREENING;
    }

    /** Kept for compatibility; {@code startedInCommunication} is ignored because VoIP calls are always refused. */
    static boolean isCallAudioMode(int audioMode, boolean startedInCommunication) {
        return isCallAudioMode(audioMode);
    }

    /**
     * Checks active recording configurations: returns true if Maya's own capture is silenced
     * OR if another app (neither Maya nor the configured speech recognizer service) holds the mic.
     */
    static boolean shouldStopForRecordings(Collection<RecordingInfo> configs, int myUid, int recognizerUid) {
        if (configs == null || configs.isEmpty()) return false;
        for (RecordingInfo info : configs) {
            if (info == null) continue;
            if (info.clientUid == myUid && info.silenced) return true;
            if (info.clientUid != myUid && (recognizerUid <= 0 || info.clientUid != recognizerUid)) {
                return true;
            }
        }
        return false;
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
        private LanguageSupport languageSupport = LanguageSupport.UNKNOWN;
        private boolean supportUnknown;
        private boolean startFailed;

        TapCommand tap(long nowMs) {
            if (state == State.LISTENING || state == State.HEARD) {
                if (nowMs - lastStartTapMs < DOUBLE_TAP_MS) {
                    return TapCommand.IGNORE_DOUBLE_TAP;
                }
                return TapCommand.STOP;
            }
            if (state == State.WORKING) {
                // Finding 7: Stop in WORKING ends immediately and keeps words heard so far.
                return TapCommand.CANCEL;
            }
            return TapCommand.START;
        }

        long beginSession(String lang, long nowMs) {
            return beginSession(lang, nowMs, false);
        }

        long beginSession(String lang, long nowMs, boolean supportUnknown) {
            sessionId++;
            language = normalizeLanguageTag(lang);
            words = "";
            errorCode = 0;
            stopRequested = false;
            stopReason = null;
            fallbackFrom = null;
            startFailed = false;
            this.supportUnknown = supportUnknown;
            lastStartTapMs = nowMs;
            state = State.LISTENING;
            action = Action.STOP;
            return sessionId;
        }

        boolean isCurrent(long id) {
            return id == sessionId && (state == State.LISTENING || state == State.HEARD || state == State.WORKING);
        }

        boolean onReady(long id) {
            return isCurrent(id);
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

        boolean onSilentWatchdog(long id) {
            if (!isCurrent(id)) return false;
            sessionId++;
            stopRequested = false;
            stopReason = StopReason.SILENT_SERVICE;
            state = State.ERROR;
            action = Action.RETRY;
            errorCode = 0;
            return true;
        }

        boolean onMaxDuration(long id) {
            if (!isCurrent(id)) return false;
            sessionId++;
            stopRequested = false;
            stopReason = StopReason.MAX_DURATION;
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
            if (reason == StopReason.CALL
                    || reason == StopReason.AUDIO_FOCUS_LOST
                    || reason == StopReason.OTHER_APP_RECORDING) {
                state = State.BUSY;
                action = Action.RETRY;
            } else {
                state = State.READY;
                action = Action.START;
            }
            return true;
        }

        void setPrecheckState(State newState, Action newAction, StopReason reason) {
            setPrecheckState(newState, newAction, reason, false);
        }

        void setPrecheckState(State newState, Action newAction, StopReason reason, boolean startFailed) {
            sessionId++;
            stopRequested = false;
            stopReason = reason;
            errorCode = 0;
            this.startFailed = startFailed;
            state = newState == null ? State.READY : newState;
            action = newAction == null ? defaultAction(state) : newAction;
        }

        void setLanguage(String tag) {
            language = normalizeLanguageTag(tag);
            fallbackFrom = null;
        }

        void setLanguageSupport(LanguageSupport support) {
            languageSupport = support == null ? LanguageSupport.UNKNOWN : support;
            supportUnknown = support == LanguageSupport.UNKNOWN;
        }

        void setFallbackNotice(String fromTag) {
            fallbackFrom = fromTag;
        }

        void clearWords() {
            words = "";
            errorCode = 0;
            stopReason = null;
            startFailed = false;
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

        boolean supportUnknown() {
            return supportUnknown;
        }

        Snapshot snapshot(String message) {
            return new Snapshot(state, words, language, errorCode, action, message, stopReason,
                    fallbackFrom, languageSupport, supportUnknown, startFailed);
        }
    }

    // ------------------------------------------------------------------ pure-Java controller (JVM tested with fakes)

    interface Clock {
        long nowMs();
    }

    interface Scheduler {
        Object postDelayed(Runnable r, long delayMs);
        void cancel(Object handle);
    }

    interface RecognizerHandle {
        void finish();
        void destroy();
    }

    interface RecognizerCallbacks {
        void onReady();
        void onPartial(String text);
        void onFinal(String text);
        void onError(int errorCode);
        void onEndOfSpeech();
        void onCancelled();
    }

    static final class RecognizerStartResult {
        final RecognizerHandle handle;
        final Voice.StartStatus status;

        RecognizerStartResult(RecognizerHandle handle, Voice.StartStatus status) {
            this.handle = handle;
            this.status = status == null ? Voice.StartStatus.ERROR : status;
        }

        boolean started() {
            return status == Voice.StartStatus.STARTED && handle != null;
        }
    }

    interface RecognizerPort {
        RecognizerStartResult start(String lang, List<String> langs, RecognizerCallbacks callbacks);
    }

    interface EnvPort {
        boolean isLiveVoiceBusy();
        MicPermission micPermission(SessionOwner owner);
        boolean requestMicPermission(SessionOwner owner);
        boolean isRecognitionAvailable();
        boolean isPhoneLocked();
        int audioMode();
        boolean hasOtherActiveRecorder();
        boolean requestAudioFocus(Runnable onFocusLost);
        void abandonAudioFocus();
        void startCaptureWatch(Runnable onOtherRecorder);
        void stopCaptureWatch();
        void startLockWatch(Runnable onLocked);
        void stopLockWatch();
        /** Checks language support (API 33+). Invokes {@code cb} once; returns a cancel handle or null if sync. */
        Object checkSupport(String lang, SupportCallback cb);
        void cancelSupport(Object handle);
        void onChanged(Snapshot snapshot);
        boolean shouldPreflightSupport();
        boolean mixedEnabled();
    }

    /**
     * Plain-Java session controller that enforces owner lifecycle, lock/call/capture guards,
     * audio focus denial handling, silent-service & max-duration watchdogs, cached language preflight,
     * first-tap permission prompt + auto-start on grant, immediate Stop in WORKING, typed start errors,
     * and stopping before language changes.
     */
    static final class Controller {
        final Machine machine = new Machine();
        private final Clock clock;
        private final Scheduler scheduler;
        private final RecognizerPort recognizer;
        private final EnvPort env;

        private RecognizerHandle activeHandle;
        private SessionOwner activeOwner;
        private Runnable activeOwnerStop;
        private SessionOwner probingOwner;
        private Runnable probingOwnerStop;
        private Object activeProbeHandle;
        private long probeGeneration;
        private long activeSessionId;
        private boolean sawAnyCallback;
        private boolean precheckLiveBusy;
        private Object finishTimer;
        private Object silentTimer;
        private Object maxTimer;
        private Object pollTimer;
        private Object probeTimer;
        private SessionOwner pendingPermOwner;
        private final Map<String, SupportCacheEntry> supportCache = new HashMap<>();

        private static final class SupportCacheEntry {
            final LanguageSupport support;
            final long atMs;

            SupportCacheEntry(LanguageSupport support, long atMs) {
                this.support = support;
                this.atMs = atMs;
            }
        }

        Controller(Clock clock, Scheduler scheduler, RecognizerPort recognizer, EnvPort env) {
            this.clock = clock;
            this.scheduler = scheduler;
            this.recognizer = recognizer;
            this.env = env;
        }

        boolean isListening() {
            return activeHandle != null && machine.snapshot("").active();
        }

        boolean isProbing() {
            return activeProbeHandle != null;
        }

        boolean isLiveBusyPrecheck() {
            return precheckLiveBusy;
        }

        void invalidateSupportCache() {
            supportCache.clear();
        }

        void tap(SessionOwner owner) {
            long now = clock.nowMs();
            TapCommand cmd = machine.tap(now);
            if (cmd == TapCommand.IGNORE_DOUBLE_TAP) return;
            if (cmd == TapCommand.CANCEL) {
                cancel(StopReason.USER_TAP);
                return;
            }
            if (cmd == TapCommand.STOP) {
                stop();
                return;
            }
            // First tap from an Activity owner asks for mic permission directly if allowed.
            if (owner != null && owner.isActive() && !env.isPhoneLocked()) {
                MicPermission mp = env.micPermission(owner);
                if (mp == MicPermission.CAN_ASK || mp == MicPermission.DENIED_ONCE) {
                    if (env.requestMicPermission(owner)) {
                        pendingPermOwner = owner;
                        return;
                    }
                }
            }
            start(owner);
        }

        void onMicPermissionResult(boolean granted) {
            SessionOwner owner = pendingPermOwner;
            pendingPermOwner = null;
            if (granted) {
                machine.setPrecheckState(State.READY, Action.START, null);
                emit();
                if (owner != null && owner.isActive() && !env.isPhoneLocked()) {
                    start(owner);
                }
                return;
            }
            MicPermission mp = owner == null ? MicPermission.DENIED_ONCE : env.micPermission(owner);
            if (mp == MicPermission.DENIED_FOREVER) {
                machine.setPrecheckState(State.MIC_DENIED_FOREVER, Action.OPEN_APP_SETTINGS, null);
            } else {
                machine.setPrecheckState(State.MIC_DENIED, Action.ASK_MIC, null);
            }
            emit();
        }

        boolean start(final SessionOwner owner) {
            if (isListening() || isProbing()) {
                cancel(StopReason.PREEMPTED);
            }
            if (owner == null || !owner.isActive()) {
                cancel(StopReason.SCREEN_LEFT);
                return false;
            }
            if (env.isPhoneLocked()) {
                cancel(StopReason.PHONE_LOCKED);
                return false;
            }
            precheckLiveBusy = false;
            if (env.isLiveVoiceBusy()) {
                precheckLiveBusy = true;
                machine.setPrecheckState(State.BUSY, Action.NONE, StopReason.PREEMPTED);
                emit();
                return false;
            }
            MicPermission mp = env.micPermission(owner);
            if (mp != MicPermission.GRANTED) {
                if (mp == MicPermission.DENIED_FOREVER) {
                    machine.setPrecheckState(State.MIC_DENIED_FOREVER, Action.OPEN_APP_SETTINGS, null);
                } else {
                    machine.setPrecheckState(State.MIC_DENIED, Action.ASK_MIC, null);
                }
                emit();
                return false;
            }
            if (!env.isRecognitionAvailable()) {
                machine.setPrecheckState(State.NO_SPEECH_SERVICE, Action.OPEN_LANGUAGE_SETTINGS, null);
                emit();
                return false;
            }
            if (isCallAudioMode(env.audioMode())) {
                machine.setPrecheckState(State.BUSY, Action.RETRY, StopReason.CALL);
                emit();
                return false;
            }
            if (env.hasOtherActiveRecorder()) {
                machine.setPrecheckState(State.BUSY, Action.RETRY, StopReason.OTHER_APP_RECORDING);
                emit();
                return false;
            }

            final String lang = machine.language();
            if (env.shouldPreflightSupport()) {
                SupportCacheEntry cached = supportCache.get(lang);
                long now = clock.nowMs();
                if (cached != null && now - cached.atMs < SUPPORT_CACHE_TTL_MS) {
                    return proceedWithSupport(owner, lang, cached.support);
                }
                return startSupportProbe(owner, lang);
            }
            return proceedWithSupport(owner, lang, LanguageSupport.UNKNOWN);
        }

        private boolean startSupportProbe(final SessionOwner owner, final String lang) {
            cancelProbe();
            final long gen = ++probeGeneration;
            probingOwner = owner;
            probingOwnerStop = () -> {
                if (gen == probeGeneration) cancelProbe();
            };
            owner.addStopListener(probingOwnerStop);
            env.startLockWatch(() -> {
                if (gen == probeGeneration) cancelProbe();
            });
            probeTimer = scheduler.postDelayed(() -> {
                if (gen != probeGeneration) return;
                cancelProbe();
                cacheSupport(lang, LanguageSupport.UNKNOWN);
                if (owner.isActive() && !env.isPhoneLocked()) {
                    proceedWithSupport(owner, lang, LanguageSupport.UNKNOWN);
                }
            }, SUPPORT_PROBE_TIMEOUT_MS);
            Object handle = env.checkSupport(lang, (tag, support) -> {
                if (gen != probeGeneration) return;
                cancelProbe();
                cacheSupport(lang, support);
                if (owner.isActive() && !env.isPhoneLocked()) {
                    proceedWithSupport(owner, lang, support);
                }
            });
            if (gen == probeGeneration) {
                activeProbeHandle = handle;
                return false;
            }
            return isListening();
        }

        private void cacheSupport(String lang, LanguageSupport support) {
            supportCache.put(lang, new SupportCacheEntry(support, clock.nowMs()));
        }

        private void cancelProbe() {
            probeGeneration++;
            if (probeTimer != null) {
                scheduler.cancel(probeTimer);
                probeTimer = null;
            }
            if (activeProbeHandle != null) {
                Object h = activeProbeHandle;
                activeProbeHandle = null;
                env.cancelSupport(h);
            }
            if (probingOwner != null && probingOwnerStop != null) {
                probingOwner.removeStopListener(probingOwnerStop);
            }
            probingOwner = null;
            probingOwnerStop = null;
            env.stopLockWatch();
        }

        private boolean proceedWithSupport(SessionOwner owner, String lang, LanguageSupport support) {
            machine.setLanguageSupport(support);
            if (support == LanguageSupport.DOWNLOADING || support == LanguageSupport.NOT_DOWNLOADED
                    || support == LanguageSupport.MISSING) {
                Action act = support == LanguageSupport.DOWNLOADING ? Action.RETRY : Action.OPEN_LANGUAGE_SETTINGS;
                machine.setPrecheckState(State.LANGUAGE_MISSING, act, null);
                emit();
                return false;
            }
            return launchRecognizer(owner, lang, support == LanguageSupport.UNKNOWN);
        }

        private boolean launchRecognizer(final SessionOwner owner, String lang, boolean supportUnknown) {
            // Re-check owner, lock, call, and capture guards right before opening the mic.
            if (!owner.isActive()) {
                cancel(StopReason.SCREEN_LEFT);
                return false;
            }
            if (env.isPhoneLocked()) {
                cancel(StopReason.PHONE_LOCKED);
                return false;
            }
            if (isCallAudioMode(env.audioMode())) {
                machine.setPrecheckState(State.BUSY, Action.RETRY, StopReason.CALL);
                emit();
                return false;
            }
            if (env.hasOtherActiveRecorder()) {
                machine.setPrecheckState(State.BUSY, Action.RETRY, StopReason.OTHER_APP_RECORDING);
                emit();
                return false;
            }
            // Refuse to listen when audio focus is denied.
            if (!env.requestAudioFocus(() -> cancel(StopReason.AUDIO_FOCUS_LOST))) {
                machine.setPrecheckState(State.BUSY, Action.RETRY, StopReason.AUDIO_FOCUS_LOST);
                emit();
                return false;
            }

            List<String> langs = mixedLanguages(lang, env.mixedEnabled());
            final long id = machine.beginSession(lang, clock.nowMs(), supportUnknown);
            activeSessionId = id;
            sawAnyCallback = false;

            RecognizerStartResult res = recognizer.start(lang, langs, new RecognizerCallbacks() {
                @Override
                public void onReady() {
                    if (!machine.isCurrent(id)) return;
                    cancelSilentTimer();
                    sawAnyCallback = true;
                    if (machine.onReady(id)) emit();
                }

                @Override
                public void onPartial(String text) {
                    if (!machine.isCurrent(id)) return;
                    cancelSilentTimer();
                    sawAnyCallback = true;
                    if (machine.onPartial(id, text)) emit();
                }

                @Override
                public void onFinal(String text) {
                    if (!machine.isCurrent(id)) return;
                    sawAnyCallback = true;
                    if (machine.onFinal(id, text)) {
                        teardownSession(false);
                        emit();
                    }
                }

                @Override
                public void onError(int errorCode) {
                    if (!machine.isCurrent(id)) return;
                    sawAnyCallback = true;
                    if (machine.onError(id, errorCode)) {
                        teardownSession(false);
                        emit();
                    }
                }

                @Override
                public void onEndOfSpeech() {
                    if (!machine.isCurrent(id)) return;
                    cancelSilentTimer();
                    sawAnyCallback = true;
                    if (machine.onEndOfSpeech(id)) {
                        armFinishTimer(id);
                        emit();
                    }
                }

                @Override
                public void onCancelled() {
                    if (!machine.isCurrent(id)) return;
                    machine.cancelNow(StopReason.PREEMPTED);
                    teardownSession(false);
                    emit();
                }
            });

            if (!res.started()) {
                env.abandonAudioFocus();
                switch (res.status) {
                    case NO_SERVICE:
                        machine.setPrecheckState(State.NO_SPEECH_SERVICE, Action.OPEN_LANGUAGE_SETTINGS, StopReason.ERROR, true);
                        break;
                    case LIVE_VOICE_BUSY:
                        precheckLiveBusy = true;
                        machine.setPrecheckState(State.BUSY, Action.NONE, StopReason.PREEMPTED, true);
                        break;
                    case BUSY:
                        machine.setPrecheckState(State.BUSY, Action.RETRY, StopReason.ERROR, true);
                        break;
                    case MIC_DENIED:
                        machine.setPrecheckState(State.MIC_DENIED, Action.ASK_MIC, StopReason.ERROR, true);
                        break;
                    case ERROR:
                    default:
                        machine.setPrecheckState(State.ERROR, Action.RETRY, StopReason.ERROR, true);
                        break;
                }
                emit();
                return false;
            }

            activeHandle = res.handle;
            activeOwner = owner;
            activeOwnerStop = () -> {
                if (activeSessionId == id && isListening()) {
                    cancel(StopReason.SCREEN_LEFT);
                }
            };
            owner.addStopListener(activeOwnerStop);
            env.startLockWatch(() -> {
                if (activeSessionId == id && isListening()) {
                    cancel(StopReason.PHONE_LOCKED);
                }
            });
            env.startCaptureWatch(() -> {
                if (activeSessionId == id && isListening()) {
                    cancel(StopReason.OTHER_APP_RECORDING);
                }
            });
            silentTimer = scheduler.postDelayed(() -> {
                if (!sawAnyCallback && machine.onSilentWatchdog(id)) {
                    teardownSession(true);
                    emit();
                }
            }, SILENT_SERVICE_WATCHDOG_MS);
            maxTimer = scheduler.postDelayed(() -> {
                if (machine.onMaxDuration(id)) {
                    teardownSession(true);
                    emit();
                }
            }, MAX_SESSION_MS);
            schedulePoll(id);
            emit();
            return true;
        }

        private void schedulePoll(final long id) {
            pollTimer = scheduler.postDelayed(() -> {
                if (!machine.isCurrent(id)) return;
                if (activeOwner == null || !activeOwner.isActive()) {
                    cancel(StopReason.SCREEN_LEFT);
                    return;
                }
                if (env.isPhoneLocked()) {
                    cancel(StopReason.PHONE_LOCKED);
                    return;
                }
                if (isCallAudioMode(env.audioMode())) {
                    cancel(StopReason.CALL);
                    return;
                }
                if (env.hasOtherActiveRecorder()) {
                    cancel(StopReason.OTHER_APP_RECORDING);
                    return;
                }
                schedulePoll(id);
            }, CALL_POLL_MS);
        }

        private void armFinishTimer(final long id) {
            if (finishTimer != null) scheduler.cancel(finishTimer);
            finishTimer = scheduler.postDelayed(() -> {
                if (machine.onFinishTimeout(id)) {
                    teardownSession(true);
                    emit();
                }
            }, FINISHING_TIMEOUT_MS);
        }

        private void cancelSilentTimer() {
            if (silentTimer != null) {
                scheduler.cancel(silentTimer);
                silentTimer = null;
            }
        }

        void stop() {
            if (activeHandle == null) return;
            if (machine.state() == State.WORKING) {
                // Finding 7: Stop in WORKING ends immediately and keeps words heard so far.
                cancel(StopReason.USER_TAP);
                return;
            }
            long id = machine.sessionId();
            if (machine.requestFinish(id)) {
                armFinishTimer(id);
                activeHandle.finish();
                emit();
            }
        }

        void cancel(StopReason reason) {
            cancelProbe();
            precheckLiveBusy = false;
            boolean hadActive = activeHandle != null;
            machine.cancelNow(reason == null ? StopReason.SCREEN_LEFT : reason);
            if (hadActive) {
                teardownSession(true);
            } else {
                env.abandonAudioFocus();
            }
            emit();
        }

        void changeLanguage(String tag) {
            String norm = normalizeLanguageTag(tag);
            if (!isSupportedChoice(norm)) return;
            // Finding 9: stop active session first, keep words, never restart automatically.
            if (isListening() || isProbing()) {
                cancel(StopReason.LANGUAGE_CHANGED);
            }
            machine.setLanguage(norm);
            SupportCacheEntry cached = supportCache.get(norm);
            machine.setLanguageSupport(cached != null ? cached.support : LanguageSupport.UNKNOWN);
            if (machine.state() == State.LANGUAGE_MISSING) {
                machine.setPrecheckState(State.READY, Action.START, null);
            }
            emit();
        }

        void changeMixedSpeech() {
            // Finding 9: stop active session first, keep words, never restart automatically.
            if (isListening() || isProbing()) {
                cancel(StopReason.LANGUAGE_CHANGED);
            }
            emit();
        }

        void clear() {
            precheckLiveBusy = false;
            machine.clearWords();
            emit();
        }

        private void teardownSession(boolean destroyRecognizer) {
            cancelSilentTimer();
            if (finishTimer != null) {
                scheduler.cancel(finishTimer);
                finishTimer = null;
            }
            if (maxTimer != null) {
                scheduler.cancel(maxTimer);
                maxTimer = null;
            }
            if (pollTimer != null) {
                scheduler.cancel(pollTimer);
                pollTimer = null;
            }
            if (activeOwner != null && activeOwnerStop != null) {
                activeOwner.removeStopListener(activeOwnerStop);
            }
            activeOwner = null;
            activeOwnerStop = null;
            env.stopCaptureWatch();
            env.stopLockWatch();
            env.abandonAudioFocus();
            RecognizerHandle h = activeHandle;
            activeHandle = null;
            if (destroyRecognizer && h != null) {
                h.destroy();
            }
        }

        private void emit() {
            env.onChanged(machine.snapshot(""));
        }
    }

    // ------------------------------------------------------------------ Android facade (no views)

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private static Context appCtx;
    private static AudioManager audioManager;
    private static AudioFocusRequest focusRequest;
    private static AudioManager.AudioRecordingCallback recordingCallback;
    private static BroadcastReceiver screenOffReceiver;
    private static Runnable activeCaptureStop;
    private static Runnable activeLockStop;
    private static WeakReference<Activity> pendingPermActivity;
    private static final Map<Activity, ActivityOwner> activityOwners = new HashMap<>();

    private static final Scheduler androidScheduler = new Scheduler() {
        @Override
        public Object postDelayed(Runnable r, long delayMs) {
            main.postDelayed(r, delayMs);
            return r;
        }

        @Override
        public void cancel(Object handle) {
            if (handle instanceof Runnable) main.removeCallbacks((Runnable) handle);
        }
    };

    private static final RecognizerPort androidRecognizer = (lang, langs, callbacks) -> {
        Context app = appCtx;
        Voice.StartResult res = Voice.startTapToTalkDetailed(app, lang, new ArrayList<>(langs),
                new Voice.TapListener() {
                    @Override public void onReady() { callbacks.onReady(); }
                    @Override public void onPartial(String text) { callbacks.onPartial(text); }
                    @Override public void onFinal(String text) { callbacks.onFinal(text); }
                    @Override public void onError(int errorCode) { callbacks.onError(errorCode); }
                    @Override public void onEndOfSpeech() { callbacks.onEndOfSpeech(); }
                    @Override public void onLevel(float level) {}
                    @Override public void onCancelled() { callbacks.onCancelled(); }
                });
        if (!res.started()) {
            return new RecognizerStartResult(null, res.status);
        }
        final Object token = res.token;
        return new RecognizerStartResult(new RecognizerHandle() {
            @Override
            public void finish() {
                Voice.finishTapToTalk(token);
            }

            @Override
            public void destroy() {
                Voice.cancelTapToTalk(token);
            }
        }, Voice.StartStatus.STARTED);
    };

    private static final EnvPort androidEnv = new EnvPort() {
        @Override
        public boolean isLiveVoiceBusy() {
            return CodexLive.on();
        }

        @Override
        public MicPermission micPermission(SessionOwner owner) {
            Context c = appCtx;
            if (owner instanceof ActivityOwner) {
                Activity a = ((ActivityOwner) owner).activity();
                if (a != null) return TapToTalk.micPermission(a);
            }
            if (c == null) return MicPermission.CAN_ASK;
            return Voice.micAllowed(c) ? MicPermission.GRANTED : MicPermission.CAN_ASK;
        }

        @Override
        public boolean requestMicPermission(SessionOwner owner) {
            if (!(owner instanceof ActivityOwner)) return false;
            Activity a = ((ActivityOwner) owner).activity();
            if (a == null || a.isFinishing() || a.isDestroyed()) return false;
            pendingPermActivity = new WeakReference<>(a);
            TapToTalk.requestMicPermission(a, MIC_REQUEST_CODE);
            return true;
        }

        @Override
        public boolean isRecognitionAvailable() {
            return appCtx != null && SpeechRecognizer.isRecognitionAvailable(appCtx);
        }

        @Override
        public boolean isPhoneLocked() {
            if (appCtx == null) return false;
            try {
                KeyguardManager km = appCtx.getSystemService(KeyguardManager.class);
                return km != null && km.isKeyguardLocked();
            } catch (Exception ignored) {
                return false;
            }
        }

        @Override
        public int audioMode() {
            if (audioManager == null && appCtx != null) {
                audioManager = (AudioManager) appCtx.getSystemService(Context.AUDIO_SERVICE);
            }
            if (audioManager == null) return AUDIO_MODE_NORMAL;
            try {
                return audioManager.getMode();
            } catch (Exception ignored) {
                return AUDIO_MODE_NORMAL;
            }
        }

        @Override
        public boolean hasOtherActiveRecorder() {
            if (Build.VERSION.SDK_INT < 24 || appCtx == null) return false;
            try {
                if (audioManager == null) {
                    audioManager = (AudioManager) appCtx.getSystemService(Context.AUDIO_SERVICE);
                }
                if (audioManager == null) return false;
                List<AudioRecordingConfiguration> raw = audioManager.getActiveRecordingConfigurations();
                return checkRecordingConfigs(raw, appCtx);
            } catch (Exception ignored) {
                return false;
            }
        }

        @Override
        public boolean requestAudioFocus(final Runnable onFocusLost) {
            if (appCtx == null) return false;
            if (audioManager == null) {
                audioManager = (AudioManager) appCtx.getSystemService(Context.AUDIO_SERVICE);
            }
            if (audioManager == null) return true;
            try {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build();
                focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                        .setAudioAttributes(attrs)
                        .setOnAudioFocusChangeListener(change -> {
                            if (isAudioFocusLost(change) && onFocusLost != null) onFocusLost.run();
                        }, main)
                        .build();
                return audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            } catch (Exception ignored) {
                return false;
            }
        }

        @Override
        public void abandonAudioFocus() {
            if (audioManager != null && focusRequest != null) {
                try {
                    audioManager.abandonAudioFocusRequest(focusRequest);
                } catch (Exception ignored) {
                }
            }
            focusRequest = null;
        }

        @Override
        public void startCaptureWatch(final Runnable onOtherRecorder) {
            if (Build.VERSION.SDK_INT < 24 || appCtx == null) return;
            stopCaptureWatch();
            activeCaptureStop = onOtherRecorder;
            try {
                if (audioManager == null) {
                    audioManager = (AudioManager) appCtx.getSystemService(Context.AUDIO_SERVICE);
                }
                if (audioManager == null) return;
                recordingCallback = new AudioManager.AudioRecordingCallback() {
                    @Override
                    public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs) {
                        if (activeCaptureStop != null && checkRecordingConfigs(configs, appCtx)) {
                            activeCaptureStop.run();
                        }
                    }
                };
                audioManager.registerAudioRecordingCallback(recordingCallback, main);
            } catch (Exception ignored) {
                recordingCallback = null;
            }
        }

        @Override
        public void stopCaptureWatch() {
            activeCaptureStop = null;
            if (Build.VERSION.SDK_INT >= 24 && audioManager != null && recordingCallback != null) {
                try {
                    audioManager.unregisterAudioRecordingCallback(recordingCallback);
                } catch (Exception ignored) {
                }
            }
            recordingCallback = null;
        }

        @Override
        public void startLockWatch(final Runnable onLocked) {
            if (appCtx == null) return;
            stopLockWatch();
            activeLockStop = onLocked;
            try {
                screenOffReceiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context context, Intent intent) {
                        if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction()) && activeLockStop != null) {
                            activeLockStop.run();
                        }
                    }
                };
                IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
                appCtx.registerReceiver(screenOffReceiver, f);
            } catch (Exception ignored) {
                screenOffReceiver = null;
            }
        }

        @Override
        public void stopLockWatch() {
            activeLockStop = null;
            if (appCtx != null && screenOffReceiver != null) {
                try {
                    appCtx.unregisterReceiver(screenOffReceiver);
                } catch (Exception ignored) {
                }
            }
            screenOffReceiver = null;
        }

        @Override
        public Object checkSupport(String lang, final SupportCallback cb) {
            if (appCtx == null || Build.VERSION.SDK_INT < 33) {
                cb.onResult(lang, LanguageSupport.UNKNOWN);
                return null;
            }
            final SpeechRecognizer probe;
            try {
                probe = SpeechRecognizer.createSpeechRecognizer(appCtx);
            } catch (Exception e) {
                cb.onResult(lang, LanguageSupport.UNKNOWN);
                return null;
            }
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang);
            try {
                probe.checkRecognitionSupport(intent, main::post, new RecognitionSupportCallback() {
                    @Override
                    public void onSupportResult(RecognitionSupport rs) {
                        try {
                            LanguageSupport result = classifyLanguageSupport(
                                    lang, true,
                                    rs.getOnlineLanguages(),
                                    rs.getInstalledOnDeviceLanguages(),
                                    rs.getSupportedOnDeviceLanguages(),
                                    rs.getPendingOnDeviceLanguages());
                            cb.onResult(lang, result);
                        } finally {
                            safeDestroy(probe);
                        }
                    }

                    @Override
                    public void onError(int error) {
                        safeDestroy(probe);
                        cb.onResult(lang, LanguageSupport.UNKNOWN);
                    }
                });
                return probe;
            } catch (Exception e) {
                safeDestroy(probe);
                cb.onResult(lang, LanguageSupport.UNKNOWN);
                return null;
            }
        }

        @Override
        public void cancelSupport(Object handle) {
            if (handle instanceof SpeechRecognizer) {
                safeDestroy((SpeechRecognizer) handle);
            }
        }

        @Override
        public void onChanged(Snapshot snapshot) {
            notifyChanged(appCtx);
        }

        @Override
        public boolean shouldPreflightSupport() {
            return Build.VERSION.SDK_INT >= 33;
        }

        @Override
        public boolean mixedEnabled() {
            return appCtx != null && Prefs.tapVoiceMixed(appCtx);
        }
    };

    private static final Controller controller =
            new Controller(SystemClock::uptimeMillis, androidScheduler, androidRecognizer, androidEnv);

    /** Activity-backed owner that stops listening automatically on pause, stop, or destroy. */
    private static final class ActivityOwner implements SessionOwner, Application.ActivityLifecycleCallbacks {
        private final WeakReference<Activity> ref;
        private final Application app;
        private final CopyOnWriteArrayList<Runnable> stopListeners = new CopyOnWriteArrayList<>();
        private boolean registered;

        ActivityOwner(Activity a) {
            this.ref = new WeakReference<>(a);
            this.app = a.getApplication();
        }

        Activity activity() {
            return ref.get();
        }

        @Override
        public boolean isActive() {
            Activity a = ref.get();
            if (a == null || a.isFinishing() || a.isDestroyed()) return false;
            return !androidEnv.isPhoneLocked();
        }

        @Override
        public void addStopListener(Runnable onStop) {
            if (onStop == null) return;
            if (!isActive()) {
                onStop.run();
                return;
            }
            stopListeners.addIfAbsent(onStop);
            if (!registered && app != null) {
                app.registerActivityLifecycleCallbacks(this);
                registered = true;
            }
        }

        @Override
        public void removeStopListener(Runnable onStop) {
            if (onStop != null) stopListeners.remove(onStop);
            if (stopListeners.isEmpty() && registered && app != null) {
                app.unregisterActivityLifecycleCallbacks(this);
                registered = false;
            }
        }

        private void fireStop() {
            for (Runnable r : stopListeners) {
                try {
                    r.run();
                } catch (Exception ignored) {
                }
            }
            stopListeners.clear();
            if (registered && app != null) {
                app.unregisterActivityLifecycleCallbacks(this);
                registered = false;
            }
        }

        @Override public void onActivityPaused(Activity a) { if (a == ref.get()) fireStop(); }
        @Override public void onActivityStopped(Activity a) { if (a == ref.get()) fireStop(); }
        @Override
        public void onActivityDestroyed(Activity a) {
            if (a == ref.get()) {
                fireStop();
                activityOwners.remove(a);
            }
        }
        @Override public void onActivityCreated(Activity a, Bundle b) {}
        @Override public void onActivityStarted(Activity a) {}
        @Override public void onActivityResumed(Activity a) {}
        @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
    }

    private TapToTalk() {
    }

    /** Returns a lifecycle-bound owner for an Activity (auto-cancels on pause/stop/destroy/lock). Main thread. */
    static SessionOwner owner(Activity activity) {
        if (activity == null) return null;
        ActivityOwner existing = activityOwners.get(activity);
        if (existing != null) return existing;
        ActivityOwner created = new ActivityOwner(activity);
        activityOwners.put(activity, created);
        return created;
    }

    /** Creates an explicit owner for the bubble (call {@link BubbleOwner#close()} when the bubble closes). */
    static BubbleOwner createBubbleOwner() {
        return new BubbleOwner();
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
        if (c != null) {
            appCtx = c.getApplicationContext();
            ensureLanguageLoaded(appCtx);
        }
        Snapshot raw = controller.machine.snapshot("");
        return controller.machine.snapshot(resolveMessage(c, raw));
    }

    static String words() {
        return controller.machine.words();
    }

    static boolean listening() {
        return controller.isListening();
    }

    /** Tap-to-talk's own language choice (separate from Buddy's voice_lang / voice_langs). */
    static String language(Context c) {
        if (c != null) {
            appCtx = c.getApplicationContext();
            ensureLanguageLoaded(appCtx);
        }
        return controller.machine.language();
    }

    /** Sets and remembers tap-to-talk's own language. Stops any active session first without restarting. */
    static void setLanguage(Context c, String tag) {
        String norm = normalizeLanguageTag(tag);
        if (!isSupportedChoice(norm)) return;
        if (c != null) {
            appCtx = c.getApplicationContext();
            Prefs.setTapVoiceLang(appCtx, norm);
        }
        controller.changeLanguage(norm);
    }

    static boolean mixedSpeech(Context c) {
        return c != null && Prefs.tapVoiceMixed(c);
    }

    /** Sets and remembers tap-to-talk's own mixed-speech flag. Stops any active session first without restarting. */
    static void setMixedSpeech(Context c, boolean on) {
        if (c != null) {
            appCtx = c.getApplicationContext();
            Prefs.setTapVoiceMixed(appCtx, on);
        }
        controller.changeMixedSpeech();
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

    /** Call from the Activity's permission callback; starts listening right away if granted and still visible. */
    static void onMicPermissionResult(Activity a, boolean granted) {
        if (a != null) appCtx = a.getApplicationContext();
        Activity pending = pendingPermActivity == null ? null : pendingPermActivity.get();
        pendingPermActivity = null;
        if (pending != null && pending != a) return;
        controller.onMicPermissionResult(granted);
    }

    /** Tap handler for an Activity screen: auto-cancels on pause/stop/destroy/lock and asks mic on first tap. */
    static void tap(Activity activity) {
        if (activity == null) return;
        appCtx = activity.getApplicationContext();
        ensureLanguageLoaded(appCtx);
        controller.tap(owner(activity));
    }

    /** Tap handler with an explicit owner (for Bubble, use {@link #createBubbleOwner()}). */
    static void tap(SessionOwner owner, Context c) {
        if (c != null) {
            appCtx = c.getApplicationContext();
            ensureLanguageLoaded(appCtx);
        }
        controller.tap(owner);
    }

    /** Starts listening for an Activity screen. Auto-cancels when the screen leaves or phone locks. */
    static boolean start(Activity activity) {
        if (activity == null) return false;
        appCtx = activity.getApplicationContext();
        ensureLanguageLoaded(appCtx);
        return controller.start(owner(activity));
    }

    /** Starts listening for an explicit owner (screen or BubbleOwner). */
    static boolean start(SessionOwner owner, Context c) {
        if (c != null) {
            appCtx = c.getApplicationContext();
            ensureLanguageLoaded(appCtx);
        }
        return controller.start(owner);
    }

    /** Second tap: stops listening gracefully in LISTENING/HEARD, or stops immediately in WORKING. */
    static void stop(Context c) {
        if (c != null) appCtx = c.getApplicationContext();
        controller.stop();
    }

    /** Immediately cancels listening/probing and releases the microphone. Words heard so far stay in memory. */
    static void cancel(Context c, StopReason reason) {
        if (c != null) appCtx = c.getApplicationContext();
        controller.cancel(reason);
    }

    /** Clears kept words and resets error state to READY. Main thread. */
    static void clear(Context c) {
        if (c != null) appCtx = c.getApplicationContext();
        controller.clear();
    }

    /**
     * Checks whether the phone's speech service supports the given language (API 33+) with a timeout
     * so a silent engine never leaks a SpeechRecognizer. On API &lt; 33 returns {@link LanguageSupport#UNKNOWN}.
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
        final boolean[] done = {false};
        final Runnable timeout = () -> {
            if (done[0]) return;
            done[0] = true;
            safeDestroy(probe);
            cb.onResult(norm, LanguageSupport.UNKNOWN);
        };
        main.postDelayed(timeout, SUPPORT_PROBE_TIMEOUT_MS);
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, norm)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, norm);
        try {
            probe.checkRecognitionSupport(intent, main::post, new RecognitionSupportCallback() {
                @Override
                public void onSupportResult(RecognitionSupport rs) {
                    if (done[0]) return;
                    done[0] = true;
                    main.removeCallbacks(timeout);
                    try {
                        LanguageSupport result = classifyLanguageSupport(
                                norm, true,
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
                    if (done[0]) return;
                    done[0] = true;
                    main.removeCallbacks(timeout);
                    safeDestroy(probe);
                    cb.onResult(norm, LanguageSupport.UNKNOWN);
                }
            });
        } catch (Exception e) {
            if (!done[0]) {
                done[0] = true;
                main.removeCallbacks(timeout);
                safeDestroy(probe);
                cb.onResult(norm, LanguageSupport.UNKNOWN);
            }
        }
    }

    /** Triggers download of a missing on-device speech pack (API 33+), else opens phone voice settings. */
    static void downloadLanguagePack(Context c, String langTag) {
        if (c == null) return;
        String norm = normalizeLanguageTag(langTag);
        controller.invalidateSupportCache();
        if (Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isRecognitionAvailable(c) && !listening()) {
            SpeechRecognizer probe = null;
            try {
                probe = SpeechRecognizer.createSpeechRecognizer(c.getApplicationContext());
                Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, norm)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, norm);
                probe.triggerModelDownload(intent);
                final SpeechRecognizer toDestroy = probe;
                main.postDelayed(() -> safeDestroy(toDestroy), 5_000L);
                return;
            } catch (Exception ignored) {
                safeDestroy(probe);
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
        if (c == null) return;
        if (Prefs.hasTapVoiceLang(c)) {
            String stored = normalizeLanguageTag(Prefs.tapVoiceLang(c));
            if (isSupportedChoice(stored) && !stored.equals(controller.machine.language())) {
                controller.machine.setLanguage(stored);
            }
            return;
        }
        Locale loc = Locale.getDefault();
        String buddyCsv = Prefs.voiceLangs(c);
        String buddySingle = Prefs.hasVoiceLang(c) ? Prefs.voiceLang(c) : "";
        String inferred = initialLanguageTag(buddyCsv, buddySingle, loc.getLanguage(), loc.getCountry());
        if (!inferred.equals(controller.machine.language())) {
            controller.machine.setLanguage(inferred);
        }
    }

    private static boolean checkRecordingConfigs(List<AudioRecordingConfiguration> raw, Context c) {
        if (Build.VERSION.SDK_INT < 24 || raw == null || raw.isEmpty()) return false;
        int myUid = Process.myUid();
        int recUid = Voice.defaultRecognizerUid(c);
        List<RecordingInfo> infos = new ArrayList<>(raw.size());
        for (AudioRecordingConfiguration cfg : raw) {
            if (cfg == null) continue;
            boolean silenced = Build.VERSION.SDK_INT >= 29 && cfg.isClientSilenced();
            int uid = myUid;
            try {
                java.lang.reflect.Method m = cfg.getClass().getMethod("getClientUid");
                Object v = m.invoke(cfg);
                if (v instanceof Integer) uid = (Integer) v;
            } catch (Exception ignored) {
                // If UID cannot be read on this ROM, fall back to silence-only check.
            }
            infos.add(new RecordingInfo(uid, silenced));
        }
        return shouldStopForRecordings(infos, myUid, recUid);
    }

    private static void safeDestroy(SpeechRecognizer r) {
        if (r == null) return;
        try {
            r.destroy();
        } catch (Exception ignored) {
        }
    }

    private static void notifyChanged(Context c) {
        Snapshot raw = controller.machine.snapshot("");
        Snapshot snap = controller.machine.snapshot(resolveMessage(c, raw));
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
                if (controller.isLiveBusyPrecheck()) return c.getString(R.string.maya_voice_state_busy_live);
                if (s.stopReason == StopReason.CALL) return c.getString(R.string.maya_voice_state_busy_call);
                if (s.stopReason == StopReason.AUDIO_FOCUS_LOST
                        || s.stopReason == StopReason.OTHER_APP_RECORDING) {
                    return c.getString(R.string.maya_voice_state_busy_other_app);
                }
                return c.getString(R.string.maya_voice_state_busy);
            case LANGUAGE_MISSING:
                if (s.languageSupport == LanguageSupport.DOWNLOADING) {
                    return c.getString(R.string.maya_voice_state_lang_downloading, langLabel);
                }
                if (s.languageSupport == LanguageSupport.NOT_DOWNLOADED) {
                    return c.getString(R.string.maya_voice_state_lang_not_downloaded, langLabel);
                }
                if (s.errorCode == ERR_LANGUAGE_NOT_SUPPORTED || s.languageSupport == LanguageSupport.MISSING) {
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
                if (s.stopReason == StopReason.SILENT_SERVICE) {
                    return c.getString(R.string.maya_voice_state_silent_service);
                }
                if (s.startFailed) {
                    if (s.supportUnknown) {
                        return c.getString(R.string.maya_voice_state_lang_unknown_failed, langLabel);
                    }
                    return c.getString(R.string.maya_voice_state_start_failed);
                }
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
