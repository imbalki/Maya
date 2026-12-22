package app.maya.miniapp

import org.json.JSONArray
import org.json.JSONObject

/**
 * MA-1 (owner-approved "Maya writes, Maya runs", Dec 22): a mini app is a small web app the user's own model writes on
 * the phone (index.html, app.js, style.css, manifest.json, data.json in a folder of Maya's files); Maya's generic host
 * runs it ([MiniAppActivity]). Nothing task-specific is built into Maya. This is its manifest, read leniently. Pure.
 */
data class MiniAppManifest(
    val id: String,
    val name: String,
    val description: String = "",
    val version: Int = 1,
    /** MA-2: network off unless the manifest asks for it (the user sees it on the app's screen). */
    val network: Boolean = false,
    /** MA-4: the mini app takes shared pictures ("Add to a Maya mini app"); its label on the picker. */
    val share: Share? = null,
    /** WI-3: the home-screen widget's summary: a title and up to four lines computed from data.json. */
    val widget: WidgetSpec? = null,
    /** MA-3: how ocr() reads pictures (always "model": the user's own model, see [MiniAppModel]). */
    val ocr: String = OCR_MODEL,
    /** The model that wrote it, as Maya names models ("@service/model" or "vendor/model"); its bridge calls use it. */
    val model: String = "",
) {
    data class Share(val accepts: String = "image/*", val label: String = "")

    fun toJson(): JSONObject {
        val o = JSONObject().put("id", id).put("name", name).put("description", description).put("version", version)
            .put("network", network).put("ocr", ocr)
        if (model.isNotBlank()) o.put("model", model)
        share?.let { o.put("share", JSONObject().put("accepts", it.accepts).put("label", it.label)) }
        widget?.let { o.put("widget", it.toJson()) }
        return o
    }

    companion object {
        const val OCR_MODEL = "model"
        const val MAX_NAME = 40

        /** "Expense Tracker!" → "expense-tracker" (a folder name: a-z, 0-9 and dashes, at most 40). */
        @JvmStatic
        fun slug(name: String): String {
            val s = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
            return s.take(40).trim('-').ifEmpty { "mini-app" }
        }

        /** Is [id] a safe folder name (never a path)? */
        @JvmStatic
        fun validId(id: String?): Boolean = id != null && Regex("^[a-z0-9][a-z0-9-]{0,39}$").matches(id)

        /** The manifest in [text], or null when it isn't a JSON object with a name. */
        @JvmStatic
        fun parse(text: String?): MiniAppManifest? {
            val o = try {
                JSONObject(text?.trim().orEmpty())
            } catch (e: Exception) {
                return null
            }
            return from(o)
        }

        @JvmStatic
        fun from(o: JSONObject): MiniAppManifest? {
            val name = o.optString("name").trim().take(MAX_NAME)
            if (name.isEmpty() || name == "null") return null
            val rawId = o.optString("id").trim().lowercase()
            val id = if (validId(rawId)) rawId else slug(name)
            val shareAny = o.opt("share")
            val share = when (shareAny) {
                is JSONObject -> Share(shareAny.optString("accepts", "image/*").ifBlank { "image/*" }, shareAny.optString("label").take(60))
                true -> Share()
                is String -> if (shareAny.isNotBlank() && shareAny != "false") Share(if (shareAny.contains('/')) shareAny else "image/*") else null
                else -> null
            }
            return MiniAppManifest(
                id = id,
                name = name,
                description = o.optString("description").trim().take(200),
                version = o.optInt("version", 1).coerceAtLeast(1),
                network = o.optBoolean("network", false),
                share = share,
                widget = o.optJSONObject("widget")?.let { WidgetSpec.from(it) },
                ocr = OCR_MODEL,
                model = o.optString("model").trim().takeIf { it != "null" }.orEmpty(),
            )
        }
    }
}

/**
 * WI-3: what the home-screen widget shows: [title] and up to four [lines], each worked out from data.json's rows
 * ([WidgetSummary]). A line is {"label", "op": count|sum|avg|min|max|last|first, "field", "period": all|today|week|
 * month|year, "date": the row's date field, "prefix", "suffix", "with": a second field shown after a last/first value}.
 */
data class WidgetSpec(val title: String, val lines: List<Line>) {
    data class Line(
        val label: String,
        val op: String = "count",
        val field: String = "",
        val period: String = "all",
        val date: String = "date",
        val prefix: String = "",
        val suffix: String = "",
        val with: String = "",
        val decimals: Int = -1,
    ) {
        fun toJson(): JSONObject {
            val o = JSONObject().put("label", label).put("op", op)
            if (field.isNotEmpty()) o.put("field", field)
            if (period != "all") o.put("period", period)
            if (date != "date") o.put("date", date)
            if (prefix.isNotEmpty()) o.put("prefix", prefix)
            if (suffix.isNotEmpty()) o.put("suffix", suffix)
            if (with.isNotEmpty()) o.put("with", with)
            if (decimals >= 0) o.put("decimals", decimals)
            return o
        }
    }

    fun toJson(): JSONObject {
        val a = JSONArray()
        lines.forEach { a.put(it.toJson()) }
        return JSONObject().put("title", title).put("lines", a)
    }

    companion object {
        const val MAX_LINES = 4
        val OPS = setOf("count", "sum", "avg", "min", "max", "last", "first", "text")
        val PERIODS = setOf("all", "today", "week", "month", "year")

        @JvmStatic
        fun from(o: JSONObject): WidgetSpec {
            val lines = mutableListOf<Line>()
            val a = o.optJSONArray("lines") ?: JSONArray()
            for (i in 0 until a.length()) {
                val l = a.optJSONObject(i) ?: continue
                val op = l.optString("op", "count").trim().lowercase().let { if (it in OPS) it else "count" }
                val period = l.optString("period", "all").trim().lowercase().let { if (it in PERIODS) it else "all" }
                lines += Line(
                    label = l.optString("label").trim().take(30),
                    op = op,
                    field = l.optString("field").trim().take(40),
                    period = period,
                    date = l.optString("date", "date").trim().ifEmpty { "date" }.take(40),
                    prefix = l.optString("prefix").take(6),
                    suffix = l.optString("suffix").take(10),
                    with = l.optString("with").trim().take(40),
                    decimals = if (l.has("decimals")) l.optInt("decimals", -1).coerceIn(-1, 4) else -1,
                )
                if (lines.size >= MAX_LINES) break
            }
            return WidgetSpec(o.optString("title").trim().take(30), lines)
        }
    }
}
