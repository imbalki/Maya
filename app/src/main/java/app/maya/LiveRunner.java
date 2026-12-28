package app.maya;

/**
 * Live voice's listening runs and held words: plain Java, no Android, for scripted tests with a clock.
 * Words stay held across recogniser runs; a final, silent end, error or rollover keeps what was heard, joined.
 */
final class LiveRunner {
    static final class Result {
        enum Kind { SEND, HOLD, ERROR, CANCELLED }

        final Kind kind;
        final String words;

        Result(Kind kind, String words) {
            this.kind = kind;
            this.words = words == null ? "" : words;
        }

        boolean send() {
            return kind == Kind.SEND;
        }

        boolean restart() {
            return kind == Kind.HOLD || kind == Kind.CANCELLED;
        }
    }

    private String held = "", partial = "";
    private long wordsAt, runStartedAt, readyAt, lastEndAt;
    private boolean finishAsked;

    void reset() {
        held = partial = "";
        wordsAt = runStartedAt = readyAt = 0;
        lastEndAt = -1;
        finishAsked = false;
    }

    /** Drop any words and end the current run's hold state (call end, pause or a card over the words). */
    void clearWords() {
        held = partial = "";
        wordsAt = 0;
        finishAsked = false;
    }

    /** Ends the current run without moving its partial into held (the caller cleared or kept it). */
    void endRun() {
        partial = "";
        finishAsked = false;
    }

    void startRun(long now) {
        partial = "";
        readyAt = 0;
        runStartedAt = now;
        finishAsked = false;
    }

    /** Returns ms from the previous run's end to this ready, or -1 if there was no previous run. */
    long onReady(long now) {
        readyAt = now;
        return lastEndAt >= 0 ? Math.max(0, now - lastEndAt) : -1;
    }

    /** New words from the current run; returns all shown words, or null when the partial did not change. */
    String onPartial(long now, String text) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty() || t.equals(partial)) return null;
        partial = t;
        wordsAt = now;
        return shown();
    }

    /** A final segment from the recogniser's segmented session: joins the held words, keeps listening. */
    String onSegment(long now, String text) {
        boolean hadPartial = !partial.isEmpty();
        String seg = LiveTurns.words(text, partial);
        if (!seg.isEmpty()) {
            held = LiveHold.join(held, seg);
            if (!hadPartial) wordsAt = now;
        }
        partial = "";
        return shown();
    }

    Result onFinal(long now, String last, long settingMs, boolean quickAnswer) {
        lastEndAt = now;
        String raw = LiveTurns.words(last, partial);
        boolean hadPartial = !partial.isEmpty();
        long oldWordsAt = wordsAt;
        String all = LiveHold.join(held, raw);
        boolean send = finishAsked || quickAnswer || !all.isEmpty() && LiveHold.due(all, now - oldWordsAt, settingMs);
        held = "";
        partial = "";
        finishAsked = false;
        wordsAt = 0;
        if (send && !all.isEmpty()) return new Result(Result.Kind.SEND, all);
        if (all.isEmpty()) return new Result(Result.Kind.HOLD, "");
        if (!hadPartial && !raw.isEmpty()) oldWordsAt = now;
        held = all;
        wordsAt = oldWordsAt == 0 ? now : oldWordsAt;
        return new Result(Result.Kind.HOLD, held);
    }

    /** A plain silent end (no match / speech timeout) is like a final with no new words. */
    Result onSilent(long now, long settingMs, boolean quickAnswer) {
        return onFinal(now, "", settingMs, quickAnswer);
    }

    /** Keeps the partial words heard so far held; false error asks for the normal back-off. */
    Result onError(long now, boolean silent, long settingMs, boolean quickAnswer) {
        lastEndAt = now;
        if (silent) return onSilent(now, settingMs, quickAnswer);
        held = LiveHold.join(held, partial);
        partial = "";
        finishAsked = false;
        return new Result(Result.Kind.ERROR, held);
    }

    Result onCancelled(long now) {
        lastEndAt = now;
        held = LiveHold.join(held, partial);
        partial = "";
        finishAsked = false;
        return new Result(Result.Kind.CANCELLED, held);
    }

    /** LISTEN_MAX_MS reached while talking: roll over and keep all words for the next run. */
    String rollover(long now) {
        lastEndAt = now;
        held = LiveHold.join(held, partial);
        partial = "";
        finishAsked = false;
        return held;
    }

    void markFinishAsked() {
        finishAsked = true;
    }

    boolean finishAsked() {
        return finishAsked;
    }

    boolean maxDue(long now) {
        return readyAt > 0 && now - readyAt >= LiveTurns.LISTEN_MAX_MS;
    }

    boolean due(long now, long settingMs, boolean quickAnswer) {
        if (!hasWords()) return false;
        return quickAnswer || LiveHold.due(shown(), now - wordsAt, settingMs);
    }

    boolean hasWords() {
        return !shown().isEmpty();
    }

    String held() {
        return held;
    }

    String partial() {
        return partial;
    }

    String shown() {
        return LiveHold.join(held, partial);
    }

    long wordsAt() {
        return wordsAt;
    }

    long runStartedAt() {
        return runStartedAt;
    }

    long readyAt() {
        return readyAt;
    }

    long lastEndAt() {
        return lastEndAt;
    }
}
