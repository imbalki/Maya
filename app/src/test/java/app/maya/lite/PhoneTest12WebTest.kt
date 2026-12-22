package app.maya.lite

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phone test 12 (Narzo 20, Watch mode, quick helper): "Use the web version" still opened Chrome and Maya's browser
 * read nothing without a setting (AG-9: now Maya's own WebView browser, web_*), and an app installed from the Play
 * Store was never opened (Google Tasks: now Maya opens it, by name or package, else the store's Open button, and the
 * task goes on there).
 */
class PhoneTest12WebTest {
    private class Phone(var screen: String) : LitePhone {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        var has: Boolean? = null
        var page = FallbackTest.AMAZON
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return screen
            if (n == "web_read") return page
            return on[n]?.invoke(a) ?: "ok"
        }
        fun names() = calls.map { it.first }.filter { it != "read_screen" && it != "web_read" && it != "wait" }
        fun all(n: String) = calls.filter { it.first == n }.map { it.second }

        override fun contacts(name: String) = emptyList<Pair<String, String>>()
        override fun international(number: String): String? = number.takeIf { it.startsWith("+") }
        override fun installed(app: String): Boolean? = has
    }

    private class Run(val events: MutableList<JSONObject> = mutableListOf()) {
        val result: String get() = events.last { it.getString("type") == "result" }.getString("result")
        val steps: List<String> get() = events.filter { it.getString("type") == "maya_step" }.map { it.getString("text") }
    }

    private fun run(p: Phone, task: String, answers: List<String>, seen: MutableList<List<Pair<String, String>>>? = null): Pair<Run, LiteAgent> {
        val q = ArrayDeque(answers)
        val r = Run()
        val a = LiteAgent("s", { m -> seen?.add(m); q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" },
            p::tool, { r.events += it }, { false }, cloud = true, phone = p)
        a.run(task, "")
        return r to a
    }

    private val home = """
## App window [com.android.launcher] "Home" (active)
[0] TextView "Clock" @100,100 {click}
""".trimIndent()

    private val tasksPage = """
## App window [com.android.vending] "Google Play Store" (active)
[0] TextView "Google Tasks" @300,200
[1] Button "Install" @600,700 {click}
""".trimIndent()

    private val storeInstalled = """
## App window [com.android.vending] "Google Play Store" (active)
[0] Button "Uninstall" @200,700 {click}
[1] Button "Open" @600,700 {click}
""".trimIndent()

    private val tasksApp = """
## App window [com.google.android.apps.tasks] "Tasks" (active)
[0] Button "Add a task" @600,1400 {click}
""".trimIndent()

    // ------------------------------------------------------------------ 1. the web version in Maya's own browser

    @Test
    fun ag9_phoneTest12_webVersion_opensInMayasOwnBrowser_neverChrome() {
        val p = Phone(home)
        p.on["open_app"] = { "No installed app matches 'Amazon'." }
        p.on["ask"] = { "ANSWER: \u201cUse the web version\u201d" }
        p.on["web_open"] = { FallbackTest.AMAZON }
        val seen = mutableListOf<List<Pair<String, String>>>()
        val (_, a) = run(p, "Find 16GB DDR4 laptop RAM price on Amazon", listOf("""{"action":"open_app","name":"Amazon"}"""), seen)
        assertTrue(a.inBrowser)
        assertEquals("web_open", LiteAgent.WEB_OPEN)
        assertEquals(1, p.all("web_open").size)
        assertFalse(p.names().contains("open_url")) // (never the phone's browser app)
        assertFalse(p.names().contains("browser_open")) // (nor the background browser that needs a setting)
        // the model is told how to search shops straight away
        assertTrue(seen.last().any { it.second.contains("amazon.in/s?k=") })
    }

    @Test
    fun ag9_phoneTest12_addressWithoutHttps_isAWebPage_inMayasBrowser() {
        val p = Phone(home)
        p.on["web_open"] = { FallbackTest.AMAZON }
        val (_, a) = run(p, "Compare 16GB DDR4 RAM prices", listOf("""{"action":"open_url","url":"amazon.in/s?k=16gb+ddr4"}"""))
        assertEquals("https://amazon.in/s?k=16gb+ddr4", p.all("web_open").single().getString("url")) // (made whole when read)
        assertFalse(p.names().contains("open_url"))
        assertTrue(a.inBrowser)
    }

    @Test
    fun ag1_phoneTest12_inTheBrowser_stepsAreMayasBrowsers() {
        val p = Phone(home)
        p.on["web_open"] = { FallbackTest.AMAZON }
        run(p, "Find 16GB DDR4 RAM on amazon.in", listOf(
            """{"action":"open_url","url":"https://www.amazon.in"}""",
            """{"action":"type","text":"16GB DDR4 laptop RAM","submit":true}""",
            """{"action":"scroll","direction":"down"}""",
            """{"action":"back"}""",
            """{"action":"open_url","url":"flipkart.com/search?q=16gb+ddr4"}""",
        ))
        assertEquals(listOf("web_open", "web_type", "web_scroll", "web_back", "web_open"), p.names())
        assertEquals("https://flipkart.com/search?q=16gb+ddr4", p.all("web_open")[1].getString("url"))
    }

    // ------------------------------------------------------------------ 2. installed, then opened, then the task goes on

    @Test
    fun ag9_phoneTest12_installedApp_isOpened_evenWhenItsNameLagsBehind() {
        val p = Phone(home)
        p.has = false
        var opens = 0
        p.on["open_app"] = { a ->
            if (p.has != true) "No installed app matches 'Google Tasks'."
            else if (++opens == 1) "No installed app matches 'Google Tasks'." // (Android's list hasn't caught up)
            else { p.screen = tasksApp; "Opened Tasks (${a.getString("app")})." }
        }
        p.on["ask"] = { "ANSWER: \u201cInstall\u201d" }
        p.on["open_url"] = { p.screen = tasksPage; "Opened." }
        p.on["tap"] = { p.has = true; p.screen = storeInstalled; "Tapped." }
        val seen = mutableListOf<List<Pair<String, String>>>()
        val (r, _) = run(p, "Add a task 'buy milk' in Google Tasks", listOf("""{"action":"open_app","name":"Google Tasks"}"""), seen)
        val opened = p.all("open_app").map { it.getString("app") }
        assertEquals(listOf("Google Tasks", "Google Tasks", "com.google.android.apps.tasks"), opened)
        assertTrue(r.steps.contains("Google Tasks is installed. Opening it…"))
        assertTrue(r.steps.contains(PlayInstall.goingOn("Google Tasks")))
        // the model goes on with the same task in the new app
        assertTrue(seen[1].last().second.contains("Go on with the task in it: Add a task 'buy milk' in Google Tasks"))
    }

    @Test
    fun ag9_phoneTest12_installedApp_opensWithTheStoresOpenButton_neverUninstall() {
        val p = Phone(home)
        p.has = false
        p.on["open_app"] = { "No installed app matches 'Google Tasks'." } // (never by name or package here)
        p.on["ask"] = { "ANSWER: \u201cInstall\u201d" }
        p.on["open_url"] = { p.screen = tasksPage; "Opened." }
        var taps = 0
        p.on["tap"] = { a ->
            taps++
            if (taps == 1) { p.has = true; p.screen = storeInstalled } // Install
            else if (a.optInt("element", -1) == 1) p.screen = tasksApp // Open
            "Tapped."
        }
        val (r, _) = run(p, "Add a task in Google Tasks", listOf("""{"action":"open_app","name":"Google Tasks"}"""))
        val tapped = p.all("tap").map { it.optInt("element", -1) }
        assertEquals(listOf(1, 1), tapped) // Install, then Open: never Uninstall (item 0)
        assertTrue(r.steps.contains(PlayInstall.goingOn("Google Tasks")))
        assertEquals(1 + PlayInstall.OPEN_TRIES, p.all("open_app").size)
    }

    @Test
    fun ag9_phoneTest12_storeScreens_openButtonAndOpenedApp() {
        val installed = LiteScreen.parse(storeInstalled)
        assertEquals("Open", PlayInstall.openButton(installed)!!.label)
        assertNull(PlayInstall.openButton(LiteScreen.parse(tasksPage)))
        assertFalse(PlayInstall.opened(installed, "Google Tasks", "com.google.android.apps.tasks"))
        assertTrue(PlayInstall.opened(LiteScreen.parse(tasksApp), "Google Tasks", "com.google.android.apps.tasks"))
        assertFalse(PlayInstall.opened(LiteScreen.parse(home), "Some App", null))
        assertTrue(PlayInstall.opened(LiteScreen.parse(tasksApp), "Some App", null))
        assertTrue(PlayInstall.installedNote("Google Tasks", "Add milk").endsWith("Go on with the task in it: Add milk"))
    }
}
