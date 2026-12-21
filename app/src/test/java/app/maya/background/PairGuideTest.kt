package app.maya.background

import app.maya.background.PairGuide.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PC-1, phone test 9: the guided pairing's stages and timing. */
class PairGuideTest {
    private val t0 = 1_000_000L

    @Test
    fun pc1_noProgressFor15s_guidesToTheRow() {
        val g = PairGuide(t0)
        assertEquals(Stage.WALKING, g.update(t0 + 5_000, false, false, false, 0))
        assertEquals(Stage.WALKING, g.update(t0 + 14_900, false, false, false, 0))
        assertFalse(g.guiding)
        assertEquals(Stage.FIND_ROW, g.update(t0 + 15_000, false, false, false, 0))
        assertTrue(g.guiding) // (Maya's own walk stops: no swipes under the user's finger)
        assertEquals("Scroll down and tap Wireless debugging. Then tap Pair device with pairing code.", PairGuide.text(Stage.FIND_ROW))
    }

    @Test
    fun pc1_walkProgress_restartsTheClock_andGuidesToPairRow() {
        val g = PairGuide(t0)
        g.update(t0 + 10_000, true, false, false, 0) // Maya's walk tapped the row at 10 s
        assertEquals(Stage.WALKING, g.update(t0 + 20_000, true, false, false, 0))
        assertEquals(Stage.TAP_PAIR, g.update(t0 + 25_000, true, false, false, 0))
        assertEquals("Tap Pair device with pairing code.", PairGuide.text(Stage.TAP_PAIR))
    }

    @Test
    fun pc1_findRow_toTapPair_whenSwitchedOnOrScreenChanged() {
        val a = PairGuide(t0)
        a.update(t0 + 15_000, false, false, false, 0)
        assertEquals(Stage.FIND_ROW, a.update(t0 + 16_000, false, false, false, 0))
        assertEquals(Stage.TAP_PAIR, a.update(t0 + 17_000, false, true, false, 0)) // Wireless debugging came on

        val b = PairGuide(t0)
        b.update(t0 + 15_000, false, true, false, 0) // on already: that alone says nothing
        assertEquals(Stage.FIND_ROW, b.update(t0 + 16_000, false, true, false, t0 + 15_500)) // (Maya's walk settling)
        assertEquals(Stage.TAP_PAIR, b.update(t0 + 20_000, false, true, false, t0 + 19_000)) // the page opened
    }

    @Test
    fun pc1_dialogOpen_hidesCard_andClosingShowsTapPairAgain() {
        val g = PairGuide(t0)
        g.update(t0 + 15_000, false, false, false, 0)
        assertEquals(Stage.DIALOG_OPEN, g.update(t0 + 30_000, false, true, true, 0))
        assertNull(PairGuide.text(Stage.DIALOG_OPEN)) // the notification asks for the code now
        assertEquals(Stage.TAP_PAIR, g.update(t0 + 40_000, false, true, false, 0)) // Cancel: the same step again
        // the dialog open before any card: no card at all
        val h = PairGuide(t0)
        assertEquals(Stage.DIALOG_OPEN, h.update(t0 + 3_000, false, false, true, 0))
        assertFalse(h.guiding)
    }

    @Test
    fun pc1_shadeCheck() {
        val h = 1600
        val bar = ShadeCheck.Win(true, "com.android.systemui", "Status bar", 60)
        val nav = ShadeCheck.Win(true, "com.android.systemui", "Navigation bar", 96)
        assertFalse(ShadeCheck.open(listOf(bar, nav), h))
        assertTrue(ShadeCheck.open(listOf(bar, ShadeCheck.Win(true, "com.android.systemui", "NotificationShade", 1600)), h))
        assertTrue(ShadeCheck.open(listOf(ShadeCheck.Win(true, "com.android.systemui", null, 1200)), h)) // StatusBar pulled down
        assertFalse(ShadeCheck.open(listOf(ShadeCheck.Win(true, "com.android.systemui", "Notification", 200)), h)) // a heads-up
        assertFalse(ShadeCheck.open(listOf(ShadeCheck.Win(false, "com.android.systemui", "NotificationShade", 1600)), h))
        assertFalse(ShadeCheck.open(listOf(ShadeCheck.Win(true, "app.maya", "NotificationShade", 1600)), h))
    }
}
