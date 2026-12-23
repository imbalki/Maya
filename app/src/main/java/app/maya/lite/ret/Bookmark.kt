package app.maya.lite.ret

/**
 * AG-1, r33 (owner-approved general design: Maya leaves any app mid-task and comes back, depending on the situation):
 * what Maya writes down before it leaves an app while a part of the task there is still unfinished (a half-written
 * mail, a typed-but-unsent message, an open note), so it can find that exact item again and check it on arrival.
 *
 * Pure, for JVM tests.
 */

/** The kind of screen the unfinished part was on. */
enum class ScreenKind { MAIL, CHAT, NOTE, THREAD, OTHER }

/** How Maya finds the item again: a mail by subject and recipient, a chat or thread by contact, a note by title. */
data class FindKey(
    val subject: String? = null,
    val recipient: String? = null,
    val contact: String? = null,
    val title: String? = null,
    /** A phone number, when Maya knows it (only for a direct link into the chat). */
    val number: String? = null,
) {
    /** The words that name the item on a list (subject, title, contact, recipient: the first given). */
    val main: String? get() = listOf(subject, title, contact, recipient).firstOrNull { !it.isNullOrBlank() }?.trim()

    fun isEmpty(): Boolean = listOf(subject, recipient, contact, title, number).all { it.isNullOrBlank() }
}

/** Whether the app kept the unfinished part when Maya left. */
enum class Kept {
    /** Maya saw it kept ("Saved as draft", the note in the list). */
    YES,
    /** The app keeps it by itself (WhatsApp's and Messages' typed words); seen again on arrival. */
    BY_APP,
    /** Not kept: the item was still open after the keep step, or the app can't keep it. */
    NO,
    /** Closed, but Maya didn't see it kept. */
    UNKNOWN,
}

/**
 * One unfinished part left in an app: the app ([pkg], [app] its name), the screen kind, the checklist part it belongs to
 * ([part], a TaskChecklist key or "" when none), the [key] to find it by, the words typed so far ([words], or null),
 * when ([at], ms), and whether it was [kept].
 */
data class Bookmark(
    val pkg: String,
    val app: String,
    val screen: ScreenKind,
    val part: String,
    val key: FindKey,
    val words: String?,
    val at: Long,
    val kept: Kept = Kept.UNKNOWN,
) {
    /** "the mail \"Test Maya\" in Gmail", "the chat with big friend in WhatsApp". */
    fun said(): String {
        val what = when (screen) {
            ScreenKind.MAIL -> "the mail" + (key.subject?.let { " \"$it\"" } ?: key.recipient?.let { " to $it" } ?: "")
            ScreenKind.CHAT, ScreenKind.THREAD -> "the chat" + (key.contact?.let { " with $it" } ?: "")
            ScreenKind.NOTE -> "the note" + (key.title?.let { " \"$it\"" } ?: "")
            ScreenKind.OTHER -> "the screen" + (key.main?.let { " \"$it\"" } ?: "")
        }
        return "$what in $app"
    }
}
