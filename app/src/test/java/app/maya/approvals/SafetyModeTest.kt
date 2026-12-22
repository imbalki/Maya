package app.maya.approvals

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * SM-1 (owner, Dec 22): "Fewer checks while testing", on by default. With it on, Maya asks only before it deletes,
 * pays, or calls / texts / WhatsApps / emails a person (a card with This time, Always, Never per contact); everything
 * else goes without a card. With it off, the strict rules stay as they were.
 */
class SafetyModeTest {
    private val keep = "com.google.android.keep"
    private val wa = "com.whatsapp"
    private val gmail = "com.google.android.gm"
    private val settings = "com.android.settings"
    private val dialer = "com.google.android.dialer"
    private val noteTask = "Open Google Keep and make a note titled Shopping: milk, eggs"
    private val smsTask = "send an SMS to big friend: Test message from Maya, please ignore"

    @Before
    fun on() = SafetyMode.set(true)

    @After
    fun off() {
        SafetyMode.set(false) // (the other JVM tests run with the strict rules)
        SafetyMode.clearCallApproval()
    }

    private fun policy() = ApprovalPolicy(MemoryRuleStore())

    // ------------------------------------------------------------------ everyday taps go without a card

    @Test
    fun sm1_on_keepWhatsAppGmailSettingsTaps_noCard() {
        for ((pkg, words) in listOf(
            keep to listOf("Take a note", "Title", "New list", "Create a note"),
            wa to listOf("Chats", "Search", "big friend", "Message"),
            gmail to listOf("Compose", "To", "Subject", "Inbox"),
            settings to listOf("Wi-Fi", "Display", "Battery"),
        )) {
            for (w in words) assertNull("$pkg $w", SafetyMode.keptTap(listOf(w), pkg))
        }
        // a Settings switch, force stop and a restart: no card with fewer checks on
        assertFalse(SafetyMode.systemKept(SystemGuard.tapAct(settings, listOf("Wi-Fi"), emptyList(), true)))
        assertFalse(SafetyMode.systemKept(SystemGuard.tapAct(settings, listOf("Force stop"), emptyList(), false)))
        assertFalse(SafetyMode.systemKept(SystemGuard.tapAct(settings, listOf("Restart"), emptyList(), false)))
        // the text-task refusals (details, attach, a call button in Keep) are off
        assertNull(SafetyMode.loosened(TaskIntent.tapRefusal(smsTask, wa, listOf(UiNode(desc = "Voice call")))))
        assertFalse(SafetyMode.asksModelQuestion())
        assertFalse(SafetyMode.stopsRepeats())
        assertTrue(SafetyMode.AUTO_OK.startsWith("APPROVED"))
    }

    @Test
    fun sm1_on_openingThePhoneApp_isFine() {
        for (n in listOf("Phone", "Contacts", "Dialer", "com.android.dialer")) {
            assertNotNull(CallSafety.openRefusal(noteTask, n)) // (what the strict rule says)
            assertNull(n, SafetyMode.loosened(CallSafety.openRefusal(noteTask, n)))
        }
        assertNull(SafetyMode.loosened(CallSafety.tapRefusal(noteTask, dialer, listOf("Keypad"))))
        // a public post or a Play Store install has no card; other stores keep theirs (Play Store only)
        assertFalse(SafetyMode.commitKept(CommitKind.POST, "com.twitter.android"))
        assertFalse(SafetyMode.commitKept(CommitKind.INSTALL, SafetyMode.PLAY_STORE))
        assertTrue(SafetyMode.commitKept(CommitKind.INSTALL, "org.fdroid.fdroid"))
    }

    // ------------------------------------------------------------------ 3. calls, texts, WhatsApp, mail: the contact's card

