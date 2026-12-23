package app.maya.run

import java.util.concurrent.CopyOnWriteArrayList

/**
 * AG-1, r36 (phone run 29: Maya's memory grew task after task and wasn't given back: 109 MB idle at the start, 320 MB
 * idle after 17 tasks, 539 MB at the peak, on a 4 GB phone): what a run leaves behind in app-wide state is let go when
 * the run ends, whatever way it ends (done, stopped, failed, an exception). The quick helper calls [ended] in its
 * finally; Maya's Android parts add their own per-run state with [onEnded] (the phone tools' repeat checks, the last
 * screen's nodes, the out-of-sight browser page) and say how big each app-wide map is with [track].
 *
 * Kept on purpose: the Stop mark of a chat the user stopped ([RunStop], until that chat's next run: a late call from
 * a run being killed is still refused). Everything else per chat goes. Pure (no Android). JVM tests in R36MemoryTest.
 */
object RunCleanup {
    private val hooks = CopyOnWriteArrayList<Pair<String, java.util.function.Consumer<String>>>()
    private val sizes = CopyOnWriteArrayList<Pair<String, java.util.function.IntSupplier>>()

    /**
     * Adds what is let go at a run's end ([name]: one hook per name; added again, it replaces the one before, so a
     * service that connects again doesn't add it twice).
     */
    @JvmStatic
    fun onEnded(name: String, hook: java.util.function.Consumer<String>) {
        hooks.removeIf { it.first == name }
        hooks += name to hook
    }

    /** Names an app-wide map or cache for [sizes] (one per name, as [onEnded]). */
    @JvmStatic
    fun track(name: String, size: java.util.function.IntSupplier) {
        sizes.removeIf { it.first == name }
        sizes += name to size
    }

    /**
     * The run in [session] ended: its per-run state in app-wide maps goes. Safe to call more than once, and from any
     * thread; a hook that throws doesn't stop the others.
     */
    @JvmStatic
    fun ended(session: String?) {
        if (session == null) return
        quietly { app.maya.approvals.TaskIntent.end(session) }
        quietly { RunStop.release(session) }
        quietly { app.maya.approvals.Refusals.INSTANCE.clear(session) }
        quietly { app.maya.lite.MessageGuard.runStarted(session) } // (what went in the run: nothing reads it afterwards)
        for ((_, h) in hooks) quietly { h.accept(session) }
    }

    /**
     * How many entries each app-wide per-run map holds now (name → size): Maya's own and those named with [track].
     * After every run has ended, each is 0 (but the Stop marks of chats the user stopped, [RunStop.stoppedCount]).
     */
    @JvmStatic
    fun sizes(): Map<String, Int> {
        val out = LinkedHashMap<String, Int>()
        out["task intents"] = app.maya.approvals.TaskIntent.size()
        out["stop cancellers"] = RunStop.cancellerCount()
        out["refusals"] = app.maya.approvals.Refusals.INSTANCE.size()
        out["sent messages"] = app.maya.lite.MessageGuard.size()
        for ((n, s) in sizes) out[n] = try {
            s.asInt
        } catch (e: Exception) {
            -1
        }
        return out
    }

    /** One line for Maya's log: the maps that still hold something ("" when all are empty). */
    @JvmStatic
    fun leftover(): String = sizes().filterValues { it != 0 }.entries.joinToString(", ") { it.key + " " + it.value }

    private inline fun quietly(f: () -> Unit) {
        try {
            f()
        } catch (ignored: Exception) {
        }
    }
}
