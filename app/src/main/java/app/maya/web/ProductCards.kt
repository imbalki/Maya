package app.maya.web

import org.json.JSONObject

/**
 * AG-1, phone test 15 (the price task scrolled Amazon for 18 steps and its "links" were search descriptions): Maya
 * reads a store's search results itself instead of having the model scroll. [SCRIPT] runs in Maya's browser
 * ([app.maya.MayaWeb], web_products): it finds the product cards (each store's usual markup first, then any block
 * around a product link that shows a ₹ price), strips them to their words, classes and links (made absolute) and
 * returns them as small HTML pieces. [parse] reads those pieces here, in plain Kotlin: each card's title, its selling
 * price (never the struck-out M.R.P., an EMI or a discount) and its product link. Pure, so the reading is unit-tested
 * on saved HTML.
 */
object ProductCards {
    /** Cards read from one page at most. */
    const val MAX_CARDS = 16

    /**
     * One product as its card shows it: [price] as "₹2,49,900", [href] the page's own absolute link; [starting] the card
     * shows it as a starting price ("From ₹1,69,900", phone test 15).
     */
    data class Card(val title: String, val price: String, val href: String, val starting: Boolean = false)

    /** One page's cards. */
    data class Page(val url: String, val title: String, val cards: List<Card>)

    @JvmField
    val SCRIPT = """
(function(MAX){
var H=location.hostname,R=[],seen=[];
function txt(e){return (e.innerText||e.textContent||'');}
function money(e){return /\u20B9|Rs\.?\s?\d|INR\s?\d/.test(txt(e));}
var S={amazon:['[data-component-type="s-search-result"]','.s-result-item[data-asin]'],
flipkart:['div[data-id]'],
croma:['li.product-item','.product-item','.cp-product'],
reliance:['.product-card','[class*="product-card"]','[class*="productCard"]','li.grid'],
apple:['.rf-hcard','.rc-productselection-item','[class*="productselection-item"]','.rf-ccard','[class*="product-tile"]'],
google:['.sh-dgr__grid-result','.sh-dlr__list-result','[data-docid]']};
var key=/amazon\./.test(H)?'amazon':/flipkart/.test(H)?'flipkart':/croma/.test(H)?'croma':/reliancedigital/.test(H)?'reliance':/apple\.com/.test(H)?'apple':/google\./.test(H)?'google':'';
function add(el){if(!el||R.length>=MAX)return;
for(var i=0;i<seen.length;i++){if(seen[i]===el||seen[i].contains(el)||el.contains(seen[i]))return;}
if(!money(el))return;if(txt(el).length>3000)return;seen.push(el);R.push(el);}
var sl=S[key]||[];
for(var s=0;s<sl.length&&R.length<2;s++){var els=document.querySelectorAll(sl[s]);for(var i=0;i<els.length&&R.length<MAX;i++)add(els[i]);}
if(R.length<2){R=[];seen=[];
var as=document.querySelectorAll('a[href]');
for(var i=0;i<as.length&&R.length<MAX;i++){var a=as[i];if(!/^https?:/i.test(a.href))continue;
if(txt(a).replace(/\s+/g,' ').trim().length<8&&!a.querySelector('img[alt]'))continue;
for(var p=a,d=0;p&&p!==document.body&&d<8;p=p.parentElement,d++){if(money(p)){if(txt(p).length<1500)add(p);break;}}}}
function clean(el){
var marks=el.querySelectorAll('*');
for(var i=0;i<marks.length&&i<3000;i++){try{var st=getComputedStyle(marks[i]);if((st.textDecorationLine||st.textDecoration||'').indexOf('line-through')>=0)marks[i].setAttribute('data-maya-strike','1');}catch(e){}}
var c=el.cloneNode(true);
for(var i=0;i<marks.length;i++)marks[i].removeAttribute('data-maya-strike');
var rm=c.querySelectorAll('script,style,svg,noscript,iframe,template,canvas,video,source,button,input,select');
for(var i=0;i<rm.length;i++)rm[i].remove();
var all=[c].concat([].slice.call(c.querySelectorAll('*')));
for(var k=0;k<all.length;k++){var n=all[k];
for(var j=n.attributes.length-1;j>=0;j--){var at=n.attributes[j],nm=at.name;
if(nm==='href'){try{n.setAttribute('href',new URL(at.value,location.href).href);}catch(e){n.removeAttribute('href');}continue;}
if(!/^(class|aria-label|alt|title|data-asin|data-cy|data-testid|data-maya-strike)$/.test(nm))n.removeAttribute(nm);
else if(at.value.length>160)n.setAttribute(nm,at.value.slice(0,160));}}
var h=c.outerHTML.replace(/\s{2,}/g,' ');return h.length>8000?h.slice(0,8000):h;}
var out=[];for(var i=0;i<R.length;i++){try{out.push(clean(R[i]));}catch(e){}}
return JSON.stringify({url:location.href,title:document.title,cards:out});
})($MAX_CARDS)
""".trim()

