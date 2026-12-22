package app.maya.lite

import org.json.JSONArray
import org.json.JSONObject

/**
 * AG-1, AP-1, phone test 14 ("Find the price of a MacBook Pro M5 with 48 GB RAM and 1 TB SSD on Amazon, Flipkart,
 * Croma, Reliance Digital and Apple Store India, make a neat table with store, product, price and link, send it to
 * big friend on WhatsApp with the links, and send a screenshot of the table too"): Maya's own price table, one row a
 * store. The quick helper adds a row with add_row; Maya checks the price is on the page it read (never the model's
 * memory) and takes the link from the page itself (the item's web address, or the page's own). share_table sends it
 * on WhatsApp: a message with every row and its full link, then a picture of the table ([TableImage]). The chat's
 * answer ends with the same table in Markdown. Pure, for JVM tests.
 */
class PriceTable {
    /**
     * One store: [price] as the page showed it (empty when not found), [link] from the page, [note] why no price.
     * Phone test 15: [closest] what differs from the variant asked for ("24GB RAM (wanted 48GB)"; empty for an exact
     * match), [starting] the price is the model's starting price (Apple's general page), not the configuration asked for.
     */
    data class Row(
        val store: String,
        val product: String,
        val price: String,
        val link: String,
        val note: String = "",
        val closest: String = "",
        val starting: Boolean = false,
        /** Phone test 17: the listing is the exact variant asked for (true), another (false), or not checked (null). */
        val exact: Boolean? = null,
        /**
         * AG-1, phone test 23: the exact variant the price is for, as people say it ("iPhone 17 Pro 256GB"; set for a
         * phone by ProductReport.relabel), or "" (a Mac's spec is in its listing's name).
         */
        val variant: String = "",
    ) {
        val found: Boolean get() = price.isNotBlank()

        /** AG-1, phone test 23: the product cell: the variant priced first, then the listing ("iPhone 17 Pro 256GB · Apple iPhone 17 Pro (256 GB) - Deep Blue"). */
        val variantWords: String
            get() = if (variant.isBlank() || !found) productWords else variant.trim() + (if (starting) " (starting price)" else "") +
                productWords.takeIf { it.isNotBlank() && !LiteScreen.norm(it).equals(LiteScreen.norm(variant), true) }?.let { " · $it" }.orEmpty()

        /** The product with what differs ("… (closest match: 24GB RAM, wanted 48GB)"). */
        val productWords: String
            get() = product.trim().let { p -> if (closest.isBlank()) p else (if (p.isEmpty()) "" else "$p ") + "(closest match: " + closestWords(closest) + ")" }

        /** The price with "starting price" where it is one ("₹2,49,900 (starting price)"). */
        val priceWords: String get() = if (starting) price.trim() + " (starting price)" else price.trim()
    }

    private val rows = linkedMapOf<String, Row>()

    val all: List<Row> get() = rows.values.toList()

    fun isEmpty(): Boolean = rows.isEmpty()

    /** Adds the store's row, or replaces the row it had (one row a store). */
    fun put(row: Row) {
        rows[LiteScreen.norm(row.store)] = row
    }

    /** What the table holds, compared (a share of it isn't sent twice; one changed since is). */
    fun signature(): String = rows.values.joinToString(";") { "${it.store}|${it.price}|${it.link}|${it.note}|${it.closest}|${it.starting}" }

    /** The table in Markdown for the chat: the rows with short links, then each full link (tappable). */
    fun markdown(title: String): String {
        val b = StringBuilder()
        if (title.isNotBlank()) b.append("**").append(cell(title, 90)).append("**\n\n")
        b.append("| Store | Product | Price | Link |\n|---|---|---|---|\n")
        for (r in rows.values) {
            b.append("| ").append(cell(r.store, 24)).append(" | ").append(if (r.variantWords.isBlank()) "—" else cell(r.variantWords, 120))
                .append(" | ").append(if (r.found) cell(r.priceWords, 32) else cell(r.note.ifBlank { NOT_FOUND }, 30))
                .append(" | ").append(if (r.link.isBlank()) "—" else shortLink(r.link)).append(" |\n")
        }
        val links = rows.values.filter { it.link.isNotBlank() }
        if (links.isNotEmpty()) {
            b.append("\nLinks:\n")
            for (r in links) b.append("- ").append(cell(r.store, 24)).append(": ").append(r.link).append('\n')
        }
        b.append('\n').append(SOURCE_NOTE)
        return b.toString().trim()
    }

