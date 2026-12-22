package app.maya.miniapp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** MA-3, WI-3: the app's data (rows, CSV) and the widget's summary lines. */
class MiniAppDataTest {
    private val ist = TimeZone.getTimeZone("Asia/Kolkata")

    private fun at(y: Int, m: Int, d: Int): Long = Calendar.getInstance(ist).apply {
        clear()
        set(y, m - 1, d, 10, 0, 0)
    }.timeInMillis

    @Test
    fun ma3_rows_addUpdateDelete() {
        val d = MiniAppData.read("")
        val a = MiniAppData.addRow(d, JSONObject().put("amount", 320).put("to", "Swiggy"), 1000L)
        val b = MiniAppData.addRow(d, JSONObject().put("amount", 50).put("id", a.getString("id")), 1000L)
        assertNotEquals(a.getString("id"), b.getString("id")) // (a taken id gets a new one)
        assertEquals(1000L, a.getLong("added"))
        assertEquals(2, MiniAppData.rows(d).size)
        val u = MiniAppData.updateRow(d, a.getString("id"), JSONObject().put("comment", "team lunch").put("id", "x"))!!
        assertEquals("team lunch", u.getString("comment"))
        assertEquals(a.getString("id"), u.getString("id"))
        assertNull(MiniAppData.updateRow(d, "nope", JSONObject()))
        assertTrue(MiniAppData.deleteRow(d, b.getString("id")))
        assertFalse(MiniAppData.deleteRow(d, b.getString("id")))
        assertEquals(1, MiniAppData.rows(d).size)
        // data.json read leniently
        assertEquals(2, MiniAppData.rows(MiniAppData.read("[{\"a\":1},{\"a\":2}]")).size)
        assertEquals(0, MiniAppData.rows(MiniAppData.read("garbage")).size)
        val why = StringBuilder()
        assertNull(MiniAppData.checked("{bad", why))
        assertTrue(why.toString().startsWith("not valid JSON"))
        assertNull(MiniAppData.checked("42"))
    }

    @Test
    fun ma3_csv_quotesAndColumns() {
        val d = MiniAppData.read("{\"rows\":[{\"id\":\"r1\",\"date\":\"2026-12-22\",\"amount\":320,\"to\":\"Swiggy, Madurai\",\"remarks\":\"said \\\"hi\\\"\"},{\"id\":\"r2\",\"amount\":50,\"comment\":\"line1\\nline2\"}]}")
        val csv = MiniAppData.csv(d)
        val header = csv.substringBefore("\n").split(",")
        assertEquals(setOf("date", "amount", "to", "remarks", "comment", "id"), header.toSet())
        assertEquals("id", header.last()) // (Maya's own id last)
        assertTrue(csv.contains("\"Swiggy, Madurai\""))
        assertTrue(csv.contains("\"said \"\"hi\"\"\""))
        assertTrue(csv.contains("\"line1\nline2\""))
        assertTrue(csv.trimEnd().split("\n").drop(1).first().endsWith(",r1"))
    }

    @Test
    fun ma3_number_asPeopleWriteMoney() {
        assertEquals(1250.5, MiniAppData.number("₹1,250.50")!!, 0.001)
        assertEquals(125000.0, MiniAppData.number("Rs. 1,25,000")!!, 0.001)
        assertEquals(-45.0, MiniAppData.number("-45")!!, 0.001)
        assertEquals(12.0, MiniAppData.number(12)!!, 0.001)
        assertNull(MiniAppData.number("none"))
        assertNull(MiniAppData.number(null))
    }

    @Test
    fun wi3_summary_thisMonth_last_count() {
        val m = MiniAppManifest.parse("""{"name":"Expense tracker","widget":{"title":"Expenses","lines":[
            {"label":"This month","op":"sum","field":"amount","period":"month","date":"date","prefix":"₹"},
            {"label":"Last","op":"last","field":"to","with":"amount"},
            {"label":"Today","op":"count","period":"today"},
            {"label":"Entries","op":"count"}]}}""")!!
        val data = MiniAppData.read("""{"rows":[
            {"date":"2026-11-30","amount":"₹1,000","to":"Rent"},
            {"date":"2026-12-01","amount":2500,"to":"Kool Maxx supplies"},
            {"date":"22/12/2026","amount":"1,750.00","to":"Swiggy"},
            {"date":"22 Dec 2026","amount":320,"to":"Auto"}]}""")
        val v = WidgetSummary.render(m, data, at(2026, 12, 22), zone = ist)
        assertEquals("Expenses", v.title)
        assertEquals(listOf("This month: ₹4,570", "Last: Auto · 320", "Today: 2", "Entries: 4"), v.lines)
        // the app's own lines (maya.setWidget) win
        val own = JSONObject("{\"title\":\"Spent\",\"lines\":[\"₹4,570 this month\"]}")
        assertEquals(WidgetSummary.View("Spent", listOf("₹4,570 this month")), WidgetSummary.render(m, data, at(2026, 12, 22), own, ist))
        // no widget lines: the count, or what to do
        val plain = MiniAppManifest.parse("{\"name\":\"Petrol log\"}")!!
        assertEquals(listOf("Nothing yet. Tap to open."), WidgetSummary.render(plain, MiniAppData.read(""), 0L, zone = ist).lines)
        assertEquals(listOf("4 entries"), WidgetSummary.render(plain, data, 0L, zone = ist).lines)
    }

    @Test
    fun wi3_money_andDates() {
        assertEquals("4,250", WidgetSummary.money(4250.0))
        assertEquals("1,25,000", WidgetSummary.money(125000.0))
        assertEquals("99.50", WidgetSummary.money(99.5))
        assertEquals("-12", WidgetSummary.money(-12.0))
        assertEquals("7.0", WidgetSummary.money(7.0, 1))
        val row = JSONObject().put("a", "2026-12-22T10:30").put("b", "12/01/2026").put("c", "Dec 5, 2026").put("d", 1766400000L).put("e", "soon")
        assertEquals(at(2026, 12, 22) / 86_400_000, WidgetSummary.dateOf(row, "a", ist)!! / 86_400_000)
        val cal = Calendar.getInstance(ist).apply { timeInMillis = WidgetSummary.dateOf(row, "b", ist)!! }
        assertEquals(Calendar.JANUARY, cal.get(Calendar.MONTH)) // (day first, as in India)
        assertEquals(12, cal.get(Calendar.DAY_OF_MONTH))
        assertEquals(5, Calendar.getInstance(ist).apply { timeInMillis = WidgetSummary.dateOf(row, "c", ist)!! }.get(Calendar.DAY_OF_MONTH))
        assertEquals(1766400000L * 1000, WidgetSummary.dateOf(row, "d", ist))
        assertNull(WidgetSummary.dateOf(row, "e", ist))
    }
}
