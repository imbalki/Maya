package app.maya.lite

import org.json.JSONArray
import org.json.JSONObject

/**
 * AG-1, phone test 14 (the quick helper on DeepSeek V4.1 Flash answered with its tool call written as text, in
 * DeepSeek's DSML markup, and Maya showed that markup as the final answer): a tool call a model wrote as text, in one
 * of the formats models are trained on, read as Maya's own JSON action ({"action":"tap","id":12}).
 *
 * Formats read:
 * - DeepSeek DSML: `<｜DSML｜function_calls><｜DSML｜invoke name="tap"><｜DSML｜parameter name="id" string="false">12
 *   </｜DSML｜parameter></｜DSML｜invoke>` (also with plain bars, and `<|DSML|calls>`)
 * - XML invokes without DSML: `<invoke name="tap"><parameter name="id">12</parameter></invoke>`
 * - DeepSeek's own tokens: `<｜tool▁calls▁begin｜><｜tool▁call▁begin｜>function<｜tool▁sep｜>tap` and the arguments as
 *   JSON (in a ```json fence or not), up to `<｜tool▁call▁end｜>`; also `…tool▁call▁begin｜>tap<｜tool▁sep｜>{…}`
 * - Hermes / Qwen: `<tool_call>{"name":"tap","arguments":{"id":12}}</tool_call>`
 * - Qwen XML: `<function=tap><parameter=id>12</parameter></function>`
 * - OpenAI-style JSON as text: {"name":"tap","arguments":{…}}, {"function":{"name":…,"arguments":"{…}"}},
 *   {"tool_calls":[…]} ([flatten])
 *
 * Only the first call is taken (one action a step). Pure, for JVM tests.
 */
object ToolCallText {
    /** What the model is told when its reply was a tool call in a text format Maya couldn't read (asked once). */
    const val RETRY = "Your reply was a tool call written as text in a format Maya can't read. Reply with ONE JSON " +
        "object from the action list and nothing else, for example {\"action\":\"tap_text\",\"text\":\"OK\"}."

    /** The step's own line in the request when the model's reply was such markup (the markup isn't sent back). */
    const val PLACEHOLDER = "(a tool call written as text, not a JSON action)"

    /** The chat's words when the model kept answering that way. */
    const val GAVE_UP = "The model answered in a format Maya can't read. Try another model in Settings, under Quick helper."

    /** A tool call written as text, in any of the formats above. */
    private val CALLS = Regex(
        """(?i)<\s*/?\s*[|｜]\s*DSML\s*[|｜]|[|｜]\s*tool[▁_ ]?calls?[▁_ ]?(begin|end)|[|｜]\s*tool[▁_ ]?sep\s*[|｜]|""" +
            """<\s*/?\s*tool_calls?\s*>|<\s*function\s*=|<\s*/?\s*function_calls\s*>|<\s*invoke\s+name\s*=""",
    )

    /** A model's special token left in its words (`<|im_end|>`, `<｜end▁of▁sentence｜>`): taken out, no call. */
    private val SPECIAL = Regex("""<\s*/?\s*[|｜][^<>\n]{0,60}[|｜]\s*>""")

    /** Any special token or tag a model may leave in its text (`<|…|>`, `<｜…｜>`, `<tool_call>`…). */
    private val TOKENS = Regex(
        """<\s*/?\s*[|｜][^<>\n]{0,60}[|｜]?\s*>|<\s*/?\s*(tool_calls?|function_calls|tool_response)\s*>|""" +
            """</?\s*(invoke|parameter)\b[^>]*>|<\s*/?\s*function(\s*=[^>]*)?>|<\s*/?\s*parameter\s*=[^>]*>""",
        RegexOption.IGNORE_CASE,
    )

    /** Does [text] hold a tool call written as text? */
    @JvmStatic
    fun has(text: String?): Boolean = text != null && CALLS.containsMatchIn(text)

    /** Does [text] hold a model's special token (or any markup [clean] takes out)? */
    @JvmStatic
    fun hasMarkup(text: String?): Boolean = text != null && (has(text) || SPECIAL.containsMatchIn(text))

