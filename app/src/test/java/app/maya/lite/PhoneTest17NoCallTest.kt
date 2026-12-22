package app.maya.lite

import app.maya.approvals.TaskIntent
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phone test 15 (Narzo 20, Google Messages, RCS): during "send an SMS to big friend: Test message from Maya, please
 * ignore" Maya typed the words and then CALLED big friend instead of pressing Send (the contact's Always rules meant no
 * card). In the quick helper: the Send beside the box is found (by its words, or as the icon in the box's row), the
 * call icon in the top bar is never tapped in a text task, the call tool and tel: links are refused, and Maya's own
 * SMS (SmsManager) places no call (AP-1, AP-6).
 */
class PhoneTest17NoCallTest {
    private val task = "send an SMS to big friend: Test message from Maya, please ignore"
    private val words = "Test message from Maya, please ignore"

    /** Messages with the words typed: the top bar's call and video icons, the box, and a Send. */
    private fun conv(send: String) = """
## App window [com.google.android.apps.messaging] "big friend" (active)
[0] ImageButton desc="Navigate up" @40,80 {click}
[1] TextView "big friend" @200,80
[2] ImageButton desc="Video call" @560,80 {click}
[3] ImageButton desc="Call" @620,80 {click}
[4] ImageButton desc="More options" @680,80 {click}
[5] ImageButton desc="Add attachment" @40,1400 {click}
[6] EditText "$words" @300,1400 {click edit focused}
$send
""".trimIndent()

    private val sentScreen = """
## App window [com.google.android.apps.messaging] "big friend" (active)
[0] TextView "$words" @300,1200
[1] ImageButton desc="Call" @620,80 {click}
[2] EditText "RCS message" (hint) @300,1400 {click edit}
""".trimIndent()

    private val home = """
## App window [com.android.launcher] "Home" (active)
[0] TextView "Clock" @100,100
""".trimIndent()

    // ------------------------------------------------------------------ LiteScreen: which item is Send

    @Test
    fun pt17_sendButton_byItsWords_neverTheCallIcon() {
        for (d in listOf("Send SMS", "Send RCS message with SIM 1", "Send end-to-end encrypted message",
                "Send encrypted message via Jio", "Send message"))
            assertEquals(d, 7, LiteScreen.parse(conv("[7] ImageButton desc=\"$d\" @650,1400 {click}")).sendButton()?.id)
    }

    @Test
    fun pt17_sendButton_unnamedIconInTheBoxRow_butNeverOneInTheTopBar() {
        // an icon with no words (or only "SMS") beside the box: the Send
        assertEquals(7, LiteScreen.parse(conv("[7] ImageButton @650,1400 {click}")).sendButton()?.id)
        assertEquals(7, LiteScreen.parse(conv("[7] ImageButton \"SMS\" @650,1400 {click}")).sendButton()?.id)
        // no Send in the box's row: none (the call icon and the top bar's unnamed icons are never taken)
        val noSend = LiteScreen.parse(conv("[7] ImageButton @650,80 {click}"))
        assertNull(noSend.sendButton())
        assertTrue(LiteScreen.callLike(noSend.byId(3)!!))
        assertFalse(LiteScreen.isSend(noSend.byId(3)!!))
    }

    // ------------------------------------------------------------------ the helper in an SMS task

    private class Phone(var screen: String) {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return screen
            return on[n]?.invoke(a) ?: "ok"
        }
        fun taps() = calls.filter { it.first == "tap" }.map { it.second }
    }

    private class Fake(val ready: Boolean, val smsApp: String? = null, val onOpen: () -> Unit = {}) : LitePhone {
        val sent = mutableListOf<Pair<String, String>>()
        val dialled = mutableListOf<String>()
        val cards = mutableListOf<CommsKind>()
        override fun contacts(name: String) = listOf("big friend" to "+91 98765 43210").filter { it.first.contains(name, true) }
        override fun international(number: String): String? = number
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?): Direct {
            cards += kind
            return Direct(Direct.Status.DONE) // the contact's Always (SMS, calls, WhatsApp)
        }
        override fun line(kind: CommsKind) = Line(ready)
        override fun directSms(session: String, name: String?, number: String, text: String, sim: String?): Direct {
            sent += number to text
            return Direct(Direct.Status.DONE)
        }
        override fun directCall(session: String, label: String, number: String, sim: String?): Direct {
            dialled += number
            return Direct(Direct.Status.DONE)
        }
        override fun defaultSmsApp() = smsApp
        override fun openSms(number: String, text: String): Boolean {
            onOpen()
            return true
        }
    }

    private fun run(p: Phone, steps: List<String>, lp: LitePhone): String {
        val q = ArrayDeque(steps)
        val events = mutableListOf<JSONObject>()
        LiteAgent("pt17", { q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }, p::tool,
            { events += it }, { false }, phone = lp).run(task, "")
        return events.last { it.getString("type") == "result" }.getString("result")
    }

    @Test
    fun pt17_smsManagerPath_sendsOnce_andPlacesNoCall() {
        val p = Phone(home)
        val lp = Fake(ready = true)
        run(p, listOf("""{"action":"send_sms","contact":"big friend","text":"$words"}"""), lp)
        assertEquals(listOf(words), lp.sent.map { it.second })
        assertTrue(lp.dialled.isEmpty())
        assertFalse(lp.cards.contains(CommsKind.CALL))
        assertTrue(p.calls.none { it.first == "open_url" && it.second.optString("url").startsWith("tel:") })
    }

    @Test
    fun pt17_messagesApp_tapsTheSendBesideTheBox_neverTheCallIcon() {
        val p = Phone(home)
        p.on["tap"] = { p.screen = sentScreen; "Tapped." }
        val lp = Fake(ready = false, smsApp = "com.google.android.apps.messaging",
            onOpen = { p.screen = conv("[7] ImageButton \"SMS\" @650,1400 {click}") })
        run(p, listOf("""{"action":"send_sms","contact":"big friend","text":"$words"}"""), lp)
        assertEquals(listOf(7), p.taps().map { it.optInt("element") })
        assertTrue(lp.dialled.isEmpty())
    }

    @Test
    fun pt17_modelTapsTheCallIcon_inAnSmsTask_isRefused_nothingTapped() {
        val p = Phone(conv("[7] ImageButton desc=\"Send SMS\" @650,1400 {click}"))
        val lp = Fake(ready = false)
        run(p, listOf("""{"action":"tap","id":3}""", """{"action":"tap_text","text":"Call"}""",
            """{"action":"tap_text","text":"Video call"}"""), lp)
        assertTrue(p.taps().toString(), p.taps().isEmpty())
        assertTrue(lp.dialled.isEmpty())
    }

    @Test
    fun pt17_callToolAndTelLink_inAnSmsTask_areRefused() {
        val p = Phone(home)
        val lp = Fake(ready = true)
        run(p, listOf("""{"action":"call","contact":"big friend"}""", """{"action":"open_url","url":"tel:+919876543210"}"""), lp)
        assertTrue(lp.dialled.isEmpty())
        assertFalse(lp.cards.contains(CommsKind.CALL))
        assertTrue(p.calls.none { it.first == "open_url" })
    }

    @Test
    fun pt17_aCallTask_stillCalls() {
        val p = Phone(home)
        val lp = Fake(ready = true)
        val q = ArrayDeque(listOf("""{"action":"call","contact":"big friend"}"""))
        LiteAgent("pt17c", { q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }, p::tool,
            { }, { false }, phone = lp).run("call big friend", "")
        assertEquals(1, lp.dialled.size)
        assertNotNull(TaskIntent.callRule("call big friend"))
    }
}
