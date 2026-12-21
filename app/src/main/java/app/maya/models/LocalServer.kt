package app.maya.models

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import app.maya.LocalEngine
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom

/**
 * LM-3: Maya's built-in OpenAI-style server for a catalogue model: llama.cpp's `llama-server` (the engine OnPhone
 * downloads, see [LocalEngine]) on 127.0.0.1:[LocalServerArgs.PORT], CPU only, with a fresh key each start.
 * `/v1/chat/completions` and `/v1/models` are what agents use. One model at a time: starting one stops the other,
 * and OnPhone's built-in model too.
 *
 * GGUF entries run on llama-server (a separate process); `.litertlm` entries on LiteRT-LM inside Maya behind
 * [OpenAiShim] at the same address (LM-4).
 */
object LocalServer {
    private const val TAG = "Maya"
    /** [context]: the tokens the engine was started with (LM-3, phone test 8: shown on the model's row). */
    data class Running(
        val entryId: String, val baseUrl: String, val apiKey: String, val loadSeconds: Double,
        val context: Int = 2048, val liteRt: Boolean = false,
    )

    @Volatile
    private var proc: Process? = null

    @Volatile
    var running: Running? = null
        private set

    val baseUrl: String get() = "http://127.0.0.1:${LocalServerArgs.PORT}/v1"

    /**
     * Starts [entry] (already downloaded). Returns null when it answers, else what went wrong in plain words.
     * [progress] gets a line for each step that takes a while (setting up Linux, the engine's download, loading).
     */
    @Synchronized
    fun start(c: Context, entry: ModelEntry, downloader: ModelDownloader, progress: (String) -> Unit = {}): String? {
        if (entry.runtime != Runtime.LLAMA_CPP && entry.runtime != Runtime.LITERT_LM) {
            return "${entry.name} needs an engine Maya doesn't have."
        }
        if (!downloader.isDownloaded(entry)) return "${entry.name} isn't downloaded yet."
        running?.let { if (it.entryId == entry.id && (proc?.isAlive == true || shim != null)) return null }
        stop()
        LocalEngine.stopBuiltIn()
        if (entry.runtime == Runtime.LITERT_LM) return startLiteRt(entry, downloader).also { if (it == null) publish(c, entry) }
        prepareEngine(c, progress)?.let { return it }
        progress("Loading the model. This can take a minute…")
        val engine = LocalEngine.dir(c)
        val model = downloader.file(entry, entry.files.first())
        val ram = PhoneInfo.totalRam(c)
        // LM-3, phone test 8: the context from free RAM and the model (8,192 with an 8-bit KV cache on a 4 GB phone)
        val pick = LocalServerArgs.pickContext(ram, PhoneInfo.freeRam(c), model.length(), entry.quant)
        Log.i(TAG, "llama-server context ${pick.tokens}, 8-bit KV ${pick.quantKv}, about ${pick.estimatedBytes / 1048576} MB")
        val cmd = LocalServerArgs.command(
            engine, model, entry.id, LocalServerArgs.PORT, pick,
            LocalServerArgs.threadsFor(java.lang.Runtime.getRuntime().availableProcessors()),
        )
        val key = newKey()
        val log = File(c.cacheDir, "local-server.log")
        val pb = ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(log).directory(File(engine, "lib"))
        // (as OnPhone: the engine's CPU code loads from its lib folder; the system's libraries before the vendor's)
        pb.environment()["LD_LIBRARY_PATH"] = File(engine, "lib").absolutePath + ":/system/lib64:/vendor/lib64"
        pb.environment()["LLAMA_API_KEY"] = key
        val t0 = SystemClock.elapsedRealtime()
        val p = try {
            pb.start().also { it.outputStream.close() }
        } catch (e: Exception) {
            Log.e(TAG, "llama-server didn't start", e)
            return EngineErrors.plain(EngineStage.ENGINE_START, e.message)
        }
        proc = p
        val by = t0 + 180_000
        while (SystemClock.elapsedRealtime() < by) {
            if (!p.isAlive) {
                proc = null
                val said = tail(log)
                Log.e(TAG, "llama-server stopped while loading ${entry.id} (exit ${p.exitValue()}): $said")
                if (said.contains("CANNOT LINK", ignoreCase = true)) return EngineErrors.plain(EngineStage.ENGINE_START, said)
                return "The model stopped while loading. The phone may not have enough free memory: close other apps " +
                    "and try again, or pick a smaller model.\n" + said
            }
            if (healthy()) {
                val r = Running(entry.id, baseUrl, key, (SystemClock.elapsedRealtime() - t0) / 1000.0, pick.tokens)
                running = r
                publish(c, entry)
                return null
            }
            Thread.sleep(500)
        }
        stop()
        Log.e(TAG, "llama-server didn't get ready in 3 minutes: ${tail(log)}")
        return "It didn't get ready in 3 minutes."
    }

