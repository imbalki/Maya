package app.maya.lite

import app.maya.web.ProductCards
import app.maya.web.WebScripts
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-1, phone test 23 ("Find the price of iPhone 17 across leading stores and send the report to big friend"; the
 * tester picks the iPhone 17 Pro, 256 GB): Maya asked which model but never which storage (it assumed 256 GB);
 * Apple's row named an "iPhone 18 Pro Max ₹1,64,900" while its picture showed the 17 Pro Max, or said "not found";
 * Amazon, Flipkart and Reliance Digital came back "not found" in two runs (only Croma worked); one run wrote no
 * research log; the report didn't say which variant each price was for.
 */
class PhoneTest23ResearchTest {
    // ------------------------------------------------------------------ 1. the storage question, always

    private val variantOnlyPlan = """{"job":"shopping","entities":{"product":"iPhone 17","contact":"big friend",
"stores":["Amazon","Flipkart","Croma","Reliance Digital","Apple Store"]},
"gaps":[{"kind":"variant","question":"Which iPhone 17?","options":["iPhone 17","iPhone 17 Pro","iPhone 17 Pro Max"]}],
"plan":{"steps":["Ask which model","Search each store","Send the report"],"done":"every store searched"}}"""

    @Test
    fun ag1_pt23_storageQuestion_askedAfterTheModel_withTheModelsRealSizes_evenWhenThePagesListOne() {
        val plan = Planner.withProductGaps(Planner.parse(variantOnlyPlan)!!, PlannerTest.IPHONE_TASK)
        // the store page read before the questions lists the 17 Pro in 256 GB only
        val cards = listOf(
            ProductCards.Card("Apple iPhone 17 Pro (256 GB) - Deep Blue", "₹1,34,900", "https://www.amazon.in/dp/B0FQPRO256"),
            ProductCards.Card("Apple iPhone 17 (256 GB) - Black", "₹82,900", "https://www.amazon.in/dp/B0FQBASE25"),
        )
        val c = Clarify(plan, PlannerTest.IPHONE_TASK, cards)
        assertEquals("variant", c.next()!!.kind)
        c.answer("iPhone 17 Pro")
        val q2 = c.next()
        assertNotNull("the storage question must come after the model's", q2)
        assertEquals("Which storage for the iPhone 17 Pro?", q2!!.text)
        assertEquals(listOf("256 GB", "512 GB", "1 TB", Clarify.OTHER), q2.options)
        c.answer("512 GB")
        assertEquals("iPhone 17 Pro 512GB", c.query("iPhone 17"))
        // no page read at all: still asked, with the model's sizes
        val bare = Clarify(plan, PlannerTest.IPHONE_TASK)
        bare.next()
        bare.answer("iPhone 17 Pro Max")
        assertEquals(listOf("256 GB", "512 GB", "1 TB", "2 TB", Clarify.OTHER), bare.next()!!.options)
        // a size the user typed in the request: nothing to ask
        val typed = Clarify(Planner.withProductGaps(Planner.parse(variantOnlyPlan)!!, "Find the price of iPhone 17 256GB on Amazon and Flipkart"),
            "Find the price of iPhone 17 256GB on Amazon and Flipkart")
        assertTrue(generateSequence { typed.next()?.also { typed.answer(it.options.first()) } }.none { it.kind == "storage" })
    }

    @Test
    fun ag1_pt23_variantOptions_realSizesFirst_thenTheModelsOwn_neverOne() {
        assertEquals(listOf("256 GB", "512 GB"), VariantOptions.storages("Apple iPhone 17 (Black)"))
        assertEquals(listOf("256 GB", "512 GB", "1 TB"), VariantOptions.storages("iPhone 17 Pro"))
        assertTrue(VariantOptions.storages("iPhone 21 Ultra").isEmpty())
        // the pages' own sizes when they list two or more
        assertEquals(listOf("256 GB", "512 GB"), VariantOptions.pick(listOf("512 GB", "256 GB"), listOf("256 GB", "512 GB", "1 TB"), emptyList()))
        // one on the pages: the model's sizes
        assertEquals(listOf("256 GB", "512 GB", "1 TB"), VariantOptions.pick(listOf("256 GB"), listOf("256 GB", "512 GB", "1 TB"), emptyList()))
        // a model Maya doesn't know: the planner's, else the usual ones
        assertEquals(listOf("128 GB", "256 GB"), VariantOptions.pick(emptyList(), emptyList(), listOf("256 GB", "128 GB")))
        assertEquals(listOf("128 GB", "256 GB", "512 GB"), VariantOptions.pick(listOf("256 GB"), emptyList(), emptyList()))
    }