    /**
     * [text] without any markup or special token (for words shown to the user). A reply that held only markup is
     * empty afterwards.
     */
    @JvmStatic
    fun clean(text: String): String {
        if (!text.contains('<')) return text
        var t = text
        // a whole call goes, arguments and all (its words aren't an answer)
        t = Regex("""(?is)<\s*[|｜]\s*DSML\s*[|｜]\s*(function_)?calls\s*>.*?(<\s*/\s*[|｜]\s*DSML\s*[|｜]\s*(function_)?calls\s*>|$)""").replace(t, " ")
        t = Regex("""(?is)<\s*[|｜]\s*tool[▁_]calls[▁_]begin\s*[|｜]\s*>.*?(<\s*[|｜]\s*tool[▁_]calls[▁_]end\s*[|｜]\s*>|$)""").replace(t, " ")
        t = Regex("""(?is)<\s*tool_call\s*>.*?(<\s*/\s*tool_call\s*>|$)""").replace(t, " ")
        t = Regex("""(?is)<\s*function\s*=.*?(<\s*/\s*function\s*>|$)""").replace(t, " ")
        t = Regex("""(?is)<\s*invoke\s+name\s*=.*?(<\s*/\s*invoke\s*>|$)""").replace(t, " ")
        t = TOKENS.replace(t, " ")
        return t.replace(Regex("[ \\t]{2,}"), " ").replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    /** The first tool call in [text] as Maya's action JSON ({"action":name, …arguments}), or null. */
    @JvmStatic
    fun extract(text: String?): JSONObject? {
        if (text == null) return null
        val t = norm(text)
        return dsml(t) ?: deepseek(t) ?: hermes(t) ?: qwen(t)
    }

    /** Bars and DeepSeek's word separator in one form: `<｜tool▁sep｜>` reads `<|tool_sep|>`. */
    private fun norm(text: String): String = text.replace('｜', '|').replace('▁', '_')

    // ------------------------------------------------------------------ DSML and XML invokes

    private val INVOKE = Regex("""(?is)<\s*(?:\|\s*DSML\s*\|\s*)?invoke\s+name\s*=\s*["']?([\w.\-]+)["']?\s*>(.*?)(?:<\s*/\s*(?:\|\s*DSML\s*\|\s*)?invoke\s*>|(?=<\s*(?:\|\s*DSML\s*\|\s*)?invoke\s)|$)""")
    private val PARAM = Regex("""(?is)<\s*(?:\|\s*DSML\s*\|\s*)?parameter\s+name\s*=\s*["']?([\w.\-]+)["']?([^>]*)>(.*?)(?:<\s*/\s*(?:\|\s*DSML\s*\|\s*)?parameter\s*>|(?=<\s*(?:\|\s*DSML\s*\|\s*)?(?:parameter|/?invoke)\b)|$)""")

    private fun dsml(t: String): JSONObject? {
        val m = INVOKE.find(t) ?: return null
        val args = JSONObject()
        for (p in PARAM.findAll(m.groupValues[2])) {
            val json = Regex("""(?i)string\s*=\s*["']?false""").containsMatchIn(p.groupValues[2])
            args.put(p.groupValues[1], value(p.groupValues[3], json))
        }
        // a body that is a JSON object (no parameter tags): the arguments themselves
        if (args.length() == 0) firstJson(m.groupValues[2])?.let { o -> for (k in o.keys()) args.put(k, o.get(k)) }
        return action(m.groupValues[1], args)
    }

    // ------------------------------------------------------------------ DeepSeek's own tool-call tokens

    private val DS_CALL = Regex("""(?is)<\s*\|\s*tool_call_begin\s*\|\s*>(.*?)(?:<\s*\|\s*tool_calls?_end\s*\|\s*>|$)""")
    // (only the outer token, with no call token inside it)
    private val DS_CALLS = Regex("""(?is)<\s*\|\s*tool_calls_begin\s*\|\s*>(.*?)(?:<\s*\|\s*tool_calls?_end\s*\|\s*>|$)""")
    private val DS_SEP = Regex("""(?i)<\s*\|\s*tool_sep\s*\|\s*>""")

    private fun deepseek(t: String): JSONObject? {
        val body = (DS_CALL.find(t) ?: DS_CALLS.find(t))?.groupValues?.get(1)?.trim() ?: return null
        val parts = DS_SEP.split(body, 3).map { it.trim() }
        val name: String
        val rest: String
        if (parts.size >= 2 && parts[0].equals("function", ignoreCase = true)) {
            // function<sep>tap\n```json\n{…}\n```
            val after = parts.drop(1).joinToString("\n")
            name = after.lineSequence().first().trim().substringBefore('{').trim()
            rest = after.substringAfter(name, "")
        } else if (parts.size >= 2) {
            name = parts[0]
            rest = parts.drop(1).joinToString("\n")
        } else {
            name = body.trim().substringBefore('{').substringBefore('\n').trim()
            rest = body.substringAfter(name, "")
        }
        if (name.isEmpty()) return null
        return action(name, firstJson(rest) ?: JSONObject())
    }

    // ------------------------------------------------------------------ <tool_call>{…}</tool_call>

    private val HERMES = Regex("""(?is)<\s*tool_calls?\s*>(.*?)(?:<\s*/\s*tool_calls?\s*>|$)""")

    private fun hermes(t: String): JSONObject? {
        val body = HERMES.find(t)?.groupValues?.get(1) ?: return null
        val o = firstJson(body)
        if (o != null) return flatten(o)
        // <tool_call>tap {"id":12}</tool_call>
        val name = body.trim().substringBefore('{').trim().takeIf { it.matches(Regex("[\\w.\\-]+")) } ?: return null
        return action(name, JSONObject())
    }

    // ------------------------------------------------------------------ <function=tap><parameter=id>12</parameter>

    private val QWEN = Regex("""(?is)<\s*function\s*=\s*["']?([\w.\-]+)["']?\s*>(.*?)(?:<\s*/\s*function\s*>|$)""")
    private val QWEN_PARAM = Regex("""(?is)<\s*parameter\s*=\s*["']?([\w.\-]+)["']?\s*>(.*?)(?:<\s*/\s*parameter\s*>|(?=<\s*parameter\s*=)|(?=<\s*/\s*function)|$)""")

    private fun qwen(t: String): JSONObject? {
        val m = QWEN.find(t) ?: return null
        val args = JSONObject()
        for (p in QWEN_PARAM.findAll(m.groupValues[2])) args.put(p.groupValues[1], value(p.groupValues[2], false))
        return action(m.groupValues[1], args)
    }

    // ------------------------------------------------------------------ JSON shapes

    /**
     * An OpenAI-style call written as JSON, as Maya's action: {"name":"tap","arguments":{"id":12}} (arguments may be a
     * JSON string), {"function":{…}}, {"tool_calls":[…]}. Anything else comes back as it is.
     */
    @JvmStatic
    fun flatten(o: JSONObject): JSONObject {
        if (o.has("action")) return o
        o.optJSONArray("tool_calls")?.optJSONObject(0)?.let { return flatten(it) }
        o.optJSONObject("function")?.let { f ->
            val name = f.optString("name").trim()
            if (name.isNotEmpty()) return action(name, argsOf(f))
        }
        val name = (if (o.opt("name") is String) o.optString("name") else "").trim()
        if (name.isNotEmpty() && LitePrompt.kindOf(name) != null &&
            listOf("arguments", "parameters", "args", "input", "params").any { o.has(it) }) {
            return action(name, argsOf(o))
        }
        return o
    }

    private fun argsOf(o: JSONObject): JSONObject {
        for (k in listOf("arguments", "parameters", "args", "input", "params")) {
            when (val v = o.opt(k)) {
                is JSONObject -> return v
                is String -> firstJson(v)?.let { return it }
            }
        }
        return JSONObject()
    }

    /** {"action":name, …args}; a tool named for no action whose arguments hold "action" is taken as those arguments. */
    private fun action(name: String, args: JSONObject): JSONObject {
        val n = name.trim().substringAfterLast('.').removePrefix("functions_")
        if (LitePrompt.kindOf(n) == null && args.has("action")) return args
        val out = JSONObject().put("action", n)
        for (k in args.keys()) if (k != "action") out.put(k, args.get(k))
        return out
    }

    /** A parameter's value: JSON (a number, true, an object) where the markup says so, else its text. */
    private fun value(raw: String, json: Boolean): Any {
        val v = raw.trim()
        if (json) {
            try {
                return JSONArray("[$v]").get(0)
            } catch (e: Exception) {
            }
        }
        return v
    }

    /** The first JSON object in [s] that parses, or null. */
    private fun firstJson(s: String): JSONObject? {
        var start = s.indexOf('{')
        while (start >= 0) {
            var depth = 0
            var inString = false
            var escaped = false
            for (i in start until s.length) {
                val ch = s[i]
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
                                return JSONObject(s.substring(start, i + 1))
                            } catch (e: Exception) {
                                break
                            }
                        }
                    }
                }
            }
            start = s.indexOf('{', start + 1)
        }
        return null
    }
}
