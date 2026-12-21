package app.maya.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PC-5, phone test 13: screen tools fail clearly when Maya's accessibility service isn't connected. */
class ScreenGateTest {
    @Test
    fun pc5_screenTools_refuse_whenServiceNotConnected() {
        for (t in listOf("tap", "read_screen", "type_text", "swipe", "scroll", "press", "open_app", "find", "do_steps")) {
            assertEquals(t, ScreenGate.NOT_CONNECTED, ScreenGate.refusal(t, connected = false))
        }
    }

    @Test
    fun pc5_screenTools_run_whenConnected() {
        assertNull(ScreenGate.refusal("tap", connected = true))
        assertNull(ScreenGate.refusal("read_screen", connected = true))
    }

    @Test
    fun pc5_otherTools_notGated() {
        assertNull(ScreenGate.refusal("notify", connected = false))
        assertNull(ScreenGate.refusal("phone_shell", connected = false))
        assertNull(ScreenGate.refusal("open_url", connected = false))
    }

    @Test
    fun pc5_refusal_isAnError_andRecognised() {
        assertTrue(ScreenGate.NOT_CONNECTED.startsWith("ERROR"))
        assertTrue(ScreenGate.isNotConnected(ScreenGate.NOT_CONNECTED))
        assertTrue(ScreenGate.isNotConnected("  " + ScreenGate.NOT_CONNECTED))
        assertFalse(ScreenGate.isNotConnected("Tapped (270, 900)."))
        assertFalse(ScreenGate.isNotConnected(null))
        assertTrue(ScreenGate.CHAT_TEXT.contains("Accessibility"))
    }
}
