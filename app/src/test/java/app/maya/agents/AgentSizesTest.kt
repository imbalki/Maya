package app.maya.agents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** AG-2: the store shows the measured size after an install, the catalogue's "about" before, or unknown. */
class AgentSizesTest {
    private class MapStore : SizeStore {
        val m = HashMap<String, Long>()
        override fun measured(agentId: String) = m[agentId] ?: 0L
        override fun setMeasured(agentId: String, bytes: Long) {
            m[agentId] = bytes
        }
    }

    private val mb = 1024L * 1024

    @Test
    fun ag2_beforeFirstInstall_showsAboutOrUnknown() {
        val s = MapStore()
        assertEquals(SizeLabel.About(220 + 75), AgentSizes.label("opencode", s, emptySet()))
        assertEquals(SizeLabel.About(220), AgentSizes.label("opencode", s, setOf(SharedRuntime.NODE)))
        assertEquals(SizeLabel.Unknown, AgentSizes.label("hermes", s, emptySet()))
    }

    @Test
    fun ag2_afterInstall_showsMeasured() {
        val s = MapStore()
        assertTrue(AgentSizes.record("hermes", 612 * mb, s))
        assertEquals(SizeLabel.Measured(612 * mb), AgentSizes.label("hermes", s, emptySet()))
        // nothing found: not kept
        assertFalse(AgentSizes.record("pi", 0, s))
        assertEquals(SizeLabel.About(100), AgentSizes.label("pi", s, emptySet()))
    }

    @Test
    fun ag2_withinTenPercent() {
        assertTrue(AgentSizes.withinTenPercent(220 * mb, 219 * mb))
        assertTrue(AgentSizes.withinTenPercent(110 * mb, 100 * mb))
        assertFalse(AgentSizes.withinTenPercent(111 * mb, 100 * mb))
        assertFalse(AgentSizes.withinTenPercent(0, 100 * mb))
        // a measured size shown is the measurement itself
        assertTrue(AgentSizes.withinTenPercent(612 * mb, 612 * mb))
    }

    @Test
    fun toMbRoundsUp() {
        assertEquals(1, AgentSizes.toMb(1))
        assertEquals(1, AgentSizes.toMb(mb))
        assertEquals(2, AgentSizes.toMb(mb + 1))
    }
}
