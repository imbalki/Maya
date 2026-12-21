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

    /** What to know about a model's engine before using it, or null when there's nothing to say. */
    fun engineNote(e: ModelEntry): String? = when (e.runtime) {
        Runtime.LLAMA_CPP -> null
        Runtime.LITERT_LM -> "Runs on Google's LiteRT-LM. Text answers only for now: agents can't use tools with it yet."
        Runtime.PRISM_FORK -> "Needs an engine Maya doesn't have."
        Runtime.WHISPER_CPP, Runtime.SHERPA_ONNX -> null
    }

    /** "This phone has 4 GB of memory." */
    fun phoneLine(totalRamBytes: Long): String =
        if (totalRamBytes <= 0) "Maya couldn't read this phone's memory, so nothing is marked as fitting."
        else "This phone has ${ModelTestRecord.ramClassGb(totalRamBytes)} GB of memory. Models that fit it are shown first."

    /**
     * LM-2 phone-test fix: "17.2 GB free on this phone". The figure is StatFs.availableBytes of the app's own files
     * folder (PhoneInfo.freeDisk); 0 or less means it couldn't be read, never that the phone is full.
     */
    fun freeLine(freeBytes: Long): String =
        if (freeBytes <= 0) "Maya couldn't read how much space is free." else "${size(freeBytes)} free on this phone"

    /** LM-2 phone test 4: "Delete Bonsai 1.7B? This frees 1.1 GB." */
    fun deleteQuestion(name: String, bytes: Long): String = "Delete $name? This frees ${size(bytes)}."

    /** LM-2 phone test 4: said under the question when the model is running (Maya stops it before deleting it). */
    const val DELETE_RUNNING_NOTE = "It's running now: Maya stops it first."
}
