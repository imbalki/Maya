package app.maya.lite

/**
 * AP-1, phone test 19b ("send an SMS to big friend: Test message from Maya, please ignore", SMS Always rule, planner
 * on): one SMS went at 15:33:41, but Maya didn't see it go on the screen, the model went on (a tap on the microphone,
 * scrolling), and the summary said "nothing was sent … Checked against the plan, not done". The truth comes from the
 * phone, not the model: after a send attempt, the phone's sent messages (Telephony's sent box) are read for this text
 * to this number since just before the attempt. Found: the message went, and the task ends there.
 *
 * Pure (the rows come from LitePhone.smsSent), for JVM tests.
 */
object SmsProof {
    /** One row of the sent box: who it went to, its words, when (ms). */
    data class Row(val address: String?, val body: String?, val date: Long)

    /** How long before the attempt a row may be dated (clock steps between Maya and the SMS app). */
    const val SKEW_MS = 10_000L

    /** Waits (ms) between reads of the sent box right after a Send press (the row shows once the SMS went). */
    @JvmField
    val SETTLE_MS = longArrayOf(700L, 1000L, 1300L)

    /**
     * The earliest date a row may have to count for an attempt made at [attemptAt]: only messages from this attempt
     * on (a few seconds' skew), so the same test text sent a minute earlier by another run never counts.
     */
    @JvmStatic
    fun since(attemptAt: Long): Long = attemptAt - SKEW_MS

    /**
     * Does one of [rows] show [words] sent to [number] (null or blank: any number, the words alone decide) on or after
     * [since]? The words match set aside case, spacing and punctuation (or one cut short inside the other); the number
     * by its last 10 digits.
     */
    @JvmStatic
    fun matches(rows: List<Row>, number: String?, words: String, since: Long): Boolean {
        if (words.isBlank()) return false
        return rows.any { r ->
            r.date >= since && r.body != null && SendOnce.sameText(r.body, words) &&
                (number.isNullOrBlank() || sameNumber(r.address, number))
        }
    }

    /** The same phone number, however it is written ("+91 98765 43210", "09876543210", "9876543210"). */
    @JvmStatic
    fun sameNumber(a: String?, b: String?): Boolean {
        val x = digits(a)
        val y = digits(b)
        if (x.isEmpty() || y.isEmpty()) return false
        if (x.length < 7 || y.length < 7) return x == y
        return x.takeLast(10) == y.takeLast(10)
    }

    private fun digits(s: String?): String = s?.filter { it.isDigit() }.orEmpty()

    /**
     * The rows of `content query --uri content://sms/sent --projection date:hex(address):hex(body)` (Maya's shell
     * helper, where Maya itself may not read SMS): "Row: 0 date=1766400000000, hex(address)=2B39…, hex(body)=54…".
     */
    @JvmStatic
    fun parseShell(out: String): List<Row> {
        val rows = mutableListOf<Row>()
        for (line in out.lineSequence()) {
            val head = "Row: " + rows.size + " "
            if (!line.startsWith(head)) continue
            val m = SHELL_ROW.find(line.substring(head.length)) ?: continue
            val date = m.groupValues[1].toLongOrNull() ?: continue
            rows += Row(unhex(m.groupValues[2]), unhex(m.groupValues[3]), date)
        }
        return rows
    }

    private val SHELL_ROW = Regex("""^date=(\d+), hex\(address\)=([0-9A-Fa-f]*|NULL), hex\(body\)=([0-9A-Fa-f]*|NULL)\s*$""")

    private fun unhex(h: String): String? {
        if (h == "NULL") return null
        if (h.length % 2 != 0) return null
        val b = ByteArray(h.length / 2) { i -> h.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        return String(b, Charsets.UTF_8)
    }
}