    /** Links read from one page at most by [LINKS_SCRIPT]. */
    const val MAX_LINKS = 400

    /**
     * AG-1, phone test 23 (Amazon, Flipkart and Reliance Digital gave Maya's browser no product cards in two runs): the
     * page's own links as it shows them now (built by its scripts), each with its words (or its picture's alt text),
     * and the page's title and first words (a robot check says so there). Run by web_products with "links": true.
     */
    @JvmField
    val LINKS_SCRIPT = """
(function(MAX){
var out=[],as=document.querySelectorAll('a[href]');
for(var i=0;i<as.length&&out.length<MAX;i++){var a=as[i],h=a.href;if(!/^https?:/i.test(h))continue;
var w=(a.innerText||a.textContent||'').replace(/\s+/g,' ').trim();
if(w.length<6){var im=a.querySelector('img[alt]');w=(im?im.getAttribute('alt'):'')||a.getAttribute('aria-label')||a.getAttribute('title')||w;}
out.push([String(w).slice(0,200),h]);}
var b=document.body?(document.body.innerText||document.body.textContent||''):'';
return JSON.stringify({url:location.href,title:document.title||'',text:b.replace(/\s+/g,' ').slice(0,1500),links:out});
})($MAX_LINKS)
""".trim()

    /** One page's links to products' own pages (words, address), with its title and first words. */
    data class Links(val url: String, val title: String, val text: String, val links: List<Pair<String, String>>)

    /**
     * [LINKS_SCRIPT]'s answer: the links to a store's product pages only (PageCheck.productPage), each address once with
     * its longest words. Empty when it is none.
     */
    @JvmStatic
    fun links(json: String?): Links {
        val o = try {
            JSONObject(json?.trim().orEmpty())
        } catch (e: Exception) {
            return Links("", "", "", emptyList())
        }
        val best = LinkedHashMap<String, String>()
        val a = o.optJSONArray("links")
        for (i in 0 until (a?.length() ?: 0)) {
            val l = a!!.optJSONArray(i) ?: continue
            val h = l.optString(1).trim()
            if (!PageCheck.productPage(h)) continue
            val w = l.optString(0).replace(Regex("\\s+"), " ").trim()
            val key = h.substringBefore('#')
            val was = best[key]
            if (was == null || w.length > was.length) best[key] = w
        }
        return Links(o.optString("url"), o.optString("title"), o.optString("text"), best.entries.map { it.value to it.key })
    }

    /** web_products' answer (the script's JSON) as cards; an empty page when it is none. */
    @JvmStatic
    fun parse(json: String?): Page {
        val o = try {
            JSONObject(json?.trim().orEmpty())
        } catch (e: Exception) {
            return Page("", "", emptyList())
        }
        val url = o.optString("url")
        val a = o.optJSONArray("cards") ?: return Page(url, o.optString("title"), emptyList())
        val cards = mutableListOf<Card>()
        for (i in 0 until a.length()) {
            val c = card(a.optString(i), url) ?: continue
            if (cards.none { it.href == c.href && it.title == c.title }) cards += c
        }
        return Page(url, o.optString("title"), cards)
    }

