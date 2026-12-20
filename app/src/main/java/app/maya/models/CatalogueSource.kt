package app.maya.models

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** One GET; returns the body of a 200 answer, throws otherwise. Swapped for a fake in tests. */
fun interface HttpGet {
    @Throws(IOException::class)
    fun get(url: String): String
}

/** The plain HttpURLConnection GET the app uses (15 s timeouts, no cookies, no token). */
val DEFAULT_HTTP = HttpGet { url ->
    val con = URL(url).openConnection() as HttpURLConnection
    try {
        con.connectTimeout = 15_000
        con.readTimeout = 15_000
        con.setRequestProperty("Accept", "application/json")
        val code = con.responseCode
        if (code != 200) throw IOException("HTTP $code for $url")
        con.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    } finally {
        con.disconnect()
    }
}

/** LM-1/VO-5: the seed list shipped in the APK (assets/models/seed.json), used offline and as curated picks. */
object SeedJson {
    fun parse(text: String): List<ModelEntry> {
        val root = JSONObject(text)
        val out = ArrayList<ModelEntry>()
        for ((key, kind) in listOf("llm" to Kind.LLM, "voice" to Kind.VOICE)) {
            val arr = root.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) out.add(entry(arr.getJSONObject(i), kind))
        }
        return out
    }

    fun entry(o: JSONObject, kind: Kind): ModelEntry {
        val fa = o.getJSONArray("files")
        val files = (0 until fa.length()).map {
            val f = fa.getJSONObject(it)
            ModelFile(f.getString("path"), f.getLong("size"), f.optString("sha256").ifEmpty { null })
        }
        return ModelEntry(
            id = o.getString("id"),
            name = o.getString("name"),
            kind = kind,
            publisher = o.optString("publisher").ifEmpty { o.getString("repo").substringBefore('/') },
            repo = o.getString("repo"),
            revision = o.optString("revision", "main").ifEmpty { "main" },
            files = files,
            runtime = Runtime.of(o.optString("runtime", "llama_cpp")),
            license = o.optString("license"),
            ramBytes = if (o.has("ramBytes")) o.getLong("ramBytes") else null,
            note = o.optString("note"),
            featured = o.optBoolean("featured", true),
            minLlamaBuild = o.optInt("minLlamaBuild", 0),
            downloads = o.optLong("downloads", 0),
        )
    }

    /** Writes entries in the same shape (the 24-hour cache of a Hub fetch). */
    fun write(entries: List<ModelEntry>): String {
        val root = JSONObject()
        val llm = JSONArray()
        val voice = JSONArray()
        for (e in entries) {
            val o = JSONObject()
            o.put("id", e.id).put("name", e.name).put("publisher", e.publisher).put("repo", e.repo)
                .put("revision", e.revision).put("runtime", e.runtime.json).put("license", e.license)
                .put("note", e.note).put("featured", e.featured).put("minLlamaBuild", e.minLlamaBuild)
                .put("downloads", e.downloads)
            e.ramBytes?.let { o.put("ramBytes", it) }
            val fa = JSONArray()
            for (f in e.files) {
                val fo = JSONObject().put("path", f.path).put("size", f.sizeBytes)
                f.sha256?.let { fo.put("sha256", it) }
                fa.put(fo)
            }
            o.put("files", fa)
            (if (e.kind == Kind.LLM) llm else voice).put(o)
        }
        return root.put("version", 1).put("llm", llm).put("voice", voice).toString()
    }
}

/**
 * LM-1: builds the chat-model catalogue from the Hub. Each allow-listed publisher's most downloaded GGUF (and, for
 * Google's, LiteRT-LM) repos are listed, and each repo's files are read for their sizes; from each repo one or two
 * files are kept (see [pickFiles]). Publishers that can't be reached are skipped; if none can, [Result.online] is
 * false and the caller shows the seed list alone.
 */
class HfCatalogueFetcher(private val http: HttpGet = DEFAULT_HTTP, private val reposPerList: Int = 8) {
    data class Result(val entries: List<ModelEntry>, val online: Boolean)

    fun fetch(): Result {
        val out = ArrayList<ModelEntry>()
        var reached = 0
        val seen = HashSet<String>()
        for (author in HfApi.ALLOWED_PUBLISHERS) {
            val filters = if (author in HfApi.LITERT_PUBLISHERS) listOf("gguf", "litert-lm") else listOf("gguf")
            for (filter in filters) {
                val repos = try {
                    HfApi.parseList(http.get(HfApi.listUrl(author, filter, reposPerList))).also { reached++ }
                } catch (e: Exception) {
                    continue
                }
                for (repo in repos.take(reposPerList)) {
                    if (!seen.add(repo.id)) continue
                    val files = try {
                        HfApi.parseTree(http.get(HfApi.treeUrl(repo.id)))
                    } catch (e: Exception) {
                        continue
                    }
                    for (f in pickFiles(files)) out.add(entryFor(repo, f))
                }
            }
        }
        return Result(out, reached > 0)
    }

