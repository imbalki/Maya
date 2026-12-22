package app.maya.web

import app.maya.lite.LinkTidy
import app.maya.lite.SiteHost
import org.json.JSONObject

/**
 * AG-1, phone test 19b (Flipkart's row linked a short link, flipkart.com/tyy/4io/~cs-…/pr, that opened a "Something
 * went wrong! E002" page, and that page was the store's picture): a store's product page is checked before its row
 * and picture count. [SCRIPT] reads the page's own address, its canonical link (link rel=canonical, og:url), its
 * title and the start of its words; [loaded] says whether the product page really showed (a title and a price, and
 * no error words such as "Something went wrong", "E002", "404", "Access denied"); [canonical] picks the product's
 * lasting address for the table (Flipkart's /p/itm… page, Amazon's /dp/…), never a short or search link. Pure.
 */
object PageCheck {
    /** Words read from the page at most. */
    const val MAX_TEXT = 4_000

    /** Words read from the page at most when more are asked for (AG-1, phone test 20: Apple's buy page). */
    const val MAX_TEXT_LONG = 30_000

    /** [SCRIPT] reading up to [max] of the page's words (at most [MAX_TEXT_LONG]). */
    @JvmStatic
    fun script(max: Int): String = SCRIPT.replace("})($MAX_TEXT)", "})(" + max.coerceIn(200, MAX_TEXT_LONG) + ")")

    /** Answers {"url","canonical","og","title","h1","text"}. */
    @JvmField
    val SCRIPT = """
(function(MAX){
function q(s,a){var e=document.querySelector(s);return e?(e.getAttribute(a)||''):'';}
var h=document.querySelector('#productTitle,h1');
var b=document.body?(document.body.innerText||document.body.textContent||''):'';
return JSON.stringify({url:location.href,canonical:q('link[rel="canonical"]','href'),og:q('meta[property="og:url"]','content'),
title:document.title||'',h1:h?(h.innerText||h.textContent||'').replace(/\s+/g,' ').trim():'',text:b.replace(/\s+/g,' ').slice(0,MAX)});
})($MAX_TEXT)
""".trim()

    /** What [SCRIPT] read. */
    data class Check(val url: String, val canonical: String, val og: String, val title: String, val h1: String, val text: String)

    /** [SCRIPT]'s answer read; null when it is none (an error, a page that didn't answer, a test's fake). */
    @JvmStatic
    fun parse(json: String?): Check? {
        val o = try {
            JSONObject(json?.trim().orEmpty())
        } catch (e: Exception) {
            return null
        }
        if (!o.has("url") && !o.has("text")) return null
        return Check(o.optString("url"), o.optString("canonical"), o.optString("og"), o.optString("title"), o.optString("h1"), o.optString("text"))
    }

    private val ERROR = Regex(
        """(?i)something went wrong|\bE00\d\b|\berror\s*(code)?\s*:?\s*404\b|\b404\b\s*[-:|]?\s*(error|not found|page)|""" +
            """\bpage (you('re| are) looking for )?(was |is )?not found\b|\baccess denied\b|you don't have permission to access|""" +
            """\bthis page (isn't|is not|is no longer) available\b|we couldn't find (this|that|the) page|\brequest (was )?blocked\b|""" +
            """\bare you a (human|robot)\b|\bunusual traffic\b|\bservice unavailable\b|\b50[23] (bad gateway|service)""",
    )

    // (AG-1, phone test 21: "From ₹92,000", "₹ 92,000.00" with a no-break space, "Rs. 92,000" all count)
    private val MONEY = Regex("""(?i)(₹|\bRs\.?|\bINR)[\s\u00a0]{0,2}[0-9][0-9,]{2,}""")

    /** The error a page shows ("Something went wrong", "E002"…), or null when it shows none. */
    @JvmStatic
    fun error(title: String, text: String): String? {
        ERROR.find(title)?.let { return it.value.trim() }
        // (an error page says it near its top; a product page may mention "404" far down in a review)
        ERROR.find(text.take(1_200))?.let { return it.value.trim() }
        return null
    }

