package app.maya.lite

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
 * AG-1, r19 (owner-approved planning step): the planner reads the request first and answers with a plan (job,
 * entities, gaps, steps, done); Maya asks about the gaps on its question card before any browsing, with the real
 * models and sizes a store's page lists; the step model follows the plan with the exact search; before the final answer
 * the results are checked against the plan.
 */
class PlannerTest {
    // ------------------------------------------------------------------ the planner's JSON

    @Test
    fun ag1_r19_parse_fullPlanInAFence_jobEntitiesGapsStepsDone() {
        val p = Planner.parse("Here is the plan:\n```json\n$IPHONE_PLAN\n```")!!
        assertEquals(Planner.Job.SHOPPING, p.job)
        assertEquals("iPhone 17", p.product)
        assertEquals("big friend", p.contact)
        assertEquals(listOf("Amazon", "Flipkart", "Croma", "Reliance Digital", "Apple Store"), p.stores)
        assertEquals(2, p.gaps.size)
        assertEquals("variant", p.gaps[0].kind)
        assertEquals("Which iPhone 17?", p.gaps[0].question)
        assertEquals("storage", p.gaps[1].kind)
        assertEquals(4, p.steps.size)
        assertTrue(p.done, p.done.startsWith("every store searched"))
    }

    @Test
    fun ag1_r19_parse_jobWords_looseShapes_andNoPlanIsNull() {
        assertEquals(Planner.Job.SHOPPING, Planner.jobOf("shopping/price research"))
        assertEquals(Planner.Job.MESSAGING, Planner.jobOf("messaging"))
        assertEquals(Planner.Job.MESSAGING, Planner.jobOf("WhatsApp"))
        assertEquals(Planner.Job.CALL, Planner.jobOf("call"))
        assertEquals(Planner.Job.APP_TASK, Planner.jobOf("app task"))
        assertEquals(Planner.Job.SETTINGS, Planner.jobOf("settings"))
        assertEquals(Planner.Job.CODING, Planner.jobOf("coding"))
        assertEquals(Planner.Job.QUESTION, Planner.jobOf("question"))
        assertEquals(Planner.Job.OTHER, Planner.jobOf(""))
        // steps as a plain list, gaps with a loose kind, options as objects; a gap without a question is dropped
        val p = Planner.parse("""{"job":"call","contact":"Mom","plan":["Open the dialer","Call Mom"],
            "gaps":[{"kind":"which person","question":"Which Mom?","options":[{"name":"Mom (mobile)"},{"name":"Mom (home)"}]},
            {"kind":"other","question":""}]}""")!!
        assertEquals(Planner.Job.CALL, p.job)
        assertEquals("Mom", p.contact)
        assertEquals(listOf("Open the dialer", "Call Mom"), p.steps)
        assertEquals(1, p.gaps.size)
        assertEquals("contact", p.gaps[0].kind)
        assertEquals(listOf("Mom (mobile)", "Mom (home)"), p.gaps[0].options)
        assertNull(Planner.parse("I would open Amazon first."))
        assertNull(Planner.parse("{\"answer\":\"hi\"}"))
        assertNull(Planner.parse(""))
    }

    @Test
    fun ag1_r19_messages_taskAsTaskLine_soItIsMaskedLikeTheSteps() {
        val m = Planner.messages("Find the price of iPhone 17", "user: hi")
        assertEquals("system", m[0].first)
        assertTrue(m[0].second.contains("\"gaps\""))
        assertEquals("Find the price of iPhone 17", CloudModel.taskOf(m)) // ("Task: …", masked as the steps are)
        assertTrue(m[1].second.startsWith("Earlier in this chat:\nuser: hi"))
    }

    // ------------------------------------------------------------------ phone models on store pages

