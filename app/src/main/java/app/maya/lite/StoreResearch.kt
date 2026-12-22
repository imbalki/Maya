package app.maya.lite

import app.maya.web.ProductCards
import app.maya.web.SiteSearch

/**
 * AG-1, phone test 15 (the MacBook Pro M5 price table stopped after 25 and 18 steps, all of them scrolling Amazon in
 * Maya's browser, and never reached the other stores): a price task over several stores is research Maya runs store by
 * store. Which stores (the ones the task names, in its order, or the leading Indian ones for "leading e-commerce
 * stores"), what to search for (the product, in short), who the table goes to, and the queue: each store gets a slice
 * of steps and time, and is marked "not found" when it is used up, so the run always moves on to the next. Pure.
 */
object StoreResearch {
    /** Steps one store may take before Maya moves on. */
    const val SLICE_STEPS = 15

    /** Time one store may take before Maya moves on (page loads on a slow phone included). */
    const val SLICE_MS = 120_000L

    /** Stores Maya can search and read itself (their search page, and their product cards): the place keys. */
    val KNOWN = listOf("amazon", "flipkart", "croma", "reliance", "apple", "google", "vijay sales", "tata cliq", "snapdeal", "jiomart")

    /** "leading e-commerce stores", "top online shopping sites", "major stores", "all the big shops"… */
    private val LEADING = Regex("""(?i)\b(leading|top|major|popular|main|big|biggest|best|famous|well[- ]known|different|various|multiple|several|all( the)?)\s+""" +
        """((indian|online|e-?\s?commerce|shopping|retail|electronics)\s+){0,3}(stores?|shops?|sites?|websites?|marketplaces?|retailers?|platforms?|sellers?|portals?)\b|""" +
        """\b(e-?\s?commerce|online shopping)\s+(stores?|sites?|websites?|platforms?|portals?)\b""")

    /** "compare prices", "price comparison", "across stores": a comparison over stores even when none is named. */
    private val COMPARE = Regex("""(?i)\bcompare\s+(the\s+)?(prices?|rates?|costs?)\b|\bprice\s+comparison\b|\bacross\s+(stores|shops|sites|websites|platforms)\b""")

    private val APPLE_PRODUCT = Regex("""(?i)\b(mac ?book|imac|mac mini|mac studio|iphone|ipad|airpods|apple watch|apple)\b""")

    /** Does the task ask about the leading stores (or to compare prices across stores) without naming them? */
    @JvmStatic
    fun leading(task: String): Boolean = LEADING.containsMatchIn(task) || COMPARE.containsMatchIn(task)

    /**
     * The stores the task means, as place keys in the task's own order: the ones it names that Maya can search, else
     * (for "leading stores" or a comparison) Amazon, Flipkart, Croma, Reliance Digital, and Apple's own store for an
     * Apple product.
     */
    @JvmStatic
    fun stores(task: String): List<String> {
        val named = QuickBudget.placesInOrder(task).filter { it in KNOWN }
        if (named.isNotEmpty()) return named
        if (!leading(task)) return emptyList()
        val out = mutableListOf("amazon", "flipkart", "croma", "reliance")
        if (APPLE_PRODUCT.containsMatchIn(task)) out += "apple"
        return out
    }

    /** The store a name the model gave means ("Apple Store India", "reliance digital"), or null. */
    @JvmStatic
    fun keyOf(name: String?): String? {
        val n = name?.trim().orEmpty()
        if (n.isEmpty()) return null
        QuickBudget.placesInOrder(n).firstOrNull()?.let { return it }
        val l = n.lowercase()
        return when {
            l.startsWith("apple") -> "apple"
            l.startsWith("reliance") -> "reliance"
            l.startsWith("google") -> "google"
            else -> null
        }
    }

    /** The store a web page belongs to (its address's site), or null. */
    @JvmStatic
    fun keyOfUrl(url: String?): String? {
        val h = SiteSearch.host(url) ?: return null
        return when {
            Regex("(^|\\.)amazon\\.").containsMatchIn(h) -> "amazon"
            h.endsWith("flipkart.com") -> "flipkart"
            h.endsWith("croma.com") -> "croma"
            h.endsWith("reliancedigital.in") -> "reliance"
            h.endsWith("apple.com") -> "apple"
            Regex("(^|\\.)google\\.").containsMatchIn(h) -> "google"
            h.endsWith("vijaysales.com") -> "vijay sales"
            h.endsWith("tatacliq.com") -> "tata cliq"
            h.endsWith("snapdeal.com") -> "snapdeal"
            h.endsWith("jiomart.com") -> "jiomart"
            else -> null
        }
    }

