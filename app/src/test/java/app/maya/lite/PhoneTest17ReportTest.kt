package app.maya.lite

import app.maya.web.PageShot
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
 * AG-1, AP-1, phone test 17 (the owner: the price research was half done: no links went, it didn't say for which spec
 * each store showed its price; it has to be detailed, with links and screenshots, a brief bio of the product with its
 * important specs, then the price per store). Each picked listing's product page is read in Maya's browser (its
 * specs, a picture of it); the report has the bio, the specs ("not listed" where no page gave one), one line a store
 * (listing, its spec, exact or closest, price, link); WhatsApp gets the text, the table's picture, then the store
 * pages' pictures as one share.
 */
class PhoneTest17ReportTest {
    // ------------------------------------------------------------------ reading a product page

    @Test
    fun ag1_pt17_amazonPage_titlePriceSpecsFromTable_aboutFromBullets_notTheStoresSalesWords() {
        val i = ProductInfo.fromHtml(AMAZON_PAGE, "https://www.amazon.in/dp/B0FAKE1234")
        assertEquals("Apple 2025 MacBook Pro Laptop with M5 Pro chip, 14.2-inch Liquid Retina XDR Display, 48GB Unified Memory, " +
            "1TB SSD Storage; Space Black", i.title)
        assertEquals("₹2,89,900", i.price) // (not the struck-out ₹3,09,900, not the EMI)
        val s = i.specs
        assertEquals("Apple M5 Pro", s.chip)
        assertEquals("15-core", s.cpu)
        assertEquals("16-core", s.gpu)
        assertEquals("48GB", s.ram)
        assertEquals("1TB", s.ssd)
        assertEquals("14.2-inch Liquid Retina XDR", s.display)
        assertEquals("up to 24 hours", s.battery)
        assertEquals("1.6 kg", s.weight)
        assertEquals("Space Black", s.colour)
        assertEquals("Apple M5 Pro (15-core CPU, 16-core GPU)", s.chipLine)
        assertTrue(i.about, i.about.startsWith("SUPERCHARGED BY M5 PRO"))
        assertTrue(i.about, i.about.contains("single charge."))
        assertFalse(i.about, i.about.contains("Amazon.in"))
    }

    @Test
    fun ag1_pt17_applePage_structuredData_priceNameColour_dlSpecs_textSpecs() {
        val i = ProductInfo.fromHtml(APPLE_PAGE, "https://www.apple.com/in/shop/buy-mac/macbook-pro/14-inch")
        assertEquals("14-inch MacBook Pro - Space Black", i.title)
        assertEquals("₹2,99,900", i.price)
        assertTrue(i.about, i.about.startsWith("The most powerful MacBook Pro ever."))
        val s = i.specs
        assertEquals("Apple M5 Pro", s.chip)
        assertEquals("15-core", s.cpu)
        assertEquals("16-core", s.gpu)
        assertEquals("48GB", s.ram)
        assertEquals("1TB", s.ssd)
        assertEquals("14.2-inch Liquid Retina XDR", s.display)
        assertEquals("up to 24 hours", s.battery)
        assertEquals("1.62 kg", s.weight)
        assertEquals("Space Black", s.colour)
    }

    @Test
    fun ag1_pt17_aSpecNoPageGives_isNotListed_neverGuessed() {
        val i = ProductInfo.fromHtml("<h1>Apple MacBook Pro M5 Pro 48GB 1TB</h1><div data-maya=\"price\"><span class=\"price\">₹2,84,990</span></div>")
        assertEquals("₹2,84,990", i.price)
        val lines = i.specs.lines().toMap()
        assertEquals(ProductInfo.NOT_LISTED, lines["Battery"])
        assertEquals(ProductInfo.NOT_LISTED, lines["Weight"])
        assertEquals(ProductInfo.NOT_LISTED, lines["Display"])
        assertFalse(lines.containsKey("Colour")) // (only when the page gives one)
        assertEquals("Apple M5 Pro", i.specs.chip)
        // web_page_info's JSON, and an answer that is none
        val j = JSONObject().put("url", "https://x.in/p").put("html", AMAZON_PAGE).toString()
        assertEquals("48GB", ProductInfo.parse(j)!!.specs.ram)
        assertNull(ProductInfo.parse("ok"))
        assertNull(ProductInfo.parse("""{"url":"https://x.in","html":""}"""))
        assertTrue(ProductInfo.SCRIPT.contains("application/ld+json") && ProductInfo.SCRIPT.contains("(60000)"))
        assertEquals("Apple MacBook Pro", ProductInfo.tidyTitle("Buy Apple MacBook Pro : Amazon.in: Computers"))
    }

