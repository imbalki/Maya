package app.maya.lite

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-1, r28 (root cause after 25 phone rounds): the live checklist, the whole history in every request, pictures of the
 * screen for the model, and unconfirmed results (one retry, then the user is asked). Pure parts.
 */
class R28CoreTest {
    private val task = PhoneTest21MailTest.TASK

    private fun mail(): TaskChecklist = TaskChecklist.build(task, TaskSteps.wanted(task), MailTask.steps(task) + "Open Gmail first")

    // ------------------------------------------------------------------ 1. the checklist

    @Test
    fun r28_checklist_mailTask_onePartPerOutcome_inOrder_planExtras() {
        val c = mail()
        assertEquals(listOf(MailTask.K_COMPOSE, MailTask.K_REGION, MailTask.K_WHATSAPP, MailTask.K_KEEP, MailTask.K_SEND), c.parts.map { it.key })
        // the plan's mail steps are the parts themselves; only the step that matches none is shown besides
        assertEquals(listOf("Open Gmail first"), c.extras)
        assertTrue(c.parts.all { it.state == TaskChecklist.State.PENDING })
        assertEquals(MailTask.K_COMPOSE, c.next()!!.key)
        assertTrue(c.part(MailTask.K_WHATSAPP)!!.todo.contains("big friend"))
        assertTrue(c.part(MailTask.K_KEEP)!!.todo.contains("test_mail-maya"))
    }

    @Test
    fun r28_checklist_block_doneAndStillToDo_doNotRedo() {
        val c = mail()
        c.mark(MailTask.K_COMPOSE, TaskChecklist.State.DONE, "Gmail's new mail is open")
        c.mark(MailTask.K_REGION, TaskChecklist.State.DONE, "picture saved")
        val b = c.block()
        assertTrue(b, b.startsWith(TaskChecklist.HEAD))
        assertTrue(b, b.contains("Done (never do these again): the mail to kris@example.com written in Gmail"))
        assertTrue(b, b.contains("Still to do, in this order: that picture sent to big friend on WhatsApp"))
        assertTrue(b, b.contains("Next: that picture sent to big friend"))
        assertTrue(b, b.contains("Do not redo done parts."))
        assertTrue(b, b.contains("Other plan steps"))
    }

    @Test
    fun r28_checklist_doneIsSticky_unsureNotTurnedIntoFailure_butTheUsersNoIs() {
        val c = mail()
        c.mark(MailTask.K_COMPOSE, TaskChecklist.State.DONE)
        assertFalse(c.mark(MailTask.K_COMPOSE, TaskChecklist.State.FAILED, "later"))
        assertEquals(TaskChecklist.State.DONE, c.part(MailTask.K_COMPOSE)!!.state)
        c.mark(MailTask.K_WHATSAPP, TaskChecklist.State.UNSURE, "Send was tapped")
        assertFalse(c.mark(MailTask.K_WHATSAPP, TaskChecklist.State.FAILED, "x"))
        assertEquals(TaskChecklist.State.UNSURE, c.part(MailTask.K_WHATSAPP)!!.state)
        assertFalse(c.part(MailTask.K_WHATSAPP)!!.open) // (unconfirmed: never repeated silently)
        assertTrue(c.mark(MailTask.K_WHATSAPP, TaskChecklist.State.FAILED, StepLedger.USER_SAID_NO, answer = true))
        assertTrue(c.part(MailTask.K_WHATSAPP)!!.open)
    }

    @Test
    fun r28_checklist_refusal_alreadyDone_goOnWithNext() {
        val c = mail()
        assertNull(c.refusal(MailTask.K_COMPOSE))
        c.mark(MailTask.K_COMPOSE, TaskChecklist.State.DONE)
        c.mark(MailTask.K_REGION, TaskChecklist.State.DONE)
        val no = c.refusal(MailTask.K_COMPOSE)!!
        assertTrue(no, no.startsWith("Already done: Wrote the mail to kris@example.com"))
        assertTrue(no, no.contains("Go on with: that picture sent to big friend on WhatsApp"))
        for (k in listOf(MailTask.K_WHATSAPP, MailTask.K_KEEP, MailTask.K_SEND)) c.mark(k, TaskChecklist.State.DONE)
        assertTrue(c.allDone())
        assertTrue(c.refusal(MailTask.K_SEND)!!.endsWith(TaskChecklist.ALL_DONE))
    }

