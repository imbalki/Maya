package app.maya.lite

import app.maya.approvals.ApprovalPolicy
import app.maya.approvals.ActionKind
import app.maya.approvals.CallSafety
import app.maya.approvals.Choice
import app.maya.approvals.CommitGuard
import app.maya.approvals.CommitKind
import app.maya.approvals.ContactRule
import app.maya.approvals.MemoryRuleStore
import app.maya.approvals.TaskIntent
import app.maya.approvals.UiNode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-1, AP-1, AP-6, phone test 24 (Narzo 20):
 * 1. "Create a Google Keep note titled Maya test 24 …": every tap in Keep was refused as a call ("this task doesn't ask
 *    for a call … never tap Call"): Keep's "+" button has the id speed_dial_create_close_button, and "dial" in it was
 *    read as a Dial button.
 * 2. The Gmail task: after the Keep note the mail was written a second time (the send card named the address twice),
 *    3 unsent drafts were left, and after the mail went Maya asked "Did it work?".
 * 3. Vague Always rules were dropped only when a rule was first checked, not when Maya starts.
 */
class PhoneTest24Test {
    private val keepTask = "Create a Google Keep note titled Maya test 24 with the text checklist test"
    private val keep = "com.google.android.keep"

    // ------------------------------------------------------------------ 1. the call check, precise

    @Test
    fun ap1_keepsPlusButton_isNotACallButton() {
        // (this is the tap that was refused on the phone)
        val fab = UiNode(id = "$keep:id/speed_dial_create_close_button", desc = "New text note", clickable = true)
        assertFalse(TaskIntent.callLike(fab))
        assertNull(TaskIntent.tapRefusal(keepTask, listOf(fab)))
        assertNull(TaskIntent.tapRefusal(keepTask, keep, listOf(fab)))
    }

    @Test
    fun ap1_keepsScreens_noTapIsRefusedAsACall() {
        val ids = listOf("speed_dial_create_close_button", "speed_dial_new_note_button", "new_note_button", "editable_title",
            "edit_note_text", "browse_note_interior_content", "fab_speed_dial", "speed_dial_list_button", "menu_reminder", "open_search_bar")
        val labels = listOf("New text note", "Take a note…", "Create a note", "New list", "Title", "Note", "Search your notes",
            "Open navigation drawer", "Navigate up", "Pin", "Reminder", "Speed dial", "Done", "Save", "Keep Notes")
        for (i in ids) assertNull(i, TaskIntent.tapRefusal(keepTask, keep, listOf(UiNode(id = "$keep:id/$i", clickable = true))))
        for (i in ids) assertFalse(i, TaskIntent.callLike(UiNode(id = "$keep:id/$i", clickable = true)))
        for (l in labels) assertNull(l, TaskIntent.tapRefusal(keepTask, keep, listOf(UiNode(text = l, clickable = true))))
        for (l in labels) assertNull(l, CallSafety.tapRefusal(keepTask, keep, listOf(l)))
        // a note titled like a call is Keep's own text, never a call button
        assertNull(TaskIntent.tapRefusal(keepTask, keep, listOf(UiNode(text = "Call Mom", clickable = true))))
        assertTrue(TaskIntent.noCallApp(keep))
        // Keep is no Phone app, by its package or its names
        assertFalse(CallSafety.phoneApp(keep))
        for (n in listOf("Keep", "Keep Notes", "Google Keep", keep)) assertNull(n, CallSafety.openRefusal(keepTask, n))
    }

    @Test
    fun ap1_whatsAppGmailMessages_ordinaryButtons_areNotCalls() {
        val text = "Send big friend hi on WhatsApp"
        val mail = PhoneTest21MailTest.TASK
        val wa = "com.whatsapp"
        val gm = MailTask.GMAIL
        val msg = "com.google.android.apps.messaging"
        val nodes = listOf(
            wa to UiNode(id = "$wa:id/entry", text = "Message", editable = true),
            wa to UiNode(id = "$wa:id/send", desc = "Send", clickable = true),
            wa to UiNode(id = "$wa:id/input_attach_button", desc = "Attach", clickable = true),
            wa to UiNode(id = "$wa:id/conversation_contact_name", text = "big friend", clickable = true),
            wa to UiNode(id = "$wa:id/fab", desc = "New chat", clickable = true),
            gm to UiNode(id = "$gm:id/compose_button", desc = "Compose", clickable = true),
            gm to UiNode(id = "$gm:id/send", desc = "Send", clickable = true),
            gm to UiNode(id = "$gm:id/to", text = "kris@example.com"),
            gm to UiNode(id = "$gm:id/subject", text = "Test Maya", editable = true),
            gm to UiNode(desc = "More options", clickable = true),
            gm to UiNode(desc = "Attach file", clickable = true),
            msg to UiNode(id = "$msg:id/compose_message_text", text = "Text message", editable = true),
            msg to UiNode(id = "$msg:id/send_message_button_icon", desc = "Send SMS", clickable = true),
            msg to UiNode(id = "$msg:id/start_chat_fab", text = "Start chat", clickable = true),
        )
        for ((pkg, n) in nodes) {
            assertFalse(n.toString(), TaskIntent.callLike(n))
            for (t in listOf(text, mail, keepTask)) assertNull("$t / $n", TaskIntent.tapRefusal(t, pkg, listOf(n)))
            assertFalse(pkg, CallSafety.phoneApp(pkg))
        }
    }

    @Test
    fun ap1_realCallButtons_stillRefused() {
        val text = "Send big friend hi on WhatsApp"
        val calls = listOf(
            "com.whatsapp" to UiNode(id = "com.whatsapp:id/menuitem_voice_call", desc = "Voice call", clickable = true),
            "com.whatsapp" to UiNode(desc = "Video call", clickable = true),
            "com.google.android.apps.messaging" to UiNode(desc = "Call", clickable = true),
            "com.google.android.dialer" to UiNode(id = "com.google.android.dialer:id/dial_button", clickable = true),
            "com.android.contacts" to UiNode(id = "com.android.contacts:id/call_button", clickable = true),
        )
        for ((pkg, n) in calls) {
            assertTrue(n.toString(), TaskIntent.callLike(n))
            assertEquals(n.toString(), TaskIntent.REFUSE_CALL, TaskIntent.tapRefusal(text, pkg, listOf(n)))
        }
        // and the Phone apps stay closed in a task that isn't a call
        assertEquals(CallSafety.NO_PHONE_APP, CallSafety.refusal(keepTask, "com.android.dialer"))
        assertEquals(CallSafety.NO_PHONE_APP, CallSafety.refusal(keepTask, "com.google.android.contacts"))
    }

    // the whole Keep run: the model's taps in Keep go ahead
    private class Phone(var screen: String) {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        var onRead: (() -> Unit)? = null
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") {
                onRead?.invoke()
                return screen
            }
            return on[n]?.invoke(a) ?: "ok"
        }
        fun count(n: String) = calls.count { it.first == n }
        fun taps(id: Int) = calls.count { it.first == "tap" && it.second.optInt("element", -1) == id }
    }

    private class Fake : LitePhone {
        override fun contacts(name: String) = listOf("big friend" to "98765 43210").filter { it.first.contains(name, true) }
        override fun international(number: String): String? = "+91" + number.filter { it.isDigit() }.takeLast(10)
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?) = Direct(Direct.Status.DONE)
    }

    private class Run(val agent: LiteAgent, val events: MutableList<JSONObject>) {
        val result: String get() = events.last { it.getString("type") == "result" }.getString("result")
        fun steps(): List<String> = events.filter { it.optString("type") == "maya_step" }.map { it.optString("text") }
    }

    /** A fixed time: 23:40 today on the phone's clock. */
    private val t0: Long = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, 23); set(java.util.Calendar.MINUTE, 40); set(java.util.Calendar.SECOND, 5)
    }.timeInMillis

    private fun run(p: Phone, task: String, answers: List<String>): Run {
        val q = ArrayDeque(answers)
        val events = mutableListOf<JSONObject>()
        var t = t0
        val a = LiteAgent("s24", { q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }, p::tool,
            { events += it }, { false }, phone = Fake(), cloud = true, sleep = {}, now = { t += 10; t })
        a.run(task, "")
        return Run(a, events)
    }

    @Test
    fun ap1_keepRun_theModelsTapsInKeep_goAhead() {
        val list = """
## App window [com.google.android.keep] "Keep Notes" (active)
[0] ImageButton desc="New text note" vid="speed_dial_create_close_button" @950,2000 {click}
[1] TextView "Call Mom" @300,500 {click}
""".trimIndent()
        val p = Phone(list)
        val r = run(p, keepTask, listOf("""{"action":"tap","id":0}""", """{"action":"tap","id":1}""", """{"action":"done","answer":"Done."}"""))
        assertEquals(1, p.taps(0))
        assertEquals(1, p.taps(1))
        for (e in r.events) assertFalse(e.toString(), e.toString().contains("doesn't ask for a call"))
    }

    // ------------------------------------------------------------------ 2. one mail, its address once, proof of Send

    @Test
    fun ag1_sendCard_namesTheAddressOnce() {
        val g = MailTask.GMAIL
        val screen = listOf(
            UiNode(id = "$g:id/to", text = "kris@example.com, "),
            UiNode(id = "$g:id/recipient_chip", desc = "kris@example.com"),
            UiNode(id = "$g:id/peoplekit_chip", desc = "Kris <Kris@Example.com>"),
            UiNode(id = "$g:id/subject", text = "Test Maya", editable = true),
            UiNode(id = "$g:id/send", desc = "Send", clickable = true),
        )
        val c = CommitGuard.classify(g, listOf(screen.last()), screen)!!
        assertEquals(CommitKind.EMAIL, c.kind)
        assertEquals("kris@example.com", c.recipient)
        // two people stay two
        val two = screen + UiNode(id = "$g:id/to", text = "asha@example.com")
        assertEquals("kris@example.com, asha@example.com", CommitGuard.recipient(CommitKind.EMAIL, two))
        assertEquals(listOf("kris@example.com", "asha@example.com"),
            MailTask.recipients(listOf("kris@example.com, ", "KRIS@example.com", "asha@example.com.")))
    }

    @Test
    fun ag1_sentProof_pureParts() {
        for (w in listOf("Sending…", "Sending...", "Sending 1 message", "Sent", "Sent.", "Message sent", "Sent. Undo", "Sending"))
            assertTrue(w, MailTask.sentNotice(LiteScreen.parse(inbox + "\n[9] TextView \"$w\" @300,2200")))
        assertTrue(MailTask.sentNotice(LiteScreen.parse(inbox + "\n[9] View desc=\"Sent\" @300,2200")))
        assertFalse(MailTask.sentNotice(LiteScreen.parse(inbox + "\n[9] TextView \"Sent from my phone\" @300,2200")))
        assertTrue(MailTask.ourMailOpen(LiteScreen.parse(compose), "Test Maya"))
        assertFalse(MailTask.ourMailOpen(LiteScreen.parse(otherCompose), "Test Maya"))
        assertFalse(MailTask.ourMailOpen(LiteScreen.parse(inbox), "Test Maya"))
        assertEquals(1, MailTask.sentItem(LiteScreen.parse(drawer))!!.id)
        // a list row's time, and whether it is from this run (it began at 23:40)
        assertEquals(23 * 60 + 41, MailTask.rowMinute("11:41 PM", 23 * 60 + 45))
        assertEquals(23 * 60 + 41, MailTask.rowMinute("23:41", 0))
        assertEquals(30, MailTask.rowMinute("12:30 am", 60))
        assertEquals(23 * 60 + 43, MailTask.rowMinute("2 min", 23 * 60 + 45))
        assertEquals(23 * 60 + 45, MailTask.rowMinute("now", 23 * 60 + 45))
        assertNull(MailTask.rowMinute("Dec 21", 0))
        assertTrue(MailTask.inRun(23 * 60 + 41, 23 * 60 + 40, 23 * 60 + 45))
        assertFalse(MailTask.inRun(23 * 60 + 39, 23 * 60 + 40, 23 * 60 + 45))
        assertTrue(MailTask.inRun(5, 23 * 60 + 58, 10)) // (over midnight)
        assertFalse(MailTask.inRun(null, 0, 10))
    }

    private val words = "test test test test 21 on the way"
    private val compose = """
## App window [com.google.android.gm] "Gmail" (active)
[0] TextView "To" @80,445
[1] EditText "kris@example.com" vid="to" @430,445 {click edit}
[2] EditText "Test Maya" hint="Subject" vid="subject" @540,540 {click edit}
[3] EditText "$words" vid="body" @540,1000 {click edit}
[4] ImageButton desc="Send" vid="send" @930,150 {click}
[5] ImageButton desc="More options" @1010,150 {click}
""".trimIndent()
    private val otherCompose = compose.replace("\"Test Maya\" hint=\"Subject\"", "\"Lunch plans\" hint=\"Subject\"")
    private val inbox = "## App window [com.google.android.gm] \"Gmail\" (active)\n[0] ImageButton desc=\"Open navigation drawer\" @60,150 {click}\n[1] TextView \"Primary\" @200,300"
    private val drawer = "## App window [com.google.android.gm] \"Gmail\" (active)\n[0] TextView \"Drafts\" @200,500 {click}\n[1] TextView \"Sent\" @200,600 {click}"
    private fun listOf2(rows: String) = "## App window [com.google.android.gm] \"Gmail\" (active)\n[0] ImageButton desc=\"Open navigation drawer\" @60,150 {click}\n$rows"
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
    private val keepStep = """{"action":"keep_note","title":"test_mail-maya","file":"test_mail-maya"}"""
    private val send = """{"action":"send_mail"}"""
    private val done = """{"action":"done","answer":"Done."}"""

    /** Gmail's list rows: "Draft" / the subject / a time ("now" is this run's, the run began at 23:40). */
    private fun rows(vararg times: String) = listOf2(times.mapIndexed { i, t ->
        val y = 400 + i * 150
        "[${10 + i * 3}] TextView \"Draft\" @100,$y\n[${11 + i * 3}] TextView \"Test Maya\" @300,$y {click}\n[${12 + i * 3}] TextView \"$t\" @950,$y"
    }.joinToString("\n"))

    /**
     * The Gmail task on a pretend phone. [afterKeep]: what Gmail shows when Maya comes back after the Keep note (the
     * inbox: the mail waits in Drafts); [afterSend]: the screen after Gmail's Send.
     */
    private fun wire(p: Phone, afterSend: () -> String, draftsList: String = rows("now"), sentList: String = listOf2(""),
                     draftsAfterDiscard: String = listOf2("")) {
        var lost = false
        var draftsNow = draftsList
        p.on["compose_mail"] = { p.screen = compose; "Opened a new mail in Gmail." }
        p.on["save_screenshot_region"] = { "Took a screenshot of part of the screen. file: Pictures/Maya/${PhoneTest21MailTest.SHARE} share name: ${PhoneTest21MailTest.SHARE}" }
        p.on["share_image"] = { p.screen = preview; "Opened WhatsApp with the screenshot." }
        p.on["keep_note_image"] = { p.screen = keepEditor; lost = true; "Opened Google Keep with the picture. Not saved yet." }
        p.on["type_text"] = { a -> if (p.screen == keepEditor && a.optString("text") == "test_mail-maya") p.screen = keepTitled; "Typed." }
        p.on["press"] = { if (p.screen == keepTitled || p.screen == keepEditor) p.screen = keepList else if (p.screen == preview) p.screen = chat
            else if (p.screen == compose) p.screen = inbox; "Pressed back." }
        p.on["open_app"] = { a -> if (a.optString("app").contains("Gmail", true)) p.screen = if (lost) inbox else compose; "Opened." }
        p.on["tap"] = { a ->
            val id = a.optInt("element", -1)
            val s = p.screen
            p.screen = when {
                s == preview -> chat
                s == compose && id == 4 -> afterSend()
                s == compose && id == 5 -> "## App window [com.google.android.gm] \"Gmail\" (active)\n[0] TextView \"Discard\" @800,300 {click}"
                s.contains("\"Discard\"") && id == 0 -> { draftsNow = draftsAfterDiscard; draftsNow }
                s.contains("Primary") && id == 0 -> drawer
                s.contains("Open navigation drawer") && id == 0 -> drawer
                s == drawer && id == 0 -> draftsNow
                s == drawer && id == 1 -> sentList
                s.contains("\"Draft\"") && id >= 10 -> compose
                else -> s
            }
            "Tapped."
        }
    }

    private fun composeCalls(p: Phone) = p.count("compose_mail")
    private fun asked(r: Run) = r.steps().any { it.contains("Did it work?") }

    @Test
    fun ag1_backAfterTheKeepNote_theSameMailFromDrafts_neverASecondCompose() {
        val p = Phone("## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Gmail\" @100,100 {click}")
        wire(p, afterSend = { "## App window [com.google.android.gm] \"Gmail\" (active)\n[0] TextView \"Primary\" @200,300\n[1] TextView \"Sent\" @300,2200" })
        // the model asks for the mail again after the Keep note: it is the same mail, not a new one
        val r = run(p, PhoneTest21MailTest.TASK, listOf(c, region, pic, keepStep, c, send, done))
        assertEquals(1, composeCalls(p))
        assertTrue(r.agent.mailWent)
        assertFalse(asked(r))
        assertTrue(r.result, r.result.contains("\u2713 Sent the mail to kris@example.com from Gmail."))
    }

    @Test
    fun ag1_mailCantBeFoundAgain_noSecondCompose_summarySaysSo() {
        val p = Phone("## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Gmail\" @100,100 {click}")
        wire(p, afterSend = { inbox })
        p.on["open_app"] = { p.screen = "## App window [com.google.android.gm] \"Gmail\" (active)\n[0] TextView \"Primary\" @200,300"; "Opened." }
        val r = run(p, PhoneTest21MailTest.TASK, listOf(c, region, pic, keepStep, c, send, send, done))
        assertEquals(1, composeCalls(p))
        assertFalse(r.agent.mailWent)
        assertTrue(r.result, r.result.contains(MailTask.LOST))
    }

    @Test
    fun ag1_mailScreenSlowToShow_composeAgain_isTheSameMail() {
        val home = "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Gmail\" @100,100 {click}"
        val p = Phone(home)
        wire(p, afterSend = { inbox })
        var reads = 0
        var opened = false
        p.on["compose_mail"] = { opened = true; "Opened a new mail in Gmail." }
        p.onRead = { if (opened && ++reads > 5) p.screen = compose }
        run(p, "Open the Gmail app and write a mail to kris@example.com with subject Test Maya and the text: hi. Don't send it.",
            listOf(c, c, c, done))
        assertEquals(1, composeCalls(p))
    }

    @Test
    fun ag1_anotherMailsScreenAfterSend_countsAsSent_noQuestion() {
        val p = Phone("## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Gmail\" @100,100 {click}")
        wire(p, afterSend = { otherCompose })
        val r = run(p, PhoneTest21MailTest.TASK, listOf(c, region, pic, keepStep, send, done))
        assertTrue(r.agent.mailWent)
        assertTrue(r.agent.stepLedger.done(MailTask.K_SEND))
        assertFalse(asked(r))
    }

    @Test
    fun ag1_ourMailStillShowing_theSentFolderSettlesIt_thenTheLeftoverCopyIsDiscarded() {
        val p = Phone("## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Gmail\" @100,100 {click}")
        var sentTaps = 0
        // after Send the same mail's screen shows (a copy Gmail kept); the mail is in Sent from this run; Drafts holds
        // this run's copy and an older draft with the same subject (Dec 21, never touched)
        wire(p, afterSend = { sentTaps++; compose },
            draftsList = rows("Dec 21", "now"), draftsAfterDiscard = rows("Dec 21"),
            sentList = listOf2("[10] TextView \"me\" @100,400\n[11] TextView \"Test Maya\" @300,400 {click}\n[12] TextView \"now\" @950,400"))
        val r = run(p, PhoneTest21MailTest.TASK, listOf(c, region, pic, keepStep, send, done))
        assertEquals(1, sentTaps)
        assertTrue(r.agent.mailWent)
        assertFalse(asked(r))
        assertTrue(r.result, r.result.contains("\u2713 Sent the mail to kris@example.com from Gmail."))
        // this run's copy (row id 14) opened and discarded; the Dec 21 one (id 11) never touched
        assertTrue(p.calls.any { it.first == "tap" && it.second.optInt("element", -1) == 14 })
        assertEquals(0, p.taps(11))
        assertTrue(r.steps().toString(), r.steps().any { it.startsWith("Discarded 1 unsent copy") })
        assertEquals(1, composeCalls(p))
    }

    @Test
    fun ag1_leftoverDrafts_onlyThisRunsRows() {
        val s = LiteScreen.parse(rows("Dec 21", "11:39 PM", "11:42 PM", "now"))
        val got = MailTask.runRows(s, "Test Maya", words, 23 * 60 + 40, 23 * 60 + 45).map { it.id }
        assertEquals(listOf(17, 20), got)
        assertTrue(MailTask.runRows(LiteScreen.parse(compose), "Test Maya", words, 0, 1439).isEmpty())
        assertNotNull(MailTask.discardItem(LiteScreen.parse(
            "## App window [com.google.android.gm] \"Gmail\" (active)\n[0] TextView \"Discard\" @800,300 {click}")))
        assertNull(MailTask.discardItem(LiteScreen.parse(
            "## App window [com.google.android.gm] \"Gmail\" (active)\n[0] ImageButton desc=\"Discard drafts\" @800,300 {click}")))
        assertEquals(5, MailTask.moreButton(LiteScreen.parse(compose))!!.id)
    }

    // ------------------------------------------------------------------ 3. vague rules go when Maya starts

    @Test
    fun ap6_vagueAlwaysRules_goAtStart_withoutARuleCheck() {
        val store = MemoryRuleStore()
        store.put(ContactRule(ActionKind.SEND_TEXT, Choice.ALWAYS, "WhatsApp", "any one recipient chosen in WhatsApp's share sheet", 1L, null))
        store.put(ContactRule(ActionKind.SEND_TEXT, Choice.ALWAYS, "WhatsApp", "big friend", 2L, "9876543210"))
        val policy = ApprovalPolicy(store)
        assertEquals(1, policy.cleanUp())
        assertEquals(listOf("big friend"), store.all().map { it.name })
        // a rule stored vague later (an old file) goes at the next start too
        store.put(ContactRule(ActionKind.SEND_TEXT, Choice.ALWAYS, "WhatsApp", "anyone", 3L, null))
        assertEquals(1, policy.cleanUp())
        assertEquals(0, policy.cleanUp())
    }

    @Test
    fun ap6_vagueRules_goAtTheFirstCheck_whateverItAsksAbout() {
        val store = MemoryRuleStore()
        store.put(ContactRule(ActionKind.SEND_TEXT, Choice.ALWAYS, "WhatsApp", "the recipient", 1L, null))
        val policy = ApprovalPolicy(store)
        // (a request with no named contact used to return before the clean-up)
        policy.decide(app.maya.approvals.ApprovalRequest(ActionKind.SEND_TEXT, null))
        assertTrue(store.all().isEmpty())
    }
}
