package app.maya.lite.ret

import app.maya.lite.LiteScreen

/**
 * AG-1, r33 items 1-3: Maya's own steps to keep an unfinished part before leaving its app, and to come back to it.
 *
 * - [keep] (item 1): the recipe's keep step ([Keep]); then whether the app kept it ([Kept]).
 * - [comeBack] (item 2): the ways back in order of reliability ([ladder]): (a) the recipe's direct link to the exact
 *   item; (b) the app's own saved place by the find-key (Gmail's Drafts, the chat list, Keep's list); (c) the phone's
 *   Recents (not for Gmail); (d) when all fail: [Result.Redo] only when writing the part again is safe ([safeRedo]),
 *   else [Result.Lost] with plain words for the user.
 * - [see] (item 3): the screen check on arrival: the recipe's text check first; when the words can't be read
 *   ([Seen.UNSURE]) the screenshot-to-model check ([Hands.pictureShows]); nothing confirmed: not arrived.
 *
 * It acts only through [Hands] (Maya's own screen tools), so it is tested on the JVM with a fake phone.
 */
class Returner(private val hands: Hands) {
    /** Maya's own screen tools, as the runner uses them. */
    interface Hands {
        fun look(): LiteScreen
        /** The app opened from the launcher (by its name, [app]). True when it opened. */
        fun openApp(pkg: String, app: String): Boolean
        /** A link opened on the phone (never in Maya's own browser). True when it opened. */
        fun openLink(uri: String): Boolean
        fun tap(item: LiteScreen.Item): Boolean
        fun type(item: LiteScreen.Item, text: String): Boolean
        /** "back" or "recents". */
        fun press(button: String)
        fun pause(ms: Long)
        fun stopped(): Boolean
        /** The screenshot-to-model check: does the screen show [what]? Null when no picture check can be made. */
        fun pictureShows(what: String): Boolean?
    }

    /** A way back. */
    enum class Rung { LINK, SAVED_PLACE, RECENTS }

    sealed class Result {
        /** Back at the item by [rung]; [intact]: the unfinished part is as Maya left it. */
        data class Back(val rung: Rung, val intact: Boolean) : Result()

        /** Not found, and writing the part again is safe (nothing sent, no copy of it found where the app keeps it). */
        data class Redo(val why: String) : Result()

        /** Not found, and it isn't safe to write it again: the user is told [words]. */
        data class Lost(val words: String) : Result()
    }

    /** What Maya did on the way back (tests: the steps in order). */
    val trace = mutableListOf<String>()

    // ------------------------------------------------------------------ item 1: keep before leaving

    /** The recipe's keep step for [b] ([r] null: an app with no recipe: nothing to press, not seen kept). */
    fun keep(r: Recipe?, b: Bookmark): Kept {
        val k = r?.keep ?: return Kept.UNKNOWN
        return when (k) {
            is Keep.ByApp -> Kept.BY_APP
            is Keep.Cannot -> Kept.NO
            is Keep.Back -> {
                var s = hands.look()
                if (!k.stillOpen(s, b)) return Kept.UNKNOWN
                var notice = false
                var backs = 0
                while (k.stillOpen(s, b) && backs++ < k.backs && !hands.stopped()) {
                    trace += "back"
                    hands.press("back")
                    hands.pause(900)
                    s = hands.look()
                    notice = notice || k.notice(s)
                    k.save(s)?.let {
                        trace += "tap save"
                        hands.tap(it)
                        hands.pause(800)
                        s = hands.look()
                        notice = notice || k.notice(s)
                    }
                }
                when {
                    k.stillOpen(s, b) -> Kept.NO
                    notice || r.keptCheck(s, b) -> Kept.YES
                    else -> Kept.UNKNOWN
                }
            }
        }
    }

    // ------------------------------------------------------------------ item 3: the screen check on arrival

    /** The screen in front against [b]: the recipe's text check, then the picture check when the words can't be read. */
    fun see(r: Recipe?, b: Bookmark, s: LiteScreen = hands.look(), picture: Boolean = true): Arrival {
        val a = r?.arrive?.invoke(s, b) ?: plainArrive(s, b)
        if (a.seen != Seen.UNSURE || !picture) return a
        trace += "picture check"
        return when (hands.pictureShows(b.said())) {
            true -> a.copy(seen = Seen.MATCH)
            else -> Arrival.OTHER
        }
    }

    /** An app with no recipe: its window in front and the find-key's words on the screen; no words to compare: unsure. */
    private fun plainArrive(s: LiteScreen, b: Bookmark): Arrival {
        if (s.front?.pkg != b.pkg) return Arrival.OTHER
        val k = LiteScreen.norm(b.key.main ?: return Arrival.UNSURE)
        if (k.length < 3) return Arrival.UNSURE
        return if (s.items.any { LiteScreen.norm(it.text).contains(k) || LiteScreen.norm(it.desc).contains(k) }) Arrival(Seen.MATCH) else Arrival.UNSURE
    }

    // ------------------------------------------------------------------ item 2: back in order of reliability