    // ------------------------------------------------------------------ one card

    private val EXCLUDE_CLASS = Regex("""(?i)strike|a-text-price|\bmrp|old-?price|was-?price|list-?price|line-?through|original-?price|""" +
        """\bemi\b|emi-|discount|saving|coupon|cashback|exchange|bank-?offer|price-?off|off-?price|strikethrough|crossed""")
    private val PRICE_CLASS = Regex("""(?i)price|amount|selling|final|offer-?price|a-offscreen""")
    private val TITLE_CLASS = Regex("""(?i)title|name|heading|product-?link|a-text-normal|desc""")
    private val MONEY = Regex("""(?i)(?:₹|\bRs\.?|\bINR)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""")
    private val BEFORE_SKIP = Regex("""(?i)(emi(\s+(starts?|starting))?(\s+(from|at|of))?|m\.?r\.?p\.?:?|save|saving|off on|cashback|exchange|up ?to|bank|coupon|extra|was|list price)\W*$""")
    private val AFTER_SKIP = Regex("""(?i)^\s*(off\b|/\s?mo|per month|/\s?month|a month|cashback|discount|instant)""")
    private val BAD_LINK = Regex("""(?i)^javascript:|#$|/reviews?\b|product-reviews|customerreviews|/login|signin|sign-in|/wishlist|/compare|/cart|add-to-cart|/help\b""")

    /** One card's HTML piece read: null when it has no title, price or link. */
    @JvmStatic
    fun card(html: String, base: String = ""): Card? {
        val root = Html.parse(html)
        val price = price(root) ?: return null
        val title = title(root) ?: return null
        val href = link(root, base, title) ?: return null
        return Card(title, price, href, app.maya.lite.PriceText.startsFrom(price, root.text(skip = ::excluded)))
    }

    private fun excluded(n: Html.Node): Boolean {
        // (up to the card itself, whose own classes don't count: "product-item discount" is still a product)
        var p: Html.Node? = n
        while (p != null && p.parent != null && p.parent.tag != "#root") {
            if (p.tag in setOf("del", "s", "strike") || p.attr("data-maya-strike") == "1" || EXCLUDE_CLASS.containsMatchIn(p.attr("class"))) return true
            p = p.parent
        }
        return false
    }

    /** The selling price: in a price element first, else the first ₹ amount of the card's words (not M.R.P., EMI, a saving). */
    private fun price(root: Html.Node): String? {
        val priced = root.all().filter { PRICE_CLASS.containsMatchIn(it.attr("class")) || PRICE_CLASS.containsMatchIn(it.attr("data-testid")) }
            .filterNot { excluded(it) }
        for (n in priced) firstAmount(n.text(skip = ::excluded))?.let { return it }
        return firstAmount(root.text(skip = ::excluded))
    }

    private fun firstAmount(text: String): String? {
        for (m in MONEY.findAll(text)) {
            val before = text.substring(maxOf(0, m.range.first - 24), m.range.first)
            val after = text.substring(m.range.last + 1).take(14)
            if (BEFORE_SKIP.containsMatchIn(before) || AFTER_SKIP.containsMatchIn(after)) continue
            val whole = m.groupValues[1].substringBefore('.').replace(",", "").trimStart('0')
            if (whole.length < 3) continue // (a ₹99 add-on or a stray number: no product price)
            return "₹" + if (m.groupValues[1].substringBefore('.').contains(',')) m.groupValues[1].substringBefore('.').trimEnd(',') else indian(whole)
        }
        return null
    }

