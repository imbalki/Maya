package app.maya.lite

import org.json.JSONObject

/**
 * AG-1, LM-3: the words Maya's own light helper sends a small model on this phone, and how its answers are read.
 * OpenCode's tools and instructions take about 11,000 tokens; this prompt takes a few hundred (under
 * [PROMPT_BUDGET] with the task), so a 1.7B model with an 8,192-token context has room for the screen.
 *
 * Phone test 9: one JSON object per reply in a plain action format ({"action":"tap_text","text":"7"}), read
 * leniently (the first object in the text). It needs no native tool calling, so it works the same on llama.cpp and
 * on LiteRT-LM (Gemma 4 E2B). The screen is read by Maya after every action and given to the model as a short list,
 * so item numbers always belong to the screen the model sees.
 */
object LitePrompt {
    /** The system prompt and the task together stay under this many tokens (spec: about 1,500). */
    const val PROMPT_BUDGET = 1500

    /** The screen list is cut to this many characters (about 450 tokens). */
    const val SCREEN_CHARS = 1800
    const val OLD_RESULT_CHARS = 200

    /** Steps kept in each request besides the task: the newest ones. */
    const val KEEP_STEPS = 6

    val SYSTEM = """
You are Maya's phone helper. You use an Android phone one step at a time to do the user's task.
Reply with ONE JSON object and nothing else. Actions:
{"action":"open_app","name":"Calculator"}
{"action":"tap_text","text":"7"} taps the item with this label
{"action":"tap","id":12} taps item 12 of the screen list
{"action":"type","text":"hello"} types into the text box
{"action":"back"}
{"action":"home"}
{"action":"scroll","direction":"down"}
{"action":"call","contact":"Asha"}
{"action":"send_sms","contact":"Asha","text":"On my way"}
{"action":"whatsapp","contact":"Asha","text":"On my way"}
{"action":"done","answer":"short answer for the user"}
Rules:
- After each action you get the screen as a list. Use only ids or labels from the newest list.
- To text or call someone, use send_sms, whatsapp or call. Maya asks the user first.
- If a step fails, try another way. If it is not possible, use done and say why.
- When the task is a question, find the answer on the screen, then use done with it.
""".trim()

    /**
     * AG-1: the same protocol for a capable online model (Maya's quick helper): one JSON action a reply, with a plan
     * it may keep in "plan" across steps, more of the screen, and the browser for when an app can't be used.
     */
    val SYSTEM_CLOUD = """
You are Maya, an assistant that uses the user's Android phone to do their task, one action at a time.
Reply with exactly ONE JSON object and nothing else. You may add "plan": a few words on the next steps, kept short.
Actions:
{"action":"open_app","name":"Amazon"}
{"action":"tap_text","text":"Search"} taps the item with this label (best)
{"action":"tap","id":12} taps item 12 of the newest list
{"action":"type","text":"16GB DDR4 laptop RAM","submit":true} types into the search or text box; submit presses Enter
{"action":"scroll","direction":"down"}
{"action":"find","text":"Wi-Fi"} scrolls until this text shows
{"action":"back"}
{"action":"home"}
{"action":"open_url","url":"https://www.flipkart.com/search?q=ram"}
{"action":"read_screen"}
{"action":"call","contact":"Asha"}
{"action":"send_sms","contact":"Asha","text":"On my way"}
{"action":"whatsapp","contact":"Asha","text":"On my way"}
{"action":"done","answer":"the answer for the user"}
Rules:
- After each action you get the screen (or the web page) as a list. Use only ids or labels from the newest list.
- Work in the phone's apps first: open the app and search there before you answer from what you know.
- open_app opens any installed app by its name. If it isn't installed, Maya asks the user to install it or use its web version.
- To text or call someone, use send_sms, whatsapp or call. Maya asks the user before anything is sent.
- Never sign in, never type passwords or codes, never add to cart, buy or pay unless the task asks and the user approves.
- If an app can't be used, Maya offers the user its web version: carry on there with the same actions.
- If a step fails, try another way (tap_text with other words, scroll, back). If it can't be done, use done and say why.
- For a question or a comparison, gather what you need from the screen, then use done with a short answer.
  A comparison may be a small Markdown table (item, price, where).
""".trim()

