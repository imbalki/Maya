package app.maya.miniapp

import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone

/**
 * WI-3: the home-screen widget's words for a mini app: its title and up to four lines, each worked out from data.json
 * by the manifest's [WidgetSpec] ("This month: ₹4,250", "Last: Swiggy · ₹320", "Entries: 12"). A mini app may also
 * set its own lines with maya.setWidget (kept in widget.json), which then take the place of these. Pure.
 */
object WidgetSummary {
    data class View(val title: String, val lines: List<String>)

    /** What the widget shows for [m] with [data] at [now] (the phone's [zone] for "today" and "this month"). */
    @JvmStatic
    @JvmOverloads
    fun render(m: MiniAppManifest, data: JSONObject, now: Long, own: JSONObject? = null, zone: TimeZone = TimeZone.getDefault()): View {
        ownView(m, own)?.let { return it }
        val spec = m.widget
        val rows = MiniAppData.rows(data)
        if (spec == null || spec.lines.isEmpty()) {
            return View(spec?.title?.ifBlank { null } ?: m.name, listOf(if (rows.isEmpty()) "Nothing yet. Tap to open." else "${rows.size} " + if (rows.size == 1) "entry" else "entries"))
        }
        val lines = spec.lines.take(WidgetSpec.MAX_LINES).map { line(it, rows, now, zone) }
        return View(spec.title.ifBlank { m.name }, lines)
    }

    /** The app's own lines (maya.setWidget), or null when it set none. */
    private fun ownView(m: MiniAppManifest, own: JSONObject?): View? {
        if (own == null) return null
        val a = own.optJSONArray("lines") ?: return null
        val lines = (0 until a.length()).map { a.optString(it).trim().take(60) }.filter { it.isNotEmpty() && it != "null" }.take(WidgetSpec.MAX_LINES)
        if (lines.isEmpty()) return null
        return View(own.optString("title").trim().take(30).ifEmpty { m.widget?.title?.ifBlank { null } ?: m.name }, lines)
    }

    /** One line: "label: value". */
    @JvmStatic
    fun line(l: WidgetSpec.Line, all: List<JSONObject>, now: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val rows = all.filter { inPeriod(it, l, now, zone) }
        val value = when (l.op) {
            "count" -> rows.size.toString()
            "sum", "avg", "min", "max" -> {
                val nums = rows.mapNotNull { MiniAppData.number(it.opt(l.field)) }
                if (nums.isEmpty()) "–" else {
                    val v = when (l.op) {
                        "sum" -> nums.sum()
                        "avg" -> nums.average()
                        "min" -> nums.min()
                        else -> nums.max()
                    }
                    l.prefix + money(v, l.decimals) + l.suffix
                }
            }
            "last", "first", "text" -> {
                val r = (if (l.op == "first") rows.firstOrNull() else rows.lastOrNull())
                if (r == null) "–" else {
                    val main = shown(r.opt(l.field), l)
                    val extra = if (l.with.isNotEmpty()) shown(r.opt(l.with), l.copy(field = l.with)) else ""
                    listOf(main, extra).filter { it.isNotEmpty() && it != "–" }.joinToString(" · ").ifEmpty { "–" }
                }
            }
            else -> rows.size.toString()
        }
        return if (l.label.isEmpty()) value else "${l.label}: $value"
    }

    private fun shown(v: Any?, l: WidgetSpec.Line): String {
        if (v == null || v == JSONObject.NULL) return "–"
        if (v is Number) return l.prefix + money(v.toDouble(), l.decimals) + l.suffix
        return v.toString().trim().take(40).ifEmpty { "–" }
    }

    /** 4250.0 → "4,250"; 99.5 → "99.50"; with [decimals] ≥ 0 that many. Indian grouping above 99,999 (1,25,000). */
    @JvmStatic
    fun money(v: Double, decimals: Int = -1): String {
        val d = if (decimals >= 0) decimals else if (Math.abs(v - Math.rint(v)) < 0.005) 0 else 2
        val neg = v < 0
        val s = String.format(java.util.Locale.ROOT, "%." + d + "f", Math.abs(v))
        val whole = s.substringBefore('.')
        val frac = if (s.contains('.')) "." + s.substringAfter('.') else ""
        val grouped = if (whole.length <= 3) whole else {
            val last3 = whole.takeLast(3)
            var rest = whole.dropLast(3)
            val parts = mutableListOf<String>()
            // (Indian grouping: twos above the last three; 12,345 reads the same either way)
            while (rest.length > 2) {
                parts.add(0, rest.takeLast(2))
                rest = rest.dropLast(2)
            }
            if (rest.isNotEmpty()) parts.add(0, rest)
            parts.joinToString(",") + "," + last3
        }
        return (if (neg) "-" else "") + grouped + frac
    }

    /** Is [row] in the line's period ("all" always)? Its date from its date field, else the time it was added. */
    @JvmStatic
    fun inPeriod(row: JSONObject, l: WidgetSpec.Line, now: Long, zone: TimeZone = TimeZone.getDefault()): Boolean {
        if (l.period == "all") return true
        val t = dateOf(row, l.date, zone) ?: row.optLong(MiniAppData.ADDED, 0L).takeIf { it > 0 } ?: return false
        val a = Calendar.getInstance(zone).apply { timeInMillis = t }
        val b = Calendar.getInstance(zone).apply { timeInMillis = now }
        return when (l.period) {
            "today" -> a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
            "week" -> t <= now + 60_000 && now - t < 7L * 24 * 3600 * 1000
            "month" -> a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.MONTH) == b.get(Calendar.MONTH)
            "year" -> a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
            else -> true
        }
    }

    private val ISO = Regex("(\\d{4})-(\\d{1,2})-(\\d{1,2})")
    private val DMY = Regex("(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{4})")
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val WORDY = Regex("(?i)(\\d{1,2})\\s*(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*,?\\s*(\\d{4})")
    private val WORDY_US = Regex("(?i)(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\\s+(\\d{1,2}),?\\s*(\\d{4})")

    /**
     * A row's date as a time: a number (ms, or seconds when small), "2026-12-22", "22/12/2026" (day first, as in
     * India), "22 Dec 2026" or "Dec 22, 2026". Null when the field holds none.
     */
    @JvmStatic
    fun dateOf(row: JSONObject, field: String, zone: TimeZone = TimeZone.getDefault()): Long? {
        val v = row.opt(field) ?: return null
        if (v is Number) return v.toLong().let { if (it in 1..99_999_999_999L) it * 1000 else it }
        val s = v.toString()
        fun at(y: Int, m: Int, d: Int): Long? {
            if (m !in 1..12 || d !in 1..31 || y < 1970) return null
            return Calendar.getInstance(zone).apply {
                clear()
                set(y, m - 1, d, 12, 0, 0)
            }.timeInMillis
        }
        ISO.find(s)?.let { return at(it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt()) }
        DMY.find(s)?.let { return at(it.groupValues[3].toInt(), it.groupValues[2].toInt(), it.groupValues[1].toInt()) }
        WORDY.find(s)?.let { return at(it.groupValues[3].toInt(), MONTHS.indexOf(it.groupValues[2].lowercase()) + 1, it.groupValues[1].toInt()) }
        WORDY_US.find(s)?.let { return at(it.groupValues[3].toInt(), MONTHS.indexOf(it.groupValues[1].lowercase()) + 1, it.groupValues[2].toInt()) }
        return null
    }
}
