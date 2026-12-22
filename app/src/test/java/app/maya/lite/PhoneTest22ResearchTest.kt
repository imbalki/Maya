package app.maya.lite

import app.maya.web.PageShot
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
 * AG-1, phone test 22 ("Find the price of iPhone 17 across leading stores and send the report to big friend", DeepSeek
 * Flash via OpenRouter): tries 2 and 3 said "The plan couldn't be read" and asked nothing; without answers the rows
 * were called "exact"; Croma's picture was black; Apple's row and picture showed different prices; Flipkart's link
 * opened its E002 error page.
 */
class PhoneTest22ResearchTest {
    // ------------------------------------------------------------------ 1. the planner's answer, however written

    private fun assertPlan(answer: String) {
        val p = Planner.parse(answer)
        assertNotNull(answer, p)
        assertEquals(answer, Planner.Job.SHOPPING, p!!.job)
        assertEquals(answer, "iPhone 17", p.product)
        assertEquals(answer, "variant", p.gaps.firstOrNull()?.kind)
    }

    @Test
    fun ag1_pt22_planJson_fencedUnfencedTrailingTextSingleQuotesTrailingCommas() {
        val plain = """{"job":"shopping","entities":{"product":"iPhone 17"},"gaps":[{"kind":"variant","question":"Which iPhone 17?","options":["iPhone 17","iPhone 17 Pro"]}]}"""
        assertPlan("```json\n$plain\n```")
        assertPlan("```\n$plain\n```\nThat's the plan.")
        assertPlan(plain)
        // words before and after, braces in them too
        assertPlan("Sure {here} is the plan: $plain Let me know {if} it works.")
        // single quotes, trailing commas, a comment, Python's None
        assertPlan("""{'job': 'shopping', 'entities': {'product': 'iPhone 17', 'app': None,}, // the product
            'gaps': [{'kind': 'variant', 'question': "Which iPhone 17's model?", 'options': ['iPhone 17', 'iPhone 17 Pro',],},],}""")
        // unquoted keys
        assertPlan("""{job: "shopping", entities: {product: "iPhone 17"}, gaps: [{kind: "variant", question: "Which?", options: ["a", "b"]}]}""")
        // a cut-off answer
        assertPlan("""{"job":"shopping","entities":{"product":"iPhone 17"},"gaps":[{"kind":"variant","question":"Which iPhone 17?","options":["iPhone 17","iPhone 17 Pro"""")
        // an unclosed fence
        assertPlan("```json\n$plain")
    }

    @Test
    fun ag1_pt22_planJson_toolCallWrappers() {
        // DeepSeek's DSML, with the plan's parts as parameters (JSON strings among them)
        assertPlan("<｜DSML｜function_calls><｜DSML｜invoke name=\"plan\"><｜DSML｜parameter name=\"job\" string=\"true\">shopping</｜DSML｜parameter>" +
            "<｜DSML｜parameter name=\"entities\" string=\"true\">{\"product\":\"iPhone 17\"}</｜DSML｜parameter>" +
            "<｜DSML｜parameter name=\"gaps\" string=\"false\">[{\"kind\":\"variant\",\"question\":\"Which iPhone 17?\",\"options\":[\"iPhone 17\",\"iPhone 17 Pro\"]}]</｜DSML｜parameter>" +
            "</｜DSML｜invoke></｜DSML｜function_calls>")
        // <tool_call> with arguments as a JSON string
        val args = JSONObject().put("job", "shopping").put("entities", JSONObject().put("product", "iPhone 17"))
            .put("gaps", JSONArray().put(JSONObject().put("kind", "variant").put("question", "Which?").put("options", JSONArray().put("a").put("b"))))
        assertPlan("<tool_call>" + JSONObject().put("name", "make_plan").put("arguments", args.toString()) + "</tool_call>")
        // OpenAI-style JSON as text, and the plan one level down
        assertPlan(JSONObject().put("tool_calls", JSONArray().put(JSONObject().put("function", JSONObject().put("name", "plan").put("arguments", args.toString())))).toString())
        assertPlan(JSONObject().put("result", args).toString())
        // still nothing to read
        assertNull(Planner.parse("I'll search the stores now."))
        assertNull(Planner.parse("{\"answer\":\"hi\"}"))
    }

    @Test
    fun ag1_pt22_strictRetry_saysJsonOnly() {
        val m = Planner.strictMessages(PlannerTest.IPHONE_TASK, "")
        assertTrue(m[0].second.endsWith(Planner.STRICT))
        assertTrue(m[1].second.contains("Task: " + PlannerTest.IPHONE_TASK))
        assertTrue(m[1].second.endsWith(Planner.STRICT))
    }

    // ------------------------------------------------------------------ 1b. Maya's own plan when the planner's can't be read

    @Test
    fun ag1_pt22_fallback_shoppingForAKnownLine_stillAsksModelAndStorage() {
        val p = Planner.fallback(PlannerTest.IPHONE_TASK)
        assertEquals(Planner.Job.SHOPPING, p.job)
        assertEquals("iPhone 17", p.product)
        assertEquals("big friend", p.contact)
        assertEquals(listOf("Amazon", "Flipkart", "Croma", "Reliance Digital", "Apple Store"), p.stores)
        assertEquals(listOf("variant", "storage"), p.gaps.map { it.kind })
        assertEquals(listOf("iPhone 17", "iPhone Air", "iPhone 17 Pro", "iPhone 17 Pro Max"), p.gaps[0].options)
        assertEquals(listOf("256 GB", "512 GB", "1 TB"), p.gaps[1].options)
        assertTrue(p.done, p.done.contains("sent to big friend"))
        // other lines; exact requests ask nothing
        assertEquals(listOf("Galaxy S25", "Galaxy S25+", "Galaxy S25 Ultra"), Planner.productGaps("Galaxy S25")[0].options)
        assertEquals(listOf("Pixel 10", "Pixel 10 Pro", "Pixel 10 Pro XL"), Planner.productGaps("Pixel 10")[0].options)
        assertEquals(listOf("variant", "storage"), Planner.productGaps("MacBook").map { it.kind })
        assertTrue(Planner.productGaps("iPhone 17 Pro Max 256GB").isEmpty())
        assertTrue(Planner.productGaps("iPhone 17 256GB").isEmpty())
        assertEquals(listOf("storage"), Planner.productGaps("iPhone 17 Pro").map { it.kind })
        assertTrue(Planner.productGaps("a steel water bottle").isEmpty())
        // not shopping: no product questions
        assertEquals(Planner.Job.MESSAGING, Planner.fallback("Send an SMS to big friend saying hi").job)
    }

    @Test
    fun ag1_pt22_withProductGaps_aPlanWithoutQuestionsForAnUnclearProductGetsThem() {
        val bare = Planner.Plan(Planner.Job.SHOPPING, product = "iPhone 17")
        assertEquals(listOf("variant", "storage"), Planner.withProductGaps(bare, PlannerTest.IPHONE_TASK).gaps.map { it.kind })
        val exact = Planner.parse(PlannerTest.EXACT_PLAN)!!
        assertTrue(Planner.withProductGaps(exact, PlannerTest.EXACT_TASK).gaps.isEmpty())
        val msg = Planner.Plan(Planner.Job.MESSAGING)
        assertEquals(msg, Planner.withProductGaps(msg, "send iPhone 17 photo to big friend"))
    }

    private class Phone(val answers: ArrayDeque<String> = ArrayDeque()) {
        val order = mutableListOf<String>()
        val asked = mutableListOf<JSONObject>()
        var url = ""
        fun tool(n: String, a: JSONObject): String {
            order += n
            return when (n) {
                "read_screen" -> "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Clock\" @100,100"
                "web_lookup" -> JSONObject().put("pages", JSONArray()).toString()
                "web_open" -> {
                    url = a.getString("url")
                    "Page: results\nURL: $url\n\nresults"
                }
                "web_products" -> JSONObject().put("url", url).put("title", "results").put("cards", JSONArray()).toString()
                "ask" -> {
                    asked += JSONObject(a.toString())
                    answers.removeFirstOrNull() ?: "NO ANSWER: the user closed the question. Don't guess."
                }
                else -> "ok"
            }
        }
    }

    @Test
    fun ag1_pt22_run_planUnreadableTwice_mayaStillAsksBeforeSearching() {
        val p = Phone(ArrayDeque(listOf("ANSWER: \u201ciPhone 17 Pro\u201d", "ANSWER: \u201c256 GB\u201d")))
        val events = mutableListOf<JSONObject>()
        val planned = mutableListOf<List<Pair<String, String>>>()
        val agent = LiteAgent("s", { p.order += "model"; """{"action":"done","answer":"Here it is."}""" }, p::tool, { events += it }, { false },
            maxSteps = 10, cloud = true, planner = { planned += it; "I will first check Amazon, then Flipkart." }, plannerName = "test/planner")
        agent.run(PlannerTest.IPHONE_TASK, "")
        val steps = events.filter { it.getString("type") == "maya_step" }.map { it.getString("text") }
        // asked twice, the second time for JSON only
        assertEquals(2, planned.size)
        assertTrue(planned[1][0].second.endsWith(Planner.STRICT))
        assertTrue(steps.toString(), steps.any { it.startsWith("The plan couldn't be read, so Maya made the plan from your request") })
        assertTrue(steps.toString(), steps.any { it.startsWith("Planned with Maya's own rules: price research (iPhone 17).") })
        // the questions came first, before the step model, with the line's models
        assertEquals(2, p.asked.size)
        assertEquals("Which iPhone 17?", p.asked[0].getString("question"))
        assertTrue(p.asked[0].getJSONArray("options").toString(), p.asked[0].getJSONArray("options").toString().contains("iPhone 17 Pro Max"))
        assertTrue(p.order.indexOf("ask") < p.order.indexOf("model"))
        assertEquals("iPhone 17 Pro 256GB", agent.searchQuery)
        assertNotNull(agent.currentPlan)
    }

    // ------------------------------------------------------------------ 2. no answers: no row is "exact"

    private fun mixed(): PriceTable = PriceTable().apply {
        put(PriceTable.Row("Amazon", "Apple iPhone 17 (512 GB) - Black", "₹1,09,900", "https://www.amazon.in/dp/B0IPH17512", exact = true))
        put(PriceTable.Row("Croma", "Apple iPhone 17 256GB Lavender", "₹82,900", "https://www.croma.com/apple-iphone-17/p/300001", exact = true))
        put(PriceTable.Row("Flipkart", "", "", "", "page didn't load"))
    }

    @Test
    fun ag1_pt22_unpinned_rowsLabelledWithTheirOwnVariant_neverExact() {
        assertFalse(TableAnswer.pinned("iPhone 17"))
        assertFalse(TableAnswer.pinned("iPhone 17 Pro"))
        assertTrue(TableAnswer.pinned("iPhone 17 Pro 256GB"))
        assertTrue(TableAnswer.pinned("MacBook Pro M5 48GB 1TB"))
        val t = mixed()
        val v = TableAnswer.verdict(t, "", false)
        assertFalse(v, v.contains("exact match"))
        assertFalse(v, v.contains("the model asked for"))
        assertTrue(v, v.contains("Croma iPhone 17 256GB Rs 82,900"))
        assertTrue(v, v.contains("Amazon iPhone 17 512GB Rs 1,09,900"))
        // (pinned: as before)
        assertTrue(TableAnswer.verdict(t, "iPhone 17 256GB").startsWith("Cheapest exact match"))
        // the model's own "exact" claim about a store goes
        val said = "Croma has the exact model at the lowest price. Amazon also lists it."
        val clean = TableAnswer.clean(said, t, false)
        assertFalse(clean, clean.contains("exact model at the lowest"))
        // the WhatsApp and step-log words: each row's own variant
        assertEquals("listed as iPhone 17 512GB", ProductReport.matchWords(t.all[0], "iPhone 17"))
        assertEquals("listed as iPhone 17 256GB", ProductReport.matchWords(t.all[1], "iPhone 17"))
        assertEquals("variant not shown", ProductReport.matchWords(PriceTable.Row("X", "Apple phone", "₹1", "l"), "iPhone 17"))
        val line = ProductReport.storesLine(t, "iPhone 17")
        assertFalse(line, line.contains("exact"))
        assertTrue(line, line.contains("Amazon ₹1,09,900 (listed as iPhone 17 512GB)"))
    }

    // ------------------------------------------------------------------ 3. the store's picture from the real screen

    @Test
    fun ag1_pt22_cropBox_theBrowsersPartOfTheScreen() {
        assertEquals(listOf(0, 120, 1080, 2000), PageShot.cropBox(0, 120, 1080, 2000, 1080, 2400)!!.toList())
        // (kept inside the picture)
        assertEquals(listOf(0, 2000, 1080, 400), PageShot.cropBox(0, 2000, 1080, 1000, 1080, 2400)!!.toList())
        // mostly off the screen: none
        assertNull(PageShot.cropBox(0, 2350, 1080, 2000, 1080, 2400))
        assertNull(PageShot.cropBox(0, 0, 0, 0, 1080, 2400))
    }

    @Test
    fun ag1_pt22_blackPicture_isNeverOk() {
        val w = 30
        val h = 60
        val black = IntArray(w * h) { 0xFF000000.toInt() }
        assertTrue(PageShot.blank(black, w, h))
        assertTrue(PageShot.mostlyBlack(black, w, h))
        // a dark page with its header only: still no picture of the page
        val header = IntArray(w * h) { i -> if (i < w * 8) 0xFFFFFFFF.toInt() else 0xFF101010.toInt() }
        assertTrue(PageShot.blank(header, w, h))
        // a page with words and a picture
        val page = IntArray(w * h) { i -> if ((i / w) % 7 == 0) 0xFF333333.toInt() else if (i % 5 == 0) 0xFF2050A0.toInt() else 0xFFFFFFFF.toInt() }
        assertFalse(PageShot.blank(page, w, h))
    }

    // ------------------------------------------------------------------ 4. Apple: the row's price is the one pictured

    @Test
    fun ag1_pt22_apple_fromPriceUnderTheModelsName_andScrolledIntoThePicture() {
        val page = """Buy iPhone 17 Pro
iPhone 17 Pro ₹92000.00 with eligible cards
Model. Which is best for you?
iPhone 17 Pro 6.3-inch display From ₹99900.00 or ₹16650.00/mo. for 6 mo.
iPhone 17 Pro Max 6.9-inch display From ₹149900.00 or ₹24983.00/mo."""
        assertEquals(99_900L, AppleStore.fromAfter(page, "iPhone 17 Pro"))
        assertEquals(149_900L, AppleStore.fromAfter(page, "iPhone 17 Pro Max"))
        assertEquals("₹99,900", AppleStore.prices(page, "iPhone 17 Pro", null).start)
        assertNull(AppleStore.fromAfter("iPhone 17 Pro ₹92000.00", "iPhone 17 Pro"))
        // the earlier pages read as before
        assertEquals("₹1,34,900", AppleStore.prices(PhoneTest19bResearchTest.APPLE_PRO_PAGE, "iPhone 17 Pro", 256).price)
        assertEquals("₹1,49,900", AppleStore.prices(PhoneTest19bResearchTest.APPLE_PRO_PAGE, "iPhone 17 Pro Max", null).start)
        // the picture is scrolled to the row's price
        assertEquals("99900", PageShot.digits("₹99,900"))
        assertNull(PageShot.digits("₹99"))
        val js = PageShot.toPrice("99900")
        assertTrue(js, js.contains("('99900')"))
        assertTrue(js, js.contains("scrollTo"))
        assertTrue(PageShot.priceFound("\"FOUND\""))
        assertFalse(PageShot.priceFound("\"NONE\""))
        assertFalse(PageShot.priceFound(null))
    }

    // ------------------------------------------------------------------ 5. Flipkart: the next search result when a page errors

    private fun listed(id: String, title: String, href: String) =
        StoreResearch.Listed(id, ProductCards.Card(title, "₹1,30,900", href), VariantMatch.Match(10, true, emptyList(), emptyList()))

    @Test
    fun ag1_pt22_alternates_nextProductLinks_upToThree() {
        val bad = "https://www.flipkart.com/apple-iphone-17-pro-deep-blue-256-gb/p/itmbad111?pid=MOBBAD&lid=X"
        val l = listOf(
            listed("P1", "Apple iPhone 17 Pro (Deep Blue, 256 GB)", bad),
            listed("P2", "Apple iPhone 17 Pro (Silver, 256 GB)", "https://www.flipkart.com/tyy/4io/~cs-abc/pr?sid=tyy,4io"),
            listed("P3", "Case for Apple iPhone 17 Pro", "https://www.flipkart.com/case-iphone-17-pro/p/itmcase?pid=ACC1"),
            listed("P4", "Apple iPhone 17 Pro (Silver, 256 GB)", "https://www.flipkart.com/apple-iphone-17-pro-silver-256-gb/p/itmgood1?pid=MOB1"),
            listed("P5", "Apple iPhone 17 Pro (Orange, 256 GB)", "https://www.flipkart.com/apple-iphone-17-pro-orange-256-gb/p/itmgood2?pid=MOB2"),
            listed("P6", "Apple iPhone 17 Pro (Blue, 256 GB)", "https://www.flipkart.com/apple-iphone-17-pro-blue-256-gb/p/itmgood3?pid=MOB3"),
            listed("P7", "Apple iPhone 17 Pro (Black, 256 GB)", "https://www.flipkart.com/apple-iphone-17-pro-black-256-gb/p/itmgood4?pid=MOB4"),
        )
        assertEquals(listOf("P4", "P5", "P6"), StoreResearch.alternates(l, listOf(bad)).map { it.id })
        assertEquals(listOf("P4"), StoreResearch.alternates(l, listOf(bad), 1).map { it.id })
        assertTrue(StoreResearch.alternates(l.take(3), listOf(bad)).isEmpty())
    }

    private class FkPhone {
        var url = ""
        val opened = mutableListOf<String>()
        fun tool(n: String, a: JSONObject): String = when (n) {
            "read_screen" -> "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Clock\" @100,100"
            "web_open" -> {
                url = a.getString("url")
                opened += url
                "Page: p\nURL: $url\n\nresults"
            }
            "web_read" -> "Page: p\nURL: $url\n\nresults"
            "web_products" -> {
                val cards = JSONArray()
                if (url.contains("flipkart.com/search")) {
                    cards.put(fkCard("MOBBAD", "/apple-iphone-17-pro-deep-blue-256-gb/p/itmbad111?pid=MOBBAD&amp;lid=LSTBAD", "Apple iPhone 17 Pro (Deep Blue, 256 GB)"))
                    cards.put(fkCard("MOBGOOD", "/apple-iphone-17-pro-silver-256-gb/p/itmgood222?pid=MOBGOOD&amp;lid=LSTGOOD", "Apple iPhone 17 Pro (Silver, 256 GB)"))
                }
                JSONObject().put("url", url).put("title", "results").put("cards", cards).toString()
            }
            "web_check" -> when {
                url.contains("itmbad") -> JSONObject().put("url", url).put("title", "Flipkart").put("h1", "")
                    .put("text", "Something went wrong! E002 Please try again.").toString()
                url.contains("itmgood") -> JSONObject().put("url", url).put("canonical", FK_GOOD_PAGE).put("title", "Apple iPhone 17 Pro (Silver, 256 GB)")
                    .put("h1", "Apple iPhone 17 Pro (Silver, 256 GB)").put("text", "Apple iPhone 17 Pro (Silver, 256 GB) ₹1,30,900").toString()
                else -> "ok"
            }
            "web_shot" -> "Took a picture of the page on the screen (capture: real screen, file checked). share name: Maya_page_" +
                a.getString("store").replace(" ", "") + "_1.jpg"
            else -> "ok"
        }
    }

    @Test
    fun ag1_pt22_run_flipkartErrorPage_nextSearchResultsLinkLoads() {
        val p = FkPhone()
        val q = ArrayDeque(listOf(
            """{"action":"search_store","store":"Flipkart"}""",
            """{"action":"add_row","store":"Flipkart","pick":"P1"}""",
        ))
        val agent = LiteAgent("s", { q.removeFirstOrNull() ?: """{"action":"done","answer":"Here is the table."}""" },
            p::tool, { }, { false }, maxSteps = 20, cloud = true)
        agent.run("Find the price of iPhone 17 Pro 256GB on Flipkart and Amazon and make a table", "")
        val fk = agent.priceTable.all.first { it.store == "Flipkart" }
        assertTrue(fk.toString(), fk.found)
        assertEquals(FK_GOOD_PAGE, fk.link)
        assertTrue(p.opened.toString(), p.opened.any { it.contains("itmbad") })
        assertTrue(p.opened.toString(), p.opened.any { it.contains("itmgood") })
        val log = agent.researchLog.text(agent.priceTable)
        assertTrue(log, log.contains("trying the next search result"))
    }

    companion object {
        fun fkCard(id: String, href: String, title: String) = "<div data-id=\"$id\"><a class=\"CGtC98\" href=\"$href\"><img alt=\"$title\">" +
            "<div class=\"KzDlHZ\">$title</div><div class=\"Nx9bqj\">₹1,30,900</div></a></div>"

        const val FK_BAD = "https://www.flipkart.com/apple-iphone-17-pro-deep-blue-256-gb/p/itmbad111?pid=MOBBAD&lid=LSTBAD"
        const val FK_GOOD = "https://www.flipkart.com/apple-iphone-17-pro-silver-256-gb/p/itmgood222?pid=MOBGOOD&lid=LSTGOOD"
        const val FK_GOOD_PAGE = "https://www.flipkart.com/apple-iphone-17-pro-silver-256-gb/p/itmgood222?pid=MOBGOOD"
    }
}
