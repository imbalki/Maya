package app.maya.lite

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-1, AP-1, phone test 9: the light helper's loop against a fake phone. Taps follow the newest read (a failed tap
 * by number is tried at the item's centre), call / send_sms / whatsapp go through confirm and the tap tool (where
 * Guard asks), and done is checked.
 */
class LiteAgentTest {
    private class Phone(var screen: String) {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return screen
            return on[n]?.invoke(a) ?: "ok"
        }
        fun names() = calls.map { it.first }.filter { it != "read_screen" }
        fun first(n: String) = calls.first { it.first == n }.second
    }

    private class Run(val events: MutableList<JSONObject> = mutableListOf()) {
        val result: String get() = events.last { it.getString("type") == "result" }.getString("result")
        val types: List<String> get() = events.map { it.getString("type") }
    }

    private fun agent(phone: Phone, answers: List<String>, contacts: Map<String, String> = emptyMap(),
                      intl: (String) -> String? = { null }): Run {
        val q = ArrayDeque(answers)
        val r = Run()
        val lp = object : LitePhone {
            override fun contacts(name: String) = contacts.filterKeys { it.contains(name, true) }.toList()
            override fun international(number: String) = intl(number)
        }
        LiteAgent("s", { q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }, phone::tool,
            { r.events += it }, { false }, phone = lp).run(task, "")
        return r
    }

    private var task = "Work out 7 times 8"

    private val calc = """
## App window [com.realme.calculator] "Calculator" (active)
[0] TextView "0" @360,300
[1] TextView "7" @90,900
[2] Button "8" @270,900 {click}
""".trimIndent()

    private val sms = """
## App window [com.google.android.apps.messaging] "Messages" (active)
[0] TextView "Asha" @200,100
[1] EditText "On my way" @300,1400 {click edit focused}
[2] ImageButton desc="Send SMS" @650,1400 {click}
""".trimIndent()

    private val smsSent = """
## App window [com.google.android.apps.messaging] "Messages" (active)
[0] TextView "On my way" @300,1200
[1] EditText "Text message" (hint) @300,1400 {click edit}
""".trimIndent()

    @Test
    fun ag1_tapById_failed_triesItsCentre_andRereadsAfterEachAction() {
        val p = Phone(calc)
        p.on["tap"] = { a -> if (a.has("element")) "Not tapped: the screen changed." else "Tapped (270, 900)." }
        p.on["open_app"] = { "Opened Calculator (com.realme.calculator). Call read_screen to see it." }
        val r = agent(p, listOf("""{"action":"open_app","name":"Calculator"}""", """{"action":"tap","id":2}""",
            """{"action":"done","answer":"Pressed 8."}"""))
        assertEquals(listOf("open_app", "tap", "tap"), p.names())
        assertEquals(2, p.calls.filter { it.first == "tap" }[0].second.getInt("element"))
        val centre = p.calls.filter { it.first == "tap" }[1].second
        assertEquals(270, centre.getInt("x"))
        assertEquals(900, centre.getInt("y"))
        // a read after open_app, after the tap, and for the answer
        assertTrue(p.calls.count { it.first == "read_screen" } >= 3)
        assertTrue(r.result.startsWith("Pressed 8."))
        assertTrue(r.result.contains("On the screen now"))
        val use = r.events.first { it.getString("type") == "assistant" }.getJSONObject("message").getJSONArray("content").getJSONObject(0)
        assertEquals("mcp__phone__open_app", use.getString("name"))
    }

    @Test
    fun ag1_tapText_resolvesOnTheNewestScreen() {
        val p = Phone(calc)
        p.on["tap"] = { "Tapped (90, 900)." }
        agent(p, listOf("""{"action":"tap_text","text":"7"}"""))
        assertEquals(1, p.first("tap").getInt("element"))
    }

    @Test
    fun ag1_unknownId_noTap_andDoneAfterFailureIsRefused() {
        val p = Phone(calc)
        val r = agent(p, listOf("""{"action":"tap","id":12}""", """{"action":"done","answer":"Done."}""",
            """{"action":"done","answer":"Done!"}"""))
        assertFalse(p.names().contains("tap")) // never tapped a number the screen doesn't have
        assertTrue(r.result, r.result.startsWith("I couldn't finish this"))
        assertFalse(r.result.contains("Done"))
    }

    @Test
    fun ag1_doneAfterFailure_honestAnswerPasses() {
        val p = Phone(calc)
        val r = agent(p, listOf("""{"action":"tap_text","text":"Multiply"}""",
            """{"action":"done","answer":"I couldn't find a multiply button."}"""))
        assertTrue(r.result.startsWith("I couldn't find a multiply button."))
    }

    @Test
    fun ag1_doneAfterFailure_canStillPutItRight() {
        val p = Phone(calc)
        p.on["tap"] = { "Tapped (270, 900)." }
        val r = agent(p, listOf("""{"action":"tap","id":12}""", """{"action":"done","answer":"Done."}""",
            """{"action":"tap_text","text":"8"}""", """{"action":"done","answer":"Done."}"""))
        assertTrue(r.result.startsWith("Done."))
    }

    @Test
    fun ag1_sendTask_doneWithoutSending_isRefused() {
        task = "Send test to Asha by SMS"
        val p = Phone(calc) // the small model typed into Calculator instead (phone test 9)
        p.on["type_text"] = { "Typed." }
        val r = agent(p, listOf("""{"action":"type","text":"test"}""", """{"action":"done","answer":"Done."}""",
            """{"action":"done","answer":"Done."}"""))
        assertEquals("I couldn't do this: nothing was sent or called.", r.result)
    }

    @Test
    fun ap1_sendSms_opensConversation_thenTapsSendThroughGuard() {
        task = "Text Asha on my way by SMS"
        val p = Phone(calc)
        p.on["open_url"] = { p.screen = sms; "Opened." }
        p.on["tap"] = { p.screen = smsSent; "Tapped (650, 1400)." }
        val r = agent(p, listOf("""{"action":"send_sms","contact":"Asha","text":"On my way"}""",
            """{"action":"done","answer":"Sent."}"""), contacts = mapOf("Asha Rao" to "+91 98765 43210"))
        assertEquals("smsto:+919876543210?body=On%20my%20way", p.first("open_url").getString("url"))
        assertEquals(2, p.first("tap").getInt("element")) // the Send button, by the tap tool: Guard's card comes there
        assertFalse(p.names().contains("type_text")) // the link filled the box
        // phone test 12: the answer says what Maya recorded (the number by its last 4 digits), not the model's "Sent."
        assertTrue(r.result, r.result.startsWith("Sent an SMS to Asha Rao (\u2022\u2022\u2022\u20223210) at "))
    }

    @Test
    fun ap1_sendSms_userSaysNo_stops() {
        task = "Text Asha on my way"
        val p = Phone(calc)
        p.on["open_url"] = { p.screen = sms; "Opened." }
        p.on["tap"] = { "BLOCKED by Maya's safety rule: the user did not approve “Tap “Send SMS””. Don't retry it." }
        val r = agent(p, listOf("""{"action":"send_sms","contact":"98765 43210","text":"On my way"}"""))
        assertEquals("Stopped: you said no.", r.result)
        assertEquals(1, p.names().count { it == "tap" }) // never tried again at its centre
    }

    @Test
    fun ap1_sendSms_typesWhenTheLinkDidntFill() {
        task = "SMS Asha hello"
        val empty = sms.replace("EditText \"On my way\" @300,1400 {click edit focused}", "EditText \"Text message\" (hint) @300,1400 {click edit}")
        val p = Phone(calc)
        p.on["open_url"] = { p.screen = empty; "Opened." }
        p.on["type_text"] = { a -> p.screen = sms.replace("On my way", a.getString("text")); "Typed." }
        p.on["tap"] = { p.screen = smsSent.replace("On my way", "hello"); "Tapped." }
        val r = agent(p, listOf("""{"action":"send_sms","contact":"Asha","text":"hello"}"""), contacts = mapOf("Asha" to "12345"))
        assertEquals(listOf("open_url", "type_text", "tap"), p.names())
        assertEquals(1, p.first("type_text").getInt("element"))
        assertFalse(r.result.startsWith("I couldn't"))
    }

    @Test
    fun ap1_whatsapp_usesInternationalNumber() {
        task = "WhatsApp Asha hi"
        val chat = sms.replace("com.google.android.apps.messaging", "com.whatsapp").replace("On my way", "hi")
            .replace("Send SMS", "Send")
        val p = Phone(calc)
        p.on["open_url"] = { p.screen = chat; "Opened." }
        p.on["tap"] = { p.screen = smsSent.replace("On my way", "hi").replace("com.google.android.apps.messaging", "com.whatsapp"); "Tapped." }
        agent(p, listOf("""{"action":"whatsapp","contact":"Asha","text":"hi"}"""), contacts = mapOf("Asha" to "98765 43210"),
            intl = { if (it == "9876543210") "+919876543210" else null })
        assertEquals("whatsapp://send?phone=919876543210&text=hi", p.first("open_url").getString("url"))
        assertEquals("tap", p.names().last())
    }

    @Test
    fun ap1_call_asksFirst_noMeansNoDialer() {
        task = "Call Asha"
        val p = Phone(calc)
        p.on["confirm"] = { "DENIED: the user said no." }
        val r = agent(p, listOf("""{"action":"call","contact":"+91 98765 43210"}"""))
        assertEquals(listOf("confirm"), p.names())
        assertEquals("Stopped: you said no.", r.result)
    }

    @Test
    fun ap1_call_approved_opensDialerAndTapsCall() {
        task = "Call Asha"
        val dialer = """
## App window [com.android.dialer] "Phone" (active)
[0] TextView "+919876543210" @300,300
[1] ImageButton desc="Call" @360,1400 {click}
""".trimIndent()
        val p = Phone(calc)
        p.on["confirm"] = { "APPROVED by the user." }
        p.on["open_url"] = { p.screen = dialer; "Opened." }
        p.on["tap"] = { "Tapped (360, 1400)." }
        val r = agent(p, listOf("""{"action":"call","contact":"Asha"}"""), contacts = mapOf("Asha" to "+91 98765 43210"))
        assertEquals(listOf("confirm", "open_url", "tap"), p.names())
        assertEquals("tel:+919876543210", p.first("open_url").getString("url"))
        assertEquals(1, p.first("tap").getInt("element"))
        assertFalse(r.result.startsWith("I couldn't"))
    }

    @Test
    fun ap1_unknownContact_failsPlainly() {
        task = "Call Zed"
        val p = Phone(calc)
        val r = agent(p, listOf("""{"action":"call","contact":"Zed"}""", """{"action":"done","answer":"Called."}""",
            """{"action":"done","answer":"Called."}"""))
        assertFalse(p.names().contains("confirm"))
        assertTrue(r.result.startsWith("I couldn't finish this"))
        assertTrue(r.result.contains("contacts"))
    }

    @Test
    fun ag1_stopAndModelError() {
        val events = mutableListOf<JSONObject>()
        var stop = false
        LiteAgent("s", { stop = true; """{"action":"read_screen"}""" }, { _, _ -> "" }, { events += it }, { stop }).run("t", "")
        assertEquals(listOf("maya_stopped", "maya_done"), events.map { it.getString("type") })
        val ev2 = mutableListOf<JSONObject>()
        LiteAgent("s", { throw IllegalStateException("No model is running") }, { _, _ -> "" }, { ev2 += it }, { false }).run("t", "", "note")
        assertEquals(listOf("maya_step", "maya_error", "maya_done"), ev2.map { it.getString("type") })
        assertEquals("No model is running", ev2[1].getString("text"))
    }

    @Test
    fun ag1_ap1_stopDuringModelAnswer_noToolActionRuns() {
        // phone test 10: Stop while the model writes its step: the step it then gives (a WhatsApp) never runs
        val p = Phone(calc)
        val events = mutableListOf<JSONObject>()
        var stop = false
        LiteAgent("s", { stop = true; """{"action":"whatsapp","contact":"Asha","text":"I'm late"}""" }, p::tool,
            { events += it }, { stop }).run("Tell Asha I'm late", "")
        assertTrue(p.names().isEmpty())
        assertEquals(listOf("maya_stopped", "maya_done"), events.map { it.getString("type") })
    }

    @Test
    fun ag1_stopWhileACardWaits_nothingAfterIt() {
        // Stop while Guard's card waits (the tool's answer is the no Stop gives): no step after it, ended as stopped
        val p = Phone(calc)
        var stop = false
        p.on["open_app"] = { stop = true; app.maya.run.RunStop.STOPPED }
        val events = mutableListOf<JSONObject>()
        val q = ArrayDeque(listOf("""{"action":"open_app","name":"Calculator"}""", """{"action":"tap_text","text":"8"}"""))
        LiteAgent("s", { q.removeFirst() }, p::tool, { events += it }, { stop }).run("t", "")
        assertEquals(listOf("open_app"), p.names())
        assertEquals("maya_stopped", events.map { it.getString("type") }.dropLast(1).last())
    }

    @Test
    fun ag1_stopClosesTheModelRequest_isAStopNotAnError() {
        // Stop closes the request in flight, which throws: the chat says Stopped, not an error
        var stop = false
        val events = mutableListOf<JSONObject>()
        LiteAgent("s", { stop = true; throw java.io.IOException("Socket closed") }, { _, _ -> "" }, { events += it }, { stop })
            .run("t", "")
        assertEquals(listOf("maya_stopped", "maya_done"), events.map { it.getString("type") })
    }

    @Test
    fun ag1_failureWords() {
        assertTrue(LiteAgent.stepFailed("No installed app matches 'Calcu'. Use list_apps to see names."))
        assertTrue(LiteAgent.stepFailed("Several apps match 'Amazon', so nothing was opened:"))
        assertTrue(LiteAgent.tapFailed("Element is not visible; scroll to it first."))
        assertFalse(LiteAgent.stepFailed("Opened Calculator (x)."))
        assertFalse(LiteAgent.tapFailed("Tapped (1, 2)."))
        assertTrue(LiteAgent.userSaidNo("BLOCKED by Maya: the user chose never to text “Asha”."))
        assertFalse(LiteAgent.userSaidNo("BLOCKED: a card is waiting for the user's answer."))
        assertTrue(LiteAgent.wantsSend("Send hi to Asha"))
        assertFalse(LiteAgent.wantsSend("What was my last missed call?"))
        assertEquals("Opened Calculator.", LiteAgent.tidy("Opened Calculator. Call read_screen to see it."))
    }
}
