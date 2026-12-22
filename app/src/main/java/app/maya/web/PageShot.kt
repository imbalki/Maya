package app.maya.web

import app.maya.lite.ShotMask
import org.json.JSONObject

/**
 * AG-1, AP-1, phone test 17 (the owner: a screenshot of each store's product page): the picture of a product page in
 * Maya's browser ([app.maya.MayaWeb], web_shot). [TO_PRODUCT] scrolls the page so the product's title and price are
 * in view; [ITEMS] lists the words on the part of the page in view with their places, so the picture is masked like
 * every other step picture ([ShotMask]: keys, tokens, card and phone numbers blacked out). [items] reads that list
 * into the screen items ShotMask takes, in the page's CSS pixels, and [scale] turns them into the picture's pixels.
 * Pure, for JVM tests; the drawing is Android's.
 */
object PageShot {
    /** Items read from the part of the page in view at most. */
    const val MAX_ITEMS = 600

    /**
     * Scrolls to the product's title (Amazon's #productTitle, else the first heading), a little above it so the store's
     * header and the price under the title show; AG-1, phone test 20 (Croma's picture showed only its header: its
     * content comes late and lower down): when the price is still out of view after that, or there is no title, the
     * price is scrolled to about a third of the window. Answers "TITLE", "PRICE" or "TOP" (stayed at the top).
     */
    @JvmField
    val TO_PRODUCT = """
(function(){
var H=window.innerHeight,Y=window.pageYOffset||0;
var h=document.querySelector('#productTitle,#title,h1,[class*="product-title" i],[class*="productTitle" i],[class*="pdp-title" i]');
var out='TOP';
if(h&&h.getBoundingClientRect&&h.getBoundingClientRect().height>0){var r=h.getBoundingClientRect();
window.scrollTo(0,Math.max(0,r.top+(window.pageYOffset||0)-Math.round(H*0.12)));out='TITLE';}
var p=$PRICE_FIND;
if(p){var q=p.getBoundingClientRect();if(q.top<0||q.bottom>H*0.9){window.scrollTo(0,Math.max(0,q.top+(window.pageYOffset||0)-Math.round(H*0.35)));out='PRICE';}}
else if(out==='TOP')window.scrollTo(0,0);
return out;
})()
""".trim()

    /**
     * AG-1, phone test 20: the page's selling price element (a visible element whose own words, or short words, show a
     * ₹ amount; never in the page's header, navigation or footer), or null. A JavaScript expression.
     */
    private const val PRICE_FIND = """(function(){
function own(e){var t='';for(var c=e.firstChild;c;c=c.nextSibling){if(c.nodeType===3)t+=c.nodeValue;}return t;}
function chrome(e){for(var p=e;p&&p!==document.body;p=p.parentElement){if(/^(HEADER|NAV|FOOTER)$/.test(p.tagName))return true;}return false;}
var R=/(\u20B9|Rs\.?)\s?[0-9][0-9,]{3,}/,all=document.body?document.body.getElementsByTagName('*'):[];
for(var i=0;i<all.length;i++){var e=all[i];if(/^(SCRIPT|STYLE|NOSCRIPT|TEMPLATE|OPTION|SELECT)$/.test(e.tagName))continue;
var t=own(e);if(!R.test(t)&&e.children.length<=4){var it=(e.innerText||'');if(it.length<60)t=it;}
if(!R.test(t))continue;var r=e.getBoundingClientRect();if(r.width<2||r.height<2)continue;if(chrome(e))continue;
var st=getComputedStyle(e);if(st.visibility==='hidden'||st.display==='none'||parseFloat(st.opacity)===0)continue;return e;}
return null;})()"""

