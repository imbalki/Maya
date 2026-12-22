package app.maya.approvals

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phone test 15 (Narzo 20, Google Messages with RCS): "send an SMS to big friend: Test message from Maya, please
 * ignore" typed the words in the box and then CALLED big friend instead of pressing Send. The contact has Always for
 * SMS, calls and WhatsApp, so no card showed. A text task never calls; a call the task didn't ask for always gets the
 * card; the call icon in the top bar is never taken for Send (AP-1, AP-6).
 */
class PhoneTest15CallGuardTest {
    private val gm = "com.google.android.apps.messaging"
    private val sms = "send an SMS to big friend: Test message from Maya, please ignore"

    /** Google Messages' conversation with the words typed: top bar (back, title, video, call, more), box, Send. */
    private val messages = listOf(
        UiNode(id = "$gm:id/back", desc = "Navigate up", clickable = true, top = 80),
        UiNode(id = "$gm:id/conversation_title", text = "big friend", top = 80),
        UiNode(id = "$gm:id/action_video_call", desc = "Video call", clickable = true, top = 80),
        UiNode(id = "$gm:id/action_call", desc = "Call", clickable = true, top = 80),
        UiNode(desc = "More options", clickable = true, top = 80),
        UiNode(id = "$gm:id/compose_message_text", text = "Test message from Maya, please ignore", hint = "RCS message",
            editable = true, focused = true, top = 1880),
        UiNode(desc = "Add attachment", clickable = true, top = 1890),
        UiNode(id = "$gm:id/send_message_button_icon", desc = "Send SMS", clickable = true, top = 1880),
    )
    private val callIcon = messages[3]
    private val sendButton = messages[7]

    @After
    fun clear() = TaskIntent.end("t")

    // ------------------------------------------------------------------ what the task asks for

    @Test
    fun pt15_smsTask_isATextOnly_neverACall() {
        assertTrue(TaskIntent.textOnly(sms))
        assertFalse(TaskIntent.asksCall(sms))
        assertEquals(TaskIntent.CallRule.REFUSE, TaskIntent.callRule(sms))
        // the message's own words don't make it a call
        for (t in listOf("text big friend: call me later", "WhatsApp Asha saying \"call me when free\"",
                "Send a message to Ravi that says please call back", "share the price table with big friend",
                "take a screenshot and send it on WhatsApp to big friend with a short note"))
            assertEquals(t, TaskIntent.CallRule.REFUSE, TaskIntent.callRule(t))
    }

    @Test
    fun pt15_callTasks_keepTheUsersRules() {
        for (t in listOf("call big friend and hang up after a few rings", "Call big friend", "dial 9876543210",
                "make a video call to Asha", "phone big friend", "call big friend, then text him: on my way"))
            assertEquals(t, TaskIntent.CallRule.RULES, TaskIntent.callRule(t))
    }

    @Test
    fun pt15_unknownTask_aCallGetsTheCard_otherTasks_noCall() {
        assertEquals(TaskIntent.CallRule.CARD, TaskIntent.callRule(null))
        // phone test 23: a task that doesn't ask for a call never calls (it was the card before)
        assertEquals(TaskIntent.CallRule.REFUSE, TaskIntent.callRule("open the calculator and work out 12 x 7"))
        assertEquals(TaskIntent.CallRule.REFUSE, TaskIntent.callRule("open settings"))
    }

    @Test
    fun pt15_theRunsTask_isKeptPerChat() {
        TaskIntent.begin("t", sms)
        assertEquals(sms, TaskIntent.task("t"))
        assertNull(TaskIntent.task("other"))
        TaskIntent.end("t")
        assertNull(TaskIntent.task("t"))
    }

    // ------------------------------------------------------------------ the call icon: refused in a text task

    @Test
    fun pt15_tapOnTheTopBarCallIcon_duringAnSmsTask_isRefused() {
        val r = TaskIntent.tapRefusal(sms, listOf(callIcon))
        assertNotNull(r)
        assertTrue(r!!, r.startsWith("BLOCKED"))
        assertTrue(r, r.contains("Send button next to the message box"))
        // the same icon with no words at all, known only by its id
        assertNotNull(TaskIntent.tapRefusal(sms, listOf(UiNode(id = "$gm:id/action_call", clickable = true, top = 80))))
        // Voice call, Video call, Dial, Phone, Call big friend
        for (d in listOf("Voice call", "Video call", "Dial", "Phone", "Call Big Friend", "Start video call"))
            assertNotNull(d, TaskIntent.tapRefusal(sms, listOf(UiNode(desc = d, clickable = true))))
    }

    @Test
    fun pt15_tapOnSend_duringAnSmsTask_isNotRefused() {
        assertNull(TaskIntent.tapRefusal(sms, listOf(sendButton)))
        assertNull(TaskIntent.tapRefusal(sms, listOf(UiNode(desc = "Send end-to-end encrypted message with SIM 1", clickable = true))))
        // chat lines, the Calls tab and the call log aren't call buttons
        for (t in listOf("Call me later", "Calls", "Call log", "Missed call from big friend at 3:05 PM"))
            assertNull(t, TaskIntent.tapRefusal(sms, listOf(UiNode(text = t, clickable = true))))
        assertNull(TaskIntent.tapRefusal(sms, listOf(UiNode(id = "com.whatsapp:id/call_log_tab", clickable = true))))
    }

