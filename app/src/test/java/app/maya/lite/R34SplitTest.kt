package app.maya.lite

import app.maya.lite.ret.Recipes
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r34 (phone run 28; owner-approved): a task of more than one step is split once by the planner model into structured
 * steps, and Maya's own code runs them. Word rules took everything after "body" / "with the text" as the content:
 * d2's mail words became the rest of the task (the plan had only write and send), e's Keep note words became the rest
 * of the task (WhatsApp was never typed in). One-step tasks keep their deterministic paths with no model request.
 */
class R34SplitTest {
    companion object {
        const val TO = "kris@example.com"

        /** d1: send-first (nothing in the words keeps the mail back). */
        const val D1 = "Open Gmail and write a mail to $TO with subject Test Maya 2 and body second test on the way. Take a screenshot " +
            "of only the To address and subject line and send it to big friend on WhatsApp, and save a screenshot of the mail showing " +
            "its content in a Google Keep note titled test_mail-maya2. Then send the mail."

        /** d2: phone run 28's task: the shares before Send. */
        const val D2 = "Open Gmail and write a mail to $TO with subject Test Maya 2 and body second test on the way. Take a screenshot " +
            "of only the To address and subject line and send it to big friend on WhatsApp, and save a screenshot of the mail showing " +
            "its content in a Google Keep note titled test_mail-maya2. Don't send the mail until both are done. Then send the mail."

        /** e: phone run 28's return task. */
        const val E = "Type the WhatsApp message Return test from Maya, please ignore to big friend but don't send it yet. First create " +
            "a Google Keep note titled Maya return test with the text return check. Then go back to WhatsApp and send the message."

        const val A = "Send an SMS to big friend saying: Test message from Maya, please ignore"
        const val B = "Send a WhatsApp message to big friend: Test message from Maya, please ignore"
        const val C = "Create a Google Keep note titled Maya test 28 with the text checklist test"

        private fun mailSteps(order: String) = """
{"steps":[
 {"id":"s1","app":"gmail","action":"compose_mail","fields":{"to":"$TO","subject":"Test Maya 2","body":"second test on the way","contact":"","text":"","title":"","picture_ref":"","crop_target":""},"depends_on":[],"must_happen_before":[]},
 {"id":"s2","app":"gmail","action":"screenshot_crop","fields":{"crop_target":"the To address and subject line"},"depends_on":["s1"],"must_happen_before":[]},
 {"id":"s3","app":"whatsapp","action":"whatsapp_send_picture","fields":{"contact":"big friend","picture_ref":"s2"},"depends_on":["s2"],"must_happen_before":[]},
 {"id":"s4","app":"gmail","action":"screenshot_full","fields":{"crop_target":"the mail showing its content"},"depends_on":["s1"],"must_happen_before":[]},
 {"id":"s5","app":"keep","action":"keep_note","fields":{"title":"test_mail-maya2","picture_ref":"s4"},"depends_on":["s4"],"must_happen_before":[]},
 {"id":"s6","app":"gmail","action":"send_mail","fields":{},"depends_on":["s1"],"must_happen_before":[]}],
 "order":[$order]}
""".trim()

        /** The planner's answer for d1 (as DeepSeek writes it: a fence and a line before it). */
        val PLAN_D1 = "Here is the split:\n```json\n" + mailSteps("") + "\n```"

        /** The planner's answer for d2: the user's "don't send until both are done" as order constraints. */
        val PLAN_D2 = mailSteps("""{"first":"s3","then":"s6","words":"Don't send the mail until both are done"},{"first":"s5","then":"s6","words":"Don't send the mail until both are done"}""")

        /** Run 28's failure, as a split: the mail's words hold the rest of the task, and nothing else is a step. */
        val PLAN_D2_POLLUTED = """
{"steps":[
 {"id":"s1","app":"gmail","action":"compose_mail","fields":{"to":"$TO","subject":"Test Maya 2","body":"second test on the way. Take a screenshot of only the To address and subject line and send it to big friend on WhatsApp, and save a screenshot of the mail showing its content in a Google Keep note titled test_mail-maya2. Don't send the mail until both are done. Then send the mail."}},
 {"id":"s2","app":"gmail","action":"send_mail","fields":{},"depends_on":["s1"]}]}
""".trim()

        val PLAN_E = """
{"steps":[
 {"id":"s1","app":"whatsapp","action":"whatsapp_type_no_send","fields":{"contact":"big friend","text":"Return test from Maya, please ignore"},"depends_on":[],"must_happen_before":["s2"]},
 {"id":"s2","app":"keep","action":"keep_note","fields":{"title":"Maya return test","text":"return check"},"depends_on":[],"must_happen_before":["s3"]},
 {"id":"s3","app":"whatsapp","action":"whatsapp_send_text","fields":{"contact":"big friend","text":"Return test from Maya, please ignore"},"depends_on":["s1"],"must_happen_before":[]}],
 "order":[{"first":"s2","then":"s3","words":"First create a Google Keep note … Then go back to WhatsApp and send the message"}]}
""".trim()

        /** Run 28's failure for e: the note's words hold the rest of the task. */
        val PLAN_E_POLLUTED = """
{"steps":[
 {"id":"s1","app":"whatsapp","action":"whatsapp_type_no_send","fields":{"contact":"big friend","text":"Return test from Maya, please ignore"}},
 {"id":"s2","app":"keep","action":"keep_note","fields":{"title":"Maya return test","text":"return check. Then go back to WhatsApp and send the message."}},
 {"id":"s3","app":"whatsapp","action":"whatsapp_send_text","fields":{"contact":"big friend","text":"Return test from Maya, please ignore"},"depends_on":["s1"]}]}
""".trim()
    }

