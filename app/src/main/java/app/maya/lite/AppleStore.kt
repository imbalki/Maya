package app.maya.lite

import app.maya.web.ProductCards

/**
 * AG-1, phone test 19b: Apple's own store in India for an Apple product. The row said "not found" though Apple India
 * sells the iPhone 17 Pro: Apple's search page lists no product cards. Maya opens Apple's buy page for the model
 * ([buyUrl]: apple.com/in/shop/buy-iphone/iphone-17-pro, …/buy-mac/macbook-pro) and reads its prices from the page's
 * words ([prices]): where the model starts, and the chosen storage's price when the page shows one. The same words
 * give the clarify question its real models and sizes quickly ([cards], speed: a brand's page first, about 10 s at
 * most, never 20 s on Amazon). Pure.
 */
object AppleStore {
    private const val BASE = "https://www.apple.com/in/shop/"

    private val IPHONE = Regex("""(?i)\biphone\s*(\d{2}e?|air|se)(\s+(pro\s*max|pro|plus|max))?\b""")

    private val GALAXY = Regex("""(?i)\bgalaxy\s+(s|z\s?fold|z\s?flip|a|m|f)\s?\d{1,2}(\s?(ultra|plus|\+|fe|edge))?\b""")
    private val PIXEL = Regex("""(?i)\bpixel\s+\d{1,2}a?(\s+pro(\s+xl|\s+fold)?)?\b""")

    /** Apple India's buy page for the product named in [query], or null for one Maya has none for. */
    @JvmStatic
    fun buyUrl(query: String): String? {
        val q = query.trim()
        IPHONE.find(q)?.let { m ->
            val n = m.groupValues[1].lowercase()
            val tier = m.groupValues[3].lowercase().replace(Regex("\\s+"), "")
            // (the Pro Max is sold on the Pro's page; the Plus on the base model's)
            val slug = "iphone-" + n + if (tier.startsWith("pro")) "-pro" else ""
            return BASE + "buy-iphone/" + slug
        }
        if (Regex("(?i)\\biphone\\b").containsMatchIn(q)) return BASE + "buy-iphone"
        if (Regex("(?i)\\bmac ?book ?pro\\b").containsMatchIn(q)) return BASE + "buy-mac/macbook-pro"
        if (Regex("(?i)\\bmac ?book ?air\\b").containsMatchIn(q)) return BASE + "buy-mac/macbook-air"
        if (Regex("(?i)\\bimac\\b").containsMatchIn(q)) return BASE + "buy-mac/imac"
        if (Regex("(?i)\\bmac ?mini\\b").containsMatchIn(q)) return BASE + "buy-mac/mac-mini"
        if (Regex("(?i)\\bipad\\s+pro\\b").containsMatchIn(q)) return BASE + "buy-ipad/ipad-pro"
        if (Regex("(?i)\\bipad\\s+air\\b").containsMatchIn(q)) return BASE + "buy-ipad/ipad-air"
        if (Regex("(?i)\\bipad\\s+mini\\b").containsMatchIn(q)) return BASE + "buy-ipad/ipad-mini"
        if (Regex("(?i)\\bipad\\b").containsMatchIn(q)) return BASE + "buy-ipad/ipad"
        return null
    }

    /**
     * AG-1, phone test 20: a Mac's or iPad's model as Apple's buy page names it ("MacBook Pro", "iPad Air"), or null.
     * (A phone's is VariantMatch.phoneModel.)
     */
    @JvmStatic
    fun macModel(query: String): String? {
        val q = query.trim()
        Regex("(?i)\\bmac ?book (pro|air)\\b").find(q)?.let { return "MacBook " + it.groupValues[1].lowercase().replaceFirstChar { c -> c.uppercase() } }
        Regex("(?i)\\bipad\\s+(pro|air|mini)\\b").find(q)?.let { return "iPad " + it.groupValues[1].lowercase().let { t -> if (t == "mini") t else t.replaceFirstChar { c -> c.uppercase() } } }
        if (Regex("(?i)\\bipad\\b").containsMatchIn(q)) return "iPad"
        return null
    }

