package app.maya.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/**
 * LM-1 phone-test 2 fixes: the Hub catalogue showed sizes far too small (subfolders not read, split files counted as
 * one, helper files taken for the model), non-chat models under Chat models, and the same model twice. Trees below
 * are shaped like the real Hub answers (2026-12-21).
 */
class CatalogueHubFixTest {
    private val gb = 1_000_000_000L

    private fun file(path: String, size: Long) = """{"type":"file","path":"$path","size":134,"lfs":{"oid":"${"a".repeat(64)}","size":$size}}"""

    private fun dir(path: String) = """{"type":"directory","path":"$path"}"""

    /** unsloth keeps big quants in subfolders, split in parts. */
    private val unslothBigTree = "[" + listOf(
        dir("Q4_K_M"), dir("Q8_0"),
        file("Q4_K_M/gpt-oss-120b-Q4_K_M-00001-of-00002.gguf", 49_630_904_192),
        file("Q4_K_M/gpt-oss-120b-Q4_K_M-00002-of-00002.gguf", 13_137_819_360),
        file("Q8_0/gpt-oss-120b-Q8_0-00001-of-00002.gguf", 49_607_357_152),
        file("Q8_0/gpt-oss-120b-Q8_0-00002-of-00002.gguf", 13_779_990_368),
        file("gpt-oss-120b-F16.gguf", 65_369_017_728),
        """{"type":"file","path":"README.md","size":8644}""",
    ).joinToString(",") + "]"

    @Test
    fun lm1_recursiveTree_shardsSummedAndOrdered() {
        val files = HfApi.parseTree(unslothBigTree)
        val picked = HfCatalogueFetcher.pickFiles(files, HfCatalogueFetcher.paramsOf("unsloth/gpt-oss-120b-GGUF"))
        val main = picked.first()
        assertEquals(
            listOf("Q4_K_M/gpt-oss-120b-Q4_K_M-00001-of-00002.gguf", "Q4_K_M/gpt-oss-120b-Q4_K_M-00002-of-00002.gguf"),
            main.map { it.path },
        )
        val e = HfCatalogueFetcher.entryFor(HfApi.Repo("unsloth/gpt-oss-120b-GGUF", 9, false, emptyList(), "text-generation"), main)
        assertEquals(62_768_723_552L, e.sizeBytes)
        assertEquals("Q4_K_M", e.quant)
        assertEquals("gpt-oss-120b (Q4_K_M)", e.name)
        assertEquals(2, e.files.size)
        // no F16 offered; each quant only once
        assertTrue(picked.none { u -> u.any { it.path.contains("F16") } })
        assertEquals(picked.size, picked.map { quantOf(it.first().path) }.toSet().size)
    }

    @Test
    fun lm1_splitModelWithAMissingPart_isDropped() {
        val files = listOf(
            ModelFile("Q8_0/m-30B-Q8_0-00001-of-00003.gguf", 12 * gb), ModelFile("Q8_0/m-30B-Q8_0-00003-of-00003.gguf", 9 * gb),
        )
        assertTrue(HfCatalogueFetcher.pickFiles(files, 30 * gb).isEmpty())
    }

    @Test
    fun lm1_treeUrl_isRecursive_andPagesAreFollowed() {
        assertTrue(HfApi.treeUrl("a/b").endsWith("/tree/main?recursive=true"))
        val page2 = "https://huggingface.co/api/models/a/b/tree/main?recursive=true&cursor=xyz"
        val asked = ArrayList<String>()
        val http = object : HttpGet {
            override fun get(url: String): String = throw IOException("pages only")
            override fun getPage(url: String): Page {
                asked.add(url)
                return if (url == HfApi.treeUrl("a/b")) Page("[" + file("one.gguf", 1) + "]", page2)
                else Page("[" + file("sub/two.gguf", 2) + "]")
            }
        }
        assertEquals(listOf("one.gguf", "sub/two.gguf"), HfApi.fetchTree(http, "a/b").map { it.path })
        assertEquals(2, asked.size)
        assertEquals(page2, HfApi.nextLink("<$page2>; rel=\"next\""))
        assertEquals("https://huggingface.co/api/x?cursor=1", HfApi.nextLink("</api/x?cursor=1>; rel=\"next\""))
        assertNull(HfApi.nextLink(null))
        assertNull(HfApi.nextLink("<https://elsewhere.example/x>; rel=\"next\""))
    }

