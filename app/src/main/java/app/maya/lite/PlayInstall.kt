package app.maya.lite

/**
 * AG-9, AP-1: Maya installs an app the task needs from the Play Store itself, after the user picked Install on the
 * "isn't on your phone" question. It reads the Play Store's screen with these rules: which search result is the app
 * (its exact name, and its publisher when Maya knows it), where Install is, whether the app costs money (then Maya
 * stops: it never taps Buy or a price), whether it's installing, and whether it's installed (Open). Only the Play Store,
 * never another source. Pure, so it is unit-tested; [LiteAgent] does the taps and the waiting.
 */
object PlayInstall {
    const val STORE = "com.android.vending"

    /** AG-9, phone test 11: what open_url says when the phone has no Play Store (then Maya offers the web version). */
    const val NO_STORE = "PLAY STORE NOT AVAILABLE: this phone has no Google Play Store, so Maya can't install apps from it."

    /** Did open_url say the phone has no Play Store? */
    @JvmStatic
    fun noStore(result: String): Boolean = result.trim().startsWith("PLAY STORE NOT AVAILABLE")

    /**
     * AG-9, phone test 11: the market:// form of a Play Store link (opened with the Play Store's own package, so no
     * other store or chooser takes it): play.google.com/store/apps/details?id=X becomes market://details?id=X, its
     * search market://search?q=…; a market:// link stays as it is.
     */
    @JvmStatic
    fun marketUrl(url: String): String {
        val u = url.trim()
        if (u.startsWith("market://", ignoreCase = true)) return u
        val q = u.substringAfter('?', "")
        return when {
            u.contains("/store/apps/details", ignoreCase = true) -> "market://details?$q"
            u.contains("/store/search", ignoreCase = true) -> "market://search?$q"
            else -> u
        }
    }

    /** AG-9, AP-1: the approval the user's Install answer gives, for the Play Store's Install button of this one app. */
    @JvmStatic
    fun approvalText(app: String): String = "Install ${AppFinder.displayName(app)} from the Play Store"

    /** How long Maya waits for the download and install (about five minutes), and how often it looks. */
    const val WAIT_MS = 5 * 60_000L
    const val POLL_MS = 3_000L
    /** How often the chat hears that it's still installing. */
    const val PROGRESS_MS = 30_000L

    enum class Kind { INSTALL, INSTALLED, INSTALLING, PAID, SIGN_IN, RESULTS, OTHER }

    /** What the Play Store shows now; [item] is the button for INSTALL / INSTALLED, [price] the price for PAID. */
    data class State(val kind: Kind, val item: LiteScreen.Item? = null, val price: String? = null)

    private val PRICE = Regex("(?i)^(buy\\b.*|(₹|rs\\.?|inr|\\$|us\\$|€|£)\\s?\\d[\\d,]*(\\.\\d+)?|\\d[\\d,]*(\\.\\d+)?\\s?(₹|rs|inr))$")
    private val INSTALL = Regex("(?i)^(install|get|install app)$")
    private val OPEN = Regex("(?i)^(open|play|uninstall|update)$")
    private val PROGRESS = Regex("(?i)(pending|downloading|installing|waiting for download|verifying|\\d{1,3}\\s?% of|\\d{1,3}%)")
    private val SIGN_IN = Regex("(?i)^(sign in|sign in with google|add (an )?account|choose an account)$")

    private fun usable(s: LiteScreen) = s.items.filter { it.enabled && !it.covered && s.windows.getOrNull(it.window)?.pkg?.startsWith(LiteScreen.OWN) != true }

    /** Is the Play Store the app in front? */
    @JvmStatic
    fun inStore(s: LiteScreen): Boolean = s.front?.pkg == STORE

    @JvmStatic
    fun state(s: LiteScreen): State {
        val items = usable(s)
        fun btn(r: Regex) = items.firstOrNull { !it.editable && r.matches(LiteScreen.norm(it.label)) }
        // a price button means the app costs money: Maya never buys
        items.firstOrNull { !it.editable && (it.clickable || it.cls.contains("Button", true)) && PRICE.matches(LiteScreen.norm(it.label)) }
            ?.let { return State(Kind.PAID, it, it.label.trim()) }
        if (items.any { PROGRESS.containsMatchIn(it.label) }) return State(Kind.INSTALLING)
        btn(OPEN)?.let { return State(Kind.INSTALLED, it) }
        if (btn(Regex("(?i)^cancel$")) != null && btn(INSTALL) == null) return State(Kind.INSTALLING)
        btn(INSTALL)?.let { return State(Kind.INSTALL, it) }
        btn(SIGN_IN)?.let { return State(Kind.SIGN_IN, it) }
        if (items.any { it.editable && Regex("(?i)search").containsMatchIn(it.hint + it.label + it.desc) }) return State(Kind.RESULTS)
        return State(Kind.OTHER)
    }

