package app.maya.lite

import org.json.JSONArray
import org.json.JSONObject

/**
 * AG-1, phone test 22 (tries 2 and 3 of "Find the price of iPhone 17 across leading stores…" on DeepSeek Flash said
 * "The plan couldn't be read", so no question was asked and Maya went ahead with "iPhone 17"): the planner's answer
 * read however the model wrote it. Accepted: a ```json fence or none, words before or after the object (braces in
 * them too), single quotes, trailing commas, comments, Python's True/False/None, curly quotes around keys and strings,
 * a cut-off answer (closed for it), and the plan wrapped as a tool call (DeepSeek's DSML, `<tool_call>`, OpenAI-style
 * {"name":…,"arguments":"{…}"}, {"tool_calls":[…]}) or one level down ({"plan":{"job":…}}). Pure, for JVM tests;
 * no regex with a brace (Android's ICU regex, RegexIcuTest).
 */
object PlanJson {
    /** Keys that make an object the planner's own (not a wrapper around it). */
    private val PLAN_KEYS = listOf("job", "gaps", "entities")

    /** The plan's JSON object in [answer], or null when none can be read. */
    @JvmStatic
    fun read(answer: String?): JSONObject? {
        val t0 = answer?.trim().orEmpty()
        if (t0.isEmpty()) return null
        val t = t0.replace('｜', '|')
        val found = mutableListOf<JSONObject>()
        // a tool call written as text: its arguments are the plan
        if (ToolCallText.has(t)) ToolCallText.extract(t)?.let { found += it }
        // the fences' bodies first (the model's own "this is the JSON"), then the whole answer
        for (body in fences(t)) found += objects(body)
        found += objects(t)
        val plans = found.mapNotNull { unwrap(it, 0) }
        return plans.firstOrNull { isPlan(it) } ?: found.firstOrNull()
    }

    /** Is [o] a plan (it has a job, gaps or entities, or a plan object/list of steps)? */
    @JvmStatic
    fun isPlan(o: JSONObject): Boolean = PLAN_KEYS.any { o.has(it) } || o.opt("plan") is JSONObject || o.opt("plan") is JSONArray

    /** [o] itself when it is a plan, else the plan inside it (a tool call's arguments, a "plan" or "result" object…). */
    private fun unwrap(o: JSONObject, depth: Int): JSONObject? {
        val clean = JSONObject()
        for (k in o.keys()) clean.put(k, parsedString(o.opt(k)))
        if (PLAN_KEYS.any { clean.has(it) }) return clean.also { it.remove("action") }
        if (depth >= 3) return null
        clean.optJSONArray("tool_calls")?.optJSONObject(0)?.let { c -> unwrap(c, depth + 1)?.let { return it } }
        for (k in listOf("function", "arguments", "parameters", "args", "input", "params", "plan", "result", "output", "data", "response")) {
            val v = clean.opt(k)
            if (v is JSONObject) unwrap(v, depth + 1)?.let { return it }
        }
        // (a tool call's one argument under any name, holding the plan)
        for (k in clean.keys()) {
            val v = clean.opt(k)
            if (v is JSONObject) unwrap(v, depth + 1)?.let { return it }
        }
        // {"plan":{"steps":[…],"done":…}} with nothing else: a plan with only steps
        if (clean.opt("plan") is JSONObject || clean.opt("plan") is JSONArray) return clean
        return null
    }

    /** A string value that holds a JSON object or array (a tool call's "arguments", DSML's string="true"), parsed. */
    private fun parsedString(v: Any?): Any? {
        if (v !is String) return v
        val s = v.trim()
        if (s.length < 2 || !((s.startsWith("{") && s.endsWith("}")) || (s.startsWith("[") && s.endsWith("]")))) return v
        return lenient(s)?.let { obj ->
            when {
                s.startsWith("{") -> try { JSONObject(obj) } catch (e: Exception) { v }
                else -> try { JSONArray(obj) } catch (e: Exception) { v }
            }
        } ?: v
    }

    /** The bodies of ``` fences, in order (an unclosed last fence runs to the end). */
    @JvmStatic
    fun fences(t: String): List<String> {
        val out = mutableListOf<String>()
        var i = t.indexOf("```")
        while (i >= 0) {
            var start = i + 3
            // the fence's language word ("json", "JSON5")
            while (start < t.length && t[start].isLetterOrDigit()) start++
            val end = t.indexOf("```", start)
            out += if (end < 0) t.substring(start) else t.substring(start, end)
            if (end < 0) break
            i = t.indexOf("```", end + 3)
        }
        return out
    }