    /**
     * Phone test 15: Apple's page for a model as a whole (apple.com/in/macbook-pro, or the buy page before a
     * configuration is chosen), whose prices are where each model starts.
     */
    @JvmStatic
    fun appleGeneralPage(url: String?): Boolean {
        val u = url?.trim()?.substringBefore('?')?.substringBefore('#')?.trimEnd('/')?.lowercase() ?: return false
        if (!Regex("^https?://(www\\.)?apple\\.com/").containsMatchIn(u)) return false
        val path = u.substringAfter("apple.com").removePrefix("/in")
        return Regex("^/(mac|macbook-pro|macbook-air|imac|mac-mini|mac-studio|iphone[\\w-]*|ipad[\\w-]*)$").matches(path) ||
            Regex("^/shop/buy-(mac|iphone|ipad)(/[a-z0-9-]+)?$").matches(path)
    }

    /** The store's search page for [query] (Apple: its buy page for a Mac), or null for one Maya has none for. */
    @JvmStatic
    fun searchUrl(key: String, query: String): String? {
        if (query.isBlank()) return null
        SiteSearch.storeUrl(key, query)?.let { return it }
        val q = java.net.URLEncoder.encode(query.trim(), "UTF-8")
        return when (key) {
            "google" -> "https://www.google.com/search?tbm=shop&q=$q"
            "vijay sales" -> "https://www.vijaysales.com/search-listing?q=$q"
            "tata cliq" -> "https://www.tatacliq.com/search/?searchCategory=all&text=$q"
            "snapdeal" -> "https://www.snapdeal.com/search?keyword=$q"
            "jiomart" -> "https://www.jiomart.com/search/$q"
            else -> null
        }
    }

    /**
     * AG-1, phone test 23 (Amazon, Flipkart and Reliance Digital came back "not found" in two runs): the search pages
     * Maya reads silently for a store's product links when its page in Maya's browser listed nothing: the usual search,
     * and the exact variant as the store names its listings (Flipkart: "Apple iPhone 17 Pro 256 GB"; Reliance
     * Digital's newer search address too). At most three.
     */
    @JvmStatic
    fun searchUrls(key: String, query: String): List<String> {
        if (query.isBlank()) return emptyList()
        val q = java.net.URLEncoder.encode(query.trim(), "UTF-8")
        val out = mutableListOf<String>()
        searchUrl(key, query)?.let { out += it }
        when (key) {
            "flipkart" -> flipkartUrl(query)?.let { out += it }
            "reliance" -> out += "https://www.reliancedigital.in/products?q=$q"
            "amazon" -> out += "https://www.amazon.in/s?k=$q&i=electronics"
        }
        return out.distinct().take(3)
    }

    private const val STORE_AHEAD = """(?=\s+(?:on|from|at|across|in|over)\s+(?:the\s+)?(?:leading|top|major|popular|main|big|best|""" +
        """amazon|flipkart|croma|reliance|apple|google|vijay|tata|snapdeal|jiomart|online|e-?\s?commerce|indian|different|various|""" +
        """all|stores?|shops?|sites?|websites?)|[,(;]|\s+and\s+(?:make|create|send|share|put|give|then)|$)"""
    private val PRODUCT = listOf(
        Regex("""(?i)\b(?:find|search(?:\s+for)?|look\s+up|check|get|compare)\s+(?:me\s+)?(?:the\s+)?(?:best\s+|lowest\s+|latest\s+)?(?:prices?\s+(?:of\s+|for\s+)?)?(?:a\s+|an\s+|the\s+)?(.+?)$STORE_AHEAD"""),
        Regex("""(?i)\bprices?\s+(?:of\s+|for\s+)?(?:a\s+|an\s+|the\s+)?(.+?)$STORE_AHEAD"""),
    )

