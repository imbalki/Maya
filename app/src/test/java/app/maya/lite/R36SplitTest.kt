package app.maya.lite

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r36 (phone run 29, Narzo 20, DeepSeek V4.1 Flash): 12 of 17 tests failed with one cause: every 4-5 step task logged
 * "The steps couldn't be used (the answer couldn't be read as JSON)" twice: the planner's answer was capped at 1,200
 * tokens and cut off. The model's free loop then shared the To+subject crop before sending, never kept the draft,
 * searched Drafts while the mail was still open, and the summary said the draft was lost; a Hinglish task ended on a
 * leaked instruction; "screnshot" was read as an app's name. Each is reproduced first, then fixed.
 */
class R36SplitTest {
    companion object {
        const val TO = R34SplitTest.TO
        val D1 = R34SplitTest.D1
        val D2 = R34SplitTest.D2

        /** The planner's D1 split, compact (no empty fields), as the new prompt asks. */
        val COMPACT_D1 = """{"steps":[{"id":"s1","app":"gmail","action":"compose_mail","fields":{"to":"$TO","subject":"Test Maya 2","body":"second test on the way"}},""" +
            """{"id":"s2","app":"gmail","action":"screenshot_crop","fields":{"crop_target":"the To address and subject line"},"depends_on":["s1"]},""" +
            """{"id":"s3","app":"whatsapp","action":"whatsapp_send_picture","fields":{"contact":"big friend","picture_ref":"s2"},"depends_on":["s2"]},""" +
            """{"id":"s4","app":"gmail","action":"screenshot_full","fields":{"crop_target":"the mail showing its content"},"depends_on":["s1"]},""" +
            """{"id":"s5","app":"keep","action":"keep_note","fields":{"title":"test_mail-maya2","picture_ref":"s4"},"depends_on":["s4"]},""" +
            """{"id":"s6","app":"gmail","action":"send_mail","depends_on":["s1"]}]}"""

        /** Run 29's answer: the split cut off at the answer limit, inside the fourth step. */
        val CUT_D1 = R34SplitTest.PLAN_D1.substring(0, R34SplitTest.PLAN_D1.indexOf("screenshot_full") + 20)

        /** Cut off inside the last step (send_mail): every step before it whole. */
        val CUT_BEFORE_SEND = COMPACT_D1.substring(0, COMPACT_D1.indexOf("\"s6\"") + 10)

        /** Cut off right after the last step closed (only the closing brackets missing). */
        val CUT_AT_END = COMPACT_D1.dropLast(2)
    }

    @After
    fun clean() {
        for (t in listOf(D1, D2)) TaskSplit.release(t)
    }

    // ------------------------------------------------------------------ the failure, reproduced first

    @Test
    fun r36_run29_cutOffAnswer_wasNotReadable_andTheCapWas1200() {
        // (the old cap: a 6-step split with every field written out is longer than 1,200 tokens' worth of room)
        assertEquals(1200, CloudModel.MAX_TOKENS)
        assertNull(TaskSplit.parse(CUT_D1)?.takeIf { it.steps.size >= 6 })
        assertTrue(TaskSplit.cutOff(CUT_D1))
        assertFalse(TaskSplit.cutOff(R34SplitTest.PLAN_D1))
        assertFalse(TaskSplit.cutOff("no json here"))
    }

    // ------------------------------------------------------------------ 1. the split's answer size

    @Test
    fun r36_1_plannerHasRoom_4096_inTheRequest_andTheFinishReasonIsRead() {
        assertEquals(4096, CloudModel.PLANNER_MAX_TOKENS)
        assertEquals(4096, JSONObject(CloudModel.body("deepseek/deepseek-v4.1-flash", listOf("user" to "x"), true, CloudModel.PLANNER_MAX_TOKENS)).getInt("max_tokens"))
        var why: String? = null
        val text = CloudModel.readStream(sequenceOf(
            """data: {"choices":[{"delta":{"content":"{\"steps\":["}}]}""",
            """data: {"choices":[{"delta":{"content":""},"finish_reason":"length"}]}""",
            "data: [DONE]",
        ), {}, { why = it })
        assertEquals("{\"steps\":[", text)
        assertEquals("length", why)
        assertEquals("stop", CloudModel.finishOf("""{"choices":[{"message":{"content":"{}"},"finish_reason":"stop"}]}"""))
        assertNull(CloudModel.finishOf("""{"choices":[{"message":{"content":"{}"}}]}"""))
    }