    @Test
    fun ag1_pt17_flipkartSpecRows_andDetailBulletsWithMarks() {
        val html = """<div data-maya="spec"><table><tr><td>Processor Name</td><td><ul><li>M5 Pro</li></ul></td></tr>
<tr><td>RAM</td><td><ul><li>48 GB</li></ul></td></tr><tr><td>SSD Capacity</td><td><ul><li>1 TB</li></ul></td></tr>
<tr><td>Screen Size</td><td><ul><li>36.07 cm (14.2 Inch)</li></ul></td></tr></table>
<ul><li><span>Item Weight &#8207; : &#8206; 1.6 kg</span></li></ul></div>"""
        val s = ProductInfo.fromHtml(html).specs
        assertEquals("Apple M5 Pro", s.chip)
        assertEquals("48GB", s.ram)
        assertEquals("1TB", s.ssd)
        assertEquals("14.2-inch", s.display)
        assertEquals("1.6 kg", s.weight)
    }

    // ------------------------------------------------------------------ the bio and the report

    private fun table() = PriceTable().apply {
        put(PriceTable.Row("Amazon", "Apple 2025 MacBook Pro Laptop with M5 Pro chip, 48GB Unified Memory, 1TB SSD Storage; Space Black",
            "₹2,89,900", "https://www.amazon.in/dp/B0FAKE1234", exact = true))
        put(PriceTable.Row("Croma", "", "", "", PriceTable.NOT_FOUND))
        put(PriceTable.Row("Apple Store", "MacBook Pro 14-inch M5 Pro chip, 24GB unified memory, 1TB SSD storage", "₹2,49,900",
            "https://www.apple.com/in/shop/buy-mac/macbook-pro/14-inch", closest = "24GB RAM (wanted 48GB)", starting = true, exact = false))
    }

    private fun details(): Map<String, ProductReport.Detail> = linkedMapOf(
        "amazon" to ProductReport.Detail("amazon", "Amazon", "https://www.amazon.in/dp/B0FAKE1234",
            ProductInfo.fromHtml(AMAZON_PAGE), "Maya_page_amazon_1.jpg", true),
        "apple store" to ProductReport.Detail("apple", "Apple Store", "https://www.apple.com/in/shop/buy-mac/macbook-pro/14-inch",
            ProductInfo.fromHtml("<h1>MacBook Pro 14-inch</h1><div data-maya=\"spec\"><dl><dt>Weight</dt><dd>1.55 kg</dd></dl></div>"),
            "Maya_page_apple_1.jpg", false),
    )

    @Test
    fun ag1_pt17_bio_bestMatchingPageFirst_otherPagesFillOnlyWhatIsTheSameForEveryConfiguration() {
        val bio = ProductReport.bio(details().values.toList(), "MacBook Pro M5")!!
        // the exact match (Amazon) before Apple's closest one
        assertTrue(bio.name, bio.name.startsWith("Apple 2025 MacBook Pro Laptop with M5 Pro chip"))
        assertEquals("48GB", bio.specs.ram)
        assertEquals("1.6 kg", bio.specs.weight) // (Amazon's own; Apple's 1.55 kg only fills a gap)
        assertEquals(listOf("Amazon"), bio.sources)
        assertEquals("Key specs (from Amazon's product page):", ProductReport.specsHeading(bio))
        assertTrue(ProductReport.specLines(bio).contains("Chip: Apple M5 Pro (15-core CPU, 16-core GPU)"))
        // a page with nothing read: no bio
        assertNull(ProductReport.bio(listOf(ProductReport.Detail("croma", "Croma", "https://x", null, null, false)), "x"))
        // a gap filled from another page names it
        val thin = ProductReport.Detail("croma", "Croma", "https://c", ProductInfo.fromHtml("<h1>APPLE MacBook Pro 14 M5 Pro 48GB 1TB</h1>"), null, true)
        val b2 = ProductReport.bio(listOf(thin, details().getValue("amazon")), "x")!!
        assertEquals("1.6 kg", b2.specs.weight)
        assertEquals(listOf("Croma", "Amazon"), b2.sources)
        assertEquals("Key specs (from the product pages of Croma and Amazon):", ProductReport.specsHeading(b2))
    }

