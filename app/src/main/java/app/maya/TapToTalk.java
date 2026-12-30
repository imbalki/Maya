package app.maya;

import android.app.Activity;
import android.app.Application;
import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.media.AudioRecordingConfiguration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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
import java.util.WeakHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Tap-to-talk API for Maya's new screens (Home, chat, bubble), using the phone's own speech service
 * with no key and no account. No Android views are referenced here.
 *
 * <p>A session goes on through normal pauses: when the speech service ends a run by itself, another is started and
 * the words are joined. It ends when the person taps again, or has been silent ({@link MicRules#quietTooLong}), or
 * on a real error. Words from a session ended by a tap or by silence are handed out once ({@link #takeSpoken}).
 *
 * <p>Privacy: spoken text is never logged or persisted. It lives only in memory until cleared or replaced
 * by the next session, and {@link Snapshot#autoSend} is always {@code false} so the person always reviews
 * and sends the text themselves.
 *
 * <p>Lifecycle: every listening session MUST belong to a {@link SessionOwner}:
 * <ul>
 *   <li>Screens call {@link #tap(Activity)} / {@link #start(Activity)} (backed by {@link #owner(Activity)}).
 *       Listening starts ONLY when that same Activity is resumed and in front (never merely non-destroyed).
 *       The permission dialog's own pause keeps the permission wait alive until resume, while leaving the app,
 *       locking the phone, closing/rotating the Activity, or exceeding {@link #PERM_WAIT_TIMEOUT_MS} cancels it.</li>
 *   <li>The bubble (which has no Activity) creates a {@link BubbleOwner} via {@link #createBubbleOwner()} and
 *       calls {@link BubbleOwner#close()} when the bubble closes.</li>
 * </ul>
 *
 * <p><b>Permission answer for screens (exact calls):</b> a screen that calls {@link #tap(Activity)} must, in
 * its {@code Activity.onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults)},
 * when {@code requestCode == TapToTalk.MIC_REQUEST_CODE} (4401), call
 * {@code TapToTalk.onMicPermissionResult(this, granted)} where {@code granted} is
 * {@code grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED} for
 * {@code Manifest.permission.RECORD_AUDIO}. Forward the answer whether granted or denied and even if the
 * screen is pausing or leaving; do not call {@link #start(Activity)} yourself for that answer. For a
 * snapshot action: {@link Action#OPEN_APP_SETTINGS} calls {@link #openAppSettings(Context)},
 * {@link Action#OPEN_LANGUAGE_SETTINGS} calls {@link #openLanguageSettings(Context)}, {@link Action#ASK_MIC}
 * calls {@link #tap(Activity)} again, and {@link Action#RETRY} calls {@link #tap(Activity)} or
 * {@link #start(SessionOwner, Context)} again. A {@link BubbleOwner} has no Activity to ask the system
 * permission question: when microphone permission is missing its action is
 * {@link Action#OPEN_APP_SETTINGS} with the matching sentence "Microphone access is turned off. Open app
 * settings to allow it." (never "tap the mic to allow it"); call {@link #openAppSettings(Context)} for it.
 *
 * <p>Other recorders: Maya uses ONLY public {@link AudioRecordingConfiguration} facts (count,
 * {@code isClientSilenced}, {@code getClientAudioSource}) — never hidden APIs or reflection, and a changed
 * session id proves nothing. Before launch, a non-wake-word recording already running gives the busy
 * sentence once with {@link Action#RETRY}; a second tap within {@link #BUSY_RETRY_OVERRIDE_MS} (15 s) tries
 * anyway so a phone whose wake word is always recording can still be used. A late first recording is normal.
 * During a session, two non-wake-word recordings, or the only one being silenced, end the session only when
 * that state stays for {@link #RECORDER_CONFLICT_GRACE_MS} (1.5 s) without a break; Android itself silences
 * the loser, and the silenced rule then ends the session.
 *
 * <p>Watchdogs:
 * <ul>
 *   <li>{@link #SILENT_SERVICE_WATCHDOG_MS} (10 s) from session start if the speech service sends no callback.</li>
 *   <li>{@link #MAX_SESSION_MS} (3 min) total duration cap: finishes gracefully like Stop and waits for the final result.</li>
 *   <li>{@link #FINISHING_TIMEOUT_MS} (6 s) after Stop, end of speech, or the 60 s cap: Maya stays in
 *       {@link State#WORKING} ("finishing") while Voice still counts the recognizer active, so nothing else
 *       can speak or listen. A tap on Stop ends that wait at once. When the wait ends, the recognizer is
 *       cancelled and destroyed, the words heard so far are kept, and {@link Snapshot#possiblyCutShort} is
 *       set. From that moment no callback changes the words (no late final is accepted).</li>
 *   <li>{@link #SUPPORT_PROBE_TIMEOUT_MS} (2.5 s) for the API 33+ language support preflight probe.</li>
 *   <li>{@link #PERM_WAIT_TIMEOUT_MS} (60 s) for waiting on the system microphone permission dialog.</li>
 * </ul>
 *
 * <p>Thread contract: all state mutations and public methods run on the main thread. Plain-Java helpers,
 * {@link OwnerState}, {@link Machine}, and {@link Controller} are thread-agnostic and tested on the JVM.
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

    /** Safety bound while Maya stays in WORKING and waits for the final result after Stop, end of speech or the 60 s cap. */
    static final long FINISHING_TIMEOUT_MS = 6_000L;

    /** Extra wait in WORKING when a plain session heard speech after its last final part and has not answered yet. */
    static final long FINISHING_EXTRA_MS = 1_500L;

    /**
     * After a pre-launch busy refusal, a second tap inside this window tries anyway so a phone whose
     * wake word is always recording can still be used.
     */
    static final long BUSY_RETRY_OVERRIDE_MS = 15_000L;

    /** Two recordings, or the only one silenced, must persist this long without a break to end a session. */
    static final long RECORDER_CONFLICT_GRACE_MS = 1_500L;

    /**
     * Watchdog from session start if the speech service never calls back (onReady/onPartial/onFinal/onError).
     * 10 s accommodates cold starts of Google/Samsung Speech Services without holding the mic indefinitely.
     */
    static final long SILENT_SERVICE_WATCHDOG_MS = 10_000L;

    /**
     * Longest allowed duration for a single tap-to-talk session from start.
     * At this cap Maya finishes like Stop, but the words are not sent by themselves.
     */
    static final long MAX_SESSION_MS = 180_000L;

    /** Timeout for the API 33+ checkRecognitionSupport probe so a silent engine cannot leak a recognizer. */
    static final long SUPPORT_PROBE_TIMEOUT_MS = 2_500L;

    /** Cache TTL for READY language support answers only (non-READY answers are never cached). */
    static final long SUPPORT_CACHE_TTL_MS = 10 * 60_000L;

    /** Maximum time to wait for a microphone permission dialog response before dropping auto-start. */
    static final long PERM_WAIT_TIMEOUT_MS = 60_000L;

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

    // Public MediaRecorder.AudioSource constants (plain Java for JVM tests).
    static final int AUDIO_SOURCE_DEFAULT = 0;
    static final int AUDIO_SOURCE_MIC = 1;
    static final int AUDIO_SOURCE_CAMCORDER = 5;
    static final int AUDIO_SOURCE_VOICE_RECOGNITION = 6;
    static final int AUDIO_SOURCE_VOICE_COMMUNICATION = 7;
    /** AOSP hotword source (1999) used by system always-on wake words; ignored so it cannot block every tap. */
    static final int AUDIO_SOURCE_HOTWORD = 1999;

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
        OTHER_APP_RECORDING,
        LANGUAGE_CHANGED,
        TYPED,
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

    enum PermWaitOutcome {
        NONE,
        WAIT_FOR_RESUME,
        START_NOW,
        DENIED,
        EXPIRED_OR_LEFT
    }

    enum CaptureStatus {
        CLEAR,
        EXPECTED_ACTIVE,
        BUSY_BEFORE_START,
        OTHER_RECORDER_ACTIVE,
        SILENCED
    }

    /** Lifecycle owner for a tap-to-talk session (Activity screen or explicit BubbleOwner). */
    interface SessionOwner {
        boolean isActive();
        void addStopListener(Runnable onStop);
        void removeStopListener(Runnable onStop);
    }

    /**
     * Plain-Java lifecycle state for an Activity owner (used directly in production by {@link ActivityOwner}
     * and driven in JVM tests with Android's documented event ordering).
     */
    static final class OwnerState {
        private boolean resumed;
        private boolean stopped;
        private boolean destroyed;
        private boolean finishing;
        private boolean locked;
        private boolean permDialogOpen;
        private boolean permGrantedPendingResume;
        private long permWaitStartMs;
        private long permGeneration;
        private long cancelledWaitGen = -1L;

        OwnerState(boolean resumed, boolean locked) {
            this.resumed = resumed;
            this.locked = locked;
        }

        boolean isResumed() {
            return resumed;
        }

        boolean isStopped() {
            return stopped;
        }

        boolean isDestroyed() {
            return destroyed;
        }

        boolean isWaitingForPermission() {
            return permDialogOpen || permGrantedPendingResume;
        }

        long permGeneration() {
            return permGeneration;
        }

        boolean canListenNow(boolean finishingNow, boolean lockedNow) {
            this.finishing = finishingNow;
            this.locked = lockedNow;
            return resumed && !stopped && !destroyed && !finishing && !locked;
        }

        boolean canListenNow() {
            return resumed && !stopped && !destroyed && !finishing && !locked;
        }

        long beginPermissionWait(long nowMs) {
            permGeneration++;
            permDialogOpen = true;
            permGrantedPendingResume = false;
            permWaitStartMs = nowMs;
            cancelledWaitGen = -1L;
            return permGeneration;
        }

        /**
         * Called when the Activity pauses. Active listening MUST stop; however, if the system
         * permission dialog is open, the permission wait stays alive for the Activity's own resume.
         */
        boolean onPaused() {
            resumed = false;
            return true; // always stop any active listening session on pause
        }

        /**
         * Called when the Activity stops (leaving the app, opening another screen, or rotating).
         * Cancels both active listening AND any pending permission wait.
         */
        void onStopped() {
            resumed = false;
            stopped = true;
            cancelPermissionWait();
        }

        /** Called when the Activity is destroyed (closed or rotated). */
        void onDestroyed() {
            resumed = false;
            stopped = true;
            destroyed = true;
            cancelPermissionWait();
        }

        /** Called when the phone locks / screen turns off. */
        void onLocked() {
            locked = true;
            cancelPermissionWait();
        }

        void onUnlocked() {
            locked = false;
        }

        void onStarted() {
            stopped = false;
        }

        void setFinishing(boolean finishing) {
            this.finishing = finishing;
            if (finishing) cancelPermissionWait();
        }

        /**
         * Called on {@code onActivityResumed}. Returns {@link PermWaitOutcome#START_NOW} ONLY if a
         * matching mic permission grant arrived earlier while paused and has not expired or been cancelled.
         */
        PermWaitOutcome onResumed(long nowMs, boolean finishingNow, boolean lockedNow) {
            this.finishing = finishingNow;
            this.locked = lockedNow;
            this.stopped = false;
            this.resumed = !destroyed && !finishing && !locked;
            if (!resumed) {
                cancelPermissionWait();
                return PermWaitOutcome.EXPIRED_OR_LEFT;
            }
            if (permGrantedPendingResume) {
                if (nowMs - permWaitStartMs > PERM_WAIT_TIMEOUT_MS) {
                    cancelPermissionWait();
                    return PermWaitOutcome.EXPIRED_OR_LEFT;
                }
                permGrantedPendingResume = false;
                permDialogOpen = false;
                return PermWaitOutcome.START_NOW;
            }
            return PermWaitOutcome.NONE;
        }

        /**
         * Called when the system permission dialog delivers its answer.
         * Never starts listening unless this exact Activity is currently resumed, unlocked, and not stopped/destroyed.
         */
        PermWaitOutcome onPermissionResult(long expectedGen, boolean granted, long nowMs,
                                           boolean finishingNow, boolean lockedNow) {
            this.finishing = finishingNow;
            this.locked = lockedNow;
            if (expectedGen == cancelledWaitGen && expectedGen > 0) {
                cancelledWaitGen = -1L;
                return PermWaitOutcome.EXPIRED_OR_LEFT;
            }
            if (expectedGen != permGeneration || (!permDialogOpen && !permGrantedPendingResume)) {
                return PermWaitOutcome.NONE; // stale or duplicate callback
            }
            if (!granted) {
                cancelPermissionWait();
                return PermWaitOutcome.DENIED;
            }
            if (stopped || destroyed || finishing || locked || nowMs - permWaitStartMs > PERM_WAIT_TIMEOUT_MS) {
                cancelPermissionWait();
                return PermWaitOutcome.EXPIRED_OR_LEFT;
            }
            permDialogOpen = false;
            if (resumed) {
                permGrantedPendingResume = false;
                return PermWaitOutcome.START_NOW;
            }
            permGrantedPendingResume = true;
            return PermWaitOutcome.WAIT_FOR_RESUME;
        }

        void cancelPermissionWait() {
            if (permDialogOpen || permGrantedPendingResume) {
                cancelledWaitGen = permGeneration;
            }
            permGeneration++;
            permDialogOpen = false;
            permGrantedPendingResume = false;
        }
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

    /**
     * Public-SDK snapshot of one {@link AudioRecordingConfiguration}: session id, audio source,
     * and {@code isClientSilenced()} only. No hidden APIs, no UID claims.
     */
    static final class PublicRecording {
        final int sessionId;
        final int audioSource;
        final boolean silenced;

        PublicRecording(int sessionId, int audioSource, boolean silenced) {
            this.sessionId = sessionId;
            this.audioSource = audioSource;
            this.silenced = silenced;
        }
    }

    /** Immutable result of evaluating public recording configurations. */
    static final class CaptureDecision {
        final CaptureStatus status;

        CaptureDecision(CaptureStatus status) {
            this.status = status;
        }

        boolean shouldRefuseOrStop() {
            return status == CaptureStatus.BUSY_BEFORE_START
                    || status == CaptureStatus.OTHER_RECORDER_ACTIVE
                    || status == CaptureStatus.SILENCED;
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
        final boolean possiblyCutShort;
        /** The recognizer is ready to hear. */
        boolean ready = true;
        /** Words may be missing: nothing is sent by itself. */
        boolean doubted;
        /** Already, while listening: a tap now would not send. */
        boolean doubting;

        Snapshot(State state, String words, String language, int errorCode, Action action,
                 String message, StopReason stopReason, String fallbackFrom) {
            this(state, words, language, errorCode, action, message, stopReason, fallbackFrom,
                    LanguageSupport.UNKNOWN, false, false, false);
        }

        Snapshot(State state, String words, String language, int errorCode, Action action,
                 String message, StopReason stopReason, String fallbackFrom,
                 LanguageSupport languageSupport, boolean supportUnknown, boolean startFailed,
                 boolean possiblyCutShort) {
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
            this.possiblyCutShort = possiblyCutShort;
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

    /** True for the system always-on hotword source (1999), which must not make every tap busy. */
    static boolean isWakeWordSource(int audioSource) {
        return audioSource == AUDIO_SOURCE_HOTWORD;
    }

    /**
     * Evaluates active recordings using ONLY public facts (count, isClientSilenced, audioSource, sessionId).
     * Never uses reflection or hidden APIs, never claims to know the owner UID, and never treats a changed
     * session id as proof of another recorder.
     *
     * <ul>
     *   <li>Always-on hotword ({@link #AUDIO_SOURCE_HOTWORD}) entries are ignored so wake words do not block taps.</li>
     *   <li>Before launch ({@code inSession == false}): ANY non-wake-word recording means {@link CaptureStatus#BUSY_BEFORE_START}.</li>
     *   <li>During a session ({@code inSession == true}): 0 recordings is {@link CaptureStatus#CLEAR} (a late
     *       first recording is normal); 2+ means {@link CaptureStatus#OTHER_RECORDER_ACTIVE}; 1 recording that
     *       is silenced means {@link CaptureStatus#SILENCED}; 1 unsilenced recording means
     *       {@link CaptureStatus#EXPECTED_ACTIVE} regardless of its session id.</li>
     * </ul>
     */
    static CaptureDecision evaluateRecordings(Collection<PublicRecording> raw, boolean inSession) {
        List<PublicRecording> active = new ArrayList<>();
        java.util.Set<Integer> seenSessions = new java.util.HashSet<>();
        if (raw != null) {
            for (PublicRecording r : raw) {
                if (r == null || isWakeWordSource(r.audioSource)) continue;
                // The same public recording reported twice is still one recording.
                if (r.sessionId > 0 && !seenSessions.add(r.sessionId)) continue;
                active.add(r);
            }
        }
        if (!inSession) {
            if (!active.isEmpty()) {
                return new CaptureDecision(CaptureStatus.BUSY_BEFORE_START);
            }
            return new CaptureDecision(CaptureStatus.CLEAR);
        }
        if (active.isEmpty()) {
            return new CaptureDecision(CaptureStatus.CLEAR);
        }
        if (active.size() >= 2) {
            return new CaptureDecision(CaptureStatus.OTHER_RECORDER_ACTIVE);
        }
        PublicRecording only = active.get(0);
        if (only.silenced) {
            return new CaptureDecision(CaptureStatus.SILENCED);
        }
        return new CaptureDecision(CaptureStatus.EXPECTED_ACTIVE);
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
        /** The words of the recognizer runs before the current one. */
        private String kept = "";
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
        private boolean possiblyCutShort;
        private boolean ready, doubted, doubting;

        void ready(boolean is) {
            ready = is;
        }

        /** True when this changed. */
        boolean doubting(boolean is) {
            boolean changed = doubting != is;
            doubting = is;
            return changed;
        }

        void doubted() {
            doubted = true;
        }

        TapCommand tap(long nowMs) {
            if (state == State.LISTENING || state == State.HEARD) {
                if (nowMs - lastStartTapMs < DOUBLE_TAP_MS) {
                    return TapCommand.IGNORE_DOUBLE_TAP;
                }
                return TapCommand.STOP;
            }
            if (state == State.WORKING) {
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
            kept = "";
            errorCode = 0;
            stopRequested = false;
            stopReason = null;
            fallbackFrom = null;
            startFailed = false;
            possiblyCutShort = false;
            ready = false;
            doubted = false;
            doubting = false;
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
            words = MicRules.join(kept, clean);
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

        /**
         * When the 6 s WORKING wait for the final result ends, the recognizer is cancelled and destroyed,
         * the words heard so far are kept and marked {@code possiblyCutShort}; from then on no callback
         * changes the words.
         */
        boolean onFinishTimeout(long id) {
            if (!isCurrent(id) || state != State.WORKING) return false;
            sessionId++;
            stopRequested = false;
            if (!words.isEmpty()) {
                possiblyCutShort = true;
                state = State.READY;
                action = Action.START;
            } else {
                possiblyCutShort = false;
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
            possiblyCutShort = false;
            state = State.ERROR;
            action = Action.RETRY;
            errorCode = 0;
            return true;
        }

        /**
         * At 60 s, finish gracefully like Stop so the final result can arrive during the WORKING wait.
         * Returns true if the session transitioned into WORKING to wait for the final result.
         */
        boolean onMaxDuration(long id) {
            if (!isCurrent(id)) return false;
            stopReason = StopReason.MAX_DURATION;
            stopRequested = true;
            if (state == State.LISTENING || state == State.HEARD) {
                state = State.WORKING;
                action = Action.STOP;
            }
            return true;
        }

        boolean onFinal(long id, String text) {
            if (!isCurrent(id)) return false;
            sessionId++;
            stopRequested = false;
            possiblyCutShort = false;
            String clean = text == null ? "" : text.trim();
            if (!clean.isEmpty()) {
                words = MicRules.join(kept, clean);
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
            // An error while WORKING with words heard means the dictation may be unfinished;
            // mark it before the state branches so every error outcome keeps the mark.
            if (state == State.WORKING && !words.isEmpty()) {
                possiblyCutShort = true;
            }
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

        /** A recognizer run ended by itself and another follows: its words (final, or else partial) are kept. */
        void keepRun(String text) {
            String clean = text == null ? "" : text.trim();
            if (!clean.isEmpty()) words = MicRules.join(kept, clean);
            kept = words;
        }

        /** The service kept failing: over, with the words heard so far kept and not to be sent. */
        void fail(int code) {
            sessionId++;
            stopRequested = false;
            errorCode = code;
            state = code == ERR_RECOGNIZER_BUSY ? State.BUSY : State.ERROR;
            action = Action.RETRY;
        }

        /** Immediately invalidates the session so any late callbacks are dropped. Keeps words heard so far. */
        boolean cancelNow(StopReason reason) {
            boolean wasWaitingForFinal = state == State.WORKING;
            sessionId++;
            stopRequested = false;
            stopReason = reason;
            errorCode = 0;
            if (wasWaitingForFinal && !words.isEmpty()) {
                possiblyCutShort = true;
            }
            if (reason == StopReason.CALL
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
            doubted = false;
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
            doubted = false;
            errorCode = 0;
            stopReason = null;
            startFailed = false;
            possiblyCutShort = false;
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

        boolean possiblyCutShort() {
            return possiblyCutShort;
        }

        Snapshot snapshot(String message) {
            Snapshot s = new Snapshot(state, words, language, errorCode, action, message, stopReason,
                    fallbackFrom, languageSupport, supportUnknown, startFailed, possiblyCutShort);
            s.ready = ready;
            s.doubted = doubted;
            s.doubting = doubting;
            return s;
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
        /** Ask the recognizer to finish gracefully; Voice keeps it active while Maya waits for the final. */
        void finish();
        /** Cancel and destroy the recognizer; from then on its callbacks are dropped. */
        void destroy();
    }

    interface RecognizerCallbacks {
        void onReady();
        void onPartial(String text);
        void onFinal(String text);
        void onError(int errorCode);
        void onEndOfSpeech();
        void onCancelled();
        /** Loudness, 0..1. */
        default void onLevel(float level) {
        }

        /** Raw microphone loudness in dB from onRmsChanged (no fixed range). */
        default void onRms(float rmsDb) {
        }

        default void onSpeech(boolean began) {
        }

        /** A final segment of a session that stays open. */
        default void onSegment(String text) {
        }

        default void onEndSegmented() {
        }

        /** The on-device session failed at once; spoke: Maya's recording already held speech. */
        default void onFedFailed(boolean spoke) {
        }
    }

    static final class RecognizerStartResult {
        final RecognizerHandle handle;
        final Voice.StartStatus status;
        /** How the run listens (see SpeechDoubt). */
        String way = SpeechDoubt.RUNS;

        RecognizerStartResult(RecognizerHandle handle, Voice.StartStatus status) {
            this.handle = handle;
            this.status = status == null ? Voice.StartStatus.ERROR : status;
        }

        boolean started() {
            return status == Voice.StartStatus.STARTED && handle != null;
        }
    }

    interface RecognizerPort {
        /**
         * Starts listening. When probe is non-null, the port takes ownership of it: the listening session uses it
         * and destroys it once on end, or the port destroys it once if starting fails.
         */
        RecognizerStartResult start(String lang, List<String> langs, RecognizerCallbacks callbacks, Object probe);

        /** The on-device session failed: the next starts of this listening go to the default service. */
        default void fedFailed() {
        }

        /** A session failed twice running: the next starts are plain runs, and it counts against the service. */
        default void sessionFailed() {
        }

        /** A session gave words. */
        default void sessionWorked() {
        }

        /** The session is over: let go of what was held across its runs. */
        default void release() {
        }
    }

    interface EnvPort {
        boolean isLiveVoiceBusy();
        MicPermission micPermission(SessionOwner owner);
        boolean requestMicPermission(SessionOwner owner, long permGen);
        boolean isRecognitionAvailable();
        boolean isPhoneLocked();
        int audioMode();
        /** Returns ONLY public AudioRecordingConfiguration snapshots (no UID, no reflection). */
        List<PublicRecording> activeRecordings();
        /** Session-scoped capture watcher: callback MUST only fire for {@code sessionId}. */
        void startCaptureWatch(long sessionId, Runnable onRecordingsChanged);
        void stopCaptureWatch(long sessionId);
        /** Token-scoped lock watcher: callback MUST only fire for {@code token}. */
        void startLockWatch(long token, Runnable onLocked);
        void stopLockWatch(long token);
        /** Checks language support (API 33+). Invokes {@code cb} once; returns a cancel handle or null if sync. */
        Object checkSupport(String lang, SupportCallback cb);
        void cancelSupport(Object handle);
        void onChanged(Snapshot snapshot);
        boolean shouldPreflightSupport();
        boolean mixedEnabled();

        /** Why listening ended; never words. */
        default void log(String line) {
        }
    }

    /**
     * Plain-Java session controller that enforces owner lifecycle, permission-wait resumption only on
     * a resumed screen, public-only recording detection, session-scoped callbacks, call-state stopping,
     * silent-service watchdog, graceful 60 s cap, a 6 s WORKING wait for the final result,
     * READY-only caching, immediate Stop in WORKING, typed start errors, and stopping before language
     * changes.
     */
    static final class Controller {
        final Machine machine = new Machine();
        private final Clock clock;
        private final Scheduler scheduler;
        private final RecognizerPort recognizer;
        private final EnvPort env;

        private RecognizerHandle activeHandle;
        private WeakReference<SessionOwner> activeOwnerRef;
        private Runnable activeOwnerStop;
        private WeakReference<SessionOwner> probingOwnerRef;
        private Runnable probingOwnerStop;
        private Object activeProbeHandle;
        private long probeGeneration;
        private long activeSessionId;
        private long activeLockToken;
        private long nextLockToken = 1L;
        private boolean sawAnyCallback;
        private boolean precheckLiveBusy;
        private boolean precheckAlreadyRecording;
        private boolean skipBusyRefusalThisStart;
        private long lastBusyRefusalMs = -1L;
        private boolean pendingConflict;
        private long conflictSinceMs = -1L;
        private Object conflictTimer;
        private Object finishTimer;
        private Object silentTimer;
        private Object maxTimer;
        private Object pollTimer;
        private Object probeTimer;
        private Object restartTimer;
        private Object runTimer;
        /** The recognizer run now; callbacks of earlier ones are dropped. */
        private int run;
        /** Between two runs: no recognizer is listening at this moment. */
        private boolean between;
        private int restarts;
        private long openedAt, runAt, heardAt;
        private boolean heardReady;
        private EndOfSpeech ears;
        private final MicRules.Retries retries = new MicRules.Retries();
        private final SpeechDoubt doubt = new SpeechDoubt();
        /** The words of the part now being heard, so that none shown gets lost. */
        private ShownWords shown = new ShownWords();
        /** Whether the run now heard speech or words; how often a session failed at once in this listening. */
        private boolean runHeard;
        private int sessionFailures;
        /** "tap", "silence" or "max time" once one of them ended the listening. */
        private String endedBy;
        private boolean toSend;
        private WeakReference<SessionOwner> pendingPermOwnerRef;
        private long pendingPermGen;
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

        boolean isAlreadyRecordingPrecheck() {
            return precheckAlreadyRecording;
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
            if (owner != null && owner.isActive() && !env.isPhoneLocked()) {
                MicPermission mp = env.micPermission(owner);
                if (mp == MicPermission.CAN_ASK || mp == MicPermission.DENIED_ONCE) {
                    long gen = ++pendingPermGen;
                    if (env.requestMicPermission(owner, gen)) {
                        pendingPermOwnerRef = new WeakReference<>(owner);
                        return;
                    }
                }
            }
            start(owner);
        }

        /** Called when a permission result arrives for {@code permGen}. Drops stale callbacks. */
        void onMicPermissionResult(long permGen, boolean granted, boolean startNow) {
            if (permGen != pendingPermGen) return;
            SessionOwner owner = pendingPermOwnerRef == null ? null : pendingPermOwnerRef.get();
            if (granted) {
                machine.setPrecheckState(State.READY, Action.START, null);
                emit();
                if (startNow && owner != null && owner.isActive() && !env.isPhoneLocked()) {
                    pendingPermOwnerRef = null;
                    pendingPermGen++;
                    start(owner);
                }
                return;
            }
            pendingPermOwnerRef = null;
            pendingPermGen++;
            MicPermission mp = owner == null ? MicPermission.DENIED_ONCE : env.micPermission(owner);
            if (mp == MicPermission.DENIED_FOREVER || owner instanceof BubbleOwner) {
                machine.setPrecheckState(State.MIC_DENIED_FOREVER, Action.OPEN_APP_SETTINGS, null);
            } else {
                machine.setPrecheckState(State.MIC_DENIED, Action.ASK_MIC, null);
            }
            emit();
        }

        /** Called when a paused Activity with a granted permission wait resumes in front. */
        void onDeferredPermissionResume(SessionOwner owner, long permGen) {
            if (permGen != pendingPermGen) return;
            SessionOwner waiting = pendingPermOwnerRef == null ? null : pendingPermOwnerRef.get();
            if (waiting != null && waiting != owner) return;
            pendingPermOwnerRef = null;
            pendingPermGen++;
            if (owner != null && owner.isActive() && !env.isPhoneLocked()) {
                start(owner);
            }
        }

        boolean start(final SessionOwner owner) {
            pendingPermOwnerRef = null;
            pendingPermGen++;
            skipBusyRefusalThisStart = false;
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
            precheckAlreadyRecording = false;
            if (env.isLiveVoiceBusy()) {
                precheckLiveBusy = true;
                machine.setPrecheckState(State.BUSY, Action.NONE, StopReason.PREEMPTED);
                emit();
                return false;
            }
            MicPermission mp = env.micPermission(owner);
            if (mp != MicPermission.GRANTED) {
                // A bubble has no Activity to show the system permission question, so it must send
                // the person to app settings with the matching sentence (never "tap the mic").
                if (mp == MicPermission.DENIED_FOREVER || owner instanceof BubbleOwner) {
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
            if (refuseBusyBeforeStart()) return false;

            final String lang = machine.language();
            if (env.shouldPreflightSupport()) {
                SupportCacheEntry cached = supportCache.get(lang);
                long now = clock.nowMs();
                if (cached != null && cached.support == LanguageSupport.READY
                        && now - cached.atMs < SUPPORT_CACHE_TTL_MS) {
                    return proceedWithSupport(owner, lang, LanguageSupport.READY, null);
                }
                return startSupportProbe(owner, lang);
            }
            return proceedWithSupport(owner, lang, LanguageSupport.UNKNOWN, null);
        }

        /**
         * Before launch, a running non-wake-word recording gives the busy sentence once with Try again;
         * a second attempt within {@link #BUSY_RETRY_OVERRIDE_MS} tries anyway.
         */
        private boolean refuseBusyBeforeStart() {
            CaptureDecision preCap = evaluateRecordings(env.activeRecordings(), false);
            if (preCap.status != CaptureStatus.BUSY_BEFORE_START) {
                if (!skipBusyRefusalThisStart) lastBusyRefusalMs = -1L;
                return false;
            }
            if (skipBusyRefusalThisStart) {
                precheckAlreadyRecording = false;
                return false;
            }
            long now = clock.nowMs();
            if (lastBusyRefusalMs >= 0 && now - lastBusyRefusalMs <= BUSY_RETRY_OVERRIDE_MS) {
                skipBusyRefusalThisStart = true;
                lastBusyRefusalMs = -1L;
                precheckAlreadyRecording = false;
                return false;
            }
            lastBusyRefusalMs = now;
            precheckAlreadyRecording = true;
            machine.setPrecheckState(State.BUSY, Action.RETRY, StopReason.OTHER_APP_RECORDING);
            emit();
            return true;
        }

        private boolean startSupportProbe(final SessionOwner owner, final String lang) {
            cancelProbe();
            final long gen = ++probeGeneration;
            final long lockTok = nextLockToken++;
            activeLockToken = lockTok;
            probingOwnerRef = new WeakReference<>(owner);
            probingOwnerStop = () -> {
                if (gen == probeGeneration) cancelProbe();
            };
            owner.addStopListener(probingOwnerStop);
            env.startLockWatch(lockTok, () -> {
                if (gen == probeGeneration) cancelProbe();
            });
            probeTimer = scheduler.postDelayed(() -> {
                if (gen != probeGeneration) return;
                finishProbe(owner, lang, LanguageSupport.UNKNOWN);
            }, SUPPORT_PROBE_TIMEOUT_MS);
            Object handle = env.checkSupport(lang, (tag, support) -> {
                if (gen != probeGeneration) return;
                finishProbe(owner, lang, support);
            });
            if (gen == probeGeneration) {
                activeProbeHandle = handle;
                return false;
            }
            // A synchronous answer already finished the probe before checkSupport returned its handle: it was not used.
            if (handle != null) env.cancelSupport(handle);
            return isListening();
        }

        /** Support check finished: hand its recognizer to listening when it will start, else destroy it once. */
        private void finishProbe(SessionOwner owner, String lang, LanguageSupport support) {
            Object probe = releaseProbe();
            cacheSupport(lang, support);
            if (owner.isActive() && !env.isPhoneLocked()) {
                proceedWithSupport(owner, lang, support, probe);
            } else if (probe != null) {
                env.cancelSupport(probe);
            }
        }

        /** Finding 4: ONLY cache READY. Every other answer is re-checked on the next tap. */
        private void cacheSupport(String lang, LanguageSupport support) {
            if (support == LanguageSupport.READY) {
                supportCache.put(lang, new SupportCacheEntry(support, clock.nowMs()));
            } else {
                supportCache.remove(lang);
            }
        }

        private void cancelProbe() {
            Object h = releaseProbe();
            if (h != null) env.cancelSupport(h);
        }

        /** Releases probe tracking without destroying its recognizer (for handover or one explicit destroy). */
        private Object releaseProbe() {
            probeGeneration++;
            if (probeTimer != null) {
                scheduler.cancel(probeTimer);
                probeTimer = null;
            }
            Object h = activeProbeHandle;
            activeProbeHandle = null;
            SessionOwner po = probingOwnerRef == null ? null : probingOwnerRef.get();
            if (po != null && probingOwnerStop != null) {
                po.removeStopListener(probingOwnerStop);
            }
            probingOwnerRef = null;
            probingOwnerStop = null;
            if (activeLockToken != 0) {
                env.stopLockWatch(activeLockToken);
                activeLockToken = 0;
            }
            return h;
        }

        private boolean proceedWithSupport(SessionOwner owner, String lang, LanguageSupport support, Object probe) {
            machine.setLanguageSupport(support);
            if (support == LanguageSupport.DOWNLOADING || support == LanguageSupport.NOT_DOWNLOADED
                    || support == LanguageSupport.MISSING) {
                if (probe != null) env.cancelSupport(probe);
                Action act = support == LanguageSupport.DOWNLOADING ? Action.RETRY : Action.OPEN_LANGUAGE_SETTINGS;
                machine.setPrecheckState(State.LANGUAGE_MISSING, act, null);
                emit();
                return false;
            }
            return launchRecognizer(owner, lang, support == LanguageSupport.UNKNOWN, probe);
        }

        private void discardProbe(Object probe) {
            if (probe != null) env.cancelSupport(probe);
        }

        private boolean launchRecognizer(final SessionOwner owner, String lang, boolean supportUnknown, final Object probe) {
            if (!owner.isActive()) {
                discardProbe(probe);
                cancel(StopReason.SCREEN_LEFT);
                return false;
            }
            if (env.isPhoneLocked()) {
                discardProbe(probe);
                cancel(StopReason.PHONE_LOCKED);
                return false;
            }
            if (isCallAudioMode(env.audioMode())) {
                discardProbe(probe);
                machine.setPrecheckState(State.BUSY, Action.RETRY, StopReason.CALL);
                emit();
                return false;
            }
            if (refuseBusyBeforeStart()) {
                discardProbe(probe);
                return false;
            }

            List<String> langs = mixedLanguages(lang, env.mixedEnabled());
            final long id = machine.beginSession(lang, clock.nowMs(), supportUnknown);
            activeSessionId = id;
            sawAnyCallback = false;
            pendingConflict = false;
            conflictSinceMs = -1L;
            cancelConflictTimer();

            retries.reset();
            restarts = 0;
            endedBy = null;
            toSend = false;
            between = false;
            heardReady = false;
            openedAt = runAt = heardAt = clock.nowMs();
            ears = new EndOfSpeech(0, openedAt);
            doubt.reset();
            doubt.run(SpeechDoubt.RUNS);
            shown = new ShownWords();
            runHeard = false;
            sessionFailures = 0;
            // No audio focus request or listener: the speech service manages focus itself while it listens.
            RecognizerStartResult res = recognizer.start(lang, langs, callbacks(id, ++run, owner, lang, langs), probe);

            if (!res.started()) {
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
                        if (owner instanceof BubbleOwner) {
                            machine.setPrecheckState(State.MIC_DENIED_FOREVER, Action.OPEN_APP_SETTINGS, StopReason.ERROR, true);
                        } else {
                            machine.setPrecheckState(State.MIC_DENIED, Action.ASK_MIC, StopReason.ERROR, true);
                        }
                        break;
                    case ERROR:
                    default:
                        machine.setPrecheckState(State.ERROR, Action.RETRY, StopReason.ERROR, true);
                        break;
                }
                env.log("ended: could not start (" + res.status + "), restarts 0, open 0 ms");
                recognizer.release();
                emit();
                return false;
            }

            activeHandle = res.handle;
            doubt.way(res.way);
            if (SpeechDoubt.fed(res.way)) machine.ready(true); // (Maya's own recording hears already)
            activeOwnerRef = new WeakReference<>(owner);
            activeOwnerStop = () -> {
                if (activeSessionId == id && machine.isCurrent(id)) {
                    cancel(StopReason.SCREEN_LEFT);
                }
            };
            owner.addStopListener(activeOwnerStop);
            final long lockTok = nextLockToken++;
            activeLockToken = lockTok;
            env.startLockWatch(lockTok, () -> {
                if (activeSessionId == id && machine.isCurrent(id)) {
                    cancel(StopReason.PHONE_LOCKED);
                }
            });
            env.startCaptureWatch(id, () -> {
                if (activeSessionId == id && machine.isCurrent(id)) {
                    checkCaptureDuringSession(id);
                }
            });
            silentTimer = scheduler.postDelayed(() -> {
                if (!sawAnyCallback && machine.onSilentWatchdog(id)) {
                    teardownSession(true);
                    emit();
                }
            }, SILENT_SERVICE_WATCHDOG_MS);
            // Finding 3: at the cap, finish gracefully like Stop and wait for the final result.
            maxTimer = scheduler.postDelayed(() -> {
                if (activeSessionId == id && machine.isCurrent(id) && machine.state() != State.WORKING) {
                    machine.onMaxDuration(id);
                    finishSession(id, "max time");
                }
            }, MAX_SESSION_MS);
            schedulePoll(id);
            checkCaptureDuringSession(id);
            emit();
            return true;
        }

        private RecognizerCallbacks callbacks(final long id, final int mine, final SessionOwner owner,
                                              final String lang, final List<String> langs) {
            return new RecognizerCallbacks() {
                private boolean current() {
                    return mine == run && machine.isCurrent(id);
                }

                private void called() {
                    cancelSilentTimer();
                    sawAnyCallback = true;
                }

                @Override
                public void onReady() {
                    if (!current()) return;
                    called();
                    if (!heardReady) heardAt = clock.nowMs();
                    heardReady = true;
                    doubt.ready(clock.nowMs());
                    machine.ready(true);
                    if (machine.onReady(id)) emit();
                }

                @Override
                public void onPartial(String text) {
                    if (!current()) return;
                    called();
                    String before = machine.words();
                    String now = shown.partial(text);
                    if (shown.lost()) doubt.disappeared();
                    else doubt.reappeared();
                    if (!machine.onPartial(id, now)) return;
                    doubt.partial(text);
                    runHeard = true;
                    machine.ready(true);
                    if (!machine.words().equals(before)) heardAt = clock.nowMs();
                    emit();
                }

                @Override
                public void onLevel(float level) {
                    if (!current() || machine.state() == State.WORKING) return;
                    long now = clock.nowMs();
                    if (ears.hears(level, now)) {
                        heardAt = now;
                        doubt.loud();
                    }
                }

                @Override
                public void onRms(float rmsDb) {
                    if (!current() || machine.state() == State.WORKING) return;
                    doubt.level(rmsDb, clock.nowMs());
                }

                @Override
                public void onSpeech(boolean began) {
                    if (!current()) return;
                    called();
                    if (began) {
                        runHeard = true;
                        doubt.began(clock.nowMs());
                    } else {
                        doubt.ended(clock.nowMs());
                    }
                    if (machine.doubting(doubt.reason() != null)) emit();
                }

                @Override
                public void onFedFailed(boolean spoke) {
                    if (!current()) return;
                    called();
                    if (spoke) doubt.lost();
                    recognizer.fedFailed();
                    cancelRunTimer();
                    if (machine.state() == State.WORKING) {
                        if (machine.onFinal(id, "")) {
                            teardownSession(true);
                            emit();
                        }
                        return;
                    }
                    between = true;
                    run++;
                    machine.ready(false);
                    restartTimer = scheduler.postDelayed(() -> again(id, owner, lang, langs), 100);
                    emit();
                }

                @Override
                public void onSegment(String text) {
                    if (!current()) return;
                    called();
                    String words = shown.result(text);
                    if (shown.lost()) doubt.disappeared();
                    else doubt.reappeared();
                    doubt.result(words, clock.nowMs());
                    machine.keepRun(words);
                    machine.onPartial(id, shown.open()); // (a newer part still open)
                    machine.ready(true);
                    if (text != null && !text.trim().isEmpty()) {
                        runHeard = true;
                        retries.reset();
                        recognizer.sessionWorked();
                        heardAt = clock.nowMs();
                    }
                    emit();
                }

                @Override
                public void onEndSegmented() {
                    if (!current()) return;
                    called();
                    doubt.closed();
                    if (machine.state() != State.WORKING) { // it ended by itself: on with another
                        runEnded(id, owner, lang, langs, "", 0);
                    } else if (machine.onFinal(id, "")) {
                        teardownSession(true);
                        emit();
                    }
                }

                @Override
                public void onFinal(String text) {
                    if (!current()) return;
                    called();
                    if (SpeechDoubt.SESSION.equals(doubt.way())) doubt.way(SpeechDoubt.RUNS); // (request ignored)
                    // (an empty final of a plain run is usual, its partials stand; a shorter one has lost words)
                    String words = text == null || text.trim().isEmpty() ? "" : shown.finalResult(text);
                    if (shown.lost()) doubt.disappeared();
                    else doubt.reappeared();
                    doubt.result(words, clock.nowMs());
                    if (machine.state() != State.WORKING) {
                        runEnded(id, owner, lang, langs, words, 0);
                    } else if (machine.onFinal(id, words)) {
                        teardownSession(true);
                        emit();
                    }
                }

                @Override
                public void onError(int errorCode) {
                    if (!current()) return;
                    called();
                    if (SpeechDoubt.SESSION.equals(doubt.way()) && machine.state() != State.WORKING && !runHeard
                            && !SpeechDoubt.sessionExcuses(errorCode)
                            && clock.nowMs() - runAt < SpeechDoubt.SESSION_QUICK_MS) {
                        sessionAgain(id, owner, lang, langs);
                        return;
                    }
                    doubt.failed(errorCode != ERR_NO_MATCH && errorCode != ERR_SPEECH_TIMEOUT);
                    if (machine.state() != State.WORKING && passing(errorCode)) {
                        runEnded(id, owner, lang, langs, "", errorCode);
                        return;
                    }
                    if (machine.onError(id, errorCode)) {
                        // A bubble has no Activity to ask again: permission denial routes to settings.
                        if (owner instanceof BubbleOwner && machine.state() == State.MIC_DENIED) {
                            machine.setPrecheckState(State.MIC_DENIED_FOREVER, Action.OPEN_APP_SETTINGS,
                                    StopReason.ERROR, false);
                        }
                        teardownSession(true);
                        emit();
                    }
                }

                @Override
                public void onEndOfSpeech() {
                    if (!current()) return;
                    called();
                    if (machine.state() == State.WORKING || runTimer != null) return;
                    // the result normally follows at once; a service that never sends it gets a new run
                    runTimer = scheduler.postDelayed(() -> {
                        runTimer = null;
                        if (current() && machine.state() != State.WORKING) {
                            doubt.failed(true);
                            runEnded(id, owner, lang, langs, "", ERR_NO_MATCH);
                        }
                    }, FINISHING_TIMEOUT_MS);
                }

                @Override
                public void onCancelled() {
                    if (!current()) return;
                    endedBy = null;
                    machine.cancelNow(StopReason.PREEMPTED);
                    teardownSession(true);
                    emit();
                }
            };
        }

        /** A session that failed at once, with nothing heard: once more after a moment, then plain runs. */
        private void sessionAgain(long id, SessionOwner owner, String lang, List<String> langs) {
            cancelRunTimer();
            doubt.failed(false);
            if (++sessionFailures >= 2) recognizer.sessionFailed();
            between = true;
            run++;
            machine.ready(false);
            restartTimer = scheduler.postDelayed(() -> again(id, owner, lang, langs), 400);
            emit();
        }

        /** Errors after which another run simply goes on. */
        static boolean passing(int code) {
            return code == ERR_NO_MATCH || code == ERR_SPEECH_TIMEOUT || code == ERR_RECOGNIZER_BUSY
                    || code == ERR_CLIENT || code == ERR_TOO_MANY_REQUESTS || code == ERR_SERVER_DISCONNECTED;
        }

        private void runEnded(long id, SessionOwner owner, String lang, List<String> langs, String text, int code) {
            cancelRunTimer();
            machine.keepRun(text);
            boolean words = text != null && !text.trim().isEmpty();
            boolean silent = code == 0 || code == ERR_NO_MATCH || code == ERR_SPEECH_TIMEOUT;
            if (words) {
                retries.reset();
            } else if (!retries.again(silent, clock.nowMs() - runAt)) {
                giveUp(id, code);
                return;
            }
            between = true;
            run++;
            if (!SpeechDoubt.fed(doubt.way())) machine.ready(false);
            restartTimer = scheduler.postDelayed(() -> again(id, owner, lang, langs), silent ? 0 : 300);
            emit();
        }

        private void again(long id, SessionOwner owner, String lang, List<String> langs) {
            restartTimer = null;
            if (activeSessionId != id || !machine.isCurrent(id)) return;
            between = false;
            restarts++;
            runAt = clock.nowMs();
            runHeard = false;
            doubt.run(doubt.way());
            shown = new ShownWords();
            RecognizerStartResult res = recognizer.start(lang, langs, callbacks(id, ++run, owner, lang, langs), null);
            if (res.started()) {
                activeHandle = res.handle;
                doubt.way(res.way);
                if (SpeechDoubt.fed(res.way)) machine.ready(true);
            } else if ((res.status == Voice.StartStatus.BUSY || res.status == Voice.StartStatus.ERROR)
                    && retries.again(false, 0)) {
                between = true;
                restartTimer = scheduler.postDelayed(() -> again(id, owner, lang, langs), 300);
            } else {
                giveUp(id, res.status == Voice.StartStatus.BUSY ? ERR_RECOGNIZER_BUSY : ERR_CLIENT);
            }
        }

        private void giveUp(long id, int code) {
            if (machine.words().isEmpty() && (code == 0 || code == ERR_NO_MATCH || code == ERR_SPEECH_TIMEOUT)) {
                machine.onFinal(id, "");
            } else {
                machine.fail(code);
            }
            endedBy = null;
            teardownSession(true);
            emit();
        }

        /** The listening is over (tap, silence, cap): the run now is asked for its last words. */
        private void finishSession(long id, String by) {
            endedBy = by;
            if ("tap".equals(by)) doubt.stopAsked(clock.nowMs());
            if (between) { // no run to wait for
                machine.onFinal(id, "");
                teardownSession(true);
                emit();
                return;
            }
            if (machine.requestFinish(id) && activeHandle != null) {
                cancelRunTimer();
                armFinishTimer(id);
                activeHandle.finish();
                emit();
            }
        }

        /** The words of a session ended by a tap or by silence, handed out once; else null. */
        String takeSpoken() {
            if (!toSend) return null;
            toSend = false;
            return machine.words();
        }

        private void cancelRunTimer() {
            if (runTimer != null) {
                scheduler.cancel(runTimer);
                runTimer = null;
            }
        }

        /**
         * Other-recorder rule: a late first recording is normal; a changed session id proves nothing;
         * two recordings or the only one being silenced are the same continuous conflict, so kind
         * changes do not restart the clock; only a clear break (CLEAR/EXPECTED_ACTIVE) resets it, and
         * the session ends once the conflict has held without a break for
         * {@link #RECORDER_CONFLICT_GRACE_MS} (1.5 s).
         */
        private void checkCaptureDuringSession(long id) {
            if (activeSessionId != id || !machine.isCurrent(id)) return;
            CaptureDecision decision = evaluateRecordings(env.activeRecordings(), true);
            boolean conflict = decision.status == CaptureStatus.OTHER_RECORDER_ACTIVE
                    || decision.status == CaptureStatus.SILENCED;
            long now = clock.nowMs();
            if (!conflict) {
                pendingConflict = false;
                conflictSinceMs = -1L;
                cancelConflictTimer();
                return;
            }
            if (!pendingConflict) {
                pendingConflict = true;
                conflictSinceMs = now;
                cancelConflictTimer();
                final long conflictSession = id;
                conflictTimer = scheduler.postDelayed(() -> {
                    if (activeSessionId != conflictSession || !machine.isCurrent(conflictSession)) return;
                    verifyConflictDuration(conflictSession);
                }, RECORDER_CONFLICT_GRACE_MS);
                return;
            }
            if (now - conflictSinceMs >= RECORDER_CONFLICT_GRACE_MS) {
                cancel(StopReason.OTHER_APP_RECORDING);
            }
        }

        private void verifyConflictDuration(long id) {
            if (activeSessionId != id || !machine.isCurrent(id)) return;
            if (!pendingConflict) return;
            long elapsed = clock.nowMs() - conflictSinceMs;
            if (elapsed < RECORDER_CONFLICT_GRACE_MS) {
                conflictTimer = scheduler.postDelayed(() -> {
                    if (activeSessionId != id || !machine.isCurrent(id)) return;
                    verifyConflictDuration(id);
                }, RECORDER_CONFLICT_GRACE_MS - elapsed);
                return;
            }
            CaptureDecision now = evaluateRecordings(env.activeRecordings(), true);
            boolean stillConflict = now.status == CaptureStatus.OTHER_RECORDER_ACTIVE
                    || now.status == CaptureStatus.SILENCED;
            if (stillConflict) {
                cancel(StopReason.OTHER_APP_RECORDING);
            }
        }

        private void cancelConflictTimer() {
            if (conflictTimer != null) {
                scheduler.cancel(conflictTimer);
                conflictTimer = null;
            }
        }

        private void schedulePoll(final long id) {
            pollTimer = scheduler.postDelayed(() -> {
                if (!machine.isCurrent(id)) return;
                SessionOwner owner = activeOwnerRef == null ? null : activeOwnerRef.get();
                if (owner == null || !owner.isActive()) {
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
                checkCaptureDuringSession(id);
                if (!machine.isCurrent(id)) return;
                if (sawAnyCallback && machine.state() != State.WORKING
                        && MicRules.quietTooLong(!machine.words().isEmpty(), heardAt, clock.nowMs())) {
                    finishSession(id, "silence");
                    if (!machine.isCurrent(id)) return;
                }
                schedulePoll(id);
            }, CALL_POLL_MS);
        }

        private void armFinishTimer(final long id) {
            armFinishTimer(id, FINISHING_TIMEOUT_MS, true);
        }

        private void armFinishTimer(final long id, long waitMs, final boolean canExtend) {
            if (finishTimer != null) scheduler.cancel(finishTimer);
            finishTimer = scheduler.postDelayed(() -> {
                if (!machine.isCurrent(id) || machine.state() != State.WORKING) return;
                if (canExtend && doubt.openSpeech()) {
                    if (env.isPhoneLocked()) {
                        cancel(StopReason.PHONE_LOCKED);
                        return;
                    }
                    if (isCallAudioMode(env.audioMode())) {
                        cancel(StopReason.CALL);
                        return;
                    }
                    armFinishTimer(id, FINISHING_EXTRA_MS, false);
                    return;
                }
                doubt.failed(true);
                if (machine.onFinishTimeout(id)) {
                    teardownSession(true);
                    emit();
                }
            }, waitMs);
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
                cancel(StopReason.USER_TAP);
                return;
            }
            finishSession(machine.sessionId(), "tap");
        }

        void cancel(StopReason reason) {
            cancelProbe();
            precheckLiveBusy = false;
            precheckAlreadyRecording = false;
            boolean hadActive = activeHandle != null;
            if (reason != StopReason.USER_TAP) {
                endedBy = null;
                toSend = false;
            } else if (hadActive) {
                endedBy = "tap";
                doubt.stopAsked(clock.nowMs());
            }
            machine.cancelNow(reason == null ? StopReason.SCREEN_LEFT : reason);
            if (hadActive) teardownSession(true);
            emit();
        }

        void changeLanguage(String tag) {
            String norm = normalizeLanguageTag(tag);
            if (!isSupportedChoice(norm)) return;
            if (isListening() || isProbing()) {
                cancel(StopReason.LANGUAGE_CHANGED);
            }
            machine.setLanguage(norm);
            SupportCacheEntry cached = supportCache.get(norm);
            boolean readyCached = cached != null && cached.support == LanguageSupport.READY
                    && clock.nowMs() - cached.atMs < SUPPORT_CACHE_TTL_MS;
            machine.setLanguageSupport(readyCached ? LanguageSupport.READY : LanguageSupport.UNKNOWN);
            if (machine.state() == State.LANGUAGE_MISSING) {
                machine.setPrecheckState(State.READY, Action.START, null);
            }
            emit();
        }

        void changeMixedSpeech() {
            if (isListening() || isProbing()) {
                cancel(StopReason.LANGUAGE_CHANGED);
            }
            emit();
        }

        void clear() {
            precheckLiveBusy = false;
            precheckAlreadyRecording = false;
            machine.clearWords();
            emit();
        }

        private void teardownSession(boolean destroyRecognizer) {
            long id = activeSessionId;
            State state = machine.state();
            String doubtReason = doubt.decide();
            toSend = ("tap".equals(endedBy) || "silence".equals(endedBy)) && state == State.READY
                    && !machine.words().isEmpty() && doubtReason == null;
            Snapshot end = machine.snapshot("");
            // (left, locked or cancelled: nothing to tell)
            if (doubtReason != null && (endedBy != null || end.stopReason == null)) machine.doubted();
            String why = endedBy != null && state == State.NOTHING_HEARD ? "no speech (" + endedBy + ")"
                    : endedBy != null && state == State.READY ? endedBy
                    : end.stopReason == StopReason.SCREEN_LEFT || end.stopReason == StopReason.PHONE_LOCKED
                    ? "left the screen" : end.errorCode != 0 ? "service error " + end.errorCode
                    : state == State.NOTHING_HEARD ? "no speech" : "cancelled";
            env.log("ended: " + why + ", restarts " + restarts + ", open " + (clock.nowMs() - openedAt) + " ms"
                    + doubt.summary());
            run++;
            between = false;
            if (restartTimer != null) {
                scheduler.cancel(restartTimer);
                restartTimer = null;
            }
            cancelRunTimer();
            cancelSilentTimer();
            cancelConflictTimer();
            pendingConflict = false;
            conflictSinceMs = -1L;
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
            SessionOwner owner = activeOwnerRef == null ? null : activeOwnerRef.get();
            if (owner != null && activeOwnerStop != null) {
                owner.removeStopListener(activeOwnerStop);
            }
            activeOwnerRef = null;
            activeOwnerStop = null;
            env.stopCaptureWatch(id);
            if (activeLockToken != 0) {
                env.stopLockWatch(activeLockToken);
                activeLockToken = 0;
            }
            RecognizerHandle h = activeHandle;
            activeHandle = null;
            if (destroyRecognizer && h != null) {
                h.destroy();
            }
            recognizer.release();
        }

        private void emit() {
            machine.doubting(doubt.reason() != null);
            env.onChanged(machine.snapshot(""));
        }
    }

    // ------------------------------------------------------------------ Android facade (no views)

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private static Context appCtx;
    private static AudioManager audioManager;
    private static AudioManager.AudioRecordingCallback recordingCallback;
    private static long activeCaptureSessionId;
    private static BroadcastReceiver screenOffReceiver;
    private static long activeLockWatchToken;
    private static Runnable activeCaptureStop;
    private static Runnable activeLockStop;
    private static WeakReference<Activity> pendingPermActivity;
    private static long pendingAndroidPermGen;
    /** Finding 5: WeakHashMap so closed Activities can always be freed even if no session started. */
    private static final Map<Activity, ActivityOwner> activityOwners = new WeakHashMap<>();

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

    private static final RecognizerPort androidRecognizer = new RecognizerPort() {
        /** For this listening only: the session failed twice. */
        private boolean plainRuns;
        /** For this listening only: the on-device session failed. */
        private boolean noFed;

        @Override
        public void fedFailed() {
            noFed = true;
        }

        @Override
        public void sessionFailed() {
            plainRuns = true;
            Voice.sessionFailed(appCtx);
        }

        @Override
        public void sessionWorked() {
            Voice.sessionWorked(appCtx);
        }

        @Override
        public RecognizerStartResult start(String lang, List<String> langs, RecognizerCallbacks callbacks,
                                           Object probe) {
            Context app = appCtx;
            Voice.TapListener listener = new Voice.TapListener() {
                @Override public void onReady() { callbacks.onReady(); }
                @Override public void onPartial(String text) { callbacks.onPartial(text); }
                @Override public void onFinal(String text) { callbacks.onFinal(text); }
                @Override public void onError(int errorCode) { callbacks.onError(errorCode); }
                @Override public void onEndOfSpeech() { callbacks.onEndOfSpeech(); }
                @Override public void onLevel(float level) { callbacks.onLevel(level); }
                @Override public void onRms(float rmsDb) { callbacks.onRms(rmsDb); }
                @Override public void onCancelled() { callbacks.onCancelled(); }
                @Override public void onSpeech(boolean began) { callbacks.onSpeech(began); }
                @Override public void onSegment(String text) { callbacks.onSegment(text); }
                @Override public void onEndSegmented() { callbacks.onEndSegmented(); }
                @Override public void onFedFailed(boolean spoke) { callbacks.onFedFailed(spoke); }
            };
            SpeechRecognizer existing = probe instanceof SpeechRecognizer ? (SpeechRecognizer) probe : null;
            Voice.StartResult fed = null;
            if (!noFed && Voice.fedSessionFor(app, lang, langs)) {
                fed = Voice.startFedSession(app, existing, lang, new ArrayList<>(langs), listener);
                existing = null; // (destroyed by it)
            }
            Voice.StartResult res = fed != null && fed.started() ? fed
                    : !plainRuns && Voice.sessionFor(app)
                    ? Voice.startTapSession(app, existing, lang, new ArrayList<>(langs), listener)
                    : existing != null
                    ? Voice.startTapToTalkDetailedOn(app, existing, lang, new ArrayList<>(langs), listener)
                    : Voice.startTapToTalkDetailed(app, lang, new ArrayList<>(langs), listener);
            if (!res.started()) {
                return new RecognizerStartResult(null, res.status);
            }
            final Object token = res.token;
            RecognizerStartResult started = new RecognizerStartResult(new RecognizerHandle() {
                @Override
                public void finish() {
                    Voice.finishTapToTalk(token);
                }

                @Override
                public void destroy() {
                    Voice.cancelTapToTalk(token);
                }
            }, Voice.StartStatus.STARTED);
            started.way = res.way;
            return started;
        }

        @Override
        public void release() {
            plainRuns = false;
            noFed = false;
            Voice.releaseTapAudio();
        }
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
        public boolean requestMicPermission(SessionOwner owner, long permGen) {
            if (!(owner instanceof ActivityOwner)) return false;
            ActivityOwner ao = (ActivityOwner) owner;
            Activity a = ao.activity();
            if (a == null || a.isFinishing() || a.isDestroyed()) return false;
            long ownerGen = ao.ownerState.beginPermissionWait(SystemClock.uptimeMillis());
            ao.boundPermGen = ownerGen;
            pendingAndroidPermGen = permGen;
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
        public List<PublicRecording> activeRecordings() {
            if (Build.VERSION.SDK_INT < 24 || appCtx == null) return java.util.Collections.emptyList();
            try {
                if (audioManager == null) {
                    audioManager = (AudioManager) appCtx.getSystemService(Context.AUDIO_SERVICE);
                }
                if (audioManager == null) return java.util.Collections.emptyList();
                return toPublicRecordings(audioManager.getActiveRecordingConfigurations());
            } catch (Exception ignored) {
                return java.util.Collections.emptyList();
            }
        }

        @Override
        public void startCaptureWatch(final long sessionId, final Runnable onRecordingsChanged) {
            if (Build.VERSION.SDK_INT < 24 || appCtx == null) return;
            stopCaptureWatch(activeCaptureSessionId);
            activeCaptureSessionId = sessionId;
            activeCaptureStop = onRecordingsChanged;
            try {
                if (audioManager == null) {
                    audioManager = (AudioManager) appCtx.getSystemService(Context.AUDIO_SERVICE);
                }
                if (audioManager == null) return;
                recordingCallback = new AudioManager.AudioRecordingCallback() {
                    @Override
                    public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs) {
                        // Finding 6: ignore queued callbacks belonging to an earlier session.
                        if (activeCaptureSessionId != sessionId) return;
                        if (activeCaptureStop != null) activeCaptureStop.run();
                    }
                };
                audioManager.registerAudioRecordingCallback(recordingCallback, main);
            } catch (Exception ignored) {
                recordingCallback = null;
                activeCaptureSessionId = -1L;
            }
        }

        @Override
        public void stopCaptureWatch(long sessionId) {
            if (activeCaptureSessionId != -1L && activeCaptureSessionId != sessionId) return;
            activeCaptureSessionId = -1L;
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
        public void startLockWatch(final long token, final Runnable onLocked) {
            if (appCtx == null) return;
            stopLockWatch(activeLockWatchToken);
            activeLockWatchToken = token;
            activeLockStop = onLocked;
            try {
                screenOffReceiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context context, Intent intent) {
                        // Finding 6: ignore callbacks belonging to an earlier session/probe.
                        if (activeLockWatchToken != token) return;
                        if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction()) && activeLockStop != null) {
                            activeLockStop.run();
                        }
                    }
                };
                IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
                appCtx.registerReceiver(screenOffReceiver, f);
            } catch (Exception ignored) {
                screenOffReceiver = null;
                activeLockWatchToken = -1L;
            }
        }

        @Override
        public void stopLockWatch(long token) {
            if (token != 0 && activeLockWatchToken != -1L && activeLockWatchToken != token) return;
            activeLockWatchToken = -1L;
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
                        LanguageSupport result = classifyLanguageSupport(
                                lang, true,
                                rs.getOnlineLanguages(),
                                rs.getInstalledOnDeviceLanguages(),
                                rs.getSupportedOnDeviceLanguages(),
                                rs.getPendingOnDeviceLanguages());
                        cb.onResult(lang, result);
                    }

                    @Override
                    public void onError(int error) {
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

        @Override
        public void log(String line) {
            android.util.Log.i("MayaMic", line);
        }
    };

    private static final Controller controller =
            new Controller(SystemClock::uptimeMillis, androidScheduler, androidRecognizer, androidEnv);

    /**
     * Activity-backed owner holding ONLY weak references to its Activity and Application.
     * Lifecycle decisions live in plain-Java {@link OwnerState}.
     */
    private static final class ActivityOwner implements SessionOwner, Application.ActivityLifecycleCallbacks {
        private final WeakReference<Activity> ref;
        private final WeakReference<Application> appRef;
        final OwnerState ownerState;
        long boundPermGen = -1L;
        private final CopyOnWriteArrayList<Runnable> stopListeners = new CopyOnWriteArrayList<>();
        private boolean registered;

        ActivityOwner(Activity a) {
            this.ref = new WeakReference<>(a);
            Application app = a.getApplication();
            this.appRef = new WeakReference<>(app);
            boolean inFront = !a.isFinishing() && !a.isDestroyed() && a.hasWindowFocus()
                    && !androidEnv.isPhoneLocked();
            this.ownerState = new OwnerState(inFront, androidEnv.isPhoneLocked());
            if (app != null) {
                app.registerActivityLifecycleCallbacks(this);
                registered = true;
            }
        }

        Activity activity() {
            return ref.get();
        }

        @Override
        public boolean isActive() {
            Activity a = ref.get();
            if (a == null) {
                ownerState.onDestroyed();
                unregister();
                return false;
            }
            return ownerState.canListenNow(a.isFinishing() || a.isDestroyed(), androidEnv.isPhoneLocked());
        }

        @Override
        public void addStopListener(Runnable onStop) {
            if (onStop == null) return;
            if (!isActive()) {
                onStop.run();
                return;
            }
            stopListeners.addIfAbsent(onStop);
        }

        @Override
        public void removeStopListener(Runnable onStop) {
            if (onStop != null) stopListeners.remove(onStop);
        }

        private void fireStop() {
            for (Runnable r : stopListeners) {
                try {
                    r.run();
                } catch (Exception ignored) {
                }
            }
            stopListeners.clear();
        }

        private void unregister() {
            if (!registered) return;
            registered = false;
            Application app = appRef.get();
            if (app != null) {
                try {
                    app.unregisterActivityLifecycleCallbacks(this);
                } catch (Exception ignored) {
                }
            }
        }

        private boolean checkStale() {
            if (ref.get() == null) {
                ownerState.onDestroyed();
                fireStop();
                unregister();
                return true;
            }
            return false;
        }

        @Override
        public void onActivityResumed(Activity a) {
            if (checkStale() || a != ref.get()) return;
            PermWaitOutcome outcome = ownerState.onResumed(
                    SystemClock.uptimeMillis(), a.isFinishing() || a.isDestroyed(), androidEnv.isPhoneLocked());
            if (outcome == PermWaitOutcome.START_NOW && boundPermGen >= 0) {
                boundPermGen = -1L;
                controller.onDeferredPermissionResume(this, pendingAndroidPermGen);
            }
        }

        @Override
        public void onActivityPaused(Activity a) {
            if (checkStale() || a != ref.get()) return;
            // Active listening stops immediately; an open permission dialog wait stays alive for resume.
            if (ownerState.onPaused()) fireStop();
        }

        @Override
        public void onActivityStopped(Activity a) {
            if (checkStale() || a != ref.get()) return;
            ownerState.onStopped();
            fireStop();
        }

        @Override
        public void onActivityDestroyed(Activity a) {
            if (checkStale() || a != ref.get()) return;
            ownerState.onDestroyed();
            fireStop();
            unregister();
            activityOwners.remove(a);
        }

        @Override public void onActivityCreated(Activity a, Bundle b) { checkStale(); }
        @Override public void onActivityStarted(Activity a) { if (!checkStale() && a == ref.get()) ownerState.onStarted(); }
        @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { checkStale(); }
    }

    private TapToTalk() {
    }

    /** Returns a lifecycle-bound owner for an Activity (weakly cached, auto-cleaned on destroy). Main thread. */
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

    /** What was said, once, after a tap or silence ended the listening; null otherwise. Main thread. */
    static String takeSpoken() {
        return controller.takeSpoken();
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

    /**
     * Call from the Activity's permission callback. Starts listening ONLY when that same Activity is
     * resumed and unlocked; if the grant arrives while paused (before onResume), waits for onResume.
     * If the user already left, locked, or rotated, only the permission is kept.
     */
    static void onMicPermissionResult(Activity a, boolean granted) {
        if (a == null) return;
        appCtx = a.getApplicationContext();
        Activity pending = pendingPermActivity == null ? null : pendingPermActivity.get();
        pendingPermActivity = null;
        if (pending != a) return;
        ActivityOwner ao = activityOwners.get(a);
        if (ao == null) return;
        PermWaitOutcome outcome = ao.ownerState.onPermissionResult(
                ao.boundPermGen, granted, SystemClock.uptimeMillis(),
                a.isFinishing() || a.isDestroyed(), androidEnv.isPhoneLocked());
        if (outcome == PermWaitOutcome.START_NOW) {
            ao.boundPermGen = -1L;
            controller.onMicPermissionResult(pendingAndroidPermGen, true, true);
        } else if (outcome == PermWaitOutcome.WAIT_FOR_RESUME) {
            controller.onMicPermissionResult(pendingAndroidPermGen, true, false);
        } else if (outcome == PermWaitOutcome.DENIED) {
            ao.boundPermGen = -1L;
            controller.onMicPermissionResult(pendingAndroidPermGen, false, false);
        } else {
            ao.boundPermGen = -1L;
            controller.onMicPermissionResult(pendingAndroidPermGen, granted, false);
        }
    }

    /** Tap handler for an Activity screen: auto-cancels on pause/stop/destroy/lock and asks mic on first tap. */
    static void tap(Activity activity) {
        if (activity == null) return;
        CodexLive.stopSpeech(); // the person tapped the microphone: stop speech at once
        appCtx = activity.getApplicationContext();
        ensureLanguageLoaded(appCtx);
        controller.tap(owner(activity));
    }

    /** Tap handler with an explicit owner (for Bubble, use {@link #createBubbleOwner()}). */
    static void tap(SessionOwner owner, Context c) {
        CodexLive.stopSpeech(); // the person tapped the microphone: stop speech at once
        if (c != null) {
            appCtx = c.getApplicationContext();
            ensureLanguageLoaded(appCtx);
        }
        controller.tap(owner);
    }

    /** Starts listening for an Activity screen. Auto-cancels when the screen leaves or phone locks. */
    static boolean start(Activity activity) {
        if (activity == null) return false;
        CodexLive.stopSpeech(); // starting the microphone stops speech at once
        appCtx = activity.getApplicationContext();
        ensureLanguageLoaded(appCtx);
        return controller.start(owner(activity));
    }

    /** Starts listening for an explicit owner (screen or BubbleOwner). */
    static boolean start(SessionOwner owner, Context c) {
        CodexLive.stopSpeech(); // starting the microphone stops speech at once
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
        controller.invalidateSupportCache();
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

    /** Converts Android AudioRecordingConfigurations using public SDK getters only (no reflection). */
    private static List<PublicRecording> toPublicRecordings(List<AudioRecordingConfiguration> raw) {
        if (Build.VERSION.SDK_INT < 24 || raw == null || raw.isEmpty()) {
            return java.util.Collections.emptyList();
        }
        List<PublicRecording> out = new ArrayList<>(raw.size());
        for (AudioRecordingConfiguration cfg : raw) {
            if (cfg == null) continue;
            int sessionId = cfg.getClientAudioSessionId();
            int source = cfg.getClientAudioSource();
            boolean silenced = Build.VERSION.SDK_INT >= 29 && cfg.isClientSilenced();
            out.add(new PublicRecording(sessionId, source, silenced));
        }
        return out;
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
        if (s.doubted && !s.active()) return c.getString(Voice.doubtMessage(s.words));
        if (!s.ready && (s.state == State.LISTENING || s.state == State.HEARD)) {
            return c.getString(R.string.maya_voice_one_moment);
        }
        switch (s.state) {
            case READY:
                if (s.possiblyCutShort) {
                    return c.getString(R.string.maya_voice_state_cut_short);
                }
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
                if (s.stopReason == StopReason.MAX_DURATION) {
                    return c.getString(R.string.maya_voice_state_timeout_empty);
                }
                return c.getString(R.string.maya_voice_state_nothing_heard);
            case NO_INTERNET:
                return c.getString(R.string.maya_voice_state_no_internet);
            case BUSY:
                if (controller.isLiveBusyPrecheck()) return c.getString(R.string.maya_voice_state_busy_live);
                if (controller.isAlreadyRecordingPrecheck()) {
                    return c.getString(R.string.maya_voice_state_busy_already_recording);
                }
                if (s.stopReason == StopReason.CALL) return c.getString(R.string.maya_voice_state_busy_call);
                if (s.stopReason == StopReason.OTHER_APP_RECORDING) {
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
