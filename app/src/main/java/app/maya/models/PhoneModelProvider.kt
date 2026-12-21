package app.maya.models

import org.json.JSONArray
import org.json.JSONObject

/**
 * Phone test 7, fix 6 (LM-3, AG-1): "Model on this phone", the service agents use for the model that runs in Maya's
 * built-in OpenAI-style server (127.0.0.1:[LocalServerArgs.PORT]). It needs no account: Maya saves the server's key
 * (a new one at every start) itself each time a model starts, so OpenCode, first, can run on it with no sign-in.
 * Maya's Linux gets it like any saved service ($D/providers/maya-local.json), and maya-run gives OpenCode a provider
 * for it pointed at Maya's relay.
 */
object PhoneModelProvider {
    /** Kept from LM-3's "Use with agents" ("Maya on this phone"), so a chat that picked it keeps working. */
    const val ID = "maya-local"
    const val NAME = "Model on this phone"

    /** The service's OpenAI-style address. */
    fun baseUrl(port: Int = LocalServerArgs.PORT): String = "http://127.0.0.1:$port/v1"

    /** Its model list as Providers keeps it: the running model, with its context size so OpenCode stays within it. */
    @JvmStatic
    fun modelsJson(entryId: String, name: String, window: Int): String =
        JSONArray().put(
            JSONObject().put("id", entryId).put("name", name).put("window", window).put("efforts", JSONArray()),
        ).toString()

    /** What an agent's request gets when no model runs right now (shown in the chat as the agent's error). */
    const val NOT_RUNNING = "No model is running on this phone right now. Open Settings, then Models, and tap Start " +
        "on a downloaded model. Then send your message again."
}
