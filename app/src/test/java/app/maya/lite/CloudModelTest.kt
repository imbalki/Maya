package app.maya.lite

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** AG-1: the quick helper's request (streamed chat completions) and its timing lines. */
class CloudModelTest {
    @Test
    fun ag1_body_streamsWithTheModelAndMessages() {
        val o = JSONObject(CloudModel.body("google/gemini-2.5-flash-lite", listOf("system" to "s", "user" to "u")))
        assertEquals("google/gemini-2.5-flash-lite", o.getString("model"))
        assertTrue(o.getBoolean("stream"))
        assertEquals(2, o.getJSONArray("messages").length())
        assertEquals("user", o.getJSONArray("messages").getJSONObject(1).getString("role"))
    }

    @Test
    fun ag1_readStream_joinsDeltas_firstTokenOnce() {
        var firsts = 0
        val lines = sequenceOf(
            ": OPENROUTER PROCESSING",
            "",
            """data: {"choices":[{"delta":{"role":"assistant","content":null}}]}""",
            """data: {"choices":[{"delta":{"content":"{\"action\":"}}]}""",
            """data: {"choices":[{"delta":{"content":"\"open_app\",\"name\":\"YouTube\"}"}}]}""",
            "data: [DONE]",
            """data: {"choices":[{"delta":{"content":"after done"}}]}""",
        )
        val text = CloudModel.readStream(lines) { firsts++ }
        assertEquals("""{"action":"open_app","name":"YouTube"}""", text)
        assertEquals(1, firsts)
        assertEquals("open_app", LitePrompt.parse(text)!!.kind)
    }

    @Test
    fun ag1_readStream_errorInStream_throwsPlainWords() {
        try {
            CloudModel.readStream(sequenceOf("""data: {"error":{"code":429,"message":"Rate limit exceeded"}}"""))
            fail()
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!, e.message!!.startsWith("The online service is busy"))
            assertTrue(e.message!!.contains("Rate limit exceeded"))
        }
    }

    @Test
    fun ux8_errorText_plain() {
        assertTrue(CloudModel.errorText(401, """{"error":{"message":"No auth"}}""").startsWith("The online service didn't accept the key."))
        assertTrue(CloudModel.errorText(404, "").contains("Quick helper"))
        assertEquals("The online service answered with error 418.", CloudModel.errorText(418, ""))
        assertEquals("ok", CloudModel.plainAnswer("""{"choices":[{"message":{"content":"ok"}}]}"""))
    }

    @Test
    fun ag1_clock_logsEachPartOfAStep() {
        var t = 1000L
        val lines = mutableListOf<String>()
        val c = LiteClock("quick", { t }, { lines += it })
        t = 1100; c.stepStart(1)
        t = 1150; c.requestSent()
        t = 1900; c.firstToken()
        t = 2400; c.actionDone("open_app")
        t = 2500; c.stepStart(2)
        t = 2520; c.requestSent()
        c.finished("ended")
        assertEquals("timing: quick step 1 send→request 150 ms", lines[0]) // (from the user's send)
        assertEquals("timing: quick step 1 request→first token 750 ms", lines[1])
        assertEquals("timing: quick step 1 token→action done (open_app) 500 ms, step total 1300 ms", lines[2])
        assertEquals("timing: quick step 2 send→request 20 ms", lines[3])
        assertTrue(lines.all { it.startsWith("timing: ") })
    }
}
