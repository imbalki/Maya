package app.maya.lite

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-1, AP-1, phone test 18 (the MacBook Pro report shared to "big friend" on WhatsApp). Try 1: WhatsApp opened with
 * the whole report in its box and Send showing, then Maya said "found no box to type in". Try 2: the store pages'
 * pictures didn't go, a live screenshot of the home screen went captioned with a store, the picker stayed open, and
 * the answer called Flipkart's 24 GB model the cheapest 48 GB / 1 TB option. share_table is now one fixed sequence.
 */
class PhoneTest18ShareTest {
    // ------------------------------------------------------------------ the share sequence builder

    private val pages = listOf(
        "Maya_page_amazon_1.jpg" to "Amazon – Rs 2,89,900",
        "Maya_page_flipkart_1.jpg" to "Flipkart – Rs 2,84,990",
        "Maya_page_apple_1.jpg" to "Apple Store India – from Rs 2,49,900",
    )

    @Test
    fun ag1_pt18_plan_textThenTablePictureThenStorePages_thenTidy() {
        val p = TableShare.plan("report", "919876543210@s.whatsapp.net", "Maya_table_1.png", "Prices (table)", pages, null)
        assertEquals(listOf("text", "table picture", "store picture", "store picture", "store picture", "tidy"), p.steps)
        assertEquals(listOf("Maya_table_1.png", "Maya_page_amazon_1.jpg", "Maya_page_flipkart_1.jpg", "Maya_page_apple_1.jpg"), p.pictures.map { it.name })
        // each store page with its own store's caption, never another's
        assertEquals(pages.map { it.second }, p.pictures.filter { !it.table }.map { it.caption })
        assertEquals("Prices (table)", p.pictures.first().caption)
        assertTrue(p.leftOut.isEmpty())
        val a = TableShare.textArgs("report", p.jid)
        assertEquals("com.whatsapp", a.getString("package"))
        assertEquals("919876543210@s.whatsapp.net", a.getString("jid"))
        assertEquals("report", a.getString("text"))
    }

    @Test
    fun ag1_pt18_plan_aPictureNoLongerKept_isLeftOutAndSaid_neverReplaced() {
        val kept = setOf("Maya_table_1.png", "Maya_page_amazon_1.jpg", "Maya_page_apple_1.jpg")
        val p = TableShare.plan("report", "j", "Maya_table_1.png", "t", pages, kept)
        assertEquals(listOf("Maya_table_1.png", "Maya_page_amazon_1.jpg", "Maya_page_apple_1.jpg"), p.pictures.map { it.name })
        assertEquals(listOf("Flipkart – Rs 2,84,990"), p.leftOut)
        assertEquals(" Left out, as Maya no longer had its picture: Flipkart – Rs 2,84,990.", TableShare.leftOutWords(p.leftOut))
        assertEquals("", TableShare.leftOutWords(emptyList()))
        // no table picture, and a repeated or invalid name, are never sent
        val q = TableShare.plan("r", "j", null, "t", pages + ("Maya_page_amazon_1.jpg" to "Amazon again") + ("../x.jpg" to "bad"), null)
        assertEquals(3, q.pictures.size)
        assertEquals(listOf("bad"), q.leftOut)
        val none = TableShare.plan("r", "j", "Maya_table_1.png", "t", emptyList(), emptySet())
        assertTrue(none.pictures.isEmpty())
        assertEquals(listOf("the picture of the table"), none.leftOut)
    }

    @Test
    fun ag1_pt18_keptPictures_answerRead() {
        val asked = listOf("a.jpg", "b.png", "c.jpg")
        assertEquals(setOf("a.jpg", "b.png"), TableShare.kept("Kept: a.jpg, b.png\nMissing: c.jpg", asked))
        assertEquals(emptySet<String>(), TableShare.kept("Kept: none\nMissing: a.jpg, b.png, c.jpg", asked))
        assertNull(TableShare.kept("ok", asked)) // (an older phone tool: nothing left out)
        assertEquals(setOf("a.jpg"), TableShare.kept("Kept: a.jpg, z.jpg", asked)) // (only names asked for)
        assertEquals(asked, TableShare.keptArgs(asked).getJSONArray("names").let { j -> (0 until j.length()).map { j.getString(it) } })
    }