    @Test
    fun r36_1_compactSchema_promptAsksForNoEmptyFields_andShortKeysRead() {
        assertTrue(TaskSplit.SYSTEM.contains("Leave out every field that doesn't apply"))
        val s = TaskSplit.parse(COMPACT_D1)!!
        assertEquals(emptyList<String>(), TaskSplit.validate(D1, s))
        assertEquals(6, s.steps.size)
        // short keys: "act" for the action, "f" for the fields, "dep" for depends_on
        val short = TaskSplit.parse("""{"steps":[{"id":"s1","act":"sms_send","f":{"contact":"big friend","text":"hi"}},{"id":"s2","act":"call","f":{"contact":"Amma"},"dep":["s1"]}]}""")!!
        assertEquals(listOf(TaskSplit.Action.SMS_SEND, TaskSplit.Action.CALL), short.steps.map { it.action })
        assertEquals("hi", short.steps[0].fields.text)
        assertEquals(listOf("s1"), short.steps[1].dependsOn)
    }

    @Test
    fun r36_1_cutOffAtTheEnd_repaired_oneRequest() {
        var calls = 0
        val res = TaskSplit.ask(D1, "") { calls++; CUT_AT_END }
        assertEquals(1, calls)
        assertNotNull(res.split)
        assertEquals(6, res.split!!.steps.size)
    }

    @Test
    fun r36_1_cutOffBeforeSend_repairedSplitLacksSend_reAskedShorter_once() {
        assertEquals(5, TaskSplit.repaired(CUT_BEFORE_SEND)!!.steps.size)
        assertTrue(TaskSplit.validate(D1, TaskSplit.repaired(CUT_BEFORE_SEND)!!).any { it.contains("send_mail") })
        val asked = mutableListOf<List<Pair<String, String>>>()
        val res = TaskSplit.ask(D1, "") { m -> asked += m; if (asked.size == 1) CUT_BEFORE_SEND else COMPACT_D1 }
        assertEquals(2, res.requests)
        assertNotNull(res.split)
        assertTrue(asked[1].last().second.contains(TaskSplit.SHORTER))
    }

    @Test
    fun r36_1_cutOffTwice_saysCutOff_notJson() {
        val res = TaskSplit.ask(D1, "") { "{\"steps\":[{\"id\":\"s1\",\"ap" }
        assertNull(res.split)
        assertEquals(2, res.requests)
        assertEquals(TaskSplit.CUT_OFF, res.errors.first())
        // (an answer with no JSON at all is still "couldn't be read")
        assertEquals(TaskSplit.NOT_JSON, TaskSplit.ask(D1, "") { "Sorry, I can't." }.errors.first())
    }

    // ------------------------------------------------------------------ 2. the mail run without the planner's split

