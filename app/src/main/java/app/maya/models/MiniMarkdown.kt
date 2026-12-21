package app.maya.models

/**
 * LM-5 / UX-6 phone test 5: a small markdown reader for "Try it" answers, so `**bold**` shows bold instead of stars.
 * Pure Kotlin (no Compose) so it runs in JVM unit tests; the screen turns [Rendered] into styled text.
 *
 * Handles: **bold** / __bold__, *italic* / _italic_, `inline code`, ``` code blocks ```, "- " / "* " / "+ " bullets
 * (shown as "•"), "1. " / "1) " numbered lists, and "# " headings (shown as bold lines). Anything else stays as written.
 */
object MiniMarkdown {
    enum class Style { BOLD, ITALIC, CODE }

    /** [start] inclusive, [end] exclusive, in [Rendered.text]. */
    data class Span(val start: Int, val end: Int, val style: Style)

    data class Rendered(val text: String, val spans: List<Span>) {
        /** The parts of [text] with [style], for tests and checks. */
        fun styled(style: Style): List<String> = spans.filter { it.style == style }.map { text.substring(it.start, it.end) }
    }

    private val bullet = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val numbered = Regex("^(\\s*)(\\d{1,3})[.)]\\s+(.*)$")
    private val heading = Regex("^\\s{0,3}#{1,6}\\s+(.*?)\\s*#*\\s*$")
    private val rule = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")

    fun render(md: String): Rendered {
        val out = StringBuilder()
        val spans = ArrayList<Span>()
        var started = false
        fun newLine() {
            if (started) out.append('\n')
            started = true
        }
        var inCode = false
        var codeStart = -1
        fun endCode() {
            if (codeStart >= 0 && out.length > codeStart) spans.add(Span(codeStart, out.length, Style.CODE))
            codeStart = -1
        }
        for (raw in md.replace("\r\n", "\n").split("\n")) {
            if (raw.trimStart().startsWith("```")) {
                if (inCode) endCode()
                inCode = !inCode
                continue
            }
            if (inCode) {
                newLine()
                if (codeStart < 0) codeStart = out.length
                out.append(raw)
                continue
            }
            if (rule.matches(raw)) continue // a "---" line: leave it out
            val h = heading.matchEntire(raw)
            val b = bullet.matchEntire(raw)
            val n = numbered.matchEntire(raw)
            newLine()
            if (h != null) {
                val st = out.length
                inline(h.groupValues[1], out, spans)
                if (out.length > st) spans.add(Span(st, out.length, Style.BOLD))
            } else if (b != null) {
                out.append(indent(b.groupValues[1])).append("\u2022 ")
                inline(b.groupValues[2], out, spans)
            } else if (n != null) {
                out.append(indent(n.groupValues[1])).append(n.groupValues[2]).append(". ")
                inline(n.groupValues[3], out, spans)
            } else {
                inline(raw, out, spans)
            }
        }
        if (inCode) endCode() // a code block still being written
        // trailing blank lines are left out; spans past the end are cut to it
        var len = out.length
        while (len > 0 && out[len - 1] == '\n') len--
        val text = out.substring(0, len)
        val kept = spans.mapNotNull { sp ->
            val e = minOf(sp.end, len)
            if (e > sp.start) Span(sp.start, e, sp.style) else null
        }.sortedBy { it.start }
        return Rendered(text, kept)
    }

    private fun indent(ws: String): String = if (ws.length >= 2) "    ".repeat((ws.length / 2).coerceAtMost(3)) else ""

    /** Inline marks in one line: code first (nothing inside code is styled), then bold, then italic. */
    private fun inline(s: String, out: StringBuilder, spans: MutableList<Span>) {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length && s[i + 1] in "*_`#\\") {
                out.append(s[i + 1]); i += 2; continue
            }
            if (c == '`') {
                val close = s.indexOf('`', i + 1)
                if (close > i + 1) {
                    val st = out.length
                    out.append(s, i + 1, close)
                    spans.add(Span(st, out.length, Style.CODE))
                    i = close + 1
                    continue
                }
            }
            if ((c == '*' || c == '_') && i + 1 < s.length && s[i + 1] == c) {
                val mark = "$c$c"
                val close = s.indexOf(mark, i + 2)
                if (close > i + 2) {
                    val st = out.length
                    inline(s.substring(i + 2, close), out, spans)
                    spans.add(Span(st, out.length, Style.BOLD))
                    i = close + 2
                    continue
                }
            }
            if ((c == '*' || c == '_') && i + 1 < s.length && !s[i + 1].isWhitespace() && s[i + 1] != c &&
                (c == '*' || i == 0 || !s[i - 1].isLetterOrDigit())
            ) {
                val close = findItalicClose(s, i + 1, c)
                if (close > i + 1) {
                    val st = out.length
                    inline(s.substring(i + 1, close), out, spans)
                    spans.add(Span(st, out.length, Style.ITALIC))
                    i = close + 1
                    continue
                }
            }
            out.append(c)
            i++
        }
    }

    private fun findItalicClose(s: String, from: Int, c: Char): Int {
        var j = from
        while (j < s.length) {
            if (s[j] == c && !s[j - 1].isWhitespace()) {
                val doubled = j + 1 < s.length && s[j + 1] == c
                val wordAfter = c == '_' && j + 1 < s.length && s[j + 1].isLetterOrDigit()
                if (!doubled && !wordAfter) return j
                if (doubled) { j += 2; continue }
            }
            j++
        }
        return -1
    }
}
