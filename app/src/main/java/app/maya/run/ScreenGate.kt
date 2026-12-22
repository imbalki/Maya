package app.maya.run

/**
 * PC-5, phone test 13: the screen tools need Maya's accessibility service. With it not connected (switched off,
 * reported as malfunctioning, or still starting) a tap "succeeded" in a few milliseconds and nothing happened on the
 * phone (8 taps on Calculator, unchanged). Now every screen tool refuses at once with [NOT_CONNECTED], the quick
 * helper ends its task with [CHAT_TEXT], and the chat tells the user how to turn the service back on. Pure, so the
 * rule is unit-tested.
 */
object ScreenGate {
    /** How a refusal starts (the quick helper and the chat look for it). */
    const val PREFIX = "ERROR: Maya's accessibility service isn't connected"

    /** What a screen tool answers when the service isn't connected (read by agents and the quick helper). */
    const val NOT_CONNECTED = "$PREFIX, so Maya can't see or touch the screen. Nothing was done. Don't try other " +
        "screen steps: tell the user to open Settings, then Accessibility, then Maya, and turn it on (if it says " +
        "it's malfunctioning, turn it off and on again)."

    /** UX-8: the chat's words to the user (plain, with the way to fix it). */
    const val CHAT_TEXT = "Maya's accessibility service isn't connected, so I couldn't touch the screen and nothing " +
        "was done. To fix it: open Settings, then Accessibility, then Maya, and turn it on. If it says it's " +
        "malfunctioning, turn it off and on again, then send your message again."

    /** The tools that read or touch the screen through the accessibility service. */
    @JvmField
    val SCREEN_TOOLS: Set<String> = setOf(
        "read_screen", "tap", "long_press", "type_text", "scroll", "swipe", "press", "open_app", "screenshot",
        "point_out", "wait_for", "do_steps", "collect", "find", "routine",
    )

    /** The answer for [tool] when the service is [connected] or not: null when the tool may run. */
    @JvmStatic
    fun refusal(tool: String, connected: Boolean): String? =
        if (!connected && tool in SCREEN_TOOLS) NOT_CONNECTED else null

    /**
     * PC-5, phone test 13 (the quick helper was told the service wasn't connected while it was): is the service
     * connected now? [check] asks the live service; when it says no, it is asked again every [STEP_MS] for up to
     * [waitMs] (a service that is starting, or was just started again, connects within a moment). Pure.
     */
    @JvmStatic
    fun connectedNow(check: java.util.function.BooleanSupplier, waitMs: Long, sleep: java.util.function.LongConsumer): Boolean {
        if (check.asBoolean) return true
        var waited = 0L
        while (waited < waitMs) {
            sleep.accept(STEP_MS)
            waited += STEP_MS
            if (check.asBoolean) return true
        }
        return false
    }

    /** How often [connectedNow] asks again. */
    const val STEP_MS = 250L

    /** Is this tool answer the refusal above? */
    @JvmStatic
    fun isNotConnected(answer: String?): Boolean = answer != null && answer.trim().startsWith(PREFIX)
}
