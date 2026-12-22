package app.maya.lite

import app.maya.lite.QuickRoute.Helper
import app.maya.web.SiteSearch
import app.maya.web.WebScripts
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-1, AP-1, phone test 14: "Find the price of a MacBook Pro M5 with 48 GB RAM and 1 TB SSD on leading e-commerce
 * stores (…), make a neat table with store, product, price and link, send it to big friend on WhatsApp with the
 * links, and send a screenshot of the table too." The task goes to the quick helper; prices come only from the page,
 * links from the page; the table shows in the chat (Markdown) and goes on WhatsApp as a message with full links and a
 * picture of the table, both under one card of Maya's.
 */
class PhoneTest14TableTest {
    private fun sample(): PriceTable {
        val t = PriceTable()
        t.put(PriceTable.Row("Amazon", "Apple MacBook Pro M5 48GB 1TB", "₹2,49,900", "https://www.amazon.in/dp/B0ABCDEFGH"))
        t.put(PriceTable.Row("Croma", "", "", "", PriceTable.NOT_FOUND))
        t.put(PriceTable.Row("Reliance Digital", "", "", "", "page didn't load"))
        return t
    }

    // ------------------------------------------------------------------ routing

    @Test
    fun ag1_pt14_theSentence_goesToTheQuickHelper_notOpenCode() {
        assertFalse(QuickRoute.isCoding(TASK))
        assertEquals(Helper.QUICK, QuickRoute.decide(TASK, "", true, false))
        // right after an OpenCode turn in the same chat, too
        assertEquals(Helper.QUICK, QuickRoute.decide(TASK, "", true, true))
        assertEquals(Helper.QUICK, QuickRoute.decide("make a neat price table of RAM on Amazon and Flipkart", "", true, false))
    }

    @Test
    fun ag1_pt14_task_wantsTable_screenshotOfTable_title_andStores() {
        assertTrue(PriceTable.wanted(TASK))
        assertTrue(PriceTable.tableShot(TASK))
        assertFalse(PriceTable.wanted("Send a WhatsApp to big friend saying hi"))
        assertFalse(PriceTable.tableShot("Take a screenshot and send it on WhatsApp to big friend"))
        assertEquals("Prices: MacBook Pro M5 with 48 GB RAM and 1 TB SSD", PriceTable.title(null, TASK))
        assertEquals("My title", PriceTable.title(" My title ", TASK))
        assertEquals(setOf("amazon", "flipkart", "croma", "reliance", "apple"), QuickBudget.places(TASK))
        assertEquals(QuickBudget.STEPS_SEVERAL, QuickBudget.steps(TASK))
        assertEquals(QuickBudget.TIME_CAP_TABLE_MS, QuickBudget.timeCapMs(TASK))
        assertEquals(QuickBudget.TIME_CAP_MS, QuickBudget.timeCapMs("Open the calculator"))
        assertEquals(listOf("Flipkart", "Apple Store"), sample().missing(TASK))
    }

    // ------------------------------------------------------------------ the table's text

    @Test
    fun ag1_pt14_markdown_hasColumns_rows_shortLinks_andFullLinks() {
        val md = sample().markdown("Prices: MacBook Pro M5")
        assertTrue(md, md.startsWith("**Prices: MacBook Pro M5**"))
        assertTrue(md, md.contains("| Store | Product | Price | Link |\n|---|---|---|---|"))
        assertTrue(md, md.contains("| Amazon | Apple MacBook Pro M5 48GB 1TB | ₹2,49,900 | amazon.in/dp/B0ABCDEFGH |"))
        assertTrue(md, md.contains("| Croma | — | not found | — |"))
        assertTrue(md, md.contains("| Reliance Digital | — | page didn't load | — |"))
        assertTrue(md, md.contains("Links:\n- Amazon: https://www.amazon.in/dp/B0ABCDEFGH"))
        assertTrue(md, md.endsWith(PriceTable.SOURCE_NOTE))
    }