    @Test
    fun r36_2_mailWords_d1_sameStepsAsThePlanner_sentenceBounded_sendFirst() {
        val s = MailWords.split(D1)!!
        assertEquals(listOf(TaskSplit.Action.COMPOSE_MAIL, TaskSplit.Action.SCREENSHOT_CROP, TaskSplit.Action.WHATSAPP_SEND_PICTURE,
            TaskSplit.Action.SCREENSHOT_FULL, TaskSplit.Action.KEEP_NOTE, TaskSplit.Action.SEND_MAIL), s.steps.map { it.action })
        val c = s.steps[0].fields
        assertEquals(TO, c.to)
        assertEquals("Test Maya 2", c.subject)
        // (run 28's word rule took the rest of the task as the words)
        assertEquals("second test on the way", c.body)
        assertEquals("the To address and subject line", s.steps[1].fields.cropTarget)
        assertEquals("big friend", s.steps[2].fields.contact)
        assertEquals("s2", s.steps[2].fields.pictureRef)
        assertEquals("s4", s.steps[4].fields.pictureRef)
        assertEquals("test_mail-maya2", s.steps[4].fields.title)
        assertEquals(emptyList<String>(), TaskSplit.validate(D1, s))
        assertEquals(TaskSplit.Route.MAIL, TaskSplit.route(s))
        TaskSplit.activate(D1, s)
        assertEquals(listOf(MailTask.K_COMPOSE, MailTask.K_REGION, MailTask.K_FULL, MailTask.K_SEND, MailTask.K_WHATSAPP, MailTask.K_KEEP),
            MailTask.ownOrder(D1))
    }

    @Test
    fun r36_2_mailWords_d2_dontSendUntil_sharesBeforeSend() {
        val s = MailWords.mailRun(D2)!!
        TaskSplit.activate(D2, s)
        assertEquals(listOf(MailTask.K_COMPOSE, MailTask.K_REGION, MailTask.K_WHATSAPP, MailTask.K_FULL, MailTask.K_KEEP, MailTask.K_SEND).toSet(),
            MailTask.ownOrder(D2)!!.toSet())
        val o = MailTask.ownOrder(D2)!!
        assertTrue(o.indexOf(MailTask.K_SEND) > o.indexOf(MailTask.K_WHATSAPP) && o.indexOf(MailTask.K_SEND) > o.indexOf(MailTask.K_KEEP))
    }

    @Test
    fun r36_2_mailWords_otherWordings_andWhatItLeavesToTheModel() {
        val t1 = "Send an email to $TO with subject \"Hello there\" and body \"Meet at 5. Then call me\". Take a screenshot of the mail " +
            "showing its content and save it in Google Keep titled mail copy."
        val s1 = MailWords.mailRun(t1)!!
        assertEquals("Meet at 5. Then call me", s1.steps[0].fields.body) // (quoted words as typed, whatever they say)
        assertEquals("mail copy", s1.steps.first { it.action == TaskSplit.Action.KEEP_NOTE }.fields.title)
        assertEquals(TaskSplit.Action.SCREENSHOT_FULL, s1.steps[1].action)
        // an SMS or a call is no part of Maya's own mail run: the planner's or the model's
        assertNull(MailWords.split("Write a mail to $TO with subject Hi and body test, then send an SMS to big friend saying done. Then send the mail."))
        // no address typed: nothing read
        assertNull(MailWords.split("Write a mail to Kris with subject Hi and body test and send it."))
    }

    @Test
    fun r36_2_splitCutOffTwice_d1_runsAsMayasOwnMailRun_sendFirst_neverTheModelsLoop() {
        val p = Phone(home)
        p.on[QuickTools.MAIL] = { a -> p.screen = compose(a.optString("subject"), a.optString("text")); "Opened a new mail." }
        p.on[QuickTools.REGION] = { "ERROR: no picture" }
        val r = run(p, D1, listOf(CUT_D1, CUT_D1.take(200)))
        assertEquals(2, r.planner)
        assertEquals(0, r.model)
        assertTrue(r.steps().joinToString("\n"), r.steps().any { it.contains("Maya read the mail's steps from your words") })
        val plan = r.steps().first { it.startsWith("Maya's plan:") }
        assertTrue(plan, plan.indexOf("sent from Gmail") < plan.indexOf("WhatsApp"))
        val mail = p.calls.first { it.first == QuickTools.MAIL }.second
        assertEquals("Test Maya 2", mail.optString("subject"))
        assertEquals("second test on the way", mail.optString("text"))
        // (the crop failed here: nothing shared, nothing sent, and the summary says so)
        assertEquals(-1, p.index("share_image"))
        assertTrue(r.result, r.result.contains("\u2717 Mail not sent"))
    }