    @Test
    fun ag1_r19_phoneModel_readsTheModelAsPeopleWriteIt() {
        assertEquals("iPhone 17 Pro Max", VariantMatch.phoneModel("Apple iPhone 17 Pro Max (256 GB) - Cosmic Orange"))
        assertEquals("iPhone 17 Pro", VariantMatch.phoneModel("Apple iPhone 17 Pro 256 GB: 15.93 cm (6.3″) Display"))
        assertEquals("iPhone 17", VariantMatch.phoneModel("iPhone 17 (256 GB) – Lavender"))
        assertEquals("iPhone Air", VariantMatch.phoneModel("Apple iPhone Air 256 GB"))
        assertEquals("iPhone 16e", VariantMatch.phoneModel("Apple iPhone 16e 128 GB"))
        assertEquals("Galaxy S25 Ultra", VariantMatch.phoneModel("Samsung Galaxy S25 Ultra 5G (12GB RAM, 256GB)"))
        assertEquals("Pixel 10 Pro XL", VariantMatch.phoneModel("Google Pixel 10 Pro XL 256GB"))
        assertNull(VariantMatch.phoneModel("Apple 2025 MacBook Pro Laptop with M5 Pro chip"))
        // a phone's "(128 GB)" is its storage, and Pro is not Pro Max
        assertEquals(128, VariantMatch.parse("Apple iPhone 16 (128 GB) - Black").storageGb)
        val m = VariantMatch.compare(VariantMatch.parse("iPhone 17 Pro 256GB"), "Apple iPhone 17 Pro Max (256 GB) - Silver")
        assertFalse(m.exact)
        assertEquals("closest: iPhone 17 Pro Max (wanted iPhone 17 Pro)", m.label)
        assertTrue(VariantMatch.compare(VariantMatch.parse("iPhone 17 Pro 256GB"), "Apple iPhone 17 Pro (256 GB) - Deep Blue").exact)
        val ranked = StoreResearch.rank(IPHONE_CARDS.map { ProductCards.Card(it.first, it.second, "https://www.amazon.in/dp/X") }, "iPhone 17 Pro 256GB")
        assertEquals("Apple iPhone 17 Pro (256 GB) - Deep Blue", ranked[0].card.title)
        assertTrue(ranked[0].match.exact)
    }

    // ------------------------------------------------------------------ gaps → questions

    private fun cards() = IPHONE_CARDS.mapIndexed { i, (t, p) -> ProductCards.Card(t, p, "https://www.amazon.in/dp/B0IPH$i") }

    @Test
    fun ag1_r19_clarify_iphone17_realModelsFromThePage_thenStorageForThePick_twoQuestionsAtMost() {
        val plan = Planner.parse(IPHONE_PLAN)!!
        val c = Clarify(plan, IPHONE_TASK, cards())
        val q1 = c.next()!!
        assertEquals("Which iPhone 17?", q1.text)
        // the page's own models, cheapest first; no iPhone 16 (another generation), no case
        assertEquals(listOf("iPhone 17", "iPhone Air", "iPhone 17 Pro", "iPhone 17 Pro Max", Clarify.OTHER), q1.options)
        c.answer("iPhone 17 Pro")
        val q2 = c.next()!!
        assertEquals("Which storage for the iPhone 17 Pro?", q2.text)
        assertEquals(listOf("256 GB", "512 GB", "1 TB", Clarify.OTHER), q2.options)
        c.answer("256 GB")
        assertNull(c.next())
        assertEquals("iPhone 17 Pro 256GB", c.query("iPhone 17"))
        assertEquals(listOf("Which iPhone 17?" to "iPhone 17 Pro", "Which storage for the iPhone 17 Pro?" to "256 GB"), c.chosen)
    }

    @Test
    fun ag1_r19_clarify_exactRequest_asksNothing() {
        val plan = Planner.parse(EXACT_PLAN)!!
        val c = Clarify(plan, EXACT_TASK, cards())
        assertNull(c.next())
        assertTrue(c.chosen.isEmpty())
        // a size already named: only the model is asked
        val p2 = Planner.parse(IPHONE_PLAN)!!
        val c2 = Clarify(p2, "Find the price of iPhone 17 256GB on Amazon and Flipkart", cards())
        assertEquals("variant", c2.next()!!.kind)
        c2.answer("iPhone Air")
        assertNull(c2.next())
        assertEquals("iPhone Air 256GB", c2.query("iPhone 17 256GB"))
    }