    /**
     * The WhatsApp message (phone test 15, the text went with prices only): a line a store, "Store: product, Rs price,
     * full link", with "closest match: …" where it isn't the exact variant, "starting price" where it is one, and
     * "not found" rows. The full link ends its line (WhatsApp makes it tappable and leaves no comma on it). Prices are
     * written "Rs 3,16,990": WhatsApp turns "₹3,16,990" into a payment shortcut.
     */
    fun whatsappText(title: String): String {
        val b = StringBuilder()
        if (title.isNotBlank()) b.append('*').append(rupees(title.trim().replace("*", ""))).append("*\n")
        var n = 0
        for (r in rows.values) {
            n++
            b.append(n).append(". ").append(r.store.trim()).append(": ")
            val parts = mutableListOf<String>()
            if (r.found) {
                if (r.variantWords.isNotBlank()) parts += r.variantWords
                parts += (if (r.starting) "starting price " else "") + rupees(r.price.trim())
            } else {
                parts += r.note.ifBlank { NOT_FOUND }
            }
            if (r.link.isNotBlank()) parts += r.link.trim()
            b.append(rupees(parts.joinToString(", "))).append('\n')
        }
        b.append(SOURCE_NOTE)
        return b.toString().trim()
    }

    /** The cells of the table's picture, a list a row: store, product, price (or why none), short link. */
    fun imageCells(): List<List<String>> = rows.values.map { r ->
        listOf(r.store.trim(), r.variantWords.ifBlank { "—" }, if (r.found) r.priceWords else r.note.ifBlank { NOT_FOUND },
            if (r.link.isBlank()) "—" else shortLink(r.link))
    }

    /** What save_table_image draws ([TableImage]): the title and the rows. */
    fun toJson(title: String): JSONObject {
        val a = JSONArray()
        for (r in rows.values) a.put(JSONObject().put("store", r.store).put("product", r.product).put("price", r.price).put("variant", r.variant)
            .put("link", r.link).put("note", r.note).put("closest", r.closest).put("starting", r.starting))
        return JSONObject().put("title", title).put("rows", a)
    }

    /** The table so far, for the model's notes (it keeps it across steps), with the stores the task named still to do. */
    fun summary(task: String): String {
        val todo = missing(task)
        if (rows.isEmpty() && todo.isEmpty()) return ""
        val b = StringBuilder("Maya's price table so far: ")
        b.append(if (rows.isEmpty()) "no rows yet." else rows.values.joinToString("; ") {
            it.store + ": " + if (it.found) it.priceWords else it.note.ifBlank { NOT_FOUND }
        } + ".")
        if (todo.isNotEmpty()) b.append(" Still to do: ").append(todo.joinToString(", ")).append('.')
        return b.toString()
    }

    /**
     * The stores the task means that have no row yet (display names): the ones it names, or (phone test 15) the
     * leading stores Maya picked for "leading e-commerce stores".
     */
    fun missing(task: String): List<String> = missingKeys(task).map { display(it) }

    /** The same, as place keys. */
    fun missingKeys(task: String): List<String> {
        val done = rows.keys
        val want = StoreResearch.stores(task).ifEmpty { QuickBudget.placesInOrder(task) }
        return want.filter { key -> done.none { it.contains(key.substringBefore(' ')) } }
    }

