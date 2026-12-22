package app.maya.miniapp

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** MA-1, MA-2, MA-4, WI-3: mini apps on disk, their data kept, their folder closed to them, the share route. */
class MiniAppStoreTest {
    private val root: File = Files.createTempDirectory("miniapps").toFile()
    private val store = MiniAppStore(root) { 1_766_400_000_000L }

    @After
    fun clean() {
        root.deleteRecursively()
        MiniAppIntent.known = emptySet()
    }

    private val files = linkedMapOf(
        "manifest.json" to "{\"name\":\"Expense tracker\",\"share\":{\"accepts\":\"image/*\"},\"widget\":{\"title\":\"Expenses\",\"lines\":[{\"label\":\"Entries\",\"op\":\"count\"}]}}",
        "index.html" to "<html><body><script src=\"app.js\"></script></body></html>",
        "app.js" to "maya.rows();",
        "data.json" to "{\"rows\":[]}",
    )

    @Test
    fun ma1_save_list_get_andTheEditKeepsTheData() {
        val a = store.save(files, model = "@openrouter/google/gemini-2.5-flash")
        assertEquals("expense-tracker", a.manifest.id)
        assertEquals("@openrouter/google/gemini-2.5-flash", store.get("expense-tracker")!!.manifest.model)
        assertEquals(listOf("Expense tracker"), store.list().map { it.manifest.name })
        assertEquals(setOf("expense tracker"), MiniAppIntent.known)
        // a second app of the same name gets a folder of its own
        assertEquals("expense-tracker-2", store.save(files).manifest.id)
        // data the app saved stays through an edit (only app.js changes)
        store.setData("expense-tracker", MiniAppData.read("{\"rows\":[{\"amount\":320}]}"))
        val e = store.save(mapOf("app.js" to "maya.rows().length;", "data.json" to "{\"rows\":[]}"), "expense-tracker")
        assertEquals(2, e.manifest.version)
        assertEquals("maya.rows().length;", store.sources("expense-tracker")["app.js"])
        assertEquals(1, MiniAppData.rows(store.data("expense-tracker")).size)
        assertEquals("@openrouter/google/gemini-2.5-flash", e.manifest.model)
        // sources: the model's files only (never data.json or widget.json)
        store.setOwnWidget("expense-tracker", JSONObject("{\"lines\":[\"x\"]}"))
        assertEquals(setOf("manifest.json", "index.html", "app.js"), store.sources("expense-tracker").keys)
        assertNotNull(store.byName("expense  TRACKER"))
        assertTrue(store.delete("expense-tracker-2"))
        assertNull(store.get("expense-tracker-2"))
    }

    @Test
    fun ma2_aMiniAppReadsOnlyItsOwnFolder() {
        store.save(files)
        File(root, "other").mkdirs()
        File(root, "other/secret.txt").writeText("no")
        File(root, "outside.txt").writeText("no")
        assertNotNull(store.file("expense-tracker", "index.html"))
        assertNull(store.file("expense-tracker", "../other/secret.txt"))
        assertNull(store.file("expense-tracker", "../outside.txt"))
        assertNull(store.file("expense-tracker", "/etc/passwd"))
        assertNull(store.file("expense-tracker", "files/../../outside.txt"))
        assertNull(store.file("expense-tracker", "nothing.js"))
        val (rel, f) = store.newPicture("expense-tracker", "png")
        assertTrue(rel.startsWith("files/img_") && rel.endsWith(".png"))
        f.writeText("x")
        assertEquals(f.canonicalPath, store.file("expense-tracker", rel)!!.canonicalPath)
        assertFalse(store.newPicture("expense-tracker", "png").first == rel)
    }

    @Test
    fun wi3_summary_fromTheSavedData() {
        store.save(files)
        store.setData("expense-tracker", MiniAppData.read("{\"rows\":[{\"a\":1},{\"a\":2}]}"))
        assertEquals(WidgetSummary.View("Expenses", listOf("Entries: 2")), store.summary("expense-tracker"))
        assertNull(store.summary("nope"))
    }

    @Test
    fun ma4_shareRoute_straightToTheOneThatTakesPictures() {
        val takes = MiniAppManifest("expense-tracker", "Expense tracker", share = MiniAppManifest.Share())
        val plain = MiniAppManifest("petrol-log", "Petrol log")
        val takes2 = MiniAppManifest("receipts", "Receipts", share = MiniAppManifest.Share("image/png"))
        assertEquals(ShareRoute.Route.None, ShareRoute.pick(emptyList(), "image/jpeg"))
        assertEquals(ShareRoute.Route.Direct("expense-tracker"), ShareRoute.pick(listOf(plain, takes), "image/jpeg"))
        assertEquals(ShareRoute.Route.Choose(listOf("expense-tracker", "receipts")), ShareRoute.pick(listOf(takes, plain, takes2), "image/png"))
        assertEquals(ShareRoute.Route.Direct("expense-tracker"), ShareRoute.pick(listOf(takes, plain, takes2), "image/jpeg"))
        // none says it takes pictures: every app is offered (one: straight to it)
        assertEquals(ShareRoute.Route.Direct("petrol-log"), ShareRoute.pick(listOf(plain), "image/jpeg"))
        assertTrue(ShareRoute.accepts("*/*", "image/png"))
        assertFalse(ShareRoute.accepts("text/plain", "image/png"))
        assertEquals("window.__mayaShare && window.__mayaShare(\"files/img_1.jpg\");", ShareRoute.script("files/img_1.jpg"))
    }
}