    @Test
    fun r28_checklist_summary_sameWordsAsTheLedger() {
        val c = mail()
        c.mark(MailTask.K_COMPOSE, TaskChecklist.State.DONE)
        c.mark(MailTask.K_REGION, TaskChecklist.State.DONE)
        c.mark(MailTask.K_WHATSAPP, TaskChecklist.State.UNSURE, "Send was tapped, but WhatsApp still showed its send screen")
        c.mark(MailTask.K_KEEP, TaskChecklist.State.FAILED, "Google Keep didn't open", final = true)
        val all = c.summary(all = true)
        assertEquals(5, all.size)
        assertTrue(all[0].startsWith("\u2713 Wrote the mail"))
        assertEquals("? Screenshot not sent to big friend on WhatsApp: it may have gone, but Maya couldn't confirm it " +
            "(Send was tapped, but WhatsApp still showed its send screen).", all[2])
        assertEquals("\u2717 Keep note \"test_mail-maya\" not saved: Google Keep didn't open.", all[3])
        assertEquals("\u2717 Mail not sent: it wasn't done.", all[4])
        assertEquals(3, c.summary(all = false).size)
        assertTrue(c.notFinished().contains("still to do: the mail sent from Gmail"))
    }

    @Test
    fun r28_checklist_otherTasks_partsFromTheirWords_coversOnlyPlainSteps() {
        val t = "Send an SMS to big friend saying hi, then call big friend"
        val c = TaskChecklist.build(t, TaskSteps.wanted(t))
        assertEquals(listOf(TaskSteps.SMS, TaskSteps.CALL), c.parts.map { it.key })
        assertTrue(c.extras.isEmpty())
        assertTrue(TaskChecklist.covers(t))
        assertFalse(TaskChecklist.covers("Send an SMS to big friend saying hi, call Asha and tell me the weather"))
        assertFalse(TaskChecklist.covers("Call Asha"))
        assertTrue(TaskChecklist.build("Open Calculator and add 2 and 3", TaskSteps.wanted("Open Calculator and add 2 and 3"), listOf("x")).isEmpty())
    }

    @Test
    fun r28_partKeys_planStepsAndLedgerKeys() {
        val keys = setOf(MailTask.K_COMPOSE, MailTask.K_REGION, MailTask.K_WHATSAPP, MailTask.K_KEEP, MailTask.K_SEND)
        assertEquals(MailTask.K_SEND, TaskChecklist.partOfStep("send_mail (Send in Gmail, last)", keys))
        assertEquals(MailTask.K_KEEP, TaskChecklist.partOfStep("keep_note titled \"x\" with that picture", keys))
        assertEquals(MailTask.K_WHATSAPP, TaskChecklist.partOfStep("send_screenshot of that picture to big friend on WhatsApp", keys))
        assertNull(TaskChecklist.partOfStep("Open Gmail", keys))
        assertEquals(TaskSteps.NOTE, TaskChecklist.partKeyOf("keep:groceries"))
        assertEquals(TaskSteps.SCREENSHOT, TaskChecklist.partKeyOf("share:screen:big friend"))
        assertEquals(MailTask.K_SEND, TaskChecklist.partKeyOf(MailTask.K_SEND))
    }

    // ------------------------------------------------------------------ 2. the whole history, every request

    @Test
    fun r28_prompt_olderSteps_oneLineEach_noneDropped() {
        val steps = (1..40).map { i -> LitePrompt.Step("""{"action":"tap_text","text":"Item $i","notes":"long notes"}""", "Tapped Item $i.\nmore words") }
        val msgs = LitePrompt.messages(task, "", steps, "screen", cloud = true)
        val log = msgs.first { it.second.startsWith(LitePrompt.OLDER_HEAD) }.second
        // the 26 older steps, each one line, numbered; the newest 14 in full after them
        for (i in 1..26) assertTrue("step $i", log.contains("\n$i. tap_text text=Item $i -> Tapped Item $i."))
        assertFalse(log.contains("notes="))
        assertFalse(log.contains("more words"))
        assertFalse(msgs.any { it.second.contains("left out") })
        assertEquals(14, msgs.count { it.first == "assistant" })
    }

    @Test
    fun r28_prompt_localModel_olderLogCapped_saysHowManyCameFirst() {
        val steps = (1..200).map { LitePrompt.Step("""{"action":"read_screen"}""", "Read the screen.") }
        val log = LitePrompt.olderSteps(steps, LitePrompt.LOCAL_OLDER_CHARS)
        assertTrue(log.length <= LitePrompt.LOCAL_OLDER_CHARS + 120)
        assertTrue(log, log.contains("steps before these: see the checklist"))
        assertTrue(log.trimEnd().endsWith("200. read_screen -> Read the screen."))
    }

    @Test
    fun r28_prompt_checklistHeadsTheFirstUserMessage_taskStillReadable() {
        val msgs = LitePrompt.messages(task, "", emptyList(), "screen", cloud = true, checklist = "CHECKLIST")
        assertTrue(msgs[1].second.startsWith("CHECKLIST\n\nTask: "))
        assertEquals(task, CloudModel.taskOf(msgs))
        assertTrue(LitePrompt.shortAction("""{"action":"send_mail"}""") == "send_mail")
        assertEquals("not json", LitePrompt.shortAction("not   json"))
    }

    // ------------------------------------------------------------------ 5. pictures of the screen

