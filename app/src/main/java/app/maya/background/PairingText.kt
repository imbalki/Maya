package app.maya.background

/**
 * PC-1 (phone test 7): reading "Pair with device" from the texts of every window on the screen. Pure, so it runs in
 * JVM tests; Background walks the windows and hands their texts here.
 *
 * Phone test 7 (realme Narzo 20, Android 11): Maya read only the Settings page behind the dialog (19 texts, no code),
 * never the dialog itself. Now every window counts (dialogs and system windows too), and a window is believed only
 * when it looks like the pairing dialog: its own field ids, an "address:port" beside the code, the dialog's own words,
 * or a settings app. Notifications (System UI) and Maya's own windows are never read, so a texted one-time code is
 * never taken for the pairing code.
 */
object PairingText {
    /** The code and the port "IP address & Port" shows (null when the window shows none: found another way). */
    data class Found(val code: String, val port: Int?)

    /** One window's texts as read (text and content description of each node, in order). */
    data class Window(
        val pkg: String?,
        val texts: List<String>,
        /** The dialog's own field ids were among its nodes (`:id/pairing_code`, `:id/ip_addr`, `:id/pairing_caption`). */
        val dialogFields: Boolean = false,
    )

    private val IPV4_PORT = Regex("""(?<![\w.:])(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3}):(\d{2,5})(?![\w.:])""")
    private val IPV6_PORT = Regex("""\[[0-9A-Fa-f]*:[0-9A-Fa-f:.]*(?:%[\w.]+)?]:(\d{2,5})(?![\w.:])""")
    /** Six digits standing alone (not part of a longer number, an address or a time). */
    private val SIX = Regex("""(?<![\d.:/])(\d{6})(?![\d.:/])""")
    /** Six digits written in two groups of three ("482 913", "482-913"). */
    private val THREE_THREE = Regex("""(?<![\d.:/])(\d{3})[ \u00a0\u202f-](\d{3})(?![\d.:/])""")

    /** Windows that are never the pairing dialog: notifications and the status bar, and Maya's own. */
    fun ignored(pkg: String?, own: String): Boolean {
        if (pkg == null) return false
        return pkg == "com.android.systemui" || pkg == own || pkg.startsWith("$own.") || pkg.startsWith("$own:")
    }

    /** Digits of any script as 0-9 (a phone in Hindi or Arabic shows its own digits). */
    fun asciiDigits(s: String): String {
        val b = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val d = Character.digit(cp, 10)
            if (d >= 0) b.append(('0' + d)) else b.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        return b.toString()
    }

    /** The ports shown as "address:port" in these texts (IPv4 or [IPv6]). */
    fun ports(texts: List<String>): Set<Int> {
        val out = LinkedHashSet<Int>()
        for (raw in texts) {
            val t = asciiDigits(raw)
            for (m in IPV4_PORT.findAll(t)) {
                if ((1..4).all { m.groupValues[it].toInt() <= 255 }) m.groupValues[5].toIntOrNull()?.let { if (it in 1..65535) out += it }
            }
            for (m in IPV6_PORT.findAll(t)) m.groupValues[1].toIntOrNull()?.let { if (it in 1..65535) out += it }
        }
        return out
    }

    /**
     * The one pairing code in one window's texts, or null (none, or two different ones: then the user types it).
     * A text that is the code alone wins; else a code inside a text ("Wi-Fi pairing code 482913"); else six single
     * digits in a row (a phone that draws each digit in a box of its own).
     */
    fun code(texts: List<String>): String? {
        val clean = texts.map { asciiDigits(it).trim() }
        val whole = clean.mapNotNull { t ->
            val squeezed = t.filterNot { it.isWhitespace() || it == '-' || it == '\u00a0' || it == '\u202f' }
            squeezed.takeIf { it.length == 6 && it.all(Char::isDigit) }
        }.toSet()
        if (whole.size == 1) return whole.first()
        if (whole.size > 1) return null
        val inside = LinkedHashSet<String>()
        for (t in clean) {
            if (IPV4_PORT.containsMatchIn(t) || IPV6_PORT.containsMatchIn(t)) continue // (an address's numbers aren't it)
            SIX.findAll(t).forEach { inside += it.groupValues[1] }
            THREE_THREE.findAll(t).forEach { inside += it.groupValues[1] + it.groupValues[2] }
        }
        if (inside.size == 1) return inside.first()
        if (inside.size > 1) return null
        // one digit per text, six in a row
        var run = StringBuilder()
        val runs = LinkedHashSet<String>()
        for (t in clean) {
            if (t.length == 1 && t[0].isDigit()) {
                run.append(t)
            } else {
                if (run.length == 6) runs += run.toString()
                run = StringBuilder()
            }
        }
        if (run.length == 6) runs += run.toString()
        return runs.singleOrNull()
    }

    /** Words that only the pairing dialog shows (the phone's own, from Settings, plus English). */
    val ENGLISH_LABELS = listOf("Pair with device", "Wi-Fi pairing code", "Wi\u2011Fi pairing code", "pairing code")

    private fun mentions(texts: List<String>, labels: Collection<String>): Boolean = texts.any { t ->
        labels.any { l -> l.isNotBlank() && t.contains(l.trim(), ignoreCase = true) }
    }

    /**
     * The pairing dialog's code and port, from all windows on the screen, or null. A window counts only when it looks
     * like the dialog (see the class note); when two do, the one with a port shown wins.
     */
    fun pick(windows: List<Window>, labels: Collection<String>, own: String): Found? {
        val all = labels + ENGLISH_LABELS
        var withoutPort: Found? = null
        for (w in windows) {
            if (ignored(w.pkg, own)) continue
            val code = code(w.texts) ?: continue
            val ports = ports(w.texts)
            val port = ports.singleOrNull()
            val settingsApp = w.pkg?.contains("settings", ignoreCase = true) == true
            val looksLikeDialog = w.dialogFields || port != null || mentions(w.texts, all) || settingsApp
            if (!looksLikeDialog) continue
            if (port != null) return Found(code, port)
            if (withoutPort == null) withoutPort = Found(code, null)
        }
        return withoutPort
    }

    /**
     * What the user typed in Maya's question ("Type the 6-digit code and port shown in Pair with device"): the code,
     * and the port when they gave it ("192.168.1.4:37123", or a 4- or 5-digit number beside the code). Null without a
     * code.
     */
    fun typed(said: String): Found? {
        val t = asciiDigits(said)
        val ports = ports(listOf(t))
        // the address goes first, so its numbers aren't read as the code
        val rest = IPV6_PORT.replace(IPV4_PORT.replace(t, " "), " ")
        val code = SIX.find(rest)?.groupValues?.get(1)
            ?: THREE_THREE.find(rest)?.let { it.groupValues[1] + it.groupValues[2] }
            ?: return null
        var port = ports.singleOrNull()
        if (port == null) {
            val others = Regex("""(?<![\d.:])(\d{4,5})(?![\d.:])""").findAll(rest.replaceFirst(code, " "))
                .mapNotNull { it.groupValues[1].toIntOrNull() }.filter { it in 1024..65535 }.toSet()
            port = others.singleOrNull()
        }
        return Found(code, port)
    }
}
