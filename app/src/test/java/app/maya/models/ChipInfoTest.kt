package app.maya.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** LM-1/LM-4 phone-test fix: the wording about where models run follows the phone's own chip. */
class ChipInfoTest {
    @Test
    fun lm1_narzo20_android11_mt6768_isMediaTek() {
        // Android 11 has no SOC_MANUFACTURER: Build.HARDWARE is "mt6768" on the realme Narzo 20 (Helio G85)
        assertEquals(ChipMaker.MEDIATEK, ChipInfo.maker(null, "mt6768", "RMX2193"))
        assertEquals(ChipMaker.MEDIATEK, ChipInfo.maker("", "mt6768", ""))
    }

    @Test
    fun lm1_mediaTek_saysCpu_neverSnapdragonOrNpu() {
        val line = ChipInfo.runsOnLine(ChipMaker.MEDIATEK)
        assertEquals("MediaTek processor. Models run on the processor (CPU).", line)
        assertFalse(line.contains("Snapdragon"))
        assertFalse(line.contains("NPU"))
        for (m in ChipMaker.entries.filter { it != ChipMaker.QUALCOMM }) {
            assertFalse("$m: ${ChipInfo.runsOnLine(m)}", ChipInfo.runsOnLine(m).contains("NPU"))
            assertTrue(ChipInfo.runsOnLine(m).contains("(CPU)"))
        }
    }

    @Test
    fun lm1_socManufacturer_android12_wins() {
        assertEquals(ChipMaker.QUALCOMM, ChipInfo.maker("QTI", "mt6768", null))
        assertEquals(ChipMaker.MEDIATEK, ChipInfo.maker("Mediatek", "qcom", null))
        assertEquals(ChipMaker.SAMSUNG, ChipInfo.maker("Samsung", null, null))
        assertEquals(ChipMaker.GOOGLE, ChipInfo.maker("Google", null, null))
    }

    @Test
    fun lm1_hardwareAndBoardNames() {
        assertEquals(ChipMaker.QUALCOMM, ChipInfo.maker(null, "qcom", "sdm845"))
        assertEquals(ChipMaker.QUALCOMM, ChipInfo.maker(null, "", "kona"))
        assertEquals(ChipMaker.SAMSUNG, ChipInfo.maker(null, "exynos850", null))
        assertEquals(ChipMaker.SAMSUNG, ChipInfo.maker(null, "s5e8825", null))
        assertEquals(ChipMaker.GOOGLE, ChipInfo.maker(null, "gs201", null))
        assertEquals(ChipMaker.UNISOC, ChipInfo.maker(null, "ums512", null))
        assertEquals(ChipMaker.OTHER, ChipInfo.maker(null, "ranchu", "goldfish_arm64"))
        assertEquals(ChipMaker.OTHER, ChipInfo.maker(null, null, null))
        assertEquals("Models run on the processor (CPU).", ChipInfo.runsOnLine(ChipMaker.OTHER))
    }
}
