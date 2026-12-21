package app.maya.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** PC-5, phone test 13: the bubble's window changed while detached never throws (showCard → expand crashed Maya). */
class WindowSafeTest {
    @Test
    fun pc5_detachedWindow_update_throws_returnsFalse_noCrash() {
        val logged = mutableListOf<String>()
        val ok = WindowSafe.relayout(true,
            Runnable { throw IllegalArgumentException("View=app.maya.Bubble\$2 not attached to window manager") },
            Runnable { error("not called") }) { logged += it }
        assertFalse(ok)
        assertEquals(1, logged.size)
    }

    @Test
    fun pc5_removedWindow_isAddedAgain() {
        var added = 0
        assertTrue(WindowSafe.relayout(false, Runnable { error("not called") }, Runnable { added++ }))
        assertEquals(1, added)
    }

    @Test
    fun pc5_addAgainFails_badToken_returnsFalse() {
        // (WindowManager.BadTokenException is a RuntimeException: the service's connection is gone)
        assertFalse(WindowSafe.relayout(false, Runnable { }, Runnable { throw RuntimeException("bad token") }, null))
    }

    @Test
    fun pc5_attachedWindow_isUpdated() {
        var updated = 0
        assertTrue(WindowSafe.relayout(true, Runnable { updated++ }, Runnable { error("not called") }, null))
        assertEquals(1, updated)
    }
}
