package app.maya;

import android.content.Context;
import android.os.SystemClock;

/**
 * Live voice with the phone's own speech recogniser and text-to-speech: no account, any agent. {@link CodexLive} keeps
 * the call (its bar, notification, End, screen off, pause, what goes to the chat); this is only its
 * ears and mouth when the call doesn't use ChatGPT. {@link LiveTurns} says whose turn it is. Approval cards wait
 * for a tap. Question cards can be answered out loud. Main thread only.
 */
final class LiveTalk {
    /** What live voice lacks on this phone (LiveFixActivity explains it and offers the way to fix it). */
    static final String MICROPHONE = "microphone", RECOGNISER = "recogniser", VOICE = "voice", LANGUAGE = "language";

    /** Null: no call through the phone's voice. */
    private static LiveTurns turns;
    private static LiveRunner flow = new LiveRunner();
    private static Object run;
    /** Counts the recogniser's runs: an old one's callback changes nothing. */
    private static int runs;
    private static long runAt, readyAt, finishAt;
    private static long sentThrough;
    private static String spoken = "", line = "";
    /** This run asked Android for a segmented session (one long microphone open over pauses). */
    private static boolean segmentedRun;
    /** The segmented session failed or wasn't really supported: single runs for the rest of this call. */
    private static boolean segmentedFailed;
    private static boolean fedFailed, fedRun, pipeRun, finishingForPause;
    private static EndOfSpeech fallbackEars;
    private static String cutForCard;
    /** Session lifecycle rules (fresh recogniser after a delay, busy grace, segmented failures). */
    private static final LiveSession session = new LiveSession();
    private static android.os.Handler liveMain;
    private static Runnable openPending;
    private static int openToken;
    /** Words or a segment came in this run (for a quick empty segmented end). */
    private static boolean runHadInput;
    /** The card last read out. */
    private static String cardRead;
    /** The question this run of the recogniser listens for an answer to, or null. */
    private static String runCard;
    /** A card that was read out waits for the person's tap: unanswered, the call ends like any silence. */
    private static boolean asking;
    /** Something is being read aloud, until the voice says it has finished; counts them, so an old one changes nothing. */
    private static boolean voiceOn;
    private static int says;

    private LiveTalk() {
    }

    /** What is missing for live voice, or null. */
    static String missing(Context c) {
        if (!Voice.micAllowed(c)) return MICROPHONE;
        if (CodexLive.chatGpt(c)) return null; // (it hears and speaks itself)
        if (!Voice.liveFedSessionFor(c) && !android.speech.SpeechRecognizer.isRecognitionAvailable(c)) return RECOGNISER;
        return Voice.engines(c).isEmpty() ? VOICE : null;
    }

    /** The call begins (from CodexLive.start). False: it can't, and the microphone stays closed. */
    static boolean start(Context c) {
        if (c == null) return false;
        turns = new LiveTurns();
        run = null;
        cancelPendingOpen();
        flow.reset();
        session.reset();
        segmentedRun = segmentedFailed = fedFailed = fedRun = pipeRun = false;
        cutForCard = null;
        sentThrough = 0;
        runHadInput = false;
        spoken = line = "";
        cardRead = null;
        asking = voiceOn = false;
        Voice.screenHold(); // (the screen going off would end it)
        return true;
    }

    static boolean on() {
        return turns != null;
    }

    /** The call ended (from CodexLive.end): the microphone and the voice stop at once. */
    static void stop() {
        if (turns == null) return;
        turns = null;
        asking = false;
        cancelPendingOpen();
        session.reset();
        try {
            closeMic();
            flow.clearWords();
        } finally {
            stopVoice();
            Voice.screenHold();
        }
    }

    /** The chat isn't in front (CodexLive.hold): the microphone and the voice stop, and nothing goes on till it's back. */
    static void pause() {
        if (turns == null) return;
        closeMic();
        flow.clearWords();
        stopVoice();
        line = "";
        asking = false; // (a card still waiting is looked for again once the chat is back)
    }

    static void say(String text) {
        if (turns == null) return;
        if (CodexLive.held()) turns.sayLater(text);
        else turns.say(text);
    }

