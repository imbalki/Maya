package app.maya.lite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AG-1, AP-1, AP-2: contact matching, the SIM choice on a dual-SIM phone, WhatsApp's link and the card's words. */
class CommsTest {
    // ------------------------------------------------------------------ contacts (exactly one, or ask)

    @Test
    fun ap2_contact_oneMatch_isUsed() {
        val m = ContactMatch.pick("big friend", listOf("Big Friend" to "+91 98765 43210"))
        assertEquals(ContactMatch.Match.One("Big Friend", "+919876543210"), m)
    }

    @Test
    fun ap2_contact_sameNumberWrittenTwoWays_isOnePerson() {
        val m = ContactMatch.pick("Asha", listOf("Asha" to "+91 98765 43210", "Asha" to "098765 43210"))
        assertTrue(m is ContactMatch.Match.One)
    }

    @Test
    fun ap2_contact_exactNameWinsOverLongerNames() {
        val m = ContactMatch.pick("ravi", listOf("Ravi" to "111111", "Ravindra" to "222222", "Sriravi" to "333333"))
        assertEquals(ContactMatch.Match.One("Ravi", "111111"), m)
    }

    @Test
    fun ap2_contact_wholeWordMatch_whenOnlyOne() {
        val m = ContactMatch.pick("ravi", listOf("Ravi Kumar" to "111111", "Ravindra" to "222222"))
        assertEquals(ContactMatch.Match.One("Ravi Kumar", "111111"), m)
    }

    @Test
    fun ap2_contact_twoPeopleSameName_asks_neverPicks() {
        val m = ContactMatch.pick("Ravi", listOf("Ravi" to "111111", "Ravi" to "222222", "Ravindra" to "333333"))
        m as ContactMatch.Match.Many
        assertEquals(listOf("Ravi" to "111111", "Ravi" to "222222"), m.people)
        assertEquals(listOf("Ravi (111111)", "Ravi (222222)", ContactMatch.NONE_OF_THESE), ContactMatch.options(m))
        assertEquals("Ravi" to "222222", ContactMatch.answer("ANSWER: \u201cRavi (222222)\u201d", m))
        // a typed number picks too; "None of these" or no answer picks nobody
        assertEquals("Ravi" to "111111", ContactMatch.answer("ANSWER (typed by the user): \u201c111111\u201d", m))
        assertNull(ContactMatch.answer("ANSWER: \u201cNone of these\u201d", m))
        assertNull(ContactMatch.answer("NO ANSWER: the question was taken down before the user answered.", m))
        assertNull(ContactMatch.answer("ANSWER (typed by the user): \u201cRavi\u201d", m)) // still two
    }

    @Test
    fun ap2_contact_manyPartialMatches_asksWithThreeAndNoneOfThese() {
        val found = (1..6).map { "Kumar $it" to "98765000$it" }
        val m = ContactMatch.pick("kumar", found) as ContactMatch.Match.Many
        assertEquals(4, ContactMatch.options(m).size)
        assertTrue(ContactMatch.question("kumar", m).contains("Several contacts"))
    }

    @Test
    fun ap2_contact_none() {
        assertEquals(ContactMatch.Match.None, ContactMatch.pick("Zed", emptyList()))
        assertEquals(ContactMatch.Match.None, ContactMatch.pick("Zed", listOf("Zed" to "")))
    }

    // ------------------------------------------------------------------ dual-SIM

    private val jio = Sims.Sim("1", "SIM 1 \u00b7 Jio")
    private val airtel = Sims.Sim("2", "SIM 2 \u00b7 Airtel")

    @Test
    fun ap1_sim_defaultIsUsed() {
        assertEquals(Sims.Choice.Use(airtel.copy(isDefault = true)), Sims.choose(listOf(jio, airtel.copy(isDefault = true))))
    }

    @Test
    fun ap1_sim_noDefault_asks() {
        val c = Sims.choose(listOf(jio, airtel))
        assertEquals(Sims.Choice.Ask(listOf(jio, airtel)), c)
        assertEquals(listOf("SIM 1 \u00b7 Jio", "SIM 2 \u00b7 Airtel"), Sims.options(listOf(jio, airtel)))
    }

    @Test
    fun ap1_sim_oneOrUnknown() {
        assertEquals(Sims.Choice.Use(jio), Sims.choose(listOf(jio)))
        assertEquals(Sims.Choice.UseSystem, Sims.choose(emptyList()))
    }

    @Test
    fun ap1_sim_answers() {
        val both = listOf(jio, airtel)
        assertEquals(airtel, Sims.answer("ANSWER: \u201cSIM 2 \u00b7 Airtel\u201d", both))
        assertEquals(jio, Sims.answer("ANSWER (typed by the user): \u201csim 1\u201d", both))
        assertEquals(airtel, Sims.answer("ANSWER (typed by the user): \u201c2\u201d", both))
        assertEquals(airtel, Sims.answer("ANSWER (typed by the user): \u201cairtel\u201d", both))
        assertNull(Sims.answer("NO ANSWER: the user closed the question.", both))
        assertEquals("SIM 1 \u00b7 Jio", Sims.label(0, "Jio"))
        assertEquals("SIM 2", Sims.label(1, "SIM 2"))
        assertEquals("SIM 1", Sims.label(0, null))
    }

    // ------------------------------------------------------------------ WhatsApp's link

    @Test
    fun ap1_whatsappLink_digitsOnly_textEncoded() {
        assertEquals("whatsapp://send?phone=919876543210&text=Test%20message%20from%20Maya%2C%20please%20ignore",
            WhatsAppLink.build("+91 98765-43210", "Test message from Maya, please ignore"))
        assertEquals("https://wa.me/919876543210?text=hi%20%26%20bye", WhatsAppLink.web("+919876543210", "hi & bye"))
        assertEquals("919876543210", WhatsAppLink.number("0091 98765 43210"))
    }

    @Test
    fun ap1_whatsappLink_needsCountryCode() {
        assertNull(WhatsAppLink.build("98765 43210", "hi"))
        assertNull(WhatsAppLink.number("+12"))
    }

    @Test
    fun ap2_cardWords_nameWhoAndTheWords() {
        assertEquals("Call big friend (+919876543210)", CommsCard.text(CommsKind.CALL, "big friend (+919876543210)", null))
        assertEquals("Send an SMS to Asha:\n\u201chi\u201d", CommsCard.text(CommsKind.SMS, "Asha", "hi"))
        assertEquals("Send a WhatsApp message to Asha:\n\u201chi\u201d", CommsCard.text(CommsKind.WHATSAPP, "Asha", "hi"))
    }
}
