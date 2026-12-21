package app.maya.lite

import android.content.Context
import app.maya.models.Fit
import app.maya.models.Kind
import app.maya.models.LocalServer
import app.maya.models.ModelCatalogue
import app.maya.models.ModelEntry
import app.maya.models.PhoneInfo
import app.maya.models.RUNNABLE_NOW
import app.maya.models.modelFit

/**
 * AG-1, LM-3, phone test 9: "Model on this phone" uses whichever model runs in Maya's built-in server; when none
 * runs, the light helper starts the larger downloaded one that fits the phone ([LiteRoute.pick]).
 */
object LiteBoot {
    private fun candidates(c: Context): Pair<ModelCatalogue, List<ModelEntry>> {
        val cat = ModelCatalogue(c)
        val all = LinkedHashMap<String, ModelEntry>()
        try {
            for (e in cat.seed()) all[e.id] = e
        } catch (ignored: Exception) {
        }
        cat.cached(anyAge = true)?.forEach { all.putIfAbsent(it.id, it) }
        val ok = all.values.filter { it.kind == Kind.LLM && it.runtime in RUNNABLE_NOW && cat.downloader.isDownloaded(it) }
        return cat to ok
    }

    /** The model Maya would start, or null. Reads a few files: not in a loop. */
    @JvmStatic
    fun startable(c: Context): ModelEntry? {
        val (_, ok) = candidates(c)
        val ram = PhoneInfo.totalRam(c)
        val pick = LiteRoute.pick(ok.map {
            LiteRoute.Candidate(it.id, it.name, it.sizeBytes, modelFit(it.memoryNeedBytes, ram) != Fit.HIDDEN)
        }) ?: return null
        return ok.firstOrNull { it.id == pick.id }
    }

    @JvmStatic
    fun canStart(c: Context): Boolean = try {
        startable(c) != null
    } catch (e: Exception) {
        false
    }

    /**
     * Before the helper's first step (on its thread): a model runs, or the larger one is started now ([say] tells
     * the chat). Null when one runs; else why not, in plain words.
     */
    @JvmStatic
    fun prepare(c: Context, say: java.util.function.Consumer<String>): String? {
        if (LocalServer.running != null) return null
        val (cat, _) = candidates(c)
        val e = startable(c) ?: return app.maya.models.PhoneModelProvider.NOT_RUNNING
        say.accept("Starting ${e.name} on this phone. This can take a minute…")
        return LocalServer.start(c, e, cat.downloader)
    }
}
