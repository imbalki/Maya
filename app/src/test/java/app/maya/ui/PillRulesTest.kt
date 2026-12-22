package app.maya.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UX-4, phone test 12: the bubble's "Using your phone" line stayed a few seconds after the run ended and covered the
 * Calculator's display. It goes the moment the run ends, and while working it is short and brief.
 */
class PillRulesTest {
    @Test
    fun ux4_phoneTest12_stepLine_goesTheMomentTheRunEnds() {
        // a step a second ago, run still going: shows
        assertTrue(PillRules.stepShows(10_000, 11_000, PillRules.STEP_MS, true, 0))
        // the run ended after that step: gone at once, though the window isn't over
        assertFalse(PillRules.stepShows(10_000, 11_000, PillRules.STEP_MS, false, 10_500))
        // a run that ended before this step (a terminal's step later): it shows for its moment
        assertTrue(PillRules.stepShows(10_000, 11_000, PillRules.STEP_MS, false, 9_000))
        // past its moment
        assertFalse(PillRules.stepShows(10_000, 13_500, PillRules.STEP_MS, true, 0))
        assertFalse(PillRules.stepShows(0, 1, PillRules.STEP_MS, true, 0))
    }

    @Test
    fun ux4_phoneTest12_workingLine_isShort() {
        assertEquals("Tapping “Send”", PillRules.workingText("Tapping “Send”"))
        val long = PillRules.workingText("Typing “16GB DDR4 laptop RAM 3200 MHz SODIMM”")!!
        assertTrue(long.length <= PillRules.MAX_CHARS)
        assertTrue(long.endsWith("…"))
        assertNull(PillRules.workingText("  "))
        assertNull(PillRules.workingText(null))
    }

    @Test
    fun ux4_phoneTest12_usingYourPhone_endsAtRunEnd() {
        assertTrue(PillRules.controlEnds(runEnded = true, movedOn = false, mayaRunning = false, idleMs = 0, idleMayaMs = 4000, idleOutsideMs = 15000))
        assertFalse(PillRules.controlEnds(false, true, true, 1000, 4000, 15000))
        assertTrue(PillRules.controlEnds(false, true, true, 5000, 4000, 15000))
        assertFalse(PillRules.controlEnds(false, false, false, 10_000, 4000, 15000))
        assertTrue(PillRules.controlEnds(false, false, false, 16_000, 4000, 15000))
        assertFalse(PillRules.controlEnds(false, false, true, 60_000, 4000, 15000))
    }
}
