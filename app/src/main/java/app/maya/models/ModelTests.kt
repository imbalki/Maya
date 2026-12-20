package app.maya.models

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** LM-5: one test run of a model on a phone. */
data class ModelTestRecord(
    val modelId: String,
    /** Phone model as Android names it (Build.MODEL, e.g. RMX2193). */
    val device: String,
    val totalRamBytes: Long,
    val tokensPerSecond: Double,
    val peakMemoryBytes: Long,
    val loadSeconds: Double,
    val passed: Boolean,
    val note: String = "",
    val atMillis: Long = System.currentTimeMillis(),
) {
    /** The phone's RAM size as people say it: 3.7 GB reported → "4 GB" (rounded up to a whole GB). */
    val ramClassGb: Int get() = ramClassGb(totalRamBytes)

    companion object {
        private const val GIB = 1024L * 1024 * 1024

        /** Android reports a bit less than the RAM printed on the box (some is kept by the system). */
        fun ramClassGb(bytes: Long): Int = ((bytes + GIB - 1) / GIB).toInt().coerceAtLeast(1)
    }
}

/**
 * LM-5: a small local record of test results per model, kept as one JSON file in the app's storage (the last
 * [MAX] runs). Model cards show [badge].
 */
class ModelTestStore(private val file: File) {
    companion object {
        const val MAX = 200
    }

    fun all(): List<ModelTestRecord> {
        if (!file.isFile) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::fromJson) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun forModel(modelId: String): List<ModelTestRecord> = all().filter { it.modelId == modelId }

    @Synchronized
    fun add(r: ModelTestRecord) {
        val list = (all() + r).takeLast(MAX)
        val arr = JSONArray()
        list.forEach { arr.put(toJson(it)) }
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(file)) {
            file.writeText(arr.toString()); tmp.delete()
        }
    }

    /**
     * LM-5: the card's line for phones of this RAM size, from the newest run on such a phone, or null when the model
     * hasn't been tried on one. Plain words (UX-8).
     */
    fun badge(modelId: String, totalRamBytes: Long): String? = badgeFor(forModel(modelId), totalRamBytes)

    private fun toJson(r: ModelTestRecord) = JSONObject()
        .put("model", r.modelId).put("device", r.device).put("ram", r.totalRamBytes)
        .put("tps", r.tokensPerSecond).put("peak", r.peakMemoryBytes).put("load", r.loadSeconds)
        .put("pass", r.passed).put("note", r.note).put("at", r.atMillis)

    private fun fromJson(o: JSONObject) = ModelTestRecord(
        modelId = o.optString("model"), device = o.optString("device"), totalRamBytes = o.optLong("ram"),
        tokensPerSecond = o.optDouble("tps", 0.0), peakMemoryBytes = o.optLong("peak"),
        loadSeconds = o.optDouble("load", 0.0), passed = o.optBoolean("pass"), note = o.optString("note"),
        atMillis = o.optLong("at"),
    )
}

/** LM-5: see [ModelTestStore.badge]. */
fun badgeFor(records: List<ModelTestRecord>, totalRamBytes: Long): String? {
    val gb = ModelTestRecord.ramClassGb(totalRamBytes)
    val r = records.filter { it.ramClassGb == gb }.maxByOrNull { it.atMillis } ?: return null
    return if (r.passed) {
        String.format(Locale.US, "Tested on a %d GB phone: %.1f tokens a second, %d MB memory", gb, r.tokensPerSecond,
            r.peakMemoryBytes / (1024 * 1024))
    } else {
        "Didn't work on a $gb GB phone" + if (r.note.isNotEmpty()) ": ${r.note}" else ""
    }
}
