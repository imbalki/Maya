package app.maya.ui

import app.maya.ui.permission.PermissionPage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phone test 13: the bubble keeps away from the pages where the user turns Maya on. */
class PermissionPageTest {
    @Test
    fun accessibilitySettings_byClassOrTitle() {
        assertTrue(PermissionPage.isMayaPermissionPage("com.android.settings",
            "com.android.settings.Settings\$AccessibilitySettingsActivity", null, emptyList(), "Maya"))
        assertTrue(PermissionPage.isMayaPermissionPage("com.android.settings", "com.android.settings.SubSettings",
            "Accessibility", emptyList(), "Maya"))
    }

    @Test
    fun mayasOwnSwitchPage_andFullControlDialog() {
        assertTrue(PermissionPage.isMayaPermissionPage("com.android.settings", "com.android.settings.SubSettings",
            null, listOf("Maya", "Use Maya", "Maya shortcut"), "Maya"))
        assertTrue(PermissionPage.isMayaPermissionPage("com.android.settings", null, null,
            listOf("Allow Maya to have full control of your device?"), "Maya"))
    }

    @Test
    fun otherSettingsPages_andOtherApps_notCounted() {
        assertFalse(PermissionPage.isMayaPermissionPage("com.android.settings", "com.android.settings.SubSettings",
            "Wi-Fi", listOf("Wi-Fi", "Saved networks"), "Maya"))
        assertFalse(PermissionPage.isMayaPermissionPage("com.whatsapp", null, "Accessibility", listOf("Maya"), "Maya"))
    }

    @Test
    fun ownPermissionScreens() {
        assertTrue(PermissionPage.isOwnPermissionScreen("PermissionGuideActivity"))
        assertTrue(PermissionPage.isOwnPermissionScreen("AppPermissionsActivity"))
        assertTrue(PermissionPage.isOwnPermissionScreen("SetupActivity"))
        assertFalse(PermissionPage.isOwnPermissionScreen("ChatActivity"))
    }
}
