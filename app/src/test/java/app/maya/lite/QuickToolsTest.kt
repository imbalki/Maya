package app.maya.lite

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * AG-1, PC-2, PC-4 (owner-approved plan, points 3 and 4): the quick helper calls Maya's own screen tools by their
 * Tools.call names (no separate implementation), re-reads the screen after every action, and doesn't answer from
 * its own knowledge when the task says to use an app.
 */
class QuickToolsTest {
    /** The tool names Tools.call's switch handles, read from its source (the one entry point agents use too). */
    private fun toolsCallNames(): Set<String> {
        val src = listOf("src/main/java/app/maya/Tools.java", "app/src/main/java/app/maya/Tools.java")
            .map { File(it) }.firstOrNull { it.isFile }
        assertNotNull("Tools.java not found from " + File(".").absolutePath, src)
        return Regex("""case "([a-z_]+)":""").findAll(src!!.readText()).map { it.groupValues[1] }.toSet()
    }

    @Test
    fun ag1_everyQuickHelperTool_isABuddyToolsEntryPoint() {
        val names = toolsCallNames()
        for (t in QuickTools.SCREEN_TOOLS + QuickTools.CONFIRM + QuickTools.ASK) {
            assertTrue("$t is not a Tools.call name", t in names)
        }
    }

    @Test
    fun ag1_actionsMapToTheScreenTools() {
        assertEquals("read_screen", QuickTools.toolFor("read_screen"))
        assertEquals("find", QuickTools.toolFor("find"))
        assertEquals("tap", QuickTools.toolFor("tap"))
        assertEquals("tap", QuickTools.toolFor("tap_text"))
        assertEquals("type_text", QuickTools.toolFor("type"))
        assertEquals("swipe", QuickTools.toolFor("swipe"))
        assertEquals("scroll", QuickTools.toolFor("scroll"))
        assertEquals("open_app", QuickTools.toolFor("open_app"))
        assertEquals("press", QuickTools.toolFor("back"))
        assertEquals("press", QuickTools.toolFor("home"))
        assertEquals("back", QuickTools.button("back"))
        assertEquals("home", QuickTools.button("home"))
        assertNull(QuickTools.toolFor("done"))
        // every action the model may give is either a screen tool or one of the helper's own built from them
        // (AG-1, phone test 14: add_row writes Maya's price table; share_table is built from WhatsApp's sends)
        // (phone test 15: search_store opens the store's search in Maya's browser and reads its product cards)
        val own = setOf("call", "send_sms", "whatsapp", "done", "send_screenshot", "add_row", "share_table", "search_store",
            // (phone test 21: send_mail presses Gmail's Send; keep_note shares the picture to Keep and saves it)
            "send_mail", "keep_note")
        for (k in LitePrompt.KINDS) assertTrue(k, QuickTools.toolFor(k) != null || k in own)
    }

    @Test
    fun ag1_parse_homeFindSwipe() {
        assertEquals("home", LitePrompt.parse("""{"action":"home"}""")!!.kind)
        assertEquals("home", LitePrompt.parse("""{"action":"press","button":"home"}""")!!.kind)
        val f = LitePrompt.parse("""{"action":"find","text":"Wi-Fi"}""")!!
        assertEquals("find", f.kind)
        assertEquals("Wi-Fi", f.args.getString("text"))
        val s = LitePrompt.parse("""{"action":"swipe","x1":500,"y1":1500,"x2":500,"y2":400}""")!!
        assertEquals("swipe", s.kind)
        assertEquals(400, s.args.getInt("y2"))
        assertEquals("scroll", LitePrompt.parse("""{"action":"swipe","direction":"up"}""")!!.kind)
        assertTrue(LitePrompt.systemCloud("Open Settings and turn on Wi-Fi").contains("\"home\""))
    }

    private val home = """
## App window [com.android.launcher] "Home" (active)
[0] TextView "Settings" @100,200 {click}
""".trimIndent()

    private fun run(task: String, answers: List<String>, reply: (String, JSONObject) -> String = { _, _ -> "ok" }):
        Pair<List<Pair<String, JSONObject>>, List<JSONObject>> {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val events = mutableListOf<JSONObject>()
        val q = ArrayDeque(answers)
        LiteAgent("s", { q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }, { n, a ->
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") home else reply(n, a)
        }, { events += it }, { false }, cloud = true).run(task, "")
        return calls to events
    }

    @Test
    fun ag1_quickHelper_callsOnlyToolsEntryPoints_andRereadsAfterEachAction() {
        val (calls, _) = run("Open Settings and find Wi-Fi", listOf(
            """{"action":"home"}""",
            """{"action":"tap_text","text":"Settings"}""",
            """{"action":"find","text":"Wi-Fi"}""",
            """{"action":"swipe","x1":500,"y1":1500,"x2":500,"y2":400}""",
            """{"action":"done","answer":"Wi-Fi is on the screen."}""",
        )) { n, _ -> if (n == "find") "FOUND after 1 scroll: \"Wi-Fi\" at 300,900." else "ok" }
        val names = toolsCallNames()
        for ((n, _) in calls) assertTrue("$n is not a Tools.call name", n in names)
        val acts = calls.map { it.first }
        assertEquals(listOf("press", "tap", "find", "swipe"), acts.filter { it != "read_screen" })
        assertEquals("home", calls.first { it.first == "press" }.second.getString("button"))
        assertEquals(0, calls.first { it.first == "tap" }.second.getInt("element"))
        // a read of the screen follows every action
        for ((i, n) in acts.withIndex()) if (n != "read_screen") assertEquals("read after $n", "read_screen", acts.getOrNull(i + 1))
    }

    @Test
    fun ag1_useTheApp_ownAnswerRefused() {
        val (calls, events) = run("Use the calculator app to work out 7 times 8", listOf(
            """{"action":"done","answer":"56"}""",
            """{"action":"done","answer":"56"}""",
        ))
        val result = events.last { it.getString("type") == "result" }.getString("result")
        assertEquals(HiddenScreen.NO_APP_ANSWER, result)
        assertTrue(calls.none { it.first == "open_app" })
    }
}
