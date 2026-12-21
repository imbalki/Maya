package app.maya.models

import org.json.JSONObject
import java.io.File

/**
 * LM-3: the pure parts of [LocalServer] (command line, context size, reading results), kept apart so they run in
 * JVM tests.
 */
object LocalServerArgs {
    /** Where Maya's own catalogue models are served; OnPhone's built-in list keeps 8772. */
    const val PORT = 8773

    private const val GIB = 1024L * 1024 * 1024

    /** The context window for this phone: small phones get a small KV cache (research-models-2, RAM-fit rule). */
    fun contextFor(totalRamBytes: Long): Int = when {
        totalRamBytes < 6 * GIB -> 2048
        totalRamBytes < 9 * GIB -> 4096
        else -> 8192
    }

    /** CPU threads: 4 at most (the Helio G85 has 2 fast cores and 6 slow ones; more threads only add waiting). */
    fun threadsFor(cores: Int): Int = cores.coerceIn(1, 4)

    /**
     * The command that starts llama.cpp's `llama-server` on 127.0.0.1 with one model (CPU only). Run through the
     * system loader (`/system/bin/linker64`), as OnPhone runs the same engine: Android 10+ won't exec a file from an
     * app's data folder directly. The API key goes in the environment (LLAMA_API_KEY), never on the command line.
     */
    fun command(
        engineDir: File, model: File, alias: String, port: Int, context: Int, threads: Int, smallPhone: Boolean,
    ): List<String> {
        val cmd = mutableListOf(
            "/system/bin/linker64", File(engineDir, "bin/llama-server").absolutePath,
            "-m", model.absolutePath, "--alias", alias,
            "--host", "127.0.0.1", "--port", port.toString(),
            "-c", context.toString(), "-t", threads.toString(), "-np", "1",
            "--jinja", "--no-webui", "-b", "512",
            "-dev", "none", "-ngl", "0",
            "--reasoning", "off",
        )
        // a 4 GB phone: the KV cache's keys at 8 bits halve their memory (values need flash attention for that)
        if (smallPhone) cmd += listOf("--cache-type-k", "q8_0")
        return cmd
    }

    /** Speed from llama-server's answer: `timings.predicted_per_second` (0 when absent). */
    fun tokensPerSecond(chatAnswer: String): Double = try {
        JSONObject(chatAnswer).optJSONObject("timings")?.optDouble("predicted_per_second", 0.0) ?: 0.0
    } catch (e: Exception) {
        0.0
    }

    /** The answer's text (`choices[0].message.content`), "" when absent. */
    fun answerText(chatAnswer: String): String = try {
        JSONObject(chatAnswer).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content") ?: ""
    } catch (e: Exception) {
        ""
    }

    /** Peak memory of a process from its /proc/<pid>/status (`VmHWM: 123456 kB`), in bytes; 0 when absent. */
    fun peakMemoryBytes(procStatus: String): Long {
        val line = procStatus.lineSequence().firstOrNull { it.startsWith("VmHWM:") } ?: return 0
        val kb = line.removePrefix("VmHWM:").trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull() ?: return 0
        return kb * 1024
    }

    /** The test request LM-5 records: a short fixed prompt, non-streaming, 64 tokens. */
    fun benchmarkRequest(alias: String): String = JSONObject()
        .put("model", alias)
        .put("max_tokens", 64)
        .put("stream", false)
        .put("messages", org.json.JSONArray().put(JSONObject().put("role", "user")
            .put("content", "In two sentences, what is a smartphone?")))
        .toString()

    /** LM-5 "Try it" (phone test 5): low temperature so short factual questions get steady answers. */
    const val TRY_TEMPERATURE = 0.2

    /** LM-5 "Try it" (phone test 5): a short system message; a later setting can pass its own or none. */
    const val TRY_SYSTEM = "Answer briefly and accurately."

    /**
     * LM-5 "Try it": one question to the running model, streamed, up to 512 tokens, with [temperature] and, when
     * [system] isn't blank, a system message first. Both have defaults so a later setting can override them.
     */
    fun askRequest(
        alias: String,
        question: String,
        temperature: Double = TRY_TEMPERATURE,
        system: String? = TRY_SYSTEM,
    ): String {
        val messages = org.json.JSONArray()
        if (!system.isNullOrBlank()) messages.put(JSONObject().put("role", "system").put("content", system))
        messages.put(JSONObject().put("role", "user").put("content", question))
        return JSONObject()
            .put("model", alias)
            .put("max_tokens", 512)
            .put("temperature", temperature)
            .put("stream", true)
            .put("messages", messages)
            .toString()
    }

    /**
     * One line of a streamed answer (`data: {...}`): the text it adds (`choices[0].delta.content`), "" for a line
     * that adds none, null at the end (`data: [DONE]`).
     */
    fun streamPiece(line: String): String? {
        val t = line.trim()
        if (!t.startsWith("data:")) return ""
        val data = t.removePrefix("data:").trim()
        if (data == "[DONE]") return null
        return try {
            val delta = JSONObject(data).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta") ?: return ""
            if (delta.isNull("content")) "" else delta.optString("content", "")
        } catch (e: Exception) {
            ""
        }
    }

    /** Words in a text (runs of non-space characters). */
    fun words(text: String): Int = text.split(Regex("\\s+")).count { it.isNotEmpty() }

    /**
     * LM-5 "Try it": words a second while writing, from the first word on ([firstMillis] and [endMillis] since the
     * question was sent); 0 when there's nothing to measure.
     */
    fun wordsPerSecond(words: Int, firstMillis: Long, endMillis: Long): Double {
        val ms = endMillis - firstMillis
        if (words <= 1 || ms <= 0) return 0.0
        return (words - 1) * 1000.0 / ms // (the first word arrived at firstMillis: the rest took the time)
    }

    /** "First word after 1.4 s · 6.2 words a second" */
    fun tryLine(firstMillis: Long, wordsPerSecond: Double): String =
        String.format(java.util.Locale.US, "First word after %.1f s · %.1f words a second", firstMillis / 1000.0, wordsPerSecond)

    /** "First word after 1.4 s" */
    fun firstWordLine(firstMillis: Long): String =
        String.format(java.util.Locale.US, "First word after %.1f s", firstMillis / 1000.0)

    /** LM-5 phone test 5: below this much writing time after the first word, a speed means nothing. */
    const val MIN_SPEED_MILLIS = 200L

    /**
     * LM-5 phone test 5: the line under a "Try it" answer. With fewer than 2 words, or under [MIN_SPEED_MILLIS] of
     * writing after the first word, only the time to the first word (it said "0.0 words a second" for one word).
     */
    fun tryLine(firstMillis: Long, endMillis: Long, words: Int): String {
        if (words < 2 || endMillis - firstMillis < MIN_SPEED_MILLIS) return firstWordLine(firstMillis)
        return tryLine(firstMillis, wordsPerSecond(words, firstMillis, endMillis))
    }
}
