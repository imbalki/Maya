package app.maya.models

import android.os.Build
import java.util.Locale

/** Who made the phone's processor, for honest wording about where models run (LM-1, LM-4). */
enum class ChipMaker(val label: String) {
    QUALCOMM("Snapdragon"),
    MEDIATEK("MediaTek"),
    SAMSUNG("Exynos"),
    GOOGLE("Google Tensor"),
    UNISOC("Unisoc"),
    OTHER(""),
}

/**
 * LM-1 phone-test fix: never promise a Snapdragon NPU on a phone that has none. The maker comes from
 * Build.SOC_MANUFACTURER on Android 12+ and, on Android 11 (no SoC fields), from Build.HARDWARE / Build.BOARD
 * (the Narzo 20 reports `mt6768`: MediaTek). Pure, so it is unit-tested.
 */
object ChipInfo {
    private val QCOM_NAME = Regex("^(qcom|sm\\d|sdm\\d|msm\\d|apq\\d|kona|lahaina|taro|kalama|pineapple|lito|bengal|holi|trinket)")
    private val MTK_NAME = Regex("^(mt\\d|mtk|mediatek)")
    private val EXYNOS_NAME = Regex("^(exynos|s5e\\d|universal\\d|samsungexynos)")
    private val TENSOR_NAME = Regex("^(gs\\d{3}|zuma|laguna|tensor)")
    private val UNISOC_NAME = Regex("^(ums\\d|sp\\d|sc\\d|unisoc|spreadtrum|t\\d{3}$)")

    fun maker(socManufacturer: String?, hardware: String?, board: String?): ChipMaker {
        when (socManufacturer?.trim()?.lowercase(Locale.ROOT).orEmpty()) {
            "" -> Unit
            "qti", "qualcomm" -> return ChipMaker.QUALCOMM
            "mediatek", "mtk" -> return ChipMaker.MEDIATEK
            "samsung" -> return ChipMaker.SAMSUNG
            "google" -> return ChipMaker.GOOGLE
            "unisoc", "spreadtrum" -> return ChipMaker.UNISOC
        }
        for (raw in listOf(hardware, board)) {
            val n = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (n.isEmpty()) continue
            when {
                QCOM_NAME.containsMatchIn(n) -> return ChipMaker.QUALCOMM
                MTK_NAME.containsMatchIn(n) -> return ChipMaker.MEDIATEK
                EXYNOS_NAME.containsMatchIn(n) -> return ChipMaker.SAMSUNG
                TENSOR_NAME.containsMatchIn(n) -> return ChipMaker.GOOGLE
                UNISOC_NAME.containsMatchIn(n) -> return ChipMaker.UNISOC
            }
        }
        return ChipMaker.OTHER
    }

    /** UX-8 words under the phone line of "Models for this phone". */
    fun runsOnLine(m: ChipMaker): String = when (m) {
        ChipMaker.QUALCOMM -> "Snapdragon processor. Newer Snapdragon chips can run some models faster on their NPU or GPU."
        ChipMaker.OTHER -> "Models run on the processor (CPU)."
        else -> "${m.label} processor. Models run on the processor (CPU)."
    }

    /** This phone's maker, read from Build. */
    fun ofThisPhone(): ChipMaker = maker(
        if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER else null,
        Build.HARDWARE,
        Build.BOARD,
    )
}
