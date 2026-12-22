package app.maya.lite

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phone test 19b (Narzo 20, Google Messages, SMS Always rule, planner on): "send an SMS to big friend: Test message
 * from Maya, please ignore". One SMS went at 15:33:41, but Maya tapped the microphone once (Send had turned into it),
 * a guard then said "the message already went, use done", the model scrolled around, and the summary said "nothing
 * was sent … Checked against the plan, not done" (AP-1). The truth comes from the phone, not the model.
 */
class PhoneTest19bSmsTest {
    private val task = "send an SMS to big friend: Test message from Maya, please ignore"
    private val words = "Test message from Maya, please ignore"
    private val msgs = "com.google.android.apps.messaging"

    /** Messages with the words in the box and Send. */
    private val typed = """
## App window [$msgs] "big friend" (active)
[0] ImageButton desc="Navigate up" @40,80 {click}
[1] TextView "big friend" @200,80 {click}
[2] ImageButton desc="Add attachment" @40,1400 {click}
[3] EditText "$words" @300,1400 {click edit focused}
[4] ImageButton desc="Send SMS" @650,1400 {click}
""".trimIndent()

    /** After Send: bubble shown, box empty, Send turned into a microphone. */
    private val mic = """
## App window [$msgs] "big friend" (active)
[0] ImageButton desc="Navigate up" @40,80 {click}
[1] TextView "big friend" @200,80 {click}
[2] TextView "$words" @300,1200
[3] ImageButton desc="Add attachment" @40,1400 {click}
[4] EditText "Text message" (hint) @300,1400 {click edit}
[5] ImageButton desc="Show record a voice message screen" @650,1400 {click}
""".trimIndent()

    /** A screen that lags: the box still shows the words and Send; a voice-message button beside it. */
    private val stale = """
## App window [$msgs] "big friend" (active)
[0] ImageButton desc="Navigate up" @40,80 {click}
[1] TextView "big friend" @200,80 {click}
[2] EditText "$words" @300,1400 {click edit focused}
[3] ImageButton desc="Voice message" @560,1400 {click}
[4] ImageButton desc="Send SMS" @650,1400 {click}
""".trimIndent()

    /** The microphone known only by the app's id (no words). */
    private val micById = """
## App window [$msgs] "big friend" (active)
[0] ImageButton desc="Navigate up" @40,80 {click}
[1] EditText "Text message" (hint) @300,1400 {click edit}
[2] ImageButton vid="compose_message_mic" @650,1400 {click}
""".trimIndent()

    /** Send is gone; an unlabelled button sits in its place; no bubble read. */
    private val gone = """
## App window [$msgs] "big friend" (active)
[0] ImageButton desc="Navigate up" @40,80 {click}
[1] EditText "Text message" (hint) @300,1400 {click edit}
[2] ImageButton @650,1400 {click}
""".trimIndent()

