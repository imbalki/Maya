package app.maya.lite

import app.maya.web.ProductInfo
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
 * AG-1, AP-1, phone test 16 (MacBook Pro M5 48 GB / 1 TB detailed report, quick helper on OpenRouter). Try 1: the bio
 * was raw HTML, the key specs were a base model's (16GB / 512GB), Amazon was called an exact match with its storage
 * not shown and linked only its search page; then the connection dropped during a Wi-Fi change and the report was
 * left typed in WhatsApp. Try 2: on Apple Store's page the model gave unusable answers and the whole run quit.
 */
class PhoneTest16ResearchFixTest {
    private val q = "MacBook Pro M5 48GB 1TB"

    // ------------------------------------------------------------------ 1. HTML stripped to clean text

    @Test
    fun ag1_pt16_plain_stripsTagsAndEntities_evenEscapedTwice() {
        assertEquals("Supercharged by M5 Pro. Up to 24 hours.", ProductInfo.plain("<p><strong>Supercharged</strong> by M5 Pro.</p><p>Up to 24&nbsp;hours.</p>"))
        assertEquals("Fast & quiet – “Pro”", ProductInfo.plain("&lt;p&gt;Fast &amp;amp; quiet &ndash; &ldquo;Pro&rdquo;&lt;/p&gt;"))
        assertEquals("A b", ProductInfo.plain("<div>A<script>var x='<p>';</script> <br/>b</div>"))
        assertEquals("Size < 2 kg", ProductInfo.plain("Size &lt; 2 kg"))
        assertEquals("", ProductInfo.plain(null))
    }

    @Test
    fun ag1_pt16_productPage_htmlInStructuredData_bioAndNameAreCleanText() {
        val html = """<script type="application/ld+json">{"@type":"Product","name":"Apple MacBook Pro M5 Pro &amp; 48GB, 1TB",
"description":"<p><strong>SUPERCHARGED BY M5 PRO</strong> &mdash; the 15-core CPU handles pro work.</p><ul><li>Up to 24 hours of battery life.</li></ul>",
"offers":{"price":"289900","priceCurrency":"INR"}}</script>"""
        val i = ProductInfo.fromHtml(html)
        assertEquals("Apple MacBook Pro M5 Pro & 48GB, 1TB", i.title)
        assertFalse(i.about, i.about.contains("<") || i.about.contains("&"))
        assertTrue(i.about, i.about.startsWith("SUPERCHARGED BY M5 PRO — the 15-core CPU handles pro work."))
        // the report's bio is clean too, whatever a page gave
        val d = ProductReport.Detail("croma", "Croma", "https://www.croma.com/p/1", i.copy(about = "<p><strong>Fast</strong> laptop.</p>"), null, true)
        val bio = ProductReport.bio(listOf(d), "x", q)!!
        assertEquals("Fast laptop.", bio.about)
    }

    // ------------------------------------------------------------------ 2. exact only when RAM, SSD and chip all match

    @Test
    fun ag1_pt16_verdict_exactOnlyWhenAllShownAndSame_unknownIsNeverExact() {
        val want = ProductReport.wanted(q)!!
        assertTrue(ProductReport.verdict(want, VariantMatch.parse("Apple MacBook Pro M5 Pro 48GB Unified Memory 1TB SSD")).exact)
        val noSsd = ProductReport.verdict(want, VariantMatch.parse("Apple MacBook Pro M5 Pro 48GB Unified Memory"))
        assertFalse(noSsd.exact)
        assertEquals("closest: SSD not shown", noSsd.words)
        assertEquals("closest: 16GB RAM (wanted 48GB), 512GB SSD (wanted 1TB)",
            ProductReport.verdict(want, VariantMatch.parse("MacBook Pro M5 16GB 512GB SSD")).words)
        assertEquals("closest: M4 chip (wanted M5)", ProductReport.verdict(want, VariantMatch.parse("MacBook Pro M4 48GB 1TB SSD")).words)
        assertEquals("closest: chip not shown", ProductReport.verdict(want, VariantMatch.parse("MacBook Pro 48GB 1TB SSD")).words)
        assertNull(ProductReport.wanted("a laptop"))
        // the page's specs fill what the title doesn't show; the title's own words come first
        val page = ProductInfo.Specs(chip = "Apple M5 Pro", ram = "48GB", ssd = "1TB")
        assertTrue(ProductReport.verdict(want, ProductReport.specOf("Apple MacBook Pro 14-inch", page)).exact)
        assertFalse(ProductReport.verdict(want, ProductReport.specOf("Apple MacBook Pro M5 16GB", page)).exact)
    }