    @Test
    fun ag1_pt14_whatsappText_storeProductPriceLink_aLine() {
        val w = sample().whatsappText("Prices: MacBook Pro M5")
        val lines = w.lines()
        assertEquals("*Prices: MacBook Pro M5*", lines[0])
        // (phone test 15: "Store: product, Rs price, full link"; WhatsApp turns ₹ and an amount into a payment shortcut)
        assertEquals("1. Amazon: Apple MacBook Pro M5 48GB 1TB, Rs 2,49,900, https://www.amazon.in/dp/B0ABCDEFGH", lines[1])
        assertEquals("2. Croma: not found", lines[2])
        assertEquals("3. Reliance Digital: page didn't load", lines[3])
        assertFalse(w, w.contains("₹"))
        assertEquals(PriceTable.SOURCE_NOTE, lines.last())
    }

    @Test
    fun ag1_pt14_imageCells_andCardWords_andOneRowAStore() {
        val t = sample()
        assertEquals(listOf("Amazon", "Apple MacBook Pro M5 48GB 1TB", "₹2,49,900", "amazon.in/dp/B0ABCDEFGH"), t.imageCells()[0])
        assertEquals(listOf("Croma", "—", "not found", "—"), t.imageCells()[1])
        // a second row for a store replaces the first
        t.put(PriceTable.Row("croma", "MacBook Pro", "₹2,59,900", "https://www.croma.com/p/1"))
        assertEquals(3, t.all.size)
        assertEquals("₹2,59,900", t.all[1].price)
        val words = PriceTable.cardWords("the message", true, "Prices (table)")
        assertTrue(words.startsWith("the message") && words.contains("picture of the table") && words.contains("Prices (table)"))
        assertEquals("the message", PriceTable.cardWords("the message", false, "x"))
        val j = t.toJson("T")
        assertEquals("T", j.getString("title"))
        assertEquals(3, j.getJSONArray("rows").length())
        assertEquals("Amazon", j.getJSONArray("rows").getJSONObject(0).getString("store"))
    }

    @Test
    fun ag1_pt14_shortLink_andStripTables() {
        assertEquals("amazon.in/dp/B0ABCDEFGH", PriceTable.shortLink("https://www.amazon.in/dp/B0ABCDEFGH"))
        assertEquals("croma.com/apple-macbook-pro-m…", PriceTable.shortLink("https://www.croma.com/apple-macbook-pro-m5-14-inch/p/312345"))
        assertEquals("Here it is.\n\nThanks", PriceTable.stripTables("Here it is.\n\n| a | b |\n|---|---|\n| 1 | 2 |\n\nThanks"))
    }

    @Test
    fun ag1_pt14_notFound_words() {
        assertTrue(PriceTable.saysNotFound("not found"))
        assertTrue(PriceTable.saysNotFound("Page didn't load"))
        assertFalse(PriceTable.saysNotFound("found"))
        assertFalse(PriceTable.saysNotFound(""))
        assertEquals("page didn't load", PriceTable.note("page didn't load"))
        assertEquals("not found", PriceTable.note(""))
        assertEquals("not available", PriceTable.note("out of stock"))
    }

    // ------------------------------------------------------------------ prices only from the page

    @Test
    fun ag1_pt14_price_onlyAsThePageShowsIt() {
        val page = "Apple 2025 MacBook Pro M5 48GB 1TB\n₹2,49,900.00 M.R.P: ₹2,69,900 (8% off)\nEMI from ₹12,117"
        assertEquals("₹2,49,900", PriceText.onPage("₹249900", page))
        assertEquals("₹2,49,900", PriceText.onPage("2,49,900", page))
        assertEquals("₹2,69,900", PriceText.onPage("Rs. 2,69,900", page))
        assertNull(PriceText.onPage("₹2,99,900", page)) // not on the page: never added
        assertNull(PriceText.onPage("", page))
        assertEquals("₹1,99,900", PriceText.onPage("199900", "Price Rs. 1,99,900 incl. taxes"))
        assertEquals("₹2,49,900", PriceText.onPage("249900", "Now ₹249900 only")) // no grouping on the page: Indian grouping
        assertEquals("1,23,45,678", PriceText.indian("12345678"))
        assertEquals("999", PriceText.indian("999"))
        assertEquals("249900", PriceText.digits("₹ 2,49,900.00"))
    }

