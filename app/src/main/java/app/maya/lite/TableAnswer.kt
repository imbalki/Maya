package app.maya.lite

/**
 * AG-1, phone test 18 (the chat's answer called Flipkart's 24 GB model the cheapest 48 GB / 1 TB option, while the
 * table said "closest (24 GB)"): a price-table task's answer is built from the table's rows and their labels (exact,
 * closest, starting price, not found), and the model's own words are checked against them: a sentence that gives a
 * closest or starting-price row as the cheapest, the best or the exact model asked for is taken out, and the answer
 * says Maya corrected it. Pure, for JVM tests.
 */
object TableAnswer {
    enum class Label { EXACT, CLOSEST, STARTING, NOT_FOUND }

    /** A row's label: not found (no price), starting price, closest (what differs, or checked as another variant), else exact. */
    @JvmStatic
    fun label(r: PriceTable.Row): Label = when {
        !r.found -> Label.NOT_FOUND
        r.starting -> Label.STARTING
        r.closest.isNotBlank() || r.exact == false -> Label.CLOSEST
        else -> Label.EXACT
    }

    private fun amount(r: PriceTable.Row): Long = PriceText.digits(r.price)?.toLongOrNull() ?: Long.MAX_VALUE

    private fun rs(r: PriceTable.Row): String = PriceTable.rupees(r.price.trim())

    /**
     * The answer's first line, from the rows alone: the cheapest exact match, or that no store showed the model
     * asked for ([spec], in words; "" when the task named none) and the closest ones, each with what differs.
     */
    @JvmStatic
    @JvmOverloads
    fun verdict(table: PriceTable, spec: String, pinned: Boolean = true): String {
        val rows = table.all
        if (rows.isEmpty()) return ""
        // AG-1, phone test 22 (no model or storage picked, and the answer said "Cheapest exact match (the model asked
        // for)" over Amazon's 512 GB and Croma's 256 GB): with nothing pinned no row is exact; each with its own variant
        if (!pinned) {
            val listed = rows.filter { it.found }.sortedBy { amount(it) }
            if (listed.isEmpty()) return "No store showed ${spec.ifBlank { "the product" }} with a price."
            return "You didn't pick a model and storage, so no store's listing is called exact. What each store showed: " +
                listed.joinToString("; ") { r -> r.store + " " + variantWords(r).ifBlank { "variant not shown" } + " " + rs(r) +
                    (if (r.starting) " (starting price)" else "") } + "."
        }
        val want = spec.ifBlank { "the model asked for" }
        val exact = rows.filter { label(it) == Label.EXACT }.sortedBy { amount(it) }
        if (exact.isNotEmpty()) {
            val best = exact.first()
            return "Cheapest exact match ($want): ${best.store} at ${rs(best)}." +
                (if (exact.size > 1) " Also exact: " + exact.drop(1).joinToString(", ") { "${it.store} ${rs(it)}" } + "." else "")
        }
        val near = rows.filter { label(it) == Label.CLOSEST || label(it) == Label.STARTING }.sortedBy { amount(it) }
        if (near.isEmpty()) return "No store showed $want with a price."
        return "No store showed the exact $want. Closest: " + near.joinToString("; ") { r ->
            r.store + " " + rs(r) + " (" + (if (label(r) == Label.STARTING) "starting price" else
                PriceTable.closestWords(r.closest).ifBlank { "another variant" }) + ")"
        } + "."
    }

    private val SENTENCE = Regex("""(?<=[.!?])\s+|\n+""")
    private val CLAIM = Regex("""(?i)\b(cheapest|lowest|least expensive|most affordable|best (price|deal|option|buy|value)|exact( match)?|matches (your|the) (spec|request|config)|is the one you asked)\b""")
    private val QUALIFIED = Regex("""(?i)\b(closest|nearest|not (the )?exact|not an exact|isn'?t (the )?exact|instead of|differs?|different (variant|config)|starting price|only (has|had|shows?|showed) )""")

    /**
     * The model's sentences that contradict the table: they name a store whose row is closest or a starting price
     * and call it the cheapest, the best or an exact match, without saying it's the closest.
     */
    @JvmStatic
    @JvmOverloads
    fun contradictions(answer: String, table: PriceTable, pinned: Boolean = true): List<String> {
        // (AG-1, phone test 22: nothing pinned, no row is the exact model asked for)
        val off = table.all.filter { !pinned && it.found || label(it) == Label.CLOSEST || label(it) == Label.STARTING }
        if (off.isEmpty()) return emptyList()
        return answer.split(SENTENCE).map { it.trim() }.filter { s ->
            s.isNotEmpty() && CLAIM.containsMatchIn(s) && !QUALIFIED.containsMatchIn(s) &&
                off.any { r -> names(LiteScreen.norm(s), r.store) }
        }
    }

    private fun names(sentence: String, store: String): Boolean {
        val n = LiteScreen.norm(store)
        if (n.isNotEmpty() && sentence.contains(n)) return true
        val first = n.split(' ').firstOrNull()?.takeIf { it.length >= 4 } ?: return false
        return Regex("\\b" + Regex.escape(first) + "\\b").containsMatchIn(sentence)
    }

    /** Said when Maya took a sentence out. */
    const val CORRECTED = "(Maya took out a line that called a closest match the model you asked for.)"

    /**
     * The model's words without the sentences that contradict the table, with [CORRECTED] when any was taken out
     * (the words as they are when none does).
     */
    @JvmStatic
    @JvmOverloads
    fun clean(answer: String, table: PriceTable, pinned: Boolean = true): String {
        val bad = contradictions(answer, table, pinned)
        if (bad.isEmpty()) return answer
        var words = answer
        for (b in bad) words = words.replace(b, "")
        words = words.lines().map { it.trim() }.filter { it.isNotBlank() }.joinToString("\n").trim()
        return if (words.isEmpty()) CORRECTED else "$words\n\n$CORRECTED"
    }

    /** The answer as the chat shows it: the [verdict] from the rows first, then the model's words, [clean]ed. */
    @JvmStatic
    @JvmOverloads
    fun fix(answer: String, table: PriceTable, spec: String, pinned: Boolean = true): String {
        if (table.isEmpty()) return answer
        val words = clean(answer, table, pinned).takeUnless { it.trim().equals("done.", true) || it.trim().equals("done", true) }.orEmpty()
        return listOf(verdict(table, spec, pinned), words).filter { it.isNotBlank() }.joinToString("\n\n")
    }

    /**
     * AG-1, phone test 22: does the search pin one variant? A phone needs its storage named ("iPhone 17 Pro 256GB");
     * "iPhone 17" alone (no answers to Maya's questions) pins none, and its stores' listings (512 GB at one, 256 GB at
     * another) are each only what that store showed. Anything else (a Mac's spec, a product with no line) as before.
     */
    @JvmStatic
    fun pinned(query: String): Boolean {
        if (VariantMatch.phoneModel(query) == null) return true
        return Clarify.namesSize(query)
    }

    /** A row's own variant from its listing's name: "iPhone 17 Pro 512GB"; "" when the name gives neither. */
    @JvmStatic
    fun variantWords(r: PriceTable.Row): String {
        val s = VariantMatch.parse(r.product)
        val model = VariantMatch.phoneModel(r.product)
        return listOfNotNull(model, s.storageGb?.let { VariantMatch.size(it) }).joinToString(" ")
    }
}
