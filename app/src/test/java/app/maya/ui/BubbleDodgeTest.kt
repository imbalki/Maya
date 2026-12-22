package app.maya.ui

import app.maya.ui.BubbleDodge.Box
import app.maya.ui.BubbleDodge.Spot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PC-6, phone test (Narzo 20): the bubble covered WhatsApp's "Select all" menu and took the tap. Given the bubble's
 * spot and the obstacles on the screen, it moves to the opposite edge or higher up, and stays home when it's clear.
 */
class BubbleDodgeTest {
    // a 720 x 1600 phone, status bar 50, navigation bar 50
    private val area = Box(0, 50, 720, 1550)
    private val screen = Box(0, 0, 720, 1600)
    private val w = 160
    private val h = 160
    private val inset = 12
    private val margin = 16

    private fun at(s: Spot) = BubbleDodge.boxAt(s, w, h, inset, area)

    @Test
    fun pc6_default_rightEdge_midLower() {
        val home = BubbleDodge.home(true, -1, area, h)
        assertTrue(home.right)
        val centre = home.top + h / 2
        assertTrue("below the middle", centre > area.top + area.height / 2)
        assertTrue("not at the bottom", home.top + h < area.bottom - 100)
        val b = at(home)
        assertEquals(area.right - inset, b.right)
    }

    @Test
    fun pc6_savedSpot_isKept_andClamped() {
        assertEquals(Spot(false, 400), BubbleDodge.home(false, 400, area, h))
        assertEquals(area.bottom - h, BubbleDodge.home(true, 5000, area, h).top)
        assertEquals(area.top, BubbleDodge.home(true, 0, area, h).top)
    }

    @Test
    fun pc6_snap_toNearestEdge() {
        assertTrue(BubbleDodge.snapRight(500, area))
        assertFalse(BubbleDodge.snapRight(200, area))
    }

    @Test
    fun pc6_noObstacle_staysHome() {
        val home = Spot(true, 900)
        assertEquals(home, BubbleDodge.place(home, w, h, inset, area, emptyList(), margin))
        // a dialog in the middle, far from the edge bubble
        val dialog = Box(200, 300, 520, 600)
        assertEquals(home, BubbleDodge.place(home, w, h, inset, area, listOf(dialog), margin))
    }

    @Test
    fun pc6_selectionMenuOverBubble_movesToOppositeEdge() {
        val home = Spot(true, 900)
        // WhatsApp's "Copy · Select all · ⋮" toolbar on the right, level with the bubble
        val menu = Box(380, 920, 700, 1010)
        val s = BubbleDodge.place(home, w, h, inset, area, listOf(menu), margin)
        assertEquals(Spot(false, 900), s)
        assertFalse(at(s).near(menu, margin))
    }

    @Test
    fun pc6_wideMenu_movesHigher() {
        val home = Spot(true, 900)
        val menu = Box(20, 920, 700, 1010) // the whole width: the other edge is no better
        val s = BubbleDodge.place(home, w, h, inset, area, listOf(menu), margin)
        assertTrue("higher", s.top < home.top)
        assertFalse(at(s).near(menu, margin))
        assertEquals("its own edge first", true, s.right)
    }

    @Test
    fun pc6_keyboard_movesAboveIt() {
        val home = Spot(true, 1100)
        val keyboard = Box(0, 1000, 720, 1550)
        val field = Box(0, 900, 720, 990) // the focused message box above it
        val s = BubbleDodge.place(home, w, h, inset, area, listOf(keyboard, field), margin)
        assertTrue(at(s).bottom + margin <= field.top)
        assertFalse(at(s).near(keyboard, margin))
        assertFalse(at(s).near(field, margin))
    }

    @Test
    fun pc6_leftEdge_movesRight() {
        val home = Spot(false, 600)
        val menu = Box(10, 640, 300, 720)
        assertEquals(Spot(true, 600), BubbleDodge.place(home, w, h, inset, area, listOf(menu), margin))
    }

