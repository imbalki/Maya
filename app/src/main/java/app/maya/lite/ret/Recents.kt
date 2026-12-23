package app.maya.lite.ret

import app.maya.lite.LiteScreen

/**
 * AG-1, r33 item 2c: the phone's Recents screen as the last automatic way back (r31's Gmail cards, for any app). Not
 * for Gmail (r32: realme's Recents carousel never reached the mail).
 *
 * Pure, for JVM tests.
 */
object Recents {
    private val AVOID = Regex("""(?iu)(close|remove|dismiss|clear|lock|app info|split|pin|freeform|small window|uninstall)""")

    /** The phone's Recents screen is in front (a launcher's window, or one called Recents / Overview). */
    @JvmStatic
    fun showing(s: LiteScreen): Boolean {
        val f = s.front ?: return false
        val p = f.pkg.orEmpty().lowercase()
        val t = f.title.orEmpty().lowercase()
        return p.contains("launcher") || p == "com.android.systemui" || t.contains("recent") || t.contains("overview")
    }

    /**
     * The app's cards on Recents, best first: one that names the item ([key]: subject, contact or title), then the card
     * before its small icon, tappable first, lower on the screen. Never a close, lock or app-info button; never the app's
     * own window. Empty when Recents isn't in front.
     */
    @JvmStatic
    fun cards(s: LiteScreen, pkg: String, app: String, key: String?): List<LiteScreen.Item> {
        if (!showing(s)) return emptyList()
        val name = LiteScreen.norm(app)
        val k = LiteScreen.norm(key.orEmpty()).takeIf { it.length >= 3 }
        val cards = s.items.filter { i ->
            val p = s.windows.getOrNull(i.window)?.pkg.orEmpty()
            val words = LiteScreen.norm(i.text + " " + i.desc)
            !i.editable && !p.startsWith(LiteScreen.OWN) && p != pkg && !AVOID.containsMatchIn(words) &&
                (name.isNotEmpty() && (LiteScreen.norm(i.text).startsWith(name) || LiteScreen.norm(i.desc).startsWith(name)) ||
                    (k != null && words.contains(k)))
        }
        fun names(i: LiteScreen.Item): Boolean = k != null && LiteScreen.norm(i.text + " " + i.desc).contains(k)
        fun icon(i: LiteScreen.Item): Boolean = i.vid.contains("icon", true) || i.cls.contains("Image", true)
        return cards.sortedWith(compareByDescending<LiteScreen.Item> { names(it) }.thenBy { icon(it) }
            .thenByDescending { it.clickable }.thenByDescending { it.y })
    }
}