    @Test
    fun ag1_pt16_rowLabels_amazonWithStorageNotShown_isClosest_notExact() {
        val amazon = PriceTable.Row("Amazon", "Apple 2025 MacBook Pro Laptop with M5 Pro chip, 48GB Unified Memory; Space Black", "₹2,89,900",
            "https://www.amazon.in/dp/B0FAKE1234", exact = true) // (the card's ranking said exact)
        assertEquals("closest: SSD not shown", ProductReport.matchWords(amazon, q))
        // its product page shows 1TB: now it is exact
        val d = ProductReport.Detail("amazon", "Amazon", amazon.link, ProductInfo.fromHtml(PhoneTest17ReportTest.AMAZON_PAGE), null, true)
        assertEquals("exact match", ProductReport.matchWords(amazon, q, d))
        // relabel puts it in the table, both ways
        val t = PriceTable().apply { put(amazon) }
        ProductReport.relabel(t, q, emptyMap())
        assertEquals(false, t.all[0].exact)
        assertEquals("SSD not shown", t.all[0].closest)
        assertTrue(t.all[0].productWords, t.all[0].productWords.endsWith("(closest match: SSD not shown)"))
        ProductReport.relabel(t, q, mapOf("amazon" to d))
        assertEquals(true, t.all[0].exact)
        assertEquals("", t.all[0].closest)
        val line = ProductReport.line(1, t.all[0], q, d)
        assertTrue(line, line.contains(", exact match, Rs 2,89,900, https://www.amazon.in/dp/B0FAKE1234"))
    }

    @Test
    fun ag1_pt16_bio_neverFromABaseModelPage_exactPageWins() {
        val base = ProductReport.Detail("amazon", "Amazon", "https://www.amazon.in/dp/B0BASE0001",
            ProductInfo.fromHtml("""<h1>Apple MacBook Pro M5 16GB 512GB SSD</h1><div data-maya="spec"><table><tr><th>RAM Memory Installed Size</th><td>16 GB</td></tr>
<tr><th>Hard Disk Size</th><td>512 GB</td></tr><tr><th>Item Weight</th><td>1.55 kg</td></tr></table></div>"""), null, true) // (the row said exact)
        val croma = ProductReport.Detail("croma", "Croma", "https://www.croma.com/apple-macbook-pro/p/312345",
            ProductInfo.fromHtml("<h1>APPLE MacBook Pro 14 M5 Pro 48GB 1TB SSD</h1>"), null, false)
        val bio = ProductReport.bio(listOf(base, croma), "x", q)!!
        assertTrue(bio.exact)
        assertEquals("48GB", bio.specs.ram)
        assertEquals("1TB", bio.specs.ssd)
        assertEquals("1.55 kg", bio.specs.weight) // (the same for every configuration: from any page)
        assertTrue(bio.name, bio.name.startsWith("APPLE MacBook Pro 14 M5 Pro 48GB"))
        assertEquals("", bio.note)
        assertTrue(ProductReport.specLines(bio).contains("RAM: 48GB"))
    }

