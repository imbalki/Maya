package app.maya.approvals

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ContactRuleFileTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun ap6_choicesPersistAcrossRestarts() {
        val f = File(tmp.root, "approvals/contact_choices.txt")
        val p1 = ApprovalPolicy(ContactRuleFile(f)) { 42L }
        p1.answer(Approvals.sendText("com.whatsapp", "Amma ❤️"), Answer.ALWAYS_WITH_CONTACT)
        p1.answer(Approvals.sendText("com.whatsapp", "Spam\tShop, Ltd"), Answer.NEVER)
        p1.answer(Approvals.sendText(null, "Ravi"), Answer.NEVER)

        val p2 = ApprovalPolicy(ContactRuleFile(f)) // a new start of the app
        assertEquals(Decision.ALLOW, p2.decide(Approvals.sendText("com.whatsapp", "amma ❤️")))
        assertEquals(Decision.BLOCK, p2.decide(Approvals.sendText("com.whatsapp", "Spam\tShop, Ltd")))
        assertEquals(Decision.BLOCK, p2.decide(Approvals.sendText(null, "Ravi")))
        assertEquals(3, p2.rules().size)
        assertEquals("Ravi", p2.rules()[0].name) // newest first

        assertTrue(p2.remove(p2.rules().first { it.name == "Amma ❤️" }))
        val p3 = ApprovalPolicy(ContactRuleFile(f))
        assertEquals(Decision.ASK, p3.decide(Approvals.sendText("com.whatsapp", "Amma ❤️")))
        assertEquals(2, p3.rules().size)
    }

    @Test
    fun ap6_brokenLinesAreDropped() {
        val f = tmp.newFile("c.txt")
        val good = ContactRuleFile.line(ContactRule(ActionKind.SEND_TEXT, Choice.NEVER, "a.b", "X", 5))
        f.writeText("garbage\nv2\tSEND_TEXT\tNEVER\t\tY\t1\nv1\tSEND_TEXT\tMAYBE\t\tZ\t1\n$good\n")
        val rules = ContactRuleFile(f).all()
        assertEquals(1, rules.size)
        assertEquals("X", rules[0].name)
        assertNull(ContactRuleFile.parse("v1\tSEND_TEXT\tNEVER\t\t\t1"))
    }

    @Test
    fun ap6_missingFileIsEmpty() {
        assertTrue(ContactRuleFile(File(tmp.root, "none/x.txt")).all().isEmpty())
    }
}
