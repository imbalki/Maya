package app.maya.lite

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-1, phone test 11: a price comparison over three stores went round Amazon in a loop and stopped at 40 steps with
 * no table. The step budget, the loop check, the model's running notes and the answer at the end of the budget.
 */
class LiteAgentBudgetTest {
    private class Phone(var screen: String) {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return screen
            return on[n]?.invoke(a) ?: "ok"
        }
        fun count(n: String) = calls.count { it.first == n }
    }

    private class Run(val events: MutableList<JSONObject> = mutableListOf()) {
        val requests = mutableListOf<List<Pair<String, String>>>()
        val result: String get() = events.last { it.getString("type") == "result" }.getString("result")
        val error: String? get() = events.lastOrNull { it.getString("type") == "maya_error" }?.getString("text")
    }

    private val task = "Find a 16 GB DDR4 laptop RAM on Amazon, Flipkart and Google Shopping, and give me a price comparison table"

    private fun amazon(n: Int) = """
## App window [in.amazon.mShop.android.shopping] "Amazon" (active)
[0] TextView "Crucial 16GB DDR4 3200MHz Laptop RAM" @300,400 {click}
[1] TextView "₹2,999" @300,450
[2] TextView "result $n" @300,500
""".trimIndent()

    private fun agent(p: Phone, maxSteps: Int, answer: (List<Pair<String, String>>) -> String,
                      timeCapMs: Long = 0L, now: () -> Long = { 0L }): Run {
        val r = Run()
        LiteAgent("s", { r.requests += it; answer(it) }, p::tool, { r.events += it }, { false }, maxSteps = maxSteps,
            cloud = true, timeCapMs = timeCapMs, now = now).run(task, "")
        return r
    }

    private fun last(m: List<Pair<String, String>>) = m.last().second

    @Test
    fun ag1_budget_severalStores_get120Steps_andTenMinutes() {
        assertEquals(setOf("amazon", "flipkart", "google"), QuickBudget.places(task))
        assertTrue(QuickBudget.several(task))
        assertEquals(120, QuickBudget.steps(task))
        assertEquals(40, QuickBudget.steps("Open the calculator and add 7 and 8"))
        assertEquals(40, QuickBudget.steps("Send a WhatsApp to big friend"))
        assertEquals(120, QuickBudget.steps("compare prices on croma, vijay sales and reliance digital"))
        assertEquals(10 * 60_000L, QuickBudget.TIME_CAP_MS)
        assertTrue(LitePrompt.cloudGroups(task).contains("several"))
        assertTrue(LitePrompt.systemCloud(task).contains("Never open one you finished again"))
        assertFalse(LitePrompt.systemCloud("Open the calculator").contains("Never open one you finished again"))
    }

    @Test
    fun ag1_loop_theSameAppAThirdTime_isNotOpened_andTheModelIsTold() {
        val p = Phone(amazon(0))
        p.on["open_app"] = { "Opened Amazon (in.amazon.mShop.android.shopping). Call read_screen to see it." }
        var i = 0
        val r = agent(p, 20, {
            if (++i <= 4) """{"action":"open_app","name":"Amazon"}""" else """{"action":"done","answer":"Amazon: ₹2,999"}"""
        })
        assertEquals(2, p.count("open_app"))
        val told = r.requests[3].joinToString("\n") { it.second }
        assertTrue(told, told.contains("Not opened: you opened Amazon 2 times already"))
        assertTrue(r.result, r.result.startsWith("Amazon: ₹2,999"))
    }

    @Test
    fun ag1_loop_theSameScreenThreeStepsInARow_isPointedOut() {
        val g = LoopGuard()
        assertEquals(null, g.afterStep("A"))
        assertEquals(null, g.afterStep("A"))
        assertEquals(LoopGuard.SAME_SCREEN, g.afterStep("A"))
        assertEquals(null, g.afterStep("B"))
        assertEquals("url:https://www.flipkart.com/search?q=ram", LoopGuard.key("open_url", "https://www.flipkart.com/search?q=RAM#top"))
        assertEquals(null, g.beforeOpen("open_url", "https://a.com/x"))
        assertEquals(null, g.beforeOpen("open_url", "https://a.com/y")) // another page of the same site is fine
        assertEquals(null, g.beforeOpen("open_url", "https://a.com/x"))
        assertTrue(g.beforeOpen("open_url", "https://a.com/x/")!!.startsWith("Not opened"))
    }

    @Test
    fun ag1_notes_areKeptAcrossSteps_inTheTaskMessage() {
        val p = Phone(amazon(0))
        var i = 0
        val r = agent(p, 20, {
            when (++i) {
                1 -> """{"action":"scroll","direction":"down","notes":"Amazon: Crucial 16GB ₹2,999. Next: Flipkart"}"""
                2 -> """{"action":"open_url","url":"https://www.flipkart.com/search?q=16gb+ddr4+laptop+ram"}"""
                else -> """{"action":"done","answer":"| Store | Price |\n|---|---|\n| Amazon | ₹2,999 |"}"""
            }
        })
        assertTrue(r.requests[2][1].second.contains("Your notes so far:\nAmazon: Crucial 16GB ₹2,999. Next: Flipkart"))
        assertTrue(r.result.contains("| Amazon | ₹2,999 |"))
    }

    @Test
    fun ag1_endOfBudget_theModelIsWarned_thenAnswersWithTheTableSoFar() {
        val p = Phone(amazon(0))
        var n = 0
        p.on["scroll"] = { p.screen = amazon(++n); "Scrolled down." }
        val r = agent(p, 8, { m ->
            if (last(m).contains("No steps are left")) """{"action":"done","answer":"| Store | Price |\n|---|---|\n| Amazon | ₹2,999 |\n| Flipkart | not checked |"}"""
            else """{"action":"scroll","direction":"down","notes":"Amazon: ₹2,999"}"""
        })
        // warned while steps were left (the last five), then asked once more at the end
        assertTrue(r.requests.any { last(it).contains("steps left. Finish now") })
        assertEquals(9, r.requests.size)
        assertTrue(r.result, r.result.startsWith(QuickBudget.CUT_SHORT))
        assertTrue(r.result.contains("| Flipkart | not checked |"))
        assertEquals(null, r.error)
    }

    @Test
    fun ag1_endOfBudget_noAnswer_theNotesAreTheAnswer() {
        val p = Phone(amazon(0))
        var n = 0
        p.on["scroll"] = { p.screen = amazon(++n); "Scrolled down." }
        val r = agent(p, 4, { """{"action":"scroll","direction":"down","notes":"Amazon: Crucial 16GB ₹2,999"}""" })
        assertEquals(QuickBudget.fromNotes("Amazon: Crucial 16GB ₹2,999"), r.result)
    }

    @Test
    fun ag1_timeCap_endsTheRunWithAnAnswer() {
        val p = Phone(amazon(0))
        var t = 0L
        var n = 0
        p.on["scroll"] = { p.screen = amazon(++n); "Scrolled down." }
        val r = agent(p, 120, { m ->
            if (last(m).contains("No steps are left")) """{"action":"done","answer":"Amazon: ₹2,999. I didn't get to Flipkart."}"""
            else """{"action":"scroll","direction":"down"}"""
        }, timeCapMs = 600_000L, now = { t.also { t += 100_000L } })
        assertTrue(r.requests.size < 10)
        assertTrue(r.result, r.result.contains("Amazon: ₹2,999"))
        assertTrue(r.requests.any { last(it).contains("Time is nearly up") })
    }

    @Test
    fun ap1_aKeyOnTheScreen_neverReachesTheModel() {
        val key = SecretMaskTest.FAKE_OPENROUTER
        val p = Phone("""
## App window [com.whatsapp] "WhatsApp" (active)
[0] TextView "my key is $key" @300,400
""".trimIndent())
        p.on["open_app"] = { "Opened WhatsApp (com.whatsapp)." }
        var i = 0
        val r = agent(p, 10, {
            if (++i == 1) """{"action":"open_app","name":"WhatsApp"}""" else """{"action":"done","answer":"Read it."}"""
        })
        val sent = r.requests.flatten().joinToString("\n") { it.second }
        assertFalse(sent.contains(key))
        assertTrue(sent.contains(SecretMask.KEY))
    }
}