    @Test
    fun ag1_pt16_bio_noExactPage_closestNamedAndDisagreeingSpecsFlagged() {
        val base = ProductReport.Detail("amazon", "Amazon", "https://www.amazon.in/dp/B0BASE0001",
            ProductInfo.fromHtml("<h1>Apple MacBook Pro M5 16GB 512GB SSD</h1>"), null, true)
        val bio = ProductReport.bio(listOf(base), "x", q)!!
        assertFalse(bio.exact)
        assertTrue(bio.note, bio.note.startsWith("No store page showed the exact M5 / 48GB RAM / 1TB SSD: these specs are for the closest listing, Amazon's Apple MacBook Pro M5 16GB 512GB SSD"))
        assertTrue(bio.note, bio.note.contains("16GB RAM (wanted 48GB)"))
        assertEquals("Key specs of the closest listing (from Amazon's product page):", ProductReport.specsHeading(bio))
        val lines = ProductReport.specLines(bio)
        assertTrue(lines.toString(), lines.contains("RAM: 16GB (this listing; you asked for 48GB)"))
        assertTrue(lines.toString(), lines.contains("SSD: 512GB (this listing; you asked for 1TB)"))
        val w = ProductReport.whatsappText(PriceTable().apply { put(PriceTable.Row("Amazon", "Apple MacBook Pro M5 16GB 512GB SSD", "₹1,69,900", base.link)) },
            "T", bio, q, mapOf("amazon" to base))
        assertTrue(w, w.contains(bio.note + "\nKey specs of the closest listing"))
        assertTrue(w, w.contains("closest: 16GB RAM (wanted 48GB), 512GB SSD (wanted 1TB)"))
        assertTrue(ProductReport.chatBio(bio).contains("- **RAM:** 16GB (this listing; you asked for 48GB)"))
    }

    @Test
    fun ag1_pt16_pageSpecs_aSpecTableOfAnotherModel_neverOverridesTheListingsOwnWords() {
        val info = ProductInfo.fromHtml("""<h1>Apple 2025 MacBook Pro M5 Pro 48GB Unified Memory 1TB SSD</h1><div data-maya="spec"><table>
<tr><th>RAM Memory Installed Size</th><td>16 GB</td></tr><tr><th>Hard Disk Size</th><td>512 GB</td></tr></table></div>""")
        val s = ProductReport.pageSpecs(info)
        assertEquals("48GB", s.ram)
        assertEquals("1TB", s.ssd)
        assertEquals("Apple M5 Pro", s.chip)
        // the table's listing name comes before the page's title
        val s2 = ProductReport.pageSpecs(ProductInfo.fromHtml("<h1>MacBook Pro 14-inch</h1>"), "MacBook Pro M5 Pro 24GB 1TB SSD")
        assertEquals("24GB", s2.ram)
    }

    // ------------------------------------------------------------------ 3. links: product pages only

    @Test
    fun ag1_pt16_isSearch_searchPagesVsProductPages() {
        for (u in listOf("https://www.amazon.in/s?k=MacBook+Pro+M5", "https://www.flipkart.com/search?q=macbook",
            "https://www.croma.com/searchB?q=macbook%3Arelevance&text=macbook", "https://www.reliancedigital.in/search?q=macbook",
            "https://www.apple.com/in/search/macbook-pro?src=serp", "https://www.google.com/search?tbm=shop&q=macbook",
            "https://www.vijaysales.com/search-listing?q=macbook", "https://www.tatacliq.com/search/?text=macbook",
            "https://www.jiomart.com/search/macbook", "https://shop.example.in/catalog?q=macbook")) assertTrue(u, LinkTidy.isSearch(u))
        for (u in listOf("https://www.amazon.in/dp/B0FAKE1234", "https://www.flipkart.com/apple-macbook-pro/p/itmfake123?pid=COMFAKE123",
            "https://www.croma.com/apple-macbook-pro-m5/p/312345", "https://www.reliancedigital.in/product/apple-macbook-pro-m5-pro-48gb",
            "https://www.apple.com/in/shop/buy-mac/macbook-pro", "https://www.apple.com/in/shop/buy-mac/macbook-pro/14-inch-space-black",
            "", "not a link")) assertFalse(u, LinkTidy.isSearch(u))
    }

