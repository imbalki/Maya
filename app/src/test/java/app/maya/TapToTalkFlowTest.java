package app.maya;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Flow tests driving {@link TapToTalk.Controller} with fake recognizer, clock, scheduler, env,
 * and lifecycle owners. Verifies that the microphone is released and all watchers torn down in
 * every failure, interruption, and lifecycle scenario.
 */
public class TapToTalkFlowTest {

    private static final class FakeOwner implements TapToTalk.SessionOwner {
        boolean active = true;
        final List<Runnable> listeners = new ArrayList<>();

        @Override
        public boolean isActive() {
            return active;
        }

        @Override
        public void addStopListener(Runnable onStop) {
            if (!listeners.contains(onStop)) listeners.add(onStop);
        }

        @Override
        public void removeStopListener(Runnable onStop) {
            listeners.remove(onStop);
        }

        void leave() {
            active = false;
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
        int destroyCount;

        @Override
        public void finish() {
            finished = true;
        }

        @Override
        public void destroy() {
            destroyed = true;
            destroyCount++;
        }
    }

    private static final class TestRig {
        final FakeScheduler scheduler = new FakeScheduler();
        final FakeOwner owner = new FakeOwner();
        final List<FakeRecognizerHandle> handles = new ArrayList<>();
        final List<TapToTalk.RecognizerCallbacks> callbacks = new ArrayList<>();
        final List<TapToTalk.Snapshot> emitted = new ArrayList<>();

        boolean liveVoiceBusy;
        TapToTalk.MicPermission micPerm = TapToTalk.MicPermission.GRANTED;
        boolean canPromptMic = true;
        int permPrompts;
        boolean recognitionAvailable = true;
        boolean phoneLocked;
        int audioMode = TapToTalk.AUDIO_MODE_NORMAL;
        boolean otherRecorder;
        boolean grantAudioFocus = true;
        boolean hasFocus;
        boolean captureWatchActive;
        boolean lockWatchActive;
        boolean preflightSupport;
        boolean mixedEnabled = true;
        Voice.StartStatus nextStartStatus = Voice.StartStatus.STARTED;
        int startCalls;
        int supportProbes;
        int cancelledProbes;
        boolean syncSupport = true;
        TapToTalk.LanguageSupport nextSupport = TapToTalk.LanguageSupport.READY;
        Runnable onFocusLost;
        Runnable onOtherRecorder;
        Runnable onLocked;
        TapToTalk.SupportCallback pendingSupportCb;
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
                    public boolean requestMicPermission(TapToTalk.SessionOwner o) {
                        if (!canPromptMic) return false;
                        permPrompts++;
                        return true;
                    }
                    @Override public boolean isRecognitionAvailable() { return recognitionAvailable; }
                    @Override public boolean isPhoneLocked() { return phoneLocked; }
                    @Override public int audioMode() { return audioMode; }
                    @Override public boolean hasOtherActiveRecorder() { return otherRecorder; }
                    @Override
                    public boolean requestAudioFocus(Runnable focusLost) {
                        if (!grantAudioFocus) return false;
                        hasFocus = true;
                        onFocusLost = focusLost;
                        return true;
                    }
                    @Override
                    public void abandonAudioFocus() {
                        hasFocus = false;
                        onFocusLost = null;
                    }
                    @Override
                    public void startCaptureWatch(Runnable cb) {
                        captureWatchActive = true;
                        onOtherRecorder = cb;
                    }
                    @Override
                    public void stopCaptureWatch() {
                        captureWatchActive = false;
                        onOtherRecorder = null;
                    }
                    @Override
                    public void startLockWatch(Runnable cb) {
                        lockWatchActive = true;
                        onLocked = cb;
                    }
                    @Override
                    public void stopLockWatch() {
                        lockWatchActive = false;
                        onLocked = null;
                    }
                    @Override
                    public Object checkSupport(String lang, TapToTalk.SupportCallback cb) {
                        supportProbes++;
                        if (syncSupport) {
                            cb.onResult(lang, nextSupport);
                            return null;
                        }
                        pendingSupportCb = cb;
                        pendingProbeToken = new Object();
                        return pendingProbeToken;
                    }
                    @Override
                    public void cancelSupport(Object handle) {
                        cancelledProbes++;
                        pendingProbeToken = null;
                        pendingSupportCb = null;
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
            assertFalse("capture watch must be stopped", captureWatchActive);
            assertFalse("lock watch must be stopped", lockWatchActive);
            assertTrue("owner stop listener must be removed", owner.listeners.isEmpty());
            if (!handles.isEmpty()) {
                assertTrue("recognizer must be destroyed", lastHandle().destroyed);
            }
        }
    }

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
        assertFalse(rig.hasFocus);
        assertTrue(rig.lastHandle().destroyed);
        assertEquals("play music", rig.lastSnap().words);
    }