    // ------------------------------------------------------------------ links from the page

    @Test
    fun ag1_pt14_linkAnswer_parsesThePagesHref() {
        assertEquals("LINK: https://www.amazon.in/dp/B0ABCDEFGH",
            WebScripts.linkAnswer(4, """{"href":"https://www.amazon.in/dp/B0ABCDEFGH","text":"Apple MacBook"}"""))
        assertTrue(WebScripts.linkAnswer(4, "NOREF").startsWith("There's no item [4]"))
        assertTrue(WebScripts.linkAnswer(4, "NOLINK").startsWith("No link"))
        assertTrue(WebScripts.linkAnswer(4, null).startsWith("No link"))
        assertTrue(WebScripts.linkAnswer(4, """{"href":"javascript:void(0)"}""").startsWith("No link"))
        assertEquals("https://x.in/p", WebScripts.linkFrom("LINK: https://x.in/p"))
        assertNull(WebScripts.linkFrom("No link: item [4] has no web address on the page."))
        assertTrue(WebScripts.link(7).contains("data-maya-ref=\"7\""))
    }

    @Test
    fun ag1_pt14_linkTidy_keepsThePage_dropsTrackers() {
        assertEquals("https://www.amazon.in/dp/B0ABCDEFGH",
            LinkTidy.clean("https://www.amazon.in/Apple-MacBook-Pro/dp/B0ABCDEFGH/ref=sr_1_1?crid=2X&keywords=macbook&qid=17"))
        assertEquals("https://www.flipkart.com/apple-macbook/p/itm123?pid=COMABC",
            LinkTidy.clean("https://www.flipkart.com/apple-macbook/p/itm123?pid=COMABC&lid=LST&marketplace=FLIPKART&q=mac"))
        assertEquals("https://www.croma.com/p/312345?colour=black",
            LinkTidy.clean("https://www.croma.com/p/312345?colour=black&utm_source=x#reviews"))
        assertEquals("", LinkTidy.clean("javascript:void(0)"))
        assertEquals("", LinkTidy.clean(null))
    }

    @Test
    fun ag1_pt14_storeSearchAddresses() {
        assertEquals("https://www.croma.com/searchB?q=macbook+pro%3Arelevance&text=macbook+pro",
            SiteSearch.url("https://www.croma.com/", "macbook pro"))
        assertEquals("https://www.reliancedigital.in/search?q=macbook+pro", SiteSearch.url("https://www.reliancedigital.in/", "macbook pro"))
        assertEquals("https://www.apple.com/in/shop/buy-mac/macbook-pro", SiteSearch.storeUrl("Apple Store India", "MacBook Pro M5 48GB"))
        assertEquals("https://www.amazon.in/s?k=macbook+pro", SiteSearch.storeUrl("Amazon", "macbook pro"))
        assertTrue(SiteSearch.HINT.contains("croma.com/searchB?q=") && SiteSearch.HINT.contains("reliancedigital.in/search?q="))
    }

    // ------------------------------------------------------------------ the prompt and the parser

    @Test
    fun ag1_pt14_parse_addRow_andShareTable() {
        val a = LitePrompt.parse("""{"action":"add_row","store":"Amazon","product":"MacBook Pro","price":"₹2,49,900","id":12}""")!!
        assertEquals("add_row", a.kind)
        assertEquals("Amazon", a.args.getString("store"))
        assertEquals(12, a.args.getInt("id"))
        val n = LitePrompt.parse("""{"action":"record_price","store":"Croma","not_found":true}""")!!
        assertEquals("add_row", n.kind)
        assertEquals("not found", n.args.getString("status"))
        // a web address the model writes is never the row's link (only an item number)
        val l = LitePrompt.parse("""{"action":"add_row","store":"Flipkart","price":"1","link":"https://made.up/x"}""")!!
        assertFalse(l.args.has("id"))
        assertNull(LitePrompt.parse("""{"action":"add_row","price":"1"}"""))
        val s = LitePrompt.parse("""{"action":"send_table","to":"big friend","title":"Prices"}""")!!
        assertEquals("share_table", s.kind)
        assertEquals("big friend", s.args.getString("contact"))
        assertEquals("Prices", s.args.getString("title"))
        assertNull(LitePrompt.parse("""{"action":"share_table"}"""))
    }

