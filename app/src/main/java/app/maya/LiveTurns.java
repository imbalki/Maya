package app.maya;

import java.util.ArrayDeque;

/**
 * Whose turn it is in a live voice conversation with the phone's own voice (LiveTalk): plain rules, no Android. The
 * microphone never opens while anything is being read aloud, nor just after it, so Maya can't hear itself. While the
 * agent works Maya doesn't listen, unless the person taps; while a card waits it never listens: the card is read out
 * and answered with a tap. Every step (the voice starting, speaking, listening) has a time limit. Asked again a few
 * times a second.
 */
final class LiveTurns {
    enum Do {
        NOTHING,
        /** Something is to be read (nothing had been heard yet), or a card waits: the microphone closes first. */
        STOP_LISTENING,
        SPEAK,
        /** A card waits that hasn't been read out. */
        READ_CARD,
        LISTEN,
        /** The person has finished: the recogniser gives its final words. */
        FINISH,
        /** The person tapped over the voice. */
        STOP_SPEAKING
    }

    /** How a run of the recogniser that brought no words goes on. */
    enum After { AGAIN, FIX_MICROPHONE, MIC_UNAVAILABLE, FIX_LANGUAGE, NO_INTERNET, GIVE_UP }

    /** How the open microphone goes on: FINISH asks for the final words, DEAD never got ready, OVER gave none. */
    enum Mic { GO_ON, FINISH, DEAD, OVER }

    /** How it goes on after something was read aloud, or wasn't. */
    enum Voice { DONE, NOT_READ, GIVE_UP }

    /** Why live voice can't run now. */
    enum Block { NONE, PAUSED, SCREEN, CALL }

    /** The voice begins within this long (the engine's own start included). */
    static final long VOICE_START_MS = 15_000;
    /** Reading takes at most this long, and this much more for each letter (a slow voice takes about half of it). */
    static final long VOICE_BASE_MS = 15_000, VOICE_LETTER_MS = 200;
    /** One turn of listening. */
    static final long LISTEN_MAX_MS = 60_000;
    /** So many readings in a row that failed end the conversation. */
    static final int VOICE_FAILS = 2;
    /** The chat is left this soon after its task opened another app: the task did that, not the person. */
    static final long TASK_OPENED_MS = 10_000;

    /** The loudspeaker's last sound has died away before the microphone opens. */
    static final long ECHO_GAP_MS = 500;
    /** No new words for this long: the person has finished, even if noise keeps the recogniser listening. */
    static final long PAUSE_MS = 3_500;
    /** The longer wait when the sentence is clearly unfinished. */
    static final long UNFINISHED_MS = LiveHold.UNFINISHED_MS;
    /** The conversation ends after this long with nothing said by anyone. */
    static final long IDLE_MS = 2 * 60_000;
    private static final long AGAIN_MS = 300, AFTER_ERROR_MS = 1_000;

    private final ArrayDeque<String> toSay = new ArrayDeque<>();
    private final MicRules.Retries retries = new MicRules.Retries();
    private long echoUntil = 0, notBefore;
    private boolean wasSpeaking;
    private boolean tapped;
    private long voiceAsked, voiceBegan;
    private int letters, voiceFails;
    private boolean paused;

    /** The chat isn't in front: of what comes meanwhile only the latest is read out later (all of it is in the chat). */
    void sayLater(String text) {
        toSay.clear();
        say(text);
    }

    /** The voice was asked to read this many letters. */
    void voiceAsked(long now, int letters) {
        voiceAsked = now;
        voiceBegan = 0;
        this.letters = letters;
    }

    /** It's audible. */
    void voiceStarted(long now) {
        if (voiceBegan == 0) voiceBegan = now;
        wasSpeaking = true;
    }

    /** It didn't begin, or didn't end, in time. */
    boolean voiceLate(long now) {
        return voiceBegan == 0 ? now - voiceAsked > VOICE_START_MS
                : now - voiceBegan > VOICE_BASE_MS + letters * VOICE_LETTER_MS;
    }

    /** The reading ended (or was stopped); ok: not with an error, nor too late. */
    Voice voiceEnded(boolean ok) {
        if (ok) {
            voiceFails = 0;
            return Voice.DONE;
        }
        return ++voiceFails >= VOICE_FAILS ? Voice.GIVE_UP : Voice.NOT_READ;
    }

    /** The open microphone's time limits; readyAt, finishAt: 0 when it isn't ready, wasn't asked for the final words. */
    static Mic mic(long now, long runAt, long readyAt, long finishAt) {
        if (finishAt != 0) return now - finishAt >= TapToTalk.FINISHING_TIMEOUT_MS ? Mic.OVER : Mic.GO_ON;
        if (readyAt == 0) return now - runAt > TapToTalk.SILENT_SERVICE_WATCHDOG_MS ? Mic.DEAD : Mic.GO_ON;
        return now - readyAt >= LISTEN_MAX_MS ? Mic.FINISH : Mic.GO_ON;
    }