    /**
     * AG-1, phone test 20: is the product's price on the page yet, and in view? {"price": found, "inView": its box in
     * the window, "title": a product title shows}.
     */
    @JvmField
    val PRICE_READY = """
(function(){
var H=window.innerHeight,p=$PRICE_FIND,res={price:!!p,inView:false,title:false};
var h=document.querySelector('#productTitle,#title,h1,[class*="product-title" i],[class*="productTitle" i],[class*="pdp-title" i]');
res.title=!!(h&&h.getBoundingClientRect().height>0&&(h.innerText||'').trim().length>2);
if(p){var r=p.getBoundingClientRect();res.inView=r.bottom>0&&r.top<H;}
return JSON.stringify(res);
})()
""".trim()

    /**
     * AG-1, phone test 22 (Apple's row said "from Rs 92,000" while its picture showed Rs 99,900): the row's price as
     * digits for [toPrice] ("₹1,34,900" → "134900"); null for none (under four digits).
     */
    @JvmStatic
    fun digits(price: String?): String? {
        val d = app.maya.lite.PriceText.digits(price.orEmpty()) ?: return null
        return d.takeIf { it.length >= 4 && it.all(Char::isDigit) }
    }

    /**
     * Scrolls the page so the smallest visible element showing exactly the amount [digits] (commas and spaces
     * ignored; never one in the header, navigation or footer) sits about a third down the window. Answers "FOUND" or
     * "NONE". A JavaScript expression.
     */
    @JvmStatic
    fun toPrice(digits: String): String {
        val d = digits.filter(Char::isDigit)
        return """
(function(D){
function chrome(e){for(var p=e;p&&p!==document.body;p=p.parentElement){if(/^(HEADER|NAV|FOOTER)${'$'}/.test(p.tagName))return true;}return false;}
var R=new RegExp('(^|[^0-9])'+D+'([^0-9]|${'$'})'),H=window.innerHeight,best=null,bl=1e9;
var all=document.body?document.body.getElementsByTagName('*'):[];
for(var i=0;i<all.length;i++){var e=all[i];if(/^(SCRIPT|STYLE|NOSCRIPT|TEMPLATE|OPTION|SELECT)${'$'}/.test(e.tagName))continue;
var t=(e.innerText||'');if(t.length>300||t.length<4)continue;if(!R.test(t.replace(/[,\s\u00a0]/g,'')))continue;
var r=e.getBoundingClientRect();if(r.width<2||r.height<2)continue;if(chrome(e))continue;
if(t.length<bl){best=e;bl=t.length;}}
if(!best)return 'NONE';
var q=best.getBoundingClientRect();window.scrollTo(0,Math.max(0,q.top+(window.pageYOffset||0)-Math.round(H*0.35)));
return 'FOUND';
})('$d')
""".trim()
    }

    /**
     * AG-1, phone test 22: the part of the real screen's picture ([screenW] by [screenH]) that is Maya's browser page
     * (at [x], [y], [w] by [h] on the screen), kept inside the picture: {x, y, width, height}; null when less than a
     * fifth of it is on the screen (no picture of the page).
     */
    @JvmStatic
    fun cropBox(x: Int, y: Int, w: Int, h: Int, screenW: Int, screenH: Int): IntArray? {
        if (w <= 0 || h <= 0 || screenW <= 0 || screenH <= 0) return null
        val left = x.coerceIn(0, screenW)
        val top = y.coerceIn(0, screenH)
        val right = (x + w).coerceIn(0, screenW)
        val bottom = (y + h).coerceIn(0, screenH)
        val cw = right - left
        val ch = bottom - top
        if (cw <= 0 || ch <= 0 || cw.toLong() * ch < w.toLong() * h / 5) return null
        return intArrayOf(left, top, cw, ch)
    }

    /** [toPrice]'s answer: was the row's price found (and scrolled to)? */
    @JvmStatic
    fun priceFound(answer: String?): Boolean = answer?.trim()?.trim('"')?.equals("FOUND", ignoreCase = true) == true

    /** How long the picture waits for the price to show (Croma builds its page late). */
    const val PRICE_WAIT_MS = 8_000L

