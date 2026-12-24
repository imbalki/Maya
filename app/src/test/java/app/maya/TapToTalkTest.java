package app.maya;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Plain-Java tests for E4 tap-to-talk rules, state machine, language choice and error mapping. */
public class TapToTalkTest {

    // ------------------------------------------------------------------ state machine

    @Test
    public void happyPathTapSpeakFinishNeverAutoSends() {
        TapToTalk.Machine m = new TapToTalk.Machine();
        assertEquals(TapToTalk.State.READY, m.state());
        assertEquals(TapToTalk.TapCommand.START, m.tap(1000));

        long id = m.beginSession(TapToTalk.LANG_EN_IN, 1000);
        assertEquals(TapToTalk.State.LISTENING, m.state());
        assertTrue(m.onReady(id));

        assertTrue(m.onPartial(id, "  set an alarm  "));
        assertEquals(TapToTalk.State.HEARD, m.state());
        assertEquals("set an alarm", m.words());

        assertEquals(TapToTalk.TapCommand.STOP, m.tap(2000));
        assertTrue(m.requestFinish(id));
        assertEquals(TapToTalk.State.WORKING, m.state());

        assertTrue(m.onFinal(id, "set an alarm for seven"));
        TapToTalk.Snapshot snap = m.snapshot("ready");
        assertEquals(TapToTalk.State.READY, snap.state);
        assertEquals(TapToTalk.Action.START, snap.action);
        assertEquals("set an alarm for seven", snap.words);
        assertFalse("tap-to-talk must never auto-send", snap.autoSend);
    }

    @Test
    public void lateResultsAndErrorsAfterStopAreIgnored() {
        TapToTalk.Machine m = new TapToTalk.Machine();
        long id = m.beginSession(TapToTalk.LANG_HI_IN, 1000);
        assertTrue(m.onPartial(id, "alarm lagao"));

        // User leaves the screen / cancels immediately.
        assertTrue(m.cancelNow(TapToTalk.StopReason.SCREEN_LEFT));
        assertEquals(TapToTalk.State.READY, m.state());
        assertEquals("alarm lagao", m.words());

        // Late callbacks from the stopped session must all be dropped.
        assertFalse(m.onReady(id));
        assertFalse(m.onPartial(id, "stale partial"));
        assertFalse(m.onEndOfSpeech(id));
        assertFalse(m.requestFinish(id));
        assertFalse(m.onFinishTimeout(id));
        assertFalse(m.onFinal(id, "stale final"));
        assertFalse(m.onError(id, TapToTalk.ERR_NETWORK));
        assertEquals(TapToTalk.State.READY, m.state());
        assertEquals("alarm lagao", m.words());
    }

    @Test
    public void staleSessionCallbacksDoNotAffectNewSession() {
        TapToTalk.Machine m = new TapToTalk.Machine();
        long oldId = m.beginSession(TapToTalk.LANG_EN_IN, 1000);
        assertTrue(m.onPartial(oldId, "old"));

        long newId = m.beginSession(TapToTalk.LANG_TA_IN, 2000);
        assertFalse(m.onPartial(oldId, "stale"));
        assertFalse(m.onFinal(oldId, "stale final"));
        assertFalse(m.onError(oldId, TapToTalk.ERR_RECOGNIZER_BUSY));

        assertEquals(TapToTalk.State.LISTENING, m.state());
        assertEquals(TapToTalk.LANG_TA_IN, m.language());
        assertEquals("", m.words());
        assertTrue(m.onPartial(newId, "fresh"));
        assertEquals("fresh", m.words());
    }

