package app.maya.approvals

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AP-1, phone test 12: the waiting card on the real screen and in a notification stays until it ends (answered or
 * stopped), never by time; the next card then shows; a locked phone hides the overlay but keeps the notification.
 */
class ApprovalAlertStateTest {
    private class Card(val name: String)

    @Test
    fun ap1_cardShowsOnRealScreen_andInNotification_andBuzzesOnce() {
        val st = ApprovalAlertState<Card>()
        val c = Card("Call big friend")
        val ch = st.sync(c, locked = false)
        assertSame(c, ch.showOverlay)
        assertSame(c, ch.notify)
        assertTrue(ch.vibrate)
        assertFalse(ch.hideOverlay)
    }

    @Test
    fun ap1_cardStays_noAutoDismiss_howeverOftenItIsChecked() {
        val st = ApprovalAlertState<Card>()
        val c = Card("Call")
        st.sync(c, false)
        repeat(10_000) { // (every refresh of the bubble for as long as it waits: nothing changes, no buzz again)
            val ch = st.sync(c, false)
            assertTrue(ch.none)
            assertFalse(ch.vibrate)
        }
        assertSame(c, st.overlay)
        assertSame(c, st.notified)
    }

    @Test
    fun ap1_taskStopped_cardGoesFromScreenAndNotifications() {
        val st = ApprovalAlertState<Card>()
        val c = Card("Call")
        st.sync(c, false)
        val ch = st.sync(null, false) // stopped (or answered): the bubble has no waiting card
        assertTrue(ch.hideOverlay)
        assertSame(c, ch.cancel)
        assertNull(st.overlay)
        assertNull(st.notified)
        assertTrue(st.sync(null, false).none)
    }

    @Test
    fun ap1_answered_nextCardShows_oldNotificationCancelled() {
        val st = ApprovalAlertState<Card>()
        val a = Card("Call")
        val b = Card("Send SMS")
        st.sync(a, false)
        val ch = st.sync(b, false)
        assertTrue(ch.hideOverlay)
        assertSame(b, ch.showOverlay)
        assertSame(a, ch.cancel)
        assertSame(b, ch.notify)
        assertTrue(ch.vibrate)
    }

    @Test
    fun ap1_locked_overlayGoes_notificationStays_backOnUnlock() {
        val st = ApprovalAlertState<Card>()
        val c = Card("Call")
        st.sync(c, false)
        val locked = st.sync(c, true)
        assertTrue(locked.hideOverlay)
        assertNull(locked.cancel)
        assertSame(c, st.notified)
        val unlocked = st.sync(c, false)
        assertSame(c, unlocked.showOverlay)
        assertNull(unlocked.notify) // (it never went)
        assertFalse(unlocked.vibrate)
    }

    @Test
    fun ap1_waitsUntilAnswered_exceptInARulesRun() {
        // phone test 11: open until answered or stopped, capped at 10 minutes (never seconds)
        assertEquals(600_000L, ApprovalAlertState.waitMs(false, 0))
        assertEquals(600_000L, ApprovalAlertState.waitMs(false, 30))
        assertEquals(90_000L, ApprovalAlertState.waitMs(true, 30))
        assertEquals(60_000L, ApprovalAlertState.waitMs(true, 0))
    }

    @Test
    fun ap6_answers_threeWithAContact() {
        assertEquals(listOf("Allow once", "Not now"), ApprovalAlertState.approvalAnswers(null))
        // SM-1 (owner, Dec 22): a contact's card says This time, Always, Never
        assertEquals(listOf("This time", "Always", "Never", "Not now"),
            ApprovalAlertState.approvalAnswers("big friend"))
    }
}
