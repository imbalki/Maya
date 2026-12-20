package app.maya.agents

/**
 * AG-1: OpenCode's default provider is OpenCode Go. When OpenCode lists Go's models (`opencode-go/<id>`, there once the
 * OpenCode account with a Go plan, or a Go key, is signed in), a chat on Default runs on a Go model; until then on
 * OpenCode's quick free model. The user's own pick in the model menu always wins (Account/ChatHub check that first).
 */
object OpenCodeGoDefault {
    const val PREFIX = "opencode-go/"

    /** OpenCode's own free model, for before Go is signed in. */
    const val FREE_FALLBACK = "opencode/big-pickle"

    /**
     * Go models to prefer, best first: the one in OpenCode's own Go config example (research-signin.md). Go's list
     * changes, so when none of these is listed the first Go model OpenCode lists is used.
     */
    @JvmField
    val PREFERRED = listOf("opencode-go/kimi-k3")

    @JvmStatic
    fun isGoModel(id: String?): Boolean = id != null && id.startsWith(PREFIX) && id.length > PREFIX.length

    /**
     * The model for an OpenCode chat on Default. listed: OpenCode's model ids ("provider/model"). freeOnly: OpenCode has
     * no account or key (its plan says "free models"). Returns "" to leave it to OpenCode's own default.
     */
    @JvmStatic
    fun pick(listed: List<String>, freeOnly: Boolean): String {
        val go = listed.filter { isGoModel(it) }
        if (go.isNotEmpty()) return PREFERRED.firstOrNull { it in go } ?: go.first()
        if (freeOnly && FREE_FALLBACK in listed) return FREE_FALLBACK
        return ""
    }
}