    @Test
    fun r36_2_modelLoop_leavingTheMailForWhatsApp_keepsItInDraftsFirst_thenSendBringsItBack() {
        // (a Hinglish mail task the words can't read whole and a planner whose answers can't be read: the model's loop)
        val task = "Gmail kholo aur $TO ko mail likho subject Hello 36 body test 36 aur To line ka screenshot lo, big friend ko WhatsApp pe bhejo, phir mail bhejo."
        assertNull(MailWords.mailRun(task))
        val p = Phone(home)
        val draftsRow = "## App window [$gm] \"Drafts\" (active)\n[0] TextView \"Drafts\" @200,100\n[1] TextView \"Hello 36\" desc=\"Draft, $TO, Hello 36, test 36\" @300,400 {click}"
        val inbox = "## App window [$gm] \"Primary\" (active)\n[0] ImageButton desc=\"Open navigation drawer\" @60,100 {click}\n[1] TextView \"Primary\" @200,100"
        val drawer = "## App window [$gm] \"Gmail\" (active)\n[0] TextView \"Primary\" @200,300 {click}\n[1] TextView \"Drafts\" @200,600 {click}\n[2] TextView \"Sent\" @200,700 {click}\n[3] TextView \"Inbox\" @200,400 {click}"
        var drafted = false
        p.on[QuickTools.MAIL] = { _ -> p.screen = compose("Hello 36", "test 36"); "Opened a new mail." }
        p.on[QuickTools.PRESS] = { _ ->
            if (p.screen.contains("desc=\"Send\" vid=\"send\"")) {
                drafted = true
                p.screen = inbox + "\n[2] TextView \"Draft saved\" @540,1800"
            }
            "Pressed back."
        }
        p.on[QuickTools.REGION] = { "Took a screenshot of part of the screen. share name: Maya_r36.jpg" }
        p.on["share_image"] = { p.screen = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100"; "Sent on WhatsApp." }
        p.on[QuickTools.OPEN_APP] = { a -> if (a.optString("app").contains("Gmail", true)) p.screen = inbox; "Opened." }
        p.on[QuickTools.TAP] = { a ->
            val el = a.optInt("element", -1)
            p.screen = when {
                p.screen.startsWith("## App window [$gm] \"Primary\"") && el == 0 -> drawer
                p.screen == drawer && el == 1 -> draftsRow
                p.screen == draftsRow && el == 1 -> compose("Hello 36", "test 36")
                else -> p.screen
            }
            "Tapped."
        }
        val answers = ArrayDeque(listOf(
            """{"action":"compose_mail","to":"$TO","subject":"Hello 36","text":"test 36"}""",
            """{"action":"screenshot_region","items":["To"],"name":"to_line"}""",
            """{"action":"send_screenshot","contact":"big friend","file":"to_line"}""",
            """{"action":"send_mail"}""",
            """{"action":"done","answer":"Done."}""",
        ))
        val events = mutableListOf<JSONObject>()
        val a = LiteAgent("r36-loop", { _ -> answers.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }, p::tool, { events += it }, { false },
            phone = Fake(), cloud = true, now = { 1_766_400_000_000L }, sleep = {}, clockText = { "3:33 PM" }, ownSms = true,
            planner = { _ -> "Sorry." }, plannerName = "test/planner")
        a.run(task, "")
        // the mail was closed (Gmail's draft) before WhatsApp, not left open
        val back = p.index(QuickTools.PRESS)
        val share = p.index("share_image")
        assertTrue("back $back share $share " + p.calls.map { it.first } + events.map { it.optString("text") }, back in 0 until share)
        assertTrue(drafted)
        assertTrue(events.any { it.optString("text").contains("Gmail keeps it in Drafts") })
        // send_mail brought the same mail back from Drafts (the draft's row), never a second compose
        assertEquals(1, p.calls.count { it.first == QuickTools.MAIL })
        assertTrue(p.calls.map { it.first }.toString() + events.map { it.optString("text") }, events.any { it.optString("text") == "Opened the mail again from Gmail's Drafts." })
    }

    // ------------------------------------------------------------------ 3. honest summaries

    @Test
    fun r36_3_lostOnlyWhenLookedEverywhere() {
        assertEquals(MailTask.NOT_BACK, MailTask.lostWords(parked = true, composeChecked = false, draftsLooked = true))
        assertEquals(MailTask.NOT_BACK, MailTask.lostWords(parked = true, composeChecked = true, draftsLooked = false))
        assertEquals(MailTask.DRAFT_LOST, MailTask.lostWords(parked = true, composeChecked = true, draftsLooked = true))
        assertEquals(MailTask.LOST, MailTask.lostWords(parked = false, composeChecked = true, draftsLooked = true))
        assertFalse(MailTask.NOT_BACK.contains("Drafts"))
    }

    @Test
    fun r36_3_internalTextIsNeverTheUsersMessage() {
        // run 29's Hinglish task: the model's done answer was Maya's own instruction to it
        val leak = "Mail bhej diya gaya hai.\nNot done: the mail isn't sent yet. Use send_mail, or use done and say why you can't.\n" +
            "BLOCKED by Maya: the task says to do this before sending the mail: screenshot\n{\"action\":\"send_mail\"}\nI should now press Send."
        assertEquals("Mail bhej diya gaya hai.", SummaryText.clean(leak))
        assertEquals("", SummaryText.clean("Next before sending: the screenshot sent to big friend on WhatsApp."))
        assertEquals("", SummaryText.clean("```json\n{\"steps\":[]}\n```"))
        assertEquals("", SummaryText.clean("You are Maya, an assistant that uses the user's Android phone.\nRules:\n- After each action you get the screen"))
        // plain sentences stay, in any language
        assertEquals("The price is 79,900 at Croma.", SummaryText.clean("The price is 79,900 at Croma."))
        assertEquals("Haan, ho gaya. Big friend ko bhej diya.", SummaryText.clean("Haan, ho gaya. Big friend ko bhej diya."))
    }

    @Test
    fun r36_3_doneAnswerWithAnInstruction_theFinalMessageHasNoneOfIt() {
        val events = mutableListOf<JSONObject>()
        val p = Phone(home)
        LiteAgent("r36-leak", { _ -> """{"action":"done","answer":"Kal ka mausam saaf rahega.\nBLOCKED by Maya: use done and say so."}""" },
            p::tool, { events += it }, { false }, phone = Fake(), cloud = true, now = { 1_766_400_000_000L }, sleep = {}, clockText = { "3:33 PM" })
            .run("kal ka mausam kaisa rahega?", "")
        val result = events.last { it.getString("type") == "result" }.getString("result")
        assertTrue(result, result.startsWith("Kal ka mausam saaf rahega."))
        assertFalse(result, result.contains("BLOCKED") || result.contains("use done"))
    }

    // ------------------------------------------------------------------ 4. typos

    @Test
    fun r36_4_misspelledAppAndActionWords_readAsMeant_quotedWordsKept() {
        assertEquals("Take a screenshot and send it on WhatsApp, then Gmail it", TaskWords.normalize("Take a screnshot and send it on watsapp, then gmal it"))
        assertEquals("two screenshots to big friend on WhatsApp", TaskWords.normalize("two screnshots to big friend on wats app"))
        assertEquals("a Google Keep note", TaskWords.normalize("a googel keep note"))
        assertEquals("send an email", TaskWords.normalize("sned an emial"))
        // the user's quoted words, and real words, as typed
        assertEquals("send \"screnshot test\" to Gail, whatsup", TaskWords.normalize("send \"screnshot test\" to Gail, whatsup"))
        assertEquals("Write a message to my mail", TaskWords.normalize("Write a message to my mail"))
        assertFalse(TaskWords.misspelled(D1))
        assertTrue(TaskWords.misspelled("take a screnshot"))
        // the gate sees the words as meant
        assertTrue(TaskSplit.multiStep(TaskWords.normalize("Write a gmal to $TO with subject Hi and body ok. Take a screnshot of only the To line and send it to big friend on watsapp. Then send the mail.")))
    }

    @Test
    fun r36_4_typoTask_thePlannerReadsTheWordsAsMeant_neverAnAppCalledScrenshot() {
        val typo = D1.replace("Take a screenshot", "Take a screnshot").replace("WhatsApp", "watsapp")
        val seen = mutableListOf<String>()
        val p = Phone(home)
        p.on[QuickTools.MAIL] = { a -> p.screen = compose(a.optString("subject"), a.optString("text")); "Opened a new mail." }
        p.on[QuickTools.REGION] = { "ERROR: no picture" }
        val events = mutableListOf<JSONObject>()
        LiteAgent("r36-typo", { _ -> """{"action":"done","answer":"Done."}""" }, p::tool, { events += it }, { false },
            phone = Fake(), cloud = true, now = { 1_766_400_000_000L }, sleep = {}, clockText = { "3:33 PM" },
            planner = { m -> seen += m.last().second; COMPACT_D1 }, plannerName = "test/planner", ownSms = true).run(typo, "")
        assertTrue(seen.first(), seen.first().contains("Take a screenshot") && seen.first().contains("WhatsApp"))
        assertFalse(seen.first().contains("screnshot"))
        assertEquals(-1, p.index(QuickTools.OPEN_APP) { it.optString("app").contains("scren", true) })
        assertTrue(events.any { it.optString("text").startsWith("Planned with test/planner") })
    }

    // ------------------------------------------------------------------ the pretend phone (as R34SplitTest's)

    private class Fake : LitePhone {
        override fun contacts(name: String) = listOf("big friend" to "98765 43210").filter { it.first.contains(name, true) }
        override fun international(number: String): String? = "+91" + number.filter { it.isDigit() }.takeLast(10)
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?): Direct = Direct(Direct.Status.DONE)
    }