    companion object {
        /** GGUF quants in the order Maya prefers one as a repo's main file (Q4_0 is repacked fast on ARM CPUs). */
        val PREFERRED = listOf("Q4_K_M", "Q4_0", "Q2_0", "Q1_0", "UD-Q2_K_XL", "IQ4_XS", "Q4_K_S", "Q3_K_M", "Q5_K_M", "Q8_0")

        private val SKIP_GGUF = Regex("""(?i)(mmproj|mtp|dflash|-\d{5}-of-\d{5}|imatrix)""")
        private val FULL_PRECISION = setOf("BF16", "F16", "F32")

        /** `.litertlm` builds for one chip (NPUs, Tensor, Qualcomm, Intel, Apple) or for the web: not for phones' CPUs. */
        private val SKIP_LITERT = Regex("""(?i)(npu|tensor|qualcomm|intel|coreai|_web|-web|mediatek)""")

        /**
         * From a repo's files: its phone build for `.litertlm`; for GGUF the preferred quant plus the smallest one
         * upstream llama.cpp reads (so a small phone still finds a version that fits). Add-ons (vision mmproj, MTP
         * heads), split files and full-precision files are never offered.
         */
        fun pickFiles(files: List<ModelFile>): List<ModelFile> {
            val top = files.filter { !it.path.contains('/') }
            val litert = top.filter { it.path.endsWith(".litertlm", true) && !SKIP_LITERT.containsMatchIn(it.path) }
            if (litert.isNotEmpty()) {
                return listOf(litert.firstOrNull { !it.path.contains("gpu", true) } ?: litert.first())
            }
            val gguf = top.filter {
                it.path.endsWith(".gguf", true) && !SKIP_GGUF.containsMatchIn(it.path) && quantOf(it.path) !in FULL_PRECISION
            }
            if (gguf.isEmpty()) return emptyList()
            val main = PREFERRED.firstNotNullOfOrNull { q -> gguf.firstOrNull { quantOf(it.path) == q } }
                ?: gguf.filter { runtimeOf(it.path) == Runtime.LLAMA_CPP }.minByOrNull { it.sizeBytes }
                ?: return emptyList()
            val small = gguf.filter { runtimeOf(it.path) == Runtime.LLAMA_CPP && it.sizeBytes > 0 }.minByOrNull { it.sizeBytes }
            return if (small != null && small.path != main.path && small.sizeBytes < main.sizeBytes * 0.85) listOf(main, small)
            else listOf(main)
        }

        fun entryFor(repo: HfApi.Repo, f: ModelFile): ModelEntry {
            val base = repo.id.substringAfter('/')
                .replace(Regex("""(?i)[-_](gguf|litert-lm|litertlm)$"""), "")
            val q = quantOf(f.path)
            return ModelEntry(
                id = (repo.id + "/" + f.path).lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-'),
                name = if (q != null) "$base ($q)" else base,
                kind = Kind.LLM,
                publisher = repo.id.substringBefore('/'),
                repo = repo.id,
                files = listOf(f),
                runtime = runtimeOf(f.path),
                featured = false,
                downloads = repo.downloads,
            )
        }
    }
}

/**
 * LM-1: seed entries first (curated sizes, RAM figures and notes win), then Hub entries not already in the seed
 * (same repo and file), most downloaded first.
 */
fun mergeCatalogue(seed: List<ModelEntry>, fetched: List<ModelEntry>): List<ModelEntry> {
    val have = seed.flatMap { e -> e.files.map { e.repo.lowercase() + "/" + it.path } }.toHashSet()
    val extra = fetched.filter { e -> e.files.none { have.contains(e.repo.lowercase() + "/" + it.path) } }
        .distinctBy { it.id }
        .sortedByDescending { it.downloads }
    return seed + extra
}

/** LM-1/VO-5: a catalogue split by how it fits this phone. Hidden entries are kept so a "show all" switch can list them. */
data class Tiers(val recommended: List<ModelEntry>, val mayWork: List<ModelEntry>, val hidden: List<ModelEntry>) {
    val shown: List<ModelEntry> get() = recommended + mayWork
}

/**
 * LM-1/VO-5: sorts entries with [modelFit] (45% / 60% of total RAM) on each entry's memory need. Order inside a
 * tier is kept (featured seed entries first). Entries whose engine Maya can't run at all (PrismML-only GGUF types)
 * are hidden whatever their size.
 */
fun tiers(entries: List<ModelEntry>, totalRamBytes: Long): Tiers {
    val rec = ArrayList<ModelEntry>()
    val may = ArrayList<ModelEntry>()
    val hid = ArrayList<ModelEntry>()
    for (e in entries) {
        if (e.runtime == Runtime.PRISM_FORK) {
            hid.add(e); continue
        }
        when (modelFit(e.memoryNeedBytes, totalRamBytes)) {
            Fit.RECOMMENDED -> rec.add(e)
            Fit.MAY_WORK -> may.add(e)
            Fit.HIDDEN -> hid.add(e)
        }
    }
    return Tiers(rec, may, hid)
}
