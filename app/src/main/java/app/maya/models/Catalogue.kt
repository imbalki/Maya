package app.maya.models

/** What a catalogue entry is for: a chat model (LM-1) or a speech-to-text model (VO-5). */
enum class Kind { LLM, VOICE }

/**
 * The engine that can load a file (LM-4). [LLAMA_CPP] (llama.cpp's official Android build, see OnPhone and
 * [LocalServer]) and [LITERT_LM] run chat models in Maya; the others are listed so the catalogue is honest about what
 * each file needs.
 */
enum class Runtime(val json: String) {
    /** GGUF on upstream llama.cpp (Maya pins b12800, newer than the b11556 that Bonsai 2 Q2_0 needs). */
    LLAMA_CPP("llama_cpp"),

    /** `.litertlm` on Google's LiteRT-LM (Gemma 4), CPU, inside Maya's process (see LiteRtBackend). */
    LITERT_LM("litert_lm"),

    /** GGUF types only PrismML's llama.cpp fork reads (PTQ1_0, PQ2_0). Not offered. */
    PRISM_FORK("prism_fork"),

    /** whisper.cpp ggml speech models. */
    WHISPER_CPP("whisper_cpp"),

    /** Sherpa-ONNX speech models (the engine is already in the APK, see third_party/sherpa-onnx). */
    SHERPA_ONNX("sherpa_onnx");

    companion object {
        fun of(json: String): Runtime = entries.firstOrNull { it.json == json } ?: LLAMA_CPP
    }
}

/** One file of an entry; [sha256] is the Hub's LFS id when known (checked after download, LM-2). */
data class ModelFile(val path: String, val sizeBytes: Long, val sha256: String? = null)

/**
 * A model Maya can offer for download (LM-1, VO-5). [ramBytes] is a published or measured peak memory figure when
 * one is known (Gemma 4 E2B .litertlm: Google's 1,733 MB CPU peak); otherwise the file size stands in for it.
 */
data class ModelEntry(
    val id: String,
    val name: String,
    val kind: Kind,
    val publisher: String,
    val repo: String,
    val revision: String = "main",
    val files: List<ModelFile>,
    val runtime: Runtime,
    val license: String = "",
    val ramBytes: Long? = null,
    val note: String = "",
    /** In the hand-written seed list (shown first, in the seed's order). */
    val featured: Boolean = false,
    /** Lowest llama.cpp build that reads it correctly (Bonsai 2 Q2_0: 11556), 0 when any. */
    val minLlamaBuild: Int = 0,
    val downloads: Long = 0,
) {
    val sizeBytes: Long get() = files.sumOf { it.sizeBytes }

    /** LM-1/VO-5: the memory the fit rule compares with the phone's RAM. */
    val memoryNeedBytes: Long get() = ramBytes ?: sizeBytes

    val quant: String? get() = files.firstOrNull()?.let { quantOf(it.path) }

    /** The download address of one file on Hugging Face (LM-2). */
    fun url(file: ModelFile): String = HfApi.resolveUrl(repo, revision, file.path)
}

private val QUANT = Regex(
    """(?i)(UD-[A-Z0-9_]+|PTQ1_0|PQ2_0|IQ[1-4]_[A-Z]+|Q[1-8]_K_[SMLX]{1,2}|Q[1-8]_K|Q[1-8]_[01]|BF16|F16|F32|MXFP4)""",
)

/** The quantisation named in a GGUF file name (`Qwen3.5-2B-Q4_K_M.gguf` → `Q4_K_M`), or null. */
fun quantOf(fileName: String): String? = QUANT.findAll(fileName.substringAfterLast('/')).lastOrNull()?.value?.uppercase()

/** LM-4: which engine a file needs, from its name. */
fun runtimeOf(fileName: String): Runtime {
    val n = fileName.lowercase()
    return when {
        n.endsWith(".litertlm") -> Runtime.LITERT_LM
        n.endsWith(".gguf") && (quantOf(n) == "PTQ1_0" || quantOf(n) == "PQ2_0") -> Runtime.PRISM_FORK
        else -> Runtime.LLAMA_CPP
    }
}

/** Chat-model runtimes Maya can start today (LM-4); entries for the others are listed but can't be loaded yet. */
val RUNNABLE_NOW = setOf(Runtime.LLAMA_CPP, Runtime.LITERT_LM)
