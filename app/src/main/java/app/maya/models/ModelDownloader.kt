package app.maya.models

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** LM-2: what the user sees before a download starts: its size, the memory it needs and whether it fits. */
data class DownloadPlan(
    /** Bytes still to fetch (a resumed download counts only what's missing). */
    val downloadBytes: Long,
    val totalBytes: Long,
    val memoryNeedBytes: Long,
    val fit: Fit,
    /** Free storage covers what's left plus 10%. */
    val enoughSpace: Boolean,
)

/** Thrown when the user stopped a download; its .part files stay so it can resume. */
class DownloadCancelled : IOException("Download stopped")

/**
 * LM-2: downloads an entry's files into `<root>/<entry id>/` with progress, resumes an interrupted file with an HTTP
 * Range request, checks each file's size (and SHA-256 when known) and only then gives it its real name. Pure JVM:
 * the app passes its files folder, tests a temp folder and a local server ([urlFor] swaps the address).
 */
class ModelDownloader(
    private val root: File,
    private val urlFor: (ModelEntry, ModelFile) -> String = { e, f -> e.url(f) },
) {
    fun interface Progress {
        fun onProgress(doneBytes: Long, totalBytes: Long)
    }

    fun dir(e: ModelEntry): File = File(root, e.id.replace(Regex("[^A-Za-z0-9._-]"), "_"))

    fun file(e: ModelEntry, f: ModelFile): File = File(dir(e), f.path.substringAfterLast('/'))

    private fun part(e: ModelEntry, f: ModelFile) = File(dir(e), f.path.substringAfterLast('/') + ".part")

    /** Every file is there at its full size. */
    fun isDownloaded(e: ModelEntry): Boolean = e.files.all { file(e, it).let { x -> x.isFile && x.length() == it.sizeBytes } }

    /** Bytes on the phone so far, finished files and .part files together. */
    fun bytesOnPhone(e: ModelEntry): Long = e.files.sumOf { f ->
        val done = file(e, f)
        if (done.isFile) done.length() else part(e, f).let { if (it.isFile) it.length() else 0L }
    }

    fun plan(e: ModelEntry, freeDiskBytes: Long, totalRamBytes: Long): DownloadPlan {
        val left = (e.sizeBytes - bytesOnPhone(e)).coerceAtLeast(0)
        return DownloadPlan(
            downloadBytes = left,
            totalBytes = e.sizeBytes,
            memoryNeedBytes = e.memoryNeedBytes,
            fit = modelFit(e.memoryNeedBytes, totalRamBytes),
            enoughSpace = freeDiskBytes >= left + left / 10,
        )
    }

    /** Downloads what's missing; returns the entry's folder. Throws [DownloadCancelled] or an IOException. */
    @Throws(IOException::class)
    fun download(e: ModelEntry, progress: Progress? = null, cancel: AtomicBoolean = AtomicBoolean(false)): File {
        val d = dir(e)
        if (!d.isDirectory && !d.mkdirs()) throw IOException("Can't make folder $d")
        var before = 0L
        for (f in e.files) {
            val out = file(e, f)
            if (!(out.isFile && out.length() == f.sizeBytes)) {
                fetch(e, f, cancel) { done -> progress?.onProgress(before + done, e.sizeBytes) }
            }
            before += f.sizeBytes
            progress?.onProgress(before, e.sizeBytes)
        }
        return d
    }

    private fun fetch(e: ModelEntry, f: ModelFile, cancel: AtomicBoolean, onBytes: (Long) -> Unit) {
        val part = part(e, f)
        var have = if (part.isFile) part.length() else 0L
        if (have > f.sizeBytes) {
            part.delete(); have = 0
        }
        if (have < f.sizeBytes || f.sizeBytes == 0L) {
            val con = URL(urlFor(e, f)).openConnection() as HttpURLConnection
            try {
                con.connectTimeout = 20_000
                con.readTimeout = 60_000
                con.instanceFollowRedirects = true
                if (have > 0) con.setRequestProperty("Range", "bytes=$have-")
                val code = con.responseCode
                val append = when {
                    code == 206 && have > 0 -> true
                    code == 200 -> false // the server sent the whole file: start again
                    code == 416 && have == f.sizeBytes -> null
                    else -> throw IOException("HTTP $code for ${f.path}")
                }
                if (append != null) {
                    if (!append) have = 0
                    con.inputStream.use { input -> copy(input, part, append, have, cancel, onBytes) }
                }
            } finally {
                con.disconnect()
            }
        }
        val got = part.length()
        if (f.sizeBytes > 0 && got != f.sizeBytes) throw IOException("${f.path}: got $got bytes, expected ${f.sizeBytes}")
        if (f.sha256 != null) {
            val sum = sha256(part)
            if (!sum.equals(f.sha256, ignoreCase = true)) {
                part.delete() // damaged: the next try starts from nothing
                throw IOException("${f.path}: the file is damaged (checksum differs). Try again.")
            }
        }
        val out = file(e, f)
        out.delete()
        if (!part.renameTo(out)) throw IOException("Can't rename ${part.name}")
    }

    private fun copy(input: InputStream, part: File, append: Boolean, start: Long, cancel: AtomicBoolean, onBytes: (Long) -> Unit) {
        FileOutputStream(part, append).use { out ->
            val buf = ByteArray(64 * 1024)
            var done = start
            var lastReport = 0L
            while (true) {
                if (cancel.get()) throw DownloadCancelled()
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                done += n
                if (done - lastReport >= 1 shl 20) {
                    onBytes(done); lastReport = done
                }
            }
            onBytes(done)
        }
    }

    /**
     * LM-2 phone test 4: everything in the entry's folder, the engine's own cache beside the model included (LiteRT-LM
     * wrote about 788 MB there for Gemma 4 E2B): what deleting it frees.
     */
    fun bytesInFolder(e: ModelEntry): Long = dir(e).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Removes the entry's folder: finished files, unfinished ones and the engine's cache in it. */
    fun delete(e: ModelEntry): Boolean = dir(e).deleteRecursively()

    companion object {
        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