    @After
    fun clean() {
        for (t in listOf(D1, D2, E)) TaskSplit.release(t)
    }

    private fun split(json: String): TaskSplit.Split = TaskSplit.parse(json)!!

    // ------------------------------------------------------------------ 1. the gate: one step stays as it is

    @Test
    fun r34_1_gate_oneStepTasks_stayOnTheirOwnPaths_multiStepTasksAreSplit() {
        for (t in listOf(A, B, C, "Send a mail to $TO with subject Hello and body see you at 5", "make a Keep note: Maya test 20",
            "sms big friend to let them know Test message from Maya", "open the calculator and work out 17 x 23",
            "Find the price of iPhone 17 across leading stores and send it to big friend on WhatsApp"))
            assertFalse(t, TaskSplit.multiStep(t))
        for (t in listOf(D1, D2, E, R32Test.TASK, R32Test.SHARES_FIRST, "Send an SMS to big friend saying hi, then call Amma"))
            assertTrue(t, TaskSplit.multiStep(t))
        // (the one-step paths read these tasks as before)
        assertNotNull(SmsTask.parse(A))
        assertTrue(NoteTask.keepPlain(C))
    }

    // ------------------------------------------------------------------ the word rules' failure, reproduced first

    @Test
    fun r34_run28_wordRules_tookTheRestOfTheTaskAsContent() {
        val body = MailTask.body(D2).orEmpty()
        assertTrue(body, body.contains("Take a screenshot") || body.contains("send the mail"))
        val note = NoteTask.keepNote(E)
        assertTrue(note?.body.orEmpty(), note == null || note.body.contains("WhatsApp") || note.body.contains("Then"))
    }

    // ------------------------------------------------------------------ 2. one request, a strict schema, the checks