    companion object {
        const val NOT_FOUND = "not found"

        /** AG-1, phone test 16: only a store's search page was reached (no product page): no link is given. */
        const val NO_LISTING = "no listing found"

        /** AG-1, phone test 16: the model couldn't read the store's page (unusable answers twice in a row there). */
        const val COULDNT_READ = "couldn't read"

        const val SOURCE_NOTE = "Prices as shown on each store's page."

        /** "₹3,16,990" → "Rs 3,16,990" (WhatsApp's texts: ₹ and an amount become a payment shortcut there). */
        @JvmStatic
        fun rupees(s: String): String = s.replace(Regex("₹\\s*"), "Rs ")

        /** What differs, for a sentence: "24GB RAM (wanted 48GB)" → "24GB RAM, wanted 48GB". */
        @JvmStatic
        fun closestWords(c: String): String = c.trim().replace(Regex("""\s*\(wanted ([^)]*)\)"""), ", wanted $1")

        /** share_table with no rows. */
        const val EMPTY = "There's nothing in the table yet: use add_row for each store first (the price as the page shows it)."

        private val TABLE_WORD = Regex("""(?i)\b(table|sheet|spreadsheet|chart)\b""")
        private val PRICE_WORD = Regex("""(?i)\b(price|prices|pricing|cost|costs|rate|rates|deal|deals|cheapest|compare|comparison)\b|₹""")
        private val SHOT_OF_TABLE = Regex(
            """(?i)\b(screen ?shot|screen ?capture|snap ?shot|picture|image|photo|pic)\s+(of\s+)?(the\s+|this\s+|that\s+|your\s+)?(price\s+)?(table|sheet|comparison|chart)\b|""" +
                """\b(table|sheet|comparison)\b.{0,30}\b(as|in)\s+(a|an)\s+(screen ?shot|picture|image|photo)\b""",
        )
        private val LINK_WORD = Regex("""(?i)\b(links?|urls?)\b""")

        /** Does the task ask for a price table (Maya's add_row / share_table)? */
        @JvmStatic
        fun wanted(task: String): Boolean = TABLE_WORD.containsMatchIn(task) && PRICE_WORD.containsMatchIn(task) ||
            PRICE_WORD.containsMatchIn(task) && LINK_WORD.containsMatchIn(task) && QuickBudget.several(task) ||
            // AG-1, phone test 15: prices over two or more stores (named, or "the leading stores") are Maya's table too
            PRICE_WORD.containsMatchIn(task) && StoreResearch.stores(task).size >= 2

        /** Does the task ask for a screenshot (a picture) of the table? That is the table's picture share_table sends. */
        @JvmStatic
        fun tableShot(task: String): Boolean = SHOT_OF_TABLE.containsMatchIn(task) ||
            wanted(task) && Regex("""(?i)\bscreen ?shot\b""").containsMatchIn(task)

        /** The table's title: the one the model gave, else the product the task names ("Prices: MacBook Pro M5…"). */
        @JvmStatic
        fun title(given: String?, task: String): String {
            val g = given?.trim().orEmpty()
            if (g.isNotEmpty()) return cut(g, 70)
            val m = Regex("""(?i)\bprices?\s+(?:of|for)\s+(?:a\s+|an\s+|the\s+)?(.+?)(?:\s+(?:on|from|at|across|in)\s+|[,(;]|$)""").find(task)
            val what = m?.groupValues?.get(1)?.trim()?.trimEnd('.').orEmpty()
            return if (what.length >= 3) "Prices: " + cut(what, 60) else "Price comparison"
        }

        /** The caption under the table's picture on WhatsApp. */
        @JvmStatic
        fun caption(title: String): String = cut(title, 80) + " (table)"

        /** The words on Maya's card for share_table: the message, then the picture (one card covers both sends). */
        @JvmStatic
        fun cardWords(message: String, picture: Boolean, caption: String): String =
            if (picture) "$message\n\nThen a picture of the table, with the caption: $caption" else message

        /** A link as the table shows it: the site and the start of its path ("amazon.in/dp/B0DLHQ…"). */
        @JvmStatic
        fun shortLink(url: String, max: Int = 30): String {
            val m = Regex("""(?i)^https?://([^/?#]+)([^?#]*)""").find(url.trim()) ?: return cut(url.trim(), max)
            val host = m.groupValues[1].lowercase().removePrefix("www.").removePrefix("m.")
            val path = m.groupValues[2].trimEnd('/')
            val s = host + path
            return if (s.length <= max) s else s.take(max - 1) + "…"
        }

        /** The answer's own Markdown tables taken out (Maya's checked table takes their place). */
        @JvmStatic
        fun stripTables(answer: String): String = answer.lines()
            .filterNot { it.trim().startsWith("|") && it.trim().length > 1 }
            .joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()

        private val NOT_FOUND_WORDS = Regex("""(?i)\b(not ?found|no (results?|match|product|listing)|unavailable|not available|""" +
            """out of stock|sold out|not listed|isn'?t listed|didn'?t load|did not load|not load(ed|ing)?|won'?t load|blocked|""" +
            """couldn'?t|could not|can'?t|cannot|error|missing|none)\b""")
        private val DIDNT_LOAD = Regex("""(?i)\b(didn'?t|did not|won'?t|not|couldn'?t|could not)\s+(load|open)|\bblocked\b|\berror\b""")

        /** Does add_row's status say the store has no price (not found, page didn't load…)? */
        @JvmStatic
        fun saysNotFound(status: String): Boolean = status.isNotBlank() && NOT_FOUND_WORDS.containsMatchIn(status)

        /** The table's words for a store with no price: "page didn't load", or "not found". */
        @JvmStatic
        fun note(status: String): String = when {
            Regex("(?i)no (product )?listing").containsMatchIn(status) -> NO_LISTING
            DIDNT_LOAD.containsMatchIn(status) -> "page didn't load"
            Regex("(?i)out of stock|sold out|unavailable|not available").containsMatchIn(status) -> "not available"
            else -> NOT_FOUND
        }

        /** What the model is told when it finishes a price table with a store missing (or no rows). */
        @JvmStatic
        fun rowsMissing(table: PriceTable, task: String): String {
            val todo = table.missing(task)
            val what = if (table.isEmpty()) "has no rows yet" else "has no row yet for " + todo.joinToString(", ")
            return "Not finished: Maya's price table $what. For each store: search_store (Maya lists its products), then " +
                "add_row with \"pick\" (or its price as the page shows it and the id of the product's link), or add_row with " +
                "\"status\":\"not found\" for one you can't check."
        }

        /** A store's name as the user reads it, from QuickBudget's place key. */
        @JvmStatic
        fun display(key: String): String = when (key) {
            "reliance" -> "Reliance Digital"
            "apple" -> "Apple Store"
            "google" -> "Google Shopping"
            "tata cliq" -> "Tata CLiQ"
            "jiomart" -> "JioMart"
            "bigbasket" -> "BigBasket"
            "makemytrip" -> "MakeMyTrip"
            "youtube" -> "YouTube"
            "ebay" -> "eBay"
            else -> key.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
        }

        private fun cell(s: String, max: Int): String = cut(s.replace('|', '/').replace('\n', ' ').trim(), max)

        private fun cut(s: String, max: Int): String = if (s.length <= max) s else s.take(max - 1).trimEnd() + "…"
    }
}