    @Test
    fun pt15_callIcon_inACallTask_isNotRefused_byThisRule() {
        assertNull(TaskIntent.tapRefusal("call big friend", listOf(callIcon)))
    }

    @Test
    fun pt15_callLinksAndCommands() {
        assertTrue(TaskIntent.callUrl("tel:+919876543210"))
        assertTrue(TaskIntent.callUrl("intent:#Intent;action=android.intent.action.CALL;end"))
        assertFalse(TaskIntent.callUrl("smsto:+919876543210"))
        assertFalse(TaskIntent.callUrl("https://example.com/tel:1"))
        assertTrue(TaskIntent.callCommand("am start -a android.intent.action.CALL -d tel:9876543210"))
        assertTrue(TaskIntent.callCommand("am start -a android.intent.action.DIAL"))
        assertFalse(TaskIntent.callCommand("am start -a android.intent.action.SENDTO -d smsto:9876543210"))
        assertEquals(TaskIntent.REFUSE_CALL, TaskIntent.callRefusal(sms))
        assertNull(TaskIntent.callRefusal("call big friend"))
    }

    // ------------------------------------------------------------------ CommitGuard: the call icon is a call, not a Send

    @Test
    fun pt15_commitGuard_callIconIsACall_sendIsASend() {
        val call = CommitGuard.classify(gm, listOf(callIcon), messages)!!
        assertEquals(CommitKind.CALL, call.kind)
        assertEquals("big friend", call.recipient)
        // with no words, only its id: still a call, never the send of the typed message
        val bare = CommitGuard.classify(gm, listOf(UiNode(id = "$gm:id/action_call", clickable = true, top = 80)), messages)
        assertEquals(CommitKind.CALL, bare?.kind)
        val send = CommitGuard.classify(gm, listOf(sendButton), messages)!!
        assertEquals(CommitKind.SEND_TEXT, send.kind)
        assertEquals("Test message from Maya, please ignore", send.text)
    }

    @Test
    fun pt15_commitGuard_unnamedTopBarIcon_isNeverSend() {
        // an icon with no words and no telling id, in the top bar: not the send (and not a call either)
        assertNull(CommitGuard.classify(gm, listOf(UiNode(clickable = true, top = 80)), messages))
        // in the compose box's row it is the send
        assertEquals(CommitKind.SEND_TEXT, CommitGuard.classify(gm, listOf(UiNode(clickable = true, top = 1880)), messages)?.kind)
        // a place Maya can't tell: not taken for Send
        assertNull(CommitGuard.classify(gm, listOf(UiNode(clickable = true)), messages))
        assertFalse(CommitGuard.inComposeRow(80, messages[5]))
        assertTrue(CommitGuard.inComposeRow(1880, messages[5]))
        assertFalse(CommitGuard.inComposeRow(1880, null))
    }

    @Test
    fun pt15_whatsAppTopBarCallButtons_areCalls_neverSends() {
        val wa = listOf(
            UiNode(id = "com.whatsapp:id/conversation_contact_name", text = "Big Friend", top = 80),
            UiNode(id = "com.whatsapp:id/voice_call", clickable = true, top = 80),
            UiNode(id = "com.whatsapp:id/entry", text = "hi", editable = true, focused = true, top = 1880),
            UiNode(id = "com.whatsapp:id/send", clickable = true, top = 1880),
        )
        assertEquals(CommitKind.CALL, CommitGuard.classify("com.whatsapp", listOf(wa[1]), wa)?.kind)
        assertEquals(CommitKind.SEND_TEXT, CommitGuard.classify("com.whatsapp", listOf(wa[3]), wa)?.kind)
    }

    // ------------------------------------------------------------------ Always rules per channel

    @Test
    fun pt15_smsAlways_neverAllowsACall_andACallAlwaysIsItsOwnRule() {
        val p = ApprovalPolicy(MemoryRuleStore()) { 7L }
        p.answer(Approvals.sendText(gm, "big friend", "+919876543210"), Answer.ALWAYS_WITH_CONTACT)
        // the call icon's commit, read on the screen: its own request (calls), not the SMS rule
        val req = Approvals.forCommit(CommitKind.CALL, gm, "big friend")!!
        assertEquals(Decision.ASK, p.decide(req))
        // with a call Always too, the rule applies only when the task is a call (Tools / LitePhoneImpl ask callRule)
        p.answer(Approvals.call("big friend", "+919876543210"), Answer.ALWAYS_WITH_CONTACT)
        assertEquals(Decision.ALLOW, p.decide(req))
        assertEquals(TaskIntent.CallRule.REFUSE, TaskIntent.callRule(sms))
        assertEquals(TaskIntent.CallRule.REFUSE, TaskIntent.callRule("open settings"))
    }
}
