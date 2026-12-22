package app.maya.web

import org.json.JSONArray
import org.json.JSONObject

/**
 * AG-1, phone test 17 (the owner: the price research has to say which spec each store's price is for, with a short
 * bio of the product and its important specs): what a store's product page says of the product, read in Maya's
 * browser ([app.maya.MayaWeb], web_page_info). [SCRIPT] gathers the parts of the page that describe the product (its
 * title, description, the store's structured data, the price block, spec tables, spec lists and feature bullets) as
 * small HTML; [fromHtml] reads them here, in plain Kotlin: the product's name, its selling price, 2 or 3 lines on what
 * it is, and the key specs (chip with CPU / GPU cores, RAM, SSD, display, battery life, weight, colour). A spec the
 * page doesn't give stays empty ("not listed" in the report): never from a model's memory. Pure, unit-tested on saved
 * HTML.
 */
object ProductInfo {
    /** What the page holds of one product. [price] as "₹2,89,900" (null when none was found). */
    data class Info(val url: String, val title: String, val price: String?, val about: String, val specs: Specs) {
        val empty: Boolean get() = title.isBlank() && price == null && about.isBlank() && specs.empty
    }

    /** The key specs as the page writes them (each null when the page doesn't give it). */
    data class Specs(
        val chip: String? = null,
        val cpu: String? = null,
        val gpu: String? = null,
        val ram: String? = null,
        val ssd: String? = null,
        val display: String? = null,
        val battery: String? = null,
        val weight: String? = null,
        val colour: String? = null,
    ) {
        val empty: Boolean get() = listOf(chip, cpu, gpu, ram, ssd, display, battery, weight, colour).all { it == null }

        /** [other]'s specs where this has none. */
        fun orElse(other: Specs?): Specs = if (other == null) this else Specs(
            chip ?: other.chip, cpu ?: other.cpu, gpu ?: other.gpu, ram ?: other.ram, ssd ?: other.ssd,
            display ?: other.display, battery ?: other.battery, weight ?: other.weight, colour ?: other.colour,
        )

        /** The chip with its cores: "Apple M5 Pro (15-core CPU, 16-core GPU)". Null when none of the three is given. */
        val chipLine: String?
            get() {
                val cores = listOfNotNull(cpu?.let { "$it CPU" }, gpu?.let { "$it GPU" }).joinToString(", ")
                return when {
                    chip != null && cores.isNotEmpty() -> "$chip ($cores)"
                    chip != null -> chip
                    cores.isNotEmpty() -> cores
                    else -> null
                }
            }

        /** The report's spec lines, label and value ("not listed" where the page gave none); colour only when given. */
        fun lines(): List<Pair<String, String>> {
            val out = mutableListOf(
                "Chip" to (chipLine ?: NOT_LISTED),
                "RAM" to (ram ?: NOT_LISTED),
                "SSD" to (ssd ?: NOT_LISTED),
                "Display" to (display ?: NOT_LISTED),
                "Battery" to (battery ?: NOT_LISTED),
                "Weight" to (weight ?: NOT_LISTED),
            )
            colour?.let { out += "Colour" to it }
            return out
        }
    }

    const val NOT_LISTED = "not listed"

    /** HTML gathered from one page at most. */
    const val MAX_HTML = 60_000