    @Test
    public void twoQuickTapsDoNotImmediatelyStopListening() {
        TapToTalk.Machine m = new TapToTalk.Machine();
        assertEquals(TapToTalk.TapCommand.START, m.tap(1000));
        long id = m.beginSession(TapToTalk.LANG_EN_IN, 1000);

        // Second tap inside DOUBLE_TAP_MS is ignored.
        assertEquals(TapToTalk.TapCommand.IGNORE_DOUBLE_TAP, m.tap(1100));
        assertEquals(TapToTalk.TapCommand.IGNORE_DOUBLE_TAP, m.tap(1349));
        assertEquals(TapToTalk.State.LISTENING, m.state());

        // Tap at or after DOUBLE_TAP_MS stops cleanly.
        assertEquals(TapToTalk.TapCommand.STOP, m.tap(1000 + TapToTalk.DOUBLE_TAP_MS));
        assertTrue(m.requestFinish(id));
        assertEquals(TapToTalk.State.WORKING, m.state());
        // Second tap while WORKING cancels immediately and keeps words heard so far (Finding 7).
        assertEquals(TapToTalk.TapCommand.CANCEL, m.tap(2000));
    }

    @Test
    public void finishTimeoutSettlesWorkingStateCleanly() {
        // With heard words -> READY keeping words.
        TapToTalk.Machine m1 = new TapToTalk.Machine();
        long id1 = m1.beginSession(TapToTalk.LANG_EN_IN, 1000);
        m1.onPartial(id1, "open maps");
        m1.requestFinish(id1);
        assertTrue(m1.onFinishTimeout(id1));
        assertEquals(TapToTalk.State.READY, m1.state());
        assertEquals("open maps", m1.words());
        assertFalse(m1.onFinal(id1, "too late"));

        // Without words -> NOTHING_HEARD.
        TapToTalk.Machine m2 = new TapToTalk.Machine();
        long id2 = m2.beginSession(TapToTalk.LANG_EN_IN, 1000);
        m2.requestFinish(id2);
        assertTrue(m2.onFinishTimeout(id2));
        assertEquals(TapToTalk.State.NOTHING_HEARD, m2.state());
        assertEquals("", m2.words());
    }

    @Test
    public void silenceKeepsPartialWordsAndShowsNothingHeardWhenEmpty() {
        TapToTalk.Machine withWords = new TapToTalk.Machine();
        long id1 = withWords.beginSession(TapToTalk.LANG_HI_IN, 1000);
        withWords.onPartial(id1, "weather batao");
        assertTrue(withWords.onError(id1, TapToTalk.ERR_NO_MATCH));
        assertEquals(TapToTalk.State.READY, withWords.state());
        assertEquals("weather batao", withWords.words());

        TapToTalk.Machine empty = new TapToTalk.Machine();
        long id2 = empty.beginSession(TapToTalk.LANG_HI_IN, 1000);
        assertTrue(empty.onError(id2, TapToTalk.ERR_SPEECH_TIMEOUT));
        assertEquals(TapToTalk.State.NOTHING_HEARD, empty.state());
        assertEquals(TapToTalk.Action.RETRY, empty.snapshot("").action);
    }

    @Test
    public void callAndAudioFocusLossStopToBusyAndKeepWords() {
        TapToTalk.Machine m = new TapToTalk.Machine();
        long id = m.beginSession(TapToTalk.LANG_EN_IN, 1000);
        m.onPartial(id, "call home");

        m.cancelNow(TapToTalk.StopReason.CALL);
        TapToTalk.Snapshot s = m.snapshot("stopped");
        assertEquals(TapToTalk.State.BUSY, s.state);
        assertEquals(TapToTalk.StopReason.CALL, s.stopReason);
        assertEquals("call home", s.words);
        assertFalse(m.onFinal(id, "late after call"));

        m.cancelNow(TapToTalk.StopReason.AUDIO_FOCUS_LOST);
        assertEquals(TapToTalk.State.BUSY, m.state());
        assertEquals(TapToTalk.StopReason.AUDIO_FOCUS_LOST, m.snapshot("").stopReason);
    }

