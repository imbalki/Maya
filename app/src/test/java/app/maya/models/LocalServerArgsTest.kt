package app.maya.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** LM-3: the built-in server's command line and what it reads back; LM-5: speed and memory figures. */
class LocalServerArgsTest {
    private val gib = 1024L * 1024 * 1024

    @Test
    fun lm3_contextAndThreadsForThePhone() {
        assertEquals(2048, LocalServerArgs.contextFor((3.6 * gib).toLong()))
        assertEquals(4096, LocalServerArgs.contextFor(8L * gib - 1))
        assertEquals(8192, LocalServerArgs.contextFor(12L * gib))
        assertEquals(4, LocalServerArgs.threadsFor(8))
        assertEquals(2, LocalServerArgs.threadsFor(2))
    }

    @Test
    fun lm3_commandRunsLlamaServerOnLoopbackOnly_throughTheSystemLoader() {
        val cmd = LocalServerArgs.command(File("/e"), File("/m/x.gguf"), "bonsai", 8773, 2048, 4, smallPhone = true)
        assertEquals("/system/bin/linker64", cmd[0])
        assertEquals("/e/bin/llama-server", cmd[1])
        fun arg(k: String) = cmd[cmd.indexOf(k) + 1]
        assertEquals("127.0.0.1", arg("--host"))
        assertEquals("8773", arg("--port"))
        assertEquals("/m/x.gguf", arg("-m"))
        assertEquals("bonsai", arg("--alias"))
        assertEquals("2048", arg("-c"))
        assertEquals("0", arg("-ngl"))
        assertEquals("q8_0", arg("--cache-type-k"))
        assertTrue("--jinja" in cmd) // tool-call templates for agents
        assertFalse("no key on the command line", cmd.any { it.contains("api-key") })
        assertFalse("--cache-type-k" in LocalServerArgs.command(File("/e"), File("/m"), "a", 1, 1, 1, smallPhone = false))
    }

    @Test
    fun lm5_speedAnswerAndPeakMemoryRead() {
        val answer = """{"choices":[{"message":{"role":"assistant","content":"A phone."}}],
            "timings":{"prompt_per_second":40.1,"predicted_per_second":3.42}}"""
        assertEquals(3.42, LocalServerArgs.tokensPerSecond(answer), 1e-9)
        assertEquals("A phone.", LocalServerArgs.answerText(answer))
        assertEquals(0.0, LocalServerArgs.tokensPerSecond("not json"), 0.0)
        val status = "Name:\tllama-server\nVmPeak:\t 2000000 kB\nVmHWM:\t  912345 kB\nVmRSS:\t 800000 kB\n"
        assertEquals(912345L * 1024, LocalServerArgs.peakMemoryBytes(status))
        assertEquals(0L, LocalServerArgs.peakMemoryBytes("Name: x\n"))
        assertTrue(LocalServerArgs.benchmarkRequest("bonsai").contains("\"model\":\"bonsai\""))
    }
}

/** UX-8 wording on model cards. */
class ModelTextTest {
    @Test
    fun lm2_sizesInPlainUnits() {
        assertEquals("2.5 GB", ModelText.size(2481831936))
        assertEquals("547 MB", ModelText.size(546689504))
        assertEquals("32 MB", ModelText.size(32152673))
        assertEquals("5 KB", ModelText.size(5048))
        val bonsai = ModelEntry("b", "B", Kind.LLM, "prism-ml", "prism-ml/b", files = listOf(ModelFile("b-Q2_0.gguf", 1212103520)),
            runtime = Runtime.LLAMA_CPP)
        assertEquals("1.2 GB download · needs about 1.2 GB of memory", ModelText.sizeLine(bonsai))
        assertEquals("This phone has 4 GB of memory. Models that fit it are shown first.", ModelText.phoneLine(3_800_000_000))
    }
}
