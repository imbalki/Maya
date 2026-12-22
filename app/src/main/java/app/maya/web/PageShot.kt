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
     * header and the price under the title show. Answers "TITLE" when it found one, "TOP" when it stayed at the top.
     */
    @JvmField
    val TO_PRODUCT = """
(function(){
var h=document.querySelector('#productTitle,#title,h1,[class*="product-title" i],[class*="productTitle" i],[class*="pdp-title" i]');
if(!h||!h.getBoundingClientRect){window.scrollTo(0,0);return 'TOP';}
var r=h.getBoundingClientRect(),y=r.top+(window.pageYOffset||0)-Math.round(window.innerHeight*0.12);
window.scrollTo(0,Math.max(0,y));return 'TITLE';
})()
""".trim()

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