    @Test
    fun ag1_pt17_storeLine_listingItsSpec_exactOrClosest_rsPrice_fullLink() {
        val t = table()
        val d = details()
        val q = "MacBook Pro M5 48GB 1TB"
        assertEquals("1. Amazon: Apple 2025 MacBook Pro Laptop with M5 Pro chip, 48GB Unified Memory, 1TB SSD Storage; Space Black " +
            "(M5 Pro / 48GB RAM / 1TB SSD / Space Black), exact match, Rs 2,89,900, https://www.amazon.in/dp/B0FAKE1234",
            ProductReport.line(1, t.all[0], q, d["amazon"]))
        assertEquals("2. Croma: not found", ProductReport.line(2, t.all[1], q, null))
        assertEquals("3. Apple Store: MacBook Pro 14-inch M5 Pro chip, 24GB unified memory, 1TB SSD storage (M5 Pro / 24GB RAM / 1TB SSD), " +
            "closest: 24GB RAM (wanted 48GB), starting price Rs 2,49,900, https://www.apple.com/in/shop/buy-mac/macbook-pro/14-inch",
            ProductReport.line(3, t.all[2], q, d["apple store"]))
        // phone test 16: from its name; a field its name doesn't show is never an exact match
        assertEquals("exact match", ProductReport.matchWords(PriceTable.Row("X", "MacBook Pro M5 48GB 1TB", "₹1", "l"), q))
        assertEquals("closest: 512GB SSD (wanted 1TB)", ProductReport.matchWords(PriceTable.Row("X", "MacBook Pro M5 48GB 512GB SSD", "₹1", "l"), q))
        assertEquals("closest: RAM not shown, SSD not shown", ProductReport.matchWords(PriceTable.Row("X", "MacBook Pro 14-inch M5", "₹1", "l"), q))
        assertEquals("spec not confirmed", ProductReport.matchWords(PriceTable.Row("X", "MacBook Pro 14-inch M5", "₹1", "l"), ""))
        assertEquals("M5 / 16GB RAM / 512GB SSD / Silver", ProductReport.listingSpec("MacBook Air M5 16GB 512GB SSD silver"))
    }

    @Test
    fun ag1_pt17_whatsappText_bioSpecsThenALineAStore_noRupeeSign_linksAtLineEnds() {
        val t = table()
        val d = details()
        val bio = ProductReport.bio(d.values.toList(), "x")
        val w = ProductReport.whatsappText(t, "Prices: MacBook Pro M5 48GB/1TB", bio, "MacBook Pro M5 48GB 1TB", d)
        val lines = w.lines()
        assertEquals("*Prices: MacBook Pro M5 48GB/1TB*", lines[0])
        assertTrue(w, w.contains("\n_Apple 2025 MacBook Pro Laptop with M5 Pro chip"))
        assertTrue(w, w.contains("SUPERCHARGED BY M5 PRO"))
        assertTrue(w, w.contains("Key specs (from Amazon's product page):\n• Chip: Apple M5 Pro (15-core CPU, 16-core GPU)\n• RAM: 48GB\n• SSD: 1TB\n" +
            "• Display: 14.2-inch Liquid Retina XDR\n• Battery: up to 24 hours\n• Weight: 1.6 kg\n• Colour: Space Black\n\nPrices:\n1. Amazon: "))
        assertTrue(w, w.contains("\n2. Croma: not found\n3. Apple Store: "))
        assertEquals(PriceTable.SOURCE_NOTE, lines.last())
        assertFalse(w, w.contains("₹"))
        for (l in lines.filter { Regex("^\\d+\\. ").containsMatchIn(it) && it.contains("http") }) assertTrue(l, Regex("https://\\S+$").containsMatchIn(l))
        // no page read: no bio, the store lines straight after the title
        val plain = ProductReport.whatsappText(t, "T", null, "MacBook Pro M5 48GB 1TB", emptyMap())
        assertTrue(plain, plain.startsWith("*T*\n1. Amazon: "))
    }

