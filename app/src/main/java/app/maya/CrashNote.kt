package app.maya

import android.content.Context

/**
 * Phone test 19: Maya itself crashed during a run (an uncaught exception), and the chat later said "Android closed
 * Maya while the agent was working", with the run shown as done. This handler writes down what crashed before the
 * process dies (only the exception's class and the first frame in Maya's own code: no message, no personal data), so
 * the next start says "Maya hit an error and stopped this task" with that short reason (ChatHub) and marks the run
 * failed. It then hands the crash on to Android's own handler, which ends the process as before.
 */
object CrashNote {
    private const val PREFS = "maya_crash"
    private const val KEY = "reason"

    @Volatile
    private var installed = false

    /** Installs the handler once (MayaApp.onCreate). */
    @JvmStatic
    fun install(c: Context) {
        if (installed) return
        installed = true
        val app = c.applicationContext
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, describe(e)).commit()
            } catch (_: Throwable) { // (nothing may stop the crash from going on to Android)
            }
            if (before != null) before.uncaughtException(t, e)
        }
    }

    /** The reason written at the last crash, cleared once read (null: Maya didn't crash since). */
    @JvmStatic
    fun take(c: Context): String? {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val r = p.getString(KEY, null) ?: return null
        p.edit().remove(KEY).apply()
        return r.ifBlank { null }
    }

    /**
     * "PatternSyntaxException in Planner.parse": the exception's class (the deepest cause's, which says what went
     * wrong) and the first frame in Maya's own code (of any exception in the chain). Never the message.
     */
    @JvmStatic
    fun describe(e: Throwable): String {
        val chain = ArrayList<Throwable>()
        var cur: Throwable? = e
        while (cur != null && chain.size < 8 && cur !in chain) {
            chain += cur
            cur = cur.cause
        }
        val cls = chain.last().javaClass.simpleName.ifEmpty { "Error" }
        val frame = chain.asReversed().firstNotNullOfOrNull { appFrame(it.stackTrace) }
            ?: chain.firstNotNullOfOrNull { appFrame(it.stackTrace) }
        return if (frame == null) cls else "$cls in ${frameName(frame)}"
    }

    /** The first frame in Maya's own code (app.maya), not this handler's. */
    @JvmStatic
    fun appFrame(frames: Array<StackTraceElement>?): StackTraceElement? =
        frames?.firstOrNull {
            it.className.startsWith("app.maya.") && it.className != "app.maya.CrashNote" &&
                !it.className.startsWith("app.maya.CrashNote$")
        }

    /** "Planner.parse" (a Kotlin lambda's or inner class's own name stripped to its class). */
    @JvmStatic
    fun frameName(f: StackTraceElement): String {
        val simple = f.className.substringAfterLast('.').substringBefore('$')
        val method = f.methodName.substringBefore('$').ifEmpty { f.methodName }
        return "$simple.$method"
    }
}
