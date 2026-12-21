package app.maya.lite

import java.net.URLEncoder
import java.util.Locale

/**
 * AG-9: Maya finds the app a task names among the apps on this phone, by its label, a common short name ("insta",
 * "yt", "wa", "gpay"), its package, or a near spelling ("flipcart", "whatsap"), so it can open ANY installed app.
 * A known app (Amazon, Instagram, WhatsApp…) also has its Play Store package and its web version, for when it isn't
 * installed (install from the Play Store, or use the web version in Maya's own browser) or can't be used.
 *
 * Pure: the installed apps come in as a list (Tools and LitePhoneImpl read them from Android's PackageManager,
 * launchable activities), so every rule here is unit-tested.
 */
object AppFinder {
    /** One launchable app on the phone. */
    data class App(val pkg: String, val label: String)

    /**
     * An app Maya knows by name. [pkg]: its Play Store package (null when it differs by phone maker: Calculator);
     * [site]: its web version (null: none); [publisher]: who publishes it in the Play Store; [webNote]: said before
     * its web version is used (WhatsApp Web needs pairing); [also]: other packages of the same app.
     */
    data class Known(
        val name: String,
        val pkg: String?,
        val site: String?,
        val publisher: String? = null,
        val aliases: List<String> = emptyList(),
        val webNote: String? = null,
        val also: List<String> = emptyList(),
        /**
         * AG-9, phone test 11: an app built into the phone (Settings, Phone, Messages…): it is always there, has no
         * web version and is never installed; [also] then holds its packages on the common phone makes.
         */
        val system: Boolean = false,
    )

    sealed class Match {
        data class One(val app: App) : Match()
        data class Many(val apps: List<App>) : Match()
        object None : Match()
    }

