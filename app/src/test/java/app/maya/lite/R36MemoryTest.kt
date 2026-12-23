package app.maya.lite

import app.maya.approvals.PendingCards
import app.maya.approvals.Refusals
import app.maya.approvals.TaskIntent
import app.maya.run.RunCleanup
import app.maya.run.RunStop
import app.maya.ui.PanelTrim
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.ref.WeakReference

/**
 * AG-1, r36 (phone run 29: Maya's memory grew task after task and wasn't given back: 109 MB idle at the start, 320 MB
 * idle after 17 tasks, peak 539 MB): after any number of runs, the app-wide per-run maps hold nothing, whatever way the
 * runs ended, and no picture of the screen is kept once a run is over.
 */
class R36MemoryTest {
    private class Phone(var screen: String) {
        val on = mutableMapOf<String, (JSONObject) -> String>()
        fun tool(n: String, a: JSONObject): String {
            if (n == "read_screen") return screen
            return on[n]?.invoke(a) ?: "ok"
        }
    }

    private class Fake : LitePhone {
        override fun contacts(name: String) = listOf("big friend" to "98765 43210").filter { it.first.contains(name, true) }
        override fun international(number: String): String? = "+91" + number.filter { it.isDigit() }.takeLast(10)
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?) = Direct(Direct.Status.DONE)
    }

    private val screen = "## App window [com.android.settings] \"Settings\" (active)\n[0] TextView \"Wi-Fi\" @200,300 {click}\n" +
        "[1] TextView \"Battery\" @200,400 {click}"

    /** Pictures the fake phone made, held weakly: none may stay reachable once the runs are over. */
    private val pictures = mutableListOf<WeakReference<String>>()

    /** One run on the pretend phone; per-run state is put in the app-wide maps the way Maya's tools do. */
    private fun fakeRun(session: String, throwAtEnd: Boolean = false) {
        val p = Phone(screen)
        p.on[ScreenToModel.TOOL] = {
            // a fresh picture each time (about 300 KB of base64), as Maya's model_view makes one
            val img = "IMAGE " + "QUJD".repeat(75_000) + session.length
            pictures += WeakReference(img)
            img
        }
        p.on["tap"] = { a ->
            // what Maya's phone tools record while a run goes
            Refusals.INSTANCE.record(session, listOf("app:com.whatsapp"), "the user said no")
            MessageGuard.forChat(session).record("big friend", "hello " + a, System.currentTimeMillis())
            "Tapped."
        }
        val answers = ArrayDeque(listOf("""{"action":"tap","id":0}""", """{"action":"tap","id":1}""", """{"action":"done","answer":"Done."}"""))
        val model = { _: List<Pair<String, String>> ->
            // a request that never said it was over (its canceller left behind)
            RunStop.whileWaiting(session, Runnable { })
            if (throwAtEnd && answers.size == 1) throw IllegalStateException("The online service had a problem.")
            answers.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}"""
        }
        val a = LiteAgent(session, model, p::tool, { }, { false }, phone = Fake(), cloud = true, sleep = {}, ownSms = false,
            vision = { m, _ -> model(m) })
        try {
            a.run("Open Settings and look at Wi-Fi and Battery", "")
        } catch (ignored: Exception) {
        }
    }

    private fun perRun(): Map<String, Int> = RunCleanup.sizes().filterKeys {
        it in setOf("task intents", "stop cancellers", "refusals", "sent messages")
    }

    @Test
    fun ag1_r36_afterManyRuns_appWideMapsAreEmpty() {
        for (i in 1..20) fakeRun("r36-mem-$i", throwAtEnd = i % 5 == 0)
        assertEquals(mapOf("task intents" to 0, "stop cancellers" to 0, "refusals" to 0, "sent messages" to 0), perRun())
        for (i in 1..20) assertNull(TaskIntent.task("r36-mem-$i"))
    }

    @Test
    fun ag1_r36_afterRuns_noPictureOfTheScreenIsKept() {
        for (i in 1..6) fakeRun("r36-pic-$i")
        assertTrue("the fake phone made pictures", pictures.isNotEmpty())
        var left = pictures.count { it.get() != null }
        var tries = 0
        while (left > 0 && tries++ < 20) {
            System.gc()
            Thread.sleep(50)
            left = pictures.count { it.get() != null }
        }
        assertEquals("pictures still reachable after the runs ended", 0, left)
    }

    @Test
    fun ag1_r36_stoppedRun_keepsOnlyItsStopMark_untilTheNextRun() {
        val s = "r36-stop"
        RunStop.stop(s)
        RunStop.whileWaiting(s, Runnable { }) // (stopped: runs at once and goes)
        TaskIntent.begin(s, "Send a text to big friend")
        RunCleanup.ended(s)
        assertTrue(RunStop.isStopped(s)) // (a late call from the run being killed is still refused)
        assertNull(TaskIntent.task(s))
        RunStop.clear(s)
        assertFalse(RunStop.isStopped(s))
        assertEquals(0, RunStop.cancellerCount())
    }

    @Test
    fun ag1_r36_runCleanup_hooksRunOncePerName_andAnExceptionStopsNoOther() {
        val seen = mutableListOf<String>()
        RunCleanup.onEnded("r36 test a", { throw IllegalStateException("boom") })
        RunCleanup.onEnded("r36 test b", { seen += "b:$it" })
        RunCleanup.onEnded("r36 test b", { seen += "b2:$it" }) // (replaces the one before: a reconnect adds it again)
        RunCleanup.track("r36 test map", { seen.size })
        RunCleanup.ended("chat-1")
        RunCleanup.ended(null)
        assertEquals(listOf("b2:chat-1"), seen)
        assertEquals(1, RunCleanup.sizes()["r36 test map"])
        assertTrue(RunCleanup.leftover().contains("r36 test map 1"))
        RunCleanup.onEnded("r36 test a", { })
        RunCleanup.onEnded("r36 test b", { })
        RunCleanup.track("r36 test map", { 0 })
    }

    @Test
    fun ag1_r36_waitingCards_areWordsOnly_andGoWhenEnded() {
        val cards = PendingCards<Any>()
        val sinks = (1..10).map { Any() }
        for ((i, s) in sinks.withIndex()) cards.add(PendingCards.Card(s, "chat-$i", "Which address?", listOf("a@b.c"), null, 0, false, null, null, 0L))
        sinks.forEach { cards.remove(it) }
        assertEquals(0, cards.size())
        // a runaway that never ends its cards is bounded
        repeat(PendingCards.MAX + 10) { cards.add(PendingCards.Card(Any(), null, "Q$it", null, null, 0, false, null, null, 0L)) }
        assertEquals(PendingCards.MAX, cards.size())
        assertEquals("Q10", cards.all().first().text)
    }

    @Test
    fun ag1_r36_panel_keepsTheNewestViewsOnly() {
        assertEquals(0, PanelTrim.toRemove(10))
        assertEquals(0, PanelTrim.toRemove(PanelTrim.MAX_VIEWS))
        assertEquals(5, PanelTrim.toRemove(PanelTrim.MAX_VIEWS + 5))
    }
}
