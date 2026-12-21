package app.maya.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Fixes from phone test 4 (Narzo 20, Android 11, build 55ee899): LM-1, LM-2, LM-3, LM-5. */
class PhoneTest4FixesTest {
    private val gb = 1_000_000_000L

    private fun hub(repo: String, file: String, size: Long, kind: Kind = Kind.LLM) = ModelEntry(
        id = (repo + "/" + file).lowercase().replace(Regex("[^a-z0-9]+"), "-"),
        name = repo.substringAfter('/'),
        kind = kind,
        publisher = repo.substringBefore('/'),
        repo = repo,
        files = listOf(ModelFile(file, size)),
        runtime = runtimeOf(file),
    )

    // ---- LM-1: cached Hub entries go through the same filters as a fresh fetch

    @Test
    fun lm1_cachedModelsMovedRow_isDropped() {
        assertFalse(HfCatalogueFetcher.keepCached(hub("unsloth/models-moved", "Qwen3-4B-Q4_K_M.gguf", 2 * gb)))
        assertFalse(HfCatalogueFetcher.keepCached(hub("someone/Old-Deprecated", "x-Q4_K_M.gguf", 2 * gb)))
    }

    @Test
    fun lm1_cachedHelperSpeechAndTinyFiles_areDropped() {
        assertFalse(HfCatalogueFetcher.keepCached(hub("unsloth/gemma-3n-E2B-it-GGUF", "mmproj-F16.gguf", 900_000_000)))
        assertFalse(HfCatalogueFetcher.keepCached(hub("ggml-org/whisper-large-GGUF", "whisper-Q4_K_M.gguf", gb)))
        assertFalse(HfCatalogueFetcher.keepCached(hub("unsloth/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf", 20_000_000)))
        assertFalse(HfCatalogueFetcher.keepCached(hub("unsloth/Qwen3-4B-GGUF", "Qwen3-4B-F16.gguf", 8 * gb)))
        // 30B named, 1 GB file: a wrong size, never the model
        assertFalse(HfCatalogueFetcher.keepCached(hub("unsloth/Qwen3-30B-A3B-GGUF", "Qwen3-30B-A3B-Q4_K_M.gguf", gb)))
    }

    @Test
    fun lm1_cachedRealChatModel_isKept_andVoiceUntouched() {
        assertTrue(HfCatalogueFetcher.keepCached(hub("unsloth/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf", 2_500_000_000)))
        assertTrue(HfCatalogueFetcher.keepCached(hub("litert-community/gemma-4-E2B-it-litert-lm", "gemma-4-E2B-it.litertlm", 2_600_000_000)))
        assertTrue(HfCatalogueFetcher.keepCached(hub("x/whisper-tiny", "ggml-tiny.bin", 31_000_000, Kind.VOICE)))
    }

    @Test
    fun lm1_cacheRoundTrip_thenFilter_dropsOnlyTheBadRow() {
        val good = hub("unsloth/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf", 2_500_000_000)
        val bad = hub("unsloth/models-moved", "readme-Q4_K_M.gguf", 2 * gb)
        val back = SeedJson.parse(SeedJson.write(listOf(good, bad))).filter { HfCatalogueFetcher.keepCached(it) }
        assertEquals(listOf(good.id), back.map { it.id })
    }

    // ---- LM-3: plain words for a failed start

    @Test
    fun lm3_prootEnvMissing_saysLinuxIsNotSetUp_notDownload() {
        val raw = "proot error: '/usr/bin/env' not found (root = /data/user/0/app.maya/files/linux/alpine)"
        val s = EngineErrors.plain(EngineStage.ENGINE_DOWNLOAD, raw)
        assertTrue(s, s.contains("Linux isn't set up"))
        assertFalse(s, s.contains("couldn't be downloaded"))
        assertFalse(s, s.contains("proot"))
    }

