package app.maya.lite

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-1, r28: the Gmail task on a pretend phone, as phone tests 21-25 ran it: a long run never forgets its finished parts,
 * never does one again, sees the checklist and a picture of the screen in every request, and asks the user about a
 * result the screen didn't confirm instead of repeating it.
 */
class R28RunTest {
    companion object {
        const val TASK = PhoneTest21MailTest.TASK
        const val SHARE = PhoneTest21MailTest.SHARE
        const val WORDS = PhoneTest22MailTest.WORDS
    }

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
    private val compose = """
## App window [com.google.android.gm] "Gmail" (active)
[0] TextView "To" @80,445
[1] EditText "kris@example.com" @430,445 {click edit}
[2] EditText "Test Maya" hint="Subject" @540,540 {click edit}
[3] EditText "$WORDS" vid="body" @540,1000 {click edit}
[4] ImageButton desc="Send" vid="send" @930,150 {click}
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
""".trimIndent()
    private val keepEditor = """
## App window [com.google.android.keep] "Keep Notes" (active)
[0] EditText "Title" (hint) @540,300 {click edit}
[1] EditText "Note" (hint) @540,500 {click edit}
""".trimIndent()
    private val keepTitled = keepEditor.replace("[0] EditText \"Title\" (hint)", "[0] EditText \"test_mail-maya\" hint=\"Title\"")
    private val keepList = "## App window [com.google.android.keep] \"Keep Notes\" (active)\n[0] TextView \"test_mail-maya\" @300,500 {click}"
    private val keepListEmpty = "## App window [com.google.android.keep] \"Keep Notes\" (active)\n[0] TextView \"Groceries\" @300,500 {click}"

    private fun wire(p: Phone, sendWorks: Boolean = true, keepShows: Boolean = true) {
        p.on["compose_mail"] = { p.screen = compose; "Opened a new mail in Gmail to kris@example.com with the subject and the words filled in. Nothing is sent yet." }
        p.on["save_screenshot_region"] = { "Took a screenshot of part of the screen. file: Pictures/Maya/$SHARE share name: $SHARE" }
        p.on["share_image"] = { p.screen = preview; "Opened WhatsApp with the screenshot." }
        p.on["keep_note_image"] = { p.screen = keepEditor; "Opened Google Keep with the picture. Not saved yet." }
        p.on["type_text"] = { a ->
            if (p.screen == keepEditor && a.optString("text") == "test_mail-maya") p.screen = keepTitled
            "Typed."
        }
        p.on["press"] = { if (p.screen == keepTitled || p.screen == keepEditor) p.screen = if (keepShows) keepList else keepListEmpty; "Pressed back." }
        p.on["find"] = { "NOT FOUND: \"test_mail-maya\" after 3 scrolls." }
        p.on["open_app"] = { a -> if (a.optString("app").contains("Gmail", true)) p.screen = compose; "Opened." }
        p.on["tap"] = { a ->
            p.screen = when {
                p.screen == preview -> chat
                p.screen == compose && a.optInt("element", -1) == 4 -> if (sendWorks) inbox else compose
                else -> p.screen
            }
            "Tapped."
        }
    }

    private class Run(val agent: LiteAgent, val events: MutableList<JSONObject>, val requests: List<List<Pair<String, String>>>,
                      val pictured: List<Pair<List<Pair<String, String>>, String>>) {
        val result: String get() = events.last { it.getString("type") == "result" }.getString("result")
        val steps: List<String> get() = events.filter { it.optString("type") == "maya_step" }.map { it.getString("text") }
    }

