package app.maya.models

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** One page of an answer: its body and the next page's address (from the `Link` header), if any. */
data class Page(val body: String, val next: String? = null)

/** One GET; returns the body of a 200 answer, throws otherwise. Swapped for a fake in tests. */
fun interface HttpGet {
    @Throws(IOException::class)
    fun get(url: String): String

    /** The body plus the next page (LM-1: long Hub trees come in pages). Fakes without pages keep this default. */
    @Throws(IOException::class)
    fun getPage(url: String): Page = Page(get(url))
}

/** The plain HttpURLConnection GET the app uses (15 s timeouts, no cookies, no token). */
val DEFAULT_HTTP: HttpGet = object : HttpGet {
    override fun get(url: String): String = getPage(url).body

    override fun getPage(url: String): Page {
        val con = URL(url).openConnection() as HttpURLConnection
        try {
            con.connectTimeout = 15_000
            con.readTimeout = 15_000
            con.setRequestProperty("Accept", "application/json")
            val code = con.responseCode
            if (code != 200) throw IOException("HTTP $code for $url")
            val body = con.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            return Page(body, HfApi.nextLink(con.getHeaderField("Link")))
        } finally {
            con.disconnect()
        }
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
 * Google's, LiteRT-LM) repos are listed; repos that aren't chat models (speech, audio, embeddings, translation) are
 * skipped (see [isChatRepo]); each repo's whole file tree is read for sizes, and one or two quants are kept from it
 * (see [pickFiles]). Publishers that can't be reached are skipped; if none can, [Result.online] is false and the
 * caller shows the seed list alone.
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
                    if (!isChatRepo(repo) || !seen.add(repo.id)) continue
                    val files = try {
                        HfApi.fetchTree(http, repo.id)
                    } catch (e: Exception) {
                        continue
                    }
                    for (unit in pickFiles(files, paramsOf(repo.id))) out.add(entryFor(repo, unit))
                }
            }
        }
        // one row per repo and quant
        return Result(out.distinctBy { it.repo.lowercase() + "|" + (it.quant ?: it.files.first().path) }, reached > 0)
    }

    companion object {
        /** GGUF quants in the order Maya prefers one as a repo's main file (Q4_0 is repacked fast on ARM CPUs). */
        val PREFERRED = listOf("Q4_K_M", "Q4_0", "Q2_0", "Q1_0", "UD-Q2_K_XL", "IQ4_XS", "Q4_K_S", "Q3_K_M", "Q5_K_M", "Q8_0")

        /**
         * Files that ride along with a model and are never the model itself: vision/audio projectors (mmproj),
         * speculative-decoding drafts (MTP heads, DFlash, DSpark, EAGLE, "draft"), audio tokenizers and vocoders,
         * importance matrices.
         */
        private val HELPER = Regex(
            """(?i)(^|[-_.])(mmproj|mtp|dflash|dspark|eagle\d*|draft|tokenizer|vocoder|imatrix|projector|adapter|lora)([-_.]|$)""",
        )
        private val FULL_PRECISION = setOf("BF16", "F16", "F32")

        /** `-00001-of-00003` in a split GGUF's name. */
        private val SHARD = Regex("""(?i)-(\d{5})-of-(\d{5})(?=\.gguf$)""")

        /** `.litertlm` builds for one chip (NPUs, Tensor, Qualcomm, Intel, Apple) or for the web: not for phones' CPUs. */
        private val SKIP_LITERT = Regex("""(?i)(npu|tensor|qualcomm|intel|coreai|_web|-web|mediatek)""")

        /** Hub tasks that are chat models (text in, text out; images in too for image-text-to-text). */
        private val CHAT_TASKS = setOf("text-generation", "image-text-to-text")

        /** Words in a repo's name or tags that mean it isn't a chat model (speech, audio, embeddings, translation). */
        private val NOT_CHAT = Regex(
            """(?i)(audio|speech|asr|tts|whisper|parakeet|voxtral|embed|rerank|madlad|translat|text-to-speech|sentence-similarity|feature-extraction)""",
        )

        /**
         * LM-1 phone-test fix: only chat models go under Chat models. The Hub's task decides when a repo has one;
         * without one, its name and tags do. Speech and audio models are left out too (Maya's voice list runs
         * whisper.cpp / Sherpa-ONNX models from its own list, not llama.cpp audio models).
         */
        fun isChatRepo(repo: HfApi.Repo): Boolean {
            if (NOT_A_MODEL.containsMatchIn(repo.id.substringAfter('/'))) return false
            val task = repo.pipelineTag?.lowercase()
            if (task != null && task !in CHAT_TASKS) return false
            if (NOT_CHAT.containsMatchIn(repo.id.substringAfter('/'))) return false
            // a chat task outranks loose tags (a chat model may be tagged "translation" among its skills)
            if (task != null) return true
            if (repo.tags.any { t -> NOT_CHAT.containsMatchIn(t) && !t.startsWith("base_model:") && !t.startsWith("dataset:") }) {
                return false
            }
            return true
        }

        /** Repos that only point elsewhere or hold old files (phone test 3 showed a "models-moved" repo). */
        private val NOT_A_MODEL = Regex("""(?i)(^|[-_.])(moved|deprecated|archived?|old|placeholder|test)([-_.]|$)""")

        /** No chat model Maya offers is smaller than this; anything smaller is a stub or a helper file. */
        const val MIN_MODEL_BYTES = 50L * 1024 * 1024

        /** `35B-A3B` → 35e9, `gpt-oss-120b` → 120e9, `Bonsai-1.7B` → 1.7e9; null when the name gives no size (E2B). */
        private val PARAMS = Regex("""(?i)(?<![A-Za-z0-9.])(\d+(?:\.\d+)?)([bm])(?![A-Za-z0-9])""")

        fun paramsOf(name: String): Long? {
            val n = name.substringAfterLast('/')
            return PARAMS.findAll(n).mapNotNull { m ->
                val v = m.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null
                Math.round(v * if (m.groupValues[2].equals("b", true)) 1e9 else 1e6)
            }.maxOrNull()
        }

        /**
         * LM-1 sanity check: even a 1-bit quant needs about 0.12 bytes per weight, so a file under 0.1 bytes per
         * weight of the size in its name is a helper file or a wrong size, never the model.
         */
        fun plausibleSize(sizeBytes: Long, params: Long?): Boolean {
            if (sizeBytes < MIN_MODEL_BYTES) return false
            if (params == null) return true
            return sizeBytes * 10 >= params
        }

        /**
         * One model of a repo: a single file, or every shard of a split GGUF in order (llama.cpp opens the first
         * and finds the rest beside it). Null when a shard is missing.
         */
        private fun units(files: List<ModelFile>): List<List<ModelFile>> {
            val groups = LinkedHashMap<String, MutableList<ModelFile>>()
            // a whole file and the parts of a split one never share a group, even with the same base name
            for (f in files) {
                val key = if (SHARD.containsMatchIn(f.path)) "split:" + SHARD.replace(f.path, "") else "one:" + f.path
                groups.getOrPut(key) { ArrayList() }.add(f)
            }
            val out = ArrayList<List<ModelFile>>()
            for ((_, g) in groups) {
                val m = SHARD.find(g.first().path)
                if (m == null) {
                    if (g.size == 1) out.add(g)
                    continue
                }
                val count = m.groupValues[2].toInt()
                val sorted = g.sortedBy { f -> SHARD.find(f.path)?.groupValues?.get(1)?.toInt() ?: 0 }
                val indices = sorted.map { f -> SHARD.find(f.path)?.groupValues?.get(1)?.toInt() }
                val counts = sorted.map { f -> SHARD.find(f.path)?.groupValues?.get(2)?.toInt() }
                if (indices == (1..count).toList() && counts.all { it == count }) out.add(sorted)
            }
            return out
        }

        private fun depth(u: List<ModelFile>) = u.first().path.count { it == '/' }
        private fun fileName(u: List<ModelFile>) = u.first().path.substringAfterLast('/')
        private fun size(u: List<ModelFile>) = u.sumOf { it.sizeBytes }

        /**
         * From a repo's files (the whole tree): its phone build for `.litertlm`; for GGUF the preferred quant plus
         * the smallest one upstream llama.cpp reads (so a small phone still finds a version that fits). Each result
         * is one model: a file, or all shards of a split one (sizes summed by the entry). Helper files (projectors,
         * drafts, tokenizers, vocoders), full-precision files, models with a missing shard and sizes too small for
         * [params] are never offered. Files at the top of the repo win over the same quant in a subfolder.
         */
        fun pickFiles(files: List<ModelFile>, params: Long? = null): List<List<ModelFile>> {
            val litert = files.filter {
                it.path.endsWith(".litertlm", true) && !SKIP_LITERT.containsMatchIn(it.path.substringAfterLast('/')) &&
                    plausibleSize(it.sizeBytes, params)
            }.sortedBy { it.path.count { c -> c == '/' } }
            if (litert.isNotEmpty()) {
                return listOf(listOf(litert.firstOrNull { !it.path.contains("gpu", true) } ?: litert.first()))
            }
            val gguf = units(files.filter { it.path.endsWith(".gguf", true) })
                .filter { u ->
                    val n = fileName(u)
                    !HELPER.containsMatchIn(n) && quantOf(n) !in FULL_PRECISION && plausibleSize(size(u), params)
                }
                .sortedWith(compareBy({ depth(it) }, { it.first().path }))
            if (gguf.isEmpty()) return emptyList()
            val runnable = gguf.filter { runtimeOf(fileName(it)) == Runtime.LLAMA_CPP }
            val main = PREFERRED.firstNotNullOfOrNull { q -> gguf.firstOrNull { quantOf(fileName(it)) == q } }
                ?: runnable.minByOrNull { size(it) }
                ?: return emptyList()
            val mainQuant = quantOf(fileName(main))
            val small = runnable.filter { quantOf(fileName(it)) != mainQuant }.minByOrNull { size(it) }
            return if (small != null && size(small) < size(main) * 0.85) listOf(main, small) else listOf(main)
        }

        /**
         * LM-1 phone test 4: the same rules as a fresh fetch, for a Hub entry read back from the cache (a cache
         * written before a rule was added kept a "models-moved" row until the list was fetched again). The cache
         * keeps no Hub task or tags, so the repo's name stands in for them. Voice entries are kept as they are.
         */
        fun keepCached(e: ModelEntry): Boolean {
            if (e.kind != Kind.LLM) return true
            val name = e.repo.substringAfter('/')
            if (NOT_A_MODEL.containsMatchIn(name) || NOT_CHAT.containsMatchIn(name)) return false
            if (e.files.isEmpty()) return false
            if (e.files.any { f -> f.path.substringAfterLast('/').let { HELPER.containsMatchIn(it) || quantOf(it) in FULL_PRECISION } }) {
                return false
            }
            if (e.files.any { f -> SKIP_LITERT.containsMatchIn(f.path.substringAfterLast('/')) && f.path.endsWith(".litertlm", true) }) {
                return false
            }
            return plausible(e)
        }

        /** Size check on a finished entry (seed or Hub): its total against the size in its name. */
        fun plausible(e: ModelEntry): Boolean = plausibleSize(e.sizeBytes, paramsOf(e.repo))

        fun entryFor(repo: HfApi.Repo, f: ModelFile): ModelEntry = entryFor(repo, listOf(f))

        fun entryFor(repo: HfApi.Repo, files: List<ModelFile>): ModelEntry {
            val base = repo.id.substringAfter('/')
                .replace(Regex("""(?i)[-_](gguf|litert-lm|litertlm)$"""), "")
            val first = files.first().path
            val q = quantOf(first)
            val rt = runtimeOf(first)
            // the engine is in the name, so Gemma 4 E2B for LiteRT and for llama.cpp read as two different rows
            val name = when {
                rt == Runtime.LITERT_LM -> "$base (LiteRT)"
                q != null -> "$base ($q)"
                else -> base
            }
            return ModelEntry(
                id = (repo.id + "/" + SHARD.replace(first, "")).lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-'),
                name = name,
                kind = Kind.LLM,
                publisher = repo.id.substringBefore('/'),
                repo = repo.id,
                files = files,
                runtime = rt,
                featured = false,
                downloads = repo.downloads,
            )
        }
    }
}

/**
 * LM-1: seed entries first (curated sizes, RAM figures and notes win), then Hub entries not already in the seed
 * (same repo and file, or same repo and quant), most downloaded first. Hub entries whose size fails the sanity check
 * (a cache written by an older version may hold such) are dropped.
 */
fun mergeCatalogue(seed: List<ModelEntry>, fetched: List<ModelEntry>): List<ModelEntry> {
    val have = seed.flatMap { e -> e.files.map { e.repo.lowercase() + "/" + it.path } }.toHashSet()
    val haveQuant = seed.mapNotNull { e -> e.quant?.let { e.repo.lowercase() + "|" + it } }.toHashSet()
    val extra = fetched.filter { e -> e.files.none { have.contains(e.repo.lowercase() + "/" + it.path) } }
        .filter { e -> e.quant == null || !haveQuant.contains(e.repo.lowercase() + "|" + e.quant) }
        .filter { e -> e.kind != Kind.LLM || HfCatalogueFetcher.plausible(e) }
        .distinctBy { it.id }
        .distinctBy { it.repo.lowercase() + "|" + (it.quant ?: it.files.first().path) }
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
