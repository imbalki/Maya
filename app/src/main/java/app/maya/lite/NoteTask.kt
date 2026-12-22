package app.maya.lite

import java.util.Locale

/**
 * AG-1, phone test 20 ("make a Keep note: Maya test 20"): Maya tapped Archive twice (a blank note was left, archived)
 * and its summary pasted the words of another, pinned note from the screen. In a task that makes a note:
 *
 * - [refusal]: Archive, Delete (Trash, Bin, Discard) and Pin / Unpin are never tapped (unless the task asks for that),
 *   and neither is another note in the list (a note card whose words aren't this note's).
 * - [answer]: the summary says only what Maya made ("Made a Keep note: Maya test 20."), never other text on the screen.
 *
 * Pure, for JVM tests.
 */
object NoteTask {
    /** A request to make a note: make / create / add / write / take / save / jot … note. */
    private val ASK = Regex(
        """(?iu)(?<![\p{L}])(?:make|create|add|write|take|start|save|jot|new)(?![\p{L}]).{0,40}?(?<![\p{L}])notes?(?![\p{L}])""",
    )

    /** The note's own words: after a colon, "saying", "titled", "called", "that says", or in quotes. */
    private val WORDS = Regex("""(?iu)(?::|\s(?:saying|titled|called|named|that says|with the (?:text|words|title)|with)\s)\s*(.+)$""")
    private val QUOTED = Regex("""["\u201C\u2018]([^"\u201D\u2019]+)["\u201D\u2019]""")

    /** The task asks to remove, archive or pin a note itself: those buttons are then allowed. */
    private val ASKS_REMOVE = Regex("""(?iu)(?<![\p{L}])(?:archive|archived|delete|deleted|remove|trash|bin|discard|pin|pinned|unpin)(?![\p{L}])""")

    /** Does [task] make a note (and not remove, archive or pin one)? */
    @JvmStatic
    fun applies(task: String?): Boolean {
        if (task.isNullOrBlank()) return false
        val head = WORDS.find(task)?.let { task.substring(0, it.range.first) } ?: task
        return ASK.containsMatchIn(head) && !ASKS_REMOVE.containsMatchIn(head)
    }

    /**
     * The note's words as the task gives them ("Maya test 20"), or null. r31: a note with a title and its own words
     * ("titled Maya test 25 with the text checklist test") gives its words ("checklist test"), not the whole phrase.
     */
    @JvmStatic
    fun words(task: String?): String? {
        val n = keepNote(task) ?: return null
        return (if (n.ownBody) n.body else n.name).takeIf { it.isNotEmpty() }
    }

    /** A note's Archive, Delete, Pin… button, by its words. */
    private val REMOVE_LABEL = Regex(
        """(?iu)^(?:archive|archive note|unarchive|delete|delete note|delete forever|move to (?:the )?(?:bin|trash)|trash|bin|""" +
            """discard|discard note|pin|unpin|pin note|unpin note|pin to top)$""",
    )

    /** Ids of those buttons: menu_archive, menu_delete, action_trash, pin_button… */
    private val REMOVE_ID = Regex("""(?i)(?:^|[_.:/ -])(?:archive|unarchive|delete|trash|bin|discard|pin|unpin)(?:_?(?:button|btn|icon|note|action))?(?:$|[_.:/ -])""")

    /** Ids of a note card in a notes list (another note): index_note_title, browse_note_interior_content… */
    private val NOTE_CARD_ID = Regex("""(?i)(?:index_note|browse_note|note_card|note_item|note_list_item|notes_list_item|note_preview)""")

    const val REMOVE_REFUSAL = "BLOCKED by Maya: this task makes a note, so Maya doesn't tap Archive, Delete or Pin " +
        "(nothing was tapped). To save the note, go back (the note keeps itself) or use done."

    const val OTHER_NOTE = "BLOCKED by Maya: that is another note, not the one this task makes, so Maya didn't open " +
        "it. Use the new note button (Take a note, +) or the note you are writing."

    /** Why a tap on this item doesn't happen in [task], or null. */
    @JvmStatic
    fun refusal(task: String?, text: String?, desc: String?, vid: String?): String? {
        if (!applies(task)) return null
        val labels = listOfNotNull(text, desc).map { it.trim() }.filter { it.isNotEmpty() && it.length <= 40 }
        if (labels.any { REMOVE_LABEL.matches(it) }) return REMOVE_REFUSAL
        val id = vid?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        if (labels.isEmpty() && id != null && REMOVE_ID.containsMatchIn(id) && !NOTE_CARD_ID.containsMatchIn(id)) return REMOVE_REFUSAL
        if (id != null && NOTE_CARD_ID.containsMatchIn(id)) {
            val mine = keepNote(task)?.name?.let { norm(it) }.orEmpty()
            val shown = norm(listOfNotNull(text, desc).joinToString(" "))
            // (the note this task made may show in the list: that one may be opened again)
            if (mine.isEmpty() || shown.isEmpty() || !shown.contains(mine)) return OTHER_NOTE
        }
        return null
    }

