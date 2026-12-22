package app.maya.lite

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-1, AP-1, phone test 22 (the Gmail task): the words weren't filled in, the same picture went twice on WhatsApp,
 * send_mail was called about 15 times and the mail never went, and the summary named only the Keep note.
 */
class PhoneTest22MailTest {
    companion object {
        const val TASK = PhoneTest21MailTest.TASK
        const val SHARE = PhoneTest21MailTest.SHARE
        const val WORDS = "test test test test 21 on the way"
    }

    // ------------------------------------------------------------------ the ledger (steps run once)

    @Test
    fun ag1_ledger_doneStep_isRefused_andNotUndone() {
        val l = StepLedger()
        assertNull(l.refusal("k"))
        l.ok("k", "The Keep note")
        val no = l.refusal("k")!!
        assertTrue(no, no.startsWith(RepeatGuard.TOOLS_PREFIX) && no.contains("already done"))
        l.failed("k", "The Keep note", "later failure")
        assertTrue(l.done("k"))
    }

    @Test
    fun ag1_ledger_twoFailures_thenRefused_oneFailureMayRetry() {
        val l = StepLedger()
        l.failed("send", "Send for the mail", "Gmail's Send button wasn't on the screen")
        assertNull(l.refusal("send"))
        assertFalse(l.settled("send"))
        l.failed("send", "Send for the mail", "Maya couldn't get back to the mail")
        assertTrue(l.givenUp("send") && l.settled("send"))
        val no = l.refusal("send")!!
        assertTrue(no, no.contains("didn't work twice") && no.contains("couldn't get back"))
    }

    @Test
    fun ag1_ledger_unsure_isNotRepeated() {
        val l = StepLedger()
        l.unsure("pic", "The picture sent to big friend on WhatsApp", "Send was tapped, but WhatsApp still shows its send screen")
        assertTrue(l.settled("pic"))
        assertTrue(l.refusal("pic")!!.contains("may have gone"))
        l.failed("pic", "x", "y") // (a later failure doesn't turn it into a retry)
        assertEquals(StepLedger.State.UNSURE, l.state("pic"))
    }

    @Test
    fun ag1_ledger_report_allOrMissing() {
        val l = StepLedger()
        l.ok("a", "A")
        l.failed("b", "B", "Gmail still showed the mail")
        val w = listOf(StepLedger.Wanted("a", "Did A.", "A not done"), StepLedger.Wanted("b", "Did B.", "Mail not sent"),
            StepLedger.Wanted("c", "Did C.", "C not done"))
        assertEquals(listOf("\u2713 Did A.", "\u2717 Mail not sent: Gmail still showed the mail.", "\u2717 C not done: it wasn't done."), l.report(w, all = true))
        assertEquals(2, l.report(w, all = false).size)
        assertEquals(1, l.report(w, all = false) { it == "c" }.size)
    }

    // ------------------------------------------------------------------ the mail: words, steps, Send

    @Test
    fun ag1_composeWays_shareToGmailFirst_withTheWords() {
        val w = MailTask.composeWays("kris@example.com", "Test Maya", WORDS)
        assertEquals(MailTask.SEND, w[0].action)
        assertEquals("message/rfc822", w[0].type)
        assertEquals(MailTask.GMAIL, w[0].pkg)
        assertEquals("text/plain", w[1].type)
        assertEquals(MailTask.SENDTO, w[2].action)
        assertTrue(w[2].uri!!.contains("body=test%20test"))
        assertNull(w.last().pkg)
    }

    private fun scr(s: String) = LiteScreen.parse(s)

    private val composeNoWords = """
## App window [com.google.android.gm] "Gmail" (active)
[0] TextView "To" @80,445
[1] EditText "kris@example.com" @430,445 {click edit}
[2] EditText "Test Maya" hint="Subject" @540,540 {click edit}
[3] EditText "Compose email" (hint) vid="body" @540,1000 {click edit}
[4] ImageButton desc="Send" vid="send" @930,150 {click}
""".trimIndent()

