package app.maya.lite

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-9, AP-1: an app the task needs that isn't on the phone: Maya asks (Install / Use the web version / Cancel, real
 * buttons, no timeout); Install has Maya install it from the Play Store only (never a paid app), wait for it and go on
 * in it; Use the web version opens its site in Maya's own browser (browser_open, never Chrome).
 */
class PlayInstallTest {
    private class Phone(var screen: String) {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return screen
            if (n == "browser_read") return FallbackTest.AMAZON
            return on[n]?.invoke(a) ?: "ok"
        }
        fun names() = calls.map { it.first }.filter { it != "read_screen" && it != "browser_read" && it != "wait" }
        fun all(n: String) = calls.filter { it.first == n }.map { it.second }
    }

    private class Run(val events: MutableList<JSONObject> = mutableListOf()) {
        val result: String get() = events.last { it.getString("type") == "result" }.getString("result")
        val steps: List<String> get() = events.filter { it.getString("type") == "maya_step" }.map { it.getString("text") }
    }

    private fun agent(p: Phone, task: String, answers: List<String>, lp: LitePhone = LitePhone.NONE): Pair<Run, LiteAgent> {
        val q = ArrayDeque(answers)
        val r = Run()
        val a = LiteAgent("s", { q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" },
            p::tool, { r.events += it }, { false }, cloud = true, phone = lp)
        a.run(task, "")
        return r to a
    }

    private val home = """
## App window [com.android.launcher] "Home" (active)
[0] TextView "Clock" @100,100 {click}
""".trimIndent()

    private val results = """
## App window [com.android.vending] "Google Play Store" (active)
[0] EditText "Search apps & games" @360,100 {click edit}
[1] View "Pocket FM Lite: audio player, Fake Dev Studio" @300,300 {click}
[2] View "Pocket FM: Audio Series, Pocket FM" @300,500 {click}
[3] Button "Install" @600,500 {click}
""".trimIndent()

    private val details = """
## App window [com.android.vending] "Google Play Store" (active)
[0] TextView "Pocket FM: Audio Series" @300,200
[1] Button "Install" @600,700 {click}
""".trimIndent()

    private val paidPage = """
## App window [com.android.vending] "Google Play Store" (active)
[0] TextView "Nova Launcher Prime" @300,200
[1] Button "₹99.00" @600,700 {click}
""".trimIndent()

    private val novaResults = """
## App window [com.android.vending] "Google Play Store" (active)
[0] View "Nova Launcher Prime, TeslaCoil Software" @300,300 {click}
""".trimIndent()

    private val downloading = """
## App window [com.android.vending] "Google Play Store" (active)
[0] TextView "Pending…" @300,600
[1] Button "Cancel" @200,700 {click}
""".trimIndent()

    private val opened = """
## App window [com.pocketfm.novel] "Pocket FM" (active)
[0] EditText "Search shows" (hint) @360,150 {click edit}
""".trimIndent()

    @Test
    fun ag9_installFromSearch_picksExactAppNotLookAlike_waitsWithProgress_opensIt() {
        val p = Phone(home)
        var has = false
        var polls = 0
        val lp = object : LitePhone by LitePhone.NONE {
            override fun installed(app: String): Boolean? = has
        }
        p.on["open_app"] = { if (has) { p.screen = opened; "Opened Pocket FM (com.pocketfm.novel)." } else "No installed app matches 'Pocket FM'." }
        p.on["ask"] = { "ANSWER: \u201cInstall\u201d" }
        p.on["open_url"] = { p.screen = results; "Opened." }
        p.on["tap"] = { a -> if (a.optInt("element") == 2) p.screen = details else p.screen = downloading; "Tapped." }
        p.on["wait"] = { if (++polls >= 12) has = true; "Waited." }
        val (r, _) = agent(p, "Play a horror story in Pocket FM", listOf("""{"action":"open_app","name":"Pocket FM"}"""), lp)
        assertTrue(p.all("open_url").single().getString("url").startsWith("market://search?q=Pocket+FM"))
        // the result named exactly Pocket FM (not the look-alike), then Install on its page
        assertEquals(listOf(2, 1), p.all("tap").map { it.getInt("element") })
        assertTrue(r.steps.any { it.startsWith("Still installing Pocket FM") })
        assertTrue(r.steps.contains("Pocket FM is installed. Opening it…"))
        assertEquals(2, p.all("open_app").size)
        assertFalse(p.names().contains("browser_open"))
    }

    @Test
    fun ag9_paidApp_neverBought() {
        val p = Phone(home)
        p.on["open_app"] = { "No installed app matches 'Nova Launcher Prime'." }
        p.on["ask"] = { "ANSWER: \u201cInstall\u201d" }
        p.on["open_url"] = { p.screen = novaResults; "Opened." }
        p.on["tap"] = { p.screen = paidPage; "Tapped." }
        val (r, _) = agent(p, "Open Nova Launcher Prime", listOf("""{"action":"open_app","name":"Nova Launcher Prime"}"""))
        // (no package known: the store's search, its result, then the page shows only a price: never tapped)
        assertEquals(listOf(0), p.all("tap").map { it.getInt("element") })
        assertTrue(r.result, r.result.contains("costs money") && r.result.contains("₹99.00"))
    }

    @Test
    fun ag9_knownApp_usesItsPlayStorePage_andTimesOut() {
        val p = Phone(home)
        p.on["open_app"] = { "No installed app matches 'Myntra'." }
        p.on["ask"] = { "ANSWER: \u201cInstall\u201d" }
        p.on["open_url"] = { p.screen = details.replace("Pocket FM: Audio Series", "Myntra"); "Opened." }
        p.on["tap"] = { p.screen = downloading; "Tapped." }
        val lp = object : LitePhone by LitePhone.NONE {
            override fun installed(app: String): Boolean? = false
        }
        val (r, _) = agent(p, "Find a blue shirt on Myntra", listOf("""{"action":"open_app","name":"Myntra"}"""), lp)
        assertEquals("market://details?id=com.myntra.android", p.all("open_url").single().getString("url"))
        assertEquals(1, p.all("tap").size)
        assertTrue(r.result, r.result.contains("didn't finish installing within 5 minutes"))
    }

    @Test
    fun ag9_webVersion_opensInMayasOwnBrowser_withPairingNoteForWhatsApp() {
        val p = Phone(home)
        p.on["open_app"] = { "No installed app matches 'WhatsApp'." }
        p.on["ask"] = { "ANSWER: \u201cUse the web version\u201d" }
        p.on["browser_open"] = { FallbackTest.AMAZON }
        val (r, a) = agent(p, "Check my WhatsApp chats", listOf("""{"action":"open_app","name":"whatsapp"}"""))
        assertTrue(a.inBrowser)
        assertEquals(LiteAgent.WEB_OPEN, "browser_open")
        assertEquals("https://web.whatsapp.com", p.all("browser_open").single().getString("url"))
        assertFalse(p.names().contains("open_url")) // (never the phone's browser app)
        assertTrue(r.steps.any { it.contains("pair") })
        assertEquals("WhatsApp isn't on your phone. Install it from the Play Store, or use the web version?",
            p.all("ask").single().getString("question"))
    }

    @Test
    fun ag9_cancel_stops_andTypedWordsAreReadOrAskedAgain() {
        val p = Phone(home)
        p.on["open_app"] = { "No installed app matches 'Zomato'." }
        val answers = ArrayDeque(listOf("ANSWER (typed by the user): \u201chmm\u201d", "ANSWER: \u201cCancel\u201d"))
        p.on["ask"] = { answers.removeFirst() }
        val (r, a) = agent(p, "Order biryani on Zomato", listOf("""{"action":"open_app","name":"Zomato"}"""))
        assertEquals(2, p.all("ask").size)
        assertFalse(a.inBrowser)
        assertTrue(p.all("open_url").isEmpty())
        assertTrue(r.result, r.result.contains("Zomato isn't on your phone"))
    }

    @Test
    fun ag9_storeScreens_readRight() {
        assertEquals(PlayInstall.Kind.INSTALL, PlayInstall.state(LiteScreen.parse(details)).kind)
        assertEquals(PlayInstall.Kind.PAID, PlayInstall.state(LiteScreen.parse(paidPage)).kind)
        assertEquals(PlayInstall.Kind.INSTALLING, PlayInstall.state(LiteScreen.parse(downloading)).kind)
        val open = LiteScreen.parse("""
## App window [com.android.vending] "Google Play Store" (active)
[0] Button "Uninstall" @200,700 {click}
[1] Button "Open" @600,700 {click}
""".trimIndent())
        assertEquals(PlayInstall.Kind.INSTALLED, PlayInstall.state(open).kind)
        assertTrue(PlayInstall.inStore(open))
        assertEquals(2, PlayInstall.pickResult(LiteScreen.parse(results), "Pocket FM")!!.id)
        // a known app: only a row that names its publisher
        val amazon = LiteScreen.parse("""
## App window [com.android.vending] "Google Play Store" (active)
[0] View "Amazon Shopping Helper, Cheap Deals Inc" @300,300 {click}
[1] View "Amazon India Shopping, Amazon Mobile LLC" @300,500 {click}
""".trimIndent())
        assertEquals(1, PlayInstall.pickResult(amazon, "Amazon")!!.id)
        assertNull(PlayInstall.pickResult(LiteScreen.parse(home), "Pocket FM"))
        assertTrue(PlayInstall.WAIT_MS >= 5 * 60_000L)
    }
}
