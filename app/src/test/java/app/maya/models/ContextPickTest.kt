package app.maya.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** LM-3, phone test 8: the context llama-server gets, from the phone's RAM and the model. */
class ContextPickTest {
    private val gib = 1024L * 1024 * 1024
    private val narzo = (3.6 * gib).toLong() // a 4 GB phone as Android reports it

    @Test
    fun lm3_bonsai17_on4GbPhone_gets8192WithQ8Cache() {
        val pick = LocalServerArgs.pickContext(narzo, (1.5 * gib).toLong(), 248_302_272, "Q1_0")
        assertEquals(8192, pick.tokens)
        assertTrue(pick.quantKv)
        assertTrue("under the 60% rule", pick.estimatedBytes <= narzo * 6 / 10)
    }

    @Test
    fun lm3_never_above8192_on4GbPhone() {
        val pick = LocalServerArgs.pickContext(narzo, 3L * gib, 100_000_000, "Q4_K_M")
        assertEquals(8192, pick.tokens)
    }

    @Test
    fun lm3_biggerModel_getsLessContext_butAtLeast2048() {
        val bonsai4 = LocalServerArgs.pickContext(narzo, (1.5 * gib).toLong(), 1_212_103_520, "Q2_0")
        assertTrue(bonsai4.tokens in 2048 until 8192)
        assertTrue(bonsai4.estimatedBytes <= narzo * 6 / 10)
        val gemmaGguf = LocalServerArgs.pickContext(narzo, (1.5 * gib).toLong(), 2_186_186_784, "UD-Q2_K_XL")
        assertEquals(2048, gemmaGguf.tokens)
    }

    @Test
    fun lm3_littleFreeRam_lowersTheContext() {
        val roomy = LocalServerArgs.pickContext(narzo, 2L * gib, 730_895_168, "Q4_K_M")
        val tight = LocalServerArgs.pickContext(narzo, 0L, 730_895_168, "Q4_K_M") // 0: unknown, the 60% rule only
        val low = LocalServerArgs.pickContext(narzo, 200L * 1024 * 1024, 730_895_168, "Q4_K_M")
        assertTrue(low.tokens <= roomy.tokens)
        assertTrue(tight.tokens >= low.tokens)
    }

    @Test
    fun lm3_bigPhone_canFitOpenCode() {
        val pick = LocalServerArgs.pickContext(12L * gib, 8L * gib, 730_895_168, "Q4_K_M")
        assertTrue(pick.tokens >= LocalServerArgs.OPENCODE_NEEDS_TOKENS)
        assertFalse(pick.quantKv)
    }

    @Test
    fun lm3_commandWithPick_hasQ8KeysValuesAndFlashAttention() {
        val cmd = LocalServerArgs.command(File("/e"), File("/m/x.gguf"), "bonsai", 8773,
            LocalServerArgs.ContextPick(8192, true, 0), 4)
        fun arg(k: String) = cmd[cmd.indexOf(k) + 1]
        assertEquals("8192", arg("-c"))
        assertEquals("q8_0", arg("-ctk"))
        assertEquals("q8_0", arg("-ctv"))
        assertEquals("on", arg("-fa"))
        assertFalse("-ctv" in LocalServerArgs.command(File("/e"), File("/m"), "a", 1, LocalServerArgs.ContextPick(4096, false, 0), 1))
    }

    @Test
    fun lm3_contextLine() {
        assertEquals("8,192-token context", LocalServerArgs.contextLine(8192))
    }

    @Test
    fun lm3_bytesPerWeight_readsQuantNames() {
        assertEquals(0.15, LocalServerArgs.bytesPerWeight("Q1_0"), 0.001)
        assertEquals(0.34, LocalServerArgs.bytesPerWeight("UD-Q2_K_XL"), 0.001)
        assertEquals(0.58, LocalServerArgs.bytesPerWeight("Q4_K_M"), 0.001)
        assertEquals(0.6, LocalServerArgs.bytesPerWeight(null), 0.001)
    }
}