    /** The bar was tapped: the person's turn (over the voice, or while the agent works), or they have finished. */
    static void tap(Context c, Sessions.Session s, boolean awaiting) {
        if (turns == null) return;
        LiveTurns.Do d = turns.tap(run != null, voiceOn, flow.hasWords());
        if (d == LiveTurns.Do.STOP_SPEAKING) stopVoice();
        else if (d == LiveTurns.Do.FINISH) finishRun(true);
        tick(c, s, awaiting);
    }

    /**
     * The owner tapped "Say it again" on a question card: clear stale words and restart listening
     * by the same path as when the card can be answered.
     */
    static void listenAgainForCard(Context c, Sessions.Session s, boolean awaiting) {
        if (turns == null || c == null || s == null) return;
        flow.clearWords();
        line = "";
        if (!canListenAgain(c, s)) return;
        turns.retryNow();
        tick(c, s, awaiting);
    }

    static boolean speaking() {
        return turns != null && voiceOn;
    }

    static boolean asking() {
        return asking;
    }

    static boolean listening() {
        return run != null || Voice.liveRecording();
    }

    /** Words are held (or being heard now), so no progress line or agent answer may cut in. */
    static boolean holding() {
        return turns != null && (flow.hasWords() || flow.activeSpeech(SystemClock.elapsedRealtime()));
    }

    /** The waiting card of this chat, or null; not while the phone is locked (it waits for the unlock, as by hand). */
    static String card(Context c, Sessions.Session s) {
        MayaService svc = MayaService.get();
        Bubble b = svc == null ? null : svc.bubble();
        return b == null || b.pendingChat() != s || Triggers.locked(c) ? null : b.pendingCardId();
    }

    /** The waiting card is the agent's own question and was read out: what the person says answers it. */
    static boolean answerable(Context c, Sessions.Session s) {
        String card = card(c, s);
        MayaService svc = MayaService.get();
        Bubble b = svc == null ? null : svc.bubble();
        return card != null && card.equals(cardRead) && !CodexLive.taskPaused()
                && CodexLive.questionOptions(b) != null;
    }

    /** The person is saying something, or their words are held. */
    static boolean hears() {
        return holding();
    }

    /** Called by the recorder, including while there is no recogniser attached. */
    static void capturedSpeech(long at) {
        if (turns == null || at <= sentThrough || !canHear()) return;
        flow.onSpeech(at);
        CodexLive.heardSpeech(at);
    }

    private static boolean canHear() {
        return !voiceOn && !CodexLive.held() && !CodexLive.taskPaused() && cutForCard == null;
    }

    private static void updateSpeechFromRecorder() {
        long at = Voice.liveSpeechAt();
        if (at > sentThrough) flow.onSpeech(at);
    }

    /** The speaker button turned live voice off: silent at once, while listening goes on. */
    static void silence() {
        if (turns != null) stopVoice();
    }

    /** A card was answered or the task stopped: stop the voice now and drop what was queued after it. */
    static void hush() {
        if (turns == null) return;
        stopVoice();
        turns.dropQueued();
        line = "";
    }

    /** The task paused: close the microphone and drop half-heard words; say the paused line once. */
    static void pauseForTask() {
        if (turns == null) return;
        closeMic();
        flow.clearWords();
        line = "";
        turns.paused(true);
    }

    /** The run ended while the task waited: clear the pause, keeping any result still to be read, and listen again. */
    static void resumeAfterTask() {
        if (turns == null) return;
        closeMic();
        flow.clearWords();
        line = "";
        turns.paused(false);
    }

    /** A tap on the live bar or the bubble's resume wakes a paused task with a fresh turn. */
    static void resumeFromTap() {
        if (turns == null) return;
        closeMic();
        flow.clearWords();
        line = "";
        LiveTurns.Do d = turns.tap(false, voiceOn, false);
        if (d == LiveTurns.Do.STOP_SPEAKING) stopVoice();
    }