    @Test
    fun lm3_networkChecksumSpaceLock_mapToPlainWords() {
        assertTrue(EngineErrors.plain(EngineStage.ENGINE_DOWNLOAD, "Download failed: curl: (6) Could not resolve host: github.com")
            .contains("couldn't reach the download server"))
        assertTrue(EngineErrors.plain(EngineStage.LINUX_SETUP, "ERROR: unable to select packages: temporary error (try again later)")
            .startsWith("Maya's Linux couldn't be set up"))
        assertTrue(EngineErrors.plain(EngineStage.ENGINE_DOWNLOAD, "The download didn't match its checksum. Try again.")
            .contains("damaged"))
        assertTrue(EngineErrors.plain(EngineStage.ENGINE_DOWNLOAD, "tar: write error: No space left on device")
            .contains("ran out of storage"))
        assertTrue(EngineErrors.plain(EngineStage.LINUX_SETUP, "ERROR: Unable to lock database: temporary error")
            .contains("another install"))
        assertTrue(EngineErrors.plain(EngineStage.ENGINE_DOWNLOAD, "Couldn't unpack the engine.")
            .contains("downloaded but couldn't be put in place"))
    }

    @Test
    fun lm3_unknownError_keepsStageAndLastLine() {
        assertEquals("The engine didn't start: boom", EngineErrors.plain(EngineStage.ENGINE_START, "first\nboom\n"))
        assertEquals("The engine couldn't be downloaded.", EngineErrors.plain(EngineStage.ENGINE_DOWNLOAD, null))
    }

    // ---- LM-2: delete asks first and says what it frees (the engine's cache included)

    @Test
    fun lm2_deleteQuestion_namesModelAndSize() {
        assertEquals("Delete Gemma 4 E2B? This frees 3.4 GB.", ModelText.deleteQuestion("Gemma 4 E2B", 3_400_000_000))
        assertEquals("Delete Bonsai? This frees 250 MB.", ModelText.deleteQuestion("Bonsai", 250_000_000))
    }

    @Test
    fun lm2_bytesInFolder_countsEngineCache_andDeleteRemovesIt() {
        val root = Files.createTempDirectory("maya-del").toFile()
        val d = ModelDownloader(root)
        val e = hub("litert-community/gemma-4-E2B-it-litert-lm", "gemma-4-E2B-it.litertlm", 1000)
        val dir = d.dir(e).also { it.mkdirs() }
        File(dir, "gemma-4-E2B-it.litertlm").writeBytes(ByteArray(1000))
        File(dir, "gemma-4-E2B-it.litertlm.xnnpack_cache").writeBytes(ByteArray(788))
        assertEquals(1788L, d.bytesInFolder(e))
        assertTrue(d.isDownloaded(e))
        assertTrue(d.delete(e))
        assertFalse(dir.exists())
        assertFalse(d.isDownloaded(e))
        assertEquals(0L, d.bytesInFolder(e))
        root.deleteRecursively()
    }

    // ---- LM-5: "Try it"

    @Test
    fun lm5_streamPiece_readsDeltaContent_andEnd() {
        assertEquals("Hel", LocalServerArgs.streamPiece("""data: {"choices":[{"index":0,"delta":{"content":"Hel"}}]}"""))
        assertEquals("", LocalServerArgs.streamPiece("""data: {"choices":[{"index":0,"delta":{"role":"assistant"}}]}"""))
        assertEquals("", LocalServerArgs.streamPiece("""data: {"choices":[{"index":0,"delta":{"content":null}}]}"""))
        assertEquals("", LocalServerArgs.streamPiece(""))
        assertEquals("", LocalServerArgs.streamPiece(": keep-alive"))
        assertNull(LocalServerArgs.streamPiece("data: [DONE]"))
    }

    @Test
    fun lm5_askRequest_isStreamedOneUserMessage() {
        val o = org.json.JSONObject(LocalServerArgs.askRequest("bonsai", "Hi there"))
        assertTrue(o.getBoolean("stream"))
        assertEquals("bonsai", o.getString("model"))
        val m = o.getJSONArray("messages")
        assertEquals("Hi there", m.getJSONObject(m.length() - 1).getString("content"))
    }

    @Test
    fun lm5_speed_fromFirstWord() {
        assertEquals(5, LocalServerArgs.words("  one two\nthree  four five "))
        // 11 words, first at 1.0 s, last at 3.0 s: 10 more words in 2 s
        assertEquals(5.0, LocalServerArgs.wordsPerSecond(11, 1000, 3000), 1e-9)
        assertEquals(0.0, LocalServerArgs.wordsPerSecond(1, 1000, 3000), 1e-9)
        assertEquals(0.0, LocalServerArgs.wordsPerSecond(5, 3000, 3000), 1e-9)
        assertEquals("First word after 1.4 s · 6.2 words a second", LocalServerArgs.tryLine(1400, 6.2))
    }
}
