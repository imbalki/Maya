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
    /** Real speech in an open part of a plain session: loud against the room this long in total. */
    static final long REAL_SPEECH_MS = 300;
    /** Shortest contiguous loud stretch that counts toward {@link #REAL_SPEECH_MS}. */
    static final long MIN_STRETCH_MS = 100;
    /** Quiet gap between two parts: words arriving while a newer part is open clear only what was before this pause. */
    static final long PAUSE_GAP_MS = 350;
    /** Loudness this close before the tap that ends listening does not count (the finger's click). */
    static final long TAP_CLICK_MS = 250;
    /** Longest gap between two loud callbacks still treated as one continuous loud stretch. */
    static final long MAX_LEVEL_STEP_MS = 100;
    /** Speech is at least this far above the learned room level, in dB. */
    static final float SPEECH_ABOVE_DB = 6.0f;
    /** Time constants (ms) for learning the room level in dB from raw onRmsChanged values. */
    private static final float TAU_FALL_MS = 130f;
    private static final float TAU_RISE_QUIET_MS = 300f;
    private static final float TAU_RISE_LOUD_SHORT_MS = 4000f;
    private static final float TAU_RISE_LOUD_LONG_MS = 700f;
    /** How long continuous loudness stays mostly out of the room level before steady noise (fan/car) pulls it up. */
    private static final long LOUD_HOLD_MS = 600;

    /** A session's failure this soon after its start, with nothing heard, is tried again. */
    static final long SESSION_QUICK_MS = 3_000;

    /** Errors a session is not to blame for (network, permission, language). */
    static boolean sessionExcuses(int error) {
        return error == 1 || error == 2 || error == 9 || error == 12 || error == 13;
    }

    private String reason, way = RUNS;
    private int runs, runsWithWords;
    private boolean restarted, counted, words, loud;
    private boolean plainSession, hadFinalWords;
    private long readyAt, beganAt, endedAt, stoppedAt;
    private boolean hasFloor;
    private float floorDb, prev1, prev2;
    private long lastLevelAt, loudRunMs, lastOpenMs;
    private boolean lastLoud, ignoreTail;
    /** Loud stretches [start, end] in the open part of a plain session. */
    private final java.util.ArrayList<long[]> loudParts = new java.util.ArrayList<>();

    void reset() {
        reason = null;
        way = RUNS;
        resumed();
    }

    /** The person paused and goes on: what was doubted stays, the next run isn't a restart. */
    void resumed() {
        runs = runsWithWords = 0;
        plainSession = false;
        hadFinalWords = false;
        stoppedAt = 0;
        clearLevels();
        clearPart();
        clearOpenSpeech();
    }

    void run(String how) {
        way = how;
        plainSession = SESSION.equals(how);
        hadFinalWords = false;
        restarted = runs++ > 0;
        counted = false;
        readyAt = 0;
        stoppedAt = 0;
        clearLevels();
        clearPart();
        clearOpenSpeech();
    }

    /** How this run listens, when known only after it was started, or when the service didn't do as asked. */
    void way(String how) {
        way = how;
        if (SESSION.equals(how)) plainSession = true;
        else if (!hadFinalWords) plainSession = false;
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

    /** Raw microphone loudness in dB (from onRmsChanged, no fixed range) at {@code now} ms. */
    void level(float db, long now) {
        if (!Float.isFinite(db)) return;
        long dt = lastLevelAt > 0 && now > lastLevelAt ? Math.min(now - lastLevelAt, MAX_LEVEL_STEP_MS) : 0;
        lastLevelAt = now;
        if (!hasFloor) {
            hasFloor = true;
            floorDb = db;
            prev1 = prev2 = db;
        } else {
            // 3-sample median keeps a single low dropout from resetting the room level.
            float med = median3(prev2, prev1, db);
            prev2 = prev1;
            prev1 = db;
            boolean medLoud = med > floorDb + SPEECH_ABOVE_DB;
            if (medLoud) loudRunMs += dt;
            else loudRunMs = 0;
            if (dt > 0) {
                float tau = med < floorDb ? TAU_FALL_MS
                        : !medLoud ? TAU_RISE_QUIET_MS
                        : loudRunMs <= LOUD_HOLD_MS ? TAU_RISE_LOUD_SHORT_MS : TAU_RISE_LOUD_LONG_MS;
                float alpha = 1f - (float) Math.exp(-dt / tau);
                floorDb += (med - floorDb) * alpha;
            }
        }
        if (db > floorDb + SPEECH_ABOVE_DB) {
            if (ignoreTail) {
                lastLoud = false;
                return;
            }
            if (lastLoud && !loudParts.isEmpty()) {
                long[] cur = loudParts.get(loudParts.size() - 1);
                if (now >= cur[1] && now - cur[1] <= MAX_LEVEL_STEP_MS) {
                    cur[1] = now;
                } else if (now > cur[1]) {
                    finishLastIfShort();
                    loudParts.add(new long[]{now, now});
                }
            } else {
                loudParts.add(new long[]{now, now});
            }
            lastLoud = true;
        } else {
            ignoreTail = false;
            if (lastLoud && !loudParts.isEmpty()) {
                long[] cur = loudParts.get(loudParts.size() - 1);
                if (cur[1] > cur[0] && now > cur[1] && now - cur[1] <= MAX_LEVEL_STEP_MS) {
                    cur[1] = now;
                }
                finishLastIfShort();
            }
            lastLoud = false;
        }
    }

    /** The tap that ends listening: loudness in the last {@link #TAP_CLICK_MS} does not count. */
    void stopAsked(long now) {
        if (stoppedAt == 0 || now < stoppedAt) stoppedAt = now;
    }

    /** Counted open speech in ms (stretches >= {@link #MIN_STRETCH_MS} before stop cutoff) in a plain session. */
    long openSpeechMs() {
        if (!plainSession) return 0;
        long cutoff = stoppedAt > 0 ? stoppedAt - TAP_CLICK_MS : Long.MAX_VALUE;
        return loudMsBefore(cutoff);
    }

    /** Learned room level in dB, or {@link Float#NaN} when no loudness values came. */
    float roomDb() {
        return hasFloor ? floorDb : Float.NaN;
    }

    /**
     * In a plain recogniser session ({@link #SESSION}), real speech was heard after the last part with final words,
     * and no words came for it yet.
     */
    boolean openSpeech() {
        return openSpeechMs() >= REAL_SPEECH_MS;
    }

    /** A segment's or a run's final words. */
    void result(String text) {
        result(text, lastLevelAt);
    }

    /** A segment's or a run's final words at {@code now} ms. */
    void result(String text, long now) {
        if (!blank(text)) {
            hadFinalWords = true;
            if (!NO_WORDS.equals(reason)) lastOpenMs = 0;
            clearAnsweredSpeech(now);
        } else {
            long open = openSpeechMs();
            if (open >= REAL_SPEECH_MS) mark(NO_WORDS);
            if (open > lastOpenMs || !NO_WORDS.equals(reason)) lastOpenMs = open;
            clearOpenSpeech();
        }
        if (words || !blank(text)) {
            if (!counted) {
                counted = true;
                runsWithWords++;
            }
            if (runsWithWords > 1 && !fed(way)) mark(MANY_RUNS);
        } else if (beganAt > 0 && (endedAt == 0 || endedAt - beganAt > SAME_MOMENT_MS)) {
            mark(NO_WORDS);
        }
        clearPart();
    }

    /** A run ended by an error or a timeout. real: not just "no words" or "nothing said". */
    void failed(boolean real) {
        if ((beganAt > 0 && endedAt == 0) || (real && words)) mark(NO_FINAL);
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

    /** For the log: how it listened, whether it doubts, open speech in ms, and learned room level in dB; never words. */
    String summary() {
        if (runs == 0) return "";
        long openMs = Math.max(openSpeechMs(), lastOpenMs);
        String why = reason != null ? reason : openSpeech() ? NO_WORDS : null;
        String room = hasFloor
                ? String.format(java.util.Locale.US, ", room %.1f dB", Math.abs(floorDb) < 0.05f ? 0f : floorDb)
                : ", room none";
        return ", way " + way + ", doubt " + (why == null ? "no" : "yes: " + why)
                + ", open speech " + openMs + " ms" + room;
    }

    /** Why the words may be incomplete; null: no reason to doubt. */
    String reason() {
        return reason;
    }

    /**
     * Asked once where the decision to send is taken: returns why the words may be incomplete (including any open
     * speech in a plain session that never got words), or null when there is no reason to doubt.
     */
    String decide() {
        if (openSpeech()) mark(NO_WORDS);
        return reason;
    }

    private long loudMsBefore(long cutoff) {
        long total = 0;
        for (long[] p : loudParts) {
            long end = Math.min(p[1], cutoff);
            long dur = end - p[0];
            if (dur >= MIN_STRETCH_MS) total += dur;
        }
        return total;
    }

    private void clearAnsweredSpeech(long now) {
        if (loudParts.isEmpty()) {
            if (lastLoud) {
                ignoreTail = true;
                lastLoud = false;
            }
            return;
        }
        long ref = now > 0 ? Math.max(now, lastLevelAt) : lastLevelAt;
        long[] last = loudParts.get(loudParts.size() - 1);
        if (ref - last[1] < PAUSE_GAP_MS) {
            for (int i = loudParts.size() - 1; i >= 1; i--) {
                if (loudParts.get(i)[0] - loudParts.get(i - 1)[1] >= PAUSE_GAP_MS) {
                    loudParts.subList(0, i).clear();
                    ignoreTail = false;
                    return;
                }
            }
        }
        boolean stillLoud = lastLoud && ref - lastLevelAt < PAUSE_GAP_MS;
        loudParts.clear();
        lastLoud = false;
        ignoreTail = stillLoud;
    }

    private void finishLastIfShort() {
        if (loudParts.isEmpty()) return;
        long[] cur = loudParts.get(loudParts.size() - 1);
        if (cur[1] - cur[0] < MIN_STRETCH_MS) {
            loudParts.remove(loudParts.size() - 1);
        }
    }

    private void mark(String why) {
        if (reason == null) reason = why;
    }

    private void clearLevels() {
        hasFloor = false;
        floorDb = prev1 = prev2 = 0f;
        lastLevelAt = 0;
        loudRunMs = 0;
        lastOpenMs = 0;
    }

    private void clearPart() {
        beganAt = endedAt = 0;
        words = loud = false;
    }

    private void clearOpenSpeech() {
        loudParts.clear();
        lastLoud = false;
        ignoreTail = false;
    }

    private static float median3(float a, float b, float c) {
        return Math.max(Math.min(a, b), Math.min(Math.max(a, b), c));
    }

    private static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
