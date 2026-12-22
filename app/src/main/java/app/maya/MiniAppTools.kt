package app.maya

import android.content.Context
import android.content.Intent
import app.maya.miniapp.MiniAppActivity
import app.maya.miniapp.MiniAppCheck
import app.maya.miniapp.MiniAppFiles
import app.maya.miniapp.MiniAppMaker
import app.maya.miniapp.MiniAppWidget
import org.json.JSONArray
import org.json.JSONObject

/**
 * MA-1, MA-5: Maya's mini-app tools, the same for its quick helper and for agents over MCP (OpenCode writes an app
 * with Maya's mini-app skill and saves it here). None of them uses the phone's screen. Answers are JSON (the quick
 * helper reads them) or plain words.
 */
object MiniAppTools {
    val NAMES = setOf(MiniAppMaker.T_LIST, MiniAppMaker.T_READ, MiniAppMaker.T_SAVE, MiniAppMaker.T_CHECK, MiniAppMaker.T_OPEN, MiniAppMaker.T_PIN)

    @JvmStatic
    fun isTool(name: String?): Boolean = name != null && name in NAMES

    /** The tools' descriptions for an agent (Tools.list). */
    @JvmStatic
    fun list(t: JSONArray) {
        fun str(d: String) = JSONObject().put("type", "string").put("description", d)
        t.put(Tools.tool(MiniAppMaker.T_LIST, "List the mini apps Maya runs (small web apps with a home-screen widget, made " +
            "for the user): their id, name and description, as JSON.", Tools.props()))
        t.put(Tools.tool(MiniAppMaker.T_READ, "A mini app's files (manifest.json, index.html, app.js, style.css) in Maya's " +
            "file format, to change it.", Tools.props().put("id", str("The mini app's id")), "id"))
        t.put(Tools.tool(MiniAppMaker.T_SAVE, "Save a mini app the user asked for (see the mini-app skill for its files and " +
            "Maya's window.maya bridge). New: leave id out; a change: give its id (only the files that change; its data " +
            "stays). Returns JSON with ok, id, name and any problems found. Then call check_mini_app and open_mini_app.",
            Tools.props().put("id", str("A change: the mini app's id"))
                .put("files", JSONObject().put("type", "object")
                    .put("additionalProperties", JSONObject().put("type", "string"))
                    .put("description", "File name → its whole text: manifest.json, index.html, app.js, style.css, data.json"))
                .put("model", str("The model that wrote it (optional)")), "files"))
        t.put(Tools.tool(MiniAppMaker.T_CHECK, "Load a saved mini app in a hidden screen and report JavaScript errors (JSON: ok, " +
            "error).", Tools.props().put("id", str("The mini app's id")), "id"))
        t.put(Tools.tool(MiniAppMaker.T_OPEN, "Open a mini app full screen for the user.", Tools.props().put("id", str("The mini app's id")), "id"))
        t.put(Tools.tool(MiniAppMaker.T_PIN, "Ask the home screen to add the mini app's widget (the user taps Add there). " +
            "Ask the user first.", Tools.props().put("id", str("The mini app's id")), "id"))
    }

    /** Runs one of the tools; [chat]: the chat that called it (its quick-helper model names the app's model). */
    @JvmStatic
    fun call(c: Context, chat: String?, name: String, a: JSONObject): String {
        val store = MiniAppGlue.store(c)
        return when (name) {
            MiniAppMaker.T_LIST -> {
                val out = JSONArray()
                for (app in store.list()) out.put(JSONObject().put("id", app.manifest.id).put("name", app.manifest.name)
                    .put("description", app.manifest.description).put("takes_pictures", app.manifest.share != null))
                out.toString()
            }
            MiniAppMaker.T_READ -> {
                val id = a.optString("id")
                if (store.get(id) == null) "ERROR: no mini app $id" else MiniAppFiles.format(store.sources(id))
            }
            MiniAppMaker.T_SAVE -> save(c, chat, store, a)
            MiniAppMaker.T_CHECK -> {
                val id = a.optString("id")
                if (store.get(id) == null) JSONObject().put("ok", false).put("error", "no mini app $id").toString()
                else MiniAppCheck.run(c, store, id).toString()
            }
            MiniAppMaker.T_OPEN -> {
                val app = store.get(a.optString("id")) ?: return "ERROR: no mini app " + a.optString("id")
                c.startActivity(MiniAppActivity.intent(c, app.manifest.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Opened \u201c${app.manifest.name}\u201d."
            }
            MiniAppMaker.T_PIN -> {
                val app = store.get(a.optString("id")) ?: return "ERROR: no mini app " + a.optString("id")
                if (!MiniAppWidget.pinSupported(c)) return "ERROR: this home screen can't add widgets for apps. Long-press the " +
                    "home screen, tap Widgets and drag Maya mini app there."
                c.startActivity(MiniAppActivity.intent(c, app.manifest.id).putExtra(MiniAppActivity.EXTRA_PIN, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Asked the home screen to add \u201c${app.manifest.name}\u201d's widget: the user taps Add there."
            }
            else -> "ERROR: unknown tool $name"
        }
    }

    private fun save(c: Context, chat: String?, store: app.maya.miniapp.MiniAppStore, a: JSONObject): String {
        val fo = a.optJSONObject("files") ?: return JSONObject().put("ok", false).put("error", "files is missing").toString()
        val files = LinkedHashMap<String, String>()
        for (k in fo.keys()) {
            val n = k.trim().lowercase()
            if (MiniAppFiles.allowedName(n)) files[n] = fo.optString(k)
        }
        val id = a.optString("id").trim().takeIf { it.isNotEmpty() }
        if (id != null && store.get(id) == null) return JSONObject().put("ok", false).put("error", "no mini app $id").toString()
        val all = if (id != null) MiniAppMaker.merged(store.sources(id), files) else files
        val problems = MiniAppFiles.problems(all)
        if (MiniAppFiles.REQUIRED.any { all[it].isNullOrBlank() } || app.maya.miniapp.MiniAppManifest.parse(all[MiniAppFiles.MANIFEST]) == null) {
            return JSONObject().put("ok", false).put("error", problems.joinToString("; ")).toString()
        }
        return try {
            val app = store.save(files.ifEmpty { all }, id, MiniAppGlue.modelRef(c, chat, a.optString("model")))
            MiniAppGlue.featureUsed(c)
            MiniAppWidget.refresh(c, app.manifest.id)
            JSONObject().put("ok", true).put("id", app.manifest.id).put("name", app.manifest.name)
                .put("problems", JSONArray(problems)).toString()
        } catch (e: Exception) {
            JSONObject().put("ok", false).put("error", e.message ?: e.javaClass.simpleName).toString()
        }
    }
}