    @Test
    public void everyStateHasADefaultActionAndIsReachable() {
        TapToTalk.Machine m = new TapToTalk.Machine();
        for (TapToTalk.State st : TapToTalk.State.values()) {
            TapToTalk.Action action = TapToTalk.defaultAction(st);
            m.setPrecheckState(st, action, null);
            TapToTalk.Snapshot snap = m.snapshot("msg");
            assertEquals(st, snap.state);
            assertEquals(action, snap.action);
            assertFalse(snap.autoSend);
        }
    }

    @Test
    public void clientErrorAfterStopRequestedReturnsReadyNotError() {
        TapToTalk.Machine m = new TapToTalk.Machine();
        long id = m.beginSession(TapToTalk.LANG_EN_IN, 1000);
        m.onPartial(id, "hello");
        m.requestFinish(id);
        assertTrue(m.onError(id, TapToTalk.ERR_CLIENT));
        assertEquals(TapToTalk.State.READY, m.state());
        assertEquals("hello", m.words());
    }

    // ------------------------------------------------------------------ error mapping

    @Test
    public void mapsKnownAndUnknownErrorCodesHonestly() {
        assertEquals(TapToTalk.State.NO_INTERNET, TapToTalk.mapError(TapToTalk.ERR_NETWORK).state);
        assertEquals(TapToTalk.State.NO_INTERNET, TapToTalk.mapError(TapToTalk.ERR_NETWORK_TIMEOUT).state);
        assertEquals(TapToTalk.State.NOTHING_HEARD, TapToTalk.mapError(TapToTalk.ERR_NO_MATCH).state);
        assertEquals(TapToTalk.State.NOTHING_HEARD, TapToTalk.mapError(TapToTalk.ERR_SPEECH_TIMEOUT).state);
        assertEquals(TapToTalk.State.BUSY, TapToTalk.mapError(TapToTalk.ERR_RECOGNIZER_BUSY).state);
        assertEquals(TapToTalk.State.BUSY, TapToTalk.mapError(TapToTalk.ERR_TOO_MANY_REQUESTS).state);

        TapToTalk.ErrorOutcome perm = TapToTalk.mapError(TapToTalk.ERR_INSUFFICIENT_PERMISSIONS);
        assertEquals(TapToTalk.State.MIC_DENIED, perm.state);
        assertEquals(TapToTalk.Action.ASK_MIC, perm.action);

        TapToTalk.ErrorOutcome lang1 = TapToTalk.mapError(TapToTalk.ERR_LANGUAGE_NOT_SUPPORTED);
        assertEquals(TapToTalk.State.LANGUAGE_MISSING, lang1.state);
        assertEquals(TapToTalk.Action.OPEN_LANGUAGE_SETTINGS, lang1.action);

        TapToTalk.ErrorOutcome lang2 = TapToTalk.mapError(TapToTalk.ERR_LANGUAGE_UNAVAILABLE);
        assertEquals(TapToTalk.State.LANGUAGE_MISSING, lang2.state);
        assertEquals(TapToTalk.Action.OPEN_LANGUAGE_SETTINGS, lang2.action);

        assertEquals(TapToTalk.State.ERROR, TapToTalk.mapError(TapToTalk.ERR_AUDIO).state);
        assertEquals(TapToTalk.State.ERROR, TapToTalk.mapError(TapToTalk.ERR_SERVER).state);
        assertEquals(TapToTalk.State.ERROR, TapToTalk.mapError(TapToTalk.ERR_SERVER_DISCONNECTED).state);
        assertEquals(TapToTalk.State.ERROR, TapToTalk.mapError(TapToTalk.ERR_CANNOT_CHECK_SUPPORT).state);
        assertEquals(TapToTalk.State.ERROR, TapToTalk.mapError(TapToTalk.ERR_CANNOT_LISTEN_TO_DOWNLOAD_EVENTS).state);
        assertEquals(TapToTalk.State.ERROR, TapToTalk.mapError(TapToTalk.ERR_CLIENT).state);

        // Unknown error codes never masquerade as silence or success.
        for (int unknown : new int[]{-1, 0, 42, 999}) {
            TapToTalk.ErrorOutcome out = TapToTalk.mapError(unknown);
            assertEquals(TapToTalk.State.ERROR, out.state);
            assertEquals(TapToTalk.Action.RETRY, out.action);
            assertEquals(unknown, out.errorCode);
        }
    }

