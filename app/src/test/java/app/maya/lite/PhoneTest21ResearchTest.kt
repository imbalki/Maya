package app.maya.lite

import app.maya.approvals.ApprovalAlertState
import app.maya.run.RunStop
import app.maya.web.Lineup
import app.maya.web.PageCheck
import app.maya.web.PageShot
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phone test 21 (Narzo 20, "Find the price of iPhone 17 across leading stores and send the report to big friend"):
 * the planner's two questions were done within about 20 s with no card in sight and Maya searched for "iPhone 17
 * 512 GB" (both picks the cards' second button); "Which iPhone 17?" offered the iPhone SE and no Pro Max; the log and
 * the rows disagreed (Amazon, Reliance, Apple); Croma's picture was black on WhatsApp; Flipkart "not found" with no
 * reason.
 */
class PhoneTest21ResearchTest {
    // ------------------------------------------------------------------ 1. the planner's questions

    @Test
    fun ag1_pt21_planAsk_onlyTheUsersOwnAnswerCounts() {
        assertEquals(PlanAsk.Kind.ANSWER, PlanAsk.kind("ANSWER: \u201ciPhone 17\u201d", 9_000))
        assertEquals(PlanAsk.Kind.ANSWER, PlanAsk.kind("ANSWER (typed by the user): \u201c17 pro\u201d", 4_000))
        // an answer before anyone could read the card: asked again
        assertEquals(PlanAsk.Kind.TOO_FAST, PlanAsk.kind("ANSWER: \u201ciPhone 17\u201d", 300))
        assertEquals(PlanAsk.Kind.ANSWER, PlanAsk.kind("ANSWER: \u201ciPhone 17\u201d", 300, 0))
        assertEquals(PlanAsk.Kind.SKIPPED, PlanAsk.kind("NO ANSWER: the user closed the question. Don't guess.", 5_000))
        assertEquals(PlanAsk.Kind.STOPPED, PlanAsk.kind(RunStop.STOPPED, 5_000))
        assertEquals(PlanAsk.Kind.CAPPED, PlanAsk.kind(ApprovalAlertState.CAP_PREFIX + ": the user didn't answer", 600_000))
        // anything else is never "going on with the request as it is"
        assertEquals(PlanAsk.Kind.NOT_SHOWN, PlanAsk.kind("ERROR: the card couldn't be shown", 100))
        assertEquals(PlanAsk.Kind.NOT_SHOWN, PlanAsk.kind("NO ANSWER: the question was taken down before the user answered.", 100))
        assertEquals(PlanAsk.Kind.NOT_SHOWN, PlanAsk.kind("", 100))
        val line = PlanAsk.logLine("Which iPhone 17?", 6, "ANSWER: \u201ciPhone 17\u201d", 12_300)
        assertEquals("asked \"Which iPhone 17?\" (6 options): answer \"iPhone 17\" after 12.3 s", line)
    }

    @Test
    fun ap1_pt21_overlay_aTapAsItAppears_isNotAnAnswer() {
        assertFalse(ApprovalAlertState.tapCounts(0))
        assertFalse(ApprovalAlertState.tapCounts(ApprovalAlertState.TAP_GUARD_MS - 1))
        assertTrue(ApprovalAlertState.tapCounts(ApprovalAlertState.TAP_GUARD_MS))
        assertTrue(ApprovalAlertState.tapCounts(12_000))
    }

    private class Phone(val answers: ArrayDeque<String> = ArrayDeque(), val clock: LongArray = longArrayOf(0), val askTakes: ArrayDeque<Long> = ArrayDeque()) {
        var url = ""
        val calls = mutableListOf<Pair<String, JSONObject>>()
        fun names() = calls.map { it.first }
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            return when (n) {
                "read_screen" -> HOME
                "web_open" -> {
                    url = a.getString("url")
                    "Page: p\nURL: $url\n\nresults"
                }
                "web_read" -> "Page: p\nURL: $url\n\nresults"
                "web_products" -> JSONObject().put("url", url).put("title", "Search results").put("cards", JSONArray()).toString()
                "web_lookup" -> lookup(a.getJSONArray("urls"), a.optBoolean("links"))
                "web_check" -> check()
                "web_page_info" -> if (url.contains("/p/itm")) JSONObject().put("url", url)
                    .put("html", "<h1>Apple iPhone 17 (Black, 256 GB)</h1><div data-maya=\"price\">₹82,900</div>").toString() else "ok"
                "web_shot" -> "Took a picture of the page in Maya's browser (capture: drawn, file checked). share name: Maya_page_" +
                    a.getString("store").replace(" ", "") + "_1.jpg"
                "ask" -> {
                    clock[0] += askTakes.removeFirstOrNull() ?: 5_000L
                    answers.removeFirstOrNull() ?: "NO ANSWER: the user closed the question. Don't guess."
                }
                else -> "ok"
            }
        }