    // AG-1, PR-2 (phone test: slow steps after simple text): the quick helper's system prompt holds only the tool
    // groups the task needs. Apps and the screen always; messaging, calls, the browser and shopping on demand. The
    // parser still reads every action, so a step from a group left out still works.
    private const val CLOUD_HEAD = """You are Maya, an assistant that uses the user's Android phone to do their task, one action at a time.
Reply with exactly ONE JSON object and nothing else. You may add "plan": a few words on the next steps, kept short.
Actions:
{"action":"open_app","name":"Amazon"}
{"action":"tap_text","text":"Search"} taps the item with this label (best)
{"action":"tap","id":12} taps item 12 of the newest list
{"action":"type","text":"hello","submit":true} types into the search or text box; submit presses Enter
{"action":"scroll","direction":"down"}
{"action":"find","text":"Wi-Fi"} scrolls until this text shows
{"action":"back"}
{"action":"home"}
{"action":"read_screen"}"""
    private const val CLOUD_MESSAGING = """{"action":"send_sms","contact":"Asha","text":"On my way"}
{"action":"whatsapp","contact":"Asha","text":"On my way"}"""
    private const val CLOUD_CALLS = """{"action":"call","contact":"Asha"}"""
    private const val CLOUD_BROWSER = """{"action":"open_url","url":"https://www.flipkart.com/search?q=ram"}"""
    private const val CLOUD_DONE = """{"action":"done","answer":"the answer for the user"}
Rules:
- After each action you get the screen (or the web page) as a list. Use only ids or labels from the newest list.
- Work in the phone's apps first: open the app and search there before you answer from what you know.
- open_app opens any installed app by its name. If it isn't installed, Maya asks the user to install it or use its web version.
- Open apps (Settings, Phone, Messages, Zomato…) with open_app, never through a web page.
- Never sign in, never type passwords or codes.
- If a step fails, try another way (tap_text with other words, scroll, back). If it can't be done, use done and say why."""
    private const val RULE_SEND = "- To text or call someone, use send_sms, whatsapp or call. Maya asks the user before anything is sent."
    private const val RULE_BROWSER = "- If an app can't be used, Maya offers the user its web version: carry on there with the same actions.\n" +
        "- open_url opens a web page in Maya's own browser (only for a site that is no app on the phone)."
    private const val RULE_SHOP = """- Never add to cart, buy or pay unless the task asks and the user approves.
- For a question or a comparison, gather what you need from the screen, then use done with a short answer.
  A comparison may be a small Markdown table (item, price, where)."""

    private val NEEDS_MESSAGING = Regex("""(?i)\b(sms|text|texts|message|messages|msg|whatsapp|telegram|signal|send|reply|tell|chat|wish)\b""")
    private val NEEDS_CALLS = Regex("""(?i)\b(call|calls|dial|ring|phone him|phone her|phone them)\b""")
    private val NEEDS_BROWSER = Regex("""(?i)\b(web|browser|website|site|url|link|online|google|search for|look up|news|http|www)\b|\.(com|in|org|net)\b""")
    private val NEEDS_SHOP = Regex("""(?i)\b(buy|price|prices|cost|cheap|cheapest|compare|comparison|cart|order|shop|shopping|amazon|flipkart|myntra|meesho|deal|deals|ram|laptop|phone case)\b|₹|\brs\.?\s?\d""")

    /** Which on-demand groups a task needs (tests, and the timing log). */
    fun cloudGroups(task: String, web: Boolean = false): Set<String> {
        val out = linkedSetOf<String>()
        if (NEEDS_MESSAGING.containsMatchIn(task)) out += "messaging"
        if (NEEDS_CALLS.containsMatchIn(task)) out += "calls"
        val shop = NEEDS_SHOP.containsMatchIn(task)
        if (web || shop || NEEDS_BROWSER.containsMatchIn(task)) out += "browser"
        if (shop) out += "shopping"
        return out
    }

