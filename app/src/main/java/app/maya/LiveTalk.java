package app.maya;

import android.content.Context;
import android.media.AudioManager;
import android.os.SystemClock;

/**
 * Live voice with the phone's own speech recogniser and text-to-speech: no account, any agent. {@link CodexLive} keeps
 * the call (its bar, notification, End, screen off, pause, what goes to the chat, answers to cards); this is only its
 * ears and mouth when the call doesn't use ChatGPT. {@link LiveTurns} says whose turn it is. Main thread only.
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
    /** The card last read out: only that one can be answered by voice. */
    private static String cardRead;
    /** A card that was read out waits for the person: unanswered, the call ends like any silence. */
    private static boolean asking;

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
        asking = false;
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
        closeMic();
        Voice.stopSpeaking();
        Voice.screenHold();
    }

    static void say(String text) {
        if (turns != null) turns.say(text);
    }

    /** The bar was tapped: the person's turn (over the voice, or while the agent works), or they have finished. */
    static void tap(Context c, Sessions.Session s, boolean awaiting) {
        if (turns == null) return;
        LiveTurns.Do d = turns.tap(run != null, Voice.isSpeaking(), !partial.isEmpty());
        if (d == LiveTurns.Do.STOP_SPEAKING) Voice.stopSpeaking();
        else if (d == LiveTurns.Do.FINISH) finishRun();
        tick(c, s, awaiting);
    }

    static boolean speaking() {
        return turns != null && Voice.isSpeaking();
    }

    static boolean asking() {
        return asking;
    }

    static boolean listening() {
        return run != null;
    }

    /** Whether this card was read out in this call. One that came up while the person talked isn't what they answer. */
    static boolean cardRead(String cardId) {
        return cardId != null && cardId.equals(cardRead);
    }

    /** The waiting card of this chat, or null; not while the phone is locked (it waits for the unlock, as by hand). */
    private static String card(Context c, Sessions.Session s) {
        MayaService svc = MayaService.get();
        Bubble b = svc == null ? null : svc.bubble();
        return b == null || b.pendingChat() != s || Triggers.locked(c) ? null : b.pendingCardId();
    }

    /** A few times a second while the call lasts. */
    static void tick(Context c, Sessions.Session s, boolean awaiting) {
        if (turns == null) return;
        long now = SystemClock.elapsedRealtime();
        AudioManager am = c.getSystemService(AudioManager.class);
        if (am != null && TapToTalk.isCallAudioMode(am.getMode())) { // never listens in on a phone call
            CodexLive.end(c.getString(R.string.maya_live_ended_call));
            return;
        }
        if (run != null && readyAt == 0 && now - runAt > TapToTalk.SILENT_SERVICE_WATCHDOG_MS) {
            closeMic();
            nothing(c, TapToTalk.ERR_CLIENT, now);
            return;
        }
        if (run != null && finishAt != 0) { // waiting for the final words
            if (now - finishAt < TapToTalk.FINISHING_TIMEOUT_MS) return;
            String had = partial;
            closeMic();
            result(c, s, "", had);
            return;
        }
        boolean speaking = Voice.isSpeaking(), working = s.running || awaiting;
        String card = card(c, s);
        boolean isNew = card != null && !cardRead(card);
        asking = card != null && !isNew;
        switch (turns.next(now, run != null, speaking, !partial.isEmpty(), now - wordsAt, Prefs.voicePauseMs(c),
                working, isNew, asking)) {
            case STOP_LISTENING:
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
            boolean voice = Voice.isSpeaking();
            show(voice && !spoken.isEmpty() ? CodexLive.VOICE_MARK + spoken + "\n" + c.getString(R.string.maya_live_tap_interrupt)
                    : !voice && working ? c.getString(R.string.maya_live_tap_more) : "");
        }
        CodexLive.refresh();
    }

    private static void show(String text) {
        if (text.equals(line)) return;
        line = text;
        CodexLive.line(text);
    }

    private static void speak(Context c, String text) {
        if (text == null) return;
        spoken = text.length() > 200 ? text.substring(0, 200) + "…" : text;
        CodexLive.log("phone voice: " + spoken);
        Voice.speakPhone(c, text);
    }

    /** What the card asks, and how it can be answered: out loud, or only with a tap (VoiceAnswers decides). */
    private static void readCard(Context c, String card) {
        Bubble b = MayaService.get().bubble();
        String ask = b.pendingConfirmText();
        java.util.List<String> options = b.pendingOptions();
        cardRead = card;
        if (ask == null) return;
        String said = options == null ? c.getString(R.string.voice_card_approval, ask)
                : c.getString(R.string.voice_card_question, ask, android.text.TextUtils.join(", ", options));
        MayaCards.Action kind = b.pendingAction();
        if (!VoiceAnswers.originMayApprove(kind, CardAnswer.Origin.SPOKEN, true)) said += " " + c.getString(R.string.maya_live_card_tap);
        else if (options == null) said += " " + c.getString(R.string.voice_card_hint);
        speak(c, said);
    }

    // ------------------------------------------------------------------ the recogniser

    private static void listen(final Context c, final Sessions.Session s) {
        final int id = ++runs;
        partial = "";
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
                result(c, s, text, had);
            }

            @Override
            public void onError(int error) {
                if (!mine()) return;
                String had = partial;
                run = null;
                int said = TapToTalk.mapError(error).state == TapToTalk.State.NOTHING_HEARD ? 0 : error;
                if (said == 0 && !had.isEmpty()) result(c, s, "", had);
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
        CodexLive.log("listening didn't start: " + r.status + " " + r.detail);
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

    private static void result(Context c, Sessions.Session s, String last, String had) {
        partial = "";
        finishAt = 0;
        String words = LiveTurns.words(last, had, card(c, s) != null);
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
        LiveTurns.After a = turns.nothingHeard(error, now - runAt, now);
        if (a != LiveTurns.After.AGAIN) CodexLive.log("recogniser: error " + error + ", " + a);
        switch (a) {
            case FIX_MICROPHONE: fix(c, MICROPHONE); break;
            case FIX_LANGUAGE: fix(c, LANGUAGE); break;
            case NO_INTERNET: CodexLive.end(c.getString(R.string.maya_live_ended_internet)); break;
            case GIVE_UP: CodexLive.end(c.getString(R.string.maya_live_ended_trouble)); break;
            default: break;
        }
    }

    /** It can't go on without this: the call ends, saying why, and the way to fix it opens. */
    private static void fix(Context c, String need) {
        CodexLive.end(LiveFixActivity.text(c, need));
        LiveFixActivity.show(c, need, null);
    }
}
