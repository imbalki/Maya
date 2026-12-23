package app.maya.lite

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r32: phone run 27 on the Narzo 20 (realme UI 2, Android 11), the Gmail task failing for the third run in a row:
 * 1. after WhatsApp/Keep the r31 Recents route never reached the mail (realme's Recents carousel), ran twice and
 *    stopped; no mail was sent (Gmail had kept the draft);
 * 2. the mail is sent first, the shares after, when the task allows it (owner-approved default);
 * 3. the planner merged the two screenshots: the whole mail's picture was never taken and the Keep note got the crop;
 * 4. page text trailed the final checklist.
 * Each is reproduced here first, then run as Maya's own deterministic steps (no model step).
 */
class R32Test {
    companion object {
        const val WORDS = "test test test test 21 on the way"
        const val TASK = "Open Gmail and send a mail to kris@example.com with subject Test Maya and body $WORDS. Before sending, " +
            "take a screenshot of only the To address and subject line and send it to big friend on WhatsApp. Then take a " +
            "screenshot of the mail showing its content and save it in a Google Keep note titled test_mail-maya. Then send the mail."
        /** The same task where the shares must come before Send. */
        const val SHARES_FIRST = "Open Gmail and send a mail to kris@example.com with subject Test Maya and body $WORDS. Before sending, " +
            "take a screenshot of only the To address and subject line and send it to big friend on WhatsApp. Then take a " +
            "screenshot of the mail showing its content and save it in a Google Keep note titled test_mail-maya. Don't send the " +
            "mail until both are done. Then send the mail."
        const val CROP = "Maya_crop.jpg"
        const val FULL = "Maya_full.jpg"
    }

    // ------------------------------------------------------------------ 3. two screenshots, each its own step and file

    @Test
    fun ag1_r32_run27Task_twoScreenshots_eachBoundToItsShare() {
        // (r31 read one screenshot only: [region, whatsapp, keep]; the full mail's picture was never a step)
        assertEquals(listOf(MailTask.REGION, MailTask.WHATSAPP, MailTask.FULL, MailTask.KEEP_NOTE), MailTask.before(TASK))
        assertEquals(listOf(MailTask.REGION, MailTask.FULL), MailTask.shots(TASK))
        assertEquals(MailTask.REGION, MailTask.shotFor(TASK, MailTask.WHATSAPP))
        assertEquals(MailTask.FULL, MailTask.shotFor(TASK, MailTask.KEEP_NOTE))
        assertEquals("mail-to-subject", MailTask.shotName(TASK, MailTask.REGION))
        assertEquals("test_mail-maya", MailTask.shotName(TASK, MailTask.FULL))
        val keys = MailTask.wanted(TASK).map { it.key }
        assertEquals(listOf(MailTask.K_COMPOSE, MailTask.K_REGION, MailTask.K_WHATSAPP, MailTask.K_FULL, MailTask.K_KEEP, MailTask.K_SEND), keys)
        val c = TaskChecklist.build(TASK, MailTask.wanted(TASK))
        assertTrue(c.part(MailTask.K_FULL)!!.todo.contains("whole mail"))
        assertTrue(c.part(MailTask.K_KEEP)!!.todo, c.part(MailTask.K_KEEP)!!.todo.contains("with the picture test_mail-maya"))
        assertTrue(c.part(MailTask.K_WHATSAPP)!!.todo, c.part(MailTask.K_WHATSAPP)!!.todo.contains("mail-to-subject"))
    }

    @Test
    fun ag1_r32_oneScreenshotTasks_readAsBefore() {
        val t = PhoneTest21MailTest.TASK
        assertEquals(listOf(MailTask.REGION, MailTask.WHATSAPP, MailTask.KEEP_NOTE), MailTask.before(t))
        assertEquals(MailTask.REGION, MailTask.shotFor(t, MailTask.KEEP_NOTE))
        assertEquals("test_mail-maya", MailTask.shotName(t, MailTask.REGION))
        assertEquals(listOf("Saved the Keep note \"test_mail-maya\".", "Sent the screenshot to big friend on WhatsApp."),
            MailTask.wanted(t).filter { it.key == MailTask.K_KEEP || it.key == MailTask.K_WHATSAPP }.map { it.doneText }.sorted())
    }

    // ------------------------------------------------------------------ 2. the order: Send first unless the task says otherwise

    @Test
    fun ag1_r32_sendFirst_isTheDefault_unlessTheTaskSaysTheSharesComeFirst() {
        assertTrue(MailTask.sendFirst(TASK))
        assertFalse(MailTask.sharesFirst(TASK)) // ("Before sending, take a screenshot" says when the picture is taken)
        assertEquals(listOf(MailTask.K_COMPOSE, MailTask.K_REGION, MailTask.K_FULL, MailTask.K_SEND, MailTask.K_WHATSAPP, MailTask.K_KEEP),
            MailTask.ownOrder(TASK))
        assertEquals(listOf(MailTask.K_COMPOSE, MailTask.K_REGION, MailTask.K_SEND, MailTask.K_WHATSAPP, MailTask.K_KEEP),
            MailTask.ownOrder(PhoneTest21MailTest.TASK))
        assertTrue(MailTask.sharesFirst(SHARES_FIRST))
        assertFalse(MailTask.sendFirst(SHARES_FIRST))
        assertEquals(listOf(MailTask.K_COMPOSE, MailTask.K_REGION, MailTask.K_FULL, MailTask.K_WHATSAPP, MailTask.K_KEEP, MailTask.K_SEND),
            MailTask.ownOrder(SHARES_FIRST))
        for (t in listOf("Send the mail only after the picture is on WhatsApp", "Do not send it until big friend has the picture",
            "The screenshot must be shared before sending", "Only after you save the note, send the mail"))
            assertTrue(t, MailTask.sharesFirst(t))
    }

    @Test
    fun ag1_r32_ownRun_onlyForTasksMayaUnderstandsWhole() {
        assertEquals(listOf(MailTask.K_COMPOSE, MailTask.K_SEND),
            MailTask.ownOrder("Send a mail to kris@example.com with subject Hello and body see you at 5"))
        assertNull(MailTask.ownOrder("Email kris@example.com about the meeting tomorrow")) // (no subject or words: the model writes them)
        assertNull(MailTask.ownOrder("Draft a mail to kris@example.com with subject Hi and body hello"))
        assertNull(MailTask.ownOrder("Send a mail to kris@example.com with subject Hi and body hello, then call big friend"))
        assertNull(MailTask.ownOrder("Send a mail to kris@example.com with subject Hi and body hello. Then send the mail and text big friend."))
    }

    // ------------------------------------------------------------------ the pretend phone

    private class Phone(var screen: String) {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return screen
            return on[n]?.invoke(a) ?: "ok"
        }
        fun count(n: String) = calls.count { it.first == n }
        fun presses(b: String) = calls.count { it.first == "press" && it.second.optString("button") == b }
        fun index(n: String) = calls.indexOfFirst { it.first == n }
        fun indexOfTap(id: Int, after: Int = 0) = calls.withIndex().indexOfFirst { (i, c) -> i >= after && c.first == "tap" && c.second.optInt("element", -1) == id }
    }

    private class Fake : LitePhone {
        override fun contacts(name: String) = listOf("big friend" to "98765 43210").filter { it.first.contains(name, true) }
        override fun international(number: String): String? = "+91" + number.filter { it.isDigit() }.takeLast(10)
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?) = Direct(Direct.Status.DONE)
    }

    private class Run(val agent: LiteAgent, val events: List<JSONObject>, val asked: Int) {
        val result: String get() = events.last { it.getString("type") == "result" }.getString("result")
        fun steps(): List<String> = events.filter { it.optString("type") == "maya_step" }.map { it.optString("text") }
    }

    private fun run(p: Phone, task: String, answers: List<String> = emptyList(), own: Boolean = true): Run {
        val q = ArrayDeque(answers)
        val events = mutableListOf<JSONObject>()
        var asked = 0
        val model = { _: List<Pair<String, String>> -> asked++; q.removeFirstOrNull() ?: """{"action":"done","answer":"Done. Primary Social Promotions Updates Compose."}""" }
        val a = LiteAgent("r32-" + System.nanoTime(), model, p::tool, { events += it }, { false }, phone = Fake(), cloud = true,
            sleep = {}, ownSms = own)
        a.run(task, "")
        return Run(a, events, asked)
    }

    private val gm = "com.google.android.gm"
    private val keep = "com.google.android.keep"
    private val home = "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Gmail\" @100,100 {click}"
    private val compose = """
## App window [$gm] "Gmail" (active)
[0] TextView "To" @80,445
[1] EditText "kris@example.com" vid="to" @430,445 {click edit}
[2] EditText "Test Maya" hint="Subject" vid="subject" @540,540 {click edit}
[3] EditText "$WORDS" vid="body" @540,1000 {click edit focused}
[4] ImageButton desc="Send" vid="send" @930,150 {click}
""".trimIndent()
    private val composeKeyboard = compose + "\n\n(The on-screen keyboard is open.)"
    private val inbox = "## App window [$gm] \"Gmail\" (active)\n[0] ImageButton desc=\"Open navigation drawer\" @60,150 {click}\n[1] TextView \"Primary\" @200,300"
    private val sentInbox = inbox + "\n[2] TextView \"Sent\" @300,2200"
    private val drawer = """
## App window [$gm] "Gmail" (active)
[0] TextView "Primary" @200,300 {click}
[1] TextView "Important" @200,400 {click}
[2] TextView "Starred" @200,500 {click}
[3] TextView "Drafts" @200,600 {click}
[4] TextView "Sent" @200,700 {click}
""".trimIndent()
    /** Drafts: a copy to someone else with the same subject first, then this run's (its recipient on its line). */
    private val draftsList = inbox + """
[20] TextView "Draft" @100,300
[21] TextView "Test Maya" @300,300 {click}
[22] TextView "other@example.com" @300,260
[10] TextView "Draft" @100,500
[11] TextView "Test Maya" @300,500 {click}
[12] TextView "kris@example.com" @300,460
""".trimIndent()
    private val draftsEmpty = inbox + "\n[9] TextView \"Nothing in Drafts\" @540,900"
    private val draftRead = "## App window [$gm] \"Gmail\" (active)\n[0] TextView \"Test Maya\" @300,200\n[1] TextView \"$WORDS\" @300,400\n[5] ImageButton desc=\"Edit\" @900,1800 {click}"
    private val otherCompose = compose.replace("kris@example.com", "other@example.com")
    private val preview = """
## App window [com.whatsapp] "WhatsApp" (active)
[0] TextView "big friend" @200,100
[1] EditText "Add a caption…" (hint) @300,1400 {click edit focused}
[2] ImageButton desc="Send" @650,1400 {click}
""".trimIndent()
    private val chat = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n[1] EditText \"Message\" (hint) @300,1400 {click edit}"
    private fun keepEditor(picture: Boolean, titled: Boolean) = "## App window [$keep] \"Keep Notes\" (active)\n" +
        (if (titled) "[0] EditText \"test_mail-maya\" hint=\"Title\" @540,300 {click edit}" else "[0] EditText \"Title\" (hint) @540,300 {click edit}") +
        "\n[1] EditText \"Note\" (hint) @540,500 {click edit}" + (if (picture) "\n[2] ImageView vid=\"image\" @540,900" else "")
    private val keepList = "## App window [$keep] \"Keep Notes\" (active)\n[0] TextView \"test_mail-maya\" @300,500 {click}"

    /**
     * The pretend Narzo: Gmail keeps Maya's mail in a task of its own (Gmail's icon opens the inbox, Recents leads
     * nowhere); Back on the mail closes it and Gmail keeps it in Drafts ([notice]: its "Draft saved" shows; [inDrafts]:
     * the draft is in the Drafts list). [keepPicture]: Keep's note screen shows the picture.
     */
    private fun wire(p: Phone, notice: Boolean = true, inDrafts: Boolean = true, keepPicture: Boolean = true) {
        var parked = false
        var sent = false
        p.on["compose_mail"] = { p.screen = composeKeyboard; "Opened a new mail in Gmail." }
        p.on["save_screenshot_region"] = { "Took a screenshot of part of the screen. file: Pictures/Maya/$CROP share name: $CROP" }
        p.on["save_screenshot"] = { "Took a screenshot. share name: $FULL" }
        p.on["share_image"] = { p.screen = preview; "Opened WhatsApp with the screenshot." }
        p.on["keep_note_image"] = { p.screen = keepEditor(keepPicture, false); "Opened Google Keep with the picture. Not saved yet." }
        p.on["type_text"] = { a -> if (p.screen == keepEditor(keepPicture, false) && a.optString("text") == "test_mail-maya") p.screen = keepEditor(keepPicture, true); "Typed." }
        p.on["press"] = { a ->
            when (a.optString("button")) {
                "recents" -> p.screen = "## App window [com.android.launcher] \"Recents\" (active)\n[0] TextView \"Keep Notes\" @540,300"
                else -> p.screen = when (p.screen) {
                    composeKeyboard -> compose
                    compose -> { parked = true; if (notice) "$home\n[9] TextView \"Draft saved\" @540,2000" else home }
                    keepEditor(keepPicture, true), keepEditor(keepPicture, false) -> keepList
                    preview -> chat
                    drawer -> inbox
                    else -> p.screen
                }
            }
            "Pressed."
        }
        p.on["open_app"] = { a -> if (a.optString("app").contains("Gmail", true)) p.screen = inbox; "Opened." }
        p.on["find"] = { "Found." }
        p.on["tap"] = { a ->
            val id = a.optInt("element", -1)
            p.screen = when {
                p.screen == preview -> chat
                (p.screen == compose || p.screen == composeKeyboard) && id == 4 -> { sent = true; sentInbox }
                p.screen.contains("Open navigation drawer") && !p.screen.contains("Test Maya") && id == 0 -> drawer
                p.screen == draftsList && id == 0 -> drawer
                p.screen == draftsEmpty && id == 0 -> drawer
                p.screen == drawer && id == 0 -> inbox
                p.screen == drawer && id == 3 -> if (inDrafts && parked && !sent) draftsList else draftsEmpty
                p.screen == draftsList && id == 11 -> draftRead
                p.screen == draftsList && id == 21 -> otherCompose
                p.screen == draftRead && id == 5 -> compose
                else -> p.screen
            }
            "Tapped."
        }
    }

    // ------------------------------------------------------------------ the run-27 task, send first (the default)

    @Test
    fun ag1_r32_run27_sendFirst_twoFiles_mailSentBeforeTheShares_noRecents_noModel() {
        val p = Phone(home)
        wire(p)
        val r = run(p, TASK)
        val log = p.calls.filter { it.first != "read_screen" }.joinToString("\n") { it.first + " " + it.second }
        assertEquals(log, 0, r.asked) // (Maya's own steps: no model step at all)
        assertTrue(r.result, r.agent.mailWent)
        assertEquals(log, 1, p.count("compose_mail"))
        assertEquals(log, 0, p.presses("recents"))
        assertEquals(log, 1, p.count("save_screenshot_region"))
        assertEquals(log, 1, p.count("save_screenshot"))
        // the crop goes to WhatsApp, the whole mail to Keep
        assertEquals(CROP, p.calls.first { it.first == "share_image" }.second.optString("name"))
        assertEquals(FULL, p.calls.first { it.first == "keep_note_image" }.second.optString("name"))
        // both pictures taken while the mail was open, Send before the shares
        val sendTap = p.indexOfTap(4)
        assertTrue(log, p.index("save_screenshot") < sendTap && p.index("save_screenshot_region") < sendTap)
        assertTrue(log, sendTap < p.index("share_image") && sendTap < p.index("keep_note_image"))
        // the keyboard was put away before the whole mail's picture (one Back, and the mail stayed open)
        val back = p.calls.indexOfFirst { it.first == "press" && it.second.optString("button") == "back" }
        assertTrue(log, back in 0 until p.index("save_screenshot"))
        val lines = r.result.lines()
        assertEquals(r.result, listOf(
            "\u2713 Wrote the mail to kris@example.com in Gmail (To, subject and words filled in).",
            "\u2713 Took the screenshot of only the To and subject lines (mail-to-subject).",
            "\u2713 Took the screenshot of the whole mail with its words (test_mail-maya).",
            "\u2713 Sent the mail to kris@example.com from Gmail.",
            "\u2713 Sent the screenshot mail-to-subject to big friend on WhatsApp.",
            "\u2713 Saved the Keep note \"test_mail-maya\" with the picture test_mail-maya.",
        ), lines.filter { it.startsWith("\u2713") || it.startsWith("\u2717") || it.startsWith("?") })
        // 4. the summary ends with the checklist: no page text after it
        assertTrue(r.result, r.result.trimEnd().endsWith("with the picture test_mail-maya."))
        assertFalse(r.result, r.result.contains("Primary Social"))
    }

    @Test
    fun ag1_r32_keepNoteWithoutItsPicture_isNotCalledDone() {
        val p = Phone(home)
        wire(p, keepPicture = false)
        val r = run(p, TASK)
        assertTrue(r.result, r.result.contains("? Keep note \"test_mail-maya\" not saved: it may have gone, but Maya couldn't confirm it (" +
            LiteAgent.KEEP_NO_PICTURE + ")."))
        assertFalse(r.result, r.result.contains("\u2713 Saved the Keep note"))
    }

    // ------------------------------------------------------------------ 1. shares first: the mail kept in Drafts, back from Drafts

    @Test
    fun ag1_r32_sharesFirst_mailKeptAsDraft_thenOpenedFromDrafts_checked_sent_gmailBackOnPrimary() {
        val p = Phone(home)
        wire(p, notice = true)
        val r = run(p, SHARES_FIRST)
        val log = p.calls.filter { it.first != "read_screen" }.joinToString("\n") { it.first + " " + it.second }
        assertEquals(log, 0, r.asked)
        assertTrue(log + "\n" + r.result, r.agent.mailWent)
        assertEquals(log, 1, p.count("compose_mail")) // (never a second mail)
        assertEquals(log, 0, p.presses("recents"))
        assertTrue(r.steps().toString(), r.steps().any { it.startsWith("Closed the mail in Gmail; Gmail keeps it in Drafts") })
        // the shares before Send, then the draft by its subject AND recipient (not the copy to other@example.com)
        val sendTap = p.indexOfTap(4)
        assertTrue(log, p.index("share_image") < sendTap && p.index("keep_note_image") < sendTap)
        assertTrue(log, p.indexOfTap(11) in 0 until sendTap)
        assertEquals(log, -1, p.indexOfTap(21))
        assertTrue(log, p.indexOfTap(5) in 0 until sendTap) // (Gmail's pencil on the draft opened to read)
        assertTrue(r.steps().toString(), r.steps().contains("Opened the mail again from Gmail's Drafts."))
        assertTrue(r.steps().toString(), r.steps().contains("Put Gmail back on Primary."))
        assertEquals(inbox, p.screen)
        assertTrue(r.result, r.result.contains("\u2713 Sent the mail to kris@example.com from Gmail."))
    }

    @Test
    fun ag1_r32_sharesFirst_noNotice_theDraftIsConfirmedInDrafts_beforeLeaving() {
        val p = Phone(home)
        wire(p, notice = false)
        val r = run(p, SHARES_FIRST)
        val log = p.calls.filter { it.first != "read_screen" }.joinToString("\n") { it.first + " " + it.second }
        assertTrue(log + "\n" + r.result, r.agent.mailWent)
        // (Drafts opened to see the draft before WhatsApp)
        val firstDrafts = p.indexOfTap(3)
        assertTrue(log, firstDrafts in 0 until p.index("share_image"))
        assertEquals(1, p.count("compose_mail"))
    }

    @Test
    fun ag1_r32_sharesFirst_draftNotFound_saysSo_oneRetry_noSecondMail() {
        val p = Phone(home)
        wire(p, notice = true, inDrafts = false)
        val r = run(p, SHARES_FIRST)
        val log = p.calls.filter { it.first != "read_screen" }.joinToString("\n") { it.first + " " + it.second }
        assertFalse(r.agent.mailWent)
        assertEquals(log, 1, p.count("compose_mail"))
        assertEquals(log, 2, p.calls.count { it.first == "open_app" && it.second.optString("app").contains("Gmail", true) })
        assertEquals(log, 0, p.calls.count { it.first == "tap" && it.second.optInt("element") == 4 }) // (Send never pressed)
        assertTrue(r.result, r.result.contains("\u2717 Mail not sent: " + MailTask.DRAFT_LOST + "."))
        assertTrue(r.result, r.result.contains("\u2713 Sent the screenshot mail-to-subject to big friend on WhatsApp."))
    }

    // ------------------------------------------------------------------ pure parts of the way back

    @Test
    fun ag1_r32_draftRow_bySubjectAndRecipient_draftNotice_fields_pencil() {
        val s = LiteScreen.parse(draftsList)
        assertEquals(11, MailTask.draftRow(s, "Test Maya", WORDS, "kris@example.com")!!.id)
        assertEquals(21, MailTask.draftRow(s, "Test Maya", WORDS, "other@example.com")!!.id)
        assertNull(MailTask.draftRow(LiteScreen.parse(draftsEmpty), "Test Maya", WORDS, "kris@example.com"))
        assertNull(MailTask.draftRow(LiteScreen.parse(compose), "Test Maya", WORDS, "kris@example.com")) // (never on the mail itself)
        for (w in listOf("Draft saved", "Saved as draft", "Message saved as draft", "Saved to Drafts", "Draft saved."))
            assertTrue(w, MailTask.draftSavedNotice(LiteScreen.parse("$home\n[9] TextView \"$w\" @540,2000")))
        assertFalse(MailTask.draftSavedNotice(LiteScreen.parse(inbox)))
        assertTrue(MailTask.fields(LiteScreen.parse(compose), "kris@example.com", "Test Maya", WORDS).intact)
        val f = MailTask.fields(LiteScreen.parse(otherCompose), "kris@example.com", "Test Maya", WORDS)
        assertFalse(f.intact)
        assertEquals(listOf("To"), f.wrong())
        assertFalse(MailTask.fields(LiteScreen.parse(compose.replace(WORDS, "")), "kris@example.com", "Test Maya", WORDS).body)
        assertEquals(5, MailTask.draftEditButton(LiteScreen.parse(draftRead))!!.id)
        assertTrue(LiteScreen.parse(composeKeyboard).keyboard)
        assertFalse(LiteScreen.parse(compose).keyboard)
    }

    @Test
    fun ag1_r32_keepPicture_inTheEditorAndOnTheListCard() {
        assertTrue(MailTask.keepPicture(LiteScreen.parse(keepEditor(picture = true, titled = true))))
        assertFalse(MailTask.keepPicture(LiteScreen.parse(keepEditor(picture = false, titled = true))))
        val card = keepList + "\n[1] ImageView desc=\"Image\" @300,300"
        assertTrue(MailTask.keepCardPicture(LiteScreen.parse(card), "test_mail-maya"))
        assertFalse(MailTask.keepCardPicture(LiteScreen.parse(keepList), "test_mail-maya"))
    }

    // ------------------------------------------------------------------ 4. no page text in the summary

    @Test
    fun ag1_r32_summaryReasons_haveNoScreenText_andScreenWordsAreNoSentences() {
        val junky = "Send was tapped, but Gmail still showed the mail\n## App window [com.google.android.gm] \"Gmail\" (active)\n[4] ImageButton desc=\"Send\" @930,150 {click}"
        assertEquals("Send was tapped, but Gmail still showed the mail", StepLedger.tidyWhy(junky))
        assertEquals("Couldn't find it", StepLedger.tidyWhy("Couldn't find it [3] TextView \"Primary\" @200,300"))
        val c = TaskChecklist.build(TASK, MailTask.wanted(TASK))
        c.mark(MailTask.K_SEND, TaskChecklist.State.FAILED, junky)
        val line = c.summary(all = false).first { it.contains("Mail not sent") }
        assertEquals("\u2717 Mail not sent: Send was tapped, but Gmail still showed the mail.", line)
        assertTrue(StepLedger.junk("Primary Social Promotions Updates Compose"))
        assertTrue(StepLedger.junk("[0] TextView \"Primary\" @200,300"))
        assertFalse(StepLedger.junk("The weather in Madurai is 31 degrees and sunny."))
        assertEquals("", StepLedger.extras("Primary Social Promotions Updates Compose."))
    }
}