    @Test
    fun ag1_pt17_chatBio_captions_cardWords() {
        val d = details()
        val bio = ProductReport.bio(d.values.toList(), "x")
        val md = ProductReport.chatBio(bio)
        assertTrue(md, md.startsWith("**Apple 2025 MacBook Pro Laptop with M5 Pro chip"))
        assertTrue(md, md.contains("- **RAM:** 48GB"))
        assertTrue(md, md.contains("- **Battery:** up to 24 hours"))
        assertEquals("", ProductReport.chatBio(null))
        val t = table()
        val shots = ProductReport.shots(t, d)
        assertEquals(listOf("Maya_page_amazon_1.jpg" to "Amazon – Rs 2,89,900", "Maya_page_apple_1.jpg" to "Apple Store – from Rs 2,49,900"), shots)
        // (phone test 19b: each picture goes with its own caption, never one caption for all)
        assertEquals(shots.size, shots.map { it.second }.distinct().size)
        val words = ProductReport.cardWords("the message", true, "Prices (table)", shots.map { it.second })
        assertTrue(words, words.startsWith("the message\n\nThen a picture of the table"))
        assertTrue(words, words.endsWith("Then 2 pictures of the store pages: Amazon – Rs 2,89,900; Apple Store – from Rs 2,49,900"))
        assertEquals(PriceTable.cardWords("m", false, "x"), ProductReport.cardWords("m", false, "x", emptyList()))
        assertEquals("Pictures of the store pages (Amazon, Apple Store) are in the phone's Pictures/Maya.", ProductReport.picturesNote(d.values.toList()))
    }

    // ------------------------------------------------------------------ sharing several pictures, and the page's picture

    @Test
    fun ag1_ap1_pt17_shareIntent_onePicture_send_several_sendMultiple_toTheContactsChat() {
        val one = ShareIntent.build(listOf("Maya_table_1.png"), "com.whatsapp", "919876543210@s.whatsapp.net", " Prices (table) ")!!
        assertEquals(ShareIntent.SEND, one.action)
        assertEquals("image/png", one.type)
        assertFalse(one.multiple)
        assertEquals("com.whatsapp", one.pkg)
        assertEquals("919876543210@s.whatsapp.net", one.jid)
        assertEquals("Prices (table)", one.text)
        val many = ShareIntent.build(listOf("Maya_page_amazon_1.jpg", "Maya_page_flipkart_1.jpg", "Maya_page_amazon_1.jpg", "../x.jpg", "a.txt"),
            "com.whatsapp", "919876543210@s.whatsapp.net", "")!!
        assertEquals(ShareIntent.SEND_MULTIPLE, many.action)
        assertTrue(many.multiple)
        assertEquals("image/jpeg", many.type)
        assertEquals(listOf("Maya_page_amazon_1.jpg", "Maya_page_flipkart_1.jpg"), many.names) // (in order, no repeat, no path)
        assertNull(many.text)
        assertEquals("image/*", ShareIntent.build(listOf("a.png", "b.jpg"), null, null, null)!!.type)
        assertNull(ShareIntent.build(listOf("../a.png", ".b.jpg", ""), "com.whatsapp", null, null))
        assertEquals(ShareIntent.MAX, ShareIntent.build((1..9).map { "p$it.jpg" }, null, null, null)!!.names.size)
        val bare = ShareIntent.build(listOf("a.jpg"), " ", "", null)!!
        assertNull(bare.pkg)
        assertNull(bare.jid)
    }

