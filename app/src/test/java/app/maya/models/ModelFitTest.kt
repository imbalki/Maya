package app.maya.models

import org.junit.Assert.assertEquals
import org.junit.Test

/** LM-1: the RAM tiers that decide which models a phone is shown. */
class ModelFitTest {
    private val gb = 1024L * 1024 * 1024
    private val mb = 1024L * 1024

    @Test
    fun edgesOfTheTiers() {
        val ram = 100L * mb
        assertEquals(Fit.RECOMMENDED, modelFit(45L * mb, ram))
        assertEquals(Fit.MAY_WORK, modelFit(45L * mb + 1, ram))
        assertEquals(Fit.MAY_WORK, modelFit(60L * mb, ram))
        assertEquals(Fit.HIDDEN, modelFit(60L * mb + 1, ram))
    }

    @Test
    fun narzo20WithFourGigabytes() {
        val ram = 4L * gb
        // voice models from VO-5
        assertEquals(Fit.RECOMMENDED, modelFit(31L * mb, ram))
        assertEquals(Fit.RECOMMENDED, modelFit(73L * mb, ram))
        // a ~2.2 GB file is about 54% of 4 GB
        assertEquals(Fit.MAY_WORK, modelFit(2200L * mb, ram))
        assertEquals(Fit.HIDDEN, modelFit(3L * gb, ram))
    }

    @Test
    fun unknownRamHidesEverything() {
        assertEquals(Fit.HIDDEN, modelFit(1L, 0L))
    }
}
