package app.maya.lite

import app.maya.models.LocalServerArgs
import app.maya.models.PhoneModelProvider

/**
 * AG-1, LM-3: which helper runs a chat's task when its model is the one on this phone. OpenCode's tools and
 * instructions need about 11,000 tokens; a model started with less context ("request (2168 tokens) exceeds the
 * available context size (2048 tokens)") gets Maya's own light helper instead (see [LiteAgent]).
 *
 * Phone test 9: a model on LiteRT-LM (Gemma 4 E2B) always gets the light helper: its actions are JSON in the text,
 * which needs no tool calling from the engine. With no model running, the helper starts one itself when one is
 * downloaded and fits ([pick]: the larger one).
 */
object LiteRoute {
    /** Said in the chat, at once, when Maya uses its own helper (UX-8: plain words). */
    const val SWITCH_NOTE = "This model is too small for OpenCode. Maya will use its own lighter helper."

    /** The same, for a model on LiteRT-LM (its engine can't run OpenCode's tools) or one Maya starts itself. */
    const val SWITCH_NOTE_OWN = "Maya will use its own lighter helper with the model on this phone."

    /**
     * True when the chat's service is "Model on this phone" ([providerId]) and the running model's [context] is too
     * small for OpenCode, or it runs on LiteRT-LM ([liteRt]), or none runs (context 0) but Maya [canStart] one.
     */
    @JvmStatic
    fun ownHelper(providerId: String?, context: Int, liteRt: Boolean, canStart: Boolean): Boolean {
        if (providerId != PhoneModelProvider.ID) return false
        if (context <= 0) return canStart
        return liteRt || context < LocalServerArgs.OPENCODE_NEEDS_TOKENS
    }

    /** The note for the chat: which words fit this run. */
    @JvmStatic
    fun note(context: Int, liteRt: Boolean): String = if (!liteRt && context > 0) SWITCH_NOTE else SWITCH_NOTE_OWN

    /** A downloaded chat model Maya could start: [fits] the phone's memory (LM-1's rule). */
    data class Candidate(val id: String, val name: String, val sizeBytes: Long, val fits: Boolean)

    /** Which model to start when none runs: the larger of those that fit (a bigger model follows steps better). */
    @JvmStatic
    fun pick(all: List<Candidate>): Candidate? = all.filter { it.fits }.maxWithOrNull(compareBy({ it.sizeBytes }, { it.id }))
}