    /** A few times a second while the call lasts. */
    static void tick(Context c, Sessions.Session s, boolean awaiting) {
        if (turns == null || CodexLive.held() || CodexLive.endIfBlocked()) return;
        boolean pausedTask = CodexLive.taskPaused();
        if (pausedTask && listening()) {
            closeMic();
            flow.clearWords();
            CodexLive.hearing(""); // drop half-heard words: nothing said while paused is sent
        }
        long now = SystemClock.elapsedRealtime();
        updateSpeechFromRecorder();
        if (voiceOn && turns.voiceLate(now)) {
            CodexLive.log("the phone's voice didn't start or finish in time");
            says++; // (whatever it still reports is about a reading given up)
            voiceDone(c, false);
            return;
        }
        boolean working = !LiveTurns.listensWhilePaused(pausedTask);
        String card = card(c, s);
        boolean isNew = card != null && !card.equals(cardRead);
        asking = card != null && !isNew;
        boolean question = answerable(c, s);
        if (run != null && runCard != null && !runCard.equals(card)) { // answered by hand, or gone: half-heard words too
            closeMic();
            flow.clearWords();
            CodexLive.hearing("");
        }
        if (isNew && cutForCard == null && (run != null || Voice.liveAudioWaiting())) {
            cutForCard = card;
            Voice.stopLiveCapture();
            if (run != null) finishRun(false);
            else {
                cancelPendingOpen();
                listen(c, s);
            }
        }
        if (cutForCard != null && run == null) return;
        if (isNew && run == null) {
            if (flow.hasWords()) {
                CodexLive.keepDuringJob(flow.shown(), flow.activityAt());
                flow.clearWords();
                CodexLive.hearing("");
            }
            if (CodexLive.offerKeptAnswer(card)) return;
        }
        if (run != null) {
            switch (LiveTurns.mic(now, runAt, readyAt, finishAt)) {
                case DEAD:
                    abandonRun(now);
                    flow.onCancelled(now);
                    nothing(c, TapToTalk.ERR_CLIENT, now);
                    return;
                case OVER: { // the final words never came: hold or send what was heard so far by the same rule
                    abandonRun(now);
                    CodexLive.log("run ended: timeout");
                    finishWithFinal(c, s, "");
                    return;
                }
                case FINISH:
                    // A segmented session may stay open as long as it is healthy (the idle limit still ends a
                    // silent call). A single run at its limit is asked to stop; the next starts only from its
                    // final, error or cancelled callback, with the final-words timeout as backstop.
                    if (!segmentedRun && flow.mayRollOver(now)) {
                        CodexLive.log("run ended: max");
                        stopAtLimit();
                        return;
                    }
                    break;
                default:
                    if (finishAt != 0) return; // waiting for the final words
            }
        }
        String shown = flow.shown();
        boolean hasWords = !shown.isEmpty();
        long pauseSetting = Prefs.voicePauseMs(c);
        if (!isNew && !voiceOn && run != null && flow.readyToFinish(now, pauseSetting)) {
            finishRun(false);
            return;
        }
        // LiveRunner has already checked the real quiet above. LiveTurns uses words to give input priority over TTS.
        switch (turns.next(now, run != null, voiceOn, hasWords || flow.needsText(), shown, 0, pauseSetting,
                working && !question, isNew, asking && !question)) {
            case STOP_LISTENING:
                if (isNew) CodexLive.keepDuringJob(shown, flow.activityAt());
                closeMic();
                flow.clearWords();
                break;
            case SPEAK:
                if (Voice.liveRecording()) closeMic();
                speak(c, turns.take());
                break;
            case READ_CARD:
                readCard(c, card);
                break;
            case LISTEN:
                listen(c, s);
                break;
            default:
                break;
        }
        if (turns != null && run == null) {
            String status = voiceOn && !spoken.isEmpty() ? CodexLive.VOICE_MARK + spoken + "\n" + c.getString(R.string.maya_live_tap_interrupt)
                    : asking ? c.getString(question ? R.string.ask_say_or_tap : R.string.maya_live_card_tap)
                    : pausedTask ? CodexLive.pausedText(R.string.maya_live_task_paused_status)
                    : !voiceOn && (s.running || awaiting) ? c.getString(R.string.maya_live_tap_more) : "";
            if (status.isEmpty() && !flow.held().isEmpty()) status = flow.held();
            show(status);
        }
        CodexLive.refresh();
    }

