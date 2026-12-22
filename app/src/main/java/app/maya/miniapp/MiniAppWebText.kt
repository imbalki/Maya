package app.maya.miniapp

/**
 * MA-3, MA-2: what Maya's host serves a mini app, kept pure: the page's address, the bridge script put first in
 * index.html, the page's content security policy (no network unless the manifest asks), and file types.
 */
object MiniAppWebText {
    /** WebView's reserved host for an app's own files (never a real site). */
    const val HOST = "appassets.androidplatform.net"
    const val SHIM_NAME = "__maya.js"

    @JvmStatic
    fun base(id: String): String = "https://$HOST/miniapp/$id/"

    /** The path inside app [id]'s folder for a request path ("/miniapp/<id>/files/a.jpg" → "files/a.jpg"), or null. */
    @JvmStatic
    fun relPath(id: String, path: String?): String? {
        val pre = "/miniapp/$id/"
        val p = path ?: return null
        if (!p.startsWith(pre)) return null
        return p.substring(pre.length).ifEmpty { MiniAppFiles.INDEX }
    }

    /** index.html with Maya's bridge script loaded before anything else on the page. */
    @JvmStatic
    fun inject(html: String): String {
        val tag = "<script src=\"$SHIM_NAME\"></script>"
        val head = Regex("(?i)<head(\\s[^>]*)?>").find(html)
        if (head != null) return html.substring(0, head.range.last + 1) + tag + html.substring(head.range.last + 1)
        val htmlTag = Regex("(?i)<html(\\s[^>]*)?>").find(html)
        if (htmlTag != null) return html.substring(0, htmlTag.range.last + 1) + "<head>" + tag + "</head>" + html.substring(htmlTag.range.last + 1)
        return tag + html
    }

    /** MA-2: no request leaves the app (fetch, pictures, styles, sockets) unless its manifest allows the network. */
    @JvmStatic
    fun csp(network: Boolean): String? = if (network) null else
        "default-src 'self' 'unsafe-inline' 'unsafe-eval' data: blob:; connect-src 'self'; img-src 'self' data: blob:; " +
            "media-src 'self' data: blob:; font-src 'self' data:; frame-src 'none'; object-src 'none'; form-action 'none'"

    @JvmStatic
    fun mime(rel: String): String = when (rel.substringAfterLast('.', "").lowercase()) {
        "html", "htm" -> "text/html"
        "js" -> "application/javascript"
        "css" -> "text/css"
        "json" -> "application/json"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "svg" -> "image/svg+xml"
        "csv" -> "text/csv"
        else -> "application/octet-stream"
    }

    /** Maya's bridge as the page sees it: window.maya over the native MayaNative object (MA-3). */
    val SHIM = """
(function () {
  var N = window.MayaNative, cbs = {}, n = 0, shareFn = null, pending = [];
  function parse(s) { try { return JSON.parse(s); } catch (e) { return null; } }
  function later(start) {
    return new Promise(function (resolve, reject) {
      var id = 'c' + (++n);
      cbs[id] = { resolve: resolve, reject: reject };
      try { start(id); } catch (e) { delete cbs[id]; reject(e); }
    });
  }
  window.__mayaDone = function (id, ok, value) {
    var c = cbs[id];
    if (!c) return;
    delete cbs[id];
    if (ok) c.resolve(value); else c.reject(new Error(value));
  };
  window.__mayaShare = function (path) {
    if (shareFn) { try { shareFn(path); } catch (e) { console.error(e); } } else pending.push(path);
  };
  window.addEventListener('error', function (e) {
    try { N.reportError(String(e.message || e) + (e.filename ? ' (' + e.filename.split('/').pop() + ':' + e.lineno + ')' : '')); } catch (x) {}
  });
  window.addEventListener('unhandledrejection', function (e) {
    try { N.reportError('Unhandled: ' + String(e.reason && e.reason.message || e.reason)); } catch (x) {}
  });
  var maya = {
    getData: function () { return parse(N.getData()) || { rows: [] }; },
    setData: function (d) { var r = N.setData(JSON.stringify(d)); if (r !== 'ok') throw new Error(r); return true; },
    rows: function () { var d = maya.getData(); return Array.isArray(d.rows) ? d.rows : []; },
    addRow: function (row) { var r = parse(N.addRow(JSON.stringify(row || {}))); if (!r) throw new Error('Not saved'); return r; },
    updateRow: function (id, fields) { return parse(N.updateRow(String(id), JSON.stringify(fields || {}))); },
    deleteRow: function (id) { return N.deleteRow(String(id)) === 'ok'; },
    pickImage: function () { return later(function (id) { N.pickImage(id); }); },
    ocr: function (path) { return later(function (id) { N.ocr(id, String(path)); }); },
    askModel: function (prompt) { return later(function (id) { N.askModel(id, String(prompt)); }); },
    toast: function (t) { N.toast(String(t)); },
    exportCsv: function (name) { return N.exportCsv(String(name || '')) === 'ok'; },
    setWidget: function (w) { return N.setWidget(JSON.stringify(w || {})) === 'ok'; },
    onShare: function (fn) { shareFn = fn; while (pending.length) window.__mayaShare(pending.shift()); },
    info: parse(N.info()) || {}
  };
  window.maya = maya;
})();
""".trim()
}