    @Test
    fun sm1_on_callSmsWhatsAppMail_noRule_showsThreeButtonCard() {
        val p = policy()
        val reqs = listOf(
            Approvals.call("big friend", "+91 98765 43210"),
            Approvals.sendText("com.google.android.apps.messaging", "big friend", "+91 98765 43210"),
            Approvals.sendText(wa, "big friend"),
            SafetyMode.contactRequest(CommitKind.EMAIL, gmail, "friend@example.com")!!,
        )
        for (r in reqs) {
            assertEquals(r.toString(), Decision.ASK, p.decide(r))
            assertTrue(r.toString(), p.offersContactAnswers(r))
        }
        assertEquals(listOf("This time", "Always", "Never", "Not now"), ApprovalAlertState.approvalAnswers("big friend"))
        for (k in listOf(CommitKind.SEND_TEXT, CommitKind.CALL, CommitKind.EMAIL, CommitKind.PAY)) assertTrue(SafetyMode.commitKept(k, wa))
        // a call in a task that isn't a call is never refused now: it gets the card
        assertEquals(TaskIntent.CallRule.CARD, SafetyMode.callRule(smsTask, "big friend"))
        assertEquals(TaskIntent.CallRule.CARD, SafetyMode.callRule(noteTask, "big friend"))
        assertNull(SafetyMode.callRefusal(smsTask))
        assertEquals(TaskIntent.CallRule.RULES, SafetyMode.callRule("call big friend", "big friend"))
    }

    @Test
    fun sm1_on_always_skipsTheCard_forThatContactAndActionOnly() {
        val p = policy()
        val text = Approvals.sendText(wa, "big friend")
        assertEquals(Decision.ALLOW, p.answer(text, Answer.ALWAYS_WITH_CONTACT))
        assertEquals(Decision.ALLOW, p.decide(Approvals.sendText(wa, "big friend")))
        assertEquals(Decision.ASK, p.decide(Approvals.sendText(wa, "Asha")))       // another contact
        assertEquals(Decision.ASK, p.decide(Approvals.call("big friend")))          // another action
        assertEquals(Decision.ASK, p.decide(Approvals.sendText(gmail, "big friend"))) // another app
        // a mail's Always is that address's in that mail app
        val mail = SafetyMode.contactRequest(CommitKind.EMAIL, gmail, "friend@example.com")!!
        p.answer(mail, Answer.ALWAYS_WITH_CONTACT)
        assertEquals(Decision.ALLOW, p.decide(SafetyMode.contactRequest(CommitKind.EMAIL, gmail, "friend@example.com")!!))
        assertEquals(Decision.ASK, p.decide(SafetyMode.contactRequest(CommitKind.EMAIL, gmail, "other@example.com")!!))
        // a call's Always places no call the task didn't ask for: the card still comes then
        p.answer(Approvals.call("big friend"), Answer.ALWAYS_WITH_CONTACT)
        assertEquals(TaskIntent.CallRule.CARD, SafetyMode.callRule("make a note in Keep", "big friend"))
    }

    @Test
    fun sm1_on_never_refusesWithoutAsking() {
        val p = policy()
        assertEquals(Decision.BLOCK, p.answer(Approvals.call("big friend"), Answer.NEVER))
        assertEquals(Decision.BLOCK, p.decide(Approvals.call("big friend")))
        assertEquals(Decision.ASK, p.decide(Approvals.sendText(wa, "big friend"))) // texts still ask
    }

    @Test
    fun sm1_on_rawDialerTap_getsTheCallCard() {
        assertTrue(SafetyMode.dialerTapMayCall(dialer, listOf("Big Friend")))
        assertTrue(SafetyMode.dialerTapMayCall("com.android.contacts", listOf("Big Friend", "Mobile")))
        assertEquals("Big Friend", SafetyMode.dialerContact(listOf("Big Friend", null)))
        for (w in listOf("5", "2 ABC", "*", "Favourites", "Recents", "Keypad", "Search contacts", "More options", "Delete"))
            assertFalse(w, SafetyMode.dialerTapMayCall(dialer, listOf(w)))
        assertFalse(SafetyMode.dialerTapMayCall(dialer, listOf("Search"), editable = true))
        assertFalse(SafetyMode.dialerTapMayCall("com.android.incallui", listOf("Mute")))
        assertFalse(SafetyMode.dialerTapMayCall("com.google.android.contacts", listOf("Big Friend")))
        assertFalse(SafetyMode.dialerTapMayCall(keep, listOf("Call Mom")))
    }

