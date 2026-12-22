package app.maya.lite

import org.json.JSONObject

/**
 * AG-1, phone test 15: the repeat check for one run's actions, used by the quick helper (per model action) and by the
 * phone tools for every agent (per tool call). Pure, so its rules are unit-tested.
 *
 * Phone test 15 (Keep note, 3 of 3 failed): the helper tapped Keep's already-focused Title field 6 times ("NOTHING
 * CHANGED"); the old check then stopped the run and also refused the next, different action (typing the note), and the
 * run ended with no reply. Calculator: the helper went C, 1, C, 1… about 30 times. So:
 * - repeats are counted per exact action (the same tool on the same target); a different action always goes ahead
 *   and starts its own count;
 * - the same action more than [maxInRow] times in a row is refused (nothing is done), and so is a third one in a row
 *   when the last [unchangedLimit] changed nothing on the screen;
 * - going back and forth between two actions (A, B, A, B…) [pairs] times is refused too (either of the two, until a
 *   third action comes);
 * - a refused action is not recorded, so it never counts against the next one; nothing here ends the run.
 */
class RepeatGuard @JvmOverloads constructor(
    private val maxInRow: Int,
    private val pairs: Int,
    private val unchangedLimit: Int = 0,
) {
    enum class Why { SAME, UNCHANGED, BACK_AND_FORTH }

    private val keys = ArrayList<String>()
    private val changed = ArrayList<Boolean>()

    /** Before an action: null when it may go ahead, else why it would be a loop (nothing is recorded). */
    fun check(key: String): Why? {
        val run = runOf(key)
        if (run >= maxInRow) return Why.SAME
        if (unchangedLimit > 0 && run >= unchangedLimit && (1..unchangedLimit).all { !changed[changed.size - it] }) return Why.UNCHANGED
        if (pairs > 0 && backAndForth(key)) return Why.BACK_AND_FORTH
        return null
    }

    /** After an action went ahead: [changedScreen] false when it changed nothing (or failed). */
    @JvmOverloads
    fun record(key: String, changedScreen: Boolean = true) {
        keys += key
        changed += changedScreen
        val cap = maxOf(maxInRow, 2 * pairs) + 2
        while (keys.size > cap) {
            keys.removeAt(0)
            changed.removeAt(0)
        }
    }

    /** check, then record when it may go ahead (the phone tools' use: they know nothing of the screen). */
    fun allow(key: String): Why? = check(key).also { if (it == null) record(key) }

    fun reset() {
        keys.clear()
        changed.clear()
    }

    /** How many of the newest actions in a row are [key]. */
    private fun runOf(key: String): Int {
        var n = 0
        for (i in keys.indices.reversed()) if (keys[i] == key) n++ else break
        return n
    }

    /**
     * With [key] next: is the run going back and forth? The newest 2 x [pairs] actions are two actions only, taking
     * turns (at most one pair in a row), and [key] is one of them. (Phone test 15: after "C" was refused, the model sent
     * "1", then "C" again: still the same loop, so either one is refused until something else is done.)
     */
    private fun backAndForth(key: String): Boolean {
        val n = 2 * pairs
        if (keys.size < n) return false
        val w = keys.subList(keys.size - n, keys.size)
        val two = w.toSet()
        if (two.size != 2 || key !in two) return false
        var turns = 0
        for (i in 1 until w.size) if (w[i] != w[i - 1]) turns++
        return turns >= n - 2
    }

    companion object {
        /** The quick helper: four times in a row, a third tap that changes nothing, three rounds back and forth. */
        @JvmStatic
        fun forHelper() = RepeatGuard(maxInRow = 4, pairs = 3, unchangedLimit = 2)

        /** The phone tools, for any agent: five times in a row, four rounds back and forth. */
        @JvmStatic
        fun forTools() = RepeatGuard(maxInRow = 5, pairs = 4)

        /** Starts every refusal the phone tools give (agents and the chat read it as "not done"). */
        const val TOOLS_PREFIX = "STOPPED by Maya:"

        /** What the phone tools answer for a refused repeat (the run goes on; a different action is fine). */
        @JvmStatic
        fun toolsRefusal(why: Why): String = TOOLS_PREFIX + " " + when (why) {
            Why.BACK_AND_FORTH -> "going back and forth between the same two actions looks like a loop"
            else -> "the same action again and again looks like a loop"
        } + ", so it wasn't done this time. Do something different (read_screen, another element, type if the text " +
            "box is already focused), or tell the user what's done and what's left."

        /** What the quick helper's model is told for a refused repeat (nothing was done). */
        @JvmStatic
        fun helperNote(why: Why): String = "Not done: " + when (why) {
            Why.SAME -> "you did this same step 4 times in a row."
            Why.UNCHANGED -> "this same step changed nothing the last 2 times."
            Why.BACK_AND_FORTH -> "you keep going back and forth between the same two steps."
        } + " That looks like a loop. Do something different (another label, type if a text box is focused, press " +
            "the button that finishes it), or use done and say what's done and what isn't."

        /** Told to the model when a refusal comes twice in a row: its last step, the answer. */
        const val FINAL_CALL = "Maya stopped this run: it kept repeating steps that didn't work. Reply now with done: " +
            "say what was done and what wasn't."

        /** The first line of Maya's own answer when the model gave none after a loop. */
        const val LOOP_HEAD = "I couldn't finish this: I kept repeating a step that wasn't working, so I stopped."

        /** Put before the model's answer then. */
        const val STOPPED_HEAD = "I stopped because I kept repeating a step that wasn't working.\n\n"

        /** NOTHING CHANGED after a tap on a text box that already has the focus: what the model is told. */
        @JvmStatic
        fun focusedNote(label: String): String = "The text box" + (if (label.isBlank()) "" else " \"${label.take(40)}\"") +
            " is focused and ready: don't tap it again, use type with the text now."

        /**
         * The answer when the model gave none: what Maya did (from the run's own steps, in plain words) and that the
         * task isn't finished.
         */
        @JvmStatic
        @JvmOverloads
        fun summary(task: String, actions: List<String>, head: String = LOOP_HEAD): String {
            val did = ArrayList<String>()
            for (a in actions) {
                val w = words(a) ?: continue
                if (did.lastOrNull() != w) did += w
            }
            val t = task.trim().let { if (it.length > 120) it.take(120) + "…" else it }
            return head +
                (if (did.isEmpty()) "" else "\nWhat I did: " + did.takeLast(8).joinToString(", ") + ".") +
                "\nNot done: the rest of \"" + t + "\"."
        }

        /** One step of the run (its JSON as kept) in a few plain words; null for one not worth saying. */
        @JvmStatic
        fun words(action: String): String? {
            val o = try {
                JSONObject(action)
            } catch (e: Exception) {
                return null
            }
            fun s(k: String) = o.optString(k).trim().let { if (it.length > 40) it.take(40) + "…" else it }
            return when (o.optString("action")) {
                "open_app" -> "opened ${s("name")}"
                "open_url" -> "opened a web page"
                "tap_text" -> "tapped \"${s("text")}\""
                "tap" -> if (o.has("id")) "tapped item ${o.optInt("id")}" else "tapped the screen"
                "tap_keys" -> "pressed " + (o.optJSONArray("keys")?.let { k -> (0 until k.length()).joinToString(" ") { k.optString(it) } } ?: "keys")
                "type" -> "typed \"${s("text")}\""
                "search_store" -> "searched ${s("store")}"
                "screenshot" -> "took a screenshot"
                else -> null
            }
        }
    }
}
