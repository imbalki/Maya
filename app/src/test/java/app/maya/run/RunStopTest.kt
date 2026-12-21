package app.maya.run

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AG-1, AP-1, LM-5, phone test 10: what the user's Stop means for a chat, and the slow-model notice. */
class RunStopTest {
    @After
    fun tidy() {
        RunStop.clear("c")
        RunStop.clear("other")
    }

    @Test
    fun ag1_ap1_cancelledFlag_blocksToolActionsAfterStop() {
        assertNull(RunStop.refusal("c"))
        RunStop.stop("c")
        assertEquals(RunStop.STOPPED, RunStop.refusal("c"))
        assertTrue(RunStop.STOPPED.startsWith("DENIED")) // (agents and Guard read it as a no)
        assertNull(RunStop.refusal("other")) // only the stopped chat
        assertNull(RunStop.refusal(null))
        RunStop.clear("c") // its next run: tools work again
        assertNull(RunStop.refusal("c"))
    }

    @Test
    fun ag1_stop_cancelsTheRequestInFlight_atOnce() {
        var cancelled = 0
        val c = Runnable { cancelled++ }
        RunStop.whileWaiting("c", c)
        RunStop.stop("c")
        assertEquals(1, cancelled)
        RunStop.stop("c") // (a second Stop: nothing left to cancel)
        assertEquals(1, cancelled)
        // a request that starts after Stop is cancelled as it starts
        RunStop.whileWaiting("c", c)
        assertEquals(2, cancelled)
    }

    @Test
    fun ag1_requestThatEnded_isNotCancelled() {
        var cancelled = false
        val c = Runnable { cancelled = true }
        RunStop.whileWaiting("c", c)
        RunStop.done("c", c)
        RunStop.stop("c")
        assertFalse(cancelled)
    }

    @Test
    fun ag1_noAutoResume_ofStoppedChats() {
        // a chat the user stopped is never offered "Continue" after Android closes Maya
        assertFalse(RunStop.offerContinue(markedWorking = true, userStopped = true))
        assertTrue(RunStop.offerContinue(markedWorking = true, userStopped = false))
        assertFalse(RunStop.offerContinue(markedWorking = false, userStopped = false))
        // and a cut-off chat carries on only on the user's own tap
        assertFalse(RunStop.mayResume(interrupted = true, running = false, userTapped = false))
        assertTrue(RunStop.mayResume(interrupted = true, running = false, userTapped = true))
        assertFalse(RunStop.mayResume(interrupted = false, running = false, userTapped = true)) // (stopped: not cut off)
        assertFalse(RunStop.mayResume(interrupted = true, running = true, userTapped = true))
    }

    @Test
    fun lm5_slowModelNotice_after2Minutes_once() {
        assertFalse(SlowModel.shouldTell(true, true, false, 119_000, false))
        assertTrue(SlowModel.shouldTell(true, true, false, 120_000, false))
        assertFalse(SlowModel.shouldTell(true, true, false, 300_000, true)) // once a run
        assertFalse(SlowModel.shouldTell(false, true, false, 300_000, false)) // online models: no
        assertFalse(SlowModel.shouldTell(true, true, true, 300_000, false)) // stopped: no
        assertEquals("This model is slow on this phone. Stop, or try an online model in Settings > Maya's brain.", SlowModel.NOTICE)
    }
}
