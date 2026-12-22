package app.maya.lite

import app.maya.web.PageCheck
import app.maya.web.PageShot
import app.maya.web.ProductCards
import app.maya.web.ProductInfo
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-1, phone test 19b ("Find the price of iPhone 17 across leading stores and send the report to big friend"; the
 * user picked iPhone 17 Pro, 256 GB): Flipkart's short link opened an "E002" error page (its row's link and picture);
 * Croma's picture was almost all black; Apple was "not found" though Apple India sells it; the specs mixed the Pro and
 * the Pro Max and had junk ("RAM 0.1 GB", no chip though the title says A19 Pro); the log said Amazon and Flipkart
 * didn't list it while the table had them; all store pictures carried one caption; the clarify lookup took 21 s.
 */
class PhoneTest19bResearchTest {
    // ------------------------------------------------------------------ 1. the canonical link, and a page that didn't load

    private fun check(url: String, canonical: String = "", og: String = "", title: String = "Apple iPhone 17 Pro", text: String = "Apple iPhone 17 Pro ₹1,30,900") =
        PageCheck.Check(url, canonical, og, title, "", text)

    @Test
    fun ag1_pt19b_canonical_flipkartsProductPage_neverTheShortLink() {
        val short = "https://www.flipkart.com/tyy/4io/~cs-abc123/pr?marketplace=FLIPKART"
        assertTrue(PageCheck.unstable(short))
        assertFalse(PageCheck.unstable("https://www.flipkart.com/apple-iphone-17-pro-deep-blue-256-gb/p/itm1234abcd?pid=MOBX"))
        // the canonical link is Flipkart's /p/itm page: the table keeps it, with its pid only
        val c = check(short, canonical = "https://www.flipkart.com/apple-iphone-17-pro-deep-blue-256-gb/p/itm1234abcd?pid=MOBX&lid=L1&marketplace=FLIPKART")
        assertEquals("https://www.flipkart.com/apple-iphone-17-pro-deep-blue-256-gb/p/itm1234abcd?pid=MOBX", PageCheck.canonical(c, short))
        // og:url where there is no canonical link; a relative canonical made whole
        assertEquals("https://www.flipkart.com/x/p/itmzz",
            PageCheck.canonical(check(short, og = "https://www.flipkart.com/x/p/itmzz"), short))
        assertEquals("https://www.flipkart.com/y/p/itmyy", PageCheck.canonical(check(short, canonical = "/y/p/itmyy"), short))
        // Amazon: its /dp/ address
        assertEquals("https://www.amazon.in/dp/B0IPH17PRO",
            PageCheck.canonical(check("https://www.amazon.in/gp/aw/d/B0IPH17PRO?th=1", canonical = "https://www.amazon.in/Apple-iPhone-17-Pro/dp/B0IPH17PRO"), "x"))
        // another site's canonical, or a search page, is never taken; no check at all keeps the listing's link
        assertEquals("https://www.croma.com/apple-iphone-17-pro/p/312345",
            PageCheck.canonical(check("https://www.croma.com/apple-iphone-17-pro/p/312345", canonical = "https://evil.example.com/p/1"), "x"))
        assertEquals("https://www.croma.com/apple-iphone-17-pro/p/312345",
            PageCheck.canonical(check("https://www.croma.com/apple-iphone-17-pro/p/312345", canonical = "https://www.croma.com/searchB?q=iphone"), "x"))
        assertEquals("https://www.amazon.in/dp/B0IPH17PRO", PageCheck.canonical(null, "https://www.amazon.in/x/dp/B0IPH17PRO/ref=sr_1_1"))
    }