    // ------------------------------------------------------------------ languages & mixed speech

    @Test
    public void defaultLanguageFollowsPhoneLocaleForIndiaLanguages() {
        assertEquals(TapToTalk.LANG_HI_IN, TapToTalk.defaultLanguageTag("hi", "IN"));
        assertEquals(TapToTalk.LANG_HI_IN, TapToTalk.defaultLanguageTag("HI", ""));
        assertEquals(TapToTalk.LANG_TA_IN, TapToTalk.defaultLanguageTag("ta", "IN"));
        assertEquals(TapToTalk.LANG_TA_IN, TapToTalk.defaultLanguageTag("ta", "SG"));
        assertEquals(TapToTalk.LANG_EN_IN, TapToTalk.defaultLanguageTag("en", "IN"));
        assertEquals(TapToTalk.LANG_EN_IN, TapToTalk.defaultLanguageTag("en", "US"));
        assertEquals(TapToTalk.LANG_EN_IN, TapToTalk.defaultLanguageTag("fr", "FR"));
        assertEquals(TapToTalk.LANG_EN_IN, TapToTalk.defaultLanguageTag(null, null));
    }

    @Test
    public void mixedSpeechLanguagesAndSdkLevels() {
        assertEquals(Arrays.asList("hi-IN", "en-IN"), TapToTalk.mixedLanguages("hi-IN", true));
        assertEquals(Arrays.asList("ta-IN", "en-IN"), TapToTalk.mixedLanguages("ta-IN", true));
        assertEquals(Collections.singletonList("en-IN"), TapToTalk.mixedLanguages("en-IN", true));
        assertEquals(Collections.singletonList("hi-IN"), TapToTalk.mixedLanguages("hi-IN", false));
        assertEquals(Collections.singletonList("ta-IN"), TapToTalk.mixedLanguages("ta-IN", false));

        // Per Android docs, both detection and switching extras were added in API 34 (Finding 5).
        assertEquals(TapToTalk.MixedSpeechLevel.NONE, TapToTalk.mixedSpeechLevel(32));
        assertEquals(TapToTalk.MixedSpeechLevel.NONE, TapToTalk.mixedSpeechLevel(33));
        assertEquals(TapToTalk.MixedSpeechLevel.SWITCH, TapToTalk.mixedSpeechLevel(34));
        assertEquals(TapToTalk.MixedSpeechLevel.SWITCH, TapToTalk.mixedSpeechLevel(36));
    }

    @Test
    public void classifiesLanguageSupportWithoutSilentRegionMismatch() {
        assertEquals(TapToTalk.LanguageSupport.UNKNOWN,
                TapToTalk.classifyLanguageSupport("hi-IN", false, null, null, null, null));

        assertEquals(TapToTalk.LanguageSupport.READY,
                TapToTalk.classifyLanguageSupport("hi-IN", true,
                        Collections.<String>emptyList(),
                        Collections.singletonList("hi-IN"),
                        Collections.<String>emptyList(),
                        Collections.<String>emptyList()));

        assertEquals(TapToTalk.LanguageSupport.READY,
                TapToTalk.classifyLanguageSupport("ta-IN", true,
                        Collections.singletonList("ta_IN"),
                        Collections.<String>emptyList(),
                        Collections.<String>emptyList(),
                        Collections.<String>emptyList()));

        assertEquals(TapToTalk.LanguageSupport.DOWNLOADING,
                TapToTalk.classifyLanguageSupport("ta-IN", true,
                        Collections.<String>emptyList(),
                        Collections.<String>emptyList(),
                        Collections.<String>emptyList(),
                        Collections.singletonList("ta-IN")));

        assertEquals(TapToTalk.LanguageSupport.NOT_DOWNLOADED,
                TapToTalk.classifyLanguageSupport("hi-IN", true,
                        Collections.<String>emptyList(),
                        Collections.<String>emptyList(),
                        Collections.singletonList("hi"),
                        Collections.<String>emptyList()));

        // Only en-US present must not silently claim en-IN is ready.
        assertEquals(TapToTalk.LanguageSupport.MISSING,
                TapToTalk.classifyLanguageSupport("en-IN", true,
                        Collections.singletonList("en-US"),
                        Collections.<String>emptyList(),
                        Collections.<String>emptyList(),
                        Collections.<String>emptyList()));
    }

