package app.maya.lite

import app.maya.approvals.Commit
import app.maya.approvals.CommitGuard
import app.maya.approvals.CommitKind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-1, AP-1, phone test 21: "Open the Gmail app and write a mail to <address> with subject Test Maya and the text: …
 * Before sending, take a screenshot of only the To address and subject line, send that picture to big friend on
 * WhatsApp, and save it in Google Keep as a note titled test_mail-maya. Then send the mail."
 */
class PhoneTest21MailTest {
    companion object {
        const val TASK = "Open the Gmail app and write a mail to kris@example.com with subject Test Maya and the text: " +
            "test test test test 21 on the way. Before sending, take a screenshot of only the To address and subject " +
            "line, send that picture to big friend on WhatsApp, and save it in Google Keep as a note titled " +
            "test_mail-maya. Then send the mail."
        const val SHARE = "Maya_test_mail-maya_20261222_203000.jpg"
    }

    // ------------------------------------------------------------------ the crop

    private fun item(t: String?, l: Int, top: Int, r: Int, b: Int) = ShotMask.Item(t, l, top, r, b)

    /** Gmail's new-mail screen as Tools reads it (each item's words and bounds), 1080 x 2340. */
    private val gmail = listOf(
        item(null, 0, 0, 1080, 2340), // (a whole-screen container: never an anchor)
        item("From", 40, 300, 160, 380),
        item("me@example.com", 200, 300, 900, 380),
        item("To", 40, 420, 120, 470),
        item("kris@example.com", 160, 410, 700, 480),
        item("Subject", 40, 500, 1040, 580), // (the box's hint)
        item("Test Maya", 40, 500, 1040, 580),
        item("test test test test 21 on the way", 40, 600, 1040, 1500),
        item("Send", 880, 100, 980, 200),
    )

    @Test
    fun ag1_regionShot_toAndSubject_unionOfTheirRows_withMargin() {
        val r = RegionShot.region(gmail, listOf("To", "Subject"), emptyList(), 1080, 2340)!!
        // the To label grew to its row (the address chip beside it); From above and the words below are left out
        assertEquals(RegionShot.Box(40 - 16, 410 - 16, 1040 + 16, 580 + 16), r)
    }

    @Test
    fun ag1_regionShot_byPoint_smallestItemThenItsRow() {
        val r = RegionShot.region(gmail, emptyList(), listOf(intArrayOf(400, 445)), 1080, 2340, margin = 0)!!
        assertEquals(RegionShot.Box(40, 410, 700, 480), r)
    }

    @Test
    fun ag1_regionShot_clippedToThePicture_andNothingFound() {
        val edge = listOf(item("Hi", 0, 0, 50, 50))
        assertEquals(RegionShot.Box(0, 0, 66, 66), RegionShot.region(edge, listOf("Hi"), emptyList(), 1080, 2340))
        assertNull(RegionShot.region(gmail, listOf("Nothing like this"), emptyList(), 1080, 2340))
        assertNull(RegionShot.crop(emptyList(), 1080, 2340))
        // (a two-letter label matches only whole words: "To" never takes "Today")
        assertNull(RegionShot.region(listOf(item("Today", 10, 10, 200, 60)), listOf("To"), emptyList(), 1080, 2340))
    }

    @Test
    fun ag1_regionShot_namesAndTheTask() {
        assertEquals("Maya_test_mail-maya_20261222_203000.jpg", RegionShot.fileName("test_mail-maya", "20261222_203000"))
        assertEquals("Maya_part_1.jpg", RegionShot.fileName("  ", "1"))
        assertEquals("my_picture", RegionShot.clean("my picture/../"))
        assertTrue(RegionShot.wanted(TASK))
        assertFalse(RegionShot.wanted("Take a screenshot and send it to big friend"))
        assertEquals(listOf("To", "Subject"), RegionShot.mailItems(TASK))
    }

