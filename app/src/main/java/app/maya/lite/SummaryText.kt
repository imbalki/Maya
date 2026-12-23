package app.maya.lite

/**
 * AG-1, r36 item 3 (phone run 29: a Hinglish task's final message to the user was an internal instruction the model
 * copied from a tool result; summaries said "draft lost / check Drafts" when nothing had looked): what may stand in
 * the user's final message of the model's own words. Lines that read as Maya's instructions to the model (tool results'
 * "BLOCKED by Maya", "use done and say so", "Next before sending", the system prompt's rules), as JSON or an action, or
 * as the model's notes to itself ("I should …", "Next step: …", "Plan: …") are taken out; what is left is said in any
 * language the user wrote in. The facts come from the checklist and Maya's own record, not from here. Pure, for JVM
 * tests (no regex with a brace: Android's ICU regex, RegexIcuTest).
 */
object SummaryText {
    /** Words only Maya's prompts and tool results use (never a sentence for the user). */
    private val INSTRUCTION = Regex(
        """(?iu)BLOCKED\s+by\s+Maya|\bALREADY\s+SENT:|^\s*ERROR:|^\s*Not\s+(?:done|opened|sent):|\buse\s+(?:done|send_mail|compose_mail|ask_user|""" +
            """open_app|tap_text|read_screen|screenshot_region|send_screenshot|keep_note|share_table)\b|\buse\s+done\s+and\s+say\s+so\b|""" +
            """\bNext\s+before\s+sending\b|\bDon'?t\s+(?:open|take|write)\s+it\s+again\b|\(look\s+at\s+the\s+screen\)|""" +
            """\breply\s+with\s+(?:exactly\s+)?ONE\s+JSON\b|\bONE\s+JSON\s+object\b|^\s*Rules:\s*$|^\s*-\s+(?:After\s+each\s+action|Use\s+only\s+ids|""" +
            """If\s+a\s+step\s+fails|Never\s+sign\s+in|Work\s+in\s+the\s+phone)|\bYou\s+are\s+Maya\b|\bMaya's\s+phone\s+helper\b|""" +
            """^\s*(?:Task|Your\s+notes(?:\s+so\s+far)?|Earlier\s+in\s+this\s+chat|Tool|System|Assistant|Plan)\s*:|""" +
            """\bmcp__\w+|\btool_(?:use|call|result)\b|"action"\s*:|<\s*/?\s*(?:tool_call|function|invoke|parameter)\b|\bDSML\b""",
    )

    /** The model's notes to itself (English and the common Hinglish forms). */
    private val SELF_NOTE = Regex(
        """(?iu)^\s*(?:I\s+(?:should|need\s+to|will\s+now|must|have\s+to|'ll\s+now)|Let\s+me|Now\s+I|Next,?\s+I|Next\s+step|Note\s+to\s+self|""" +
            """Thinking|Reasoning|My\s+plan|The\s+user\s+(?:wants|asked|said)|mujhe\s+(?:ab\s+)?(?:karna|chahiye)|ab\s+main)\b""",
    )

    /** A line that is JSON or code, not a sentence. */
    private fun code(line: String): Boolean {
        val t = line.trim()
        if (t.isEmpty()) return false
        if (t.startsWith("```")) return true
        if ((t.startsWith("{") || t.startsWith("[")) && (t.endsWith("}") || t.endsWith("]") || t.endsWith(",") || t.contains("\":"))) return true
        return t == "}" || t == "]" || t == "}," || t == "],"
    }

    /** Does [line] read as an instruction, JSON or a note-to-self (not a sentence for the user)? */
    @JvmStatic
    fun internal(line: String): Boolean = code(line) || INSTRUCTION.containsMatchIn(line) || SELF_NOTE.containsMatchIn(line)

    /**
     * [text] with its internal lines taken out (whole lines; a line inside a code fence goes with it), the zero-width
     * marks Maya puts on its own tool results removed, blank runs closed. "" when nothing for the user is left.
     */
    @JvmStatic
    fun clean(text: String?): String {
        val t = text.orEmpty().replace("\u200B", "")
        if (t.isBlank()) return ""
        val out = mutableListOf<String>()
        var fence = false
        for (line in t.lines()) {
            if (line.trim().startsWith("```")) {
                fence = !fence
                continue
            }
            if (fence || internal(line)) continue
            out += line
        }
        return out.joinToString("\n").replace(Regex("""\n{3,}"""), "\n\n").trim()
    }
}
