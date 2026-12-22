package app.maya.miniapp

import org.json.JSONArray
import org.json.JSONObject

/**
 * MA-5 (owner-approved "Maya writes, Maya runs"): the user asks for a widget or a mini app; the user's own model (the
 * quick helper's, never one Maya picks) writes it as a small web app in Maya's strict file format; Maya checks it
 * ([MiniAppFiles.problems], then a real JavaScript syntax check in a hidden WebView through check_mini_app), asks the
 * model once to fix what is wrong, saves it, opens it and offers the home-screen widget on Maya's card. "Change my
 * expense tracker to …" sends the app's files back to the model with the change. Every step on the phone goes through
 * Maya's tools ([tool]: list_mini_apps, read_mini_app, save_mini_app, check_mini_app, open_mini_app, pin_mini_app and
 * ask), so this runs in JVM tests.
 */
class MiniAppMaker(
    /** The user's model, with room for a whole app in one answer. */
    private val writer: (List<Pair<String, String>>) -> String,
    private val tool: (String, JSONObject) -> String,
    private val say: (String) -> Unit,
    private val stopped: () -> Boolean,
    private val modelName: String = "",
    private val today: String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date()),
) {
    data class Result(val text: String, val failed: Boolean = false, val stopped: Boolean = false, val id: String? = null)

    /** The files as saved (tests). */
    var files: Map<String, String> = emptyMap()
        private set

    fun run(task: String): Result {
        val apps = listed(tool(T_LIST, JSONObject()))
        val target = MiniAppIntent.editTarget(task, apps.map { it.second })?.let { n -> apps.firstOrNull { it.second.equals(n, true) } }
        val old: Map<String, String> = target?.let { MiniAppFiles.parse(tool(T_READ, JSONObject().put("id", it.first))) }.orEmpty()
        if (target != null && old.isEmpty()) return Result("Couldn't read the mini app \u201c${target.second}\u201d to change it.", failed = true)
        val who = modelName.ifBlank { "your model" }
        say(if (target != null) "Changing \u201c${target.second}\u201d with $who…" else "Writing your mini app with $who…")
        var made = ask(messages(task, old, today)) ?: return gone()
        var all = merged(old, made)
        var problems = MiniAppFiles.problems(all)
        if (stopped()) return gone()
        if (problems.isNotEmpty()) {
            say("Fixing what's wrong: " + problems.take(3).joinToString("; ") + "…")
            made = ask(fixMessages(task, all, problems, today)) ?: return gone()
            all = merged(all, made)
            problems = MiniAppFiles.problems(all)
        }
        if (MiniAppFiles.REQUIRED.any { all[it].isNullOrBlank() } || MiniAppManifest.parse(all[MiniAppFiles.MANIFEST]) == null) {
            return Result("Your model's answer wasn't a mini app Maya could use (" + problems.take(3).joinToString("; ") +
                "). Try again, or pick a stronger model for the quick helper in Settings.", failed = true)
        }
        if (stopped()) return gone()
        var saved = save(all, target?.first) ?: return Result("Couldn't save the mini app.", failed = true)
        var check = checked(saved.first)
        if (check != null && !stopped()) {
            say("Checking the code found: ${check.take(160)}. Asking $who to fix it…")
            made = ask(fixMessages(task, all, listOf(check), today)) ?: return gone()
            all = merged(all, made)
            saved = save(all, saved.first) ?: return Result("Couldn't save the mini app.", failed = true)
            check = checked(saved.first)
        }
        files = all
        if (stopped()) return gone()
        val name = saved.second
        if (check != null) {
            return Result("Made \u201c$name\u201d, but its code still has an error: $check. Open it from My mini apps, or ask me " +
                "to fix my $name.", failed = true, id = saved.first)
        }
        tool(T_OPEN, JSONObject().put("id", saved.first))
        val m = MiniAppManifest.parse(all[MiniAppFiles.MANIFEST])
        var widget = ""
        if (target == null || MiniAppIntent.wantsWidget(task)) {
            val a = tool("ask", JSONObject().put("question", "Add \u201c$name\u201d to your home screen as a widget?")
                .put("options", JSONArray().put(PIN_YES).put(PIN_NO)))
            if (stopped()) return gone()
            if (answerOf(a)?.equals(PIN_YES, true) == true) {
                val r = tool(T_PIN, JSONObject().put("id", saved.first))
                widget = if (r.startsWith("ERROR") || r.contains("can't", true)) " " + plain(r)
                else " Your home screen asks where to put the widget: tap Add there."
            } else widget = " You can add its widget later: long-press your home screen, Widgets, Maya mini app."
        }
        val share = if (m?.share != null) " To add a picture, share it from any app (Gallery, GPay, PhonePe) and pick " +
            "\u201cAdd to a Maya mini app\u201d." else ""
        val verb = if (target != null) "Changed" else "Made"
        return Result("$verb \u201c$name\u201d and opened it. It's in My mini apps on Maya's home screen.$widget$share", id = saved.first)
    }

    private fun gone(): Result = Result("Stopped.", stopped = true)

    /** The model's files, or null when it failed (said) or the user stopped. */
    private fun ask(messages: List<Pair<String, String>>): Map<String, String>? {
        if (stopped()) return null
        return try {
            MiniAppFiles.parse(writer(messages))
        } catch (e: Exception) {
            if (stopped()) null else throw e
        }
    }

    private fun save(files: Map<String, String>, id: String?): Pair<String, String>? {
        val a = JSONObject().put("files", JSONObject(files as Map<*, *>)).put("model", modelName)
        if (id != null) a.put("id", id)
        val r = tool(T_SAVE, a)
        val o = jsonOf(r) ?: return null
        if (!o.optBoolean("ok")) return null
        return o.optString("id") to o.optString("name")
    }

    /** The syntax check's error, or null when the code is fine (or the check couldn't run). */
    private fun checked(id: String): String? {
        val o = jsonOf(tool(T_CHECK, JSONObject().put("id", id))) ?: return null
        return if (o.optBoolean("ok", true)) null else o.optString("error").ifBlank { "the code doesn't run" }
    }

    companion object {
        const val T_LIST = "list_mini_apps"
        const val T_READ = "read_mini_app"
        const val T_SAVE = "save_mini_app"
        const val T_CHECK = "check_mini_app"
        const val T_OPEN = "open_mini_app"
        const val T_PIN = "pin_mini_app"

        const val PIN_YES = "Add widget"
        const val PIN_NO = "Not now"

        /** Room for a whole small app in one answer. */
        const val MAX_TOKENS = 12_000

        val SYSTEM = """
You write a small mini app that runs inside Maya, an Android assistant, in a sandboxed WebView with no network. It is
a single-page web app for a phone screen (about 400 px wide), simple, clean, large touch targets, plain words.

Answer ONLY with the files, each starting with a header line exactly like this, and nothing else before or after:
=== FILE: manifest.json ===
=== FILE: index.html ===
=== FILE: app.js ===
=== FILE: style.css ===
=== FILE: data.json ===
=== END ===

Files:
- manifest.json: {"id":"kebab-case-id","name":"Short name","description":"one line","version":1,"network":false,
  "share":{"accepts":"image/*","label":"Add a screenshot"} (only if the app takes shared pictures),
  "widget":{"title":"Short title","lines":[ up to 4 lines ]}}
  A widget line: {"label":"This month","op":"sum","field":"amount","period":"month","date":"date","prefix":"₹"}
  op: count | sum | avg | min | max | last | first; period: all | today | week | month | year (by the row's "date"
  field, YYYY-MM-DD); "with": a second field shown after a last/first value. The widget is the app's summary.
- index.html: links style.css and app.js with relative paths (<link rel="stylesheet" href="style.css">,
  <script src="app.js"></script> at the end of body). No CDN, no external fonts, scripts or images.
- app.js: one plain script (no import/export, no modules, no top-level await), wrapped in an IIFE or functions.
- data.json: the starting data, {"rows":[]}.

Maya's bridge, window.maya (always there, before app.js runs):
- maya.rows() → array of rows; maya.getData() → the whole data object; maya.setData(obj) saves it all.
- maya.addRow(obj) → the saved row (Maya adds "id" and "added"); maya.updateRow(id, fields); maya.deleteRow(id).
  Data is saved by Maya at once; re-render from maya.rows() after a change.
- await maya.pickImage() → the picked picture's path (show it with <img src=path>), or null if cancelled.
- await maya.ocr(path) → the text in a picture (read by the user's model).
- await maya.askModel(prompt) → the user's model's answer as text. To get fields, ask for JSON only and parse it
  with a try/catch (strip ``` fences first).
- maya.onShare(function(path){…}) → a picture the user shared to this app ("Add to a Maya mini app").
- maya.toast(text); maya.exportCsv(name) shares the rows as a CSV file; maya.setWidget({title, lines:[..]})
  sets the widget's text lines yourself (optional; otherwise the manifest's widget lines are used).
There is no other way out of the app: no fetch, no messages, calls or contacts.

Make it complete and working: every button does something, errors are shown in plain words (try/catch around every
await), lists show newest first, money with the currency sign, dates readable, an empty state that says what to do.
Rows can be edited and deleted. Keep the code short and readable.
""".trim()

        @JvmStatic
        fun messages(task: String, old: Map<String, String>, today: String): List<Pair<String, String>> {
            val u = StringBuilder("Today is ").append(today).append(".\n\n")
            if (old.isEmpty()) u.append("Build this mini app: ").append(task.trim())
            else u.append("Here is the user's mini app now:\n").append(MiniAppFiles.format(old)).append("\nChange it as asked: ")
                .append(task.trim()).append("\nSend back only the files you change, each whole, in the same format. Keep the rows already ")
                .append("saved working (the same field names, or read the old ones too).")
            return listOf("system" to SYSTEM, "user" to u.toString())
        }

        @JvmStatic
        fun fixMessages(task: String, files: Map<String, String>, problems: List<String>, today: String): List<Pair<String, String>> {
            val u = StringBuilder("Today is ").append(today).append(".\nThe request: ").append(task.trim()).append("\n\nThe mini app now:\n")
                .append(MiniAppFiles.format(files)).append("\nThese problems were found:\n")
            problems.take(6).forEach { u.append("- ").append(it).append('\n') }
            u.append("\nSend back the corrected files, each whole, in the same format (only the files that change).")
            return listOf("system" to SYSTEM, "user" to u.toString())
        }

        /** The old files with the new ones over them. */
        @JvmStatic
        fun merged(old: Map<String, String>, new: Map<String, String>): LinkedHashMap<String, String> =
            LinkedHashMap(old).apply { putAll(new) }

        /** (id, name) of each app list_mini_apps gave. */
        @JvmStatic
        fun listed(r: String?): List<Pair<String, String>> {
            val a = try {
                JSONArray(r?.trim().orEmpty())
            } catch (e: Exception) {
                return emptyList()
            }
            return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { it.optString("id") to it.optString("name") }
                .filter { it.first.isNotBlank() && it.second.isNotBlank() }
        }

        @JvmStatic
        fun jsonOf(r: String?): JSONObject? = try {
            JSONObject(r?.trim().orEmpty())
        } catch (e: Exception) {
            null
        }

        /** The ask tool's answer ("ANSWER: “Add widget”"), or null. */
        @JvmStatic
        fun answerOf(r: String?): String? {
            val t = r?.trim().orEmpty()
            if (!t.startsWith("ANSWER", ignoreCase = true)) return null
            val q = Regex("[\u201c\"](.*?)[\u201d\"]").find(t)?.groupValues?.get(1)
            return (q ?: t.substringAfter(':')).trim().trim('.', '"').trim().takeIf { it.isNotEmpty() }
        }

        private fun plain(r: String): String = r.removePrefix("ERROR:").trim().take(200)
    }
}
