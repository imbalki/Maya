package app.maya.approvals

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * AP-6, phone test 13: the WhatsApp Always was saved under "Big Frien..." (the screen cut the name short) and never
 * matched; the SMS card named "My Jio", a second contact on big friend's number, so the Always for big friend wasn't
 * used. Rules are stored with the contact's whole name and numbers, match by number first and then by name (or any
 * name on the same number), and old cut-short rules are made whole from the phone's contacts.
 */
class PhoneTest13RulesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** The Narzo's contacts: two names on big friend's number, and Ravi. */
    private class Book(var ready: Boolean = true) : ContactBook {
        val rows = listOf("big friend" to "+91 98765 43210", "My Jio" to "098765 43210", "Ravi" to "+91 90000 00001")
        override fun ready() = ready
        override fun byName(query: String) = rows.filter { it.first.contains(query, ignoreCase = true) }
        override fun byNumber(number: String) =
            rows.filter { Channels.sameNumber(Channels.digits(it.second), Channels.digits(number)) }.map { it.first }
    }

    @Test
    fun pt13_cutShortRule_stillMatchesTheWholeName_withoutContacts() {
        val p = ApprovalPolicy(MemoryRuleStore()) { 1L }
        p.answer(Approvals.sendText("com.whatsapp", "Big Frien..."), Answer.ALWAYS_WITH_CONTACT)
        assertEquals(Decision.ALLOW, p.decide(Approvals.sendText("com.whatsapp", "big friend", "+919876543210")))
        assertEquals(Decision.ALLOW, p.decide(Approvals.sendText("com.whatsapp", "Big Friend")))
        assertEquals(Decision.ASK, p.decide(Approvals.sendText("com.whatsapp", "Ravi")))
        // the other way round: the rule has the whole name, the screen cut it short
        val q = ApprovalPolicy(MemoryRuleStore()) { 1L }
        q.answer(Approvals.sendText("com.whatsapp", "big friend"), Answer.ALWAYS_WITH_CONTACT)
        assertEquals(Decision.ALLOW, q.decide(Approvals.sendText("com.whatsapp", "Big Frien\u2026")))
    }

    @Test
    fun pt13_answerOnACutShortName_storesTheWholeNameAndNumber() {
        val p = ApprovalPolicy(MemoryRuleStore(), Book()) { 1L }
        p.answer(Approvals.sendText("com.whatsapp", "Big Frien..."), Answer.ALWAYS_WITH_CONTACT)
        val r = p.rules().single()
        assertEquals("big friend", r.name)
        assertEquals(listOf("919876543210"), r.numbers)
        // the WhatsApp chat titled with the number is the same person
        assertEquals(Decision.ALLOW, p.decide(Approvals.sendText("com.whatsapp", "+91 98765 43210")))
    }

    @Test
    fun pt13_twoContactsOnOneNumber_theRuleForEitherNameApplies() {
        // an old rule without a number (saved from the screen title)
        val store = MemoryRuleStore()
        store.put(ContactRule(ActionKind.SEND_TEXT, Choice.ALWAYS, "com.google.android.apps.messaging", "big friend", 1))
        val noBook = ApprovalPolicy(store) { 1L }
        // the card named "My Jio" (the same number): without contacts only the name decides
        assertEquals(Decision.ASK, noBook.decide(Approvals.sendText(Channels.SMS, "My Jio", "+919876543210")))
        val p = ApprovalPolicy(store, Book()) { 1L }
        assertEquals(Decision.ALLOW, p.decide(Approvals.sendText(Channels.SMS, "My Jio", "+919876543210")))
        assertEquals(Decision.ALLOW, p.decide(Approvals.sendText("com.android.mms", "big friend")))
        assertEquals(Decision.ASK, p.decide(Approvals.sendText(Channels.SMS, "Ravi")))
    }

    @Test
    fun pt13_numberFirst_twoPeopleWithOneName_areTwoPeople() {
        val p = ApprovalPolicy(MemoryRuleStore()) { 1L }
        p.answer(Approvals.call("Ravi", "+919000000001"), Answer.ALWAYS_WITH_CONTACT)
        assertEquals(Decision.ALLOW, p.decide(Approvals.call("Ravi", "09000000001")))
        assertEquals(Decision.ASK, p.decide(Approvals.call("Ravi", "+919000000002")))
        assertEquals(Decision.ALLOW, p.decide(Approvals.call("Ravi"))) // no number known: by name
    }

    @Test
    fun pt13_oldCutShortRule_isMigrated_inTheFile() {
        val f = File(tmp.root, "approvals/contact_choices.txt")
        f.parentFile.mkdirs()
        f.writeText(ContactRuleFile.line(ContactRule(ActionKind.SEND_TEXT, Choice.ALWAYS, "com.whatsapp", "Big Frien...", 5)) + "\n")
        val book = Book(ready = false)
        val p = ApprovalPolicy(ContactRuleFile(f), book) { 9L }
        assertEquals("Big Frien...", p.rules().single().name) // contacts not allowed yet: left as it was
        book.ready = true
        val p2 = ApprovalPolicy(ContactRuleFile(f), book) { 9L }
        val r = p2.rules().single()
        assertEquals("big friend", r.name)
        assertEquals("919876543210", r.number)
        assertEquals(Choice.ALWAYS, r.choice)
        // a new start reads the fixed rule back
        val r3 = ApprovalPolicy(ContactRuleFile(f)) { 9L }.rules().single()
        assertEquals("big friend", r3.name)
        assertTrue(f.readText().startsWith("v2\t"))
    }

    @Test
    fun pt13_severalNumbers_storedAndReadBack() {
        val f = File(tmp.root, "c.txt")
        val p = ApprovalPolicy(ContactRuleFile(f)) { 3L }
        p.answer(Approvals.sendText("com.whatsapp", "Asha", "+91 90000 00011"), Answer.ALWAYS_WITH_CONTACT)
        p.answer(Approvals.sendText("com.whatsapp", "Asha", "+91 90000 00011"), Answer.ALWAYS_WITH_CONTACT)
        val r = ContactRule(ActionKind.SEND_TEXT, Choice.ALWAYS, "com.whatsapp", "Asha", 3, "919000000011,919000000022")
        assertEquals(listOf("919000000011", "919000000022"), r.numbers)
        assertEquals(r, ContactRuleFile.parse(ContactRuleFile.line(r)))
        assertTrue(r.matches(ActionKind.SEND_TEXT, Contact("com.whatsapp", "A. S.", "09000000022")))
        assertEquals(1, ApprovalPolicy(ContactRuleFile(f)).rules().size)
    }
}
