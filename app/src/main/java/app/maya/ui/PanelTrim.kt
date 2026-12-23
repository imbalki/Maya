package app.maya.ui

/**
 * r36 (memory, phone run 29): the bubble's panel keeps the views of the newest messages only. It drew a view for every
 * message while Maya ran and never dropped one, so after a day of tasks it held thousands of views (and the pictures
 * in them). It keeps as many as it shows when it opens (Sessions.PAGE); the whole chat is in the app. Pure.
 */
object PanelTrim {
    /** The most message views the panel holds (Sessions.PAGE). */
    const val MAX_VIEWS = 150

    /** How many of the oldest views go when the panel holds [count] and one more is about to come. */
    @JvmStatic
    fun toRemove(count: Int): Int = (count - MAX_VIEWS).coerceAtLeast(0)
}
