package app.maya.models

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

/** LM-3: the OpenAI-style server in front of an engine without one (LiteRT-LM, LM-4). */
class OpenAiShimTest {
    private val echo = object : ChatBackend {
        var last: List<ChatMessage> = emptyList()
        override fun complete(messages: List<ChatMessage>, maxTokens: Int?, onText: (String) -> Unit): String {
            last = messages
            onText("Hello ")
            onText("there.")
            return "Hello there."
        }
    }

    private fun call(port: Int, method: String, path: String, key: String?, body: String? = null): Pair<Int, String> {
        val con = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        con.requestMethod = method
        if (key != null) con.setRequestProperty("Authorization", "Bearer $key")
        if (body != null) {
            con.doOutput = true
            con.setRequestProperty("Content-Type", "application/json")
            con.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = con.responseCode
        val text = (if (code < 400) con.inputStream else con.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        con.disconnect()
        return code to text
    }

    @Test
    fun lm3_healthModelsAndKey() {
        OpenAiShim(0, "k", "gemma-4-e2b-litertlm", echo).use { s ->
            assertEquals(200, call(s.port, "GET", "/health", null).first)
            assertEquals(401, call(s.port, "GET", "/v1/models", null).first)
            assertEquals(401, call(s.port, "GET", "/v1/models", "wrong").first)
            val (code, body) = call(s.port, "GET", "/v1/models", "k")
            assertEquals(200, code)
            assertEquals("gemma-4-e2b-litertlm", JSONObject(body).getJSONArray("data").getJSONObject(0).getString("id"))
            // the Test call of LM-6 works against it too
            assertTrue(OutsideServer.test("127.0.0.1:${s.port}", "k") is OutsideServer.Result.Ok)
        }
    }

    @Test
    fun lm3_chatCompletion_plain() {
        OpenAiShim(0, "k", "m", echo).use { s ->
            val req = """{"model":"m","messages":[{"role":"system","content":"Be brief."},
                {"role":"user","content":[{"type":"text","text":"Hi"},{"type":"image_url","image_url":{"url":"x"}}]}]}"""
            val (code, body) = call(s.port, "POST", "/v1/chat/completions", "k", req)
            assertEquals(200, code)
            assertEquals("Hello there.", LocalServerArgs.answerText(body))
            assertEquals(listOf(ChatMessage("system", "Be brief."), ChatMessage("user", "Hi")), echo.last)
            assertTrue(JSONObject(body).getJSONObject("timings").has("predicted_per_second"))
        }
    }

    @Test
    fun lm3_chatCompletion_streamed() {
        OpenAiShim(0, "k", "m", echo).use { s ->
            val (code, body) = call(s.port, "POST", "/v1/chat/completions", "k",
                """{"model":"m","stream":true,"messages":[{"role":"user","content":"Hi"}]}""")
            assertEquals(200, code)
            val events = body.split("\n\n").filter { it.startsWith("data: ") }.map { it.removePrefix("data: ") }
            assertEquals("[DONE]", events.last())
            val text = events.dropLast(1).joinToString("") {
                JSONObject(it).getJSONArray("choices").getJSONObject(0).getJSONObject("delta").optString("content")
            }
            assertEquals("Hello there.", text)
            assertEquals("stop", JSONObject(events[events.size - 2]).getJSONArray("choices").getJSONObject(0).getString("finish_reason"))
        }
    }

    @Test
    fun lm3_partsParsed() {
        val m = OpenAiShim.parseMessages(JSONArray("""[{"role":"user","content":"a"},{"role":"assistant","content":null}]"""))
        assertEquals(listOf(ChatMessage("user", "a"), ChatMessage("assistant", "")), m)
    }
}

/** LM-4: OpenAI messages turned into a LiteRT-LM conversation. */
class ConversationSplitTest {
    @Test
    fun lm4_systemHistoryAndLastUserMessage() {
        val s = splitForConversation(listOf(
            ChatMessage("system", "Be brief."), ChatMessage("user", "Hi"), ChatMessage("assistant", "Hello"),
            ChatMessage("tool", "42"), ChatMessage("user", "And now?"),
        ))
        assertEquals("Be brief.", s.system)
        assertEquals("And now?", s.last)
        assertEquals(listOf(ChatMessage("user", "Hi"), ChatMessage("assistant", "Hello"), ChatMessage("user", "Tool result: 42")), s.history)
        assertEquals("x", splitForConversation(listOf(ChatMessage("assistant", "x"))).last)
    }
}
