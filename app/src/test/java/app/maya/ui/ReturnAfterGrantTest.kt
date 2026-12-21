package app.maya.ui

import app.maya.ui.permission.PermissionKind
import app.maya.ui.permission.ReturnAfterGrant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** UX-4, phone test 7: Maya comes back by itself once its accessibility service is on. */
class ReturnAfterGrantTest {
    private val a = PermissionKind.ACCESSIBILITY

    @Test
    fun ux4_serviceOnWhileGuideWaits_bringsItBack() {
        assertTrue(ReturnAfterGrant.shouldReturn(a, setAt = 1_000, now = 61_000, turnedOn = a))
    }

    @Test
    fun ux4_nothingWaiting_orAnotherSwitch_staysPut() {
        assertFalse(ReturnAfterGrant.shouldReturn(null, setAt = 1_000, now = 2_000, turnedOn = a))
        assertFalse(ReturnAfterGrant.shouldReturn(PermissionKind.OVERLAY, setAt = 1_000, now = 2_000, turnedOn = a))
    }

    @Test
    fun ux4_oldWait_isForgotten() {
        assertFalse(ReturnAfterGrant.shouldReturn(a, setAt = 0, now = ReturnAfterGrant.WAIT_MS + 1, turnedOn = a))
        assertFalse(ReturnAfterGrant.shouldReturn(a, setAt = 5_000, now = 1_000, turnedOn = a)) // (clock went back)
    }
}