    @Test
    fun ag1_pt18_noLiveScreenshot_inTheTablesShare() {
        assertFalse(TableShare.allowedInShare("save_screenshot"))
        assertFalse(TableShare.allowedInShare("screenshot"))
        assertTrue(TableShare.allowedInShare("share_image"))
        assertTrue(TableShare.allowedInShare("share_text"))
        assertTrue(TableShare.allowedInShare("kept_pictures"))
    }

    // ------------------------------------------------------------------ WhatsApp's chat: text in the box means Send

    @Test
    fun ag1_pt18_try1_textAlreadyInTheBox_nextIsSend_neverNoBox() {
        // prefilled by Android's share: Send, whatever its length
        assertEquals(TableShare.Next.SEND, TableShare.next(box = true, holds = true, prefilled = true, whole = true, typeable = true, sendVisible = true, textShown = true, waitsLeft = 4))
        // a short text the link put there: Send
        assertEquals(TableShare.Next.SEND, TableShare.next(true, true, false, false, true, true, true, 4))
        // a long text the link put there, a box Maya can't type in (a card over it): Send, not "no box"
        assertEquals(TableShare.Next.SEND, TableShare.next(true, true, false, true, false, true, true, 0))
        // a long text the link put there: typed whole again where it can be
        assertEquals(TableShare.Next.TYPE, TableShare.next(true, true, false, true, true, true, true, 4))
        // no box read, but Send and the text on the screen: Send
        assertEquals(TableShare.Next.SEND, TableShare.next(false, false, true, true, false, true, true, 0))
        // nothing yet: read again, then "no box"
        assertEquals(TableShare.Next.WAIT, TableShare.next(false, false, true, true, false, false, false, 2))
        assertEquals(TableShare.Next.NO_BOX, TableShare.next(false, false, true, true, false, false, false, 0))
        assertEquals(TableShare.Next.TYPE, TableShare.next(true, false, false, false, true, false, false, 4))
    }

    @Test
    fun ag1_pt18_composeBoxAndSend_byWhatsAppsIds_evenUnderACard() {
        val text = "MacBook Pro M5 Pro 48GB 1TB: prices\n1. Amazon: Rs 2,89,900 https://www.amazon.in/dp/B0FAKE1234\n" + "x".repeat(200)
        val s = LiteScreen.parse("## App window [com.whatsapp] \"WhatsApp\" (active)\n" +
            "[0] EditText \"Search…\" (hint) @300,150 {click edit}\n" +
            "[1] TextView \"big friend\" @200,100\n" +
            "[2] EditText \"${inBox(text)}\" vid=\"entry\" @300,1400 {click edit focused} (covered by Maya)\n" +
            "[3] ImageButton vid=\"send\" @650,1400 {click}")
        assertEquals("entry", s.byId(2)!!.vid)
        assertEquals(2, TableShare.composeBox(s)!!.id)
        assertEquals(3, TableShare.sendButton(s)!!.id) // (no words: found by its id)
        assertTrue(TableShare.holds(s, text))
        assertTrue(s.byId(2)!!.covered)
        // no ids (an older read): the lowest box, never the search box; Send by its description
        val old = LiteScreen.parse("## App window [com.whatsapp] \"WhatsApp\" (active)\n" +
            "[0] EditText \"Search…\" (hint) @300,150 {click edit}\n[1] EditText \"${inBox(text)}\" @300,1400 {click edit}\n" +
            "[2] ImageButton desc=\"Send\" @650,1400 {click}")
        assertEquals(1, TableShare.composeBox(old)!!.id)
        assertEquals(2, TableShare.sendButton(old)!!.id)
        // outside WhatsApp: none
        assertNull(TableShare.composeBox(LiteScreen.parse(HOME)))
    }

    @Test
    fun ag1_pt18_try2_aSendScreenLeftOpen_isSeen() {
        assertTrue(TableShare.leftOpen(LiteScreen.parse(PREVIEW)))
        assertTrue(TableShare.leftOpen(LiteScreen.parse("## App window [com.whatsapp] \"Send to…\" (active)\n[0] TextView \"big friend\" @300,400 {click}")))
        assertTrue(TableShare.leftOpen(LiteScreen.parse("## App window [android] \"Share\" (active)\n[0] TextView \"WhatsApp\" @300,400 {click}")))
        assertTrue(TableShare.leftOpen(LiteScreen.parse("## App window [com.android.documentsui] \"Recent\" (active)\n[0] TextView \"Maya_page_amazon_1.jpg\" @300,400 {click}")))
        assertFalse(TableShare.leftOpen(LiteScreen.parse(CHAT_EMPTY)))
        assertFalse(TableShare.leftOpen(LiteScreen.parse(HOME)))
        assertTrue(TableShare.bubbleShown(LiteScreen.parse(sent("Hello from Maya, the prices")), "Hello from Maya, the prices"))
        assertFalse(TableShare.bubbleShown(LiteScreen.parse(CHAT_EMPTY), "Hello from Maya, the prices"))
    }