    /**
     * Runs in Maya's browser on a product page: the page's title, its description and price metadata, its structured
     * data (JSON-LD), its heading, the price block (struck-out prices marked) and the parts that list specs or
     * features (tables, definition lists, lists, sections called spec / feature / detail / overview), stripped to
     * their words and classes. Answers {"url":…, "html":…}.
     */
    @JvmField
    val SCRIPT = """
(function(MAX){
var out=[],len=0;
function esc(s){return String(s||'').replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;');}
function txt(e){return (e.innerText||e.textContent||'');}
function add(s){if(len+s.length>MAX)return false;out.push(s);len+=s.length;return true;}
add('<title>'+esc(document.title)+'</title>');
var ms=document.querySelectorAll('meta[name="description"],meta[property="og:description"],meta[property="og:title"],meta[property="product:price:amount"],meta[property="og:price:amount"],meta[itemprop="price"]');
for(var i=0;i<ms.length;i++){var m=ms[i],k=m.getAttribute('name')||m.getAttribute('property')||m.getAttribute('itemprop');add('<meta name="'+esc(k)+'" content="'+esc(m.getAttribute('content'))+'">');}
var ld=document.querySelectorAll('script[type="application/ld+json"]');
for(var i=0;i<ld.length&&i<8;i++){var t=(ld[i].textContent||'');if(/Product|Offer|price/i.test(t))add('<script type="application/ld+json">'+t.slice(0,15000).replace(/<\/script/gi,'<\\/script')+'</script>');}
var h=document.querySelector('#productTitle,h1');if(h)add('<h1>'+esc(txt(h).replace(/\s+/g,' ').trim())+'</h1>');
function clean(el){
var marks=el.querySelectorAll('*');
for(var i=0;i<marks.length&&i<4000;i++){try{var st=getComputedStyle(marks[i]);if((st.textDecorationLine||st.textDecoration||'').indexOf('line-through')>=0)marks[i].setAttribute('data-maya-strike','1');}catch(e){}}
var c=el.cloneNode(true);
for(var i=0;i<marks.length;i++)marks[i].removeAttribute('data-maya-strike');
var rm=c.querySelectorAll('script,style,svg,noscript,iframe,template,canvas,video,source,button,input,select,img,picture,form');
for(var i=0;i<rm.length;i++)rm[i].remove();
var all=[c].concat([].slice.call(c.querySelectorAll('*')));
for(var k=0;k<all.length;k++){var n=all[k];
for(var j=n.attributes.length-1;j>=0;j--){var nm=n.attributes[j].name;
if(!/^(class|id|data-maya-strike)$/.test(nm))n.removeAttribute(nm);else if(n.attributes[j].value.length>80)n.setAttribute(nm,n.attributes[j].value.slice(0,80));}}
return c.outerHTML.replace(/\s{2,}/g,' ');}
var seen=[];
function take(el,wrap,max){if(!el)return;for(var i=0;i<seen.length;i++){if(seen[i]===el||seen[i].contains(el))return;}
var t=txt(el);if(t.replace(/\s+/g,'').length<6||t.length>max)return;seen.push(el);
try{add('<div data-maya="'+wrap+'">'+clean(el)+'</div>');}catch(e){}}
var pr=document.querySelectorAll('#corePrice_feature_div,#corePriceDisplay_desktop_feature_div,#apex_desktop,.priceToPay,[class*="price" i],[id*="price" i]');
var np=0;for(var i=0;i<pr.length&&np<4;i++){if(/\u20B9|Rs\.?\s?\d|INR/.test(txt(pr[i]))&&txt(pr[i]).length<600){take(pr[i],'price',600);np++;}}
var sp=document.querySelectorAll('#feature-bullets,#productOverview_feature_div,#productDetails_techSpec_section_1,#productDetails_detailBullets_sections1,#detailBullets_feature_div,#tech-specs,[class*="spec" i],[id*="spec" i],[class*="feature" i],[class*="highlight" i],[class*="overview" i],[class*="detail" i],table,dl');
for(var i=0;i<sp.length&&len<MAX;i++)take(sp[i],'spec',20000);
return JSON.stringify({url:location.href,html:out.join('\n')});
})($MAX_HTML)
""".trim()

    /** web_page_info's answer ({"url", "html"}) read; null when it is none (an error, or a page with nothing). */
    @JvmStatic
    fun parse(json: String?): Info? {
        val o = try {
            JSONObject(json?.trim().orEmpty())
        } catch (e: Exception) {
            return null
        }
        val html = o.optString("html")
        if (html.isBlank()) return null
        return fromHtml(html, o.optString("url")).takeIf { !it.empty }
    }