    /** [PRICE_READY]'s answer: (the price is on the page, it is in view). An answer that can't be read holds nothing back. */
    @JvmStatic
    fun priceReady(json: String?): Pair<Boolean, Boolean> {
        val o = try {
            JSONObject(json?.trim().orEmpty())
        } catch (e: Exception) {
            return true to true
        }
        return o.optBoolean("price") to o.optBoolean("inView")
    }

    /** The words in view, each with its box in CSS pixels: {"w": innerWidth, "h": innerHeight, "items":[[text,l,t,r,b]…]}. */
    @JvmField
    val ITEMS = """
(function(MAX){
var W=window.innerWidth,H=window.innerHeight,out=[];
var all=document.body?document.body.getElementsByTagName('*'):[];
for(var i=0;i<all.length&&out.length<MAX;i++){var el=all[i],t='';
if(/^(SCRIPT|STYLE|NOSCRIPT|TEMPLATE|SVG)$/.test(el.tagName))continue;
for(var c=el.firstChild;c;c=c.nextSibling){if(c.nodeType===3)t+=c.nodeValue;}
if(el.tagName==='INPUT'||el.tagName==='TEXTAREA')t=el.value||el.getAttribute('placeholder')||'';
t=t.replace(/\s+/g,' ').trim();if(!t)continue;
var r=el.getBoundingClientRect();if(r.width<1||r.height<1||r.bottom<0||r.right<0||r.top>H||r.left>W)continue;
out.push([t.slice(0,200),Math.floor(r.left),Math.floor(r.top),Math.ceil(r.right),Math.ceil(r.bottom)]);}
return JSON.stringify({w:W,h:H,items:out});
})($MAX_ITEMS)
""".trim()

    /**
     * AG-1, phone test 19b: how much of the page shows in view: {"h": the page's height, "vh": the window's, "n": the
     * elements with words or a loaded picture in view}.
     */
    @JvmField
    val PAINTED = """
(function(){
var H=window.innerHeight,W=window.innerWidth,n=0,b=document.body;
if(!b)return JSON.stringify({h:0,vh:H,n:0,ready:document.readyState});
var all=b.getElementsByTagName('*');
for(var i=0;i<all.length&&n<40;i++){var el=all[i];if(/^(SCRIPT|STYLE|NOSCRIPT|TEMPLATE)$/.test(el.tagName))continue;
var r=el.getBoundingClientRect();if(r.width<2||r.height<2||r.bottom<0||r.top>H||r.right<0||r.left>W)continue;
if(el.tagName==='IMG'){if(el.complete&&el.naturalWidth>0)n++;continue;}
for(var c=el.firstChild;c;c=c.nextSibling){if(c.nodeType===3&&c.nodeValue.trim().length>1){n++;break;}}}
return JSON.stringify({h:Math.max(b.scrollHeight,document.documentElement?document.documentElement.scrollHeight:0),vh:H,n:n,ready:document.readyState});
})()
""".trim()

    /** Elements with words or a picture in view that mean the page has painted. */
    const val PAINTED_MIN = 8

    /**
     * Has the page finished and painted its content in view ([PAINTED]'s answer): loaded, at least half a window
     * high, and [PAINTED_MIN] elements with words or pictures in view. An answer that can't be read doesn't hold the
     * picture back.
     */
    @JvmStatic
    fun painted(json: String?): Boolean {
        val o = try {
            JSONObject(json?.trim().orEmpty())
        } catch (e: Exception) {
            return true
        }
        val vh = o.optInt("vh")
        if (o.optString("ready", "complete") == "loading") return false
        return o.optInt("n") >= PAINTED_MIN && (vh <= 0 || o.optInt("h") >= vh / 2)
    }

