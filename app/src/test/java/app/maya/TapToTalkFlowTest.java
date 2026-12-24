package app.maya;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Flow tests driving the real production {@link TapToTalk.OwnerState},
 * {@link TapToTalk#evaluateRecordings}, and {@link TapToTalk.Controller} using Android's
 * documented event ordering and public-only recording facts.
 */
public class TapToTalkFlowTest {

    private static final class FakeOwner implements TapToTalk.SessionOwner {
        final TapToTalk.OwnerState state = new TapToTalk.OwnerState(true, false);
        final List<Runnable> listeners = new ArrayList<>();

        @Override
        public boolean isActive() {
            return state.canListenNow();
        }

        @Override
        public void addStopListener(Runnable onStop) {
            if (!listeners.contains(onStop)) listeners.add(onStop);
        }

        @Override
        public void removeStopListener(Runnable onStop) {
            listeners.remove(onStop);
        }

        void pause() {
            if (state.onPaused()) fireStop();
        }

        void stop() {
            state.onStopped();
            fireStop();
        }

        void destroy() {
            state.onDestroyed();
            fireStop();
        }

        void resume(long nowMs, TapToTalk.Controller controller, long permGen) {
            TapToTalk.PermWaitOutcome out = state.onResumed(nowMs, false, false);
            if (out == TapToTalk.PermWaitOutcome.START_NOW) {
                controller.onDeferredPermissionResume(this, permGen);
            }
        }

        private void fireStop() {
            for (Runnable r : new ArrayList<>(listeners)) r.run();
            listeners.clear();
        }
    }

    private static final class ScheduledTask {
        final long dueMs;
        final Runnable task;
        boolean cancelled;

        ScheduledTask(long dueMs, Runnable task) {
            this.dueMs = dueMs;
            this.task = task;
        }
    }

    private static final class FakeScheduler implements TapToTalk.Scheduler {
        long now = 1000L;
        final List<ScheduledTask> tasks = new ArrayList<>();

        @Override
        public Object postDelayed(Runnable r, long delayMs) {
            ScheduledTask t = new ScheduledTask(now + delayMs, r);
            tasks.add(t);
            return t;
        }

        @Override
        public void cancel(Object handle) {
            if (handle instanceof ScheduledTask) ((ScheduledTask) handle).cancelled = true;
        }

        void advanceBy(long deltaMs) {
            long target = now + deltaMs;
            while (true) {
                ScheduledTask next = null;
                for (ScheduledTask t : tasks) {
                    if (!t.cancelled && t.dueMs <= target) {
                        if (next == null || t.dueMs < next.dueMs) next = t;
                    }
                }
                if (next == null) break;
                now = next.dueMs;
                next.cancelled = true;
                next.task.run();
            }
            now = target;
        }
    }

    private static final class FakeRecognizerHandle implements TapToTalk.RecognizerHandle {
        boolean finished;
        boolean destroyed;

        @Override
        public void finish() {
            finished = true;
        }

        @Override
        public void destroy() {
            destroyed = true;
        }
    }

    private static final class TestRig {
        final FakeScheduler scheduler = new FakeScheduler();
        final FakeOwner owner = new FakeOwner();
        final List<FakeRecognizerHandle> handles = new ArrayList<>();
        final List<TapToTalk.RecognizerCallbacks> callbacks = new ArrayList<>();
        final List<TapToTalk.Snapshot> emitted = new ArrayList<>();

        final Map<Long, Runnable> focusCallbacks = new HashMap<>();
        final Map<Long, Runnable> captureCallbacks = new HashMap<>();
        final Map<Long, Runnable> lockCallbacks = new HashMap<>();

        boolean liveVoiceBusy;
        TapToTalk.MicPermission micPerm = TapToTalk.MicPermission.GRANTED;
        boolean canPromptMic = true;
        int permPrompts;
        long lastPermGen = -1L;
        boolean recognitionAvailable = true;
        boolean phoneLocked;
        int audioMode = TapToTalk.AUDIO_MODE_NORMAL;
        List<TapToTalk.PublicRecording> recordings = new ArrayList<>();
        boolean grantAudioFocus = true;
        boolean hasFocus;
        long activeCaptureSession = -1L;
        long activeLockToken = -1L;
        boolean preflightSupport;
        boolean mixedEnabled = true;
        Voice.StartStatus nextStartStatus = Voice.StartStatus.STARTED;
        int startCalls;
        int supportProbes;
        int cancelledProbes;
        boolean syncSupport = true;
        TapToTalk.LanguageSupport nextSupport = TapToTalk.LanguageSupport.READY;
        Object pendingProbeToken;

        final TapToTalk.Controller controller = new TapToTalk.Controller(
                () -> scheduler.now,
                scheduler,
                (lang, langs, cb) -> {
                    startCalls++;
                    if (nextStartStatus != Voice.StartStatus.STARTED) {
                        return new TapToTalk.RecognizerStartResult(null, nextStartStatus);
                    }
                    FakeRecognizerHandle h = new FakeRecognizerHandle();
                    handles.add(h);
                    callbacks.add(cb);
                    return new TapToTalk.RecognizerStartResult(h, Voice.StartStatus.STARTED);
                },
                new TapToTalk.EnvPort() {
                    @Override public boolean isLiveVoiceBusy() { return liveVoiceBusy; }
                    @Override public TapToTalk.MicPermission micPermission(TapToTalk.SessionOwner o) { return micPerm; }
                    @Override
                    public boolean requestMicPermission(TapToTalk.SessionOwner o, long permGen) {
                        if (!canPromptMic) return false;
                        permPrompts++;
                        lastPermGen = permGen;
                        if (o instanceof FakeOwner) {
                            ((FakeOwner) o).state.beginPermissionWait(scheduler.now);
                        }
                        return true;
                    }
                    @Override public boolean isRecognitionAvailable() { return recognitionAvailable; }
                    @Override public boolean isPhoneLocked() { return phoneLocked; }
                    @Override public int audioMode() { return audioMode; }
                    @Override public List<TapToTalk.PublicRecording> activeRecordings() { return recordings; }
                    @Override
                    public boolean requestAudioFocus(long sessionId, Runnable focusLost) {
                        if (!grantAudioFocus) return false;
                        hasFocus = true;
                        focusCallbacks.put(sessionId, focusLost);
                        return true;
                    }
                    @Override
                    public void abandonAudioFocus(long sessionId) {
                        hasFocus = false;
                        focusCallbacks.remove(sessionId);
                    }
                    @Override
                    public void startCaptureWatch(long sessionId, Runnable cb) {
                        activeCaptureSession = sessionId;
                        captureCallbacks.put(sessionId, cb);
                    }
                    @Override
                    public void stopCaptureWatch(long sessionId) {
                        if (activeCaptureSession == sessionId) activeCaptureSession = -1L;
                        captureCallbacks.remove(sessionId);
                    }
                    @Override
                    public void startLockWatch(long token, Runnable cb) {
                        activeLockToken = token;
                        lockCallbacks.put(token, cb);
                    }
                    @Override
                    public void stopLockWatch(long token) {
                        if (activeLockToken == token) activeLockToken = -1L;
                        lockCallbacks.remove(token);
                    }
                    @Override
                    public Object checkSupport(String lang, TapToTalk.SupportCallback cb) {
                        supportProbes++;
                        if (syncSupport) {
                            cb.onResult(lang, nextSupport);
                            return null;
                        }
                        pendingProbeToken = new Object();
                        return pendingProbeToken;
                    }
                    @Override
                    public void cancelSupport(Object handle) {
                        cancelledProbes++;
                        pendingProbeToken = null;
                    }
                    @Override public void onChanged(TapToTalk.Snapshot s) { emitted.add(s); }
                    @Override public boolean shouldPreflightSupport() { return preflightSupport; }
                    @Override public boolean mixedEnabled() { return mixedEnabled; }
                }
        );

        FakeRecognizerHandle lastHandle() {
            return handles.get(handles.size() - 1);
        }

        TapToTalk.RecognizerCallbacks lastCb() {
            return callbacks.get(callbacks.size() - 1);
        }

        TapToTalk.Snapshot lastSnap() {
            return emitted.get(emitted.size() - 1);
        }

        void assertMicFullyReleased() {
            assertFalse("controller must not report listening", controller.isListening());
            assertFalse("audio focus must be released", hasFocus);
            assertEquals("capture watch must be stopped", -1L, activeCaptureSession);
            assertEquals("lock watch must be stopped", -1L, activeLockToken);
            assertTrue("owner stop listener must be removed", owner.listeners.isEmpty());
            if (!handles.isEmpty()) {
                assertTrue("recognizer must be destroyed", lastHandle().destroyed);
            }
        }
    }

    // ------------------------------------------------------------------ Finding 1: Android permission-dialog event order

    @Test
    public void ownerStateHandlesPermissionGrantBeforeResumeLeaveRotationAndTimeout() {
        // 1. Grant before resume (common Android order): pause from dialog keeps wait;
        //    grant while paused returns WAIT_FOR_RESUME; resume returns START_NOW.
        TapToTalk.OwnerState normal = new TapToTalk.OwnerState(true, false);
        long g1 = normal.beginPermissionWait(1000L);
        assertTrue(normal.onPaused()); // dialog opens
        assertFalse(normal.canListenNow());
        assertEquals(TapToTalk.PermWaitOutcome.WAIT_FOR_RESUME,
                normal.onPermissionResult(g1, true, 2000L, false, false));
        assertEquals(TapToTalk.PermWaitOutcome.START_NOW,
                normal.onResumed(2200L, false, false));
        assertTrue(normal.canListenNow());

        // 2. Leave app (onStopped) before grant: grant only saves permission, never starts.
        TapToTalk.OwnerState left = new TapToTalk.OwnerState(true, false);
        long g2 = left.beginPermissionWait(1000L);
        left.onPaused();
        left.onStopped(); // Home / switch app
        assertEquals(TapToTalk.PermWaitOutcome.EXPIRED_OR_LEFT,
                left.onPermissionResult(g2, true, 2000L, false, false));
        assertEquals(TapToTalk.PermWaitOutcome.NONE,
                left.onResumed(5000L, false, false));

        // 3. Rotation while permission dialog is open: old Activity stops + destroys -> never starts.
        TapToTalk.OwnerState rotated = new TapToTalk.OwnerState(true, false);
        long g3 = rotated.beginPermissionWait(1000L);
        rotated.onPaused();
        rotated.onStopped();
        rotated.onDestroyed();
        assertEquals(TapToTalk.PermWaitOutcome.EXPIRED_OR_LEFT,
                rotated.onPermissionResult(g3, true, 1500L, true, false));
        assertFalse(rotated.canListenNow());

        // 4. Phone locked while dialog open: cancels wait.
        TapToTalk.OwnerState locked = new TapToTalk.OwnerState(true, false);
        long g4 = locked.beginPermissionWait(1000L);
        locked.onPaused();
        locked.onLocked();
        assertEquals(TapToTalk.PermWaitOutcome.EXPIRED_OR_LEFT,
                locked.onPermissionResult(g4, true, 2000L, false, true));

        // 5. Permission wait expires after PERM_WAIT_TIMEOUT_MS.
        TapToTalk.OwnerState timedOut = new TapToTalk.OwnerState(true, false);
        long g5 = timedOut.beginPermissionWait(1000L);
        timedOut.onPaused();
        assertEquals(TapToTalk.PermWaitOutcome.EXPIRED_OR_LEFT,
                timedOut.onPermissionResult(g5, true, 1000L + TapToTalk.PERM_WAIT_TIMEOUT_MS + 1, false, false));

        // 6. Stale / duplicate permission callback ignored.
        TapToTalk.OwnerState dup = new TapToTalk.OwnerState(true, false);
        long oldGen = dup.beginPermissionWait(1000L);
        long newGen = dup.beginPermissionWait(1500L);
        assertEquals(TapToTalk.PermWaitOutcome.NONE,
                dup.onPermissionResult(oldGen, true, 2000L, false, false));
        assertEquals(TapToTalk.PermWaitOutcome.START_NOW,
                dup.onPermissionResult(newGen, true, 2000L, false, false));
    }

    @Test
    public void firstTapWaitsForResumeAfterGrantAndDoesNotStartAfterLeave() {
        // Grant arrives while paused -> controller waits until onResume, then starts once.
        TestRig rig = new TestRig();
        rig.micPerm = TapToTalk.MicPermission.CAN_ASK;
        rig.controller.tap(rig.owner);
        assertEquals(1, rig.permPrompts);
        long permGen = rig.lastPermGen;
        long ownerGen = rig.owner.state.permGeneration();

        rig.owner.pause(); // system permission dialog pauses Activity
        rig.micPerm = TapToTalk.MicPermission.GRANTED;
        TapToTalk.PermWaitOutcome out = rig.owner.state.onPermissionResult(
                ownerGen, true, rig.scheduler.now + 500L, false, false);
        assertEquals(TapToTalk.PermWaitOutcome.WAIT_FOR_RESUME, out);
        rig.controller.onMicPermissionResult(permGen, true, false);
        assertEquals(0, rig.startCalls); // MUST NOT start while paused!

        rig.owner.resume(rig.scheduler.now + 700L, rig.controller, permGen);
        assertEquals(1, rig.startCalls);
        assertTrue(rig.controller.isListening());
        rig.owner.pause();
        rig.assertMicFullyReleased();

        // User leaves app (onStopped) before grant -> MUST NOT start.
        TestRig left = new TestRig();
        left.micPerm = TapToTalk.MicPermission.CAN_ASK;
        left.controller.tap(left.owner);
        long leftPermGen = left.lastPermGen;
        long leftOwnerGen = left.owner.state.permGeneration();
        left.owner.pause();
        left.owner.stop();
        left.micPerm = TapToTalk.MicPermission.GRANTED;
        assertEquals(TapToTalk.PermWaitOutcome.EXPIRED_OR_LEFT,
                left.owner.state.onPermissionResult(leftOwnerGen, true, left.scheduler.now + 500L, false, false));
        left.controller.onMicPermissionResult(leftPermGen, true, false);
        left.owner.resume(left.scheduler.now + 1000L, left.controller, leftPermGen);
        assertEquals(0, left.startCalls);
    }

    // ------------------------------------------------------------------ Finding 2: public recording facts only

    @Test
    public void publicRecordingsDetectBusyBeforeStartSecondRecorderSilencedAndIgnoreHotword() {
        TapToTalk.PublicRecording wakeWord =
                new TapToTalk.PublicRecording(1, TapToTalk.AUDIO_SOURCE_HOTWORD, false);
        TapToTalk.PublicRecording recA =
                new TapToTalk.PublicRecording(42, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, false);
        TapToTalk.PublicRecording recASilenced =
                new TapToTalk.PublicRecording(42, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, true);
        TapToTalk.PublicRecording recB =
                new TapToTalk.PublicRecording(99, TapToTalk.AUDIO_SOURCE_MIC, false);

        // Before launch: empty or hotword-only is CLEAR; any non-hotword recording is BUSY.
        assertEquals(TapToTalk.CaptureStatus.CLEAR,
                TapToTalk.evaluateRecordings(Collections.<TapToTalk.PublicRecording>emptyList(), false, -1).status);
        assertEquals(TapToTalk.CaptureStatus.CLEAR,
                TapToTalk.evaluateRecordings(Collections.singletonList(wakeWord), false, -1).status);
        assertEquals(TapToTalk.CaptureStatus.BUSY_BEFORE_START,
                TapToTalk.evaluateRecordings(Collections.singletonList(recA), false, -1).status);
        assertEquals(TapToTalk.CaptureStatus.BUSY_BEFORE_START,
                TapToTalk.evaluateRecordings(Collections.singletonList(recASilenced), false, -1).status);

        // During a session: 1 unsilenced recorder is expected; hotword alongside it is ignored.
        TapToTalk.CaptureDecision first =
                TapToTalk.evaluateRecordings(Arrays.asList(wakeWord, recA), true, -1);
        assertEquals(TapToTalk.CaptureStatus.EXPECTED_ACTIVE, first.status);
        assertEquals(42, first.expectedSessionId);

        // Second non-hotword recorder -> OTHER_RECORDER_ACTIVE.
        assertEquals(TapToTalk.CaptureStatus.OTHER_RECORDER_ACTIVE,
                TapToTalk.evaluateRecordings(Arrays.asList(recA, recB), true, 42).status);

        // Single recorder silenced -> SILENCED.
        assertEquals(TapToTalk.CaptureStatus.SILENCED,
                TapToTalk.evaluateRecordings(Collections.singletonList(recASilenced), true, 42).status);

        // Single recorder with a different session id -> OTHER_RECORDER_ACTIVE.
        assertEquals(TapToTalk.CaptureStatus.OTHER_RECORDER_ACTIVE,
                TapToTalk.evaluateRecordings(Collections.singletonList(recB), true, 42).status);
    }

    @Test
    public void controllerRefusesPreExistingRecorderAndStopsOnSecondOrSilenced() {
        TestRig busy = new TestRig();
        busy.recordings = Collections.singletonList(
                new TapToTalk.PublicRecording(10, TapToTalk.AUDIO_SOURCE_MIC, false));
        assertFalse(busy.controller.start(busy.owner));
        assertEquals(0, busy.startCalls);
        assertTrue(busy.controller.isAlreadyRecordingPrecheck());
        assertEquals(TapToTalk.State.BUSY, busy.lastSnap().state);

        // Wake word alone must NOT block start.
        TestRig wakeOnly = new TestRig();
        wakeOnly.recordings = Collections.singletonList(
                new TapToTalk.PublicRecording(1, TapToTalk.AUDIO_SOURCE_HOTWORD, false));
        assertTrue(wakeOnly.controller.start(wakeOnly.owner));
        wakeOnly.lastCb().onPartial("open maps");

        // Second non-wake-word recorder appears mid-session -> stops and keeps words.
        long sid = wakeOnly.activeCaptureSession;
        wakeOnly.recordings = Arrays.asList(
                new TapToTalk.PublicRecording(42, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, false),
                new TapToTalk.PublicRecording(77, TapToTalk.AUDIO_SOURCE_MIC, false));
        wakeOnly.captureCallbacks.get(sid).run();
        wakeOnly.assertMicFullyReleased();
        assertEquals(TapToTalk.State.BUSY, wakeOnly.lastSnap().state);
        assertEquals("open maps", wakeOnly.lastSnap().words);
    }

    // ------------------------------------------------------------------ Finding 3: 60 s graceful cap & late final

    @Test
    public void maxDurationFinishesGracefullyAndLateFinalIsAcceptedOnlyUntilUserActs() {
        TestRig rig = new TestRig();
        assertTrue(rig.controller.start(rig.owner));
        rig.lastCb().onReady();
        rig.lastCb().onPartial("remind me tomorrow");

        // At 60 s: MUST finish gracefully (WORKING), NOT destroy immediately.
        rig.scheduler.advanceBy(TapToTalk.MAX_SESSION_MS);
        assertTrue(rig.lastHandle().finished);
        assertFalse(rig.lastHandle().destroyed);
        assertEquals(TapToTalk.State.WORKING, rig.lastSnap().state);
        assertEquals(TapToTalk.StopReason.MAX_DURATION, rig.lastSnap().stopReason);

        // 3 s WORKING timer expires -> mic closed, words kept and marked possiblyCutShort.
        rig.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
        rig.assertMicFullyReleased();
        assertEquals(TapToTalk.State.READY, rig.lastSnap().state);
        assertEquals("remind me tomorrow", rig.lastSnap().words);
        assertTrue(rig.lastSnap().possiblyCutShort);

        // Late final for that same session arrives BEFORE user edits/taps -> ACCEPTED.
        rig.lastCb().onFinal("remind me tomorrow at nine");
        assertEquals("remind me tomorrow at nine", rig.lastSnap().words);
        assertFalse(rig.lastSnap().possiblyCutShort);

        // A second late final after user edited words must NEVER overwrite newer text.
        TestRig blocked = new TestRig();
        assertTrue(blocked.controller.start(blocked.owner));
        blocked.lastCb().onPartial("partial one");
        blocked.scheduler.advanceBy(TapToTalk.MAX_SESSION_MS + TapToTalk.FINISHING_TIMEOUT_MS);
        assertTrue(blocked.lastSnap().possiblyCutShort);
        blocked.controller.onUserEditedWords();
        blocked.lastCb().onFinal("stale late final");
        assertEquals("partial one", blocked.lastSnap().words);
    }

    // ------------------------------------------------------------------ Finding 4: ONLY READY is cached

    @Test
    public void onlyReadySupportResultIsCachedAndNonReadyIsRechecked() {
        TestRig rig = new TestRig();
        rig.preflightSupport = true;

        for (TapToTalk.LanguageSupport nonReady : new TapToTalk.LanguageSupport[]{
                TapToTalk.LanguageSupport.DOWNLOADING,
                TapToTalk.LanguageSupport.NOT_DOWNLOADED,
                TapToTalk.LanguageSupport.MISSING}) {
            rig.nextSupport = nonReady;
            assertFalse(rig.controller.start(rig.owner));
            assertEquals(TapToTalk.State.LANGUAGE_MISSING, rig.lastSnap().state);
        }
        assertEquals(3, rig.supportProbes);

        // User installs pack and taps again -> re-probes, gets READY, starts and caches.
        rig.nextSupport = TapToTalk.LanguageSupport.READY;
        assertTrue(rig.controller.start(rig.owner));
        assertEquals(4, rig.supportProbes);
        rig.lastCb().onFinal("ok");

        // Next tap hits READY cache without probing again.
        assertTrue(rig.controller.start(rig.owner));
        assertEquals(4, rig.supportProbes);
        rig.controller.cancel(TapToTalk.StopReason.USER_TAP);
    }

    // ------------------------------------------------------------------ Finding 6: session-scoped callbacks

    @Test
    public void staleFocusCaptureAndLockCallbacksDoNotCancelNewSession() {
        TestRig rig = new TestRig();
        assertTrue(rig.controller.start(rig.owner));
        Runnable oldFocusLost = new ArrayList<>(rig.focusCallbacks.values()).get(0);
        Runnable oldCapture = new ArrayList<>(rig.captureCallbacks.values()).get(0);
        Runnable oldLock = new ArrayList<>(rig.lockCallbacks.values()).get(0);
        rig.controller.cancel(TapToTalk.StopReason.USER_TAP);

        // Start a brand-new replacement session.
        assertTrue(rig.controller.start(rig.owner));
        rig.lastCb().onReady();
        rig.lastCb().onPartial("new session words");

        // Fire all three stale callbacks from session 1 -> session 2 MUST stay alive!
        oldFocusLost.run();
        oldCapture.run();
        oldLock.run();
        assertTrue(rig.controller.isListening());
        assertEquals("new session words", rig.lastSnap().words);
        rig.owner.pause();
        rig.assertMicFullyReleased();
    }

    // ------------------------------------------------------------------ core lifecycle regression tests

    @Test
    public void screenLeftBubbleCloseCallModesSilentServiceAndWorkingStop() {
        // Bubble close releases mic.
        TestRig bRig = new TestRig();
        TapToTalk.BubbleOwner bubble = TapToTalk.createBubbleOwner();
        assertTrue(bRig.controller.start(bubble));
        bubble.close();
        assertFalse(bRig.controller.isListening());
        assertTrue(bRig.lastHandle().destroyed);

        // All call modes refused.
        for (int mode : new int[]{
                TapToTalk.AUDIO_MODE_RINGTONE,
                TapToTalk.AUDIO_MODE_IN_CALL,
                TapToTalk.AUDIO_MODE_IN_COMMUNICATION,
                TapToTalk.AUDIO_MODE_CALL_SCREENING}) {
            TestRig cRig = new TestRig();
            cRig.audioMode = mode;
            assertFalse(cRig.controller.start(cRig.owner));
            assertEquals(TapToTalk.State.BUSY, cRig.lastSnap().state);
        }

        // Silent service watchdog releases mic.
        TestRig sRig = new TestRig();
        assertTrue(sRig.controller.start(sRig.owner));
        sRig.scheduler.advanceBy(TapToTalk.SILENT_SERVICE_WATCHDOG_MS);
        sRig.assertMicFullyReleased();
        assertEquals(TapToTalk.State.ERROR, sRig.lastSnap().state);

        // WORKING Stop ends immediately keeping words.
        TestRig wRig = new TestRig();
        wRig.controller.tap(wRig.owner);
        wRig.lastCb().onReady();
        wRig.lastCb().onPartial("keep this");
        wRig.scheduler.advanceBy(TapToTalk.DOUBLE_TAP_MS);
        wRig.controller.tap(wRig.owner); // -> WORKING
        assertEquals(TapToTalk.State.WORKING, wRig.lastSnap().state);
        wRig.controller.tap(wRig.owner); // -> immediate cancel
        wRig.assertMicFullyReleased();
        assertEquals("keep this", wRig.lastSnap().words);
    }

    @Test
    public void errorOnStartAndLanguageChangeWhileListening() {
        TestRig busy = new TestRig();
        busy.nextStartStatus = Voice.StartStatus.BUSY;
        assertFalse(busy.controller.start(busy.owner));
        assertEquals(TapToTalk.State.BUSY, busy.lastSnap().state);
        assertTrue(busy.lastSnap().startFailed);

        TestRig err = new TestRig();
        err.nextStartStatus = Voice.StartStatus.ERROR;
        assertFalse(err.controller.start(err.owner));
        assertEquals(TapToTalk.State.ERROR, err.lastSnap().state);
        assertTrue(err.lastSnap().startFailed);

        TestRig lang = new TestRig();
        assertTrue(lang.controller.start(lang.owner));
        lang.lastCb().onPartial("kal alarm");
        lang.controller.changeLanguage(TapToTalk.LANG_TA_IN);
        lang.assertMicFullyReleased();
        assertEquals("kal alarm", lang.lastSnap().words);
        assertEquals(1, lang.startCalls);
    }
}
