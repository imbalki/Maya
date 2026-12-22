package app.maya.miniapp

/**
 * MA-5: the files of a mini app as the user's model writes them, in Maya's strict file-by-file format:
 *
 * ```
 * === FILE: manifest.json ===
 * {...}
 * === FILE: index.html ===
 * ...
 * === END ===
 * ```
 *
 * [parse] reads them (a code fence around a file is taken off), [problems] says what is wrong in plain words, so the
 * model can be asked once to fix it. Only a few file names are allowed, never a path. Pure, for JVM tests.
 */
object MiniAppFiles {
    const val MANIFEST = "manifest.json"
    const val INDEX = "index.html"
    const val SCRIPT = "app.js"
    const val STYLE = "style.css"
    const val DATA = "data.json"

    /** The files every mini app has. */
    val REQUIRED = listOf(MANIFEST, INDEX)

    const val MAX_FILES = 8
    const val MAX_FILE_CHARS = 200_000

    private val HEADER = Regex("^\\s*(?:#+\\s*)?=+\\s*FILE\\s*:\\s*([^=]+?)\\s*=+\\s*$", RegexOption.IGNORE_CASE)
    private val END = Regex("^\\s*=+\\s*END\\s*=+\\s*$", RegexOption.IGNORE_CASE)
    private val FENCE = Regex("^\\s*```[\\w-]*\\s*$")
    private val NAME = Regex("^[a-z0-9][a-z0-9_-]{0,40}\\.(html|js|css|json)$")

    /** Is [name] a file a mini app may have (a plain name such as app.js; never a path)? */
    @JvmStatic
    fun allowedName(name: String?): Boolean = name != null && NAME.matches(name)