    @Test
    fun ag1_pt16_aRowWithOnlyASearchPage_isNoListingFound_withNoLink() {
        val t = PriceTable().apply {
            put(PriceTable.Row("Amazon", "Apple MacBook Pro M5 48GB 1TB", "₹2,89,900", "https://www.amazon.in/s?k=MacBook+Pro+M5+48GB+1TB"))
            put(PriceTable.Row("Croma", "APPLE MacBook Pro M5 Pro 48GB 1TB SSD", "₹2,79,990", "https://www.croma.com/apple-macbook-pro/p/312345"))
        }
        assertEquals("1. Amazon: no listing found", ProductReport.line(1, t.all[0], q, null))
        ProductReport.relabel(t, q, emptyMap())
        val amazon = t.all[0]
        assertFalse(amazon.found)
        assertEquals(PriceTable.NO_LISTING, amazon.note)
        assertEquals("", amazon.link)
        assertEquals(true, t.all[1].exact)
        val w = ProductReport.whatsappText(t, "T", null, q, emptyMap())
        assertFalse(w, w.contains("amazon.in/s?"))
        assertTrue(w, w.contains("1. Amazon: no listing found\n2. Croma: "))
        assertEquals(PriceTable.NO_LISTING, PriceTable.note("no listing found"))
        assertTrue(PriceTable.saysNotFound("no listing found"))
    }

    @Test
    fun ag1_pt16_addRow_aPriceOnASearchPage_isNotAddedWithItsSearchLink() {
        val p = Phone()
        val events = mutableListOf<JSONObject>()
        val requests = mutableListOf<List<Pair<String, String>>>()
        val answers = ArrayDeque(listOf(
            """{"action":"open_url","url":"https://www.amazon.in/s?k=MacBook+Pro+M5+48GB+1TB"}""",
            """{"action":"add_row","store":"Amazon","product":"Apple MacBook Pro M5 48GB 1TB","price":"₹2,89,900"}""",
        ))
        LiteAgent("s", { requests += it; answers.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }, p::tool, { events += it },
            { false }, maxSteps = 6, cloud = true).run("Find the price of a MacBook Pro M5 48GB 1TB on Amazon and make a table", "")
        val told = requests.joinToString("\n") { m -> m.joinToString("\n") { it.second } }
        assertTrue(told, told.contains("Not added: that is Amazon's search page, not the product's own page."))
        val result = events.last { it.getString("type") == "result" }.getString("result")
        assertFalse(result, result.contains("amazon.in/s?k="))
    }

    // ------------------------------------------------------------------ 4. heavy store pages; unusable answers skip a store

    @Test
    fun ag1_pt16_storePage_keepsNamePricesOptionsSpecs_dropsMenusFooterFootnotes() {
        val text = WebScripts.format(JSONObject().put("title", "Buy MacBook Pro - Apple (IN)").put("url", "https://www.apple.com/in/shop/buy-mac/macbook-pro")
            .put("text", APPLE_HEAVY).toString())!!
        val p = LitePage.parse(text)
        assertTrue(StorePage.heavy(p.body))
        val c = StorePage.compact(p.text)
        assertTrue(c, c.startsWith("Page: Buy MacBook Pro - Apple (IN)\nURL: https://www.apple.com/in/shop/buy-mac/macbook-pro\n\n" + StorePage.NOTE))
        assertTrue(c, c.contains("Buy 14-inch MacBook Pro"))
        assertTrue(c, c.contains("[40] radio \"M5 Pro chip with 15-core CPU, 16-core GPU, 48GB unified memory, 1TB SSD storage\""))
        assertTrue(c, c.contains("₹3,49,900.00"))
        assertTrue(c, c.contains("[41] button \"Select\""))
        assertFalse(c, c.contains("Privacy Policy"))
        assertFalse(c, c.contains("[3] link \"iPad\""))
        assertFalse(c, c.contains("Apple Footnotes"))
        assertTrue("${c.length} of ${p.text.length}", c.length < p.text.length / 2)
        // its items still work for a tap
        assertNotNull(LitePage.parse(c).byRef(40))
        // a short page is shown as it is
        assertFalse(StorePage.heavy("short"))
    }

