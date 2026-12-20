package app.maya.agents

import android.content.Context

/**
 * AG-2: the store shows each agent's size and the phone's free space before install. Before an agent was ever
 * installed it shows the catalogue's "about N MB" ([AgentSpec.approxMb], or unknown); after an install Maya measures
 * the agent's folders inside Linux and keeps that figure, which the store then shows (it stays after a remove, so a
 * reinstall shows the real size).
 */
sealed class SizeLabel {
    /** Measured on this phone after an install. */
    data class Measured(val bytes: Long) : SizeLabel()

    /** From the catalogue, before the first install. */
    data class About(val mb: Int) : SizeLabel()

    object Unknown : SizeLabel()
}

/** Where measured sizes are kept (SharedPreferences on the phone, a map in tests). */
interface SizeStore {
    fun measured(agentId: String): Long
    fun setMeasured(agentId: String, bytes: Long)
}

class PrefsSizeStore(context: Context) : SizeStore {
    private val prefs = context.applicationContext.getSharedPreferences("agent_sizes", Context.MODE_PRIVATE)
    override fun measured(agentId: String): Long = prefs.getLong(agentId, 0L)
    override fun setMeasured(agentId: String, bytes: Long) {
        prefs.edit().putLong(agentId, bytes).apply()
    }
}

object AgentSizes {
    private const val MB = 1024L * 1024

    /** What to show for an agent: the measured size if there is one, else the catalogue's estimate, else unknown. */
    @JvmStatic
    fun label(agentId: String, store: SizeStore, installed: Set<SharedRuntime> = emptySet()): SizeLabel {
        val measured = store.measured(agentId)
        if (measured > 0) return SizeLabel.Measured(measured)
        val mb = RuntimePlan.estimateMb(agentId, installed) ?: return SizeLabel.Unknown
        return SizeLabel.About(mb)
    }

    /** Keeps the size measured after an install; a zero or negative measurement (nothing found) is ignored. */
    @JvmStatic
    fun record(agentId: String, bytes: Long, store: SizeStore): Boolean {
        if (bytes <= 0) return false
        store.setMeasured(agentId, bytes)
        return true
    }

    /** The store's figure is right when it is within 10% of what was measured (AG-2's acceptance test). */
    @JvmStatic
    fun withinTenPercent(shownBytes: Long, measuredBytes: Long): Boolean {
        if (shownBytes <= 0 || measuredBytes <= 0) return false
        val diff = kotlin.math.abs(shownBytes - measuredBytes).toDouble()
        return diff <= measuredBytes * 0.10
    }

    /** Megabytes, rounded up, for "Takes about N MB". */
    @JvmStatic
    fun toMb(bytes: Long): Long = (bytes + MB - 1) / MB

    // ---------------------------------------------------------------- Java-friendly forms for the screens

    /** Measured bytes, or 0. */
    @JvmStatic
    fun measuredBytes(context: Context, agentId: String): Long = PrefsSizeStore(context).measured(agentId)

    @JvmStatic
    fun record(context: Context, agentId: String, bytes: Long): Boolean = record(agentId, bytes, PrefsSizeStore(context))

    /** "about" MB for the store before the first install, or -1 when unknown. */
    @JvmStatic
    fun aboutMb(agentId: String, installed: Set<SharedRuntime>): Int = RuntimePlan.estimateMb(agentId, installed) ?: -1
}