    private fun run(p: Phone, answers: List<String>, vision: Boolean = false, visionFails: Boolean = false, maxSteps: Int = 60): Run {
        val q = ArrayDeque(answers)
        val events = mutableListOf<JSONObject>()
        val requests = mutableListOf<List<Pair<String, String>>>()
        val pictured = mutableListOf<Pair<List<Pair<String, String>>, String>>()
        val next = { m: List<Pair<String, String>> ->
            requests += m
            q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}"""
        }
        val v: ((List<Pair<String, String>>, String) -> String)? = if (!vision) null else { m, img ->
            if (visionFails) throw CloudModel.HttpError(404, """{"error":{"message":"No endpoints found that support image input"}}""", "The online service doesn't know this model.")
            pictured += m to img
            next(m)
        }
        val a = LiteAgent("s28", next, p::tool, { events += it }, { false }, maxSteps = maxSteps, phone = Fake(), cloud = true, sleep = {}, vision = v)
        a.run(TASK, "")
        return Run(a, events, requests, pictured)
    }

    private val composeA = """{"action":"compose_mail","to":"kris@example.com","subject":"Test Maya","text":"$WORDS"}"""
    private val region = """{"action":"screenshot_region","items":["To","Subject"],"name":"test_mail-maya"}"""
    private val share = """{"action":"send_screenshot","contact":"big friend","file":"test_mail-maya"}"""
    private val keep = """{"action":"keep_note","title":"test_mail-maya","file":"test_mail-maya"}"""
    private val send = """{"action":"send_mail"}"""
    private val look = """{"action":"read_screen"}"""
    private val wander = """{"action":"scroll","direction":"down"}"""

    private fun firstUser(m: List<Pair<String, String>>) = m.first { it.first == "user" }.second

    @Test
    fun r28_longRun_neverForgets_neverRedoes_checklistInEveryRequest() {
        val p = Phone(home)
        wire(p)
        // the first three parts, then 16 steps of looking around (more than the 14 kept in full), then the model starts
        // the main sequence again: the mail and the picture are refused as done; the Keep note goes on
        val wanderSteps = (1..16).map { if (it % 2 == 0) look else wander }
        val r = run(p, listOf(composeA, region, share) + wanderSteps + listOf(composeA, region, keep))
        assertEquals(1, p.count("compose_mail"))
        assertEquals(1, p.count("save_screenshot_region"))
        assertEquals(1, p.count("share_image"))
        assertEquals(1, p.count("keep_note_image"))
        assertTrue(r.agent.mailWent)
        // every request after the first step starts with the checklist; late ones still hold the first steps (one line)
        for (m in r.requests) assertTrue(firstUser(m), firstUser(m).startsWith(TaskChecklist.HEAD))
        val late = r.requests[20]
        val older = late.first { it.second.startsWith(LitePrompt.OLDER_HEAD) }.second
        assertTrue(older, older.contains("\n1. compose_mail ") && older.contains("\n2. screenshot_region ") &&
            older.contains("\n3. send_screenshot ") && older.contains("contact=big friend") && older.contains("file=test_mail-maya"))
        val cl = firstUser(late)
        assertTrue(cl, cl.contains("Done (never do these again): the mail to kris@example.com written in Gmail"))
        assertTrue(cl, cl.contains("Next: the Keep note \"test_mail-maya\" saved with that picture"))
        // the model's repeat of a done part was answered with what is next
        val refusals = r.requests.last().filter { it.first == "user" }.map { it.second }
        assertTrue(refusals.joinToString("\n"), refusals.any { it.contains("Already done:") && it.contains("Go on with: the Keep note") })
        // the summary is the checklist, every part done
        val res = r.result
        assertTrue(res, res.startsWith(StepLedger.HEAD))
        assertFalse(res, res.contains("\u2717"))
        assertTrue(res, res.contains("\u2713 Sent the screenshot to big friend on WhatsApp."))
        assertTrue(res, res.contains("\u2713 Sent the mail to kris@example.com from Gmail."))
    }

    @Test
    fun r28_doneWithPartsLeft_toldOnceWhatIsLeft_notToSendAgain() {
        val p = Phone(home)
        wire(p)
        val r = run(p, listOf(composeA, region, share, """{"action":"done","answer":"All done."}""", keep))
        // the done was answered with the parts left (never "nothing was sent", which sent the picture again)
        val told = r.requests[4].last().second
        assertTrue(told, told.contains("Not finished: still to do: the Keep note"))
        assertTrue(told, told.contains("Already done (don't redo):"))
        assertFalse(told, told.contains("Nothing was sent"))
        assertEquals(1, p.count("share_image"))
        assertTrue(r.agent.mailWent)
    }

    @Test
    fun r28_sendNotConfirmed_userAsked_yesMeansDone_neverPressedAgain() {
        val p = Phone(home)
        wire(p, sendWorks = false)
        p.on["ask"] = { a -> if (a.optString("question").contains("Send for the mail")) "ANSWER: \"${LiteAgent.UNCLEAR_YES}\"" else "ok" }
        val r = run(p, listOf(composeA, region, share, keep, send, send, """{"action":"done","answer":"Done."}"""))
        val taps = p.calls.count { it.first == "tap" && it.second.optInt("element", -1) == 4 }
        assertEquals(1, taps)
        assertEquals(1, p.calls.count { it.first == "ask" && it.second.optString("question").contains("Send for the mail") })
        assertTrue(r.agent.stepLedger.done(MailTask.K_SEND))
        assertTrue(r.result, r.result.contains("\u2713 Sent the mail to kris@example.com from Gmail."))
    }

    @Test
    fun r28_keepNoteNotSeen_oneRetry_thenTheUserIsAsked() {
        val p = Phone(home)
        wire(p, keepShows = false)
        p.on["ask"] = { a -> if (a.optString("question").contains("Keep note")) "ANSWER: \"${LiteAgent.UNCLEAR_NO}\"" else "ok" }
        val r = run(p, listOf(composeA, region, share, keep, keep, keep, """{"action":"done","answer":"Done."}"""))
        // the first try wasn't confirmed (not in Keep's list), so it was tried once more; then the user was asked (no),
        // which allows one more try; that one wasn't confirmed either and isn't asked about again
        assertEquals(3, p.count("keep_note_image"))
        assertEquals(1, p.calls.count { it.first == "ask" && it.second.optString("question").contains("Keep note") })
        assertFalse(r.agent.stepLedger.done(MailTask.K_KEEP))
        assertTrue(r.result, r.result.contains("Keep note \"test_mail-maya\" not saved"))
    }

    @Test
    fun r28_pictureAfterActingSteps_notAfterReading_offWhenTheModelCantTakeIt() {
        val p = Phone(home)
        wire(p)
        p.on[ScreenToModel.TOOL] = { "IMAGE QUJD" }
        val r = run(p, listOf(composeA, look, region, share, keep), vision = true)
        // the first request (nothing done yet) and the one after read_screen go without a picture
        assertEquals(r.requests.size - 2, r.pictured.size)
        assertTrue(r.pictured.all { it.second == "data:image/jpeg;base64,QUJD" })
        assertEquals(r.pictured.size, r.agent.picturesSent)
        // a model that can't read pictures: one try, then words only for the rest of the run
        val p2 = Phone(home)
        wire(p2)
        p2.on[ScreenToModel.TOOL] = { "IMAGE QUJD" }
        val r2 = run(p2, listOf(composeA, region, share, keep), vision = true, visionFails = true)
        assertTrue(r2.pictured.isEmpty())
        assertEquals(1, r2.steps.count { it == ScreenToModel.OFF_NOTE })
        assertEquals(1, p2.count(ScreenToModel.TOOL))
        assertTrue(r2.agent.mailWent)
    }

    @Test
    fun r28_privateScreen_noPicture_wordsOnly() {
        val p = Phone(home)
        wire(p)
        p.on[ScreenToModel.TOOL] = { "NONE: a private screen" }
        val r = run(p, listOf(composeA, region, share, keep), vision = true)
        assertTrue(r.pictured.isEmpty())
        assertTrue(r.agent.mailWent)
    }

    @Test
    fun probe_failsOnPurpose() {
        org.junit.Assert.fail("probe")
    }
}
