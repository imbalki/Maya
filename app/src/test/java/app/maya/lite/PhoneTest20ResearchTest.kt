package app.maya.lite

import app.maya.web.Lineup
import app.maya.web.PageCheck
import app.maya.web.PageShot
import app.maya.web.PageTextCard
import app.maya.web.ProductCards
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-1, phone test 20 ("Find the price of iPhone 17 across leading stores and send the report to big friend"): the
 * r21 fixes for three rows didn't take on the phone. Flipkart's row still linked a short /tyy/…/pr link (the visit
 * that reads the product page was skipped for time, and the listing's link was opened with its query stripped) and had
 * no picture; Croma's picture was still black (its price comes late); Apple was "not found" (the typed "17 Pro" lost
 * its "iPhone", so Apple's buy page was never found); "Which iPhone 17?" had no 17 Pro or Pro Max and Maya's browser
 * opened before it; the log said "doesn't list" and then "does after all".
 */
class PhoneTest20ResearchTest {
    // ------------------------------------------------------------------ 1. links: the loaded product page's own

    private class Phone(val answers: ArrayDeque<String> = ArrayDeque()) {
        var url = ""
        val calls = mutableListOf<Pair<String, JSONObject>>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            return when (n) {
                "read_screen" -> HOME
                "web_open" -> {
                    url = a.getString("url")
                    "Page: p\nURL: $url\n\n" + if (url.contains("buy-iphone/iphone-17-pro")) PhoneTest19bResearchTest.APPLE_PRO_PAGE else "results"
                }
                "web_read" -> "Page: p\nURL: $url\n\nresults"
                "web_products" -> products()
                "web_check" -> check()
                "web_lookup" -> lookup(a.getJSONArray("urls"))
                "web_shot" -> "Took a picture of the page in Maya's browser (capture: software layer). share name: Maya_page_" +
                    a.getString("store").replace(" ", "") + "_1.jpg"
                "ask" -> answers.removeFirstOrNull() ?: "NO ANSWER: the user closed the question. Don't guess."
                else -> "ok"
            }
        }

        private fun check(): String = when {
            url.contains("/p/itm") -> JSONObject().put("url", url).put("canonical", FK_PRODUCT).put("title", "Apple iPhone 17 Pro (Deep Blue, 256 GB)")
                .put("h1", "Apple iPhone 17 Pro (Deep Blue, 256 GB)").put("text", "Apple iPhone 17 Pro (Deep Blue, 256 GB) ₹1,30,900").toString()
            // (the listing's link opened a list of the variants, not the product)
            url.contains("/pr") -> JSONObject().put("url", url).put("title", "Apple iPhone 17 Pro - Buy Products Online").put("h1", "")
                .put("text", "Apple iPhone 17 Pro (Deep Blue, 256 GB) ₹1,30,900 Apple iPhone 17 Pro (Silver, 256 GB) ₹1,30,900").toString()
            url.contains("apple.com") -> JSONObject().put("url", url).put("title", "Buy iPhone 17 Pro").put("h1", "Buy iPhone 17 Pro")
                .put("text", "From ₹134900.00").toString()
            else -> "ok"
        }

        private fun products(): String {
            val a = JSONArray()
            when {
                url.contains("flipkart.com/search") -> a.put(FK_CLUSTER_CARD)
                url.contains("/pr") -> a.put(FK_PRODUCT_CARD)
            }
            return JSONObject().put("url", url).put("title", "results").put("cards", a).toString()
        }

        private fun lookup(urls: JSONArray): String {
            val pages = JSONArray()
            for (i in 0 until urls.length()) {
                val u = urls.getString(i)
                val text = when {
                    u == "https://www.apple.com/in/iphone/" -> APPLE_LINEUP
                    u == "https://www.apple.com/in/shop/buy-iphone" -> APPLE_BUY_LANDING
                    u.contains("buy-iphone/iphone-17-pro") -> PhoneTest19bResearchTest.APPLE_PRO_PAGE
                    else -> continue
                }
                pages.put(JSONObject().put("url", u).put("text", text))
            }
            return JSONObject().put("pages", pages).toString()
        }
    }

    @Test
    fun ag1_pt20_flipkart_listingLinkOpenedWithItsQuery_rowLinksTheProductPage_neverTheShortLink() {
        val p = Phone()
        val q = ArrayDeque(listOf(
            """{"action":"search_store","store":"Flipkart"}""",
            """{"action":"add_row","store":"Flipkart","pick":"P1"}""",
        ))
        val events = mutableListOf<JSONObject>()
        val agent = LiteAgent("s", { q.removeFirstOrNull() ?: """{"action":"done","answer":"Here is the table."}""" },
            p::tool, { events += it }, { false }, maxSteps = 20, cloud = true)
        agent.run("Find the price of iPhone 17 Pro 256GB on Flipkart and Amazon and make a table", "")
        val fk = agent.priceTable.all.first { it.store == "Flipkart" }
        assertTrue(fk.found)
        assertEquals(FK_PRODUCT, fk.link)
        // the listing's own address went to the browser whole (its query kept: stripped, Flipkart shows "E002")
        val opened = p.calls.filter { it.first == "web_open" }.map { it.second.getString("url") }
        assertTrue(opened.toString(), opened.any { it.contains("/tyy/") && it.contains("sid=tyy") })
        assertFalse(agent.priceTable.all.toString(), agent.priceTable.all.any { it.link.contains("/tyy/") })
        // its picture, with the page's words for a card should the picture come out blank
        val shot = p.calls.last { it.first == "web_shot" }.second
        assertEquals(FK_PRODUCT, shot.getString("fallback_url"))
        assertEquals("Flipkart", shot.getString("store_name"))
        assertTrue(shot.getString("fallback_title").contains("iPhone 17 Pro"))
        // Maya's research log: what it tried, the final address, the price, the picture; written at the run's end
        val log = agent.researchLog.text(agent.priceTable)
        assertTrue(log, log.contains("== Flipkart"))
        assertTrue(log, log.contains("final URL: $FK_PRODUCT"))
        assertTrue(log, log.contains("price text: ₹1,30,900"))
        assertTrue(log, log.contains("capture: picture ok (Maya_page_flipkart_1.jpg, software layer)"))
        val saved = p.calls.filter { it.first == "save_research_log" }
        assertEquals(1, saved.size)
        assertTrue(saved[0].second.getString("text").contains("tried 1: https://www.flipkart.com/search"))
    }

    @Test
    fun ag1_pt20_shortLink_neverKeptInTheTable_andTheListPrefersProductLinks() {
        val t = PriceTable()
        t.put(PriceTable.Row("Flipkart", "Apple iPhone 17 Pro", "₹1,30,900", "https://www.flipkart.com/tyy/4io/~cs-abc/pr"))
        t.put(PriceTable.Row("Amazon", "Apple iPhone 17 Pro", "₹1,30,900", "https://www.amazon.in/dp/B0IPH17PRO"))
        ProductReport.relabel(t, "iPhone 17 Pro 256GB", emptyMap())
        assertEquals("page didn't load", t.all.first { it.store == "Flipkart" }.note)
        assertEquals("https://www.amazon.in/dp/B0IPH17PRO", t.all.first { it.store == "Amazon" }.link)
        val cluster = ProductCards.Card("Apple iPhone 17 Pro (Deep Blue, 256 GB)", "₹1,30,900", "https://www.flipkart.com/tyy/4io/~cs-abc/pr?sid=tyy,4io")
        val product = ProductCards.Card("Apple iPhone 17 Pro (Silver, 256 GB)", "₹1,30,900", FK_PRODUCT)
        val listed = StoreResearch.rank(listOf(cluster, product), "iPhone 17 Pro 256GB")
        assertEquals(FK_PRODUCT, listed[0].card.href)
        assertTrue(PageCheck.unstable("https://www.flipkart.com/tyy/4io/~cs-abc/pr"))
        assertFalse(PageCheck.unstable(FK_PRODUCT))
    }

    // ------------------------------------------------------------------ 2. Croma's picture: the price first, never black

    private fun picture(w: Int, h: Int, fill: (Int, Int) -> Int): IntArray = IntArray(w * h) { i -> fill(i % w, i / w) }

    @Test
    fun ag1_pt20_croma_headerAndASmallMarkOnBlack_isBlank_aDarkPageWithContentIsNot() {
        val black = 0xFF000000.toInt()
        val teal = 0xFF12DAA8.toInt()
        val white = 0xFFFFFFFF.toInt()
        // Croma's: its header, a spinner's small mark, the rest black
        assertTrue(PageShot.blank(picture(90, 180) { x, y -> if (y < 25) teal else if (y in 90..94 && x in 42..47) white else black }, 90, 180))
        // Croma's real page (dark): a product picture and its title and price lines
        assertFalse(PageShot.blank(picture(90, 180) { x, y ->
            when {
                y < 25 -> teal
                y in 40..100 && x in 15..75 -> 0xFFB0B0B0.toInt()
                y in 108..112 && x in 5..80 -> white
                y in 118..124 && x in 5..40 -> white
                else -> 0xFF101010.toInt()
            }
        }, 90, 180))
        // the price shows or not; in view or not
        assertEquals(true to true, PageShot.priceReady("""{"price":true,"inView":true,"title":true}"""))
        assertEquals(false to false, PageShot.priceReady("""{"price":false,"inView":false,"title":false}"""))
        assertEquals(true to true, PageShot.priceReady(null))
        assertTrue(PageShot.PRICE_WAIT_MS in 6_000L..9_000L)
        assertTrue(PageShot.PRICE_READY.contains("inView"))
        assertTrue(PageShot.TO_PRODUCT.contains("PRICE"))
    }

    @Test
    fun ag1_pt20_croma_pageTextCard_whenNoPictureComesOut_labelledInItsCaption() {
        val blocks = PageTextCard.blocks("Croma", "Apple iPhone 17 Pro Max (256GB, Cosmic Orange)", "₹1,32,990", "https://www.croma.com/apple-iphone-17-pro-max/p/316011")
        assertTrue(blocks.first().text.startsWith("Page text"))
        assertEquals(listOf(1, 2, 3, 4, 5), blocks.map { it.size })
        assertTrue(PageTextCard.blocks("Croma", "", "", "").isEmpty())
        val name = PageTextCard.fileName("croma", "20261222_101500")
        assertEquals("Maya_pagetext_croma_20261222_101500.jpg", name)
        assertTrue(PageTextCard.isCard(name))
        assertFalse(PageTextCard.isCard("Maya_page_croma_1.jpg"))
        assertTrue(ShareIntent.validName(name))
        val t = PriceTable().apply { put(PriceTable.Row("Croma", "Apple iPhone 17 Pro Max (256GB)", "₹1,32,990", "https://www.croma.com/x/p/316011")) }
        val d = mapOf(LiteScreen.norm("Croma") to ProductReport.Detail("croma", "Croma", "https://www.croma.com/x/p/316011", null, name, false))
        assertEquals(listOf(name to "Croma – Rs 1,32,990 (page text)"), ProductReport.shots(t, d))
    }

    // ------------------------------------------------------------------ 3. Apple: its buy page, whatever the user typed

    @Test
    fun ag1_pt20_apple_typedModelReadAgainstTheLine_andPricesNearTheName() {
        assertEquals("iPhone 17 Pro", Clarify.typedModel("17 Pro", "iPhone 17"))
        assertEquals("iPhone 17 Pro Max", Clarify.typedModel("pro max", "iPhone 17"))
        assertEquals("iPhone 17 Pro", Clarify.typedModel("iphone 17 pro", "iPhone 17"))
        assertEquals("Galaxy S25 Ultra", Clarify.typedModel("s25 ultra", "Galaxy S25"))
        assertEquals("the blue one", Clarify.typedModel("the blue one", "iPhone 17"))
        assertEquals("256 GB", Clarify.typedSize("256"))
        assertEquals("1 TB", Clarify.typedSize("1tb"))
        assertEquals("https://www.apple.com/in/shop/buy-iphone/iphone-17-pro", AppleStore.buyUrl(Clarify.typedModel("17 Pro", "iPhone 17")))
        // a price written after the model's size, not tied to its name by the page's order: found after the name
        val page = "iPhone 17 Pro 256GB From ₹134900.00 or ₹22483.00/mo. iPhone 17 Pro Max From ₹149900.00"
        assertEquals(134_900L, AppleStore.near(page, "iPhone 17 Pro"))
        assertEquals(149_900L, AppleStore.near(page, "iPhone 17 Pro Max"))
        assertEquals("₹1,34,900", AppleStore.prices(page, "iPhone 17 Pro", null).start)
        assertEquals("MacBook Pro", AppleStore.macModel("MacBook Pro M5 48GB 1TB"))
        assertEquals("iPad Air", AppleStore.macModel("ipad air 11"))
        assertNull(AppleStore.macModel("iPhone 17"))
    }

    @Test
    fun ag1_pt20_run_questionsBeforeAnyBrowser_withProAndProMax_typedAnswer_thenApplesBuyPage() {
        val p = Phone(ArrayDeque(listOf("ANSWER (typed by the user): \u201c17 Pro\u201d", "ANSWER: \u201c256 GB\u201d")))
        val q = ArrayDeque(listOf("""{"action":"search_store","store":"Apple Store"}"""))
        val events = mutableListOf<JSONObject>()
        val agent = LiteAgent("s", { q.removeFirstOrNull() ?: """{"action":"done","answer":"Here is the table."}""" },
            p::tool, { events += it }, { false }, maxSteps = 20, cloud = true, planner = { PlannerTest.IPHONE_PLAN }, plannerName = "test/planner")
        agent.run("Find the price of iPhone 17 across leading stores", "")
        val names = p.calls.map { it.first }
        val firstAsk = names.indexOf("ask")
        assertTrue(names.toString(), firstAsk > 0)
        // nothing opened on the screen before the question: the lookup was silent
        assertFalse(names.toString(), names.take(firstAsk).contains("web_open"))
        assertTrue(names.take(firstAsk).contains("web_lookup"))
        val asks = p.calls.filter { it.first == "ask" }.map { it.second }
        assertEquals("[\"iPhone 17e\",\"iPhone 17\",\"iPhone Air\",\"iPhone 17 Pro\",\"iPhone 17 Pro Max\",\"Other (type it)\"]",
            asks[0].getJSONArray("options").toString())
        // the typed "17 Pro" is the iPhone 17 Pro; its sizes from Apple's page for it, read silently
        assertEquals("Which storage for the iPhone 17 Pro?", asks[1].getString("question"))
        assertEquals("[\"256 GB\",\"512 GB\",\"1 TB\",\"Other (type it)\"]", asks[1].getJSONArray("options").toString())
        assertEquals("iPhone 17 Pro 256GB", agent.searchQuery)
        // Apple: its buy page for the model, its 256 GB price
        assertTrue(p.calls.any { it.first == "web_open" && it.second.getString("url") == "https://www.apple.com/in/shop/buy-iphone/iphone-17-pro" })
        val apple = agent.priceTable.all.first { it.store == "Apple Store" }
        assertEquals("₹1,34,900", apple.price)
        assertEquals(true, apple.exact)
        assertEquals("https://www.apple.com/in/shop/buy-iphone/iphone-17-pro", apple.link)
    }

    // ------------------------------------------------------------------ 4. the clarify question's models

    @Test
    fun ag1_pt20_lineup_modelsFromTheBrandsPage_mergedWithPricedCards_otherAlwaysThere() {
        val models = Lineup.models(listOf(APPLE_LINEUP), "iPhone 17")
        assertEquals(listOf("iPhone 17 Pro", "iPhone 17 Pro Max", "iPhone Air", "iPhone 17", "iPhone 17e"), models)
        // the buy page priced only three of them: the lineup's names still show, in the line's order
        val cards = AppleStore.cards(APPLE_BUY_LANDING, "https://www.apple.com/in/shop/buy-iphone", null)
        assertEquals(listOf("iPhone 17e", "iPhone 17", "iPhone Air", "iPhone 17 Pro", "iPhone 17 Pro Max"), Clarify.merged(cards, models, "iPhone 17"))
        val plan = Planner.parse(PlannerTest.IPHONE_PLAN)!!
        val c = Clarify(plan, PlannerTest.IPHONE_TASK, cards, models)
        val q1 = c.next()!!
        assertEquals(6, q1.options.size)
        assertEquals(Clarify.OTHER, q1.options.last())
        // "Other (type it)": the same question again, for typed words; then the typed model
        c.answer(Clarify.OTHER)
        val again = c.next()!!
        assertEquals("variant", again.kind)
        assertTrue(again.text, again.text.startsWith("Type the iPhone 17"))
        assertFalse(again.options.contains(Clarify.OTHER))
        c.answer("pro max")
        assertEquals("iPhone 17 Pro Max", c.model)
        assertEquals(listOf("Which iPhone 17?" to "iPhone 17 Pro Max"), c.chosen)
    }

    @Test
    fun ag1_pt20_lineup_pageWordsAndStoreCards() {
        val html = """<html><head><script>var x="iPhone 15 Pro";</script><style>.a{}</style></head><body>
<a aria-label="iPhone 17 Pro">x</a><p>Apple iPhone 17 (256 GB) &ndash; Lavender &#8377;82,900</p><!-- iPhone 14 -->
<p>Silicone Case for iPhone 17 Pro &#x20B9;4,900</p><p>Apple iPhone 17 Pro (512 GB) ₹1,54,900.00</p></body></html>"""
        val text = Lineup.text(html)
        assertFalse(text, text.contains("iPhone 15"))
        assertFalse(text, text.contains("iPhone 14"))
        assertTrue(text, text.contains("₹82,900"))
        assertTrue(text, text.contains("iPhone 17 Pro"))
        val cards = Lineup.cards(text, "https://www.amazon.in/s?k=iphone+17")
        assertEquals(listOf("iPhone 17 (256 GB) - Lavender" to "₹82,900", "iPhone 17 Pro (512 GB)" to "₹1,54,900"), cards.map { it.title to it.price })
        assertEquals("https://www.apple.com/in/iphone/", Lineup.lineupUrl("iPhone 17"))
        assertNull(Lineup.lineupUrl("16 GB DDR4 laptop RAM"))
        assertEquals(listOf("256 GB", "512 GB", "1 TB"), Lineup.sizes(listOf(PhoneTest19bResearchTest.APPLE_PRO_PAGE.replace("[7] radio \"", "iPhone 17 Pro ")), "iPhone 17 Pro"))
        val pages = Lineup.pages("""{"pages":[{"url":"https://a","text":"x"},{"url":"https://b","text":""}]}""")
        assertEquals(listOf(Lineup.Page("https://a", "x")), pages)
        assertTrue(Lineup.pages("ok").isEmpty())
        assertTrue(Lineup.CAP_MS <= 10_000L)
    }

    // ------------------------------------------------------------------ 5. the log and the research log

    @Test
    fun ag1_pt20_researchLog_storeByStore_withTheFinalRow() {
        var t = 1000L
        val log = ResearchLog("Find the price of iPhone 17", { t++ })
        assertTrue(log.isEmpty)
        log.tried("croma", "https://www.croma.com/searchB?q=iPhone%2017")
        log.tried("croma", "https://www.croma.com/searchB?q=iPhone%2017") // (once)
        log.tried("croma", "https://www.croma.com/apple-iphone-17-pro-max/p/316011")
        log.finalUrl("croma", "https://www.croma.com/apple-iphone-17-pro-max/p/316011")
        log.price("croma", "₹1,32,990")
        log.capture("croma", "page text card (Maya_pagetext_croma_1.jpg): blank")
        log.note("croma", "page check: it showed no price")
        val table = PriceTable().apply { put(PriceTable.Row("Croma", "x", "₹1,32,990", "https://www.croma.com/apple-iphone-17-pro-max/p/316011")) }
        val text = log.text(table)
        assertTrue(text, text.contains("== Croma\n  tried 1: https://www.croma.com/searchB?q=iPhone%2017\n  tried 2: https://www.croma.com/apple-iphone-17-pro-max/p/316011\n"))
        assertTrue(text, text.contains("  price text: ₹1,32,990\n  capture: page text card (Maya_pagetext_croma_1.jpg): blank\n  note: page check: it showed no price\n"))
        assertTrue(text, text.contains("  row: ₹1,32,990 – https://www.croma.com/apple-iphone-17-pro-max/p/316011"))
        assertFalse(log.isEmpty)
    }

    @Test
    fun ag1_pt20_checkScript_readsMoreWordsWhenAsked() {
        assertTrue(PageCheck.script(30_000).contains("})(30000)"))
        assertTrue(PageCheck.script(99_999).contains("})(" + PageCheck.MAX_TEXT_LONG + ")"))
        assertTrue(PageCheck.SCRIPT.contains("})(" + PageCheck.MAX_TEXT + ")"))
        assertNotNull(PageCheck.parse(JSONObject().put("url", "https://x").put("text", "₹1").toString()))
    }

    companion object {
        private const val HOME = "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Clock\" @100,100"

        const val FK_PRODUCT = "https://www.flipkart.com/apple-iphone-17-pro-deep-blue-256-gb/p/itm123abc?pid=MOBH17PRO"

        const val FK_CLUSTER_CARD = """<div data-id="MOBH17PRO"><a class="CGtC98" href="/tyy/4io/~cs-abc123/pr?sid=tyy%2C4io&amp;marketplace=FLIPKART"><img alt="Apple iPhone 17 Pro (Deep Blue, 256 GB)"><div class="KzDlHZ">Apple iPhone 17 Pro (Deep Blue, 256 GB)</div><div class="Nx9bqj">₹1,30,900</div></a></div>"""

        const val FK_PRODUCT_CARD = """<div data-id="MOBH17PRO"><a class="CGtC98" href="/apple-iphone-17-pro-deep-blue-256-gb/p/itm123abc?pid=MOBH17PRO&amp;lid=LST1"><img alt="Apple iPhone 17 Pro (Deep Blue, 256 GB)"><div class="KzDlHZ">Apple iPhone 17 Pro (Deep Blue, 256 GB)</div><div class="Nx9bqj">₹1,30,900</div></a></div>"""

        /** apple.com/in/iphone's words (the lineup page). */
        const val APPLE_LINEUP = "iPhone Explore the lineup. iPhone 17 Pro and iPhone 17 Pro Max Innovative design. iPhone Air The thinnest iPhone ever. " +
            "iPhone 17 Magichromatic. iPhone 17e Affordable. iPhone 16 Amazing performance. Compare all models."

        /** apple.com/in/shop/buy-iphone's words: the Pro's tile without its price in a form Maya ties to it. */
        const val APPLE_BUY_LANDING = "Shop iPhone iPhone Air From ₹119900.00 iPhone 17 From ₹82900.00 iPhone 17e From ₹59900.00"
    }
}
