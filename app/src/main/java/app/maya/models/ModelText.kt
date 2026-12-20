package app.maya.models

import java.util.Locale

/** UX-8 plain words for model cards (LM-1, LM-2, VO-5). Sizes in decimal units, as Android's own Files app shows them. */
object ModelText {
    fun size(bytes: Long): String = when {
        bytes >= 1_000_000_000L -> String.format(Locale.US, "%.1f GB", bytes / 1e9)
        bytes >= 1_000_000L -> "${Math.round(bytes / 1e6)} MB"
        else -> "${Math.max(1, Math.round(bytes / 1e3))} KB"
    }

    /** "1.2 GB download · needs about 1.2 GB of memory" */
    fun sizeLine(e: ModelEntry): String = "${size(e.sizeBytes)} download · needs about ${size(e.memoryNeedBytes)} of memory"

    fun fitLabel(f: Fit): String = when (f) {
        Fit.RECOMMENDED -> "Recommended"
        Fit.MAY_WORK -> "May work (the phone may get slow)"
        Fit.HIDDEN -> "Too big for this phone"
    }

    /** Why a listed model can't be started yet, or null when Maya can run it. */
    fun engineNote(e: ModelEntry): String? = when (e.runtime) {
        Runtime.LLAMA_CPP -> null
        Runtime.LITERT_LM -> "Needs Google's LiteRT-LM engine, which Maya doesn't have yet. You can download it now."
        Runtime.PRISM_FORK -> "Needs an engine Maya doesn't have."
        Runtime.WHISPER_CPP, Runtime.SHERPA_ONNX -> null
    }

    /** "This phone has 4 GB of memory." */
    fun phoneLine(totalRamBytes: Long): String =
        if (totalRamBytes <= 0) "Maya couldn't read this phone's memory, so nothing is marked as fitting."
        else "This phone has ${ModelTestRecord.ramClassGb(totalRamBytes)} GB of memory. Models that fit it are shown first."
}
