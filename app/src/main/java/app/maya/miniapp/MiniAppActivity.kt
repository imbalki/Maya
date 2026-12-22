package app.maya.miniapp

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.webkit.WebView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import app.maya.MiniAppGlue
import org.json.JSONObject

/**
 * MA-3: one mini app, full screen: a slim bar with its name and a menu (home-screen widget, share as CSV, delete),
 * and the app itself in a sandboxed WebView ([MiniAppWeb]). Opened from My mini apps, its widget (WI-3), Maya's quick
 * helper, or a picture shared to it (MA-4: handed to the app's maya.onShare). [EXTRA_PIN] asks the home screen to add
 * its widget (it must come from a screen in front, so the quick helper's pin_mini_app opens this first).
 */
class MiniAppActivity : ComponentActivity() {
    private lateinit var store: MiniAppStore
    private var web: WebView? = null
    private var container: android.widget.FrameLayout? = null
    private var id: String = ""
    private var nameView: TextView? = null
    private var loaded = false
    private val shares = ArrayDeque<String>()
    private var pickCb: String? = null

    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> picked(uri) }

    private val px: (Int) -> Int = { dp -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp.toFloat(), resources.displayMetrics).toInt() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = MiniAppGlue.store(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            fitsSystemWindows = true
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(16), px(8), px(4), px(8))
            setBackgroundColor(Color.parseColor("#FFF7F2"))
        }
        nameView = TextView(this).apply {
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#2A2320"))
            maxLines = 1
        }
        bar.addView(nameView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val more = TextView(this).apply {
            text = "\u22ee"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#2A2320"))
            contentDescription = "More"
            setPadding(px(14), px(4), px(14), px(4))
            setOnClickListener { menu(it) }
        }
        bar.addView(more)
        root.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val box = android.widget.FrameLayout(this)
        container = box
        root.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val v = web
                if (v != null && v.canGoBack()) v.goBack() else finish()
            }
        })
        open(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        open(intent)
    }

    private fun open(i: Intent) {
        val want = i.getStringExtra(EXTRA_ID).orEmpty()
        val app = store.get(want)
        if (app == null) {
            Toast.makeText(this, "That mini app isn't here any more.", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        i.getStringExtra(EXTRA_SHARE)?.let { shares.addLast(it) }
        if (want != id) {
            id = want
            loaded = false
            nameView?.text = app.manifest.name
            val old = web
            val w = WebView(this)
            container?.removeAllViews()
            container?.addView(w, android.widget.FrameLayout.LayoutParams(-1, -1))
            old?.destroy()
            web = w
            MiniAppWeb.setUp(w, store, id, app.manifest.network, MiniAppBridge(this, store, id, host)) { e -> android.util.Log.w("Maya", "mini app $id: $e") }
            val client = w.webViewClient
            w.webViewClient = object : android.webkit.WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: android.webkit.WebResourceRequest) =
                    client.shouldInterceptRequest(view, request)

                override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest) =
                    client.shouldOverrideUrlLoading(view, request)

                override fun onPageFinished(view: WebView, url: String) {
                    loaded = true
                    deliverShares()
                }
            }
            w.loadUrl(MiniAppWebText.base(id) + MiniAppFiles.INDEX)
        } else if (loaded) deliverShares()
        if (i.getBooleanExtra(EXTRA_PIN, false)) {
            i.removeExtra(EXTRA_PIN)
            pin()
        }
    }

    private fun deliverShares() {
        val w = web ?: return
        while (shares.isNotEmpty()) w.evaluateJavascript(ShareRoute.script(shares.removeFirst()), null)
    }

    private val host = object : MiniAppBridge.Host {
        override fun pickImage(cb: String) {
            pickCb?.let { done(it, true, null) }
            pickCb = cb
            try {
                picker.launch("image/*")
            } catch (e: Exception) {
                pickCb = null
                done(cb, false, "Couldn't open the picture picker")
            }
        }

        override fun done(cb: String, ok: Boolean, value: String?) {
            runOnUiThread {
                val v = if (value == null) "null" else JSONObject.quote(value)
                web?.evaluateJavascript("window.__mayaDone(" + JSONObject.quote(cb) + "," + ok + "," + v + ")", null)
            }
        }

        override fun share(uri: Uri, mime: String, title: String) {
            val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, title)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(send, title))
        }
    }

    private fun picked(uri: Uri?) {
        val cb = pickCb ?: return
        pickCb = null
        if (uri == null) {
            host.done(cb, true, null)
            return
        }
        Thread({
            try {
                host.done(cb, true, copyIn(this, store, id, uri, contentResolver.getType(uri)))
            } catch (e: Exception) {
                host.done(cb, false, "Couldn't keep that picture: " + (e.message ?: "error"))
            }
        }, "miniapp-pick").start()
    }

    private fun menu(anchor: View) {
        val m = PopupMenu(this, anchor)
        m.menu.add(0, 1, 0, "Add to home screen")
        m.menu.add(0, 2, 1, "Share as CSV")
        m.menu.add(0, 3, 2, "My mini apps")
        m.menu.add(0, 4, 3, "Delete this mini app")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> pin()
                2 -> web?.evaluateJavascript("window.maya && window.maya.exportCsv()", null)
                3 -> startActivity(Intent(this, MiniAppsActivity::class.java))
                4 -> confirmDelete()
            }
            true
        }
        m.show()
    }

    private fun pin() {
        val name = store.get(id)?.manifest?.name ?: return
        val said = MiniAppWidget.requestPin(this, id)
        if (said != null) Toast.makeText(this, said, Toast.LENGTH_LONG).show()
        else Toast.makeText(this, "Tap Add to put \u201c$name\u201d on your home screen.", Toast.LENGTH_SHORT).show()
    }

    private fun confirmDelete() {
        val name = store.get(id)?.manifest?.name ?: return
        AlertDialog.Builder(this).setTitle("Delete \u201c$name\u201d?")
            .setMessage("Its data and pictures go too. This can't be undone.")
            .setPositiveButton("Delete") { _, _ ->
                store.delete(id)
                MiniAppWidget.refresh(this, id)
                finish()
            }
            .setNegativeButton("Keep it", null).show()
    }

    override fun onDestroy() {
        web?.destroy()
        web = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_ID = "app.maya.miniapp.ID"
        const val EXTRA_SHARE = "app.maya.miniapp.SHARE"
        const val EXTRA_PIN = "app.maya.miniapp.PIN"

        @JvmStatic
        fun intent(c: Context, id: String): Intent = Intent(c, MiniAppActivity::class.java).putExtra(EXTRA_ID, id)

        /** A picture copied into app [id]'s files/ folder; its path there ("files/img_….jpg"). Not on the main thread. */
        @JvmStatic
        fun copyIn(c: Context, store: MiniAppStore, id: String, uri: Uri, mime: String?): String {
            val ext = when (mime?.lowercase()) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/gif" -> "gif"
                else -> "jpg"
            }
            val (rel, f) = store.newPicture(id, ext)
            val input = c.contentResolver.openInputStream(uri) ?: throw IllegalStateException("the picture can't be read")
            input.use { inp ->
                f.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > 20L * 1024 * 1024) {
                            f.delete()
                            throw IllegalStateException("the picture is over 20 MB")
                        }
                        out.write(buf, 0, n)
                    }
                }
            }
            return rel
        }
    }
}
