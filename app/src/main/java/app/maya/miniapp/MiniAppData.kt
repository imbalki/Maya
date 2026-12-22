package app.maya.miniapp

import org.json.JSONArray
import org.json.JSONObject

/**
 * MA-3: a mini app's data.json. By convention an object with a "rows" array (the bridge's addRow/updateRow/deleteRow
 * work on it); the app may keep other keys too (getData/setData read and write the whole object). Pure.
 */
object MiniAppData {
    const val ROWS = "rows"
    const val ID = "id"
    const val ADDED = "added"

    /** The largest data.json Maya keeps (2 MB). */
    const val MAX_CHARS = 2_000_000

    fun empty(): JSONObject = JSONObject().put(ROWS, JSONArray())

    /** data.json's text read leniently: an object (a bare array becomes its rows); anything else is empty data. */
    @JvmStatic
    fun read(text: String?): JSONObject {
        val t = text?.trim().orEmpty()
        if (t.isEmpty()) return empty()
        return try {
            when (val v = org.json.JSONTokener(t).nextValue()) {
                is JSONObject -> v.also { if (it.opt(ROWS) !is JSONArray) it.put(ROWS, JSONArray()) }
                is JSONArray -> JSONObject().put(ROWS, v)
                else -> empty()
            }
        } catch (e: Exception) {
            empty()
        }
    }

    /**
     * The text to save for what an app gave setData, or null with why in [why] (not JSON, not an object, too big).
     */
    @JvmStatic
    fun checked(text: String?, why: StringBuilder? = null): String? {
        val t = text?.trim().orEmpty()
        if (t.length > MAX_CHARS) {
            why?.append("data is over 2 MB")
            return null
        }
        val v = try {
            org.json.JSONTokener(t).nextValue()
        } catch (e: Exception) {
            why?.append("not valid JSON: ")?.append(e.message)
            return null
        }
        val o = when (v) {
            is JSONObject -> v
            is JSONArray -> JSONObject().put(ROWS, v)
            else -> {
                why?.append("data must be a JSON object")
                return null
            }
        }
        return o.toString()
    }

    /** A new row's id: "r" and the time, with a counter for rows added in the same millisecond. */
    @JvmStatic
    fun newId(now: Long, taken: Set<String>): String {
        var id = "r$now"
        var k = 1
        while (id in taken) id = "r$now-${k++}"
        return id
    }

    private fun ids(rows: JSONArray): Set<String> = (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.optString(ID)?.takeIf { s -> s.isNotEmpty() } }.toSet()

    /** [row] added to [data]'s rows, with an id and the time it was added when it has none. Returns the row as kept. */
    @JvmStatic
    fun addRow(data: JSONObject, row: JSONObject, now: Long): JSONObject {
        val rows = data.optJSONArray(ROWS) ?: JSONArray().also { data.put(ROWS, it) }
        val r = JSONObject(row.toString())
        val id = r.optString(ID).trim()
        if (id.isEmpty() || id in ids(rows)) r.put(ID, newId(now, ids(rows)))
        if (!r.has(ADDED)) r.put(ADDED, now)
        rows.put(r)
        return r
    }

    private fun indexOf(rows: JSONArray, id: String): Int {
        for (i in 0 until rows.length()) if (rows.optJSONObject(i)?.optString(ID) == id) return i
        // (an index, for an app that counts rows instead)
        val n = id.toIntOrNull()
        return if (n != null && n in 0 until rows.length() && rows.optJSONObject(n)?.has(ID) != true) n else -1
    }

    /** The row with [id] changed by [fields] (its id stays); null when there is no such row. */
    @JvmStatic
    fun updateRow(data: JSONObject, id: String, fields: JSONObject): JSONObject? {
        val rows = data.optJSONArray(ROWS) ?: return null
        val i = indexOf(rows, id)
        if (i < 0) return null
        val r = rows.optJSONObject(i) ?: return null
        for (k in fields.keys()) if (k != ID) r.put(k, fields.get(k))
        return r
    }

    @JvmStatic
    fun deleteRow(data: JSONObject, id: String): Boolean {
        val rows = data.optJSONArray(ROWS) ?: return false
        val i = indexOf(rows, id)
        if (i < 0) return false
        rows.remove(i)
        return true
    }

    @JvmStatic
    fun rows(data: JSONObject): List<JSONObject> {
        val a = data.optJSONArray(ROWS) ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }

    /**
     * MA-3: the rows as CSV (a header of every field in the order first seen, Maya's own id and added last); values
     * with a comma, quote or line break are quoted. Nested values are written as JSON.
     */
    @JvmStatic
    fun csv(data: JSONObject): String {
        val rows = rows(data)
        val cols = LinkedHashSet<String>()
        rows.forEach { r -> r.keys().forEach { if (it != ID && it != ADDED) cols += it } }
        val all = cols.toList() + listOf(ID, ADDED).filter { k -> rows.any { it.has(k) } }
        val b = StringBuilder(all.joinToString(",") { cell(it) }).append('\n')
        for (r in rows) b.append(all.joinToString(",") { k -> cell(if (r.has(k) && !r.isNull(k)) r.get(k).toString() else "") }).append('\n')
        return b.toString()
    }

    private fun cell(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    /**
     * A number from a value as people write money ("₹1,250.50", "Rs. 300", "-45", 12): null when there is none.
     * Indian grouping (1,25,000) is read too.
     */
    @JvmStatic
    fun number(v: Any?): Double? {
        when (v) {
            null, JSONObject.NULL -> return null
            is Number -> return v.toDouble()
        }
        val s = v.toString()
        val m = Regex("-?\\d[\\d,]*(\\.\\d+)?").find(s) ?: return null
        val neg = m.value.startsWith("-") || Regex("^\\s*-").containsMatchIn(s)
        val d = m.value.removePrefix("-").replace(",", "").toDoubleOrNull() ?: return null
        return if (neg) -d else d
    }
}
