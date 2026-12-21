package app.maya.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** LM-1, VO-5: the seed list, the Hub fetcher and the RAM tiers. */
class CatalogueTest {
    private val gib = 1024L * 1024 * 1024
    private val mib = 1024L * 1024

    /** Android reports a 4 GB phone as a bit under 4 GiB; both must give the same answer for the Narzo 20. */
    private val narzoRams = listOf(4L * gib, (3.6 * gib).toLong())

    private fun seed(): List<ModelEntry> {
        val f = listOf("src/main/assets/models/seed.json", "app/src/main/assets/models/seed.json").map(::File).first { it.isFile }
        return SeedJson.parse(f.readText())
    }

    private fun List<ModelEntry>.ids() = map { it.id }

    @Test
    fun lm1_narzo20_showsGemma4E2bLitertlmAndBonsai_hides8GbModels() {
        val llm = seed().filter { it.kind == Kind.LLM }
        for (ram in narzoRams) {
            val t = tiers(llm, ram)
            val shown = t.shown.ids()
            assertTrue("Gemma 4 E2B .litertlm shown at $ram", "gemma-4-e2b-litertlm" in shown)
            assertTrue("Bonsai 2 4B shown", "ternary-bonsai-2-4b-q2" in shown)
            assertTrue("Bonsai 2 2B recommended", "ternary-bonsai-2-2b-q2" in t.recommended.ids())
            assertTrue("Bonsai 1.7B recommended", "bonsai-1.7b-q1" in t.recommended.ids())
            for (big in listOf("gemma-4-e4b-litertlm", "lfm2.5-8b-a1b-q4km", "qwen3.5-4b-q4km")) {
                assertTrue("$big hidden", big in t.hidden.ids())
            }
        }
        // the Gemma file itself is 2.48 GB: its published 1,733 MB peak is what decides (else hidden on a real phone)
        val gemma = llm.first { it.id == "gemma-4-e2b-litertlm" }
        assertEquals(2481831936L, gemma.sizeBytes)
        assertEquals(1733L * mib, gemma.memoryNeedBytes)
        assertEquals(Fit.HIDDEN, modelFit(gemma.sizeBytes, (3.6 * gib).toLong()))
    }

    @Test
    fun lm1_eightGigabytePhone_showsTheBigOnes() {
        val t = tiers(seed().filter { it.kind == Kind.LLM }, 8L * gib)
        assertTrue("gemma-4-e4b-litertlm" in t.shown.ids())
        assertTrue("qwen3.5-4b-q4km" in t.recommended.ids())
    }

    @Test
    fun vo5_narzo20_whisperTinyAndSherpaEnglishRecommended() {
        val voice = seed().filter { it.kind == Kind.VOICE }
        assertEquals(3, voice.size)
        for (ram in narzoRams) {
            val t = tiers(voice, ram)
            assertEquals(listOf("whisper-tiny-q5", "sherpa-en-streaming", "whisper-base"), t.recommended.ids())
        }
        val tiny = voice.first { it.id == "whisper-tiny-q5" }
        assertEquals(31L, Math.round(tiny.sizeBytes / mib.toDouble())) // 31 MB
        val sherpa = voice.first { it.id == "sherpa-en-streaming" }
        assertEquals(4, sherpa.files.size)
        assertEquals(73L, Math.round(sherpa.sizeBytes / 1_000_000.0)) // 73 MB
        val base = voice.first { it.id == "whisper-base" }
        assertEquals(141L, base.sizeBytes / mib) // "142 MB" (141.1 MiB)
    }

    @Test
    fun lm1_noPrismOnlyFilesEverShown() {
        val e = ModelEntry("x", "x", Kind.LLM, "prism-ml", "prism-ml/x", files = listOf(ModelFile("x-PTQ1_0.gguf", 100)),
            runtime = runtimeOf("x-PTQ1_0.gguf"))
        assertEquals(Runtime.PRISM_FORK, e.runtime)
        assertTrue(tiers(listOf(e), 16L * gib).hidden.contains(e))
    }

    @Test
    fun lm1_seedIdsUniqueAndSizesPositive() {
        val s = seed()
        assertEquals(s.size, s.map { it.id }.toSet().size)
        assertTrue(s.all { e -> e.files.isNotEmpty() && e.files.all { it.sizeBytes > 0 } })
        assertTrue(s.all { it.publisher in HfApi.ALLOWED_PUBLISHERS || it.kind == Kind.VOICE })
    }