    /**
     * What to search the stores for, in short: "Find the price of a MacBook Pro M5 with 48 GB RAM and 1 TB SSD on…"
     * → "MacBook Pro M5 48GB 1TB" (sizes written as the shops write them, filler words left out).
     */
    @JvmStatic
    fun query(task: String): String {
        val what = PRODUCT.firstNotNullOfOrNull { r ->
            r.find(task)?.groupValues?.get(1)?.trim()?.takeIf { it.length >= 3 && !Regex("(?i)\\b(comparison|table)\\b").containsMatchIn(it) }
        }
            ?: return ""
        var q = what
        q = Regex("""(?i)\bmac\s?book\s+(?:m\s?)?([1-9])\s+(pro|air)\b""").replace(q) { "MacBook ${it.groupValues[2]} M${it.groupValues[1]}" }
        q = Regex("""(?i)(\d{1,4})\s+(gb|tb)\b""").replace(q) { it.groupValues[1] + it.groupValues[2].uppercase() }
        q = Regex("""(?i)(\d{1,4})(gb|tb)\b""").replace(q) { it.groupValues[1] + it.groupValues[2].uppercase() }
        q = Regex("""(?i)(?<=\d)(GB|TB)\s+(ram|ssd|storage|memory|unified memory|hdd|of ram|of storage)\b""").replace(q) { it.groupValues[1] }
        q = Regex("""(?i)\b(with|and|having|of|the|a|an|price|prices|variant|model|laptop's|its)\b""").replace(q, " ")
        q = q.replace(Regex("""[^\w .+-]"""), " ").replace(Regex("\\s+"), " ").trim()
        return q.take(80)
    }

    /** Who the table goes to ("send it to big friend on WhatsApp" → "big friend"), or null when the task names none. */
    @JvmStatic
    fun contact(task: String): String? {
        val pats = listOf(
            Regex("""(?i)\b(?:send|share|forward|whatsapp)\b[^.]*?\bto\s+(.{2,40}?)\s+(?:on|via|over|through|using|in)\s+whats\s?app\b"""),
            Regex("""(?i)\b(?:send|share|forward|whatsapp)\b[^.]*?\bto\s+(.{2,40}?)(?=\s+(?:with|and|on|via|as|along|too|also)\b|[,.;]|$)"""),
        )
        for (p in pats) {
            val who = p.find(task)?.groupValues?.get(1)?.trim()?.removePrefix("my ")?.trim() ?: continue
            if (who.isEmpty() || Regex("(?i)^(me|myself|it|them|the|a|an)$").matches(who)) continue
            return who
        }
        return null
    }

    /** Products Maya lists for one store at most. */
    const val LIST_MAX = 6

    /** One product of Maya's list for a store: [id] "P1"…, the card read from the page, and how it matches the variant. */
    data class Listed(val id: String, val card: ProductCards.Card, val match: VariantMatch.Match)

    private val FILLER = setOf("with", "and", "the", "for", "new", "latest", "price", "prices", "variant", "model", "buy",
        "online", "india", "best", "cheap", "cheapest", "inch", "inches", "ram", "ssd", "storage", "memory", "unified", "chip")

    /** The words a product's name must hold: "MacBook Pro M5 48GB 1TB" → macbook, pro (sizes and chips are compared apart). */
    @JvmStatic
    fun keyWords(query: String): List<String> = query.lowercase().split(Regex("[^a-z0-9]+"))
        .filter { w -> w.length >= 3 && w.any { it.isLetter() } && w !in FILLER && !Regex("^\\d+(gb|tb|mb|mhz|hz|w)$").matches(w) &&
            !Regex("^m[1-9]$").matches(w) }
        .distinct()

    /**
     * The store's cards as Maya lists them: only products whose name holds the query's words (at least two of them,
     * or all when fewer), best variant match first (exact, then the closest), at most [max], numbered P1, P2…
     */
    @JvmStatic
    @JvmOverloads
    fun rank(cards: List<ProductCards.Card>, query: String, max: Int = LIST_MAX): List<Listed> {
        val kw = keyWords(query)
        val need = minOf(2, kw.size)
        // AG-1, phone test 23 (Apple's row named an "iPhone 18 Pro Max" for the iPhone 17 Pro): a phone's listings are
        // only the same model (never another generation or tier, never an accessory), read tolerantly from their words
        // and their address ("Apple iPhone 17 Pro (256 GB) - Deep Blue")
        val phone = VariantMatch.phoneModel(query)
        val fit = if (phone != null) cards.filter { StoreMatch.sameModel(it.title, phone, it.href) } else cards.filter { c ->
            val t = c.title.lowercase().replace(" ", "")
            kw.count { t.contains(it) } >= need
        }
        // AG-1, phone test 20: of two as good, the one with a product page's own link first (never a short /tyy/… link)
        return ranked(VariantMatch.parse(query), fit, phone != null)
            .withIndex().sortedWith(compareBy<IndexedValue<Pair<ProductCards.Card, VariantMatch.Match>>>({ !it.value.second.exact }, { app.maya.web.PageCheck.unstable(it.value.first.href) }, { it.index }))
            .map { it.value }.take(max)
            .mapIndexed { i, (c, m) -> Listed("P${i + 1}", c, m) }
    }

