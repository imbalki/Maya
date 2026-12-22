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
 * AP-6, phone test 12: the contact had Always for SMS, calls and WhatsApp, yet only SMS skipped the card. A rule is
 * kept per contact and channel and matches by name (written another way) or by number, whatever app of the channel
 * stored it or asks now; everyone else still gets a card.
 */
class AlwaysChannelsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun policy() = ApprovalPolicy(MemoryRuleStore()) { 7L }

    @Test
    fun ap6_pt12_whatsAppAlways_storedByTheScreenTitle_coversMayasOwnCard_byNumber() {
        val p = policy()
        // stored on Guard's card at WhatsApp's Send button: the chat's title was the number (not saved in WhatsApp)
        p.answer(Approvals.sendText("com.whatsapp", "+91 98765 43210"), Answer.ALWAYS_WITH_CONTACT)
        // Maya's own card for "WhatsApp big friend": the contact's name, with its number
        assertEquals(Decision.ALLOW, p.decide(Approvals.sendText("com.whatsapp", "big friend", "+919876543210")))
        // WhatsApp Business is the same channel
        assertEquals(Decision.ALLOW, p.decide(Approvals.sendText("com.whatsapp.w4b", "Big Friend", "09876543210")))
        // someone else, or the same number by SMS, still asks
        assertEquals(Decision.ASK, p.decide(Approvals.sendText("com.whatsapp", "Ravi", "+919000000001")))
        assertEquals(Decision.ASK, p.decide(Approvals.sendText("com.google.android.apps.messaging", "big friend", "+919876543210")))
    }

    @Test
    fun ap6_pt12_nameWrittenAnotherWay_isTheSameContact() {
        val p = policy()
        p.answer(Approvals.sendText("com.whatsapp", "Big Friend"), Answer.ALWAYS_WITH_CONTACT)
        for (n in listOf("big friend", "~Big Friend", "Big Friend \uD83D\uDE0A", "BIG  FRIEND (3 unread)"))
            assertEquals(n, Decision.ALLOW, p.decide(Approvals.sendText("com.whatsapp", n)))
        assertEquals(Decision.ASK, p.decide(Approvals.sendText("com.whatsapp", "Big Friends Group")))
    }

    @Test
    fun ap6_pt12_smsRule_coversEverySmsApp_andMayaItself() {
        val p = policy()
        p.answer(Approvals.sendText("com.google.android.apps.messaging", "big friend", "+919876543210"), Answer.ALWAYS_WITH_CONTACT)
        assertEquals(Decision.ALLOW, p.decide(Approvals.sendText("com.android.mms", "big friend")))
        assertEquals(Decision.ALLOW, p.decide(Approvals.sendText(Channels.SMS, null, "98765 43210")))
        assertEquals(Decision.ASK, p.decide(Approvals.sendText("com.whatsapp", "big friend", "+919876543210")))
    }

    @Test
    fun ap6_pt12_callAlways_coversTheCallButtonInThePhoneApp_andAGivenNumber() {
        val p = policy()
        p.answer(Approvals.call("big friend", "+919876543210"), Answer.ALWAYS_WITH_CONTACT)
        // the Call button tapped in the dialer (the screen shows the number)
        val tap = Approvals.forCommit(CommitKind.CALL, "com.android.dialer", "+91 98765 43210")!!
        assertEquals(ActionKind.CALL, tap.kind)
        assertEquals(Decision.ALLOW, p.decide(tap))
        assertEquals(Decision.ALLOW, p.decide(Approvals.call(null, "9876543210")))
        // a call's Always never sends a text, and other numbers still ask
        assertEquals(Decision.ASK, p.decide(Approvals.forCommit(CommitKind.SEND_TEXT, "com.google.android.apps.messaging", "big friend")!!))
        assertEquals(Decision.ASK, p.decide(Approvals.call(null, "+919000000001")))
        // pay, post and install have no lasting answer; nobody read: none either
        assertNull(Approvals.forCommit(CommitKind.PAY, "com.phonepe.app", "big friend"))
        assertNull(Approvals.forCommit(CommitKind.CALL, "com.android.dialer", " "))
    }

    @Test
    fun ap6_pt12_neverStillWins_andLaterAnswerReplacesTheSameSlot() {
        val p = policy()
        p.answer(Approvals.sendText("com.whatsapp", "big friend", "+919876543210"), Answer.ALWAYS_WITH_CONTACT)
        p.answer(Approvals.sendText("com.whatsapp", "+91 98765 43210"), Answer.NEVER) // the same person, by number
        assertEquals(1, p.rules().size)
        assertEquals(Decision.BLOCK, p.decide(Approvals.sendText("com.whatsapp", "Big Friend")))
    }

    @Test
    fun ap6_pt12_shortNumbersAndWordsAreNotNumbers() {
        assertNull(Channels.digits("12345"))
        assertNull(Channels.digits("big friend"))
        assertEquals("919876543210", Channels.digits("+91 (98765) 43210"))
        assertTrue(Channels.sameNumber("919876543210", "09876543210"))
        assertFalse(Channels.sameNumber("919876543210", "919876543211"))
        assertEquals(Channels.CALLS, Channels.of("com.google.android.dialer"))
        assertEquals(Channels.SMS, Channels.of("com.samsung.android.messaging"))
        assertEquals("org.telegram.messenger", Channels.of("org.telegram.messenger"))
        assertNull(Channels.of(null))
    }

    @Test
    fun ap6_pt12_fileKeepsTheNumber_andStillReadsOldLines() {
        val f = File(tmp.root, "approvals/contact_choices.txt")
        val p1 = ApprovalPolicy(ContactRuleFile(f)) { 42L }
        p1.answer(Approvals.call("big friend", "+919876543210"), Answer.ALWAYS_WITH_CONTACT)
        assertTrue(f.readText().startsWith("v2\t"))
        val old = ContactRuleFile.line(ContactRule(ActionKind.SEND_TEXT, Choice.ALWAYS, "com.whatsapp", "Asha", 1))
        assertTrue(old.startsWith("v1\t"))
        f.appendText(old + "\n")
        val p2 = ApprovalPolicy(ContactRuleFile(f))
        assertEquals(Decision.ALLOW, p2.decide(Approvals.call(null, "098765 43210")))
        assertEquals(Decision.ALLOW, p2.decide(Approvals.sendText("com.whatsapp", "asha")))
        assertEquals("919876543210", p2.rules().first { it.kind == ActionKind.CALL }.number)
    }
}