    /** Every top-level JSON object in [s] that can be read (strictly, else leniently), in order. */
    @JvmStatic
    fun objects(s: String): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        var start = s.indexOf('{')
        while (start >= 0) {
            val end = closing(s, start)
            val piece = if (end < 0) s.substring(start) else s.substring(start, end + 1)
            val o = strict(piece) ?: lenient(piece)?.let { strict(it) }
            if (o != null) {
                out += o
                if (end < 0) break
                start = s.indexOf('{', end + 1)
            } else {
                start = s.indexOf('{', start + 1)
            }
        }
        return out
    }

    private fun strict(s: String): JSONObject? = try {
        JSONObject(s)
    } catch (e: Exception) {
        null
    }

    /** Where the object opened at [start] closes (quotes of both kinds respected), or -1 when it never does. */
    private fun closing(s: String, start: Int): Int {
        var depth = 0
        var quote = '\u0000'
        var escaped = false
        for (i in start until s.length) {
            val c = s[i]
            if (quote != '\u0000') {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == quote || (quote == '"' && c == '\u201d')) quote = '\u0000'
                continue
            }
            when (c) {
                '"', '\'' -> quote = c
                '\u201c' -> quote = '"'
                '{', '[' -> depth++
                '}', ']' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    /**
     * [s] made into strict JSON: single-quoted and curly-quoted strings in double quotes, trailing commas and comments
     * taken out, True/False/None as JSON's, and what a cut-off answer left open closed. Null when nothing is left.
     */
    @JvmStatic
    fun lenient(s: String): String? {
        val b = StringBuilder()
        val open = ArrayDeque<Char>()
        var i = 0
        val n = s.length
        while (i < n) {
            val c = s[i]
            when {
                c == '"' || c == '\'' || c == '\u201c' || c == '\u2018' -> {
                    val close = when (c) {
                        '\u201c' -> '\u201d'
                        '\u2018' -> '\u2019'
                        else -> c
                    }
                    b.append('"')
                    i++
                    var closed = false
                    while (i < n) {
                        val d = s[i]
                        if (d == '\\' && i + 1 < n) {
                            val e = s[i + 1]
                            // (\' is no JSON escape: the quote itself)
                            if (e == '\'') b.append('\'') else b.append(d).append(e)
                            i += 2
                            continue
                        }
                        if (d == close || (c == '"' && d == '\u201d')) {
                            closed = true
                            i++
                            break
                        }
                        when (d) {
                            '"' -> b.append("\\\"")
                            '\n' -> b.append("\\n")
                            '\r' -> {}
                            '\t' -> b.append("\\t")
                            else -> b.append(d)
                        }
                        i++
                    }
                    b.append('"')
                    if (!closed) break
                    continue
                }
                c == '/' && i + 1 < n && s[i + 1] == '/' -> {
                    while (i < n && s[i] != '\n') i++
                    continue
                }
                c == '/' && i + 1 < n && s[i + 1] == '*' -> {
                    val e = s.indexOf("*/", i + 2)
                    i = if (e < 0) n else e + 2
                    continue
                }
                c == '{' || c == '[' -> {
                    open.addLast(if (c == '{') '}' else ']')
                    b.append(c)
                }
                c == '}' || c == ']' -> {
                    trimComma(b)
                    if (open.isNotEmpty()) open.removeLast()
                    b.append(c)
                    if (open.isEmpty()) break
                }
                c.isLetter() -> {
                    var j = i
                    while (j < n && (s[j].isLetterOrDigit() || s[j] == '_')) j++
                    val word = s.substring(i, j)
                    b.append(
                        when (word) {
                            "True" -> "true"
                            "False" -> "false"
                            "None", "undefined", "NULL", "Null" -> "null"
                            else -> word
                        },
                    )
                    i = j
                    continue
                }
                else -> b.append(c)
            }
            i++
        }
        // a cut-off answer: a dangling key or comma dropped, what is open closed
        if (open.isNotEmpty()) {
            var t = b.toString().trimEnd()
            while (t.endsWith(",") || t.endsWith(":")) {
                if (t.endsWith(":")) {
                    // ("key": with no value: the key goes too)
                    t = t.dropLast(1).trimEnd()
                    if (t.endsWith("\"")) {
                        val q = t.lastIndexOf('"', t.length - 2)
                        t = if (q >= 0) t.substring(0, q).trimEnd() else t
                    }
                } else {
                    t = t.dropLast(1).trimEnd()
                }
            }
            b.setLength(0)
            b.append(t)
            while (open.isNotEmpty()) {
                trimComma(b)
                b.append(open.removeLast())
            }
        }
        val out = b.toString().trim()
        return out.ifEmpty { null }
    }

    /** A comma right before a closing bracket (spaces between) taken out. */
    private fun trimComma(b: StringBuilder) {
        var k = b.length - 1
        while (k >= 0 && b[k].isWhitespace()) k--
        if (k >= 0 && b[k] == ',') b.deleteCharAt(k)
    }
}