    @Test
    fun ag1_pt19b_errorPage_detected_productPage_loaded() {
        val e002 = check("https://www.flipkart.com/tyy/4io/~cs-abc/pr", title = "Flipkart", text = "Something went wrong! E002 Please try again later. Retry")
        assertFalse(PageCheck.loaded(e002))
        assertTrue(PageCheck.why(e002)!!, PageCheck.why(e002)!!.contains("Something went wrong"))
        assertNotNull(PageCheck.error("", "Error code: E002"))
        assertNotNull(PageCheck.error("404 Not Found", ""))
        assertNotNull(PageCheck.error("Page not found", "The page you are looking for was not found."))
        assertNotNull(PageCheck.error("Access Denied", "You don't have permission to access this page."))
        assertNotNull(PageCheck.error("", "Sorry, we couldn't find this page. Error 404"))
        // a real product page: a title, a price, no error words (a "404" far down a review doesn't count)
        val ok = check("https://www.amazon.in/dp/B0IPH17PRO", text = "Apple iPhone 17 Pro (256 GB) - Deep Blue ₹1,30,900 M.R.P. ₹1,34,900 " +
            "x".repeat(1500) + " review: my old phone gave error 404 once")
        assertTrue(PageCheck.loaded(ok))
        assertNull(PageCheck.why(ok))
        // no price on it, or no name: not the product's page
        assertFalse(PageCheck.loaded(check("u", text = "Apple iPhone 17 Pro. Currently unavailable.")))
        assertFalse(PageCheck.loaded(check("u", title = "", text = "₹1,30,900")))
        // the browser's answer read; a fake's or an error's answer is none (the page counts as it was)
        val j = JSONObject().put("url", "https://a.in/p").put("canonical", "https://a.in/c").put("og", "").put("title", "T").put("h1", "H").put("text", "₹1,000").toString()
        assertEquals("https://a.in/c", PageCheck.parse(j)!!.canonical)
        assertNull(PageCheck.parse("ok"))
        assertNull(PageCheck.parse("Couldn't check the page in Maya's browser."))
    }

    // ------------------------------------------------------------------ 2. a blank or black picture

    private fun picture(w: Int, h: Int, fill: (Int, Int) -> Int): IntArray = IntArray(w * h) { i -> fill(i % w, i / w) }

    @Test
    fun ag1_pt19b_blankPicture_rejected_realPageKept() {
        val black = 0xFF000000.toInt()
        val white = 0xFFFFFFFF.toInt()
        val teal = 0xFF12DAA8.toInt()
        // all black; Croma's: its header and the rest black
        assertTrue(PageShot.blank(picture(90, 180) { _, _ -> black }, 90, 180))
        assertTrue(PageShot.blank(picture(90, 180) { _, y -> if (y < 25) teal else black }, 90, 180))
        // a header and the rest one flat white (nothing painted)
        assertTrue(PageShot.blank(picture(90, 180) { _, y -> if (y < 30) teal else white }, 90, 180))
        // a page: a product picture, its title and price lines on white
        val page = picture(90, 180) { x, y ->
            when {
                y < 20 -> teal
                y in 40..100 && x in 20..70 -> 0xFF8899AA.toInt()
                y in 110..114 && x in 5..80 -> black
                y in 120..124 && x in 5..40 -> 0xFFCC0000.toInt()
                else -> white
            }
        }
        assertFalse(PageShot.blank(page, 90, 180))
        // a dark page with content is no blank one
        assertFalse(PageShot.blank(picture(90, 180) { x, y -> if ((x / 9 + y / 9) % 3 == 0) white else 0xFF202020.toInt() }, 90, 180))
        assertTrue(PageShot.blank(IntArray(0), 0, 0))
    }

    @Test
    fun ag1_pt19b_painted_waitsForContent() {
        assertFalse(PageShot.painted("""{"h":80,"vh":800,"n":2,"ready":"complete"}"""))
        assertFalse(PageShot.painted("""{"h":3000,"vh":800,"n":40,"ready":"loading"}"""))
        assertFalse(PageShot.painted("""{"h":3000,"vh":800,"n":3,"ready":"complete"}"""))
        assertTrue(PageShot.painted("""{"h":3000,"vh":800,"n":40,"ready":"complete"}"""))
        assertTrue(PageShot.painted(null))
    }

    // ------------------------------------------------------------------ 3. Apple's own store