    @Test
    fun ag1_pt14_prompt_offersTheTable_notSendScreenshot() {
        val sys = LitePrompt.systemCloud(TASK)
        assertTrue(sys.contains("\"add_row\"") && sys.contains("\"share_table\""))
        assertTrue(sys.contains("croma.com/searchB?q="))
        assertFalse(sys, sys.contains("\"send_screenshot\""))
        assertTrue(LitePrompt.cloudGroups(TASK).containsAll(listOf("table", "table_share", "browser", "messaging")))
        assertFalse(LitePrompt.systemCloud("Open the calculator").contains("add_row"))
        assertTrue(QuickBudget.wrapNote(3, 999_999, share = true)!!.contains("share_table"))
        assertFalse(QuickBudget.wrapNote(3, 999_999)!!.contains("share_table"))
    }

    @Test
    fun ag1_pt14_layout_wrapsToTheCell_andCutsWithEllipsis() {
        val m: (String) -> Float = { it.length.toFloat() }
        assertEquals(listOf("Apple MacBook", "Pro M5 48GB", "1TB"), TableLayout.wrap("Apple MacBook Pro M5 48GB 1TB", 13f, 3, m))
        assertEquals(listOf("Apple MacBook", "Pro M5 48GB…"), TableLayout.wrap("Apple MacBook Pro M5 48GB 1TB", 13f, 2, m))
        assertEquals(listOf("amazon.in/dp/", "B0ABCDEFGH"), TableLayout.wrap("amazon.in/dp/B0ABCDEFGH", 13f, 2, m))
        assertEquals(listOf(""), TableLayout.wrap("  ", 10f, 2, m))
    }

    @Test
    fun ag1_pt14_longMessage_boxCheckedByItsStart() {
        val long = "*Prices*\n1. Amazon – \"Apple\" MacBook Pro – ₹2,49,900 – https://www.amazon.in/dp/B0ABCDEFGH\n" + "x".repeat(300)
        val shown = long.replace('\n', ' ').replace('"', '\'').take(157) + "..."
        val s = LiteScreen.parse("## App window [com.whatsapp] \"WhatsApp\" (active)\n[1] EditText \"$shown\" @300,1400 {click edit focused}")
        assertTrue(s.boxHolds(long))
        assertEquals(120, LiteScreen.probe(long).length)
    }

    // ------------------------------------------------------------------ the whole task, end to end

    private class Phone {
        var screen = HOME
        var page = ""
        val calls = mutableListOf<Pair<String, JSONObject>>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            return when (n) {
                "read_screen" -> screen
                "web_open" -> {
                    page = pageFor(a.getString("url"))
                    page
                }
                "web_read" -> page
                "web_link" -> "LINK: https://www.amazon.in/Apple-MacBook-Pro/dp/B0ABCDEFGH/ref=sr_1_1?crid=X&keywords=mac"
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

        fun names() = calls.map { it.first }.filter { it != "read_screen" && it != "wait" && it != "web_read" }

        private fun pageFor(url: String): String = when {
            url.contains("amazon") -> page("Amazon.in : MacBook Pro M5", url, "[1] searchbox \"Search Amazon.in\"\n" +
                "[2] link \"Apple 2025 MacBook Pro M5 48GB 1TB\"\n₹2,49,900.00 M.R.P: ₹2,69,900 (7% off)\n[3] button \"Add to cart\"")
            url.contains("apple.com") -> page("Buy MacBook Pro - Apple (IN)", url, "[1] link \"MacBook Pro 14-inch M5 Pro\"\n" +
                "48GB unified memory 1TB SSD storage\nFrom ₹3,49,900.00")
            else -> page("Croma", url, "No results found for macbook pro m5 48gb")
        }

        private fun page(title: String, url: String, body: String) =
            "Page: $title\nURL: $url\n\n${WebScripts.PAGE_TEXT_LINE}\n$body"
    }

