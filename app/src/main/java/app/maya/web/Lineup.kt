package app.maya.web

import app.maya.lite.VariantMatch
import org.json.JSONObject

/**
 * AG-1, phone test 20 ("Which iPhone 17?" offered only 17e / 17 / Air, no 17 Pro or Pro Max, and Maya's browser opened
 * on the phone before the question): the clarify question's models come from the brand's lineup page (apple.com/in/iphone,
 * Samsung's and Google's phone pages) and the stores' search pages, fetched silently (no browser shown, about
 * [CAP_MS] for all of them, MayaWeb's web_lookup) and merged here: every model of the same line the pages name, deduped.
 * [text] turns a fetched page into its words; [models] finds the line's models in them; [sizes] the storage sizes a
 * page lists for one model; [pages] reads web_lookup's answer. Pure.
 */
object Lineup {
    /** The whole silent lookup's time at most. */
    const val CAP_MS = 10_000L

    /** The brand's page that lists the product's whole line, or null for a product Maya knows none for. */
    @JvmStatic
    fun lineupUrl(product: String): String? {
        val p = product.trim()
        return when {
            Regex("(?i)\\biphone\\b").containsMatchIn(p) -> "https://www.apple.com/in/iphone/"
            Regex("(?i)\\bipad\\b").containsMatchIn(p) -> "https://www.apple.com/in/ipad/"
            Regex("(?i)\\b(mac ?book|imac|mac mini|mac studio)\\b").containsMatchIn(p) -> "https://www.apple.com/in/mac/"
            Regex("(?i)\\bgalaxy\\b").containsMatchIn(p) -> "https://www.samsung.com/in/smartphones/all-smartphones/"
            Regex("(?i)\\bpixel\\s*\\d").containsMatchIn(p) -> "https://store.google.com/in/category/phones"
            else -> null
        }
    }

    /** A fetched page: its address and its words; [links] its links to products' own pages (words, address). */
    data class Page(val url: String, val text: String, val links: List<Pair<String, String>> = emptyList())

    /** web_lookup's answer ({"pages":[{"url","text"}]}) read; empty when it is none. */
    @JvmStatic
    fun pages(json: String?): List<Page> {
        val o = try {
            JSONObject(json?.trim().orEmpty())
        } catch (e: Exception) {
            return emptyList()
        }
        val a = o.optJSONArray("pages") ?: return emptyList()
        val out = mutableListOf<Page>()
        for (i in 0 until a.length()) {
            val p = a.optJSONObject(i) ?: continue
            val t = p.optString("text")
            val ls = mutableListOf<Pair<String, String>>()
            val la = p.optJSONArray("links")
            for (j in 0 until (la?.length() ?: 0)) {
                val l = la!!.optJSONArray(j) ?: continue
                val w = l.optString(0)
                val h = l.optString(1)
                if (w.isNotBlank() && h.isNotBlank()) ls += w to h
            }
            if (t.isNotBlank() || ls.isNotEmpty()) out += Page(p.optString("url"), t, ls)
        }
        return out
    }

    private val ENTITIES = mapOf("&nbsp;" to " ", "&amp;" to "&", "&quot;" to "\"", "&#39;" to "'", "&apos;" to "'", "&lt;" to "<",
        "&gt;" to ">", "&rsquo;" to "'", "&lsquo;" to "'", "&ndash;" to "-", "&mdash;" to "-", "&reg;" to "", "&trade;" to "")

    /** A page's HTML as its words: no scripts, styles or comments; tags as spaces; the usual entities (₹ too) decoded. */
    @JvmStatic
    fun text(html: String): String {
        var t = html
        t = Regex("(?is)<!--.*?-->").replace(t, " ")
        t = Regex("(?is)<(script|style|noscript|template|svg)\\b.*?</\\1\\s*>").replace(t, " ")
        // (a picture's alt and a link's aria-label often hold the model's name)
        t = Regex("(?i)\\s(alt|aria-label)\\s*=\\s*\"([^\"]{1,160})\"").replace(t) { " >" + it.groupValues[2] + "< " }
        t = Regex("(?s)<[^>]*>").replace(t, " ")
        t = Regex("&#[xX]([0-9a-fA-F]{1,6});").replace(t) { m -> m.groupValues[1].toIntOrNull(16)?.let { cp(it) } ?: " " }
        t = Regex("&#([0-9]{1,7});").replace(t) { m -> m.groupValues[1].toIntOrNull()?.let { cp(it) } ?: " " }
        for ((k, v) in ENTITIES) t = t.replace(k, v)
        return t.replace(Regex("\\s+"), " ").trim()
    }

    private val ANCHOR = Regex("""(?is)<a\b([^>]*)>(.*?)</a\s*>""")
    private val HREF = Regex("""(?i)\bhref\s*=\s*["']([^"']{1,600})["']""")
    private val TITLE_ATTR = Regex("""(?i)\b(?:title|aria-label)\s*=\s*["']([^"']{4,200})["']""")