    @Test
    fun sm1_on_approvedCall_isNotEnded() {
        val task = "make a note in Keep"
        val labels = listOf("End call", "Mute")
        val start = System.currentTimeMillis() + 1_000_000L // (after any call approved before)
        assertTrue(SafetyMode.unapprovedCall(task, false, "com.android.incallui", true, labels, start))
        SafetyMode.callApproved(start + 5)
        assertFalse(SafetyMode.unapprovedCall(task, false, "com.android.incallui", true, labels, start))
        assertTrue(SafetyMode.unapprovedCall(task, false, "com.android.incallui", true, labels, start + 10))
    }

    // ------------------------------------------------------------------ 1. delete, 2. pay: refused without a card's yes

    @Test
    fun sm1_on_deleteAndUninstall_keepTheirCard() {
        for (w in listOf("Delete", "Delete forever", "Uninstall", "Clear storage", "Clear data", "Move to trash", "Delete chat"))
            assertEquals(w, SafetyMode.Kept.DELETE, SafetyMode.keptTap(listOf(w), keep))
        assertTrue(SafetyMode.systemKept(SystemAct.UNINSTALL))
        assertTrue(SafetyMode.systemKept(SystemAct.CLEAR_DATA))
        assertTrue(SafetyMode.systemKept(SystemGuard.tapAct(settings, listOf("Uninstall"), emptyList(), false)))
        // the dialer's Delete key takes back a digit: no card
        assertNull(SafetyMode.keptTap(listOf("Delete"), dialer))
        for (c in listOf("rm -rf src", "rm a.txt", "git clean -fd", "git reset --hard HEAD~1", "git push --force origin main",
                "git branch -D old", "pm uninstall com.example", "pm clear com.example", "find . -name '*.kt' -delete",
                "gh repo delete me/maya --yes", "git stash drop", "git rm a.kt", "cd x && rm -r build"))
            assertTrue(c, SafetyMode.shellKept(c))
        for (c in listOf("ls -la", "git status", "git push origin main", "settings put global x 1", "am force-stop com.x",
                "git reset HEAD a.kt", "git clean -n", "git restore --staged a.kt", "npm run build"))
            assertFalse(c, SafetyMode.shellKept(c))
    }

    @Test
    fun sm1_on_payment_keepsItsCard() {
        for (w in listOf("Pay", "Pay ₹500", "Buy now", "Place order", "Proceed to checkout", "Subscribe", "Confirm order"))
            assertEquals(w, SafetyMode.Kept.PAY, SafetyMode.keptTap(listOf(w), "in.amazon.mShop.android.shopping"))
        for (w in listOf("Order history", "Add to cart", "Buyer reviews", "Paytm"))
            assertFalse(w, SafetyMode.payTap(listOf(w)))
        assertTrue(SafetyMode.commitKept(CommitKind.PAY, "com.google.android.apps.nbu.paisa.user"))
    }

    // ------------------------------------------------------------------ off: the strict rules, as before

    @Test
    fun sm1_off_currentBehaviourStays() {
        SafetyMode.set(false)
        assertFalse(SafetyMode.fewerChecks())
        assertNotNull(SafetyMode.loosened(CallSafety.openRefusal(noteTask, "Phone")))
        assertEquals(TaskIntent.CallRule.REFUSE, SafetyMode.callRule(smsTask, "big friend"))
        assertEquals(TaskIntent.callRefusal(smsTask), SafetyMode.callRefusal(smsTask))
        assertNotNull(SafetyMode.callRefusal(smsTask))
        assertTrue(SafetyMode.commitKept(CommitKind.POST, "com.twitter.android"))
        assertTrue(SafetyMode.commitKept(CommitKind.INSTALL, SafetyMode.PLAY_STORE))
        assertTrue(SafetyMode.systemKept(SystemAct.FORCE_STOP))
        assertTrue(SafetyMode.systemKept(SystemAct.SETTING))
        assertTrue(SafetyMode.shellKept("settings put global x 1"))
        assertFalse(SafetyMode.shellKept("rm -rf src")) // (phone commands asked as before: their own switch)
        assertNull(SafetyMode.contactRequest(CommitKind.EMAIL, gmail, "friend@example.com"))
        assertTrue(SafetyMode.asksModelQuestion())
        assertTrue(SafetyMode.stopsRepeats())
        assertFalse(SafetyMode.dialerTapMayCall(dialer, listOf("Big Friend")))
        assertNotNull(SafetyMode.loosened("BLOCKED"))
    }
}
