package app.maya.models

import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/**
 * LM-6: a server of the user's own that speaks the OpenAI API (Ollama on a PC, LM Studio, llama.cpp, PocketPal,
 * OlliteRT). The Test button calls `GET <base>/models` and lists what it has.
 */
object OutsideServer {
    sealed class Result {
        data class Ok(val baseUrl: String, val models: List<String>) : Result()
        data class Failed(val message: String) : Result()
    }

    /**
     * The address as the API wants it: `192.168.1.5:11434` → `http://192.168.1.5:11434/v1`. A path the user gave
     * (`/v1`, `/api/v1`, `/v1beta/openai`) is kept; a bare host gets `/v1`.
     */
    fun normalize(input: String): String {
        var s = input.trim()
        if (s.isEmpty()) return ""
        if (!s.contains("://")) s = "http://$s"
        s = s.trimEnd('/')
        if (s.endsWith("/models")) s = s.removeSuffix("/models")
        val afterHost = s.substringAfter("://").substringAfter('/', "")
        return if (afterHost.isEmpty()) "$s/v1" else s
    }

    /** Parses `{"data": [{"id": ...}]}` (also Ollama's older `{"models": [{"name": ...}]}`). */
    fun parseModels(body: String): List<String> {
        val o = JSONObject(body)
        o.optJSONArray("data")?.let { a -> return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("id")?.ifEmpty { null } } }
        o.optJSONArray("models")?.let { a ->
            return (0 until a.length()).mapNotNull { i ->
                a.optJSONObject(i)?.let { m -> m.optString("id").ifEmpty { m.optString("name") }.ifEmpty { null } }
            }
        }
        return emptyList()
    }

    /** LM-6: the Test call. Not on the main thread. Messages are plain words (UX-8). */
    fun test(input: String, apiKey: String? = null, timeoutMs: Int = 6000): Result {
        val base = normalize(input)
        if (base.isEmpty()) return Result.Failed("Type the server's address first.")
        val url = try {
            URL("$base/models")
        } catch (e: Exception) {
            return Result.Failed("That address doesn't look right.")
        }
        var con: HttpURLConnection? = null
        return try {
            con = url.openConnection() as HttpURLConnection
            con.connectTimeout = timeoutMs
            con.readTimeout = timeoutMs
            if (!apiKey.isNullOrBlank()) con.setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
            when (val code = con.responseCode) {
                200 -> {
                    val models = parseModels(con.inputStream.use { it.readBytes().toString(Charsets.UTF_8) })
                    if (models.isEmpty()) Result.Failed("It answered, but has no models yet. Add one on the server, then test again.")
                    else Result.Ok(base, models)
                }
                401, 403 -> Result.Failed("The server wants a key. Add its key and test again.")
                404 -> Result.Failed("The server answered, but not as an OpenAI-style server. Check the address ends in /v1.")
                else -> Result.Failed("The server answered with error $code.")
            }
        } catch (e: UnknownHostException) {
            Result.Failed("Couldn't find that address. Check it for typos.")
        } catch (e: ConnectException) {
            Result.Failed("Couldn't reach it. Check the server is on and allows other devices (for Ollama: OLLAMA_HOST=0.0.0.0), and that both are on the same Wi-Fi.")
        } catch (e: SocketTimeoutException) {
            Result.Failed("It didn't answer in time. Check the server is on and on the same Wi-Fi.")
        } catch (e: IOException) {
            Result.Failed("Couldn't reach it: ${e.message}")
        } catch (e: Exception) {
            Result.Failed("It answered with something Maya can't read.")
        } finally {
            con?.disconnect()
        }
    }
}
