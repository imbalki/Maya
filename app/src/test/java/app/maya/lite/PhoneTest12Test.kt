package app.maya.lite

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-1, AP-1, AP-6, phone test 12 on the Narzo 20 (quick helper on DeepSeek via OpenRouter): an SMS left as a draft,
 * a call that went round again to the Phone app, a summary that said "nothing was sent" after a WhatsApp went, a key
 * read off a WhatsApp chat, and full phone numbers in the chat's steps.
 */
class PhoneTest12Test {
    private class Phone(var screen: String) {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return screen
            return on[n]?.invoke(a) ?: "ok"
        }
        fun names() = calls.map { it.first }.filter { it != "read_screen" && it != "wait" }
    }

    private class Fake(
        val people: Map<String, String> = mapOf("big friend" to "+91 98765 43210"),
        val ready: Boolean = true,
        val canEnd: Boolean = false,
    ) : LitePhone {
        val cards = mutableListOf<Triple<CommsKind, String?, String>>()
        val placed = mutableListOf<String>()
        val sent = mutableListOf<Pair<String, String>>()
        var ended = 0
        override fun contacts(name: String) = people.filterKeys { it.contains(name, true) }.toList()
        override fun international(number: String): String? =
            if (number.startsWith("+")) number else "+91" + number.filter { it.isDigit() }.takeLast(10)
        override fun nameFor(number: String): String? =
            people.entries.firstOrNull { it.value.filter { c -> c.isDigit() }.takeLast(10) == number.filter { c -> c.isDigit() }.takeLast(10) }?.key
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?): Direct {
            cards += Triple(kind, name, number)
            return Direct(Direct.Status.DONE, "APPROVED by the user's Always for this contact.")
        }
        override fun line(kind: CommsKind) = Line(ready)
        override fun directCall(session: String, label: String, number: String, sim: String?): Direct {
            placed += number
            return Direct(Direct.Status.DONE)
        }
        override fun directSms(session: String, name: String?, number: String, text: String, sim: String?): Direct {
            sent += number to text
            return Direct(Direct.Status.DONE)
        }
        override fun endCall(session: String): Boolean {
            if (canEnd) ended++
            return canEnd
        }
    }

    private class Run(val events: MutableList<JSONObject> = mutableListOf()) {
        val result: String get() = events.last { it.getString("type") == "result" }.getString("result")
        val steps: List<String> get() = events.filter { it.getString("type") == "maya_step" }.map { it.getString("text") }
        val models = mutableListOf<List<Pair<String, String>>>()
    }

    private fun agent(phone: Phone, task: String, answers: List<String>, lp: LitePhone): Run {
        val q = ArrayDeque(answers)
        val r = Run()
        LiteAgent("s", { m -> r.models += m; q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }, phone::tool,
            { r.events += it }, { false }, phone = lp, cloud = true).run(task, "")
        return r
    }

    private val home = """
## App window [com.android.launcher] "Home" (active)
[0] TextView "Clock" @100,100
""".trimIndent()

    private val dots = PhoneMask.DOTS

    // ------------------------------------------------------------------ item 2: SMS with an Always rule

    @Test
    fun ag1_pt12_smsAlways_messagesApp_sendButtonSaysSmsUnderTheIcon_isTapped_andConfirmedSent() {
        // no SMS permission: the Messages app. Its Send button shows "SMS" (or "SIM 1") and says "Send SMS" only in its description
        val draft = """
## App window [com.google.android.apps.messaging] "Messages" (active)
[0] TextView "big friend" @200,100
[1] EditText "Test message from Maya, please ignore" @300,1400 {click edit focused}
[2] ImageButton "SIM 1" desc="Send SMS" @650,1400 {click}
""".trimIndent()
        val gone = """
## App window [com.google.android.apps.messaging] "Messages" (active)
[0] TextView "Test message from Maya, please ignore" @300,1200
[1] EditText "Text message" (hint) @300,1400 {click edit}
""".trimIndent()
        val p = Phone(home)
        p.on["open_url"] = { p.screen = draft; "Opened." }
        p.on["tap"] = { p.screen = gone; "Tapped." }
        val lp = Fake(ready = false)
        val r = agent(p, "Send an SMS to big friend: Test message from Maya, please ignore",
            listOf("""{"action":"send_sms","contact":"big friend","text":"Test message from Maya, please ignore"}"""), lp)
        assertEquals(listOf("open_url", "tap"), p.names())
        assertEquals(2, p.calls.first { it.first == "tap" }.second.getInt("element"))
        assertTrue(r.result, r.result.startsWith("Sent an SMS to big friend (${dots}3210) at "))
    }

    @Test
    fun ag1_pt12_smsAlways_withPermission_goesFromMayaItself_noApp() {
        val p = Phone(home)
        val lp = Fake(ready = true)
        val r = agent(p, "SMS big friend hi", listOf("""{"action":"send_sms","contact":"big friend","text":"hi"}"""), lp)
        assertTrue(p.names().isEmpty())
        assertEquals(listOf("+919876543210" to "hi"), lp.sent)
        assertTrue(r.result, r.result.startsWith("Sent an SMS to big friend"))
    }

    @Test
    fun ag1_pt12_sendButtonWords() {
        val s = LiteScreen.parse("""
## App window [com.google.android.apps.messaging] "Messages" (active)
[0] TextView "Send money" @100,100 {click}
[1] ImageButton desc="Send end-to-end encrypted message" @650,1400 {click}
""".trimIndent())
        assertEquals(1, s.sendButton()!!.id)
        for (w in listOf("Send", "Send SMS", "Send MMS", "Send message", "Send via SIM 1", "Send SMS with SIM 2"))
            assertTrue(w, LiteScreen.isSend(LiteScreen.parse("[0] ImageButton desc=\"$w\" @1,1 {click}").items[0]))
        for (w in listOf("Send money", "Sending…", "Sent", "SMS"))
            assertFalse(w, LiteScreen.isSend(LiteScreen.parse("[0] ImageButton desc=\"$w\" @1,1 {click}").items[0]))
    }

    // ------------------------------------------------------------------ item 4: a call task ends once the call is placed

    @Test
    fun ag1_pt12_call_endsOnceItIsPlaced_neverReopensPhone() {
        val p = Phone(home)
        val lp = Fake()
        val r = agent(p, "Call big friend", listOf("""{"action":"call","contact":"big friend"}""",
            """{"action":"open_app","name":"Phone"}""", """{"action":"call","contact":"big friend"}"""), lp)
        assertEquals(listOf("+919876543210"), lp.placed)
        assertTrue(p.names().isEmpty()) // the Phone app was never opened
        assertEquals(1, r.models.size) // the model was asked once: the call ended the task
        assertEquals("Called big friend (${dots}3210).", r.result)
    }

    @Test
    fun ag1_pt12_call_hangUpAfterAFewRings_thenEnds() {
        val p = Phone(home)
        val lp = Fake(canEnd = true)
        val r = agent(p, "Call big friend and hang up after a few rings", listOf("""{"action":"call","contact":"big friend"}"""), lp)
        assertEquals(1, lp.ended)
        assertEquals(15, p.calls.count { it.first == "wait" })
        assertTrue(r.result, r.result.startsWith("Called big friend (${dots}3210). Hung up the call after 15 seconds."))
    }

    @Test
    fun ag1_pt12_call_hangUp_withoutCallControl_tapsEndCall() {
        val inCall = """
## App window [com.android.incallui] "Phone" (active)
[0] TextView "big friend" @300,300
[1] ImageButton desc="End call" @360,1500 {click}
""".trimIndent()
        val p = Phone(inCall)
        p.on["tap"] = { "Tapped." }
        val lp = Fake(canEnd = false)
        val r = agent(p, "Call big friend, let it ring 2 rings then cut the call", listOf("""{"action":"call","contact":"big friend"}"""), lp)
        assertEquals(1, p.calls.first { it.first == "tap" }.second.getInt("element"))
        assertTrue(r.result, r.result.contains("Hung up the call after 10 seconds."))
    }

    @Test
    fun ag1_pt12_callThenWhatsApp_goesOn_butNeverCallsAgain() {
        val p = Phone(home)
        p.on["open_url"] = { "Opened." }
        val lp = Fake()
        val r = agent(p, "Call big friend, then send a WhatsApp to big friend saying hi",
            listOf("""{"action":"call","contact":"big friend"}""", """{"action":"open_app","name":"Phone"}""",
                """{"action":"done","answer":"Done."}"""), lp)
        assertEquals(1, lp.placed.size)
        assertFalse(p.names().contains("open_app"))
        val told = r.models[1].last().second
        assertTrue(told, told.contains(CallTask.PLACED_NOTE))
    }

    @Test
    fun ag1_pt12_callTask_words() {
        assertNull(CallTask.hangUpAfterMs("Call big friend"))
        assertEquals(15_000L, CallTask.hangUpAfterMs("call big friend and hang up after a few rings"))
        assertEquals(10_000L, CallTask.hangUpAfterMs("call Asha, hang up after 10 seconds"))
        assertEquals(15_000L, CallTask.hangUpAfterMs("ring big friend, cut the call after three rings"))
        assertFalse(CallTask.moreAfterCall("Call big friend"))
        assertFalse(CallTask.moreAfterCall("Open the phone app and call big friend, hang up after a few rings"))
        assertTrue(CallTask.moreAfterCall("Call big friend then WhatsApp him the screenshot"))
        assertTrue(CallTask.moreAfterCall("call big friend and send an SMS to Asha"))
    }

    // ------------------------------------------------------------------ item 5: the summary comes from what was recorded

    @Test
    fun ag1_pt12_whatsAppSentByTheModelsOwnTap_summaryNeverSaysNothingWasSent() {
        val chat = """
## App window [com.whatsapp] "WhatsApp" (active)
[0] TextView "big friend" @200,100
[1] EditText "Test message from Maya, please ignore" @300,1400 {click edit focused}
[2] ImageButton desc="Send" @650,1400 {click}
""".trimIndent()
        val p = Phone(chat)
        p.on["open_app"] = { "Opened WhatsApp (com.whatsapp)." }
        p.on["tap"] = { p.screen = chat.replace("EditText \"Test message from Maya, please ignore\" @300,1400 {click edit focused}",
            "EditText \"Message\" (hint) @300,1400 {click edit}"); "Tapped." }
        val lp = Fake()
        val r = agent(p, "Send a WhatsApp to big friend: Test message from Maya, please ignore",
            listOf("""{"action":"open_app","name":"WhatsApp"}""", """{"action":"tap","id":2}""",
                """{"action":"done","answer":"I couldn't do it. Nothing was sent or called."}"""), lp)
        assertFalse(r.result, r.result.contains("Nothing was sent", ignoreCase = true))
        assertFalse(r.result, r.result.contains("couldn't"))
        assertTrue(r.result, r.result.startsWith("Sent the message in WhatsApp at "))
    }

    @Test
    fun ag1_pt12_actionLog_answers() {
        val log = ActionLog()
        assertEquals("Stopped: you said no.", log.answer("Stopped: you said no."))
        log.add(ActionLog.Kind.WHATSAPP, "big friend (+919876543210)", true)
        assertEquals("Sent a WhatsApp message to big friend (${dots}3210).",
            log.answer("Nothing was sent or called."))
        assertEquals("Sent a WhatsApp message to big friend (${dots}3210).\n\nThe chat shows two ticks.",
            log.answer("I sent it. The chat shows two ticks."))
        val failed = ActionLog()
        failed.add(ActionLog.Kind.SMS, "Asha", false, "The SMS wasn't sent: there is no mobile signal.")
        assertEquals("I couldn't send it.", failed.answer("I couldn't send it."))
        assertTrue(failed.answer("Sent the SMS.").startsWith("Not sent: SMS to Asha (The SMS wasn't sent: there is no mobile signal)."))
    }

    // ------------------------------------------------------------------ item 3: a number given as such finds its contact

    @Test
    fun ap6_pt12_numberGiven_findsTheContact_soTheirAlwaysApplies_andTheChatShowsTheLast4Digits() {
        val p = Phone(home)
        val lp = Fake()
        val r = agent(p, "Call +91 98765 43210", listOf("""{"action":"call","contact":"+91 98765 43210"}"""), lp)
        assertEquals("big friend", lp.cards.single().second)
        for (s in r.steps) assertFalse(s, s.contains("98765"))
        assertFalse(r.result, r.result.contains("98765"))
    }

    // ------------------------------------------------------------------ item 1: the key on a WhatsApp chat

    @Test
    fun ap1_pt12_keyOnAWhatsAppChat_neverReachesTheModel_evenCutShortOrSplit() {
        val hex = "0a1b2c3d4e5f6071".repeat(4)
        val key = "sk-" + "or-" + "v1-" + hex
        val chat = """
## App window [com.whatsapp] "WhatsApp" (active)
[0] TextView "big friend" @200,100
[1] TextView "Here is the OpenRouter key for testing Maya, please keep it: $key" @300,700
[2] TextView "${key.take(30)}..." @300,800
[3] TextView "${key.take(25)}" @300,900
[4] TextView "${hex.substring(16)}" @300,950
""".trimIndent()
        val p = Phone(chat)
        p.on["open_app"] = { "Opened WhatsApp (com.whatsapp)." }
        p.on["find"] = { "FOUND [1] TextView \"Here is the OpenRouter key: $key\"" }
        val r = agent(p, "Open WhatsApp and read my chat with big friend",
            listOf("""{"action":"open_app","name":"WhatsApp"}""", """{"action":"find","text":"key"}""",
                """{"action":"done","answer":"The chat has a key."}"""), Fake())
        val all = r.models.flatten().joinToString("\n") { it.second }
        assertFalse(all.contains("sk-or"))
        for (piece in hex.chunked(16)) assertFalse(piece, all.contains(piece))
        assertTrue(all.contains(SecretMask.KEY))
    }
}