    private static void show(String text) {
        if (text.equals(line)) return;
        line = text;
        CodexLive.line(text);
    }

    private static void speak(final Context c, String text) {
        if (text == null || turns == null) return;
        if (!CodexLive.liveSound(c)) { // silent: the answer is in the chat, and listening goes on
            spoken = "";
            CodexLive.log("phone voice silent");
            turns.voiceEnded(true);
            return;
        }
        spoken = text.length() > 200 ? text.substring(0, 200) + "…" : text;
        CodexLive.log("phone voice speaks");
        final int id = ++says;
        voiceOn = true;
        turns.voiceAsked(SystemClock.elapsedRealtime(), text.length());
        Voice.speakPhone(c, text, new Voice.Spoken() {
            @Override
            public void started() {
                if (turns != null && voiceOn && id == says) turns.voiceStarted(SystemClock.elapsedRealtime());
            }

            @Override
            public void finished(boolean ok) {
                if (turns != null && voiceOn && id == says) voiceDone(c, ok);
            }
        });
    }

    /** The voice has finished; not ok: it failed, which is said in the chat, and after a few times the call ends. */
    private static void voiceDone(Context c, boolean ok) {
        voiceOn = false;
        if (!ok) Voice.dropPhoneVoice(); // (the next reading starts the engine anew)
        switch (turns.voiceEnded(ok)) {
            case NOT_READ:
                CodexLive.log("phone voice failed");
                CodexLive.tellInChat(c.getString(R.string.maya_live_not_read));
                break;
            case GIVE_UP:
                CodexLive.log("phone voice failed again");
                CodexLive.end(c.getString(R.string.maya_live_ended_voice), "phone voice failed");
                break;
            default:
                break;
        }
    }

    private static void stopVoice() {
        boolean hadVoice = voiceOn;
        says++;
        voiceOn = false;
        if (hadVoice && turns != null) turns.voiceStopped();
        Voice.stopSpeaking();
    }

    /** What the card asks in one short line, and that it takes a tap: live voice never reads a whole card. */
    private static void readCard(Context c, String card) {
        if (Voice.liveRecording()) closeMic();
        MayaService svc = MayaService.get();
        Bubble b = svc == null ? null : svc.bubble();
        cardRead = card;
        String said = CodexLive.cardLine(b, c);
        if (said == null) return;
        if (!CodexLive.liveSound(c)) return; // silent: the card is still shown and waits for a tap
        CodexLive.cardPromptSpoken(card);
        speak(c, said);
    }

    // ------------------------------------------------------------------ the recogniser

    /** Asks for a new listening run: closes any old run and, if it didn't report its end, waits about 300 ms. */
    private static void listen(final Context c, final Sessions.Session s) {
        if (turns == null || !canListenAgain(c, s)) return;
        if (openPending != null) return; // one start already waits
        if (run != null) closeMic(); // an old run is still open: cancel and destroy it first
        long now = SystemClock.elapsedRealtime();
        long wait = session.reopenDelay(now);
        if (wait > 0) {
            Voice.dropLiveRecognizer();
            scheduleOpen(c, s, wait);
            return;
        }
        if (session.busyAfterOwnClose()) Voice.dropLiveRecognizer();
        openNow(c, s);
    }

    private static android.os.Handler main() {
        if (liveMain == null) liveMain = new android.os.Handler(android.os.Looper.getMainLooper());
        return liveMain;
    }

    private static void scheduleOpen(final Context c, final Sessions.Session s, long delay) {
        if (openPending != null) main().removeCallbacks(openPending);
        final int tok = ++openToken;
        openPending = new Runnable() {
            @Override
            public void run() {
                if (tok != openToken || turns == null) return;
                openPending = null;
                if (!LiveSession.mayOpenAfterDelay(turns == null,
                        turns != null && (turns.paused() || CodexLive.held() || CodexLive.taskPaused()),
                        voiceOn, cutForCard == null && card(c, s) != null, run != null)) return; // the next tick decides
                if (!canListenAgain(c, s)) return;
                long now = SystemClock.elapsedRealtime();
                long wait = session.reopenDelay(now);
                if (wait > 0) {
                    scheduleOpen(c, s, wait);
                    return;
                }
                if (session.busyAfterOwnClose()) Voice.dropLiveRecognizer();
                openNow(c, s);
            }
        };
        main().postDelayed(openPending, Math.max(1, delay));
    }