    // ------------------------------------------------------------------ reading the HTML

    private val LD = Regex("""(?is)<script[^>]*application/ld\+json[^>]*>(.*?)</script>""")
    private val MONEY = Regex("""(?i)(?:₹|\bRs\.?|\bINR)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""")
    private val BEFORE_SKIP = Regex("""(?i)(emi(\s+(starts?|starting))?(\s+(from|at|of))?|m\.?r\.?p\.?:?|save|saving|off on|cashback|exchange|up ?to|bank|coupon|extra|was|list price)\W*$""")
    private val AFTER_SKIP = Regex("""(?i)^\s*(off\b|/\s?mo|per month|/\s?month|a month|cashback|discount|instant)""")
    private val JUNK_ABOUT = Regex("""(?i)amazon\.in|flipkart|croma\.com|reliance ?digital|\bbuy\b.{0,40}\bonline\b|best price|lowest price|free (shipping|delivery)|cash on delivery|shop online|""" +
        """\bat best\b|great deals|offers? on|easy returns|emi options""")

    /**
     * AG-1, phone test 16 (the bio came out as raw HTML, "<p><strong>…"): a store's text as plain words. Entities are
     * read (twice, for text escaped twice: "&amp;lt;p&amp;gt;"), tags and their scripts and styles taken out, spaces
     * made single. Used for the product's name, what it is and every spec value.
     */
    @JvmStatic
    fun plain(s: String?): String {
        var t = s.orEmpty()
        if (t.isEmpty()) return ""
        repeat(2) { t = Html.decode(t) }
        t = t.replace(Regex("(?is)<(script|style)\\b.*?</\\1\\s*>"), " ")
            .replace(Regex("(?is)<!--.*?-->"), " ")
            .replace(Regex("</?[a-zA-Z][a-zA-Z0-9-]*(\\s[^<>]*)?/?>"), " ")
        t = Html.decode(t)
        return t.replace('\u00A0', ' ').replace(Regex("[\\u200B-\\u200F\\uFEFF]"), "").replace(Regex("\\s+"), " ").trim()
    }

    /** A page's gathered HTML (or a whole page's, in tests) read into what Maya reports. */
    @JvmStatic
    fun fromHtml(html: String, url: String = ""): Info {
        val lds = LD.findAll(html).mapNotNull { product(it.groupValues[1]) }.toList()
        val root = Html.parse(html)
        val meta = HashMap<String, String>()
        root.all().filter { it.tag == "meta" }.forEach { m ->
            val k = (m.attr("name").ifEmpty { m.attr("property") }.ifEmpty { m.attr("itemprop") }).lowercase()
            if (k.isNotEmpty() && m.attr("content").isNotBlank() && k !in meta) meta[k] = m.attr("content").trim()
        }
        val ld = lds.firstOrNull()
        val title = listOf(
            plain(ld?.optString("name")),
            root.all().firstOrNull { it.tag == "h1" }?.text().orEmpty(),
            meta["og:title"].orEmpty(),
            root.all().firstOrNull { it.tag == "title" }?.text().orEmpty(),
        ).map { tidyTitle(it) }.firstOrNull { it.length >= 4 }.orEmpty()

        val price = ldPrice(lds) ?: metaPrice(meta) ?: blockPrice(root)

        val specNodes = root.all().filter { it.attr("data-maya") == "spec" }.ifEmpty { listOf(root) }
        val pairs = specNodes.flatMap { pairs(it) }
        val bullets = specNodes.flatMap { bullets(it) }.distinct()
        val allText = listOf(title, plain(ld?.optString("description")), plain(meta["description"]),
            plain(meta["og:description"])).joinToString(" \n ") + " \n " + bullets.joinToString(" \n ") + " \n " +
            pairs.joinToString(" \n ") { it.first + ": " + it.second }
        val specs = specs(pairs, allText).orElse(Specs(colour = ld?.optString("color")?.takeIf { it.isNotBlank() }?.let { one(it) }))
        val about = about(listOf(ld?.optString("description").orEmpty(), meta["description"].orEmpty(),
            meta["og:description"].orEmpty()), bullets)
        return Info(url, cut(title, 200), price, about, specs)
    }

