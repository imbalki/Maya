package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

/** Live voice with the phone's own voice: whose turn it is (LiveTurns), and the parts of a long reply (Voice). */
public class LiveTurnsTest {
    private static final long GAP = LiveTurns.ECHO_GAP_MS;
    private final LiveTurns t = new LiveTurns();

    /** Nothing heard yet, no card. */
    private LiveTurns.Do next(long now, boolean mic, boolean speaking, boolean working) {
        return t.next(now, mic, speaking, false, 0, 0, working, false, false);
    }

    private LiveTurns.Do card(long now, boolean mic, boolean speaking, boolean isNew) {
        return t.next(now, mic, speaking, false, 0, 0, true, isNew, !isNew);
    }

    @Test
    public void aWholeTurnSpeaksThenListensAgain() {
        assertEquals(LiveTurns.Do.LISTEN, next(0, false, false, false));
        assertEquals(LiveTurns.Do.LISTEN, next(GAP, false, false, false));
        assertEquals(LiveTurns.Do.NOTHING, next(GAP + 250, true, false, false));
        t.heard();
        assertEquals("the agent works: the microphone stays closed", LiveTurns.Do.NOTHING, next(5000, false, false, true));
        t.say("The answer");
        assertEquals(LiveTurns.Do.SPEAK, next(6000, false, false, true));
        assertEquals("The answer", t.take());
        assertEquals(LiveTurns.Do.NOTHING, next(6250, false, true, false));
        assertEquals(LiveTurns.Do.NOTHING, next(9000, false, false, false));
        assertEquals(LiveTurns.Do.LISTEN, next(9000 + GAP, false, false, false));
    }

    @Test
    public void neverListensWhileSpeakingNorJustAfter() {
        for (long now = 0; now < 60_000; now += 250) {
            assertEquals(LiveTurns.Do.NOTHING, next(now, false, true, false));
            assertEquals("an open microphone closes", LiveTurns.Do.STOP_LISTENING, next(now, true, true, false));
        }
        assertEquals(LiveTurns.Do.NOTHING, next(60_000, false, false, false));
        assertEquals("a dip between two words isn't the end", LiveTurns.Do.NOTHING, next(60_250, false, true, false));
        assertEquals(LiveTurns.Do.NOTHING, next(60_000 + GAP, false, false, false));
        assertEquals(LiveTurns.Do.LISTEN, next(60_000 + 2 * GAP, false, false, false));
        // not even for a tap or a card
        t.tap(false, true, false);
        assertEquals(LiveTurns.Do.NOTHING, card(70_000, false, true, false));
    }

    @Test
    public void aReplyClosesTheMicrophoneFirstButNeverOverThePersonsWords() {
        t.say("News");
        assertEquals(LiveTurns.Do.NOTHING, t.next(1000, true, false, true, 100, 0, true, false, false));
        assertEquals(LiveTurns.Do.STOP_LISTENING, next(1000, true, false, true));
        assertEquals(LiveTurns.Do.SPEAK, next(1250, false, false, true));
    }

    @Test
    public void aTapInterruptsTheVoice() {
        t.say("one");
        t.say("two");
        t.take();
        assertEquals(LiveTurns.Do.STOP_SPEAKING, t.tap(false, true, false));
        assertNull("what was still to be read is dropped", t.take());
        assertEquals(LiveTurns.Do.NOTHING, next(1000, false, false, true));
        assertEquals("the person's turn, though the agent works", LiveTurns.Do.LISTEN, next(1000 + GAP, false, false, true));
    }

