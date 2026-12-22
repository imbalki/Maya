package app.maya.lite

/**
 * AG-1, phone test 16 (try 2: on Apple Store's buy page the model stopped giving usable steps, 6 of its last 8
 * answers, and the run quit): a store's page in price research is sent to the model compact. Its name, prices, the
 * configuration options and the key specs stay (with their item numbers, so a tap still works); the site's menus,
 * footer, legal lines and long footnotes go. Only pages longer than [MIN_CHARS] are cut down. Pure.
 */
object StorePage {
    /** Pages shorter than this go to the model as they are. */
    const val MIN_CHARS = 2_500

    /** The most of a store page the model reads after it gave an answer Maya couldn't use there. */
    const val TIGHT_CHARS = 3_000

    const val NOTE = "(Maya kept only the parts of this store page about the product: its name, prices, options and specs.)"

    private val ITEM = Regex("""\[(\d+)]\s+([a-z]+)(?:\s+"([^"]*)")?(?:\s*->\s*\S+)?""")

    private val NAV = Regex(
        """(?i)^(apple|store|shop|mac|ipad|iphone|watch|vision|airpods|tv ?(&|and) ?home|tv|home|entertainment|accessories|support|""" +
            """search|search apple\.com|bag|shopping bag|cart|sign in|sign out|account|your account|menu|open menu|close menu|close|""" +
            """deals|today's deals|offers|help|customer service|categories|all|all categories|best sellers|new releases|gift cards|""" +
            """sell|back to top|skip to (main )?content|explore|learn more|compare|chat now|chat with a specialist|track order|""" +
            """orders|returns|wish ?list|login|log in|register|more|less|previous|next|hello, sign in|location|deliver to\b.*|""" +
            """electronics|computers|laptops|mobiles|fashion|grocery|prime|amazon pay|mx player|minitv|buy again|apple care|applecare\+?|""" +
            """financing|trade in|apple trade in|why apple|find a store|genius bar|today at apple)$""",
    )

    private val FOOTER = Regex(
        """(?i)copyright|©|all rights reserved|privacy policy|terms (of|and) (use|service|conditions)|cookie|site ?map|""" +
            """\blegal\b|sales (and|&) refunds?|refund policy|careers|investor|newsroom|contact us|follow us|download (the )?app|""" +
            """newsletter|subscribe|more ways to shop|corporate|grievance|cin:|registered office|made in|ethics|accessibility""",
    )

    private val KEEP = Regex(
        """(?i)₹|\brs\.?\s?\d|\binr\b|\b\d+\s?(gb|tb)\b|\d[\s-]?core|\bchip\b|\bm[1-9]\b|\binch|-inch|\bhours?\b|\bkg\b|""" +
            """\bcolou?r\b|space black|silver|\bmemory\b|\bstorage\b|\bssd\b|\bram\b|\bdisplay\b|\bbattery\b|\bprocessor\b|""" +
            """\bgpu\b|\bcpu\b|add to (bag|cart)|\bselect\b|in stock|out of stock|deliver|delivery|available|\bprice\b|\bmrp\b|""" +
            """mac ?book""",
    )

    private val OPTION_ROLES = setOf("radio", "checkbox", "option", "combobox", "listbox", "tab", "switch")

    /** Does the page need cutting down (a store page longer than [MIN_CHARS])? */
    @JvmStatic
    fun heavy(body: String): Boolean = body.length > MIN_CHARS

    /**
     * The page ([LitePage] text: its Page/URL lines, a blank line, its own lines) with only the product's parts kept:
     * the first lines (the product's name), lines with a price or a spec word, and configuration options; never the
     * menus, the footer or long footnotes. The Page/URL lines stay as they are.
     */
    @JvmStatic
    fun compact(text: String): String {
        val split = text.indexOf("\n\n")
        val head = if (split >= 0) text.substring(0, split) else ""
        val body = if (split >= 0) text.substring(split + 2) else text
        val out = mutableListOf<String>()
        val seen = HashSet<String>()
        var leading = 0
        for (raw in body.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("What follows is the page's own text")) {
                out += line
                continue
            }
            if (!seen.add(line)) continue
            val words = outside(line)
            val labels = ITEM.findAll(line).map { it.groupValues[3].trim() to it.groupValues[2] }.toList()
            val priceOrSpec = KEEP.containsMatchIn(line)
            if (FOOTER.containsMatchIn(line) && !Regex("""₹|\brs\.?\s?\d""", RegexOption.IGNORE_CASE).containsMatchIn(line)) continue
            // a line of menu links only
            if (labels.isNotEmpty() && words.isBlank() && labels.all { (l, _) -> l.isEmpty() || NAV.matches(l) }) continue
            if (labels.isEmpty() && NAV.matches(line)) continue
            val option = labels.any { (_, role) -> role in OPTION_ROLES }
            val keep = when {
                priceOrSpec || option -> true
                leading < 3 && line.length <= 200 -> true // (the product's name is near the top)
                else -> false
            }
            if (!keep) continue
            leading++
            // (a long footnote keeps its start only)
            out += if (line.length > 400 && labels.isEmpty()) line.take(400).trimEnd() + "…" else line
        }
        val b = StringBuilder()
        if (head.isNotEmpty()) b.append(head).append("\n\n")
        b.append(NOTE).append('\n').append(out.joinToString("\n"))
        return b.toString().trim()
    }

    /** A line's words outside its items ("[12] link \"Mac\" -> /mac"). */
    private fun outside(line: String): String = ITEM.replace(line, " ").replace(Regex("\\s+"), " ").trim()
}
