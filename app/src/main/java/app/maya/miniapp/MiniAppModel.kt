package app.maya.miniapp

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * MA-3: a mini app's ocr() and askModel(): one plain HTTPS chat-completions request from Maya to the user's own
 * online model (the one that wrote the app, else the quick helper's; PR-1: never one Maya picks). ocr() sends the
 * picture to that model and asks for its text, so the model must read pictures (OCR on the phone itself would need
 * Google's closed ML Kit, which the F-Droid build can't carry). The request body and the answer are pure (JVM tests).
 */
object MiniAppModel {
    const val OCR_PROMPT = "Read all the text in this picture exactly as written, top to bottom, one line per line. Keep " +
        "numbers, amounts, currency signs, dates, times, names, UPI IDs and transaction IDs exactly. Answer with the text only."

    const val ASK_SYSTEM = "You help a small mini app on the user's phone. Answer exactly as the request asks (when it asks " +
        "for JSON, only the JSON), briefly, with no greeting."

    /** The request: [image] a data: URL of a JPEG, or null for words only. */
    @JvmStatic
    @JvmOverloads
    fun body(model: String, system: String?, prompt: String, image: String? = null, maxTokens: Int = 2000): String {
        val msgs = JSONArray()
        if (!system.isNullOrBlank()) msgs.put(JSONObject().put("role", "system").put("content", system))
        val content: Any = if (image == null) prompt else JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", image)))
        msgs.put(JSONObject().put("role", "user").put("content", content))
        return JSONObject().put("model", model).put("messages", msgs).put("max_tokens", maxTokens).put("temperature", 0)
            .put("stream", false).toString()
    }

    /** The answer's text (a string, or a list of text parts); throws with the service's own error when it sent one. */
    @JvmStatic
    fun answer(json: String): String {
        val o = JSONObject(json)
        o.optJSONObject("error")?.let { throw IllegalStateException(it.optString("message", "the model answered with an error")) }
        val msg = o.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message") ?: throw IllegalStateException("the model sent no answer")
        return when (val c = msg.opt("content")) {
            is String -> c
            is JSONArray -> (0 until c.length()).mapNotNull { c.optJSONObject(it)?.optString("text") }.joinToString("")
            else -> ""
        }.trim()
    }

    /**
     * A plain sentence for a failed request: [code] the HTTP status, [said] the service's words. A model that can't
     * read pictures says so in a way the user can act on.
     */
    @JvmStatic
    fun errorText(code: Int, said: String, model: String, picture: Boolean): String {
        val words = try {
            JSONObject(said).optJSONObject("error")?.optString("message").orEmpty()
        } catch (e: Exception) {
            said.take(200)
        }
        if (picture && (code == 404 || code == 400) && Regex("(?i)image|vision|multimodal|modalit").containsMatchIn(words + said)) {
            return "$model can't read pictures. Pick a model that can (one marked for images) under Settings, Quick helper, then try again."
        }
        return when (code) {
            401, 403 -> "The model's key wasn't accepted ($code). Check it in Settings."
            402 -> "The model's account has no credit left (402)."
            429 -> "The model is busy right now (429). Try again in a minute."
            else -> "The model didn't answer ($code)" + if (words.isNotBlank()) ": " + words.take(160) else "."
        }
    }

    /** Sends [body] to [base]'s chat completions with [key]; the answer's text. Throws with a plain message. Not on the main thread. */
    @JvmStatic
    fun send(base: String, key: String?, body: String, model: String, picture: Boolean, openRouter: Boolean): String {
        val con = URL(base.trimEnd('/') + "/chat/completions").openConnection() as HttpURLConnection
        try {
            con.connectTimeout = 15_000
            con.readTimeout = 120_000
            con.requestMethod = "POST"
            con.doOutput = true
            con.setRequestProperty("Content-Type", "application/json")
            if (!key.isNullOrBlank()) con.setRequestProperty("Authorization", "Bearer $key")
            if (openRouter) con.setRequestProperty("X-Title", "Maya")
            con.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = con.responseCode
            if (code != 200) {
                val said = try {
                    con.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                } catch (e: Exception) {
                    ""
                }
                throw IllegalStateException(errorText(code, said, model, picture))
            }
            return answer(con.inputStream.use { it.readBytes().toString(Charsets.UTF_8) })
        } finally {
            con.disconnect()
        }
    }
}