    /**
     * Whether live voice may run; ownCall: it is ChatGPT's, which itself puts the phone's audio in communication mode.
     * A locked screen or a phone call is checked first, so both end live voice even while the task is paused.
     */
    static Block block(boolean paused, boolean screenOffOrLocked, int audioMode, boolean ownCall) {
        if (screenOffOrLocked) return Block.SCREEN;
        if (!(ownCall && audioMode == TapToTalk.AUDIO_MODE_IN_COMMUNICATION) && TapToTalk.isCallAudioMode(audioMode))
            return Block.CALL;
        if (paused) return Block.PAUSED;
        return Block.NONE;
    }

    /** A paused task keeps live voice on; only a locked screen or a phone call ends it. */
    static boolean endsCall(Block b) {
        return b == Block.SCREEN || b == Block.CALL;
    }

    /** Live voice hears and speaks only while its chat's screen is resumed and has the focus; else it waits. */
    static boolean inFront(boolean resumed, boolean focused) {
        return resumed && focused;
    }

    /** The chat's own task opened another app: live voice carries on while that app is in front. */
    static boolean carriesOn(boolean inFront, boolean byTask) {
        return inFront || byTask;
    }

    /** While the task is paused the microphone is closed; only a tap resumes it. */
    static boolean listensWhilePaused(boolean taskPaused) {
        return !taskPaused;
    }

    /** While the task is paused nothing said is sent to the task. */
    static boolean sendsWordsWhilePaused(boolean taskPaused) {
        return !taskPaused;
    }

