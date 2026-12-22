package app.maya

import android.content.Context
import android.net.Uri
import app.maya.lite.QuickService
import app.maya.lite.QuickSettings
import app.maya.miniapp.MiniAppStore
import app.maya.ui.settings.ExtraFeature
import app.maya.ui.settings.Features
import java.io.File

/**
 * MA-1, MA-3: the mini apps' one door into Maya's existing (package-private Java) code: where they are kept, the
 * user's own model and key for a mini app's ocr() and askModel() (PR-1: never a model the user didn't pick), and a
 * shareable address for an exported CSV.
 */
object MiniAppGlue {
    @JvmStatic
    fun store(c: Context): MiniAppStore = MiniAppStore(File(c.applicationContext.filesDir, "miniapps"))

    /** The service's address, its key and the model a mini app's model calls use; null when none is set up. */
    data class Model(val base: String, val key: String?, val model: String, val openRouter: Boolean)

    /**
     * The quick helper's model in Settings (the user's current pick: one that reads pictures, after ocr() said theirs
     * can't), else the model that wrote the app ([wrote], "@service/model" or a bare OpenRouter id), else the user's own
     * pick for their online service. Null: none picked.
     */
    @JvmStatic
    fun model(c: Context, wrote: String?): Model? = try {
        val svcs = ChatHub.get(c).quickServices()
        val s = QuickSettings.model(c)
        val ch = (if (s.isNotBlank()) QuickService.pick("", s, svcs) else null)?.takeUnless { it.needsModel }
            ?: QuickService.pick(wrote?.trim().orEmpty(), "", svcs)
        if (ch == null || ch.needsModel) null
        else Model(ch.svc.base, Secrets.get(c, Providers.secretName(ch.svc.id)), ch.model, ch.svc.openRouter)
    } catch (e: Exception) {
        null
    }

    /**
     * How the manifest names the model that wrote an app: the chat's quick-helper choice as "@service/model" when it is
     * that model, else the model's name as given.
     */
    @JvmStatic
    fun modelRef(c: Context, chat: String?, model: String): String = try {
        val hub = ChatHub.get(c)
        val ses = chat?.let { hub.sessions.find(it) }
        val ch = if (ses != null) hub.quickChoice(ses) else null
        if (ch != null && !ch.needsModel && (model.isBlank() || ch.model == model)) "@" + ch.svc.id + "/" + ch.model else model
    } catch (e: Exception) {
        model
    }

    /** MA-1, UX-6: a mini app was made: its feature counts as switched on (the use case turned it on). */
    @JvmStatic
    fun featureUsed(c: Context) {
        try {
            Features.of(c).set(ExtraFeature.MINI_APPS, true)
        } catch (ignored: Exception) {
        }
    }

    /** A file in Maya's share folder holding [text], and its address for the share sheet. */
    @JvmStatic
    fun shareFile(c: Context, name: String, text: String): Uri {
        val f = FilesProvider.shareFile(c, name)
        f.writeText(text, Charsets.UTF_8)
        return FilesProvider.shareUri(name)
    }
}