    @Test
    fun ag1_pt19b_apple_buyPageForTheModel() {
        val b = "https://www.apple.com/in/shop/"
        assertEquals(b + "buy-iphone/iphone-17-pro", AppleStore.buyUrl("iPhone 17 Pro 256GB"))
        assertEquals(b + "buy-iphone/iphone-17-pro", AppleStore.buyUrl("Apple iPhone 17 Pro Max 512GB"))
        assertEquals(b + "buy-iphone/iphone-17", AppleStore.buyUrl("iPhone 17 256 GB"))
        assertEquals(b + "buy-iphone/iphone-air", AppleStore.buyUrl("iPhone Air"))
        assertEquals(b + "buy-iphone/iphone-16e", AppleStore.buyUrl("iphone 16e"))
        assertEquals(b + "buy-mac/macbook-pro", AppleStore.buyUrl("MacBook Pro M5 48GB 1TB"))
        assertEquals(b + "buy-mac/macbook-air", AppleStore.buyUrl("MacBook Air M4"))
        assertNull(AppleStore.buyUrl("Galaxy S25 Ultra"))
        assertEquals(b + "buy-iphone/iphone-17-pro", app.maya.web.SiteSearch.storeUrl("Apple Store", "iPhone 17 Pro 256GB"))
        assertEquals(b + "buy-iphone/iphone-17-pro", StoreResearch.searchUrl("apple", "iPhone 17 Pro 256GB"))
    }

    @Test
    fun ag1_pt19b_apple_pricesFromItsBuyPage_storageAndStart() {
        val pro = AppleStore.prices(APPLE_PRO_PAGE, "iPhone 17 Pro", 256)
        assertEquals("₹1,34,900", pro.start)
        assertEquals("₹1,34,900", pro.storagePrice)
        assertTrue(pro.exact)
        assertEquals("iPhone 17 Pro 256GB", pro.title)
        assertEquals("₹1,54,900", AppleStore.prices(APPLE_PRO_PAGE, "iPhone 17 Pro", 512).price)
        // the Pro Max is not the cheapest on the page: its start, and its smallest size at that price; a bigger size
        // isn't read off the Pro's tiles
        val max = AppleStore.prices(APPLE_PRO_PAGE, "iPhone 17 Pro Max", 256)
        assertEquals("₹1,49,900", max.start)
        assertEquals("₹1,49,900", max.storagePrice)
        val max1tb = AppleStore.prices(APPLE_PRO_PAGE, "iPhone 17 Pro Max", 1024)
        assertEquals("₹1,49,900", max1tb.price)
        assertFalse(max1tb.exact)
        assertEquals("iPhone 17 Pro Max", max1tb.title)
        // a page with no price for the model
        assertNull(AppleStore.prices("Buy iPhone. Which one is right for you?", "iPhone 17 Pro", 256).price)
    }

    // ------------------------------------------------------------------ 7. the brand's page first, for the clarify question

    @Test
    fun ag1_pt19b_brandPageFirst_modelsFromApplesPage() {
        assertEquals("https://www.apple.com/in/shop/buy-iphone", BrandPage.url("iPhone 17", whichModel = true))
        assertEquals("https://www.apple.com/in/shop/buy-iphone/iphone-17-pro", BrandPage.url("iPhone 17 Pro", whichModel = false))
        assertEquals("https://www.apple.com/in/shop/buy-mac/macbook-pro", BrandPage.url("MacBook Pro M5"))
        assertEquals("https://www.samsung.com/in/smartphones/all-smartphones/", BrandPage.url("Galaxy S25"))
        assertEquals("https://store.google.com/in/category/phones", BrandPage.url("Pixel 10 Pro"))
        assertNull(BrandPage.url("16 GB DDR4 laptop RAM"))
        assertTrue(BrandPage.CAP_MS <= 10_000L)
        val cards = AppleStore.cards(APPLE_LANDING, "https://www.apple.com/in/shop/buy-iphone", null)
        assertEquals(listOf("iPhone 17 Pro", "iPhone Air", "iPhone 17", "iPhone 16"), cards.map { it.title })
        assertEquals(listOf("iPhone 17", "iPhone Air", "iPhone 17 Pro"), Clarify.models(cards, "iPhone 17"))
        // the model's own page: its sizes, for the storage question
        val sizes = AppleStore.cards(APPLE_PRO_PAGE, "https://www.apple.com/in/shop/buy-iphone/iphone-17-pro", "iPhone 17 Pro")
        assertEquals(listOf("256 GB", "512 GB", "1 TB"), Clarify.storages(sizes, "iPhone 17 Pro"))
    }

    // ------------------------------------------------------------------ 4. specs: sane, and from the exact model only