    @Test
    fun r34_2_d1_validSplit_mailValuesFromTheSplit_sendFirst() {
        val s = split(PLAN_D1)
        assertEquals(emptyList<String>(), TaskSplit.validate(D1, s))
        assertEquals(TaskSplit.Route.MAIL, TaskSplit.route(s))
        // send-first: every screenshot while the mail is open, Send, then the shares
        assertEquals(listOf("s1", "s2", "s4", "s6", "s3", "s5"), TaskSplit.ordered(s).map { it.id })
        TaskSplit.activate(D1, s)
        assertEquals("second test on the way", MailTask.body(D1))
        assertEquals("Test Maya 2", MailTask.subject(D1))
        assertEquals(TO, MailTask.address(D1))
        assertEquals("big friend", MailTask.whatsAppContact(D1))
        assertEquals("test_mail-maya2", MailTask.keepTitle(D1))
        assertEquals(listOf("To", "Subject"), MailTask.cropItems(D1))
        assertEquals(MailTask.REGION, MailTask.shotFor(D1, MailTask.WHATSAPP))
        assertEquals(MailTask.FULL, MailTask.shotFor(D1, MailTask.KEEP_NOTE))
        assertTrue(MailTask.sendFirst(D1))
        assertEquals(listOf(MailTask.K_COMPOSE, MailTask.K_REGION, MailTask.K_FULL, MailTask.K_SEND, MailTask.K_WHATSAPP, MailTask.K_KEEP),
            MailTask.ownOrder(D1))
        TaskSplit.release(D1)
        assertTrue(MailTask.body(D1).orEmpty().contains("Take a screenshot")) // (back to the words once the run is over)
    }

    @Test
    fun r34_2_d2_dontSendUntil_isAnOrderConstraint_sharesBeforeSend() {
        val s = split(PLAN_D2)
        assertEquals(emptyList<String>(), TaskSplit.validate(D2, s))
        assertEquals(listOf("s1", "s2", "s4", "s3", "s5", "s6"), TaskSplit.ordered(s).map { it.id })
        TaskSplit.activate(D2, s)
        assertTrue(MailTask.sharesFirst(D2))
        assertFalse(MailTask.sendFirst(D2))
        assertEquals(listOf(MailTask.K_COMPOSE, MailTask.K_REGION, MailTask.K_FULL, MailTask.K_WHATSAPP, MailTask.K_KEEP, MailTask.K_SEND),
            MailTask.ownOrder(D2))
        assertEquals("second test on the way", MailTask.body(D2))
        val keys = MailTask.wanted(D2, named = true).map { it.key }
        assertEquals(6, keys.size)
        val c = TaskChecklist.build(D2, MailTask.wanted(D2, named = true))
        assertTrue(c.part(MailTask.K_KEEP)!!.todo, c.part(MailTask.K_KEEP)!!.todo.contains("test_mail-maya2"))
        assertTrue(c.part(MailTask.K_COMPOSE)!!.todo.contains(TO))
    }

    @Test
    fun r34_2_e_validSplit_ownSteps_typeKeepThenSend() {
        val s = split(PLAN_E)
        assertEquals(emptyList<String>(), TaskSplit.validate(E, s))
        assertEquals(TaskSplit.Route.OWN, TaskSplit.route(s))
        assertEquals(listOf("s1", "s2", "s3"), TaskSplit.ordered(s).map { it.id })
        assertTrue(TaskSplit.finishLast(s))
        assertEquals(listOf(TaskSplit.WA_TYPED, TaskSteps.NOTE, TaskSteps.WHATSAPP), TaskSplit.parts(s).map { it.key })
        val c = TaskChecklist.ofSplit(TaskSplit.parts(s))
        assertTrue(c.part(TaskSteps.NOTE)!!.todo, c.part(TaskSteps.NOTE)!!.todo.contains("\"return check\""))
        assertFalse(c.part(TaskSteps.NOTE)!!.todo.contains("Then go back"))
        assertEquals(Recipes.WHATSAPP, Recipes.appOfPart(TaskSplit.WA_TYPED))
        assertTrue(StepLedger.retryable(TaskSplit.WA_TYPED)) // (typing sends nothing)
    }

