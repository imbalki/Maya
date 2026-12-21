package app.maya.lite

import app.maya.run.RunStop
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * AG-1: one step of Maya's quick helper with an online model: a plain HTTPS chat-completions request from Maya's own
 * process to the service's OpenAI-style address (OpenRouter, or any OpenAI-compatible service), streamed, so the
 * first words come as soon as the model writes them. No Linux, no proot, no agent in between. The key is read from
 * Maya's Secrets by the caller and only goes in the request's Authorization header.
 */
class CloudModel(
    private val base: String,
    private val key: String?,
    private val model: String,
    private val chat: String?,
    private val clock: LiteClock?,
) {
    /** Asks the model; returns its answer's text. Throws with a plain message on an error. Not on the main thread. */
    fun ask(messages: List<Pair<String, String>>): String {
        val con = URL(base.trimEnd('/') + "/chat/completions").openConnection() as HttpURLConnection
        val cancel = Runnable {
            try {
                con.disconnect()
            } catch (ignored: Exception) {
            }
        }
        if (chat != null) RunStop.whileWaiting(chat, cancel)
        try {
            if (chat != null && RunStop.isStopped(chat)) throw IllegalStateException("Stopped.")
            con.connectTimeout = 15_000
            con.readTimeout = 90_000
            con.requestMethod = "POST"
            con.doOutput = true
            con.setRequestProperty("Content-Type", "application/json")
            con.setRequestProperty("Accept", "text/event-stream")
            if (!key.isNullOrBlank()) con.setRequestProperty("Authorization", "Bearer $key")
            if (base.contains("openrouter.ai")) con.setRequestProperty("X-Title", "Maya")
            con.outputStream.use { it.write(body(model, messages).toByteArray()) }
            clock?.requestSent()
            val code = con.responseCode
            if (code != 200) {
                val said = try {
                    con.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                } catch (e: Exception) {
                    ""
                }
                throw IllegalStateException(errorText(code, said))
            }
            val type = con.contentType.orEmpty()
            val reader = BufferedReader(InputStreamReader(con.inputStream, Charsets.UTF_8))
            return reader.use {
                if (type.contains("event-stream")) readStream(it.lineSequence()) { clock?.firstToken() }
                else {
                    clock?.firstToken()
                    plainAnswer(it.readText())
                }
            }
        } finally {
            if (chat != null) RunStop.done(chat, cancel)
            con.disconnect()
        }
    }

    companion object {
        /** Each step's answer is one short JSON object: room for a plan line and a long done answer (a price table). */
        const val MAX_TOKENS = 1200

        @JvmStatic
        fun body(model: String, messages: List<Pair<String, String>>): String {
            val arr = JSONArray()
            for ((role, text) in messages) arr.put(JSONObject().put("role", role).put("content", text))
            return JSONObject().put("model", model).put("messages", arr).put("max_tokens", MAX_TOKENS)
                .put("temperature", 0.2).put("stream", true).toString()
        }

        /**
         * The streamed answer's text: the "data:" lines' deltas joined, up to "[DONE]". [first] runs once, at the first
         * words (the timing log's request → first token). An error the service streams ({"error":…}) throws.
         */
        @JvmStatic
        fun readStream(lines: Sequence<String>, first: () -> Unit = {}): String {
            val out = StringBuilder()
            var started = false
            for (raw in lines) {
                val line = raw.trim()
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data == "[DONE]") break
                if (data.isEmpty()) continue
                val o = try {
                    JSONObject(data)
                } catch (e: Exception) {
                    continue
                }
                o.optJSONObject("error")?.let { throw IllegalStateException(errorText(it.optInt("code", 0), o.toString())) }
                val choice = o.optJSONArray("choices")?.optJSONObject(0) ?: continue
                val d = choice.optJSONObject("delta") ?: choice.optJSONObject("message")
                val piece = if (d == null || d.isNull("content")) "" else d.optString("content", "")
                if (piece.isNotEmpty()) {
                    if (!started) {
                        started = true
                        first()
                    }
                    out.append(piece)
                }
            }
            return out.toString()
        }

        /** A whole (not streamed) answer's text. */
        @JvmStatic
        fun plainAnswer(json: String): String = try {
            JSONObject(json).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content", "").orEmpty()
        } catch (e: Exception) {
            json
        }

        /** An error in plain words (UX-8), with the service's own message cut short. */
        @JvmStatic
        fun errorText(code: Int, said: String): String {
            val msg = try {
                val o = JSONObject(said)
                o.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() } ?: o.optString("message")
            } catch (e: Exception) {
                said
            }.orEmpty().trim().take(200)
            val head = when (code) {
                401, 403 -> "The online service didn't accept the key."
                402 -> "The online service says the account is out of credits."
                404 -> "The online service doesn't know this model. Pick another one in Settings, under Quick helper."
                408, 504 -> "The online service took too long."
                429 -> "The online service is busy or at its limit. Try again in a minute, or pick another model."
                in 500..599 -> "The online service had a problem."
                else -> "The online service answered with error $code."
            }
            return if (msg.isEmpty()) head else "$head ($msg)"
        }
    }
}

/**
 * AG-1, phone test 11: how long each part of a quick-helper run takes, as "timing: …" lines in Android's log (tag
 * "Maya"): the user's send to the step's request, request to first words, first words to the action done. [now] and
 * [sink] come from outside, so the lines are tested on the JVM.
 */
class LiteClock(
    private val label: String,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val sink: (String) -> Unit = { LiteClock.androidLog(it) },
) {
    private val sentAt = now()
    private var step = 0
    private var stepAt = sentAt
    private var requestAt = 0L
    private var tokenAt = 0L

    /** A new step: its model request is about to be made. */
    fun stepStart(n: Int) {
        step = n
        stepAt = now()
        requestAt = 0
        tokenAt = 0
    }

    fun requestSent() {
        requestAt = now()
        val from = if (step <= 1) sentAt else stepAt
        sink("timing: $label step $step send→request ${requestAt - from} ms")
    }

    fun firstToken() {
        tokenAt = now()
        if (requestAt > 0) sink("timing: $label step $step request→first token ${tokenAt - requestAt} ms")
    }

    /** The step's action ran ([kind]: its name). */
    fun actionDone(kind: String) {
        val t = now()
        val from = if (tokenAt > 0) tokenAt else stepAt
        sink("timing: $label step $step token→action done ($kind) ${t - from} ms, step total ${t - stepAt} ms")
    }

    /** The run ended. */
    fun finished(how: String) {
        sink("timing: $label run $how after $step steps, ${now() - sentAt} ms")
    }

    companion object {
        @JvmStatic
        fun androidLog(line: String) {
            try {
                android.util.Log.i("Maya", line)
            } catch (t: Throwable) { // (JVM tests: android.jar's stubs)
            }
        }
    }
}
