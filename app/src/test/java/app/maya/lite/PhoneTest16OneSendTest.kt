package app.maya.lite

import app.maya.approvals.UiNode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phone test 16 (Narzo 20, Google Messages, the contact has an SMS Always rule): "send an SMS to big friend: Test
 * message from Maya, please ignore". One SMS went and no call was placed, but Maya pressed Send three times, then
 * opened the contact's details for no reason, and its summary said "sent" and "not sent" together (AP-1).
 */
class PhoneTest16OneSendTest {
    private val task = "send an SMS to big friend: Test message from Maya, please ignore"
    private val words = "Test message from Maya, please ignore"
    private val msgs = "com.google.android.apps.messaging"

    /** Messages with the words typed: the title, the call icon, the details button, the box and Send. */
    private val typed = """
## App window [$msgs] "big friend" (active)
[0] ImageButton desc="Navigate up" @40,80 {click}
[1] TextView "big friend" @200,80 {click}
[2] ImageButton desc="Call" @560,80 {click}
[3] ImageButton desc="Details" @620,80 {click}
[4] ImageButton desc="Add attachment" @40,1400 {click}
[5] EditText "$words" @300,1400 {click edit focused}
[6] ImageButton desc="Send SMS" @650,1400 {click}
""".trimIndent()

    /** After the press: the bubble shows the words and the box is empty (its hint). */
    private val sent = """
## App window [$msgs] "big friend" (active)
[0] ImageButton desc="Navigate up" @40,80 {click}
[1] TextView "big friend" @200,80 {click}
[2] ImageButton desc="Call" @560,80 {click}
[3] ImageButton desc="Details" @620,80 {click}
[4] TextView "$words" @300,1200
[5] EditText "Text message" (hint) @300,1400 {click edit}
[6] ImageButton desc="Send SMS" @650,1400 {click}
""".trimIndent()

    private val calc = """
## App window [com.android.calculator2] "Calculator" (active)
[0] Button "7" @100,900 {click}
[1] Button "=" @600,1500 {click}
""".trimIndent()

    private val home = """
## App window [com.android.launcher] "Home" (active)
[0] TextView "Clock" @100,100
""".trimIndent()