    @Test
    fun ag1_pt23_plannersGuessedProduct_isTheRequestsOwn_soTheQuestionsAreAsked() {
        val guessed = Planner.Plan(Planner.Job.SHOPPING, product = "iPhone 17 Pro 256GB")
        val p = Planner.withProductGaps(guessed, PlannerTest.IPHONE_TASK)
        assertEquals("iPhone 17", p.product)
        assertEquals(listOf("variant", "storage"), p.gaps.map { it.kind })
        // what the user typed stays
        val exact = Planner.Plan(Planner.Job.SHOPPING, product = "Apple iPhone 17 Pro 256GB")
        assertEquals("Apple iPhone 17 Pro 256GB", Planner.withProductGaps(exact, "Find the price of iPhone 17 Pro 256GB on Amazon and Flipkart").product)
    }

    @Test
    fun ag1_pt23_run_plannerAsksOnlyTheModel_mayaStillAsksTheStorage() {
        val p = Phone(answers = ArrayDeque(listOf("ANSWER: \u201ciPhone 17 Pro\u201d", "ANSWER: \u201c512 GB\u201d")))
        val agent = LiteAgent("s", { """{"action":"done","answer":"Here it is."}""" }, p::tool, { }, { false },
            maxSteps = 10, cloud = true, planner = { variantOnlyPlan }, plannerName = "test/planner")
        agent.run(PlannerTest.IPHONE_TASK, "")
        val asks = p.calls.filter { it.first == "ask" }.map { it.second }
        assertEquals(2, asks.size)
        assertEquals("Which storage for the iPhone 17 Pro?", asks[1].getString("question"))
        assertEquals("[\"256 GB\",\"512 GB\",\"1 TB\",\"Other (type it)\"]", asks[1].getJSONArray("options").toString())
        assertEquals("iPhone 17 Pro 512GB", agent.searchQuery)
    }

    // ------------------------------------------------------------------ 2. Apple: the chosen model, from its own page

    @Test
    fun ag1_pt23_listings_onlyTheChosenModel_neverAnotherGenerationOrTier() {
        val cards = listOf(
            ProductCards.Card("iPhone 18 Pro Max", "₹1,64,900", "https://www.apple.com/in/shop/buy-iphone/iphone-18-pro"),
            ProductCards.Card("Apple iPhone 17 Pro Max (256 GB) - Silver", "₹1,49,900", "https://www.amazon.in/dp/B0FQPROMAX"),
            ProductCards.Card("Apple iPhone 17 (256 GB) - Black", "₹82,900", "https://www.amazon.in/dp/B0FQBASE25"),
            ProductCards.Card("Spigen case for iPhone 17 Pro", "₹1,299", "https://www.amazon.in/dp/B0FQCASE17"),
            ProductCards.Card("Apple iPhone 17 Pro (256 GB) - Deep Blue", "₹1,34,900", "https://www.amazon.in/dp/B0FQPRO256"),
        )
        val listed = StoreResearch.rank(cards, "iPhone 17 Pro 256GB")
        assertEquals(listOf("Apple iPhone 17 Pro (256 GB) - Deep Blue"), listed.map { it.card.title })
        assertTrue(listed[0].match.exact)
        // a Mac's list is read as before
        assertEquals(1, StoreResearch.rank(listOf(ProductCards.Card("Apple 2025 MacBook Pro M5 48GB 1TB", "₹2,49,900", "https://www.amazon.in/dp/B0MAC48TB1")),
            "MacBook Pro M5 48GB 1TB").size)
    }

