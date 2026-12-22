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
     * is the exact variant asked for, [listing] the listing's name in the table (phone test 16: its words come before
     * the page's own).
     */
    data class Detail(
        val key: String,
        val store: String,
        val link: String,
        val info: ProductInfo.Info?,
        val shot: String?,
        val exact: Boolean,
        val listing: String = "",
    ) {
        /** What this listing is: its name in the table first, then its page's title, then its page's specs. */
        fun spec(): VariantMatch.Spec {
            val page = ProductReport.specOf(info?.title.orEmpty(), info?.specs)
            val t = VariantMatch.parse(ProductInfo.plain(listing))
            return page.copy(
                ramGb = t.ramGb ?: page.ramGb,
                storageGb = t.storageGb ?: page.storageGb,
                chip = t.chip ?: page.chip,
                chipTier = if (t.chip != null) t.chipTier else page.chipTier,
                line = t.line ?: page.line,
                accessory = t.accessory || page.accessory,
                model = t.model ?: page.model, // (AG-1, r19: a phone's model, from the listing first)
            )
        }
    }

    /**
     * The product's bio: [name], [about] (2 or 3 lines), [specs], and the store pages they came from ([sources]).
     * Phone test 16: [exact] the specs are from a page of the exact configuration asked for; otherwise [note] says
     * they are for the closest listing and names it; [want] the configuration asked for (a spec that disagrees with it
     * is flagged in its line).
     */
    data class Bio(
        val name: String,
        val about: String,
        val specs: ProductInfo.Specs,
        val sources: List<String>,
        val exact: Boolean = true,
        val note: String = "",
        val want: VariantMatch.Spec? = null,
    )

    /**
     * AG-1, phone test 16: how a listing matches the configuration asked for. Exact only when every one of RAM, SSD
     * and chip the task names is shown (in the listing's title, else its page's specs) and the same; a field that isn't
     * shown is never taken as a match. [closest] says what differs or isn't shown.
     */
    data class Verdict(val exact: Boolean, val differs: List<String>, val unknown: List<String>, val score: Int) {
        val closest: String get() = (differs + unknown.map { "$it not shown" }).joinToString(", ")

        /** "exact match", or "closest: 24GB RAM (wanted 48GB)" / "closest: SSD not shown". */
        val words: String get() = if (exact) EXACT else closest.takeIf { it.isNotEmpty() }?.let { "closest: $it" } ?: "closest match"
    }

    const val EXACT = "exact match"

    /** The configuration a task asks for, or null when it names none of RAM, SSD and chip. */
    @JvmStatic
    fun wanted(query: String): VariantMatch.Spec? {
        if (query.isBlank()) return null
        val w = VariantMatch.parse(query)
        return w.takeIf { it.ramGb != null || it.storageGb != null || it.chip != null }
    }

    /**
     * What a listing is: its title's words first (the listing's own), its page's specs where the title doesn't say.
     * (Phone test 16: a store page's spec table can be another model's, so it never overrides the title.)
     */
    @JvmStatic
    fun specOf(title: String, specs: ProductInfo.Specs?): VariantMatch.Spec {
        val t = VariantMatch.parse(ProductInfo.plain(title))
        if (specs == null) return t
        val p = VariantMatch.parse(listOfNotNull(specs.chip, specs.ram?.let { "$it RAM" }, specs.ssd?.let { "$it SSD" }).joinToString(" "))
        return t.copy(
            ramGb = t.ramGb ?: p.ramGb,
            storageGb = t.storageGb ?: p.storageGb,
            chip = t.chip ?: p.chip,
            chipTier = if (t.chip != null) t.chipTier else p.chipTier,
        )
    }

    /** [have] against [want]: exact only when RAM, SSD and chip (those asked for) are all shown and the same. */
    @JvmStatic
    fun verdict(want: VariantMatch.Spec, have: VariantMatch.Spec): Verdict {
        val m = VariantMatch.compareSpec(want, have)
        // (the model line unknown alone doesn't stop an exact match; RAM, SSD and chip do)
        val phone = want.model != null || have.model != null
        val unknown = m.unknown.filter { it != "model" }.map { if (it == "storage" && !phone) "SSD" else it }
        val differs = if (phone) m.differs else m.differs.map { it.replace(" storage (wanted", " SSD (wanted") }
        return Verdict(differs.isEmpty() && unknown.isEmpty() && !have.accessory, differs, unknown, m.score)
    }

    /** A table row's verdict (its listing's title, and its product page's specs where Maya read it); null when the task names no configuration. */
    @JvmStatic
    fun rowVerdict(r: PriceTable.Row, query: String, detail: Detail?): Verdict? {
        val want = wanted(query) ?: return null
        if (r.product.isBlank() && detail?.info == null) return null
        return verdict(want, detail?.copy(listing = r.product)?.spec() ?: specOf(r.product, null))
    }

    /**
     * AG-1, phone test 16: the table made right before it is shown or sent. A row whose link is only a store's search
     * page becomes "no listing found" with no link (never a search page as a product's link); every other row's
     * exact / closest label comes from [rowVerdict] (never "exact" with a field unknown).
     */
    @JvmStatic
    fun relabel(table: PriceTable, query: String, details: Map<String, Detail>) {
        for (r in table.all) {
            if (!r.found) continue
            if (r.link.isNotBlank() && LinkTidy.isSearch(r.link)) {
                table.put(PriceTable.Row(r.store, "", "", "", PriceTable.NO_LISTING))
                continue
            }
            // AG-1, phone test 20: a short or tracking link (Flipkart's /tyy/…/pr) is never the row's link
            if (r.link.isNotBlank() && app.maya.web.PageCheck.unstable(r.link)) {
                table.put(PriceTable.Row(r.store, "", "", "", PriceTable.note("page didn't load")))
                continue
            }
            val v = rowVerdict(r, query, details[LiteScreen.norm(r.store)]) ?: continue
            table.put(r.copy(exact = v.exact, closest = if (v.exact) "" else v.closest))
        }
        // AG-1, phone test 23: each phone row says the exact variant its price is for (model and storage)
        for (r in table.all) {
            if (!r.found) continue
            val label = variantLabel(r, query, details[LiteScreen.norm(r.store)])
            if (label.isNotBlank() && label != r.variant) table.put(r.copy(variant = label))
        }
    }

    /**
     * AG-1, phone test 23 (the report didn't say which variant each price was for): the exact variant a phone row's
     * price is for: its listing's model and storage (its words, its address's words, then its product page's specs),
     * "iPhone 17 Pro 256GB"; a starting price (Apple's "From"), the model alone; "" for a row that names no phone.
     */
    @JvmStatic
    @JvmOverloads
    fun variantLabel(r: PriceTable.Row, query: String, detail: Detail? = null): String {
        val asked = VariantMatch.phoneModel(query)
        val s = StoreMatch.spec(r.product, r.link)
        val page = detail?.spec()
        val model = s.model ?: page?.model ?: (if (r.starting || r.product.isBlank()) asked else null) ?: return ""
        if (asked == null && VariantMatch.phoneModel(r.product) == null) return ""
        val gb = if (r.starting) null else s.storageGb ?: page?.storageGb
        return model + (gb?.let { " " + VariantMatch.size(it) } ?: "")
    }

    /** AG-1, phone test 23: the variant the user asked for, in words ("iPhone 17 Pro 256GB"), or "" when none is pinned. */
    @JvmStatic
    fun askedFor(query: String): String {
        val model = VariantMatch.phoneModel(query)
        if (model != null) return model + (VariantMatch.parse(query).storageGb?.let { " " + VariantMatch.size(it) } ?: "")
        return wanted(query)?.let { specWords(it) }.orEmpty()
    }

    /**
     * AG-1, phone test 23: the report's bio when no store page could be read for one: the phone asked for, by name,
     * and a plain line that no page listed its specs. Null for a product that isn't a phone.
     */
    @JvmStatic
    fun minimalBio(query: String): Bio? {
        if (VariantMatch.phoneModel(query) == null) return null
        return Bio(askedFor(query), "", ProductInfo.Specs(), emptyList(), true, "Key specs: none of the store pages Maya could read listed them.")
    }

    /** "M5 Pro / 48GB RAM / 1TB SSD": the configuration asked for, in words. */
    @JvmStatic
    fun specWords(w: VariantMatch.Spec): String = listOfNotNull(
        w.model, // (AG-1, r19: a phone: its model, and "storage", not "SSD")
        w.chip?.let { c -> c.uppercase() + (w.chipTier?.let { " " + it.replaceFirstChar { ch -> ch.uppercase() } } ?: "") },
        w.ramGb?.let { VariantMatch.size(it) + " RAM" },
        w.storageGb?.let { VariantMatch.size(it) + if (w.model != null) " storage" else " SSD" },
    ).joinToString(" / ")

    /**
     * A page's specs with its own title's RAM, SSD and chip where they disagree (phone test 16: Amazon's page gave a
     * base model's 16GB / 512GB from a table on it, while the listing was 48GB / 1TB).
     */
    @JvmStatic
    @JvmOverloads
    fun pageSpecs(info: ProductInfo.Info, listing: String = ""): ProductInfo.Specs {
        var s = byTitle(info.specs, info.title)
        if (listing.isNotBlank()) s = byTitle(s, listing)
        return sane(s, listOf(listing, info.title).filter { it.isNotBlank() }.joinToString(" | "))
    }

    private val CHIP_IN_TITLE = Regex(
        """(?i)\b(A\d{2}(?:\s+(?:Pro|Bionic))?|M[1-9](?:\s+(?:Pro|Max|Ultra))?|Snapdragon\s+\d(?:\s+(?:Gen\s+\d|Elite|s\s+Gen\s+\d))?(?:\s+Elite)?|""" +
            """Tensor\s+G\d|Exynos\s+\d{3,4}|Dimensity\s+\d{3,4}(?:\s+(?:Ultra|Plus))?|Helio\s+[A-Z]\d{2,3})\b""",
    )
    private val CM_INCH = Regex("""(?i)(\d{2}(?:\.\d{1,2})?)\s?cm\s*\(\s*(\d{1,2}(?:\.\d{1,2})?)\s?(?:″|"|''|inch(?:es)?|-inch|in)\s*\)""")
    private val INCH_ONLY = Regex("""(?i)\b(\d{1,2}\.\d{1,2})[\s-]?(?:″|"|inch(?:es)?)""")
    private val NUMBER = Regex("""(\d+(?:\.\d+)?)\s?(GB|TB|MB)""", RegexOption.IGNORE_CASE)

    /**
     * AG-1, phone test 19b (the bio said "RAM: 0.1 GB", "Chip: not listed" though the title says A19 Pro, and a Pro
     * Max's 17.42 cm display for the Pro): a page's specs made sane against the listing's own title ([titles], the
     * listing's name and the page's title). The chip is the title's where the page gives none (or, for a phone, an
     * M-chip, which no phone has); the display is the title's where it gives one ("15.93 cm (6.3-inch)"); values no
     * such product has are dropped (RAM under 1 GB or over 64 GB on a phone, storage under 16 GB, a phone display
     * outside 4 to 8 inches). A dropped value is "not listed": Maya never guesses one.
     */
    @JvmStatic
    fun sane(specs: ProductInfo.Specs, titles: String): ProductInfo.Specs {
        val t = ProductInfo.plain(titles)
        val phone = VariantMatch.phoneModel(t) != null
        var s = specs
        // (an A- or M-chip only on an Apple product's title: a "Galaxy A15" names no chip)
        val apple = Regex("(?i)\\b(apple|iphone|ipad|mac ?book|imac|mac mini)\\b").containsMatchIn(t)
        val titleChip = CHIP_IN_TITLE.findAll(t).map { it.value.replace(Regex("\\s+"), " ") }
            .firstOrNull { c -> apple || !Regex("(?i)^(A\\d|M\\d)").containsMatchIn(c) }?.let { c ->
                if (Regex("(?i)^(A\\d|M\\d)").containsMatchIn(c)) "Apple " + c.replaceFirstChar { it.uppercase() } else c
            }
        val pageChipIsMac = s.chip?.let { Regex("(?i)\\bM[1-9]\\b").containsMatchIn(it) } == true
        if (titleChip != null && (s.chip == null || (phone && pageChipIsMac))) s = s.copy(chip = titleChip, cpu = if (s.chip == null) s.cpu else null, gpu = if (s.chip == null) s.gpu else null)
        else if (phone && pageChipIsMac) s = s.copy(chip = null, cpu = null, gpu = null)
        fun gb(v: String?): Double? = v?.let { NUMBER.find(it) }?.let { m ->
            val n = m.groupValues[1].toDoubleOrNull() ?: return@let null
            when (m.groupValues[2].uppercase()) { "TB" -> n * 1024; "MB" -> n / 1024; else -> n }
        }
        gb(s.ram)?.let { r -> if (r < 1.0 || r > (if (phone) 64.0 else 256.0)) s = s.copy(ram = null) }
        if (s.ram != null && gb(s.ram) == null) s = s.copy(ram = null)
        gb(s.ssd)?.let { g -> if (g < 16.0) s = s.copy(ssd = null) }
        val titleDisplay = CM_INCH.find(t)?.let { m -> "${m.groupValues[1]} cm (${m.groupValues[2]}-inch)" }
            ?: if (phone) INCH_ONLY.find(t)?.let { "${it.groupValues[1]}-inch" } else null
        if (titleDisplay != null && (phone || s.display == null)) s = s.copy(display = titleDisplay)
        if (phone) s.display?.let { d -> if (!phoneDisplay(d)) s = s.copy(display = null) }
        return s
    }

    private val SPEC_TABLE_WORDS = Regex("""(?i)\b(installed size|storage capacity|item model number|model name|item weight|product dimensions|asin|manufacturer|country of origin|generic name)\b""")

    /**
     * AG-1, phone test 19b: the bio's lines without a spec table's rows run into it ("RAM Memory Installed Size 0.1
     * GB"): a piece (between full stops, semicolons or bullets) that reads like a table's label is left out.
     */
    @JvmStatic
    fun tidyAbout(about: String): String {
        if (about.isBlank()) return about
        val parts = about.split(Regex("""(?<=[.;•|])\s+""")).filter { !SPEC_TABLE_WORDS.containsMatchIn(it) }
        return parts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
    }

    /** Could [d] be a phone's display (4 to 8 inches, 10 to 20 cm)? */
    private fun phoneDisplay(d: String): Boolean {
        Regex("""(?i)(\d{1,2}(?:\.\d{1,2})?)[\s-]?(?:inch|″|")""").find(d)?.groupValues?.get(1)?.toDoubleOrNull()?.let { return it in 4.0..8.0 }
        Regex("""(?i)(\d{1,2}(?:\.\d{1,2})?)\s?cm""").find(d)?.groupValues?.get(1)?.toDoubleOrNull()?.let { return it in 10.0..20.5 }
        return false
    }

    /** [specs] with [title]'s RAM, SSD and chip where it gives them and they disagree. */
    private fun byTitle(specs: ProductInfo.Specs, title: String): ProductInfo.Specs {
        val t = VariantMatch.parse(ProductInfo.plain(title))
        var s = specs
        t.ramGb?.let { r -> if (s.ram == null || VariantMatch.parse(s.ram + " RAM").ramGb != r) s = s.copy(ram = VariantMatch.size(r)) }
        t.storageGb?.let { g -> if (s.ssd == null || VariantMatch.parse(s.ssd + " SSD").storageGb != g) s = s.copy(ssd = VariantMatch.size(g)) }
        t.chip?.let { c ->
            val pc = s.chip?.let { VariantMatch.parse(it) }
            val sameTier = t.chipTier == null || pc?.chipTier == t.chipTier
            if (pc?.chip != c || !sameTier) {
                val name = "Apple " + c.uppercase() + ((t.chipTier ?: pc?.takeIf { it.chip == c }?.chipTier)?.let { " " + it.replaceFirstChar { ch -> ch.uppercase() } } ?: "")
                // (the cores belonged to the other chip)
                s = if (pc?.chip == c && pc.chipTier == null) s.copy(chip = name) else s.copy(chip = name, cpu = null, gpu = null)
            }
        }
        return s
    }

    /**
     * The bio from the pages Maya read. Phone test 16: each page is checked against the configuration asked for
     * ([query]; its title, then its specs): the specs come from a page of the exact configuration (Apple's own before a
     * shop's), never from a base model's page. Another page fills in what the first doesn't give: the display, battery
     * and weight (the same for every configuration of a model) from any page, the chip, its cores, RAM and SSD only
     * from pages of the exact configuration. With no exact page, the closest one's specs are given and [Bio.note] says
     * so and names it. Without a configuration in [query], a page's own [Detail.exact] is used. Null when no page could
     * be read.
     */
    @JvmStatic
    @JvmOverloads
    fun bio(details: List<Detail>, fallbackName: String, query: String = ""): Bio? {
        val read = details.filter { it.info != null && !it.info.empty }
        if (read.isEmpty()) return null
        val want = wanted(query)
        val rated = read.associateWith { d -> want?.let { verdict(it, d.spec()) } }
        fun exact(d: Detail) = rated[d]?.exact ?: d.exact
        val ordered = read.sortedWith(compareBy<Detail>({ if (exact(it)) 0 else 1 }, { -(rated[it]?.score ?: 0) }, { if (it.key == "apple") 0 else 1 }))
        val best = ordered.first()
        val bestExact = exact(best)
        var specs = pageSpecs(best.info!!, best.listing)
        val sources = mutableListOf(best.store)
        for (d in ordered.drop(1)) {
            val s = pageSpecs(d.info!!, d.listing)
            val before = specs
            // (phone test 19b: the display, battery and weight only from a page of the same model: a Pro Max's never fill a Pro's)
            if (sameModel(want, best, d)) specs = specs.copy(display = specs.display ?: s.display, battery = specs.battery ?: s.battery, weight = specs.weight ?: s.weight)
            if (bestExact && exact(d)) specs = specs.copy(chip = specs.chip ?: s.chip, cpu = specs.cpu ?: s.cpu, gpu = specs.gpu ?: s.gpu,
                ram = specs.ram ?: s.ram, ssd = specs.ssd ?: s.ssd)
            if (specs != before && d.store !in sources) sources += d.store
        }
        val name = ProductInfo.plain(best.info.title).ifEmpty { fallbackName.trim() }
        val about = tidyAbout(ProductInfo.plain(best.info.about.ifBlank { ordered.firstOrNull { it.info!!.about.isNotBlank() }?.info?.about.orEmpty() }))
        val note = if (want == null || bestExact) "" else {
            val v = rated[best]
            "No store page showed the exact " + specWords(want) + ": these specs are for the closest listing, " + best.store +
                "'s " + cut(name, 90) + (v?.closest?.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: "") + "."
        }
        return Bio(cut(name, 120), cut(about, 340), specs, sources, want == null || bestExact, note, want)
    }

    /**
     * Is [d] a page of the same model as [best] (and as asked for)? For a phone both must name it and agree; for
     * others, a model line that differs (Pro against Air) says no.
     */
    private fun sameModel(want: VariantMatch.Spec?, best: Detail, d: Detail): Boolean {
        val a = best.spec()
        val b = d.spec()
        val model = want?.model ?: a.model
        if (model != null) return b.model != null && b.model.equals(model, ignoreCase = true)
        if (a.line != null && b.line != null && a.line != b.line) return false
        return true
    }

    /**
     * "Key specs (from Amazon's product page):" / "(from the product pages of Apple Store and Amazon)"; phone test 16:
     * "Key specs of the closest listing (from Amazon's product page):" when no page was the exact configuration.
     */
    @JvmStatic
    fun specsHeading(bio: Bio): String {
        val head = if (bio.exact) "Key specs" else "Key specs of the closest listing"
        return if (bio.sources.size <= 1) "$head (from ${bio.sources.firstOrNull() ?: "the store"}'s product page):"
        else "$head (from the product pages of " + bio.sources.dropLast(1).joinToString(", ") + " and " + bio.sources.last() + "):"
    }

    /**
     * The bio's specs as label and value; phone test 16: a chip, RAM or SSD that isn't the one asked for is flagged
     * ("16GB (this listing; you asked for 48GB)").
     */
    @JvmStatic
    fun flagged(bio: Bio): List<Pair<String, String>> {
        val w = bio.want
        return bio.specs.lines().map { (k, v) ->
            if (w == null || v == ProductInfo.NOT_LISTED) return@map k to v
            val flag = when (k) {
                "RAM" -> w.ramGb?.takeIf { VariantMatch.parse("$v RAM").ramGb.let { h -> h != null && h != it } }?.let { VariantMatch.size(it) }
                "SSD" -> w.storageGb?.takeIf { VariantMatch.parse("$v SSD").storageGb.let { h -> h != null && h != it } }?.let { VariantMatch.size(it) }
                "Chip" -> {
                    val h = VariantMatch.parse(v)
                    val differs = w.chip != null && h.chip != null && (h.chip != w.chip || (w.chipTier != null && h.chipTier != w.chipTier))
                    if (differs) specWords(VariantMatch.Spec(chip = w.chip, chipTier = w.chipTier)) else null
                }
                else -> null
            }
            k to (if (flag == null) v else "$v (this listing; you asked for $flag)")
        }
    }

    /** The bio's spec lines: "Chip: Apple M5 Pro (15-core CPU, 16-core GPU)", "Battery: not listed"… */
    @JvmStatic
    fun specLines(bio: Bio): List<String> = flagged(bio).map { (k, v) -> "$k: $v" }

    /** Is the row's listing the exact variant asked for? [rowVerdict] where the task names one, else its own word. */
    @JvmStatic
    @JvmOverloads
    fun exact(r: PriceTable.Row, query: String, detail: Detail? = null): Boolean? {
        rowVerdict(r, query, detail)?.let { return it.exact }
        if (r.closest.isNotBlank()) return false
        return r.exact?.takeIf { !it }
    }

    /**
     * How the listing matches the variant asked for, in the line's words (phone test 16): "exact match" only when RAM,
     * SSD and chip are all shown and the same; else "closest: 24GB RAM (wanted 48GB)" or "closest: SSD not shown".
     * "spec not confirmed" where the task names no configuration and the row says nothing (Maya never guesses).
     */
    @JvmStatic
    @JvmOverloads
    fun matchWords(r: PriceTable.Row, query: String, detail: Detail? = null): String {
        // AG-1, phone test 22: nothing pinned (a phone with no storage named): the listing's own variant, never "exact"
        if (!TableAnswer.pinned(query)) return TableAnswer.variantWords(r).let { if (it.isBlank()) "variant not shown" else "listed as $it" }
        rowVerdict(r, query, detail)?.let { return it.words }
        if (r.closest.isNotBlank()) return "closest: " + r.closest.trim()
        if (r.exact == false) return "closest match"
        return "spec not confirmed"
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
        // (phone test 16: a search page is never a product's link)
        if (r.link.isNotBlank() && LinkTidy.isSearch(r.link)) return head + PriceTable.NO_LISTING
        val parts = mutableListOf<String>()
        val name = r.product.trim()
        // (the spec in brackets only where it says more than the chip: RAM, SSD or colour)
        val spec = listingSpec(name, detail?.info?.specs?.colour).takeIf { it.split(" / ").size >= 2 }.orEmpty()
        // AG-1, phone test 23: a phone row: the exact variant priced, then the store's own name for the listing
        if (r.variant.isNotBlank()) parts += r.variant.trim() + (if (name.isNotEmpty() && !LiteScreen.norm(name).equals(LiteScreen.norm(r.variant), true)) " (listed as: $name)" else "")
        else parts += when {
            name.isEmpty() && spec.isEmpty() -> "(listing name not shown)"
            spec.isEmpty() -> name
            name.isEmpty() -> spec
            else -> "$name ($spec)"
        }
        parts += matchWords(r, query, detail)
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
            if (bio.note.isNotBlank()) b.append(bio.note).append('\n')
            if (bio.sources.isNotEmpty()) {
                b.append(specsHeading(bio)).append('\n')
                for (l in specLines(bio)) b.append("• ").append(l).append('\n')
            }
            b.append("\nPrices:\n")
        }
        // AG-1, phone test 23: the exact variant the prices are for (a phone's model and storage)
        if (VariantMatch.phoneModel(query) != null) askedFor(query).takeIf { it.isNotBlank() }?.let { b.append("Prices for: ").append(it).append('\n') }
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
        if (bio.note.isNotBlank()) b.append('\n').append(bio.note).append('\n')
        if (bio.sources.isEmpty()) return b.toString().trim()
        b.append('\n').append(specsHeading(bio)).append('\n')
        for ((k, v) in flagged(bio)) b.append("- **").append(k).append(":** ").append(v).append('\n')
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
        // AG-1, phone test 23: the variant the pictured price is for
        val v = row?.takeIf { it.found && it.variant.isNotBlank() }?.variant?.trim()
        return if (p == null) store.trim() else store.trim() + " – " + (if (v != null) "$v – " else "") + p
    }

    /** The captions of the pictures to send (the store pages that have one, in the table's order, at most [MAX_SHOTS]). */
    @JvmStatic
    fun shots(table: PriceTable, details: Map<String, Detail>): List<Pair<String, String>> = table.all.mapNotNull { r ->
        val d = details[LiteScreen.norm(r.store)] ?: return@mapNotNull null
        val shot = d.shot ?: return@mapNotNull null
        // AG-1, phone test 20: a card of the page's words (its picture came out blank) says so in its caption
        shot to caption(r.store, r) + if (app.maya.web.PageTextCard.isCard(shot)) " (" + app.maya.web.PageTextCard.LABEL + ")" else ""
    }.take(MAX_SHOTS)

    /**
     * AG-1, phone test 19b (all three store pictures went with one caption): the step log's line from the table's
     * recorded rows, so the log and the table agree: "Result per store: Amazon ₹1,30,900 (exact match); Flipkart
     * ₹1,30,900 (exact match); Croma: page didn't load; Apple Store ₹1,34,900 (starting price)."
     */
    @JvmStatic
    @JvmOverloads
    fun storesLine(table: PriceTable, query: String = "", details: Map<String, Detail> = emptyMap()): String {
        if (table.isEmpty()) return ""
        return "Result per store: " + table.all.joinToString("; ") { r ->
            if (!r.found) r.store.trim() + ": " + r.note.ifBlank { PriceTable.NOT_FOUND }
            else r.store.trim() + " " + r.priceWords + " (" + matchWords(r, query, details[LiteScreen.norm(r.store)]) + ")"
        } + "."
    }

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