    @Test
    fun r28_body_pictureOnTheLastUserMessage_only() {
        val m = listOf("system" to "sys", "user" to "Task: x", "assistant" to "{}", "user" to "Result: ok")
        val o = JSONObject(CloudModel.body("deepseek/deepseek-v4.1-flash", m, true, 100, "data:image/jpeg;base64,QUJD"))
        val arr = o.getJSONArray("messages")
        assertEquals("Task: x", arr.getJSONObject(1).getString("content"))
        val last = arr.getJSONObject(3).getJSONArray("content")
        assertEquals("text", last.getJSONObject(0).getString("type"))
        assertEquals("Result: ok", last.getJSONObject(0).getString("text"))
        assertEquals("image_url", last.getJSONObject(1).getString("type"))
        assertEquals("data:image/jpeg;base64,QUJD", last.getJSONObject(1).getJSONObject("image_url").getString("url"))
        // words only: plain strings, as before
        val plain = JSONObject(CloudModel.body("m", m, true, 100)).getJSONArray("messages")
        assertEquals("Result: ok", plain.getJSONObject(3).getString("content"))
    }

    @Test
    fun r28_screenToModel_whenAPictureGoes_andWhenTheModelCantTakeIt() {
        assertTrue(ScreenToModel.wanted("tap_text", web = false, refused = false, off = false))
        assertFalse(ScreenToModel.wanted(null, false, false, false)) // (before any step)
        assertFalse(ScreenToModel.wanted("read_screen", false, false, false))
        assertFalse(ScreenToModel.wanted("tap", web = true, refused = false, off = false)) // (Maya's browser: its words)
        assertFalse(ScreenToModel.wanted("tap", false, refused = true, off = false))
        assertFalse(ScreenToModel.wanted("tap", false, false, off = true))
        assertEquals("QUJD", ScreenToModel.picture("IMAGE QUJD"))
        assertNull(ScreenToModel.picture("NONE: a private screen"))
        assertNull(ScreenToModel.picture("ok"))
        assertNull(ScreenToModel.picture("IMAGE not base64!"))
        assertEquals("data:image/jpeg;base64,QUJD", ScreenToModel.dataUrl("QUJD"))
        assertTrue(ScreenToModel.unsupported(404, """{"error":{"message":"No endpoints found that support image input"}}"""))
        assertTrue(ScreenToModel.unsupported(400, "This model does not support image_url content"))
        assertTrue(ScreenToModel.unsupported(413, ""))
        assertFalse(ScreenToModel.unsupported(400, "max_tokens too large"))
        assertFalse(ScreenToModel.unsupported(429, "image rate limit"))
        assertFalse(ScreenToModel.unsupported(401, "image"))
        assertTrue(ScreenToModel.unsupported(CloudModel.HttpError(404, "No endpoints found that support image input", "x")))
        assertFalse(ScreenToModel.unsupported(IllegalStateException("image")))
    }

    // ------------------------------------------------------------------ 6. unconfirmed results

    @Test
    fun r28_ledger_unconfirmedNoSend_oneRetry_thenRefused() {
        val l = StepLedger()
        l.unsure(MailTask.K_KEEP, "The Keep note", "Maya couldn't see it in Keep's list")
        assertTrue(l.mayRetry(MailTask.K_KEEP))
        assertNull(l.refusal(MailTask.K_KEEP)) // one more try
        l.unsure(MailTask.K_KEEP, "The Keep note", "again not seen")
        assertFalse(l.mayRetry(MailTask.K_KEEP))
        assertNotNull(l.refusal(MailTask.K_KEEP))
        // a retry that failed outright counts as that one retry
        val m = StepLedger()
        m.unsure("keep:groceries", "The Keep note", "not seen")
        m.failed("keep:groceries", "The Keep note", "Keep didn't open")
        assertFalse(m.mayRetry("keep:groceries"))
        assertEquals(StepLedger.State.UNSURE, m.state("keep:groceries"))
    }

    @Test
    fun r28_ledger_unconfirmedSend_neverRetried_userAnswerSettlesIt() {
        val l = StepLedger()
        l.unsure(MailTask.K_SEND, "Send for the mail", "Gmail still showed the mail")
        assertFalse(l.mayRetry(MailTask.K_SEND))
        assertNotNull(l.refusal(MailTask.K_SEND))
        assertTrue(StepLedger.isSend(MailTask.K_SEND) && StepLedger.isSend("share:screen:big friend") && !StepLedger.isSend(MailTask.K_REGION))
        l.answered(MailTask.K_SEND, "Send for the mail", worked = true)
        assertTrue(l.done(MailTask.K_SEND))
        assertEquals(StepLedger.USER_SAID_YES, l.why(MailTask.K_SEND))
        val n = StepLedger()
        n.unsure(MailTask.K_WHATSAPP, "The picture", "tapped")
        n.answered(MailTask.K_WHATSAPP, "The picture", worked = false)
        assertNull(n.refusal(MailTask.K_WHATSAPP)) // the user says it didn't go: one more try
        n.failed(MailTask.K_WHATSAPP, "The picture", "again")
        assertNotNull(n.refusal(MailTask.K_WHATSAPP))
    }
}
