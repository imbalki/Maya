package app.maya.lite

/**
 * AG-1, phone test 11 (8 of 40 steps re-opened Amazon or the browser in a loop): the quick helper's loop check. The
 * same app or link opened a third time is not opened again, and the same screen after three steps in a row is
 * pointed out; either way the model is told to try something else or move on. Pure.
 */
class LoopGuard(private val limit: Int = 3) {
    private val opened = HashMap<String, Int>()
    private var lastScreen: String? = null
    private var sameScreens = 0

    /** Times the model was told it is going round in a loop (many of them: it is asked for its answer). */
    var nudges = 0
        private set

    /** Before open_app or open_url: null when it may go ahead, else what the model is told instead (nothing opened). */
    fun beforeOpen(kind: String, target: String): String? {
        val key = key(kind, target) ?: return null
        val n = opened[key] ?: 0
        if (n >= limit - 1) {
            nudges++
            return "Not opened: you opened ${target.trim()} $n times already, which looks like a loop. Use what you " +
                "found there (put it in your notes), go on to the next app or site, or use done with what you have."
        }
        opened[key] = n + 1
        return null
    }

    /** After a step, with the screen (or page) it left: a note for the model when it is the same screen [limit] times. */
    fun afterStep(screen: String?): String? {
        val s = screen?.trim().orEmpty()
        if (s.isEmpty()) return null
        if (s == lastScreen) sameScreens++ else {
            lastScreen = s
            sameScreens = 1
        }
        if (sameScreens < limit) return null
        nudges++
        sameScreens = 0
        return SAME_SCREEN
    }

    /** AG-1, phone test 15: the run moved on to the next store: the loops so far no longer count. */
    fun reset() {
        nudges = 0
        sameScreens = 0
        lastScreen = null
    }

    /** Many loops: the run should give its answer now. */
    val stuck: Boolean get() = nudges >= STUCK

    companion object {
        const val STUCK = 6
        const val SAME_SCREEN = "The screen hasn't changed in your last 3 steps: that isn't working. Try another way " +
            "(another label, scroll, back), go on to the next app or site, or use done with what you have."

        /** What counts as the same app or link: the app's name as Maya compares names, a link without its #part. */
        @JvmStatic
        fun key(kind: String, target: String): String? = when (kind) {
            "open_app" -> LiteScreen.norm(target).takeIf { it.isNotEmpty() }?.let { "app:$it" }
            "open_url" -> target.trim().substringBefore('#').trimEnd('/').lowercase().takeIf { it.isNotEmpty() }?.let { "url:$it" }
            else -> null
        }
    }
}