    @Test
    fun lm1_helperFilesIgnored_mmprojDraftTokenizerVocoder() {
        // ggml-org/gpt-oss-120b-GGUF: the 849 MB EAGLE draft was shown as the model
        val ggml = listOf(
            ModelFile("eagle3-gpt-oss-120b-BF16.gguf", 1_586_786_496), ModelFile("eagle3-gpt-oss-120b-Q8_0.gguf", 849_103_296),
            ModelFile("gpt-oss-120b-MXFP4.gguf", 63_387_346_208),
        )
        assertEquals(listOf("gpt-oss-120b-MXFP4.gguf"), HfCatalogueFetcher.pickFiles(ggml, 120 * gb).map { it.single().path })
        // Nemotron 30B: MTP, DFlash and DSpark helpers next to the real Q4_0
        val nemo = listOf(
            ModelFile("NVIDIA-Nemotron-3.5-Lightning-30B-A3B-Q4_0.gguf", 18_898_091_616),
            ModelFile("dflash-NVIDIA-Nemotron-3.5-Lightning-30B-A3B-NVFP4.gguf", 1_185_033_472),
            ModelFile("dspark-NVIDIA-Nemotron-3.5-Lightning-30B-A3B-NVFP4.gguf", 1_357_001_280),
            ModelFile("mtp-NVIDIA-Nemotron-3.5-Lightning-30B-A3B-Q4_0.gguf", 1_155_907_552),
        )
        val p = HfCatalogueFetcher.paramsOf("ggml-org/NVIDIA-Nemotron-3.5-Lightning-30B-A3B-GGUF")
        assertEquals(30 * gb, p)
        assertEquals(listOf("NVIDIA-Nemotron-3.5-Lightning-30B-A3B-Q4_0.gguf"), HfCatalogueFetcher.pickFiles(nemo, p).map { it.single().path })
        // Bonsai 27B: a 1.8 GB DSpark draft and mmproj files beside the 3.8 GB Q1_0
        val bonsai = listOf(
            ModelFile("Bonsai-27B-Q1_0.gguf", 3_803_452_480), ModelFile("Bonsai-27B-dspark-Q4_1.gguf", 1_787_468_768),
            ModelFile("Bonsai-27B-mmproj-Q8_0.gguf", 629_246_880), ModelFile("Bonsai-27B-F16.gguf", 53_808_280_640),
        )
        assertEquals(listOf("Bonsai-27B-Q1_0.gguf"), HfCatalogueFetcher.pickFiles(bonsai, 27 * gb).map { it.single().path })
        // an audio model's tokenizer and vocoder are not "a smaller version"
        val audio = listOf(
            ModelFile("LFM2.5-Audio-1.5B-Q4_0.gguf", 695_750_880), ModelFile("tokenizer-LFM2.5-Audio-1.5B-Q4_0.gguf", 50_546_112),
            ModelFile("vocoder-LFM2.5-Audio-1.5B-Q4_0.gguf", 108_986_560), ModelFile("mmproj-LFM2.5-Audio-1.5B-Q4_0.gguf", 219_511_136),
        )
        assertEquals(listOf("LFM2.5-Audio-1.5B-Q4_0.gguf"), HfCatalogueFetcher.pickFiles(audio).map { it.single().path })
    }

    @Test
    fun lm1_tooSmallForItsParameterCount_isRejected() {
        assertEquals(120 * gb, HfCatalogueFetcher.paramsOf("unsloth/gpt-oss-120b-GGUF"))
        assertEquals(35 * gb, HfCatalogueFetcher.paramsOf("openbmb/MiniCPM-V-4.7-35B-A3B-gguf"))
        assertEquals(1_700_000_000L, HfCatalogueFetcher.paramsOf("prism-ml/Bonsai-1.7B-gguf"))
        assertEquals(1_200_000_000L, HfCatalogueFetcher.paramsOf("LiquidAI/LFM2.5-1.2B-Instruct-GGUF"))
        assertNull(HfCatalogueFetcher.paramsOf("unsloth/gemma-4-E2B-it-qat-mobile-GGUF"))
        // a 237 MB file can't be a 35B model, whatever it's called
        val odd = listOf(ModelFile("MiniCPM-V-4_7-35B-A3B-Q4_K_M.gguf", 237_000_000))
        assertTrue(HfCatalogueFetcher.pickFiles(odd, 35 * gb).isEmpty())
        assertFalse(HfCatalogueFetcher.plausibleSize(921_000_000, 20 * gb))
        assertTrue(HfCatalogueFetcher.plausibleSize(248_302_272, 1_700_000_000)) // 1-bit Bonsai 1.7B still fits
        assertFalse(HfCatalogueFetcher.plausibleSize(0, null))
        // an old cache with a too-small entry: dropped when merged
        val bad = HfCatalogueFetcher.entryFor(HfApi.Repo("ggml-org/gpt-oss-20b-GGUF", 99, false, emptyList()),
            ModelFile("gpt-oss-20b-Q4_0.gguf", 921_000_000))
        assertTrue(mergeCatalogue(emptyList(), listOf(bad)).isEmpty())
    }