    private static void cancelPendingOpen() {
        openToken++;
        if (openPending != null) main().removeCallbacks(openPending);
        openPending = null;
    }

    private static void openNow(final Context c, final Sessions.Session s) {
        if (!canListenAgain(c, s) || CodexLive.endIfBlocked()) return;
        final int id = ++runs;
        boolean wantFed = !fedFailed && Voice.liveFedSessionFor(c);
        boolean wantSegmented = wantFed || !segmentedFailed && !Voice.livePipeFor(c)
                && android.os.Build.VERSION.SDK_INT >= 33;
        if (cutForCard != null && !wantFed && !Voice.livePipeFor(c)) {
            finishWithFinal(c, s, "");
            return;
        }
        runCard = answerable(c, s) ? cardRead : null;
        readyAt = finishAt = 0;
        finishingForPause = false;
        runAt = SystemClock.elapsedRealtime();
        flow.startRun(runAt);
        fallbackEars = new EndOfSpeech(0, runAt);
        segmentedRun = wantSegmented;
        fedRun = wantFed;
        runHadInput = false;
        show(flow.held());
        Voice.TapListener ears = new Voice.TapListener() {
            private boolean mine() {
                return turns != null && id == runs && run != null;
            }

            @Override
            public void onReady() {
                if (!mine()) return;
                session.healthy();
                readyAt = SystemClock.elapsedRealtime();
                long waited = flow.onReady(readyAt);
                CodexLive.log(waited >= 0 ? "ready after " + waited + " ms" : "ready");
            }

            @Override
            public void onPartial(String text) {
                if (!mine()) return;
                String all = flow.onPartial(SystemClock.elapsedRealtime(), text);
                if (all != null) showHeard(all);
            }

            @Override
            public void onSegment(String text) {
                if (!mine()) return;
                if (!text.isEmpty()) CodexLive.log("segment joined");
                showHeard(flow.onSegment(SystemClock.elapsedRealtime(), text));
            }

            private void showHeard(String words) {
                if (!words.isEmpty()) {
                    runHadInput = true;
                    session.healthy();
                }
                CodexLive.hearing(words);
                line = words;
            }

            @Override
            public void onFinal(String text) {
                if (mine()) {
                    CodexLive.log("run ended: final");
                    finishWithFinal(c, s, text);
                }
            }

            @Override
            public void onError(int error) {
                if (mine()) finishWithError(c, s, error);
            }

            @Override
            public void onEndOfSpeech() {
                if (mine() && !segmentedRun && finishAt == 0) finishAt = SystemClock.elapsedRealtime();
            }

            @Override
            public void onSpeech(boolean began) {
                if (mine()) {
                    long now = SystemClock.elapsedRealtime();
                    flow.serviceSpeech(began, now);
                    if (began) CodexLive.heardSpeech(now);
                }
            }

            @Override
            public void onLevel(float level) {
                if (!mine()) return;
                if (!pipeRun) {
                    long now = SystemClock.elapsedRealtime();
                    if (fallbackEars.hears(level, now)) capturedSpeech(now);
                }
                CodexLive.level(level);
            }

            @Override
            public void onCancelled() {
                if (mine()) finishCancelled(c, s);
            }

            @Override
            public void onEndSegmented() {
                if (mine()) finishSegmentedEnd(c, s);
            }

            @Override
            public void onFedFailed(boolean spoke) {
                if (!mine()) return;
                fedFailed = true;
                finishWithError(c, s, TapToTalk.ERR_CLIENT);
            }
        };
        Voice.StartResult r = wantFed ? Voice.listenLiveFed(c, ears)
                : wantSegmented ? Voice.listenLiveSegmented(c, ears) : Voice.listenLive(c, ears);
        if (r.started()) {
            run = r.token;
            pipeRun = SpeechDoubt.FED_SESSION.equals(r.way) || SpeechDoubt.FED.equals(r.way);
            flow.exactAudio(pipeRun);
            session.opened();
            CodexLive.log("listening (" + Prefs.voiceLang(c) + ", " + r.way + ")");
            if (cutForCard != null) finishRun(false);
            return;
        }
        Voice.dropLiveRecognizer();
        if (cutForCard != null) {
            finishWithFinal(c, s, "");
            return;
        }
        if (wantSegmented && r.status != Voice.StartStatus.BUSY) {
            if (wantFed) fedFailed = true;
            else segmentedFailed = true;
            segmentedRun = false;
            session.closedByUs(SystemClock.elapsedRealtime());
            CodexLive.log("segmented listen didn't start: " + r.status);
            listen(c, s);
            return;
        }
        CodexLive.log("listening didn't start: " + r.status);
        long now = SystemClock.elapsedRealtime();
        if (r.status == Voice.StartStatus.BUSY) {
            busyFailure(c, s, now);
            return;
        }
        if (r.status == Voice.StartStatus.NO_SERVICE) fix(c, RECOGNISER);
        else nothing(c, r.status == Voice.StartStatus.MIC_DENIED ? TapToTalk.ERR_INSUFFICIENT_PERMISSIONS
                : TapToTalk.ERR_CLIENT, now);
    }

