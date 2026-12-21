package app.maya.ui.permission

/**
 * Phone test 13: the bubble sat on Maya's own switch on the phone's Accessibility settings page. It keeps away from
 * the phone's Settings while they show accessibility or Maya itself (its switch, its "full control" dialog, its app
 * page) and from Maya's own permission screens. Pure, so it is unit-tested.
 */
object PermissionPage {
    /** A Settings app (Android's own, or a maker's). */
    @JvmStatic
    fun isSettings(pkg: String?): Boolean = pkg != null && (pkg == "com.android.settings" || pkg.contains("settings", ignoreCase = true))

    /**
     * Is the front window a page where the user turns Maya on? [pkg]: its app; [className]: the screen's class (from
     * the window's last state change, may be null); [title]: the window's title; [texts]: some of the page's texts;
     * [appName]: "Maya".
     */
    @JvmStatic
    fun isMayaPermissionPage(pkg: String?, className: String?, title: String?, texts: List<String>, appName: String): Boolean {
        if (!isSettings(pkg)) return false
        if (className?.contains("accessib", ignoreCase = true) == true) return true
        if (title?.contains("accessib", ignoreCase = true) == true) return true
        return texts.any { it.contains("accessib", ignoreCase = true) || it.trim().equals(appName, ignoreCase = true) ||
            it.contains("use $appName", ignoreCase = true) || it.contains("$appName to have full control", ignoreCase = true) }
    }

    /** Maya's own screens that send the user to a permission (by their class's simple name). */
    @JvmStatic
    fun isOwnPermissionScreen(simpleName: String): Boolean =
        simpleName.contains("Permission") || simpleName == "SetupActivity" || simpleName == "CheckActivity"
}