    private val composeWords = composeNoWords.replace("""[3] EditText "Compose email" (hint) vid="body"""", """[3] EditText "$WORDS" vid="body"""")

    @Test
    fun ag1_bodyBox_byIdOrHint_andBodyHas() {
        val s = scr(composeNoWords)
        assertEquals(3, MailTask.bodyBox(s)!!.id)
        assertFalse(MailTask.bodyHas(s, WORDS))
        assertTrue(MailTask.bodyHas(scr(composeWords), WORDS))
        val noId = scr(composeNoWords.replace(""" vid="body"""", ""))
        assertEquals(3, MailTask.bodyBox(noId)!!.id)
    }

    @Test
    fun ag1_wanted_mailTask_inOrder_sendLast() {
        val w = MailTask.wanted(TASK).map { it.key }
        assertEquals(listOf(MailTask.K_COMPOSE, MailTask.K_REGION, MailTask.K_WHATSAPP, MailTask.K_KEEP, MailTask.K_SEND), w)
        assertTrue(MailTask.wantsSend(TASK))
        assertFalse(MailTask.wantsSend("Draft a mail to kris@example.com with subject Hi"))
        assertTrue(MailTask.wantsSend("Send a mail to kris@example.com saying hi"))
        assertTrue(MailTask.wantsSend("Email kris@example.com saying hi"))
        assertFalse(MailTask.wantsSend("Draft a mail to kris@example.com saying hi"))
    }

    @Test
    fun ag1_sentNotice() {
        assertTrue(MailTask.sentNotice(scr("## App window [com.google.android.gm] \"Gmail\" (active)\n[0] TextView \"Sending…\" @300,2200")))
        assertFalse(MailTask.sentNotice(scr(composeWords)))
    }

    @Test
    fun ag1_taskSteps_generic_multiStep() {
        val w = TaskSteps.wanted("Send an SMS to big friend saying hi, then call Asha").map { it.key }
        assertEquals(listOf(TaskSteps.SMS, TaskSteps.CALL), w)
        assertTrue(TaskSteps.multi("Send an SMS to big friend saying hi, then call Asha"))
        assertFalse(TaskSteps.multi("Call Asha"))
        assertFalse(TaskSteps.multi("Note that I'm late and call Asha"))
    }

    // ------------------------------------------------------------------ the whole run on a pretend phone

    private class Phone(var screen: String) {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return screen
            return on[n]?.invoke(a) ?: "ok"
        }
        fun count(n: String) = calls.count { it.first == n }
    }

    private class Fake : LitePhone {
        override fun contacts(name: String) = listOf("big friend" to "98765 43210").filter { it.first.contains(name, true) }
        override fun international(number: String): String? = "+91" + number.filter { it.isDigit() }.takeLast(10)
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?) = Direct(Direct.Status.DONE)
    }

    private val home = "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Gmail\" @100,100 {click}"
    private val inbox = "## App window [com.google.android.gm] \"Gmail\" (active)\n[0] TextView \"Primary\" @200,300\n[1] TextView \"Sending…\" @300,2200"
    private val preview = """
## App window [com.whatsapp] "WhatsApp" (active)
[0] TextView "big friend" @200,100
[1] EditText "Add a caption…" (hint) @300,1400 {click edit focused}
[2] ImageButton desc="Send" @650,1400 {click}
""".trimIndent()
    private val chat = """
## App window [com.whatsapp] "WhatsApp" (active)
[0] TextView "big friend" @200,100
[1] EditText "Message" (hint) @300,1400 {click edit}
""".trimIndent()
    private val keepEditor = """
## App window [com.google.android.keep] "Keep Notes" (active)
[0] EditText "Title" (hint) @540,300 {click edit}
[1] EditText "Note" (hint) @540,500 {click edit}
""".trimIndent()
    private val keepTitled = keepEditor.replace("[0] EditText \"Title\" (hint)", "[0] EditText \"test_mail-maya\" hint=\"Title\"")
    private val keepList = """
## App window [com.google.android.keep] "Keep Notes" (active)
[0] TextView "test_mail-maya" @300,500 {click}
""".trimIndent()

    /** [sendWorks]: Gmail's Send closes the mail; otherwise the mail stays on the screen after Send. */
    private fun wire(p: Phone, sendWorks: Boolean = true, wordsDropped: Boolean = false) {
        var mail = if (wordsDropped) composeNoWords else composeWords
        p.on["compose_mail"] = { p.screen = mail; "Opened a new mail in Gmail to kris@example.com with the subject and the words filled in. Nothing is sent yet." }
        p.on["save_screenshot_region"] = { "Took a screenshot of part of the screen. file: Pictures/Maya/$SHARE share name: $SHARE" }
        p.on["share_image"] = { p.screen = preview; "Opened WhatsApp with the screenshot." }
        p.on["keep_note_image"] = { p.screen = keepEditor; "Opened Google Keep with the picture. Not saved yet." }
        p.on["type_text"] = { a ->
            if (p.screen == keepEditor && a.optString("text") == "test_mail-maya") p.screen = keepTitled
            if (p.screen == composeNoWords && a.optInt("element", -1) == 3 && a.optString("text") == WORDS) {
                mail = composeWords
                p.screen = composeWords
            }
            "Typed."
        }
        p.on["press"] = { if (p.screen == keepTitled || p.screen == keepEditor) p.screen = keepList; "Pressed back." }
        p.on["open_app"] = { a -> if (a.optString("app").contains("Gmail", true)) p.screen = mail; "Opened." }
        p.on["tap"] = { a ->
            p.screen = when {
                p.screen == preview -> chat
                p.screen == mail && a.optInt("element", -1) == 4 -> if (sendWorks) inbox else mail
                else -> p.screen
            }
            "Tapped."
        }
    }

    private class Run(val agent: LiteAgent, val events: MutableList<JSONObject>) {
        val result: String get() = events.last { it.getString("type") == "result" }.getString("result")
    }

    private fun run(p: Phone, answers: List<String>): Run {
        val q = ArrayDeque(answers)
        val events = mutableListOf<JSONObject>()
        val a = LiteAgent("s22", { q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }, p::tool,
            { events += it }, { false }, phone = Fake(), cloud = true)
        a.run(TASK, "")
        return Run(a, events)
    }

    private val compose = """{"action":"compose_mail","to":"kris@example.com","subject":"Test Maya","text":"$WORDS"}"""
    private val region = """{"action":"screenshot_region","items":["To","Subject"],"name":"test_mail-maya"}"""
    private val share = """{"action":"send_screenshot","contact":"big friend","file":"test_mail-maya"}"""
    private val keep = """{"action":"keep_note","title":"test_mail-maya","file":"test_mail-maya"}"""
    private val send = """{"action":"send_mail"}"""

    private fun gmailSendTaps(p: Phone) = p.calls.count { it.first == "tap" && it.second.optInt("element", -1) == 4 }

    @Test
    fun ag1_wordsLeftOutByGmail_areTypedIntoTheBodyOnce() {
        val p = Phone(home)
        wire(p, wordsDropped = true)
        run(p, listOf(compose, """{"action":"done","answer":"Stopped here."}"""))
        val typed = p.calls.filter { it.first == "type_text" && it.second.optString("text") == WORDS }
        assertEquals(1, typed.size)
        assertEquals(3, typed[0].second.getInt("element"))
    }

    @Test
    fun ag1_stepsRunOnce_sendPressedByMaya_once_checklistComplete() {
        val p = Phone(home)
        wire(p)
        val r = run(p, listOf(compose, compose, region, share, share, keep, send, send,
            """{"action":"done","answer":"Done."}"""))
        // the mail opened once, the picture shared once, Send tapped once (by Maya, after the Keep note)
        assertEquals(1, p.count("compose_mail"))
        assertEquals(1, p.count("share_image"))
        assertEquals(1, p.count("keep_note_image"))
        assertEquals(1, gmailSendTaps(p))
        assertTrue(r.agent.mailWent)
        val res = r.result
        assertTrue(res, res.startsWith(StepLedger.HEAD))
        for (line in listOf("Wrote the mail to kris@example.com in Gmail", "Took the screenshot of only the To and subject lines",
            "Sent the screenshot to big friend on WhatsApp.", "Saved the Keep note \"test_mail-maya\".", "Sent the mail to kris@example.com from Gmail.")) {
            assertTrue("$line in: $res", res.contains("\u2713 $line"))
        }
        assertFalse(res, res.contains("\u2717"))
    }

    @Test
    fun ag1_sendNotConfirmed_isNotPressedAgain_andTheSummarySaysMailNotSent() {
        val p = Phone(home)
        wire(p, sendWorks = false)
        val r = run(p, listOf(compose, region, share, keep, send, send, send, send,
            """{"action":"done","answer":"The Keep note is saved."}"""))
        assertEquals(1, gmailSendTaps(p))
        assertFalse(r.agent.mailWent)
        assertEquals(StepLedger.State.UNSURE, r.agent.stepLedger.state(MailTask.K_SEND))
        val res = r.result
        assertTrue(res, res.contains("Mail not sent: it may have gone, but Maya couldn't confirm it"))
        assertTrue(res, res.contains("\u2713 Saved the Keep note"))
    }

    @Test
    fun ag1_noSendButton_triedTwice_thenGivenUp_summaryListsIt() {
        val p = Phone(home)
        wire(p)
        // Gmail opens on its list (no mail), and the mail opened again shows the list too: the mail can't be got back,
        // so Send fails; tried twice, then refused
        val first = p.on["compose_mail"]!!
        var composes = 0
        p.on["compose_mail"] = { a -> if (composes++ == 0) first(a) else { p.screen = inbox; "Opened Gmail." } }
        p.on["open_app"] = { p.screen = inbox; "Opened Gmail." }
        val noMail = """{"action":"done","answer":"Done."}"""
        val r = run(p, listOf(compose, region, share, keep, send, send, send, send, noMail))
        assertFalse(r.agent.mailWent)
        assertTrue(r.agent.stepLedger.givenUp(MailTask.K_SEND))
        assertEquals(0, gmailSendTaps(p))
        // the mail was opened again at most once (never a pile of drafts)
        assertTrue(p.count("compose_mail") <= 2)
        // (phone test 23: it looked in Drafts first, and the summary says so)
        assertTrue(r.result, r.result.contains("\u2717 Mail not sent: " + MailTask.LOST + "."))
    }
}
