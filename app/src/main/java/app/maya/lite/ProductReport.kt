package app.maya.lite

import app.maya.web.ProductInfo

/**
 * AG-1, phone test 17 (the owner: the price research was half done; it didn't say for which spec each store showed
 * its price, nor send the links; it has to be detailed, with links and screenshots, a brief bio of the product and
 * its important specs, then the price per store): the detailed report of a price table. Each store's product page
 * Maya read ([Detail]: what the page says, its picture); the bio ([bio]: the model's name, 2 or 3 lines on what it is,
 * the key specs, from the Apple page or the best-matching store's page, "not listed" where no page gave one); one
 * line a store ("Store: listing (its spec), exact or closest match, Rs price, link"); the chat's report and the
 * WhatsApp text; the captions of the store pages' pictures. Pure, for JVM tests.
 */
object ProductReport {
    /** Store pages' pictures sent with the table at most. */
    const val MAX_SHOTS = 5

    /**
     * One store's product page as Maya read it: [key] the store's place key, [store] as the table names it, [link] the
     * page, [info] what it says (null when it couldn't be read), [shot] its picture's share name, [exact] the listing
     * is the exact variant asked for.
     */
    data class Detail(val key: String, val store: String, val link: String, val info: ProductInfo.Info?, val shot: String?, val exact: Boolean)

    /** The product's bio: [name], [about] (2 or 3 lines), [specs], and the store pages they came from ([sources]). */
    data class Bio(val name: String, val about: String, val specs: ProductInfo.Specs, val sources: List<String>)

    /**
     * The bio from the pages Maya read: the Apple page or the best-matching store's page first (an exact match before
     * a closest one, Apple's own before a shop's). Another page fills in what the first doesn't give: the display,
     * battery and weight (the same for every configuration of a model) from any page, the chip, its cores, RAM and SSD
     * only from pages of the exact variant. Null when no page could be read.
     */
    @JvmStatic
    fun bio(details: List<Detail>, fallbackName: String): Bio? {
        val read = details.filter { it.info != null && !it.info.empty }
        if (read.isEmpty()) return null
        val ordered = read.sortedWith(compareBy<Detail>({ if (it.exact) 0 else 1 }, { if (it.key == "apple") 0 else 1 }))
        val best = ordered.first()
        var specs = best.info!!.specs
        val sources = mutableListOf(best.store)
        for (d in ordered.drop(1)) {
            val s = d.info!!.specs
            val before = specs
            specs = specs.copy(display = specs.display ?: s.display, battery = specs.battery ?: s.battery, weight = specs.weight ?: s.weight)
            if (best.exact && d.exact) specs = specs.copy(chip = specs.chip ?: s.chip, cpu = specs.cpu ?: s.cpu, gpu = specs.gpu ?: s.gpu,
                ram = specs.ram ?: s.ram, ssd = specs.ssd ?: s.ssd)
            if (specs != before && d.store !in sources) sources += d.store
        }
        val name = best.info.title.trim().ifEmpty { fallbackName.trim() }
        val about = best.info.about.ifBlank { ordered.firstOrNull { it.info!!.about.isNotBlank() }?.info?.about.orEmpty() }
        return Bio(cut(name, 120), about, specs, sources)
    }

    /** "Key specs (from Amazon's product page):" / "(from the product pages of Apple Store and Amazon)". */
    @JvmStatic
    fun specsHeading(bio: Bio): String = if (bio.sources.size <= 1) "Key specs (from ${bio.sources.firstOrNull() ?: "the store"}'s product page):"
    else "Key specs (from the product pages of " + bio.sources.dropLast(1).joinToString(", ") + " and " + bio.sources.last() + "):"

    /** The bio's spec lines: "Chip: Apple M5 Pro (15-core CPU, 16-core GPU)", "Battery: not listed"… */
    @JvmStatic
    fun specLines(bio: Bio): List<String> = bio.specs.lines().map { (k, v) -> "$k: $v" }

