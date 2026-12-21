package app.maya.lite

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-1, AP-1, phone test 11: "take a screenshot and send it on WhatsApp to big friend with a short note" in one
 * task. The screenshot is taken before any card, Maya's own card asks before the send, the picture goes to WhatsApp
 * with Android's share (by the number, else WhatsApp's own list), and Send is tapped on the user's screen.
 */
class LiteAgentScreenshotTest {
    private class Phone(var screen: String) {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return screen
            return on[n]?.invoke(a) ?: "ok"
        }
        fun names() = calls.map { it.first }.filter { it != "read_screen" && it != "wait" }
        fun first(n: String) = calls.first { it.first == n }.second
    }

    private class Fake(val phone: Phone, val approval: Direct = Direct(Direct.Status.DONE)) : LitePhone {
        val cards = mutableListOf<Pair<CommsKind, String?>>()
        /** The phone tools used before the card came. */
        var before: List<String> = emptyList()
        override fun contacts(name: String) = listOf("big friend" to "98765 43210").filter { it.first.contains(name, true) }
        override fun international(number: String): String? = "+91" + number.filter { it.isDigit() }.takeLast(10)
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?): Direct {
            cards += kind to text
            before = phone.names()
            return approval
        }
    }

    private class Run(val events: MutableList<JSONObject> = mutableListOf()) {
        val result: String get() = events.last { it.getString("type") == "result" }.getString("result")
    }

    private fun agent(p: Phone, lp: LitePhone, answers: List<String>): Run {
        val q = ArrayDeque(answers)
        val r = Run()
        LiteAgent("s", { q.removeFirstOrNull() ?: """{"action":"done","answer":"Sent the screenshot."}""" }, p::tool,
            { r.events += it }, { false }, phone = lp, cloud = true).run(TASK, "")
        return r
    }

    private val home = """
## App window [com.android.launcher] "Home" (active)
[0] TextView "Clock" @100,100
""".trimIndent()

    private val preview = """
## App window [com.whatsapp] "WhatsApp" (active)
[0] TextView "big friend" @200,100
[1] EditText "Test from Maya" @300,1400 {click edit focused}
[2] ImageButton desc="Send" @650,1400 {click}
""".trimIndent()

    private val previewEmpty = """
## App window [com.whatsapp] "WhatsApp" (active)
[0] TextView "big friend" @200,100
[1] EditText "Add a caption…" (hint) @300,1400 {click edit focused}
[2] ImageButton desc="Send" @650,1400 {click}
""".trimIndent()

    private val chat = """
## App window [com.whatsapp] "WhatsApp" (active)
[0] TextView "big friend" @200,100
[1] EditText "Message" (hint) @300,1400 {click edit}
[2] ImageButton desc="Voice message" @650,1400 {click}
""".trimIndent()

    private val picker = """
## App window [com.whatsapp] "Send to…" (active)
[0] EditText "Search…" (hint) @300,150 {click edit}
[1] TextView "big friend" @300,400 {click}
[2] TextView "Asha" @300,500 {click}
""".trimIndent()

    private val pickerChosen = picker + "\n[3] ImageButton desc=\"Send\" @650,1400 {click}"

    private fun shots(p: Phone) {
        p.on["save_screenshot"] = { "Took a screenshot. Saved in the phone's Pictures/Maya. share name: Maya_20261221_101500.jpg" }
    }

    @Test
    fun ag1_sendScreenshot_shotFirst_thenMayasCard_thenWhatsAppByNumber_thenSend() {
        val p = Phone(home)
        shots(p)
        p.on["share_image"] = { p.screen = preview; "Opened WhatsApp with the screenshot." }
        p.on["tap"] = { p.screen = chat; "Tapped." }
        val lp = Fake(p)
        val r = agent(p, lp, listOf("""{"action":"send_screenshot","contact":"big friend","text":"Test from Maya"}"""))
        assertEquals(listOf("save_screenshot"), lp.before) // the screen was taken before the card covered it
        assertEquals(CommsKind.WHATSAPP, lp.cards.single().first)
        assertEquals("(a screenshot of your screen) Test from Maya", lp.cards.single().second)
        val share = p.first("share_image")
        assertEquals("Maya_20261221_101500.jpg", share.getString("name"))
        assertEquals("com.whatsapp", share.getString("package"))
        assertEquals("919876543210@s.whatsapp.net", share.getString("jid"))
        assertEquals("Test from Maya", share.getString("text"))
        assertEquals(listOf("save_screenshot", "share_image", "tap"), p.names())
        assertEquals(2, p.first("tap").getInt("element"))
        assertFalse(r.result, r.result.startsWith("I couldn't"))
    }

    @Test
    fun ap1_sendScreenshot_userSaysNo_nothingIsShared() {
        val p = Phone(home)
        shots(p)
        val r = agent(p, Fake(p, Direct(Direct.Status.DENIED, "DENIED by the user.")),
            listOf("""{"action":"send_screenshot","contact":"big friend","text":"hi"}"""))
        assertFalse(p.names().contains("share_image"))
        assertFalse(p.names().contains("tap"))
        assertEquals("Stopped: you said no.", r.result)
    }

    @Test
    fun ag1_sendScreenshot_whatsAppsOwnList_picksTheContact_thenSendsTwice() {
        val p = Phone(home)
        shots(p)
        p.on["share_image"] = { p.screen = picker; "Opened WhatsApp with the screenshot." }
        p.on["tap"] = { _ ->
            p.screen = when (p.screen) {
                picker -> pickerChosen
                pickerChosen -> previewEmpty
                else -> chat
            }
            "Tapped."
        }
        val r = agent(p, Fake(p), listOf("""{"action":"send_screenshot","contact":"big friend","text":""}"""))
        val taps = p.calls.filter { it.first == "tap" }.map { it.second.getInt("element") }
        assertEquals(listOf(1, 3, 2), taps) // the contact's row, the list's Send, the picture's Send
        assertFalse(r.result, r.result.startsWith("I couldn't"))
    }

    @Test
    fun ag1_screenshotThenSend_usesThatScreenshot() {
        val p = Phone(home)
        shots(p)
        p.on["share_image"] = { p.screen = preview; "Opened WhatsApp with the screenshot." }
        p.on["tap"] = { p.screen = chat; "Tapped." }
        agent(p, Fake(p), listOf("""{"action":"screenshot"}""",
            """{"action":"send_screenshot","contact":"big friend","text":"Test from Maya"}"""))
        assertEquals(1, p.calls.count { it.first == "save_screenshot" })
    }

    @Test
    fun ag1_parse_screenshotActions_andNotes() {
        assertEquals("screenshot", LitePrompt.parse("""{"action":"take_screenshot"}""")!!.kind)
        val s = LitePrompt.parse("""{"action":"screenshot","contact":"Asha","text":"look"}""")!!
        assertEquals("send_screenshot", s.kind)
        assertEquals("Asha", s.args.getString("contact"))
        assertEquals("look", s.args.getString("text"))
        val w = LitePrompt.parse("""{"action":"share_screenshot","to":"big friend"}""")!!
        assertEquals("send_screenshot", w.kind)
        assertEquals("", w.args.getString("text"))
        assertNull(LitePrompt.parse("""{"action":"send_screenshot","text":"no one"}"""))
        assertEquals("Amazon ₹2,999", LitePrompt.parse("""{"action":"scroll","direction":"down","notes":"Amazon ₹2,999"}""")!!.notes)
        assertEquals("next Flipkart", LitePrompt.parse("""{"action":"back","plan":"next Flipkart"}""")!!.notes)
        assertEquals("save_screenshot", QuickTools.toolFor("screenshot"))
    }

    @Test
    fun ag1_prompt_offersSendScreenshot_forAScreenshotTask() {
        val sys = LitePrompt.systemCloud(TASK)
        assertTrue(sys.contains("send_screenshot") && sys.contains("whatsapp"))
        assertFalse(LitePrompt.systemCloud("Open the calculator").contains("send_screenshot"))
        assertEquals("Maya_1.jpg", ScreenshotShare.shareName("Took a screenshot. share name: Maya_1.jpg"))
        assertNull(ScreenshotShare.shareName("Couldn't take a screenshot: no screen"))
        assertEquals("919876543210@s.whatsapp.net", ScreenshotShare.jid("+91 98765 43210"))
    }

    companion object {
        const val TASK = "Take a screenshot and send it on WhatsApp to big friend with a short note"
    }
}