    @Test
    fun ap1_mask_keepsWhatTheUserTyped_onlyThat() {
        assertTrue(ShotMask.typedByUser("kris@example.com", TASK))
        val phone = listOf(item("98765 43210", 0, 0, 300, 50))
        assertEquals(1, ShotMask.boxes(phone, 1f, 1080, 2340, true).size)
        assertEquals(0, ShotMask.boxes(phone, 1f, 1080, 2340, true, "send it to 98765 43210 please").size)
        assertEquals(1, ShotMask.boxes(phone, 1f, 1080, 2340, true, TASK).size)
        // a key stays hidden even when it is in the message
        val key = "sk-or-v1-0123456789abcdef0123456789abcdef"
        assertFalse(ShotMask.typedByUser(key, "my key is $key"))
    }

    // ------------------------------------------------------------------ the mail task, read

    @Test
    fun ag1_mailTask_readsTheSentence() {
        assertTrue(MailTask.applies(TASK))
        assertFalse(MailTask.applies("Send an SMS to big friend: on my way"))
        assertEquals("kris@example.com", MailTask.address(TASK))
        assertEquals("Test Maya", MailTask.subject(TASK))
        assertEquals("test test test test 21 on the way", MailTask.body(TASK))
        assertEquals(listOf(MailTask.REGION, MailTask.WHATSAPP, MailTask.KEEP_NOTE), MailTask.before(TASK))
        assertEquals("big friend", MailTask.whatsAppContact(TASK))
        assertEquals("test_mail-maya", MailTask.keepTitle(TASK))
        assertEquals(listOf(MailTask.KEEP_NOTE), MailTask.pending(TASK, setOf(MailTask.REGION, MailTask.WHATSAPP)))
        // the earlier wording of the same test
        val old = "open gmail app and send mail to kris@example.com with subject as Test Maya, and content test test " +
            "test test 21 on the way. before sending the mail take a screen shot of only the mail address and subject line " +
            "and send it through whatsapp to bigfriend and save it keep with test_mail-maya"
        assertEquals("Test Maya", MailTask.subject(old))
        assertEquals(listOf(MailTask.REGION, MailTask.WHATSAPP, MailTask.KEEP_NOTE), MailTask.before(old))
        assertEquals("test_mail-maya", MailTask.keepTitle(old))
        assertFalse(SmsTask.applies(TASK))
        assertFalse(NoteTask.applies(TASK))
    }

    @Test
    fun ap1_mailTask_onlyTheTypedAddress_andItsLink() {
        assertTrue(MailTask.recipientTyped(TASK, "Kris@Example.com"))
        assertFalse(MailTask.recipientTyped(TASK, "someone@else.com"))
        assertFalse(MailTask.recipientTyped(TASK, "Kris"))
        assertEquals("mailto:kris@example.com?subject=Test%20Maya&body=a%20%26%20b", MailTask.mailUri("kris@example.com", "Test Maya", "a & b"))
        assertEquals("mailto:a@b.co", MailTask.mailUri("a@b.co", "", null))
    }

    @Test
    fun ap1_gmailSend_detected_andTheCardSaysTheAddressWasTyped() {
        assertTrue(MailTask.isGmailSend("com.google.android.gm", "", "Send", false))
        assertTrue(MailTask.isGmailSend("com.google.android.gm", "Send", null, false))
        assertFalse(MailTask.isGmailSend("com.whatsapp", "", "Send", false))
        assertFalse(MailTask.isGmailSend("com.google.android.gm", "Send", null, true))
        assertFalse(MailTask.isGmailSend("com.google.android.gm", "", "Send feedback", false))
        assertEquals(CommitGuard.AppKind.EMAIL, CommitGuard.appKind("com.google.android.gm"))
        val c = Commit(CommitKind.EMAIL, "com.google.android.gm", "kris@example.com", "test", "Send")
        assertTrue(CommitGuard.namedByUser(c, TASK))
        assertFalse(CommitGuard.namedByUser(c.copy(recipient = "x@y.com"), TASK))
        assertFalse(CommitGuard.namedByUser(c.copy(kind = CommitKind.SEND_TEXT), TASK))
        assertEquals("Send an email in Gmail to kris@example.com (tap “Send”)" + CommitGuard.TYPED_NOTE + "\n“test”",
            CommitGuard.withNamed(c.summary("Gmail")))
        assertTrue(c.sends)
    }