    /** AG-1, phone test 21: did the check find the page fine but no price in the words it read (read more of it)? */
    @JvmStatic
    fun noPrice(c: Check): Boolean = why(c) == NO_PRICE

    private const val NO_PRICE = "it showed no price"

    /** Did the product page really show: a title, a price, and no error words? */
    @JvmStatic
    fun loaded(c: Check): Boolean = why(c) == null

    /** Why the page doesn't count as the product's page ("Something went wrong", "no price on it"…), or null when it does. */
    @JvmStatic
    fun why(c: Check): String? {
        error(c.title + " " + c.h1, c.text)?.let { return "it showed \"$it\"" }
        if (c.title.isBlank() && c.h1.isBlank()) return "it showed no product name"
        if (!MONEY.containsMatchIn(c.text) && !MONEY.containsMatchIn(c.h1)) return NO_PRICE
        return null
    }

    private val PRODUCT = mapOf(
        "flipkart.com" to Regex("""(?i)/p/itm[a-z0-9]+"""),
        "amazon.in" to Regex("""/(dp|gp/product)/[A-Z0-9]{10}"""),
        "croma.com" to Regex("""(?i)/p/\d{5,}"""),
        "reliancedigital.in" to Regex("""(?i)/(product/|[a-z0-9-]+/p/\d+|.+-\d{6,}$)"""),
    )

    /** AG-1, phone test 21: is this address a store's product page (Flipkart's /p/itm…, Amazon's /dp/…, Croma's /p/…)? */
    @JvmStatic
    fun productPage(url: String?): Boolean {
        val host = SiteHost.of(url) ?: return false
        val form = PRODUCT.entries.firstOrNull { host.endsWith(it.key) }?.value ?: return false
        return form.containsMatchIn(url!!.substringAfter(host).substringBefore('?')) && !LinkTidy.isSearch(url)
    }

    /** Is this a store's short or tracking link that may not open the product (Flipkart's /tyy/…, /dl/…, a /pr link)? */
    @JvmStatic
    fun unstable(url: String?): Boolean {
        val host = SiteHost.of(url) ?: return false
        val path = url!!.substringAfter(host).substringBefore('?')
        if (host.endsWith("flipkart.com")) return !Regex("""(?i)/p/itm""").containsMatchIn(path)
        if (host == "dl.flipkart.com" || host == "fkrt.it" || host == "amzn.in" || host == "amzn.to") return true
        return false
    }

    /**
     * The product's address for the table: the page's canonical link, else its og:url, else the address it opened at,
     * cleaned ([LinkTidy]); only one on the same store's site, not a search page, and (where the store has one) of its
     * product-page form. [fallback] (the listing's own link) when none fits.
     */
    @JvmStatic
    fun canonical(c: Check?, fallback: String): String {
        if (c == null) return LinkTidy.clean(fallback).ifEmpty { fallback }
        val site = SiteHost.of(c.url) ?: SiteHost.of(fallback)
        val cands = listOf(c.canonical, c.og, c.url).map { abs(it.trim(), c.url) }.filter { it.isNotEmpty() }
        fun ok(u: String): Boolean {
            val h = SiteHost.of(u) ?: return false
            if (site != null && !(h == site || h.endsWith(".$site") || site.endsWith(".$h"))) return false
            if (LinkTidy.isSearch(u)) return false
            return !unstable(u)
        }
        val form = PRODUCT.entries.firstOrNull { site != null && site.endsWith(it.key) }?.value
        val best = cands.firstOrNull { ok(it) && (form == null || form.containsMatchIn(it)) } ?: cands.firstOrNull { ok(it) }
        return LinkTidy.clean(best ?: fallback).ifEmpty { fallback }
    }

    private fun abs(href: String, base: String): String = when {
        href.isEmpty() -> ""
        Regex("(?i)^https?://").containsMatchIn(href) -> href
        href.startsWith("//") -> "https:$href"
        href.startsWith("/") -> Regex("(?i)^https?://[^/?#]+").find(base)?.value?.plus(href).orEmpty()
        else -> ""
    }
}
