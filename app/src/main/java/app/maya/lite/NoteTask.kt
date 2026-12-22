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

    // ------------------------------------------------------------------ phone test 21 r24: a plain Google Keep note

    private val KEEP = Regex("""(?iu)(?<![\p{L}])(?:google\s+)?keep(?:\s+notes?)?(?![\p{L}])""")
    private val PICTURE = Regex("""(?iu)(?<![\p{L}])(?:photos?|pictures?|pics?|images?|screen ?shots?|files?|videos?|attach\w*|checklist|list)(?![\p{L}])""")
    private val TITLED = Regex("""(?iu)\b(?:titled|called|named|with the title)\s+["\u201C]?(.+?)["\u201D]?(?=\s+(?:saying|that says|with the (?:text|words))\b|[.,;]?\s*$)""")
    private val SAYING = Regex("""(?iu)\b(?:saying|that says|with the (?:text|words))\s*:?\s*["\u201C]?(.+?)["\u201D]?\.?\s*$""")

    /**
     * Phone test 21 r24: is [task] one plain note in Google Keep ("Make a note in Google Keep: Maya test 21")? Then Maya
     * makes it with its own steps (Android's share to Keep, Save, then a look in Keep's list), no model-driven tap.
     * Not when it is part of a mail task, holds a picture or a list, or gives no words.
     */
    @JvmStatic
    fun keepPlain(task: String?): Boolean {
        if (!applies(task) || MailTask.applies(task)) return false
        val head = WORDS.find(task!!)?.let { task.substring(0, it.range.first) } ?: task
        if (!KEEP.containsMatchIn(head) || PICTURE.containsMatchIn(task)) return false
        return keepTitle(task) != null
    }

    /** "titled X" before any colon (after one it is part of the note's words: "Note: the book called Dune"). */
    private fun titled(t: String): MatchResult? {
        val m = TITLED.find(t) ?: return null
        val colon = t.indexOf(':')
        return if (colon in 0 until m.range.first) null else m
    }

    /** The note's title: "titled X", else its words ("Maya test 21"). */
    @JvmStatic
    fun keepTitle(task: String?): String? {
        val t = task?.trim() ?: return null
        titled(t)?.groupValues?.get(1)?.trim()?.trimEnd('.')?.takeIf { it.isNotEmpty() }?.let { return it }
        return words(t)
    }

    /** The note's words: "titled X saying Y" gives Y; else the same words as the title. */
    @JvmStatic
    fun keepBody(task: String?): String? {
        val t = task?.trim() ?: return null
        if (titled(t) != null) SAYING.find(t)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return keepTitle(t)
    }

    /**
     * The answer of a plain Keep note, only from Maya's own check: [seen] the note shows in Keep's list; [saved] Keep's
     * note screen closed after Save (or Back) but the list didn't show it; neither: it wasn't made ([why]: Maya's own
     * words for it).
     */
    @JvmStatic
    @JvmOverloads
    fun keepAnswer(task: String?, saved: Boolean, seen: Boolean, why: String? = null): String {
        val t = keepTitle(task)
        val name = if (t != null) " \u201C$t\u201D" else ""
        return when {
            seen -> "Made a Keep note" + (if (t != null) ": $t." else ".")
            saved -> "I saved the note$name in Keep, but I couldn't find it in Keep's list to check that it's there."
            else -> "I couldn't make the note$name in Keep" + (why?.trim()?.lineSequence()?.firstOrNull()?.trim()?.trimEnd('.')
                ?.takeIf { it.isNotEmpty() }?.let { ": $it." } ?: ".")
        }
    }

    private fun norm(s: String): String = LiteScreen.norm(s).replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()
}
