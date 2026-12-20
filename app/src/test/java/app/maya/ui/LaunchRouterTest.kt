package app.maya.ui

import app.maya.ui.LaunchRouter.Target
import org.junit.Assert.assertEquals
import org.junit.Test

class LaunchRouterTest {
    @Test
    fun ux1_freshInstall_opensFirstRun() {
        assertEquals(Target.FIRST_RUN, LaunchRouter.route(firstRunDone = false, plainLaunch = true, reopenedChat = false, restoring = false))
    }

    @Test
    fun ux1_freshInstall_fromShortcut_stillOpensFirstRun() {
        assertEquals(Target.FIRST_RUN, LaunchRouter.route(firstRunDone = false, plainLaunch = false, reopenedChat = false, restoring = false))
    }

    @Test
    fun ux1_restoringAfterAndroidClosedMaya_keepsItsScreens() {
        assertEquals(Target.STAY, LaunchRouter.route(firstRunDone = false, plainLaunch = true, reopenedChat = false, restoring = true))
    }

    @Test
    fun ux5_iconTapAfterSetup_opensHome() {
        assertEquals(Target.HOME, LaunchRouter.route(firstRunDone = true, plainLaunch = true, reopenedChat = false, restoring = false))
    }

    @Test
    fun ux5_chatReopened_staysOnIt() {
        assertEquals(Target.STAY, LaunchRouter.route(firstRunDone = true, plainLaunch = true, reopenedChat = true, restoring = false))
    }

    @Test
    fun ux5_newChatShortcutOrUpdate_staysOnWhatWasAsked() {
        assertEquals(Target.STAY, LaunchRouter.route(firstRunDone = true, plainLaunch = false, reopenedChat = false, restoring = false))
    }
}
