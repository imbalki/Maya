package app.maya.ui

import app.maya.ui.home.Suggestions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** UX-5, AP-1, phone test 10: a suggestion's tap fills the message box; only Send sends. */
class ChipTapTest {
    @Test
    fun ux5_chipTap_fillsTheBox_andDoesntSend() {
        for (s in Suggestions.home + Suggestions.firstTask) {
            val f = Suggestions.tap(s)
            assertEquals(s.text, f.text)
            assertEquals(s.id, f.suggestionId)
            assertFalse(f.send)
        }
    }

    @Test
    fun ux3_send_afterChip_checksItsSwitches_evenWhenEdited() {
        val late = Suggestions.home.first { it.id == "late" }
        assertEquals(late, Suggestions.picked("Tell Asha I'm 10 minutes late", "late"))
        assertNull(Suggestions.picked("   ", "late")) // emptied: nothing to send
        assertNull(Suggestions.picked("Hello", null)) // typed by the user
    }
}
