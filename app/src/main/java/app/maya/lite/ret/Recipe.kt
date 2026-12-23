package app.maya.lite.ret

import app.maya.lite.LiteScreen

/**
 * AG-1, r33 item 5: how one app keeps an unfinished part and how Maya finds it again, as a small data entry. One per
 * app ([Recipes]); an app with none falls back to Recents, then the safe-redo rule ([Returner]).
 *
 * - [keep]: the app's keep step before Maya leaves ([Keep]);
 * - [route]: the way to the app's own saved place for the item (Gmail's Drafts, the chat list, the notes list);
 * - [deepLink]: a link that opens the exact item, when the app has one and Maya knows what it needs;
 * - [recents]: whether the phone's Recents screen is tried (false for Gmail: r32, realme's Recents never reached it);
 * - [redo]: whether the unfinished part may be written again when it can't be found (never for a mail: r32);
 * - [unfinished]/[keyOf]/[wordsOf]: what the screen shows before leaving; [arrive]: the screen check on arrival;
 *   [row]: the item's row on the app's list by its find-key; [keptCheck]: the list shows the item kept;
 * - [labels]: the screen words this recipe relies on (the phone must confirm them).
 *
 * Pure, for JVM tests.
 */
class Recipe(
    val pkg: String,
    val also: List<String> = emptyList(),
    val app: String,
    val kind: ScreenKind,
    val keep: Keep,
    val route: List<Route>,
    val labels: List<String>,
    val deepLink: (Bookmark) -> String? = { null },
    val recents: Boolean = true,
    val redo: Boolean = true,
    val unfinished: (LiteScreen) -> Boolean,
    val keyOf: (LiteScreen) -> FindKey,
    val wordsOf: (LiteScreen) -> String? = { null },
    val arrive: (LiteScreen, Bookmark) -> Arrival,
    val row: (LiteScreen, Bookmark) -> LiteScreen.Item?,
    val keptCheck: (LiteScreen, Bookmark) -> Boolean = { _, _ -> false },
) {
    /** Is [p] this app's package (exactly, or one of [also])? */
    fun owns(p: String?): Boolean = p != null && (p == pkg || p in also)

    /** The bookmark for the unfinished part on [s], for the checklist part [part], at [at]. */
    fun bookmark(s: LiteScreen, part: String, at: Long): Bookmark =
        Bookmark(s.front?.pkg ?: pkg, app, kind, part, keyOf(s), wordsOf(s)?.trim()?.takeIf { it.isNotEmpty() }, at)
}

/** The keep step before leaving an app. */
sealed class Keep {
    /** The app keeps the part by itself (WhatsApp's and Messages' typed words): nothing to press. */
    object ByApp : Keep()

    /**
     * Back closes the item and the app keeps it: at most [backs] presses (the first may only close the keyboard), a
     * "Save?" question's [save] button, the app's [notice] ("Saved as draft"); [stillOpen]: the item is still on the
     * screen.
     */
    class Back(
        val backs: Int,
        val save: (LiteScreen) -> LiteScreen.Item?,
        val notice: (LiteScreen) -> Boolean,
        val stillOpen: (LiteScreen, Bookmark) -> Boolean,
    ) : Keep()

    /** The app can't keep the part: it is finished before Maya leaves (the planner's preference, item 4). */
    object Cannot : Keep()
}

/** One step of the way back to an app's saved place. */
sealed class Route {
    /** The app opened from the launcher. */
    object OpenApp : Route()

    /** Back, at most [max] times, until [ok] shows (the app's list). */
    class BackUntil(val name: String, val max: Int, val ok: (LiteScreen) -> Boolean) : Route()

    /** A tap on what [find] gives (a menu, a folder, a pencil); [optional]: skipped when it doesn't show. */
    class Tap(val name: String, val find: (LiteScreen, Bookmark) -> LiteScreen.Item?, val optional: Boolean = false) : Route()

    /**
     * The item's row on the list by its find-key ([Recipe.row]); when it doesn't show, the app's [search] button and
     * the find-key typed into its [box], then the row again.
     */
    class Row(
        val search: ((LiteScreen) -> LiteScreen.Item?)? = null,
        val box: ((LiteScreen) -> LiteScreen.Item?)? = null,
    ) : Route()
}

/** What the screen check on arrival saw. */
enum class Seen {
    /** The bookmarked item (its subject, contact or title matches). */
    MATCH,
    /** Another screen or another item. */
    OTHER,
    /** The app's item screen, but its words can't be read: the screenshot-to-model check decides. */
    UNSURE,
}

/** The screen check's answer: [seen], and whether the unfinished part is as Maya left it ([intact]). */
data class Arrival(val seen: Seen, val intact: Boolean = true) {
    companion object {
        val OTHER = Arrival(Seen.OTHER, false)
        val UNSURE = Arrival(Seen.UNSURE, true)
    }
}