    @Test
    fun ag1_r19_clarify_onlyOneModelOrSize_isTakenWithoutAsking_andNoPagePlannerOptions() {
        val one = listOf(ProductCards.Card("Apple iPhone 17 Pro Max (512 GB) - Silver", "₹1,69,900", "https://x/dp/1"))
        val c = Clarify(Planner.parse(IPHONE_PLAN)!!, IPHONE_TASK, one)
        // AG-1, phone test 23: the one model is taken; its storage is still asked, with the sizes it is sold in (a page
        // that lists one size never decides it: Maya searched 256 GB without asking)
        val q = c.next()!!
        assertEquals("Which storage for the iPhone 17 Pro Max?", q.text)
        assertEquals(listOf("256 GB", "512 GB", "1 TB", "2 TB", Clarify.OTHER), q.options)
        c.answer("512 GB")
        assertNull(c.next())
        assertEquals("iPhone 17 Pro Max 512GB", c.query("iPhone 17"))
        // the page couldn't be read: the planner's options
        val c2 = Clarify(Planner.parse(IPHONE_PLAN)!!, IPHONE_TASK, emptyList())
        assertEquals(listOf("iPhone 17", "iPhone 17 Pro", "iPhone 17 Pro Max", Clarify.OTHER), c2.next()!!.options)
        // another gap needs 2 to 4 options (the question card's buttons)
        val other = Planner.Plan(Planner.Job.MESSAGING, gaps = listOf(Planner.Gap("app", "SMS or WhatsApp?", listOf("SMS", "WhatsApp")),
            Planner.Gap("other", "Anything else?", emptyList())))
        val c3 = Clarify(other, "message big friend hi")
        assertEquals(listOf("SMS", "WhatsApp"), c3.next()!!.options)
        c3.answer("whatsapp")
        assertNull(c3.next())
        assertEquals(listOf("SMS or WhatsApp?" to "WhatsApp"), c3.chosen)
    }

    @Test
    fun ag1_r19_answerOf_buttonTypedOrNone() {
        assertEquals("iPhone 17 Pro", Clarify.answerOf("ANSWER: \u201ciPhone 17 Pro\u201d"))
        assertEquals("the blue one", Clarify.answerOf("ANSWER (typed by the user): \u201cthe blue one\u201d The user may have changed the screen"))
        assertNull(Clarify.answerOf("NO ANSWER: the user closed the question. Don't guess."))
        assertNull(Clarify.answerOf(null))
    }

    @Test
    fun ag1_r19_block_planAnswersExactSearchAndDone_short() {
        val b = Planner.block(Planner.parse(IPHONE_PLAN)!!, listOf("Which iPhone 17?" to "iPhone 17 Pro"), "iPhone 17 Pro 256GB")
        assertTrue(b, b.startsWith("Maya's plan (follow it): 1. "))
        assertTrue(b, b.contains("The user's answers: Which iPhone 17? → iPhone 17 Pro."))
        assertTrue(b, b.contains("Search each store for exactly: \"iPhone 17 Pro 256GB\""))
        assertTrue(b, b.contains("Done means: every store searched"))
        assertTrue(b.length <= 720)
        assertEquals("Planned with test/planner: price research (iPhone 17). 1. Ask which model and storage 2. Search each store " +
            "3. Add one row per store 4. Send the report to big friend", Planner.stepLine(Planner.parse(IPHONE_PLAN)!!, "test/planner"))
    }

    // ------------------------------------------------------------------ the check against the plan