    @Test
    fun lm1_nonChatRepos_excluded() {
        fun repo(id: String, task: String?, vararg tags: String) = HfApi.Repo(id, 1, false, tags.toList(), task)
        assertFalse(HfCatalogueFetcher.isChatRepo(repo("ggml-org/parakeet-tdt-0.6b-v3-GGUF", "automatic-speech-recognition")))
        assertFalse(HfCatalogueFetcher.isChatRepo(repo("ggml-org/madlad400-3b-mt-GGUF", "translation")))
        assertFalse(HfCatalogueFetcher.isChatRepo(repo("ggml-org/madlad400-7b-mt-GGUF", null, "gguf", "translation")))
        assertFalse(HfCatalogueFetcher.isChatRepo(repo("unsloth/embeddinggemma-300m-GGUF", "sentence-similarity")))
        assertFalse(HfCatalogueFetcher.isChatRepo(repo("LiquidAI/LFM2.5-Audio-1.5B-GGUF", null, "gguf", "liquid")))
        assertFalse(HfCatalogueFetcher.isChatRepo(repo("LiquidAI/LFM3-Audio-2B-GGUF", "any-to-any")))
        assertTrue(HfCatalogueFetcher.isChatRepo(repo("unsloth/Qwen3.5-2B-GGUF", "image-text-to-text", "gguf")))
        assertTrue(HfCatalogueFetcher.isChatRepo(repo("prism-ml/Bonsai-1.7B-gguf", "text-generation")))
        assertTrue(HfCatalogueFetcher.isChatRepo(repo("Qwen/Qwen3-1.7B-GGUF", null, "gguf", "base_model:finetune:Qwen/Qwen3-1.7B")))

        // and the fetcher never even reads the tree of a non-chat repo
        val asked = ArrayList<String>()
        val http = HttpGet { url ->
            asked.add(url)
            when {
                url.contains("author=ggml-org&filter=gguf") ->
                    """[{"id":"ggml-org/parakeet-tdt-0.6b-v3-GGUF","downloads":5,"pipeline_tag":"automatic-speech-recognition","tags":["gguf"]},
                        {"id":"ggml-org/Qwen3-1.7B-GGUF","downloads":4,"pipeline_tag":"text-generation","tags":["gguf"]}]"""
                url.contains("Qwen3-1.7B-GGUF/tree/main") -> "[" + file("Qwen3-1.7B-Q4_K_M.gguf", 1_100_000_000) + "]"
                url.contains("/api/models?") -> "[]"
                else -> throw IOException("unexpected $url")
            }
        }
        val r = HfCatalogueFetcher(http).fetch()
        assertEquals(listOf("ggml-org/Qwen3-1.7B-GGUF"), r.entries.map { it.repo })
        assertFalse(asked.any { it.contains("parakeet") })
        assertEquals(HfApi.Repo("x/y", 0, false, emptyList(), "text-generation"),
            HfApi.parseList("""[{"id":"x/y","pipeline_tag":"text-generation"}]""").single())
    }