    /** A permission window, the keyboard or another overlay over the task's app is not the person leaving it. */
    static boolean overlayPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        String p = pkg.trim().toLowerCase(java.util.Locale.ROOT);
        return p.contains("inputmethod") || p.contains("keyboard") || p.contains("honeyboard") || p.contains("gboard")
                || p.contains("permissioncontroller") || p.contains("packageinstaller")
                || p.equals("com.android.systemui");
    }

    /** The app Maya's task opened was left when Home or another non-overlay app is in front. */
    static boolean leftOpenedApp(String openedPkg, String frontPkg) {
        if (openedPkg == null || openedPkg.isEmpty() || frontPkg == null || frontPkg.isEmpty()) return false;
        return !openedPkg.equals(frontPkg) && !overlayPackage(frontPkg);
    }

    /**
     * A switch from the task-opened app to another app or Home is taken as the task's new opened app while the task
     * is running and not paused; only when the task is not running, or is paused, does it mean the person left.
     */
    static boolean taskSwitchEnds(boolean running, boolean taskPaused, String openedPkg, String frontPkg) {
        if (!leftOpenedApp(openedPkg, frontPkg)) return false;
        return !(running && !taskPaused);
    }

    /** A ChatGPT call still waits for its chat's focus to begin (no page yet), for longer than the limit: it's given up. */
    static boolean focusLate(boolean phone, boolean pageOpen, long sinceStartMs, long limitMs) {
        return !phone && !pageOpen && sinceStartMs > limitMs;
    }

    /** The chat went out of sight: the task (still running) opened another app, so the talk waits instead of ending. */
    static boolean taskLeft(boolean running, long sinceTaskOpenedMs) {
        return running && sinceTaskOpenedMs >= 0 && sinceTaskOpenedMs <= TASK_OPENED_MS;
    }

    void say(String text) {
        if (text != null && !text.trim().isEmpty()) toSay.add(text.trim());
    }

    /** The next thing to read aloud (after {@link Do#SPEAK}). */
    String take() {
        return toSay.poll();
    }

    /** Card answered or call stopped: drop anything still queued to be read aloud. */
    void dropQueued() {
        toSay.clear();
    }

    /**
     * What to do now. micOpen: the recogniser runs. speaking: something is being read aloud. words: it has heard some
     * in this run, sinceWordsMs ago. working: the agent is at work (or was just sent the words). cardNew: a card waits
     * that wasn't read out yet; cardWaiting: one that was (it's answered with a tap, never by voice).
     */
    Do next(long now, boolean micOpen, boolean speaking, boolean words, long sinceWordsMs, long pauseMs,
            boolean working, boolean cardNew, boolean cardWaiting) {
        return next(now, micOpen, speaking, words, "", sinceWordsMs, pauseMs, working, cardNew, cardWaiting);
    }

    /** heard: the words held so far, used to wait longer for a clearly unfinished sentence. */
    Do next(long now, boolean micOpen, boolean speaking, boolean words, String heard, long sinceWordsMs, long pauseMs,
            boolean working, boolean cardNew, boolean cardWaiting) {
        if (speaking) {
            wasSpeaking = true;
            return micOpen ? Do.STOP_LISTENING : Do.NOTHING;
        }
        if (wasSpeaking) { // echo gap only after Maya's own voice, never after the person's words ended
            wasSpeaking = false;
            echoUntil = now + ECHO_GAP_MS;
        }
        if (cardNew || cardWaiting) {
            tapped = false;
            if (micOpen || words) return Do.STOP_LISTENING; // (also over the person's words: those are kept in the box)
            if (!toSay.isEmpty()) return Do.SPEAK; // (what the agent said before its card comes before it)
            return cardNew ? Do.READ_CARD : Do.NOTHING;
        }
        if (micOpen) {
            if (words) return LiveHold.due(heard, sinceWordsMs, pauseMs) ? Do.FINISH : Do.NOTHING;
            return !toSay.isEmpty() ? Do.STOP_LISTENING : Do.NOTHING;
        }
        if (words) return now < echoUntil || now < notBefore ? Do.NOTHING : Do.LISTEN;
        if (now < echoUntil || now < notBefore) return Do.NOTHING;
        if (!toSay.isEmpty()) return Do.SPEAK; // (an agent answer waits while words are held or heard)
        return tapped || !working ? Do.LISTEN : Do.NOTHING;
    }

    /** The task was paused: close listening intent; only a later tap sets it again. False clears the pause anew. */
    void paused(boolean on) {
        if (on) {
            paused = true;
            tapped = false;
        } else if (paused) {
            paused = false;
            tapped = false;
            notBefore = 0;
            echoUntil = 0;
            wasSpeaking = false;
        }
    }

    boolean paused() {
        return paused;
    }

    /** The person tapped the bar: over the voice, it's their turn; while they talk, they're done; else Maya listens. */
    Do tap(boolean micOpen, boolean speaking, boolean words) {
        if (micOpen) return words ? Do.FINISH : Do.NOTHING;
        tapped = true;
        notBefore = 0;
        boolean cut = speaking || !toSay.isEmpty();
        if (speaking) wasSpeaking = true;
        toSay.clear(); // (all of it is in the chat)
        return cut ? Do.STOP_SPEAKING : Do.NOTHING;
    }

    /** Maya's voice was stopped between ticks: keep the short echo gap before listening again. */
    void voiceStopped() {
        wasSpeaking = true;
    }

    /** Explicit user retry ("Say it again"): drop any earlier error back-off while keeping any echo gap. */
    void retryNow() {
        notBefore = 0;
    }

    /** The recogniser's run brought words. */
    void heard() {
        tapped = false;
        retries.reset();
    }

    /**
     * The recogniser's run ended after ranMs without words; error: SpeechRecognizer's, or 0 for an empty result.
     * micAllowed: Maya has the microphone permission, so a refusal is about this moment and is tried again.
     */
    After nothingHeard(int error, long ranMs, long now, boolean micAllowed) {
        tapped = false;
        TapToTalk.State s = error == 0 ? TapToTalk.State.NOTHING_HEARD : TapToTalk.mapError(error).state;
        if (s == TapToTalk.State.MIC_DENIED && !micAllowed) return After.FIX_MICROPHONE;
        if (s == TapToTalk.State.LANGUAGE_MISSING) return After.FIX_LANGUAGE;
        boolean silent = s == TapToTalk.State.NOTHING_HEARD;
        if (silent) { // a plain silent end is not a failure: reopen at once, with no back-off
            retries.reset();
            notBefore = 0;
            return After.AGAIN;
        }
        notBefore = now + AFTER_ERROR_MS; // real errors keep their back-off
        if (retries.again(false, ranMs)) return After.AGAIN;
        return s == TapToTalk.State.NO_INTERNET ? After.NO_INTERNET
                : s == TapToTalk.State.MIC_DENIED ? After.MIC_UNAVAILABLE : After.GIVE_UP;
    }

    /** The words that count. Some recognisers show words and then give an empty final result: those stand. */
    static String words(String last, String partial) {
        String f = last == null ? "" : last.trim();
        if (!f.isEmpty()) return f;
        return partial == null ? "" : partial.trim();
    }

    /** A live call uses ChatGPT's voice only when that was chosen and Codex is signed in; else the phone's. */
    static boolean chatGpt(String chosen, boolean codexSignedIn) {
        return codexSignedIn && "chatgpt".equals(chosen);
    }
}