    @Test
    fun ag1_r19_planCheck_storesNotTried_unlabelledRow_noPicture_unsent() {
        val plan = Planner.parse(IPHONE_PLAN)!!
        val rows = listOf(
            PriceTable.Row("Amazon", "Apple iPhone 17 Pro (256 GB)", "₹1,34,900", "https://www.amazon.in/dp/B1", exact = true),
            PriceTable.Row("Flipkart", "", "", "", PriceTable.NOT_FOUND),
            PriceTable.Row("Croma", "iPhone 17 Pro", "₹1,34,900", "https://www.croma.com/p/1"),
            PriceTable.Row("Reliance Digital", "", "", "", LiteAgent.NOT_CHECKED),
        )
        val f = PlanCheck.Facts(listOf("amazon", "flipkart", "croma", "reliance", "apple"), rows, setOf("amazon"),
            sendWanted = true, sent = false, contact = "big friend")
        val g = PlanCheck.gaps(plan, f)
        assertEquals(listOf("Croma's listing isn't confirmed as the exact model", "Reliance Digital wasn't checked",
            "Apple Store wasn't checked", "nothing was sent to big friend"), g)
        assertTrue(PlanCheck.line(g).startsWith("Checked against the plan, not done: Croma's listing"))
        // all done: nothing said
        val ok = PlanCheck.Facts(listOf("amazon", "flipkart"), rows.take(2), setOf("amazon"), sendWanted = true, sent = true)
        assertTrue(PlanCheck.gaps(plan, ok).isEmpty())
        assertEquals("", PlanCheck.line(emptyList()))
        assertEquals(listOf("no call was made"), PlanCheck.gaps(Planner.Plan(Planner.Job.CALL), PlanCheck.Facts(callWanted = true)))
    }

    // ------------------------------------------------------------------ the whole run

    private class Phone(val answers: ArrayDeque<String> = ArrayDeque()) {
        var url = ""
        val order = mutableListOf<String>()
        val asked = mutableListOf<JSONObject>()
        fun tool(n: String, a: JSONObject): String {
            order += n
            return when (n) {
                "read_screen" -> HOME
                "web_open" -> {
                    url = a.getString("url")
                    "Page: results\nURL: $url\n\nresults"
                }
                "web_read" -> "Page: results\nURL: $url\n\nresults"
                "web_products" -> products()
                // AG-1, phone test 20: the clarify lookup, read silently (an Amazon search page's words)
                "web_lookup" -> JSONObject().put("pages", JSONArray().put(JSONObject().put("url", "https://www.amazon.in/s?k=iPhone+17")
                    .put("text", IPHONE_CARDS.joinToString(" ") { "${it.first} ${it.second}" }))).toString()
                "web_shot" -> "Took a picture of the page in Maya's browser. Saved in the phone's Pictures/Maya. share name: Maya_page_" +
                    a.getString("store") + "_1.jpg"
                "ask" -> {
                    asked += JSONObject(a.toString())
                    answers.removeFirstOrNull() ?: "NO ANSWER: the user closed the question. Don't guess."
                }
                else -> "ok"
            }
        }

        private fun products(): String {
            val a = JSONArray()
            if (url.contains("amazon")) IPHONE_CARDS.forEachIndexed { i, (t, p) -> a.put(card("B0IPHONE0$i", t, p)) }
            return JSONObject().put("url", url).put("title", "results").put("cards", a).toString()
        }
    }

    private class Run(val agent: LiteAgent, val result: String, val steps: List<String>, val requests: List<List<Pair<String, String>>>,
                      val planned: List<List<Pair<String, String>>>)

    private fun run(task: String, p: Phone, plannerAnswer: () -> String, answer: (List<Pair<String, String>>) -> String): Run {
        val events = mutableListOf<JSONObject>()
        val requests = mutableListOf<List<Pair<String, String>>>()
        val planned = mutableListOf<List<Pair<String, String>>>()
        val agent = LiteAgent("s", { p.order += "model"; requests += it; answer(it) }, p::tool, { events += it }, { false },
            maxSteps = 30, cloud = true, planner = { p.order += "planner"; planned += it; plannerAnswer() }, plannerName = "test/planner")
        agent.run(task, "")
        val steps = events.filter { it.getString("type") == "maya_step" }.map { it.getString("text") }
        return Run(agent, events.last { it.getString("type") == "result" }.getString("result"), steps, requests, planned)
    }

