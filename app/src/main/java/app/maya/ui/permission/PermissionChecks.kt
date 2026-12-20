package app.maya.ui.permission

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import app.maya.LegacyBridge

/** UX-4: is each switch on, and which page of the phone's settings turns it on. */
object PermissionChecks {

    fun isOn(c: Context, kind: PermissionKind): Boolean = when (kind) {
        PermissionKind.ACCESSIBILITY -> LegacyBridge.accessibilityOn(c)
        PermissionKind.OVERLAY -> Settings.canDrawOverlays(c)
        PermissionKind.NOTIFICATION_ACCESS -> LegacyBridge.notificationAccessOn(c)
        PermissionKind.WIRELESS_DEBUGGING -> LegacyBridge.wirelessDebuggingOn(c)
    }

    /** Developer options are shown on this phone (needed before Wireless debugging can be found). */
    fun developerOptionsShown(c: Context): Boolean =
        Settings.Global.getInt(c.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1

    /**
     * The pages to try, most exact first: the first one the phone can open is used. Android's own Settings
     * scrolls to and marks the row named by ":settings:fragment_args_key"; a maker's Settings that doesn't know it
     * just opens the page.
     */
    fun intents(c: Context, kind: PermissionKind): List<Intent> {
        val pkg = Uri.parse("package:" + c.packageName)
        return when (kind) {
            PermissionKind.ACCESSIBILITY -> {
                val me = ComponentName(c, LegacyBridge.accessibilityServiceClass()).flattenToString()
                buildList {
                    if (Build.VERSION.SDK_INT >= 31) { // Maya's own page (Settings.ACTION_ACCESSIBILITY_DETAILS_SETTINGS)
                        add(Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME, me))
                    }
                    add(highlight(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), me))
                }
            }
            PermissionKind.OVERLAY -> listOf(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg),
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
            )
            PermissionKind.NOTIFICATION_ACCESS -> {
                val me = ComponentName(c, LegacyBridge.notificationServiceClass()).flattenToString()
                listOf( // Android 11+: Maya's own page
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, me),
                    highlight(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS), me),
                )
            }
            PermissionKind.WIRELESS_DEBUGGING ->
                if (developerOptionsShown(c)) {
                    listOf(
                        highlight(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), "toggle_adb_wireless"),
                        Intent(Settings.ACTION_SETTINGS),
                    )
                } else { // Developer options are hidden until Build number is tapped 7 times (About phone)
                    listOf(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS), Intent(Settings.ACTION_SETTINGS))
                }
        }
    }

    /** Opens the first page that works; false when none did. */
    fun open(c: Context, kind: PermissionKind): Boolean {
        for (i in intents(c, kind)) {
            try {
                c.startActivity(i)
                return true
            } catch (_: Exception) {
                // next one
            }
        }
        return false
    }

    private fun highlight(i: Intent, key: String): Intent {
        val args = Bundle()
        args.putString(":settings:fragment_args_key", key)
        return i.putExtra(":settings:fragment_args_key", key).putExtra(":settings:show_fragment_args", args)
    }
}
