package app.maya.lite

import app.maya.approvals.Commit
import app.maya.approvals.CommitGuard
import app.maya.approvals.CommitKind
import app.maya.approvals.UiNode
import app.maya.run.RestartGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.json.JSONObject
import org.junit.Test

/** Phone test 21 (round 24): Gmail's Enter and send card, the restart hold, a plain Keep note, the SMS sentence. */
class PhoneTest21bTest {
    private val g = "com.google.android.gm"

    /** Gmail's new mail: From (the signed-in account), To, Subject, the words. */
    private fun compose(to: String?) = listOfNotNull(
        UiNode(text = "From"),
        UiNode(id = "$g:id/from_account_name", text = "me@example.com"),
        UiNode(text = "To"),
        to?.let { UiNode(id = "$g:id/to", text = it, editable = true, focused = true) },
        UiNode(id = "$g:id/subject", text = "Test Maya", editable = true),
        UiNode(id = "$g:id/wc_body", text = "test test test test 21 on the way", editable = true),
        UiNode(id = "$g:id/send", desc = "Send", clickable = true),
    )

    // ------------------------------------------------------------------ 2. Gmail

    @Test
    fun ap1_pt21b_enterInGmailIsNeverASend() {
        // (Enter in the To box ends the address; in the words it starts a new line)
        assertNull(CommitGuard.enterCommit(g, "kris@example.com", compose("kris@example.com")))
        assertNull(CommitGuard.enterCommit("com.microsoft.office.outlook", "hi", emptyList()))
        assertFalse(CommitGuard.enterSends(CommitGuard.AppKind.EMAIL))
        // messaging apps keep theirs
        assertEquals(CommitKind.SEND_TEXT, CommitGuard.enterCommit("com.whatsapp", "hi", emptyList())?.kind)
    }

    @Test
    fun ap1_pt21b_sendCard_namesTheToAddressAndTheSubject() {
        val screen = compose("kris@example.com")
        val c = CommitGuard.classify(g, listOf(screen.last()), screen)!!
        assertEquals(CommitKind.EMAIL, c.kind)
        assertEquals("kris@example.com", c.recipient)
        assertEquals("Test Maya", c.subject)
        assertEquals("test test test test 21 on the way", c.text)
        assertTrue(c.summary("Gmail"), c.summary("Gmail").startsWith("Send an email in Gmail to kris@example.com, subject \u201CTest Maya\u201D (tap \u201CSend\u201D)"))
    }

    @Test
    fun ap1_pt21b_neverTheFromLine() {
        // the To box can't be read: never the signed-in account by the From label or in a From box
        val noTo = compose(null)
        assertNull(CommitGuard.recipient(CommitKind.EMAIL, noTo))
        val other = listOf(UiNode(text = "From"), UiNode(text = "me@example.com"), UiNode(text = "kris@example.com"))
        assertEquals("kris@example.com", CommitGuard.recipient(CommitKind.EMAIL, other))
        assertNull(CommitGuard.recipient(CommitKind.EMAIL, listOf(UiNode(id = "$g:id/from_account_name", text = "me@example.com"))))
        // (a Subject box showing its hint isn't a subject)
        assertNull(CommitGuard.mailSubject(listOf(UiNode(id = "$g:id/subject", text = "Subject", showingHint = true))))
        // the old five-field commit still words its card as before
        assertEquals("Send an email in Gmail to a@b.co (tap \u201CSend\u201D)", Commit(CommitKind.EMAIL, g, "a@b.co", null, "Send").summary("Gmail"))
    }

    @Test
    fun ag1_pt21b_mailTaskOpensTheMailWithEveryField() {
        val task = "Open the Gmail app and send mail to kris@example.com with subject as Test Maya, and content test test test test 21 on the way."
        assertTrue(MailTask.applies(task))
        assertEquals("kris@example.com", MailTask.address(task))
        assertEquals("mailto:kris@example.com?subject=Test%20Maya&body=test%20test%20test%20test%2021%20on%20the%20way",
            MailTask.mailUri(MailTask.address(task)!!, MailTask.subject(task), MailTask.body(task)))
    }

    // ------------------------------------------------------------------ 3. after a restart

    @Test
    fun ap1_pt21b_afterARestart_nothingSendsByItself() {
        assertTrue(RestartGate.holdAtStart(1, false))
        assertTrue(RestartGate.holdAtStart(0, true))
        assertFalse(RestartGate.holdAtStart(0, false))
        assertTrue(RestartGate.autoSend(sendDraft = true, fromHistory = false, restored = false, held = false))
        assertFalse(RestartGate.autoSend(sendDraft = true, fromHistory = false, restored = false, held = true))
        assertFalse(RestartGate.autoSend(sendDraft = true, fromHistory = true, restored = false, held = false)) // (Recents)
        assertFalse(RestartGate.autoSend(sendDraft = true, fromHistory = false, restored = true, held = false))
        assertFalse(RestartGate.autoSend(sendDraft = false, fromHistory = false, restored = false, held = false))
        assertTrue(RestartGate.release(true))
        assertFalse(RestartGate.release(false))
        assertTrue(RestartGate.KEPT.startsWith("Maya restarted, the last task stopped."))
    }

