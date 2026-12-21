package app.maya.lite

import app.maya.run.ScreenGate
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PC-5, phone test 13: with Maya's accessibility service not connected the quick helper reported 8 taps on Calculator
 * as done in a few ms each. Now the first refused screen step ends the task with the way to fix it.
 */
class LiteAgentScreenGateTest {
    @Test
    fun pc5_serviceNotConnected_taskEnds_withFix_noMoreSteps() {
        val calls = mutableListOf<String>()
        val tool: (String, JSONObject) -> String = { n, _ -> calls += n; ScreenGate.NOT_CONNECTED }
        val answers = ArrayDeque(listOf(
            """{"action":"open_app","name":"Calculator"}""",
            """{"action":"tap_text","text":"7"}""",
            """{"action":"tap_text","text":"8"}""",
        ))
        val events = mutableListOf<JSONObject>()
        LiteAgent("s", { answers.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }, tool,
            { events += it }, { false }).run("Work out 7 times 8 in the calculator", "")
        val result = events.last { it.getString("type") == "result" }.getString("result")
        assertEquals(ScreenGate.CHAT_TEXT, result)
        assertTrue("no tap after the refusal: $calls", calls.none { it == "tap" })
    }
}