    // ------------------------------------------------------------------ the answer agrees with the table

    private fun table() = PriceTable().apply {
        put(PriceTable.Row("Amazon", "", "", "", PriceTable.NOT_FOUND))
        put(PriceTable.Row("Flipkart", "Apple MacBook Pro M5 Pro 24GB 1TB", "₹2,84,990", "https://www.flipkart.com/p/x", closest = "24GB RAM (wanted 48GB)"))
        put(PriceTable.Row("Apple Store India", "MacBook Pro 14-inch", "₹2,49,900", "https://www.apple.com/in/x", closest = "24GB RAM (wanted 48GB)", starting = true))
    }

    @Test
    fun ag1_pt18_answer_closestRowCalledTheCheapest_isTakenOut_andTheFirstLineIsFromTheRows() {
        val t = table()
        assertEquals(TableAnswer.Label.NOT_FOUND, TableAnswer.label(t.all[0]))
        assertEquals(TableAnswer.Label.CLOSEST, TableAnswer.label(t.all[1]))
        assertEquals(TableAnswer.Label.STARTING, TableAnswer.label(t.all[2]))
        val said = "I sent the report to big friend. Flipkart's 24 GB model at Rs 2,84,990 is the cheapest 48 GB/1 TB option. " +
            "Amazon didn't list it."
        assertEquals(listOf("Flipkart's 24 GB model at Rs 2,84,990 is the cheapest 48 GB/1 TB option."), TableAnswer.contradictions(said, t))
        val clean = TableAnswer.clean(said, t)
        assertFalse(clean, clean.contains("cheapest"))
        assertTrue(clean, clean.contains("Amazon didn't list it.") && clean.endsWith(TableAnswer.CORRECTED))
        val v = TableAnswer.verdict(t, "M5 Pro / 48GB RAM / 1TB SSD")
        assertEquals("No store showed the exact M5 Pro / 48GB RAM / 1TB SSD. Closest: Apple Store India Rs 2,49,900 (starting price); " +
            "Flipkart Rs 2,84,990 (24GB RAM, wanted 48GB).", v)
        assertTrue(TableAnswer.fix(said, t, "M5 Pro / 48GB RAM / 1TB SSD").startsWith(v))
        // the closest named as the closest stands; words that agree aren't touched
        val ok = "Flipkart has the closest match (24 GB) at Rs 2,84,990. Apple's price is a starting price."
        assertTrue(TableAnswer.contradictions(ok, t).isEmpty())
        assertEquals(ok, TableAnswer.clean(ok, t))
    }

    @Test
    fun ag1_pt18_answer_exactRows_cheapestExactFirst() {
        val t = PriceTable().apply {
            put(PriceTable.Row("Amazon", "MacBook Pro M5 Pro 48GB 1TB", "₹2,89,900", "https://a", exact = true))
            put(PriceTable.Row("Croma", "MacBook Pro M5 Pro 48GB 1TB", "₹2,79,900", "https://c", exact = true))
            put(PriceTable.Row("Flipkart", "MacBook Pro M5 Pro 24GB 1TB", "₹2,59,990", "https://f", closest = "24GB RAM (wanted 48GB)"))
        }
        assertEquals("Cheapest exact match (48GB RAM / 1TB SSD): Croma at Rs 2,79,900. Also exact: Amazon Rs 2,89,900.",
            TableAnswer.verdict(t, "48GB RAM / 1TB SSD"))
        // Flipkart called the lowest price for the spec: taken out; Croma called the cheapest exact: stands
        val said = "Flipkart has the lowest price at Rs 2,59,990. Croma is the cheapest exact match."
        assertEquals(listOf("Flipkart has the lowest price at Rs 2,59,990."), TableAnswer.contradictions(said, t))
        assertEquals("", TableAnswer.verdict(PriceTable(), ""))
    }

    // ------------------------------------------------------------------ the whole share, end to end