    private val gm = "com.google.android.gm"
    private val home = "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Gmail\" @100,100 {click}"

    private class Phone(var screen: String) {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return screen
            return on[n]?.invoke(a) ?: "ok"
        }
        fun index(n: String, after: Int = 0, test: (JSONObject) -> Boolean = { true }) =
            calls.withIndex().indexOfFirst { (i, c) -> i >= after && c.first == n && test(c.second) }
    }

    private class Run(val events: List<JSONObject>, val model: Int, val planner: Int) {
        val result: String get() = events.last { it.getString("type") == "result" || it.getString("type") == "maya_error" }.let { it.optString("result", it.optString("text")) }
        fun steps(): List<String> = events.filter { it.optString("type") == "maya_step" }.map { it.optString("text") }
    }

    private fun run(p: Phone, task: String, plans: List<String>): Run {
        val q = ArrayDeque(plans)
        val events = mutableListOf<JSONObject>()
        var model = 0
        var planner = 0
        val a = LiteAgent("r36-" + System.nanoTime(), { _ -> model++; """{"action":"done","answer":"Done."}""" }, p::tool, { events += it }, { false },
            phone = Fake(), cloud = true, now = { 1_766_400_000_000L }, sleep = {}, clockText = { "3:33 PM" },
            planner = { _ -> planner++; q.removeFirstOrNull() ?: error("two requests at most") }, plannerName = "test/planner", ownSms = true)
        a.run(task, "")
        return Run(events, model, planner)
    }

    private fun compose(subject: String, body: String) = """
## App window [$gm] "Gmail" (active)
[0] TextView "To" @80,445
[1] EditText "$TO" vid="to" @430,445 {click edit}
[2] EditText "$subject" hint="Subject" vid="subject" @540,540 {click edit}
[3] EditText "$body" vid="body" @540,1000 {click edit focused}
[4] ImageButton desc="Send" vid="send" @930,150 {click}
""".trimIndent()
}