    /** Is the row's listing the exact variant asked for? Its own word, else what its name says against [query]. */
    @JvmStatic
    fun exact(r: PriceTable.Row, query: String): Boolean? {
        r.exact?.let { return it }
        if (r.closest.isNotBlank()) return false
        if (r.product.isBlank() || query.isBlank()) return null
        val want = VariantMatch.parse(query)
        if (want.empty) return null
        return VariantMatch.compare(want, r.product).exact
    }

    /**
     * How the listing matches the variant asked for, in the line's words: "exact match", "closest match (24GB RAM,
     * wanted 48GB)", or "spec not confirmed" where its name doesn't say (Maya never guesses).
     */
    @JvmStatic
    fun matchWords(r: PriceTable.Row, query: String): String {
        if (r.exact == true) return "exact match"
        if (r.closest.isNotBlank()) return "closest match (" + PriceTable.closestWords(r.closest) + ")"
        if (r.exact == false) return "closest match"
        val want = VariantMatch.parse(query)
        if (r.product.isBlank() || query.isBlank() || want.empty) return "spec not confirmed"
        val m = VariantMatch.compare(want, r.product)
        return when {
            m.exact -> "exact match"
            m.differs.isNotEmpty() -> "closest match (" + PriceTable.closestWords(m.differs.joinToString(", ")) + ")"
            else -> "spec not confirmed"
        }
    }

    private val COLOUR = Regex("""(?i)\b(space black|space gr[ae]y|silver|midnight|starlight|sky blue|rose gold|gold|black|white|blue)\b""")

    /** The listing's spec as its name (and its page's colour) gives it: "M5 Pro / 48GB RAM / 1TB SSD / Space Black". */
    @JvmStatic
    fun listingSpec(title: String, colour: String? = null): String {
        val s = VariantMatch.parse(title)
        val parts = mutableListOf<String>()
        s.chip?.let { c -> parts += c.uppercase() + (s.chipTier?.let { " " + it.replaceFirstChar { ch -> ch.uppercase() } } ?: "") }
        s.ramGb?.let { parts += VariantMatch.size(it) + " RAM" }
        s.storageGb?.let { parts += VariantMatch.size(it) + " SSD" }
        val col = colour?.trim()?.takeIf { it.isNotEmpty() } ?: COLOUR.find(title)?.value
        col?.let { parts += it.split(' ').joinToString(" ") { w -> w.lowercase().replaceFirstChar { ch -> ch.uppercase() } } }
        return parts.joinToString(" / ")
    }

    /**
     * One store's line: "1. Amazon: Apple 2025 MacBook Pro … (M5 Pro / 48GB RAM / 1TB SSD), exact match, Rs 2,89,900,
     * https://…", "closest match (24GB RAM, wanted 48GB)" where it isn't the variant, "starting price" where it is one,
     * "3. Croma: not found" for a store without it. The full link ends the line; ₹ is written Rs (WhatsApp).
     */
    @JvmStatic
    fun line(n: Int, r: PriceTable.Row, query: String, detail: Detail?): String {
        val head = "$n. ${r.store.trim()}: "
        if (!r.found) return head + r.note.ifBlank { PriceTable.NOT_FOUND }
        val parts = mutableListOf<String>()
        val name = r.product.trim()
        // (the spec in brackets only where it says more than the chip: RAM, SSD or colour)
        val spec = listingSpec(name, detail?.info?.specs?.colour).takeIf { it.split(" / ").size >= 2 }.orEmpty()
        parts += when {
            name.isEmpty() && spec.isEmpty() -> "(listing name not shown)"
            spec.isEmpty() -> name
            name.isEmpty() -> spec
            else -> "$name ($spec)"
        }
        parts += matchWords(r, query)
        parts += (if (r.starting) "starting price " else "") + r.price.trim()
        if (r.link.isNotBlank()) parts += r.link.trim()
        return PriceTable.rupees(head + parts.joinToString(", "))
    }