    /** The structured data's Product object (in a list, a graph, or as it is), or null. */
    private fun product(text: String): JSONObject? {
        val t = text.trim()
        val any: Any = try {
            if (t.startsWith("[")) JSONArray(t) else JSONObject(t)
        } catch (e: Exception) {
            return null
        }
        fun find(x: Any?, depth: Int): JSONObject? {
            if (depth > 4 || x == null) return null
            if (x is JSONArray) {
                for (i in 0 until x.length()) find(x.opt(i), depth + 1)?.let { return it }
                return null
            }
            if (x !is JSONObject) return null
            val type = x.opt("@type")
            val isProduct = when (type) {
                is String -> type.equals("Product", true) || type.equals("ProductGroup", true)
                is JSONArray -> (0 until type.length()).any { type.optString(it).equals("Product", true) }
                else -> false
            }
            if (isProduct) return x
            find(x.opt("@graph"), depth + 1)?.let { return it }
            find(x.opt("mainEntity"), depth + 1)?.let { return it }
            return null
        }
        return find(any, 0)
    }

    private fun ldPrice(lds: List<JSONObject>): String? {
        for (p in lds) {
            val offers = p.opt("offers") ?: continue
            val list = if (offers is JSONArray) (0 until offers.length()).mapNotNull { offers.optJSONObject(it) } else listOfNotNull(offers as? JSONObject)
            for (o in list) {
                val cur = o.optString("priceCurrency").ifEmpty { "INR" }
                if (!cur.equals("INR", true)) continue
                val v = o.optString("price").ifEmpty { o.optString("lowPrice") }
                rupees(v)?.let { return it }
            }
        }
        return null
    }

    private fun metaPrice(meta: Map<String, String>): String? =
        listOf("product:price:amount", "og:price:amount", "price").firstNotNullOfOrNull { k -> meta[k]?.let { rupees(it) } }

    /** "289900.00" → "₹2,89,900"; null when it isn't a price (under ₹100). */
    @JvmStatic
    fun rupees(v: String?): String? {
        val s = v?.trim()?.replace(",", "").orEmpty()
        val whole = Regex("""^[0-9]+""").find(s)?.value?.trimStart('0') ?: return null
        if (whole.length < 3) return null
        return "₹" + app.maya.lite.PriceText.indian(whole)
    }

    private fun struck(n: Html.Node): Boolean {
        var p: Html.Node? = n
        while (p != null) {
            if (p.tag in setOf("del", "s", "strike") || p.attr("data-maya-strike") == "1" ||
                Regex("(?i)a-text-price|strike|\\bmrp|old-?price|was-?price|list-?price|basisPrice").containsMatchIn(p.attr("class") + " " + p.attr("id"))) return true
            p = p.parent
        }
        return false
    }

    private fun blockPrice(root: Html.Node): String? {
        for (b in root.all().filter { it.attr("data-maya") == "price" }) {
            val text = b.text(skip = ::struck)
            for (m in MONEY.findAll(text)) {
                val before = text.substring(maxOf(0, m.range.first - 24), m.range.first)
                val after = text.substring(m.range.last + 1).take(14)
                if (BEFORE_SKIP.containsMatchIn(before) || AFTER_SKIP.containsMatchIn(after)) continue
                rupees(m.groupValues[1])?.let { return it }
            }
        }
        return null
    }

    /** The page's title without the store's own words ("… : Amazon.in: Computers", "Buy … online"). */
    @JvmStatic
    fun tidyTitle(t: String): String {
        var s = plain(t)
        s = s.replace(Regex("""(?i)\s*[:|]\s*(amazon\.in|flipkart(\.com)?|croma|reliance digital|apple \(in\)|apple)\b.*$"""), "")
        s = s.replace(Regex("""(?i)^buy\s+"""), "").replace(Regex("""(?i)\s+(online\s+)?(at\s+(the\s+)?best\s+price.*|price in india.*)$"""), "")
        return s.trim().trimEnd('-', '|', ':').trim()
    }

