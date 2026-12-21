package app.maya.lite

import java.net.URLEncoder

/**
 * AG-1, AP-1: when Maya can't open or use an app, it asks the user before doing the task in its built-in browser
 * instead. Not installed: "Install it from the Play Store, or use the browser?" (the Play Store page opens only on
 * Install). Can't use it (App Lock, a sign-in wall, a crash, taps that keep failing): "Should I do this in the browser
 * instead?". In the browser Maya never signs in, and never adds to a cart or buys unless the user asked for that and
 * approves it on a card ([guardTap]).
 */
object Fallback {
    enum class Trouble { NOT_INSTALLED, CANT_USE }

    /** Failed taps in a row in one app before Maya offers the browser. */
    const val FAILED_TAPS = 3

    /** What open_app's answer says: not installed, can't be opened, or (null) fine. */
    @JvmStatic
    fun afterOpen(result: String): Trouble? {
        val t = result.trim()
        return when {
            t.startsWith("No installed app matches", ignoreCase = true) -> Trouble.NOT_INSTALLED
            t.contains("cannot be launched", ignoreCase = true) || t.startsWith("Could not open", ignoreCase = true) -> Trouble.CANT_USE
            else -> null
        }
    }

    private val LOCK_PKG = Regex("(?i)applock|app\\.lock|safecenter|privacy\\.?lock|lockscreen\\.app")
    private val LOCK_TEXT = Regex("(?i)^(app lock|enter (your )?(privacy|app lock) (password|pin|pattern)|draw (your )?(privacy |app lock )?pattern to (open|unlock).*|unlock to (open|use).*)$")
    private val CRASH_TEXT = Regex("(?i)(has stopped|keeps stopping|isn'?t responding|is not responding|unfortunately,? .* stopped)")
    private val WALL_TEXT = Regex("(?i)^(sign in|log in|login|sign up) to continue|^(please )?(sign|log) ?in (first|to use)")
    private val SECRET_BOX = Regex("(?i)passw|\\botp\\b|one.?time|verification code|\\bpin\\b")

    /**
     * Does the screen show an App Lock, a crash, or a sign-in wall that stops the app being used? A password or code
     * box counts only right after the app [opened] (a sign-in wall at its start; not a Wi-Fi password in Settings).
     */
    @JvmStatic
    @JvmOverloads
    fun onScreen(s: LiteScreen, opened: Boolean = true): Trouble? {
        val front = s.front
        if (front?.pkg != null && LOCK_PKG.containsMatchIn(front.pkg)) return Trouble.CANT_USE
        for (it in s.items) {
            val words = LiteScreen.norm(it.label)
            if (words.isEmpty() && it.hint.isEmpty()) continue
            if (LOCK_TEXT.matches(words) || CRASH_TEXT.containsMatchIn(words) || WALL_TEXT.containsMatchIn(words)) return Trouble.CANT_USE
            if (opened && it.editable && (SECRET_BOX.containsMatchIn(it.hint) || SECRET_BOX.containsMatchIn(it.desc))) return Trouble.CANT_USE
        }
        return null
    }

    /** The question for an app Maya can't use (asked with Yes / No). */
    @JvmStatic
    fun askBrowser(app: String): String = "I can't use $app. Should I do this in the browser instead?"

    /** The question for an app that isn't installed. */
    @JvmStatic
    fun askInstall(app: String): String = "$app isn't installed. Install $app from the Play Store, or use the browser?"

    const val YES = "Yes"
    const val NO = "No"
    const val INSTALL = "Install"
    const val USE_BROWSER = "Use the browser"

    @JvmStatic
    fun browserOptions(): List<String> = listOf(YES, NO)

    @JvmStatic
    fun installOptions(): List<String> = listOf(INSTALL, USE_BROWSER, NO)

    /** The user's answer to one of the questions above, as one of its options (typed words read loosely); null: none. */
    @JvmStatic
    fun answer(result: String): String? {
        val t = result.trim()
        if (!t.startsWith("ANSWER", ignoreCase = true)) return null
        val said = t.substringAfter(':').trim().trim('"', '\u201c', '\u201d', ' ', '.').lowercase()
        return when {
            said.startsWith("install") -> INSTALL
            said.contains("browser") || Regex("\\bweb\\b").containsMatchIn(said) -> USE_BROWSER
            said.startsWith("yes") || said == "ok" || said == "okay" || said.startsWith("sure") || said == "y" -> YES
            said.startsWith("no") || said == "n" || said.startsWith("don") || said.startsWith("stop") -> NO
            else -> null
        }
    }

    /** Sites for apps people shop and search in (India first: the user's store pages). */
    private val SITES = linkedMapOf(
        "amazon" to "https://www.amazon.in",
        "flipkart" to "https://www.flipkart.com",
        "google shopping" to "https://www.google.com/search?tbm=shop",
        "youtube" to "https://m.youtube.com",
        "myntra" to "https://www.myntra.com",
        "meesho" to "https://www.meesho.com",
        "croma" to "https://www.croma.com",
        "reliance digital" to "https://www.reliancedigital.in",
        "swiggy" to "https://www.swiggy.com",
        "zomato" to "https://www.zomato.com",
        "maps" to "https://www.google.com/maps",
        "gmail" to "https://mail.google.com",
        "wikipedia" to "https://en.m.wikipedia.org",
        "instagram" to "https://www.instagram.com",
        "facebook" to "https://m.facebook.com",
        "x" to "https://x.com",
        "twitter" to "https://x.com",
        "linkedin" to "https://www.linkedin.com",
        "chrome" to "https://www.google.com",
        "google" to "https://www.google.com",
    )