    @Test
    fun r34_3_unconstrained_leaveOrderPrefersNoHalfDoneWork_sendFirst() {
        // the same steps with no order from the user's words: the typed message is finished (sent) before Keep
        val free = split(PLAN_E.replace("\"must_happen_before\":[\"s2\"]", "\"must_happen_before\":[]")
            .replace("\"must_happen_before\":[\"s3\"]", "\"must_happen_before\":[]").replace(Regex(""",\s*"order":\[.*]"""), ""))
        assertTrue(free.constraints.isEmpty())
        assertEquals(listOf("s1", "s3", "s2"), TaskSplit.ordered(free).map { it.id })
        assertFalse(TaskSplit.finishLast(free))
    }

    @Test
    fun r34_2_validator_rejectsInstructionsInsideAField_andReAsksOnceWithTheErrors() {
        val bad = split(PLAN_D2_POLLUTED)
        val errors = TaskSplit.validate(D2, bad)
        assertTrue(errors.toString(), errors.any { it.contains("s1 body") && it.contains("instructions") })
        val badE = TaskSplit.validate(E, split(PLAN_E_POLLUTED))
        assertTrue(badE.toString(), badE.any { it.contains("s2 text") })
        // the planner answers polluted first, then right: two requests, the second with the errors
        val asked = mutableListOf<List<Pair<String, String>>>()
        val answers = ArrayDeque(listOf(PLAN_D2_POLLUTED, PLAN_D2))
        val r = TaskSplit.ask(D2, "") { m -> asked += m; answers.removeFirst() }
        assertEquals(2, r.requests)
        assertNotNull(r.split)
        assertEquals("second test on the way", r.split!!.steps.first().fields.body)
        assertTrue(asked[1].last().second, asked[1].last().second.contains("holds instructions"))
        assertEquals(PLAN_D2_POLLUTED, asked[1].first { it.first == "assistant" }.second)
    }

    @Test
    fun r34_2_stillPollutedAfterTheRetry_noSplit_theAttemptsChecklistHasNoPollutedWords() {
        val r = TaskSplit.ask(E, "") { PLAN_E_POLLUTED }
        assertEquals(2, r.requests)
        assertNull(r.split)
        assertNotNull(r.attempt)
        val parts = TaskSplit.parts(r.attempt!!, values = false)
        assertEquals(listOf(TaskSplit.WA_TYPED, TaskSteps.NOTE, TaskSteps.WHATSAPP), parts.map { it.key })
        assertTrue(parts.none { it.todo.contains("Then go back") || it.todo.contains("return check") })
    }

    @Test
    fun r34_2_otherChecks_valuesCopiedExactly_everyNamedAppHasAStep_unknownActions_unreadableAnswer() {
        // a value the user never typed
        val made = split(PLAN_E.replace("return check", "return check done"))
        assertTrue(TaskSplit.validate(E, made).toString(), TaskSplit.validate(E, made).any { it.contains("isn't in the user's words") })
        // run 28's d plan: write and send only (Keep, WhatsApp and the screenshots missing) with clean words
        val short = split(PLAN_D2_POLLUTED.replace(Regex("""second test on the way\..*?Then send the mail\."""), "second test on the way"))
        val e = TaskSplit.validate(D2, short)
        assertTrue(e.toString(), e.any { it.contains("WhatsApp") } && e.any { it.contains("Google Keep") } && e.any { it.contains("screenshot") })
        // an action Maya doesn't have
        assertTrue(TaskSplit.validate(E, split(PLAN_E.replace("whatsapp_type_no_send", "fly_drone"))).any { it.contains("fly_drone") })
        // an address the user didn't type
        assertTrue(TaskSplit.validate(D1, split(PLAN_D1.replace("\"to\":\"$TO\"", "\"to\":\"other@example.com\""))).any { it.contains("other@example.com") })
        // unreadable first: asked once more as JSON only
        val asked = mutableListOf<List<Pair<String, String>>>()
        val answers = ArrayDeque(listOf("I would split it into three steps.", PLAN_E))
        val r = TaskSplit.ask(E, "") { m -> asked += m; answers.removeFirst() }
        assertEquals(2, r.requests)
        assertNotNull(r.split)
        assertTrue(asked[1].last().second.contains(TaskSplit.STRICT))
        // an open_app step before the app's own step is no step
        val opened = TaskSplit.parse(PLAN_D1.replace("[\n {\"id\":\"s1\"", "[\n {\"id\":\"s0\",\"app\":\"gmail\",\"action\":\"open_app\",\"fields\":{}},\n {\"id\":\"s1\""))!!
        assertEquals(6, opened.steps.size)
    }

