package app.maya.ui

/**
 * PC-6, phone test (Narzo 20): Maya's floating bubble sat on WhatsApp's text-selection menu ("Select all") and took
 * the tap, so the person couldn't use it. The bubble must never block another app. This is where it goes: its home
 * spot (the edge and height the user left it at, by default the right edge a little below the middle), or, when an
 * obstacle is near it (a text-selection menu, the keyboard, a dialog, a focused text box), the opposite edge or higher
 * up. Pure (screen pixels, no Android types), so it is unit-tested; Bubble uses it.
 */
object BubbleDodge {
    /** A rectangle in screen pixels (right and bottom exclusive). */
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width get() = right - left
        val height get() = bottom - top
        val empty get() = width <= 0 || height <= 0

        /** Do the two overlap once this one is grown by [margin] on every side? */
        fun near(o: Box, margin: Int): Boolean = !empty && !o.empty &&
            left - margin < o.right && o.left < right + margin && top - margin < o.bottom && o.top < bottom + margin

        /** The area the two share (0: none). */
        fun overlap(o: Box): Long {
            val w = minOf(right, o.right) - maxOf(left, o.left)
            val h = minOf(bottom, o.bottom) - maxOf(top, o.top)
            return if (w <= 0 || h <= 0) 0L else w.toLong() * h
        }
    }

    /** Where the bubble sits: on the right or left edge, with its top at [top]. */
    data class Spot(val right: Boolean, val top: Int)

    /** Default height: a little below the middle of [area] (62% down, by the bubble's centre). */
    const val DEFAULT_SHARE = 0.62f

    /** Seconds of quiet (no task, no card) before the bubble tucks into a half-hidden tab at its edge. */
    const val IDLE_TAB_MS = 5_000L

    /** How much of the bubble's width stays on the screen as a tab. */
    const val TAB_SHOWN = 0.45f

    /**
     * Phone test 19 (Croma's location pop-up): the tucked bubble's window was wider than the sliver you could see, so
     * a tap on the pop-up's X near the edge opened Maya's chat. Tucked, the window is exactly the visible tab: this
     * wide and [TAB_H_DP] tall (dp), right at the edge.
     */
    const val TAB_W_DP = 16
    const val TAB_H_DP = 56

    /**
     * Phone test 19: tucked on the left near the top, it sat over Chrome's Home button. Apps keep buttons at the
     * ends of their top and bottom bars, so the bubble keeps this far (dp) from the top and bottom of the usable area.
     */
    const val BAR_DP = 56

    /** The default top for a bubble [h] tall in [area]: right edge, mid-lower. */
    @JvmStatic
    fun defaultTop(area: Box, h: Int): Int = clampTop(area.top + (area.height * DEFAULT_SHARE).toInt() - h / 2, area, h)

    /** The bubble's home spot from the saved one ([savedTop] < 0: never moved, so the default height). */
    @JvmStatic
    fun home(savedRight: Boolean, savedTop: Int, area: Box, h: Int): Spot =
        Spot(savedRight, if (savedTop < 0) defaultTop(area, h) else clampTop(savedTop, area, h))

    /** After a drag, the bubble snaps to the nearer edge: true for the right one. */
    @JvmStatic
    fun snapRight(centerX: Int, area: Box): Boolean = centerX > area.left + area.width / 2

    @JvmStatic
    fun clampTop(top: Int, area: Box, h: Int): Int = maxOf(area.top, minOf(top, area.bottom - h))

    /** The bubble's rectangle at [spot]: [w] x [h], [inset] in from its edge of [area]. */
    @JvmStatic
    fun boxAt(spot: Spot, w: Int, h: Int, inset: Int, area: Box): Box {
        val left = if (spot.right) area.right - inset - w else area.left + inset
        return Box(left, spot.top, left + w, spot.top + h)
    }

    /**
     * Where the bubble ([w] x [h], [inset] from its edge) goes so that none of [obstacles] is within [margin] of it.
     * [home] when it's clear there. Otherwise, in this order: the opposite edge at the same height; just above an
     * obstacle it was near (its edge, then the other); higher up its edge, then the other's; lower down. When no spot
     * is clear (a full-screen dialog), the one that covers the least.
     */
    @JvmStatic
    fun place(home: Spot, w: Int, h: Int, inset: Int, area: Box, obstacles: List<Box>, margin: Int): Spot {
        val obs = obstacles.filter { !it.empty }
        fun clear(s: Spot): Boolean {
            val b = boxAt(s, w, h, inset, area)
            return obs.none { b.near(it, margin) }
        }
        if (obs.isEmpty() || clear(home)) return home
        val tries = ArrayList<Spot>()
        val other = !home.right
        tries += Spot(other, home.top)
        val homeBox = boxAt(home, w, h, inset, area)
        // just above each obstacle near it (the nearest first), then just below
        val near = obs.filter { homeBox.near(it, margin) }
        val above = near.map { it.top - margin - h }.sortedDescending()
        val below = near.map { it.bottom + margin }.sorted()
        for (t in above) { tries += Spot(home.right, t); tries += Spot(other, t) }
        // up the screen in half-bubble steps, its own edge first
        val step = maxOf(1, h / 2)
        var t = home.top - step
        while (t >= area.top - step) { tries += Spot(home.right, t); tries += Spot(other, t); t -= step }
        for (b in below) { tries += Spot(home.right, b); tries += Spot(other, b) }
        t = home.top + step
        while (t <= area.bottom) { tries += Spot(home.right, t); tries += Spot(other, t); t += step }
        val fitted = tries.map { Spot(it.right, clampTop(it.top, area, h)) }
        fitted.firstOrNull { clear(it) }?.let { return it }
        // nothing clear: the spot that covers the least (ties: the first, so nearer and higher wins)
        return (listOf(home) + fitted).minByOrNull { s ->
            val b = boxAt(s, w, h, inset, area)
            obs.sumOf { b.overlap(it) }
        } ?: home
    }

    /** Is the bubble ([w] x [h], [inset] from its edge) at [spot] clear of every obstacle by [margin]? */
    @JvmStatic
    fun isClear(spot: Spot, w: Int, h: Int, inset: Int, area: Box, obstacles: List<Box>, margin: Int): Boolean {
        val b = boxAt(spot, w, h, inset, area)
        return obstacles.none { !it.empty && b.near(it, margin) }
    }

    /**
     * Where the tucked tab ([tabW] x [tabH], flush with the edge) goes: centred on the face of the bubble at [bubble]
     * ([faceCentre] px below the bubble's top), moved out of the way like the bubble when something is near it.
     */
    @JvmStatic
    fun placeTab(bubble: Spot, faceCentre: Int, tabW: Int, tabH: Int, area: Box, obstacles: List<Box>, margin: Int): Spot {
        val home = Spot(bubble.right, clampTop(bubble.top + faceCentre - tabH / 2, area, tabH))
        return place(home, tabW, tabH, 0, area, obstacles, margin)
    }

    /**
     * Phone test 19: a web page's own pop-up (Croma's location dialog) is no window of its own, so it never counted.
     * On re-show the bubble also keeps clear of the page's dialogs: a node Android or the browser marks as a dialog
     * or a pane, or whose id says dialog, modal or popup.
     */
    @JvmStatic
    fun isDialogNode(className: String?, paneTitle: CharSequence?, viewId: String?): Boolean {
        if (className == "android.app.Dialog" || className == "android.app.AlertDialog") return true
        if (!paneTitle.isNullOrBlank()) return true
        val id = viewId?.substringAfterLast('/')?.lowercase() ?: return false
        return DIALOG_IDS.any { id.contains(it) }
    }

    private val DIALOG_IDS = listOf("dialog", "modal", "popup", "pop_up", "pop-up")

    /** ...and its close buttons (X, Close, Not now...), which sit near the screen's edge (phone test 19). */
    @JvmStatic
    fun isCloseLabel(label: String?): Boolean {
        val t = label?.trim()?.lowercase()?.trimEnd('.') ?: return false
        if (t.isEmpty() || t.length > 24) return false
        return t in CLOSE_WORDS || t.startsWith("close ") || t.startsWith("dismiss ")
    }

    private val CLOSE_WORDS = setOf("x", "×", "✕", "✖", "╳", "close", "dismiss", "cancel", "not now", "no thanks",
        "skip", "later", "maybe later", "close dialog", "close popup")

    /** Only page pop-ups that are smaller than nearly the whole screen count (a full page is the app itself). */
    @JvmStatic
    fun pagePopupCounts(node: Box, screen: Box): Boolean =
        !node.empty && node.width.toLong() * node.height < screen.width.toLong() * screen.height * 85 / 100

    /**
     * Which of an app's windows count as obstacles: a popup, menu, toolbar or dialog, not the app's own full screen
     * (or a split-screen half). Smaller than half the screen's area.
     */
    @JvmStatic
    fun isPopup(win: Box, screen: Box): Boolean =
        !win.empty && win.width.toLong() * win.height < screen.width.toLong() * screen.height / 2

    /** A focused text box only counts once the keyboard is up or when it's small (not a whole page of text). */
    @JvmStatic
    fun editableCounts(field: Box, screen: Box, keyboardUp: Boolean): Boolean =
        !field.empty && (keyboardUp || field.height < screen.height / 3)
}
