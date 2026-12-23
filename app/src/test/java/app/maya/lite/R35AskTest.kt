package app.maya.lite

import app.maya.approvals.AskCard
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AP-1, AG-1, r35 (owner, Dec 23: "why can't it ask the user how it wants to do it, with options to choose; the option
 * cards are not legible; share them in vertical bullet points and a final text field to write their own"): Maya's
 * question card lists its answers one under another with "Something else…" last; a typed answer goes back into the task
 * like a picked one; a field the task needs and the user didn't give is asked once, with suggested answers.
 */
class R35AskTest {
    companion object {
        const val TO = "kris@example.com"
        const val NO_SUBJECT = "Send a mail to $TO with body on my way home"
        const val SPLIT_TASK = "Open Gmail and write a mail to $TO with body second test on the way. Then send the mail."
        val SPLIT_PLAN = """
{"steps":[
 {"id":"s1","app":"gmail","action":"compose_mail","fields":{"to":"$TO","subject":"","body":"second test on the way"},"depends_on":[],"must_happen_before":[]},
 {"id":"s2","app":"gmail","action":"send_mail","fields":{},"depends_on":["s1"],"must_happen_before":[]}]}
""".trim()
    }

    @After
    fun clean() {
        TaskSplit.release(SPLIT_TASK)
    }

    // ------------------------------------------------------------------ 1. the card's rows

    @Test
    fun r35_1_rows_vertical_numberedIds_skip_thenSomethingElseLast() {
        val rows = AskCard.rows(listOf("iPhone 17", "iPhone 17 Pro", "iPhone 17 Pro Max"))
        assertEquals(listOf("iPhone 17", "iPhone 17 Pro", "iPhone 17 Pro Max", "Skip", AskCard.OTHER), rows.map { it.label })
        assertEquals(listOf("maya_ask_option_1", "maya_ask_option_2", "maya_ask_option_3", "maya_ask_skip", "maya_ask_other"), rows.map { it.id })
        assertEquals(AskCard.Kind.OTHER, rows.last().kind)
        assertTrue(AskCard.TEXT_SP >= 16f)
    }

    @Test
    fun r35_1_rows_typeItOptionsGiveWayToTheTextField_ownSkipIsKept_noRepeats() {
        val rows = AskCard.rows(listOf("Red", "red", "Other (type it)", "I'll type it", "Cancel"))
        assertEquals(listOf("Red", "Cancel", AskCard.OTHER), rows.map { it.label })
        // a question with no answers of its own: Skip, and the field to type in
        assertEquals(listOf("Skip", AskCard.TYPE_ONLY), AskCard.rows(emptyList()).map { it.label })
        assertEquals(6, AskCard.answers((1..9).map { "Answer $it" }).size)
        // long answers are kept whole (the rows wrap them)
        val long = "The 512 GB model in Deep Blue with AppleCare for two years and a clear case"
        assertEquals(long, AskCard.rows(listOf(long, "No")).first().label)
    }

    @Test
    fun r35_1_approvalRows_keepTheirAnswers_inTheSameRows() {
        assertEquals(listOf("maya_ask_this_time", "maya_ask_always", "maya_ask_never", "maya_ask_not_now"), AskCard.approvalRows("big friend").map { it.id })
        assertEquals(listOf(AskCard.Kind.ALLOW_ONCE, AskCard.Kind.NOT_NOW), AskCard.approvalRows(null).map { it.kind })
    }

    @Test
    fun r35_2_typedAnswer_isOneTrimmedLine_emptyIsNone() {
        assertEquals("Lunch plans", AskCard.typed("  Lunch \n plans "))
        assertNull(AskCard.typed("   "))
        assertEquals(AskCard.MAX_TYPED, AskCard.typed("x".repeat(500))!!.length)
        assertEquals(listOf("A", "B"), AskCard.noticeAnswers(listOf("A", "B", "C")))
    }

    // ------------------------------------------------------------------ 2. typed answers become the field

    @Test
    fun r35_2_typedSubject_becomesTheMailsSubject_wordsAndAddressKept() {
        assertNull(MailTask.subject(NO_SUBJECT))
        assertNull(MailTask.ownOrder(NO_SUBJECT))
        val t = UserAsk.taskWithField(NO_SUBJECT, TaskGaps.SUBJECT, "Lunch plans")
        assertEquals("Lunch plans", MailTask.subject(t))
        assertEquals("on my way home", MailTask.body(t))
        assertEquals(TO, MailTask.address(t))
        assertNotNull(MailTask.ownOrder(t)) // Maya's own mail run now
        assertEquals(NO_SUBJECT, UserAsk.withoutAnswers(t))
        // a typed address is the address; a plain answer line doesn't spoil the words
        val a = UserAsk.taskWithField("Send a mail with subject Hi and body hello there", TaskGaps.TO, "asha@example.com")
        assertEquals("asha@example.com", MailTask.address(a))
        assertEquals("hello there", MailTask.body(UserAsk.taskWith("Send a mail to $TO with subject Hi and body hello there", "yes")))
    }

    @Test
    fun r35_2_splitAnswer_fillsTheSplitsStep() {
        val s = TaskSplit.parse(SPLIT_PLAN)!!
        val g = TaskSplit.gaps(SPLIT_TASK, s)
        assertEquals(listOf(TaskGaps.SUBJECT), g.map { it.kind })
        val filled = TaskSplit.withAnswer(s, TaskGaps.SUBJECT, "Second test")
        assertEquals("Second test", filled.steps.first().fields.subject)
        assertTrue(TaskSplit.gaps(SPLIT_TASK, filled).isEmpty())
        // a note with nothing in it asks its title; a note with words doesn't
        val note = TaskSplit.parse("""{"steps":[{"id":"s1","app":"keep","action":"keep_note","fields":{"title":"","text":""}}]}""")!!
        assertEquals(listOf(TaskGaps.TITLE), TaskGaps.split("Make a Keep note", note).map { it.kind })
        assertEquals("To do", TaskSplit.withAnswer(note, TaskGaps.TITLE, "To do").steps.first().fields.title)
        val words = TaskSplit.parse("""{"steps":[{"id":"s1","app":"keep","action":"keep_note","fields":{"title":"","text":"milk"}}]}""")!!
        assertTrue(TaskSplit.gaps("Note milk in Keep", words).isEmpty())
    }

    // ------------------------------------------------------------------ 3. ask only when Maya can't decide

    @Test
    fun r35_3_gaps_mailWithoutSubject_asksOnlyTheSubject_withSuggestions() {
        val g = TaskGaps.mail(NO_SUBJECT)
        assertEquals(listOf(TaskGaps.SUBJECT), g.map { it.kind })
        assertEquals(TaskGaps.Q_SUBJECT, g.single().question)
        assertEquals("On my way home", g.single().options.first())
        assertTrue(g.single().options.size in 2..4)
    }

    @Test
    fun r35_3_gaps_onlyWhenMissing_orUndecidable() {
        // all given: nothing asked
        assertTrue(TaskGaps.mail("Send a mail to $TO with subject Hi and body hello there").isEmpty())
        // the words only described: the model writes them, nothing asked
        assertTrue(TaskGaps.mail("Send a mail to $TO about the meeting tomorrow").isEmpty())
        // no address: the address first (never suggested), then what can't be decided
        val g = TaskGaps.mail("Open Gmail and send a mail to")
        assertEquals(listOf(TaskGaps.TO, TaskGaps.SUBJECT, TaskGaps.BODY), g.map { it.kind })
        assertTrue(g.first().options.isEmpty())
        assertTrue(g.drop(1).all { it.options.size in 2..4 })
        // the words missing, the subject given
        assertEquals(listOf(TaskGaps.BODY), TaskGaps.mail("Send a mail to $TO with subject Hello").map { it.kind })
        // not a mail Maya writes: nothing asked
        assertTrue(TaskGaps.mail("Check my email").isEmpty())
        assertTrue(TaskGaps.mail("Send an SMS to big friend saying hi").isEmpty())
        // what follows the address is offered as the words
        assertEquals("Running late today", TaskGaps.leftover("Send a mail to $TO: running late today"))
        assertNull(TaskGaps.leftover("Send a mail to $TO with subject Hello"))
    }

    // ------------------------------------------------------------------ the run: asked before anything on the phone

    private class Phone {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Gmail\" @100,100 {click}"
            return on[n]?.invoke(a) ?: "ok"
        }
        fun all(n: String) = calls.filter { it.first == n }.map { it.second }
    }

    private fun run(p: Phone, task: String, plans: List<String>?): List<JSONObject> {
        val q = ArrayDeque(plans.orEmpty())
        val events = mutableListOf<JSONObject>()
        val a = LiteAgent("r35-" + System.nanoTime(), { _ -> """{"action":"done","answer":"Done."}""" }, p::tool, { events += it }, { false },
            cloud = true, now = { 1_766_400_000_000L }, sleep = {}, clockText = { "3:33 PM" },
            planner = if (plans == null) null else { _ -> q.removeFirstOrNull() ?: error("one request only") },
            plannerName = "test/planner", ownSms = true)
        a.run(task, "")
        return events
    }

    @Test
    fun r35_3_run_oneStepMail_asksTheSubject_typedAnswerIsTheMailsSubject() {
        val p = Phone()
        p.on["ask"] = { "ANSWER (typed by the user): \u201cLunch plans\u201d" }
        val ev = run(p, NO_SUBJECT, null)
        val asks = p.all("ask")
        assertEquals(TaskGaps.Q_SUBJECT, asks.first().getString("question"))
        assertEquals("On my way home", asks.first().getJSONArray("options").getString(0))
        val first = p.calls.indexOfFirst { it.first == "ask" }
        val mail = p.calls.indexOfFirst { it.first == "compose_mail" }
        assertTrue(first in 0 until mail)
        assertEquals("Lunch plans", p.all("compose_mail").first().getString("subject"))
        assertEquals("on my way home", p.all("compose_mail").first().getString("text"))
        assertTrue(ev.any { it.optString("text") == "You answered: Lunch plans" })
    }

    @Test
    fun r35_3_run_pickedOption_worksTheSameWay() {
        val p = Phone()
        p.on["ask"] = { "ANSWER: \u201cOn my way home\u201d" }
        run(p, NO_SUBJECT, null)
        assertEquals("On my way home", p.all("compose_mail").first().getString("subject"))
    }

    @Test
    fun r35_3_run_skippedSubject_goesOnAsAsked_neverBlocks() {
        val p = Phone()
        p.on["ask"] = { "NO ANSWER: the user closed the question. Don't guess; stop and ask what they want." }
        val ev = run(p, NO_SUBJECT, null)
        assertEquals(1, p.all("ask").size)
        assertTrue(ev.any { it.optString("text").startsWith("You skipped") })
    }

    @Test
    fun r35_3_run_allGiven_noQuestion() {
        val p = Phone()
        run(p, "Send a mail to $TO with subject Hi and body hello there", null)
        assertTrue(p.all("ask").isEmpty())
    }

    @Test
    fun r35_3_run_splitMailWithoutSubject_askedAfterThePlan_answerGoesIntoTheSplit() {
        val p = Phone()
        p.on["ask"] = { "ANSWER (typed by the user): \u201cSecond test\u201d" }
        run(p, SPLIT_TASK, listOf(SPLIT_PLAN))
        assertEquals(TaskGaps.Q_SUBJECT, p.all("ask").first().getString("question"))
        assertEquals("Second test", p.all("compose_mail").first().getString("subject"))
        assertEquals("second test on the way", p.all("compose_mail").first().getString("text"))
    }

    @Test
    fun r35_2_answerTooSoonToRead_isAskedAgain() {
        // (the agent's clock moves 100 ms per look: far under the 1.5 s a person needs to read the card)
        val p = Phone()
        var asked = 0
        p.on["ask"] = { asked++; "ANSWER: \u201cHello\u201d" }
        var t = 0L
        val events = mutableListOf<JSONObject>()
        LiteAgent("r35-fast", { _ -> """{"action":"done","answer":"Done."}""" }, p::tool, { events += it }, { false },
            cloud = true, now = { t += 100; t }, sleep = {}, ownSms = true, minReadMs = PlanAsk.MIN_READ_MS).run(NO_SUBJECT, "")
        assertEquals(1 + PlanAsk.MAX_FAST, asked)
        assertTrue(events.any { it.optString("text").startsWith("That answer came before the question could be read") })
        assertFalse(p.all("compose_mail").isEmpty())
    }
}
