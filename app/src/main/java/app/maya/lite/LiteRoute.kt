package app.maya.lite

import app.maya.models.LocalServerArgs
import app.maya.models.PhoneModelProvider

/**
 * AG-1, LM-3, phone test 8: which helper runs a chat's task when its model is the one on this phone. OpenCode's
 * tools and instructions need about 11,000 tokens; a model started with less context ("request (2168 tokens)
 * exceeds the available context size (2048 tokens)") gets Maya's own light helper instead (see [LiteAgent]).
 */
object LiteRoute {
    /** Said once in the chat when Maya switches to its own helper (UX-8: plain words). */
    const val SWITCH_NOTE = "This model is too small for OpenCode. Maya will use its own lighter helper."

    /**
     * True when the chat's service is "Model on this phone" ([providerId]) and the running model's [context] is
     * too small for OpenCode. A model that isn't running (context 0) stays on the usual path, which says so.
     */
    @JvmStatic
    fun ownHelper(providerId: String?, context: Int): Boolean =
        providerId == PhoneModelProvider.ID && context > 0 && context < LocalServerArgs.OPENCODE_NEEDS_TOKENS
}
