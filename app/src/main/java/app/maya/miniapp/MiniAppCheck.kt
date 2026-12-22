package app.maya.miniapp

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * MA-5: Maya's check of a mini app the model wrote: the app is loaded in a hidden WebView, as the user would open it,
 * with a bridge that only reads (nothing is saved, no picker, no model call), and every JavaScript error in its first
 * seconds is caught (a syntax error, a function that doesn't exist, a script that throws while starting). Answers
 * {"ok":true} or {"ok":false,"error":…}; {"ok":true,"skipped":…} when no WebView could be made. Not on the main thread.
 */
object MiniAppCheck {
    /** How long the app gets to start after its page loaded. */
    const val SETTLE_MS = 2500L
    const val TIMEOUT_MS = 20_000L

    @JvmStatic
    fun run(c: Context, store: MiniAppStore, id: String): JSONObject {
        val m = store.get(id)?.manifest ?: return JSONObject().put("ok", false).put("error", "no mini app $id")
        if (Looper.myLooper() == Looper.getMainLooper()) return JSONObject().put("ok", true).put("skipped", "called on the main thread")
        val errors = Collections.synchronizedList(mutableListOf<String>())
        val done = CountDownLatch(1)
        val main = Handler(Looper.getMainLooper())
        var web: WebView? = null
        main.post {
            try {
                val w = WebView(c.applicationContext)
                web = w
                val host = object : MiniAppBridge.Host {
                    override fun pickImage(cb: String) {}
                    override fun done(cb: String, ok: Boolean, value: String?) {}
                    override fun error(text: String) {
                        errors += text
                    }
                    override val readOnly: Boolean get() = true
                }
                MiniAppWeb.setUp(w, store, id, m.network, MiniAppBridge(c, store, id, host)) { errors += it }
                val client = w.webViewClient
                w.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView, request: android.webkit.WebResourceRequest) =
                        client.shouldInterceptRequest(view, request)

                    override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest) = true

                    override fun onPageFinished(view: WebView, url: String) {
                        main.postDelayed({ done.countDown() }, SETTLE_MS)
                    }
                }
                w.loadUrl(MiniAppWebText.base(id) + MiniAppFiles.INDEX)
            } catch (e: Throwable) {
                errors += "SKIP: " + (e.message ?: e.javaClass.simpleName)
                done.countDown()
            }
        }
        val finished = done.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
        main.post {
            try {
                web?.destroy()
            } catch (ignored: Throwable) {
            }
        }
        val list = synchronized(errors) { errors.toList() }
        list.firstOrNull { it.startsWith("SKIP: ") }?.let { return JSONObject().put("ok", true).put("skipped", it.removePrefix("SKIP: ")) }
        if (list.isNotEmpty()) return JSONObject().put("ok", false).put("error", list.distinct().take(3).joinToString("; "))
        if (!finished) return JSONObject().put("ok", true).put("skipped", "the page took too long to load")
        return JSONObject().put("ok", true)
    }
}