/**
 * AG-1, AP-1, phone test 14: a price comes only from the page Maya read. [onPage] finds the model's price among the
 * amounts the page shows and gives it as the page shows it (₹ and its own digit grouping; Indian grouping where the
 * page has none); null when the page doesn't show it, and then it isn't added. Pure.
 */
object PriceText {
    private val MONEY = Regex("""(?i)(?:₹|\bRs\.?|\bINR|\bMRP:?)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""")
    private val GROUPED = Regex("""(?<![\d.,])([0-9]{1,3}(?:,[0-9]{2,3})+(?:\.[0-9]{1,2})?)(?![\d,])""")

    /** The whole rupees of a price as digits ("₹2,49,900.00" → "249900"), or null when it holds none. */
    @JvmStatic
    fun digits(price: String): String? {
        val m = Regex("""[0-9][0-9,]*(?:\.[0-9]+)?""").find(price.replace(" ", "")) ?: return null
        val whole = m.value.substringBefore('.').replace(",", "").trimStart('0')
        return whole.takeIf { it.isNotEmpty() }
    }

    /** The amounts a page shows, as written there ("2,49,900"). */
    @JvmStatic
    fun amounts(page: String): List<String> =
        (MONEY.findAll(page).map { it.groupValues[1] } + GROUPED.findAll(page).map { it.groupValues[1] })
            .map { it.trimEnd(',', '.') }.distinct().toList()