    /**
     * LM-3 phone test 4: the engine (llama.cpp's official Android build) is fetched by a script in Maya's Linux, which
     * a fresh install doesn't have yet. Set it up first, with the same installer agents use, saying what downloads.
     * Null when the engine is there, else what went wrong in plain words (also logged).
     */
    private fun prepareEngine(c: Context, progress: (String) -> Unit): String? {
        if (LocalEngine.ready(c)) return null
        val linux = !LocalEngine.linuxReady(c)
        // the engine's download is unpacked (about 230 MB) before its debug parts are stripped (about 30 MB left)
        val need = (if (linux) LocalEngine.LINUX_SETUP_BYTES else 0L) + LocalEngine.downloadSize() * 4
        val free = PhoneInfo.freeDisk(c.filesDir)
        if (free in 1 until need) {
            Log.e(TAG, "not enough space for the engine: $free free, $need needed")
            return "Setting up the engine needs about ${ModelText.size(need)} free; this phone has ${ModelText.size(free)}. " +
                "Free some space and try again."
        }
        if (linux) {
            progress("Setting up Maya's Linux for the engine (about ${ModelText.size(LocalEngine.LINUX_SETUP_BYTES)} " +
                "to download). This happens once…")
            LocalEngine.setUpLinux(c)?.let {
                Log.e(TAG, "Linux setup for the engine failed: $it")
                return EngineErrors.plain(EngineStage.LINUX_SETUP, it)
            }
        }
        progress("Downloading the engine (${ModelText.size(LocalEngine.downloadSize())}). This happens once…")
        LocalEngine.fetch(c)?.let {
            Log.e(TAG, "engine download failed: $it")
            return EngineErrors.plain(EngineStage.ENGINE_DOWNLOAD, it)
        }
        return null
    }

    /**
     * Phone test 7, fix 6: the agents' service "Model on this phone" gets this start's key and model, so OpenCode
     * (and Pi) can use it with no sign-in. A failure here leaves the model running; only agents can't reach it.
     */
    private fun publish(c: Context, entry: ModelEntry) {
        val r = running ?: return
        try {
            app.maya.LocalEngine.publishPhoneModel(
                c, r.entryId, entry.name, r.baseUrl, r.apiKey, r.context,
            )
        } catch (e: Exception) {
            Log.w(TAG, "couldn't save the service for agents", e)
        }
    }

    /** LM-4: a .litertlm model on LiteRT-LM inside Maya, behind the same OpenAI-style address. */
    private fun startLiteRt(entry: ModelEntry, downloader: ModelDownloader): String? {
        val t0 = SystemClock.elapsedRealtime()
        val key = newKey()
        return try {
            val b = LiteRtBackend(downloader.file(entry, entry.files.first()).absolutePath, LiteRtBackend.MAX_TOKENS)
            backend = b
            shim = OpenAiShim(LocalServerArgs.PORT, key, entry.id, b)
            running = Running(entry.id, baseUrl, key, (SystemClock.elapsedRealtime() - t0) / 1000.0, b.maxTokens, liteRt = true)
            null
        } catch (e: Throwable) { // (an engine that can't load the file throws from native code)
            Log.e(TAG, "LiteRT-LM didn't load ${entry.id}", e)
            stop()
            "The model didn't load: ${e.message ?: e.javaClass.simpleName}. The phone may not have enough free memory: " +
                "close other apps and try again, or pick a smaller model."
        }
    }

    @Volatile
    private var shim: OpenAiShim? = null

    @Volatile
    private var backend: LiteRtBackend? = null

    /**
     * AG-1, phone test 10: the user's Stop: the answer LiteRT-LM is writing now ends (llama-server ends its own when the
     * request's connection closes). Not synchronized: it must not wait for a start or a stop.
     */
    @JvmStatic
    fun cancelGeneration() {
        try {
            backend?.cancel()
        } catch (ignored: Exception) {
        }
    }