    @Test
    fun ag1_pt19b_specSanity_junkDropped_chipFromTitle_displayFromTitle() {
        val title = "Apple iPhone 17 Pro 256 GB: 15.93 cm (6.3″) Display with ProMotion, A19 Pro Chip, Deep Blue"
        val s = ProductReport.sane(ProductInfo.Specs(ram = "0.1GB", display = "17.42 cm", ssd = "256GB"), title)
        assertNull(s.ram)
        assertEquals("Apple A19 Pro", s.chip)
        assertEquals("15.93 cm (6.3-inch)", s.display)
        assertEquals("256GB", s.ssd)
        // a phone has no M-chip, and no 27-inch display; a laptop's 48GB RAM stays
        val odd = ProductReport.sane(ProductInfo.Specs(chip = "Apple M5", display = "27-inch", ram = "128GB"), "Apple iPhone 17 Pro (256 GB)")
        assertNull(odd.chip)
        assertNull(odd.display)
        assertNull(odd.ram)
        val mac = ProductReport.sane(ProductInfo.Specs(chip = "Apple M5 Pro", ram = "48GB", ssd = "1TB", display = "14.2-inch Liquid Retina XDR"),
            "Apple 2025 MacBook Pro Laptop with M5 Pro chip, 48GB, 1TB")
        assertEquals(ProductInfo.Specs(chip = "Apple M5 Pro", ram = "48GB", ssd = "1TB", display = "14.2-inch Liquid Retina XDR"), mac)
        // the bio's lines without a spec table's rows
        assertEquals("The iPhone 17 Pro has an A19 Pro chip.",
            ProductReport.tidyAbout("The iPhone 17 Pro has an A19 Pro chip. RAM Memory Installed Size 0.1 GB; Model Name iPhone 17 Pro"))
    }

    @Test
    fun ag1_pt19b_bio_proMaxsDisplayNeverFillsThePros() {
        val amazon = ProductReport.Detail("amazon", "Amazon", "https://www.amazon.in/dp/B0IPH17PRO",
            ProductInfo.Info("u", "Apple iPhone 17 Pro (256 GB) - Deep Blue", "₹1,30,900", "The most powerful iPhone yet.",
                ProductInfo.Specs(ram = "0.1GB")), "a.jpg", true, "Apple iPhone 17 Pro (256 GB) - Deep Blue")
        val flipkart = ProductReport.Detail("flipkart", "Flipkart", "https://www.flipkart.com/x/p/itm1",
            ProductInfo.Info("u", "Apple iPhone 17 Pro Max (Deep Blue, 256 GB)", "₹1,49,900", "",
                ProductInfo.Specs(display = "17.42 cm (6.9-inch)", battery = "up to 37 hours")), "f.jpg", false, "Apple iPhone 17 Pro Max (Deep Blue, 256 GB)")
        val bio = ProductReport.bio(listOf(amazon, flipkart), "x", "iPhone 17 Pro 256GB")!!
        assertEquals(ProductInfo.NOT_LISTED, bio.specs.lines().toMap()["Display"])
        assertEquals(ProductInfo.NOT_LISTED, bio.specs.lines().toMap()["Battery"])
        assertEquals(ProductInfo.NOT_LISTED, bio.specs.lines().toMap()["RAM"])
        assertEquals(listOf("Amazon"), bio.sources)
    }

    // ------------------------------------------------------------------ 5, 6. the log from the rows; a caption a store

    private fun table(): PriceTable = PriceTable().apply {
        put(PriceTable.Row("Amazon", "Apple iPhone 17 Pro (256 GB) - Deep Blue", "₹1,30,900", "https://www.amazon.in/dp/B0IPH17PRO", exact = true))
        put(PriceTable.Row("Flipkart", "", "", "", "page didn't load"))
        put(PriceTable.Row("Croma", "Apple iPhone 17 Pro 256GB Cosmic Orange", "₹1,34,900", "https://www.croma.com/apple-iphone-17-pro/p/312345", exact = true))
        put(PriceTable.Row("Apple Store", "iPhone 17 Pro 256GB", "₹1,34,900", "https://www.apple.com/in/shop/buy-iphone/iphone-17-pro", exact = true))
    }