    /** The product's name: a heading or a title-like element, else the longest link words or a picture's alt text. */
    private fun title(root: Html.Node): String? {
        val cands = mutableListOf<String>()
        root.all().filter { it.tag in setOf("h1", "h2", "h3", "h4") }.forEach { cands += it.text() }
        root.all().filter { TITLE_CLASS.containsMatchIn(it.attr("class")) || it.attr("data-cy").contains("title") }.forEach { cands += it.text() }
        root.all().filter { it.tag == "a" }.forEach {
            cands += it.text()
            cands += it.attr("title")
            cands += it.attr("aria-label")
        }
        root.all().filter { it.tag == "img" }.forEach { cands += it.attr("alt") }
        val good = cands.map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.length in 10..300 && !MONEY.containsMatchIn(it) && !Regex("(?i)^(sponsored|add to|compare|view|see|shop now|buy now|more)").containsMatchIn(it) }
        // a name with words and a size or a model reads best; the longest such, cut to 200
        return good.maxByOrNull { (if (Regex("\\d").containsMatchIn(it)) 400 else 0) + minOf(it.length, 220) }?.let { cut(it, 200) }
    }

    /** The product's own link: a product page address where the card has one, else the link carrying its name. */
    private fun link(root: Html.Node, base: String, title: String): String? {
        val links = root.all().filter { it.tag == "a" }.mapNotNull { a ->
            val h = absolute(a.attr("href"), base) ?: return@mapNotNull null
            if (BAD_LINK.containsMatchIn(h)) null else a to h
        }
        if (links.isEmpty()) return null
        fun score(p: Pair<Html.Node, String>): Int {
            val h = p.second
            var s = 0
            if (Regex("(?i)/dp/[A-Z0-9]{10}|/gp/product/|/p/itm|/p/\\d{5,}|/product/|/shop/buy-|/shopping/product/|/p/[a-z0-9]{6,}").containsMatchIn(h)) s += 50
            if (Regex("(?i)/sspa/click|/aclk|/url\\?").containsMatchIn(h)) s -= 20 // (an ad's redirect: kept only when nothing else)
            if (PageCheck.unstable(h)) s -= 30 // (AG-1, phone test 19b: Flipkart's short /tyy/… link opened an error page)
            val words = p.first.text() + " " + p.first.attr("title") + " " + p.first.attr("aria-label")
            if (words.isNotBlank() && title.startsWith(words.trim().take(20))) s += 10
            return s
        }
        return links.maxByOrNull { score(it) }?.second
    }

    /** An http(s) address made absolute against the page's own; null for anything else. */
    @JvmStatic
    fun absolute(href: String, base: String): String? {
        val h = href.trim()
        if (h.isEmpty()) return null
        if (Regex("(?i)^https?://").containsMatchIn(h)) return h.takeIf { WebScripts.webPage(it) }
        if (Regex("(?i)^[a-z][a-z0-9+.-]*:").containsMatchIn(h)) return null // (javascript:, intent:, tel:…)
        val b = Regex("(?i)^(https?://[^/?#]+)([^?#]*)").find(base) ?: return null
        val out = when {
            h.startsWith("//") -> b.groupValues[1].substringBefore("//") + h
            h.startsWith("/") -> b.groupValues[1] + h
            else -> b.groupValues[1] + b.groupValues[2].substringBeforeLast('/', "") + "/" + h
        }
        return out.takeIf { WebScripts.webPage(it) }
    }

    private fun indian(d: String): String {
        if (d.length <= 3) return d
        val rest = d.dropLast(3)
        return rest.reversed().chunked(2).joinToString(",").reversed() + "," + d.takeLast(3)
    }

    private fun cut(s: String, max: Int): String = if (s.length <= max) s else s.take(max - 1).trimEnd() + "…"
}

/**
 * A small HTML reader for Maya's own card pieces ([ProductCards]): tags, attributes, words and entities into a tree.
 * Forgiving (unclosed tags close with their parent), and only as much as reading a product card needs. Pure.
 */
