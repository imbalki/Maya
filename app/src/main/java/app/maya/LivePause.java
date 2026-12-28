package app.maya;

/**
 * Live voice's task pause and silence watchdog: plain rules, no Android. The person taking control pauses the task
 * only while its run is still at work; when the run ends (done, failed or stopped) while paused, the pause is cleared
 * so the microphone listens again, whichever of the two events arrived first. The watchdog counts silence only while
 * live voice is really listening: a paused task, a held call, speech, work under way or a waiting card never count.
 */
final class LivePause {
    private LivePause() {
    }

    /** Whether taking control pauses the task now: not when its run has already ended. */
    static boolean pauseOnTakeover(boolean runRunning) {
        return runRunning;
    }

    /** Whether a run ending clears the live task pause: yes while paused, muted or still in the person's control. */
    static boolean clearOnRunEnd(boolean taskPaused, boolean muted, boolean handBack) {
        return taskPaused || muted || handBack;
    }

    /** Whether silence counts towards the idle ending of live voice: only while really listening and nothing else is on. */
    static boolean countsSilence(boolean listening, boolean taskPaused, boolean held, boolean speaking,
                                 boolean working, boolean cardWaiting) {
        return listening && !taskPaused && !held && !speaking && !working && !cardWaiting;
    }
}