    /** Busy (8) or a start refused as busy: destroy, wait on a fresh recogniser, or end after about 15 s. */
    private static void busyFailure(Context c, Sessions.Session s, long now) {
        boolean own = session.busyAfterOwnClose();
        run = null;
        finishAt = 0;
        segmentedRun = false;
        Voice.dropLiveRecognizer();
        if (own) {
            session.closedByUs(now);
            if (session.busyTooLong(now, true)) {
                String keep = flow.held();
                if (!keep.isEmpty()) CodexLive.hearing(keep);
                session.clearBusy();
                CodexLive.log("run ended: busy too long");
                CodexLive.end(c.getString(R.string.maya_live_ended_trouble), "recogniser busy");
                return;
            }
            scheduleOpen(c, s, LiveSession.BUSY_RETRY_MS);
            return;
        }
        nothing(c, TapToTalk.ERR_RECOGNIZER_BUSY, now);
    }

    private static boolean shortQuestionAnswer(Context c, Sessions.Session s, String candidate) {
        if (!answerable(c, s)) return false;
        MayaService svc = MayaService.get();
        Bubble b = svc == null ? null : svc.bubble();
        return !AskRules.noise(candidate) && LiveHold.shortAnswer(candidate, CodexLive.questionOptions(b));
    }

    private static void finishWithFinal(Context c, Sessions.Session s, String text) {
        long now = SystemClock.elapsedRealtime();
        updateSpeechFromRecorder();
        long activityAt = flow.activityAt();
        boolean heardSound = flow.needsText();
        long pause = Prefs.voicePauseMs(c);
        String candidate = LiveHold.join(flow.held(), LiveTurns.words(text, flow.partial()));
        if (flow.hasWords() || text != null && !text.trim().isEmpty()) session.healthy();
        boolean quietFinish = finishingForPause && (!pipeRun || Voice.liveTailDelivered())
                && flow.readyToFinish(now, pause);
        if (quietFinish && heardSound) flow.finishedDecoding();
        boolean quick = !pipeRun && shortQuestionAnswer(c, s, candidate);
        LiveRunner.Result r = flow.onLiveFinal(now, text, pause, quick, cutForCard == null && (!pipeRun || quietFinish));
        run = null;
        finishAt = 0;
        finishingForPause = false;
        if (quietFinish && r.words.isEmpty()) {
            flow.clearWords();
            if (heardSound && answerable(c, s)) CodexLive.sayShort(s, c.getString(R.string.ask_say_or_tap));
        }
        handleResult(c, s, r, activityAt, activityAt > 0 ? now - activityAt : 0);
    }

