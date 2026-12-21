package app.maya

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/**
 * PC-5, phone test 13: while Maya's accessibility service starts, a watchdog checks that the main thread answers.
 * When it hasn't for [BLOCKED_MS], the main thread's stack is logged (tag "Maya"), once per block, so the next
 * phone test's logcat names what held it. It only logs; it changes nothing.
 */
object StartupWatchdog {
    const val BLOCKED_MS = 3_000L

    @Volatile
    private var until = 0L

    /** Watches the main thread for [forMs] from now (a later call extends it; one watcher at a time). */
    @JvmStatic
    fun watch(main: Handler, forMs: Long) {
        val end = SystemClock.uptimeMillis() + forMs
        val running = until > SystemClock.uptimeMillis()
        until = maxOf(until, end)
        if (running) return
        Thread({
            var reported = false
            while (SystemClock.uptimeMillis() < until) {
                val seen = java.util.concurrent.atomic.AtomicBoolean(false)
                val asked = SystemClock.uptimeMillis()
                main.postAtFrontOfQueue { seen.set(true) }
                while (!seen.get() && SystemClock.uptimeMillis() - asked < BLOCKED_MS) sleep(100)
                if (!seen.get()) {
                    if (!reported) {
                        reported = true
                        val t = Looper.getMainLooper().thread
                        val stack = t.stackTrace.joinToString("\n") { "    at $it" }
                        Log.w("Maya", "startup: the main thread hasn't answered for ${BLOCKED_MS / 1000} s:\n$stack")
                    }
                    while (!seen.get() && SystemClock.uptimeMillis() < until + 30_000) sleep(200) // (until it answers)
                } else {
                    reported = false
                }
                sleep(1_000)
            }
        }, "maya-watchdog").apply { isDaemon = true }.start()
    }

    private fun sleep(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
        }
    }
}
