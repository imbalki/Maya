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
 * Phone test 18 (Narzo 20, Google Messages, SMS Always rule): "send an SMS to big friend: Test message from Maya,
 * please ignore". The SMS went once at the first step, but Maya read the box too soon, didn't see it go, and in
 * Messages the Send button turned into a microphone; Maya asked to tap "Show record a voice message screen", the
 * user said no, and the summary said only "Stopped: you said no." although the SMS had gone (AP-1).
 */
class PhoneTest18SmsTest {
    private val task = "send an SMS to big friend: Test message from Maya, please ignore"
    private val words = "Test message from Maya, please ignore"
    private val msgs = "com.google.android.apps.messaging"

    /** Messages opened with the words in the box and Send. */
    private val typed = """
## App window [$msgs] "big friend" (active)
[0] ImageButton desc="Navigate up" @40,80 {click}
[1] TextView "big friend" @200,80 {click}
[2] ImageButton desc="Call" @560,80 {click}
[3] ImageButton desc="Add attachment" @40,1400 {click}
[4] EditText "$words" @300,1400 {click edit focused}
[5] ImageButton desc="Send SMS" @650,1400 {click}
""".trimIndent()

    /** After Send: the bubble shows the words, the box is empty and Send turned into a microphone. */
    private val mic = """
## App window [$msgs] "big friend" (active)
[0] ImageButton desc="Navigate up" @40,80 {click}
[1] TextView "big friend" @200,80 {click}
[2] ImageButton desc="Call" @560,80 {click}
[3] TextView "$words" @300,1200
[4] ImageButton desc="Add attachment" @40,1400 {click}
[5] EditText "Text message" (hint) @300,1400 {click edit}
[6] ImageButton desc="Show record a voice message screen" @650,1400 {click}
""".trimIndent()

    private val calc = """
## App window [com.android.calculator2] "Calculator" (active)
[0] Button "7" @100,900 {click}
[1] Button "=" @600,1500 {click}
""".trimIndent()

