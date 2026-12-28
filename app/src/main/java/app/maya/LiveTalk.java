package app.maya;

import android.content.Context;
import android.os.SystemClock;

/**
 * Live voice with the phone's own speech recogniser and text-to-speech: no account, any agent. {@link CodexLive} keeps
 * the call (its bar, notification, End, screen off, pause, what goes to the chat); this is only its
 * ears and mouth when the call doesn't use ChatGPT. {@link LiveTurns} says whose turn it is. A card is read out here and
 * answered with a tap: nothing is listened for while it waits. Only the agent's own question (the ask tool) is answered
 * by speaking too. Main thread only.
 */
final class LiveTalk {
    /** What live voice lacks on this phone (LiveFixActivity explains it and offers the way to fix it). */
    static final String MICROPHONE = "microphone", RECOGNISER = "recogniser", VOICE = "voice", LANGUAGE = "language";

    /** Null: no call through the phone's voice. */
    private static LiveTurns turns;
    private static Object run;
    /** Counts the recogniser's runs: an old one's callback changes nothing. */
    private static int runs;
    private static long runAt, readyAt, wordsAt, finishAt;
    private static String partial = "", spoken = "", line = "";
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
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(c)) return RECOGNISER;
        return Voice.engines(c).isEmpty() ? VOICE : null;
    }

    /** The call begins (from CodexLive.start). False: it can't, and the microphone stays closed. */
    static boolean start(Context c) {
        if (c == null) return false;
        turns = new LiveTurns();
        run = null;
        partial = spoken = line = "";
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
        try {
            closeMic();
        } finally {
            stopVoice();
            Voice.screenHold();
        }
    }

    /** The chat isn't in front (CodexLive.hold): the microphone and the voice stop, and nothing goes on till it's back. */
    static void pause() {
        if (turns == null) return;
        closeMic();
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
        LiveTurns.Do d = turns.tap(run != null, voiceOn, !partial.isEmpty());
        if (d == LiveTurns.Do.STOP_SPEAKING) stopVoice();
        else if (d == LiveTurns.Do.FINISH) finishRun();
        tick(c, s, awaiting);
    }

    static boolean speaking() {
        return turns != null && voiceOn;
    }

    static boolean asking() {
        return asking;
    }

    static boolean listening() {
        return run != null;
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
        return card != null && card.equals(cardRead) && !CodexLive.taskPaused()
                && CodexLive.questionOptions(MayaService.get().bubble()) != null;
    }

    /** The person is saying something. */
    static boolean hears() {
        return run != null && !partial.isEmpty();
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
        partial = "";
        line = "";
        turns.paused(true);
    }

    /** The run ended while the task waited: clear the pause, keeping any result still to be read, and listen again. */
    static void resumeAfterTask() {
        if (turns == null) return;
        closeMic();
        partial = "";
        line = "";
        turns.paused(false);
    }

    /** A tap on the live bar or the bubble's resume wakes a paused task with a fresh turn. */
    static void resumeFromTap() {
        if (turns == null) return;
        closeMic();
        partial = "";
        line = "";
        LiveTurns.Do d = turns.tap(false, voiceOn, false);
        if (d == LiveTurns.Do.STOP_SPEAKING) stopVoice();
    }

    /** A few times a second while the call lasts. */
    static void tick(Context c, Sessions.Session s, boolean awaiting) {
        if (turns == null || CodexLive.held() || CodexLive.endIfBlocked()) return;
        boolean pausedTask = CodexLive.taskPaused();
        if (pausedTask && run != null) {
            closeMic();
            partial = "";
            CodexLive.hearing(""); // drop half-heard words: nothing said while paused is sent
        }
        long now = SystemClock.elapsedRealtime();
        if (voiceOn && turns.voiceLate(now)) {
            CodexLive.log("the phone's voice didn't start or finish in time");
            says++; // (whatever it still reports is about a reading given up)
            voiceDone(c, false);
            return;
        }
        boolean working = (s.running || awaiting) || !LiveTurns.listensWhilePaused(pausedTask);
        String card = card(c, s);
        boolean isNew = card != null && !card.equals(cardRead);
        asking = card != null && !isNew;
        boolean question = answerable(c, s);
        if (run != null && runCard != null && !runCard.equals(card)) { // answered by hand, or gone: half-heard words too
            closeMic();
            CodexLive.hearing("");
        }
        if (run != null && (card == null || question)) {
            switch (LiveTurns.mic(now, runAt, readyAt, finishAt)) {
                case DEAD:
                    closeMic();
                    nothing(c, TapToTalk.ERR_CLIENT, now);
                    return;
                case OVER: // the final words never came: those heard so far stand
                    String had = partial;
                    closeMic();
                    result("", had, c);
                    return;
                case FINISH:
                    finishRun();
                    return;
                default:
                    if (finishAt != 0) return; // waiting for the final words
            }
        }
        switch (turns.next(now, run != null, voiceOn, !partial.isEmpty(), now - wordsAt, Prefs.voicePauseMs(c),
                working && !question, isNew, asking && !question)) {
            case STOP_LISTENING:
                CodexLive.keepHeard(); // (a card came up over the person's words: they wait in the message box)
                closeMic();
                break;
            case SPEAK:
                speak(c, turns.take());
                break;
            case READ_CARD:
                readCard(c, card);
                break;
            case LISTEN:
                listen(c, s);
                break;
            case FINISH:
                finishRun();
                break;
            default:
                break;
        }
        if (turns != null && run == null) {
            show(voiceOn && !spoken.isEmpty() ? CodexLive.VOICE_MARK + spoken + "\n" + c.getString(R.string.maya_live_tap_interrupt)
                    : asking ? c.getString(question ? R.string.ask_say_or_tap : R.string.maya_live_card_tap)
                    : pausedTask ? CodexLive.pausedText(R.string.maya_live_task_paused_status)
                    : !voiceOn && (s.running || awaiting) ? c.getString(R.string.maya_live_tap_more) : "");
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
                CodexLive.end(c.getString(R.string.maya_live_ended_voice));
                break;
            default:
                break;
        }
    }

    private static void stopVoice() {
        says++;
        voiceOn = false;
        Voice.stopSpeaking();
    }

    /** What the card asks, and that it takes a tap: live voice with the phone's voice never answers a card. */
    private static void readCard(Context c, String card) {
        Bubble b = MayaService.get().bubble();
        String ask = b.pendingConfirmText();
        java.util.List<String> options = b.pendingOptions();
        cardRead = card;
        if (ask == null) return;
        if (!CodexLive.liveSound(c)) return; // silent: the card is still shown and waits for a tap
        String said = options == null ? c.getString(R.string.voice_card_approval, ask)
                : c.getString(R.string.voice_card_question, ask, android.text.TextUtils.join(", ", options));
        CodexLive.cardPromptSpoken(card);
        speak(c, said + " " + c.getString(CodexLive.questionOptions(b) == null ? R.string.maya_live_card_tap : R.string.ask_say_or_tap));
    }

    // ------------------------------------------------------------------ the recogniser

    private static void listen(final Context c, final Sessions.Session s) {
        final int id = ++runs;
        partial = "";
        runCard = answerable(c, s) ? cardRead : null;
        readyAt = finishAt = 0;
        runAt = SystemClock.elapsedRealtime();
        show("");
        Voice.StartResult r = Voice.listenLive(c, new Voice.TapListener() {
            private boolean mine() {
                return turns != null && id == runs && run != null;
            }

            @Override
            public void onReady() {
                if (mine()) readyAt = SystemClock.elapsedRealtime();
            }

            @Override
            public void onPartial(String text) {
                if (!mine() || text.trim().isEmpty() || text.equals(partial)) return;
                partial = text;
                wordsAt = SystemClock.elapsedRealtime();
                CodexLive.hearing(text);
                line = text;
            }

            @Override
            public void onFinal(String text) {
                if (!mine()) return;
                String had = partial;
                run = null;
                result(text, had, c);
            }

            @Override
            public void onError(int error) {
                if (!mine()) return;
                String had = partial;
                run = null;
                int said = TapToTalk.mapError(error).state == TapToTalk.State.NOTHING_HEARD ? 0 : error;
                if (said == 0 && !had.isEmpty()) result("", had, c);
                else nothing(c, error, SystemClock.elapsedRealtime());
            }

            @Override
            public void onEndOfSpeech() {
                if (mine()) finishAt = SystemClock.elapsedRealtime();
            }

            @Override
            public void onLevel(float level) {
                if (mine()) CodexLive.level(level);
            }

            @Override
            public void onCancelled() { // something else took the recogniser: the next tick listens again
                if (!mine()) return;
                run = null;
                partial = "";
                CodexLive.hearing("");
            }
        });
        if (r.started()) {
            run = r.token;
            CodexLive.log("listening (" + Prefs.voiceLang(c) + ")");
            return;
        }
        CodexLive.log("listening didn't start: " + r.status);
        if (r.status == Voice.StartStatus.NO_SERVICE) fix(c, RECOGNISER);
        else nothing(c, r.status == Voice.StartStatus.MIC_DENIED ? TapToTalk.ERR_INSUFFICIENT_PERMISSIONS
                : r.status == Voice.StartStatus.BUSY ? TapToTalk.ERR_RECOGNIZER_BUSY : TapToTalk.ERR_CLIENT,
                SystemClock.elapsedRealtime());
    }

    private static void finishRun() {
        if (run == null || finishAt != 0) return;
        finishAt = SystemClock.elapsedRealtime();
        Voice.finishTapToTalk(run);
    }

    private static void closeMic() {
        Object r = run;
        run = null;
        runs++;
        partial = "";
        finishAt = 0;
        if (r != null) Voice.cancelTapToTalk(r);
    }

    private static void result(String last, String had, Context c) {
        partial = "";
        finishAt = 0;
        String words = LiveTurns.words(last, had);
        if (words.isEmpty()) {
            nothing(c, 0, SystemClock.elapsedRealtime());
            return;
        }
        turns.heard();
        line = "";
        CodexLive.heardAll(words);
    }

    private static void nothing(Context c, int error, long now) {
        partial = "";
        finishAt = 0;
        CodexLive.hearing("");
        line = "";
        LiveTurns.After a = turns.nothingHeard(error, now - runAt, now, Voice.micAllowed(c));
        if (a != LiveTurns.After.AGAIN) CodexLive.log("recogniser: error " + error + ", " + a);
        switch (a) {
            case FIX_MICROPHONE: fix(c, MICROPHONE); break;
            case MIC_UNAVAILABLE: CodexLive.end(c.getString(R.string.maya_live_ended_mic)); break;
            case FIX_LANGUAGE: fix(c, LANGUAGE); break;
            case NO_INTERNET: CodexLive.end(c.getString(R.string.maya_live_ended_internet)); break;
            case GIVE_UP: CodexLive.end(c.getString(R.string.maya_live_ended_trouble)); break;
            default: break;
        }
    }

    /** It can't go on without this: the call ends, saying why, and the way to fix it opens. */
    private static void fix(Context c, String need) {
        Sessions.Session s = CodexLive.session();
        CodexLive.end(LiveFixActivity.text(c, need));
        LiveFixActivity.show(c, need, s == null ? null : s.id); // (fixed, it starts again in the same chat)
    }
}
