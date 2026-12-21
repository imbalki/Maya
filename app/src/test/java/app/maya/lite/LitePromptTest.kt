package app.maya.lite

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AG-1, LM-3, phone test 8: Maya's own light helper's prompt stays small and its answers are read leniently. */
class LitePromptTest {
    @Test
    fun ag1_systemPromptAndTask_underBudget() {
        val first = LitePrompt.messages("Open Settings and turn on Bluetooth", "", emptyList())
        val tokens = first.sumOf { LitePrompt.tokens(it.second) }
        assertTrue("prompt was $tokens tokens", tokens < LitePrompt.PROMPT_BUDGET)
        assertTrue(LitePrompt.tokens(LitePrompt.SYSTEM) < 600)
    }

    @Test
    fun ag1_longTask_staysUnder8192Context() {
        val screen = "x".repeat(20_000)
        val steps = (1..30).map { LitePrompt.Step("""{"tool":"read_screen"}""", screen) }
        val msgs = LitePrompt.messages("task", "earlier ".repeat(1000), steps)
        val tokens = msgs.sumOf { LitePrompt.tokens(it.second) }
        assertTrue("request was $tokens tokens", tokens + 256 < 8192)
        assertTrue(msgs.any { it.second.contains("earlier steps left out") })
    }

    @Test
    fun ag1_parse_jsonInFencesAndWords() {
        val a = LitePrompt.parse("Sure!\n```json\n{\"tool\": \"tap\", \"element\": 7}\n```")!!
        assertEquals("tap", a.mayaTool)
        assertEquals(7, a.args.getInt("element"))
        assertEquals("open_app", LitePrompt.parse("""{"tool":"open_app","app":"Clock"}""")!!.mayaTool)
        assertEquals("type_text", LitePrompt.parse("""{"tool":"type","text":"hi {there}","submit":true}""")!!.mayaTool)
        val back = LitePrompt.parse("""<think>hmm</think>{"tool":"back"}""")!!
        assertEquals("press", back.mayaTool)
        assertEquals("back", back.args.getString("button"))
        assertEquals("confirm", LitePrompt.parse("""{"tool":"ask_ok","summary":"Send hi to Sam"}""")!!.mayaTool)
    }

    @Test
    fun ag1_parse_doneAndPlainAnswers() {
        val d = LitePrompt.parse("""{"tool":"done","answer":"Bluetooth is on."}""")!!
        assertEquals("done", d.tool)
        assertEquals("Bluetooth is on.", d.answer)
        assertEquals("It is 5 PM.", LitePrompt.parse("It is 5 PM.")!!.answer)
        assertNull(LitePrompt.parse("""{"tool":"fly"}"""))
        assertNull(LitePrompt.parse("""{"tool":"tap"}"""))
        assertNull(LitePrompt.parse("{broken"))
    }

    @Test
    fun ag1_agentLoop_runsToolsAndFinishes() {
        val answers = ArrayDeque(listOf("""{"tool":"open_app","app":"Settings"}""", """{"tool":"read_screen"}""",
            "nonsense {", """{"tool":"tap","element":3}""", """{"tool":"done","answer":"Done, Bluetooth is on."}"""))
        val calls = mutableListOf<String>()
        val events = mutableListOf<JSONObject>()
        LiteAgent("s1", { answers.removeFirst() }, { n, _ -> calls += n; "ok" }, { events += it }, { false })
            .run("Turn on Bluetooth", "", LiteRoute.SWITCH_NOTE)
        assertEquals(listOf("open_app", "read_screen", "tap"), calls)
        val types = events.map { it.getString("type") }
        assertEquals("maya_step", types.first())
        assertEquals(listOf("result", "maya_done"), types.takeLast(2))
        assertTrue(events.all { it.getString("maya_session") == "s1" })
        val use = events[1].getJSONObject("message").getJSONArray("content").getJSONObject(0)
        assertEquals("mcp__phone__open_app", use.getString("name"))
    }

    @Test
    fun ag1_agentLoop_stopsOnStop_andOnNo() {
        val events = mutableListOf<JSONObject>()
        var stop = false
        LiteAgent("s", { stop = true; """{"tool":"read_screen"}""" }, { _, _ -> "ok" }, { events += it }, { stop }).run("t", "")
        assertEquals(listOf("maya_stopped", "maya_done"), events.map { it.getString("type") })

        val ev2 = mutableListOf<JSONObject>()
        LiteAgent("s", { """{"tool":"ask_ok","summary":"Pay 50"}""" }, { _, _ -> "DENIED: the user said no" }, { ev2 += it }, { false })
            .run("pay", "")
        assertEquals("maya_done", ev2.last().getString("type"))
        assertTrue(ev2.any { it.optString("result").contains("you said no") })
    }

    @Test
    fun ag1_agentLoop_modelError_isPlainError() {
        val events = mutableListOf<JSONObject>()
        LiteAgent("s", { throw IllegalStateException("No model is running") }, { _, _ -> "" }, { events += it }, { false }).run("t", "")
        assertEquals("maya_error", events[0].getString("type"))
        assertEquals("No model is running", events[0].getString("text"))
    }

    @Test
    fun ag1_route_ownHelperOnlyForSmallPhoneModel() {
        assertTrue(LiteRoute.ownHelper("maya-local", 8192))
        assertTrue(LiteRoute.ownHelper("maya-local", 2048))
        assertTrue(!LiteRoute.ownHelper("maya-local", 32768))
        assertTrue(!LiteRoute.ownHelper("maya-local", 0)) // not running: the usual path says so
        assertTrue(!LiteRoute.ownHelper("openrouter", 2048))
        assertTrue(!LiteRoute.ownHelper(null, 2048))
    }
}
