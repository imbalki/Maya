package app.maya.ui.home

import app.maya.ui.components.Glyph
import app.maya.ui.permission.PermissionKind

/** The colour family of a suggestion's tile (accent, teal or amber, as in the mockup). */
enum class TileTone { ACCENT, TEAL, AMBER }

/**
 * A ready-made task on Home (UX-5) or at the end of the tour (UX-1). [needs] are the switches it can't run without
 * (UX-3: asked only when the task is chosen); [purpose] finishes the guide's sentence "To ..., Maya needs ...".
 */
data class Suggestion(
    val id: String,
    val text: String,
    val glyph: Glyph,
    val tone: TileTone,
    val needs: Set<PermissionKind> = emptySet(),
    val purpose: String? = null,
)

object Suggestions {
    /** Home, in the mockup's order (Main). */
    val home: List<Suggestion> = listOf(
        Suggestion("cab", "Book a cab", Glyph.CAR, TileTone.ACCENT, setOf(PermissionKind.ACCESSIBILITY), "book your cab"),
        Suggestion("reply", "Reply to my messages", Glyph.CHAT, TileTone.TEAL, setOf(PermissionKind.ACCESSIBILITY), "reply to your messages"),
        Suggestion("late", "Tell someone I'm late", Glyph.SEND, TileTone.AMBER, setOf(PermissionKind.ACCESSIBILITY), "send your message"),
        Suggestion("voice_notes", "Build a voice note-taking app", Glyph.MIC_STAND, TileTone.ACCENT),
        Suggestion("water", "Build a widget to remind me to drink water", Glyph.DROP, TileTone.TEAL),
    )

    /** The tour's last screen (mockup FirstTask). */
    val firstTask: List<Suggestion> = listOf(
        Suggestion("remind", "Remind me to call Mom at 7", Glyph.BELL, TileTone.ACCENT),
        Suggestion("calendar", "What's on my calendar today?", Glyph.CALENDAR, TileTone.TEAL),
        Suggestion("cab_work", "Book a cab to work", Glyph.CAR, TileTone.AMBER, setOf(PermissionKind.ACCESSIBILITY), "book your cab"),
    )

    fun byId(id: String?): Suggestion? = (home + firstTask).firstOrNull { it.id == id }

    /**
     * UX-5, AP-1, phone test 10: a tap on a suggestion only fills the message box with its words (a mis-tap started real
     * tasks three times); the user edits them and presses Send. Nothing is ever sent by the tap.
     */
    fun tap(s: Suggestion): BoxFill = BoxFill(s.text, s.id, send = false)

    /**
     * What Send does with the box: the suggestion the box was filled from (its switches are checked first, UX-3),
     * as long as the box still holds words; null for a message the user typed themselves.
     */
    fun picked(text: String, pickedId: String?): Suggestion? = if (text.isBlank()) null else byId(pickedId)
}

/** The message box after a suggestion's tap: [text] to edit, the suggestion's [suggestionId], and [send] (never). */
data class BoxFill(val text: String, val suggestionId: String, val send: Boolean)