    /** [cards] best first against [want]; a phone's read tolerantly (its words, then its address's: [StoreMatch.spec]). */
    private fun ranked(want: VariantMatch.Spec, cards: List<ProductCards.Card>, phone: Boolean): List<Pair<ProductCards.Card, VariantMatch.Match>> {
        if (!phone) return VariantMatch.rank(want, cards) { it.title }
        return cards.map { it to VariantMatch.compareSpec(want, StoreMatch.spec(it.title, it.href)) }.withIndex()
            .sortedWith(compareByDescending<IndexedValue<Pair<ProductCards.Card, VariantMatch.Match>>> { it.value.second.score }.thenBy { it.index })
            .map { it.value }
    }

    /**
     * AG-1, phone test 22 (Flipkart's found link opened its "E002" error page round after round): the next search
     * results to try when a listing's page didn't load: products (never an accessory) with a product page's own link
     * (Flipkart's /p/itm…, never a short, search or tracking link), not one already [tried] (as LinkTidy cleans it),
     * one each, in Maya's order, at most [max].
     */
    @JvmStatic
    @JvmOverloads
    fun alternates(listed: List<Listed>, tried: Collection<String>, max: Int = 3): List<Listed> {
        val seen = tried.map { LinkTidy.clean(it).ifEmpty { it } }.toMutableSet()
        val out = mutableListOf<Listed>()
        for (l in listed) {
            if (out.size >= max) break
            val c = LinkTidy.clean(l.card.href)
            if (c.isEmpty() || LinkTidy.isSearch(c) || app.maya.web.PageCheck.unstable(c) || app.maya.web.PageCheck.unstable(l.card.href)) continue
            if (VariantMatch.parse(l.card.title).accessory) continue
            if (!seen.add(c)) continue
            out += l
        }
        return out
    }

    /**
     * AG-1, phone test 21 (Flipkart was "not found" for the iPhone 17 with no reason in the log): Flipkart's search for
     * the exact variant as it names its listings ("iPhone 17 256GB" → "Apple iPhone 17 256 GB": the brand first, the
     * size with a space).
     */
    @JvmStatic
    fun flipkartUrl(query: String): String? {
        var q = query.trim()
        if (q.isEmpty()) return null
        val brand = when {
            Regex("(?i)\\b(iphone|ipad|mac ?book|airpods)\\b").containsMatchIn(q) -> "Apple"
            Regex("(?i)\\bgalaxy\\b").containsMatchIn(q) -> "Samsung"
            Regex("(?i)\\bpixel\\b").containsMatchIn(q) -> "Google"
            else -> null
        }
        if (brand != null && !q.lowercase().startsWith(brand.lowercase())) q = "$brand $q"
        q = Regex("(?i)(\\d{1,4})(gb|tb)\\b").replace(q) { it.groupValues[1] + " " + it.groupValues[2].uppercase() }
        return "https://www.flipkart.com/search?q=" + java.net.URLEncoder.encode(q, "UTF-8") + "&marketplace=FLIPKART"
    }

    /**
     * AG-1, phone test 21: of a store page's links to products' own pages (words, address), the ones that are the
     * product searched for: a phone's same model ("iPhone 17", never the 17 Pro for it), never an accessory; the exact
     * variant first, then the closest; numbered P1, P2… with no price (the product page gives it).
     */
    @JvmStatic
    @JvmOverloads
    fun productPicks(links: List<Pair<String, String>>, query: String, max: Int = LIST_MAX): List<Listed> {
        val want = VariantMatch.phoneModel(query)
        val kw = keyWords(query)
        val fit = links.filter { (w, h) ->
            if (!app.maya.web.PageCheck.productPage(h)) return@filter false
            // AG-1, phone test 23: a phone by its model as a whole, from its words or its address's ("/apple-iphone-17-pro-…")
            if (want != null) return@filter StoreMatch.sameModel(w, want, h)
            val s = VariantMatch.parse(w)
            if (s.accessory) return@filter false
            kw.isNotEmpty() && kw.count { w.lowercase().replace(" ", "").contains(it) } >= minOf(2, kw.size)
        }.map { ProductCards.Card(it.first, "", it.second) }
        return ranked(VariantMatch.parse(query), fit, want != null)
            .withIndex().sortedWith(compareBy<IndexedValue<Pair<ProductCards.Card, VariantMatch.Match>>>({ !it.value.second.exact }, { it.index }))
            .map { it.value }.take(max)
            .mapIndexed { i, (c, m) -> Listed("P${i + 1}", c, m) }
    }