    @Test
    fun ag1_pt23_apple_pricesWithNoBreakSpaces_andWhetherThePageNamesTheModel() {
        val page = "Buy iPhone 17 Pro\niPhone 17 Pro 6.3-inch display From ₹\u00a0134900.00 or ₹\u00a022483.00/mo.\n" +
            "iPhone 17 Pro Max 6.9-inch display From ₹\u00a0149900.00\nStorage\n256GB From ₹\u00a0134900.00\n512GB From ₹\u00a0154900.00"
        val p = AppleStore.prices(page, "iPhone 17 Pro", 256)
        assertEquals("₹1,34,900", p.price)
        assertTrue(p.exact)
        assertEquals("iPhone 17 Pro 256GB", p.title)
        assertEquals("₹1,49,900", AppleStore.prices(page, "iPhone 17 Pro Max", null).start)
        assertTrue(AppleStore.names(page, "iPhone 17 Pro"))
        assertFalse(AppleStore.names("Buy iPhone 18 Pro. iPhone 18 Pro Max From ₹1,64,900", "iPhone 17 Pro"))
        // "iPhone 17 Pro" is never found inside "iPhone 17 Pro Max" alone
        assertFalse(AppleStore.names("iPhone 17 Pro Max From ₹1,49,900", "iPhone 17 Pro"))
    }

    @Test
    fun ag1_pt23_run_applePricesShowLate_rowIsTheChosenModelFromThePagePictured() {
        val p = Phone(appleText = ArrayDeque(listOf(APPLE_OFFER_ONLY, APPLE_PRO_PAGE_NBSP)))
        val model = ArrayDeque(listOf("""{"action":"search_store","store":"Apple Store India"}"""))
        val agent = agent(p, model, APPLE_TASK, appleOnlyPlan)
        agent.run(APPLE_TASK, "")
        assertEquals(listOf("https://www.apple.com/in/shop/buy-iphone/iphone-17-pro"), p.opened)
        val apple = agent.priceTable.all.single()
        assertEquals("iPhone 17 Pro 256GB", apple.product)
        assertEquals("₹1,34,900", apple.price)
        assertEquals(true, apple.exact)
        assertEquals("https://www.apple.com/in/shop/buy-iphone/iphone-17-pro", apple.link)
        assertEquals("iPhone 17 Pro 256GB", apple.variant)
        // the picture is of the same page, scrolled to the row's price
        val shot = p.calls.last { it.first == "web_shot" }.second
        assertEquals("₹1,34,900", shot.getString("price"))
        assertEquals("https://www.apple.com/in/shop/buy-iphone/iphone-17-pro", p.url)
    }

    @Test
    fun ag1_pt23_run_applePageWithoutTheChosenModel_rowSaysSo_neverAnotherModel() {
        val p = Phone(appleText = ArrayDeque(listOf("Buy iPhone 18 Pro. iPhone 18 Pro From ₹1,34,900.00 iPhone 18 Pro Max From ₹1,64,900.00")))
        val model = ArrayDeque(listOf(
            """{"action":"search_store","store":"Apple Store India"}""",
            // the model names another model's price from the page: never the row
            """{"action":"add_row","store":"Apple Store India","product":"iPhone 18 Pro Max","price":"₹1,64,900"}""",
        ))
        val agent = agent(p, model, APPLE_TASK, appleOnlyPlan)
        agent.run(APPLE_TASK, "")
        val apple = agent.priceTable.all.single()
        assertFalse(apple.toString(), apple.found)
        assertEquals("not on Apple's page", apple.note)
        assertTrue(agent.researchLog.text(agent.priceTable), agent.researchLog.text(agent.priceTable).contains("doesn't name the iPhone 17 Pro"))
    }

    @Test
    fun ag1_pt23_run_aRowTheModelNamesForAnotherModel_isRefused() {
        val p = Phone()
        val requests = mutableListOf<List<Pair<String, String>>>()
        val model = ArrayDeque(listOf("""{"action":"add_row","store":"Amazon","product":"Apple iPhone 18 Pro Max (256 GB)","price":"₹1,64,900"}"""))
        val agent = LiteAgent("s", { requests += it; model.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }, p::tool, { }, { false },
            maxSteps = 6, cloud = true)
        agent.run(STORES_TASK, "")
        assertFalse(agent.priceTable.all.any { it.store == "Amazon" && it.found })
        assertTrue(requests.drop(1).any { r -> r.any { it.second.contains("Not added: that is the iPhone 18 Pro Max, not the iPhone 17 Pro the user chose") } })
    }

    // ------------------------------------------------------------------ 3. Amazon, Flipkart, Reliance Digital

