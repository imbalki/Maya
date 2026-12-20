package app.maya.models

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** LM-2: download with progress, resume, checksum, cancel and delete. */
class ModelDownloaderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val data = ByteArray(3 * 1024 * 1024 + 123) { (it * 31 % 251).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    /** Serves [data] at /m.gguf, honouring Range unless [ignoreRange]. */
    private fun server(ignoreRange: Boolean = false) = TestHttpServer { r ->
        val range = r.headers["range"]
        if (range != null && !ignoreRange) {
            val from = range.removePrefix("bytes=").substringBefore('-').toInt()
            if (from >= data.size) TestHttpServer.Response(416)
            else TestHttpServer.Response(206, data.copyOfRange(from, data.size),
                mapOf("Content-Range" to "bytes $from-${data.size - 1}/${data.size}"))
        } else TestHttpServer.Response(200, data)
    }

    private fun entry(hash: String? = sha) = ModelEntry(
        id = "test/m", name = "M", kind = Kind.LLM, publisher = "test", repo = "test/m",
        files = listOf(ModelFile("m.gguf", data.size.toLong(), hash)), runtime = Runtime.LLAMA_CPP,
    )

    private fun downloader(s: TestHttpServer) = ModelDownloader(tmp.root) { _, f -> s.base + "/" + f.path }

    @Test
    fun lm2_downloadsWithProgress_checksSha_andNamesTheFileOnlyWhenComplete() {
        server().use { s ->
            val d = downloader(s)
            val e = entry()
            assertFalse(d.isDownloaded(e))
            val seen = ArrayList<Long>()
            d.download(e, { done, total -> seen.add(done); assertEquals(data.size.toLong(), total) })
            assertTrue(d.isDownloaded(e))
            assertArrayEquals(data, d.file(e, e.files[0]).readBytes())
            assertFalse(File(d.dir(e), "m.gguf.part").exists())
            assertEquals(data.size.toLong(), seen.last())
            assertTrue("progress reported along the way", seen.size >= 3)
        }
    }

    @Test
    fun lm2_resumesAPartialDownloadWithRange() {
        server().use { s ->
            val d = downloader(s)
            val e = entry()
            d.dir(e).mkdirs()
            File(d.dir(e), "m.gguf.part").writeBytes(data.copyOfRange(0, 1_000_000))
            d.download(e)
            assertEquals("bytes=1000000-", s.requests.single().headers["range"])
            assertArrayEquals(data, d.file(e, e.files[0]).readBytes())
        }
    }

    @Test
    fun lm2_serverWithoutRange_startsAgainCleanly() {
        server(ignoreRange = true).use { s ->
            val d = downloader(s)
            val e = entry()
            d.dir(e).mkdirs()
            File(d.dir(e), "m.gguf.part").writeBytes(ByteArray(5000))
            d.download(e)
            assertArrayEquals(data, d.file(e, e.files[0]).readBytes())
        }
    }

    @Test
    fun lm2_damagedFile_isDeletedAndReported() {
        server().use { s ->
            val d = downloader(s)
            val e = entry(hash = "0".repeat(64))
            try {
                d.download(e)
                fail("expected a checksum error")
            } catch (x: IOException) {
                assertTrue(x.message!!.contains("damaged"))
            }
            assertFalse(d.isDownloaded(e))
            assertEquals(0L, d.bytesOnPhone(e))
        }
    }

    @Test
    fun lm2_cancel_keepsThePartForLater() {
        server().use { s ->
            val d = downloader(s)
            val e = entry()
            val cancel = AtomicBoolean(false)
            try {
                d.download(e, { done, _ -> if (done >= 1 shl 20) cancel.set(true) }, cancel)
                fail("expected DownloadCancelled")
            } catch (x: DownloadCancelled) {
            }
            val part = File(d.dir(e), "m.gguf.part")
            assertTrue(part.length() in 1..data.size - 1)
            d.download(e) // and it finishes from there
            assertArrayEquals(data, d.file(e, e.files[0]).readBytes())
        }
    }

    @Test
    fun lm2_planShowsSizeAndMemoryFirst_thenDeleteRemovesEverything() {
        server().use { s ->
            val d = downloader(s)
            val e = entry()
            val gib = 1024L * 1024 * 1024
            val p = d.plan(e, freeDiskBytes = 10L * gib, totalRamBytes = 4L * gib)
            assertEquals(data.size.toLong(), p.downloadBytes)
            assertEquals(data.size.toLong(), p.memoryNeedBytes)
            assertEquals(Fit.RECOMMENDED, p.fit)
            assertTrue(p.enoughSpace)
            assertFalse(d.plan(e, freeDiskBytes = data.size.toLong(), totalRamBytes = 4L * gib).enoughSpace) // needs +10%
            d.download(e)
            assertEquals(0L, d.plan(e, 0, 4L * gib).downloadBytes)
            assertTrue(d.delete(e))
            assertFalse(d.dir(e).exists())
        }
    }

    @Test
    fun lm2_multiFileVoiceModel() {
        val a = ByteArray(1000) { 1 }
        val b = ByteArray(2000) { 2 }
        TestHttpServer { r -> TestHttpServer.Response(200, if (r.path.endsWith("a.onnx")) a else b) }.use { s ->
            val e = ModelEntry("v", "V", Kind.VOICE, "x", "x/v", files = listOf(ModelFile("a.onnx", 1000), ModelFile("tokens.txt", 2000)),
                runtime = Runtime.SHERPA_ONNX)
            val d = downloader(s)
            d.download(e)
            assertTrue(d.isDownloaded(e))
            assertEquals(3000L, d.bytesOnPhone(e))
        }
    }
}
