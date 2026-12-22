package app.maya.lite

/**
 * AG-1, phone test 20 (the tester couldn't tell why Flipkart's link, Croma's picture and Apple's row went wrong): Maya's
 * own record of one price research run, store by store: the addresses it tried, the product page's final address, the
 * price words it read, and how the page's picture came out. Written to Maya's files at the end of the run
 * (save_research_log: Android/data/app.maya/files/research/, pulled with adb). Pure.
 */
class ResearchLog(private val task: String = "", private val clock: () -> Long = { System.currentTimeMillis() }) {
    private class Store(
        val tried: MutableList<String> = mutableListOf(),
        var finalUrl: String = "",
        var price: String = "",
        var capture: String = "",
        val notes: MutableList<String> = mutableListOf(),
    )

    private val stores = LinkedHashMap<String, Store>()
    private val started = clock()

    /** Is there anything to write? */
    val isEmpty: Boolean get() = stores.isEmpty()

    private fun s(key: String): Store = stores.getOrPut(key.trim().lowercase().ifEmpty { "?" }) { Store() }

    /** An address Maya opened for [key] (a search page, a listing's link, a product page). */
    fun tried(key: String, url: String) {
        val u = url.trim()
        if (u.isEmpty()) return
        val st = s(key)
        if (st.tried.lastOrNull() != u) st.tried += u.take(400)
    }

    /** The product page's final address (after redirects, its canonical link) for the row. */
    fun finalUrl(key: String, url: String) {
        s(key).finalUrl = url.trim().take(400)
    }

    /** The price words read for [key] ("₹1,34,900", "from ₹1,34,900"). */
    fun price(key: String, text: String) {
        s(key).price = text.trim().take(80)
    }

    /** How the page's picture came out ("picture ok", "blank, then page text card"…). */
    fun capture(key: String, result: String) {
        s(key).capture = result.trim().take(160)
    }

    /** Anything else worth knowing ("page check: it showed \"E002\""). */
    fun note(key: String, text: String) {
        val st = s(key)
        if (st.notes.size < 12) st.notes += text.trim().take(240)
    }

    /**
     * The log as text, one block a store, with each store's final row from [table] (so the log, the table and the
     * step log say the same).
     */
    fun text(table: PriceTable? = null): String {
        val b = StringBuilder("Maya price research log\n")
        b.append("Task: ").append(task.trim().take(300)).append('\n')
        b.append("Started: ").append(started).append(" Written: ").append(clock()).append("\n\n")
        for ((k, st) in stores) {
            b.append("== ").append(PriceTable.display(k)).append('\n')
            st.tried.forEachIndexed { i, u -> b.append("  tried ").append(i + 1).append(": ").append(u).append('\n') }
            b.append("  final URL: ").append(st.finalUrl.ifEmpty { "(none)" }).append('\n')
            b.append("  price text: ").append(st.price.ifEmpty { "(none)" }).append('\n')
            b.append("  capture: ").append(st.capture.ifEmpty { "(none)" }).append('\n')
            st.notes.forEach { b.append("  note: ").append(it).append('\n') }
            val row = table?.all?.firstOrNull { StoreResearch.keyOf(it.store) == k || LiteScreen.norm(it.store) == LiteScreen.norm(PriceTable.display(k)) }
            if (row != null) b.append("  row: ").append(if (row.found) row.priceWords + " – " + row.link.ifEmpty { "no link" } else row.note.ifBlank { PriceTable.NOT_FOUND }).append('\n')
            // AG-1, phone test 21: a row with a price the log never read is said plainly (it shouldn't happen)
            if (row != null && row.found && st.price.isEmpty()) b.append("  warning: the row's price wasn't read from a checked page\n")
            b.append('\n')
        }
        return b.toString()
    }
}