    @Test
    public void answeringCardOrEndingStopsSpeechAndDropsQueuedLines() throws Exception {
        t.say("reading the card");
        t.say("still queued");
        assertEquals("reading the card", t.take());
        t.dropQueued();
        assertNull("answered card: queued speech is dropped", t.take());

        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue("change and free-answer paths delegate to the method that stops speech",
                bubble.contains("return submitChange(card, change, change, origin, false);")
                        && bubble.contains("return submitChange(card, words, words, origin, false);"));
        for (String method : new String[]{"private void startChange()", "private boolean submitChange(",
                "private boolean answerOption(", "CardAnswer.Origin origin, Runnable onClose)"}) {
            int at = bubble.indexOf(method);
            assertTrue("missing " + method, at >= 0);
            int bodyEnd = bubble.indexOf("\n    }", at);
            assertTrue("card answer method must stop speech: " + method,
                    bubble.substring(at, bodyEnd).contains("CodexLive.stopSpeech()"));
        }
        String chat = TestFiles.read("src/main/java/app/maya/ChatActivity.java");
        int at = chat.indexOf("private void askChange(LinearLayout card, LinearLayout btns, boolean answering");
        assertTrue(at >= 0);
        assertTrue("typing my own answer stops speech at once",
                chat.substring(at, chat.indexOf("\n    }", at)).contains("CodexLive.stopSpeech()"));
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        at = hub.indexOf("void stop(Sessions.Session ses) {");
        assertTrue("sending is the person acting", at >= 0 && hub.contains("CodexLive.stopSpeech(); // the person sent"));
        String codex = TestFiles.read("src/main/java/app/maya/CodexLive.java");
        at = codex.indexOf("private static void finish(String why, String reason) {");
        assertTrue(at >= 0 && codex.substring(at, at + 500).contains("Voice.stopSpeaking()"));
        assertTrue(codex.contains("static void stopSpeech()"));
        assertTrue(codex.contains("function hush("));
        String talk = TestFiles.read("src/main/java/app/maya/LiveTalk.java");
        at = talk.indexOf("static void hush() {");
        assertTrue(at >= 0 && talk.substring(at, at + 150).contains("stopVoice()")
                && talk.substring(at, at + 150).contains("turns.dropQueued()"));
    }

    @Test
    public void aTapWhileTheAgentWorksListensOnce() {
        next(0, false, false, true);
        assertEquals(LiveTurns.Do.NOTHING, next(5000, false, false, true));
        assertEquals(LiveTurns.Do.NOTHING, t.tap(false, false, false));
        assertEquals(LiveTurns.Do.LISTEN, next(5250, false, false, true));
        t.nothingHeard(TapToTalk.ERR_NO_MATCH, 5000, 10_000, false);
        assertEquals(LiveTurns.Do.NOTHING, next(20_000, false, false, true));
    }

    @Test
    public void aTapWhileTalkingSendsTheWords() {
        assertEquals(LiveTurns.Do.FINISH, t.tap(true, false, true));
        assertEquals("nothing said yet: it goes on listening", LiveTurns.Do.NOTHING, t.tap(true, false, false));
    }

    @Test
    public void aPauseInTheWordsEndsTheTurnEvenInNoise() {
        assertEquals(LiveTurns.Do.NOTHING, t.next(9000, true, false, true, LiveTurns.PAUSE_MS - 1, 0, false, false, false));
        assertEquals(LiveTurns.Do.FINISH, t.next(9000, true, false, true, LiveTurns.PAUSE_MS, 0, false, false, false));
        assertEquals("the pause chosen in Settings", LiveTurns.Do.FINISH, t.next(9000, true, false, true, 1000, 1000, false, false, false));
    }

    @Test
    public void aCardIsReadOutAndNeverListenedFor() {
        t.say("I'll send this now");
        assertEquals("what was said before the card comes first", LiveTurns.Do.SPEAK, card(0, false, false, true));
        t.take();
        assertEquals(LiveTurns.Do.READ_CARD, card(250, false, false, true));
        assertEquals(LiveTurns.Do.NOTHING, card(500, false, true, false));
        for (long now = 750; now < 120_000; now += 250) {
            assertEquals("it takes a tap", LiveTurns.Do.NOTHING, card(now, false, false, false));
        }
        assertEquals("answered: the agent works on", LiveTurns.Do.NOTHING, next(120_000, false, false, true));
        assertEquals("then it's the person's turn", LiveTurns.Do.LISTEN, next(121_000, false, false, false));
    }