    private class Phone(var screen: String) {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return screen
            return on[n]?.invoke(a) ?: "ok"
        }
        fun taps() = calls.filter { it.first == "tap" }
        fun names() = calls.map { it.first }.filter { it != "read_screen" }
    }

    private class Fake(val ready: Boolean) : LitePhone {
        val sent = mutableListOf<String>()
        override fun contacts(name: String) = listOf("big friend" to "+91 98765 43210").filter { it.first.contains(name, true) }
        override fun international(number: String): String? = number
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?) =
            Direct(Direct.Status.DONE) // the contact's SMS Always rule
        override fun line(kind: CommsKind) = Line(ready)
        override fun directSms(session: String, name: String?, number: String, text: String, sim: String?): Direct {
            sent += text
            return Direct(Direct.Status.DONE)
        }
    }

    private class Run(val result: String, val asked: Int, val told: List<String>)

    private fun run(p: Phone, steps: List<String>, lp: LitePhone = Fake(false), t: String = task): Run {
        val q = ArrayDeque(steps)
        val events = mutableListOf<JSONObject>()
        var asked = 0
        val told = mutableListOf<String>()
        LiteAgent("pt16-" + System.nanoTime(), { m ->
            asked++
            told += m.joinToString("\n") { it.second }
            q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}"""
        }, p::tool, { events += it }, { false }, phone = lp, cloud = true, now = { 1_766_400_000_000L }, clockText = { "12:10 PM" }).run(t, "")
        return Run(events.last { it.getString("type") == "result" }.getString("result"), asked, told)
    }

    // ------------------------------------------------------------------ the three presses

    @Test
    fun ap1_pt16_threePressesOfSend_onlyOneHappens_andTheRunEndsAtTheFirst() {
        val p = Phone(typed)
        p.on["tap"] = { p.screen = sent; "Tapped (650, 1400)." }
        val r = run(p, listOf(
            """{"action":"tap","id":6}""",
            """{"action":"tap","id":6}""",
            """{"action":"tap_text","text":"Send SMS"}""",
            """{"action":"tap","id":3}""",
            """{"action":"done","answer":"Sent the SMS. Not sent: compose box wasn't available."}""",
        ))
        assertEquals(1, p.taps().size)
        assertEquals(6, p.taps()[0].second.getInt("element"))
        assertEquals(1, r.asked) // no step after the confirmed press
        assertEquals("Sent an SMS to big friend at 12:10 PM.", r.result)
    }

    @Test
    fun ap1_pt16_taskWithMore_goesOn_butSendIsNeverPressedAgain() {
        val p = Phone(typed)
        p.on["tap"] = { p.screen = sent; "Tapped." }
        p.on["open_app"] = { p.screen = calc; "Opened Calculator." }
        val r = run(p, listOf(
            """{"action":"tap","id":6}""",
            """{"action":"tap","id":6}""",
            """{"action":"open_app","name":"Calculator"}""",
            """{"action":"done","answer":"Sent and opened Calculator."}""",
        ), t = "send an SMS to big friend and then open Calculator")
        assertEquals(1, p.taps().size)
        assertTrue(r.told[1], r.told[1].contains("SENT:"))
        assertTrue(r.told[2], r.told[2].contains(MessageGuard.ALREADY_SENT_EMPTY.take(60)))
        assertTrue(r.result, r.result.startsWith("Sent an SMS to big friend"))
        assertFalse(r.result, r.result.contains("Not sent"))
    }

    @Test
    fun ap1_pt16_sendPressedButTheWordsStayInTheBox_isNotCountedAsSent() {
        val p = Phone(typed)
        p.on["tap"] = { "Tapped." } // the screen doesn't change
        val r = run(p, listOf("""{"action":"tap","id":6}""", """{"action":"done","answer":"Sent!"}""",
            """{"action":"done","answer":"I couldn't send it."}"""))
        assertTrue(r.told[1], r.told[1].contains(MessageGuard.STILL_IN_BOX.take(60)))
        assertFalse(r.result, r.result.startsWith("Sent an SMS"))
    }

    @Test
    fun ap1_pt16_afterMayasOwnSms_aSendPressInMessagesIsRefused() {
        val p = Phone(typed.replace(words, "hello there"))
        p.on["tap"] = { p.screen = sent; "Tapped." }
        val lp = Fake(ready = true)
        // a task with more, so the run goes on after Maya's own SMS
        val r = run(p, listOf(
            """{"action":"send_sms","contact":"big friend","text":"hello there"}""",
            """{"action":"tap","id":6}""",
            """{"action":"done","answer":"Done."}""",
        ), lp, "send an SMS to big friend and then open Calculator")
        assertEquals(listOf("hello there"), lp.sent)
        assertTrue(p.taps().isEmpty())
        assertTrue(r.told[2], r.told[2].contains(MessageGuard.ALREADY_SENT.take(60)))
    }

    @Test
    fun ap1_pt16_directSms_endsWithOneLine() {
        val lp = Fake(ready = true)
        val r = run(Phone(home), listOf("""{"action":"send_sms","contact":"big friend","text":"$words"}""",
            """{"action":"tap","id":6}"""), lp)
        assertEquals(listOf(words), lp.sent)
        assertEquals(1, r.asked)
        assertEquals("Sent an SMS to big friend (${PhoneMask.DOTS}3210) at 12:10 PM.", r.result)
    }

    // ------------------------------------------------------------------ the contact-details detour

    @Test
    fun ap1_pt16_contactDetails_titleAndContactsApp_areRefused_inAMessageTask() {
        val p = Phone(typed)
        p.on["tap"] = { "Tapped." }
        val r = run(p, listOf(
            """{"action":"open_app","name":"Contacts"}""",
            """{"action":"tap","id":3}""",
            """{"action":"done","answer":"I couldn't send it."}""",
        ))
        assertTrue(r.told[1], r.told[1].contains(MessageGuard.DETAILS_REFUSAL.take(60)))
        val p2 = Phone(typed)
        p2.on["tap"] = { "Tapped." }
        run(p2, listOf(
            """{"action":"tap","id":1}""", // the chat's title opens the details
            """{"action":"tap_text","text":"Details"}""",
            """{"action":"done","answer":"I couldn't send it."}""",
        ))
        assertTrue(p.taps().toString(), p.taps().isEmpty())
        assertTrue(p2.taps().toString(), p2.taps().isEmpty())
        assertFalse(p.names().contains("open_app"))
    }

    @Test
    fun ap1_pt16_smsTask_opensNoMessagesApp_beforeSendSmsWasTried() {
        val p = Phone(home)
        val lp = Fake(ready = true)
        val r = run(p, listOf("""{"action":"open_app","name":"Messages"}""",
            """{"action":"send_sms","contact":"big friend","text":"$words"}"""), lp)
        assertFalse(p.names().contains("open_app"))
        assertTrue(r.told[1], r.told[1].contains(MessageGuard.USE_SEND_SMS.take(60)))
        assertEquals(listOf(words), lp.sent)
    }

    // ------------------------------------------------------------------ pure parts

    @Test
    fun ap1_pt16_sentMessages_refusals() {
        val s = SentMessages()
        assertNull(s.refusal(task, "big friend", words)) // nothing went yet
        s.record("big friend", words, 1L)
        assertEquals(MessageGuard.ALREADY_SENT_EMPTY, s.refusal(task, "big friend", null))
        assertEquals(MessageGuard.ALREADY_SENT_EMPTY, s.refusal(task, null, "  "))
        assertEquals(MessageGuard.ALREADY_SENT, s.refusal(task, "big friend", "test message from Maya please ignore."))
        assertEquals(MessageGuard.ONE_MESSAGE, s.refusal(task, "big friend", "something else"))
        // a task that asks for two messages: the second one goes
        assertNull(s.refusal("SMS big friend and Asha: hello", "Asha", "something else"))
        assertEquals(MessageGuard.ALREADY_SENT, s.refusal("SMS big friend and Asha: hello", "big friend", words))
    }

    @Test
    fun ap1_pt16_detailsRefusal_onlyInATextTask_inAMessagingOrContactsApp() {
        val details = listOf(UiNode(desc = "Contact info", clickable = true))
        assertNotNull(MessageGuard.detailsRefusal(task, msgs, details))
        assertNotNull(MessageGuard.detailsRefusal(task, "com.whatsapp", listOf(UiNode(text = "View contact"))))
        assertNotNull(MessageGuard.detailsRefusal(task, msgs, listOf(UiNode(id = "$msgs:id/contact_photo"))))
        // anything at all in the Contacts app
        assertNotNull(MessageGuard.detailsRefusal(task, "com.google.android.contacts", listOf(UiNode(text = "big friend"))))
        // not a text task, or a store's own "Details"
        assertNull(MessageGuard.detailsRefusal("call big friend", msgs, details))
        assertNull(MessageGuard.detailsRefusal(task, "in.amazon.mShop.android.shopping", listOf(UiNode(text = "Details"))))
        // the Send button and the box aren't details
        assertNull(MessageGuard.detailsRefusal(task, msgs, listOf(UiNode(desc = "Send SMS"))))
        assertNull(MessageGuard.detailsRefusal(task, msgs, listOf(UiNode(text = words, editable = true))))
    }

    @Test
    fun ap1_pt16_actionLog_oneLine_neverSentAndNotSentTogether() {
        val log = ActionLog()
        log.add(ActionLog.Kind.SMS, "big friend", false, "compose box wasn't available")
        log.add(ActionLog.Kind.SMS, "big friend", true, at = 5L)
        log.add(ActionLog.Kind.SMS, "big friend", true, at = 9L) // a second record of the same message
        log.add(ActionLog.Kind.SMS, "big friend", false, "Send pressed again")
        assertEquals(1, log.entries.count { it.ok })
        assertEquals("Sent an SMS to big friend at 12:10.", log.oneLine { "12:10" })
        // a call besides the message: the usual lines
        log.add(ActionLog.Kind.CALL, "big friend", true)
        assertNull(log.oneLine { "12:10" })
        assertNull(ActionLog().oneLine { "12:10" })
    }

    @Test
    fun ap1_pt16_smsTaskWords() {
        assertTrue(MessageGuard.smsTask(task))
        assertTrue(MessageGuard.smsTask("text Asha on my way"))
        assertFalse(MessageGuard.smsTask("send a WhatsApp message to Asha: hi"))
        assertTrue(MessageGuard.smsAppName("Messages"))
        assertTrue(MessageGuard.contactsName("Contacts"))
        assertFalse(MessageGuard.contactsName("Calculator"))
    }
}