    @Test
    fun pc6_nothingClear_coversTheLeast() {
        val home = Spot(true, 900)
        val full = Box(0, 50, 720, 1550) // a dialog over all of it
        val s = BubbleDodge.place(home, w, h, inset, area, listOf(full), margin)
        // still on the screen
        assertTrue(s.top >= area.top && s.top + h <= area.bottom)
    }

    @Test
    fun pc6_spotStaysOnScreen() {
        val home = Spot(true, area.top)
        val menu = Box(400, 40, 720, 260)
        val s = BubbleDodge.place(home, w, h, inset, area, listOf(menu), margin)
        assertTrue(s.top >= area.top && s.top + h <= area.bottom)
        assertFalse(at(s).near(menu, margin))
    }

    @Test
    fun pc6_obstacles_popupsNotFullScreen() {
        assertTrue(BubbleDodge.isPopup(Box(380, 920, 700, 1010), screen))
        assertFalse(BubbleDodge.isPopup(screen, screen))
        assertFalse(BubbleDodge.isPopup(Box(0, 0, 720, 820), screen)) // a split-screen half
        assertTrue(BubbleDodge.editableCounts(Box(0, 900, 720, 990), screen, false))
        assertFalse(BubbleDodge.editableCounts(Box(0, 100, 720, 1500), screen, false)) // a whole page of text
        assertTrue(BubbleDodge.editableCounts(Box(0, 100, 720, 1500), screen, true))
    }

    // phone test 19 (Croma's location pop-up): the tucked tab is exactly what you see, and keeps clear too

    @Test
    fun pt19_tab_isCentredOnTheFace_flushWithTheEdge() {
        val bubble = Spot(true, 800)
        val tab = BubbleDodge.placeTab(bubble, 80, 32, 112, area, emptyList(), margin)
        assertTrue(tab.right)
        assertEquals(800 + 80 - 56, tab.top)
        val b = BubbleDodge.boxAt(tab, 32, 112, 0, area)
        assertEquals(area.right, b.right)
        assertEquals(32, b.width)
    }

    @Test
    fun pt19_tab_movesOffAPopUpsCloseButton() {
        val bubble = Spot(true, 800)
        val close = Box(640, 830, 700, 890) // an X near the right edge
        val tab = BubbleDodge.placeTab(bubble, 80, 32, 112, area, listOf(close), margin)
        assertTrue(BubbleDodge.isClear(tab, 32, 112, 0, area, listOf(close), margin))
    }

    @Test
    fun pt19_isClear() {
        val home = Spot(true, 800)
        assertTrue(BubbleDodge.isClear(home, w, h, inset, area, emptyList(), margin))
        assertFalse(BubbleDodge.isClear(home, w, h, inset, area, listOf(Box(500, 850, 700, 900)), margin))
        assertTrue(BubbleDodge.isClear(home, w, h, inset, area, listOf(Box(0, 850, 100, 900)), margin))
    }

    @Test
    fun pt19_pageDialogs_andCloseButtons_count() {
        assertTrue(BubbleDodge.isDialogNode("android.app.Dialog", null, null))
        assertTrue(BubbleDodge.isDialogNode("android.view.View", "Choose location", null))
        assertTrue(BubbleDodge.isDialogNode("android.view.View", null, "com.croma:id/location_modal"))
        assertFalse(BubbleDodge.isDialogNode("android.widget.Button", null, "com.app:id/buy"))
        assertFalse(BubbleDodge.isDialogNode(null, " ", null))
        assertTrue(BubbleDodge.isCloseLabel("Close"))
        assertTrue(BubbleDodge.isCloseLabel("×"))
        assertTrue(BubbleDodge.isCloseLabel(" X "))
        assertTrue(BubbleDodge.isCloseLabel("Not now"))
        assertTrue(BubbleDodge.isCloseLabel("Close dialog."))
        assertFalse(BubbleDodge.isCloseLabel("Add to cart"))
        assertFalse(BubbleDodge.isCloseLabel(null))
        assertFalse(BubbleDodge.isCloseLabel("Closed today, opens at 10 AM and stays open late"))
        assertTrue(BubbleDodge.pagePopupCounts(Box(40, 400, 680, 1200), screen))
        assertFalse(BubbleDodge.pagePopupCounts(screen, screen)) // the page itself
    }
}
