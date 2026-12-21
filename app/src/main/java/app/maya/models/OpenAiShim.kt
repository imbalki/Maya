package app.maya.models

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** One chat message as the OpenAI API sends it (text only). */
data class ChatMessage(val role: String, val content: String)

/** What answers a chat: an engine with one model loaded (LiteRT-LM for .litertlm, LM-4). */
interface ChatBackend {
    /**
     * Answers [messages]; [onText] gets the answer piece by piece as it's written (may be called once with all of
     * it). Returns the whole answer. Called one request at a time.
     */
    fun complete(messages: List<ChatMessage>, maxTokens: Int?, onText: (String) -> Unit): String

    /** AG-1, phone test 10: ends the answer being written now (Stop, or its client went). Not under the request lock. */
    fun cancel() {}
}

/**
 * LM-3 for engines without a server of their own (LiteRT-LM on Android has none): a small OpenAI-style HTTP server
 * on 127.0.0.1 in front of a [ChatBackend]. `GET /health`, `GET /v1/models`, `POST /v1/chat/completions` (plain and
 * streamed as server-sent events). Every /v1 call needs the key (`Authorization: Bearer <key>`). Tool calls aren't
 * passed through yet: an agent gets text answers only.
 */
class OpenAiShim(
    port: Int,
    private val apiKey: String,
    private val modelId: String,
    private val backend: ChatBackend,
) : AutoCloseable {
    private val socket = ServerSocket(port, 16, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = socket.localPort
    private val lock = Any()

    init {
        thread(isDaemon = true, name = "openai-shim") {
            while (!socket.isClosed) {
                val s = try {
                    socket.accept()
                } catch (e: Exception) {
                    break
                }
                thread(isDaemon = true, name = "openai-shim-req") { serve(s) }
            }
        }
    }

    override fun close() = socket.close()

    private class Req(val method: String, val path: String, val headers: Map<String, String>, val body: String)

    private fun read(input: InputStream): Req? {
        val head = ByteArrayOutputStream()
        var last4 = 0
        while (true) {
            val b = input.read()
            if (b < 0) return null
            head.write(b)
            last4 = (last4 shl 8) or b
            if (last4 == 0x0d0a0d0a || head.size() > 64 * 1024) break
        }
        val lines = head.toString("UTF-8").split("\r\n").filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        val first = lines[0].split(" ")
        if (first.size < 2) return null
        val headers = lines.drop(1).associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        val len = (headers["content-length"]?.toIntOrNull() ?: 0).coerceIn(0, 8 * 1024 * 1024)
        val body = ByteArray(len)
        var got = 0
        while (got < len) {
            val n = input.read(body, got, len - got)
            if (n < 0) break
            got += n
        }
        return Req(first[0], first[1].substringBefore('?'), headers, String(body, 0, got, Charsets.UTF_8))
    }

    private fun serve(s: Socket) {
        s.use {
            val req = read(BufferedInputStream(s.getInputStream())) ?: return
            val out = s.getOutputStream()
            try {
                route(req, out)
            } catch (e: Exception) {
                try {
                    send(out, 500, error(e.message ?: "error"))
                } catch (ignored: Exception) {
                }
            }
        }
    }

    private fun route(req: Req, out: OutputStream) {
        if (req.method == "GET" && req.path == "/health") return send(out, 200, """{"status":"ok"}""")
        if (!req.path.startsWith("/v1/")) return send(out, 404, error("not found"))
        if (req.headers["authorization"] != "Bearer $apiKey") return send(out, 401, error("missing or wrong key"))
        when {
            req.method == "GET" && req.path == "/v1/models" -> send(out, 200, JSONObject().put("object", "list")
                .put("data", JSONArray().put(JSONObject().put("id", modelId).put("object", "model").put("owned_by", "maya")))
                .toString())
            req.method == "POST" && req.path == "/v1/chat/completions" -> chat(req, out)
            else -> send(out, 404, error("not found"))
        }
    }

    private fun chat(req: Req, out: OutputStream) {
        val o = JSONObject(req.body)
        val messages = parseMessages(o.optJSONArray("messages") ?: JSONArray())
        if (messages.isEmpty()) return send(out, 400, error("no messages"))
        val maxTokens = if (o.has("max_tokens")) o.optInt("max_tokens") else if (o.has("max_completion_tokens")) o.optInt("max_completion_tokens") else null
        val id = "chatcmpl-" + System.nanoTime().toString(36)
        val created = System.currentTimeMillis() / 1000
        if (o.optBoolean("stream", false)) {
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\n" +
                "Connection: close\r\n\r\n").toByteArray())
            out.flush()
            var gone = false
            fun event(delta: JSONObject, finish: String?) {
                if (gone) return
                val chunk = JSONObject().put("id", id).put("object", "chat.completion.chunk").put("created", created)
                    .put("model", modelId).put("choices", JSONArray().put(JSONObject().put("index", 0).put("delta", delta)
                        .put("finish_reason", finish ?: JSONObject.NULL)))
                try {
                    out.write("data: $chunk\n\n".toByteArray())
                    out.flush()
                } catch (e: java.io.IOException) { // the client closed the stream (Stop): no point writing on
                    gone = true
                    backend.cancel()
                }
            }
            event(JSONObject().put("role", "assistant").put("content", ""), null)
            synchronized(lock) { backend.complete(messages, maxTokens) { piece -> if (piece.isNotEmpty()) event(JSONObject().put("content", piece), null) } }
            event(JSONObject(), "stop")
            out.write("data: [DONE]\n\n".toByteArray())
            out.flush()
        } else {
            val t0 = System.nanoTime()
            val text = synchronized(lock) { backend.complete(messages, maxTokens) {} }
            val secs = (System.nanoTime() - t0) / 1e9
            send(out, 200, JSONObject().put("id", id).put("object", "chat.completion").put("created", created)
                .put("model", modelId)
                .put("choices", JSONArray().put(JSONObject().put("index", 0)
                    .put("message", JSONObject().put("role", "assistant").put("content", text)).put("finish_reason", "stop")))
                // a rough speed (words stand in for tokens): LM-5 reads timings.predicted_per_second as from llama-server
                .put("timings", JSONObject().put("predicted_per_second",
                    if (secs > 0) text.split(Regex("\\s+")).count { it.isNotEmpty() } / secs else 0.0))
                .toString())
        }
    }

    private fun send(out: OutputStream, code: Int, json: String) {
        val body = json.toByteArray()
        val reason = when (code) { 200 -> "OK"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 404 -> "Not Found"; else -> "Error" }
        out.write(("HTTP/1.1 $code $reason\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n").toByteArray())
        out.write(body)
        out.flush()
    }

    private fun error(msg: String) = JSONObject().put("error", JSONObject().put("message", msg)).toString()

    companion object {
        /** Messages with string content, or content as parts (`[{type: text, text}]`, other parts dropped). */
        fun parseMessages(arr: JSONArray): List<ChatMessage> = (0 until arr.length()).mapNotNull { i ->
            val m = arr.optJSONObject(i) ?: return@mapNotNull null
            val c = m.opt("content")
            val text = when (c) {
                is String -> c
                is JSONArray -> (0 until c.length()).mapNotNull { j ->
                    c.optJSONObject(j)?.takeIf { it.optString("type") == "text" }?.optString("text")
                }.joinToString("\n")
                else -> ""
            }
            ChatMessage(m.optString("role", "user"), text)
        }
    }
}