    /**
     * AG-1, phone test 19b (Croma's picture was almost all black, only its header): is a picture ([pixels], ARGB, a
     * small copy [w] by [h]) no picture of a page? Mostly black (90% of it near black), or below the top fifth (the
     * header) one flat colour (99% of it the same colour). Pure.
     */
    @JvmStatic
    fun blank(pixels: IntArray, w: Int, h: Int): Boolean {
        if (w <= 0 || h <= 0 || pixels.size < w * h) return true
        var dark = 0
        for (p in pixels) {
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            if (r < 28 && g < 28 && b < 28) dark++
        }
        if (dark >= pixels.size * 0.9) return true
        val top = h / 5
        val counts = HashMap<Int, Int>()
        var n = 0
        for (y in top until h) for (x in 0 until w) {
            val p = pixels[y * w + x]
            // (colours a little apart count as one: compression and smoothing)
            val q = (((p shr 16) and 0xFF) / 16 shl 8) or (((p shr 8) and 0xFF) / 16 shl 4) or ((p and 0xFF) / 16)
            counts[q] = (counts[q] ?: 0) + 1
            n++
        }
        if (n == 0) return true
        val most = counts.values.maxOrNull() ?: 0
        // AG-1, phone test 20 (Croma's picture passed with only its header and a small mark on black): less than
        // [CONTENT_MIN] of the part below the header painted in anything but its one background is no page
        return most >= n * (1 - CONTENT_MIN)
    }

    /**
     * AG-1, phone test 21 (Croma's picture was black on WhatsApp while the log said "picture ok (drawn)"): is the saved
     * picture itself ([pixels] of the file as decoded, ARGB, [w] by [h]) mostly black, more than [BLACK_SHARE] of it
     * near black? Checked on the very file that is kept and shared (after the masking boxes and the JPEG). Pure.
     */
    @JvmStatic
    fun mostlyBlack(pixels: IntArray, w: Int, h: Int): Boolean {
        if (w <= 0 || h <= 0 || pixels.size < w * h) return true
        var dark = 0
        for (i in 0 until w * h) {
            val p = pixels[i]
            if (((p shr 16) and 0xFF) < 28 && ((p shr 8) and 0xFF) < 28 && (p and 0xFF) < 28) dark++
        }
        return dark > w * h * BLACK_SHARE
    }

    /** More than this share of a saved picture near black: it is no picture of the page. */
    const val BLACK_SHARE = 0.9

    /** AG-1, phone test 21: stores whose pages are drawn on a software layer from the start (their canvas came out black). */
    @JvmStatic
    fun softwareFirst(store: String?): Boolean = Regex("(?i)\\bcroma\\b").containsMatchIn(store.orEmpty())

    /** The share of the picture below the header that must differ from its background (words, a product picture). */
    const val CONTENT_MIN = 0.03

    /** What [ITEMS] answered: the page's width in CSS pixels and its words with their boxes. */
    data class View(val width: Int, val height: Int, val items: List<ShotMask.Item>)

    /** [ITEMS]' answer read; an empty view when it is none. */
    @JvmStatic
    fun items(json: String?): View {
        val o = try {
            JSONObject(json?.trim().orEmpty())
        } catch (e: Exception) {
            return View(0, 0, emptyList())
        }
        val a = o.optJSONArray("items")
        val out = mutableListOf<ShotMask.Item>()
        if (a != null) for (i in 0 until a.length()) {
            val r = a.optJSONArray(i) ?: continue
            if (r.length() < 5) continue
            out += ShotMask.Item(r.optString(0), r.optInt(1), r.optInt(2), r.optInt(3), r.optInt(4))
        }
        return View(o.optInt("w"), o.optInt("h"), out)
    }

    /** Picture pixels per CSS pixel: the picture's width over the page's ([cssWidth]); 1 when the page's is unknown. */
    @JvmStatic
    fun scale(pictureWidth: Int, cssWidth: Int): Float = if (cssWidth <= 0 || pictureWidth <= 0) 1f else pictureWidth.toFloat() / cssWidth

    /** The picture's file name: "Maya_page_amazon_20261222_101500.jpg" (the store's key, letters only). */
    @JvmStatic
    fun fileName(store: String?, stamp: String): String {
        val s = store?.lowercase()?.replace(Regex("[^a-z0-9]+"), "")?.take(20).orEmpty().ifEmpty { "store" }
        return "Maya_page_${s}_$stamp.jpg"
    }
}
