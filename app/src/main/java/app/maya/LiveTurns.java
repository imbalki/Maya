package app.maya;

import java.util.ArrayDeque;

/**
 * Whose turn it is in a live voice conversation with the phone's own voice (LiveTalk): plain rules, no Android. The
 * microphone never opens while anything is being read aloud, nor just after it, so Maya can't hear itself. While the
 * agent works Maya doesn't listen, unless the person taps or a card waits for an answer. Asked again a few times a
 * second.
 */
final class LiveTurns {
    enum Do {
        NOTHING,
        /** Something is to be read: the microphone closes first (nothing had been heard yet). */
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
    enum After { AGAIN, FIX_MICROPHONE, FIX_LANGUAGE, NO_INTERNET, GIVE_UP }

    /** The loudspeaker's last sound has died away before the microphone opens. */
    static final long ECHO_GAP_MS = 500;
    /** No new words for this long: the person has finished, even if noise keeps the recogniser listening. */
    static final long PAUSE_MS = 2_500;
    /** The conversation ends after this long with nothing said by anyone. */
    static final long IDLE_MS = 2 * 60_000;
    private static final long AGAIN_MS = 300, AFTER_ERROR_MS = 1_000;

    private final ArrayDeque<String> toSay = new ArrayDeque<>();
    private final MicRules.Retries retries = new MicRules.Retries();
    private long quietSince = -1, notBefore;
    private boolean tapped;

    void say(String text) {
        if (text != null && !text.trim().isEmpty()) toSay.add(text.trim());
    }

    /** The next thing to read aloud (after {@link Do#SPEAK}). */
    String take() {
        return toSay.poll();
    }

    /**
     * What to do now. micOpen: the recogniser runs. speaking: something is being read aloud. words: it has heard some
     * in this run, sinceWordsMs ago. working: the agent is at work (or was just sent the words). cardNew: a card waits
     * that wasn't read out yet; cardWaiting: one that was.
     */
    Do next(long now, boolean micOpen, boolean speaking, boolean words, long sinceWordsMs, long pauseMs,
            boolean working, boolean cardNew, boolean cardWaiting) {
        if (speaking) {
            quietSince = -1;
            return micOpen ? Do.STOP_LISTENING : Do.NOTHING;
        }
        if (quietSince < 0) quietSince = now;
        if (micOpen) {
            if (words) return sinceWordsMs >= (pauseMs > 0 ? pauseMs : PAUSE_MS) ? Do.FINISH : Do.NOTHING;
            return cardNew || !toSay.isEmpty() ? Do.STOP_LISTENING : Do.NOTHING;
        }
        if (!toSay.isEmpty()) return Do.SPEAK; // (what the agent said before its card comes before it)
        if (cardNew) return Do.READ_CARD;
        if (now - quietSince < ECHO_GAP_MS || now < notBefore) return Do.NOTHING;
        return tapped || cardWaiting || !working ? Do.LISTEN : Do.NOTHING;
    }

    /** The person tapped the bar: over the voice, it's their turn; while they talk, they're done; else Maya listens. */
    Do tap(boolean micOpen, boolean speaking, boolean words) {
        if (micOpen) return words ? Do.FINISH : Do.NOTHING;
        tapped = true;
        notBefore = 0;
        boolean cut = speaking || !toSay.isEmpty();
        toSay.clear(); // (all of it is in the chat)
        return cut ? Do.STOP_SPEAKING : Do.NOTHING;
    }

    /** The recogniser's run brought words. */
    void heard() {
        tapped = false;
        retries.reset();
    }

    /** The recogniser's run ended after ranMs without words; error: SpeechRecognizer's, or 0 for an empty result. */
    After nothingHeard(int error, long ranMs, long now) {
        tapped = false;
        TapToTalk.State s = error == 0 ? TapToTalk.State.NOTHING_HEARD : TapToTalk.mapError(error).state;
        if (s == TapToTalk.State.MIC_DENIED) return After.FIX_MICROPHONE;
        if (s == TapToTalk.State.LANGUAGE_MISSING) return After.FIX_LANGUAGE;
        boolean silent = s == TapToTalk.State.NOTHING_HEARD;
        notBefore = now + (silent ? AGAIN_MS : AFTER_ERROR_MS);
        if (retries.again(silent, ranMs)) return After.AGAIN;
        return s == TapToTalk.State.NO_INTERNET ? After.NO_INTERNET : After.GIVE_UP;
    }

    /**
     * The words that count. Some recognisers show words and then give an empty final result: those stand as a message
     * to the chat, but a half-heard guess never answers a card.
     */
    static String words(String last, String partial, boolean cardWaiting) {
        String f = last == null ? "" : last.trim();
        if (!f.isEmpty() || cardWaiting) return f;
        return partial == null ? "" : partial.trim();
    }

    /** A live call uses ChatGPT's voice only when that was chosen and Codex is signed in; else the phone's. */
    static boolean chatGpt(String chosen, boolean codexSignedIn) {
        return codexSignedIn && "chatgpt".equals(chosen);
    }
}
