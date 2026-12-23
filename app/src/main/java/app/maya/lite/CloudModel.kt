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
    /** The longest answer asked for (MA-5: a whole mini app needs more than one step's answer). */
    private val maxTokens: Int = MAX_TOKENS,
) {
    /** Asks the model; returns its answer's text. Throws with a plain message on an error. Not on the main thread. */
    fun ask(messages0: List<Pair<String, String>>): String = ask(messages0, null)

    /**
     * AG-1, r28: the same with a picture of the screen ([image]: a data: URL of a JPEG, or null for words only) on the
     * last user message. A service that can't take it answers with an [HttpError] (ScreenToModel.unsupported).
     */
    fun ask(messages0: List<Pair<String, String>>, image: String?): String {
        // AP-1, phone test 12: the last gate before the network: nothing but Maya's own prompt goes out unmasked
        val messages = safe(messages0)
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
            val openRouter = base.contains("openrouter.ai")
            // r31 (memory): the request is made once as bytes and streamed out at its known length, so the connection keeps no
            // second copy of it (with a picture it is the largest thing a step holds); nothing of it is kept afterwards
            val bytes = body(model, messages, openRouter, maxTokens, image).toByteArray(Charsets.UTF_8)
            con.setFixedLengthStreamingMode(bytes.size)
            con.outputStream.use { it.write(bytes) }
            clock?.requestSent(LitePrompt.tokens(messages.joinToString("\n") { it.second }),
                LitePrompt.tokens(messages.firstOrNull { it.first == "system" }?.second.orEmpty()))
            val code = con.responseCode
            if (code != 200) {
                val said = try {
                    con.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                } catch (e: Exception) {
                    ""
                }
                throw HttpError(code, said, errorText(code, said))
            }
            val type = con.contentType.orEmpty()
            val reader = BufferedReader(InputStreamReader(con.inputStream, Charsets.UTF_8))
            return reader.use {
                if (type.contains("event-stream")) readStream(it.lineSequence(), { u -> clock?.usage(u) }, { why -> ended(why) }) { clock?.firstToken() }
                else {
                    clock?.firstToken()
                    val raw = it.readText()
                    finishOf(raw)?.let { why -> ended(why) }
                    plainAnswer(raw)
                }
            }
        } finally {
            if (chat != null) RunStop.done(chat, cancel)
            con.disconnect()
        }
    }

    /**
     * r36 (phone run 29: the split's answers were cut off at the answer limit): why the last answer ended, as the
     * service said it ("stop", "length"…; null when it didn't say). An answer that ran out of room is logged.
     */
    @Volatile
    var lastFinish: String? = null
        private set

    private fun ended(why: String) {
        lastFinish = why
        if (why == "length") LiteClock.androidLog("model answer cut off at its limit of $maxTokens tokens ($model)")
    }

    /** AG-1, r28: the service answered with an HTTP error: its [code] and its own words ([said]); the message is plain. */
    class HttpError(val code: Int, val said: String, message: String) : IllegalStateException(message)

    companion object {
        /**
         * AP-1, phone test 12: every message but Maya's own system prompt with keys, tokens and card numbers masked
         * (phone test 14: and phone numbers, [PhoneMask.forModel])
         * (the screen, a page, a tool's result, the chat so far, the model's own notes): whatever path a key took to
         * get there, it never leaves the phone.
         */
        @JvmStatic
        fun safe(messages: List<Pair<String, String>>): List<Pair<String, String>> {
            // AP-1, phone test 14: phone numbers too (last 4 digits), but those the user typed in the task itself
            val keep = PhoneMask.numbersIn(taskOf(messages))
            return messages.map { (role, text) -> if (role == "system") role to text else role to PhoneMask.forModelText(text, keep) }
        }

        private val TASK = Regex("""(?s)(?:^|\n)Task: (.*?)(?:\n\nYour notes so far:|$)""")

        /** The task as the user wrote it: the first user message's "Task: …" part (LitePrompt.taskMessage), or null. */
        @JvmStatic
        fun taskOf(messages: List<Pair<String, String>>): String? =
            messages.firstOrNull { it.first == "user" }?.second?.let { TASK.find(it)?.groupValues?.get(1) }

        /** Each step's answer is one short JSON object: room for a plan line and a long done answer (a price table). */
        const val MAX_TOKENS = 1200

        /**
         * r36 (phone run 29: every split of 4-5 steps was cut off at 1,200 tokens, twice, and the task fell to the model's
         * loop): the planner's answers (the plan, the task's split) have room for a split of 8 steps with every field,
         * and for a model that thinks first (its reasoning counts against the limit on some services).
         */
        const val PLANNER_MAX_TOKENS = 4096

        /** r36: the finish_reason of a whole (not streamed) answer, or null. */
        @JvmStatic
        fun finishOf(json: String): String? = try {
            JSONObject(json).optJSONArray("choices")?.optJSONObject(0)?.optString("finish_reason")?.takeIf { it.isNotBlank() && it != "null" }
        } catch (e: Exception) {
            null
        }

        /**
         * The request. PR-2: through OpenRouter the system prompt is marked for prompt caching where the model's
         * provider needs the mark (Anthropic's and Google's Gemini models: cache_control on the system block; OpenAI,
         * DeepSeek, Grok and others cache by themselves), and the stream ends with the token counts (usage).
         */
        @JvmStatic
        @JvmOverloads
        fun body(model: String, messages: List<Pair<String, String>>, openRouter: Boolean = false, maxTokens: Int = MAX_TOKENS,
                 image: String? = null): String {
            val arr = JSONArray()
            val mark = openRouter && cacheMark(model)
            // AG-1, r28: the picture of the screen goes with the last user message (text first, then the image_url part)
            val lastUser = if (image.isNullOrBlank()) -1 else messages.indexOfLast { it.first == "user" }
            for ((i, m) in messages.withIndex()) {
                val (role, text) = m
                val content: Any = if (mark && role == "system") JSONArray().put(JSONObject().put("type", "text")
                    .put("text", text).put("cache_control", JSONObject().put("type", "ephemeral")))
                else if (i == lastUser) JSONArray().put(JSONObject().put("type", "text").put("text", text))
                    .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", image)))
                else text
                arr.put(JSONObject().put("role", role).put("content", content))
            }
            val o = JSONObject().put("model", model).put("messages", arr).put("max_tokens", maxTokens)
                .put("temperature", 0.2).put("stream", true)
            if (openRouter) o.put("usage", JSONObject().put("include", true))
            return o.toString()
        }

        /** Models whose provider caches a prompt only where it is marked (OpenRouter's prompt caching). */
        @JvmStatic
        fun cacheMark(model: String): Boolean {
            val m = model.lowercase()
            return m.startsWith("anthropic/") || m.startsWith("google/gemini")
        }

        /** Token counts a stream reported: the prompt's, how many of them came from the cache, and the answer's. */
        data class Usage(val prompt: Int, val cached: Int, val completion: Int)

        @JvmStatic
        fun usageOf(o: JSONObject): Usage? {
            val u = o.optJSONObject("usage") ?: return null
            val cached = u.optJSONObject("prompt_tokens_details")?.optInt("cached_tokens", 0) ?: 0
            return Usage(u.optInt("prompt_tokens", 0), cached, u.optInt("completion_tokens", 0))
        }

        /**
         * The streamed answer's text: the "data:" lines' deltas joined, up to "[DONE]". [first] runs once, at the first
         * words (the timing log's request → first token). An error the service streams ({"error":…}) throws.
         */
        @JvmStatic
        @JvmOverloads
        fun readStream(lines: Sequence<String>, usage: (Usage) -> Unit = {}, finish: (String) -> Unit = {}, first: () -> Unit = {}): String {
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
                usageOf(o)?.let(usage)
                val choice = o.optJSONArray("choices")?.optJSONObject(0) ?: continue
                // r36: why the answer ended ("length": it ran out of room)
                if (!choice.isNull("finish_reason")) choice.optString("finish_reason").takeIf { it.isNotBlank() }?.let(finish)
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

    /** PR-2: as above, with the request's size: about [promptTokens] tokens, [systemTokens] of them the system prompt. */
    fun requestSent(promptTokens: Int, systemTokens: Int) {
        requestAt = now()
        val from = if (step <= 1) sentAt else stepAt
        sink("timing: $label step $step send→request ${requestAt - from} ms, prompt ~$promptTokens tokens (system ~$systemTokens)")
    }

    /** PR-2: the token counts the service reported for this step (cached: read from its prompt cache). */
    fun usage(u: CloudModel.Companion.Usage) {
        sink("timing: $label step $step tokens: prompt ${u.prompt}, cached ${u.cached}, answer ${u.completion}")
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