    @Test
    fun ag1_r19_run_iphone17_planThenRealQuestions_beforeAnyStep_thenExactSearch_andHonestCheck() {
        val p = Phone(ArrayDeque(listOf("ANSWER: \u201ciPhone 17 Pro\u201d", "ANSWER: \u201c256 GB\u201d")))
        val r = run(IPHONE_TASK, p, { IPHONE_PLAN }) { """{"action":"done","answer":"Here it is."}""" }
        // the planner first, with the task; which model planned is in the run's steps
        assertEquals(1, r.planned.size)
        assertTrue(r.planned[0][1].second.endsWith("Task: $IPHONE_TASK"))
        assertTrue(r.steps.toString(), r.steps.any { it.startsWith("Planned with test/planner: price research (iPhone 17).") })
        // the real models: read silently (phone test 20: no browser opens before the questions), then two questions,
        // all before the step model's first request
        assertEquals(listOf("planner", "web_lookup", "ask", "ask"), p.order.takeWhile { it != "model" }.filter { it != "read_screen" && it != "wait" })
        assertEquals("Which iPhone 17?", p.asked[0].getString("question"))
        assertEquals("[\"iPhone 17\",\"iPhone Air\",\"iPhone 17 Pro\",\"iPhone 17 Pro Max\",\"Other (type it)\"]", p.asked[0].getJSONArray("options").toString())
        assertEquals("Which storage for the iPhone 17 Pro?", p.asked[1].getString("question"))
        assertEquals("[\"256 GB\",\"512 GB\",\"1 TB\",\"Other (type it)\"]", p.asked[1].getJSONArray("options").toString())
        // the exact search, in the plan the step model reads
        assertEquals("iPhone 17 Pro 256GB", r.agent.searchQuery)
        assertTrue(r.steps.contains("Searching the stores for: iPhone 17 Pro 256GB"))
        val first = r.requests[0][1].second
        assertTrue(first, first.contains("Maya's plan (follow it):"))
        assertTrue(first, first.contains("Search each store for exactly: \"iPhone 17 Pro 256GB\""))
        assertEquals(2, r.agent.planAnswers.size)
        // it ended without doing the work: the check says so plainly
        assertTrue(r.result, r.result.contains("Checked against the plan, not done: Amazon wasn't checked"))
        assertTrue(r.result, r.result.contains("nothing was sent to big friend"))
    }

    @Test
    fun ag1_r19_run_exactRequest_noQuestions_storeWithoutMatchSkippedFast_rowsChecked() {
        val p = Phone()
        val q = ArrayDeque(listOf(
            """{"action":"search_store","store":"Amazon"}""",
            """{"action":"add_row","store":"Amazon","pick":"P1"}""",
            """{"action":"search_store","store":"Flipkart"}""",
        ))
        val r = run(EXACT_TASK, p, { EXACT_PLAN }) { q.removeFirstOrNull() ?: """{"action":"done","answer":"Here is the table."}""" }
        assertTrue(p.asked.isEmpty())
        assertEquals("model", p.order.filter { it != "read_screen" && it != "wait" }[1]) // (planner, then straight to the steps)
        assertEquals("iPhone 17 Pro 256GB", r.agent.searchQuery)
        val rows = r.agent.priceTable.all
        assertEquals("Apple iPhone 17 Pro (256 GB) - Deep Blue", rows[0].product)
        assertEquals(true, rows[0].exact)
        assertEquals("https://www.amazon.in/dp/B0IPHONE02", rows[0].link)
        // Flipkart lists nothing like it: not found after two more reads, no scrolling; AG-1, phone test 20: the step log
        // says each store's result once, from the final rows
        assertEquals(PriceTable.NOT_FOUND, rows[1].note)
        assertFalse(r.steps.toString(), r.steps.any { it.contains("doesn't list") })
        assertEquals(1, r.steps.count { it.startsWith("Result per store:") })
        assertTrue(r.steps.toString(), r.steps.last { it.startsWith("Result per store:") }.contains("Flipkart: not found"))
        // (Amazon once, Flipkart three times, and once more for its exact variant's search: AG-1, phone test 21; and once
        // for its page's own product links: AG-1, phone test 23)
        assertEquals(6, p.order.count { it == "web_products" })
        assertFalse(r.result, r.result.contains("Checked against the plan"))
    }