    @Test
    fun ap1_pt17_pagePicture_itemsInView_scale_maskedLikeStepPictures() {
        val j = JSONObject().put("w", 412).put("h", 800).put("items", JSONArray()
            .put(JSONArray().put("Customer care 98765 43210").put(10).put(100).put(300).put(130))
            .put(JSONArray().put("₹2,89,900").put(10).put(200).put(120).put(230))
            .put(JSONArray().put("broken"))).toString()
        val v = PageShot.items(j)
        assertEquals(412, v.width)
        assertEquals(2, v.items.size)
        val scale = PageShot.scale(1080, v.width)
        assertEquals(1080f / 412f, scale, 0.0001f)
        val boxes = ShotMask.boxes(v.items, scale, 1080, 2100)
        assertEquals(1, boxes.size) // the phone number is covered, the price stays
        assertFalse(boxes[0].label, boxes[0].label.contains("98765"))
        assertEquals(0, PageShot.items("nope").items.size)
        assertEquals(1f, PageShot.scale(1080, 0), 0f)
        assertEquals("Maya_page_reliancedigital_20261222_101500.jpg", PageShot.fileName("Reliance Digital", "20261222_101500"))
        assertEquals("Maya_page_store_1.jpg", PageShot.fileName(null, "1"))
        assertTrue(PageShot.TO_PRODUCT.contains("#productTitle") && PageShot.ITEMS.contains("($PAGE_ITEMS)"))
    }

    // ------------------------------------------------------------------ the whole task, end to end

    private class Phone {
        var screen = HOME
        var url = ""
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val opened = mutableListOf<String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            return when (n) {
                "read_screen" -> screen
                "web_open" -> {
                    url = a.getString("url")
                    opened += url
                    "Page: p\nURL: $url\n\nresults"
                }
                "web_read" -> "Page: p\nURL: $url\n\nresults"
                "web_products" -> products()
                "web_page_info" -> JSONObject().put("url", url).put("html", when {
                    url.contains("amazon.in/dp/") -> AMAZON_PAGE
                    url.contains("apple.com") -> APPLE_PAGE
                    else -> "<h1>Apple MacBook Pro M5 Pro 48GB 1TB</h1>"
                }).toString()
                "web_shot" -> "Took a picture of the page in Maya's browser. Saved in the phone's Pictures/Maya. share name: Maya_page_" +
                    a.getString("store").replace(" ", "") + "_1.jpg"
                "save_table_image" -> "Made a picture of the table. Saved in the phone's Pictures/Maya. share name: Maya_table_1.png"
                "open_url" -> {
                    val text = java.net.URLDecoder.decode(a.getString("url").substringAfter("text="), "UTF-8")
                    screen = chat(text.replace('\n', ' ').replace('"', '\'').take(157) + "...")
                    "Opened the link."
                }
                "tap" -> {
                    screen = CHAT_EMPTY
                    "Tapped."
                }
                "press" -> {
                    screen = HOME
                    "Pressed home."
                }
                "share_image" -> {
                    screen = PREVIEW
                    "Opened WhatsApp with the screenshot."
                }
                else -> "ok"
            }
        }