    /**
     * AG-1, phone test 21 (Flipkart's search page gave Maya's browser no product cards): a store page's links to its
     * products' own pages (Flipkart's /p/itm…, Amazon's /dp/…, Croma's /p/…: [PageCheck.productPage]), each with its
     * words (the link's own words, else its title), made absolute against [base]; deduped by address, at most 40.
     */
    @JvmStatic
    fun productLinks(html: String, base: String): List<Pair<String, String>> {
        val out = LinkedHashMap<String, String>()
        for (m in ANCHOR.findAll(html)) {
            val href = HREF.find(m.groupValues[1])?.groupValues?.get(1)?.replace("&amp;", "&") ?: continue
            val abs = when {
                Regex("(?i)^https?://").containsMatchIn(href) -> href
                href.startsWith("//") -> "https:$href"
                href.startsWith("/") -> Regex("(?i)^https?://[^/?#]+").find(base)?.value?.plus(href) ?: continue
                else -> continue
            }
            if (!PageCheck.productPage(abs)) continue
            val words = text(m.groupValues[2]).ifBlank { TITLE_ATTR.find(m.groupValues[1])?.groupValues?.get(1)?.let { text(it) }.orEmpty() }
            if (words.length < 6) continue
            val key = abs.substringBefore('#')
            val was = out[key]
            if (was == null || words.length > was.length) out[key] = words.take(200)
            if (out.size >= 40) break
        }
        return out.entries.map { it.value to it.key }
    }

    private fun cp(n: Int): String = if (n in 1..0x10FFFF) String(Character.toChars(n)) else " "

    private val NAMES = listOf(
        Regex("""(?i)\biphone\s*(air|se|\d{1,2}e?)\b(?:\s*(pro\s*max|pro|plus|mini|max)\b)?"""),
        Regex("""(?i)\bgalaxy\s+(s|a|m|f|z\s?fold|z\s?flip)\s?(\d{1,2})(?:\s*(\+|ultra\b|plus\b|fe\b|edge\b))?"""),
        Regex("""(?i)\bpixel\s+(\d{1,2}a?)\b(?:\s*(pro\s*xl|pro\s*fold|pro|xl|fold)\b)?"""),
    )

    private val ACCESSORY_NEAR = Regex("""(?i)\b(case|cover|protector|charger|cable|adapter|skin|glass|strap|band)\b""")

    /**
     * The models of [product]'s line the pages name ("iPhone 17" → iPhone 17e, iPhone 17, iPhone Air, iPhone 17 Pro,
     * iPhone 17 Pro Max): same family and number (or a line without one, such as Air), never another generation and
     * never a name that is only an accessory's ("case for iPhone 17 Pro" still names the 17 Pro, so it counts only when
     * the model shows elsewhere too). In the order the pages first name them, deduped.
     */
    @JvmStatic
    fun models(texts: List<String>, product: String): List<String> {
        val want = VariantMatch.phoneModel(product) ?: return emptyList()
        val family = want.substringBefore(' ').lowercase()
        val number = Regex("\\d+").find(want)?.value
        val clean = LinkedHashMap<String, String>()
        val accessoryOnly = LinkedHashMap<String, String>()
        for (t in texts) for (r in NAMES) for (m in r.findAll(t)) {
            val name = VariantMatch.phoneModel(m.value) ?: continue
            if (name.substringBefore(' ').lowercase() != family) continue
            val n = Regex("\\d+").find(name)?.value
            if (n != null && number != null && n != number) continue
            // (a line without a number, such as Air, only from a page that also names the asked number's line)
            if (n == null && number != null && !Regex("(?i)\\b" + Regex.escape(family) + "\\s*" + number + "\\b").containsMatchIn(t)) continue
            // AG-1, phone test 21 ("Which iPhone 17?" offered iPhone SE and no Pro Max): only the line's own models
            if (!sameLine(name, want)) continue
            val k = name.lowercase()
            val before = t.substring(maxOf(0, m.range.first - 24), m.range.first)
            if (ACCESSORY_NEAR.containsMatchIn(before)) accessoryOnly.putIfAbsent(k, name) else clean.putIfAbsent(k, name)
        }
        return clean.values.toList()
    }

    /**
     * AG-1, phone test 21: is [name] a model of [want]'s own line, sold beside it? The same family and number, or the
     * one line without a number that is sold beside the numbered ones (Apple's iPhone Air); never an older line such as
     * the iPhone SE, never another generation. Pure.
     */
    @JvmStatic
    fun sameLine(name: String, want: String): Boolean {
        val m = VariantMatch.phoneModel(name) ?: return false
        val w = VariantMatch.phoneModel(want) ?: return false
        if (m.substringBefore(' ').lowercase() != w.substringBefore(' ').lowercase()) return false
        val n = Regex("\\d+").find(m)?.value
        val number = Regex("\\d+").find(w)?.value
        if (n != null && number != null) return n == number
        if (n == null && number != null) return Regex("(?i)\\bair\\b").containsMatchIn(m)
        return true
    }