    /** Did this typed text put the note's words in (or any words, when the task gives none)? */
    @JvmStatic
    fun typedIt(task: String?, typed: String?): Boolean {
        val t = norm(typed.orEmpty())
        if (t.isEmpty()) return false
        val w = words(task)?.let { norm(it) } ?: return true
        return t.contains(w) || w.contains(t)
    }

    /**
     * The whole answer of a note task: what Maya made, from its own steps ([made]: the note's words were typed in a
     * notes app, [app]: that app's package or name), never the model's words or the screen's other text.
     */
    @JvmStatic
    fun answer(task: String?, made: Boolean, app: String?): String {
        val w = keepNote(task)?.name
        val where = appName(app)
        // r31: a Keep note with its own words says both (only after Maya saw both in the saved note)
        if (made && where == "Keep" && keepNote(task)?.ownBody == true) return keepAnswer(task, saved = true, seen = true)
        return if (made) {
            (if (where == "Keep") "Made a Keep note" else if (where != null) "Made a note in $where" else "Made a note") +
                (if (w != null) ": $w." else ".")
        } else {
            "I couldn't make the note" + (if (w != null) " \u201C$w\u201D" else "") + (if (where != null) " in $where." else ".")
        }
    }

    private fun appName(app: String?): String? {
        val a = app?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val l = a.lowercase(Locale.ROOT)
        if (l.contains("keep")) return "Keep"
        if (a.contains('.')) return null // (a package Maya can't name)
        return AppFinder.displayName(a)
    }

    // ------------------------------------------------------------------ phone test 21 r24: a plain Google Keep note

    private val KEEP = Regex("""(?iu)(?<![\p{L}])(?:google\s+)?keep(?:\s+notes?)?(?![\p{L}])""")
    private val PICTURE = Regex("""(?iu)(?<![\p{L}])(?:photos?|pictures?|pics?|images?|screen ?shots?|files?|videos?|attach\w*|checklist|list)(?![\p{L}])""")
    private val TITLED = Regex("""(?iu)\b(?:titled|called|named|with the title)\s+["\u201C]?(.+?)["\u201D]?(?=\s+(?:saying|that says|with the (?:text|words))\b|[.,;]?\s*$)""")

    // r31, phone runs 25 and 26 ("Create a Google Keep note titled Maya test 25 with the text checklist test" went to the
    // model loop because "checklist" in the note's own words read as a list, and Keep kept only the title): the note's
    // title and words, from the phrasings people use, and the rest of the task (without them) for the other checks.
    private const val OPEN_Q = "[\"\u201C\u2018']?"
    private const val CLOSE_Q = "[\"\u201D\u2019']?"
    private const val BODY_MARK = """(?:with\s+(?:the\s+|a\s+)?(?:text|words|body|content)|saying|that\s+says|which\s+says|""" +
        """and\s+(?:the\s+|a\s+)?(?:body|text|content|words)(?:\s+is)?|(?:body|text|content)\s*:)"""
    private const val TITLE_MARK = """(?:titled|entitled|called|named|with\s+(?:the\s+|a\s+)?title|title\s*:|title)"""

    /** "titled X with the text Y", "called X saying Y", "with title X and body Y", "titled X: Y". */
    private val TITLE_BODY = Regex(
        """(?iu)(?<![\p{L}])""" + TITLE_MARK + """\s*""" + OPEN_Q + """(.+?)""" + CLOSE_Q + """(?:\s*[,;]?\s+""" + BODY_MARK +
            """\s*:?\s*|\s*:\s+)""" + OPEN_Q + """(.+?)""" + CLOSE_Q + """\s*[.!]?\s*$""",
    )

    /** "note X: Y" (X is not where the note goes: "note in Keep: Y" is a note with the words Y). */
    private val NOTE_COLON = Regex(
        """(?iu)(?<![\p{L}])notes?\s+(?!(?:in|on|to|for|at|with|from|of|titled|entitled|called|named|saying|that|which|about)(?![\p{L}]))""" +
            OPEN_Q + """([^:\n]{1,60}?)""" + CLOSE_Q + """\s*:\s*""" + OPEN_Q + """(.+?)""" + CLOSE_Q + """\s*[.!]?\s*$""",
    )

