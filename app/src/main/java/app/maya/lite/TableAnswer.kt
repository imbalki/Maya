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
    fun verdict(table: PriceTable, spec: String): String {
        val rows = table.all
        if (rows.isEmpty()) return ""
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
    fun contradictions(answer: String, table: PriceTable): List<String> {
        val off = table.all.filter { label(it) == Label.CLOSEST || label(it) == Label.STARTING }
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
    fun clean(answer: String, table: PriceTable): String {
        val bad = contradictions(answer, table)
        if (bad.isEmpty()) return answer
        var words = answer
        for (b in bad) words = words.replace(b, "")
        words = words.lines().map { it.trim() }.filter { it.isNotBlank() }.joinToString("\n").trim()
        return if (words.isEmpty()) CORRECTED else "$words\n\n$CORRECTED"
    }

    /** The answer as the chat shows it: the [verdict] from the rows first, then the model's words, [clean]ed. */
    @JvmStatic
    fun fix(answer: String, table: PriceTable, spec: String): String {
        if (table.isEmpty()) return answer
        val words = clean(answer, table).takeUnless { it.trim().equals("done.", true) || it.trim().equals("done", true) }.orEmpty()
        return listOf(verdict(table, spec), words).filter { it.isNotBlank() }.joinToString("\n\n")
    }
}