    @Test
    fun ag1_pt16_unusableAnswersTwiceOnOneStore_skipThatStore_runGoesOnAndSends() {
        val p = Phone(appleHeavy = true)
        val lp = Fake()
        val answers = ArrayDeque(listOf(
            """{"action":"search_store","store":"Amazon"}""",
            """{"action":"add_row","store":"Amazon","pick":"P1"}""",
            """{"action":"search_store","store":"Apple Store India"}""",
            """{"plan":"I am looking at the configurations on this page first"}""",
            """{"action":"tap","id":""",
            """{"action":"share_table","contact":"big friend"}""",
        ))
        val events = mutableListOf<JSONObject>()
        val requests = mutableListOf<List<Pair<String, String>>>()
        val agent = LiteAgent("s", { requests += it; answers.removeFirstOrNull() ?: """{"action":"done","answer":"Sent."}""" }, p::tool,
            { events += it }, { false }, maxSteps = 30, phone = lp, cloud = true)
        agent.run(TWO_STORES, "")
        assertTrue(events.none { it.getString("type") == "maya_error" })
        val apple = agent.priceTable.all.first { it.store.startsWith("Apple") }
        assertEquals(PriceTable.COULDNT_READ, apple.note)
        assertTrue(agent.storeQueue!!.allDone)
        assertTrue(events.any { it.optString("text").startsWith("Skipped Apple Store") })
        // the heavy Apple page went to the model cut down (tighter after the first unusable answer)
        val appleViews = requests.map { m -> m.last().second }.filter { it.contains("apple.com/in/shop/buy-mac") }
        assertTrue(appleViews.isNotEmpty())
        assertTrue(appleViews.all { it.contains(StorePage.NOTE) && !it.contains("Privacy Policy") })
        // the table still went, Apple's row saying why
        assertEquals(1, lp.cards.size)
        assertTrue(lp.cards.single()!!, lp.cards.single()!!.contains("Apple Store: couldn't read"))
        val result = events.last { it.getString("type") == "result" }.getString("result")
        assertTrue(result, result.contains("| Amazon |"))
    }

    @Test
    fun ag1_pt16_unusableAnswersAfterEveryStore_stillEndWithTheTable_notAnError() {
        val p = Phone()
        val lp = Fake()
        val answers = ArrayDeque(listOf(
            """{"action":"search_store","store":"Amazon"}""",
            """{"action":"add_row","store":"Amazon","pick":"P1"}""",
            """{"action":"search_store","store":"Apple Store India"}""",
            """{"action":"add_row","store":"Apple Store India","pick":"P1"}""",
            """{"plan":"look again"}""", """{"plan":"still looking"}""", """{"action":""",
        ))
        val events = mutableListOf<JSONObject>()
        LiteAgent("s", { answers.removeFirstOrNull() ?: """{"plan":"no step"}""" }, p::tool, { events += it }, { false }, maxSteps = 30, phone = lp, cloud = true)
            .run(TWO_STORES, "")
        assertTrue(events.none { it.getString("type") == "maya_error" })
        assertEquals(1, lp.cards.size) // (the table sent with Maya's own card)
    }

    // ------------------------------------------------------------------ 5. network: retry with backoff, resume

