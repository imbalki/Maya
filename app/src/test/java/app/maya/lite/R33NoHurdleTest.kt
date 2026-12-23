package app.maya.lite

import app.maya.lite.ret.R33ReturnTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r33 item 6 (no hurdles): single-app tasks and Maya's own SMS, WhatsApp, Keep and mail runs do exactly the same
 * phone steps, in the same order, with the leave-and-return steps on or off; and in the step loop, leaving WhatsApp
 * with typed words and opening it again brings back that chat (one open, no extra card or question).
 */
class R33NoHurdleTest {
    private class Phone(var screen: String) {
        val calls = mutableListOf<String>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n + " " + a.toString()
            if (n == "read_screen") return screen
            return on[n]?.invoke(a) ?: "ok"
        }
    }

    private class Fake : LitePhone {
        override fun contacts(name: String) = listOf("big friend" to "98765 43210").filter { it.first.contains(name, true) }
        override fun international(number: String): String? = "+91" + number.filter { it.isDigit() }.takeLast(10)
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?) = Direct(Direct.Status.DONE)
    }

    private class Run(val agent: LiteAgent, val calls: List<String>, val steps: List<String>, val result: String, val asked: Int)

    private val home = "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Gmail\" @100,100 {click}"

    private fun run(task: String, own: Boolean, returns: Boolean, answers: List<String>, start: String = home,
                    wire: (Phone) -> Unit = {}): Run {
        val p = Phone(start)
        wire(p)
        val q = ArrayDeque(answers)
        val events = mutableListOf<JSONObject>()
        var asked = 0
        val model = { _: List<Pair<String, String>> -> asked++; q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }
        val a = LiteAgent("r33-" + System.nanoTime(), model, p::tool, { events += it }, { false }, phone = Fake(), cloud = true,
            now = { 1_000_000L }, sleep = {}, ownSms = own, returns = returns)
        a.run(task, "")
        val steps = events.filter { it.optString("type") == "maya_step" }.map { it.optString("text") }
        val result = events.lastOrNull { it.optString("type") == "result" }?.optString("result").orEmpty()
        return Run(a, p.calls.toList(), steps, result, asked)
    }

    private fun same(task: String, own: Boolean, answers: List<String> = emptyList(), start: String = home) {
        val on = run(task, own, returns = true, answers = answers, start = start)
        val off = run(task, own, returns = false, answers = answers, start = start)
        assertEquals(task, off.calls, on.calls)
        assertEquals(task, off.steps, on.steps)
        assertEquals(task, off.result, on.result)
        assertEquals(task, off.asked, on.asked)
        assertNull(on.agent.leftWork)
        assertTrue(on.steps.none { it.startsWith("Before leaving") || it.startsWith("Back in ") })
    }

    @Test
    fun r33_6_mayasOwnRuns_identicalSteps_withOrWithoutLeaveAndReturn() {
        same("Send an SMS to big friend saying I'm on my way", own = true)
        same("Send a WhatsApp message to big friend saying hello", own = true)
        same("Make a Google Keep note titled groceries saying milk and eggs", own = true)
        same(R32Test.TASK, own = true)
    }

    @Test
    fun r33_6_singleAppTask_identicalSteps_withOrWithoutLeaveAndReturn() {
        same("Open the calculator and work out 17 x 23", own = false,
            answers = listOf("""{"action":"open_app","name":"Calculator"}""", """{"action":"done","answer":"391"}"""))
        // (a step loop in WhatsApp with nothing typed: Maya stays in WhatsApp, nothing is bookmarked)
        same("Open my WhatsApp chat with big friend", own = false, start = R33ReturnTest.chat("big friend", null),
            answers = listOf("""{"action":"read_screen"}""", """{"action":"done","answer":"It's open."}"""))
    }

    @Test
    fun r33_1_2_stepLoop_leavesWhatsAppWithTypedWords_andOpeningItAgainBringsBackThatChat() {
        val chatList = R33ReturnTest.chatList
        val waChat = R33ReturnTest.chat("big friend", "hello there")
        val r = run("Look up the Kindle's price on Amazon, then come back to my WhatsApp chat with big friend", own = false, returns = true,
            answers = listOf(
                """{"action":"read_screen"}""",
                """{"action":"open_app","name":"Amazon"}""",
                """{"action":"open_app","name":"WhatsApp"}""",
                """{"action":"done","answer":"Back in the chat."}""",
            ), start = waChat) { p ->
            p.on["open_app"] = { a -> p.screen = if (a.optString("app").contains("WhatsApp", true)) chatList else R33ReturnTest.amazon; "Opened." }
            p.on["tap"] = { a -> if (p.screen == chatList && a.optInt("element", -1) == 2) p.screen = waChat; "Tapped." }
        }
        val log = r.calls.filter { !it.startsWith("read_screen") }.joinToString("\n")
        assertTrue(r.steps.toString(), r.steps.any { it.startsWith("Before leaving WhatsApp") && it.contains("the chat with big friend") })
        assertTrue(r.steps.toString(), r.steps.contains("Back in the chat with big friend in WhatsApp."))
        assertEquals(log, 2, r.calls.count { it.startsWith("open_app ") }) // (Amazon, then WhatsApp once: no second open)
        assertEquals(log, 1, r.calls.count { it.startsWith("tap ") && it.contains("\"element\":2") }) // (the chat's row)
        assertEquals(log, 0, r.calls.count { it.contains("\"button\":\"recents\"") })
        assertNull(r.agent.leftWork)
    }
}