    /**
     * The WhatsApp text: the title, the bio (name, what it is, key specs), then a line a store, then where the prices
     * come from. ₹ is written Rs throughout (WhatsApp turns ₹ and an amount into a payment shortcut).
     */
    @JvmStatic
    fun whatsappText(table: PriceTable, title: String, bio: Bio?, query: String, details: Map<String, Detail>): String {
        val b = StringBuilder()
        if (title.isNotBlank()) b.append('*').append(title.trim().replace("*", "")).append("*\n")
        if (bio != null) {
            b.append('\n')
            if (bio.name.isNotBlank()) b.append('_').append(bio.name.replace("_", " ")).append("_\n")
            if (bio.about.isNotBlank()) b.append(bio.about).append('\n')
            b.append(specsHeading(bio)).append('\n')
            for (l in specLines(bio)) b.append("• ").append(l).append('\n')
            b.append("\nPrices:\n")
        }
        table.all.forEachIndexed { i, r -> b.append(line(i + 1, r, query, details[LiteScreen.norm(r.store)])).append('\n') }
        b.append(PriceTable.SOURCE_NOTE)
        return PriceTable.rupees(b.toString().trim())
    }

    /** The chat's report above the table: the name in bold, what it is, the key specs as a list. "" with no bio. */
    @JvmStatic
    fun chatBio(bio: Bio?): String {
        if (bio == null) return ""
        val b = StringBuilder()
        if (bio.name.isNotBlank()) b.append("**").append(bio.name.replace("*", "")).append("**\n")
        if (bio.about.isNotBlank()) b.append(bio.about).append('\n')
        b.append('\n').append(specsHeading(bio)).append('\n')
        for ((k, v) in bio.specs.lines()) b.append("- **").append(k).append(":** ").append(v).append('\n')
        return b.toString().trim()
    }

    /** The chat's line after the table on the store pages' pictures. "" with none. */
    @JvmStatic
    fun picturesNote(details: List<Detail>): String {
        val shot = details.filter { it.shot != null }.map { it.store }
        return if (shot.isEmpty()) "" else "Pictures of the store pages (" + shot.joinToString(", ") + ") are in the phone's Pictures/Maya."
    }

    /** A store page's caption: "Amazon – Rs 2,89,900" (its price as the table has it). */
    @JvmStatic
    fun caption(store: String, row: PriceTable.Row?): String {
        val p = row?.takeIf { it.found }?.let { (if (it.starting) "from " else "") + PriceTable.rupees(it.price.trim()) }
        return if (p == null) store.trim() else store.trim() + " – " + p
    }

    /** The captions of the pictures to send (the store pages that have one, in the table's order, at most [MAX_SHOTS]). */
    @JvmStatic
    fun shots(table: PriceTable, details: Map<String, Detail>): List<Pair<String, String>> = table.all.mapNotNull { r ->
        val d = details[LiteScreen.norm(r.store)] ?: return@mapNotNull null
        val shot = d.shot ?: return@mapNotNull null
        shot to caption(r.store, r)
    }.take(MAX_SHOTS)

    /** One caption for the store pages sent together: "Store pages: Amazon – Rs 2,89,900 · Flipkart – Rs 2,84,990". */
    @JvmStatic
    fun albumCaption(captions: List<String>): String = cut("Store pages: " + captions.joinToString(" · "), 300)

    /** The words on Maya's one card for the whole share: the message, the table's picture, the store pages' pictures. */
    @JvmStatic
    fun cardWords(message: String, tablePicture: Boolean, tableCaption: String, captions: List<String>): String {
        val base = PriceTable.cardWords(message, tablePicture, tableCaption)
        if (captions.isEmpty()) return base
        val n = captions.size
        return base + "\n\nThen " + (if (n == 1) "a picture of the store page" else "$n pictures of the store pages") + ": " + captions.joinToString("; ")
    }

    private fun cut(s: String, max: Int): String = if (s.length <= max) s else s.take(max - 1).trimEnd() + "…"
}