    /** Apps people ask for, India first. Aliases are lower case, as they are typed or said. */
    val KNOWN: List<Known> = listOf(
        Known("Amazon", "in.amazon.mShop.android.shopping", "https://www.amazon.in", "Amazon Mobile LLC",
            listOf("amazon shopping", "amazon india", "amazon.in", "amzn"), also = listOf("com.amazon.mShop.android.shopping")),
        Known("Flipkart", "com.flipkart.android", "https://www.flipkart.com", "Flipkart", listOf("flipkart online shopping", "fk")),
        Known("YouTube", "com.google.android.youtube", "https://m.youtube.com", "Google LLC", listOf("yt", "you tube")),
        Known("Instagram", "com.instagram.android", "https://www.instagram.com", "Instagram", listOf("insta", "ig"),
            also = listOf("com.instagram.lite")),
        Known("WhatsApp", "com.whatsapp", "https://web.whatsapp.com", "WhatsApp LLC", listOf("wa", "whats app", "watsapp", "whatsup"),
            webNote = "WhatsApp's web version works only after you pair it with WhatsApp on a phone (scan its QR code)."),
        Known("WhatsApp Business", "com.whatsapp.w4b", "https://web.whatsapp.com", "WhatsApp LLC", listOf("whatsapp business", "wa business"),
            webNote = "WhatsApp's web version works only after you pair it with WhatsApp on a phone (scan its QR code)."),
        Known("Gmail", "com.google.android.gm", "https://mail.google.com", "Google LLC", listOf("google mail", "gmail app")),
        Known("Maps", "com.google.android.apps.maps", "https://maps.google.com", "Google LLC", listOf("google maps", "gmaps", "map")),
        Known("Zomato", "com.application.zomato", "https://www.zomato.com", "Zomato", listOf("zomato food")),
        Known("Swiggy", "in.swiggy.android", "https://www.swiggy.com", "Swiggy", listOf("swiggy food", "instamart")),
        Known("Myntra", "com.myntra.android", "https://www.myntra.com", "Myntra", listOf("myntra fashion")),
        Known("Meesho", "com.meesho.supply", "https://www.meesho.com", "Meesho"),
        Known("Ajio", "com.ril.ajio", "https://www.ajio.com", "Reliance Retail"),
        Known("Nykaa", "com.fsn.nykaa", "https://www.nykaa.com", "Nykaa"),
        Known("BigBasket", "com.bigbasket.mobileapp", "https://www.bigbasket.com", "BigBasket", listOf("big basket", "bb")),
        Known("Blinkit", "com.grofers.customerapp", "https://blinkit.com", "Blinkit", listOf("grofers")),
        Known("Zepto", "com.zeptoconsumerapp", "https://www.zeptonow.com", "Zepto"),
        Known("JioMart", "com.jpl.jiomart", "https://www.jiomart.com", "Reliance Retail", listOf("jio mart")),
        Known("Croma", "com.croma.app", "https://www.croma.com", "Croma"),
        Known("Reliance Digital", null, "https://www.reliancedigital.in", aliases = listOf("reliancedigital")),
        Known("X", "com.twitter.android", "https://x.com", "X Corp.", listOf("twitter", "x app", "x twitter")),
        Known("Facebook", "com.facebook.katana", "https://m.facebook.com", "Meta Platforms, Inc.", listOf("fb"),
            also = listOf("com.facebook.lite")),
        Known("Messenger", "com.facebook.orca", "https://www.messenger.com", "Meta Platforms, Inc.", listOf("fb messenger", "facebook messenger")),
        Known("LinkedIn", "com.linkedin.android", "https://www.linkedin.com", "LinkedIn", listOf("linked in")),
        Known("Telegram", "org.telegram.messenger", "https://web.telegram.org", "Telegram FZ-LLC"),
        Known("Snapchat", "com.snapchat.android", "https://www.snapchat.com", "Snap Inc", listOf("snap")),
        Known("Spotify", "com.spotify.music", "https://open.spotify.com", "Spotify AB"),
        Known("Netflix", "com.netflix.mediaclient", "https://www.netflix.com", "Netflix, Inc."),
        Known("Prime Video", "com.amazon.avod.thirdpartyclient", "https://www.primevideo.com", "Amazon Mobile LLC", listOf("amazon prime video", "prime")),
        Known("JioCinema", "com.jio.media.ondemand", "https://www.jiocinema.com", aliases = listOf("jio cinema", "jiohotstar", "hotstar")),
        Known("Google Pay", "com.google.android.apps.nbu.paisa.user", null, "Google LLC", listOf("gpay", "g pay", "tez")),
        Known("PhonePe", "com.phonepe.app", null, "PhonePe", listOf("phone pe")),
        Known("Paytm", "net.one97.paytm", null, "Paytm", listOf("pay tm")),
        Known("Uber", "com.ubercab", "https://m.uber.com", "Uber Technologies, Inc."),
        Known("Ola", "com.olacabs.customer", "https://book.olacabs.com", "Ola"),
        Known("Rapido", "com.rapido.passenger", null, "Rapido"),
        Known("IRCTC", "cris.org.in.prs.ima", "https://www.irctc.co.in", aliases = listOf("irctc rail connect", "train booking")),
        Known("MakeMyTrip", "com.makemytrip", "https://www.makemytrip.com", aliases = listOf("make my trip", "mmt")),
        Known("BookMyShow", "com.bt.bms", "https://in.bookmyshow.com", aliases = listOf("book my show", "bms")),
        Known("Truecaller", "com.truecaller", "https://www.truecaller.com", "Truecaller"),
        Known("Chrome", "com.android.chrome", "https://www.google.com", "Google LLC", listOf("google chrome")),
        Known("Google", "com.google.android.googlequicksearchbox", "https://www.google.com", "Google LLC", listOf("google search", "google app")),
        Known("Google Shopping", null, "https://www.google.com/search?tbm=shop", aliases = listOf("google shop")),
        Known("Wikipedia", "org.wikipedia", "https://en.m.wikipedia.org", "Wikimedia Foundation", listOf("wiki")),
        Known("Drive", "com.google.android.apps.docs", "https://drive.google.com", "Google LLC", listOf("google drive")),
        Known("Photos", "com.google.android.apps.photos", "https://photos.google.com", "Google LLC", listOf("google photos")),
        Known("Google Tasks", "com.google.android.apps.tasks", "https://tasks.google.com", "Google LLC", listOf("tasks", "google task")),
        Known("Google Keep", "com.google.android.keep", "https://keep.google.com", "Google LLC", listOf("keep", "keep notes")),
        Known("Calendar", "com.google.android.calendar", "https://calendar.google.com", "Google LLC", listOf("google calendar")),
        Known("Play Store", "com.android.vending", null, "Google LLC", listOf("google play", "play", "playstore", "google play store"),
            system = true),
        // the phone maker's own apps (AG-9, phone test 11): their package differs by phone, so they're found by the
        // packages below (realme / OPPO / OnePlus, Samsung, Xiaomi, Google, stock Android) and else by their label
        Known("Settings", null, null, aliases = listOf("setting", "phone settings", "android settings", "system settings"),
            also = listOf("com.android.settings", "com.coloros.settings", "com.oplus.settings"), system = true),
        Known("Phone", null, null, aliases = listOf("dialer", "dialler", "phone app", "call app", "phone dialer"),
            also = listOf("com.google.android.dialer", "com.android.dialer", "com.samsung.android.dialer", "com.oplus.dialer",
                "com.android.contacts"), system = true),
        Known("Messages", null, null, aliases = listOf("sms", "messaging", "sms app", "text messages", "message"),
            also = listOf("com.google.android.apps.messaging", "com.android.mms", "com.samsung.android.messaging",
                "com.android.messaging", "com.oplus.mms"), system = true),
        Known("Contacts", null, null, aliases = listOf("contact", "people"),
            also = listOf("com.google.android.contacts", "com.android.contacts", "com.samsung.android.app.contacts",
                "com.oplus.contacts"), system = true),
        Known("Camera", null, null, aliases = listOf("cam"),
            also = listOf("com.oplus.camera", "com.oppo.camera", "com.android.camera", "com.android.camera2",
                "com.google.android.GoogleCamera", "com.sec.android.app.camera"), system = true),
        Known("Gallery", null, null, aliases = listOf("photo gallery", "pictures", "album", "albums"),
            also = listOf("com.coloros.gallery3d", "com.oplus.gallery", "com.android.gallery3d", "com.sec.android.gallery3d",
                "com.miui.gallery"), system = true),
        Known("Clock", null, null, aliases = listOf("alarm", "alarms", "timer", "stopwatch"),
            also = listOf("com.google.android.deskclock", "com.android.deskclock", "com.coloros.alarmclock",
                "com.oplus.alarmclock", "com.sec.android.app.clockpackage"), system = true),
        Known("Calculator", null, null, aliases = listOf("calc", "calculater"),
            also = listOf("com.google.android.calculator", "com.android.calculator2", "com.coloros.calculator",
                "com.oplus.calculator", "com.sec.android.app.popupcalculator", "com.miui.calculator"), system = true),
        Known("File Manager", null, null, aliases = listOf("files", "my files", "file explorer", "file manager app"),
            also = listOf("com.coloros.filemanager", "com.oplus.filemanager", "com.google.android.apps.nbu.files",
                "com.android.documentsui", "com.sec.android.app.myfiles", "com.mi.android.globalFileexplorer"), system = true),
    )

