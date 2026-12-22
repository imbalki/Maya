package app.maya.miniapp

import org.json.JSONObject
import java.io.File

/**
 * MA-1: Maya's mini apps on disk: one folder each under [root] (Maya's files/miniapps), holding the files the model
 * wrote (index.html, app.js, style.css, manifest.json), the app's data.json, widget.json (its own widget lines, if it
 * set any) and files/ (pictures picked or shared into it). Plain java.io, so it runs in JVM tests on a temp folder.
 */
class MiniAppStore(val root: File, private val now: () -> Long = { System.currentTimeMillis() }) {
    data class App(val manifest: MiniAppManifest, val dir: File, val updated: Long)

    /** Files the model writes; data.json is the app's own and an edit keeps it. */
    private val writable = setOf(MiniAppFiles.MANIFEST, MiniAppFiles.INDEX, MiniAppFiles.SCRIPT, MiniAppFiles.STYLE)

    fun dir(id: String): File {
        require(MiniAppManifest.validId(id)) { "not a mini app id: $id" }
        return File(root, id)
    }

    /** Every mini app, newest first; also updates [MiniAppIntent.known] (an edit names one). */
    fun list(): List<App> {
        val out = mutableListOf<App>()
        root.listFiles()?.forEach { d ->
            if (!d.isDirectory || !MiniAppManifest.validId(d.name)) return@forEach
            val m = MiniAppManifest.parse(read(File(d, MiniAppFiles.MANIFEST))) ?: return@forEach
            out += App(m.copy(id = d.name), d, File(d, MiniAppFiles.MANIFEST).lastModified())
        }
        out.sortByDescending { it.updated }
        MiniAppIntent.known = out.map { it.manifest.name.lowercase() }.toSet()
        return out
    }

    fun get(id: String): App? {
        if (!MiniAppManifest.validId(id)) return null
        val d = File(root, id)
        val m = MiniAppManifest.parse(read(File(d, MiniAppFiles.MANIFEST))) ?: return null
        return App(m.copy(id = id), d, File(d, MiniAppFiles.MANIFEST).lastModified())
    }

    /** The mini app named [name] (case and spacing don't matter), or null. */
    fun byName(name: String): App? {
        val n = name.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
        return list().firstOrNull { it.manifest.name.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim() == n }
    }

    /** A free folder name for a new app called [name]: its slug, or the slug with -2, -3… */
    fun freeId(name: String): String {
        val base = MiniAppManifest.slug(name).take(36).trim('-').ifEmpty { "mini-app" }
        var id = base
        var k = 2
        while (File(root, id).exists()) id = "$base-${k++}"
        return id
    }

    /**
     * MA-5: saves the files the model wrote. [id] null: a new app (a free folder from its name); else that app's
     * files are replaced by the ones given (others stay, and data.json stays unless it has none). The manifest's id is
     * the folder's, and [model] is noted in it. Returns the app as saved.
     */
    fun save(files: Map<String, String>, id: String? = null, model: String = ""): App {
        val m0 = MiniAppManifest.parse(files[MiniAppFiles.MANIFEST])
            ?: (id?.let { get(it)?.manifest } ?: throw IllegalArgumentException("manifest.json is missing or isn't valid"))
        val target = id ?: freeId(m0.name)
        val d = dir(target)
        d.mkdirs()
        val old = get(target)?.manifest
        val m = m0.copy(id = target, model = model.ifBlank { m0.model.ifBlank { old?.model.orEmpty() } },
            version = if (old != null) maxOf(old.version + 1, m0.version) else m0.version)
        for ((name, text) in files) {
            if (!MiniAppFiles.allowedName(name) || name == MiniAppFiles.MANIFEST || name == MiniAppFiles.DATA) continue
            if (name !in writable && !name.endsWith(".js") && !name.endsWith(".css") && !name.endsWith(".html")) continue
            write(File(d, name), text)
        }
        write(File(d, MiniAppFiles.MANIFEST), m.toJson().toString(2))
        val data = File(d, MiniAppFiles.DATA)
        if (!data.isFile) {
            val given = files[MiniAppFiles.DATA]?.let { MiniAppData.checked(it) }
            write(data, given ?: MiniAppData.empty().toString())
        }
        list()
        return App(m, d, File(d, MiniAppFiles.MANIFEST).lastModified())
    }