    @Test
    public void notEvenATapOnTheBarListensWhileACardWaits() {
        card(0, false, false, false);
        t.tap(false, false, false);
        assertEquals(LiveTurns.Do.NOTHING, card(5000, false, false, false));
        assertEquals("nor is that tap kept for later", LiveTurns.Do.NOTHING, next(10_000, false, false, true));
    }

    @Test
    public void aCardClosesTheMicrophoneAlsoOverWords() {
        assertEquals(LiveTurns.Do.STOP_LISTENING, card(0, true, false, true));
        assertEquals(LiveTurns.Do.STOP_LISTENING, card(0, true, false, false));
        assertEquals(LiveTurns.Do.STOP_LISTENING, t.next(0, true, false, true, 100, 0, true, true, false));
        assertEquals(LiveTurns.Do.STOP_LISTENING, t.next(0, true, false, true, 9000, 0, true, false, true));
    }

    @Test
    public void wordsShownThenAnEmptyResultStand() {
        assertEquals("yes", LiveTurns.words(" yes ", "yes but"));
        assertEquals("open the clock", LiveTurns.words("", "open the clock "));
        assertEquals("", LiveTurns.words(null, null));
    }

    @Test
    public void aVoiceThatNeverStartsOrNeverEndsIsLate() {
        t.voiceAsked(1000, 100);
        assertFalse(t.voiceLate(1000 + LiveTurns.VOICE_START_MS));
        assertTrue(t.voiceLate(1001 + LiveTurns.VOICE_START_MS));
        t.voiceStarted(5000);
        t.voiceStarted(9000); // (its next part: the time runs from the first)
        long limit = LiveTurns.VOICE_BASE_MS + 100 * LiveTurns.VOICE_LETTER_MS;
        assertFalse(t.voiceLate(5000 + limit));
        assertTrue(t.voiceLate(5001 + limit));
        t.voiceAsked(100_000, 10);
        assertFalse("each reading has its own time", t.voiceLate(100_000));
    }

    @Test
    public void aFailedVoiceIsSaidOnceThenEndsTheTalk() {
        assertEquals(LiveTurns.Voice.NOT_READ, t.voiceEnded(false));
        assertEquals(LiveTurns.Voice.DONE, t.voiceEnded(true));
        assertEquals("one that worked in between counts", LiveTurns.Voice.NOT_READ, t.voiceEnded(false));
        assertEquals(LiveTurns.Voice.GIVE_UP, t.voiceEnded(false));
    }

    @Test
    public void listeningHasALimitAtEveryStep() {
        long ready = TapToTalk.SILENT_SERVICE_WATCHDOG_MS, end = TapToTalk.FINISHING_TIMEOUT_MS;
        assertEquals(LiveTurns.Mic.GO_ON, LiveTurns.mic(1000 + ready, 1000, 0, 0));
        assertEquals(LiveTurns.Mic.DEAD, LiveTurns.mic(1001 + ready, 1000, 0, 0));
        assertEquals(LiveTurns.Mic.GO_ON, LiveTurns.mic(1999 + LiveTurns.LISTEN_MAX_MS, 1000, 2000, 0));
        assertEquals(LiveTurns.Mic.FINISH, LiveTurns.mic(2000 + LiveTurns.LISTEN_MAX_MS, 1000, 2000, 0));
        assertEquals(LiveTurns.Mic.GO_ON, LiveTurns.mic(70_000, 1000, 2000, 70_000));
        assertEquals(LiveTurns.Mic.OVER, LiveTurns.mic(70_000 + end, 1000, 2000, 70_000));
        assertEquals("also when it never said it was ready", LiveTurns.Mic.OVER, LiveTurns.mic(70_000 + end, 1000, 0, 70_000));
    }

    @Test
    public void pausedLockedOrOnACallItDoesNotRun() {
        assertEquals(LiveTurns.Block.NONE, LiveTurns.block(false, false, 0, false));
        assertEquals(LiveTurns.Block.PAUSED, LiveTurns.block(true, false, 0, false));
        assertEquals(LiveTurns.Block.SCREEN, LiveTurns.block(false, true, 0, true));
        for (int mode = 1; mode <= 4; mode++) {
            assertEquals(LiveTurns.Block.CALL, LiveTurns.block(false, false, mode, false));
            assertEquals("ChatGPT's own call is mode 3", mode == 3 ? LiveTurns.Block.NONE : LiveTurns.Block.CALL,
                    LiveTurns.block(false, false, mode, true));
        }
    }