    @Test
    public void phoneLockedReleasesMic() {
        TestRig rig = new TestRig();
        assertTrue(rig.controller.start(rig.owner));
        rig.lastCb().onPartial("remind me");

        rig.phoneLocked = true;
        rig.onLocked.run();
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
    public void audioFocusDeniedAndOtherRecorderStopCleanly() {
        // Focus denied at start.
        TestRig denied = new TestRig();
        denied.grantAudioFocus = false;
        assertFalse(denied.controller.start(denied.owner));
        assertEquals(0, denied.startCalls);
        assertEquals(TapToTalk.State.BUSY, denied.lastSnap().state);
        assertEquals(TapToTalk.StopReason.AUDIO_FOCUS_LOST, denied.lastSnap().stopReason);
        denied.assertMicFullyReleased();

        // Other recorder active at start.
        TestRig busyRec = new TestRig();
        busyRec.otherRecorder = true;
        assertFalse(busyRec.controller.start(busyRec.owner));
        assertEquals(0, busyRec.startCalls);
        assertEquals(TapToTalk.State.BUSY, busyRec.lastSnap().state);
        assertEquals(TapToTalk.StopReason.OTHER_APP_RECORDING, busyRec.lastSnap().stopReason);
        busyRec.assertMicFullyReleased();

        // Other recorder takes mic mid-session.
        TestRig stolen = new TestRig();
        assertTrue(stolen.controller.start(stolen.owner));
        stolen.lastCb().onReady();
        stolen.lastCb().onPartial("hello there");
        stolen.onOtherRecorder.run();
        stolen.assertMicFullyReleased();
        assertEquals(TapToTalk.State.BUSY, stolen.lastSnap().state);
        assertEquals(TapToTalk.StopReason.OTHER_APP_RECORDING, stolen.lastSnap().stopReason);
        assertEquals("hello there", stolen.lastSnap().words);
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

        // Active service exceeds MAX_SESSION_MS -> destroyed, words kept.
        TestRig longRun = new TestRig();
        assertTrue(longRun.controller.start(longRun.owner));
        longRun.lastCb().onReady();
        longRun.lastCb().onPartial("still speaking");
        longRun.scheduler.advanceBy(TapToTalk.MAX_SESSION_MS);
        longRun.assertMicFullyReleased();
        assertEquals(TapToTalk.State.READY, longRun.lastSnap().state);
        assertEquals(TapToTalk.StopReason.MAX_DURATION, longRun.lastSnap().stopReason);
        assertEquals("still speaking", longRun.lastSnap().words);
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

        // Late callback after Stop must be ignored.
        rig.lastCb().onFinal("stale words");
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

        // User grants while screen is still active -> listening starts without a second tap.
        rig.micPerm = TapToTalk.MicPermission.GRANTED;
        rig.controller.onMicPermissionResult(true);
        assertEquals(1, rig.startCalls);
        assertTrue(rig.controller.isListening());
        rig.owner.leave();
        rig.assertMicFullyReleased();

        // User grants after leaving screen -> must NOT start listening.
        TestRig left = new TestRig();
        left.micPerm = TapToTalk.MicPermission.CAN_ASK;
        left.controller.tap(left.owner);
        left.micPerm = TapToTalk.MicPermission.GRANTED;
        left.owner.leave();
        left.controller.onMicPermissionResult(true);
        assertEquals(0, left.startCalls);
    }

    @Test
    public void languagePreflightCachesReadyMapsMissingAndTimesOutSafely() {
        TestRig rig = new TestRig();
        rig.preflightSupport = true;
        rig.nextSupport = TapToTalk.LanguageSupport.READY;
        assertTrue(rig.controller.start(rig.owner));
        assertEquals(1, rig.supportProbes);
        rig.lastCb().onFinal("done");
        assertEquals(1, rig.supportProbes);

        // Second tap hits cache -> no new probe.
        assertTrue(rig.controller.start(rig.owner));
        assertEquals(1, rig.supportProbes);
        rig.controller.cancel(TapToTalk.StopReason.USER_TAP);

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
        timeout.scheduler.advanceBy(TapToTalk.SUPPORT_PROBE_TIMEOUT_MS);
        assertEquals(1, timeout.cancelledProbes);
        assertTrue(timeout.controller.isListening());
        assertTrue(timeout.lastSnap().supportUnknown);
        timeout.owner.leave();
        timeout.assertMicFullyReleased();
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
        assertEquals(TapToTalk.LANG_HI_IN,
                TapToTalk.initialLanguageTag("hi-IN", "hi-IN", "en", "US"));
        assertEquals(TapToTalk.LANG_EN_IN,
                TapToTalk.initialLanguageTag("hi-IN,ta-IN", "hi-IN", "en", "IN"));
        assertEquals(TapToTalk.LANG_TA_IN,
                TapToTalk.initialLanguageTag("fr-FR,de-DE", "fr-FR", "ta", "IN"));

        int myUid = 10100;
        int recUid = 10200;
        int otherUid = 10300;
        assertFalse(TapToTalk.shouldStopForRecordings(
                Collections.singletonList(new TapToTalk.RecordingInfo(recUid, false)), myUid, recUid));
        assertTrue(TapToTalk.shouldStopForRecordings(
                Collections.singletonList(new TapToTalk.RecordingInfo(myUid, true)), myUid, recUid));
        assertTrue(TapToTalk.shouldStopForRecordings(
                Collections.singletonList(new TapToTalk.RecordingInfo(otherUid, false)), myUid, recUid));
    }
}