    /**
     * The search result that is [app]: its label starts with the app's exact name, and names its publisher when Maya
     * knows it (a look-alike from someone else is never picked). Null when none is clearly it.
     */
    @JvmStatic
    fun pickResult(s: LiteScreen, app: String): LiteScreen.Item? {
        val name = LiteScreen.norm(AppFinder.displayName(app))
        if (name.isEmpty()) return null
        val publisher = AppFinder.known(app)?.publisher?.let { LiteScreen.norm(it).substringBefore(',').removeSuffix(" llc").trim() }
        val rows = usable(s).filter { !it.editable && it.label.isNotBlank() && !INSTALL.matches(LiteScreen.norm(it.label)) }
        // a row's title: its words before the first comma, colon or dash ("Pocket FM: Audio Series, Pocket FM")
        fun title(l: String) = l.removePrefix("ad ").removePrefix("ad· ").removePrefix("ad · ").split(',', ':', '|', '–', '—')
            .first().substringBefore(" - ").trim()
        fun named(l: String) = l == name || title(l) == name || l.startsWith("$name ") || l.startsWith("$name,") ||
            l.startsWith("$name:") || title(l).startsWith("$name ")
        val hits = rows.filter { named(LiteScreen.norm(it.label)) }
        if (hits.isEmpty()) return null
        if (publisher != null) { // a known app: only a row that names its publisher (never a look-alike's)
            return hits.firstOrNull { LiteScreen.norm(it.label).contains(publisher) }
        }
        fun rank(it: LiteScreen.Item): Int {
            val l = LiteScreen.norm(it.label)
            var r = 0
            if (title(l) == name || l == name) r += 4
            // the publisher has the app's own name ("Pocket FM: Audio Series, Pocket FM")
            if (l.substringAfter(',', "").split(',').any { p -> p.trim() == name }) r += 2
            if (it.clickable) r += 1
            return r
        }
        return hits.maxByOrNull { rank(it) }
    }

    /** UX-8: what the chat says while it waits. */
    @JvmStatic
    fun progress(app: String, waitedMs: Long): String {
        val min = (waitedMs / 60_000L).toInt()
        val secs = (waitedMs / 1000L).toInt()
        val t = if (min >= 1) "$min min" else "$secs s"
        return "Still installing ${AppFinder.displayName(app)} from the Play Store ($t so far)…"
    }

    @JvmStatic
    fun paid(app: String, price: String?): String =
        "${AppFinder.displayName(app)} costs money in the Play Store" + (price?.let { " ($it)" } ?: "") +
            ". Maya never buys apps, so I stopped. You can buy it yourself, or ask me to use its web version."

    @JvmStatic
    fun signIn(app: String): String =
        "The Play Store wants you to sign in with your Google account before it installs ${AppFinder.displayName(app)}. " +
            "Maya never signs in for you: sign in to the Play Store, then ask me again."

    @JvmStatic
    fun notFound(app: String): String =
        "I couldn't find ${AppFinder.displayName(app)} in the Play Store by its exact name, so I didn't install anything. " +
            "Install it yourself, or ask me to use its web version."

    @JvmStatic
    fun timedOut(app: String): String =
        "${AppFinder.displayName(app)} didn't finish installing within 5 minutes. Check the Play Store, then ask me again."

    @JvmStatic
    @JvmOverloads
    fun installedNote(app: String, task: String = ""): String =
        "The user picked Install: ${AppFinder.displayName(app)} is installed from the Play Store now and open. Go on with the task in it" +
            (if (task.isBlank()) "." else ": $task")

    /** UX-8, phone test 12: what the chat says once the new app is open and the task goes on there. */
    @JvmStatic
    fun goingOn(app: String): String = "${AppFinder.displayName(app)} is open. Going on with your task in it…"

    /** AG-9, phone test 12: how often Maya tries to open the new app (Android's list can lag), and how far apart. */
    const val OPEN_TRIES = 4
    const val OPEN_GAP_MS = 2_000L

    private val OPEN_ONLY = Regex("(?i)^(open|play)$")

    /** The Play Store's Open (or Play) button: never Uninstall or Update, which [state] also counts as installed. */
    @JvmStatic
    fun openButton(s: LiteScreen): LiteScreen.Item? =
        usable(s).firstOrNull { !it.editable && OPEN_ONLY.matches(LiteScreen.norm(it.label)) }

    /**
     * Is [app] in front now: its package [pkg] (or another package of it) when Maya knows it, else any app that isn't
     * the Play Store, the launcher or Maya? An App Lock over it counts (the user is asked to unlock it next).
     */
    @JvmStatic
    fun opened(s: LiteScreen, app: String, pkg: String?): Boolean {
        val front = s.front ?: return false
        val p = front.pkg ?: return false
        if (p == STORE) return false
        if (AppLock.locked(s)) return true // (App Lock over the new app: the user is asked to unlock it next)
        if (pkg != null) return p == pkg || AppFinder.known(app)?.also?.contains(p) == true
        return !p.contains("launcher", ignoreCase = true) && !p.startsWith(LiteScreen.OWN)
    }
}