    private class Phone(var screen: String) {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        /** Reads that come before [screen] (a screen read too soon after a tap). */
        val reads = ArrayDeque<String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return reads.removeFirstOrNull() ?: screen
            return on[n]?.invoke(a) ?: "ok"
        }
        fun taps() = calls.filter { it.first == "tap" }
    }

    /** Google Messages is the default SMS app; no direct SMS permission (the UI path), or a direct send ([ready]). */
    private inner class Fake(val p: Phone, val ready: Boolean = false) : LitePhone {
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
        override fun defaultSmsApp(): String = msgs
        override fun openSms(number: String, text: String): Boolean {
            p.screen = typed
            return true
        }
    }

    private class Run(val result: String, val asked: Int, val told: List<String>, val events: List<JSONObject>)

    private fun run(p: Phone, steps: List<String>, lp: LitePhone = Fake(p), t: String = task): Run {
        val q = ArrayDeque(steps)
        val events = mutableListOf<JSONObject>()
        var asked = 0
        val told = mutableListOf<String>()
        LiteAgent("pt18-" + System.nanoTime(), { m ->
            asked++
            told += m.joinToString("\n") { it.second }
            q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}"""
        }, p::tool, { events += it }, { false }, phone = lp, cloud = true, now = { 1_766_400_000_000L },
            sleep = {}, clockText = { "1:58 PM" }).run(t, "")
        return Run(events.last { it.getString("type") == "result" }.getString("result"), asked, told, events)
    }

    private val sendSms = """{"action":"send_sms","contact":"big friend","text":"$words"}"""

    // ------------------------------------------------------------------ the run ends at the send

    @Test
    fun ap1_pt18_sendThenMic_readTooSoon_isSent_andTheRunEndsAtTheFirstStep() {
        val p = Phone("")
        p.on["tap"] = {
            // the first read after the press still shows the words; then Send turns into the microphone
            p.reads.addLast(typed)
            p.screen = mic
            "Tapped."
        }
        val r = run(p, listOf(sendSms, """{"action":"tap","id":6}""", """{"action":"done","answer":"Done."}"""))
        assertEquals(1, p.taps().size)
        assertEquals(5, p.taps()[0].second.getInt("element")) // Send SMS, never the microphone
        assertEquals(1, r.asked) // no step after the send
        assertEquals("Sent an SMS to big friend (${PhoneMask.DOTS}3210) at 1:58 PM.", r.result)
    }

    @Test
    fun ap1_pt18_firstTapAnswerFails_butTheMessageWent_noSecondTapOnTheMicrophone() {
        val p = Phone("")
        p.on["tap"] = { a ->
            if (a.has("element")) {
                p.screen = mic // the press went through; the tool's answer says otherwise
                "Element 5 is no longer on screen."
            } else "Tapped."
        }
        val r = run(p, listOf(sendSms, """{"action":"done","answer":"Done."}"""))
        assertEquals(p.taps().toString(), 1, p.taps().size) // no tap by place, where the microphone is now
        assertEquals(1, r.asked)
        assertEquals("Sent an SMS to big friend (${PhoneMask.DOTS}3210) at 1:58 PM.", r.result)
    }

    @Test
    fun ap1_pt18_sendUnseen_thenTheScreenShowsItGone_mayaNoticesBeforeTheNextStep() {
        val p = Phone("")
        p.on["tap"] = {
            // every read right after the press still shows the words (three reads); the next one shows it gone
            repeat(3) { p.reads.addLast(typed) }
            p.screen = mic
            "Tapped."
        }
        val r = run(p, listOf(sendSms, """{"action":"tap","id":6}""", """{"action":"done","answer":"Done."}"""))
        assertEquals(1, p.taps().size)
        assertEquals(1, r.asked) // Maya saw it gone before asking for another step: no microphone question
        assertEquals("Sent an SMS to big friend (${PhoneMask.DOTS}3210) at 1:58 PM.", r.result)
    }

    @Test
    fun ap1_pt18_microphoneAndAttach_areNeverTapped_inATextTask() {
        val p = Phone(mic)
        p.on["tap"] = { "Tapped." }
        val r = run(p, listOf(
            """{"action":"tap","id":6}""",
            """{"action":"tap_text","text":"Add attachment"}""",
            """{"action":"done","answer":"I couldn't send it."}""",
        ))
        assertTrue(p.taps().toString(), p.taps().isEmpty())
        assertTrue(r.told[1], r.told[1].contains(SentState.REFUSE_EXTRA.take(60)))
    }

    // ------------------------------------------------------------------ the summary: what went wins

    @Test
    fun ap1_pt18_laterStepDeclined_oneMessageTask_summaryStillSaysSent() {
        val p = Phone("")
        var n = 0
        p.on["tap"] = {
            if (++n == 1) "Tapped." // the words stay on every read: Maya doesn't see it go yet
            else {
                p.screen = mic
                "DENIED: the user said no."
            }
        }
        val r = run(p, listOf(sendSms, """{"action":"tap","id":0}""", """{"action":"done","answer":"Done."}"""))
        assertEquals("Sent an SMS to big friend (${PhoneMask.DOTS}3210) at 1:58 PM.", r.result)
        assertFalse(r.result, r.result.contains("Stopped"))
    }

    @Test
    fun ap1_pt18_laterStepDeclined_taskWithMore_summaryStartsWithTheSend() {
        val p = Phone(calc)
        p.on["tap"] = { "DENIED: the user said no." }
        val lp = Fake(p, ready = true)
        val r = run(p, listOf(sendSms, """{"action":"tap","id":0}""", """{"action":"done","answer":"Done."}"""), lp,
            "send an SMS to big friend and then open Calculator")
        assertEquals(listOf(words), lp.sent)
        assertTrue(r.result, r.result.startsWith("Sent an SMS to big friend"))
        assertTrue(r.result, r.result.contains(LiteAgent.SAID_NO_AFTER))
        assertFalse(r.result, r.result.contains("Stopped: you said no."))
    }

    @Test
    fun ap1_pt18_nothingSent_declined_saysStopped() {
        val p = Phone(calc)
        p.on["tap"] = { "DENIED: the user said no." }
        val r = run(p, listOf("""{"action":"tap","id":0}"""), t = "open Calculator and press 7")
        assertEquals("Stopped: you said no.", r.result)
    }

    // ------------------------------------------------------------------ pure parts

    @Test
    fun ap1_pt18_sentState_fromOneRead() {
        assertEquals(SentState.State.IN_BOX, SentState.after(LiteScreen.parse(typed), words))
        assertEquals(SentState.State.SENT, SentState.after(LiteScreen.parse(mic), words))
        assertEquals(SentState.State.UNKNOWN, SentState.after(LiteScreen.parse(""), words))
        assertTrue(LiteScreen.parse(mic).voiceInsteadOfSend())
        assertFalse(LiteScreen.parse(typed).voiceInsteadOfSend())
        assertTrue(SentState.shownAsSent(LiteScreen.parse(mic), words))
        assertFalse(SentState.shownAsSent(LiteScreen.parse(typed), words))
        // a microphone with the words still in the box (a read between two frames): the microphone wins
        val both = mic.replace("EditText \"Text message\" (hint)", "EditText \"$words\"")
        assertEquals(SentState.State.SENT, SentState.after(LiteScreen.parse(both), words))
    }

    @Test
    fun ap1_pt18_extraButtons_blockedInTextTasks_unlessAsked() {
        val micBtn = listOf(UiNode(desc = "Show record a voice message screen", clickable = true))
        assertNotNull(SentState.extraRefusal(task, msgs, micBtn))
        assertNotNull(SentState.extraRefusal(task, "com.whatsapp", listOf(UiNode(id = "com.whatsapp:id/voice_note_btn"))))
        assertNotNull(SentState.extraRefusal(task, msgs, listOf(UiNode(desc = "Add attachment"))))
        assertNotNull(SentState.extraRefusal(task, msgs, listOf(UiNode(desc = "Emoji"))))
        assertNotNull(SentState.extraRefusal(task, "com.whatsapp", listOf(UiNode(desc = "Camera"))))
        assertNotNull(SentState.extraRefusal(task, msgs, listOf(UiNode(desc = "Voice message"))))
        // Send and the box are never such buttons
        assertNull(SentState.extraRefusal(task, msgs, listOf(UiNode(desc = "Send SMS"))))
        assertNull(SentState.extraRefusal(task, msgs, listOf(UiNode(text = words, editable = true))))
        // not a text task, not a messaging app, or the task asks for it
        assertNull(SentState.extraRefusal("open WhatsApp and record a voice note for Asha", "com.whatsapp", micBtn))
        assertNull(SentState.extraRefusal("call big friend", msgs, micBtn))
        assertNull(SentState.extraRefusal(task, "com.android.chrome", micBtn))
        assertNull(SentState.extraRefusal("send the screenshot to big friend on WhatsApp", "com.whatsapp", listOf(UiNode(desc = "Attach"))))
        // the message's own words don't count as asking
        assertNotNull(SentState.extraRefusal("SMS big friend: send me a photo", msgs, listOf(UiNode(desc = "Attach"))))
    }
}