    @Test
    fun lm1_duplicates_collapsedToOneRowPerRepoAndQuant() {
        // MiniCPM-V keeps the same quants again under thinking/: one row each, the top-level file wins
        val files = listOf(
            ModelFile("MiniCPM-V-4_7-1B-Q4_K_M.gguf", 672_003_680), ModelFile("thinking/MiniCPM-V-4_7-1B-Q4_K_M-thinking.gguf", 672_003_680),
            ModelFile("MiniCPM-V-4_7-1B-IQ3_XS.gguf", 552_267_168), ModelFile("thinking/MiniCPM-V-4_7-1B-IQ3_XS-thinking.gguf", 552_267_168),
            ModelFile("dspark-MiniCPM-V-4_7-1B-F16.gguf", 438_065_792),
        )
        val picked = HfCatalogueFetcher.pickFiles(files, gb).map { it.single().path }
        assertEquals(listOf("MiniCPM-V-4_7-1B-Q4_K_M.gguf", "MiniCPM-V-4_7-1B-IQ3_XS.gguf"), picked)

        // the fetcher keeps one row per repo and quant, even if a list names the same repo twice
        val repo = HfApi.Repo("openbmb/MiniCPM-V-4.7-1B-gguf", 7, false, emptyList(), "image-text-to-text")
        val a = HfCatalogueFetcher.entryFor(repo, ModelFile("MiniCPM-V-4_7-1B-Q4_K_M.gguf", 672_003_680))
        val b = HfCatalogueFetcher.entryFor(repo, ModelFile("thinking/MiniCPM-V-4_7-1B-Q4_K_M-thinking.gguf", 672_003_680))
        assertEquals(1, mergeCatalogue(emptyList(), listOf(a, b)).size)

        // a Hub row for a seed model's repo and quant is not shown again
        val seedGemma = HfCatalogueFetcher.entryFor(HfApi.Repo("unsloth/gemma-4-E2B-it-qat-mobile-GGUF", 1, false, emptyList()),
            ModelFile("Q2/gemma-4-E2B-it-qat-UD-Q2_K_XL.gguf", 2_186_186_784))
        val s = seed()
        assertEquals(s.size, mergeCatalogue(s, listOf(seedGemma)).size)
    }

    @Test
    fun lm1_gemma4E2b_twoEngines_twoNamedRows() {
        val llm = seed().filter { it.kind == Kind.LLM }
        val lite = llm.first { it.id == "gemma-4-e2b-litertlm" }
        val gguf = llm.first { it.id == "gemma-4-e2b-gguf-mobile" }
        assertEquals(Runtime.LITERT_LM, lite.runtime)
        assertEquals(Runtime.LLAMA_CPP, gguf.runtime)
        assertTrue(lite.name.contains("LiteRT"))
        assertTrue(gguf.name.contains("llama.cpp"))
        val hubLite = HfCatalogueFetcher.entryFor(HfApi.Repo("litert-community/gemma-4-E2B-it-litert-lm", 1, false, emptyList()),
            ModelFile("gemma-4-E2B-it.litertlm", 2_481_831_936))
        assertEquals("gemma-4-E2B-it (LiteRT)", hubLite.name)
    }

    @Test
    fun lm1_seed_passesTheSameChecks() {
        val s = seed()
        for (e in s.filter { it.kind == Kind.LLM }) {
            assertTrue("${e.id} size plausible", HfCatalogueFetcher.plausible(e))
            assertTrue("${e.id} is a chat repo", HfCatalogueFetcher.isChatRepo(HfApi.Repo(e.repo, 0, false, emptyList())))
            assertTrue("${e.id} no helper file", HfCatalogueFetcher.pickFiles(e.files).isNotEmpty())
        }
        assertEquals(s.size, s.map { it.repo.lowercase() + "|" + (it.quant ?: it.files.first().path) }.toSet().size)
    }

    private fun seed(): List<ModelEntry> {
        val f = listOf("src/main/assets/models/seed.json", "app/src/main/assets/models/seed.json").map(::File).first { it.isFile }
        return SeedJson.parse(f.readText())
    }

    @Test
    fun lm1_phoneTest3_movedRepoAndStubFilesLeftOut() {
        assertFalse(HfCatalogueFetcher.isChatRepo(HfApi.Repo("prism-ml/models-moved", 10, false, emptyList())))
        assertFalse(HfCatalogueFetcher.isChatRepo(HfApi.Repo("unsloth/deprecated-qwen", 10, false, emptyList())))
        assertTrue(HfCatalogueFetcher.isChatRepo(HfApi.Repo("unsloth/Qwen3.5-2B-GGUF", 10, false, emptyList())))
        // a 1 MB "model" is a stub
        assertFalse(HfCatalogueFetcher.plausibleSize(1_048_576, null))
        assertTrue(HfCatalogueFetcher.plausibleSize(229_000_000, 350_000_000))
    }
}