        private fun check(): String = if (url.contains("/p/itm")) JSONObject().put("url", url).put("canonical", FK_PRODUCT)
            .put("title", "Apple iPhone 17 (Black, 256 GB)").put("h1", "Apple iPhone 17 (Black, 256 GB)")
            .put("text", "Apple iPhone 17 (Black, 256 GB) ₹82,900").toString() else "ok"

        private fun lookup(urls: JSONArray, links: Boolean): String {
            val pages = JSONArray()
            for (i in 0 until urls.length()) {
                val u = urls.getString(i)
                when {
                    u == "https://www.apple.com/in/iphone/" -> pages.put(JSONObject().put("url", u).put("text", LINEUP_WITH_SE))
                    links && u.contains("flipkart.com/search") -> pages.put(JSONObject().put("url", u).put("text", "results")
                        .put("links", JSONArray(Lineup.productLinks(FK_SEARCH_HTML, u).map { JSONArray().put(it.first).put(it.second) })))
                }
            }
            return JSONObject().put("pages", pages).toString()
        }
    }

    private fun agent(p: Phone, model: ArrayDeque<String>, minReadMs: Long = 0L, events: MutableList<JSONObject> = mutableListOf(),
                      plan: String = PlannerTest.IPHONE_PLAN): LiteAgent =
        LiteAgent("s", { model.removeFirstOrNull() ?: """{"action":"done","answer":"Here is the table."}""" }, p::tool, { events += it },
            { false }, maxSteps = 20, cloud = true, planner = { plan }, plannerName = "test/planner", now = { p.clock[0] }, minReadMs = minReadMs)

    @Test
    fun ag1_pt21_run_aCardThatCantBeShown_endsBeforeAnySearch_neverGoesOnWithAGuess() {
        val p = Phone(ArrayDeque(listOf("ERROR: Maya's bubble isn't running.")))
        val events = mutableListOf<JSONObject>()
        val model = ArrayDeque(listOf("""{"action":"search_store","store":"Amazon","query":"iPhone 17 512GB"}"""))
        val a = agent(p, model, events = events)
        a.run(PlannerTest.IPHONE_TASK, "")
        assertFalse(p.names().toString(), p.names().contains("web_open"))
        assertEquals(1, model.size) // the step model was never asked
        val result = events.last { it.getString("type") == "result" }.getString("result")
        assertTrue(result, result.startsWith("I couldn't show you my question (\"Which iPhone 17?\"), so I stopped before searching any store"))
        assertTrue(a.planAnswers.isEmpty())
        assertTrue(a.researchLog.text().contains("asked \"Which iPhone 17?\" (6 options): not shown: ERROR: Maya's bubble isn't running."))
    }

    @Test
    fun ag1_pt21_run_answersBeforeTheCardCouldBeRead_areAskedAgain_thenTheUsersOwnPicks() {
        // the first two "answers" came 0.2 s after the card went up (a stray tap); then the user's own picks
        val p = Phone(ArrayDeque(listOf("ANSWER: \u201ciPhone 17\u201d", "ANSWER: \u201ciPhone 17 Pro\u201d", "ANSWER: \u201c256 GB\u201d")),
            askTakes = ArrayDeque(listOf(200L, 6_000L, 4_000L)))
        val events = mutableListOf<JSONObject>()
        val a = agent(p, ArrayDeque(), minReadMs = PlanAsk.MIN_READ_MS, events = events)
        a.run(PlannerTest.IPHONE_TASK, "")
        val asks = p.calls.filter { it.first == "ask" }.map { it.second.getString("question") }
        assertEquals(listOf("Which iPhone 17?", "Which iPhone 17?", "Which storage for the iPhone 17 Pro?"), asks)
        assertEquals("iPhone 17 Pro 256GB", a.searchQuery)
        val steps = events.filter { it.getString("type") == "maya_step" }.map { it.getString("text") }
        assertTrue(steps.toString(), steps.contains("That answer came before the question could be read, so I'm asking again: Which iPhone 17?"))
        assertTrue(steps.toString(), steps.contains("You chose: iPhone 17 Pro"))
        assertTrue(a.researchLog.text().contains("too fast to be read, asked again after 0.2 s"))
    }

    @Test
    fun ag1_pt21_run_skipIsTheUsersOwn_goesOnWithTheRequest_andSaysSo() {
        val p = Phone()
        val events = mutableListOf<JSONObject>()
        agent(p, ArrayDeque(), events = events).run(PlannerTest.IPHONE_TASK, "")
        val steps = events.filter { it.getString("type") == "maya_step" }.map { it.getString("text") }
        assertTrue(steps.toString(), steps.any { it.startsWith("You skipped \"Which iPhone 17?\"") })
        assertEquals(1, p.names().count { it == "ask" })
    }

    // ------------------------------------------------------------------ 2. the line's own models

    @Test
    fun ag1_pt21_lineup_namedFamilyOnly_noSE_withProMax() {
        assertTrue(Lineup.sameLine("iPhone 17 Pro Max", "iPhone 17"))
        assertTrue(Lineup.sameLine("iPhone Air", "iPhone 17"))
        assertFalse(Lineup.sameLine("iPhone SE", "iPhone 17"))
        assertFalse(Lineup.sameLine("iPhone 16e", "iPhone 17"))
        assertFalse(Lineup.sameLine("Galaxy S25", "iPhone 17"))
        assertEquals(listOf("iPhone 17e", "iPhone 17", "iPhone Air", "iPhone 17 Pro", "iPhone 17 Pro Max"), Lineup.family(listOf(LINEUP_WITH_SE), "iPhone 17"))
        assertTrue(Lineup.family(listOf("iPhone 17 is here"), "iPhone 17").isEmpty()) // (one model: the stores' pages decide)
        // the question: the family from the lineup page, SE never, Pro Max always, Other last
        val c = Clarify(Planner.parse(PlannerTest.IPHONE_PLAN)!!, PlannerTest.IPHONE_TASK, emptyList(),
            listOf("iPhone SE", "iPhone 17 Pro", "iPhone 17", "iPhone Air", "iPhone 17 Pro Max", "iPhone 17e"))
        assertEquals(listOf("iPhone 17e", "iPhone 17", "iPhone Air", "iPhone 17 Pro", "iPhone 17 Pro Max", Clarify.OTHER), c.next()!!.options)
        // store titles naming an SE never make it an option either
        val cards = listOf(app.maya.web.ProductCards.Card("Apple iPhone SE (64 GB)", "₹29,900", "https://x/1"),
            app.maya.web.ProductCards.Card("Apple iPhone 17 (256 GB)", "₹82,900", "https://x/2"))
        assertEquals(listOf("iPhone 17"), Clarify.models(cards, "iPhone 17"))
    }

    @Test
    fun ag1_pt21_run_whichIphone17_offersTheLineupPagesFamily() {
        val p = Phone(ArrayDeque(listOf("ANSWER: \u201ciPhone 17\u201d", "ANSWER: \u201c256 GB\u201d")))
        agent(p, ArrayDeque()).run(PlannerTest.IPHONE_TASK, "")
        val first = p.calls.first { it.first == "ask" }.second
        assertEquals("[\"iPhone 17e\",\"iPhone 17\",\"iPhone Air\",\"iPhone 17 Pro\",\"iPhone 17 Pro Max\",\"Other (type it)\"]",
            first.getJSONArray("options").toString())
    }

    // ------------------------------------------------------------------ 3. rows from Maya's own checks only

    @Test
    fun ag1_pt21_verdict_onlyANewerPickReplacesIt() {
        assertTrue(StoreVerdict.keeps(StoreVerdict.Verdict.NO_MATCH, false))
        assertTrue(StoreVerdict.keeps(StoreVerdict.Verdict.PAGE_FAILED, false))
        assertTrue(StoreVerdict.keeps(StoreVerdict.Verdict.VERIFIED, false))
        assertFalse(StoreVerdict.keeps(StoreVerdict.Verdict.NO_MATCH, true))
        assertFalse(StoreVerdict.keeps(null, false))
        assertEquals(PriceTable.NOT_FOUND, StoreVerdict.note(StoreVerdict.Verdict.NO_MATCH))
    }

    @Test
    fun ag1_pt21_run_noMatchOnAmazon_theModelsPriceAndStatus_neverReplaceIt_flipkartFoundByItsProductLinks() {
        val p = Phone()
        val model = ArrayDeque(listOf(
            """{"action":"search_store","store":"Amazon"}""",
            // the model adds a price it saw elsewhere, then another status: Maya's own check stands
            """{"action":"add_row","store":"Amazon","product":"Apple iPhone 17 Pro","price":"₹1,19,990"}""",
            """{"action":"add_row","store":"Amazon","status":"page didn't load"}""",
            """{"action":"search_store","store":"Flipkart"}""",
        ))
        val a = agent(p, model, plan = EXACT_PLAN)
        a.run("Find the price of iPhone 17 256GB on Amazon and Flipkart and make a table", "")
        val rows = a.priceTable.all
        val amazon = rows.first { it.store == "Amazon" }
        assertFalse(amazon.found)
        assertEquals(PriceTable.NOT_FOUND, amazon.note)
        val log = a.researchLog.text()
        assertTrue(log, log.contains("no matching product on its search page (read 3 times): the page (\"Search results\" https://www.amazon.in/"))
        assertTrue(log, log.contains("the model's row (₹1,19,990) not used: its search page listed no matching product"))
        assertFalse(log, log.contains("warning: the row's price"))
        // Flipkart: its cards gave nothing; the exact variant's search, then its product page links: the row from that page
        assertTrue(p.calls.any { it.first == "web_open" && it.second.getString("url") ==
            "https://www.flipkart.com/search?q=Apple+iPhone+17+256+GB&marketplace=FLIPKART" })
        val fk = rows.first { it.store == "Flipkart" }
        assertEquals(log + rows, "₹82,900", fk.price)
        assertEquals(FK_PRODUCT, fk.link)
        assertEquals(true, fk.exact)
        assertTrue(log, log.contains("first search: the page (\"Search results\""))
        assertTrue(log, log.contains("4 product page links, 2 for \"iPhone 17 256GB\""))
    }

    @Test
    fun ag1_pt21_pageCheck_acceptsFromPrices_andSaysWhenOnlyThePriceIsMissing() {
        val apple = PageCheck.Check("https://www.apple.com/in/shop/buy-iphone/iphone-17", "", "", "Buy iPhone 17", "Buy iPhone 17", "iPhone 17 From ₹82,900.00")
        assertTrue(PageCheck.loaded(apple))
        assertTrue(PageCheck.loaded(apple.copy(text = "iPhone 17 From ₹\u00a082,900.00")))
        val none = apple.copy(text = "iPhone 17 Choose your model")
        assertTrue(PageCheck.noPrice(none))
        assertFalse(PageCheck.noPrice(apple.copy(title = "Something went wrong", text = "")))
        assertTrue(PageCheck.productPage("https://www.flipkart.com/apple-iphone-17-black-256-gb/p/itm1234567890ab?pid=X"))
        assertFalse(PageCheck.productPage("https://www.flipkart.com/search?q=iphone"))
    }

    @Test
    fun ag1_pt21_researchLog_aRowWithAPriceNeverRead_isSaidPlainly() {
        val t = PriceTable()
        t.put(PriceTable.Row("Amazon", "x", "₹1,19,990", "https://www.amazon.in/dp/B0X"))
        val log = ResearchLog("t", { 0L })
        log.note("amazon", "no matching product")
        assertTrue(log.text(t).contains("warning: the row's price wasn't read from a checked page"))
        log.price("amazon", "₹1,19,990")
        assertFalse(log.text(t).contains("warning"))
    }

    // ------------------------------------------------------------------ 4. the saved picture itself

    @Test
    fun ag1_pt21_savedPicture_mostlyBlack_isRejected() {
        val w = 10
        val h = 10
        val black = IntArray(w * h) { 0xFF000000.toInt() }
        assertTrue(PageShot.mostlyBlack(black, w, h))
        // a dark page with its words and picture (Croma's own dark theme) is a picture
        val page = IntArray(w * h) { i -> if (i % 5 == 0) 0xFFFFFFFF.toInt() else 0xFF101010.toInt() }
        assertFalse(PageShot.mostlyBlack(page, w, h))
        // 91 of 100 near black (a masking box over most of the page): rejected
        val boxed = IntArray(w * h) { i -> if (i < 91) 0xFF050505.toInt() else 0xFFFFFFFF.toInt() }
        assertTrue(PageShot.mostlyBlack(boxed, w, h))
        assertTrue(PageShot.mostlyBlack(IntArray(0), 0, 0))
        assertTrue(PageShot.softwareFirst("croma"))
        assertTrue(PageShot.softwareFirst("Croma"))
        assertFalse(PageShot.softwareFirst("amazon"))
    }

    // ------------------------------------------------------------------ 5. Flipkart

    @Test
    fun ag1_pt21_flipkart_exactVariantSearch_andProductLinks() {
        assertEquals("https://www.flipkart.com/search?q=Apple+iPhone+17+256+GB&marketplace=FLIPKART", StoreResearch.flipkartUrl("iPhone 17 256GB"))
        assertEquals("https://www.flipkart.com/search?q=Samsung+Galaxy+S25+512+GB&marketplace=FLIPKART", StoreResearch.flipkartUrl("Galaxy S25 512GB"))
        assertNull(StoreResearch.flipkartUrl(" "))
        val links = Lineup.productLinks(FK_SEARCH_HTML, "https://www.flipkart.com/search?q=x")
        assertEquals(4, links.size) // (the search and help links are no product pages)
        val picks = StoreResearch.productPicks(links, "iPhone 17 256GB")
        // the 17 itself (never the 17 Pro, never a case), the exact size first
        assertEquals(listOf("Apple iPhone 17 (Black, 256 GB)", "Apple iPhone 17 (Lavender, 512 GB)"), picks.map { it.card.title })
        assertTrue(picks[0].match.exact)
        assertEquals("https://www.flipkart.com/apple-iphone-17-black-256-gb/p/itm1234567890ab?pid=MOBH1&lid=L1", picks[0].card.href)
        assertEquals("the page (\"r\" https://f/s) gave no product cards", StoreResearch.whyNone(app.maya.web.ProductCards.Page("https://f/s", "r", emptyList()), "q"))
    }

    companion object {
        private const val HOME = "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Clock\" @100,100"

        const val LINEUP_WITH_SE = "iPhone Explore the lineup. iPhone 17 Pro and iPhone 17 Pro Max Innovative design. iPhone Air The thinnest. " +
            "iPhone 17 Magichromatic. iPhone 17e Affordable. iPhone SE Still here. iPhone 16 Amazing performance."

        const val FK_PRODUCT = "https://www.flipkart.com/apple-iphone-17-black-256-gb/p/itm1234567890ab"

        const val EXACT_PLAN = """{"job":"shopping","entities":{"product":"iPhone 17 256GB","stores":["Amazon","Flipkart"]},"gaps":[],
"plan":{"steps":["Search Amazon","Search Flipkart","Make the table"],"done":"both stores searched, one row each"}}"""

        val FK_SEARCH_HTML = """<div><a href="/apple-iphone-17-pro-silver-256-gb/p/itmaaaa1111bbbb?pid=MOBH2"><div>Apple iPhone 17 Pro (Silver, 256 GB)</div></a>
<a href="/apple-iphone-17-black-256-gb/p/itm1234567890ab?pid=MOBH1&amp;lid=L1"><div>Apple iPhone 17 (Black, 256 GB)</div></a>
<a href="https://www.flipkart.com/apple-iphone-17-lavender-512-gb/p/itmcccc2222dddd">Apple iPhone 17 (Lavender, 512 GB)</a>
<a href="/spigen-case-iphone-17/p/itmeeee3333ffff">Spigen case for iPhone 17</a>
<a href="/search?q=iphone+17">iPhone 17 results</a><a href="/helpcentre">Help Centre</a></div>"""
    }
}
