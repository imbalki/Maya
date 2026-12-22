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

    /** The note's words as the task gives them ("Maya test 20"), or null. */
    @JvmStatic
    fun words(task: String?): String? {
        val t = task?.trim() ?: return null
        QUOTED.find(t)?.let { return it.groupValues[1].trim().takeIf { w -> w.isNotEmpty() } }
        val w = WORDS.find(t)?.groupValues?.get(1)?.trim()?.trim('"', '\u201C', '\u201D', '.', ' ') ?: return null
        return w.takeIf { it.isNotEmpty() }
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
            val mine = words(task)?.let { norm(it) }.orEmpty()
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
        val w = words(task)
        val where = appName(app)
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

    private fun norm(s: String): String = LiteScreen.norm(s).replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()
}