    private class Phone {
        var screen = HOME
        var url = ""
        val calls = mutableListOf<Pair<String, JSONObject>>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            return when (n) {
                "read_screen" -> screen
                "web_open" -> {
                    url = a.getString("url")
                    "Page: p\nURL: $url\n\nresults"
                }
                "web_read" -> "Page: p\nURL: $url\n\nresults"
                "web_products" -> products()
                "web_page_info" -> JSONObject().put("url", url).put("html", when {
                    url.contains("amazon.in/dp/") -> PhoneTest17ReportTest.AMAZON_PAGE
                    url.contains("apple.com") -> PhoneTest17ReportTest.APPLE_PAGE
                    else -> "<h1>Apple MacBook Pro M5 Pro 48GB 1TB</h1>"
                }).toString()
                "web_shot" -> "Took a picture of the page in Maya's browser. Saved in the phone's Pictures/Maya. share name: Maya_page_" +
                    a.getString("store").replace(" ", "") + "_1.jpg"
                "save_table_image" -> "Made a picture of the table. Saved in the phone's Pictures/Maya. share name: Maya_table_1.png"
                // Flipkart's page picture is gone (the kept copy and the gallery's)
                "kept_pictures" -> {
                    val names = a.getJSONArray("names").let { j -> (0 until j.length()).map { j.getString(it) } }
                    "Kept: " + names.filter { !it.contains("flipkart") }.joinToString(", ") + "\nMissing: " + names.filter { it.contains("flipkart") }.joinToString(", ")
                }
                // Android's share opens the contact's chat with the whole text in its box
                "share_text" -> {
                    screen = chatWith(inBox(a.getString("text")))
                    "Opened WhatsApp with the text in the chat's box. Nothing is sent yet: tap Send."
                }
                "tap" -> {
                    screen = if (screen.contains("vid=\"send\"")) sent(BUBBLE) else CHAT_EMPTY
                    "Tapped."
                }
                "press" -> {
                    screen = HOME
                    "Pressed."
                }
                "share_image" -> {
                    screen = PREVIEW
                    "Opened WhatsApp with the screenshot."
                }
                "back_to_maya" -> "Back in Maya."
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
        override fun contacts(name: String) = listOf("big friend" to "98765 43210").filter { it.first.contains(name, true) }
        override fun international(number: String): String? = "+91" + number.filter { it.isDigit() }.takeLast(10)
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?): Direct {
            cards += text
            return Direct(Direct.Status.DONE)
        }
    }