    private static void finishWithError(Context c, Sessions.Session s, int error) {
        long now = SystemClock.elapsedRealtime();
        boolean silent = TapToTalk.mapError(error).state == TapToTalk.State.NOTHING_HEARD;
        long ranMs = now - runAt;
        boolean asked = flow.finishAsked() || finishingForPause || cutForCard != null;
        boolean seg = segmentedRun;
        if (cutForCard != null) {
            finishWithFinal(c, s, "");
            return;
        }
        if (LiveSession.freshRecogniser(error)) {
            // Old run has ended on the service; destroy the kept recogniser too so the retry uses a new one.
            boolean own = session.busyAfterOwnClose();
            Voice.dropLiveRecognizer();
            LiveRunner.Result r = flow.onError(now, false, 0, false);
            run = null;
            finishAt = 0;
            segmentedRun = false;
            CodexLive.log("run ended: error " + error);
            if (!r.words.isEmpty()) {
                CodexLive.hearing(r.words);
                line = r.words;
            } else {
                CodexLive.hearing("");
                line = "";
            }
            if (LiveSession.isBusy(error)) {
                if (own) {
                    session.closedByUs(now);
                    if (session.busyTooLong(now, true)) {
                        String keep = flow.held();
                        if (!keep.isEmpty()) CodexLive.hearing(keep);
                        session.clearBusy();
                        CodexLive.log("run ended: busy too long");
                        CodexLive.end(c.getString(R.string.maya_live_ended_trouble), "recogniser busy");
                        return;
                    }
                    scheduleOpen(c, s, LiveSession.BUSY_RETRY_MS);
                    return;
                }
                nothing(c, error, now);
                return;
            }
            // 11 (server disconnected) / 4 (server): back-off and give-up count, fresh recogniser after it
            session.closedByUs(now);
            nothing(c, error, now);
            return;
        }
        if (seg && !fedRun && session.segmentedEnded(asked, runHadInput, ranMs)) segmentedFailed = true;
        segmentedRun = false;
        if (silent) {
            CodexLive.log("run ended: silence");
            finishWithFinal(c, s, "");
            return;
        }
        if (fedRun && !asked && !runHadInput && ranMs < LiveSession.QUICK_EMPTY_MS
                && session.segmentedEnded(false, false, ranMs)) {
            fedFailed = true;
            Voice.dropLiveRecognizer();
        }
        flow.onError(now, false, 0, false);
        run = null;
        finishAt = 0;
        CodexLive.log("run ended: error " + error);
        nothing(c, error, now);
    }

    private static void finishCancelled(Context c, Sessions.Session s) {
        long now = SystemClock.elapsedRealtime();
        if (cutForCard != null) {
            finishWithFinal(c, s, "");
            return;
        }
        boolean asked = flow.finishAsked();
        boolean seg = segmentedRun;
        LiveRunner.Result r = flow.onCancelled(now);
        run = null;
        finishAt = 0;
        if (seg && !fedRun && session.segmentedEnded(asked, runHadInput, now - runAt)) segmentedFailed = true;
        segmentedRun = false;
        session.closedByUs(now); // the service may still be letting the cancelled session go
        CodexLive.log("run ended: cancelled");
        if (!r.words.isEmpty()) {
            CodexLive.hearing(r.words);
            line = r.words;
        } else {
            CodexLive.hearing("");
            line = "";
        }
        if (canListenAgain(c, s)) listen(c, s);
    }

    private static void finishSegmentedEnd(Context c, Sessions.Session s) {
        long now = SystemClock.elapsedRealtime();
        boolean asked = flow.finishAsked() || finishingForPause || cutForCard != null;
        if (!fedRun && session.segmentedEnded(asked, runHadInput, now - runAt)) segmentedFailed = true;
        else if (asked || runHadInput || now - runAt >= LiveSession.QUICK_EMPTY_MS) session.healthy();
        segmentedRun = false;
        CodexLive.log("run ended: segmented end");
        finishWithFinal(c, s, "");
    }