    /** The price as the page shows it ("₹2,49,900"), when the page shows the model's [price]; else null. */
    @JvmStatic
    fun onPage(price: String, page: String): String? {
        val want = digits(price) ?: return null
        if (want.length < 2) return null
        val hit = amounts(page).firstOrNull { digits(it) == want } ?: return null
        val whole = hit.substringBefore('.')
        val paise = hit.substringAfter('.', "").takeIf { it.isNotEmpty() && it.trim('0').isNotEmpty() }
        val shown = if (whole.contains(',')) whole else indian(whole)
        return "₹" + shown + (paise?.let { ".$it" } ?: "")
    }

    private val FROM_BEFORE = Regex("""(?i)\b(from|starting|starts|starting at|starts at|starting from|starts from|onwards)\W*(₹|rs\.?|inr|mrp:?)?\s*$""")

    /**
     * Phone test 15 (Apple's row came from its general MacBook Pro page): does the page show this price as a starting
     * price ("From ₹2,39,900", "Starting at ₹…")? [shown] is the price as Maya keeps it.
     */
    @JvmStatic
    fun startsFrom(shown: String, page: String): Boolean {
        val want = digits(shown) ?: return false
        for (m in Regex("""[0-9][0-9,]*(?:\.[0-9]{1,2})?""").findAll(page)) {
            if (digits(m.value) != want) continue
            val before = page.substring(maxOf(0, m.range.first - 28), m.range.first)
            if (FROM_BEFORE.containsMatchIn(before)) return true
        }
        return false
    }

    /** Indian digit grouping: 249900 → 2,49,900. */
    @JvmStatic
    fun indian(digits: String): String {
        val d = digits.filter { it.isDigit() }.trimStart('0').ifEmpty { "0" }
        if (d.length <= 3) return d
        val last3 = d.takeLast(3)
        val rest = d.dropLast(3)
        return rest.reversed().chunked(2).joinToString(",").reversed() + "," + last3
    }
}

/**
 * AG-1, phone test 14: a product's web address from the page, made short where the shop allows it without changing
 * the page it opens (Amazon's /dp/ address, Flipkart's pid only) and without trackers. Never a made-up address: only
 * http(s) links the page itself held. Pure.
 */
object LinkTidy {
    private val ASIN = Regex("""/(?:dp|gp/product|gp/aw/d)/([A-Z0-9]{10})(?=[/?#]|$)""")
    private val TRACKERS = Regex("""(?i)^(utm_[a-z]+|gclid|fbclid|ref|ref_|tag|_encoding|psc|qid|sr|crid|sprefix|keywords|dib|dib_tag|pf_rd_[a-z]+|pd_rd_[a-z]+|content-id|otracker|otracker1|fm|iid|ppt|ppn|ssid|spm|srno|lid|marketplace|store)$""")

    /** The link as Maya keeps it, or "" when it is no web address. */
    @JvmStatic
    fun clean(url: String?): String {
        val u = url?.trim().orEmpty()
        if (!Regex("(?i)^https?://[^\\s/]+").containsMatchIn(u)) return ""
        val host = SiteHost.of(u) ?: return ""
        val hostPart = Regex("(?i)^https?://([^/?#]+)").find(u)!!.groupValues[1]
        if (host.startsWith("amazon.")) ASIN.find(u)?.let { return "https://$hostPart/dp/${it.groupValues[1]}" }
        val noFrag = u.substringBefore('#')
        val path = noFrag.substringBefore('?')
        val query = noFrag.substringAfter('?', "")
        if (query.isEmpty()) return cut(path)
        val keep = query.split('&').filter { p ->
            val k = p.substringBefore('=')
            k.isNotEmpty() && if (host == "flipkart.com") k == "pid" else !TRACKERS.matches(k)
        }
        return cut(if (keep.isEmpty()) path else path + "?" + keep.joinToString("&"))
    }

