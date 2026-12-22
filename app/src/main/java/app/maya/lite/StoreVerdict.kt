package app.maya.lite

/**
 * AG-1, phone test 21 (the research log and the rows disagreed: Amazon's log "price text: (none)", "no matching product
 * (read 3 times)" yet its row ₹1,19,990; Reliance's log "no matching product" yet its row "page didn't load"; Apple's
 * log "price text: from ₹92,000", then "page check: it showed no price", and its row "page didn't load"): what Maya's
 * own check of a store's pages found. Once a store has one, its row comes from it: the model's own status, or a price
 * it saw on another page, doesn't replace it; only a pick from a newer list of that store's products does (a new
 * search that lists the product clears [Verdict.NO_MATCH]). Pure.
 */
object StoreVerdict {
    enum class Verdict(val words: String) {
        /** Maya read the store's search page three times: nothing like the product. */
        NO_MATCH("its search page listed no matching product"),

        /** The product page didn't load after one more try. */
        PAGE_FAILED("its product page didn't load"),

        /** The product page loaded and was checked (a title and a price), or the price was read from its own words. */
        VERIFIED("its product page was checked"),
    }

    /** Does the store's verdict keep its row against the model's add_row? Only a pick from Maya's newer list replaces it. */
    @JvmStatic
    fun keeps(v: Verdict?, viaPick: Boolean): Boolean = v != null && !viaPick

    /** The row's words for a verdict that has no price: "not found" for no match, "page didn't load" for a failed page. */
    @JvmStatic
    fun note(v: Verdict): String = when (v) {
        Verdict.NO_MATCH -> PriceTable.NOT_FOUND
        Verdict.PAGE_FAILED -> PriceTable.note("page didn't load")
        Verdict.VERIFIED -> ""
    }
}