    @Test
    fun ag1_ap1_pt18_endToEnd_textBySharePrefilledThenSend_picturesAsKeptFiles_noLiveShot_tidy_backToMaya_runEnds() {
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
            // what the model did in try 2: a live screenshot captioned with a store (never reached: the run ended)
            """{"action":"send_screenshot","contact":"big friend","text":"Apple Store India – MacBook Pro page"}""",
        ))
        val events = mutableListOf<JSONObject>()
        LiteAgent("s", { q.removeFirstOrNull() ?: """{"action":"done","answer":"Here is the table."}""" },
            p::tool, { events += it }, { false }, maxSteps = 40, phone = lp, cloud = true).run(PhoneTest15ResearchTest.TASK, "")
        val result = events.last { it.getString("type") == "result" }.getString("result")

        val names = p.calls.map { it.first }
        val from = names.indexOf("save_table_image")
        val share = names.drop(from).filter { it != "read_screen" && it != "wait" && it != "save_research_log" } // (phone test 20: the run's research log)
        // (type_text: each picture's caption on WhatsApp's preview)
        // (phone test 19b: the store pages one by one, each with its own caption)
        assertEquals(listOf("save_table_image", "kept_pictures", "share_text", "tap", "press", "share_image", "type_text", "tap",
            "press", "share_image", "type_text", "tap", "press", "share_image", "type_text", "tap", "back_to_maya"), share)
        // never a live screenshot, never typed over the text Android's share put in the box, never WhatsApp's link
        assertFalse(names.contains("save_screenshot"))
        assertFalse(p.calls.any { it.first == "type_text" && it.second.getString("text").contains("amazon.in/dp/") })
        assertFalse(names.contains("open_url"))
        // the text: the whole report, to the contact's chat by its id
        val text = p.calls.first { it.first == "share_text" }.second
        assertEquals("919876543210@s.whatsapp.net", text.getString("jid"))
        assertEquals("com.whatsapp", text.getString("package"))
        assertTrue(text.getString("text"), text.getString("text").contains("https://www.amazon.in/dp/B0FAKE1234"))
        // Send by WhatsApp's own id
        assertEquals(3, p.calls.first { it.first == "tap" }.second.getInt("element"))
        // the pictures: the table's, then the kept store pages one by one, each caption its own store's (Flipkart's left out)
        val shares = p.calls.filter { it.first == "share_image" }.map { it.second }
        assertEquals("Maya_table_1.png", shares[0].getString("name"))
        assertEquals(listOf("Maya_page_amazon_1.jpg", "Maya_page_apple_1.jpg"), shares.drop(1).map { it.getString("name") })
        assertFalse(shares.drop(1).any { it.has("names") })
        assertTrue(shares[1].getString("text"), shares[1].getString("text").startsWith("Amazon – Rs"))
        assertTrue(shares[2].getString("text"), shares[2].getString("text").startsWith("Apple Store India"))
        assertFalse(shares.drop(1).any { it.getString("text").contains("Flipkart") })
        // the one card named only what went
        val words = lp.cards.single()!!
        assertTrue(words, words.contains("Then 2 pictures of the store pages: Amazon – Rs 2,89,900; Apple Store India"))
        // the answer: what went, what was left out, Maya's own line from the rows, the table
        assertTrue(result, result.contains("Left out, as Maya no longer had its picture: Flipkart"))
        assertTrue(result, result.contains("Cheapest exact match"))
        assertTrue(result, result.contains("| Amazon |"))
        assertFalse(result, result.contains("Here is the table."))
    }

    @Test
    fun ag1_pt18_sendScreenshot_afterTheTablesShare_isRefused_noScreenshotTaken() {
        val p = Phone()
        val lp = Fake()
        // the share's text fails (WhatsApp never shows the chat), so the run goes on; the model then asks for a screenshot
        val q = ArrayDeque(listOf(
            """{"action":"add_row","store":"Amazon","status":"not found"}""",
            """{"action":"add_row","store":"Flipkart","status":"not found"}""",
            """{"action":"add_row","store":"Croma","status":"not found"}""",
            """{"action":"add_row","store":"Reliance Digital","status":"not found"}""",
            """{"action":"add_row","store":"Apple Store India","status":"not found"}""",
            """{"action":"share_table","contact":"big friend"}""",
            """{"action":"send_screenshot","contact":"big friend","text":"Apple Store India – MacBook Pro page"}""",
        ))
        val requests = mutableListOf<List<Pair<String, String>>>()
        val broken = object {
            fun tool(n: String, a: JSONObject): String = when (n) {
                "share_text", "open_url" -> { p.calls += n to a; "ERROR: WhatsApp isn't installed." }
                else -> p.tool(n, a)
            }
        }
        LiteAgent("s", { requests += it; q.removeFirstOrNull() ?: """{"action":"done","answer":"I couldn't send it."}""" },
            broken::tool, { }, { false }, maxSteps = 20, phone = lp, cloud = true).run(PhoneTest15ResearchTest.TASK, "")
        assertFalse(p.calls.map { it.first }.contains("save_screenshot"))
        val told = requests.joinToString("\n") { m -> m.joinToString("\n") { it.second } }
        assertTrue(told, told.contains(TableShare.NO_LIVE_SHOT))
    }

    companion object {
        private const val BUBBLE = "MacBook Pro"

        private fun inBox(text: String) = text.replace('\n', ' ').replace('"', '\'').take(157) + "..."

        private const val HOME = "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Clock\" @100,100"
        private fun chatWith(box: String) = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n" +
            "[1] EditText \"Search…\" (hint) @300,150 {click edit}\n" +
            "[2] EditText \"$box\" vid=\"entry\" @300,1400 {click edit focused}\n[3] ImageButton vid=\"send\" @650,1400 {click}"
        private fun sent(bubble: String) = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n" +
            "[1] TextView \"$bubble\" @400,1200\n[2] EditText \"Message\" (hint) vid=\"entry\" @300,1400 {click edit}\n" +
            "[3] ImageButton desc=\"Voice message\" @650,1400 {click}"
        private const val CHAT_EMPTY = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n" +
            "[1] EditText \"Message\" (hint) @300,1400 {click edit}\n[2] ImageButton desc=\"Voice message\" @650,1400 {click}"
        private const val PREVIEW = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n" +
            "[1] EditText \"Add a caption…\" (hint) @300,1400 {click edit focused}\n[2] ImageButton desc=\"Send\" @650,1400 {click}"
    }
}