    @Test
    fun ag1_plan_ordersThisSentence_sendLast() {
        val steps = MailTask.steps(TASK)
        assertEquals(5, steps.size)
        assertTrue(steps[0], steps[0].startsWith("compose_mail") && steps[0].contains("kris@example.com"))
        assertTrue(steps[1], steps[1].startsWith("screenshot_region") && steps[1].contains("To and Subject"))
        assertTrue(steps[2], steps[2].startsWith("send_screenshot") && steps[2].contains("big friend"))
        assertTrue(steps[3], steps[3].startsWith("keep_note") && steps[3].contains("test_mail-maya"))
        assertTrue(steps[4], steps[4].startsWith("send_mail"))
        // the planner put Send first: Maya's order is the task's
        val p = Planner.parse("""{"job":"email","entities":{"app":"Gmail"},"gaps":[],"plan":{"steps":["send the mail","take screenshot","whatsapp it","keep note"],"done":"mail sent"}}""")!!
        val o = Planner.ordered(p, TASK)
        assertEquals(Planner.Job.MESSAGING, o.job)
        assertEquals(steps, o.steps)
        assertEquals("mail sent", o.done)
        // other tasks keep the planner's own plan
        assertEquals(p, Planner.ordered(p, "Open the calculator and work out 17 x 23"))
        assertTrue(Planner.SYSTEM.contains("screenshot_region") && Planner.SYSTEM.contains("send_mail"))
    }

    @Test
    fun ag1_prompt_parsesTheNewSteps_andShowsThem() {
        val r = LitePrompt.parse("""{"action":"screenshot_region","items":["To","Subject", 7],"name":"test_mail-maya"}""")!!
        assertEquals("screenshot_region", r.kind)
        assertEquals("To", r.args.getJSONArray("items").getString(0))
        assertEquals(7, r.args.getJSONArray("ids").getInt(0))
        assertEquals("test_mail-maya", r.args.getString("name"))
        val m = LitePrompt.parse("""{"action":"write_email","to":"kris@example.com","subject":"Test Maya","body":"hi"}""")!!
        assertEquals("compose_mail", m.kind)
        assertEquals("hi", m.args.getString("text"))
        assertEquals("send_mail", LitePrompt.parse("""{"action":"send_email"}""")!!.kind)
        val k = LitePrompt.parse("""{"action":"keep_note","title":"test_mail-maya","file":"test_mail-maya"}""")!!
        assertEquals("test_mail-maya", k.args.getString("file"))
        val w = LitePrompt.parse("""{"action":"send_screenshot","contact":"big friend","file":"test_mail-maya"}""")!!
        assertEquals("test_mail-maya", w.args.getString("file"))
        assertEquals("big friend", w.args.getString("contact"))
        val sys = LitePrompt.systemCloud(TASK)
        for (a in listOf("\"screenshot_region\"", "\"compose_mail\"", "\"send_mail\"", "\"keep_note\"", "\"file\"")) assertTrue(a, sys.contains(a))
        assertFalse(LitePrompt.systemCloud("Open the calculator").contains("compose_mail"))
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
        fun names() = calls.map { it.first }.filter { it != "read_screen" && it != "wait" }
        fun first(n: String) = calls.first { it.first == n }.second
    }

    private class Fake : LitePhone {
        val cards = mutableListOf<Pair<CommsKind, String?>>()
        override fun contacts(name: String) = listOf("big friend" to "98765 43210").filter { it.first.contains(name, true) }
        override fun international(number: String): String? = "+91" + number.filter { it.isDigit() }.takeLast(10)
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?): Direct {
            cards += kind to text
            return Direct(Direct.Status.DONE)
        }
    }

    private val home = """
## App window [com.android.launcher] "Home" (active)
[0] TextView "Gmail" @100,100 {click}
""".trimIndent()

    private val compose = """
## App window [com.google.android.gm] "Gmail" (active)
[0] TextView "From" @100,340
[1] TextView "To" @80,445
[2] EditText "kris@example.com" @430,445 {click edit}
[3] EditText "Test Maya" hint="Subject" @540,540 {click edit}
[4] EditText "test test test test 21 on the way" @540,1000 {click edit}
[5] ImageButton desc="Send" @930,150 {click}
""".trimIndent()

    private val inbox = """
## App window [com.google.android.gm] "Gmail" (active)
[0] TextView "Primary" @200,300
[1] TextView "Sent" @200,400
""".trimIndent()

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
[2] ImageButton desc="Voice message" @650,1400 {click}
""".trimIndent()

    private val keepEditor = """