    @Test
    fun ag1_pt23_storeMatch_titlesInAnyPunctuation_andTheAddressWords() {
        val pro = "iPhone 17 Pro"
        assertEquals(StoreMatch.Fit.EXACT, StoreMatch.fit("Apple iPhone 17 Pro (256 GB) - Deep Blue", "", pro, 256))
        assertEquals(StoreMatch.Fit.EXACT, StoreMatch.fit("Apple iPhone 17 Pro, 256GB, Deep Blue", "", pro, 256))
        assertEquals(StoreMatch.Fit.EXACT, StoreMatch.fit("APPLE iPhone 17Pro 256 GB Cosmic Orange", "", pro, 256))
        assertEquals(StoreMatch.Fit.EXACT, StoreMatch.fit("iPhone 17 Pro 256 GB: 15.93 cm (6.3″) Display with ProMotion", "", pro, 256))
        assertEquals(StoreMatch.Fit.OTHER_SIZE, StoreMatch.fit("Apple iPhone 17 Pro (512 GB) - Silver", "", pro, 256))
        assertEquals(StoreMatch.Fit.OTHER, StoreMatch.fit("Apple iPhone 17 Pro Max (256 GB)", "", pro, 256))
        assertEquals(StoreMatch.Fit.OTHER, StoreMatch.fit("Apple iPhone 17 (256 GB) - Black", "", pro, 256))
        assertEquals(StoreMatch.Fit.OTHER, StoreMatch.fit("iPhone 18 Pro 256GB", "", pro, 256))
        assertEquals(StoreMatch.Fit.OTHER, StoreMatch.fit("Silicone Case for iPhone 17 Pro with MagSafe", "", pro, 256))
        // a link whose words are short: its address says the model and the storage
        val fk = "https://www.flipkart.com/apple-iphone-17-pro-deep-blue-256-gb/p/itmabc123?pid=MOB1"
        assertEquals("apple iphone 17 pro deep blue 256 gb", StoreMatch.slugWords(fk))
        assertEquals(StoreMatch.Fit.EXACT, StoreMatch.fit("Deep Blue", fk, pro, 256))
        assertEquals(StoreMatch.Fit.SIZE_UNKNOWN, StoreMatch.fit("Apple iPhone 17 Pro", "https://www.amazon.in/dp/B0FQPRO256", pro, 256))
        assertEquals("iPhone 17 Pro 256GB", StoreMatch.variant("Apple iPhone 17 Pro (256 GB) - Deep Blue"))
        assertEquals("", StoreMatch.variant("Apple 2025 MacBook Pro M5"))
        // the product links Maya picks from: the model as a whole, the exact storage first
        val picks = StoreResearch.productPicks(listOf(
            "Apple iPhone 17 Pro Max (Deep Blue, 256 GB)" to "https://www.flipkart.com/apple-iphone-17-pro-max-deep-blue-256-gb/p/itmmax111",
            "Silver" to "https://www.flipkart.com/apple-iphone-17-pro-silver-512-gb/p/itmpro512",
            "Deep Blue" to fk,
        ), "iPhone 17 Pro 256GB")
        assertEquals(listOf(fk, "https://www.flipkart.com/apple-iphone-17-pro-silver-512-gb/p/itmpro512"), picks.map { it.card.href })
        assertTrue(picks[0].match.exact)
    }

    @Test
    fun ag1_pt23_botCheck_robotPagesSaidPlainly_resultsPagesNever() {
        assertNotNull(BotCheck.reason("Amazon.in", "Enter the characters you see below Sorry, we just need to make sure you're not a robot."))
        assertNotNull(BotCheck.reason("Access Denied", "You don't have permission to access this page. Reference #18.2f"))
        assertNotNull(BotCheck.reason("Flipkart", "Are you a human? Please verify to continue"))
        assertNotNull(BotCheck.reason("Just a moment...", ""))
        assertNull(BotCheck.reason("Amazon.in : iPhone 17 Pro", "Results Apple iPhone 17 Pro (256 GB) ₹1,34,900"))
        // a long page of results that mentions a captcha far down is a page of results
        assertNull(BotCheck.reason("Search results", "Apple iPhone 17 Pro ₹1,34,900 ".repeat(200) + " captcha"))
        assertEquals(BotCheck.NOTE, "blocked by a robot check")
    }