    private class Fake(val approval: Direct = Direct(Direct.Status.DONE)) : LitePhone {
        val cards = mutableListOf<Pair<CommsKind, String?>>()
        val pre = mutableListOf<String>()
        override fun contacts(name: String) = listOf("big friend" to "98765 43210").filter { it.first.contains(name, true) }
        override fun international(number: String): String? = "+91" + number.filter { it.isDigit() }.takeLast(10)
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?): Direct {
            cards += kind to text
            return approval
        }
        override fun preApprove(session: String, summary: String) {
            pre += summary
        }
    }

    private fun run(p: Phone, lp: LitePhone, answers: List<String>): Pair<LiteAgent, String> {
        val q = ArrayDeque(answers)
        val events = mutableListOf<JSONObject>()
        val agent = LiteAgent("s", { q.removeFirstOrNull() ?: """{"action":"done","answer":"Here is the table."}""" }, p::tool,
            { events += it }, { false }, maxSteps = 40, phone = lp, cloud = true)
        agent.run(TASK, "")
        return agent to events.last { it.getString("type") == "result" }.getString("result")
    }

    private val steps = listOf(
        """{"action":"open_url","url":"https://www.amazon.in/s?k=MacBook+Pro+M5+48GB+1TB"}""",
        // a price the page doesn't show: refused
        """{"action":"add_row","store":"Amazon","product":"Apple 2025 MacBook Pro M5 48GB 1TB","price":"₹2,99,900","id":2}""",
        """{"action":"add_row","store":"Amazon","product":"Apple 2025 MacBook Pro M5 48GB 1TB","price":"₹249900","id":2}""",
        """{"action":"open_url","url":"https://www.croma.com/searchB?q=macbook"}""",
        """{"action":"add_row","store":"Croma","status":"not found"}""",
        """{"action":"add_row","store":"Flipkart","status":"not found"}""",
        """{"action":"add_row","store":"Reliance Digital","status":"page didn't load"}""",
        """{"action":"open_url","url":"https://www.apple.com/in/shop/buy-mac/macbook-pro"}""",
        """{"action":"add_row","store":"Apple Store India","product":"MacBook Pro 14-inch M5 Pro","price":"₹3,49,900"}""",
        """{"action":"share_table","contact":"big friend"}""",
        // the model asks for the screenshot as well: it went with the table already, nothing goes twice
        """{"action":"send_screenshot","contact":"big friend","text":"the table"}""",
    )

