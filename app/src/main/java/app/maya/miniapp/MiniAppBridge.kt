package app.maya.miniapp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.webkit.JavascriptInterface
import android.widget.Toast
import app.maya.MiniAppGlue
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * MA-3: the native half of window.maya (see [MiniAppWebText.SHIM]). Only these calls exist (MA-2): the app's own
 * data, its own pictures, the user's model for ocr() and askModel(), a toast, a CSV share and its widget's lines. No
 * messages, calls, contacts or other phone tools. Data changes refresh the app's home-screen widgets (WI-3).
 */
class MiniAppBridge(
    private val c: Context,
    private val store: MiniAppStore,
    private val id: String,
    private val host: Host,
) {
    /** What the screen around the app does for it. */
    interface Host {
        /** Show the picture picker; answer with [done] (callback id, the path or null). */
        fun pickImage(cb: String)

        /** Hand an async answer back to the page (on the main thread). */
        fun done(cb: String, ok: Boolean, value: String?)

        /** A JavaScript error the page reported. */
        fun error(text: String) {}

        /** Share a file (a CSV export). */
        fun share(uri: android.net.Uri, mime: String, title: String) {}

        /** Only reads, no writes (Maya's code check). */
        val readOnly: Boolean get() = false
    }

    private fun manifest(): MiniAppManifest? = store.get(id)?.manifest

    private fun changed() {
        try {
            MiniAppWidget.refresh(c, id)
        } catch (ignored: Exception) {
        }
    }

    @JavascriptInterface
    fun info(): String {
        val m = manifest()
        return JSONObject().put("id", id).put("name", m?.name.orEmpty()).put("network", m?.network == true).toString()
    }

    @JavascriptInterface
    fun getData(): String = synchronized(LOCK) { store.data(id).toString() }

    @JavascriptInterface
    fun setData(json: String?): String {
        if (host.readOnly) return "ok"
        val why = StringBuilder()
        val t = MiniAppData.checked(json, why) ?: return "Not saved: $why"
        return try {
            synchronized(LOCK) { store.setData(id, JSONObject(t)) }
            changed()
            "ok"
        } catch (e: Exception) {
            "Not saved: " + (e.message ?: "error")
        }
    }

    @JavascriptInterface
    fun addRow(json: String?): String = edit { d ->
        val row = try {
            JSONObject(json ?: "{}")
        } catch (e: Exception) {
            return@edit null
        }
        MiniAppData.addRow(d, row, System.currentTimeMillis())
    }

    @JavascriptInterface
    fun updateRow(rowId: String?, json: String?): String = edit { d ->
        val f = try {
            JSONObject(json ?: "{}")
        } catch (e: Exception) {
            return@edit null
        }
        MiniAppData.updateRow(d, rowId.orEmpty(), f)
    }

    @JavascriptInterface
    fun deleteRow(rowId: String?): String = if (edit { d -> if (MiniAppData.deleteRow(d, rowId.orEmpty())) JSONObject() else null }.isEmpty()) "no" else "ok"

    /** Reads the data, changes it with [f] and saves it; the changed row's JSON, or "" when nothing changed. */
    private fun edit(f: (JSONObject) -> JSONObject?): String {
        val r = synchronized(LOCK) {
            val d = store.data(id)
            val row = f(d) ?: return ""
            if (!host.readOnly) store.setData(id, d)
            row
        }
        if (!host.readOnly) changed()
        return r.toString()
    }

    @JavascriptInterface
    fun toast(text: String?) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            Toast.makeText(c, text.orEmpty().take(200), Toast.LENGTH_SHORT).show()
        }
    }

    @JavascriptInterface
    fun exportCsv(name: String?): String {
        if (host.readOnly) return "ok"
        return try {
            val m = manifest()
            val file = MiniAppManifest.slug(name?.takeIf { it.isNotBlank() } ?: m?.name ?: id) + ".csv"
            val uri = MiniAppGlue.shareFile(c, file, MiniAppData.csv(synchronized(LOCK) { store.data(id) }))
            android.os.Handler(android.os.Looper.getMainLooper()).post { host.share(uri, "text/csv", file) }
            "ok"
        } catch (e: Exception) {
            "Not shared: " + (e.message ?: "error")
        }
    }

    @JavascriptInterface
    fun setWidget(json: String?): String {
        if (host.readOnly) return "ok"
        return try {
            val o = JSONObject(json ?: "{}")
            store.setOwnWidget(id, if ((o.optJSONArray("lines")?.length() ?: 0) > 0) o else null)
            changed()
            "ok"
        } catch (e: Exception) {
            "Not set: " + (e.message ?: "error")
        }
    }

    @JavascriptInterface
    fun reportError(text: String?) {
        host.error(text.orEmpty().take(300))
    }

    @JavascriptInterface
    fun pickImage(cb: String) {
        if (host.readOnly) return
        android.os.Handler(android.os.Looper.getMainLooper()).post { host.pickImage(cb) }
    }

    @JavascriptInterface
    fun ocr(cb: String, path: String?) {
        if (host.readOnly) return
        work(cb) {
            val f = store.file(id, path.orEmpty()) ?: throw IllegalArgumentException("No picture at ${path.orEmpty().take(80)}")
            val m = MiniAppGlue.model(c, manifest()?.model) ?: throw IllegalStateException(NO_MODEL)
            MiniAppModel.send(m.base, m.key, MiniAppModel.body(m.model, null, MiniAppModel.OCR_PROMPT, dataUrl(f)), m.model, true, m.openRouter)
        }
    }

    @JavascriptInterface
    fun askModel(cb: String, prompt: String?) {
        if (host.readOnly) return
        work(cb) {
            val m = MiniAppGlue.model(c, manifest()?.model) ?: throw IllegalStateException(NO_MODEL)
            MiniAppModel.send(m.base, m.key, MiniAppModel.body(m.model, MiniAppModel.ASK_SYSTEM, prompt.orEmpty().take(20_000)), m.model, false, m.openRouter)
        }
    }

    private fun work(cb: String, job: () -> String) {
        Thread({
            try {
                val r = job()
                host.done(cb, true, r)
            } catch (e: Exception) {
                host.done(cb, false, e.message ?: e.javaClass.simpleName)
            }
        }, "miniapp-$id").start()
    }

    companion object {
        /** One lock for every mini app's data (reads and writes come from several threads). */
        @JvmField
        val LOCK = Any()

        const val NO_MODEL = "No model is picked for Maya's quick helper. Pick one in Settings, Quick helper."

        /** The picture as a JPEG data: URL, at most 1600 px on its long side. */
        @JvmStatic
        fun dataUrl(f: File): String {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, o)
            var sample = 1
            while (maxOf(o.outWidth, o.outHeight) / sample > 1600) sample *= 2
            val bm = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: throw IllegalArgumentException("That file isn't a picture Maya can read")
            val out = ByteArrayOutputStream()
            bm.compress(Bitmap.CompressFormat.JPEG, 85, out)
            bm.recycle()
            return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }
    }
}
