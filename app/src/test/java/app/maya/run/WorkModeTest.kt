package app.maya.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** UX-4, PC-2, PC-4: Watch or Background per task, with a fallback to the real screen said once. */
class WorkModeTest {
    @Test
    fun ux4_chipShowsTheChoice() {
        assertEquals("Watch", WorkMode.label(false))
        assertEquals("Background", WorkMode.label(true))
        assertTrue(WorkMode.toggled(false))
        assertFalse(WorkMode.toggled(true))
    }

    @Test
    fun pc4_backgroundNotReady_fallsBackToTheRealScreen_withANote() {
        assertFalse(WorkMode.hidden(true, false))
        assertTrue(WorkMode.hidden(true, true))
        assertFalse(WorkMode.hidden(false, true))
        assertNotNull(WorkMode.fallbackNote(true, false))
        assertNull(WorkMode.fallbackNote(true, true))
        assertNull(WorkMode.fallbackNote(false, false))
        assertTrue(WorkMode.describe(true, false).contains("not set up"))
    }
}