    /** The quick helper's system prompt for this task: the head, the groups it needs, the rules. */
    fun systemCloud(task: String, web: Boolean = false): String {
        val g = cloudGroups(task, web)
        val b = StringBuilder(CLOUD_HEAD)
        if ("browser" in g) b.append('\n').append(CLOUD_BROWSER)
        if ("calls" in g) b.append('\n').append(CLOUD_CALLS)
        if ("messaging" in g) b.append('\n').append(CLOUD_MESSAGING)
        b.append('\n').append(CLOUD_DONE)
        if ("messaging" in g || "calls" in g) b.append('\n').append(RULE_SEND)
        if ("browser" in g) b.append('\n').append(RULE_BROWSER)
        if ("shopping" in g) b.append('\n').append(RULE_SHOP)
        return b.toString()
    }

    /** A rough token count: about 4 characters a token (English text and JSON). */
    fun tokens(text: String): Int = (text.length + 3) / 4

    /** The first message: the task, with the chat before it (in words) when there is any. */
    fun taskMessage(task: String, earlier: String): String {
        val e = earlier.trim()
        return (if (e.isEmpty()) "" else "Earlier in this chat:\n" + e.takeLast(1200) + "\n\n") + "Task: " + task.trim()
    }

    /** One step taken: what the model answered (its JSON) and what happened. */
    data class Step(val action: String, val result: String)

    /**
     * The request's messages as (role, text): the system prompt, the task, the newest [KEEP_STEPS] steps (results
     * shortened), then the screen as it is now ([screen], already short; none before anything was read).
     */
    @JvmOverloads
    fun messages(
        task: String, earlier: String, steps: List<Step>, screen: String? = null, cloud: Boolean = false,
        web: Boolean = false,
    ): List<Pair<String, String>> {
        val out = mutableListOf("system" to (if (cloud) systemCloud(task, web) else SYSTEM), "user" to taskMessage(task, earlier))
        val kept = steps.takeLast(if (cloud) CLOUD_KEEP_STEPS else KEEP_STEPS)
        val screenMax = if (cloud) CLOUD_SCREEN_CHARS else SCREEN_CHARS
        val resultMax = if (cloud) CLOUD_RESULT_CHARS else OLD_RESULT_CHARS
        val title = if (web) "Web page now:\n" else "Screen now:\n"
        if (steps.size > kept.size) out += "user" to "(${steps.size - kept.size} earlier steps left out.)"
        kept.forEachIndexed { i, s ->
            out += "assistant" to s.action
            val last = i == kept.size - 1
            val r = "Result: " + cut(s.result, resultMax)
            out += "user" to if (last && screen != null) r + "\n\n" + title + cut(screen, screenMax) else r
        }
        if (kept.isEmpty() && screen != null) out += "user" to title + cut(screen, screenMax)
        return out
    }

    /** AG-1: an online model reads more of the screen and remembers more steps (it is fast and its context large). */
    const val CLOUD_SCREEN_CHARS = 6000
    const val CLOUD_RESULT_CHARS = 600
    const val CLOUD_KEEP_STEPS = 14

    fun cut(text: String, max: Int): String = if (text.length <= max) text else text.take(max) + " …(cut)"

    /** One action the model asked for: [kind] is one of [KINDS]; [args] holds its values under fixed names. */
    data class Action(val kind: String, val args: JSONObject, val answer: String = "")

    val KINDS = setOf(
        "open_app", "tap", "tap_text", "type", "back", "scroll", "read_screen", "ask_ok",
        "call", "send_sms", "whatsapp", "done", "open_url",
        // AG-1 (plan point 3): more of Maya's screen tools (QuickTools)
        "home", "find", "swipe",
    )