    /** "a note saying Y", "a note with the text Y" (no title: the words alone). */
    private val BODY_ONLY = Regex("""(?iu)(?<![\p{L}])""" + BODY_MARK + """\s*:?\s*""" + OPEN_Q + """(.+?)""" + CLOSE_Q + """\s*[.!]?\s*$""")

    /** A Keep note's [title] ("" for none) and its words ([body]). */
    data class KeepNote(val title: String, val body: String) {
        /** What the note is called in Maya's words: its title, else its words. */
        val name: String get() = title.ifEmpty { body }

        /** The words differ from the title (the note has its own text to check). */
        val ownBody: Boolean get() = body.isNotBlank() && norm(body) != norm(title)
    }

    /** A note task taken apart: the note, and the task's [rest] with the note's own words taken out. */
    private class Parsed(val note: KeepNote, val rest: String)

    private fun clean(s: String): String = s.trim().trim('"', '\u201C', '\u201D', '\u2018', '\u2019').trim().trimEnd('.', ',', ';').trim()

    private fun without(t: String, vararg ranges: IntRange): String {
        val b = StringBuilder(t)
        for (r in ranges.sortedByDescending { it.first }) b.replace(r.first, r.last + 1, " ")
        return b.toString()
    }

    /** A colon before [at] (then "titled …" is part of the note's words: "Note: the book called Dune"). */
    private fun colonBefore(t: String, at: Int): Boolean = t.indexOf(':').let { it in 0 until at }

    private fun parse(task: String?): Parsed? {
        val t = task?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        TITLE_BODY.find(t)?.takeIf { !colonBefore(t, it.range.first) }?.let { m ->
            val title = clean(m.groupValues[1])
            val body = clean(m.groupValues[2])
            if (title.isNotEmpty() && body.isNotEmpty()) return Parsed(KeepNote(title, body), without(t, m.groups[1]!!.range, m.groups[2]!!.range))
        }
        NOTE_COLON.find(t)?.let { m ->
            val title = clean(m.groupValues[1])
            val body = clean(m.groupValues[2])
            // ("note in Google Keep: Y" is caught by the look-ahead; "Keep note Shopping: milk" has the title Shopping)
            if (title.isNotEmpty() && body.isNotEmpty() && !KEEP.matches(title)) return Parsed(KeepNote(title, body), without(t, m.groups[1]!!.range, m.groups[2]!!.range))
        }
        titled(t)?.let { m ->
            val title = clean(m.groupValues[1])
            if (title.isNotEmpty()) return Parsed(KeepNote(title, title), without(t, m.groups[1]!!.range))
        }
        BODY_ONLY.find(t)?.takeIf { !colonBefore(t, it.range.first) }?.let { m ->
            val body = clean(m.groupValues[1])
            if (body.isNotEmpty()) return Parsed(KeepNote("", body), without(t, m.groups[1]!!.range))
        }
        QUOTED.find(t)?.let { m ->
            val w = m.groupValues[1].trim()
            if (w.isNotEmpty()) return Parsed(KeepNote(w, w), without(t, m.range))
        }
        val m = WORDS.find(t) ?: return null
        val w = m.groupValues[1].trim().trim('"', '\u201C', '\u201D', '.', ' ')
        if (w.isEmpty()) return null
        // (after a bare "with" the words may be a picture or a list: "a note in Keep with the screenshot")
        val bare = Regex("""(?iu)^\s*with\s*$""").matches(m.value.substring(0, m.value.length - m.groupValues[1].length))
        return Parsed(KeepNote(w, w), if (bare) t else without(t, m.groups[1]!!.range))
    }

    /** r31: the Keep note [task] asks for (its title and its words), or null when it gives no words. */
    @JvmStatic
    fun keepNote(task: String?): KeepNote? = parse(task)?.note

    /**
     * Phone test 21 r24: is [task] one plain note in Google Keep ("Make a note in Google Keep: Maya test 21")? Then Maya
     * makes it with its own steps (Android's share to Keep, Save, then a look in Keep's list), no model-driven tap.
     * Not when it is part of a mail task, holds a picture or a list, or gives no words. r31: the note's own title and
     * words are not looked at for that ("with the text checklist test" is words, not a checklist).
     */
    @JvmStatic
    fun keepPlain(task: String?): Boolean {
        if (!applies(task) || MailTask.applies(task)) return false
        val head = WORDS.find(task!!)?.let { task.substring(0, it.range.first) } ?: task
        if (!KEEP.containsMatchIn(head)) return false
        val p = parse(task) ?: return false
        return !PICTURE.containsMatchIn(p.rest)
    }