    @Test
    fun ag1_pt16_transient_networkFailuresOnly() {
        assertTrue(NetRetry.transient(java.net.UnknownHostException("Unable to resolve host \"openrouter.ai\"")))
        assertTrue(NetRetry.transient(java.net.SocketTimeoutException("timeout")))
        assertTrue(NetRetry.transient(java.net.SocketException("Connection reset")))
        assertTrue(NetRetry.transient(java.io.IOException()))
        assertTrue(NetRetry.transient(IllegalStateException("The online service had a problem. (Bad gateway)")))
        assertTrue(NetRetry.transient(IllegalStateException("The online service took too long.")))
        assertTrue(NetRetry.transient(RuntimeException("wrapped", java.net.ConnectException("Failed to connect"))))
        assertFalse(NetRetry.transient(IllegalStateException("The online service didn't accept the key.")))
        assertFalse(NetRetry.transient(IllegalStateException("The online service says the account is out of credits.")))
        assertFalse(NetRetry.transient(IllegalStateException("The online service doesn't know this model. Pick another one in Settings, under Quick helper.")))
        assertFalse(NetRetry.transient(IllegalStateException("No model is running")))
        assertFalse(NetRetry.transient(IllegalStateException("Stopped.")))
        assertEquals(57_000L, NetRetry.DELAYS_MS.sum())
        assertEquals(listOf(2_000L, 5_000L, 10_000L, 20_000L, 20_000L), NetRetry.DELAYS_MS.toList())
    }

    @Test
    fun ag1_pt16_dropThenBack_sameStepGoesOn_waitsGrow() {
        var n = 0
        val slept = mutableListOf<Long>()
        val events = mutableListOf<JSONObject>()
        val seen = mutableListOf<List<Pair<String, String>>>()
        LiteAgent("s", { m ->
            n++
            if (n <= 2) throw java.net.UnknownHostException("Unable to resolve host \"openrouter.ai\": No address associated with hostname")
            seen += m
            """{"action":"done","answer":"The answer is 42."}"""
        }, { _, _ -> "" }, { events += it }, { false }, sleep = { slept += it }).run("What is six times seven?", "")
        assertEquals(3, n)
        assertEquals(7_000L, slept.sum()) // 2 s, then 5 s
        assertTrue(slept.all { it <= 500L })
        val steps = events.filter { it.getString("type") == "maya_step" }.map { it.getString("text") }
        assertTrue(steps.toString(), steps.contains(NetRetry.waiting(2_000, 1)))
        assertTrue(steps.toString(), steps.contains(NetRetry.waiting(5_000, 2)))
        assertTrue(steps.toString(), steps.contains(NetRetry.BACK))
        assertEquals("The answer is 42.", events.last { it.getString("type") == "result" }.getString("result"))
        assertTrue(events.none { it.getString("type") == "maya_error" })
    }

    @Test
    fun ag1_pt16_networkStaysDown_aboutAMinute_thenSaysSoPlainly() {
        val slept = mutableListOf<Long>()
        var n = 0
        val events = mutableListOf<JSONObject>()
        LiteAgent("s", { n++; throw java.net.SocketTimeoutException("timeout") }, { _, _ -> "" }, { events += it }, { false },
            sleep = { slept += it }).run("What is six times seven?", "")
        assertEquals(6, n) // the first try and five more
        assertEquals(57_000L, slept.sum())
        val err = events.last { it.getString("type") == "maya_error" }.getString("text")
        assertEquals(NetRetry.gaveUp(null), err)
        // a key the service refuses is never retried
        n = 0
        slept.clear()
        LiteAgent("s", { n++; throw IllegalStateException("The online service didn't accept the key.") }, { _, _ -> "" }, { }, { false },
            sleep = { slept += it }).run("What is six times seven?", "")
        assertEquals(1, n)
        assertTrue(slept.isEmpty())
    }

    @Test
    fun ag1_pt16_stopWhileWaiting_isAStop() {
        var stop = false
        val events = mutableListOf<JSONObject>()
        LiteAgent("s", { throw java.net.SocketException("Connection reset") }, { _, _ -> "" }, { events += it }, { stop },
            sleep = { stop = true }).run("What is six times seven?", "")
        assertTrue(events.any { it.getString("type") == "maya_stopped" })
        assertTrue(events.none { it.getString("type") == "maya_error" })
    }