    // ------------------------------------------------------------------ the pretend phone

    private class Fake : LitePhone {
        val approved = mutableListOf<String>()
        override fun contacts(name: String) = listOf("big friend" to "98765 43210").filter { it.first.contains(name, true) }
        override fun international(number: String): String? = "+91" + number.filter { it.isDigit() }.takeLast(10)
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?): Direct {
            approved += "$kind:$text"
            return Direct(Direct.Status.DONE)
        }
    }

    private val wa = "com.whatsapp"
    private val kp = "com.google.android.keep"
    private val gm = "com.google.android.gm"
    private val home = "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Gmail\" @100,100 {click}"

    private fun chat(typed: String?, bubble: String? = null) = "## App window [$wa] \"big friend\" (active)\n" +
        "[0] TextView \"big friend\" vid=\"com.whatsapp:id/conversation_contact_name\" @300,100\n" +
        (if (bubble != null) "[5] TextView \"$bubble\" vid=\"com.whatsapp:id/message_text\" @500,1200\n" else "") +
        (if (typed != null) "[1] EditText \"$typed\" vid=\"com.whatsapp:id/entry\" @300,1400 {click edit focused}\n[2] ImageButton desc=\"Send\" vid=\"com.whatsapp:id/send\" @650,1400 {click}"
        else "[1] EditText \"Message\" (hint) vid=\"com.whatsapp:id/entry\" @300,1400 {click edit}")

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

    private class Run(val events: List<JSONObject>, val model: Int, val planner: Int, val agent: LiteAgent) {
        val result: String get() = events.last { it.getString("type") == "result" || it.getString("type") == "maya_error" }.let { it.optString("result", it.optString("text")) }
        fun steps(): List<String> = events.filter { it.optString("type") == "maya_step" }.map { it.optString("text") }
    }

    private fun run(p: Phone, task: String, plans: List<String>?, lp: LitePhone = Fake(), session: String = "r34-" + System.nanoTime()): Run {
        val q = ArrayDeque(plans.orEmpty())
        val events = mutableListOf<JSONObject>()
        var model = 0
        var planner = 0
        val a = LiteAgent(session, { _ -> model++; """{"action":"done","answer":"Done."}""" }, p::tool, { events += it }, { false },
            phone = lp, cloud = true, now = { 1_766_400_000_000L }, sleep = {}, clockText = { "3:33 PM" },
            planner = if (plans == null) null else { _ -> planner++; q.removeFirstOrNull() ?: error("one request only") },
            plannerName = "test/planner", ownSms = true)
        a.run(task, "")
        return Run(events, model, planner, a)
    }

    // ------------------------------------------------------------------ 1. one-step tasks: identical, no model request

    @Test
    fun r34_1_oneStepTasks_abc_identicalSteps_noSplitRequest() {
        // a and c are Maya's own steps: the same tool calls and events with a planner as without one, no model request
        for (t in listOf(A, C)) {
            val p0 = Phone(home)
            val r0 = run(p0, t, plans = null, session = "same")
            val p1 = Phone(home)
            val r1 = run(p1, t, plans = emptyList(), session = "same")
            assertEquals(t, 0, r1.planner)
            assertEquals(t, 0, r1.model)
            assertEquals(t, 0, r0.model)
            assertEquals(t, p0.calls.map { it.first + " " + it.second }, p1.calls.map { it.first + " " + it.second })
            assertEquals(t, r0.events.map { it.toString() }, r1.events.map { it.toString() })
            assertNull(r1.agent.taskSplit)
        }
        // b goes as before r34: the r19 plan (its own request, never the split's), then the step model
        val asked = mutableListOf<String>()
        val pb = Phone(home)
        val events = mutableListOf<JSONObject>()
        LiteAgent("r34-b", { _ -> """{"action":"whatsapp","contact":"big friend","text":"Test message from Maya, please ignore"}""" }, pb::tool,
            { events += it }, { false }, maxSteps = 1, phone = Fake(), cloud = true, sleep = {},
            planner = { m -> asked += m.first().second; """{"job":"messaging","entities":{"contact":"big friend"},"gaps":[],"plan":{"steps":["whatsapp"],"done":"sent"}}""" },
            plannerName = "test/planner", ownSms = true).run(B, "")
        assertEquals(listOf(Planner.SYSTEM), asked)
        assertTrue(pb.calls.any { it.first == QuickTools.OPEN_URL && it.second.optString("url").startsWith("whatsapp://send?phone=919876543210&text=Test%20message") })
        // (and a and c each went their own way: the SMS's card with its words, Keep's share with its title and words)
        val pc = Phone(home)
        run(pc, C, plans = emptyList())
        val keep = pc.calls.first { it.first == QuickTools.KEEP_TEXT }.second
        assertEquals("Maya test 28", keep.optString("title"))
        assertEquals("checklist test", keep.optString("text"))
        val lp = Fake()
        run(Phone(home), A, plans = emptyList(), lp = lp)
        assertEquals(listOf("SMS:Test message from Maya, please ignore"), lp.approved)
    }

    // ------------------------------------------------------------------ d: Maya's own mail run from the split

    private fun compose(subject: String, body: String) = """
## App window [$gm] "Gmail" (active)
[0] TextView "To" @80,445
[1] EditText "$TO" vid="to" @430,445 {click edit}
[2] EditText "$subject" hint="Subject" vid="subject" @540,540 {click edit}
[3] EditText "$body" vid="body" @540,1000 {click edit focused}
[4] ImageButton desc="Send" vid="send" @930,150 {click}
""".trimIndent()

    @Test
    fun r34_3_d2_oneRequest_theMailWrittenWithTheSplitsWords_planInTheConstrainedOrder() {
        val p = Phone(home)
        p.on[QuickTools.MAIL] = { a -> p.screen = compose(a.optString("subject"), a.optString("text")); "Opened a new mail." }
        // (the crop fails here: the run stops at it, nothing is sent)
        p.on[QuickTools.REGION] = { "ERROR: no picture" }
        val r = run(p, D2, listOf(PLAN_D2))
        assertEquals(1, r.planner)
        assertEquals(0, r.model)
        val mail = p.calls.first { it.first == QuickTools.MAIL }.second
        assertEquals("Test Maya 2", mail.optString("subject"))
        assertEquals("second test on the way", mail.optString("text"))
        val plan = r.steps().first { it.startsWith("Maya's plan:") }
        assertTrue(plan, plan.indexOf("WhatsApp") < plan.indexOf("sent from Gmail"))
        assertEquals(-1, p.index(QuickTools.TAP))
        assertTrue(r.result, r.result.contains("\u2717 Mail not sent"))
        assertNull(TaskSplit.mailOf(D2)) // (released when the run ended)
    }

    @Test
    fun r34_3_d1_sendFirst_planSaysSendBeforeTheShares() {
        val p = Phone(home)
        p.on[QuickTools.MAIL] = { a -> p.screen = compose(a.optString("subject"), a.optString("text")); "Opened a new mail." }
        p.on[QuickTools.REGION] = { "ERROR: no picture" }
        val r = run(p, D1, listOf(PLAN_D1))
        assertEquals(1, r.planner)
        val plan = r.steps().first { it.startsWith("Maya's plan:") }
        assertTrue(plan, plan.indexOf("sent from Gmail") < plan.indexOf("WhatsApp"))
        assertEquals("second test on the way", p.calls.first { it.first == QuickTools.MAIL }.second.optString("text"))
    }

    // ------------------------------------------------------------------ e: typed, kept, Keep, back to the chat, Send

    @Test
    fun r34_3_e_typedThenKeepThenBackToTheChatByItsRecipe_thenSend() {
        val text = "Return test from Maya, please ignore"
        val p = Phone(home)
        val keepList = "## App window [$kp] \"Keep Notes\" (active)\n[0] TextView \"Search your notes\" @540,150 {click}\n" +
            "[1] TextView \"Maya return test\" @300,500 {click}\n[2] TextView \"return check\" @300,560"
        p.on[QuickTools.OPEN_URL] = { a ->
            val u = a.optString("url")
            // the link with the words fills WhatsApp's box; the link without them opens the chat with its kept words
            if (u.startsWith("whatsapp://send?phone=919876543210")) p.screen = chat(text)
            "ok"
        }
        p.on[QuickTools.KEEP_TEXT] = { a ->
            p.screen = "## App window [$kp] \"Keep Notes\" (active)\n[0] EditText \"${a.optString("title")}\" hint=\"Title\" @540,300 {click edit}\n" +
                "[1] EditText \"${a.optString("text")}\" vid=\"com.google.android.keep:id/edit_note_text\" @540,500 {click edit focused}"
            "ok"
        }
        p.on[QuickTools.PRESS] = { a -> if (a.optString("button") == "back" && p.screen.contains(kp)) p.screen = keepList; "ok" }
        p.on[QuickTools.OPEN_APP] = { a -> if (a.optString("name").contains("Keep", true)) p.screen = keepList; "ok" }
        p.on[QuickTools.TAP] = { a ->
            if (a.optInt("element") == 2 && p.screen.contains("com.whatsapp:id/send")) p.screen = chat(null, bubble = text)
            "ok"
        }
        val lp = Fake()
        val r = run(p, E, listOf(PLAN_E), lp)
        assertEquals(1, r.planner)
        assertEquals(0, r.model)
        val typed = p.index(QuickTools.OPEN_URL) { it.optString("url").contains("&text=Return%20test") }
        val keep = p.index(QuickTools.KEEP_TEXT)
        val back = p.index(QuickTools.OPEN_URL, keep) { it.optString("url") == "whatsapp://send?phone=919876543210" }
        val send = p.index(QuickTools.TAP, keep) { it.optInt("element") == 2 }
        assertTrue("$typed $keep $back $send ${p.calls.map { it.first }}", typed in 0 until keep && keep < back && back < send)
        // nothing was sent before the Keep note, and the note has only its own words
        assertEquals(-1, p.calls.take(keep).indexOfFirst { it.first == QuickTools.TAP })
        assertEquals("return check", p.calls[keep].second.optString("text"))
        assertEquals("Maya return test", p.calls[keep].second.optString("title"))
        assertEquals(listOf("WHATSAPP:$text"), lp.approved)
        assertTrue(r.result, r.result.contains("\u2713 Typed the WhatsApp message to big friend"))
        assertTrue(r.result, r.result.contains("\u2713 Saved the Keep note \"Maya return test\"."))
        assertTrue(r.result, r.result.contains("\u2713 Sent the WhatsApp message to big friend."))
        assertTrue(r.steps().toString(), r.steps().any { it.startsWith("Back in the chat with big friend") })
    }

    @Test
    fun r34_4_splitFailsTwice_modelLoop_withTheAttemptsChecklist_neverTheWordRules() {
        val p = Phone(home)
        val r = run(p, E, listOf(PLAN_E_POLLUTED, PLAN_E_POLLUTED))
        assertEquals(2, r.planner)
        assertTrue(r.model >= 1) // (the model's loop went on)
        assertNull(r.agent.taskSplit)
        val keys = r.agent.taskChecklist.parts.map { it.key }
        assertEquals(listOf(TaskSplit.WA_TYPED, TaskSteps.NOTE, TaskSteps.WHATSAPP), keys)
        assertEquals(-1, p.index(QuickTools.KEEP_TEXT)) // (no regex Keep path)
    }
}