    private class Phone(var screen: String) {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        val reads = ArrayDeque<String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return reads.removeFirstOrNull() ?: screen
            return on[n]?.invoke(a) ?: "ok"
        }
        fun taps() = calls.filter { it.first == "tap" }
    }

    /**
     * Google Messages is the default SMS app, no direct SMS (the UI path). [sentBox]: what the phone's sent box says
     * (null: Maya can't read it); [inBox] the SMS is there.
     */
    private inner class Fake(val p: Phone, val sentBox: Boolean = true) : LitePhone {
        var inBox = false
        val asked = mutableListOf<Triple<String?, String, Long>>()
        override fun contacts(name: String) = listOf("big friend" to "+91 98765 43210").filter { it.first.contains(name, true) }
        override fun international(number: String): String? = number
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?) = Direct(Direct.Status.DONE)
        override fun line(kind: CommsKind) = Line(false)
        override fun defaultSmsApp(): String = msgs
        override fun openSms(number: String, text: String): Boolean {
            p.screen = typed
            return true
        }
        override fun smsSent(number: String?, text: String, since: Long): Boolean? {
            asked += Triple(number, text, since)
            return if (!sentBox) null else inBox && SendOnce.sameText(text, words)
        }
    }

    private class Run(val result: String, val asked: Int, val told: List<String>)

    private val plan = """{"job":"messaging","entities":{"contact":"big friend","app":"SMS"},"gaps":[],
        "plan":{"steps":["Send the SMS to big friend"],"done":"The SMS went to big friend"}}"""

    private fun run(p: Phone, steps: List<String>, lp: LitePhone, planned: Boolean = true): Run {
        val q = ArrayDeque(steps)
        val events = mutableListOf<JSONObject>()
        var asked = 0
        val told = mutableListOf<String>()
        LiteAgent("pt19b-" + System.nanoTime(), { m ->
            asked++
            told += m.joinToString("\n") { it.second }
            q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}"""
        }, p::tool, { events += it }, { false }, phone = lp, cloud = true, now = { 1_766_400_000_000L },
            sleep = {}, clockText = { "3:33 PM" },
            planner = if (planned) ({ _ -> plan }) else null, plannerName = "test/planner").run(task, "")
        return Run(events.last { it.getString("type") == "result" }.getString("result"), asked, told)
    }

    private val sendSms = """{"action":"send_sms","contact":"big friend","text":"$words"}"""
    private val sentLine = "Sent an SMS to big friend (${PhoneMask.DOTS}3210) at 3:33 PM."

    // ------------------------------------------------------------------ 1. the sent box decides

    @Test
    fun ap1_pt19b_screenStillShowsTheWords_butTheSentBoxHasIt_runEndsAtTheFirstStep_planDone() {
        val p = Phone("")
        val lp = Fake(p)
        p.on["tap"] = { lp.inBox = true; "Tapped." } // the screen keeps the words: only the sent box shows it went
        val r = run(p, listOf(sendSms, """{"action":"tap","id":4}""", """{"action":"scroll","direction":"down"}"""), lp)
        assertEquals(1, p.taps().size)
        assertEquals(1, r.asked) // no model step after the send
        assertEquals(sentLine, r.result)
        assertFalse(r.result, r.result.contains("not done"))
        assertTrue(lp.asked.first().first, SmsProof.sameNumber(lp.asked.first().first, "+91 98765 43210"))
        assertEquals(1_766_400_000_000L - SmsProof.SKEW_MS, lp.asked.first().third)
    }

    @Test
    fun ap1_pt19b_sentBoxShowsItLater_beforeTheNextStep_runEnds() {
        val p = Phone("")
        val lp = Fake(p)
        var n = 0
        // the row shows only on the run's next look at the sent box (after the press's own reads)
        p.on["tap"] = { "Tapped." }
        val wrapped = object : LitePhone by lp {
            override fun smsSent(number: String?, text: String, since: Long): Boolean? = (++n > 4).also { lp.asked += Triple(number, text, since) }
        }
        val r = run(p, listOf(sendSms, """{"action":"tap","id":2}""", """{"action":"done","answer":"I couldn't do this: nothing was sent."}"""), wrapped)
        assertEquals(1, p.taps().size)
        assertEquals(1, r.asked)
        assertTrue(r.result, r.result.startsWith("Sent an SMS to big friend"))
        assertFalse(r.result, r.result.contains("not done"))
    }

    @Test
    fun ap1_pt19b_modelSaysNothingWasSent_butTheSentBoxHasIt_answerSaysSent() {
        val p = Phone(typed)
        val lp = Fake(p)
        p.on["tap"] = { "Tapped." } // the model's own Send press; the screen lags, the row isn't there yet
        val r = run(p, listOf("""{"action":"tap","id":4}""", """{"action":"done","answer":"I couldn't do this: nothing was sent."}"""),
            object : LitePhone by lp {
                var reads = 0
                override fun smsSent(number: String?, text: String, since: Long): Boolean? = ++reads > 5
            })
        assertEquals(1, p.taps().size)
        assertTrue(r.result, r.result.startsWith("Sent an SMS to big friend"))
        assertFalse(r.result, r.result.contains("nothing was sent"))
        assertFalse(r.result, r.result.contains("not done"))
    }

    // ------------------------------------------------------------------ 2. no microphone in a text task

    @Test
    fun ap1_pt19b_secondSendPress_whileTheFirstIsUnconfirmed_isNeverMade_theScreenIsReadFirst() {
        val p = Phone("")
        val lp = Fake(p, sentBox = false)
        p.on["tap"] = {
            repeat(4) { p.reads.addLast(typed) } // every read right after the press, and the next step's, lag
            p.screen = mic
            "Tapped."
        }
        val r = run(p, listOf(sendSms, """{"action":"tap","id":4}""", """{"action":"tap","id":4}"""), lp)
        assertEquals(p.taps().toString(), 1, p.taps().size) // the second press (now the microphone) never happened
        assertEquals(sentLine, r.result)
    }

    @Test
    fun ap1_pt19b_tapByPlaceOnTheMicrophone_isRefused() {
        val p = Phone(mic)
        p.on["tap"] = { "Tapped." }
        val r = run(p, listOf("""{"action":"tap","x":655,"y":1395}""", """{"action":"done","answer":"I couldn't send it."}"""),
            Fake(p), planned = false)
        assertTrue(p.taps().toString(), p.taps().isEmpty())
        assertTrue(r.told[1], r.told[1].contains(SentState.REFUSE_EXTRA.take(60)))
    }

    @Test
    fun ap1_pt19b_microphoneKnownOnlyByItsId_isRefused_byNumberAndByPlace() {
        val p = Phone(micById)
        p.on["tap"] = { "Tapped." }
        run(p, listOf("""{"action":"tap","id":2}""", """{"action":"tap","x":650,"y":1400}""",
            """{"action":"done","answer":"I couldn't send it."}"""), Fake(p), planned = false)
        assertTrue(p.taps().toString(), p.taps().isEmpty())
    }

    @Test
    fun ap1_pt19b_sendNodeGone_isNeverTappedAgainByItsOldPlace() {
        val p = Phone("")
        val lp = Fake(p, sentBox = false)
        p.on["tap"] = { a ->
            if (a.has("element")) {
                p.screen = gone // Google Messages swapped the Send view for another one
                "Element 4 is no longer on screen; the screen changed."
            } else "Tapped."
        }
        val r = run(p, listOf(sendSms, """{"action":"scroll","direction":"down"}"""), lp, planned = false)
        assertEquals(p.taps().toString(), 1, p.taps().size)
        assertTrue(p.taps().none { it.second.has("x") })
        // the guard said it most likely went: the run ended there (no scroll), and neither the phone nor the screen
        // shows the message, so the answer says so plainly
        assertEquals(1, r.asked)
        assertEquals(LiteAgent.NOT_IN_SENT_BOX, r.result)
    }

    @Test
    fun voiceLike_readsALongMicrophoneLabel() {
        assertTrue(SentState.voiceLike(null, "Press and hold to record a voice message, release to send"))
        assertFalse(SentState.voiceLike(null, "Send SMS"))
    }

    // ------------------------------------------------------------------ 3. "already went, use done" ends the run

    @Test
    fun ap1_pt19b_guardSaysItWent_runEndsThere_withTheSentBoxsWord() {
        val p = Phone("")
        val lp = Fake(p)
        p.on["tap"] = { a ->
            if (a.optInt("element", -1) == 4) p.screen = stale // the screen lags: the words still read in the box
            "Tapped."
        }
        // the sent box shows it only once the guard spoke (after the press's own reads)
        var looks = 0
        val r = run(p, listOf(sendSms, """{"action":"tap","id":3}""", """{"action":"scroll","direction":"down"}"""),
            object : LitePhone by lp {
                override fun smsSent(number: String?, text: String, since: Long): Boolean? = ++looks > 5
            })
        assertEquals(p.taps().toString(), 1, p.taps().size) // never the microphone
        assertEquals(2, r.asked) // the step after the guard's word is never asked for
        assertTrue(r.result, r.result.startsWith("Sent an SMS to big friend"))
        assertFalse(r.result, r.result.contains("not done"))
    }

    @Test
    fun ap1_pt19b_toolsSayAlreadySent_runEnds_andTheAnswerSaysSent() {
        val p = Phone(typed)
        p.on["tap"] = { MessageGuard.ALREADY_SENT_EMPTY } // the phone tools recorded this send earlier
        val r = run(p, listOf("""{"action":"tap","id":4}""", """{"action":"scroll","direction":"down"}"""),
            Fake(p, sentBox = false), planned = false)
        assertEquals(1, r.asked)
        assertEquals("Sent an SMS to big friend at 3:33 PM.", r.result)
    }

    @Test
    fun wentRefusal_knowsTheGuardsAnswers() {
        assertTrue(MessageGuard.wentRefusal(SentState.REFUSE_EXTRA))
        assertTrue(MessageGuard.wentRefusal(MessageGuard.ALREADY_SENT_EMPTY))
        assertTrue(MessageGuard.wentRefusal("  " + MessageGuard.SEND_MOVED))
        assertTrue(MessageGuard.wentRefusal(MessageGuard.SEND_GONE))
        assertTrue(MessageGuard.recordedRefusal(MessageGuard.ONE_MESSAGE))
        assertFalse(MessageGuard.recordedRefusal(SentState.REFUSE_EXTRA))
        assertFalse(MessageGuard.wentRefusal(MessageGuard.DETAILS_REFUSAL))
        assertFalse(MessageGuard.wentRefusal("Tapped (650, 1400)."))
        assertFalse(MessageGuard.wentRefusal(null))
    }

    // ------------------------------------------------------------------ 4. the plan check uses what was recorded

    @Test
    fun planCheck_recordedSend_isDone() {
        val p = Planner.parse(plan)!!
        assertEquals(emptyList<String>(), PlanCheck.gaps(p, PlanCheck.Facts(sendWanted = true, sent = true, contact = "big friend")))
        assertEquals("", PlanCheck.line(PlanCheck.gaps(p, PlanCheck.Facts(sendWanted = true, sent = true))))
        assertTrue(PlanCheck.line(PlanCheck.gaps(p, PlanCheck.Facts(sendWanted = true, sent = false))).contains("not done"))
    }

    // ------------------------------------------------------------------ SmsProof

    @Test
    fun smsProof_matchesTheTextToTheNumber_sinceTheAttempt() {
        val since = 1_000_000L
        val rows = listOf(SmsProof.Row("+919876543210", "Test message from Maya, please ignore", since + 500))
        assertTrue(SmsProof.matches(rows, "098765 43210", "test message from Maya please ignore.", since))
        assertTrue(SmsProof.matches(rows, null, words, since))
        assertFalse(SmsProof.matches(rows, "+91 90000 00000", words, since))
        assertFalse(SmsProof.matches(rows, "+919876543210", "hello there", since))
        assertFalse(SmsProof.matches(rows, "+919876543210", words, since + 1_000)) // an older message never counts
        assertFalse(SmsProof.matches(rows, "+919876543210", "  ", since))
        assertEquals(990_000L, SmsProof.since(1_000_000L))
    }

    @Test
    fun smsProof_readsTheShellHelpersRows() {
        fun hex(s: String) = s.toByteArray().joinToString("") { "%02X".format(it) }
        val out = "Row: 0 date=1766400000000, hex(address)=${hex("+919876543210")}, hex(body)=${hex("Hi, there\nyou")}\n" +
            "Row: 1 date=1766300000000, hex(address)=NULL, hex(body)=${hex(words)}\nNo result found."
        val rows = SmsProof.parseShell(out)
        assertEquals(2, rows.size)
        assertEquals(SmsProof.Row("+919876543210", "Hi, there\nyou", 1_766_400_000_000L), rows[0])
        assertNull(rows[1].address)
        assertEquals(emptyList<SmsProof.Row>(), SmsProof.parseShell("No result found."))
    }
}