    @Test
    fun lm4_runtimeAndQuantFromFileName() {
        assertEquals("Q4_K_M", quantOf("Qwen3.5-2B-Q4_K_M.gguf"))
        assertEquals("Q2_0", quantOf("Ternary-Bonsai-2-4B-Q2_0.gguf"))
        assertEquals("UD-Q2_K_XL", quantOf("gemma-4-E2B-it-qat-UD-Q2_K_XL.gguf"))
        assertEquals("Q4_0", quantOf("gemma-4-E2B_q4_0-it.gguf"))
        assertEquals("IQ4_XS", quantOf("Model-IQ4_XS.gguf"))
        assertNull(quantOf("gemma-4-E2B-it.litertlm"))
        assertEquals(Runtime.LITERT_LM, runtimeOf("gemma-4-E2B-it.litertlm"))
        assertEquals(Runtime.PRISM_FORK, runtimeOf("Ternary-Bonsai-2-2B-PQ2_0.gguf"))
        assertEquals(Runtime.LLAMA_CPP, runtimeOf("Ternary-Bonsai-2-2B-Q2_0.gguf"))
    }

    @Test
    fun lm1_hubUrls() {
        assertEquals(
            "https://huggingface.co/api/models?author=prism-ml&filter=gguf&sort=downloads&direction=-1&limit=8",
            HfApi.listUrl("prism-ml", "gguf", 8),
        )
        assertEquals("https://huggingface.co/api/models/unsloth/Qwen3.5-2B-GGUF/tree/main?recursive=true", HfApi.treeUrl("unsloth/Qwen3.5-2B-GGUF"))
        assertEquals(
            "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
            HfApi.resolveUrl("litert-community/gemma-4-E2B-it-litert-lm", "main", "gemma-4-E2B-it.litertlm"),
        )
        assertEquals("https://huggingface.co/a/b/resolve/main/dir/a%20b.gguf", HfApi.resolveUrl("a/b", "main", "dir/a b.gguf"))
    }

    private val bonsaiTree = """[
      {"type":"file","path":".gitattributes","size":1866},
      {"type":"file","path":"Ternary-Bonsai-2-4B-PQ2_0.gguf","size":134,"lfs":{"oid":"${"a".repeat(64)}","size":1146465120}},
      {"type":"file","path":"Ternary-Bonsai-2-4B-PTQ1_0.gguf","size":134,"lfs":{"oid":"${"b".repeat(64)}","size":949549920}},
      {"type":"file","path":"Ternary-Bonsai-2-4B-Q2_0.gguf","size":134,"lfs":{"oid":"${"c".repeat(64)}","size":1212103520}},
      {"type":"file","path":"Ternary-Bonsai-2-4B-mmproj-Q8_0.gguf","size":134,"lfs":{"oid":"${"d".repeat(64)}","size":366894624}},
      {"type":"file","path":"Ternary-Bonsai-2-4B-PQ2_0-MTP-Q8_0.gguf","size":134,"lfs":{"oid":"${"e".repeat(64)}","size":1274642176}},
      {"type":"directory","path":"assets"}
    ]"""

    @Test
    fun lm1_treeParsedWithLfsSizesAndHashes() {
        val files = HfApi.parseTree(bonsaiTree)
        assertEquals(6, files.size)
        val q2 = files.first { it.path.endsWith("Q2_0.gguf") && !it.path.contains("PQ") }
        assertEquals(1212103520L, q2.sizeBytes)
        assertEquals("c".repeat(64), q2.sha256)
        assertNull(files.first { it.path == ".gitattributes" }.sha256)
    }

    @Test
    fun lm1_pickFiles_bonsaiKeepsUpstreamQ2_noAddOns() {
        val picked = HfCatalogueFetcher.pickFiles(HfApi.parseTree(bonsaiTree)).map { it.single().path }
        assertEquals(listOf("Ternary-Bonsai-2-4B-Q2_0.gguf"), picked)
    }