    /** Other words small models use for an action. */
    private val ALIASES = mapOf(
        "open" to "open_app", "launch" to "open_app", "start_app" to "open_app", "openapp" to "open_app",
        "click" to "tap", "tap_id" to "tap", "press_id" to "tap",
        "tap_label" to "tap_text", "click_text" to "tap_text", "press_text" to "tap_text", "tap_button" to "tap_text",
        "press" to "tap_text", "click_button" to "tap_text", "taptext" to "tap_text",
        "type_text" to "type", "input" to "type", "write" to "type", "enter_text" to "type",
        "go_back" to "back", "press_back" to "back",
        "go_home" to "home", "press_home" to "home", "home_screen" to "home",
        "scroll_to" to "find", "find_text" to "find", "search_screen" to "find",
        "scroll_down" to "scroll", "scroll_up" to "scroll",
        "read" to "read_screen", "look" to "read_screen", "screen" to "read_screen",
        "confirm" to "ask_ok", "ask" to "ask_ok",
        "dial" to "call", "phone" to "call", "call_contact" to "call", "make_call" to "call",
        "sms" to "send_sms", "text" to "send_sms", "send_text" to "send_sms", "message" to "send_sms",
        "send_message" to "send_sms", "sendsms" to "send_sms",
        "send_whatsapp" to "whatsapp", "whatsapp_message" to "whatsapp", "wa" to "whatsapp",
        "open_link" to "open_url", "go_to_url" to "open_url", "navigate" to "open_url", "browse" to "open_url",
        "finish" to "done", "answer" to "done", "reply" to "done", "final" to "done", "end" to "done",
    )

    fun kindOf(word: String?): String? {
        val w = word?.trim()?.lowercase()?.replace(Regex("[\\s-]+"), "_") ?: return null
        if (w.isEmpty()) return null
        return if (w in KINDS) w else ALIASES[w]
    }

