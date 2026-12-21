package app.maya.models

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import java.io.File

/** What the catalogue needs to know about this phone (LM-1, LM-2, VO-5). */
object PhoneInfo {
    /** Total RAM as Android reports it (a bit under what the box says); 0 if it doesn't say. */
    fun totalRam(c: Context): Long {
        val am = c.getSystemService(ActivityManager::class.java) ?: return 0
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return mi.totalMem
    }

    /** RAM other apps can still get right now. */
    fun freeRam(c: Context): Long {
        val am = c.getSystemService(ActivityManager::class.java) ?: return 0
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return mi.availMem
    }

    /** Free storage where models are kept. */
    fun freeDisk(dir: File): Long = try {
        dir.mkdirs()
        StatFs(dir.path).availableBytes
    } catch (e: Exception) {
        0
    }
}

/**
 * LM-1/VO-5 on the phone: the seed list from the APK's assets, a Hub fetch cached for 24 hours, merged. Downloads
 * go to `files/models`, test results to `files/models/tests.json`.
 */
class ModelCatalogue(private val c: Context) {
    val root: File get() = File(c.filesDir, "models")
    val downloader: ModelDownloader by lazy { ModelDownloader(root) }
    val tests: ModelTestStore by lazy { ModelTestStore(File(root, "tests.json")) }
    // "-2": lists cached before the LM-1 size and chat-only fixes (phone test 2) are not read again
    private val cache get() = File(root, "hub-cache-2.json")

    fun seed(): List<ModelEntry> = c.assets.open("models/seed.json").use { SeedJson.parse(it.readBytes().toString(Charsets.UTF_8)) }

    /** The cached Hub entries, if fetched in the last 24 hours (or [anyAge]). */
    fun cached(anyAge: Boolean = false): List<ModelEntry>? {
        val f = cache
        if (!f.isFile) return null
        if (!anyAge && System.currentTimeMillis() - f.lastModified() > 24 * 3600_000L) return null
        return try {
            SeedJson.parse(f.readText()).filter { HfCatalogueFetcher.keepCached(it) } // LM-1 phone test 4
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Everything to list: seed plus Hub entries (fresh, cached, or none when offline). [online] is false when the
     * Hub couldn't be reached and nothing was cached. Not on the main thread when [refresh] is true.
     */
    fun load(refresh: Boolean): Pair<List<ModelEntry>, Boolean> {
        val seed = seed()
        var hub = if (refresh) null else cached()
        var online = true
        if (hub == null) {
            val r = HfCatalogueFetcher().fetch()
            if (r.online) {
                hub = r.entries
                try {
                    root.mkdirs()
                    cache.writeText(SeedJson.write(r.entries))
                } catch (ignored: Exception) {
                }
            } else {
                hub = cached(anyAge = true) ?: emptyList()
                online = false
            }
        }
        return mergeCatalogue(seed, hub) to online
    }
}