    @Test
    fun ag1_pt23_linksScript_readsProductLinksOnly_longestWordsKept() {
        val json = JSONObject().put("url", "https://www.amazon.in/s?k=x").put("title", "Amazon.in : x").put("text", "results")
            .put("links", JSONArray()
                .put(JSONArray().put("").put("https://www.amazon.in/Apple-iPhone-17-Pro-256/dp/B0FQPRO256/ref=sr_1_1"))
                .put(JSONArray().put("Apple iPhone 17 Pro (256 GB) - Deep Blue").put("https://www.amazon.in/Apple-iPhone-17-Pro-256/dp/B0FQPRO256/ref=sr_1_1"))
                .put(JSONArray().put("Help").put("https://www.amazon.in/gp/help/customer"))
                .put(JSONArray().put("Next page").put("https://www.amazon.in/s?k=x&page=2")))
        val l = ProductCards.links(json.toString())
        assertEquals(listOf("Apple iPhone 17 Pro (256 GB) - Deep Blue" to "https://www.amazon.in/Apple-iPhone-17-Pro-256/dp/B0FQPRO256/ref=sr_1_1"), l.links)
        assertEquals("Amazon.in : x", l.title)
        assertTrue(ProductCards.links("not json").links.isEmpty())
        assertTrue(ProductCards.LINKS_SCRIPT.contains("a[href]"))
        // the search pages read silently: the usual one and the exact variant's
        assertEquals(listOf("https://www.reliancedigital.in/search?q=iPhone+17+Pro+256GB", "https://www.reliancedigital.in/products?q=iPhone+17+Pro+256GB"),
            StoreResearch.searchUrls("reliance", "iPhone 17 Pro 256GB"))
        assertTrue(StoreResearch.searchUrls("flipkart", "iPhone 17 Pro 256GB").contains("https://www.flipkart.com/search?q=Apple+iPhone+17+Pro+256+GB&marketplace=FLIPKART"))
    }

    @Test
    fun ag1_pt23_run_amazonByItsPagesLinks_flipkartExactAddedByMaya_relianceRobotCheckSaid() {
        val p = Phone()
        val model = ArrayDeque(listOf(
            """{"action":"search_store","store":"Amazon"}""",
            """{"action":"search_store","store":"Flipkart"}""",
            // (Maya added Flipkart's exact match itself: the model's pick changes nothing)
            """{"action":"add_row","store":"Flipkart","pick":"P1"}""",
            """{"action":"search_store","store":"Reliance Digital"}""",
        ))
        val agent = agent(p, model, STORES_TASK, storesPlan)
        agent.run(STORES_TASK, "")
        val rows = agent.priceTable.all
        val log = agent.researchLog.text(agent.priceTable)
        val amazon = rows.first { it.store == "Amazon" }
        assertEquals(log + rows, "₹1,34,900", amazon.price)
        assertEquals("https://www.amazon.in/dp/B0FQPRO256", amazon.link)
        assertEquals(true, amazon.exact)
        assertEquals("iPhone 17 Pro 256GB", amazon.variant)
        assertTrue(log, log.contains("the page's own links: 3 product page links, 1 for \"iPhone 17 Pro 256GB\""))
        val fk = rows.first { it.store == "Flipkart" }
        assertEquals(log + rows, "https://www.flipkart.com/apple-iphone-17-pro-deep-blue-256-gb/p/itmpro256", fk.link)
        assertEquals(true, fk.exact)
        assertEquals(1, p.opened.count { it.contains("itmpro256") })
        val rel = rows.first { it.store == "Reliance Digital" }
        assertFalse(rel.found)
        assertEquals(BotCheck.NOTE, rel.note)
        assertTrue(log, log.contains("robot check (\"Access Denied\")"))
        // a real picture of each product page, with its price
        val shots = p.calls.filter { it.first == "web_shot" }.map { it.second.getString("store") }
        assertTrue(shots.toString(), shots.containsAll(listOf("amazon", "flipkart")))
        assertFalse(shots.toString(), shots.contains("reliance"))
        // the log was written, every store in it
        val saved = p.calls.single { it.first == "save_research_log" }.second.getString("text")
        assertTrue(saved, saved.contains("Run: finished"))
        assertTrue(saved, saved.contains("== Reliance Digital"))
        assertTrue(saved, saved.contains("outcome: price ₹1,34,900"))
        assertTrue(saved, saved.contains("picture file: Maya_page_amazon_1.jpg"))
        assertTrue(saved, saved.contains("variant: iPhone 17 Pro 256GB"))
    }

    // ------------------------------------------------------------------ 4. the research log, however the run ends