    /**
     * The model's answer as an action, or null when it holds none. Small models wrap JSON in code fences, add words
     * around it, spell the action's name in other ways or put it as the object's only key ({"open_app":"Clock"}):
     * the first {...} that parses is taken. A plain answer with no JSON at all counts as done.
     */
    fun parse(answer: String): Action? {
        val text = answer.replace(Regex("(?s)<think>.*?</think>"), "").trim()
        val o = firstObject(text)
        if (o == null) {
            if (text.isNotEmpty() && !text.contains('{')) return Action("done", JSONObject(), text)
            return null
        }
        var kind = kindOf(str(o, "action", "tool", "cmd", "command", "step", "do"))
        var only: String? = null
        if (kind == null) kind = kindOf(str(o, "type"))?.takeIf { it != "type" } // {"type":"tap","id":3}
        if (kind == null) { // {"open_app":"Clock"}, {"tap":12}
            for (k in o.keys()) {
                val kk = kindOf(k) ?: continue
                kind = kk
                only = o.opt(k)?.toString()
                break
            }
        }
        if (kind == null && o.has("answer")) kind = "done"
        val kd: String = kind ?: return null
        // {"action":"press","button":"back"} (or "home")
        val pressed = str(o, "button", "key", "text")?.lowercase()
        if (kd == "tap_text" && (pressed == "back" || pressed == "home") && !o.has("id")) {
            val word = str(o, "action", "tool")?.lowercase()
            if (word == "press") return Action(pressed, JSONObject())
        }
        val a = JSONObject()
        return when (kd) {
            "open_app" -> (str(o, "name", "app", "app_name", "package", "text", "target") ?: only)
                ?.let { Action(kd, a.put("name", it)) }
            "tap" -> {
                val id = int(o, "id", "element", "index", "item", "number", "element_id") ?: only?.trim()?.toIntOrNull()
                when {
                    id != null && id >= 0 -> Action("tap", a.put("id", id))
                    int(o, "x") != null && int(o, "y") != null -> Action("tap", a.put("x", int(o, "x")).put("y", int(o, "y")))
                    else -> (str(o, "text", "label", "name", "button") ?: only?.takeIf { it.isNotBlank() })
                        ?.let { Action("tap_text", a.put("text", it)) }
                }
            }
            "tap_text" -> {
                val t = str(o, "text", "label", "name", "button", "target") ?: only
                val id = int(o, "id", "element")
                when {
                    !t.isNullOrBlank() -> Action(kd, a.put("text", t))
                    id != null -> Action("tap", a.put("id", id))
                    else -> null
                }
            }
            "type" -> (str(o, "text", "value", "message", "content", "input") ?: only)?.let {
                a.put("text", it).put("submit", o.optBoolean("submit", o.optBoolean("enter", false)))
                int(o, "id", "element")?.let { id -> a.put("id", id) }
                Action(kd, a)
            }
            "back", "read_screen", "home" -> Action(kd, a)
            "find" -> (str(o, "text", "label", "name", "target", "query") ?: only)?.takeIf { it.isNotBlank() }
                ?.let { Action(kd, a.put("text", it)) }
            // a swipe with its two points is Maya's swipe tool; without them it is a scroll that way
            "swipe" -> {
                val x1 = int(o, "x1")
                val y1 = int(o, "y1")
                val x2 = int(o, "x2")
                val y2 = int(o, "y2")
                if (x1 != null && y1 != null && x2 != null && y2 != null) {
                    Action(kd, a.put("x1", x1).put("y1", y1).put("x2", x2).put("y2", y2))
                } else {
                    val raw = (str(o, "direction", "dir", "to") ?: only ?: "").lowercase()
                    Action("scroll", a.put("direction", if (raw in setOf("up", "down", "left", "right")) raw else "down"))
                }
            }
            "open_url" -> (str(o, "url", "link", "address", "href", "text") ?: only)?.takeIf { it.startsWith("http") }
                ?.let { Action(kd, a.put("url", it)) }
            "scroll" -> {
                val raw = (str(o, "direction", "dir", "to") ?: only ?: "").lowercase()
                val word = str(o, "action", "tool")?.lowercase().orEmpty()
                val dir = when {
                    raw in setOf("up", "down", "left", "right") -> raw
                    word.endsWith("up") -> "up"
                    else -> "down"
                }
                Action(kd, a.put("direction", dir))
            }
            "ask_ok" -> (str(o, "summary", "text", "question", "message") ?: only)?.let { Action(kd, a.put("summary", it)) }
            "call" -> (str(o, "contact", "name", "to", "number", "phone", "who") ?: only)?.let { Action(kd, a.put("contact", it)) }
            "send_sms", "whatsapp" -> {
                val to = str(o, "contact", "to", "name", "number", "phone", "recipient", "who")
                val body = str(o, "text", "message", "body", "content", "msg")
                if (to.isNullOrBlank() || body.isNullOrBlank()) null else Action(kd, a.put("contact", to).put("text", body))
            }
            "done" -> Action(kd, a, (str(o, "answer", "text", "result", "message", "reply") ?: only ?: "").trim())
            else -> null
        }
    }

    private fun str(o: JSONObject, vararg keys: String): String? {
        for (k in keys) {
            if (!o.has(k) || o.isNull(k)) continue
            val v = o.opt(k)
            if (v is JSONObject || v is org.json.JSONArray) continue
            val s = v.toString().trim()
            if (s.isNotEmpty()) return s
        }
        return null
    }

    private fun int(o: JSONObject, vararg keys: String): Int? {
        for (k in keys) {
            if (!o.has(k) || o.isNull(k)) continue
            val v = o.opt(k)
            if (v is Number) return v.toInt()
            v?.toString()?.trim()?.removePrefix("#")?.toIntOrNull()?.let { return it }
        }
        return null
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

    /** What the model is told when its answer held no action it could use. */
    const val NOT_UNDERSTOOD = "Reply with one JSON object from the action list, for example {\"action\":\"tap_text\",\"text\":\"OK\"}."
}