    private val FILLER = Regex("(?i)^(open|launch|start|use)\\s+|^(the|my)\\s+|\\s+(app|application)$")

    /** The query as Maya compares it: lower case, words only, without "open", "the", "app". */
    @JvmStatic
    fun norm(s: String): String {
        var t = s.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}.]+"), " ").trim()
        var before: String
        do {
            before = t
            t = FILLER.replace(t, "").trim()
        } while (t != before && t.isNotEmpty())
        return t.ifEmpty { s.lowercase(Locale.ROOT).trim() }
    }

    private fun bare(s: String) = norm(s).replace(" ", "").replace(".", "")

    /** The known app this name means (by its name, an alias, its package, or a near spelling of its name). */
    @JvmStatic
    fun known(query: String): Known? {
        val q = norm(query)
        if (q.isEmpty()) return null
        val b = q.replace(" ", "")
        KNOWN.firstOrNull { it.pkg.equals(query.trim(), ignoreCase = true) || it.also.any { p -> p.equals(query.trim(), ignoreCase = true) } }?.let { return it }
        KNOWN.firstOrNull { norm(it.name) == q || bare(it.name) == b }?.let { return it }
        KNOWN.firstOrNull { k -> k.aliases.any { it == q || it.replace(" ", "") == b } }?.let { return it }
        // a near spelling of a known name ("flipcart", "instagarm"): long enough not to be another word
        if (b.length >= 5) {
            KNOWN.filter { k -> close(b, bare(k.name)) }.singleOrNull()?.let { return it }
        }
        return null
    }

    /** The name to show for what the task called [query]: the known app's name, else the words as given. */
    @JvmStatic
    fun displayName(query: String): String = known(query)?.name ?: query.trim().let { t ->
        val n = FILLER.replace(t, "").trim().ifEmpty { t }
        if (n.isNotEmpty() && n[0].isLowerCase()) n.replaceFirstChar { it.titlecase(Locale.ROOT) } else n
    }

    /**
     * AG-9: the installed app [query] means. One: open it. Many: equally good matches (two apps both labelled
     * "Camera"), so Maya doesn't guess. None: it isn't installed. A known app with its own package ("amazon": Amazon
     * Shopping) counts only by that package or an app labelled exactly so, never a cousin (Amazon Music, Alexa).
     */
    @JvmStatic
    fun resolve(query: String, installed: List<App>): Match {
        val raw = query.trim()
        if (raw.isEmpty() || installed.isEmpty()) return Match.None
        // a package name, as given
        installed.firstOrNull { it.pkg.equals(raw, ignoreCase = true) }?.let { return Match.One(it) }
        val q = norm(raw)
        val k = known(raw)
        // the known app's own package ("amazon" is Amazon Shopping, not Amazon Music or Alexa); a built-in app by its
        // packages in their order (the first one the phone has: realme's dialer before its contacts app)
        if (k != null) {
            val pkgs = listOfNotNull(k.pkg) + k.also
            for (p in pkgs) installed.firstOrNull { it.pkg.equals(p, ignoreCase = true) }?.let { return Match.One(it) }
        }
        val wants = listOfNotNull(q, k?.let { norm(it.name) }) + (k?.aliases ?: emptyList())
        var best = 0
        val top = mutableListOf<App>()
        for (a in installed) {
            var s = wants.maxOf { score(it, a) }
            if (k?.pkg != null && s < 100) s = 0
            if (s == 0 || s < best) continue
            if (s > best) {
                best = s
                top.clear()
            }
            if (top.none { it.pkg == a.pkg }) top += a
        }
        return when {
            top.isEmpty() -> Match.None
            top.size == 1 -> Match.One(top[0])
            else -> Match.Many(top.sortedBy { it.label.length }.take(4))
        }
    }

    /** How well [q] names app [a]: 0 not at all; higher is better. */
    private fun score(q: String, a: App): Int {
        if (q.isEmpty()) return 0
        val l = norm(a.label)
        val lb = l.replace(" ", "")
        val qb = q.replace(" ", "")
        val words = l.split(' ').filter { it.isNotEmpty() }
        return when {
            l == q || lb == qb -> 100
            qb.length >= 2 && l.startsWith(q) && (l.length == q.length || !l[q.length].isLetterOrDigit()) -> 90 // "amazon" → "Amazon Shopping"
            qb.length >= 3 && lb.startsWith(qb) -> 80 // "insta" → "Instagram"
            qb.length >= 3 && words.any { it.startsWith(qb) } -> 70 // "pay" → "Google Pay"
            qb.length >= 4 && lb.contains(qb) -> 60
            qb.length >= 5 && (close(qb, lb) || words.any { it.length >= 4 && close(qb, it) }) -> 50 // "flipcart"
            qb.length >= 4 && a.pkg.lowercase(Locale.ROOT).split('.').any { it == qb } -> 40 // "spotify" → com.spotify.music
            else -> 0
        }
    }

    /** Near spellings: one letter off for short words, two for long ones. */
    @JvmStatic
    fun close(a: String, b: String): Boolean {
        if (a == b) return true
        val max = if (minOf(a.length, b.length) >= 8) 2 else 1
        if (kotlin.math.abs(a.length - b.length) > max) return false
        return distance(a, b) <= max
    }

    private fun distance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return prev[b.length]
    }

    // ------------------------------------------------------------------ AG-9, phone test 11: built-in apps

    /** Is [query] an app built into the phone (Settings, Phone, Messages…)? Never installed, never a web version. */
    @JvmStatic
    fun isSystem(query: String): Boolean = known(query)?.system == true || settingsPage(query) != null

    /** The packages a built-in app has on the common phone makes (empty: not a built-in app). */
    @JvmStatic
    fun systemPackages(query: String): List<String> = known(query)?.takeIf { it.system }?.let { listOfNotNull(it.pkg) + it.also }
        ?: emptyList()

    /** A page of Settings: its name and Android's intent action for it. */
    data class SettingsPage(val name: String, val action: String)

    private val PAGES = listOf(
        Regex("(?i)\\bwi-?fi\\b|\\bwireless\\b") to SettingsPage("Wi-Fi settings", "android.settings.WIFI_SETTINGS"),
        Regex("(?i)\\bbluetooth\\b") to SettingsPage("Bluetooth settings", "android.settings.BLUETOOTH_SETTINGS"),
        Regex("(?i)\\b(location|gps)\\b") to SettingsPage("Location settings", "android.settings.LOCATION_SOURCE_SETTINGS"),
        Regex("(?i)\\b(airplane|aeroplane|flight) mode\\b") to SettingsPage("Airplane mode settings", "android.settings.AIRPLANE_MODE_SETTINGS"),
        Regex("(?i)\\b(mobile data|data roaming|sim card|sim settings)\\b") to SettingsPage("Mobile network settings", "android.settings.DATA_ROAMING_SETTINGS"),
        Regex("(?i)\\b(brightness|display|dark mode|screen timeout)\\b") to SettingsPage("Display settings", "android.settings.DISPLAY_SETTINGS"),
        Regex("(?i)\\b(sound|volume|ringtone|vibrat\\w*)\\b") to SettingsPage("Sound settings", "android.settings.SOUND_SETTINGS"),
        Regex("(?i)\\b(hotspot|tethering)\\b") to SettingsPage("Hotspot settings", "android.settings.WIRELESS_SETTINGS"),
        Regex("(?i)\\b(battery|battery saver)\\b") to SettingsPage("Battery settings", "android.intent.action.POWER_USAGE_SUMMARY"),
        Regex("(?i)\\b(date|time zone)\\b") to SettingsPage("Date and time settings", "android.settings.DATE_SETTINGS"),
        Regex("(?i)\\b(nfc)\\b") to SettingsPage("NFC settings", "android.settings.NFC_SETTINGS"),
    )

    /**
     * AG-9, phone test 11 ("Settings, turn on Wi-Fi"): the page of Settings that [words] name ("Wi-Fi settings",
     * "bluetooth"), opened straight with its intent; null when they name none.
     */
    @JvmStatic
    fun settingsPage(words: String): SettingsPage? = PAGES.firstOrNull { it.first.containsMatchIn(words) }?.second

    /** Is [query] Settings itself ("Settings", "phone settings")? */
    @JvmStatic
    fun isSettings(query: String): Boolean = known(query)?.name == "Settings"

    /** The known app whose web version [url] is (its site's host), or null. */
    @JvmStatic
    fun forSite(url: String): Known? {
        val host = hostOf(url) ?: return null
        return KNOWN.firstOrNull { k -> k.site != null && k.pkg != null && hostOf(k.site) == host }
    }

    private fun hostOf(url: String): String? {
        val m = Regex("(?i)^https?://([^/:?#]+)").find(url.trim()) ?: return null
        return m.groupValues[1].lowercase(Locale.ROOT).removePrefix("www.").removePrefix("m.")
    }

    /** Is [url] a Play Store link (market:// or play.google.com's app pages)? */
    @JvmStatic
    fun isStoreLink(url: String): Boolean {
        val u = url.trim().lowercase(Locale.ROOT)
        return u.startsWith("market://") || Regex("^https?://play\\.google\\.com/store/").containsMatchIn(u)
    }

    // ------------------------------------------------------------------ AG-9: Play Store and web version

    /** The Play Store page for [query]: its details page when Maya knows the package, else the store's search. */
    @JvmStatic
    fun playStoreUrl(query: String): String {
        known(query)?.pkg?.let { return "market://details?id=$it" }
        return "market://search?q=" + enc(displayName(query)) + "&c=apps"
    }

    /** The web version of [query] (Maya's own browser), else a search for its official site. */
    @JvmStatic
    fun webUrl(query: String, task: String = ""): String {
        known(query)?.site?.let { return it }
        val words = displayName(query) + " official site"
        return "https://www.google.com/search?q=" + enc(words)
    }

    /** Has [query] a web version Maya knows (else it searches for one)? */
    @JvmStatic
    fun hasKnownSite(query: String): Boolean = known(query)?.site != null

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}
