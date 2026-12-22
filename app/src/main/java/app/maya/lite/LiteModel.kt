package app.maya.lite

import app.maya.models.LocalServer
import app.maya.models.LocalServerArgs
import app.maya.models.PhoneModelProvider
import app.maya.run.RunStop
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** AG-1, phone test 8: one request to the model running in Maya's built-in server, for [LiteAgent]. */
object LiteModel {
    /** The model's next step: short answers, low temperature, JSON only where the engine can hold it to that. */
    fun body(alias: String, messages: List<Pair<String, String>>, jsonOnly: Boolean): String {
        val arr = JSONArray()
        for ((role, text) in messages) arr.put(JSONObject().put("role", role).put("content", text))
        val o = JSONObject().put("model", alias).put("messages", arr).put("max_tokens", 256)
            .put("temperature", 0.2).put("stream", false)
        if (jsonOnly) o.put("response_format", JSONObject().put("type", "json_object"))
        return o.toString()
    }

    /**
     * Asks the running model; throws with a plain message when none runs or it gives an error. Not on the main thread.
     * [chat] (AG-1, phone test 10): the user's Stop in that chat closes this request at once ([RunStop]): llama.cpp's
     * server stops generating when its client goes, and LiteRT-LM's conversation is cancelled.
     */
    @JvmStatic
    @JvmOverloads
    fun ask(messages0: List<Pair<String, String>>, chat: String? = null): String {
        val messages = CloudModel.safe(messages0) // (AP-1, phone test 12: masked here too)
        val r = LocalServer.running ?: throw IllegalStateException(PhoneModelProvider.NOT_RUNNING)
        val con = URL("${r.baseUrl}/chat/completions").openConnection() as HttpURLConnection
        val cancel = Runnable {
            try {
                con.disconnect()
            } catch (ignored: Exception) {
            }
            LocalServer.cancelGeneration()
        }
        if (chat != null) RunStop.whileWaiting(chat, cancel)
        try {
            if (chat != null && RunStop.isStopped(chat)) throw IllegalStateException("Stopped.")
            con.connectTimeout = 5000
            con.readTimeout = 600_000 // (a slow phone reads a screen's worth of words for minutes)
            con.requestMethod = "POST"
            con.doOutput = true
            con.setRequestProperty("Content-Type", "application/json")
            con.setRequestProperty("Authorization", "Bearer ${r.apiKey}")
            con.outputStream.use { it.write(body(r.entryId, messages, !r.liteRt).toByteArray()) }
            val code = con.responseCode
            if (code != 200) {
                val said = try {
                    con.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                } catch (e: Exception) {
                    ""
                }
                throw IllegalStateException("The model on this phone answered with error $code. " + said.take(300))
            }
            return LocalServerArgs.answerText(con.inputStream.use { it.readBytes().toString(Charsets.UTF_8) })
        } finally {
            if (chat != null) RunStop.done(chat, cancel)
            con.disconnect()
        }
    }

    /** The running model's context, 0 when none runs. */
    @JvmStatic
    fun runningContext(): Int = LocalServer.running?.context ?: 0

    /** Is the running model on LiteRT-LM (phone test 9: the light helper, whatever its context)? */
    @JvmStatic
    fun runningLiteRt(): Boolean = LocalServer.running?.liteRt == true
}