    /**
     * Back to [b]'s item. [settled]: the checklist says the part ran already (done or maybe done): never written again.
     */
    fun comeBack(r: Recipe?, b: Bookmark, settled: Boolean): Result {
        var searched = false
        var found = false
        for (rung in ladder(r, b)) {
            if (hands.stopped()) return Result.Lost(STOPPED)
            val arrived = when (rung) {
                Rung.LINK -> r?.deepLink?.invoke(b)?.let { link ->
                    trace += "link"
                    if (hands.openLink(link)) {
                        hands.pause(1200)
                        true
                    } else false
                } ?: false
                Rung.SAVED_PLACE -> {
                    val got = savedPlace(r!!, b)
                    searched = searched || got.searched
                    found = found || got.found
                    got.opened
                }
                Rung.RECENTS -> fromRecents(r, b)
            }
            if (!arrived) continue
            val a = see(r, b)
            if (a.seen == Seen.MATCH) return Result.Back(rung, a.intact)
        }
        return if (safeRedo(r, b, settled, searched, found)) Result.Redo(redoWords(b))
        else Result.Lost(lostWords(r, b))
    }

    private class Place(val opened: Boolean, val searched: Boolean, val found: Boolean)

    private fun savedPlace(r: Recipe, b: Bookmark): Place {
        var searched = false
        var found = false
        loop@ for (step in r.route) {
            if (hands.stopped()) return Place(false, searched, found)
            when (step) {
                is Route.OpenApp -> {
                    trace += "open ${r.app}"
                    if (!hands.openApp(b.pkg, r.app)) return Place(false, false, false)
                    hands.pause(800)
                    // (the app may open on the item itself: then nothing more is tapped)
                    if (see(r, b, picture = false).seen == Seen.MATCH) return Place(true, false, true)
                }
                is Route.BackUntil -> {
                    var n = 0
                    while (!step.ok(hands.look()) && n++ < step.max && !hands.stopped()) {
                        trace += "back"
                        hands.press("back")
                        hands.pause(700)
                    }
                    if (!step.ok(hands.look())) return Place(false, false, false)
                }
                is Route.Tap -> {
                    val item = step.find(hands.look(), b)
                    if (item == null) {
                        if (step.optional) continue@loop
                        return Place(false, searched, found)
                    }
                    trace += "tap ${step.name}"
                    if (!hands.tap(item)) return Place(false, searched, found)
                    hands.pause(800)
                }
                is Route.Row -> {
                    var row = r.row(hands.look(), b)
                    val key = b.key.main
                    if (row == null && step.search != null && key != null) {
                        step.search?.invoke(hands.look())?.let { trace += "tap search"; hands.tap(it); hands.pause(700) }
                        val box = step.box?.invoke(hands.look())
                        if (box != null) {
                            trace += "type $key"
                            hands.type(box, key)
                            hands.pause(900)
                            row = r.row(hands.look(), b)
                        }
                    }
                    searched = true
                    if (row == null) return Place(false, true, false)
                    found = true
                    trace += "tap row"
                    if (!hands.tap(row)) return Place(false, true, true)
                    hands.pause(900)
                }
            }
        }
        return Place(true, searched, found)
    }

    private fun fromRecents(r: Recipe?, b: Bookmark): Boolean {
        trace += "recents"
        hands.press("recents")
        hands.pause(900)
        val card = Recents.cards(hands.look(), b.pkg, r?.app ?: b.app, b.key.main).firstOrNull()
        if (card == null) {
            hands.press("back")
            return false
        }
        trace += "tap card"
        if (!hands.tap(card)) return false
        hands.pause(900)
        return true
    }

    companion object {
        const val STOPPED = "Stopped."

        /** The ways back for [b], best first. */
        @JvmStatic
        fun ladder(r: Recipe?, b: Bookmark): List<Rung> {
            val out = mutableListOf<Rung>()
            if (r?.deepLink?.invoke(b) != null) out += Rung.LINK
            if (r != null && r.route.isNotEmpty() && b.key.main != null) out += Rung.SAVED_PLACE
            if (r?.recents != false) out += Rung.RECENTS
            return out
        }

        /**
         * Item 2d: writing the part again is safe only when the checklist hasn't settled it ([settled]: sent, done or
         * maybe done: run-once wins), the recipe allows it (never a mail: r32), Maya didn't see the app keep it
         * ([Kept.YES]: a copy exists somewhere), and the app's saved place was searched and holds no copy of it.
         */
        @JvmStatic
        fun safeRedo(r: Recipe?, b: Bookmark, settled: Boolean, searched: Boolean, found: Boolean): Boolean {
            if (settled || r == null || !r.redo || b.kept == Kept.YES) return false
            // (a chat's typed words are no copy anywhere: they may be typed again in the chat)
            if (b.screen == ScreenKind.CHAT || b.screen == ScreenKind.THREAD) return true
            return searched && !found
        }

        @JvmStatic
        fun redoWords(b: Bookmark): String = "Maya couldn't find " + b.said() + " again. Nothing of it was sent and no copy of it " +
            "was found, so write it again there once."

        @JvmStatic
        fun lostWords(r: Recipe?, b: Bookmark): String = "Maya couldn't get back to " + b.said() + " (it looked " +
            listOfNotNull("with a direct link".takeIf { r?.deepLink?.invoke(b) != null },
                when (r?.kind) {
                    ScreenKind.MAIL -> "in ${r.app}'s Drafts"
                    ScreenKind.NOTE -> "in ${r.app}'s list of notes"
                    ScreenKind.CHAT, ScreenKind.THREAD -> "in ${r.app}'s list of chats"
                    else -> null
                }?.takeIf { b.key.main != null },
                "in Recents".takeIf { r?.recents != false }).joinToString(", ").ifEmpty { "everywhere it could" } +
            "), and it never writes a second copy, so it stopped that part"
    }
}