    @Synchronized
    fun stop() {
        try {
            shim?.close()
        } catch (ignored: Exception) {
        }
        shim = null
        try {
            backend?.close()
        } catch (ignored: Exception) {
        }
        backend = null
        proc?.let { p ->
            p.destroy()
            try {
                if (!p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly()
            } catch (ignored: InterruptedException) {
            }
        }
        proc = null
        running = null
    }

    /**
     * LM-5: one timed test of the running model: a short prompt, its speed from llama-server's own timings, and the
     * engine's peak memory (VmHWM). Stores the result and returns it. Not on the main thread.
     */
    fun benchmark(c: Context, store: ModelTestStore): ModelTestRecord {
        val r = running ?: return ModelTestRecord("", Build.MODEL, PhoneInfo.totalRam(c), 0.0, 0, 0.0, false, "not running")
        var tps = 0.0
        var passed = false
        var note = ""
        try {
            val con = URL("$baseUrl/chat/completions").openConnection() as HttpURLConnection
            con.connectTimeout = 5000
            con.readTimeout = 300_000
            con.requestMethod = "POST"
            con.doOutput = true
            con.setRequestProperty("Content-Type", "application/json")
            con.setRequestProperty("Authorization", "Bearer ${r.apiKey}")
            con.outputStream.use { it.write(LocalServerArgs.benchmarkRequest(r.entryId).toByteArray()) }
            if (con.responseCode == 200) {
                val body = con.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                tps = LocalServerArgs.tokensPerSecond(body)
                passed = LocalServerArgs.answerText(body).isNotBlank()
                if (!passed) note = "empty answer"
            } else {
                note = "error ${con.responseCode}"
            }
            con.disconnect()
        } catch (e: Exception) {
            note = e.message ?: "no answer"
        }
        val peak = (if (shim != null) "self" else pid()?.toString())?.let { pid ->
            try {
                LocalServerArgs.peakMemoryBytes(File("/proc/$pid/status").readText())
            } catch (e: Exception) {
                0L
            }
        } ?: 0L
        val rec = ModelTestRecord(r.entryId, Build.MODEL, PhoneInfo.totalRam(c), tps, peak, r.loadSeconds, passed, note)
        store.add(rec)
        return rec
    }

    /** LM-5 "Try it": the answer, time to its first word and its speed; [error] set when there was no answer. */
    data class TryResult(val text: String, val firstWordMillis: Long, val wordsPerSecond: Double, val error: String?,
                         val endMillis: Long = 0, val words: Int = 0) {
        /** LM-5 phone test 5: the speed only when there's enough answer to measure it. */
        val line: String get() = LocalServerArgs.tryLine(firstWordMillis, endMillis, words)
    }

    /**
     * LM-5 "Try it": sends [question] to the running model on 127.0.0.1 as one streamed chat message; [onText] gets
     * the answer so far as it's written. Not on the main thread.
     */
    fun ask(question: String, onText: (String) -> Unit): TryResult {
        val r = running ?: return TryResult("", 0, 0.0, "Start the model first.")
        val text = StringBuilder()
        var first = -1L
        val t0 = SystemClock.elapsedRealtime()
        try {
            val con = URL("$baseUrl/chat/completions").openConnection() as HttpURLConnection
            con.connectTimeout = 5000
            con.readTimeout = 300_000
            con.requestMethod = "POST"
            con.doOutput = true
            con.setRequestProperty("Content-Type", "application/json")
            con.setRequestProperty("Accept", "text/event-stream")
            con.setRequestProperty("Authorization", "Bearer ${r.apiKey}")
            con.outputStream.use { it.write(LocalServerArgs.askRequest(r.entryId, question).toByteArray()) }
            if (con.responseCode != 200) {
                val said = try {
                    con.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                } catch (e: Exception) {
                    ""
                }
                con.disconnect()
                Log.e(TAG, "Try it: error ${con.responseCode}: $said")
                return TryResult("", 0, 0.0, "The model answered with error ${con.responseCode}.")
            }
            con.inputStream.bufferedReader(Charsets.UTF_8).use { rd ->
                while (true) {
                    val line = rd.readLine() ?: break
                    val piece = LocalServerArgs.streamPiece(line) ?: break
                    if (piece.isEmpty()) continue
                    if (first < 0 && piece.isNotBlank()) first = SystemClock.elapsedRealtime() - t0
                    text.append(piece)
                    onText(text.toString())
                }
            }
            con.disconnect()
        } catch (e: Exception) {
            Log.e(TAG, "Try it failed", e)
            if (text.isEmpty()) return TryResult("", 0, 0.0, "No answer: ${e.message ?: "the model stopped"}.")
        }
        val end = SystemClock.elapsedRealtime() - t0
        val answer = text.toString().trim()
        if (answer.isEmpty()) return TryResult("", 0, 0.0, "The model gave an empty answer.")
        val words = LocalServerArgs.words(answer)
        val f = first.coerceAtLeast(0)
        return TryResult(answer, f, LocalServerArgs.wordsPerSecond(words, f, end), null, end, words)
    }

    private fun healthy(): Boolean = try {
        val con = URL("http://127.0.0.1:${LocalServerArgs.PORT}/health").openConnection() as HttpURLConnection
        con.connectTimeout = 1000
        con.readTimeout = 2000
        val ok = con.responseCode == 200
        con.disconnect()
        ok
    } catch (e: Exception) {
        false
    }

    /** java.lang.Process has no pid() before Android 14's Java level: read the field as OnPhone does. */
    private fun pid(): Int? = try {
        val p = proc ?: return null
        val f = p.javaClass.getDeclaredField("pid")
        f.isAccessible = true
        f.getInt(p)
    } catch (e: Exception) {
        null
    }

    private fun tail(log: File): String = try {
        log.readLines().takeLast(6).joinToString("\n")
    } catch (e: Exception) {
        ""
    }

    private fun newKey(): String {
        val b = ByteArray(24)
        SecureRandom().nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }
}
