package app.maya.lite

import app.maya.ui.settings.FieldEdit
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phone test 20 (Narzo 20, Android 11):
 * 1. "send an SMS to big friend: Test message from Maya, please ignore": one SMS went, then the model tapped the
 *    microphone at (648,1440) and the contact's title; summary "Not sent … found no box to type in"; no permission ask.
 * 2. "make a Keep note: Maya test 20": Archive tapped twice, and the summary pasted another (pinned) note's text.
 * 3. Settings, Quick helper: the Planner model box ignored Backspace.
 * 4. A stopped run showed "11 tool calls ✓" and no reply.
 * 5. OpenCode: the Linux tools card was missed (now also on Maya's card in the bubble and its notification).
 */
class PhoneTest20Test {
    private val task = "send an SMS to big friend: Test message from Maya, please ignore"
    private val words = "Test message from Maya, please ignore"
    private val msgs = "com.google.android.apps.messaging"

    private val typed = """
## App window [$msgs] "big friend" (active)
[0] ImageButton desc="Navigate up" @40,80 {click}
[1] TextView "big friend" @200,80 {click}
[2] ImageButton desc="Add attachment" @40,1440 {click}
[3] EditText "$words" @300,1440 {click edit focused}
[4] ImageButton desc="Send SMS" @648,1440 {click}
""".trimIndent()

    /** After Send: the bubble, an empty box, and an unnamed button where Send was (Google Messages' microphone). */
    private val after = """
## App window [$msgs] "big friend" (active)
[0] ImageButton desc="Navigate up" @40,80 {click}
[1] TextView "big friend" @200,80 {click}
[2] TextView "$words" @300,1200
[3] ImageButton desc="Add attachment" @40,1440 {click}
[4] EditText "Text message" (hint) @300,1440 {click edit}
[5] ImageButton @648,1440 {click}
""".trimIndent()

    /** Send known only by the app's id (no words on it). */
    private val sendById = """
## App window [$msgs] "big friend" (active)
[0] ImageButton desc="Navigate up" @40,80 {click}
[1] EditText "$words" @300,1440 {click edit focused}
[2] ImageButton vid="send_message_button_icon" @648,1440 {click}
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
        fun names() = calls.map { it.first }.filter { it != "read_screen" }
    }

    /** The phone: [granted] SEND_SMS; the card shown once; Allow grants it; directSms says DONE. */
    private inner class Fake(val p: Phone, var granted: Boolean, var cardDue: Boolean = true, val allowGives: Boolean = true) : LitePhone {
        var direct = 0
        var requested = 0
        override fun contacts(name: String) = listOf("big friend" to "+91 98765 43210").filter { it.first.contains(name, true) }
        override fun international(number: String): String? = number
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?) = Direct(Direct.Status.DONE)
        override fun line(kind: CommsKind) = Line(granted && kind == CommsKind.SMS)
        override fun directSms(session: String, name: String?, number: String, text: String, sim: String?): Direct {
            direct++
            return if (granted) Direct(Direct.Status.DONE) else Direct(Direct.Status.NO_PERMISSION)
        }
        override fun defaultSmsApp(): String = msgs
        override fun openSms(number: String, text: String): Boolean {
            p.screen = typed
            return true
        }
        override fun smsGranted(): Boolean = granted
        override fun smsCardDue(): Boolean = cardDue
        override fun smsCardShown() {
            cardDue = false
        }
        override fun requestSmsAccess(): Boolean {
            requested++
            if (allowGives) granted = true
            return granted
        }
    }

    private class Run(val result: String, val asked: Int, val events: List<JSONObject>)

    private fun run(p: Phone, lp: LitePhone, t: String = task, model: (List<Pair<String, String>>) -> String = { """{"action":"done","answer":"Done."}""" }): Run {
        val events = mutableListOf<JSONObject>()
        var asked = 0
        LiteAgent("pt20-" + System.nanoTime(), { m -> asked++; model(m) }, p::tool, { events += it }, { false }, phone = lp,
            cloud = true, now = { 1_766_400_000_000L }, sleep = {}, clockText = { "3:33 PM" },
            planner = { _ -> error("no planner in an SMS task") }, plannerName = "test/planner", ownSms = true).run(t, "")
        return Run(events.last { it.getString("type") == "result" }.getString("result"), asked, events)
    }

    private val sentLine = "Sent an SMS to big friend (${PhoneMask.DOTS}3210) at 3:33 PM."

    // ------------------------------------------------------------------ 1. an SMS is Maya's own steps

    @Test
    fun ap1_pt20_parse_readsWhoAndTheWords() {
        assertEquals(SmsTask.Ask("big friend", words), SmsTask.parse(task))
        assertEquals(SmsTask.Ask("Asha", "I'm running late"), SmsTask.parse("text Asha saying I'm running late"))
        assertEquals(SmsTask.Ask("9876543210", "the meeting moved"), SmsTask.parse("sms 9876543210 that the meeting moved"))
        assertEquals(SmsTask.Ask("Ravi", "on my way"), SmsTask.parse("send a text message to Ravi with the message \"on my way\""))
        assertEquals(SmsTask.Ask("Asha", "hi"), SmsTask.parse("Please send an SMS to my Asha: hi"))
        assertNull(SmsTask.parse("send an SMS to big friend"))
        assertTrue(SmsTask.applies(task))
        assertFalse(SmsTask.applies("send a WhatsApp message to big friend: hi"))
        assertFalse(SmsTask.applies("call big friend"))
        assertFalse(SmsTask.applies("send an SMS to big friend and call Ravi: hi"))
        assertFalse(SmsTask.applies("open Messages and send a screenshot to big friend"))
    }

    @Test
    fun ap1_pt20_withPermission_smsManagerSends_noModel_noTap_runEnds() {
        val p = Phone("")
        val lp = Fake(p, granted = true)
        val r = run(p, lp)
        assertEquals(0, r.asked) // the model is never asked: not for a step, not for the screen
        assertEquals(1, lp.direct)
        assertTrue(p.taps().isEmpty())
        assertEquals(sentLine, r.result)
        assertFalse(p.names().contains("ask")) // no permission card: it is granted
    }

    @Test
    fun ap1_pt20_firstSmsTask_withoutPermission_mayasCardThenAndroidsQuestion_thenSentDirectly() {
        val p = Phone("")
        val lp = Fake(p, granted = false)
        p.on["ask"] = { a ->
            assertTrue(a.getString("question").startsWith(SmsTask.ACCESS_QUESTION))
            "ANSWER: Allow"
        }
        val r = run(p, lp)
        assertEquals(1, p.names().count { it == "ask" })
        assertEquals(1, lp.requested)
        assertEquals(1, lp.direct)
        assertEquals(0, r.asked)
        assertEquals(sentLine, r.result)
    }

    @Test
    fun ap1_pt20_notNow_messagesApp_sendPressedOnceByElement_runEnds() {
        val p = Phone("")
        val lp = Fake(p, granted = false)
        p.on["ask"] = { "ANSWER: Not now" }
        p.on["tap"] = { a ->
            assertTrue(a.has("element"))
            p.screen = after
            "Tapped."
        }
        val r = run(p, lp)
        assertEquals(0, lp.requested)
        assertEquals(0, r.asked)
        assertEquals(1, p.taps().size) // Send once, by its element: never the microphone that took its place
        assertTrue(p.taps().none { it.second.has("x") })
        assertEquals(sentLine, r.result)
        // the card is shown once: the next SMS task goes straight to the Messages app
        assertFalse(lp.cardDue)
    }

    @Test
    fun ap1_pt20_messagesSlowToOpen_readAgain_neverNoBox() {
        val p = Phone("")
        val lp = Fake(p, granted = false, cardDue = false)
        val blank = "## App window [$msgs] \"Messages\" (active)"
        p.reads.addAll(listOf(blank, blank)) // the conversation isn't drawn yet
        p.on["tap"] = { p.screen = after; "Tapped." }
        val r = run(p, lp)
        assertEquals(sentLine, r.result)
        assertEquals(1, p.taps().size)
    }

    @Test
    fun ap1_pt20_sendKnownOnlyByItsId_isPressed() {
        val p = Phone("")
        val lp = object : LitePhone by Fake(p, granted = false, cardDue = false) {
            override fun openSms(number: String, text: String): Boolean {
                p.screen = sendById
                return true
            }
        }
        var tapped: JSONObject? = null
        p.on["tap"] = { a -> tapped = a; p.screen = after; "Tapped." }
        val r = run(p, lp)
        assertEquals(2, tapped!!.getInt("element"))
        assertEquals(sentLine, r.result)
    }

    @Test
    fun ap1_pt20_sendTapFails_neverTappedAgainByPlace_runEndsNotSent() {
        val p = Phone("")
        val lp = Fake(p, granted = false, cardDue = false)
        p.on["tap"] = { "ERROR: Element 4 is no longer on screen; the screen changed." }
        val r = run(p, lp)
        assertEquals(1, p.taps().size)
        assertEquals(0, r.asked)
        assertTrue(r.result, r.result.startsWith("The SMS to big friend"))
        assertTrue(r.result, r.result.contains("wasn't sent"))
    }

    @Test
    fun ap1_pt20_unreadableTask_modelReadsWordsOnly_once() {
        val p = Phone("")
        val lp = Fake(p, granted = true)
        val r = run(p, lp, "sms big friend to let them know Test message from Maya") { m ->
            assertTrue(m.first().second.contains("JSON"))
            """{"contact":"big friend","text":"Test message from Maya"}"""
        }
        assertEquals(1, r.asked)
        assertEquals(1, lp.direct)
        assertEquals(sentLine, r.result)
    }

    @Test
    fun ap1_pt20_allowedAnswers() {
        assertTrue(SmsTask.allowed("ANSWER: Allow"))
        assertTrue(SmsTask.allowed("ANSWER: \"yes\""))
        assertFalse(SmsTask.allowed("ANSWER: Not now"))
        assertFalse(SmsTask.allowed("NO ANSWER: the user closed the question"))
    }

    // ------------------------------------------------------------------ the mic tap: a tap by place resolves the node

    @Test
    fun ap1_pt20_tapPlace_unnamedButtonWhereSendWas_isRefused() {
        val s = LiteScreen.parse(after)
        assertEquals(TapPlace.UNKNOWN_SPOT, TapPlace.refusal(task, s, 648, 1440, "big friend"))
        // the contact's title (its details open)
        assertEquals(MessageGuard.DETAILS_REFUSAL, TapPlace.refusal(task, s, 200, 80, "big friend (${PhoneMask.DOTS}3210)"))
        // nothing Maya can name there
        assertEquals(TapPlace.UNKNOWN_SPOT, TapPlace.refusal(task, s, 500, 700, null))
        // the box and Send are fine
        assertNull(TapPlace.refusal(task, s, 300, 1440, null))
        assertNull(TapPlace.refusal(task, LiteScreen.parse(typed), 650, 1442, null))
        // a microphone beside the point (the nearest centre is something else) is refused too
        val mic = LiteScreen.parse(typed.replace("[4] ImageButton desc=\"Send SMS\" @648,1440 {click}",
            "[4] ImageButton desc=\"Voice message\" @648,1440 {click}\n[5] TextView \"SIM 1\" @640,1470"))
        assertEquals(SentState.REFUSE_EXTRA, TapPlace.refusal(task, mic, 642, 1466, null))
        // not a text task, or not a messaging app: no say
        assertNull(TapPlace.refusal("open the calculator", s, 648, 1440, null))
    }

    @Test
    fun ap1_pt20_modelsTapByPlace_onTheUnnamedButton_neverHappens() {
        // the model's own steps (a WhatsApp text, where the model still drives): the tap at (648,1440) is refused
        val p = Phone(after.replace(msgs, "com.whatsapp"))
        val q = ArrayDeque(listOf("""{"action":"tap","x":648,"y":1440}""", """{"action":"done","answer":"I couldn't."}"""))
        val events = mutableListOf<JSONObject>()
        LiteAgent("pt20m-" + System.nanoTime(), { q.removeFirstOrNull() ?: """{"action":"done","answer":"x"}""" }, p::tool,
            { events += it }, { false }, cloud = true, sleep = {}).run("send a WhatsApp message to big friend: hi", "")
        assertTrue(p.taps().toString(), p.taps().isEmpty())
    }

    // ------------------------------------------------------------------ 2. a Keep note

    private val keep = "com.google.android.keep"
    private val keepList = """
## App window [$keep] "Keep Notes" (active)
[0] ImageButton desc="Open navigation drawer" @40,80 {click}
[1] TextView "Shopping: milk, eggs" vid="index_note_title" @360,400 {click}
[2] ImageButton desc="New text note" @640,1450 {click}
""".trimIndent()
    private val keepEditor = """
## App window [$keep] "Keep Notes" (active)
[0] ImageButton desc="Navigate up" @40,80 {click}
[1] ImageButton desc="Pin" @480,80 {click}
[2] ImageButton desc="Archive" @600,80 {click}
[3] EditText "Title" (hint) vid="editable_title" @360,200 {click edit focused}
[4] EditText "Note" (hint) vid="edit_note_text" @360,300 {click edit}
""".trimIndent()

    @Test
    fun ag1_pt20_noteTask_refusesArchiveDeletePinAndOtherNotes() {
        val t = "make a Keep note: Maya test 20"
        assertTrue(NoteTask.applies(t))
        assertEquals("Maya test 20", NoteTask.words(t))
        assertFalse(NoteTask.applies("archive my Keep note about milk"))
        assertEquals(NoteTask.REMOVE_REFUSAL, NoteTask.refusal(t, null, "Archive", null))
        assertEquals(NoteTask.REMOVE_REFUSAL, NoteTask.refusal(t, "Delete", null, null))
        assertEquals(NoteTask.REMOVE_REFUSAL, NoteTask.refusal(t, null, "Unpin", null))
        assertEquals(NoteTask.REMOVE_REFUSAL, NoteTask.refusal(t, null, null, "com.google.android.keep:id/menu_archive"))
        assertEquals(NoteTask.OTHER_NOTE, NoteTask.refusal(t, "Shopping: milk, eggs", null, "index_note_title"))
        assertNull(NoteTask.refusal(t, "Maya test 20", null, "index_note_title")) // its own note
        assertNull(NoteTask.refusal(t, null, "New text note", null))
        assertNull(NoteTask.refusal("open Keep", null, "Archive", null))
    }

    @Test
    fun ag1_pt20_noteTask_archiveNeverTapped_answerSaysOnlyWhatWasMade() {
        val p = Phone(keepList)
        p.on["tap"] = { a -> if (a.optInt("element", -1) == 2) p.screen = keepEditor; "Tapped." }
        p.on["type"] = { "Typed." }
        // r31: a note typed by the model counts as made only once Keep's list shows it (Back saves it there)
        p.on["press"] = { p.screen = keepList + "\n[3] TextView \"Maya test 20\" vid=\"index_note_title\" @360,600 {click}"; "Pressed back." }
        val q = ArrayDeque(listOf(
            """{"action":"tap","id":1}""", // another (pinned) note
            """{"action":"tap","id":2}""", // New text note
            """{"action":"type","id":3,"text":"Maya test 20"}""",
            """{"action":"tap","id":2}""", // Archive
            """{"action":"done","answer":"Made the note. Pinned: Shopping: milk, eggs"}""",
        ))
        val events = mutableListOf<JSONObject>()
        LiteAgent("pt20k-" + System.nanoTime(), { q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }, p::tool,
            { events += it }, { false }, cloud = true, sleep = {}).run("make a Keep note: Maya test 20", "")
        val taps = p.taps().map { it.second.optInt("element", -1) }
        assertEquals(listOf(2), taps) // only New text note: not the other note, not Archive
        val result = events.last { it.getString("type") == "result" }.getString("result")
        assertEquals("Made a Keep note: Maya test 20.", result)
        assertFalse(result.contains("milk"))
    }

    @Test
    fun ag1_pt20_noteAnswer_notMade() {
        assertEquals("I couldn't make the note \u201CMaya test 20\u201D in Keep.", NoteTask.answer("make a Keep note: Maya test 20", false, keep))
        assertEquals("Made a note.", NoteTask.answer("take a note", true, null))
    }

    // ------------------------------------------------------------------ 3. the model boxes in Settings

    @Test
    fun ag1_pt20_fieldEdit_backspaceAndDelete() {
        assertEquals(FieldEdit.Result("deepseek/v", 10), FieldEdit.backspace("deepseek/v4", 11, 11))
        assertEquals(FieldEdit.Result("deepseek/", 9), FieldEdit.backspace("deepseek/v4", 9, 11))
        assertEquals(FieldEdit.Result("abc", 0), FieldEdit.backspace("abc", 0, 0))
        assertEquals(FieldEdit.Result("bc", 0), FieldEdit.forwardDelete("abc", 0, 0))
        assertEquals(FieldEdit.Result("abc", 3), FieldEdit.forwardDelete("abc", 3, 3))
        assertEquals(FieldEdit.Result("a", 1), FieldEdit.backspace("a\uD83D\uDE00", 3, 3)) // an emoji as one
    }

    // ------------------------------------------------------------------ 4. a stopped run

    @Test
    fun ag1_pt20_stoppedRun_saysStoppedThenWhatWasDone() {
        val p = Phone(keepList)
        p.on["open_app"] = { "Opened Keep." }
        var stop = false
        val q = ArrayDeque(listOf("""{"action":"open_app","name":"Keep"}""", """{"action":"tap","id":2}"""))
        p.on["tap"] = { stop = true; "Tapped." }
        val events = mutableListOf<JSONObject>()
        LiteAgent("pt20s-" + System.nanoTime(), { q.removeFirstOrNull() ?: """{"action":"read_screen"}""" }, p::tool,
            { events += it }, { stop }, cloud = true, sleep = {}).run("open Keep and look around", "")
        val types = events.map { it.getString("type") }
        val i = types.indexOf("maya_stopped")
        assertTrue(types.toString(), i >= 0)
        val note = events.drop(i + 1).firstOrNull { it.getString("type") == "assistant" }
        assertNotNull(types.toString(), note)
        val text = note!!.getJSONObject("message").getJSONArray("content").getJSONObject(0).getString("text")
        assertTrue(text, text.startsWith("Stopped. Before that, Maya opened Google Keep"))
        assertEquals("maya_done", types.last())
    }

    @Test
    fun ag1_pt20_stopNote_lines() {
        assertEquals("", StopNote.line(emptyList()))
        assertEquals("Stopped. Before that, Maya opened Keep, tapped New text note and typed \u201CMaya test 20\u201D. Nothing else was done.",
            StopNote.line(listOf("opened Keep", "tapped New text note", "typed \u201CMaya test 20\u201D")))
        assertTrue(StopNote.line(listOf("a", "b", "c", "d", null)).contains("(the last of 4 steps)"))
        assertEquals("Stopped after 11 steps, before the task was finished.", StopNote.fallback(11))
        assertNull(StopNote.fallback(0))
    }

    // ------------------------------------------------------------------ 5. the Linux tools card's answers

    @Test
    fun ag1_pt20_linuxCard_answers() {
        assertEquals(true, LinuxAsk.choice(true, "Turn on"))
        assertEquals(false, LinuxAsk.choice(true, "Not now"))
        assertEquals(true, LinuxAsk.choice(false, "yes"))
        assertNull(LinuxAsk.choice(false, null))
        assertNull(LinuxAsk.choice(true, "something else"))
        assertTrue(LinuxAsk.CARD.startsWith(LinuxAsk.QUESTION))
    }
}
