package app.maya.approvals

/** A change to the phone itself that Maya never makes without the user's yes on its card (SystemGuard). */
enum class SystemAct { FORCE_STOP, UNINSTALL, CLEAR_DATA, RESTART, SETTING }

/**
 * AP-1, phone test 21 r24: after Maya restarted, a stray "restart" message made a run plan to restart Gmail and open
 * Settings to force-stop it, while a question card was still up. Rules:
 *
 * - [tapAct]: a tap that force-stops or uninstalls an app, clears its data or storage, restarts or turns off the phone
 *   (or resets it), or changes a system setting (a switch, a box or a radio button in a Settings app, or its Turn on /
 *   Turn off / Enable / Disable / Allow / Deny buttons) is a system change;
 * - [shellAct]: the same by a phone command (am force-stop, pm uninstall, pm clear, reboot, settings put, svc …);
 * - both always get Maya's card, in every mode (Trust too), and no earlier OK covers them ([CARD_WAITING]: never while
 *   another card waits for the user's answer).
 *
 * Pure, for JVM tests.
 */
object SystemGuard {
    /** Settings apps of the common phone makes (and the system's power menu and permission screens). */
    private val SETTINGS_PKG = Regex(
        """(?i)^(?:com\.android\.settings|com\.android\.systemui|com\.coloros\.\w*settings\w*|com\.oplus\.\w*settings\w*|""" +
            """com\.oppo\.\w*settings\w*|com\.samsung\.android\.\w*settings\w*|com\.miui\.\w*settings\w*|com\.xiaomi\.\w*settings\w*|""" +
            """com\.android\.permissioncontroller|com\.google\.android\.permissioncontroller|com\.android\.packageinstaller|""" +
            """com\.google\.android\.packageinstaller|com\.realme\.\w*settings\w*|com\.vivo\.\w*settings\w*|com\.huawei\.\w*settings\w*)(?:$|\.)""",
    )

    /** Is [pkg] a Settings app (or the system's power menu, permission screens, installer)? */
    @JvmStatic
    fun settingsApp(pkg: String?): Boolean = pkg != null && (SETTINGS_PKG.containsMatchIn(pkg) || pkg.endsWith(".settings"))

    private val FORCE_STOP = Regex("""(?iu)^[^\p{L}]*(?:force stop|force-stop|force close|stop app|end app|kill app|forcer l'arrêt|beenden erzwingen|forzar detención|forza interruzione|ज़बरदस्ती रोकें|強制停止|강제 중지|强行停止)[^\p{L}]*$""")
    private val UNINSTALL = Regex("""(?iu)^[^\p{L}]*(?:uninstall|uninstall app|uninstall updates|remove app|delete app|désinstaller|deinstallieren|desinstalar|disinstalla|अनइंस्टॉल करें|アンインストール|제거|卸载)[^\p{L}]*$""")
    private val CLEAR_DATA = Regex("""(?iu)^[^\p{L}]*(?:clear data|clear all data|clear storage|clear cache|delete app data|clear app data|manage space|reset app|effacer les données|daten löschen|borrar datos|cancella dati|डेटा साफ़ करें|データを消去|데이터 삭제|清除数据)[^\p{L}]*$""")
    private val RESTART = Regex("""(?iu)^[^\p{L}]*(?:restart|reboot|power off|shut down|shutdown|turn off phone|factory reset|factory data reset|erase all data|reset phone|reset all settings|reset settings|redémarrer|éteindre|neu starten|ausschalten|reiniciar|apagar|riavvia|spegni|रीस्टार्ट|再起動|電源を切る|다시 시작|전원 끄기|重新启动|关机)[^\p{L}]*$""")
    private val TOGGLE = Regex("""(?iu)^[^\p{L}]*(?:on|off|turn on|turn off|enable|disable|allow|deny|don't allow|use .+|activer|désactiver|aktivieren|deaktivieren|activar|desactivar|attiva|disattiva|चालू करें|बंद करें)[^\p{L}]*$""")

    private val FORCE_STOP_ID = Regex("""(?i)(?:force_?stop|forcestop)""")
    private val UNINSTALL_ID = Regex("""(?i)(?:^|[_./:])uninstall""")
    private val CLEAR_ID = Regex("""(?i)(?:clear_?(?:data|storage|cache)|reset_?app)""")