object Html {
    class Node(val tag: String, val attrs: Map<String, String>, val parent: Node?) {
        val children = mutableListOf<Any>() // Node or String

        fun attr(name: String): String = attrs[name].orEmpty()

        /** This node and every node under it, in page order. */
        fun all(): List<Node> {
            val out = mutableListOf<Node>()
            fun walk(n: Node) {
                out += n
                n.children.forEach { if (it is Node) walk(it) }
            }
            walk(this)
            return out
        }

        /** The words under this node (blocks apart, inline pieces joined), leaving out nodes [skip] says. */
        fun text(skip: (Node) -> Boolean = { false }): String {
            val b = StringBuilder()
            fun walk(n: Node) {
                if (skip(n)) return
                val block = n.tag in BLOCK
                if (block) b.append(' ')
                for (c in n.children) if (c is Node) walk(c) else b.append(c as String)
                if (block) b.append(' ')
            }
            walk(this)
            return b.toString().replace(Regex("\\s+"), " ").trim()
        }
    }

    private val VOID = setOf("img", "br", "hr", "input", "meta", "link", "source", "wbr", "area", "col", "embed", "param", "track")
    private val BLOCK = setOf("div", "p", "li", "ul", "ol", "section", "article", "header", "footer", "h1", "h2", "h3", "h4", "h5", "h6",
        "tr", "td", "th", "table", "br", "dd", "dt", "figure", "figcaption", "form", "nav", "main", "aside")
    private val TAG = Regex("""<(/?)([a-zA-Z][a-zA-Z0-9-]*)((?:\s+[^\s=/>]+(?:\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+))?)*)\s*(/?)>""")
    private val ATTR = Regex("""([^\s=/>]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+)))?""")

    @JvmStatic
    fun parse(html: String): Node {
        val root = Node("#root", emptyMap(), null)
        val stack = ArrayDeque<Node>().apply { addLast(root) }
        val src = html.replace(Regex("(?s)<!--.*?-->"), "").replace(Regex("(?is)<!doctype[^>]*>"), "")
            .replace(Regex("(?is)<(script|style)\\b.*?</\\1>"), "")
        var i = 0
        for (m in TAG.findAll(src)) {
            if (m.range.first > i) stack.last().children += decode(src.substring(i, m.range.first))
            i = m.range.last + 1
            val tag = m.groupValues[2].lowercase()
            if (m.groupValues[1] == "/") {
                // close up to the matching open tag; a stray close is ignored
                if (stack.any { it.tag == tag }) while (stack.size > 1) if (stack.removeLast().tag == tag) break
                continue
            }
            val attrs = LinkedHashMap<String, String>()
            for (a in ATTR.findAll(m.groupValues[3])) {
                val v = a.groupValues[2].ifEmpty { a.groupValues[3] }.ifEmpty { a.groupValues[4] }
                attrs[a.groupValues[1].lowercase()] = decode(v)
            }
            val n = Node(tag, attrs, stack.last())
            stack.last().children += n
            if (tag !in VOID && m.groupValues[4] != "/") stack.addLast(n)
        }
        if (i < src.length) stack.last().children += decode(src.substring(i))
        return root
    }

    private val ENTITY = Regex("""&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);""")
    private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "rsquo" to "’", "lsquo" to "‘", "ndash" to "–", "mdash" to "—", "hellip" to "…", "times" to "×", "rupee" to "₹",
        "ldquo" to "“", "rdquo" to "”", "reg" to "®", "trade" to "™", "copy" to "©", "bull" to "•", "middot" to "·", "deg" to "°",
        "zwj" to "", "zwnj" to "", "lrm" to "", "rlm" to "", "shy" to "")

    @JvmStatic
    fun decode(s: String): String = ENTITY.replace(s) { m ->
        val e = m.groupValues[1]
        when {
            e.startsWith("#x") || e.startsWith("#X") -> e.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
            e.startsWith("#") -> e.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
            else -> NAMED[e.lowercase()] ?: m.value
        }
    }
}