    @Test
    fun ag1_pt23_run_stoppedAfterTheFirstStore_logStillWritten_withEveryStore() {
        val p = Phone(stopAfterShot = true)
        val model = ArrayDeque(listOf(
            """{"action":"search_store","store":"Amazon"}""",
            """{"action":"search_store","store":"Flipkart"}""",
        ))
        val agent = LiteAgent("s", { model.removeFirstOrNull() ?: """{"action":"done","answer":"Here is the table."}""" }, p::tool, { }, { p.stopNow },
            maxSteps = 20, cloud = true, planner = { storesPlan }, plannerName = "test/planner")
        agent.run(STORES_TASK, "")
        val saved = p.calls.filter { it.first == "save_research_log" }
        assertEquals(1, saved.size)
        val text = saved[0].second.getString("text")
        assertTrue(text, text.contains("Run: stopped by the user"))
        assertTrue(text, text.contains("== Amazon"))
        assertTrue(text, text.contains("== Reliance Digital\n"))
        assertTrue(text, text.contains("outcome: not reached (the run ended before it)"))
    }

    @Test
    fun ag1_pt23_researchLog_plannedStores_outcome_variant_link_pictureFile() {
        val log = ResearchLog("t", { 0L })
        log.plan(listOf("amazon", "flipkart", "reliance"))
        log.tried("amazon", "https://www.amazon.in/s?k=x")
        log.price("amazon", "₹1,34,900")
        log.capture("amazon", "picture ok (Maya_page_amazon_1.jpg, real screen)")
        log.note("flipkart", "the page's own links: 0 product page links, 0 for \"x\"")
        log.end("ended early: The model stopped answering.")
        val t = PriceTable()
        t.put(PriceTable.Row("Amazon", "Apple iPhone 17 Pro (256 GB) - Deep Blue", "₹1,34,900", "https://www.amazon.in/dp/B0FQPRO256"))
        val text = log.text(t)
        assertTrue(text, text.contains("Run: ended early: The model stopped answering."))
        assertTrue(text.indexOf("== Amazon") < text.indexOf("== Flipkart") && text.indexOf("== Flipkart") < text.indexOf("== Reliance Digital"))
        assertTrue(text, text.contains("outcome: price ₹1,34,900\n  variant: iPhone 17 Pro 256GB\n  link: https://www.amazon.in/dp/B0FQPRO256\n  picture file: Maya_page_amazon_1.jpg"))
        assertTrue(text, text.contains("outcome: no row (the page's own links: 0 product page links"))
        assertTrue(text, text.contains("== Reliance Digital\n  final URL: (none)"))
        assertFalse(ResearchLog("t").isEmpty.not())
        assertFalse(log.isEmpty)
    }

    // ------------------------------------------------------------------ 5. the report: the variant each price is for

    @Test
    fun ag1_pt23_report_eachRowSaysTheExactVariant_withLinkPictureAndBio() {
        val t = PriceTable().apply {
            put(PriceTable.Row("Amazon", "Apple iPhone 17 Pro (256 GB) - Deep Blue", "₹1,34,900", "https://www.amazon.in/dp/B0FQPRO256", exact = true))
            put(PriceTable.Row("Flipkart", "Deep Blue", "₹1,34,900", "https://www.flipkart.com/apple-iphone-17-pro-deep-blue-256-gb/p/itmpro256"))
            put(PriceTable.Row("Apple Store", "iPhone 17 Pro", "₹1,34,900", "https://www.apple.com/in/shop/buy-iphone/iphone-17-pro", starting = true))
            put(PriceTable.Row("Croma", "", "", "", BotCheck.NOTE))
        }
        val q = "iPhone 17 Pro 256GB"
        ProductReport.relabel(t, q, emptyMap())
        val rows = t.all
        assertEquals("iPhone 17 Pro 256GB", rows[0].variant)
        assertEquals("iPhone 17 Pro 256GB", rows[1].variant)
        assertEquals("iPhone 17 Pro", rows[2].variant)
        assertEquals("", rows[3].variant)
        val md = t.markdown("Prices: iPhone 17 Pro 256GB")
        assertTrue(md, md.contains("| Amazon | iPhone 17 Pro 256GB · Apple iPhone 17 Pro (256 GB) - Deep Blue | ₹1,34,900 |"))
        assertTrue(md, md.contains("| Apple Store | iPhone 17 Pro (starting price)"))
        assertTrue(md, md.contains("| Croma | — | blocked by a robot check | — |"))
        val line = ProductReport.line(1, rows[0], q, null)
        assertTrue(line, line.startsWith("1. Amazon: iPhone 17 Pro 256GB (listed as: Apple iPhone 17 Pro (256 GB) - Deep Blue), exact match, Rs 1,34,900, https://www.amazon.in/dp/B0FQPRO256"))
        assertEquals("Amazon – iPhone 17 Pro 256GB – Rs 1,34,900", ProductReport.caption("Amazon", rows[0]))
        assertTrue(t.imageCells()[0][1].startsWith("iPhone 17 Pro 256GB"))
        assertEquals("iPhone 17 Pro 256GB", t.toJson("T").getJSONArray("rows").getJSONObject(0).getString("variant"))
        // the WhatsApp text: the bio (here: no page read), what the prices are for, a line a store
        val bio = ProductReport.minimalBio(q)!!
        val w = ProductReport.whatsappText(t, "Prices: iPhone 17 Pro 256GB", bio, q, emptyMap())
        assertTrue(w, w.contains("_iPhone 17 Pro 256GB_\nKey specs: none of the store pages Maya could read listed them.\n\nPrices:\nPrices for: iPhone 17 Pro 256GB\n1. Amazon: iPhone 17 Pro 256GB"))
        assertNull(ProductReport.minimalBio("MacBook Pro M5 48GB 1TB"))
        assertEquals("iPhone 17 Pro 256GB", ProductReport.askedFor(q))
        val chat = ProductReport.chatBio(bio)
        assertFalse(chat, chat.contains("Key specs (from"))
    }

