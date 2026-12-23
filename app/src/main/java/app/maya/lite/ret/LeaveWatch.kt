package app.maya.lite.ret

import app.maya.lite.AppFinder

/**
 * AG-1, r33 items 1, 2 and 6: when Maya's step loop bookmarks before leaving an app, and when it comes back by itself.
 *
 * - A step leaves the app in front ([leaves]) when it opens another app or a link, or is one of Maya's own steps that
 *   work in another app (a WhatsApp send, a Keep note, an SMS, a call, a mail).
 * - Maya bookmarks only when the app in front has a recipe and its screen shows unfinished work there
 *   ([Recipe.unfinished]); anything else changes nothing (item 6: single-app tasks, Maya's own SMS, WhatsApp and Keep
 *   runs never pass here, and a step that doesn't leave an app reads nothing more).
 * - Back by itself ([returnOnOpen]): the model opens the bookmarked app again: Maya opens the exact item instead of the
 *   app's home screen. [dueAfter]: one of Maya's own steps elsewhere is done and the checklist's next part is done in
 *   the bookmarked app.
 *
 * Pure, for JVM tests.
 */
object LeaveWatch {
    /** Maya's own steps that work in another app, and the app they work in (null: depends on its words). */
    private val OWN_STEPS = mapOf(
        "whatsapp" to Recipes.WHATSAPP,
        "send_screenshot" to Recipes.WHATSAPP,
        "share_table" to Recipes.WHATSAPP,
        "keep_note" to Recipes.KEEP,
        "send_sms" to Recipes.MESSAGES,
        "compose_mail" to Recipes.GMAIL,
        "call" to "dialer",
        "search_store" to "browser",
        "open_url" to "browser",
        "home" to "home",
    )

    /** Maya's own one-shot steps elsewhere: done in one go, then Maya may come back. */
    private val ONE_SHOT = setOf("whatsapp", "send_screenshot", "share_table", "keep_note", "send_sms", "call")

    /** The app package an open_app [name] opens ("WhatsApp" > com.whatsapp; Messages > Google Messages), or null. */
    @JvmStatic
    fun pkgOf(name: String?): String? {
        val q = name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val k = AppFinder.known(q) ?: return Recipes.ALL.firstOrNull { AppFinder.norm(it.app) == AppFinder.norm(q) }?.pkg
        return k.pkg ?: k.also.firstOrNull { p -> Recipes.ALL.any { it.owns(p) } } ?: k.also.firstOrNull()
    }

    /** The app a step works in ([name]: open_app's app), or null when it stays where it is. */
    @JvmStatic
    fun targetOf(kind: String, name: String?): String? = if (kind == "open_app") pkgOf(name) ?: "app:" + AppFinder.norm(name.orEmpty()) else OWN_STEPS[kind]

    /** Does the step [kind] (open_app's [name]) leave the app [front]? */
    @JvmStatic
    fun leaves(kind: String, name: String?, front: String?): Boolean {
        val to = targetOf(kind, name) ?: return false
        if (front == null) return false
        val r = Recipes.forPkg(front)
        return !(to == front || (r != null && r.owns(to)))
    }

    /** Should Maya bookmark before the step [kind] leaves [front], whose screen [unfinished] says shows unfinished work? */
    @JvmStatic
    fun bookmarkFirst(kind: String, name: String?, front: String?, unfinished: Boolean, gmailOwnedByMailSteps: Boolean): Boolean {
        if (!unfinished || !leaves(kind, name, front)) return false
        // (a mail Maya opened itself keeps r32's own way: parked and reopened by its mail steps)
        if (gmailOwnedByMailSteps && front == Recipes.GMAIL) return false
        return Recipes.forPkg(front) != null
    }

    /** The model opens the bookmarked app again: Maya brings back the exact item. */
    @JvmStatic
    fun returnOnOpen(kind: String, name: String?, b: Bookmark?): Boolean {
        if (b == null || kind != "open_app") return false
        val to = pkgOf(name) ?: return false
        return to == b.pkg || Recipes.forPkg(b.pkg)?.owns(to) == true
    }

    /** One of Maya's own steps elsewhere ([kind]) worked and the checklist's next part ([nextPart]) is the bookmarked app's. */
    @JvmStatic
    fun dueAfter(kind: String, worked: Boolean, nextPart: String?, b: Bookmark?): Boolean {
        if (b == null || !worked || kind !in ONE_SHOT) return false
        if (b.part.isNotEmpty() && b.part == nextPart) return true
        val app = Recipes.appOfPart(nextPart) ?: return false
        return app == b.pkg || Recipes.forPkg(b.pkg)?.owns(app) == true
    }

    /** What the model reads after Maya came back ([r] the result). */
    @JvmStatic
    fun said(b: Bookmark, r: Returner.Result): String = when (r) {
        is Returner.Result.Back -> " Maya went back to " + b.said() + (if (r.intact) " (as it was left)." else
            "; the words typed there earlier aren't in it any more: type them again once.")
        is Returner.Result.Redo -> " " + r.why
        is Returner.Result.Lost -> " " + r.words + "."
    }

    /** What the model reads when Maya kept the part before leaving. */
    @JvmStatic
    fun keptSaid(b: Bookmark, k: Kept): String = when (k) {
        Kept.YES -> " Maya kept " + b.said() + " before leaving (it comes back to it)."
        Kept.BY_APP -> " " + b.app + " keeps what was typed in " + b.said().substringBefore(" in ") + "; Maya comes back to it."
        Kept.UNKNOWN -> " Maya closed " + b.said() + " before leaving; it comes back to it."
        Kept.NO -> ""
    }

    /** The answer when the app can't keep the part: finish it first (item 4: never leave work half done). */
    @JvmStatic
    fun finishFirst(b: Bookmark): String = "Not done: " + b.app + " didn't keep " + b.said().substringBefore(" in ") +
        " when Maya tried to close it, so Maya doesn't leave it half done. Finish it there first (send or save it), then go on."
}
