package app.maya.background

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phone test 21 (ANR): the window scan runs off the main thread, one scan for a burst of events. */
class ScanThrottleTest {
    @Test
    fun pt21_burstOfEvents_isOneScan() {
        val t = ScanThrottle()
        assertTrue(t.request()) // the first event posts the scan
        assertFalse(t.request()) // the rest join it
        assertFalse(t.request())
        assertTrue(t.busy())
        t.begin()
        assertFalse(t.end()) // nothing came meanwhile: no second scan
        assertFalse(t.busy())
        assertTrue(t.request()) // a later event posts a new one
    }

    @Test
    fun pt21_eventDuringAScan_scansAgainAfterIt() {
        val t = ScanThrottle()
        assertTrue(t.request())
        t.begin()
        assertFalse(t.request()) // (the scan runs: this one waits for it)
        assertFalse(t.request())
        assertTrue(t.end()) // one more scan, posted by the scan thread
        assertTrue(t.busy())
        assertFalse(t.request()) // (already posted)
        t.begin()
        assertFalse(t.end())
    }

    @Test
    fun pt21_budget_andDefaults() {
        val t = ScanThrottle()
        assertEquals(120L, t.delayMs)
        assertEquals(300L, t.budgetMs)
        assertEquals(1300L, t.deadline(1000L))
        assertFalse(t.over(1000L, 1300L))
        assertTrue(t.over(1000L, 1301L))
        assertTrue(ScanThrottle.PAGE_WAIT_MS < 5000L) // (far under Android's 5 s input timeout)
    }
}