    /**
     * AG-1, phone test 23 (Apple's row said "not found" though Apple India sells the iPhone 17 Pro): the page's words
     * with no-break and thin spaces as plain ones ("₹\u00a01,34,900" is a price too).
     */
    @JvmStatic
    fun spaced(text: String): String = text.replace('\u00a0', ' ').replace('\u202f', ' ').replace('\u2009', ' ').replace('\u2007', ' ')

    /**
     * AG-1, phone test 23: does Apple's page name [model] itself (not only a longer model: "iPhone 17 Pro" isn't in
     * "iPhone 17 Pro Max" alone)? A page that doesn't is no page for it (Apple's address led elsewhere).
     */
    @JvmStatic
    fun names(raw: String, model: String): Boolean {
        if (model.isBlank()) return false
        val name = Regex("(?i)" + Regex.escape(model).replace(" ", "\\E\\s*\\Q") + "(?!\\s*(pro|max|plus|mini|air|e)\\b)")
        return name.containsMatchIn(spaced(raw))
    }

    /** Is [query] an Apple product Maya knows a buy page for? */
    @JvmStatic
    fun known(query: String): Boolean = buyUrl(query) != null

    /** What Apple's buy page says: [start] where [model] starts, [storagePrice] the chosen storage's price when shown. */
    data class Prices(val model: String, val start: String?, val storagePrice: String?, val storageGb: Int?) {
        /** The price for the table: the storage's when shown, else where the model starts. */
        val price: String? get() = storagePrice ?: start
        val exact: Boolean get() = storagePrice != null
        /** The listing's name: "iPhone 17 Pro 256GB", or "iPhone 17 Pro" for a starting price. */
        val title: String get() = model + if (storagePrice != null && storageGb != null) " " + VariantMatch.size(storageGb) else ""
    }

    private val MONEY = Regex("""₹\s?([0-9][0-9,]*)(?:\.[0-9]{2})?""")
    private val MONTHLY = Regex("""(?i)^\s*(/\s?mo|per month|a month|/\s?month|monthly)""")
    private val UP_TO = Regex("""(?i)\b(up\s+to|upto|max(imum)?)\s*$""")
    private val SIZE = Regex("""(?i)\b(\d{2,4}|[124])\s?(GB|TB)\b""")

    /** A price this close after a size (and no model named between) is that size's price. */
    private const val SIZE_GAP = 60

    private val OFFER_BEFORE = Regex("""(?i)(up\s*to|upto|save|saving|savings|cashback|off|discount|exchange|trade[- ]?in|credit|extra|instant)\W{0,3}$""")
    private val OFFER_AFTER = Regex("""(?i)^(\.[0-9]{2})?\W{0,3}(instant|cashback|savings?|off\b|discount|back\b|credit)""")

    /** AG-1, phone test 20: an offer's amount ("Get up to ₹10,000.00 instant savings"), never a price. */
    @JvmStatic
    fun offer(text: String, at: IntRange): Boolean =
        OFFER_BEFORE.containsMatchIn(text.substring(maxOf(0, at.first - 24), at.first)) ||
            OFFER_AFTER.containsMatchIn(text.substring(at.last + 1).take(24))

    private class Token(val at: Int, val kind: Char, val value: String, val amount: Long = 0)

    /** The page's models, sizes and prices in the order they show (monthly instalments and small amounts left out). */
    private fun tokens(text: String): List<Token> {
        val out = mutableListOf<Token>()
        for (r in listOf(IPHONE, GALAXY, PIXEL)) for (m in r.findAll(text)) out += Token(m.range.first, 'm', VariantMatch.phoneModel(m.value) ?: m.value)
        for (m in Regex("""(?i)\bmac ?book (pro|air)\b""").findAll(text)) out += Token(m.range.first, 'm', "MacBook " + m.groupValues[1].lowercase().replaceFirstChar { it.uppercase() })
        for (m in Regex("""(?i)\bipad(\s+(pro|air|mini))?\b""").findAll(text)) out += Token(m.range.first, 'm', macModel(m.value) ?: "iPad")
        for (m in SIZE.findAll(text)) {
            val n = m.groupValues[1].toInt()
            val gb = if (m.groupValues[2].equals("TB", true)) n * 1024 else n
            // ("up to 2TB" says what the line offers, not a tile's size)
            if (gb >= 64 && !UP_TO.containsMatchIn(text.substring(maxOf(0, m.range.first - 10), m.range.first))) out += Token(m.range.first, 's', gb.toString())
        }
        for (m in MONEY.findAll(text)) {
            if (MONTHLY.containsMatchIn(text.substring(m.range.last + 1).take(14))) continue
            if (offer(text, m.range)) continue
            val amount = m.groupValues[1].replace(",", "").toLongOrNull() ?: continue
            if (amount < 5_000) continue
            out += Token(m.range.first, 'p', "₹" + PriceText.indian(amount.toString()), amount)
        }
        return out.sortedBy { it.at }
    }

