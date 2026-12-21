package app.maya.background

/**
 * PC-1, phone test 9: Background mode's pairing, guided. Maya first tries to reach "Pair device with pairing code"
 * itself; on realme UI 2 Developer options is "a window Maya can't read", so that walk can't get anywhere. After
 * [guideAfterMs] without progress the walk stops (it must not swipe while the user scrolls) and a small card on the
 * screen tells the user the next step. Maya keeps listening for the pairing service (mDNS), which appears the moment
 * the dialog opens; then the card goes and the code notification is posted (as before).
 *
 * Signals: [update]'s walkProgress (Maya's walk reached the page or tapped the pairing row), connectOn (Wireless
 * debugging is on: its connect service, or the setting), pairingOpen (the pairing service is announced now), and
 * settingsChangedAt (the last time a Settings screen changed, from the accessibility events, which come even where its
 * content can't be read). Pure: times come in, so tests drive it.
 */
class PairGuide(
    private val startedAt: Long,
    private val guideAfterMs: Long = GUIDE_AFTER_MS,
    /** Maya opened the Wireless debugging page itself (the first step is done already). */
    private val onPage: Boolean = false,
) {
    enum class Stage {
        /** Maya walks Settings itself; no card. */
        WALKING,
        /** Card: find Wireless debugging in Developer options. */
        FIND_ROW,
        /** Card: tap "Pair device with pairing code". */
        TAP_PAIR,
        /** The dialog is open: no card, the notification asks for the code. */
        DIALOG_OPEN,
    }

    var stage: Stage = Stage.WALKING
        private set
    /** When the card first showed (0: not yet). */
    var guidedAt: Long = 0
        private set
    private var progressAt = startedAt
    private var lastProgress = false
    private var connectAtGuide = false

    /** The stage now. Call it often (every loop of the set-up's wait). */
    fun update(now: Long, walkProgress: Boolean, connectOn: Boolean, pairingOpen: Boolean, settingsChangedAt: Long): Stage {
        if (walkProgress && !lastProgress) progressAt = now // (Maya's walk got somewhere: its own time again)
        lastProgress = walkProgress
        if (pairingOpen) {
            stage = Stage.DIALOG_OPEN
            return stage
        }
        stage = when (stage) {
            Stage.WALKING -> if (now - progressAt < guideAfterMs) Stage.WALKING else {
                guidedAt = now
                connectAtGuide = connectOn
                if (walkProgress || onPage) Stage.TAP_PAIR else Stage.FIND_ROW
            }
            // on the Wireless debugging page now: it was switched on since the card showed, or another Settings
            // screen opened over Developer options (the row was tapped)
            Stage.FIND_ROW -> if ((connectOn && !connectAtGuide) || settingsChangedAt > guidedAt + SETTLE_MS) Stage.TAP_PAIR else Stage.FIND_ROW
            // the dialog closed again (Cancel, or the code ran out): the same step once more
            Stage.DIALOG_OPEN -> Stage.TAP_PAIR
            Stage.TAP_PAIR -> Stage.TAP_PAIR
        }
        return stage
    }

    /** Guiding: Maya's own walk must stop (no swipes while the user scrolls). */
    val guiding: Boolean get() = guidedAt > 0

    companion object {
        const val GUIDE_AFTER_MS = 15_000L
        /** Screen changes this soon after the card showed are Maya's own walk ending, not the user's tap. */
        const val SETTLE_MS = 1_500L

        /** UX-8: the card's words for a stage, or null for no card. */
        @JvmStatic
        fun text(s: Stage): String? = when (s) {
            Stage.FIND_ROW -> "Scroll down and tap Wireless debugging. Then tap Pair device with pairing code."
            Stage.TAP_PAIR -> "Tap Pair device with pairing code."
            else -> null
        }
    }
}

/**
 * PC-1, phone test 9: is the notification shade open? The bubble sat on the "Type code" button of Maya's own
 * notification. One window's facts, as AccessibilityWindowInfo gives them: [system] TYPE_SYSTEM, its root's package,
 * its title and its height on the screen.
 */
object ShadeCheck {
    data class Win(val system: Boolean, val pkg: String?, val title: String?, val height: Int)

    @JvmStatic
    fun open(windows: List<Win>, screenHeight: Int): Boolean = windows.any { w ->
        w.system && w.pkg == "com.android.systemui" && (
            (w.title?.contains("notification", ignoreCase = true) == true && w.height > screenHeight / 4) ||
                (screenHeight > 0 && w.height * 10 >= screenHeight * 6))
    }
}