    /** Package names for the Play Store page (details); others get the store's search. */
    private val PACKAGES = mapOf(
        "amazon" to "in.amazon.mShop.android.shopping",
        "flipkart" to "com.flipkart.android",
        "youtube" to "com.google.android.youtube",
        "whatsapp" to "com.whatsapp",
        "myntra" to "com.myntra.android",
        "meesho" to "com.meesho.supply",
        "swiggy" to "in.swiggy.android",
        "zomato" to "com.application.zomato",
        "instagram" to "com.instagram.android",
    )

    private fun keyOf(app: String, table: Map<String, String>): String? {
        val a = LiteScreen.norm(app)
        return table.keys.firstOrNull { a == it } ?: table.keys.firstOrNull { k -> Regex("\\b" + Regex.escape(k) + "\\b").containsMatchIn(a) }
    }

    /** The web address that does what [app] does: its site, else a Google search for the app and the task. */
    @JvmStatic
    fun siteFor(app: String, task: String): String {
        keyOf(app, SITES)?.let { return SITES.getValue(it) }
        return "https://www.google.com/search?q=" + enc("$app ${task.take(80)}".trim())
    }

    /** The Play Store page for [app] (opened only after the user picked Install). */
    @JvmStatic
    fun playStoreUrl(app: String): String {
        keyOf(app, PACKAGES)?.let { return "market://details?id=" + PACKAGES.getValue(it) }
        return "market://search?q=" + enc(app) + "&c=apps"
    }

    /** What the model is told when the browser takes over. */
    @JvmStatic
    fun browserNote(url: String): String =
        "The user said yes: you are now in Maya's browser at $url. The list below is the web page: use tap_text, tap " +
            "(item number), type, scroll, back and open_url the same way. Never sign in, never add to cart or buy."

    // ------------------------------------------------------------------ taps that need the user

    private val CART = Regex("(?i)\\b(add to (cart|basket|bag)|buy now|buy with|place (your )?order|proceed to (buy|checkout|pay)|checkout|pay now)\\b")
    private val SIGN_IN = Regex("(?i)^(sign ?in|log ?in|login|continue with (google|facebook|apple|phone|email)|sign in with .*|log in with .*)$")
    private val WANTS_BUY = Regex("(?i)\\b(buy|order|purchase|add (it |them |this )?to (my )?(cart|basket|bag)|checkout|pay for)\\b")

    enum class TapRule { OK, NEVER_SIGN_IN, NO_CART, ASK_FIRST }

    /**
     * May Maya tap an item labelled [label] for [task]? Sign-in buttons: never (the user signs in themselves). Cart and
     * buy buttons: only when the task asks to buy or add to the cart, and then after the user's OK on a card.
     */
    @JvmStatic
    fun guardTap(label: String, task: String): TapRule {
        val l = LiteScreen.norm(label)
        if (l.isEmpty()) return TapRule.OK
        if (SIGN_IN.matches(l)) return TapRule.NEVER_SIGN_IN
        if (CART.containsMatchIn(l)) return if (WANTS_BUY.containsMatchIn(task)) TapRule.ASK_FIRST else TapRule.NO_CART
        return TapRule.OK
    }

    const val NEVER_SIGN_IN = "Maya never signs in for you. Do the task without signing in, or use done and say a sign-in is needed."
    const val NO_CART = "Maya doesn't add to a cart or buy unless you're asked to. Read the prices instead, or use done."

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}

/**
 * AG-1, AP-1: one read of Maya's built-in browser (browser_open / browser_read's text). Items are "[12] button
 * \"Add to cart\"" inside the page's lines: a tap by number clicks that ref; a tap by label finds the item whose
 * words match, as [LiteScreen.find] does on the phone.
 */
class LitePage private constructor(val text: String, val items: List<Item>) {
    data class Item(val ref: Int, val role: String, val label: String, val sensitive: Boolean) {
        val typable: Boolean get() = (role == "textbox" || role == "searchbox" || role == "combobox") && !sensitive
    }

    fun byRef(ref: Int): Item? = items.firstOrNull { it.ref == ref }

    fun find(label: String): Item? {
        val want = LiteScreen.norm(label)
        if (want.isEmpty()) return null
        fun score(i: Item) = if (i.role == "button" || i.role == "link") 1 else 0
        fun best(m: (Item) -> Boolean) = items.filter(m).maxByOrNull { score(it) }
        return best { LiteScreen.norm(it.label) == want }
            ?: if (want.length < 3) null else best { LiteScreen.norm(it.label).startsWith(want) }
                ?: best { LiteScreen.norm(it.label).contains(want) }
    }

    /** The search box first, else the first box Maya may type in. */
    fun textBox(): Item? = items.firstOrNull { it.typable && it.role == "searchbox" }
        ?: items.firstOrNull { it.typable && Regex("(?i)search").containsMatchIn(it.label) }
        ?: items.firstOrNull { it.typable }

    /** The page as the model reads it, cut to [max] characters. */
    fun compact(max: Int): String = LitePrompt.cut(text.trim(), max)

    companion object {
        private val ITEM = Regex("""\[(\d+)]\s+([a-z]+)(?:\s+"([^"]*)")?([^\[\n]*)""")

        @JvmStatic
        fun parse(text: String): LitePage {
            // (Maya's own line before the page's text is left out: the model knows it's a web page)
            val body = text.lineSequence().filterNot { it.startsWith("What follows is the page's own text") }.joinToString("\n")
            val items = ITEM.findAll(body).map {
                Item(it.groupValues[1].toInt(), it.groupValues[2], it.groupValues[3],
                    it.groupValues[4].contains("field: the user fills it in"))
            }.toList()
            return LitePage(body, items)
        }
    }
}
