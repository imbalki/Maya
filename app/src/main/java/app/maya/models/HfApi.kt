package app.maya.models

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * LM-1: the public Hugging Face Hub endpoints the catalogue uses (no token: gated repos are skipped).
 *
 *  - List a publisher's repos: `GET https://huggingface.co/api/models?author=<org>&filter=<gguf|litert-lm>
 *    &sort=downloads&direction=-1&limit=<n>` → `[{id, downloads, gated, private, tags, ...}]`
 *  - List a repo's files with sizes: `GET https://huggingface.co/api/models/<repo>/tree/<rev>?recursive=true` →
 *    `[{type, path, size, lfs: {oid (sha256), size}}]`, files in subfolders included (unsloth keeps big quants in
 *    `Q8_0/…-00001-of-00003.gguf`). Long trees come in pages: the next page's address is in the `Link` header
 *    (`<url>; rel="next"`).
 *  - Download a file: `GET https://huggingface.co/<repo>/resolve/<rev>/<path>` (redirects to the CDN; HTTP Range
 *    works, so an interrupted download resumes, LM-2).
 *
 * Only the publishers in [ALLOWED_PUBLISHERS] are asked: most GGUF repos on the Hub are copies or fine-tunes of
 * unknown quality.
 */
object HfApi {
    const val BASE = "https://huggingface.co"

    /** LM-1: the curated allow-list (PrismML publishes as prism-ml on the Hub). */
    val ALLOWED_PUBLISHERS = listOf(
        "google", "litert-community", "ggml-org", "unsloth", "prism-ml", "Qwen", "LiquidAI", "openbmb",
    )

    /** Publishers whose repos hold `.litertlm` files (asked with the litert-lm filter as well as gguf). */
    val LITERT_PUBLISHERS = setOf("google", "litert-community")

    fun listUrl(author: String, filter: String, limit: Int = 15): String =
        "$BASE/api/models?author=${enc(author)}&filter=${enc(filter)}&sort=downloads&direction=-1&limit=$limit"

    /** LM-1: the whole tree, subfolders included. */
    fun treeUrl(repo: String, revision: String = "main"): String =
        "$BASE/api/models/$repo/tree/${enc(revision)}?recursive=true"

    /** At most this many tree pages are read (a page is up to 1,000 files). */
    const val MAX_TREE_PAGES = 10

    /** LM-1: every file of a repo, following the `Link: <…>; rel="next"` pages. */
    fun fetchTree(http: HttpGet, repo: String, revision: String = "main"): List<ModelFile> {
        val out = ArrayList<ModelFile>()
        var url: String? = treeUrl(repo, revision)
        var pages = 0
        while (url != null && pages < MAX_TREE_PAGES) {
            val page = http.getPage(url)
            out.addAll(parseTree(page.body))
            url = page.next
            pages++
        }
        return out
    }

    private val NEXT = Regex("""<([^>]+)>\s*;\s*rel="?next"?""")

    /** The next page's address from a `Link` header, made absolute; null when there is none. */
    fun nextLink(linkHeader: String?): String? {
        if (linkHeader.isNullOrBlank()) return null
        val u = NEXT.find(linkHeader)?.groupValues?.get(1) ?: return null
        return if (u.startsWith("/")) BASE + u else u.takeIf { it.startsWith("$BASE/") }
    }

    fun resolveUrl(repo: String, revision: String, path: String): String =
        "$BASE/$repo/resolve/${enc(revision)}/" + path.split('/').joinToString("/") { enc(it) }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** A repo from a list answer; [pipelineTag] is the Hub's task (text-generation, automatic-speech-recognition…). */
    data class Repo(
        val id: String,
        val downloads: Long,
        val gated: Boolean,
        val tags: List<String>,
        val pipelineTag: String? = null,
    )

    /** Parses a list answer; gated and private repos are left out (they need a sign-in). */
    fun parseList(body: String): List<Repo> {
        val arr = JSONArray(body)
        val out = ArrayList<Repo>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").ifEmpty { o.optString("modelId") }
            if (id.isEmpty() || !id.contains('/')) continue
            // gated is false, or a string such as "auto"/"manual" when it is gated
            val gatedVal = o.opt("gated")
            val gated = gatedVal != null && gatedVal != JSONObject.NULL && gatedVal != false && gatedVal != "false"
            if (gated || o.optBoolean("private", false)) continue
            val tags = o.optJSONArray("tags")?.let { t -> (0 until t.length()).map { t.optString(it) } } ?: emptyList()
            val task = o.optString("pipeline_tag").takeIf { it.isNotEmpty() && it != "null" }
            out.add(Repo(id, o.optLong("downloads", 0), gated, tags, task))
        }
        return out
    }

    /** Parses a tree answer into files (folders left out); the sha256 is the LFS id when the file is in LFS. */
    fun parseTree(body: String): List<ModelFile> {
        val arr = JSONArray(body)
        val out = ArrayList<ModelFile>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("type") != "file") continue
            val lfs = o.optJSONObject("lfs")
            val size = lfs?.optLong("size", -1)?.takeIf { it >= 0 } ?: o.optLong("size", 0)
            val sha = lfs?.optString("oid")?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
            out.add(ModelFile(o.optString("path"), size, sha))
        }
        return out
    }
}
