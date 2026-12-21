package app.maya.models

/** LM-3 phone test 4: the step of starting a llama.cpp model that went wrong. */
enum class EngineStage {
    /** Setting up Maya's Linux (the engine's fetch script runs there). */
    LINUX_SETUP,

    /** Downloading and unpacking llama.cpp's engine. */
    ENGINE_DOWNLOAD,

    /** Running the engine with the model. */
    ENGINE_START,
}

/**
 * LM-3 phone test 4 / UX-8: what went wrong while starting a model, in plain words. Phone test 4 showed "The engine
 * couldn't be downloaded: proot error: '/usr/bin/env' not found" when the download was fine and Maya's Linux was
 * simply not set up. Pure, so it is unit-tested.
 */
object EngineErrors {
    private fun has(raw: String, vararg words: String) = words.any { raw.contains(it, ignoreCase = true) }

    fun plain(stage: EngineStage, raw: String?): String {
        val r = raw?.trim().orEmpty()
        val what = when (stage) {
            EngineStage.LINUX_SETUP -> "Maya's Linux couldn't be set up for the engine"
            EngineStage.ENGINE_DOWNLOAD -> "The engine couldn't be downloaded"
            EngineStage.ENGINE_START -> "The engine didn't start"
        }
        return when {
            has(r, "proot error", "/usr/bin/env' not found", "not found (root") ->
                "Maya's Linux isn't set up on this phone, so the engine couldn't be fetched. Tap Start again to set it up."
            has(r, "no space left", "enospc", "disk full") ->
                "$what: the phone ran out of storage. Free some space and try again."
            has(r, "unable to lock database") ->
                "$what: another install in Maya's Linux is running. Try again in a minute."
            has(r, "checksum", "didn't match", "corrupt", "damaged") ->
                "$what: the download was damaged on the way. Try again."
            has(r, "could not resolve", "unable to resolve", "unknownhost", "unable to fetch", "temporary error",
                "timed out", "timeout", "connection refused", "connection reset", "network is unreachable",
                "download failed", "ssl", "failed to connect") ->
                "$what: the phone couldn't reach the download server. Check the internet connection and try again."
            has(r, "couldn't unpack", "has no llama-server", "has no libllama", "couldn't copy", "couldn't put") ->
                "The engine was downloaded but couldn't be put in place. Free some space and try again."
            has(r, "cannot link executable", "cannot locate symbol") ->
                "The engine program can't run on this phone (a library it needs is missing)."
            r.isEmpty() -> "$what."
            else -> "$what: ${r.lines().lastOrNull { it.isNotBlank() }?.take(200) ?: r.take(200)}"
        }
    }
}
