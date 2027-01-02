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

    private String held = "", partial = "", reportedPartial = "";
    private long wordsAt, runStartedAt, readyAt, lastEndAt;
    private boolean finishAsked;
    private boolean exactAudio, serviceSpeaking;
    private long speechAt, textAt;

    void reset() {
        clearWords();
        wordsAt = runStartedAt = readyAt = 0;
        lastEndAt = -1;
        finishAsked = false;
    }

    /** Drop any words and end the current run's hold state (call end, pause or a card over the words). */
    void clearWords() {
        held = partial = reportedPartial = "";
        wordsAt = speechAt = textAt = 0;
        serviceSpeaking = false;
        finishAsked = false;
    }

    /** Ends the current run without moving its partial into held (the caller cleared or kept it). */
    void endRun() {
        partial = reportedPartial = "";
        serviceSpeaking = false;
        finishAsked = false;
    }

    void startRun(long now) {
        partial = reportedPartial = "";
        exactAudio = serviceSpeaking = false;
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
        if (t.equals(reportedPartial)) return null;
        reportedPartial = t;
        wordsAt = now;
        if (!t.isEmpty()) {
            partial = t;
            textAt = now;
        }
        return shown();
    }

    /** A final segment from the recogniser's segmented session: joins the held words, keeps listening. */
    String onSegment(long now, String text) {
        boolean hadPartial = !partial.isEmpty();
        String seg = LiveTurns.words(text, partial);
        if (!seg.isEmpty()) {
            held = join(seg);
            if (!hadPartial || !seg.equals(partial)) wordsAt = now;
            textAt = now;
        }
        partial = reportedPartial = "";
        return shown();
    }

    Result onFinal(long now, String last, long settingMs, boolean quickAnswer) {
        return finish(now, last, settingMs, quickAnswer, true, false);
    }

    Result onLiveFinal(long now, String last, long settingMs, boolean quickAnswer, boolean maySend) {
        return finish(now, last, settingMs, quickAnswer, maySend, true);
    }

    private Result finish(long now, String last, long settingMs, boolean quickAnswer, boolean maySend, boolean live) {
        lastEndAt = now;
        String raw = LiveTurns.words(last, partial);
        if (!raw.isEmpty()) {
            if (partial.isEmpty() || live && !raw.equals(partial)) wordsAt = now;
            if (last != null && !last.trim().isEmpty()) textAt = now;
        }
        String all = join(raw);
        boolean send = finishAsked || maySend && (live
                ? !serviceSpeaking && (quickAnswer && speechAt <= textAt || liveDue(now, all, settingMs) && speechAt <= textAt)
                : quickAnswer || !all.isEmpty() && LiveHold.due(all, now - wordsAt, settingMs));
        serviceSpeaking = false;
        partial = reportedPartial = "";
        finishAsked = false;
        if (send && !all.isEmpty()) {
            clearWords();
            return new Result(Result.Kind.SEND, all);
        }
        held = all;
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
        held = join(partial);
        endRun();
        return new Result(Result.Kind.ERROR, held);
    }

    Result onCancelled(long now) {
        lastEndAt = now;
        held = join(partial);
        endRun();
        return new Result(Result.Kind.CANCELLED, held);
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

    void exactAudio(boolean on) {
        exactAudio = on;
    }

    void onSpeech(long now) {
        speechAt = Math.max(speechAt, now);
    }

    void serviceSpeech(boolean began, long now) {
        if (began || serviceSpeaking) onSpeech(now);
        serviceSpeaking = began;
    }

    long activityAt() {
        return Math.max(wordsAt, speechAt);
    }

    boolean activeSpeech(long now) {
        return serviceSpeaking || speechAt > 0 && now - speechAt < 200;
    }

    boolean needsText() {
        return speechAt > textAt;
    }

    boolean readyToFinish(long now, long settingMs) {
        return (hasWords() || needsText()) && liveDue(now, shown(), settingMs);
    }

    boolean mayRollOver(long now) {
        return !exactAudio && !hasWords() && !needsText() && !activeSpeech(now);
    }

    /** A quiet, drained finish with no new words completed the recogniser's attempt. */
    void finishedDecoding() {
        textAt = Math.max(textAt, speechAt);
    }

    private boolean liveDue(long now, String words, long settingMs) {
        return !serviceSpeaking && now - activityAt() >= LiveHold.quietMs(words, settingMs);
    }

    private String join(String next) {
        if (!exactAudio) return LiveHold.join(held, next);
        if (held.isEmpty()) return next;
        return next.isEmpty() ? held : held + " " + next;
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
        return join(partial);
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
