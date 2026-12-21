package app.maya.approvals

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicLong

/** AP-1, AP-2: the tool's wait on a card ends on any answer at once, on Stop, and never by itself without an end. */
class CardWaitTest {
    @Test
    fun ap1_answerFromAnyButton_unblocksAtOnce() {
        // the bubble, the overlay and the notification all answer through the same callback, which counts this down
        val done = CountDownLatch(1)
        Thread {
            Thread.sleep(30)
            done.countDown()
        }.start()
        val t0 = System.nanoTime()
        val end = CardWait.await(done, Long.MAX_VALUE, { false }, stepMs = 5_000)
        assertEquals(CardWait.End.ANSWERED, end)
        assertTrue("woke at once, not at the next poll", (System.nanoTime() - t0) / 1_000_000 < 2_000)
    }

    @Test
    fun ap1_stop_unblocks_asStopped() {
        val done = CountDownLatch(1)
        var polls = 0
        val end = CardWait.await(done, Long.MAX_VALUE, { ++polls >= 3 }, stepMs = 1)
        assertEquals(CardWait.End.STOPPED, end)
        assertEquals(3, polls)
    }

    @Test
    fun ap1_noEnd_neverTimesOut_evenAfterHours() {
        val done = CountDownLatch(1)
        val clock = AtomicLong(0)
        var polls = 0
        // the clock jumps an hour every poll; only the answer (after 50 polls) ends it
        val end = CardWait.await(done, Long.MAX_VALUE, {
            if (++polls == 50) done.countDown()
            false
        }, now = { clock.addAndGet(3_600_000) }, stepMs = 1)
        assertEquals(CardWait.End.ANSWERED, end)
    }

    @Test
    fun ap1_ruleRunWait_endsAfterItsMinute() {
        val done = CountDownLatch(1)
        val clock = AtomicLong(0)
        val end = CardWait.await(done, ApprovalAlertState.waitMs(true, 0), { false },
            now = { clock.addAndGet(10_000) }, stepMs = 1)
        assertEquals(CardWait.End.TIMED_OUT, end)
    }

    @Test
    fun ap1_staleAndGone() {
        assertEquals(CardWait.End.STALE, CardWait.await(CountDownLatch(1), Long.MAX_VALUE, { false }, { true }, stepMs = 1))
        assertEquals(CardWait.End.TIMED_OUT, CardWait.await(CountDownLatch(1), Long.MAX_VALUE, { false }, null, { true }, stepMs = 1))
    }

    @Test
    fun ap1_phoneTest11_cardStaysOpenPastSeconds_endsOnlyAtTenMinutes() {
        val done = CountDownLatch(1)
        val clock = AtomicLong(0)
        var polls = 0
        // a poll every simulated 10 s: still open at 10 s, 1 minute and 9 minutes; ends at the 10-minute cap
        val end = CardWait.await(done, ApprovalAlertState.waitMs(false, 0), {
            polls++
            false
        }, now = { clock.addAndGet(10_000) }, stepMs = 1)
        assertEquals(CardWait.End.TIMED_OUT, end)
        assertTrue("open for 10 minutes, not seconds: $polls polls", polls >= 59)
    }

    @Test
    fun ap1_phoneTest11_answerAfterFiveMinutes_counts() {
        val done = CountDownLatch(1)
        val clock = AtomicLong(0)
        var polls = 0
        val end = CardWait.await(done, ApprovalAlertState.waitMs(false, 0), {
            if (++polls == 30) done.countDown() // 5 minutes in
            false
        }, now = { clock.addAndGet(10_000) }, stepMs = 1)
        assertEquals(CardWait.End.ANSWERED, end)
    }
}
