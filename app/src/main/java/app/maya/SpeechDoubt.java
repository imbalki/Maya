package app.maya;

/**
 * Whether a tapped microphone may have missed words, so that what it heard is never sent by itself. Fed with the
 * recognizer's events of one listening. Plain Java.
 */
final class SpeechDoubt {
    /** How a run listens: one session over the pauses; runs one after another; Maya's own recording, fed to them. */
    static final String SESSION = "session", RUNS = "runs", FED = "fed", FED_SESSION = "fed session";

    /** Maya's own recording is what is heard: nothing is lost between runs. */
    static boolean fed(String way) {
        return FED.equals(way) || FED_SESSION.equals(way);
    }

    static final String NO_WORDS = "speech gave no words";
    static final String MANY_RUNS = "words from more than one run";
    static final String AT_RESTART = "speech at a restart";
    static final String NO_FINAL = "last part had no final result";
    static final String LOST = "speech before the other recogniser started";
    static final String GONE = "shown words disappeared";

    /** Speech that begins this soon after a restarted run is ready may have lost its start. */
    static final long RESTART_MS = 700;
    /** A quiet session's empty first part begins and ends at the same moment. */
    static final long SAME_MOMENT_MS = 100;

    /** A session's failure this soon after its start, with nothing heard, is tried again. */
    static final long SESSION_QUICK_MS = 3_000;

    /** Errors a session is not to blame for (network, permission, language). */
    static boolean sessionExcuses(int error) {
        return error == 1 || error == 2 || error == 9 || error == 12 || error == 13;
    }

    private String reason, way = RUNS;
    private int runs, runsWithWords;
    private boolean restarted, counted, words, loud;
    private long readyAt, beganAt, endedAt;

    void reset() {
        reason = null;
        way = RUNS;
        resumed();
    }

    /** The person paused and goes on: what was doubted stays, the next run isn't a restart. */
    void resumed() {
        runs = runsWithWords = 0;
        clearPart();
    }

    void run(String how) {
        way = how;
        restarted = runs++ > 0;
        counted = false;
        readyAt = 0;
        clearPart();
    }

    /** How this run listens, when known only after it was started, or when the service didn't do as asked. */
    void way(String how) {
        way = how;
    }

    String way() {
        return way;
    }

    void ready(long now) {
        readyAt = now;
    }

    void began(long now) {
        beganAt = now;
        endedAt = 0;
        if (restarted && !fed(way) && (readyAt == 0 || now - readyAt < RESTART_MS)) mark(AT_RESTART);
    }

    void ended(long now) {
        if (beganAt > 0) endedAt = now;
    }

    void partial(String text) {
        if (!blank(text)) words = true;
    }

    /** Maya's own microphone heard something loud in this run. */
    void loud() {
        loud = true;
    }

    /** A plain session heard something loud after the last final part and has not answered it yet. */
    boolean openSessionLoud() {
        return SESSION.equals(way) && loud;
    }

    /** A segment's or a run's final words. */
    void result(String text) {
        if (words || !blank(text)) {
            if (!counted) {
                counted = true;
                runsWithWords++;
            }
            if (runsWithWords > 1 && !fed(way)) mark(MANY_RUNS);
        } else if (beganAt > 0 ? (endedAt == 0 || endedAt - beganAt > SAME_MOMENT_MS)
                : SESSION.equals(way) && loud) {
            mark(NO_WORDS);
        }
        clearPart();
    }

    /** A run ended by an error or a timeout. real: not just "no words" or "nothing said". */
    void failed(boolean real) {
        if ((beganAt > 0 && endedAt == 0) || (real && (words || openSessionLoud()))) mark(NO_FINAL);
        else if (fed(way) && loud && !words) mark(NO_WORDS);
        result("");
    }

    /** The session is over. */
    void closed() {
        if (words) mark(NO_FINAL); // (words still open: their part never got its result)
        result("");
    }

    /** Speech is in Maya's recording that the recogniser now listening cannot get. */
    void lost() {
        mark(LOST);
    }

    /** Words that were shown vanished from the recognizer's text (see ShownWords). */
    void disappeared() {
        mark(GONE);
    }

    /** Shown words that had vanished are in the text again. */
    void reappeared() {
        if (GONE.equals(reason)) reason = null;
    }

    /** For the log: how it listened and whether it doubts; empty when no run was made. */
    String summary() {
        return runs == 0 ? "" : ", way " + way + ", doubt " + (reason == null ? "no" : "yes: " + reason);
    }

    /** Why the words may be incomplete; null: no reason to doubt. */
    String reason() {
        return reason;
    }

    private void mark(String why) {
        if (reason == null) reason = why;
    }

    private void clearPart() {
        beganAt = endedAt = 0;
        words = loud = false;
    }

    private static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