    @Test
    fun ag1_pt19b_storesLine_agreesWithTheTable() {
        val line = ProductReport.storesLine(table(), "iPhone 17 Pro 256GB")
        assertEquals("Result per store: Amazon ₹1,30,900 (exact match); Flipkart: page didn't load; Croma ₹1,34,900 (exact match); " +
            "Apple Store ₹1,34,900 (exact match).", line)
        assertFalse(line.contains("don't list"))
        assertEquals("", ProductReport.storesLine(PriceTable()))
    }

    @Test
    fun ag1_pt19b_captions_eachPictureItsOwnStoreAndPrice() {
        val t = table()
        val d = mapOf(
            "amazon" to ProductReport.Detail("amazon", "Amazon", "", null, "Maya_page_amazon_1.jpg", true),
            "croma" to ProductReport.Detail("croma", "Croma", "", null, "Maya_page_croma_1.jpg", true),
            "apple store" to ProductReport.Detail("apple", "Apple Store", "", null, "Maya_page_apple_1.jpg", true),
        ).mapKeys { LiteScreen.norm(it.key) }
        val shots = ProductReport.shots(t, d)
        assertEquals(listOf("Maya_page_amazon_1.jpg" to "Amazon – Rs 1,30,900", "Maya_page_croma_1.jpg" to "Croma – Rs 1,34,900",
            "Maya_page_apple_1.jpg" to "Apple Store – Rs 1,34,900"), shots)
        assertEquals(shots.size, shots.map { it.second }.distinct().size)
        for ((name, cap) in shots) assertTrue(cap, name.contains(cap.substringBefore(' ').lowercase()))
    }

    // ------------------------------------------------------------------ the run: Flipkart's error page, Apple from its page

    private class Phone {
        var url = ""
        val calls = mutableListOf<Pair<String, JSONObject>>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            return when (n) {
                "read_screen" -> HOME
                "web_open" -> {
                    url = a.getString("url")
                    "Page: p\nURL: $url\n\n" + if (url.contains("buy-iphone")) APPLE_PRO_PAGE else "results"
                }
                "web_read" -> "Page: p\nURL: $url\n\nresults"
                "web_products" -> products()
                "web_check" -> when {
                    url.contains("/tyy/") -> JSONObject().put("url", url).put("title", "Flipkart").put("h1", "")
                        .put("text", "Something went wrong! E002 Please try again.").toString()
                    url.contains("amazon.in") -> JSONObject().put("url", url).put("canonical", "https://www.amazon.in/Apple-iPhone-17-Pro/dp/B0IPH17PRO")
                        .put("title", "Apple iPhone 17 Pro (256 GB) - Deep Blue").put("h1", "Apple iPhone 17 Pro").put("text", "Apple iPhone 17 Pro ₹1,30,900").toString()
                    else -> JSONObject().put("url", url).put("title", "Buy iPhone 17 Pro").put("h1", "Buy iPhone 17 Pro").put("text", "From ₹134900.00").toString()
                }
                "web_shot" -> "Took a picture of the page in Maya's browser. share name: Maya_page_" + a.getString("store").replace(" ", "") + "_1.jpg"
                else -> "ok"
            }
        }

