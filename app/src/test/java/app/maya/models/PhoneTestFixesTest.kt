package app.maya.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Fixes from the first test on the realme Narzo 20 (LM-1, LM-2, version). */
class PhoneTestFixesTest {
    private fun src(rel: String): File =
        listOf(File("src/main/$rel"), File("app/src/main/$rel")).firstOrNull { it.isFile }
            ?: error("$rel not found from " + File(".").absolutePath)

    @Test
    fun lm2_freeLine_showsRealFreeSpace() {
        assertEquals("17.2 GB free on this phone", ModelText.freeLine(17_200_000_000L))
        assertEquals("850 MB free on this phone", ModelText.freeLine(850_000_000L))
    }

    @Test
    fun lm2_freeLine_unreadable_neverSaysZero() {
        for (b in listOf(0L, -1L)) {
            val s = ModelText.freeLine(b)
            assertFalse(s, s.contains("0 B"))
            assertFalse(s, s.contains("free on this phone"))
        }
    }

    @Test
    fun lm1_upstreamFineTune_isGoneFromTheOlderList() {
        val onPhone = src("java/app/maya/OnPhone.java").readText()
        assertFalse(onPhone.contains("gemma-4-e2b-agent"))
        assertFalse(onPhone.contains("gemma-4-E2B-buddy"))
        val seed = src("assets/models/seed.json").readText()
        assertFalse(seed.contains("buddy", ignoreCase = true))
    }

    @Test
    fun lm2_olderScreen_readsFreeSpaceWithStatFs() {
        // File.getUsableSpace() of Linux's folder is 0 before Linux is installed: "0 B free" on a phone with 17 GB
        val panel = src("java/app/maya/OnPhonePanel.java").readText()
        assertFalse(panel.contains("getUsableSpace()"))
        assertTrue(src("java/app/maya/OnPhone.java").readText().contains("StatFs(c.getFilesDir()"))
    }

    @Test
    fun version_isMaya010dev_andCodeNeverGoesDown() {
        val info = src("java/app/maya/BuildInfo.java").readText()
        val name = Regex("""VERSION = "([^"]+)"""").find(info)!!.groupValues[1]
        val code = Regex("""VERSION_CODE = (\d+)""").find(info)!!.groupValues[1].toInt()
        assertEquals("0.1.0-dev", name)
        // the test install has 496: Android refuses an update with a lower version code
        assertTrue("versionCode $code", code >= 496)
    }
}