    private fun cut(s: String): String = if (s.length <= 400) s else s.take(400)

    private val SEARCH_PATH = Regex("""(?i)^(/[a-z]{2}(-[a-z]{2})?)?/(s|search|searchb|search-listing|sch|results|catalogsearch|find|query)(/|\.|$)""")
    private val SEARCH_KEYS = setOf("q", "k", "text", "keyword", "keywords", "search_query", "_nkw", "searchterm", "query", "search", "field-keywords")
    private val PRODUCT_PATH = Regex("""(?i)/(dp|gp/product|gp/aw/d|p|product|products|itm|buy-[a-z]+|ip)/|/p/itm|/dp/|\.html?$""")

    /**
     * AG-1, phone test 16 (Amazon's row linked only its search page): is this a store's search (or results) page, not
     * a product's own page? Search paths (/s, /search, /searchB, /search-listing, Apple's /in/search/…), Google's
     * search and Shopping results, and a search word in the query (q=, k=, text=…) on a page with no product path.
     */
    @JvmStatic
    fun isSearch(url: String?): Boolean {
        val u = url?.trim().orEmpty()
        val host = SiteHost.of(u) ?: return false
        val rest = Regex("(?i)^https?://[^/?#]+").replace(u, "").substringBefore('#')
        val path = rest.substringBefore('?').ifEmpty { "/" }
        val query = rest.substringAfter('?', "")
        if (SEARCH_PATH.containsMatchIn(path)) return true
        if (Regex("(?i)/search(/|$)").containsMatchIn(path)) return true
        if (Regex("(^|\\.)google\\.").containsMatchIn(host) && (path == "/" || Regex("(?i)^/(search|shopping/?$|webhp)").containsMatchIn(path))) return true
        val keys = query.split('&').map { it.substringBefore('=').lowercase() }.filter { it.isNotEmpty() }
        return keys.any { it in SEARCH_KEYS } && !PRODUCT_PATH.containsMatchIn(path)
    }
}

/** A web address's site ("https://www.amazon.in/dp/…" → "amazon.in"), lower case; null for no web address. */
object SiteHost {
    @JvmStatic
    fun of(url: String?): String? {
        val m = Regex("(?i)^https?://([^/:?#]+)").find(url?.trim().orEmpty()) ?: return null
        return m.groupValues[1].lowercase().removePrefix("www.").removePrefix("m.")
    }
}

/**
 * AG-1, phone test 14: how the table's picture lays its text out ([TableImage] draws it): words wrapped to a cell's
 * width by a measure ([measure]: the width of a piece of text), at most [maxLines] lines, the last cut with "…".
 * Pure, so it runs in JVM tests with a measure by characters.
 */
object TableLayout {
    @JvmStatic
    fun wrap(text: String, width: Float, maxLines: Int, measure: (String) -> Float): List<String> {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return listOf("")
        val lines = mutableListOf<String>()
        var line = ""
        for (w0 in words) {
            var w = w0
            // a word wider than the cell (a link) is broken where it fits
            while (measure(w) > width && w.length > 1) {
                if (line.isNotEmpty()) {
                    lines += line
                    line = ""
                }
                var n = w.length
                while (n > 1 && measure(w.take(n)) > width) n--
                lines += w.take(n)
                w = w.drop(n)
            }
            val next = if (line.isEmpty()) w else "$line $w"
            if (measure(next) <= width) line = next else {
                lines += line
                line = w
            }
        }
        if (line.isNotEmpty()) lines += line
        if (lines.size <= maxLines) return lines
        val kept = lines.take(maxLines).toMutableList()
        var last = kept.last()
        while (last.isNotEmpty() && measure("$last…") > width) last = last.dropLast(1)
        kept[kept.size - 1] = last.trimEnd() + "…"
        return kept
    }
}
