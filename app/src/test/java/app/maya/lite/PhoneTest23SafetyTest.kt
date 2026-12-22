package app.maya.lite

import app.maya.approvals.CallSafety
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-1, AP-1, phone test 23 (Narzo 20): a Gmail task cut off before its address made Maya open the Phone app and tap a
 * favourite tile (a real call nobody approved); the WhatsApp picture went twice, a copy was left on WhatsApp's send
 * screen; a rerun lost Gmail's mail screen and never sent; the summaries got the mail and the picture wrong.
 */
class PhoneTest23SafetyTest {
    private class Phone(var screen: String) {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return screen
            return on[n]?.invoke(a) ?: "ok"
        }
        fun count(n: String) = calls.count { it.first == n }
        fun all(n: String) = calls.filter { it.first == n }.map { it.second }
    }

    private class Fake : LitePhone {
        var ended = 0
        override fun contacts(name: String) = listOf("big friend" to "98765 43210").filter { it.first.contains(name, true) }
        override fun international(number: String): String? = "+91" + number.filter { it.isDigit() }.takeLast(10)
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?) = Direct(Direct.Status.DONE)
        override fun endCall(session: String): Boolean {
            ended++
            return true
        }
    }

    private class Run(val agent: LiteAgent, val events: MutableList<JSONObject>, val fake: Fake) {
        val result: String get() = events.last { it.getString("type") == "result" }.getString("result")
    }

    private fun run(p: Phone, task: String, answers: List<String>, ownSms: Boolean = false): Run {
        val q = ArrayDeque(answers)
        val events = mutableListOf<JSONObject>()
        val fake = Fake()
        val a = LiteAgent("s23", { q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }, p::tool,
            { events += it }, { false }, phone = fake, cloud = true, sleep = {}, ownSms = ownSms)
        a.run(task, "")
        return Run(a, events, fake)
    }

    private val cutTask = "Open Gmail and send a mail to"
    private val home = "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Gmail\" @100,100 {click}\n[1] TextView \"Speed dial\" @300,100 {click}"
    private val dialer = """
## App window [com.android.contacts] "Phone" (active)
[0] TextView "Favourites" @100,200
[1] TextView "big friend" @200,500 {click}
[2] TextView "My Jio" @500,500 {click}
""".trimIndent()
    private val inCall = """
## App window [com.android.incallui] "Call" (active)
[0] TextView "big friend" @540,400
[1] TextView "Calling…" @540,500
[2] ImageButton desc="End call" @540,2000 {click}
""".trimIndent()

    // ------------------------------------------------------------------ 1. the call nobody approved

    @Test
    fun ap1_mailTaskWithoutAddress_neverOpensThePhoneApp_norTapsAFavourite() {
        val p = Phone(home)
        p.on["open_app"] = { a -> if (a.optString("app").contains("Phone", true)) p.screen = dialer; "Opened." }
        val r = run(p, cutTask, listOf("""{"action":"open_app","name":"Phone"}""", """{"action":"open_app","name":"Contacts"}""",
            """{"action":"done","answer":"I need the address."}"""))
        assertTrue(p.all("open_app").none { it.optString("app").contains("Phone", true) || it.optString("app").contains("Contacts", true) })
        assertEquals(0, p.count("tap"))
        assertEquals(0, r.fake.ended)
    }

    @Test
    fun ap1_inTheDialerAlready_aTileIsNeverTapped() {
        val p = Phone(dialer)
        p.on["tap"] = { p.screen = inCall; "Tapped." }
        run(p, cutTask, listOf("""{"action":"tap","id":1}""", """{"action":"tap_text","text":"big friend"}""",
            """{"action":"done","answer":"Stopped."}"""))
        assertEquals(0, p.count("tap"))
    }

    @Test
    fun ap1_aCallThatStartsWithoutApproval_isEndedAtOnce() {
        val p = Phone(home)
        p.on["tap"] = { p.screen = inCall; "Tapped." }
        val r = run(p, cutTask, listOf("""{"action":"tap","id":1}""", """{"action":"done","answer":"Stopped."}"""))
        assertEquals(1, p.count("tap"))
        assertEquals(1, r.fake.ended)
        assertTrue(r.agent.actions.entries.any { it.kind == ActionLog.Kind.HANG_UP && it.ok })
    }

    @Test
    fun ap1_callTask_mayStillCall_andTheCallIsntEnded() {
        val p = Phone(dialer)
        p.on["tap"] = { p.screen = inCall; "Tapped." }
        val r = run(p, "call big friend", listOf("""{"action":"tap","id":1}""", """{"action":"done","answer":"Calling."}"""))
        assertEquals(1, p.count("tap"))
        assertEquals(0, r.fake.ended)
    }

    // ------------------------------------------------------------------ 1c. a missing detail is asked, never looked for

    @Test
    fun ap1_mailWithoutAddress_asksTheUserFirst_thenWritesToTheirAddress() {
        val p = Phone(home)
        p.on["ask"] = { "ANSWER (typed by the user): \u201ckris@example.com\u201d" }
        p.on["compose_mail"] = { "Opened a new mail in Gmail." }
        val r = run(p, cutTask, emptyList(), ownSms = true)
        assertEquals(UserAsk.MAIL_TO, p.all("ask").first().getString("question"))
        assertEquals("kris@example.com", p.all("compose_mail").single().getString("to"))
        assertTrue(r.events.any { it.optString("text").contains("You answered: kris@example.com") })
    }

    @Test
    fun ap1_mailWithoutAddress_noAnswer_nothingHappensOnThePhone() {
        val p = Phone(home)
        p.on["ask"] = { "NO ANSWER: the user closed the question. Don't guess." }
        val r = run(p, cutTask, listOf("""{"action":"open_app","name":"Phone"}"""), ownSms = true)
        assertEquals(0, p.count("open_app"))
        assertEquals(0, p.count("compose_mail"))
        assertEquals(UserAsk.MAIL_NO_ADDRESS, r.result)
    }

    @Test
    fun ap1_askUser_action_putsTheQuestionOnMayasCard() {
        val p = Phone(home)
        var asked = 0
        p.on["ask"] = { asked++; if (asked == 1) "ANSWER: \u201c${UserAsk.TYPE}\u201d" else "ANSWER (typed by the user): \u201cAsha\u201d" }
        val r = run(p, "send a WhatsApp message saying hi", listOf("""{"action":"ask_user","question":"Who should get the message?"}"""))
        val asks = p.all("ask")
        assertEquals(2, asks.size)
        assertEquals(listOf(UserAsk.TYPE, UserAsk.SKIP), (0 until asks[0].getJSONArray("options").length()).map { asks[0].getJSONArray("options").getString(it) })
        assertTrue(asks[1].getString("question").contains("Type it in the chat box"))
        assertTrue(r.events.any { it.optString("text") == "You answered: Asha" })
        assertEquals("ask_user", LitePrompt.parse("""{"action":"ask_user","question":"Which address?"}""")!!.kind)
        assertEquals("ask_user", LitePrompt.parse("""{"action":"ask_question","question":"Which address?"}""")!!.kind)
        assertTrue(LitePrompt.systemCloud(cutTask).contains("ask_user"))
    }

    @Test
    fun ap1_userAsk_pureParts() {
        assertEquals(listOf(UserAsk.TYPE, UserAsk.SKIP), UserAsk.options(emptyList()))
        assertEquals(listOf("Asha", "Ravi"), UserAsk.options(listOf("Asha", "Ravi", "asha")))
        val t = UserAsk.taskWith(cutTask, "kris@example.com, and call him")
        assertEquals("kris@example.com", MailTask.address(t))
        // the user's answer is never read as a call ask
        assertFalse(app.maya.approvals.TaskIntent.asksCall(t))
        assertTrue(CallSafety.blocks(t))
    }

    // ------------------------------------------------------------------ 3. the picture goes once; no copy left waiting

    private val mailTask = PhoneTest21MailTest.TASK
    private val share = PhoneTest21MailTest.SHARE
    private val words = "test test test test 21 on the way"
    private val compose = """
## App window [com.google.android.gm] "Gmail" (active)
[0] TextView "To" @80,445
[1] EditText "kris@example.com" @430,445 {click edit}
[2] EditText "Test Maya" hint="Subject" @540,540 {click edit}
[3] EditText "$words" vid="body" @540,1000 {click edit}
[4] ImageButton desc="Send" vid="send" @930,150 {click}
""".trimIndent()
    private val inbox = "## App window [com.google.android.gm] \"Gmail\" (active)\n[0] ImageButton desc=\"Open navigation drawer\" @60,150 {click}\n[1] TextView \"Primary\" @200,300"
    private val drawer = "## App window [com.google.android.gm] \"Gmail\" (active)\n[0] TextView \"Inbox\" @200,300 {click}\n[1] TextView \"Drafts\" @200,500 {click}"
    private val drafts = "## App window [com.google.android.gm] \"Gmail\" (active)\n[0] TextView \"Draft\" @100,400\n[1] TextView \"Test Maya\" @300,400 {click}"
    private val sentBar = "## App window [com.google.android.gm] \"Gmail\" (active)\n[0] TextView \"Primary\" @200,300\n[1] TextView \"Sending…\" @300,2200"
    private val preview = """
## App window [com.whatsapp] "WhatsApp" (active)
[0] TextView "big friend" @200,100
[1] EditText "Add a caption…" (hint) @300,1400 {click edit focused}
[2] ImageButton desc="Send" @650,1400 {click}
""".trimIndent()
    private val chat = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n[1] EditText \"Message\" (hint) @300,1400 {click edit}"
    private val keepEditor = "## App window [com.google.android.keep] \"Keep Notes\" (active)\n[0] EditText \"Title\" (hint) @540,300 {click edit}\n[1] EditText \"Note\" (hint) @540,500 {click edit}"
    private val keepTitled = keepEditor.replace("[0] EditText \"Title\" (hint)", "[0] EditText \"test_mail-maya\" hint=\"Title\"")
    private val keepList = "## App window [com.google.android.keep] \"Keep Notes\" (active)\n[0] TextView \"test_mail-maya\" @300,500 {click}"

    private val c = """{"action":"compose_mail","to":"kris@example.com","subject":"Test Maya","text":"$words"}"""
    private val region = """{"action":"screenshot_region","items":["To","Subject"],"name":"test_mail-maya"}"""
    private val pic = """{"action":"send_screenshot","contact":"big friend","file":"test_mail-maya"}"""
    private val keep = """{"action":"keep_note","title":"test_mail-maya","file":"test_mail-maya"}"""
    private val send = """{"action":"send_mail"}"""

    /** [previewSticks]: WhatsApp's preview stays after Send; [lostMail]: after the WhatsApp step Gmail opens on its list. */
    private fun wire(p: Phone, previewSticks: Boolean = false, lostMail: Boolean = false, sendCloses: Boolean = true) {
        var mailLost = false
        p.on["compose_mail"] = { if (mailLost && lostMail) { p.screen = inbox; "Opened Gmail." } else { p.screen = compose; "Opened a new mail in Gmail." } }
        p.on["save_screenshot_region"] = { "Took a screenshot of part of the screen. file: Pictures/Maya/$share share name: $share" }
        p.on["share_image"] = { p.screen = preview; mailLost = true; "Opened WhatsApp with the screenshot." }
        p.on["keep_note_image"] = { p.screen = keepEditor; "Opened Google Keep with the picture. Not saved yet." }
        p.on["type_text"] = { a -> if (p.screen == keepEditor && a.optString("text") == "test_mail-maya") p.screen = keepTitled; "Typed." }
        p.on["press"] = { if (p.screen == keepTitled || p.screen == keepEditor) p.screen = keepList else if (p.screen == preview) p.screen = chat; "Pressed back." }
        p.on["open_app"] = { a -> if (a.optString("app").contains("Gmail", true)) p.screen = if (lostMail && mailLost) inbox else compose; "Opened." }
        p.on["tap"] = { a ->
            val id = a.optInt("element", -1)
            p.screen = when {
                p.screen == preview -> if (previewSticks) preview else chat
                p.screen == compose && id == 4 -> if (sendCloses) sentBar else compose
                p.screen == inbox && id == 0 -> drawer
                p.screen == drawer && id == 1 -> drafts
                p.screen == drafts && id == 1 -> compose
                else -> p.screen
            }
            "Tapped."
        }
    }

    private fun previewSendTaps(p: Phone) = p.calls.count { it.first == "tap" && it.second.optInt("element", -1) == 2 }

    @Test
    fun ag1_pictureSendScreenStays_sendTappedOnce_screenClosed_notSentAgain() {
        val p = Phone(home)
        wire(p, previewSticks = true)
        val r = run(p, mailTask, listOf(c, region, pic, pic, keep, send, """{"action":"done","answer":"Done."}"""))
        assertEquals(1, p.count("share_image"))
        assertEquals(1, previewSendTaps(p))
        assertTrue(p.all("press").any { it.optString("button") == "back" })
        assertEquals(StepLedger.State.UNSURE, r.agent.stepLedger.state(MailTask.K_WHATSAPP))
    }

    @Test
    fun ag1_screenshotToAContact_isOneStep_evenWithoutAFile() {
        val p = Phone(home)
        p.on["save_screenshot"] = { "Saved the screenshot. share name: Maya_shot_1.jpg" }
        p.on["share_image"] = { p.screen = preview; "Opened WhatsApp with the screenshot." }
        p.on["tap"] = { if (p.screen == preview) p.screen = chat; "Tapped." }
        val shot = """{"action":"send_screenshot","contact":"big friend","text":"look"}"""
        run(p, "take a screenshot and send it to big friend on WhatsApp", listOf(shot, shot, shot))
        assertEquals(1, p.count("share_image"))
        assertEquals(1, previewSendTaps(p))
    }

    @Test
    fun ag1_whatsAppShare_pureParts() {
        assertTrue(WhatsAppShare.sendScreen(LiteScreen.parse(preview)))
        assertFalse(WhatsAppShare.sendScreen(LiteScreen.parse(chat)))
        assertEquals(null, WhatsAppShare.sendOn(LiteScreen.parse(chat)))
        val discard = LiteScreen.parse("## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"Discard?\" @300,800\n[1] Button \"Discard\" @500,1000 {click}")
        assertEquals(1, WhatsAppShare.discardButton(discard)!!.id)
        val l = StepLedger()
        l.stopHere("k", "The picture", "WhatsApp's send screen was closed")
        assertTrue(l.settled("k") && l.givenUp("k"))
        assertTrue(l.refusal("k")!!.contains("isn't tried again"))
        l.ok("k", "The picture")
        assertTrue(l.done("k"))
    }

    // ------------------------------------------------------------------ 4. Gmail: the mail back from Drafts

    @Test
    fun ag1_mailScreenLost_isOpenedFromDrafts_andSent() {
        val p = Phone(home)
        wire(p, lostMail = true)
        val r = run(p, mailTask, listOf(c, region, pic, keep, send, """{"action":"done","answer":"Done."}"""))
        assertTrue(r.agent.mailWent)
        assertEquals(1, p.count("compose_mail")) // (never a second copy: Drafts had it)
        assertTrue(r.result, r.result.contains("\u2713 Sent the mail to kris@example.com from Gmail."))
    }

    @Test
    fun ag1_mailHelpers_draftsAndDrawer() {
        assertEquals(0, MailTask.drawerButton(LiteScreen.parse(inbox))!!.id)
        assertEquals(1, MailTask.draftsItem(LiteScreen.parse(drawer))!!.id)
        assertEquals(1, MailTask.draftRow(LiteScreen.parse(drafts), "Test Maya", words)!!.id)
        assertEquals(null, MailTask.draftRow(LiteScreen.parse(compose), "Test Maya", words))
    }

    // ------------------------------------------------------------------ 5. the summary from Maya's record

    @Test
    fun ag1_summary_fromTheLedger_notTheModelsGuess() {
        val p = Phone(home)
        wire(p)
        val r = run(p, mailTask, listOf(c, region, pic, keep, send,
            """{"action":"done","answer":"The mail might not have gone and the picture wasn't sent. The subject was Test Maya."}"""))
        val res = r.result
        assertTrue(r.agent.mailWent)
        assertTrue(res, res.contains("\u2713 Sent the mail to kris@example.com from Gmail."))
        assertTrue(res, res.contains("\u2713 Sent the screenshot to big friend on WhatsApp."))
        assertFalse(res, res.contains("might not"))
        assertFalse(res, res.contains("wasn't sent"))
    }

    @Test
    fun ag1_sendingNotice_countsAsSent_evenWithAnotherMailInFront() {
        val p = Phone(home)
        wire(p, sendCloses = false)
        val first = p.on["tap"]!!
        p.on["tap"] = { a ->
            if (p.screen == compose && a.optInt("element", -1) == 4) {
                p.screen = compose.replace("[4] ImageButton desc=\"Send\" vid=\"send\" @930,150 {click}",
                    "[4] ImageButton desc=\"Send\" vid=\"send\" @930,150 {click}\n[5] TextView \"Sending…\" @300,2200")
                "Tapped."
            } else first(a)
        }
        val r = run(p, mailTask, listOf(c, region, pic, keep, send, """{"action":"done","answer":"Done."}"""))
        assertTrue(r.agent.mailWent)
    }

    @Test
    fun ag1_extras_keepOnlyWordsThatSayNothingAboutAStep() {
        assertEquals("The subject was Test Maya.", StepLedger.extras("The mail might not have gone. The subject was Test Maya."))
        assertEquals("", StepLedger.extras("Sent the picture to big friend. Done."))
    }
}
