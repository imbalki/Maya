package app.maya.approvals

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * AP-1, AP-6, phone test 23: Maya placed a real call nobody approved (a Gmail task cut off before its address: Maya
 * opened the Phone app and tapped a favourite tile; the contact's call Always meant no card), and answering a WhatsApp
 * picture card stored an Always "to any one recipient chosen in WhatsApp's share sheet".
 */
class PhoneTest23RulesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val mailCut = "Open Gmail and send a mail to"
    private val wa = "com.whatsapp"
    private val vague = "any one recipient chosen in WhatsApp's share sheet"

    // ------------------------------------------------------------------ (a) no Phone app in a task that isn't a call

    @Test
    fun ap1_phoneApps_byPackage() {
        for (p in listOf("com.android.dialer", "com.google.android.dialer", "com.android.contacts", "com.android.incallui",
                "com.oplus.dialer", "com.coloros.dialer", "com.samsung.android.dialer", "com.example.dialer"))
            assertTrue(p, CallSafety.phoneApp(p))
        for (p in listOf("com.whatsapp", "com.google.android.gm", "com.google.android.apps.messaging", "com.truecaller", null, ""))
            assertFalse(p.toString(), CallSafety.phoneApp(p))
        assertTrue(CallSafety.inCallApp("com.android.incallui"))
        assertFalse(CallSafety.inCallApp("com.android.dialer"))
    }

    @Test
    fun ap1_mailTask_neverOpensOrTapsThePhoneApp() {
        for (n in listOf("Phone", "phone app", "Dialer", "Contacts", "the Phone", "Call log", "com.android.dialer", "Recents"))
            assertEquals(n, CallSafety.NO_PHONE_APP, CallSafety.openRefusal(mailCut, n))
        assertNull(CallSafety.openRefusal(mailCut, "Gmail"))
        assertNull(CallSafety.openRefusal(mailCut, "Phone Pe")) // (another app with the word in its name)
        assertEquals(CallSafety.NO_PHONE_APP, CallSafety.refusal(mailCut, "com.android.dialer"))
        assertEquals(CallSafety.NO_PHONE_APP, CallSafety.tapRefusal(mailCut, "com.android.contacts", listOf("big friend", null)))
        // End call always goes
        assertNull(CallSafety.tapRefusal(mailCut, "com.android.incallui", listOf(null, "End call")))
        assertNull(CallSafety.refusal(mailCut, "com.google.android.gm"))
        for (t in listOf("open settings and turn on wifi", "search Amazon for a phone case", "send an SMS to big friend saying hi"))
            assertEquals(t, CallSafety.NO_PHONE_APP, CallSafety.openRefusal(t, "Phone"))
    }

    @Test
    fun ap1_callTask_orTheUsersOwnWords_mayUseThePhoneApp() {
        assertNull(CallSafety.openRefusal("call big friend", "Phone"))
        assertNull(CallSafety.refusal("call big friend and hang up after a few rings", "com.android.dialer"))
        assertNull(CallSafety.openRefusal("open Contacts and find Asha's number", "Contacts"))
        assertNull(CallSafety.openRefusal("check my missed calls", "Phone"))
        // a task Maya can't read: the rest of Maya's rules (cards) apply
        assertNull(CallSafety.openRefusal(null, "Phone"))
        // the message's own words don't send Maya there
        assertEquals(CallSafety.NO_PHONE_APP, CallSafety.openRefusal("WhatsApp big friend: check the contacts app", "Contacts"))
    }

    @Test
    fun ap1_callRule_noCallInATaskThatIsntOne() {
        assertEquals(TaskIntent.CallRule.REFUSE, TaskIntent.callRule(mailCut))
        assertEquals(TaskIntent.NOT_A_CALL, TaskIntent.callRefusal("open settings"))
        assertEquals(TaskIntent.REFUSE_CALL, TaskIntent.callRefusal("send an SMS to big friend saying hi"))
        assertNull(TaskIntent.callRefusal("call big friend"))
        assertTrue(TaskIntent.callCommand("am start -a android.intent.action.CALL -d tel:123"))
        assertTrue(TaskIntent.callUrl("tel:+919876543210"))
    }

    // ------------------------------------------------------------------ (b) a call's Always: only for the call asked for

    @Test
    fun ap6_callAlways_onlyWhenTheTaskCallsThatContact() {
        assertEquals(TaskIntent.CallRule.RULES, TaskIntent.callRuleFor("call big friend and hang up after a few rings", "big friend"))
        assertEquals(TaskIntent.CallRule.RULES, TaskIntent.callRuleFor("Call Big Friend", "~Big Friend 😊"))
        assertEquals(TaskIntent.CallRule.CARD, TaskIntent.callRuleFor("call Asha", "big friend"))
        assertEquals(TaskIntent.CallRule.CARD, TaskIntent.callRuleFor("make a call", "big friend"))
        assertEquals(TaskIntent.CallRule.RULES, TaskIntent.callRuleFor("dial 98765 43210", null, "+919876543210"))
        assertEquals(TaskIntent.CallRule.CARD, TaskIntent.callRuleFor("dial 98765 43210", "Asha", "+911111122222"))
        assertEquals(TaskIntent.CallRule.REFUSE, TaskIntent.callRuleFor(mailCut, "big friend"))
        // "friend" alone isn't "big friend"
        assertFalse(TaskIntent.namesContact("call my friend", "big friend"))
    }

    // ------------------------------------------------------------------ 2. no broad Always

    @Test
    fun ap6_ruleNames_oneNamedContactOnly() {
        for (n in listOf("big friend", "Asha", "My Jio", "+91 98765 43210", "Big Frien…", "Ravi Kumar"))
            assertTrue(n, RuleNames.named(n))
        for (n in listOf(vague, "anyone", "any contact", "the recipient", "everyone", "*", "selected contact", "", "  ",
                "someone in the share sheet", "a b c d e f g"))
            assertFalse(n, RuleNames.named(n))
        assertNull(RuleNames.forCard(vague))
        assertEquals("big friend", RuleNames.forCard("big friend"))
    }

    @Test
    fun ap6_card_unnamedRecipient_offersOnlyThisTime_andStoresNothing() {
        val store = MemoryRuleStore()
        val p = ApprovalPolicy(store) { 1L }
        val req = Approvals.sendText(wa, vague)
        assertFalse(p.offersContactAnswers(req))
        assertEquals(Decision.ALLOW, p.answer(req, Answer.ALWAYS_WITH_CONTACT))
        assertTrue(store.all().isEmpty())
        // a named contact in a known app: one rule, one action
        val ok = Approvals.sendText(wa, "big friend", "+919876543210")
        assertTrue(p.offersContactAnswers(ok))
        p.answer(ok, Answer.ALWAYS_WITH_CONTACT)
        assertEquals(1, store.all().size)
        assertEquals(ActionKind.SEND_TEXT, store.all()[0].kind)
        assertEquals(Decision.ALLOW, p.decide(ok))
        // it covers WhatsApp texts to big friend only: not a call, not SMS, not someone else
        assertEquals(Decision.ASK, p.decide(Approvals.call("big friend", "+919876543210")))
        assertEquals(Decision.ASK, p.decide(Approvals.sendText("com.google.android.apps.messaging", "big friend", "+919876543210")))
        assertEquals(Decision.ASK, p.decide(Approvals.sendText(wa, "Asha", "+911111122222")))
        // an Always with no app is never kept
        val noApp = MemoryRuleStore()
        ApprovalPolicy(noApp) { 1L }.answer(Approvals.sendText(null, "big friend"), Answer.ALWAYS_WITH_CONTACT)
        assertTrue(noApp.all().isEmpty())
    }

    @Test
    fun ap6_storedVagueRule_isIgnored_andDropped() {
        val f = File(tmp.newFolder(), "contact_choices.txt")
        f.writeText(ContactRuleFile.line(ContactRule(ActionKind.SEND_TEXT, Choice.ALWAYS, wa, vague, 5L)) + "\n" +
            ContactRuleFile.line(ContactRule(ActionKind.SEND_TEXT, Choice.ALWAYS, null, "Asha", 6L)) + "\n" +
            ContactRuleFile.line(ContactRule(ActionKind.SEND_TEXT, Choice.ALWAYS, wa, "big friend", 7L)) + "\n")
        val p = ApprovalPolicy(ContactRuleFile(f)) { 9L }
        // a send to whoever WhatsApp's share sheet holds: asks
        assertEquals(Decision.ASK, p.decide(Approvals.sendText(wa, vague)))
        assertEquals(Decision.ASK, p.decide(Approvals.sendText(wa, "anyone")))
        // the old Always with no app doesn't count either; the named one does
        assertEquals(Decision.ASK, p.decide(Approvals.sendText(null, "Asha")))
        assertEquals(Decision.ALLOW, p.decide(Approvals.sendText(wa, "big friend")))
        // dropped from the file, and not listed in Settings
        assertEquals(listOf("big friend"), p.rules().map { it.name })
        assertFalse(f.readText().contains("share"))
    }

    // ------------------------------------------------------------------ defence in depth: a call nobody approved

    @Test
    fun ap1_unapprovedCall_isEndedOnlyWhenMayaStartedIt() {
        val labels = listOf("big friend", "Calling…", "End call")
        assertTrue(CallSafety.unapprovedCall(mailCut, false, "com.android.incallui", true, labels))
        assertTrue(CallSafety.unapprovedCall(mailCut, false, "com.android.dialer", true, labels))
        // a call task, a call already showing before the step, no End call, or a call ringing in: left alone
        assertFalse(CallSafety.unapprovedCall("call big friend", false, "com.android.incallui", true, labels))
        assertFalse(CallSafety.unapprovedCall(mailCut, true, "com.android.incallui", true, labels))
        assertFalse(CallSafety.unapprovedCall(mailCut, false, "com.android.incallui", false, labels))
        assertFalse(CallSafety.unapprovedCall(mailCut, false, "com.android.incallui", true, listOf("Asha", "Answer", "Decline", "End call")))
        assertFalse(CallSafety.unapprovedCall(mailCut, false, "com.whatsapp", true, labels))
        assertFalse(CallSafety.unapprovedCall(null, false, "com.android.incallui", true, labels))
    }
}
