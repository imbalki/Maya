package app.maya.approvals

import app.maya.lite.AppLock
import app.maya.lite.Fallback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AP-1, phone test 12: the App Lock question showed "Skip" twice, and a full-height Maya window covered App Lock's
 * keypad. A question's own Skip stands for the card's; over a lock, password or PIN screen the card is a small banner.
 */
class CardButtonsTest {
    @Test
    fun ap1_phoneTest12_appLockQuestion_hasOneSkip() {
        assertEquals(listOf("Unlock done", "Use the web version", "Skip"), CardButtons.withSkip(AppLock.options(), "Skip"))
        assertFalse(CardButtons.extraSkip(AppLock.options()))
    }

    @Test
    fun ap1_phoneTest12_cancelStandsForSkip_plainQuestionsGetOne() {
        assertEquals(Fallback.installOptions(), CardButtons.withSkip(Fallback.installOptions(), "Skip"))
        assertEquals(listOf("Red", "Blue", "Skip"), CardButtons.withSkip(listOf("Red", "Blue"), "Skip"))
        assertEquals(listOf("Yes", "No"), CardButtons.withSkip(listOf("Yes", "No", "yes"), "Skip"))
        assertTrue(CardButtons.extraSkip(null)) // (an approval keeps its own Deny)
        assertTrue(CardButtons.extraSkip(listOf("Morning", "Evening")))
        assertFalse(CardButtons.extraSkip(listOf("Morning", "Not now")))
    }

    @Test
    fun ap1_phoneTest12_lockPasswordAndPinScreens_areSeen() {
        assertTrue(CardButtons.secretScreen("com.coloros.safecenter", null, emptyList(), false))
        assertTrue(CardButtons.secretScreen("com.oplus.safecenter", "App lock", emptyList(), false))
        assertTrue(CardButtons.secretScreen("com.whatsapp", null, listOf("Enter privacy password"), false))
        assertTrue(CardButtons.secretScreen("com.phonepe.app", null, listOf("Enter UPI PIN"), false))
        assertTrue(CardButtons.secretScreen("com.example", null, listOf("Draw your pattern to unlock"), false))
        assertTrue(CardButtons.secretScreen("com.example.bank", null, emptyList(), true)) // (a password box)
        assertTrue(CardButtons.lockPackage("com.domobile.applock"))
        assertFalse(CardButtons.secretScreen("com.android.calculator2", "Calculator", listOf("7", "8", "9", "="), false))
        assertFalse(CardButtons.secretScreen("com.google.android.apps.tasks", null, listOf("My Tasks", "Add a task"), false))
        assertFalse(CardButtons.secretScreen(null, null, emptyList(), false))
        assertFalse(CardButtons.lockPackage("com.android.systemui"))
    }
}