    // ------------------------------------------------------------------ 4. a plain Keep note

    @Test
    fun ag1_pt21b_plainKeepNote_isMayasOwnSteps() {
        val t = "Make a note in Google Keep: Maya test 21"
        assertTrue(NoteTask.keepPlain(t))
        assertEquals("Maya test 21", NoteTask.keepTitle(t))
        assertEquals("Maya test 21", NoteTask.keepBody(t))
        val titled = "Create a Keep note titled Groceries saying milk and eggs"
        assertTrue(NoteTask.keepPlain(titled))
        assertEquals("Groceries", NoteTask.keepTitle(titled))
        assertEquals("milk and eggs", NoteTask.keepBody(titled))
        // (after a colon, "called" is part of the words)
        assertEquals("the book called Dune", NoteTask.keepTitle("Make a note in Keep: the book called Dune"))
        // not plain: another app, a picture, a mail task, no words, a delete
        assertFalse(NoteTask.keepPlain("Make a note in Samsung Notes: Maya test 21"))
        assertFalse(NoteTask.keepPlain("Make a note in Keep with the screenshot"))
        assertFalse(NoteTask.keepPlain(PhoneTest21MailTest.TASK))
        assertFalse(NoteTask.keepPlain("Make a note in Google Keep"))
        assertFalse(NoteTask.keepPlain("Delete the note in Keep: Maya test 20"))
        assertEquals("keep_note_text", QuickTools.KEEP_TEXT)
    }

    @Test
    fun ag1_pt21b_keepAnswer_onlyFromTheCheck() {
        val t = "Make a note in Google Keep: Maya test 21"
        assertEquals("Made a Keep note: Maya test 21.", NoteTask.keepAnswer(t, saved = true, seen = true))
        val unsure = NoteTask.keepAnswer(t, saved = true, seen = false)
        assertTrue(unsure, unsure.contains("couldn't find it in Keep's list"))
        assertFalse(unsure.startsWith("Made"))
        assertEquals("I couldn't make the note \u201CMaya test 21\u201D in Keep: Google Keep isn't on this phone.",
            NoteTask.keepAnswer(t, saved = false, seen = false, why = "Not installed: Google Keep isn't on this phone."
                .removePrefix("Not installed: ")))
        assertEquals("I couldn't make the note \u201CMaya test 21\u201D in Keep.", NoteTask.keepAnswer(t, saved = false, seen = false))
    }

    // ------------------------------------------------------------------ 5. the SMS sentence

    @Test
    fun ap1_pt21b_smsSentence_saying_colon_that_text() {
        val a = SmsTask.parse("send an SMS to big friend saying: Test message from Maya, please ignore")!!
        assertEquals("big friend", a.contact)
        assertEquals("Test message from Maya, please ignore", a.text)
        assertEquals(SmsTask.Ask("big friend", "Test message"), SmsTask.parse("send an SMS to big friend saying Test message"))
        assertEquals(SmsTask.Ask("big friend", "Test message"), SmsTask.parse("send an SMS to big friend: Test message"))
        assertEquals(SmsTask.Ask("Asha", "the meeting moved"), SmsTask.parse("send a text to Asha that the meeting moved"))
        assertEquals(SmsTask.Ask("Asha", "on my way"), SmsTask.parse("text Asha that says: on my way"))
        // "text X Y": a number first, or the longest start the contacts know
        assertEquals(SmsTask.Ask("98765 43210", "running late"), SmsTask.parse("text 98765 43210 running late", null))
        val known = java.util.function.Predicate<String> { it.equals("big friend", true) || it.equals("big", true) }
        assertEquals(SmsTask.Ask("big friend", "I'm on my way"), SmsTask.parse("text big friend I'm on my way", known))
        assertNull(SmsTask.parse("text someone I'm on my way", java.util.function.Predicate { false }))
        assertNull(SmsTask.parse("text someone I'm on my way", null))
        // (a description after the name is the model's to read: "to let them know …")
        assertNull(SmsTask.parse("sms big friend to let them know Test message", known))
    }

    // ------------------------------------------------------------------ the runs, with a fake phone