    @Test
    fun ag1_ap1_pt14_endToEnd_pricesFromPages_linksFromPages_oneCard_messageThenPicture() {
        val p = Phone()
        val lp = Fake()
        val (agent, result) = run(p, lp, steps)
        val rows = agent.priceTable.all
        assertEquals(5, rows.size)
        assertEquals("₹2,49,900", rows[0].price)
        assertEquals("https://www.amazon.in/dp/B0ABCDEFGH", rows[0].link)
        assertEquals("₹3,49,900", rows[4].price)
        assertEquals("https://www.apple.com/in/shop/buy-mac/macbook-pro", rows[4].link) // (no item given: the page's own)
        // the store pages opened in Maya's browser without an install question; one link read, for Amazon
        assertEquals(1, p.calls.count { it.first == "web_link" })
        assertEquals(2, p.calls.first { it.first == "web_link" }.second.getInt("ref"))
        // one card for both sends, naming the message (with full links) and the picture
        assertEquals(1, lp.cards.size)
        val words = lp.cards.single().second!!
        // (phone test 17: the listing's spec and how it matches the variant asked for)
        assertTrue(words, words.contains("1. Amazon: Apple 2025 MacBook Pro M5 48GB 1TB (M5 / 48GB RAM / 1TB SSD), exact match, Rs 2,49,900, https://www.amazon.in/dp/B0ABCDEFGH"))
        assertTrue(words, words.contains("2. Croma: not found"))
        // (Apple's general MacBook Pro page: its price is where the model starts)
        assertTrue(words, words.contains("5. Apple Store India: MacBook Pro 14-inch M5 Pro, closest: RAM not shown, SSD not shown, starting price Rs 3,49,900, https://www.apple.com/in/shop/buy-mac/macbook-pro"))
        assertTrue(rows[4].starting)
        assertTrue(words, words.contains("picture of the table"))
        assertEquals(1, lp.pre.size) // the same OK covers the picture's Send
        // the picture made, the message sent in WhatsApp's chat, then the picture shared to the same chat
        val order = p.names().filter { it in setOf("save_table_image", "open_url", "tap", "press", "share_image") }
        assertEquals(listOf("save_table_image", "open_url", "tap", "press", "share_image", "tap"), order)
        val share = p.calls.first { it.first == "share_image" }.second
        assertEquals("Maya_table_1.png", share.getString("name"))
        assertEquals("919876543210@s.whatsapp.net", share.getString("jid"))
        assertTrue(p.calls.first { it.first == "open_url" }.second.getString("url").startsWith("whatsapp://send?phone=919876543210&text="))
        assertEquals(1, p.calls.count { it.first == "share_image" }) // never twice
        // the answer: what went, then Maya's checked table
        assertTrue(result, result.contains("Sent a WhatsApp message to big friend"))
        assertTrue(result, result.contains("Sent the picture of the table to big friend"))
        assertTrue(result, result.contains("| Amazon | Apple 2025 MacBook Pro M5 48GB 1TB | ₹2,49,900 | amazon.in/dp/B0ABCDEFGH |"))
        assertTrue(result, result.contains("| Flipkart | — | not found | — |"))
        assertFalse(result, result.contains("2,99,900"))
    }

    @Test
    fun ap1_pt14_userSaysNo_nothingOpensOrGoes() {
        val p = Phone()
        val (_, result) = run(p, Fake(Direct(Direct.Status.DENIED, "DENIED by the user.")), steps)
        assertFalse(p.names().contains("open_url"))
        assertFalse(p.names().contains("share_image"))
        assertTrue(result, result.startsWith("Stopped: you said no."))
        assertTrue(result, result.contains("| Amazon |")) // the table found is still shown in the chat
    }

    @Test
    fun ag1_pt14_doneWithAStoreMissing_isToldOnce() {
        val p = Phone()
        val (_, result) = run(p, Fake(), listOf(steps[0], steps[2],
            """{"action":"done","answer":"Amazon has it for ₹2,49,900."}""",
            """{"action":"done","answer":"Amazon has it for ₹2,49,900."}"""))
        // (told once that rows are missing, then the answer stands, with Maya's table)
        assertTrue(result, result.contains("| Amazon |"))
    }

    companion object {
        const val TASK = "Find the price of a MacBook Pro M5 with 48 GB RAM and 1 TB SSD on leading e-commerce stores " +
            "(Amazon, Flipkart, Croma, Reliance Digital, Apple Store India), make a neat table with store, product, price " +
            "and link, send it to big friend on WhatsApp with the links, and send a screenshot of the table too."

        private const val HOME = "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Clock\" @100,100"
        private fun chat(box: String) = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n" +
            "[1] EditText \"$box\" @300,1400 {click edit focused}\n[2] ImageButton desc=\"Send\" @650,1400 {click}"
        private const val CHAT_EMPTY = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n" +
            "[1] EditText \"Message\" (hint) @300,1400 {click edit}\n[2] ImageButton desc=\"Voice message\" @650,1400 {click}"
        private const val PREVIEW = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n" +
            "[1] EditText \"Add a caption…\" (hint) @300,1400 {click edit focused}\n[2] ImageButton desc=\"Send\" @650,1400 {click}"
    }
}