        private fun products(): String {
            val a = JSONArray()
            if (url.contains("amazon")) a.put(AMAZON_CARD)
            if (url.contains("flipkart")) a.put(FLIPKART_CARD)
            return JSONObject().put("url", url).put("title", "results").put("cards", a).toString()
        }
    }

    @Test
    fun ag1_pt19b_run_errorPageMarked_noPicture_appleFromItsPage_logAgreesWithTable() {
        val p = Phone()
        val q = ArrayDeque(listOf(
            """{"action":"search_store","store":"Amazon"}""",
            """{"action":"add_row","store":"Amazon","pick":"P1"}""",
            """{"action":"search_store","store":"Flipkart"}""",
            """{"action":"add_row","store":"Flipkart","pick":"P1"}""",
            """{"action":"add_row","store":"Croma","status":"not found"}""",
            """{"action":"add_row","store":"Reliance Digital","status":"not found"}""",
            """{"action":"search_store","store":"Apple Store"}""",
        ))
        val events = mutableListOf<JSONObject>()
        val agent = LiteAgent("s", { q.removeFirstOrNull() ?: """{"action":"done","answer":"Here is the table."}""" },
            p::tool, { events += it }, { false }, maxSteps = 30, cloud = true)
        agent.run(TASK, "")
        val rows = agent.priceTable.all
        val steps = events.filter { it.getString("type") == "maya_step" }.map { it.getString("text") }
        // Amazon: the canonical /dp/ link
        val amazon = rows.first { it.store == "Amazon" }
        assertEquals("https://www.amazon.in/dp/B0IPH17PRO", amazon.link)
        // Flipkart: its short link opened an error page twice: "page didn't load", no link, no picture of it
        val flipkart = rows.first { it.store == "Flipkart" }
        assertFalse(flipkart.found)
        assertEquals("page didn't load", flipkart.note)
        assertEquals(2, p.calls.count { it.first == "web_open" && it.second.getString("url").contains("/tyy/") })
        val shots = p.calls.filter { it.first == "web_shot" }.map { it.second.getString("store") }
        assertFalse(shots.toString(), shots.contains("flipkart"))
        // Apple: its buy page for the model, the 256 GB price read from it
        assertTrue(p.calls.any { it.first == "web_open" && it.second.getString("url") == "https://www.apple.com/in/shop/buy-iphone/iphone-17-pro" })
        val apple = rows.first { it.store == "Apple Store" }
        assertEquals("iPhone 17 Pro 256GB", apple.product)
        assertEquals("₹1,34,900", apple.price)
        assertEquals(true, apple.exact)
        assertTrue(shots.toString(), shots.contains("apple"))
        // the log's line comes from the rows, and agrees with them
        val line = steps.last { it.startsWith("Result per store:") }
        assertTrue(line, line.contains("Amazon ₹1,30,900"))
        assertTrue(line, line.contains("Flipkart: page didn't load"))
        assertTrue(line, line.contains("Apple Store ₹1,34,900"))
        assertFalse(steps.toString(), steps.any { it.contains("Amazon doesn't list") })
    }

    companion object {
        const val TASK = "Find the price of iPhone 17 Pro 256GB across leading stores"

        private const val HOME = "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Clock\" @100,100"

        const val AMAZON_CARD = """<div data-asin="B0IPH17PRO" class="s-result-item"><h2><span>Apple iPhone 17 Pro (256 GB) - Deep Blue</span></h2>
<a href="/Apple-iPhone-17-Pro/dp/B0IPH17PRO/ref=sr_1_1"><span class="a-price"><span class="a-offscreen">₹1,30,900.00</span></span></a></div>"""

        const val FLIPKART_CARD = """<div data-id="MOBH17PRO"><a class="CGtC98" href="/tyy/4io/~cs-abc123/pr?marketplace=FLIPKART"><img alt="Apple iPhone 17 Pro (Deep Blue, 256 GB)"><div class="KzDlHZ">Apple iPhone 17 Pro (Deep Blue, 256 GB)</div><div class="Nx9bqj">₹1,30,900</div></a></div>"""

        /** Apple India's iPhone 17 Pro buy page, as Maya's browser reads it. */
        const val APPLE_PRO_PAGE = """Buy iPhone 17 Pro and iPhone 17 Pro Max
Model. Which is best for you?
[3] radio "iPhone 17 Pro 6.3-inch display² From ₹134900.00 or ₹22483.00/mo. for 6 mo.*"
[4] radio "iPhone 17 Pro Max 6.9-inch display² From ₹149900.00 or ₹24983.00/mo. for 6 mo.*"
Finish. Pick your favourite.
Storage. How much space do you need?
[7] radio "256GB Footnote ² From ₹134900.00 or ₹22483.00/mo.*"
[8] radio "512GB Footnote ² From ₹154900.00 or ₹25817.00/mo.*"
[9] radio "1TB Footnote ² From ₹174900.00 or ₹29150.00/mo.*"
iPhone 17 Pro Max offers up to 2TB."""

        /** Apple India's iPhone buy page (every model side by side). */
        const val APPLE_LANDING = """Shop iPhone
[2] link "iPhone 17 Pro" From ₹134900.00 or ₹22483.00/mo. for 6 mo.*
[3] link "iPhone Air" From ₹119900.00 or ₹19983.00/mo. for 6 mo.*
[4] link "iPhone 17" From ₹82900.00 or ₹13817.00/mo. for 6 mo.*
[5] link "iPhone 16" From ₹69900.00"""
    }
}
