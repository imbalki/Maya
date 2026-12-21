package app.maya.run

/**
 * UX-4, PC-2, PC-4 (user request after phone test 11): each task can run in the background, on Maya's hidden screen
 * while the user keeps using the phone, or visibly on the real screen so the user watches it go through apps and the
 * browser. A chat's choice (its "Watch" / "Background" chip on the message box, default in Settings) decides where
 * its phone tools work: the quick helper's and every agent's (Background.onFor reads the same switch). Background
 * needs Background mode set up; until then the task works on the real screen and the chat says so once. Pure.
 */
object WorkMode {
    const val WATCH = "Watch"
    const val BACKGROUND = "Background"

    /** The chip's words: what the chat asked for (Background shows even before it is ready, so the choice is seen). */
    @JvmStatic
    fun label(background: Boolean): String = if (background) BACKGROUND else WATCH

    /** Read aloud and for a long press: what the choice does now. */
    @JvmStatic
    fun describe(background: Boolean, ready: Boolean): String = when {
        !background -> "Watch: Maya works on your screen, so you can see each step."
        ready -> "Background: Maya works on a hidden screen while you use your phone."
        else -> "Background (not set up yet): Maya works on your screen for now."
    }

    /** Does the task work on the hidden screen? Only when asked for and ready. */
    @JvmStatic
    fun hidden(background: Boolean, ready: Boolean): Boolean = background && ready

    /** The chat's one note when Background is asked for but can't be used yet (null: nothing to say). */
    @JvmStatic
    fun fallbackNote(background: Boolean, ready: Boolean): String? =
        if (background && !ready) "Background mode isn't set up yet, so Maya works on your screen where you can watch. " +
            "Set it up in Settings, under Background mode, to let Maya work out of sight." else null

    /** The chip toggles between the two. */
    @JvmStatic
    fun toggled(background: Boolean): Boolean = !background
}