    /**
     * AG-1, phone test 21: the clarify question's models: the brand's lineup page's models of the named line when it
     * names two or more (in the line's order: e, base, Air, Pro, Pro Max), else none (the caller falls back to the
     * stores' search pages). [brandTexts]: the brand's lineup page's words only.
     */
    @JvmStatic
    fun family(brandTexts: List<String>, product: String): List<String> {
        val ms = models(brandTexts, product)
        if (ms.size < 2) return emptyList()
        return ms.withIndex().sortedWith(compareBy<IndexedValue<String>>({ tierRank(it.value) }, { it.index })).map { it.value }
    }

    private val MONEY = Regex("""(?:₹|\bRs\.?\s?)\s?([0-9][0-9,]{3,})(?:\.[0-9]{2})?""")

    /**
     * A store's search page's words as product cards: each model name, the words after it up to the first ₹ price
     * (within [WINDOW] characters) as its title, and that price (₹5,000 at least: never a case's). For the clarify
     * question's models and sizes; the page's own [url] stands for each card's link.
     */
    @JvmStatic
    fun cards(text: String, url: String): List<ProductCards.Card> {
        val out = mutableListOf<ProductCards.Card>()
        for (r in NAMES) for (m in r.findAll(text)) {
            val before = text.substring(maxOf(0, m.range.first - 24), m.range.first)
            if (ACCESSORY_NEAR.containsMatchIn(before)) continue
            val after = text.substring(m.range.first, minOf(text.length, m.range.first + WINDOW))
            val price = MONEY.find(after) ?: continue
            // (a price after another model's name is that one's)
            val rest = after.substring(m.value.length)
            val next = NAMES.mapNotNull { it.find(rest)?.range?.first }.minOrNull()
            if (next != null && price.range.first > m.value.length + next) continue
            val amount = price.groupValues[1].replace(",", "").toLongOrNull() ?: continue
            if (amount < 5_000) continue
            val title = after.substring(0, price.range.first).trim().trimEnd('-', '|', ':', ',').trim()
            if (title.length < 6 || ACCESSORY_NEAR.containsMatchIn(title)) continue
            val c = ProductCards.Card(title.take(120), "₹" + app.maya.lite.PriceText.indian(amount.toString()), url)
            if (out.none { it.title == c.title && it.price == c.price }) out += c
            if (out.size >= 40) return out
        }
        return out
    }

    /** How far after a model's name its price may be on a store's page. */
    private const val WINDOW = 160

    private val SIZE = Regex("""(?i)\b(\d{2,4}|[124])\s?(GB|TB)\b""")

    /** The storage sizes ("256 GB", "1 TB") the pages list near [model]'s name (within a few hundred characters); smallest first. */
    @JvmStatic
    fun sizes(texts: List<String>, model: String): List<String> {
        val want = VariantMatch.phoneModel(model) ?: model.trim()
        if (want.isEmpty()) return emptyList()
        val out = sortedSetOf<Int>()
        for (t in texts) for (r in NAMES) for (m in r.findAll(t)) {
            if (!(VariantMatch.phoneModel(m.value) ?: "").equals(want, ignoreCase = true)) continue
            val near = t.substring(m.range.last + 1, minOf(t.length, m.range.last + 1 + 300))
            // (up to the next model's name: its sizes are its own)
            val stop = NAMES.mapNotNull { it.find(near)?.range?.first }.minOrNull() ?: near.length
            for (s in SIZE.findAll(near.substring(0, stop))) {
                val n = s.groupValues[1].toInt()
                val gb = if (s.groupValues[2].equals("TB", true)) n * 1024 else n
                if (gb >= 64) out += gb
            }
        }
        return out.map { if (it >= 1024 && it % 1024 == 0) "${it / 1024} TB" else "$it GB" }
    }

    /** A tier's place in a line, for options without a price: e, base, Air / Plus, Pro, Pro Max / Ultra. */
    @JvmStatic
    fun tierRank(model: String): Int {
        val m = model.lowercase()
        return when {
            Regex("\\d+e\\b").containsMatchIn(m) || Regex("\\b(fe|lite|a)\\b").containsMatchIn(m) -> 0
            Regex("pro\\s*max|ultra|pro\\s*xl|fold").containsMatchIn(m) -> 4
            Regex("\\bpro\\b").containsMatchIn(m) -> 3
            Regex("\\b(air|plus|edge)\\b|\\+").containsMatchIn(m) -> 2
            else -> 1
        }
    }
}