    /** "titled X" before any colon (after one it is part of the note's words: "Note: the book called Dune"). */
    private fun titled(t: String): MatchResult? {
        val m = TITLED.find(t) ?: return null
        return if (colonBefore(t, m.range.first)) null else m
    }

    /** The note's title: "titled X", else its words ("Maya test 21"); null for a note with words only. */
    @JvmStatic
    fun keepTitle(task: String?): String? = keepNote(task)?.title?.takeIf { it.isNotEmpty() }

    /** The note's words: "titled X saying Y" gives Y; else the same words as the title. */
    @JvmStatic
    fun keepBody(task: String?): String? = keepNote(task)?.body?.takeIf { it.isNotEmpty() }

    /**
     * The answer of a plain Keep note, only from Maya's own check: [seen] the note shows in Keep's list; [saved] Keep's
     * note screen closed after Save (or Back) but the list didn't show it; neither: it wasn't made ([why]: Maya's own
     * words for it). r31: [textSeen] the saved note shows its own words too (a note whose words are its title: always).
     */
    @JvmStatic
    @JvmOverloads
    fun keepAnswer(task: String?, saved: Boolean, seen: Boolean, why: String? = null, textSeen: Boolean = true): String {
        val n = keepNote(task)
        val t = n?.name
        val name = if (t != null) " \u201C$t\u201D" else ""
        val own = n != null && n.ownBody
        return when {
            seen && own && textSeen -> "Made a Keep note: " + (if (n!!.title.isNotEmpty()) n.title + ", with the text \u201C" + n.body + "\u201D." else n.body + ".")
            seen && own -> "I saved the note$name in Keep, but its text \u201C${n!!.body}\u201D isn't in the saved note."
            seen -> "Made a Keep note" + (if (t != null) ": $t." else ".")
            saved -> "I saved the note$name in Keep, but I couldn't find it in Keep's list to check that it's there."
            else -> "I couldn't make the note$name in Keep" + (why?.trim()?.lineSequence()?.firstOrNull()?.trim()?.trimEnd('.')
                ?.takeIf { it.isNotEmpty() }?.let { ": $it." } ?: ".")
        }
    }

    /**
     * r31: the saved note in Keep's list: its title (or words) shows on a card, and its own words show on that card too
     * (the same item, or one just below it in the same window). [title]: the card was found; [text]: its words too.
     */
    data class ListCheck(val title: Boolean, val text: Boolean)

    @JvmStatic
    fun listShows(s: LiteScreen, note: KeepNote): ListCheck {
        val name = norm(note.name)
        if (name.isEmpty()) return ListCheck(false, false)
        val cards = s.items.filter { !it.editable && !MailTask.keepSearch(it) && (norm(it.text).contains(name) || norm(it.desc).contains(name)) }
        if (cards.isEmpty()) return ListCheck(false, false)
        if (!note.ownBody || note.title.isEmpty()) return ListCheck(true, true)
        val body = norm(LiteScreen.probe(note.body)).take(60)
        val text = cards.any { c ->
            s.items.any {
                !it.editable && it.window == c.window && it.y >= c.y - 40 && it.y - c.y <= CARD_PX &&
                    (norm(it.text).contains(body) || norm(it.desc).contains(body))
            }
        }
        return ListCheck(true, text)
    }

    /** How far below a card's title its words may show (pixels). */
    private const val CARD_PX = 420

    /** r31: the card of the note in Keep's list (to open it and read its words), or null. */
    @JvmStatic
    fun noteCard(s: LiteScreen, note: KeepNote): LiteScreen.Item? {
        val name = norm(note.name)
        if (name.isEmpty()) return null
        val all = s.items.filter { !it.editable && !MailTask.keepSearch(it) && (norm(it.text).contains(name) || norm(it.desc).contains(name)) }
        return all.firstOrNull { it.clickable } ?: all.firstOrNull()
    }

    /** r31: Keep's note screen holds this note: its title box the title, a words box the words (not the hint). */
    @JvmStatic
    fun editorHolds(s: LiteScreen, note: KeepNote): Boolean {
        if (!MailTask.keepEditor(s)) return false
        val boxes = s.items.filter { it.editable && "hint" !in it.flags && !MailTask.keepSearch(it) }
        val body = norm(LiteScreen.probe(note.body))
        val title = norm(note.title)
        val titleOk = title.isEmpty() || boxes.any { norm(it.text).contains(title) }
        val bodyOk = body.isEmpty() || boxes.any { it.vid != "editable_title" && !it.vid.endsWith(":id/editable_title") && norm(it.text).contains(body) }
        return titleOk && bodyOk
    }

    private fun norm(s: String): String = LiteScreen.norm(s).replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()
}