    // ------------------------------------------------------------------ the phone

    private class Phone(
        val answers: ArrayDeque<String> = ArrayDeque(),
        val appleText: ArrayDeque<String> = ArrayDeque(),
        val stopAfterShot: Boolean = false,
    ) {
        var url = ""
        var stopNow = false
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val opened = mutableListOf<String>()
        private var appleLast = ""

        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            return when (n) {
                "read_screen" -> HOME
                "web_open" -> {
                    url = a.getString("url")
                    opened += url
                    "Page: " + title() + "\nURL: $url\n\n" + WebScripts.PAGE_TEXT_LINE + "\n" + body()
                }
                "web_read" -> "Page: " + title() + "\nURL: $url\n\n" + body()
                "web_products" -> if (a.optBoolean("links")) links() else products()
                "web_check" -> check()
                "web_page_info" -> info()
                "web_lookup" -> JSONObject().put("pages", JSONArray()).toString()
                "web_shot" -> {
                    if (stopAfterShot) stopNow = true
                    "Took a picture of the page on the screen (capture: real screen, file checked). share name: Maya_page_" +
                        a.getString("store").replace(" ", "") + "_1.jpg"
                }
                "ask" -> answers.removeFirstOrNull() ?: "NO ANSWER: the user closed the question. Don't guess."
                else -> "ok"
            }
        }

        private fun title(): String = when {
            url.contains("reliancedigital") -> "Access Denied"
            url.contains("apple.com") -> "Buy iPhone 17 Pro"
            url.contains("/dp/") -> "Apple iPhone 17 Pro (256 GB) - Deep Blue"
            else -> "Search results"
        }

        private fun body(): String = when {
            url.contains("reliancedigital") -> "Access Denied You don't have permission to access this page on this server. Reference #18.2f"
            url.contains("apple.com") -> "Buy iPhone 17 Pro Model. Which is best for you?"
            else -> "results"
        }

        private fun products(): String {
            val a = JSONArray()
            if (url.contains("flipkart.com/search")) a.put(PhoneTest22ResearchTest.fkCard("MOBPRO256",
                "/apple-iphone-17-pro-deep-blue-256-gb/p/itmpro256?pid=MOBPRO256&amp;lid=LST1", "Apple iPhone 17 Pro (Deep Blue, 256 GB)"))
            return JSONObject().put("url", url).put("title", "results").put("cards", a).toString()
        }

