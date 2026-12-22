package app.maya.ui

/**
 * UX-4, phone test 12: the bubble's "Using your phone" line stayed a few seconds after a run ended and covered the app
 * (the Calculator's display). Now it goes the moment the run ends, and while Maya works it is short: only the step,
 * cut to a few words, and only for a moment after each step. Pure, so it is unit-tested; Bubble and ControlIndicator
 * use it.
 */
object PillRules {
    /** How long a step on the phone shows in the pill (ms). */
    const val STEP_MS = 3_000L

    /** The most characters the working line shows. */
    const val MAX_CHARS = 26

    /**
     * Does the step taken at [activityAt] still show at [now]? Not after [windowMs], and never once the run ended
     * after it ([running] false and [runEndedAt] at or after the step).
     */
    @JvmStatic
    fun stepShows(activityAt: Long, now: Long, windowMs: Long, running: Boolean, runEndedAt: Long): Boolean {
        if (activityAt <= 0L || now - activityAt >= windowMs) return false
        if (!running && runEndedAt >= activityAt) return false
        return true
    }

    /** The working line: the step alone, cut to [max] characters (null: nothing to show). */
    @JvmStatic
    @JvmOverloads
    fun workingText(step: String?, max: Int = MAX_CHARS): String? {
        val s = step?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        if (s.isEmpty()) return null
        if (s.length <= max) return s
        return s.take(max - 1).trimEnd() + "…"
    }

    /**
     * Does "Using your phone" (the bubble's working state and its notification) end now? At once when the run ended
     * after the last phone step; after [idleMayaMs] when every agent moved on to other work; after [idleOutsideMs]
     * for a session outside Maya that only shows its steps.
     */
    @JvmStatic
    fun controlEnds(runEnded: Boolean, movedOn: Boolean, mayaRunning: Boolean, idleMs: Long, idleMayaMs: Long, idleOutsideMs: Long): Boolean =
        runEnded || (movedOn && idleMs > idleMayaMs) || (!mayaRunning && idleMs > idleOutsideMs)
}
