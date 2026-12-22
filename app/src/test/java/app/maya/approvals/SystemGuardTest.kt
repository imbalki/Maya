package app.maya.approvals

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AP-1, phone test 21 r24: force stop, uninstall, clear data, restart and system settings always get the card. */
class SystemGuardTest {
    private val settings = "com.android.settings"

    @Test
    fun ap1_pt21_appInfoButtons() {
        assertEquals(SystemAct.FORCE_STOP, SystemGuard.tapAct(settings, listOf("Force stop"), emptyList(), false))
        assertEquals(SystemAct.FORCE_STOP, SystemGuard.tapAct(settings, listOf("FORCE STOP"), emptyList(), false))
        assertEquals(SystemAct.FORCE_STOP, SystemGuard.tapAct(settings, emptyList(), listOf("$settings:id/force_stop_button"), false))
        assertEquals(SystemAct.UNINSTALL, SystemGuard.tapAct(settings, listOf("Uninstall"), emptyList(), false))
        assertEquals(SystemAct.CLEAR_DATA, SystemGuard.tapAct(settings, listOf("Clear storage"), emptyList(), false))
        assertEquals(SystemAct.CLEAR_DATA, SystemGuard.tapAct(settings, listOf("Clear data"), emptyList(), false))
        // (in any app: a launcher's or a cleaner's Force stop / Uninstall too)
        assertEquals(SystemAct.UNINSTALL, SystemGuard.tapAct("com.android.launcher3", listOf("Uninstall"), emptyList(), false))
    }

    @Test
    fun ap1_pt21_restartAndSettings_onlyInTheSystemsOwnScreens() {
        assertEquals(SystemAct.RESTART, SystemGuard.tapAct("com.android.systemui", listOf("Restart"), emptyList(), false))
        assertEquals(SystemAct.RESTART, SystemGuard.tapAct("com.android.systemui", listOf("Power off"), emptyList(), false))
        assertEquals(SystemAct.RESTART, SystemGuard.tapAct(settings, listOf("Factory data reset"), emptyList(), false))
        assertNull(SystemGuard.tapAct("com.example.game", listOf("Restart"), emptyList(), false)) // a game's Restart
        assertEquals(SystemAct.SETTING, SystemGuard.tapAct(settings, listOf("Wi-Fi"), emptyList(), true)) // its switch
        assertEquals(SystemAct.SETTING, SystemGuard.tapAct(settings, listOf("Use Wi-Fi"), emptyList(), false))
        assertEquals(SystemAct.SETTING, SystemGuard.tapAct("com.coloros.settings.feature", listOf("Turn off"), emptyList(), false))
        assertNull(SystemGuard.tapAct(settings, listOf("Network & internet"), emptyList(), false)) // (only opens a page)
        assertNull(SystemGuard.tapAct("com.whatsapp", listOf("Notifications"), emptyList(), true)) // an app's own switch
        assertNull(SystemGuard.tapAct("com.google.android.gm", listOf("Send"), emptyList(), false))
        assertTrue(SystemGuard.settingsApp("com.android.settings"))
        assertTrue(SystemGuard.settingsApp("com.android.permissioncontroller"))
    }

    @Test
    fun ap1_pt21_phoneCommands() {
        assertEquals(SystemAct.FORCE_STOP, SystemGuard.shellAct("am force-stop com.google.android.gm"))
        assertEquals(SystemAct.UNINSTALL, SystemGuard.shellAct("pm uninstall --user 0 com.example"))
        assertEquals(SystemAct.CLEAR_DATA, SystemGuard.shellAct("pm clear com.google.android.gm"))
        assertEquals(SystemAct.RESTART, SystemGuard.shellAct("reboot"))
        assertEquals(SystemAct.RESTART, SystemGuard.shellAct("svc power reboot"))
        assertEquals(SystemAct.SETTING, SystemGuard.shellAct("settings put global airplane_mode_on 1"))
        assertEquals(SystemAct.SETTING, SystemGuard.shellAct("svc wifi disable"))
        assertEquals(SystemAct.SETTING, SystemGuard.shellAct("ls /sdcard && pm disable-user com.example"))
        assertNull(SystemGuard.shellAct("ls -la /sdcard"))
        assertNull(SystemGuard.shellAct("settings get global airplane_mode_on"))
        assertNull(SystemGuard.shellAct("pm list packages"))
        assertNull(SystemGuard.shellAct(""))
    }

    @Test
    fun ap1_pt21_cardWords() {
        assertEquals("Force stop an app in Settings (tap \u201CForce stop\u201D)", SystemGuard.summary(SystemAct.FORCE_STOP, "Force stop", "Settings"))
        assertEquals("Change a phone setting", SystemGuard.summary(SystemAct.SETTING, null, null))
        assertTrue(SystemGuard.refused("Uninstall an app").startsWith("BLOCKED"))
        assertTrue(SystemGuard.CARD_WAITING.startsWith("BLOCKED: a card is waiting"))
    }
}
