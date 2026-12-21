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

    // ------------------------------------------------------------------ owner-approved plan: Watch first, Background 13+

    @Test
    fun pc2_defaultMode_isWatch_onSdkBelow33() {
        for (sdk in listOf(30, 31, 32)) {
            assertFalse(WorkMode.defaultBackground(saved = false, sdk = sdk))
            assertFalse(WorkMode.defaultBackground(saved = true, sdk = sdk)) // an old phone's saved Background: Watch
        }
        assertFalse(WorkMode.defaultBackground(saved = false, sdk = 33)) // fresh install: Watch everywhere
        assertTrue(WorkMode.defaultBackground(saved = true, sdk = 33))
        assertTrue(WorkMode.defaultBackground(saved = true, sdk = 34))
    }

    @Test
    fun ux4_backgroundOption_hiddenBelow33_visibleOn33AndUp() {
        assertFalse(WorkMode.showBackgroundOption(30)) // Android 11 (the Narzo 20)
        assertFalse(WorkMode.showBackgroundOption(31))
        assertFalse(WorkMode.showBackgroundOption(32))
        assertTrue(WorkMode.showBackgroundOption(33))
        assertTrue(WorkMode.showBackgroundOption(35))
        assertEquals(33, WorkMode.MIN_BACKGROUND_SDK)
    }

    @Test
    fun pc2_oldPhone_choiceBecomesWatch_andSaysWhyInOneLine() {
        assertFalse(WorkMode.allowed(true, 30))
        assertTrue(WorkMode.allowed(true, 33))
        assertFalse(WorkMode.allowed(false, 33))
        assertEquals("Background mode needs Android 13 or newer. Maya works on your screen.", WorkMode.OLD_PHONE)
        assertEquals(WorkMode.OLD_PHONE, WorkMode.describeFor(true, true, 30))
        assertEquals(WorkMode.describe(false, true), WorkMode.describeFor(false, true, 33))
        assertFalse(WorkMode.OLD_PHONE.contains("\n"))
    }
}
