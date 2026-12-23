package app.maya.approvals

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AP-1, r36 (phone run 29: the accessibility service reconnected while a question waited; its card vanished within
 * about 5 s with no answer and the task waited 7+ minutes): every waiting card is kept until it ends, so a service that
 * (re)connects shows it again with its own question and answers, and the answer still reaches the task; a card with
 * no answer for minutes gets its notification again; a tester finds its answers by text in Maya's log.
 */
class R36CardTest {
    private class Sink(val name: String)

    private fun card(s: Sink, at: Long, options: List<String>? = listOf("Gmail", "Outlook"), contact: String? = null) =
        PendingCards.Card(s, "chat-1", "Which app should send the mail?", options, contact, 0, false, null, null, at)

    @Test
    fun ap1_r36_waitingCard_isKeptWithItsQuestionAndAnswers_untilItEnds() {
        val cards = PendingCards<Sink>()
        val q = Sink("question")
        val ok = Sink("approval")
        cards.add(card(q, 0))
        cards.add(card(ok, 5, options = null, contact = "big friend"))
        // what a service that connects again shows: both, oldest first, as they were
        val all = cards.all()
        assertEquals(listOf(q, ok), all.map { it.sink })
        assertTrue(all[0].question)
        assertEquals(listOf("Gmail", "Outlook"), all[0].options)
        assertEquals("Which app should send the mail?", all[0].text)
        assertFalse(all[1].question)
        assertEquals("big friend", all[1].contact)
        // answered: it isn't shown again; ending twice is harmless
        cards.remove(q)
        cards.remove(q)
        assertFalse(cards.waiting(q))
        assertTrue(cards.waiting(ok))
        assertEquals(listOf(ok), cards.all().map { it.sink })
    }

    @Test
    fun ap1_r36_questionWithNoAnswersOfItsOwn_isStillAQuestion() {
        val cards = PendingCards<Sink>()
        val s = Sink("typed")
        cards.add(PendingCards.Card(s, null, "What should the subject be?", null, null, 0, false, null, null, 0, question = true))
        assertTrue(cards.all().single().question)
    }

    @Test
    fun ap1_r36_theOptionsKeptAreACopy() {
        val cards = PendingCards<Sink>()
        val opts = mutableListOf("A", "B")
        val s = Sink("s")
        cards.add(card(s, 0, options = opts))
        opts += "C"
        assertEquals(listOf("A", "B"), cards.all().single().options)
    }

    @Test
    fun ap1_r36_noAnswerForMinutes_notificationAgain_everyFewMinutes() {
        val cards = PendingCards<Sink>(remindEveryMs = 180_000)
        val s = Sink("s")
        cards.add(card(s, 1_000))
        assertTrue(cards.remindDue(60_000).isEmpty())
        assertEquals(listOf(s), cards.remindDue(181_000).map { it.sink })
        assertTrue(cards.remindDue(200_000).isEmpty()) // (marked: not again at once)
        assertEquals(listOf(s), cards.remindDue(361_000).map { it.sink })
        cards.remove(s)
        assertTrue(cards.remindDue(10_000_000).isEmpty())
        assertEquals(3 * 60_000L, PendingCards.REMIND_EVERY_MS)
        // the 10-minute end stays: the run ends plainly saying it waited
        assertTrue(ApprovalAlertState.CARD_CAP_MS > PendingCards.REMIND_EVERY_MS * 3)
        assertTrue(ApprovalAlertState.CAP_TEXT.contains("waited 10 minutes"))
    }

    @Test
    fun ap1_r36_logLine_namesTheQuestionAndEachAnswerByIdAndText() {
        val line = PendingCards.logLine("Which  app\nshould send it?", listOf("Gmail", "Outlook"), null)
        assertEquals("card: \"Which app should send it?\" answers: maya_ask_option_1=Gmail | maya_ask_option_2=Outlook | " +
            "maya_ask_skip=Skip | maya_ask_other=" + AskCard.OTHER, line)
        val approval = PendingCards.logLine("Text big friend?", null, "big friend")
        assertTrue(approval, approval.contains("maya_ask_this_time=" + ApprovalAlertState.THIS_TIME))
        assertTrue(approval, approval.contains("maya_ask_never=Never"))
    }
}
