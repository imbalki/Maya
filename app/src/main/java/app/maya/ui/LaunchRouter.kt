package app.maya.ui

/**
 * What Maya shows when its main (root) screen opens. Pure, so it is unit-tested (LaunchRouterTest).
 *
 * - UX-1: the guided first run, until it has been finished once (or the user was set up before it existed).
 * - UX-5: the new Home when Maya is opened from its icon with nothing else asked of it.
 * - Otherwise the screen that was asked for (a chat reopened, New chat from a shortcut, an update) stays.
 */
object LaunchRouter {
    enum class Target { FIRST_RUN, HOME, STAY }

    /**
     * @param firstRunDone the tour was finished (FirstRunPrefs.isDone)
     * @param plainLaunch opened from Maya's icon with no other request
     * @param reopenedChat a chat left for another app was opened again instead (issue #133)
     * @param restoring Android is restoring the screen after closing the app: its stack is restored as it was
     */
    @JvmStatic
    fun route(firstRunDone: Boolean, plainLaunch: Boolean, reopenedChat: Boolean, restoring: Boolean): Target = when {
        restoring -> Target.STAY
        !firstRunDone -> Target.FIRST_RUN
        plainLaunch && !reopenedChat -> Target.HOME
        else -> Target.STAY
    }
}