    /** The files in the model's answer, by name, in the order written. Unknown names and paths are left out. */
    @JvmStatic
    fun parse(answer: String?): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        var name: String? = null
        val buf = StringBuilder()
        fun close() {
            val n = name ?: return
            val text = stripFence(buf.toString())
            if (allowedName(n) && out.size < MAX_FILES && text.isNotBlank()) out[n] = text.take(MAX_FILE_CHARS)
            name = null
            buf.setLength(0)
        }
        for (line in answer.orEmpty().replace("\r\n", "\n").split('\n')) {
            val h = HEADER.find(line)
            if (h != null) {
                close()
                name = h.groupValues[1].trim().trim('`', '"', '\'').lowercase().substringAfterLast('/')
                continue
            }
            if (END.matches(line)) {
                close()
                continue
            }
            if (name != null) buf.append(line).append('\n')
        }
        close()
        return out
    }

    /** A file's text without a code fence around it. */
    @JvmStatic
    fun stripFence(text: String): String {
        val lines = text.trimEnd().split('\n').toMutableList()
        while (lines.isNotEmpty() && lines.first().isBlank()) lines.removeAt(0)
        if (lines.isNotEmpty() && FENCE.matches(lines.first())) lines.removeAt(0)
        if (lines.isNotEmpty() && FENCE.matches(lines.last())) lines.removeAt(lines.size - 1)
        return lines.joinToString("\n").trimEnd() + "\n"
    }

    /** The format back (an edit sends the app's files to the model this way). */
    @JvmStatic
    fun format(files: Map<String, String>): String {
        val b = StringBuilder()
        for ((n, t) in files) b.append("=== FILE: ").append(n).append(" ===\n").append(t.trimEnd()).append('\n')
        return b.append("=== END ===\n").toString()
    }

    /**
     * What is wrong with these files, in plain words (empty: none). [network]: the manifest allows the network, so a
     * script or style from the web is allowed too.
     */
    @JvmStatic
    fun problems(files: Map<String, String>): List<String> {
        val out = mutableListOf<String>()
        for (r in REQUIRED) if (files[r].isNullOrBlank()) out += "$r is missing"
        val manifest = files[MANIFEST]?.let { MiniAppManifest.parse(it) }
        if (files[MANIFEST] != null && manifest == null) out += "manifest.json isn't a JSON object with a \"name\""
        files[DATA]?.let { if (!jsonOk(it)) out += "data.json isn't valid JSON" }
        val html = files[INDEX].orEmpty()
        if (html.isNotBlank() && !Regex("(?i)<(html|body|div|main|script)").containsMatchIn(html)) out += "index.html has no HTML in it"
        if (manifest?.network != true) {
            if (Regex("(?i)<script[^>]+src\\s*=\\s*[\"']?(https?:)?//").containsMatchIn(html)) out += "index.html loads a script from the web (mini apps have no network: put the code in app.js)"
            if (Regex("(?i)<link[^>]+href\\s*=\\s*[\"']?(https?:)?//").containsMatchIn(html)) out += "index.html loads a style from the web (no network: put it in style.css)"
        }
        for ((n, t) in files) {
            if (n.endsWith(".js")) syntaxProblem(t)?.let { out += "$n: $it" }
            if (n.endsWith(".js") && Regex("(?m)^\\s*(import|export)\\s").containsMatchIn(t)) out += "$n uses import/export (write one plain script, no modules)"
        }
        for ((i, s) in inlineScripts(html).withIndex()) syntaxProblem(s)?.let { out += "index.html's script ${i + 1}: $it" }
        return out
    }

    private fun jsonOk(t: String): Boolean = try {
        org.json.JSONTokener(t.trim()).nextValue().let { it is org.json.JSONObject || it is org.json.JSONArray }
    } catch (e: Exception) {
        false
    }

    private val INLINE = Regex("(?is)<script(?![^>]*\\bsrc\\s*=)[^>]*>(.*?)</script\\s*>")

    /** The scripts written inside index.html (not the ones it loads by src). */
    @JvmStatic
    fun inlineScripts(html: String): List<String> = INLINE.findAll(html).map { it.groupValues[1] }.filter { it.isNotBlank() }.toList()

    /** The scripts a syntax check reads: app.js and any other .js file, then index.html's own scripts. */
    @JvmStatic
    fun scriptsToCheck(files: Map<String, String>): List<Pair<String, String>> =
        files.filterKeys { it.endsWith(".js") }.map { it.key to it.value } +
            inlineScripts(files[INDEX].orEmpty()).mapIndexed { i, s -> "index.html script ${i + 1}" to s }

    /**
     * MA-5: a quick look at a script's brackets and quotes (strings, template literals, comments and regex literals
     * are skipped): the first one left open or closed with the wrong bracket, or null when they all match. Not a parser:
     * Maya's own syntax check runs the script through a hidden WebView's JavaScript ([MiniAppCheck]).
     */
    @JvmStatic
    fun syntaxProblem(js: String): String? {
        val stack = ArrayDeque<Pair<Char, Int>>()
        var i = 0
        var line = 1
        var prev = ' ' // the last character that isn't a space (to tell a regex literal from a division)
        val n = js.length
        while (i < n) {
            val c = js[i]
            when {
                c == '\n' -> line++
                c == '/' && i + 1 < n && js[i + 1] == '/' -> {
                    while (i < n && js[i] != '\n') i++
                    continue
                }
                c == '/' && i + 1 < n && js[i + 1] == '*' -> {
                    val e = js.indexOf("*/", i + 2)
                    if (e < 0) return "a comment /* is never closed (line $line)"
                    line += js.substring(i, e).count { it == '\n' }
                    i = e + 2
                    continue
                }
                c == '"' || c == '\'' -> {
                    var j = i + 1
                    while (j < n && js[j] != c) {
                        if (js[j] == '\\') j++
                        else if (js[j] == '\n') return "a string is never closed (line $line)"
                        j++
                    }
                    if (j >= n) return "a string is never closed (line $line)"
                    i = j + 1
                    prev = c
                    continue
                }
                c == '`' -> {
                    var j = i + 1
                    while (j < n && js[j] != '`') {
                        if (js[j] == '\\') j++
                        else if (js[j] == '\n') line++
                        j++
                    }
                    if (j >= n) return "a template string ` is never closed (line $line)"
                    i = j + 1
                    prev = c
                    continue
                }
                c == '/' && (prev == ' ' || prev in "(,=:[!&|?{};+-*%<>~^" || endsWithKeyword(js, i)) -> {
                    // a regex literal: up to its closing / (a / inside [ ] doesn't close it)
                    var j = i + 1
                    var cls = false
                    while (j < n) {
                        val d = js[j]
                        if (d == '\\') j++
                        else if (d == '[') cls = true
                        else if (d == ']') cls = false
                        else if (d == '/' && !cls) break
                        else if (d == '\n') return "a regular expression is never closed (line $line)"
                        j++
                    }
                    if (j >= n) return "a regular expression is never closed (line $line)"
                    i = j + 1
                    while (i < n && js[i].isLetter()) i++
                    prev = 'r'
                    continue
                }
                c == '(' || c == '[' || c == '{' -> stack.addLast(c to line)
                c == ')' || c == ']' || c == '}' -> {
                    val want = when (c) {
                        ')' -> '('
                        ']' -> '['
                        else -> '{'
                    }
                    val top = stack.removeLastOrNull() ?: return "an extra '$c' (line $line)"
                    if (top.first != want) return "'${top.first}' opened on line ${top.second} is closed with '$c' (line $line)"
                }
            }
            if (!c.isWhitespace()) prev = c
            i++
        }
        val open = stack.lastOrNull() ?: return null
        return "'${open.first}' opened on line ${open.second} is never closed"
    }

    private val KEYWORDS = listOf("return", "typeof", "case", "do", "else", "in", "of", "new", "delete", "void", "throw", "yield", "await")

    private fun endsWithKeyword(js: String, at: Int): Boolean {
        var e = at - 1
        while (e >= 0 && js[e].isWhitespace()) e--
        var s = e
        while (s >= 0 && (js[s].isLetterOrDigit() || js[s] == '_' || js[s] == '$')) s--
        if (s == e) return false
        val word = js.substring(s + 1, e + 1)
        return word in KEYWORDS
    }
}