    @Test
    fun lm1_pickFiles_unslothKeepsQ4KmAndASmallOne() {
        val files = listOf(
            ModelFile("Qwen3.5-2B-BF16.gguf", 4_000_000_000), ModelFile("Qwen3.5-2B-Q8_0.gguf", 2_000_000_000),
            ModelFile("Qwen3.5-2B-Q4_K_M.gguf", 1_280_835_840), ModelFile("Qwen3.5-2B-UD-IQ2_M.gguf", 800_000_000),
            ModelFile("Qwen3.5-2B-Q4_0.gguf", 1_214_873_856), ModelFile("mmproj-F16.gguf", 600_000_000),
            ModelFile("Qwen3.5-2B-Q4_K_M-00001-of-00002.gguf", 10),
        )
        assertEquals(listOf("Qwen3.5-2B-Q4_K_M.gguf", "Qwen3.5-2B-UD-IQ2_M.gguf"), HfCatalogueFetcher.pickFiles(files).map { it.single().path })
    }

    @Test
    fun lm1_pickFiles_litertKeepsThePhoneCpuBuild() {
        val files = listOf(
            ModelFile("gemma-4-E2B-it-gpu.litertlm", 2386877044), ModelFile("gemma-4-E2B-it-web.litertlm", 2008432640),
            ModelFile("gemma-4-E2B-it.litertlm", 2481831936), ModelFile("gemma-4-E2B-it_Google_Tensor_G5.litertlm", 3206299658),
            ModelFile("gemma-4-E2B-it_NPU_Uncompiled.litertlm", 2614578293), ModelFile("README.md", 17519),
        )
        assertEquals(listOf("gemma-4-E2B-it.litertlm"), HfCatalogueFetcher.pickFiles(files).map { it.single().path })
    }

    @Test
    fun lm1_fetcherAsksOnlyAllowListedPublishers_skipsGated() {
        val asked = ArrayList<String>()
        val http = HttpGet { url ->
            asked.add(url)
            when {
                url.contains("/api/models?author=prism-ml&filter=gguf") ->
                    """[{"id":"prism-ml/Ternary-Bonsai-2-4B-gguf","downloads":900,"gated":false,"tags":["gguf"]},
                        {"id":"prism-ml/secret","downloads":5,"gated":"manual"}]"""
                url.contains("/tree/main") && url.contains("Ternary-Bonsai-2-4B-gguf") -> bonsaiTree
                url.contains("/api/models?") -> "[]"
                else -> throw IOException("unexpected $url")
            }
        }
        val r = HfCatalogueFetcher(http).fetch()
        assertTrue(r.online)
        assertEquals(1, r.entries.size)
        val e = r.entries.single()
        assertEquals("prism-ml/Ternary-Bonsai-2-4B-gguf", e.repo)
        assertEquals("Ternary-Bonsai-2-4B (Q2_0)", e.name)
        assertEquals(1212103520L, e.sizeBytes)
        assertEquals("c".repeat(64), e.files.single().sha256)
        assertFalse(asked.any { it.contains("prism-ml/secret") })
        val authors = asked.filter { it.contains("/api/models?") }.map { it.substringAfter("author=").substringBefore('&') }.toSet()
        assertEquals(HfApi.ALLOWED_PUBLISHERS.toSet(), authors)
        assertTrue(asked.any { it.contains("author=litert-community&filter=litert-lm") })
    }

    @Test
    fun lm1_offline_fetcherSaysSo_andSeedStillListed() {
        val r = HfCatalogueFetcher(HttpGet { throw IOException("offline") }).fetch()
        assertFalse(r.online)
        assertTrue(r.entries.isEmpty())
        val merged = mergeCatalogue(seed(), r.entries)
        assertTrue(tiers(merged.filter { it.kind == Kind.LLM }, 4L * gib).shown.any { it.id == "gemma-4-e2b-litertlm" })
    }

    @Test
    fun lm1_merge_seedWinsOverTheSameFileFromTheHub() {
        val s = seed()
        val dup = HfCatalogueFetcher.entryFor(HfApi.Repo("prism-ml/Ternary-Bonsai-2-4B-gguf", 1, false, emptyList()),
            ModelFile("Ternary-Bonsai-2-4B-Q2_0.gguf", 1212103520))
        val other = HfCatalogueFetcher.entryFor(HfApi.Repo("Qwen/Qwen3-1.7B-GGUF", 50, false, emptyList()),
            ModelFile("Qwen3-1.7B-Q4_K_M.gguf", 1_100_000_000))
        val merged = mergeCatalogue(s, listOf(dup, other))
        assertEquals(s.size + 1, merged.size)
        assertEquals(other.id, merged.last().id)
        assertFalse(merged.last().featured)
    }

    @Test
    fun lm1_cacheRoundTrip() {
        val s = seed()
        val again = SeedJson.parse(SeedJson.write(s))
        assertEquals(s, again)
    }
}
