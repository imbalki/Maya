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
    private val planned = mutableListOf<String>()
    private var ending = ""

    /** Is there anything to write? */
    val isEmpty: Boolean get() = stores.isEmpty() && planned.isEmpty()

    /**
     * AG-1, phone test 23 (one run wrote no research log): the stores the run means to check (place keys), so the log
     * names each of them, the ones never reached too.
     */
    fun plan(keys: List<String>) {
        for (k in keys) {
            val n = k.trim().lowercase()
            if (n.isNotEmpty() && n !in planned) planned += n
        }
    }

    /** AG-1, phone test 23: how the run ended ("finished", "stopped by the user", "ended early: …"), the last word kept. */
    fun end(how: String) {
        ending = how.trim().take(200)
    }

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
        b.append("Started: ").append(started).append(" Written: ").append(clock()).append('\n')
        if (ending.isNotEmpty()) b.append("Run: ").append(ending).append('\n')
        b.append('\n')
        // AG-1, phone test 23: every planned store, in order, then any other the run touched
        for (k in planned) if (k !in stores) stores[k] = Store()
        val order = planned.filter { it in stores } + stores.keys.filter { it !in planned }
        for (k in order) {
            val st = stores.getValue(k)
            b.append("== ").append(PriceTable.display(k)).append('\n')
            st.tried.forEachIndexed { i, u -> b.append("  tried ").append(i + 1).append(": ").append(u).append('\n') }
            b.append("  final URL: ").append(st.finalUrl.ifEmpty { "(none)" }).append('\n')
            b.append("  price text: ").append(st.price.ifEmpty { "(none)" }).append('\n')
            b.append("  capture: ").append(st.capture.ifEmpty { "(none)" }).append('\n')
            st.notes.forEach { b.append("  note: ").append(it).append('\n') }
            val row = table?.all?.firstOrNull { StoreResearch.keyOf(it.store) == k || LiteScreen.norm(it.store) == LiteScreen.norm(PriceTable.display(k)) }
            // AG-1, phone test 23: each store's outcome said plainly, with the variant priced and its picture's file
            b.append("  outcome: ").append(outcome(st, row)).append('\n')
            if (row != null && row.found) {
                val v = row.variant.ifBlank { StoreMatch.variant(row.product, row.link) }
                if (v.isNotBlank()) b.append("  variant: ").append(v).append(if (row.starting) " (starting price)" else "").append('\n')
                b.append("  link: ").append(row.link.ifEmpty { "(none)" }).append('\n')
            }
            b.append("  picture file: ").append(PICTURE.find(st.capture)?.value ?: "(none)").append('\n')
            if (row != null) b.append("  row: ").append(if (row.found) row.priceWords + " – " + row.link.ifEmpty { "no link" } else row.note.ifBlank { PriceTable.NOT_FOUND }).append('\n')
            // AG-1, phone test 21: a row with a price the log never read is said plainly (it shouldn't happen)
            if (row != null && row.found && st.price.isEmpty()) b.append("  warning: the row's price wasn't read from a checked page\n")
            b.append('\n')
        }
        return b.toString()
    }

    private val PICTURE = Regex("Maya_[A-Za-z0-9_.-]+\\.(jpg|jpeg|png)")

    private fun outcome(st: Store, row: PriceTable.Row?): String = when {
        row != null && row.found -> "price " + row.priceWords
        row != null -> row.note.ifBlank { PriceTable.NOT_FOUND }
        st.tried.isEmpty() && st.notes.isEmpty() -> "not reached" + if (ending.isNotEmpty()) " (the run ended before it)" else ""
        else -> "no row (" + (st.notes.lastOrNull()?.take(120) ?: "tried, nothing read") + ")"
    }
}