    // ------------------------------------------------------------------ specs

    /** Label and value pairs: table rows (th / td), definition lists (dt / dd), and list items "Label: value". */
    @JvmStatic
    fun pairs(root: Html.Node): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for (n in root.all()) {
            when (n.tag) {
                "tr" -> {
                    val cells = n.children.filterIsInstance<Html.Node>().filter { it.tag == "td" || it.tag == "th" }
                    if (cells.size >= 2) out += cells[0].text() to cells.drop(1).joinToString(" ") { it.text() }
                }
                "dl" -> {
                    var key: String? = null
                    for (c in n.children.filterIsInstance<Html.Node>()) {
                        if (c.tag == "dt") key = c.text()
                        else if (c.tag == "dd" && key != null) {
                            out += key to c.text()
                            key = null
                        }
                    }
                }
                "li" -> {
                    if (n.all().any { it !== n && it.tag in setOf("li", "tr", "dl") }) continue
                    val t = n.text()
                    val m = Regex("""^([^:]{2,40}?)[\s\u200E\u200F]*:[\s\u200E\u200F]*(.{1,200})$""").find(t)
                    if (m != null) out += m.groupValues[1] to m.groupValues[2]
                }
            }
        }
        return out.map { (k, v) -> k.replace(Regex("[\\u200E\\u200F]"), "").trim() to v.replace(Regex("[\\u200E\\u200F]"), "").trim() }
            .filter { it.first.isNotEmpty() && it.second.isNotEmpty() && it.first.length <= 60 }
    }

    /** Feature bullets (list items of a sentence or so). */
    @JvmStatic
    fun bullets(root: Html.Node): List<String> = root.all().filter { it.tag == "li" }
        .filter { li -> li.all().none { it !== li && it.tag == "li" } }
        .map { it.text() }.filter { it.length in 25..500 }

    private val K_CHIP = Regex("""(?i)\b(processor name|chip|chipset|processor|cpu model|processor model|processor type)\b""")
    private val K_CORES = Regex("""(?i)\b(number of cores|cpu cores|processor cores|cores)\b""")
    private val K_GPU = Regex("""(?i)\b(graphics|gpu)\b""")
    private val K_RAM = Regex("""(?i)\b(ram|memory|unified memory|system memory)\b""")
    private val K_RAM_NOT = Regex("""(?i)storage|expandable|speed|type|slot|card|frequency|technology|maximum""")
    private val K_SSD = Regex("""(?i)\b(ssd|storage|hard disk|hard drive|capacity|flash|disk)\b""")
    private val K_SSD_NOT = Regex("""(?i)expandable|ram|memory card|type|interface|rpm|cache""")
    private val K_SIZE = Regex("""(?i)\b(screen size|display size|display|screen)\b""")
    private val K_DTYPE = Regex("""(?i)\b(display type|screen type|display technology|panel type|resolution|screen resolution)\b""")
    private val K_BATTERY = Regex("""(?i)\bbattery\b""")
    private val K_WEIGHT = Regex("""(?i)\b(item weight|weight|product weight)\b""")
    private val K_COLOUR = Regex("""(?i)\bcolou?r\b""")

    private val SIZE = Regex("""(?i)(\d{1,4}(?:\.\d)?)\s?(GB|TB)\b""")
    private val CHIP_TEXT = Regex("""(?i)\b(Apple\s+)?M([1-9])(\s+(Pro|Max|Ultra))?\b(\s+chip)?""")
    private val CPU_TEXT = Regex("""(?i)\b(\d{1,2})[\s-]?core\s+CPU\b""")
    private val GPU_TEXT = Regex("""(?i)\b(\d{1,2})[\s-]?core\s+GPU\b""")
    private val RAM_TEXT = Regex("""(?i)\b(\d{1,3})\s?GB\s+(of\s+)?(unified\s+memory|RAM|LPDDR\w*)""")
    private val SSD_TEXT = Regex("""(?i)\b(\d{1,2}\s?TB|\d{3,4}\s?GB)\s+(SSD|storage|PCIe)""")
    private val DISPLAY_TEXT = Regex("""(?i)\b(\d{2}(?:\.\d)?)[\s-]?(?:inch|in\b|″|"|-inch)(?:es)?\s*((?:[A-Z][\w-]*\s+){0,4}?)(display|screen)\b""")
    private val BATTERY_TEXT = Regex("""(?i)\bup\s+to\s+(\d{1,2})\s+hours?\b""")
    private val WEIGHT_TEXT = Regex("""(?i)\b(\d(?:\.\d{1,2})?)\s?(kg|kilograms?)\b""")
    private val COLOURS = Regex("""(?i)\b(space black|space gr[ae]y|silver|midnight|starlight|sky blue|gold|rose gold|black|white|blue|grey|gray)\b""")

    /** The key specs, from the label / value pairs first, else from the page's own sentences. */
    @JvmStatic
    fun specs(pairs: List<Pair<String, String>>, text: String): Specs {
        fun pick(key: Regex, not: Regex? = null, value: (String) -> String?): String? {
            for ((k, v) in pairs) {
                if (!key.containsMatchIn(k) || (not != null && not.containsMatchIn(k))) continue
                value(v)?.let { return it }
            }
            return null
        }
        val chip = pick(K_CHIP) { v -> CHIP_TEXT.find(v)?.let { chipName(it) } } ?: CHIP_TEXT.findAll(text).map { chipName(it) }
            .firstOrNull()
        val cpu = CPU_TEXT.find(pairs.joinToString(" ") { it.second } + " " + text)?.let { "${it.groupValues[1]}-core" }
            ?: pick(K_CORES) { v -> Regex("""^\s*(\d{1,2})\b""").find(v)?.let { "${it.groupValues[1]}-core" } }
        val gpu = GPU_TEXT.find(pairs.joinToString(" ") { it.second } + " " + text)?.let { "${it.groupValues[1]}-core" }
            ?: pick(K_GPU) { v -> Regex("""(?i)\b(\d{1,2})[\s-]?core""").find(v)?.let { "${it.groupValues[1]}-core" } }
        val ram = pick(K_RAM, K_RAM_NOT) { v -> SIZE.find(v)?.takeIf { it.groupValues[2].equals("GB", true) }?.let { size(it) } }
            ?: RAM_TEXT.find(text)?.let { it.groupValues[1] + "GB" }
        val ssd = pick(K_SSD, K_SSD_NOT) { v -> SIZE.find(v)?.let { m -> size(m).takeIf { tbOrBig(m) } } }
            ?: SSD_TEXT.find(text)?.let { it.groupValues[1].replace(" ", "").uppercase() }
        val textDisplay = DISPLAY_TEXT.find(text)?.let { m ->
            one((m.groupValues[1] + "-inch " + m.groupValues[2].trim()).replace(Regex("\\s+"), " ")).trim()
        }
        // (a size alone from the spec table takes the page's own words for the kind where they give the same size)
        val display = displayOf(pairs)?.let { d -> if (!d.contains(' ') && textDisplay != null && textDisplay.startsWith(d) && textDisplay != d) textDisplay else d }
            ?: textDisplay
        val battery = pick(K_BATTERY) { v ->
            v.takeIf { Regex("(?i)\\bhours?\\b|\\bhrs?\\b").containsMatchIn(it) }?.let { BATTERY_TEXT.find(it)?.let { m -> "up to ${m.groupValues[1]} hours" } ?: one(it) }
        }
            ?: BATTERY_TEXT.find(text)?.let { "up to ${it.groupValues[1]} hours" }
        val weight = pick(K_WEIGHT) { v -> Regex("""(?i)\d+(?:\.\d+)?\s?(kg|kilograms?|g|grams|pounds|lbs?)\b""").find(v)?.value?.let { one(it) } }
            ?: WEIGHT_TEXT.find(text)?.let { it.groupValues[1] + " kg" }
        val colour = pick(K_COLOUR) { v -> one(v).takeIf { it.length <= 30 } }
        return Specs(chip, cpu, gpu, ram, ssd, display, battery, weight, colour)
    }

    private fun displayOf(pairs: List<Pair<String, String>>): String? {
        var inches: String? = null
        var kind: String? = null
        for ((k, v) in pairs) {
            if (inches == null && K_SIZE.containsMatchIn(k) && !K_DTYPE.containsMatchIn(k)) {
                Regex("""(?i)(\d{2}(?:\.\d{1,2})?)[\s-]?(inch|inches|in\b|″|")""").find(v)?.let { inches = it.groupValues[1] + "-inch" }
                    ?: Regex("""(?i)(\d{2}(?:\.\d{1,2})?)\s?cm\b""").find(v)?.let { m ->
                        Regex("""(?i)\((\d{2}(?:\.\d{1,2})?)\s?(inch|inches|in)""").find(v)?.let { inches = it.groupValues[1] + "-inch" }
                            ?: run { inches = m.value }
                    }
            }
            if (kind == null && Regex("(?i)display type|screen type|display technology|panel type").containsMatchIn(k)) kind = one(v).take(40)
            // ("Display: Liquid Retina XDR display; 14.2-inch": the kind in the size's own value)
            if (kind == null && K_SIZE.containsMatchIn(k)) Regex("""\b([A-Z][\w-]*(?:\s+[A-Z][\w-]*){0,3})\s+(display|screen)\b""").find(v)?.let { kind = it.groupValues[1] }
        }
        return when {
            inches != null && kind != null -> "$inches $kind"
            inches != null -> inches
            else -> null
        }
    }

    private fun chipName(m: MatchResult): String = "Apple M" + m.groupValues[2] + (m.groupValues[4].takeIf { it.isNotEmpty() }?.let { " " + it.lowercase().replaceFirstChar { c -> c.uppercase() } } ?: "")

    private fun size(m: MatchResult): String = m.groupValues[1] + m.groupValues[2].uppercase()

    private fun tbOrBig(m: MatchResult): Boolean = m.groupValues[2].equals("TB", true) || (m.groupValues[1].toDoubleOrNull() ?: 0.0) >= 128

    private fun one(s: String): String = cut(plain(s), 60)

    // ------------------------------------------------------------------ what it is

    /**
     * 2 or 3 lines on what the product is: the store's own description (its structured data, then the page's
     * description) unless it is the store's sales words ("Buy … online at best price"), else the first feature
     * bullets. At most 3 sentences, about 320 characters.
     */
    @JvmStatic
    fun about(descriptions: List<String>, bullets: List<String>): String {
        val d = descriptions.map { plain(it) }.firstOrNull { it.length >= 40 && !JUNK_ABOUT.containsMatchIn(it) }
        val src = d ?: bullets.map { plain(it) }.filter { it.isNotEmpty() && !JUNK_ABOUT.containsMatchIn(it) }.take(2).joinToString(" ") { s ->
            s.trim().let { if (it.endsWith(".")) it else "$it." }
        }
        if (src.isBlank()) return ""
        val sentences = src.split(Regex("(?<=[.!?])\\s+")).filter { it.isNotBlank() }
        val b = StringBuilder()
        for (s in sentences.take(3)) {
            if (b.isNotEmpty() && b.length + s.length > 320) break
            if (b.isNotEmpty()) b.append(' ')
            b.append(s.trim())
        }
        return cut(b.toString(), 340)
    }

    private fun cut(s: String, max: Int): String = if (s.length <= max) s else s.take(max - 1).trimEnd() + "…"
}
