package app.maya.miniapp

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.ConsoleMessage
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import java.io.FileInputStream

/**
 * MA-2, MA-3: a WebView set up to run one mini app: its own files only, served from WebView's reserved host (no
 * file:// access, no content:// access), Maya's bridge script first on the page, no request out of it unless its
 * manifest allows the network, no camera, microphone, location or pop-ups, and no way to leave its page.
 */
object MiniAppWeb {
    @SuppressLint("SetJavaScriptEnabled")
    @JvmStatic
    fun setUp(web: WebView, store: MiniAppStore, id: String, network: Boolean, bridge: Any, onError: (String) -> Unit) {
        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.setGeolocationEnabled(false)
        s.javaScriptCanOpenWindowsAutomatically = false
        s.setSupportMultipleWindows(false)
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        s.cacheMode = WebSettings.LOAD_NO_CACHE
        web.addJavascriptInterface(bridge, "MayaNative")
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                serve(store, id, network, request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                // (the app's own pages may load; nothing else, and nothing opens outside)
                return request.url.host != MiniAppWebText.HOST || MiniAppWebText.relPath(id, request.url.path) == null
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    onError(m.message() + (m.sourceId()?.substringAfterLast('/')?.takeIf { it.isNotEmpty() }?.let { " ($it:${m.lineNumber()})" } ?: ""))
                }
                return true
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                request.deny()
            }
        }
    }

    /** What the WebView gets for [url]: the app's own file, the bridge script, or nothing (blocked). */
    @JvmStatic
    fun serve(store: MiniAppStore, id: String, network: Boolean, url: Uri): WebResourceResponse? {
        if (url.host == MiniAppWebText.HOST) {
            val rel = MiniAppWebText.relPath(id, url.path) ?: return blocked(404)
            if (rel == MiniAppWebText.SHIM_NAME) return text("application/javascript", MiniAppWebText.SHIM)
            val f = store.file(id, rel) ?: return blocked(404)
            if (rel == MiniAppFiles.INDEX) {
                val headers = HashMap<String, String>()
                MiniAppWebText.csp(network)?.let { headers["Content-Security-Policy"] = it }
                headers["Cache-Control"] = "no-store"
                val html = MiniAppWebText.inject(MiniAppStore.read(f))
                return WebResourceResponse("text/html", "utf-8", 200, "OK", headers, ByteArrayInputStream(html.toByteArray(Charsets.UTF_8)))
            }
            return WebResourceResponse(MiniAppWebText.mime(rel), "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"), FileInputStream(f))
        }
        val scheme = url.scheme?.lowercase()
        if (network && (scheme == "https" || scheme == "http")) return null
        if (scheme == "data" || scheme == "blob") return null
        return blocked(403)
    }

    private fun text(mime: String, body: String) =
        WebResourceResponse(mime, "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(body.toByteArray(Charsets.UTF_8)))

    private fun blocked(code: Int) =
        WebResourceResponse("text/plain", "utf-8", code, if (code == 404) "Not Found" else "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    /** A plain context check: is a WebView usable on this phone now (its package can be missing or updating)? */
    @JvmStatic
    fun available(c: Context): Boolean = try {
        WebView.getCurrentWebViewPackage() != null || c.packageManager.hasSystemFeature("android.software.webview")
    } catch (e: Exception) {
        false
    }
}
