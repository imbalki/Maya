package app.maya.lite

import org.json.JSONObject

/**
 * AG-1, LM-3, phone test 8: the words Maya's own light helper sends a small model on this phone. OpenCode's tools
 * and instructions take about 11,000 tokens; this prompt takes a few hundred (under [PROMPT_BUDGET] with the task),
 * so a 1.7B model with an 8,192-token context has room for the screens it reads.
 */
object LitePrompt {
    /** The system prompt and tool list together stay under this many tokens (spec: about 1,500). */
    const val PROMPT_BUDGET = 1500

    /** A screen read is cut to this many characters (about 600 tokens); older ones are shortened further. */
    const val SCREEN_CHARS = 2400
    const val OLD_RESULT_CHARS = 240

    /** Steps kept in each request besides the task: the newest ones. */
    const val KEEP_STEPS = 6

    val SYSTEM = """
You are Maya's phone helper. You use an Android phone one step at a time to do the user's task.
Reply with ONE JSON object and nothing else. The tools:
{"tool":"open_app","app":"Settings"} opens an app by its name
{"tool":"read_screen"} lists what is on the screen, each item with a number
{"tool":"tap","element":12} taps item 12 of the latest read_screen
{"tool":"type","text":"hello","submit":false} types into the selected text box
{"tool":"back"} presses Back
{"tool":"ask_ok","summary":"Send 'On my way' to Sam"} asks the user before you send a message, call, pay or delete
{"tool":"done","answer":"short answer for the user"} ends the task
Rules:
- After open_app, tap, type or back, use read_screen before you tap again.
- Use only item numbers from the latest read_screen.
- Never send, call, pay or delete without ask_ok first. If the user says no, stop with done.
- If you are stuck or the task is not possible, use done and say why in plain words.
- When the task is a question, find the answer on the screen, then use done with it.
""".trim()

    /** A rough token count: about 4 characters a token (English text and JSON). */
    fun tokens(text: String): Int = (text.length + 3) / 4

    /** The first message: the task, with the chat before it (in words) when there is any. */
    fun taskMessage(task: String, earlier: String): String {
        val e = earlier.trim()
        return (if (e.isEmpty()) "" else "Earlier in this chat:\n" + e.takeLast(1200) + "\n\n") + "Task: " + task.trim()
    }

    /** One step taken: what the model answered (its JSON) and what the phone said back. */
    data class Step(val action: String, val result: String)

    /**
     * The request's messages as (role, text): the system prompt, the task, then the newest [KEEP_STEPS] steps. Only
     * the newest step's result is kept whole (up to [SCREEN_CHARS]); older ones are shortened, so the request stays
     * small however long the task runs.
     */
    fun messages(task: String, earlier: String, steps: List<Step>): List<Pair<String, String>> {
        val out = mutableListOf("system" to SYSTEM, "user" to taskMessage(task, earlier))
        val kept = steps.takeLast(KEEP_STEPS)
        if (steps.size > kept.size) out += "user" to "(${steps.size - kept.size} earlier steps left out.)"
        kept.forEachIndexed { i, s ->
            val newest = i == kept.size - 1
            out += "assistant" to s.action
            out += "user" to "Result: " + cut(s.result, if (newest) SCREEN_CHARS else OLD_RESULT_CHARS)
        }
        return out
    }

    fun cut(text: String, max: Int): String = if (text.length <= max) text else text.take(max) + " …(cut)"

    /** A tool call the model asked for. [mayaTool] is the phone tool's name in Maya (null for done). */
    data class Action(val tool: String, val mayaTool: String?, val args: JSONObject, val answer: String = "")

    /**
     * The model's answer as an action, or null when it holds none. Small models wrap JSON in code fences or add
     * words around it: the first {...} that parses is taken. A plain answer with no JSON at all counts as done.
     */
    fun parse(answer: String): Action? {
        val text = answer.replace(Regex("(?s)<think>.*?</think>"), "").trim()
        val o = firstObject(text)
        if (o == null) {
            if (text.isNotEmpty() && !text.contains('{')) return Action("done", null, JSONObject(), text)
            return null
        }
        val tool = o.optString("tool", o.optString("action", o.optString("name", ""))).trim().lowercase()
        return when (tool) {
            "open_app", "open" -> o.optString("app").takeIf { it.isNotBlank() }
                ?.let { Action("open_app", "open_app", JSONObject().put("app", it)) }
            "read_screen", "read" -> Action("read_screen", "read_screen", JSONObject())
            "tap", "click" -> {
                val a = JSONObject()
                when {
                    o.has("element") && o.optInt("element", -1) >= 0 -> a.put("element", o.optInt("element"))
                    o.has("x") && o.has("y") -> a.put("x", o.optInt("x")).put("y", o.optInt("y"))
                    else -> return null
                }
                Action("tap", "tap", a)
            }
            "type", "type_text" -> {
                if (!o.has("text")) return null
                val a = JSONObject().put("text", o.optString("text")).put("submit", o.optBoolean("submit", false))
                if (o.has("element")) a.put("element", o.optInt("element"))
                Action("type", "type_text", a)
            }
            "back" -> Action("back", "press", JSONObject().put("button", "back"))
            "ask_ok", "confirm" -> o.optString("summary").takeIf { it.isNotBlank() }
                ?.let { Action("ask_ok", "confirm", JSONObject().put("summary", it)) }
            "done", "finish", "answer" -> Action("done", null, JSONObject(), o.optString("answer", o.optString("text", "")).trim())
            else -> null
        }
    }

    private fun firstObject(text: String): JSONObject? {
        var start = text.indexOf('{')
        while (start >= 0) {
            var depth = 0
            var inString = false
            var escaped = false
            for (i in start until text.length) {
                val ch = text[i]
                if (inString) {
                    if (escaped) escaped = false
                    else if (ch == '\\') escaped = true
                    else if (ch == '"') inString = false
                    continue
                }
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            try {
                                return JSONObject(text.substring(start, i + 1))
                            } catch (e: Exception) {
                                break
                            }
                        }
                    }
                }
            }
            start = text.indexOf('{', start + 1)
        }
        return null
    }

    /** What the model is told when its answer held no tool call it could use. */
    const val NOT_UNDERSTOOD = "Reply with one JSON object from the tool list, for example {\"tool\":\"read_screen\"}."
}