    private class Phone(var screen: String) {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return screen
            return on[n]?.invoke(a) ?: "ok"
        }
        fun names() = calls.map { it.first }.filter { it != "read_screen" }
    }

    private val keep = "com.google.android.keep"
    private val keepShared = """
## App window [$keep] "Keep Notes" (active)
[0] ImageButton desc="Navigate up" @40,80 {click}
[1] EditText "Maya test 21" vid="editable_title" @360,200 {click edit}
[2] EditText "Maya test 21" vid="edit_note_text" @360,300 {click edit}
""".trimIndent()

    private fun keepList(withNote: Boolean) = """
## App window [$keep] "Keep Notes" (active)
[0] EditText "Search your notes" (hint) vid="open_search_bar" @360,80 {click edit}
[1] TextView "Shopping: milk, eggs" vid="index_note_title" @360,400 {click}
""".trimIndent() + (if (withNote) "\n[2] TextView \"Maya test 21\" vid=\"index_note_title\" @360,600 {click}" else "") +
        "\n[3] ImageButton desc=\"New text note\" @640,1450 {click}"

    private fun runAgent(p: Phone, task: String, model: () -> String = { """{"action":"done","answer":"Done."}""" }): Pair<String, Int> {
        val events = mutableListOf<JSONObject>()
        var asked = 0
        LiteAgent("pt21b-" + System.nanoTime(), { asked++; model() }, p::tool, { events += it }, { false },
            cloud = true, sleep = {}, ownSms = true).run(task, "")
        return events.last { it.getString("type") == "result" }.getString("result") to asked
    }

    @Test
    fun ag1_pt21b_keepNoteRun_shareSaveThenCheckTheList_noModelTaps() {
        val p = Phone(keepList(false))
        p.on["keep_note_text"] = { p.screen = keepShared; "Opened Google Keep with the note \"Maya test 21\". Not saved yet." }
        p.on["press"] = { p.screen = keepList(true); "Pressed back." }
        val (result, asked) = runAgent(p, "Make a note in Google Keep: Maya test 21")
        assertEquals(0, asked) // (the model is never asked: no taps of its own, no search box)
        val share = p.calls.first { it.first == "keep_note_text" }.second
        assertEquals("Maya test 21", share.getString("title"))
        assertEquals("Maya test 21", share.getString("text"))
        assertFalse(p.names().contains("tap"))
        assertFalse(p.names().contains("type_text"))
        assertEquals("Made a Keep note: Maya test 21.", result)
    }

    @Test
    fun ag1_pt21b_keepNoteRun_notInTheList_isNotCalledMade() {
        val p = Phone(keepList(false))
        p.on["keep_note_text"] = { p.screen = keepShared; "Opened Google Keep with the note. Not saved yet." }
        p.on["press"] = { p.screen = keepList(false); "Pressed back." }
        p.on["find"] = { "NOT FOUND: no item with those words." }
        val (result, _) = runAgent(p, "Make a note in Google Keep: Maya test 21")
        assertFalse(result, result.startsWith("Made"))
        assertTrue(result, result.contains("couldn't find it in Keep's list"))
    }

    @Test
    fun ag1_pt21b_keepNoteRun_keepMissing_saysSo() {
        val p = Phone(keepList(false))
        p.on["keep_note_text"] = { "ERROR: Not installed: Google Keep isn't on this phone." }
        val (result, _) = runAgent(p, "Make a note in Google Keep: Maya test 21")
        assertTrue(result, result.startsWith("I couldn't make the note \u201CMaya test 21\u201D in Keep"))
    }

    @Test
    fun ag1_pt21b_mailRun_composedByMayaBeforeTheModelsFirstStep() {
        val gmailCompose = """
## App window [$g] "Gmail" (active)
[0] TextView "From" @40,300
[1] TextView "me@example.com" @300,300
[2] EditText "kris@example.com" vid="to" @300,440 {click edit}
[3] EditText "Test Maya" vid="subject" @300,540 {click edit}
[4] EditText "test test test test 21 on the way" vid="wc_body" @300,800 {click edit}
[5] ImageButton desc="Send" @650,120 {click}
""".trimIndent()
        val p = Phone("## App window [com.android.launcher3] \"Home\" (active)\n[0] TextView \"Gmail\" @100,100 {click}")
        p.on["compose_mail"] = { p.screen = gmailCompose; "Opened a new mail in Gmail to kris@example.com with the subject and the words filled in. Nothing is sent yet." }
        val task = "Open the Gmail app and send mail to kris@example.com with subject as Test Maya, and content test test test test 21 on the way."
        runAgent(p, task)
        val first = p.names().first()
        assertEquals("compose_mail", first)
        val mail = p.calls.first { it.first == "compose_mail" }.second
        assertEquals("kris@example.com", mail.getString("to"))
        assertEquals("Test Maya", mail.getString("subject"))
        assertEquals("test test test test 21 on the way", mail.getString("text"))
        assertFalse(p.names().contains("type_text")) // (nothing typed into the To box by the model)
    }
}