    @Test
    public void voiceLanguagesIncludeEnglishIndiaHindiAndTamil() {
        List<String> tags = new ArrayList<>();
        for (String[] pair : Voice.LANGUAGES) tags.add(pair[0]);
        assertTrue(tags.contains(TapToTalk.LANG_EN_IN));
        assertTrue(tags.contains(TapToTalk.LANG_HI_IN));
        assertTrue(tags.contains(TapToTalk.LANG_TA_IN));
    }

    // ------------------------------------------------------------------ permissions, calls, listeners

    @Test
    public void micPermissionCoversGrantedFirstAskOnceAndForever() {
        assertEquals(TapToTalk.MicPermission.GRANTED, TapToTalk.resolveMicPermission(true, false, false));
        assertEquals(TapToTalk.MicPermission.CAN_ASK, TapToTalk.resolveMicPermission(false, false, false));
        assertEquals(TapToTalk.MicPermission.DENIED_ONCE, TapToTalk.resolveMicPermission(false, true, true));
        assertEquals(TapToTalk.MicPermission.DENIED_FOREVER, TapToTalk.resolveMicPermission(false, true, false));
    }

    @Test
    public void detectsAllCallModesIncludingVoipAlreadyActive() {
        assertFalse(TapToTalk.isCallAudioMode(TapToTalk.AUDIO_MODE_NORMAL, false));
        assertTrue(TapToTalk.isCallAudioMode(TapToTalk.AUDIO_MODE_RINGTONE, false));
        assertTrue(TapToTalk.isCallAudioMode(TapToTalk.AUDIO_MODE_IN_CALL, false));
        assertTrue(TapToTalk.isCallAudioMode(TapToTalk.AUDIO_MODE_IN_COMMUNICATION, false));
        assertTrue(TapToTalk.isCallAudioMode(TapToTalk.AUDIO_MODE_IN_COMMUNICATION, true));
        assertTrue(TapToTalk.isCallAudioMode(TapToTalk.AUDIO_MODE_CALL_SCREENING));
    }

    @Test
    public void listenerRemovalPreventsLeaksAndHandlesRemovalDuringDispatch() {
        final int[] count = {0};
        final TapToTalk.Listener[] holder = new TapToTalk.Listener[1];
        holder[0] = snapshot -> {
            count[0]++;
            TapToTalk.removeListener(holder[0]);
        };
        TapToTalk.addListener(holder[0]);
        TapToTalk.addListener(holder[0]); // duplicate ignored
        TapToTalk.clear(null);
        TapToTalk.clear(null);
        assertEquals(1, count[0]);
        assertNull(TapToTalk.snapshot(null).fallbackFrom);
    }

    @Test
    public void fallbackNoticeIsPreservedInSnapshot() {
        TapToTalk.Machine m = new TapToTalk.Machine();
        m.setLanguage(TapToTalk.LANG_EN_IN);
        m.setFallbackNotice(TapToTalk.LANG_TA_IN);
        TapToTalk.Snapshot s = m.snapshot("Using English (India) because Tamil isn't ready");
        assertEquals(TapToTalk.LANG_TA_IN, s.fallbackFrom);
        assertEquals(TapToTalk.LANG_EN_IN, s.language);
    }
}