    @Test
    public void onlyTheTaskOpeningAnAppKeepsTheTalkWaiting() {
        assertTrue(LiveTurns.taskLeft(true, 500));
        assertFalse("the person left long after", LiveTurns.taskLeft(true, LiveTurns.TASK_OPENED_MS + 1));
        assertFalse("no task runs", LiveTurns.taskLeft(false, 500));
    }

    @Test
    public void whileTheChatIsAwayOnlyTheLatestIsKept() {
        t.say("one");
        t.sayLater("two");
        t.sayLater("three");
        assertEquals("three", t.take());
        assertNull(t.take());
    }

    @Test
    public void itListensOnlyWhileTheChatIsResumedAndHasTheFocus() {
        assertTrue(LiveTurns.inFront(true, true));
        assertFalse("something lies over the chat, or the other half of the screen is used", LiveTurns.inFront(true, false));
        assertFalse(LiveTurns.inFront(false, true));
        assertFalse(LiveTurns.inFront(false, false));
    }

    /** The live notification names the agent, never the chat. */
    @Test
    public void theNotificationDoesNotNameTheChat() throws Exception {
        java.io.File dir = new java.io.File("src/main/java/app/maya");
        if (!dir.isDirectory()) dir = new java.io.File("app/src/main/java/app/maya");
        String src = new String(java.nio.file.Files.readAllBytes(new java.io.File(dir, "CodexLive.java").toPath()), "UTF-8");
        int from = src.indexOf("private static void notifyLive()");
        int to = src.indexOf(".notify(NOTIFICATION_ID", from);
        assertTrue(from >= 0 && to > from);
        String code = src.substring(from, to);
        assertTrue(code.contains("live_notification_title"));
        assertFalse(code.contains("label()"));
        assertFalse(code.contains(".title"));
        assertFalse(code.contains(".messages"));
    }

    /** ~/.maya/live.log says what happens, never what anyone said, a card asks or a server answered. */
    @Test
    public void theLogHoldsNoWords() throws Exception {
        java.io.File dir = new java.io.File("src/main/java/app/maya");
        if (!dir.isDirectory()) dir = new java.io.File("app/src/main/java/app/maya");
        int seen = 0;
        for (String f : new String[]{"CodexLive.java", "LiveTalk.java"}) {
            String src = new String(java.nio.file.Files.readAllBytes(new java.io.File(dir, f).toPath()), "UTF-8");
            for (String line : src.split("\\r?\\n")) {
                if (!line.contains("log(\"") && !line.contains("log(on ?")) continue;
                seen++;
                String code = line.replaceAll("\"[^\"]*\"", "").replaceAll("//.*", "");
                assertFalse(f + ": " + line.trim(), code.matches(
                        ".*log\\(.*\\b(words|text|spoken|partial|msg|pick|line|ask|p|getMessage|message|detail)\\b.*"));
            }
            assertFalse(f, src.contains("j.turn.transcript"));
            assertFalse(f, src.contains("JSON.stringify(j"));
        }
        assertTrue(seen > 30);
    }

    @Test
    public void silenceGoesOnButFailuresGiveUp() {
        for (int i = 0; i < 50; i++) {
            assertEquals(LiveTurns.After.AGAIN, t.nothingHeard(TapToTalk.ERR_SPEECH_TIMEOUT, 5000, i * 6000L, false));
        }
        for (int i = 0; i < MicRules.FAILS; i++) {
            assertEquals(LiveTurns.After.AGAIN, t.nothingHeard(TapToTalk.ERR_RECOGNIZER_BUSY, 10, 0, false));
        }
        assertEquals(LiveTurns.After.GIVE_UP, t.nothingHeard(TapToTalk.ERR_RECOGNIZER_BUSY, 10, 0, false));
    }