    private static void handleResult(Context c, Sessions.Session s, LiveRunner.Result r, long activityAt, long waitUsed) {
        if (cutForCard != null || card(c, s) != null && !answerable(c, s)) {
            CodexLive.keepDuringJob(r.words, activityAt);
            closeMic();
            flow.clearWords();
            CodexLive.hearing("");
            return;
        }
        if (r.send()) {
            CodexLive.log("sent after " + waitUsed + " ms hold");
            sentThrough = activityAt;
            result(r.words, c);
            return;
        }
        if (!r.words.isEmpty()) {
            CodexLive.log("held, wait " + waitUsed + " ms");
            CodexLive.hearing(r.words);
            line = r.words;
        } else {
            CodexLive.hearing("");
            line = "";
        }
        if (r.restart() && canListenAgain(c, s)) listen(c, s);
    }

    private static boolean canListenAgain(Context c, Sessions.Session s) {
        if (turns == null || voiceOn || CodexLive.held() || CodexLive.taskPaused()) return false;
        if (cutForCard != null) return Voice.liveAudioWaiting();
        String card = card(c, s);
        return card == null || answerable(c, s);
    }

    private static void finishRun(boolean forced) {
        if (run == null || finishAt != 0) return;
        finishAt = SystemClock.elapsedRealtime();
        if (forced) flow.markFinishAsked();
        else finishingForPause = true;
        Voice.finishTapToTalk(run);
    }

    /** A single run at its 60 s limit: ask it to stop, but keep the words held (only pause or a tap sends). */
    private static void stopAtLimit() {
        if (run == null || finishAt != 0) return;
        finishAt = SystemClock.elapsedRealtime();
        Voice.finishTapToTalk(run);
    }

    private static void closeMic() {
        cancelPendingOpen();
        cutForCard = null;
        abandonRun(SystemClock.elapsedRealtime());
        flow.endRun();
        Voice.releaseLiveAudio();
    }

    /** Drop the recogniser while keeping the recording, so even a service timeout has a continuous next run. */
    private static void abandonRun(long now) {
        Object r = run;
        run = null;
        runs++;
        finishAt = 0;
        if (r != null) session.closedByUs(now);
        if (r != null) Voice.cancelTapToTalk(r);
        Voice.dropLiveRecognizer();
    }

    private static void result(String words, Context c) {
        flow.clearWords();
        finishAt = 0;
        if (!pipeRun || !Voice.liveTailDelivered()) Voice.releaseLiveAudio();
        Voice.dropLiveRecognizer();
        words = words == null ? "" : words.trim();
        if (words.isEmpty()) {
            nothing(c, 0, SystemClock.elapsedRealtime());
            return;
        }
        turns.heard();
        line = "";
        CodexLive.heardAll(words);
    }

    private static void nothing(Context c, int error, long now) {
        flow.endRun();
        finishAt = 0;
        String keep = flow.held();
        CodexLive.hearing(keep);
        line = keep;
        LiveTurns.After a = turns.nothingHeard(error, now - runAt, now, Voice.micAllowed(c));
        if (a != LiveTurns.After.AGAIN) CodexLive.log("recogniser: error " + error + ", " + a);
        switch (a) {
            case FIX_MICROPHONE: fix(c, MICROPHONE); break;
            case MIC_UNAVAILABLE: CodexLive.end(c.getString(R.string.maya_live_ended_mic), "mic unavailable"); break;
            case FIX_LANGUAGE: fix(c, LANGUAGE); break;
            case NO_INTERNET: CodexLive.end(c.getString(R.string.maya_live_ended_internet), "no internet"); break;
            case GIVE_UP: CodexLive.end(c.getString(R.string.maya_live_ended_trouble), "recogniser gave up"); break;
            default: break;
        }
    }

    /** It can't go on without this: the call ends, saying why, and the way to fix it opens. */
    private static void fix(Context c, String need) {
        Sessions.Session s = CodexLive.session();
        logEndFix(need);
        CodexLive.end(LiveFixActivity.text(c, need), "fix " + need);
        LiveFixActivity.show(c, need, s == null ? null : s.id); // (fixed, it starts again in the same chat)
    }

    private static void logEndFix(String need) {
        CodexLive.log("run ended: fix " + need);
    }
}
