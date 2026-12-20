package app.maya.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket

/** LM-6: an outside OpenAI-style server by address, with a Test call to /v1/models. */
class OutsideServerTest {
    @Test
    fun lm6_addressNormalised() {
        assertEquals("http://192.168.1.5:11434/v1", OutsideServer.normalize("192.168.1.5:11434"))
        assertEquals("http://192.168.1.5:11434/v1", OutsideServer.normalize(" http://192.168.1.5:11434/ "))
        assertEquals("http://192.168.1.5:11434/v1", OutsideServer.normalize("http://192.168.1.5:11434/v1/"))
        assertEquals("http://pc.local:1234/v1", OutsideServer.normalize("pc.local:1234/v1/models"))
        assertEquals("https://example.org/api/v1", OutsideServer.normalize("https://example.org/api/v1"))
        assertEquals("", OutsideServer.normalize("  "))
    }

    @Test
    fun lm6_modelListsParsed() {
        assertEquals(listOf("llama3.2", "qwen3:4b"),
            OutsideServer.parseModels("""{"object":"list","data":[{"id":"llama3.2","object":"model"},{"id":"qwen3:4b"}]}"""))
        assertEquals(listOf("gemma3"), OutsideServer.parseModels("""{"models":[{"name":"gemma3"}]}"""))
    }

    @Test
    fun lm6_testSucceedsAgainstAnOllamaStyleServer() {
        TestHttpServer { r ->
            if (r.path == "/v1/models") TestHttpServer.Response(200, """{"data":[{"id":"llama3.2"}]}""".toByteArray())
            else TestHttpServer.Response(404)
        }.use { s ->
            val r = OutsideServer.test("127.0.0.1:${s.port}")
            assertEquals(OutsideServer.Result.Ok("http://127.0.0.1:${s.port}/v1", listOf("llama3.2")), r)
        }
    }

    @Test
    fun lm6_keySentAndRefusalExplained() {
        TestHttpServer { r ->
            if (r.headers["authorization"] == "Bearer k1") TestHttpServer.Response(200, """{"data":[{"id":"m"}]}""".toByteArray())
            else TestHttpServer.Response(401)
        }.use { s ->
            val no = OutsideServer.test(s.base) as OutsideServer.Result.Failed
            assertTrue(no.message.contains("wants a key"))
            assertTrue(OutsideServer.test(s.base, "k1") is OutsideServer.Result.Ok)
        }
    }

    @Test
    fun lm6_emptyListAndWrongPathExplained() {
        TestHttpServer { r -> if (r.path == "/v1/models") TestHttpServer.Response(200, """{"data":[]}""".toByteArray()) else TestHttpServer.Response(404) }
            .use { s ->
                assertTrue((OutsideServer.test(s.base) as OutsideServer.Result.Failed).message.contains("no models"))
                assertTrue((OutsideServer.test(s.base + "/api") as OutsideServer.Result.Failed).message.contains("/v1"))
            }
    }

    @Test
    fun lm6_nothingListening_saysCouldntReach() {
        val port = ServerSocket(0).use { it.localPort } // free now, nothing on it
        val r = OutsideServer.test("127.0.0.1:$port", timeoutMs = 2000) as OutsideServer.Result.Failed
        assertTrue(r.message, r.message.startsWith("Couldn't reach it"))
    }
}
