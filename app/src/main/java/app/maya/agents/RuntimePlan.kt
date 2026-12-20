package app.maya.agents

/**
 * AG-4: shared runtimes (Node, Python) download once. Installing an agent installs only the runtimes it needs that
 * aren't there yet; the others are reused. Alpine's `apk add` skips a package that is already installed, so asking for
 * the full list is safe, but the store uses [missing] to count a runtime's download only once.
 */
object RuntimePlan {
    /** The runtimes this agent still needs, given those already installed. */
    @JvmStatic
    fun missing(agentId: String?, installed: Set<SharedRuntime>): Set<SharedRuntime> =
        AgentCatalog.runtimesFor(agentId) - installed

    /** The runtimes already installed that this agent will reuse. */
    @JvmStatic
    fun reused(agentId: String?, installed: Set<SharedRuntime>): Set<SharedRuntime> =
        AgentCatalog.runtimesFor(agentId).intersect(installed)

    /**
     * The Alpine packages for an agent's runtimes, each with a space in front (" nodejs npm"), for Account.install's
     * apk line; "" when it needs none.
     */
    @JvmStatic
    fun apkPackages(agentId: String?): String =
        SharedRuntime.entries.filter { it in AgentCatalog.runtimesFor(agentId) }
            .flatMap { it.apkPackages }.joinToString("") { " $it" }

    /**
     * Which runtimes the output of [presenceScript] says are installed ("RT_node", "RT_python" lines).
     */
    @JvmStatic
    fun parsePresent(output: String?): Set<SharedRuntime> {
        if (output == null) return emptySet()
        val lines = output.lines().map { it.trim() }.toSet()
        return SharedRuntime.entries.filter { "RT_${it.id}" in lines }.toSet()
    }

    /** A shell line that prints RT_<id> for each runtime already in Maya's Linux. */
    @JvmStatic
    fun presenceScript(): String =
        SharedRuntime.entries.joinToString("; ") { "${it.presentCheck} && echo RT_${it.id}" } + "; true"

    /**
     * The download before installing an agent, in MB: its own size plus the runtimes it still needs. null when any
     * part is unknown (the store then says the size isn't known yet).
     */
    @JvmStatic
    fun estimateMb(agentId: String?, installed: Set<SharedRuntime>): Int? {
        val agent = AgentCatalog.byId(agentId) ?: return null
        var total = agent.approxMb ?: return null
        for (r in missing(agentId, installed)) total += r.approxMb ?: return null
        return total
    }
}
