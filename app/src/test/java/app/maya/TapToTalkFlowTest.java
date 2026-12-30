package app.maya;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Flow tests driving the real production {@link TapToTalk.OwnerState},
 * {@link TapToTalk#evaluateRecordings}, and {@link TapToTalk.Controller} using Android's
 * documented event ordering and public-only recording facts.
 *
 * <p>Keeps all 13 original flow tests from {@code e222a49} next to the 9 review-2 tests, plus
 * tests for the 6 s final-result wait through the real {@link Voice.TapGate}, the 1.5 s recorder
 * conflict grace and busy retry override, and the bubble permission route.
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

        void leave() {
            stop();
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
        final Voice.TapGate gate = new Voice.TapGate();
        final Object run = gate.start();
        final Object probe;
        final Map<Object, Integer> probeDestroys;
        boolean finished;
        boolean destroyed;
        int destroyCount;

        FakeRecognizerHandle(Object probe, Map<Object, Integer> probeDestroys) {
            this.probe = probe;
            this.probeDestroys = probeDestroys;
        }

        void destroyRecognizerNow() {
            if (destroyed) return;
            destroyed = true;
            destroyCount++;
            if (probe != null) probeDestroys.merge(probe, 1, Integer::sum);
        }

        @Override
        public void finish() {
            finished = true;
            gate.onFinishRequested(run);
        }

        @Override
        public void destroy() {
            if (gate.close(run)) destroyRecognizerNow();
        }
    }

    private static final class TestRig {
        final FakeScheduler scheduler = new FakeScheduler();
        final FakeOwner owner = new FakeOwner();
        final List<FakeRecognizerHandle> handles = new ArrayList<>();
        final List<TapToTalk.RecognizerCallbacks> callbacks = new ArrayList<>();
        final List<TapToTalk.Snapshot> emitted = new ArrayList<>();

        final Map<Long, Runnable> captureCallbacks = new HashMap<>();
        final Map<Long, Runnable> lockCallbacks = new HashMap<>();
        final List<String> logs = new ArrayList<>();

        boolean liveVoiceBusy;
        TapToTalk.MicPermission micPerm = TapToTalk.MicPermission.GRANTED;
        boolean canPromptMic = true;
        int permPrompts;
        long lastPermGen = -1L;
        boolean recognitionAvailable = true;
        boolean phoneLocked;
        int audioMode = TapToTalk.AUDIO_MODE_NORMAL;
        List<TapToTalk.PublicRecording> recordings = new ArrayList<>();
        long activeCaptureSession = -1L;
        long activeLockToken = -1L;
        boolean preflightSupport;
        boolean mixedEnabled = true;
        Voice.StartStatus nextStartStatus = Voice.StartStatus.STARTED;
        int startCalls;
        int releases;
        int sessionFailures;
        int fedFailures;
        /** How the next starts listen. */
        String way = SpeechDoubt.RUNS;
        int supportProbes;
        int cancelledProbes;
        boolean syncSupport = true;
        TapToTalk.LanguageSupport nextSupport = TapToTalk.LanguageSupport.READY;
        Object pendingProbeToken;
        TapToTalk.SupportCallback pendingSupportCallback;
        String pendingSupportLang;
        final Map<Object, Integer> probeDestroys = new IdentityHashMap<>();

        final TapToTalk.Controller controller = new TapToTalk.Controller(
                () -> scheduler.now,
                scheduler,
                new TapToTalk.RecognizerPort() {
                    @Override
                    public TapToTalk.RecognizerStartResult start(String lang, List<String> langs,
                                                                 TapToTalk.RecognizerCallbacks cb, Object probe) {
                        startCalls++;
                        if (nextStartStatus != Voice.StartStatus.STARTED) {
                            if (probe != null) probeDestroys.merge(probe, 1, Integer::sum);
                            return new TapToTalk.RecognizerStartResult(null, nextStartStatus);
                        }
                        FakeRecognizerHandle h = new FakeRecognizerHandle(probe, probeDestroys);
                        handles.add(h);
                        callbacks.add(cb);
                        TapToTalk.RecognizerStartResult res =
                                new TapToTalk.RecognizerStartResult(h, Voice.StartStatus.STARTED);
                        res.way = way;
                        return res;
                    }

                    @Override
                    public void fedFailed() {
                        fedFailures++;
                        way = SpeechDoubt.SESSION;
                    }

                    @Override
                    public void sessionFailed() {
                        sessionFailures++;
                        way = SpeechDoubt.RUNS;
                    }

                    @Override
                    public void release() {
                        releases++;
                    }
                },
                new TapToTalk.EnvPort() {
                    @Override public boolean isLiveVoiceBusy() { return liveVoiceBusy; }
                    @Override public TapToTalk.MicPermission micPermission(TapToTalk.SessionOwner o) { return micPerm; }
                    @Override
                    public boolean requestMicPermission(TapToTalk.SessionOwner o, long permGen) {
                        if (!canPromptMic || !(o instanceof FakeOwner)) return false;
                        permPrompts++;
                        lastPermGen = permGen;
                        ((FakeOwner) o).state.beginPermissionWait(scheduler.now);
                        return true;
                    }
                    @Override public boolean isRecognitionAvailable() { return recognitionAvailable; }
                    @Override public boolean isPhoneLocked() { return phoneLocked; }
                    @Override public int audioMode() { return audioMode; }
                    @Override public List<TapToTalk.PublicRecording> activeRecordings() { return recordings; }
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
                        probeDestroys.put(pendingProbeToken, 0);
                        pendingSupportCallback = cb;
                        pendingSupportLang = lang;
                        return pendingProbeToken;
                    }
                    @Override
                    public void cancelSupport(Object handle) {
                        cancelledProbes++;
                        if (handle != null) probeDestroys.merge(handle, 1, Integer::sum);
                        if (handle == pendingProbeToken) pendingProbeToken = null;
                    }
                    @Override public void onChanged(TapToTalk.Snapshot s) { emitted.add(s); }
                    @Override public boolean shouldPreflightSupport() { return preflightSupport; }
                    @Override public boolean mixedEnabled() { return mixedEnabled; }
                    @Override public void log(String line) { logs.add(line); }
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

        /** Simulates the production Voice listener gate: delivers onResults only if the gate accepts this run/state. */
        boolean deliverFromRecognizerFinal(String text) {
            return deliverFromRecognizerFinalAt(handles.size() - 1, text);
        }

        boolean deliverFromRecognizerFinalAt(int index, String text) {
            FakeRecognizerHandle h = handles.get(index);
            if (!h.gate.acceptsTerminalCallback(h.run)) return false;
            h.gate.closeAll();
            h.destroyRecognizerNow();
            callbacks.get(index).onFinal(text);
            return true;
        }

        /** Simulates the production Voice listener gate for onError. */
        boolean deliverFromRecognizerError(int code) {
            FakeRecognizerHandle h = lastHandle();
            if (!h.gate.acceptsTerminalCallback(h.run)) return false;
            h.gate.closeAll();
            h.destroyRecognizerNow();
            lastCb().onError(code);
            return true;
        }

        /** Simulates the production Voice listener gate for onEndOfSpeech. */
        boolean deliverFromRecognizerEndOfSpeech() {
            FakeRecognizerHandle h = lastHandle();
            if (!h.gate.onEndOfSpeech(h.run)) return false;
            lastCb().onEndOfSpeech();
            return true;
        }

        /** Simulates Buddy's voice starting during the final wait: Voice.stopListening closes the gate. */
        boolean deliverFromRecognizerCancelled() {
            FakeRecognizerHandle h = lastHandle();
            if (!h.gate.active()) return false;
            h.gate.closeAll();
            h.destroyRecognizerNow();
            lastCb().onCancelled();
            return true;
        }

        int probeDestroyed(Object probe) {
            Integer n = probeDestroys.get(probe);
            return n == null ? 0 : n;
        }

        void answerPendingSupport(TapToTalk.LanguageSupport support) {
            TapToTalk.SupportCallback cb = pendingSupportCallback;
            if (cb != null) cb.onResult(pendingSupportLang, support);
        }

        void assertRecognizerStillActiveWaitingForFinal() {
            assertTrue("session stays in WORKING", controller.isListening());
            assertTrue("Voice run stays active (gate FINISHING)", lastHandle().gate.active());
            assertEquals(Voice.TapGate.State.FINISHING, lastHandle().gate.state());
            assertTrue("recognizer was asked to finish gracefully", lastHandle().finished);
            assertFalse("recognizer must NOT be destroyed while waiting", lastHandle().destroyed);
            assertTrue("owner stop listener stays while session active", !owner.listeners.isEmpty());
        }

        void assertMicFullyReleased() {
            assertFalse("controller must not report listening", controller.isListening());
            assertEquals("capture watch must be stopped", -1L, activeCaptureSession);
            assertEquals("lock watch must be stopped", -1L, activeLockToken);
            assertTrue("owner stop listener must be removed", owner.listeners.isEmpty());
            if (!handles.isEmpty()) {
                assertTrue("recognizer must be destroyed", lastHandle().destroyed);
                assertFalse("Voice gate must be closed", lastHandle().gate.acceptsTerminalCallback(lastHandle().run));
            }
        }
    }

    // ------------------------------------------------------------------ 13 original tests from e222a49

    @Test
    public void screenLeftReleasesMicAndKeepsWords() {
        TestRig rig = new TestRig();
        assertTrue(rig.controller.start(rig.owner));
        rig.lastCb().onReady();
        rig.lastCb().onPartial("open calendar");
        assertTrue(rig.controller.isListening());

        rig.owner.leave();
        rig.assertMicFullyReleased();
        assertEquals(TapToTalk.State.READY, rig.lastSnap().state);
        assertEquals(TapToTalk.StopReason.SCREEN_LEFT, rig.lastSnap().stopReason);
        assertEquals("open calendar", rig.lastSnap().words);
    }

    @Test
    public void bubbleOwnerCloseReleasesMic() {
        TestRig rig = new TestRig();
        TapToTalk.BubbleOwner bubble = TapToTalk.createBubbleOwner();
        assertTrue(rig.controller.start(bubble));
        rig.lastCb().onPartial("play music");

        bubble.close();
        assertFalse(rig.controller.isListening());
        assertTrue(rig.lastHandle().destroyed);
        assertEquals("play music", rig.lastSnap().words);
    }

    @Test
    public void phoneLockedReleasesMic() {
        TestRig rig = new TestRig();
        assertTrue(rig.controller.start(rig.owner));
        rig.lastCb().onPartial("remind me");

        rig.phoneLocked = true;
        rig.lockCallbacks.get(rig.activeLockToken).run();
        rig.assertMicFullyReleased();
        assertEquals(TapToTalk.StopReason.PHONE_LOCKED, rig.lastSnap().stopReason);
        assertEquals("remind me", rig.lastSnap().words);
    }

    @Test
    public void callAlreadyOnRefusesAllCallModesIncludingVoip() {
        for (int mode : new int[]{
                TapToTalk.AUDIO_MODE_RINGTONE,
                TapToTalk.AUDIO_MODE_IN_CALL,
                TapToTalk.AUDIO_MODE_IN_COMMUNICATION,
                TapToTalk.AUDIO_MODE_CALL_SCREENING}) {
            TestRig rig = new TestRig();
            rig.audioMode = mode;
            assertFalse("must refuse audioMode=" + mode, rig.controller.start(rig.owner));
            assertEquals(0, rig.startCalls);
            assertEquals(TapToTalk.State.BUSY, rig.lastSnap().state);
            assertEquals(TapToTalk.StopReason.CALL, rig.lastSnap().stopReason);
            rig.assertMicFullyReleased();
        }
    }

    @Test
    public void callBeginsMidSessionReleasesMicImmediately() {
        TestRig rig = new TestRig();
        assertTrue(rig.controller.start(rig.owner));
        rig.lastCb().onReady();
        rig.lastCb().onPartial("send message");

        rig.audioMode = TapToTalk.AUDIO_MODE_IN_COMMUNICATION;
        rig.scheduler.advanceBy(TapToTalk.CALL_POLL_MS);
        rig.assertMicFullyReleased();
        assertEquals(TapToTalk.State.BUSY, rig.lastSnap().state);
        assertEquals(TapToTalk.StopReason.CALL, rig.lastSnap().stopReason);
        assertEquals("send message", rig.lastSnap().words);
    }

    @Test
    public void speechServiceFocusAfterStartKeepsListeningAndFinalIsHandedOverOnce() {
        TestRig rig = new TestRig();
        assertTrue(rig.controller.start(rig.owner));
        rig.lastCb().onReady();
        // The speech service takes audio focus itself right after start; TapToTalk takes none and watches none.
        rig.lastCb().onPartial("book a cab");
        assertEquals("book a cab", rig.lastSnap().words);
        rig.scheduler.advanceBy(TapToTalk.CALL_POLL_MS);
        assertTrue("service focus ownership must not cancel our own recogniser", rig.controller.isListening());
        rig.lastCb().onPartial("book a cab to the station");
        assertEquals("book a cab to the station", rig.lastSnap().words);

        rig.controller.stop();
        int before = rig.emitted.size();
        assertTrue(rig.deliverFromRecognizerFinal("book a cab to the station"));
        assertEquals(1, rig.emitted.size() - before);
        assertEquals("book a cab to the station", rig.lastSnap().words);
        assertFalse("the same final is not handed over twice",
                rig.deliverFromRecognizerFinal("book a cab to the station"));
        assertEquals(1, rig.emitted.size() - before);
        rig.assertMicFullyReleased();
    }

    @Test
    public void otherRecorderStopCleanly() {
        // Other recorder active at start (public facts only, no UID reflection).
        TestRig busyRec = new TestRig();
        busyRec.recordings = Collections.singletonList(
                new TapToTalk.PublicRecording(10, TapToTalk.AUDIO_SOURCE_MIC, false));
        assertFalse(busyRec.controller.start(busyRec.owner));
        assertEquals(0, busyRec.startCalls);
        assertEquals(TapToTalk.State.BUSY, busyRec.lastSnap().state);
        assertEquals(TapToTalk.StopReason.OTHER_APP_RECORDING, busyRec.lastSnap().stopReason);
        busyRec.assertMicFullyReleased();

        // Second recorder takes mic mid-session: only a sustained 1.5 s conflict ends the session.
        TestRig stolen = new TestRig();
        assertTrue(stolen.controller.start(stolen.owner));
        stolen.lastCb().onReady();
        stolen.lastCb().onPartial("hello there");
        stolen.recordings = Arrays.asList(
                new TapToTalk.PublicRecording(42, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, false),
                new TapToTalk.PublicRecording(77, TapToTalk.AUDIO_SOURCE_MIC, false));
        stolen.captureCallbacks.get(stolen.activeCaptureSession).run();
        stolen.scheduler.advanceBy(TapToTalk.RECORDER_CONFLICT_GRACE_MS - 1);
        assertTrue("conflict shorter than 1.5 s must not stop", stolen.controller.isListening());
        stolen.scheduler.advanceBy(1);
        stolen.assertMicFullyReleased();
        assertEquals(TapToTalk.State.BUSY, stolen.lastSnap().state);
        assertEquals(TapToTalk.StopReason.OTHER_APP_RECORDING, stolen.lastSnap().stopReason);
        assertEquals("hello there", stolen.lastSnap().words);

        // Single active recorder silenced mid-session: also needs the full 1.5 s without a break.
        TestRig silenced = new TestRig();
        assertTrue(silenced.controller.start(silenced.owner));
        silenced.lastCb().onReady();
        silenced.lastCb().onPartial("keep me");
        silenced.recordings = Collections.singletonList(
                new TapToTalk.PublicRecording(42, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, true));
        silenced.captureCallbacks.get(silenced.activeCaptureSession).run();
        silenced.scheduler.advanceBy(TapToTalk.RECORDER_CONFLICT_GRACE_MS - 1);
        assertTrue("silenced shorter than 1.5 s must not stop", silenced.controller.isListening());
        silenced.scheduler.advanceBy(1);
        silenced.assertMicFullyReleased();
        assertEquals(TapToTalk.State.BUSY, silenced.lastSnap().state);
        assertEquals(TapToTalk.StopReason.OTHER_APP_RECORDING, silenced.lastSnap().stopReason);
        assertEquals("keep me", silenced.lastSnap().words);
    }

    @Test
    public void silentServiceWatchdogAndMaxSessionCapReleaseMic() {
        // Silent service: never sends onReady or any callback.
        TestRig silent = new TestRig();
        assertTrue(silent.controller.start(silent.owner));
        silent.scheduler.advanceBy(TapToTalk.SILENT_SERVICE_WATCHDOG_MS);
        silent.assertMicFullyReleased();
        assertEquals(TapToTalk.State.ERROR, silent.lastSnap().state);
        assertEquals(TapToTalk.Action.RETRY, silent.lastSnap().action);
        assertEquals(TapToTalk.StopReason.SILENT_SERVICE, silent.lastSnap().stopReason);

        // Active service reaches MAX_SESSION_MS -> finishes gracefully like Stop (WORKING),
        // stays there up to FINISHING_TIMEOUT_MS (6 s) with the recognizer still active, then
        // cancels/destroys it and keeps the words marked possiblyCutShort.
        TestRig longRun = new TestRig();
        assertTrue(longRun.controller.start(longRun.owner));
        longRun.lastCb().onReady();
        for (long t = 0; t < TapToTalk.MAX_SESSION_MS; t += 2000) { // talking all the way to the cap
            longRun.lastCb().onPartial(t % 4000 == 0 ? "still" : "still speaking");
            longRun.scheduler.advanceBy(2000);
        }
        longRun.assertRecognizerStillActiveWaitingForFinal();
        assertEquals(TapToTalk.State.WORKING, longRun.lastSnap().state);
        assertEquals(TapToTalk.StopReason.MAX_DURATION, longRun.lastSnap().stopReason);

        longRun.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS - 1);
        longRun.assertRecognizerStillActiveWaitingForFinal();
        longRun.scheduler.advanceBy(1);
        longRun.assertMicFullyReleased();
        assertEquals(TapToTalk.State.READY, longRun.lastSnap().state);
        assertEquals(TapToTalk.StopReason.MAX_DURATION, longRun.lastSnap().stopReason);
        assertEquals("still speaking", longRun.lastSnap().words);
        assertTrue(longRun.lastSnap().possiblyCutShort);
        assertFalse("final after wait ended is dropped", longRun.deliverFromRecognizerFinal("too late"));
        assertEquals("still speaking", longRun.lastSnap().words);
        assertTrue(longRun.lastSnap().possiblyCutShort);
    }

    @Test
    public void lateCallbackAfterStopAndSecondTapInWorkingStopImmediately() {
        TestRig rig = new TestRig();
        rig.controller.tap(rig.owner);
        assertTrue(rig.controller.isListening());
        rig.lastCb().onReady();
        rig.lastCb().onPartial("check weather");

        // Double tap ignored.
        rig.scheduler.advanceBy(100L);
        rig.controller.tap(rig.owner);
        assertFalse(rig.lastHandle().finished);

        // Second tap after debounce finishes gracefully -> WORKING.
        rig.scheduler.advanceBy(TapToTalk.DOUBLE_TAP_MS);
        rig.controller.tap(rig.owner);
        assertTrue(rig.lastHandle().finished);
        assertEquals(TapToTalk.State.WORKING, rig.lastSnap().state);

        // Tap Stop in WORKING ends IMMEDIATELY and keeps words (Finding 7).
        rig.controller.tap(rig.owner);
        rig.assertMicFullyReleased();
        assertEquals(TapToTalk.State.READY, rig.lastSnap().state);
        assertEquals("check weather", rig.lastSnap().words);

        // Late callback after Stop must be ignored (Voice gate closed by destroy).
        assertFalse(rig.deliverFromRecognizerFinal("stale words"));
        assertEquals("check weather", rig.lastSnap().words);
    }

    @Test
    public void errorOnStartMapsHonestlyInsteadOfNoSpeechService() {
        TestRig busy = new TestRig();
        busy.nextStartStatus = Voice.StartStatus.BUSY;
        assertFalse(busy.controller.start(busy.owner));
        assertEquals(TapToTalk.State.BUSY, busy.lastSnap().state);
        assertEquals(TapToTalk.Action.RETRY, busy.lastSnap().action);
        assertTrue(busy.lastSnap().startFailed);
        busy.assertMicFullyReleased();

        TestRig err = new TestRig();
        err.nextStartStatus = Voice.StartStatus.ERROR;
        assertFalse(err.controller.start(err.owner));
        assertEquals(TapToTalk.State.ERROR, err.lastSnap().state);
        assertEquals(TapToTalk.Action.RETRY, err.lastSnap().action);
        assertTrue(err.lastSnap().startFailed);
        err.assertMicFullyReleased();

        TestRig missing = new TestRig();
        missing.recognitionAvailable = false;
        assertFalse(missing.controller.start(missing.owner));
        assertEquals(TapToTalk.State.NO_SPEECH_SERVICE, missing.lastSnap().state);
        assertEquals(TapToTalk.Action.OPEN_LANGUAGE_SETTINGS, missing.lastSnap().action);
    }

    @Test
    public void firstTapAsksMicPermissionAndAutoStartsOnGrantIfStillVisible() {
        TestRig rig = new TestRig();
        rig.micPerm = TapToTalk.MicPermission.CAN_ASK;
        rig.controller.tap(rig.owner);
        assertEquals(1, rig.permPrompts);
        assertEquals(0, rig.startCalls);
        long permGen = rig.lastPermGen;
        long ownerGen = rig.owner.state.permGeneration();

        // User grants while screen is still resumed -> listening starts without a second tap.
        rig.micPerm = TapToTalk.MicPermission.GRANTED;
        TapToTalk.PermWaitOutcome out = rig.owner.state.onPermissionResult(
                ownerGen, true, rig.scheduler.now + 200L, false, false);
        assertEquals(TapToTalk.PermWaitOutcome.START_NOW, out);
        rig.controller.onMicPermissionResult(permGen, true, true);
        assertEquals(1, rig.startCalls);
        assertTrue(rig.controller.isListening());
        rig.owner.leave();
        rig.assertMicFullyReleased();

        // User grants after leaving screen -> must NOT start listening.
        TestRig left = new TestRig();
        left.micPerm = TapToTalk.MicPermission.CAN_ASK;
        left.controller.tap(left.owner);
        long leftPermGen = left.lastPermGen;
        long leftOwnerGen = left.owner.state.permGeneration();
        left.micPerm = TapToTalk.MicPermission.GRANTED;
        left.owner.leave();
        assertEquals(TapToTalk.PermWaitOutcome.EXPIRED_OR_LEFT,
                left.owner.state.onPermissionResult(leftOwnerGen, true, left.scheduler.now + 200L, false, false));
        left.controller.onMicPermissionResult(leftPermGen, true, false);
        assertEquals(0, left.startCalls);
    }

    @Test
    public void languagePreflightCachesReadyMapsMissingAndTimesOutSafely() {
        TestRig rig = new TestRig();
        rig.preflightSupport = true;
        rig.nextSupport = TapToTalk.LanguageSupport.READY;
        assertTrue(rig.controller.start(rig.owner));
        assertEquals(1, rig.supportProbes);
        rig.controller.stop();
        rig.lastCb().onFinal("done");
        assertEquals(1, rig.supportProbes);

        // Second tap hits cache -> no new probe, and still listens and hands over its final.
        assertTrue(rig.controller.start(rig.owner));
        assertEquals(1, rig.supportProbes);
        assertTrue(rig.controller.isListening());
        rig.lastCb().onReady();
        rig.lastCb().onPartial("second tap");
        rig.controller.stop();
        assertTrue(rig.deliverFromRecognizerFinal("second tap works"));
        assertEquals("second tap works", rig.lastSnap().words);
        rig.assertMicFullyReleased();

        // NOT_DOWNLOADED refuses listening and reports LANGUAGE_MISSING.
        TestRig missing = new TestRig();
        missing.preflightSupport = true;
        missing.nextSupport = TapToTalk.LanguageSupport.NOT_DOWNLOADED;
        assertFalse(missing.controller.start(missing.owner));
        assertEquals(0, missing.startCalls);
        assertEquals(TapToTalk.State.LANGUAGE_MISSING, missing.lastSnap().state);
        assertEquals(TapToTalk.LanguageSupport.NOT_DOWNLOADED, missing.lastSnap().languageSupport);

        // Silent probe times out, cancels/destroys probe, and proceeds with supportUnknown = true.
        TestRig timeout = new TestRig();
        timeout.preflightSupport = true;
        timeout.syncSupport = false;
        assertFalse(timeout.controller.start(timeout.owner));
        assertTrue(timeout.controller.isProbing());
        Object timedOutProbe = timeout.pendingProbeToken;
        timeout.scheduler.advanceBy(TapToTalk.SUPPORT_PROBE_TIMEOUT_MS);
        assertEquals("timeout hands the probe to listening, not destroy", 0, timeout.cancelledProbes);
        assertEquals(0, timeout.probeDestroyed(timedOutProbe));
        assertTrue(timeout.controller.isListening());
        assertTrue(timeout.lastSnap().supportUnknown);
        timeout.owner.leave();
        timeout.assertMicFullyReleased();
        assertEquals("owner leave destroys the handed-over probe once", 1, timeout.probeDestroyed(timedOutProbe));
    }

    @Test
    public void preflightProbeIsHandedToListeningAndDestroyedOnlyAtTheEnd() {
        TestRig rig = new TestRig();
        rig.preflightSupport = true;
        rig.syncSupport = false;
        rig.nextSupport = TapToTalk.LanguageSupport.READY;
        assertFalse(rig.controller.start(rig.owner));
        assertTrue(rig.controller.isProbing());
        Object probe = rig.pendingProbeToken;
        assertNotNull(probe);
        assertEquals(0, rig.startCalls);
        assertEquals(0, rig.probeDestroyed(probe));

        rig.answerPendingSupport(TapToTalk.LanguageSupport.READY);
        assertEquals(1, rig.startCalls);
        assertTrue(rig.controller.isListening());
        assertEquals("no probe destroy when listening starts", 0, rig.cancelledProbes);
        assertEquals(0, rig.probeDestroyed(probe));

        rig.lastCb().onReady();
        rig.lastCb().onPartial("check the calendar");
        assertEquals("check the calendar", rig.lastSnap().words);
        assertEquals("recognizer still alive before final", 0, rig.probeDestroyed(probe));

        assertTrue(rig.deliverFromRecognizerFinal("check the calendar today"));
        assertEquals("final destroys the shared recognizer once", 1, rig.probeDestroyed(probe));
        assertEquals("check the calendar today", rig.lastSnap().words);
        rig.controller.cancel(TapToTalk.StopReason.USER_TAP);
        assertEquals("cancel after final never destroys twice", 1, rig.probeDestroyed(probe));
    }

    @Test
    public void preflightEndingWithoutListeningDestroysProbeOnce() {
        TestRig missing = new TestRig();
        missing.preflightSupport = true;
        missing.syncSupport = false;
        assertFalse(missing.controller.start(missing.owner));
        Object probe = missing.pendingProbeToken;
        assertNotNull(probe);
        missing.answerPendingSupport(TapToTalk.LanguageSupport.MISSING);
        assertEquals(1, missing.probeDestroyed(probe));
        assertFalse(missing.controller.isListening());
        assertEquals(TapToTalk.State.LANGUAGE_MISSING, missing.lastSnap().state);

        TestRig left = new TestRig();
        left.preflightSupport = true;
        left.syncSupport = false;
        assertFalse(left.controller.start(left.owner));
        Object leftProbe = left.pendingProbeToken;
        left.owner.leave();
        assertEquals(1, left.probeDestroyed(leftProbe));
        assertEquals(0, left.startCalls);

        TestRig locked = new TestRig();
        locked.preflightSupport = true;
        locked.syncSupport = false;
        assertFalse(locked.controller.start(locked.owner));
        Object lockedProbe = locked.pendingProbeToken;
        Runnable lockCb = locked.lockCallbacks.get(locked.activeLockToken);
        locked.phoneLocked = true;
        lockCb.run();
        assertEquals(1, locked.probeDestroyed(lockedProbe));
        assertEquals(0, locked.startCalls);

        // Listening itself refuses to start after handover: the port destroys the shared recognizer once.
        TestRig failedStart = new TestRig();
        failedStart.preflightSupport = true;
        failedStart.syncSupport = false;
        assertFalse(failedStart.controller.start(failedStart.owner));
        Object failedProbe = failedStart.pendingProbeToken;
        failedStart.nextStartStatus = Voice.StartStatus.BUSY;
        failedStart.answerPendingSupport(TapToTalk.LanguageSupport.READY);
        assertEquals(1, failedStart.probeDestroyed(failedProbe));
        assertFalse(failedStart.controller.isListening());
    }

    @Test
    public void preflightTimeoutThenLateSupportAnswerDoesNotTouchRunningSession() {
        TestRig rig = new TestRig();
        rig.preflightSupport = true;
        rig.syncSupport = false;
        assertFalse(rig.controller.start(rig.owner));
        Object probe = rig.pendingProbeToken;
        assertNotNull(probe);
        rig.scheduler.advanceBy(TapToTalk.SUPPORT_PROBE_TIMEOUT_MS);
        assertTrue(rig.controller.isListening());
        assertEquals(1, rig.startCalls);
        assertEquals(0, rig.probeDestroyed(probe));

        rig.lastCb().onReady();
        rig.lastCb().onPartial("still here");
        int emitted = rig.emitted.size();
        rig.answerPendingSupport(TapToTalk.LanguageSupport.MISSING);
        assertTrue("late support answer must not stop the running session", rig.controller.isListening());
        assertEquals("late support answer must not touch the session", emitted, rig.emitted.size());
        assertEquals("still here", rig.lastSnap().words);
        assertEquals(0, rig.probeDestroyed(probe));

        rig.controller.stop();
        assertTrue(rig.deliverFromRecognizerFinal("still here at the end"));
        assertEquals("still here at the end", rig.lastSnap().words);
        assertEquals(1, rig.probeDestroyed(probe));
    }

    @Test
    public void changingLanguageWhileListeningStopsFirstWithoutRestarting() {
        TestRig rig = new TestRig();
        assertTrue(rig.controller.start(rig.owner));
        rig.lastCb().onReady();
        rig.lastCb().onPartial("kal alarm");

        rig.controller.changeLanguage(TapToTalk.LANG_TA_IN);
        rig.assertMicFullyReleased();
        assertEquals(TapToTalk.LANG_TA_IN, rig.controller.machine.language());
        assertEquals(TapToTalk.State.READY, rig.lastSnap().state);
        assertEquals(TapToTalk.StopReason.LANGUAGE_CHANGED, rig.lastSnap().stopReason);
        assertEquals("kal alarm", rig.lastSnap().words);
        assertEquals(1, rig.startCalls); // must NOT auto-restart
    }

    @Test
    public void initialLanguagePrefersSingleBuddyChoiceAndRecordingsRespectRecognizerUid() {
        // Single Buddy voice choice vs multi-language choice vs phone locale fallback.
        assertEquals(TapToTalk.LANG_HI_IN,
                TapToTalk.initialLanguageTag("hi-IN", "hi-IN", "en", "US"));
        assertEquals(TapToTalk.LANG_EN_IN,
                TapToTalk.initialLanguageTag("hi-IN,ta-IN", "hi-IN", "en", "IN"));
        assertEquals(TapToTalk.LANG_TA_IN,
                TapToTalk.initialLanguageTag("fr-FR,de-DE", "fr-FR", "ta", "IN"));

        // Updated for review-2 Finding 2: public AudioRecordingConfiguration facts only (no UID claims).
        TapToTalk.PublicRecording hotword =
                new TapToTalk.PublicRecording(1, TapToTalk.AUDIO_SOURCE_HOTWORD, false);
        TapToTalk.PublicRecording expected =
                new TapToTalk.PublicRecording(42, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, false);
        TapToTalk.PublicRecording silenced =
                new TapToTalk.PublicRecording(42, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, true);
        TapToTalk.PublicRecording other =
                new TapToTalk.PublicRecording(99, TapToTalk.AUDIO_SOURCE_MIC, false);
        assertEquals(TapToTalk.CaptureStatus.EXPECTED_ACTIVE,
                TapToTalk.evaluateRecordings(Arrays.asList(hotword, expected), true).status);
        assertEquals(TapToTalk.CaptureStatus.SILENCED,
                TapToTalk.evaluateRecordings(Collections.singletonList(silenced), true).status);
        assertEquals(TapToTalk.CaptureStatus.OTHER_RECORDER_ACTIVE,
                TapToTalk.evaluateRecordings(Arrays.asList(expected, other), true).status);
        // A changed session id proves nothing: one unsilenced recorder stays EXPECTED_ACTIVE.
        assertEquals(TapToTalk.CaptureStatus.EXPECTED_ACTIVE,
                TapToTalk.evaluateRecordings(Collections.singletonList(other), true).status);
    }

    // ------------------------------------------------------------------ 9 review-2 tests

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
                TapToTalk.evaluateRecordings(Collections.<TapToTalk.PublicRecording>emptyList(), false).status);
        assertEquals(TapToTalk.CaptureStatus.CLEAR,
                TapToTalk.evaluateRecordings(Collections.singletonList(wakeWord), false).status);
        assertEquals(TapToTalk.CaptureStatus.BUSY_BEFORE_START,
                TapToTalk.evaluateRecordings(Collections.singletonList(recA), false).status);
        assertEquals(TapToTalk.CaptureStatus.BUSY_BEFORE_START,
                TapToTalk.evaluateRecordings(Collections.singletonList(recASilenced), false).status);

        // During a session: 1 unsilenced recorder is expected; hotword alongside it is ignored.
        TapToTalk.CaptureDecision first =
                TapToTalk.evaluateRecordings(Arrays.asList(wakeWord, recA), true);
        assertEquals(TapToTalk.CaptureStatus.EXPECTED_ACTIVE, first.status);

        // Second non-hotword recorder -> OTHER_RECORDER_ACTIVE.
        assertEquals(TapToTalk.CaptureStatus.OTHER_RECORDER_ACTIVE,
                TapToTalk.evaluateRecordings(Arrays.asList(recA, recB), true).status);

        // Single recorder silenced -> SILENCED.
        assertEquals(TapToTalk.CaptureStatus.SILENCED,
                TapToTalk.evaluateRecordings(Collections.singletonList(recASilenced), true).status);

        // The same public recording listed twice is still one recorder, not another app.
        assertEquals(TapToTalk.CaptureStatus.EXPECTED_ACTIVE,
                TapToTalk.evaluateRecordings(Arrays.asList(recA,
                        new TapToTalk.PublicRecording(42, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, false)), true).status);

        // Changed session id (recorder replaced) is normal -> EXPECTED_ACTIVE.
        assertEquals(TapToTalk.CaptureStatus.EXPECTED_ACTIVE,
                TapToTalk.evaluateRecordings(Collections.singletonList(recB), true).status);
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

        // Second non-wake-word recorder appears mid-session -> stops after 1.5 s and keeps words.
        long sid = wakeOnly.activeCaptureSession;
        wakeOnly.recordings = Arrays.asList(
                new TapToTalk.PublicRecording(42, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, false),
                new TapToTalk.PublicRecording(77, TapToTalk.AUDIO_SOURCE_MIC, false));
        wakeOnly.captureCallbacks.get(sid).run();
        wakeOnly.scheduler.advanceBy(TapToTalk.RECORDER_CONFLICT_GRACE_MS - 1);
        assertTrue("conflict shorter than 1.5 s must not stop", wakeOnly.controller.isListening());
        wakeOnly.scheduler.advanceBy(1);
        wakeOnly.assertMicFullyReleased();
        assertEquals(TapToTalk.State.BUSY, wakeOnly.lastSnap().state);
        assertEquals("open maps", wakeOnly.lastSnap().words);
    }

    @Test
    public void recorderConflictKindChangesDoNotRestartTheGraceClock() {
        // OTHER_RECORDER_ACTIVE for 1.4 s, then SILENCED: one continuous conflict with no clear
        // break, so the session ends 1.5 s after the FIRST conflict began.
        TestRig rig = new TestRig();
        assertTrue(rig.controller.start(rig.owner));
        rig.lastCb().onPartial("open maps");
        long sid = rig.activeCaptureSession;
        rig.recordings = Arrays.asList(
                new TapToTalk.PublicRecording(42, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, false),
                new TapToTalk.PublicRecording(77, TapToTalk.AUDIO_SOURCE_MIC, false));
        rig.captureCallbacks.get(sid).run();
        rig.scheduler.advanceBy(TapToTalk.RECORDER_CONFLICT_GRACE_MS - 100);
        assertTrue("conflict shorter than 1.5 s must not stop", rig.controller.isListening());

        // Kind change: two recordings -> the only one silenced. Same conflict, clock keeps running.
        rig.recordings = Collections.singletonList(
                new TapToTalk.PublicRecording(42, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, true));
        rig.captureCallbacks.get(sid).run();
        assertTrue("kind change alone must not stop", rig.controller.isListening());
        rig.scheduler.advanceBy(100);
        rig.assertMicFullyReleased();
        assertEquals(TapToTalk.StopReason.OTHER_APP_RECORDING, rig.lastSnap().stopReason);
        assertEquals("open maps", rig.lastSnap().words);

        // Reverse direction: SILENCED for 1.4 s, then OTHER_RECORDER_ACTIVE. Same rule.
        TestRig rev = new TestRig();
        assertTrue(rev.controller.start(rev.owner));
        rev.lastCb().onPartial("call home");
        long revSid = rev.activeCaptureSession;
        rev.recordings = Collections.singletonList(
                new TapToTalk.PublicRecording(42, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, true));
        rev.captureCallbacks.get(revSid).run();
        rev.scheduler.advanceBy(TapToTalk.RECORDER_CONFLICT_GRACE_MS - 100);
        assertTrue("conflict shorter than 1.5 s must not stop", rev.controller.isListening());
        rev.recordings = Arrays.asList(
                new TapToTalk.PublicRecording(42, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, false),
                new TapToTalk.PublicRecording(77, TapToTalk.AUDIO_SOURCE_MIC, false));
        rev.captureCallbacks.get(revSid).run();
        assertTrue("kind change alone must not stop", rev.controller.isListening());
        rev.scheduler.advanceBy(100);
        rev.assertMicFullyReleased();
        assertEquals(TapToTalk.StopReason.OTHER_APP_RECORDING, rev.lastSnap().stopReason);
        assertEquals("call home", rev.lastSnap().words);

        // Repeated alternation stays one conflict: ends 1.5 s after the first conflict began.
        TestRig alt = new TestRig();
        assertTrue(alt.controller.start(alt.owner));
        alt.lastCb().onPartial("remind me");
        long altSid = alt.activeCaptureSession;
        List<TapToTalk.PublicRecording> two = Arrays.asList(
                new TapToTalk.PublicRecording(42, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, false),
                new TapToTalk.PublicRecording(77, TapToTalk.AUDIO_SOURCE_MIC, false));
        List<TapToTalk.PublicRecording> silenced = Collections.singletonList(
                new TapToTalk.PublicRecording(42, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, true));
        alt.recordings = two;
        alt.captureCallbacks.get(altSid).run();
        alt.scheduler.advanceBy(400);
        alt.recordings = silenced;
        alt.captureCallbacks.get(altSid).run();
        alt.scheduler.advanceBy(400);
        alt.recordings = two;
        alt.captureCallbacks.get(altSid).run();
        alt.scheduler.advanceBy(400);
        alt.recordings = silenced;
        alt.captureCallbacks.get(altSid).run();
        assertTrue("repeated kind changes must not stop before 1.5 s", alt.controller.isListening());
        alt.scheduler.advanceBy(300);
        alt.assertMicFullyReleased();
        assertEquals(TapToTalk.StopReason.OTHER_APP_RECORDING, alt.lastSnap().stopReason);
        assertEquals("remind me", alt.lastSnap().words);
    }

    @Test
    public void clearBreakBetweenRecorderConflictsRestartsTheGraceClock() {
        TestRig rig = new TestRig();
        assertTrue(rig.controller.start(rig.owner));
        rig.lastCb().onPartial("open maps");
        long sid = rig.activeCaptureSession;

        // Conflict for 1 s...
        rig.recordings = Arrays.asList(
                new TapToTalk.PublicRecording(42, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, false),
                new TapToTalk.PublicRecording(77, TapToTalk.AUDIO_SOURCE_MIC, false));
        rig.captureCallbacks.get(sid).run();
        rig.scheduler.advanceBy(1000);
        assertTrue("conflict shorter than 1.5 s must not stop", rig.controller.isListening());

        // ...then a real clear break resets the clock...
        rig.recordings = Collections.singletonList(
                new TapToTalk.PublicRecording(42, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, false));
        rig.captureCallbacks.get(sid).run();
        rig.scheduler.advanceBy(1000);
        assertTrue("clear break must reset the 1.5 s clock", rig.controller.isListening());

        // ...and a new conflict starts the clock over.
        rig.recordings = Arrays.asList(
                new TapToTalk.PublicRecording(42, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, false),
                new TapToTalk.PublicRecording(88, TapToTalk.AUDIO_SOURCE_MIC, false));
        rig.captureCallbacks.get(sid).run();
        rig.scheduler.advanceBy(TapToTalk.RECORDER_CONFLICT_GRACE_MS - 1);
        assertTrue("new conflict shorter than 1.5 s must not stop", rig.controller.isListening());
        rig.scheduler.advanceBy(1);
        rig.assertMicFullyReleased();
        assertEquals(TapToTalk.StopReason.OTHER_APP_RECORDING, rig.lastSnap().stopReason);
        assertEquals("open maps", rig.lastSnap().words);
    }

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

    @Test
    public void staleCaptureAndLockCallbacksDoNotCancelNewSession() {
        TestRig rig = new TestRig();
        assertTrue(rig.controller.start(rig.owner));
        Runnable oldCapture = new ArrayList<>(rig.captureCallbacks.values()).get(0);
        Runnable oldLock = new ArrayList<>(rig.lockCallbacks.values()).get(0);
        rig.controller.cancel(TapToTalk.StopReason.USER_TAP);

        // Start a brand-new replacement session.
        assertTrue(rig.controller.start(rig.owner));
        rig.lastCb().onReady();
        rig.lastCb().onPartial("new session words");

        // Fire both stale callbacks from session 1 -> session 2 MUST stay alive!
        oldCapture.run();
        oldLock.run();
        assertTrue(rig.controller.isListening());
        assertEquals("new session words", rig.lastSnap().words);
        rig.owner.pause();
        rig.assertMicFullyReleased();
    }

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

    // ------------------------------------------------------------------ 6 s final wait, recorder grace, bubble permission

    @Test
    public void finalDuringWorkingWaitIsAcceptedAndAfterWaitEndedIsDropped() {
        // Final arrives in time during the 6 s WORKING wait: accepted, words kept, mic released.
        TestRig inTime = new TestRig();
        assertTrue(inTime.controller.start(inTime.owner));
        inTime.lastCb().onReady();
        inTime.lastCb().onPartial("call mom");
        inTime.controller.stop();
        inTime.assertRecognizerStillActiveWaitingForFinal();
        assertEquals(TapToTalk.State.WORKING, inTime.lastSnap().state);
        Voice.TapGate gate = inTime.lastHandle().gate;
        Object run = inTime.lastHandle().run;
        assertEquals(Voice.TapGate.State.FINISHING, gate.state());
        assertFalse("no partial listening callbacks during final wait",
                gate.acceptsListeningCallback(run));
        assertTrue("terminal final/error callbacks accepted during final wait",
                gate.acceptsTerminalCallback(run));
        inTime.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS - 1);
        inTime.assertRecognizerStillActiveWaitingForFinal();
        assertTrue("final inside 6 s wait must pass the Voice gate",
                inTime.deliverFromRecognizerFinal("call mom at six"));
        assertEquals("call mom at six", inTime.lastSnap().words);
        assertFalse(inTime.lastSnap().possiblyCutShort);
        assertEquals(TapToTalk.State.READY, inTime.lastSnap().state);
        inTime.assertMicFullyReleased();

        // No final within 6 s: cancel and destroy the recognizer, keep words, mark possiblyCutShort.
        TestRig expired = new TestRig();
        assertTrue(expired.controller.start(expired.owner));
        expired.lastCb().onPartial("buy milk");
        expired.controller.stop();
        expired.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
        expired.assertMicFullyReleased();
        assertEquals(TapToTalk.State.READY, expired.lastSnap().state);
        assertEquals("buy milk", expired.lastSnap().words);
        assertTrue(expired.lastSnap().possiblyCutShort);
        assertFalse("final after the wait ended must be dropped by the Voice gate",
                expired.deliverFromRecognizerFinal("buy milk and eggs"));
        expired.lastCb().onFinal("raw too late");
        assertEquals("buy milk", expired.lastSnap().words);
        assertTrue(expired.lastSnap().possiblyCutShort);
        assertEquals(TapToTalk.State.READY, expired.controller.machine.state());
    }

    @Test
    public void endOfSpeechKeepsListeningAndAResultNeverComingStartsANewRun() {
        TestRig rig = new TestRig();
        assertTrue(rig.controller.start(rig.owner));
        rig.lastCb().onReady();
        rig.lastCb().onPartial("hello there");
        assertTrue(rig.deliverFromRecognizerEndOfSpeech());
        assertEquals(TapToTalk.State.HEARD, rig.controller.machine.state());
        rig.controller.stop();
        assertTrue(rig.deliverFromRecognizerFinal("hello there friend"));
        assertEquals("hello there friend", rig.lastSnap().words);
        rig.assertMicFullyReleased();
    }

    // ------------------------------------------------------------------ one session over the pauses

    private static TestRig session() {
        TestRig r = new TestRig();
        r.way = SpeechDoubt.SESSION;
        assertTrue(r.controller.start(r.owner));
        last(r).onReady();
        return r;
    }

    private static TapToTalk.RecognizerCallbacks last(TestRig r) {
        return r.callbacks.get(r.callbacks.size() - 1);
    }

    private static void phrase(TestRig r, String words) {
        last(r).onSpeech(true);
        r.scheduler.advanceBy(500);
        last(r).onPartial(words);
        last(r).onSpeech(false);
        last(r).onSegment(words);
    }

    @Test
    public void segmentsJoinAndAreSentOnceAfterATap() {
        TestRig r = session();
        last(r).onSpeech(true); // a quiet session's empty first part: begin and end at once
        last(r).onSpeech(false);
        last(r).onSegment("");
        phrase(r, "one");
        r.scheduler.advanceBy(1000);
        phrase(r, "two");
        last(r).onSpeech(true);
        last(r).onPartial("thr");
        assertEquals("one two thr", r.controller.machine.words());
        r.controller.stop(); // in mid-word
        last(r).onSegment("three");
        last(r).onEndSegmented();
        assertEquals("one two three", r.controller.takeSpoken());
        assertNull("once only", r.controller.takeSpoken());
        assertEquals(1, r.startCalls);
    }

    @Test
    public void quietThenSpeechIsHeardAndSilenceEndsIt() {
        TestRig r = session();
        r.scheduler.advanceBy(7000);
        phrase(r, "short question");
        r.scheduler.advanceBy(4000);
        assertTrue(r.handles.get(0).finished);
        last(r).onEndSegmented();
        assertEquals("short question", r.controller.takeSpoken());
    }

    @Test
    public void aSessionEndingByItselfGoesOnAndTwoRunsAreNotSent() {
        TestRig r = session();
        phrase(r, "first");
        last(r).onEndSegmented();
        r.scheduler.advanceBy(100);
        assertEquals(2, r.startCalls);
        assertTrue(r.controller.isListening());
        last(r).onReady();
        r.scheduler.advanceBy(1000);
        phrase(r, "second");
        r.controller.stop();
        last(r).onEndSegmented();
        assertEquals("first second", r.controller.machine.words());
        assertNull(r.controller.takeSpoken());
    }

    @Test
    public void aSessionFailingAtOnceIsTriedOnceMoreThenPlainRuns() {
        TestRig r = session();
        last(r).onError(TapToTalk.ERR_SERVER_DISCONNECTED);
        r.scheduler.advanceBy(500);
        assertEquals(2, r.startCalls);
        assertEquals(0, r.sessionFailures);
        last(r).onError(TapToTalk.ERR_SERVER_DISCONNECTED);
        r.scheduler.advanceBy(500);
        assertEquals(3, r.startCalls);
        assertEquals(1, r.sessionFailures);
        assertTrue(r.controller.isListening());
    }

    @Test
    public void speechWithoutWordsIsNeverSentByItself() {
        TestRig r = session();
        last(r).onSpeech(true);
        r.scheduler.advanceBy(900);
        last(r).onSpeech(false);
        last(r).onSegment("");
        phrase(r, "the rest");
        r.controller.stop();
        last(r).onEndSegmented();
        assertNull(r.controller.takeSpoken());
        assertEquals("the rest", r.controller.machine.words());
        assertTrue(r.controller.machine.snapshot("").doubted);
    }

    @Test
    public void anErrorOrTimeoutWhileSpeakingIsNeverSentByItself() {
        TestRig r = session();
        phrase(r, "one");
        last(r).onSpeech(true);
        last(r).onPartial("tw");
        last(r).onError(TapToTalk.ERR_SERVER);
        assertNull(r.controller.takeSpoken());
        assertTrue(r.controller.machine.snapshot("").doubted);

        TestRig t = session();
        last(t).onSpeech(true);
        last(t).onPartial("half");
        t.scheduler.advanceBy(1000);
        t.controller.stop();
        t.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS + 100);
        assertNull(t.controller.takeSpoken());
        assertTrue(t.controller.machine.snapshot("").doubted);
    }

    /** Mirrors Voice.onRmsChanged: clamped 0..1 to EndOfSpeech and raw dB to SpeechDoubt. */
    private static void rms(TestRig rig, float rmsDb) {
        last(rig).onLevel(Math.max(0f, Math.min(1f, (rmsDb + 2f) / 12f)));
        last(rig).onRms(rmsDb);
    }

    /** Feeds quiet floor, then loud callbacks every stepMs for durationMs, then quiet. */
    private static void speakLevels(TestRig rig, long durationMs, long stepMs) {
        speakLevels(rig, durationMs, stepMs, -2f, 9f);
    }

    private static void speakLevels(TestRig rig, long durationMs, long stepMs, float ambientDb, float speechDb) {
        rms(rig, ambientDb);
        rig.scheduler.advanceBy(stepMs);
        for (long t = 0; t < durationMs; t += stepMs) {
            rms(rig, speechDb);
            rig.scheduler.advanceBy(stepMs);
        }
        rms(rig, ambientDb);
    }

    private static void feedRms(TestRig rig, long durationMs, long stepMs, float rmsDb) {
        for (long t = 0; t < durationMs; t += stepMs) {
            rms(rig, rmsDb);
            rig.scheduler.advanceBy(stepMs);
        }
    }

    @Test
    public void plainSessionEveryEndingOrderNeverSendsFirstHalfAlone() {
        // 1a. Timer runs out: waits FINISHING_TIMEOUT_MS + FINISHING_EXTRA_MS once, then doubts.
        TestRig timedOut = session();
        phrase(timedOut, "first half");
        speakLevels(timedOut, 400, 20);
        timedOut.scheduler.advanceBy(400);
        timedOut.controller.stop();
        timedOut.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
        timedOut.assertRecognizerStillActiveWaitingForFinal();
        timedOut.scheduler.advanceBy(TapToTalk.FINISHING_EXTRA_MS - 1);
        timedOut.assertRecognizerStillActiveWaitingForFinal();
        timedOut.scheduler.advanceBy(1);
        timedOut.assertMicFullyReleased();
        assertEquals(TapToTalk.State.READY, timedOut.lastSnap().state);
        assertEquals("first half", timedOut.controller.machine.words());
        assertNull(timedOut.controller.takeSpoken());
        assertTrue(timedOut.controller.machine.snapshot("").doubted);

        // 1b. Empty segment arriving in the extra wait.
        TestRig lateEmpty = session();
        phrase(lateEmpty, "first half");
        speakLevels(lateEmpty, 400, 20);
        lateEmpty.scheduler.advanceBy(400);
        lateEmpty.controller.stop();
        lateEmpty.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
        lateEmpty.assertRecognizerStillActiveWaitingForFinal();
        lateEmpty.scheduler.advanceBy(66);
        last(lateEmpty).onSegment("");
        last(lateEmpty).onEndSegmented();
        lateEmpty.assertMicFullyReleased();
        assertEquals("first half", lateEmpty.controller.machine.words());
        assertNull(lateEmpty.controller.takeSpoken());
        assertTrue(lateEmpty.controller.machine.snapshot("").doubted);

        // 1c. End of session directly without a segment for part 2.
        TestRig endSession = session();
        phrase(endSession, "first half");
        speakLevels(endSession, 400, 20);
        endSession.scheduler.advanceBy(400);
        endSession.controller.stop();
        last(endSession).onEndSegmented();
        endSession.assertMicFullyReleased();
        assertEquals("first half", endSession.controller.machine.words());
        assertNull(endSession.controller.takeSpoken());
        assertTrue(endSession.controller.machine.snapshot("").doubted);

        // 1d. onResults("") after a segment (way switches to RUNS, still doubted).
        TestRig finalEmpty = session();
        phrase(finalEmpty, "first half");
        speakLevels(finalEmpty, 400, 20);
        finalEmpty.scheduler.advanceBy(400);
        finalEmpty.controller.stop();
        last(finalEmpty).onFinal("");
        finalEmpty.assertMicFullyReleased();
        assertEquals("first half", finalEmpty.controller.machine.words());
        assertNull(finalEmpty.controller.takeSpoken());
        assertTrue(finalEmpty.controller.machine.snapshot("").doubted);

        // 1e. No-match error while finishing.
        TestRig noMatch = session();
        phrase(noMatch, "first half");
        speakLevels(noMatch, 400, 20);
        noMatch.scheduler.advanceBy(400);
        noMatch.controller.stop();
        last(noMatch).onError(TapToTalk.ERR_NO_MATCH);
        noMatch.assertMicFullyReleased();
        assertEquals("first half", noMatch.controller.machine.words());
        assertNull(noMatch.controller.takeSpoken());
        assertTrue(noMatch.controller.machine.snapshot("").doubted);

        // 1f. Late onBeginningOfSpeech within 100 ms of onEndOfSpeech.
        TestRig lateBegan = session();
        phrase(lateBegan, "first half");
        speakLevels(lateBegan, 400, 20);
        last(lateBegan).onSpeech(true);
        lateBegan.scheduler.advanceBy(50);
        last(lateBegan).onSpeech(false);
        lateBegan.scheduler.advanceBy(350);
        lateBegan.controller.stop();
        last(lateBegan).onSegment("");
        last(lateBegan).onEndSegmented();
        lateBegan.assertMicFullyReleased();
        assertEquals("first half", lateBegan.controller.machine.words());
        assertNull(lateBegan.controller.takeSpoken());
        assertTrue(lateBegan.controller.machine.snapshot("").doubted);

        // 1g. Second tap while Maya is still turning speech into words (cancel(USER_TAP) in WORKING).
        TestRig secondTap = session();
        phrase(secondTap, "first half");
        speakLevels(secondTap, 400, 20);
        secondTap.scheduler.advanceBy(400);
        secondTap.controller.stop(); // -> WORKING
        assertEquals(TapToTalk.State.WORKING, secondTap.lastSnap().state);
        secondTap.controller.stop(); // -> cancel(USER_TAP) in WORKING
        secondTap.assertMicFullyReleased();
        assertEquals("first half", secondTap.controller.machine.words());
        assertNull(secondTap.controller.takeSpoken());
        assertTrue(secondTap.controller.machine.snapshot("").doubted);
    }

    @Test
    public void plainSessionTwoPausesWithUnansweredMiddlePartIsNotSent() {
        TestRig r = session();
        phrase(r, "first part");
        r.scheduler.advanceBy(500);
        speakLevels(r, 400, 20);
        last(r).onSegment("");
        assertTrue(r.controller.machine.snapshot("").doubting);
        r.scheduler.advanceBy(500);
        speakLevels(r, 400, 20);
        phrase(r, "third part");
        r.controller.stop();
        last(r).onEndSegmented();
        r.assertMicFullyReleased();
        assertEquals("first part third part", r.controller.machine.words());
        assertNull(r.controller.takeSpoken());
        assertTrue(r.controller.machine.snapshot("").doubted);
    }

    @Test
    public void plainSessionClickOnlyKnockAndSteadyNoiseSendAtOnce() {
        // Click only: 3 loud callbacks within 150 ms before the tap.
        TestRig click3 = session();
        phrase(click3, "first half");
        rms(click3, -2f);
        click3.scheduler.advanceBy(800);
        for (int i = 0; i < 3; i++) {
            rms(click3, 9f);
            click3.scheduler.advanceBy(40);
        }
        click3.controller.stop();
        click3.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
        click3.assertMicFullyReleased();
        assertFalse(click3.controller.machine.snapshot("").doubted);
        assertEquals("first half", click3.controller.takeSpoken());

        // Click only: 10 loud callbacks within 150 ms before the tap.
        TestRig click10 = session();
        phrase(click10, "first half");
        rms(click10, -2f);
        click10.scheduler.advanceBy(800);
        for (int i = 0; i < 10; i++) {
            rms(click10, 9f);
            click10.scheduler.advanceBy(14);
        }
        click10.controller.stop();
        click10.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
        click10.assertMicFullyReleased();
        assertFalse(click10.controller.machine.snapshot("").doubted);
        assertEquals("first half", click10.controller.takeSpoken());

        // Short knock (120 ms) in the pause sends at once without extra wait.
        TestRig knock = session();
        phrase(knock, "first half");
        speakLevels(knock, 120, 20);
        knock.scheduler.advanceBy(600);
        knock.controller.stop();
        knock.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
        knock.assertMicFullyReleased();
        assertFalse(knock.controller.machine.snapshot("").doubted);
        assertEquals("first half", knock.controller.takeSpoken());

        // Steady room noise sends at once without extra wait.
        TestRig steady = session();
        phrase(steady, "first half");
        for (int i = 0; i < 30; i++) {
            rms(steady, 4f);
            steady.scheduler.advanceBy(20);
        }
        steady.controller.stop();
        steady.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
        steady.assertMicFullyReleased();
        assertFalse(steady.controller.machine.snapshot("").doubted);
        assertEquals("first half", steady.controller.takeSpoken());
    }

    @Test
    public void plainSessionQuietAfterFirstPartSendsAtOnceWithoutExtraWait() {
        TestRig r = session();
        last(r).onSpeech(true);
        speakLevels(r, 400, 20);
        last(r).onPartial("first half");
        last(r).onSpeech(false);
        last(r).onSegment("first half");
        rms(r, -2f);
        r.scheduler.advanceBy(1000);
        r.controller.stop();
        r.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
        r.assertMicFullyReleased();
        assertEquals(TapToTalk.State.READY, r.lastSnap().state);
        assertFalse(r.controller.machine.snapshot("").doubted);
        assertEquals("first half", r.controller.takeSpoken());
        assertNull(r.controller.takeSpoken());
    }

    @Test
    public void plainSessionWordsArrivingInExtraFinishTimeAreSentComplete() {
        TestRig r = session();
        phrase(r, "first half");
        speakLevels(r, 400, 20);
        r.scheduler.advanceBy(400);
        r.controller.stop();
        r.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS + 500);
        r.assertRecognizerStillActiveWaitingForFinal();

        last(r).onSegment("second half");
        last(r).onEndSegmented();
        r.assertMicFullyReleased();
        assertEquals("first half second half", r.controller.machine.words());
        assertFalse(r.controller.machine.snapshot("").doubted);
        assertEquals("first half second half", r.controller.takeSpoken());
        assertNull(r.controller.takeSpoken());
    }

    @Test
    public void plainSessionTenMsAndFortyMsCallbacksGiveSameResult() {
        for (long step : new long[]{10, 40}) {
            TestRig realSpeech = session();
            phrase(realSpeech, "first half");
            speakLevels(realSpeech, 360, step);
            realSpeech.scheduler.advanceBy(400);
            realSpeech.controller.stop();
            realSpeech.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
            realSpeech.assertRecognizerStillActiveWaitingForFinal();
            realSpeech.scheduler.advanceBy(TapToTalk.FINISHING_EXTRA_MS);
            realSpeech.assertMicFullyReleased();
            assertNull("real speech at " + step + " ms must not send", realSpeech.controller.takeSpoken());
            assertTrue(realSpeech.controller.machine.snapshot("").doubted);

            TestRig knock = session();
            phrase(knock, "first half");
            speakLevels(knock, 120, step);
            knock.scheduler.advanceBy(400);
            knock.controller.stop();
            knock.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
            knock.assertMicFullyReleased();
            assertFalse(knock.controller.machine.snapshot("").doubted);
            assertEquals("knock at " + step + " ms sends", "first half", knock.controller.takeSpoken());
        }
    }

    @Test
    public void plainSessionLatePartOneKeepsPartTwoAndHandlesOemDbRangeAndLogs() {
        // Fault 1: part 1 (2 s), pause (700 ms), part 2 (500 ms), late onSegment("call mom") arrives while
        // part 2 is open. When the service drops part 2, TapToTalk waits the extra 1.5 s and holds part 1 unsent.
        for (float[] range : new float[][]{{-2f, 9f}, {18f, 45f}}) {
            float ambient = range[0], speech = range[1];
            TestRig dropped = session();
            feedRms(dropped, 400, 40, ambient);
            last(dropped).onSpeech(true);
            feedRms(dropped, 2000, 40, speech);
            last(dropped).onPartial("call mom");
            last(dropped).onSpeech(false);
            feedRms(dropped, 700, 40, ambient);
            feedRms(dropped, 440, 40, speech - 1f);
            last(dropped).onSegment("call mom"); // late segment for part 1
            feedRms(dropped, 80, 40, speech - 1f);
            feedRms(dropped, 400, 40, ambient);
            dropped.controller.stop();
            dropped.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
            dropped.assertRecognizerStillActiveWaitingForFinal();
            dropped.scheduler.advanceBy(TapToTalk.FINISHING_EXTRA_MS);
            dropped.assertMicFullyReleased();
            assertNull("must not send part 1 with part 2 missing", dropped.controller.takeSpoken());
            assertTrue(dropped.controller.machine.snapshot("").doubted);
            String log = dropped.logs.get(dropped.logs.size() - 1);
            assertTrue("log includes open speech ms: " + log, log.contains(", open speech "));
            assertTrue("log includes room dB: " + log, log.contains(", room ") && log.endsWith(" dB"));
            assertFalse("log never includes words: " + log, log.contains("call mom"));

            // Same late part 1, but part 2's words arrive during the extra wait -> sends complete at once.
            TestRig arrived = session();
            feedRms(arrived, 400, 40, ambient);
            last(arrived).onSpeech(true);
            feedRms(arrived, 2000, 40, speech);
            last(arrived).onPartial("call mom");
            last(arrived).onSpeech(false);
            feedRms(arrived, 700, 40, ambient);
            feedRms(arrived, 440, 40, speech - 1f);
            last(arrived).onSegment("call mom");
            feedRms(arrived, 80, 40, speech - 1f);
            feedRms(arrived, 400, 40, ambient);
            arrived.controller.stop();
            arrived.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS + 300);
            arrived.assertRecognizerStillActiveWaitingForFinal();
            last(arrived).onSegment("at five");
            last(arrived).onEndSegmented();
            arrived.assertMicFullyReleased();
            assertFalse(arrived.controller.machine.snapshot("").doubted);
            assertEquals("call mom at five", arrived.controller.takeSpoken());
        }

        // Fault 2: OEM 0..60 dB ambient (>= 10 dB, would have saturated old clamp) sends complete sentence at once
        // even after a single 0 dB startup frame.
        TestRig oemComplete = session();
        rms(oemComplete, 0f);
        oemComplete.scheduler.advanceBy(40);
        feedRms(oemComplete, 1600, 40, 20f);
        last(oemComplete).onSegment("open maps");
        feedRms(oemComplete, 800, 40, 20f);
        oemComplete.controller.stop();
        oemComplete.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
        oemComplete.assertMicFullyReleased();
        assertFalse(oemComplete.controller.machine.snapshot("").doubted);
        assertEquals("open maps", oemComplete.controller.takeSpoken());
    }

    @Test
    public void plainSessionExtraWaitEndsAtOnceOnStopCallOrLock() {
        // Stop (second tap) during the extra wait ends at once and never sends the first half.
        TestRig stop = session();
        phrase(stop, "first half");
        speakLevels(stop, 400, 20);
        stop.scheduler.advanceBy(400);
        stop.controller.stop();
        stop.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS + 200);
        stop.assertRecognizerStillActiveWaitingForFinal();
        stop.controller.stop();
        stop.assertMicFullyReleased();
        assertNull(stop.controller.takeSpoken());
        assertTrue(stop.controller.machine.snapshot("").doubted);

        // Call during the extra wait ends at once and sends nothing.
        TestRig call = session();
        phrase(call, "first half");
        speakLevels(call, 400, 20);
        call.scheduler.advanceBy(400);
        call.controller.stop();
        call.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS + 100);
        call.assertRecognizerStillActiveWaitingForFinal();
        call.audioMode = TapToTalk.AUDIO_MODE_RINGTONE;
        call.scheduler.advanceBy(TapToTalk.CALL_POLL_MS);
        call.assertMicFullyReleased();
        assertNull(call.controller.takeSpoken());

        // Locking the phone during the extra wait ends at once and sends nothing.
        TestRig locked = session();
        phrase(locked, "first half");
        speakLevels(locked, 400, 20);
        locked.scheduler.advanceBy(400);
        locked.controller.stop();
        locked.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS + 100);
        locked.assertRecognizerStillActiveWaitingForFinal();
        locked.lockCallbacks.get(locked.activeLockToken).run();
        locked.assertMicFullyReleased();
        assertNull(locked.controller.takeSpoken());
    }

    @Test
    public void fedWaysKeepUnchangedFinishWaitAndDoubt() {
        TestRig fedSessLoud = fedSession();
        last(fedSessLoud).onReady();
        phrase(fedSessLoud, "first half");
        speakThen(fedSessLoud, 1000);
        fedSessLoud.controller.stop();
        fedSessLoud.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
        fedSessLoud.assertMicFullyReleased();
        assertEquals("first half", fedSessLoud.controller.machine.words());
        assertNull(fedSessLoud.controller.takeSpoken());
        assertTrue(fedSessLoud.controller.machine.snapshot("").doubted);

        TestRig fedSessQuiet = fedSession();
        last(fedSessQuiet).onReady();
        phrase(fedSessQuiet, "first half");
        fedSessQuiet.controller.stop();
        fedSessQuiet.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
        fedSessQuiet.assertMicFullyReleased();
        assertFalse(fedSessQuiet.controller.machine.snapshot("").doubted);
        assertEquals("first half", fedSessQuiet.controller.takeSpoken());

        TestRig fedRunLoud = new TestRig();
        fedRunLoud.way = SpeechDoubt.FED;
        assertTrue(fedRunLoud.controller.start(fedRunLoud.owner));
        fedRunLoud.lastCb().onReady();
        fedRunLoud.lastCb().onPartial("first half");
        serviceEnds(fedRunLoud, "first half");
        speakThen(fedRunLoud, 1000);
        fedRunLoud.controller.stop();
        fedRunLoud.scheduler.advanceBy(TapToTalk.FINISHING_TIMEOUT_MS);
        fedRunLoud.assertMicFullyReleased();
        assertEquals("first half", fedRunLoud.controller.machine.words());
        assertNull(fedRunLoud.controller.takeSpoken());
        assertTrue(fedRunLoud.controller.machine.snapshot("").doubted);
    }

    @Test
    public void notReadyUntilTheServiceSaysSo() {
        TestRig r = new TestRig();
        assertTrue(r.controller.start(r.owner));
        assertFalse(r.controller.machine.snapshot("").ready);
        last(r).onReady();
        assertTrue(r.controller.machine.snapshot("").ready);
    }

    @Test
    public void theStopButtonPromisesASendOnlyWhileNothingIsDoubted() {
        TestRig r = session();
        phrase(r, "how much does it cost");
        assertFalse(r.controller.machine.snapshot("").doubting);
        assertEquals(R.string.maya_home_voice_stop,
                MayaHomeLogic.stopLabel(r.controller.machine.snapshot("").doubting));
        last(r).onSpeech(true); // heard, and no words came of it
        r.scheduler.advanceBy(900);
        last(r).onSpeech(false);
        last(r).onSegment("");
        assertTrue(r.controller.machine.snapshot("").doubting);
        assertTrue(r.emitted.get(r.emitted.size() - 1).doubting);
        assertEquals(R.string.maya_task_stop,
                MayaHomeLogic.stopLabel(r.controller.machine.snapshot("").doubting));
        r.controller.stop();
        last(r).onEndSegmented();
        assertNull(r.controller.takeSpoken());

        TestRig next = session();
        assertFalse(next.controller.machine.snapshot("").doubting);
    }

    // ------------------------------------------------------------------ words shown are not lost

    @Test
    public void aLateFinalResultKeepsBothPartsAndNothingIsSent() {
        TestRig r = listening();
        String first = "and also how much does a ticket cost";
        r.lastCb().onPartial(first);
        r.lastCb().onPartial("please tell me which day is crowded");
        r.controller.stop();
        r.lastCb().onFinal(first);
        assertEquals(first + " please tell me which day is crowded", r.controller.machine.words());
        assertNull(r.controller.takeSpoken());
        assertTrue(r.controller.machine.snapshot("").doubted);
    }

    @Test
    public void aWholeRequestTappedRightAfterSpeakingIsSentOnce() {
        TestRig r = listening();
        r.lastCb().onPartial("turn on the lights");
        r.controller.stop();
        r.lastCb().onFinal("turn on the lights");
        assertEquals("turn on the lights", r.controller.takeSpoken());
        assertNull(r.controller.takeSpoken());
    }

    @Test
    public void aShorterFinalThatDropsShownWordsIsNotSent() {
        TestRig r = listening();
        String ten = "I want to know the opening hours of the science museum";
        String six = "I want to know the opening hours";
        r.lastCb().onPartial(ten);
        r.controller.stop();
        r.lastCb().onFinal(six);
        assertEquals(ten, r.controller.machine.words());
        assertNull(r.controller.takeSpoken());
        assertTrue(r.controller.machine.snapshot("").doubted);
    }

    @Test
    public void aLongCompleteRequestAfterSilenceIsStillSent() {
        TestRig r = listening();
        String all = "I want to know the opening hours of the science museum in Chennai and also how much a ticket costs";
        r.lastCb().onPartial(all);
        r.controller.stop();
        r.lastCb().onFinal(all);
        assertEquals(all, r.controller.takeSpoken());
    }


    @Test
    public void aPartDroppedByTheNextPartialStaysUntilARewrite() {
        TestRig r = session();
        last(r).onPartial(ShownWordsTest.BEFORE);
        last(r).onPartial(ShownWordsTest.START + " please tell me");
        assertEquals(ShownWordsTest.START + " also how much you take it cost for please tell me",
                r.controller.machine.words());
        last(r).onPartial(ShownWordsTest.AFTER);
        assertEquals(ShownWordsTest.AFTER, r.controller.machine.words());
        r.controller.stop();
        last(r).onSegment(ShownWordsTest.AFTER);
        last(r).onEndSegmented();
        assertEquals(ShownWordsTest.AFTER, r.controller.takeSpoken());
    }

    @Test
    public void anEmptySegmentAfterWordsKeepsThemAndNothingIsSent() {
        TestRig r = session();
        last(r).onPartial("how much does it cost");
        last(r).onSegment("");
        last(r).onPartial("which day is crowded");
        r.controller.stop();
        last(r).onSegment("which day is crowded");
        last(r).onEndSegmented();
        assertEquals("how much does it cost which day is crowded", r.controller.machine.words());
        assertNull(r.controller.takeSpoken());
    }

    @Test
    public void rewrittenPhrasesAreShownOnceAndSent() {
        String[][] steps = {
                {"please get ice cream", "please get I scream"},
                {"ice cream is on the list", "I scream is on the list"},
                {"please get ice cream now", "please get I scream now"},
                {"please book a table for tea", "please book a table forty"},
                {"please pick up the kids", "please pickup the kids"},
                {"please get icecream", "please get ice cream"},
                {"meet me at noon", "see me at noon"},
                {"book a table for eight people", "book a seat for eight people"},
                {"please book a table for seven", "please book a table for eight"},
                {"book a table for twenty two people", "book a table for 22 people"},
                {"open the new deli nearby", "open the New Delhi nearby"},
                {"打开客厅的灯", "打开厨房的灯"},
        };
        assertEquals(12, steps.length);
        for (String[] pair : steps) {
            TestRig r = listening();
            r.lastCb().onPartial(pair[0]);
            r.controller.stop();
            r.lastCb().onFinal(pair[1]);
            assertEquals(pair[1], r.controller.machine.words());
            assertEquals(pair[1], r.controller.takeSpoken());
        }
    }

    @Test
    public void threeAndFourWordRewritesInALongerSentenceAreSent() {
        String[][] steps = {
                {"meet them outside after the science museum opening hours tonight",
                        "see you near after the science museum opening hours tonight"},
                {"meet them outside soon after the science museum opening hours tonight",
                        "see you near now after the science museum opening hours tonight"},
                {"I want to book a table for eight people tonight",
                        "I want to reserve seats at eight people tonight"},
                {"I want to book a table for eight people tonight soon",
                        "I want to reserve seats at seven people tonight soon"},
                {"I want to book a table for eight people tonight",
                        "I want to book a table for this Saturday morning"},
                {"I want to book a table for eight people tonight soon",
                        "I want to book a table for this Saturday morning instead"},
        };
        assertEquals(6, steps.length);
        for (String[] pair : steps) {
            TestRig r = listening();
            r.lastCb().onPartial(pair[0]);
            r.controller.stop();
            r.lastCb().onFinal(pair[1]);
            assertEquals(pair[1], r.controller.machine.words());
            assertEquals(pair[1], r.controller.takeSpoken());
        }
    }

    @Test
    public void aCompletelyNewPartStaysAndNothingIsSent() {
        String first = "meet them outside after the science museum opening hours tonight";
        String next = "how much does a ticket cost for Friday morning there";
        TestRig r = listening();
        r.lastCb().onPartial(first);
        r.lastCb().onPartial(next);
        r.controller.stop();
        r.lastCb().onFinal(next);
        assertEquals(first + " " + next, r.controller.machine.words());
        assertNull(r.controller.takeSpoken());
        assertTrue(r.controller.machine.snapshot("").doubted);
    }

    @Test
    public void aLastSegmentFinalIsJoinedAndSent() {
        TestRig r = session();
        last(r).onPartial("please book a table for eight");
        last(r).onSegment("please book a table for eight");
        last(r).onPartial("on Friday");
        r.controller.stop();
        last(r).onSegment("on Friday");
        last(r).onEndSegmented();
        assertEquals("please book a table for eight on Friday", r.controller.machine.words());
        assertEquals("please book a table for eight on Friday", r.controller.takeSpoken());
    }

    @Test
    public void droppedWordsThatComeBackAreSent() {
        String all = "please book a table for eight people";
        TestRig r = listening();
        r.lastCb().onPartial(all);
        r.lastCb().onPartial("please book a table");
        r.lastCb().onPartial(all);
        r.controller.stop();
        r.lastCb().onFinal(all);
        assertEquals(all, r.controller.machine.words());
        assertEquals(all, r.controller.takeSpoken());
    }

    @Test
    public void aGoneNoOrNtIsKeptAndNotSent() {
        TestRig no = listening();
        no.lastCb().onPartial("please say no");
        no.controller.stop();
        no.lastCb().onFinal("please say");
        assertEquals("please say no", no.controller.machine.words());
        assertNull(no.controller.takeSpoken());
        assertTrue(no.controller.machine.snapshot("").doubted);

        TestRig nt = listening();
        nt.lastCb().onPartial("please do n't cancel");
        nt.controller.stop();
        nt.lastCb().onFinal("please do cancel");
        assertEquals("please do n't cancel", nt.controller.machine.words());
        assertNull(nt.controller.takeSpoken());
        assertTrue(nt.controller.machine.snapshot("").doubted);

        TestRig mid = listening();
        mid.lastCb().onPartial("meet at the station tomorrow");
        mid.controller.stop();
        mid.lastCb().onFinal("meet at the tomorrow");
        assertEquals("meet at the station tomorrow", mid.controller.machine.words());
        assertNull(mid.controller.takeSpoken());
        assertTrue(mid.controller.machine.snapshot("").doubted);

        TestRig place = listening();
        place.lastCb().onPartial("the science museum in Chennai");
        place.controller.stop();
        place.lastCb().onFinal("the science museum");
        assertEquals("the science museum in Chennai", place.controller.machine.words());
        assertNull(place.controller.takeSpoken());
        assertTrue(place.controller.machine.snapshot("").doubted);

        TestRig not = listening();
        not.lastCb().onPartial("please do not cancel");
        not.controller.stop();
        not.lastCb().onFinal("please cancel");
        assertEquals("please do not cancel", not.controller.machine.words());
        assertNull(not.controller.takeSpoken());
        assertTrue(not.controller.machine.snapshot("").doubted);

        TestRig he = listening();
        String hebrew = "אני רוצה לדעת שעות הפתיחה של המוזיאון";
        he.lastCb().onPartial(hebrew);
        he.controller.stop();
        he.lastCb().onFinal("אני רוצה לדעת שעות הפתיחה");
        assertEquals(hebrew, he.controller.machine.words());
        assertNull(he.controller.takeSpoken());
        assertTrue(he.controller.machine.snapshot("").doubted);
    }

    @Test
    public void twoMissingWordsStayAndNothingIsSent() {
        TestRig r = listening();
        String all = "what is the capital of Australia";
        r.lastCb().onPartial(all);
        r.lastCb().onPartial("what is the capital");
        r.controller.stop();
        r.lastCb().onFinal("what is the capital");
        assertEquals(all, r.controller.machine.words());
        assertNull(r.controller.takeSpoken());
        assertTrue(r.controller.machine.snapshot("").doubted);
    }

    @Test
    public void oneSmallFunctionWordGoneIsSentOnce() {
        TestRig and = listening();
        and.lastCb().onPartial("tea and coffee after dinner tonight");
        and.controller.stop();
        and.lastCb().onFinal("tea coffee after dinner tonight");
        assertEquals("tea coffee after dinner tonight", and.controller.takeSpoken());

        TestRig to = listening();
        to.lastCb().onPartial("I want to know the opening hours tonight");
        to.controller.stop();
        to.lastCb().onFinal("I want know the opening hours tonight");
        assertEquals("I want know the opening hours tonight", to.controller.takeSpoken());
    }

    @Test
    public void numbersAboveTwelveAsWordsOrDigitsAreSentOnce() {
        TestRig n = listening();
        n.lastCb().onPartial("book a table for twenty five people");
        n.controller.stop();
        n.lastCb().onFinal("book a table for 25 people");
        assertEquals("book a table for 25 people", n.controller.takeSpoken());

        TestRig year = listening();
        year.lastCb().onPartial("meet at two thousand and twenty six");
        year.controller.stop();
        year.lastCb().onFinal("meet at 2026");
        assertEquals("meet at 2026", year.controller.takeSpoken());
    }

    @Test
    public void oneTwoAndThreeSegmentsAreJoinedOnceOnTap() {
        assertJoinedOnceOnTap(new String[]{"hello there"});
        assertJoinedOnceOnTap(new String[]{"hello there", "how are you"});
        assertJoinedOnceOnTap(new String[]{"hello there", "how are you", "on Friday"});
    }

    @Test
    public void oneTwoAndThreeSegmentsAreJoinedOnceOnSilence() {
        assertJoinedOnceOnSilence(new String[]{"hello there"});
        assertJoinedOnceOnSilence(new String[]{"hello there", "how are you"});
        assertJoinedOnceOnSilence(new String[]{"hello there", "how are you", "on Friday"});
    }

    @Test
    public void aLossInTheFirstMiddleOrLastSegmentIsNotSent() {
        TestRig first = session();
        last(first).onPartial("please book a table for eight people");
        last(first).onPartial("please book a table");
        last(first).onSegment("please book a table");
        last(first).onPartial("on Friday");
        first.controller.stop();
        last(first).onFinal("on Friday");
        assertEquals("please book a table for eight people on Friday", first.controller.machine.words());
        assertNull(first.controller.takeSpoken());
        assertTrue(first.controller.machine.snapshot("").doubted);

        TestRig mid = session();
        last(mid).onPartial("please book a table");
        last(mid).onSegment("please book a table");
        last(mid).onPartial("for eight people tonight");
        last(mid).onPartial("for eight");
        last(mid).onSegment("for eight");
        last(mid).onPartial("on Friday");
        mid.controller.stop();
        last(mid).onFinal("on Friday");
        assertEquals("please book a table for eight people tonight on Friday", mid.controller.machine.words());
        assertNull(mid.controller.takeSpoken());
        assertTrue(mid.controller.machine.snapshot("").doubted);

        TestRig lastSeg = session();
        last(lastSeg).onPartial("please book a table");
        last(lastSeg).onSegment("please book a table");
        last(lastSeg).onPartial("for eight people tonight");
        lastSeg.controller.stop();
        last(lastSeg).onFinal("for eight");
        assertEquals("please book a table for eight people tonight", lastSeg.controller.machine.words());
        assertNull(lastSeg.controller.takeSpoken());
        assertTrue(lastSeg.controller.machine.snapshot("").doubted);
    }

    @Test
    public void aLateFinalWithOneTwoOrThreeSegmentsKeepsTheTextOnce() {
        TestRig one = listening();
        one.lastCb().onPartial("and also how much does a ticket cost");
        one.lastCb().onPartial("please tell me which day is crowded");
        one.controller.stop();
        one.lastCb().onFinal("and also how much does a ticket cost");
        assertEquals("and also how much does a ticket cost please tell me which day is crowded",
                one.controller.machine.words());
        assertNull(one.controller.takeSpoken());

        TestRig two = session();
        last(two).onPartial("please book a table");
        last(two).onSegment("please book a table");
        last(two).onPartial("and also how much does a ticket cost");
        last(two).onPartial("on Friday");
        two.controller.stop();
        last(two).onFinal("and also how much does a ticket cost");
        assertEquals("please book a table and also how much does a ticket cost on Friday",
                two.controller.machine.words());
        assertNull(two.controller.takeSpoken());
    }

    private static void assertJoinedOnceOnTap(String[] segs) {
        TestRig r = session();
        for (int i = 0; i < segs.length; i++) {
            last(r).onPartial(segs[i]);
            if (i < segs.length - 1) last(r).onSegment(segs[i]);
        }
        r.controller.stop();
        last(r).onFinal(segs[segs.length - 1]);
        String want = joinSegs(segs);
        assertEquals(want, r.controller.machine.words());
        assertEquals(want, r.controller.takeSpoken());
        assertNull(r.controller.takeSpoken());
    }

    private static void assertJoinedOnceOnSilence(String[] segs) {
        TestRig r = session();
        for (int i = 0; i < segs.length; i++) {
            last(r).onPartial(segs[i]);
            if (i < segs.length - 1) last(r).onSegment(segs[i]);
        }
        r.scheduler.advanceBy(4000);
        last(r).onFinal(segs[segs.length - 1]);
        String want = joinSegs(segs);
        assertEquals(want, r.controller.machine.words());
        assertEquals(want, r.controller.takeSpoken());
        assertNull(r.controller.takeSpoken());
    }

    private static String joinSegs(String[] segs) {
        String out = "";
        for (String s : segs) out = out.isEmpty() ? s : out + " " + s;
        return out;
    }

    // ------------------------------------------------------------------ Maya's recording into the on-device session

    private static TestRig fedSession() {
        TestRig r = new TestRig();
        r.way = SpeechDoubt.FED_SESSION;
        assertTrue(r.controller.start(r.owner));
        return r;
    }

    @Test
    public void theFedSessionListensFromTheTapAndSendsOnceAfterIt() {
        TestRig r = fedSession();
        assertTrue("Maya's recording hears before the recogniser is ready", r.controller.machine.snapshot("").ready);
        last(r).onReady();
        phrase(r, "one");
        r.scheduler.advanceBy(2000);
        phrase(r, "two");
        r.controller.stop();
        assertTrue(r.handles.get(0).finished);
        assertNull("waits for the end of the session", r.controller.takeSpoken());
        last(r).onSegment("three");
        last(r).onEndSegmented();
        assertEquals("one two three", r.controller.takeSpoken());
        assertNull(r.controller.takeSpoken());
        assertEquals(1, r.startCalls);
    }

    @Test
    public void aSecondFedSessionIsNoReasonToDoubt() {
        TestRig r = fedSession();
        last(r).onReady();
        phrase(r, "first");
        last(r).onEndSegmented();
        r.scheduler.advanceBy(100);
        assertEquals(2, r.startCalls);
        last(r).onReady();
        phrase(r, "second");
        r.controller.stop();
        last(r).onEndSegmented();
        assertEquals("first second", r.controller.takeSpoken());
    }

    @Test
    public void aFedSessionThatFailsGoesToTheDefaultServiceOnce() {
        TestRig r = fedSession();
        last(r).onFedFailed(false);
        r.scheduler.advanceBy(200);
        assertEquals(2, r.startCalls);
        assertEquals(1, r.fedFailures);
        last(r).onReady();
        r.scheduler.advanceBy(1000);
        phrase(r, "words");
        r.controller.stop();
        last(r).onEndSegmented();
        assertEquals("words", r.controller.takeSpoken());
    }

    @Test
    public void speechTheFallbackCannotGetIsADoubt() {
        TestRig r = fedSession();
        last(r).onFedFailed(true);
        r.scheduler.advanceBy(200);
        last(r).onReady();
        r.scheduler.advanceBy(1000);
        phrase(r, "the rest");
        r.controller.stop();
        last(r).onEndSegmented();
        assertNull(r.controller.takeSpoken());
        assertTrue(r.controller.machine.snapshot("").doubted);
    }

    // ------------------------------------------------------------------ listening through pauses

    @Test
    public void aStartThatFailsLetsTheRecordingGoFirstTimeAndOnARestart() {
        TestRig first = new TestRig();
        first.nextStartStatus = Voice.StartStatus.ERROR;
        assertFalse(first.controller.start(first.owner));
        assertEquals(1, first.releases);

        TestRig again = listening();
        again.nextStartStatus = Voice.StartStatus.ERROR;
        assertTrue(again.deliverFromRecognizerFinal("words"));
        again.scheduler.advanceBy(5000);
        assertFalse(again.controller.isListening());
        assertEquals(1, again.releases);
    }

    @Test
    public void everyFailedStartInVoiceReleasesMayasRecording() throws Exception {
        String voice = TestFiles.read("src/main/java/app/maya/Voice.java");
        assertTrue(voice.contains("return released(startRun(c, lang, langs, tap, false, false, null, false));"));
        assertTrue(voice.contains("return released(startRun(c, lang, langs, tap, false, false, existing, false));"));
        assertTrue(voice.contains("if (!r.started()) releaseTapAudio();"));
        assertTrue(voice.contains("nothing listens: Maya's own recording is let go too"));
    }

    /** The user is heard (by loudness), then ms pass. */
    private static void speakThen(TestRig rig, long ms) {
        rig.lastCb().onLevel(0f);
        for (int i = 0; i < EndOfSpeech.SPEECH_FRAMES; i++) rig.lastCb().onLevel(1f);
        rig.scheduler.advanceBy(ms);
    }

    private static TestRig listening() {
        TestRig rig = new TestRig();
        assertTrue(rig.controller.start(rig.owner));
        rig.lastCb().onReady();
        return rig;
    }

    /** The service ends its run; the next one starts. */
    private static void serviceEnds(TestRig rig, String words) {
        assertTrue(rig.deliverFromRecognizerFinal(words));
        rig.scheduler.advanceBy(0);
        rig.lastCb().onReady();
    }

    @Test
    public void aLongRequestWithPausesIsJoinedAndSentOnceAfterSilence() {
        TestRig rig = new TestRig();
        rig.way = SpeechDoubt.FED; // (Maya's own recording: nothing is lost between runs, so it is sent)
        assertTrue(rig.controller.start(rig.owner));
        rig.lastCb().onReady();
        rig.lastCb().onPartial("send a message");
        rig.scheduler.advanceBy(2000);
        serviceEnds(rig, "send a message");
        rig.lastCb().onPartial("to my friend");
        rig.scheduler.advanceBy(2000);
        serviceEnds(rig, "to my friend");
        rig.lastCb().onPartial("saying hello");
        assertEquals("send a message to my friend saying hello", rig.lastSnap().words);
        assertNull("not over yet", rig.controller.takeSpoken());
        rig.scheduler.advanceBy(3500);
        assertTrue("silence asks the run for its last words", rig.lastHandle().finished);
        assertTrue(rig.deliverFromRecognizerFinal("saying hello"));
        assertEquals("send a message to my friend saying hello", rig.controller.takeSpoken());
        assertNull("once only", rig.controller.takeSpoken());
        assertFalse("a second answer changes nothing", rig.deliverFromRecognizerFinal("saying hello"));
        assertNull(rig.controller.takeSpoken());
        assertEquals(3, rig.startCalls);
        rig.assertMicFullyReleased();
    }

    @Test
    public void silenceIsCountedFromTheLastSpeechNotFromTheRestart() {
        TestRig rig = listening();
        rig.lastCb().onPartial("play music");
        rig.scheduler.advanceBy(2000);
        serviceEnds(rig, "play music");
        rig.scheduler.advanceBy(1500);
        assertTrue("3 s after the last words, not after the restart", rig.lastHandle().finished);
    }

    @Test
    public void oneMinuteOfTalkingPassesAndAnOlderRunsCallbackIsDropped() {
        TestRig rig = listening();
        StringBuilder said = new StringBuilder();
        for (int i = 0; i < 30; i++) {
            rig.lastCb().onPartial("word" + i);
            rig.scheduler.advanceBy(2000);
            said.append(said.length() == 0 ? "" : " ").append("word").append(i);
            serviceEnds(rig, "word" + i);
        }
        assertTrue(rig.controller.isListening());
        rig.callbacks.get(0).onPartial("stale");
        rig.callbacks.get(0).onFinal("stale");
        assertEquals(said.toString(), rig.controller.machine.words());
    }

    @Test
    public void noWordAtAllEndsAfterEightSecondsWithNothingToSend() {
        TestRig rig = listening();
        rig.scheduler.advanceBy(3000);
        assertTrue(rig.deliverFromRecognizerError(TapToTalk.ERR_SPEECH_TIMEOUT));
        rig.scheduler.advanceBy(0);
        assertTrue(rig.controller.isListening());
        rig.lastCb().onReady();
        rig.scheduler.advanceBy(5500);
        assertTrue(rig.lastHandle().finished);
        assertTrue(rig.deliverFromRecognizerError(TapToTalk.ERR_NO_MATCH));
        assertEquals(TapToTalk.State.NOTHING_HEARD, rig.lastSnap().state);
        assertNull(rig.controller.takeSpoken());
        rig.assertMicFullyReleased();
    }

    @Test
    public void passingErrorsStartAgainButARealOneEndsWithNothingSent() {
        TestRig rig = listening();
        rig.lastCb().onPartial("call the");
        for (int code : new int[]{TapToTalk.ERR_CLIENT, TapToTalk.ERR_RECOGNIZER_BUSY}) {
            assertTrue(rig.deliverFromRecognizerError(code));
            rig.scheduler.advanceBy(300);
            assertTrue(rig.controller.isListening());
        }
        assertTrue(rig.deliverFromRecognizerError(TapToTalk.ERR_NETWORK));
        assertEquals(TapToTalk.State.NO_INTERNET, rig.lastSnap().state);
        assertEquals("call the", rig.lastSnap().words);
        assertNull("words before a failure are not sent", rig.controller.takeSpoken());
        rig.assertMicFullyReleased();
    }

    @Test
    public void aServiceThatKeepsFailingIsGivenUp() {
        TestRig rig = listening();
        for (int i = 0; i <= MicRules.FAILS; i++) {
            assertTrue(rig.deliverFromRecognizerError(TapToTalk.ERR_CLIENT));
            rig.scheduler.advanceBy(300);
        }
        assertEquals(TapToTalk.State.ERROR, rig.lastSnap().state);
        rig.assertMicFullyReleased();
    }

    @Test
    public void tapSendsWhatWasHeardAlsoBetweenTwoRunsAndOnASecondTapWhileWaiting() {
        TestRig between = listening();
        between.lastCb().onPartial("open maps");
        assertTrue(between.deliverFromRecognizerFinal("open maps"));
        between.controller.stop();
        assertEquals("open maps", between.controller.takeSpoken());
        between.assertMicFullyReleased();

        TestRig twice = listening();
        twice.lastCb().onPartial("open maps");
        twice.controller.stop();
        twice.controller.stop();
        assertEquals("open maps", twice.controller.takeSpoken());
    }

    @Test
    public void leavingLockingAndCallsSendNothing() {
        TestRig left = listening();
        left.lastCb().onPartial("pay the bill");
        left.controller.stop();
        left.owner.leave();
        assertNull(left.controller.takeSpoken());

        TestRig call = listening();
        call.lastCb().onPartial("pay the bill");
        call.audioMode = TapToTalk.AUDIO_MODE_RINGTONE;
        call.scheduler.advanceBy(TapToTalk.CALL_POLL_MS);
        assertNull(call.controller.takeSpoken());

        TestRig locked = listening();
        locked.lastCb().onPartial("pay the bill");
        locked.lockCallbacks.get(locked.activeLockToken).run();
        assertNull(locked.controller.takeSpoken());
    }

    @Test
    public void errorDuringWorkingWaitEndsCleanly() {
        TestRig rig = new TestRig();
        assertTrue(rig.controller.start(rig.owner));
        rig.lastCb().onPartial("draft");
        rig.controller.stop();
        rig.assertRecognizerStillActiveWaitingForFinal();
        assertTrue("error inside 6 s wait must pass the Voice gate",
                rig.deliverFromRecognizerError(TapToTalk.ERR_SERVER));
        rig.assertMicFullyReleased();
        assertEquals(TapToTalk.State.ERROR, rig.lastSnap().state);
        assertEquals(TapToTalk.Action.RETRY, rig.lastSnap().action);
        assertEquals("draft", rig.lastSnap().words);
        assertFalse("no final after an error callback", rig.deliverFromRecognizerFinal("late"));
    }

    @Test
    public void stopTapDuringWorkingWaitEndsAtOnce() {
        TestRig rig = new TestRig();
        rig.controller.tap(rig.owner);
        rig.lastCb().onReady();
        rig.lastCb().onPartial("keep this");
        rig.scheduler.advanceBy(TapToTalk.DOUBLE_TAP_MS);
        rig.controller.tap(rig.owner); // Stop -> WORKING wait
        rig.assertRecognizerStillActiveWaitingForFinal();
        rig.controller.tap(rig.owner); // tap on Stop during wait ends it at once
        rig.assertMicFullyReleased();
        assertEquals(TapToTalk.State.READY, rig.lastSnap().state);
        assertEquals("keep this", rig.lastSnap().words);
        assertTrue(rig.lastSnap().possiblyCutShort);
        assertFalse("late final after tap-stop is dropped",
                rig.deliverFromRecognizerFinal("too late"));
    }

    @Test
    public void newSessionDuringWorkingWaitDropsOldFinal() {
        TestRig rig = new TestRig();
        assertTrue(rig.controller.start(rig.owner));
        rig.lastCb().onPartial("first");
        rig.controller.stop();
        rig.assertRecognizerStillActiveWaitingForFinal();
        FakeRecognizerHandle oldHandle = rig.lastHandle();

        assertTrue(rig.controller.start(rig.owner));
        assertEquals(2, rig.startCalls);
        assertTrue("new session cancels/destroys the old waiter immediately", oldHandle.destroyed);
        assertFalse(oldHandle.gate.acceptsTerminalCallback(oldHandle.run));
        assertFalse("old session final dropped", rig.deliverFromRecognizerFinalAt(0, "old final"));
        rig.lastCb().onPartial("second");
        assertEquals("second", rig.lastSnap().words);
        assertTrue(rig.controller.isListening());
        rig.owner.leave();
        rig.assertMicFullyReleased();
    }

    @Test
    public void buddyVoiceStartingDuringWorkingWaitCancelsWithoutOverlap() {
        TestRig rig = new TestRig();
        assertTrue(rig.controller.start(rig.owner));
        rig.lastCb().onPartial("draft");
        rig.controller.stop();
        rig.assertRecognizerStillActiveWaitingForFinal();
        // While waiting, Voice still counts the recognizer active, so speak()/listen() cannot overlap.
        assertTrue(rig.controller.isListening());
        assertTrue(rig.lastHandle().gate.active());
        // Buddy's voice/listen start calls Voice.stopListening -> bridge onEnd -> TapListener.onCancelled.
        assertTrue(rig.deliverFromRecognizerCancelled());
        rig.assertMicFullyReleased();
        assertEquals(TapToTalk.State.READY, rig.lastSnap().state);
        assertEquals("draft", rig.lastSnap().words);
        assertTrue(rig.lastSnap().possiblyCutShort);
        assertFalse("old run cannot deliver final after cancellation",
                rig.deliverFromRecognizerFinal("too late"));
    }

    @Test
    public void recorderConflictRulesAcceptLateStartReplacementAndResetOnBreak() {
        TapToTalk.PublicRecording a42 =
                new TapToTalk.PublicRecording(42, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, false);
        TapToTalk.PublicRecording a99 =
                new TapToTalk.PublicRecording(99, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, false);
        TapToTalk.PublicRecording a99Silenced =
                new TapToTalk.PublicRecording(99, TapToTalk.AUDIO_SOURCE_VOICE_RECOGNITION, true);
        TapToTalk.PublicRecording other =
                new TapToTalk.PublicRecording(7, TapToTalk.AUDIO_SOURCE_MIC, false);

        TestRig rig = new TestRig();
        assertTrue(rig.controller.start(rig.owner));
        rig.lastCb().onReady();
        rig.lastCb().onPartial("dictate this");

        // Late first recording is normal.
        rig.recordings = Collections.singletonList(a42);
        rig.captureCallbacks.get(rig.activeCaptureSession).run();
        speakThen(rig, 2000);
        assertTrue("late first recording must not stop", rig.controller.isListening());

        // Replaced recorder (changed session id, still one unsilenced recorder) is normal.
        rig.recordings = Collections.singletonList(a99);
        rig.captureCallbacks.get(rig.activeCaptureSession).run();
        speakThen(rig, 2000);
        assertTrue("replaced recorder session id must not stop", rig.controller.isListening());

        // Brief silenced state (< 1.5 s) then unsilenced again: break resets grace.
        rig.recordings = Collections.singletonList(a99Silenced);
        rig.captureCallbacks.get(rig.activeCaptureSession).run();
        speakThen(rig, 1000);
        rig.recordings = Collections.singletonList(a99);
        rig.captureCallbacks.get(rig.activeCaptureSession).run();
        speakThen(rig, 2000);
        assertTrue("transient silenced state must not stop", rig.controller.isListening());

        // One-to-two-to-one within 1.5 s: break resets grace.
        rig.recordings = Arrays.asList(a99, other);
        rig.captureCallbacks.get(rig.activeCaptureSession).run();
        speakThen(rig, 1000);
        rig.recordings = Collections.singletonList(a99);
        rig.captureCallbacks.get(rig.activeCaptureSession).run();
        speakThen(rig, 3000);
        assertTrue("one-to-two-to-one within 1.5 s must not stop", rig.controller.isListening());
        assertEquals("dictate this", rig.controller.machine.words());

        // Two recordings sustained for 1.5 s without a break end the session and keep words.
        rig.recordings = Arrays.asList(a99, other);
        rig.captureCallbacks.get(rig.activeCaptureSession).run();
        speakThen(rig, TapToTalk.RECORDER_CONFLICT_GRACE_MS - 1);
        assertTrue("sustained conflict needs the full 1.5 s", rig.controller.isListening());
        speakThen(rig, 1);
        rig.assertMicFullyReleased();
        assertEquals(TapToTalk.State.BUSY, rig.lastSnap().state);
        assertEquals(TapToTalk.StopReason.OTHER_APP_RECORDING, rig.lastSnap().stopReason);
        assertEquals("dictate this", rig.lastSnap().words);
    }

    @Test
    public void busyPrecheckRefusesOnceThenSecondTapWithin15SecondsTriesAnyway() {
        TestRig rig = new TestRig();
        rig.recordings = Collections.singletonList(
                new TapToTalk.PublicRecording(10, TapToTalk.AUDIO_SOURCE_MIC, false));

        rig.controller.tap(rig.owner);
        assertFalse(rig.controller.isListening());
        assertEquals(0, rig.startCalls);
        assertTrue(rig.controller.isAlreadyRecordingPrecheck());
        assertEquals(TapToTalk.State.BUSY, rig.lastSnap().state);
        assertEquals(TapToTalk.Action.RETRY, rig.lastSnap().action);
        assertEquals(TapToTalk.StopReason.OTHER_APP_RECORDING, rig.lastSnap().stopReason);

        // Second tap inside 15 s tries anyway (e.g. always-on wake-word recorder reported as a normal one).
        rig.scheduler.advanceBy(TapToTalk.BUSY_RETRY_OVERRIDE_MS);
        rig.controller.tap(rig.owner);
        assertTrue(rig.controller.isListening());
        assertEquals(1, rig.startCalls);
        assertFalse(rig.controller.isAlreadyRecordingPrecheck());
        assertEquals(TapToTalk.State.LISTENING, rig.lastSnap().state);

        // Existing single unsilenced recorder alongside Maya's is expected; no stop.
        rig.lastCb().onReady();
        rig.lastCb().onPartial("wake word phone");
        rig.scheduler.advanceBy(3000);
        assertTrue(rig.controller.isListening());

        // After the session ends, the next busy attempt gives the busy sentence once again.
        rig.controller.cancel(TapToTalk.StopReason.USER_TAP);
        rig.controller.tap(rig.owner);
        assertFalse(rig.controller.isListening());
        assertEquals(1, rig.startCalls);
        assertTrue(rig.controller.isAlreadyRecordingPrecheck());
        assertEquals(TapToTalk.State.BUSY, rig.lastSnap().state);

        // More than 15 s after that refusal, a tap is refused again (override window expired).
        rig.scheduler.advanceBy(TapToTalk.BUSY_RETRY_OVERRIDE_MS + 1);
        rig.controller.tap(rig.owner);
        assertFalse(rig.controller.isListening());
        assertEquals(1, rig.startCalls);
        assertTrue(rig.controller.isAlreadyRecordingPrecheck());
    }

    @Test
    public void bubbleWithoutMicPermissionResolvesToOpenAppSettingsNotAskMic() {
        TestRig rig = new TestRig();
        rig.micPerm = TapToTalk.MicPermission.CAN_ASK;
        TapToTalk.BubbleOwner bubble = TapToTalk.createBubbleOwner();
        rig.controller.tap(bubble);
        assertEquals("bubble has no Activity to show a permission dialog", 0, rig.permPrompts);
        assertEquals(0, rig.startCalls);
        assertFalse(rig.controller.isListening());
        assertEquals(TapToTalk.State.MIC_DENIED_FOREVER, rig.lastSnap().state);
        assertEquals(TapToTalk.Action.OPEN_APP_SETTINGS, rig.lastSnap().action);
        bubble.close();

        TestRig deniedOnce = new TestRig();
        deniedOnce.micPerm = TapToTalk.MicPermission.DENIED_ONCE;
        TapToTalk.BubbleOwner bubble2 = TapToTalk.createBubbleOwner();
        deniedOnce.controller.start(bubble2);
        assertEquals(TapToTalk.State.MIC_DENIED_FOREVER, deniedOnce.lastSnap().state);
        assertEquals(TapToTalk.Action.OPEN_APP_SETTINGS, deniedOnce.lastSnap().action);
        bubble2.close();

        // Permission lost between the pre-check and recognizer start also routes the bubble to settings.
        TestRig race = new TestRig();
        race.nextStartStatus = Voice.StartStatus.MIC_DENIED;
        TapToTalk.BubbleOwner bubble3 = TapToTalk.createBubbleOwner();
        assertFalse(race.controller.start(bubble3));
        assertEquals(TapToTalk.State.MIC_DENIED_FOREVER, race.lastSnap().state);
        assertEquals(TapToTalk.Action.OPEN_APP_SETTINGS, race.lastSnap().action);
        race.assertMicFullyReleased();
        bubble3.close();

        // A mid-session "insufficient permissions" error on a bubble also routes to settings, never ASK_MIC.
        TestRig midSession = new TestRig();
        TapToTalk.BubbleOwner bubble4 = TapToTalk.createBubbleOwner();
        assertTrue(midSession.controller.start(bubble4));
        midSession.lastCb().onReady();
        midSession.lastCb().onError(TapToTalk.ERR_INSUFFICIENT_PERMISSIONS);
        assertEquals(TapToTalk.State.MIC_DENIED_FOREVER, midSession.lastSnap().state);
        assertEquals(TapToTalk.Action.OPEN_APP_SETTINGS, midSession.lastSnap().action);
        midSession.assertMicFullyReleased();
        bubble4.close();

        // A screen owner with CAN_ASK still asks the system microphone permission.
        TestRig screen = new TestRig();
        screen.micPerm = TapToTalk.MicPermission.CAN_ASK;
        screen.controller.tap(screen.owner);
        assertEquals(1, screen.permPrompts);
        assertEquals(0, screen.startCalls);
        screen.owner.leave();
        screen.assertMicFullyReleased();
    }
}