    /**
     * What a tap on this button changes on the phone, or null. labels: the button's words and descriptions (with its
     * label children); ids: its view ids; checkable: it (or its row's own switch) is a switch, box or radio button.
     */
    @JvmStatic
    fun tapAct(pkg: String?, labels: List<String?>, ids: List<String?>, checkable: Boolean): SystemAct? {
        val words = labels.mapNotNull { it?.trim()?.takeIf { s -> s.isNotEmpty() && s.length <= 60 } }
        val idTails = ids.mapNotNull { it?.substringAfterLast('/')?.takeIf { s -> s.isNotBlank() } }
        val settings = settingsApp(pkg)
        // force stop, uninstall and clear data: in any app (Settings' App info, a launcher's menu, a cleaner app)
        if (words.any { FORCE_STOP.matches(it) } || (settings && idTails.any { FORCE_STOP_ID.containsMatchIn(it) })) return SystemAct.FORCE_STOP
        if (words.any { UNINSTALL.matches(it) } || (settings && idTails.any { UNINSTALL_ID.containsMatchIn(it) })) return SystemAct.UNINSTALL
        if (words.any { CLEAR_DATA.matches(it) } || (settings && idTails.any { CLEAR_ID.containsMatchIn(it) })) return SystemAct.CLEAR_DATA
        if (!settings) return null
        // restart or power off: only in the system's own screens (a game's "Restart" is no phone restart)
        if (words.any { RESTART.matches(it) }) return SystemAct.RESTART
        if (checkable || words.any { TOGGLE.matches(it) }) return SystemAct.SETTING
        return null
    }

    private val SHELL_FORCE = Regex("""(?i)(?:^|[\s;&|(])(?:am\s+(?:force-stop|kill|kill-all|crash)|killall|pkill|kill\s+-9)\b""")
    private val SHELL_UNINSTALL = Regex("""(?i)(?:^|[\s;&|(])(?:pm|cmd\s+package)\s+uninstall\b""")
    private val SHELL_CLEAR = Regex("""(?i)(?:^|[\s;&|(])(?:pm|cmd\s+package)\s+(?:clear|trim-caches)\b""")
    private val SHELL_RESTART = Regex("""(?i)(?:^|[\s;&|(])(?:reboot|svc\s+power\s+(?:reboot|shutdown)|setprop\s+sys\.powerctl|am\s+broadcast\s+.*(?:REBOOT|ACTION_SHUTDOWN|MASTER_CLEAR)|recovery\s+--wipe)""")
    private val SHELL_SETTING = Regex(
        """(?i)(?:^|[\s;&|(])(?:settings\s+(?:put|delete|reset)|svc\s+(?:wifi|data|bluetooth|nfc|usb)|cmd\s+(?:wifi|bluetooth_manager|connectivity|netpolicy|location|display|overlay|appops|role|device_config)\b|""" +
            """pm\s+(?:disable|disable-user|enable|hide|unhide|suspend|unsuspend|grant|revoke|set-home-activity|reset-permissions)\b|appops\s+(?:set|reset)\b|setprop\s|wm\s+(?:size|density)\b|dumpsys\s+deviceidle\s+(?:force|enable|disable))""",
    )

    /** What a phone command changes on the phone, or null. */
    @JvmStatic
    fun shellAct(command: String?): SystemAct? {
        val c = command?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            SHELL_UNINSTALL.containsMatchIn(c) -> SystemAct.UNINSTALL
            SHELL_CLEAR.containsMatchIn(c) -> SystemAct.CLEAR_DATA
            SHELL_RESTART.containsMatchIn(c) -> SystemAct.RESTART
            SHELL_FORCE.containsMatchIn(c) -> SystemAct.FORCE_STOP
            SHELL_SETTING.containsMatchIn(c) -> SystemAct.SETTING
            else -> null
        }
    }

    /** The card's words (UX-8): what changes, the button, the app it is in. */
    @JvmStatic
    fun summary(act: SystemAct, label: String?, appName: String?): String {
        val btn = label?.trim()?.takeIf { it.isNotEmpty() }?.let { " (tap \u201C" + CommitGuard.cut(it, 40) + "\u201D)" } ?: ""
        val inApp = appName?.trim()?.takeIf { it.isNotEmpty() }?.let { " in $it" } ?: ""
        return when (act) {
            SystemAct.FORCE_STOP -> "Force stop an app$inApp$btn"
            SystemAct.UNINSTALL -> "Uninstall an app$inApp$btn"
            SystemAct.CLEAR_DATA -> "Clear an app's data$inApp$btn"
            SystemAct.RESTART -> "Restart or turn off the phone$inApp$btn"
            SystemAct.SETTING -> "Change a phone setting$inApp$btn"
        }
    }

    /** Said when the user didn't say yes to a system change. */
    @JvmStatic
    fun refused(summary: String): String = "BLOCKED by Maya's safety rule: the user did not approve \u201C" +
        summary.lineSequence().first() + "\u201D. Nothing was changed. Don't retry it or try another way; ask the user what they want."

    /** Said when a phone action or a system change comes while a card waits for the user's answer. */
    const val CARD_WAITING = "BLOCKED: a card is waiting for the user's answer. Nothing was done; wait for their answer " +
        "before anything else on the phone."
}