    @Test
    fun ag1_ap1_pt16_dropWhileTheMessageIsTypedInWhatsApp_sendIsPressedOnceTheNetworkIsBack() {
        val w = WhatsAppPhone()
        var n = 0
        val events = mutableListOf<JSONObject>()
        LiteAgent("s", {
            n++
            when (n) {
                1 -> """{"action":"type","text":"Here is the price report for you","id":1}"""
                2 -> throw java.net.UnknownHostException("Unable to resolve host \"openrouter.ai\"")
                else -> """{"action":"done","answer":"Typed it."}"""
            }
        }, w::tool, { events += it }, { false }, sleep = { }).run("Send the price report to big friend on WhatsApp", "")
        assertEquals(1, w.sendTaps)
        assertTrue(events.any { it.optString("text").startsWith("The connection is back: sending the message") })
        assertTrue(events.none { it.getString("type") == "maya_error" })
        assertTrue(events.any { it.getString("type") == "result" })
    }

    @Test
    fun ag1_pt16_dropWithTheMessageTyped_networkNeverBack_chatSaysItIsNotSent() {
        val w = WhatsAppPhone()
        var n = 0
        val events = mutableListOf<JSONObject>()
        LiteAgent("s", {
            n++
            if (n == 1) """{"action":"type","text":"Here is the price report for you","id":1}""" else throw java.net.SocketTimeoutException("timeout")
        }, w::tool, { events += it }, { false }, sleep = { }).run("Send the price report to big friend on WhatsApp", "")
        assertEquals(0, w.sendTaps)
        val err = events.last { it.getString("type") == "maya_error" }.getString("text")
        assertEquals(NetRetry.gaveUp("big friend"), err)
        assertTrue(err.contains("typed in WhatsApp but NOT sent"))
    }

    // ------------------------------------------------------------------ fakes

    private class WhatsAppPhone {
        var box = ""
        var sendTaps = 0
        fun tool(n: String, a: JSONObject): String = when (n) {
            "read_screen" -> "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n" +
                (if (box.isEmpty()) "[1] EditText \"Message\" (hint) @300,1400 {click edit focused}\n[2] ImageButton desc=\"Voice message\" @650,1400 {click}"
                else "[1] EditText \"$box\" @300,1400 {click edit focused}\n[2] ImageButton desc=\"Send\" @650,1400 {click}")
            "type_text" -> {
                box = a.getString("text")
                "Typed."
            }
            "tap" -> {
                if (box.isNotEmpty()) {
                    sendTaps++
                    box = ""
                }
                "Tapped."
            }
            else -> "ok"
        }
    }

