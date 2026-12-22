package app.maya.lite

/**
 * AG-1, AG-9, AP-1: when Maya can't open or use an app, it asks the user with real buttons (in the chat, on the card
 * over the real screen, in the notification), and the question stays until they answer. Not installed: "<App> isn't
 * on your phone. Install it from the Play Store, or use the web version?" (Install / Use the web version / Cancel):
 * Install has Maya itself install it from the Play Store (only there, never a paid app) and go on in it ([PlayInstall]).
 * Can't use it (App Lock, a sign-in wall, a crash, taps that keep failing): "Use the web version … instead?". The web
 * version opens in Maya's own browser, where Maya never signs in, and never adds to a cart or buys unless the user
 * asked for that and approves it on a card ([guardTap]).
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

    /** AG-9, UX-8: the question for an installed app Maya can't use (App Lock declined, a sign-in wall, a crash, taps). */
    @JvmStatic
    fun askBrowser(app: String): String {
        val name = AppFinder.displayName(app)
        return "I can't use $name here. Use the web version of $name in Maya's browser instead?"
    }

    /** AG-9, UX-8: the question for an app that isn't on the phone (it stays until the user answers). */
    @JvmStatic
    fun askInstall(app: String): String {
        val name = AppFinder.displayName(app)
        return "$name isn't on your phone. Install it from the Play Store, or use the web version?"
    }

    const val YES = "Yes"
    const val NO = "No"
    const val INSTALL = "Install"
    /** AG-9: go on with the same task on the app's web version, in Maya's own browser. */
    const val USE_WEB = "Use the web version"
    const val CANCEL = "Cancel"

    /** The buttons for an app Maya can't use. */
    @JvmStatic
    fun browserOptions(): List<String> = listOf(USE_WEB, CANCEL)

    /** The buttons for an app that isn't installed. */
    @JvmStatic
    fun installOptions(): List<String> = listOf(INSTALL, USE_WEB, CANCEL)

    /** The user's answer to one of the questions above, as one of its options (typed words read loosely); null: none. */
    @JvmStatic
    fun answer(result: String): String? {
        val t = result.trim()
        if (!t.startsWith("ANSWER", ignoreCase = true)) return null
        val said = t.substringAfter(':').trim().trim('"', '\u201c', '\u201d', ' ', '.').lowercase()
        return when {
            said.startsWith("install") || said.contains("play store") -> INSTALL
            said.contains("browser") || Regex("\\b(web|website|site)\\b").containsMatchIn(said) -> USE_WEB
            said.startsWith("yes") || said == "ok" || said == "okay" || said.startsWith("sure") || said == "y" -> YES
            said.startsWith("cancel") || said.startsWith("no") || said == "n" || said.startsWith("don") || said.startsWith("stop") -> CANCEL
            else -> null
        }
    }

    /** The web address that does what [app] does: its web version, else a search for its official site. */
    @JvmStatic
    fun siteFor(app: String, task: String): String = AppFinder.webUrl(app, task)

    /** The Play Store page for [app] (opened only after the user picked Install). */
    @JvmStatic
    fun playStoreUrl(app: String): String = AppFinder.playStoreUrl(app)

    /** What the model is told when the browser takes over. */
    @JvmStatic
    fun browserNote(url: String): String =
        "The user said yes: you are now in Maya's browser at $url. Go on with the same task here (search for what it " +
            "needs, then finish it). The list below is the web page: use tap_text, tap " +
            "(item number), type, scroll, back and open_url the same way. " + app.maya.web.SiteSearch.HINT +
            ". Pop-ups are closed for you. Never sign in, never add to cart or buy."

    // ------------------------------------------------------------------ taps that need the user

    private val CART = Regex("(?i)\\b(add to (cart|basket|bag)|buy now|buy with|place (your )?order|proceed to (buy|checkout|pay)|checkout|pay now)\\b")
    private val SIGN_IN = Regex("(?i)^(sign ?in|log ?in|login|continue with (google|facebook|apple|phone|email)|sign in with .*|log in with .*)$")
    private val WANTS_BUY = Regex("(?i)\\b(buy|order|purchase|add\\b.{0,40}?\\bto (my |the )?(cart|basket|bag)|checkout|pay for)\\b")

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

    /** AG-1, phone test 14: the page's own address (its "URL:" line), or null. */
    val url: String? get() = Regex("(?m)^URL: (https?://\\S+)").find(text)?.groupValues?.get(1)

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
    fun compact(max: Int): String = LitePrompt.cut(SecretMask.maskText(text.trim()), max) // (AP-1: masked before the cut)

    /** The page's own lines (after its Page/URL lines), whose length a scroll moves through. */
    val body: String get() = if (text.contains("\n\n")) text.substringAfter("\n\n") else text

    private val head: String get() = if (text.contains("\n\n")) text.substringBefore("\n\n") else ""

    /**
     * AG-1, phone test 15 (18 steps of scrolling Amazon showed the model the same top of the page each time): the page
     * from [offset] characters of its own lines on, at a line's start, its Page/URL lines kept, cut to [max]. Offset 0
     * is [compact].
     */
    fun window(offset: Int, max: Int): String {
        val b = body
        if (offset <= 0 || b.isEmpty()) return compact(max)
        val at = offset.coerceAtMost(b.length - 1)
        val start = b.lastIndexOf('\n', at).let { if (it < 0) 0 else it + 1 }
        val shown = head + "\n(…the top of the page is above: scroll up to see it again)\n" + b.substring(start)
        return LitePrompt.cut(SecretMask.maskText(shown.trim()), max)
    }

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