    @Test
    fun ag1_r19_run_plannerFails_runGoesOnStepByStep() {
        val p = Phone()
        val events = mutableListOf<JSONObject>()
        var asked = 0
        val agent = LiteAgent("s", { asked++; """{"action":"done","answer":"Hello!"}""" }, p::tool, { events += it }, { false },
            cloud = true, planner = { throw IllegalStateException("The online service took too long.") }, plannerName = "x/y")
        agent.run("what time is it in Tokyo", "")
        assertEquals(1, asked)
        assertTrue(events.any { it.optString("text").startsWith("Couldn't make a plan first (The online service took too long.)") })
        assertNull(agent.currentPlan)
        assertNotNull(events.lastOrNull { it.getString("type") == "result" })
    }

    companion object {
        private const val HOME = "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Clock\" @100,100"

        const val IPHONE_TASK = "Find the price of iPhone 17 across leading stores and send the report to big friend"
        const val EXACT_TASK = "Find the price of iPhone 17 Pro 256GB on Amazon and Flipkart and make a table"

        const val IPHONE_PLAN = """{"job":"shopping","entities":{"product":"iPhone 17","contact":"big friend","app":"WhatsApp",
"stores":["Amazon","Flipkart","Croma","Reliance Digital","Apple Store"]},
"gaps":[{"kind":"variant","question":"Which iPhone 17?","options":["iPhone 17","iPhone 17 Pro","iPhone 17 Pro Max"]},
{"kind":"storage","question":"Which storage?","options":["256 GB","512 GB"]}],
"plan":{"steps":["Ask which model and storage","Search each store","Add one row per store","Send the report to big friend"],
"done":"every store searched, one row each with the exact or closest listing, price, link and picture; the report sent to big friend"}}"""

        const val EXACT_PLAN = """{"job":"shopping","entities":{"product":"iPhone 17 Pro 256GB","stores":["Amazon","Flipkart"]},"gaps":[],
"plan":{"steps":["Search Amazon","Search Flipkart","Make the table"],"done":"both stores searched, one row each"}}"""

        val IPHONE_CARDS = listOf(
            "Apple iPhone 17 Pro Max (256 GB) - Cosmic Orange" to "₹1,49,900",
            "Apple iPhone 17 (256 GB) - Lavender" to "₹82,900",
            "Apple iPhone 17 Pro (256 GB) - Deep Blue" to "₹1,34,900",
            "Apple iPhone Air (256 GB) - Sky Blue" to "₹1,19,900",
            "Apple iPhone 17 Pro (512 GB) - Silver" to "₹1,54,900",
            "Apple iPhone 17 Pro (1 TB) - Cosmic Orange" to "₹1,74,900",
            "Apple iPhone 16 (128 GB) - Black" to "₹69,900",
            "Silicone Case for iPhone 17 Pro with MagSafe" to "₹999",
        )

        fun card(asin: String, title: String, price: String) = """<div data-asin="$asin" class="s-result-item"><h2><span>$title</span></h2>
<a href="/Apple-iPhone/dp/$asin/ref=sr_1_1"><span class="a-price"><span class="a-offscreen">$price.00</span></span></a></div>"""
    }
}