    /**
     * Apple's prices for [model] ("iPhone 17 Pro") and [storageGb] from its buy page's words. A price belongs to the
     * nearest model or size named before it (within a few hundred characters). Where the model starts: its lowest
     * price. A size's price counts only when [model] is the cheapest model on the page (Apple's size tiles start at
     * the cheapest one) or the size is the smallest the page lists (where every model starts). Null prices where the
     * page shows none.
     */
    @JvmStatic
    fun prices(raw: String, model: String, storageGb: Int?): Prices {
        val text = spaced(raw)
        val toks = tokens(text)
        val starts = HashMap<String, Long>()
        val sized = HashMap<Int, Long>()
        var lastModel: Token? = null
        var lastSize: Token? = null
        for (t in toks) {
            when (t.kind) {
                'm' -> { lastModel = t; lastSize = null }
                's' -> lastSize = t
                'p' -> {
                    val s = lastSize
                    val m = lastModel
                    if (s != null && t.at - s.at <= SIZE_GAP && (m == null || s.at > m.at)) {
                        val gb = s.value.toInt()
                        sized[gb] = minOf(sized[gb] ?: Long.MAX_VALUE, t.amount)
                    } else if (m != null && t.at - m.at <= 300) {
                        val k = m.value.lowercase()
                        starts[k] = minOf(starts[k] ?: Long.MAX_VALUE, t.amount)
                    }
                }
            }
        }
        val want = (VariantMatch.phoneModel(model) ?: model).trim()
        // AG-1, phone test 22 (Apple's row said "from ₹92,000" while its page showed ₹99,900 under the model): the "From"
        // price under the model's own name first; AG-1, phone test 20: where no price was tied to the model's token, the
        // first price after its name itself
        val start = fromAfter(text, want) ?: starts[want.lowercase()] ?: near(text, want)
        val cheapest = starts.isNotEmpty() && start != null && start <= starts.values.minOrNull()!!
        val smallest = sized.keys.minOrNull()
        var storage: Long? = null
        if (storageGb != null) {
            val tile = sized[storageGb]
            storage = when {
                tile != null && (cheapest || starts.size <= 1) && (start == null || tile >= start) -> tile
                start != null && smallest != null && storageGb == smallest -> start
                else -> null
            }
        }
        fun r(v: Long?) = v?.let { "₹" + PriceText.indian(it.toString()) }
        return Prices(want, r(start), r(storage), storageGb)
    }

    /**
     * AG-1, phone test 20: the first price (₹5,000 or more, not a monthly one) within a few hundred characters after
     * [model]'s own name on the page, where the name isn't a longer model's ("iPhone 17 Pro" never in "iPhone 17 Pro
     * Max"); null when there is none.
     */
    @JvmStatic
    fun near(raw: String, model: String): Long? {
        if (model.isBlank()) return null
        val text = spaced(raw)
        val name = Regex("(?i)" + Regex.escape(model).replace(" ", "\\E\\s*\\Q") + "(?!\\s*(pro|max|plus|mini|air|e)\\b)")
        for (m in name.findAll(text)) {
            var end = minOf(text.length, m.range.last + 1 + 400)
            // AG-1, phone test 23 (Apple's row took another model's price): never past the next model's name
            ANY_MODEL.find(text, m.range.last + 1)?.let { n -> if (n.range.first < end) end = n.range.first }
            val after = text.substring(m.range.last + 1, end)
            for (p in MONEY.findAll(after)) {
                if (MONTHLY.containsMatchIn(after.substring(p.range.last + 1).take(14))) continue
                if (offer(after, p.range)) continue
                val amount = p.groupValues[1].replace(",", "").toLongOrNull() ?: continue
                if (amount >= 5_000) return amount
            }
        }
        return null
    }

