package app.maya.background

/**
 * Phone test 21 (ANR: "Maya approval (server) is not responding. Waited 5000ms for MotionEvent"): the main thread was
 * stuck in AccessibilityWindowInfo.getRoot() (secretScreen, from onAccessibilityEvent). Such a call waits on the other
 * app's own UI thread, for seconds when that app is busy, and the approval card's window couldn't take the touch.
 *
 * Now every walk of the windows and their items runs on a thread of its own (MayaService's window scan); the main
 * thread only asks for a scan and applies what the scan found. This class decides when a scan is posted:
 *
 * - [request] (main thread, at an event): a scan is posted once, [delayMs] later; events in between join it (a burst of
 *   window changes is one scan, and a steady stream can't put it off for ever);
 * - an event while a scan runs asks for one more after it ([end] says so), so the last change is always looked at;
 * - [deadline]: a scan's node walks stop [budgetMs] after it began (what was read so far counts).
 *
 * Pure (thread-safe), for JVM tests.
 */
class ScanThrottle(val delayMs: Long = DELAY_MS, val budgetMs: Long = BUDGET_MS) {
    private var scheduled = false
    private var running = false
    private var again = false

    /** An event came. True: post a scan now (in [delayMs]); false: one is posted already, or runs and goes again. */
    @Synchronized
    fun request(): Boolean {
        if (scheduled) return false
        if (running) {
            again = true
            return false
        }
        scheduled = true
        return true
    }

    /** The scan thread starts a scan. */
    @Synchronized
    fun begin() {
        scheduled = false
        running = true
        again = false
    }

    /** The scan thread ended a scan. True: events came meanwhile, post one more scan now. */
    @Synchronized
    fun end(): Boolean {
        running = false
        if (!again) return false
        again = false
        scheduled = true
        return true
    }

    /** Is a scan posted or running? */
    @Synchronized
    fun busy(): Boolean = scheduled || running

    /** When the walks of a scan begun at [startMs] stop. */
    fun deadline(startMs: Long): Long = startMs + budgetMs

    /** Did a scan begun at [startMs] run past its budget by [nowMs]? */
    fun over(startMs: Long, nowMs: Long): Boolean = nowMs - startMs > budgetMs

    companion object {
        /** A burst of window changes within this is one scan (ms). */
        const val DELAY_MS = 120L

        /** A scan's node walks stop after this (ms). */
        const val BUDGET_MS = 300L

        /** How long the bubble waits for the page's pop-ups before it takes the last ones read (ms). */
        const val PAGE_WAIT_MS = 120L
    }
}
