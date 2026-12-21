package app.maya.agents

/**
 * AG-1, phone test 7: which agent a new chat uses when nobody picked one for it. The bubble opened "New Claude Code
 * chat" on a phone where Claude Code wasn't installed: the saved default was the old fallback, "claude". Now:
 *
 * 1. the agent the user chose, when it is installed;
 * 2. else an agent that is ready (installed and signed in, or free like OpenCode), OpenCode first;
 * 3. else one that is installed, OpenCode first;
 * 4. else OpenCode, Maya's default: its set-up step shows (it needs no account).
 */
object DefaultAgent {
    const val OPENCODE = "opencode"

    /**
     * [chosen]: the agent the user picked (null when never picked). [order]: all agents in Maya's order.
     * [installed], [ready]: which are installed, and which are installed and signed in.
     */
    @JvmStatic
    fun choose(chosen: String?, order: List<String>, installed: Set<String>, ready: Set<String>): String {
        if (chosen != null && chosen in installed) return chosen
        val opencodeFirst = listOf(OPENCODE) + order.filter { it != OPENCODE }
        opencodeFirst.firstOrNull { it in ready }?.let { return it }
        opencodeFirst.firstOrNull { it in installed }?.let { return it }
        return OPENCODE
    }

    /**
     * UX-x, phone test 8: the agent a chat nobody has written in yet ([untouched]) shows and uses. The bubble still
     * said "New Claude Code chat" and "Ask Claude Code…" while new chats used OpenCode: an empty chat of an agent
     * that isn't ready (not installed, or not signed in) takes the agent new chats use ([newChats]). A chat with
     * messages, or of a ready agent (the user's own pick), keeps its agent. The labels follow what this returns.
     */
    @JvmStatic
    fun shownAgent(chatAgent: String, untouched: Boolean, newChats: String, ready: Set<String>): String =
        if (untouched && chatAgent != newChats && chatAgent !in ready) newChats else chatAgent

    /**
     * Phone test 7, fix 6: OpenCode on Default runs on the model on this phone when that model is running and nothing
     * else is connected: no OpenCode account or Go key ([openCodeAccount]) and no service of the user's that OpenCode
     * can use ([otherServices]). So an agent can be tried with no account at all.
     */
    @JvmStatic
    fun phoneModelFirst(localRunning: Boolean, openCodeAccount: Boolean, otherServices: Boolean): Boolean =
        localRunning && !openCodeAccount && !otherServices
}