    private val FROM_WORD = Regex("""(?i)\b(from|starting at|starts at|starting from|starts from)\W{0,3}$""")
    private val ANY_MODEL = Regex("""(?i)\b(iphone\s*(\d{2}e?|air|se)|galaxy\s+[a-z]|pixel\s+\d|mac ?book (pro|air)|ipad)\b""")

    /**
     * AG-1, phone test 22: the "From ₹…" price shown under [model]'s own name (a longer model's name never counts:
     * "iPhone 17 Pro" isn't "iPhone 17 Pro Max"), before the next model's name and within a few hundred characters;
     * the first such, as the page shows it to the user next to the model. Null when the page shows none.
     */
    @JvmStatic
    fun fromAfter(raw: String, model: String): Long? {
        if (model.isBlank()) return null
        val text = spaced(raw)
        val name = Regex("(?i)" + Regex.escape(model).replace(" ", "\\E\\s*\\Q") + "(?!\\s*(pro|max|plus|mini|air|e)\\b)")
        for (m in name.findAll(text)) {
            var end = minOf(text.length, m.range.last + 1 + 300)
            ANY_MODEL.find(text, m.range.last + 1)?.let { n -> if (n.range.first < end) end = n.range.first }
            val after = text.substring(m.range.last + 1, end)
            for (p in MONEY.findAll(after)) {
                if (!FROM_WORD.containsMatchIn(after.substring(maxOf(0, p.range.first - 20), p.range.first))) continue
                if (MONTHLY.containsMatchIn(after.substring(p.range.last + 1).take(14))) continue
                if (offer(after, p.range)) continue
                val amount = p.groupValues[1].replace(",", "").toLongOrNull() ?: continue
                if (amount >= 5_000) return amount
            }
        }
        return null
    }

    /**
     * The clarify question's options from Apple's page: one card a model with where it starts, and one a size with its
     * price (for the page's own model: [pageModel]). Empty when the page names none.
     */
    @JvmStatic
    fun cards(raw: String, url: String, pageModel: String?): List<ProductCards.Card> {
        val text = spaced(raw)
        val toks = tokens(text)
        val out = LinkedHashMap<String, ProductCards.Card>()
        var lastModel: Token? = null
        var lastSize: Token? = null
        for (t in toks) {
            when (t.kind) {
                'm' -> { lastModel = t; lastSize = null }
                's' -> lastSize = t
                'p' -> {
                    val s = lastSize
                    val m = lastModel
                    val title = when {
                        s != null && t.at - s.at <= SIZE_GAP && (m == null || s.at > m.at) && pageModel != null ->
                            pageModel + " " + VariantMatch.size(s.value.toInt())
                        m != null && t.at - m.at <= 300 -> m.value
                        else -> null
                    } ?: continue
                    if (title !in out) out[title] = ProductCards.Card(title, t.value, url, starting = s == null)
                }
            }
        }
        return out.values.toList()
    }
}

/**
 * AG-1, phone test 19b (the clarify lookup took 21 s on Amazon): for a well-known product family, the brand's own page
 * lists its models and sizes, and Maya reads it first, with about [CAP_MS] for the whole lookup. Pure.
 */
object BrandPage {
    /** The whole lookup's time at most (the brand's page, and a store's search only if that found nothing). */
    const val CAP_MS = 10_000L

    /**
     * The brand's page listing [product]'s models (Apple's buy page, Samsung's and Google's phone pages), or null.
     * [whichModel]: the model is still to be asked, so a page of the whole line (Apple's iPhone buy page, where the
     * iPhone 17, Air, 17 Pro and 17 Pro Max are side by side), not one model's.
     */
    @JvmStatic
    @JvmOverloads
    fun url(product: String, whichModel: Boolean = false): String? {
        val p = product.trim()
        if (p.isEmpty()) return null
        if (whichModel && Regex("(?i)\\biphone\\b").containsMatchIn(p)) return "https://www.apple.com/in/shop/buy-iphone"
        AppleStore.buyUrl(p)?.let { return it }
        if (Regex("(?i)\\bgalaxy\\b").containsMatchIn(p)) return "https://www.samsung.com/in/smartphones/all-smartphones/"
        if (Regex("(?i)\\bpixel\\s*\\d").containsMatchIn(p)) return "https://store.google.com/in/category/phones"
        return null
    }
}