    @Test
    public void missingThingsAreSaidAtOnce() {
        assertEquals(LiveTurns.After.FIX_MICROPHONE, t.nothingHeard(TapToTalk.ERR_INSUFFICIENT_PERMISSIONS, 10, 0, false));
        assertEquals(LiveTurns.After.FIX_LANGUAGE, t.nothingHeard(TapToTalk.ERR_LANGUAGE_NOT_SUPPORTED, 10, 0, false));
        assertEquals(LiveTurns.After.FIX_LANGUAGE, t.nothingHeard(TapToTalk.ERR_LANGUAGE_UNAVAILABLE, 10, 0, false));
        for (int i = 0; i < MicRules.FAILS; i++) {
            assertEquals("allowed, but refused just now: tried again", LiveTurns.After.AGAIN,
                    t.nothingHeard(TapToTalk.ERR_INSUFFICIENT_PERMISSIONS, 10, 0, true));
        }
        assertEquals(LiveTurns.After.MIC_UNAVAILABLE, t.nothingHeard(TapToTalk.ERR_INSUFFICIENT_PERMISSIONS, 10, 0, true));
        t.heard();
        for (int i = 0; i < MicRules.FAILS; i++) t.nothingHeard(TapToTalk.ERR_NETWORK, 3000, 0, false);
        assertEquals(LiveTurns.After.NO_INTERNET, t.nothingHeard(TapToTalk.ERR_NETWORK, 3000, 0, false));
    }

    @Test
    public void afterAnErrorItWaitsBeforeTryingAgain() {
        next(0, false, false, false);
        t.nothingHeard(TapToTalk.ERR_RECOGNIZER_BUSY, 10, 5000, false);
        assertEquals(LiveTurns.Do.NOTHING, next(5500, false, false, false));
        assertEquals(LiveTurns.Do.LISTEN, next(6000, false, false, false));
    }

    @Test
    public void clearingAPausedTaskLetsItListenAgain() {
        t.paused(true);
        assertTrue(t.paused());
        t.paused(false);
        assertFalse(t.paused());
        assertEquals(LiveTurns.Do.LISTEN, next(0, false, false, false));
        assertEquals("it goes on listening", LiveTurns.Do.LISTEN, next(GAP, false, false, false));
    }

    @Test
    public void aChatGptCallWaitsForTheFocusOnlySoLong() {
        assertFalse(LiveTurns.focusLate(false, false, 30_000, 30_000));
        assertTrue(LiveTurns.focusLate(false, false, 30_001, 30_000));
        assertFalse("its page is open: that has its own limit", LiveTurns.focusLate(false, true, 60_000, 30_000));
        assertFalse("the phone's voice just waits", LiveTurns.focusLate(true, false, 60_000, 30_000));
    }

    @Test
    public void thePhonesVoiceIsTheDefaultAndChatGptNeedsCodex() {
        assertFalse(LiveTurns.chatGpt("phone", true));
        assertFalse(LiveTurns.chatGpt("chatgpt", false));
        assertTrue(LiveTurns.chatGpt("chatgpt", true));
    }

    @Test
    public void aLongReplyIsReadInPartsWithNothingLost() {
        assertEquals(java.util.Collections.singletonList("Short."), Voice.pieces(" Short. ", 100));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 400; i++) b.append("Sentence number ").append(i).append(". ");
        List<String> parts = Voice.pieces(b.toString(), 300);
        assertTrue(parts.size() > 1);
        for (String p : parts) {
            assertTrue(p.length() <= 300);
            assertTrue("cut after a sentence: " + p, p.endsWith("."));
        }
        assertEquals(b.toString().trim(), String.join(" ", parts));
        StringBuilder x = new StringBuilder(); // no space anywhere
        for (int i = 0; i < 250; i++) x.append('x');
        assertEquals(x.toString(), String.join("", Voice.pieces(x.toString(), 100)));
    }

    @Test
    public void hindiAndTamilAreKnownByTheirLetters() {
        assertEquals("hi", Voice.languageOfScript("घड़ी खोल दी है"));
        assertEquals("ta", Voice.languageOfScript("கடிகாரம் திறந்தது"));
        assertNull(Voice.languageOfScript("The clock is open"));
    }
}