        private fun products(): String {
            val cards = when {
                url.contains("amazon") -> listOf(PhoneTest15ResearchTest.AMAZON_CARD)
                url.contains("flipkart") -> listOf(PhoneTest15ResearchTest.FLIPKART_CARD)
                url.contains("apple.com") -> listOf(PhoneTest15ResearchTest.APPLE_CARD)
                else -> emptyList()
            }
            val a = JSONArray()
            cards.forEach { a.put(it) }
            return JSONObject().put("url", url).put("title", "results").put("cards", a).toString()
        }
    }

    private class Fake : LitePhone {
        val cards = mutableListOf<String?>()
        val pictures = mutableListOf<String>()
        override fun preApprovePicture(session: String, pkg: String) {
            pictures += pkg
        }
        override fun contacts(name: String) = listOf("big friend" to "98765 43210").filter { it.first.contains(name, true) }
        override fun international(number: String): String? = "+91" + number.filter { it.isDigit() }.takeLast(10)
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?): Direct {
            cards += text
            return Direct(Direct.Status.DONE)
        }
    }

    @Test
    fun ag1_ap1_pt17_endToEnd_productPagesReadAndPictured_bioInTheText_tableThenStorePagesAsOneShare() {
        val p = Phone()
        val lp = Fake()
        val q = ArrayDeque(listOf(
            """{"action":"search_store","store":"Amazon"}""",
            """{"action":"add_row","store":"Amazon","pick":"P1"}""",
            """{"action":"search_store","store":"Flipkart"}""",
            """{"action":"add_row","store":"Flipkart","pick":"P1"}""",
            """{"action":"search_store","store":"Croma"}""",
            """{"action":"add_row","store":"Croma","status":"not found"}""",
            """{"action":"search_store","store":"Reliance Digital"}""",
            """{"action":"add_row","store":"Reliance Digital","status":"not found"}""",
            """{"action":"search_store","store":"Apple Store India"}""",
            """{"action":"add_row","store":"Apple Store India","pick":"P1"}""",
            """{"action":"share_table","contact":"big friend"}""",
        ))
        val events = mutableListOf<JSONObject>()
        val requests = mutableListOf<List<Pair<String, String>>>()
        val agent = LiteAgent("s", { requests += it; q.removeFirstOrNull() ?: """{"action":"done","answer":"Here is the table."}""" },
            p::tool, { events += it }, { false }, maxSteps = 40, phone = lp, cloud = true)
        agent.run(PhoneTest15ResearchTest.TASK, "")
        val result = events.last { it.getString("type") == "result" }.getString("result")

        // each picked listing's own page opened after its store's search, read, and pictured
        assertTrue(p.opened.toString(), p.opened.contains("https://www.amazon.in/dp/B0FAKE1234"))
        assertEquals(3, p.calls.count { it.first == "web_page_info" })
        assertEquals(3, p.calls.count { it.first == "web_shot" })
        val stores = agent.storeDetails.map { it.store }
        assertEquals(listOf("Amazon", "Flipkart", "Apple Store India"), stores)
        assertTrue(agent.storeDetails.all { it.shot != null })
        // the model was told what the page said
        val told = requests.joinToString("\n") { m -> m.joinToString("\n") { it.second } }
        assertTrue(told, told.contains("Read its product page (Chip Apple M5 Pro (15-core CPU, 16-core GPU); RAM 48GB"))
        // Apple's product page shows ₹2,99,900, but its row is a starting price for another configuration: kept as the card's
        assertEquals("₹2,49,900", agent.priceTable.all.last().price)

        // one card for everything: the text (bio, specs, a line a store), the table's picture, the store pages' pictures
        assertEquals(1, lp.cards.size)
        val words = lp.cards.single()!!
        assertTrue(words, words.contains("Key specs (from Amazon's product page):\n• Chip: Apple M5 Pro (15-core CPU, 16-core GPU)"))
        assertTrue(words, words.contains("1. Amazon: Apple 2025 MacBook Pro Laptop with M5 Pro chip"))
        assertTrue(words, words.contains("exact match, Rs 2,89,900, https://www.amazon.in/dp/B0FAKE1234\n"))
        assertTrue(words, words.contains("closest: 24GB RAM (wanted 48GB), starting price Rs 2,49,900, https://www.apple.com/in/shop/buy-mac/macbook-pro/14-inch"))
        assertTrue(words, words.contains("Then 3 pictures of the store pages: Amazon – Rs 2,89,900; Flipkart – Rs 2,84,990; Apple Store India – from Rs 2,49,900"))

        // the table's picture, then the store pages one by one to the contact's chat (phone test 19b: together, all
        // of them carried one caption), each with its own store's caption
        val shares = p.calls.filter { it.first == "share_image" }.map { it.second }
        assertEquals(4, shares.size)
        assertEquals("Maya_table_1.png", shares[0].getString("name"))
        assertEquals(listOf("Maya_page_amazon_1.jpg", "Maya_page_flipkart_1.jpg", "Maya_page_apple_1.jpg"), shares.drop(1).map { it.getString("name") })
        assertTrue(shares.drop(1).all { it.getString("jid") == "919876543210@s.whatsapp.net" && !it.has("names") })
        assertEquals(listOf("Amazon – Rs 2,89,900", "Flipkart – Rs 2,84,990", "Apple Store India – from Rs 2,49,900"), shares.drop(1).map { it.getString("text") })
        // the one OK covered each picture's Send, and ended after each share
        assertEquals(listOf("com.whatsapp", "", "com.whatsapp", "", "com.whatsapp", "", "com.whatsapp", ""), lp.pictures)

        // the chat's report: what went, the bio, the table, where the pictures are
        assertTrue(result, result.contains("Sent the pictures of the store pages to big friend"))
        assertTrue(result, result.contains("**Apple 2025 MacBook Pro Laptop with M5 Pro chip"))
        assertTrue(result, result.contains("- **RAM:** 48GB"))
        assertTrue(result, result.contains("| Amazon |"))
        assertTrue(result, result.contains("Pictures of the store pages (Amazon, Flipkart, Apple Store India) are in the phone's Pictures/Maya."))
        assertNotNull(agent.storeQueue)
    }

    companion object {
        private const val PAGE_ITEMS = PageShot.MAX_ITEMS

        // A product page as ProductInfo.SCRIPT gathers it (title, metadata, heading, price block, spec parts)
        const val AMAZON_PAGE = """<title>Apple 2025 MacBook Pro Laptop with M5 Pro chip, 48GB, 1TB : Amazon.in: Computers &amp; Accessories</title>
<meta name="description" content="Amazon.in: Buy Apple 2025 MacBook Pro Laptop online at low price in India on Amazon.in. Free Shipping. Cash On Delivery Available.">
<h1>Apple 2025 MacBook Pro Laptop with M5 Pro chip, 14.2-inch Liquid Retina XDR Display, 48GB Unified Memory, 1TB SSD Storage; Space Black</h1>
<div data-maya="price"><div id="corePriceDisplay_desktop_feature_div"><span class="a-price priceToPay"><span class="a-offscreen">₹2,89,900.00</span></span><span class="a-price a-text-price" data-maya-strike="1"><span class="a-offscreen">₹3,09,900.00</span></span><span>EMI from ₹14,016</span></div></div>
<div data-maya="spec"><div id="feature-bullets"><ul><li><span>SUPERCHARGED BY M5 PRO — The 15-core CPU and 16-core GPU of the M5 Pro chip handle demanding pro workflows with ease.</span></li><li><span>UP TO 24 HOURS OF BATTERY LIFE — MacBook Pro goes all day on a single charge.</span></li><li><span>STUNNING DISPLAY — The 14.2-inch Liquid Retina XDR display delivers 1,000 nits of sustained brightness.</span></li></ul></div></div>
<div data-maya="spec"><table id="productDetails_techSpec_section_1"><tr><th>Brand</th><td>Apple</td></tr><tr><th>Screen Size</th><td>14.2 Inches</td></tr><tr><th>RAM Memory Installed Size</th><td>48 GB</td></tr><tr><th>Hard Disk Size</th><td>1 TB</td></tr><tr><th>Item Weight</th><td>1.6 kg</td></tr><tr><th>Colour</th><td>Space Black</td></tr></table></div>"""

        const val APPLE_PAGE = """<title>MacBook Pro 14-inch - Apple (IN)</title>
<meta name="description" content="MacBook Pro with M5, M5 Pro and M5 Max brings blazing performance and up to 24 hours of battery life.">
<script type="application/ld+json">{"@context":"https://schema.org","@graph":[{"@type":"BreadcrumbList"},{"@type":"Product","name":"14-inch MacBook Pro - Space Black","description":"The most powerful MacBook Pro ever. M5 Pro chip with 15-core CPU and 16-core GPU, 48GB unified memory and 1TB SSD storage.","color":"Space Black","offers":[{"@type":"Offer","price":"299900.00","priceCurrency":"INR"}]}]}</script>
<div data-maya="spec"><dl><dt>Display</dt><dd>Liquid Retina XDR display; 14.2-inch (diagonal)</dd><dt>Battery and Power</dt><dd>Up to 24 hours Apple TV app movie playback</dd><dt>Weight</dt><dd>1.62 kg</dd></dl></div>"""

        private const val HOME = "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Clock\" @100,100"
        private fun chat(box: String) = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n" +
            "[1] EditText \"$box\" @300,1400 {click edit focused}\n[2] ImageButton desc=\"Send\" @650,1400 {click}"
        private const val CHAT_EMPTY = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n" +
            "[1] EditText \"Message\" (hint) @300,1400 {click edit}\n[2] ImageButton desc=\"Voice message\" @650,1400 {click}"
        private const val PREVIEW = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n" +
            "[1] EditText \"Add a caption…\" (hint) @300,1400 {click edit focused}\n[2] ImageButton desc=\"Send\" @650,1400 {click}"
    }
}
