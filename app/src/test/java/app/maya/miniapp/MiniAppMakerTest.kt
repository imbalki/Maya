package app.maya.miniapp

import app.maya.lite.LiteAgent
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * MA-5 (owner-approved "Maya writes, Maya runs"): the user's model writes the files, Maya checks, saves, opens the
 * app and offers its widget; a change sends the app's files back; a code error gets one fix round.
 */
class MiniAppMakerTest {
    private val root: File = Files.createTempDirectory("maker").toFile()
    private val store = MiniAppStore(root)

    @After
    fun clean() {
        root.deleteRecursively()
        MiniAppIntent.known = emptySet()
    }

    /** Maya's tools as the phone would answer them, on a temp folder; the check answers from [checks] in turn. */
    private inner class Phone(val checks: ArrayDeque<String> = ArrayDeque(), val pin: String = "ANSWER: \u201cAdd widget\u201d") {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to a
            return when (n) {
                MiniAppMaker.T_LIST -> JSONArray().also { arr -> store.list().forEach { arr.put(JSONObject().put("id", it.manifest.id).put("name", it.manifest.name)) } }.toString()
                MiniAppMaker.T_READ -> MiniAppFiles.format(store.sources(a.getString("id")))
                MiniAppMaker.T_SAVE -> {
                    val fo = a.getJSONObject("files")
                    val files = fo.keys().asSequence().associateWith { fo.getString(it) }
                    val app = store.save(files, a.optString("id").ifEmpty { null }, a.optString("model"))
                    JSONObject().put("ok", true).put("id", app.manifest.id).put("name", app.manifest.name).toString()
                }
                MiniAppMaker.T_CHECK -> checks.removeFirstOrNull() ?: "{\"ok\":true}"
                MiniAppMaker.T_OPEN -> "Opened."
                MiniAppMaker.T_PIN -> "Asked the home screen to add it."
                "ask" -> pin
                else -> "ERROR: no tool $n"
            }
        }
    }

    private val tracker = """
=== FILE: manifest.json ===
{"id":"expense-tracker","name":"Expense tracker","description":"Payments from screenshots","share":{"accepts":"image/*","label":"Add a payment screenshot"},
 "widget":{"title":"Expenses","lines":[{"label":"This month","op":"sum","field":"amount","period":"month","prefix":"₹"},{"label":"Last","op":"last","field":"to","with":"amount"}]}}
=== FILE: index.html ===
<html><head><link rel="stylesheet" href="style.css"></head><body><table id="t"></table><script src="app.js"></script></body></html>
=== FILE: app.js ===
(function () {
  maya.onShare(async function (path) {
    try {
      var text = await maya.ocr(path);
      var json = await maya.askModel('Fields as JSON: date, time, amount, to, remarks. Text: ' + text);
      maya.addRow(JSON.parse(json.replace(/```(json)?/g, '')));
    } catch (e) { maya.toast('Could not read it: ' + e.message); }
  });
})();
=== FILE: style.css ===
body { font-family: sans-serif; }
=== FILE: data.json ===
{"rows":[]}
=== END ===
""".trim()

    @Test
    fun ma5_newWidget_written_checked_saved_opened_pinOffered() {
        val p = Phone()
        val asked = mutableListOf<List<Pair<String, String>>>()
        val said = mutableListOf<String>()
        val r = MiniAppMaker({ asked += it; tracker }, p::tool, { said += it }, { false }, "google/gemini-2.5-flash", "2026-12-22")
            .run("Build me a home-screen widget to track expenses from payment screenshots")
        assertFalse(r.text, r.failed)
        assertEquals("expense-tracker", r.id)
        assertEquals(1, asked.size)
        assertTrue(asked[0][0].second.contains("window.maya"))
        assertTrue(asked[0][1].second.contains("Build this mini app: Build me a home-screen widget"))
        assertTrue(said[0].contains("google/gemini-2.5-flash"))
        assertEquals(listOf(MiniAppMaker.T_LIST, MiniAppMaker.T_SAVE, MiniAppMaker.T_CHECK, MiniAppMaker.T_OPEN, "ask", MiniAppMaker.T_PIN), p.calls.map { it.first })
        assertEquals("google/gemini-2.5-flash", store.get("expense-tracker")!!.manifest.model)
        assertTrue(r.text, r.text.startsWith("Made \u201cExpense tracker\u201d"))
        assertTrue(r.text, r.text.contains("Add to a Maya mini app"))
        assertTrue(r.text, r.text.contains("tap Add"))
    }

    @Test
    fun ma5_codeError_oneFixRound_thenOk() {
        val p = Phone(ArrayDeque(listOf("{\"ok\":false,\"error\":\"Uncaught ReferenceError: render is not defined (app.js:3)\"}")))
        val asked = mutableListOf<List<Pair<String, String>>>()
        val fixed = "=== FILE: app.js ===\nfunction render() {}\nrender();\n=== END ==="
        val r = MiniAppMaker({ asked += it; if (asked.size == 1) tracker else fixed }, p::tool, {}, { false }, "m", "2026-12-22").run("make an expense tracker widget")
        assertFalse(r.text, r.failed)
        assertEquals(2, asked.size)
        assertTrue(asked[1][1].second.contains("render is not defined"))
        assertEquals("function render() {}\nrender();\n", store.sources("expense-tracker")["app.js"])
        assertEquals(2, p.calls.count { it.first == MiniAppMaker.T_SAVE })
    }

    @Test
    fun ma5_change_sendsTheFilesBack_keepsTheData() {
        val p = Phone(pin = "ANSWER: \u201cNot now\u201d")
        MiniAppMaker({ tracker }, p::tool, {}, { false }, "m", "2026-12-22").run("build an expense tracker widget")
        store.setData("expense-tracker", MiniAppData.read("{\"rows\":[{\"amount\":320,\"to\":\"Swiggy\"}]}"))
        p.calls.clear()
        val asked = mutableListOf<List<Pair<String, String>>>()
        val r = MiniAppMaker({ asked += it; "=== FILE: style.css ===\nbody { background: #fff7f2; }\n=== END ===" }, p::tool, {}, { false }, "m", "2026-12-22")
            .run("change my expense tracker to a peach background")
        assertFalse(r.text, r.failed)
        assertTrue(r.text.startsWith("Changed"))
        assertTrue(asked[0][1].second.contains("=== FILE: app.js ==="))
        assertEquals(MiniAppMaker.T_READ, p.calls[1].first)
        assertEquals("expense-tracker", p.calls.first { it.first == MiniAppMaker.T_SAVE }.second.getString("id"))
        assertTrue(store.sources("expense-tracker")["style.css"]!!.contains("fff7f2"))
        assertEquals(1, MiniAppData.rows(store.data("expense-tracker")).size)
        // (a change that doesn't ask for the widget isn't asked about it again)
        assertFalse(p.calls.any { it.first == "ask" })
    }

    @Test
    fun ma5_notAMiniApp_failsInPlainWords_andStopStops() {
        val r = MiniAppMaker({ "Sorry, I can't help with that." }, Phone()::tool, {}, { false }, "m", "2026-12-22").run("build a widget")
        assertTrue(r.failed)
        assertTrue(r.text, r.text.startsWith("Your model's answer wasn't a mini app"))
        val s = MiniAppMaker({ tracker }, Phone()::tool, {}, { true }, "m", "2026-12-22").run("build a widget")
        assertTrue(s.stopped)
    }

    @Test
    fun ma5_liteAgent_plansAMiniApp_andTheWriterMakesIt() {
        val p = Phone(pin = "ANSWER: \u201cNot now\u201d")
        val events = mutableListOf<JSONObject>()
        var stepModel = 0
        val agent = LiteAgent("s", { stepModel++; "{\"action\":\"done\",\"answer\":\"x\"}" }, p::tool, { events += it }, { false },
            cloud = true, planner = { "{\"job\":\"miniapp\",\"entities\":{},\"gaps\":[],\"plan\":{\"steps\":[\"write the widget\"],\"done\":\"it works\"}}" },
            plannerName = "test/planner", writer = { tracker }, writerName = "test/writer")
        agent.run("Build me a home-screen widget to track expenses: when I share a payment screenshot, read it and add a row " +
            "with date, time, amount, to whom and remarks, and let me add comments.", "")
        assertEquals(0, stepModel) // (no screen steps: the writer made it)
        assertEquals(app.maya.lite.Planner.Job.MINI_APP, agent.currentPlan!!.job)
        val result = events.last { it.getString("type") == "result" }.getString("result")
        assertTrue(result, result.startsWith("Made \u201cExpense tracker\u201d"))
        assertTrue(events.any { it.optString("text").startsWith("Planned with test/planner: a mini app") })
        assertTrue(p.calls.any { it.first == MiniAppMaker.T_SAVE })
    }

    @Test
    fun ma5_liteAgent_plannerSaysCoding_MayasRulesMakeItAMiniApp_noQuestions() {
        val p = Phone(pin = "ANSWER: \u201cNot now\u201d")
        val events = mutableListOf<JSONObject>()
        val agent = LiteAgent("s", { "{\"action\":\"done\",\"answer\":\"x\"}" }, p::tool, { events += it }, { false },
            cloud = true, planner = { "{\"job\":\"coding\",\"gaps\":[{\"kind\":\"other\",\"question\":\"Which currency?\",\"options\":[\"INR\",\"USD\"]}],\"plan\":{\"steps\":[\"code it\"]}}" },
            plannerName = "test/planner", writer = { tracker }, writerName = "test/writer")
        agent.run("create an expense tracker widget", "")
        assertEquals(app.maya.lite.Planner.Job.MINI_APP, agent.currentPlan!!.job)
        assertFalse(p.calls.any { it.first == "ask" && it.second.optString("question") == "Which currency?" })
        assertTrue(events.last { it.getString("type") == "result" }.getString("result").startsWith("Made"))
    }
}