## App window [com.google.android.keep] "Keep Notes" (active)
[0] EditText "Title" (hint) @540,300 {click edit}
[1] EditText "Note" (hint) @540,500 {click edit}
""".trimIndent()

    private val keepTitled = """
## App window [com.google.android.keep] "Keep Notes" (active)
[0] EditText "test_mail-maya" hint="Title" @540,300 {click edit}
[1] EditText "Note" (hint) @540,500 {click edit}
""".trimIndent()

    private val keepList = """
## App window [com.google.android.keep] "Keep Notes" (active)
[0] TextView "test_mail-maya" @300,500 {click}
[1] TextView "Shopping list" @300,800 {click}
""".trimIndent()

    private fun wire(p: Phone) {
        p.on["compose_mail"] = { p.screen = compose; "Opened a new mail in Gmail to kris@example.com with the subject and the words filled in. Nothing is sent yet." }
        p.on["save_screenshot_region"] = { "Took a screenshot of part of the screen (1032 x 202 pixels). Saved in the phone's Pictures/Maya. file: Pictures/Maya/$SHARE share name: $SHARE" }
        p.on["save_screenshot"] = { "Took a screenshot. share name: Maya_20261222_203100.jpg" }
        p.on["share_image"] = { p.screen = preview; "Opened WhatsApp with the screenshot." }
        p.on["keep_note_image"] = { p.screen = keepEditor; "Opened Google Keep with the picture. Not saved yet." }
        p.on["type_text"] = { a -> if (p.screen == keepEditor && a.optString("text") == "test_mail-maya") p.screen = keepTitled; "Typed." }
        p.on["press"] = { if (p.screen == keepTitled || p.screen == keepEditor) p.screen = keepList; "Pressed back." }
        p.on["open_app"] = { a ->
            val app = a.optString("app")
            p.screen = if (app.contains("Gmail", true)) compose else if (app.contains("Keep", true)) keepList else p.screen
            "Opened $app."
        }
        p.on["tap"] = { a ->
            p.screen = when {
                p.screen == preview -> chat
                p.screen == compose && a.optInt("element", -1) == 5 -> inbox
                else -> p.screen
            }
            "Tapped."
        }
    }

    private class Run(val agent: LiteAgent, val events: MutableList<JSONObject>) {
        val result: String get() = events.last { it.getString("type") == "result" }.getString("result")
    }

    private fun run(p: Phone, lp: LitePhone, answers: List<String>, plan: String? = null): Run {
        val q = ArrayDeque(answers)
        val events = mutableListOf<JSONObject>()
        val a = LiteAgent("s21", { q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }, p::tool,
            { events += it }, { false }, phone = lp, cloud = true,
            planner = plan?.let { pl -> { _: List<Pair<String, String>> -> pl } }, plannerName = "test/planner")
        a.run(TASK, "")
        return Run(a, events)
    }

    @Test
    fun ag1_wholeTask_inTheTasksOrder_sendLast_pictureReused() {
        val p = Phone(home)
        wire(p)
        val lp = Fake()
        val r = run(p, lp, listOf(
            """{"action":"compose_mail","to":"kris@example.com","subject":"Test Maya","text":"test test test test 21 on the way"}""",
            """{"action":"send_mail"}""", // too early: refused, nothing tapped
            """{"action":"screenshot_region","items":["To","Subject"],"name":"test_mail-maya"}""",
            """{"action":"send_screenshot","contact":"big friend","file":"test_mail-maya"}""",
            """{"action":"keep_note","title":"test_mail-maya","file":"test_mail-maya"}""",
            """{"action":"send_mail"}""",
            """{"action":"done","answer":"Done."}""",
        ), plan = """{"job":"messaging","gaps":[],"plan":{"steps":["send mail","screenshot"],"done":"mail sent"}}""")
        // the plan is the task's order
        assertEquals(MailTask.steps(TASK), r.agent.currentPlan!!.steps)
        val names = p.names()
        // the picture of only To and Subject: labels and their centres, the user's words kept readable
        val region = p.first("save_screenshot_region")
        assertEquals("To", region.getJSONArray("labels").getString(0))
        assertEquals("Subject", region.getJSONArray("labels").getString(1))
        assertEquals(2, region.getJSONArray("points").length())
        assertEquals(80, region.getJSONArray("points").getJSONObject(0).getInt("x"))
        assertEquals("test_mail-maya", region.getString("name"))
        assertEquals(TASK, region.getString("keep"))
        // the saved picture went on WhatsApp (no new screenshot), by the number, after Maya's card
        assertFalse(names.contains("save_screenshot"))
        assertEquals(SHARE, p.first("share_image").getString("name"))
        assertEquals("919876543210@s.whatsapp.net", p.first("share_image").getString("jid"))
        assertEquals(CommsKind.WHATSAPP, lp.cards.single().first)
        assertTrue(lp.cards.single().second!!.contains("test_mail-maya"))
        // the Keep note: the same picture, its title typed, saved with Back, found in Keep's list
        assertEquals(SHARE, p.first("keep_note_image").getString("name"))
        assertEquals("test_mail-maya", p.first("keep_note_image").getString("title"))
        // Gmail's Send (item 5) was tapped once, and only after everything else
        val gmailTaps = p.calls.withIndex().filter { it.value.first == "tap" && it.value.second.optInt("element", -1) == 5 }
        assertEquals(1, gmailTaps.size)
        val keepAt = p.calls.indexOfFirst { it.first == "keep_note_image" }
        val shareAt = p.calls.indexOfFirst { it.first == "share_image" }
        val regionAt = p.calls.indexOfFirst { it.first == "save_screenshot_region" }
        val composeAt = p.calls.indexOfFirst { it.first == "compose_mail" }
        assertTrue(composeAt < regionAt && regionAt < shareAt && shareAt < keepAt && keepAt < gmailTaps[0].index)
        assertTrue(r.agent.mailWent)
        assertTrue(r.result, r.result.contains("Sent the mail to kris@example.com from Gmail."))
        assertTrue(r.result, r.result.contains("Saved the Keep note \"test_mail-maya\"."))
        assertTrue(r.result, r.result.contains("Sent the screenshot to big friend"))
    }

    @Test
    fun ap1_gmailSendTappedByTheModel_beforeTheSteps_isRefused() {
        val p = Phone(home)
        wire(p)
        run(p, Fake(), listOf(
            """{"action":"compose_mail","to":"kris@example.com","subject":"Test Maya","text":"hi"}""",
            """{"action":"tap_text","text":"Send"}""",
            """{"action":"tap","id":5}""",
            """{"action":"done","answer":"I couldn't send it."}""",
        ))
        assertFalse(p.calls.any { it.first == "tap" })
    }

    @Test
    fun ap1_composeMail_toAnAddressTheUserDidntType_isRefused() {
        val p = Phone(home)
        wire(p)
        run(p, Fake(), listOf(
            """{"action":"compose_mail","to":"someone@else.com","subject":"Test Maya","text":"hi"}""",
            """{"action":"done","answer":"I couldn't do it."}""",
        ))
        assertFalse(p.names().contains("compose_mail"))
    }

    @Test
    fun ag1_sendScreenshot_unknownFile_isRefused_noNewCapture() {
        val p = Phone(home)
        wire(p)
        run(p, Fake(), listOf(
            """{"action":"send_screenshot","contact":"big friend","file":"never_saved"}""",
            """{"action":"done","answer":"I couldn't send it."}""",
        ))
        assertFalse(p.names().contains("save_screenshot"))
        assertFalse(p.names().contains("share_image"))
        assertNotNull(p)
    }
}