        private fun links(): String {
            val l = JSONArray()
            if (url.contains("amazon.in/s")) {
                l.put(JSONArray().put("Apple iPhone 17 Pro Max (256 GB) - Silver").put("https://www.amazon.in/Apple-iPhone-17-Pro-Max/dp/B0FQPROMAX/ref=sr_1_2"))
                l.put(JSONArray().put("Spigen case for iPhone 17 Pro").put("https://www.amazon.in/Spigen-Case/dp/B0FQCASE17/ref=sr_1_3"))
                l.put(JSONArray().put("Apple iPhone 17 Pro (256 GB) - Deep Blue").put("https://www.amazon.in/Apple-iPhone-17-Pro-256/dp/B0FQPRO256/ref=sr_1_1"))
            }
            return JSONObject().put("url", url).put("title", "Amazon.in : iPhone 17 Pro 256GB").put("text", "results").put("links", l).toString()
        }

        private fun check(): String = when {
            url.contains("apple.com") -> {
                appleLast = appleText.removeFirstOrNull() ?: appleLast
                JSONObject().put("url", url).put("title", "Buy iPhone 17 Pro").put("h1", "Buy iPhone 17 Pro").put("text", appleLast).toString()
            }
            url.contains("/dp/B0FQPRO256") -> JSONObject().put("url", url).put("canonical", "https://www.amazon.in/dp/B0FQPRO256")
                .put("title", "Apple iPhone 17 Pro (256 GB) - Deep Blue").put("h1", "Apple iPhone 17 Pro (256 GB) - Deep Blue")
                .put("text", "Apple iPhone 17 Pro (256 GB) - Deep Blue ₹1,34,900").toString()
            url.contains("itmpro256") -> JSONObject().put("url", url).put("canonical", "https://www.flipkart.com/apple-iphone-17-pro-deep-blue-256-gb/p/itmpro256")
                .put("title", "Apple iPhone 17 Pro (Deep Blue, 256 GB)").put("h1", "Apple iPhone 17 Pro (Deep Blue, 256 GB)")
                .put("text", "Apple iPhone 17 Pro (Deep Blue, 256 GB) ₹1,34,900").toString()
            else -> "ok"
        }

        private fun info(): String = when {
            url.contains("/dp/B0FQPRO256") -> JSONObject().put("url", url)
                .put("html", "<h1>Apple iPhone 17 Pro (256 GB) - Deep Blue</h1><div data-maya=\"price\">₹1,34,900</div>").toString()
            url.contains("itmpro256") -> JSONObject().put("url", url)
                .put("html", "<h1>Apple iPhone 17 Pro (Deep Blue, 256 GB)</h1><div data-maya=\"price\">₹1,34,900</div>").toString()
            else -> "ok"
        }
    }

    private fun agent(p: Phone, model: ArrayDeque<String>, task: String, plan: String): LiteAgent =
        LiteAgent("s", { model.removeFirstOrNull() ?: """{"action":"done","answer":"Here is the table."}""" }, p::tool, { },
            { false }, maxSteps = 20, cloud = true, planner = { plan }, plannerName = "test/planner")

    companion object {
        private const val HOME = "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Clock\" @100,100"

        const val APPLE_TASK = "Find the price of iPhone 17 Pro 256GB on Apple Store India and make a table"
        const val STORES_TASK = "Find the price of iPhone 17 Pro 256GB on Amazon, Flipkart and Reliance Digital and make a table"

        val appleOnlyPlan = """{"job":"shopping","entities":{"product":"iPhone 17 Pro 256GB","stores":["Apple Store"]},"gaps":[],
"plan":{"steps":["Search Apple Store","Make the table"],"done":"Apple searched, one row"}}"""

        val storesPlan = """{"job":"shopping","entities":{"product":"iPhone 17 Pro 256GB","stores":["Amazon","Flipkart","Reliance Digital"]},"gaps":[],
"plan":{"steps":["Search each store","Make the table"],"done":"every store searched, one row each"}}"""

        /** Apple's buy page before its models' prices show: only an offer's amount. */
        const val APPLE_OFFER_ONLY = "Buy iPhone 17 Pro Get up to ₹10,000.00 instant savings with eligible cards. Model. Which is best for you?"

        /** Apple's buy page once its prices show, written with no-break spaces after the ₹. */
        val APPLE_PRO_PAGE_NBSP = "Buy iPhone 17 Pro Model. Which is best for you? iPhone 17 Pro 6.3-inch display From ₹\u00a0134900.00 or ₹\u00a022483.00/mo. " +
            "iPhone 17 Pro Max 6.9-inch display From ₹\u00a0149900.00 Storage. How much space do you need? 256GB From ₹\u00a0134900.00 " +
            "512GB From ₹\u00a0154900.00 1TB From ₹\u00a0174900.00"
    }
}