    private class Phone(val appleHeavy: Boolean = false) {
        var url = ""
        var screen = HOME
        fun tool(n: String, a: JSONObject): String = when (n) {
            "read_screen" -> screen
            "web_open" -> {
                url = a.getString("url")
                page()
            }
            "web_read" -> page()
            "web_products" -> {
                val cards = when {
                    url.contains("amazon") -> listOf(PhoneTest15ResearchTest.AMAZON_CARD)
                    url.contains("apple.com") && !appleHeavy -> listOf(PhoneTest15ResearchTest.APPLE_CARD)
                    else -> emptyList()
                }
                val arr = JSONArray()
                cards.forEach { arr.put(it) }
                JSONObject().put("url", url).put("title", "results").put("cards", arr).toString()
            }
            "web_page_info" -> JSONObject().put("url", url).put("html", if (url.contains("amazon.in/dp/")) PhoneTest17ReportTest.AMAZON_PAGE else "").toString()
            "web_shot" -> "Took a picture. share name: Maya_page_" + a.getString("store").replace(" ", "") + "_1.jpg"
            "save_table_image" -> "Made a picture of the table. share name: Maya_table_1.png"
            "open_url" -> {
                val text = java.net.URLDecoder.decode(a.getString("url").substringAfter("text="), "UTF-8")
                screen = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n" +
                    "[1] EditText \"${text.replace('\n', ' ').replace('"', '\'').take(157)}...\" @300,1400 {click edit focused}\n" +
                    "[2] ImageButton desc=\"Send\" @650,1400 {click}"
                "Opened the link."
            }
            "tap" -> {
                screen = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n" +
                    "[1] EditText \"Message\" (hint) @300,1400 {click edit}\n[2] ImageButton desc=\"Voice message\" @650,1400 {click}"
                "Tapped."
            }
            "press" -> {
                screen = HOME
                "Pressed home."
            }
            "share_image" -> {
                screen = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n" +
                    "[1] EditText \"Add a caption…\" (hint) @300,1400 {click edit focused}\n[2] ImageButton desc=\"Send\" @650,1400 {click}"
                "Opened WhatsApp with the picture."
            }
            else -> "ok"
        }

        private fun page(): String {
            val body = if (url.contains("apple.com") && appleHeavy) APPLE_HEAVY else "[1] link \"result\"\n₹2,89,900"
            return WebScripts.format(JSONObject().put("title", "p").put("url", url).put("text", body).toString())!!
        }
    }

    private class Fake : LitePhone {
        val cards = mutableListOf<String?>()
        override fun contacts(name: String) = listOf("big friend" to "98765 43210").filter { it.first.contains(name, true) }
        override fun international(number: String): String? = "+91" + number.filter { it.isDigit() }.takeLast(10)
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?): Direct {
            cards += text
            return Direct(Direct.Status.DONE)
        }
    }

    companion object {
        const val TWO_STORES = "Find the price of a MacBook Pro M5 with 48 GB RAM and 1 TB SSD on Amazon and Apple Store India, " +
            "make a table with store, product, price and link, and send it to big friend on WhatsApp with the links."

        private const val HOME = "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Clock\" @100,100"

        /** Apple Store India's buy page as Maya's browser reads it: menus, the configurations, footnotes and the footer. */
        val APPLE_HEAVY: String = buildString {
            append("[1] link \"Apple\" -> /in/\n[2] link \"Store\" -> /in/store [3] link \"iPad\" -> /in/ipad/ [4] link \"Mac\" -> /in/mac/\n")
            append("[5] link \"iPhone\" -> /in/iphone/ [6] link \"Watch\" -> /in/watch/ [7] link \"AirPods\" -> /in/airpods/\n")
            append("[8] link \"TV & Home\" [9] link \"Entertainment\" [10] link \"Accessories\" [11] link \"Support\"\n")
            append("[12] button \"Search apple.com\" [13] button \"Shopping Bag\"\n")
            append("Buy 14-inch MacBook Pro\n")
            for (i in 1..12) append("Get up to ₹10,000.00 instant savings with eligible cards. Learn more about No Cost EMI and bank offers that apply at checkout for this purchase number $i.\n")
            append("[40] radio \"M5 Pro chip with 15-core CPU, 16-core GPU, 48GB unified memory, 1TB SSD storage\"\n₹3,49,900.00 [41] button \"Select\"\n")
            append("[42] radio \"M5 chip with 10-core CPU, 10-core GPU, 16GB unified memory, 512GB SSD storage\"\n₹1,69,900.00 [43] button \"Select\"\n")
            append("Apple Footnotes\n")
            for (i in 1..20) append("$i. Testing conducted by Apple in October 2026 using preproduction systems and software, results may vary and depend on many factors including usage, configuration and network conditions, see the site for full details of this test number $i.\n")
            append("[90] link \"Privacy Policy\" [91] link \"Terms of Use\" [92] link \"Sales and Refunds\" [93] link \"Site Map\"\n")
            append("Copyright © 2026 Apple Inc. All rights reserved.\n")
        }
    }
}