    /** The files the model wrote, by name (an edit sends them back to it); data.json left out. */
    fun sources(id: String): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        val d = dir(id)
        for (n in listOf(MiniAppFiles.MANIFEST, MiniAppFiles.INDEX, MiniAppFiles.SCRIPT, MiniAppFiles.STYLE)) {
            val f = File(d, n)
            if (f.isFile) out[n] = read(f)
        }
        d.listFiles()?.sortedBy { it.name }?.forEach { f ->
            if (f.isFile && f.name !in out && f.name != MiniAppFiles.DATA && f.name != WIDGET && MiniAppFiles.allowedName(f.name)) out[f.name] = read(f)
        }
        return out
    }

    fun data(id: String): JSONObject = MiniAppData.read(read(File(dir(id), MiniAppFiles.DATA)))

    fun setData(id: String, data: JSONObject) {
        val t = data.toString()
        require(t.length <= MiniAppData.MAX_CHARS) { "data is over 2 MB" }
        write(File(dir(id), MiniAppFiles.DATA), t)
    }

    /** The app's own widget lines (maya.setWidget), or null. */
    fun ownWidget(id: String): JSONObject? = read(File(dir(id), WIDGET)).takeIf { it.isNotBlank() }?.let {
        try {
            JSONObject(it)
        } catch (e: Exception) {
            null
        }
    }

    fun setOwnWidget(id: String, w: JSONObject?) {
        val f = File(dir(id), WIDGET)
        if (w == null) f.delete() else write(f, w.toString())
    }

    /** WI-3: what the home-screen widget shows for [id] now (null: no such app). */
    fun summary(id: String): WidgetSummary.View? {
        val a = get(id) ?: return null
        return WidgetSummary.render(a.manifest, data(id), now(), ownWidget(id))
    }

    /**
     * A file of the app's own folder by its relative path ("index.html", "files/a.jpg"), or null when the path leaves
     * the folder (MA-2: a mini app reads only its own files).
     */
    fun file(id: String, rel: String): File? {
        val d = dir(id)
        val p = rel.trim().trimStart('/')
        if (p.isEmpty() || p.contains('\\') || p.split('/').any { it == ".." || it == "." || it.isEmpty() }) return null
        val f = File(d, p)
        val base = d.canonicalPath + File.separator
        return if (f.canonicalPath.startsWith(base) && f.isFile) f else null
    }

    /** A new file for a picture in the app's files/ folder; returns its relative path and the file. */
    fun newPicture(id: String, ext: String = "jpg"): Pair<String, File> {
        val dir = File(dir(id), FILES).apply { mkdirs() }
        val e = ext.lowercase().filter { it.isLetterOrDigit() }.take(5).ifEmpty { "jpg" }
        var n = "img_" + now()
        var k = 1
        while (File(dir, "$n.$e").exists()) n = "img_" + now() + "_" + k++
        return "$FILES/$n.$e" to File(dir, "$n.$e")
    }

    fun delete(id: String): Boolean {
        val d = dir(id)
        val ok = d.exists() && d.deleteRecursively()
        list()
        return ok
    }

    companion object {
        const val WIDGET = "widget.json"
        const val FILES = "files"

        fun read(f: File): String = try {
            if (f.isFile) f.readText(Charsets.UTF_8) else ""
        } catch (e: Exception) {
            ""
        }

        /** Written whole or not at all (a temp file renamed over the old one). */
        fun write(f: File, text: String) {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, "." + f.name + ".tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(f)) {
                f.delete()
                if (!tmp.renameTo(f)) {
                    f.writeText(text, Charsets.UTF_8)
                    tmp.delete()
                }
            }
        }
    }
}
