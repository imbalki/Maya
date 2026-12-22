package app.maya.lite

/**
 * AG-1, phone test 20: a run the user stopped showed "11 tool calls ✓" and no reply, as if it had finished. A stopped
 * run now says so: the chat's step log shows "Stopped" (not ✓), and one line says what was done before the stop. The
 * quick helper writes that line from its own steps ([step], [line]); for any other agent the chat counts the steps
 * ([fallback]). Pure, for JVM tests.
 */
object StopNote {
    /** What one step did, in a few words ("opened Keep", "typed “Maya test 20”"), or null for one not worth saying. */
    @JvmStatic
    fun step(kind: String, name: String?, text: String?, contact: String?, label: String?): String? = when (kind) {
        "open_app" -> name?.trim()?.takeIf { it.isNotEmpty() }?.let { "opened " + AppFinder.displayName(it) }
        "open_url" -> "opened a page"
        "type" -> text?.trim()?.takeIf { it.isNotEmpty() }?.let { "typed \u201C" + cut(it, 40) + "\u201D" }
        "tap", "tap_text" -> (label ?: text)?.trim()?.takeIf { it.isNotEmpty() }?.let { "tapped " + cut(it, 30) }
        "call" -> contact?.trim()?.takeIf { it.isNotEmpty() }?.let { "started a call to $it" }
        "send_sms", "whatsapp" -> contact?.trim()?.takeIf { it.isNotEmpty() }?.let { "worked on a message to $it" }
        "search_store" -> "searched a store"
        "add_row" -> "added a price to the table"
        "screenshot" -> "took a screenshot"
        // AG-1, phone test 21
        "screenshot_region" -> "took a screenshot of part of the screen"
        "compose_mail" -> "opened a new mail in Gmail"
        "keep_note" -> "made a Keep note"
        else -> null
    }

    /**
     * The line after a stop: "Stopped. Before that, Maya opened Keep, tapped Take a note and typed “Maya test 20”."
     * (the last three things done); "" when nothing was done.
     */
    @JvmStatic
    fun line(steps: List<String?>): String {
        val done = steps.filterNotNull().filter { it.isNotBlank() }
        if (done.isEmpty()) return ""
        val last = done.takeLast(3).fold(mutableListOf<String>()) { acc, s -> if (acc.lastOrNull() != s) acc += s; acc }
        val said = if (last.size == 1) last[0] else last.dropLast(1).joinToString(", ") + " and " + last.last()
        val more = if (done.size > last.size) " (the last of ${done.size} steps)" else ""
        return "Stopped. Before that, Maya $said$more. Nothing else was done."
    }

    /** For any agent: the chat's line after a stop with [steps] steps and no reply. Null with none. */
    @JvmStatic
    fun fallback(steps: Int): String? = when {
        steps <= 0 -> null
        steps == 1 -> "Stopped after 1 step, before the task was finished."
        else -> "Stopped after $steps steps, before the task was finished."
    }

    private fun cut(s: String, n: Int): String {
        val one = s.replace(Regex("""\s+"""), " ").trim()
        return if (one.length <= n) one else one.take(n - 1).trimEnd() + "\u2026"
    }
}