    /**
     * AG-1, phone test 21: why a store's search page gave Maya nothing to list, for the research log: no product cards
     * at all (with the page's title and address), or how many it read and the first names, none naming the product.
     */
    @JvmStatic
    fun whyNone(page: ProductCards.Page?, query: String): String {
        if (page == null) return "its product cards couldn't be read"
        val where = "\"" + page.title.take(60) + "\" " + page.url.take(120)
        if (page.cards.isEmpty()) return "the page ($where) gave no product cards"
        val names = page.cards.take(3).joinToString("; ") { it.title.take(50) }
        return "${page.cards.size} product card${if (page.cards.size == 1) "" else "s"} read on $where, none naming \"$query\" (first: $names)"
    }

    /** The list as the model reads it, above the page: each product's id, name, price and how it matches. */
    @JvmStatic
    fun block(key: String, query: String, listed: List<Listed>): String {
        val store = PriceTable.display(key)
        if (listed.isEmpty()) return "Maya found no product matching \"$query\" in $store's results on this page. Look at the " +
            "page below once; if it isn't there, add_row with \"store\":\"$store\",\"status\":\"not found\" and go on."
        val b = StringBuilder("Maya's list of $store's products for \"$query\" (read from this page, best match first):\n")
        for (l in listed) {
            b.append(l.id).append(' ').append(cut(l.card.title, 150)).append(" — ").append(l.card.price).append(" — ")
                .append(l.match.label).append('\n')
        }
        b.append("Pick the product: add_row with \"store\":\"$store\",\"pick\":\"P1\" (Maya adds its name, price and link). " +
            "Prefer an exact match; else the closest. If none is the product, add_row with \"status\":\"not found\".")
        return b.toString()
    }

    /** The product's name for the table: the card's, with what differs first when it is the closest, not exact. */
    @JvmStatic
    fun product(l: Listed): String =
        if (l.match.differs.isEmpty()) l.card.title else "Closest (" + l.match.differs.joinToString(", ") + "): " + l.card.title

    private fun cut(s: String, max: Int): String = if (s.length <= max) s else s.take(max - 1).trimEnd() + "…"

    /**
     * The queue over [stores] (place keys): the store in work now is the first one not done. Each step taken while a
     * store is in work counts against its slice ([sliceSteps], [sliceMs] from its first step); when the slice is used
     * up, the run moves on (the caller marks it "not found").
     */
    class Queue(val stores: List<String>, private val sliceSteps: Int = SLICE_STEPS, private val sliceMs: Long = SLICE_MS) {
        private class State(var steps: Int = 0, var started: Long = -1L, var done: Boolean = false, var result: String = "")

        private val state = LinkedHashMap<String, State>().apply { stores.forEach { put(it, State()) } }

        /** The store in work now (the first one not done), or null when every store is done. */
        fun current(): String? = state.entries.firstOrNull { !it.value.done }?.key

        val allDone: Boolean get() = current() == null

        fun isDone(key: String): Boolean = state[key]?.done ?: false

        /** Steps taken on [key] so far. */
        fun steps(key: String): Int = state[key]?.steps ?: 0

        /** A step was taken while [key] was in work, at [now]. */
        fun step(key: String, now: Long) {
            val s = state[key] ?: return
            if (s.started < 0) s.started = now
            s.steps++
        }

        /** The store's time starts now (when it comes up), if it hasn't started. */
        fun begin(key: String, now: Long) {
            val s = state[key] ?: return
            if (s.started < 0) s.started = now
        }

        /** Time left of [key]'s slice at [now] (its whole slice when it hasn't started; 0 when used up). */
        fun timeLeft(key: String, now: Long): Long {
            val s = state[key] ?: return 0L
            if (s.started < 0) return sliceMs
            return maxOf(0L, sliceMs - (now - s.started))
        }

        /** Has [key] used up its slice of steps or time? */
        fun over(key: String, now: Long): Boolean {
            val s = state[key] ?: return false
            if (s.done) return false
            return s.steps >= sliceSteps || (s.started >= 0 && now - s.started >= sliceMs)
        }

        /** [key] has its row ([result]: its price, or why none). Unknown keys are ignored. */
        fun finish(key: String, result: String) {
            val s = state[key] ?: return
            s.done = true
            s.result = result
        }

        /** The queue for the model's notes: "Stores: Amazon ✓ (₹2,49,900); Flipkart: now (3 of 15 steps); Croma: to do." */
        fun line(): String {
            val cur = current()
            return "Stores, in order: " + state.entries.joinToString("; ") { (k, s) ->
                PriceTable.display(k) + when {
                    s.done -> " ✓ (" + s.result + ")"
                    k == cur -> ": now (" + s.steps + " of " + sliceSteps + " steps)"
                    else -> ": to do"
                }
            } + "."
        }
    }
}
