package app.maya.lite

import app.maya.lite.QuickRoute.Helper
import app.maya.run.ScreenGate
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-1, PC-5, phone test 13: phone tasks go to the quick helper and coding to OpenCode; a coding chat's follow-ups
 * stay with OpenCode; the quick helper never opens a terminal app; a calculation is finished in the app (= pressed,
 * the result read from the screen); "accessibility isn't connected" only when it really isn't.
 */
class PhoneTest13RouteTest {
    private fun route(text: String, afterCoding: Boolean = false) = QuickRoute.decide(text, "", true, afterCoding)

    @Test
    fun ag1_pt13_phoneVerbsAndAppNames_goToQuickHelper() {
        for (t in listOf(
            "Install Google Keep and make a note: Maya test", "Make a note in Google Keep: buy milk",
            "Create a note in the Keep app saying hello", "Calculator 17×23", "Search python tutorials on YouTube",
            "Install Spotify from the Play Store", "Create a new event in my calendar for tomorrow at 5",
            "Generate a QR code for my wifi", "make a video call to mom on WhatsApp", "Open the Downloads folder in the Files app",
            "Write a message to Asha on Telegram", "play some music on Spotify", "Remind me to drink water at 4 pm",
            "open the GitHub app", "turn on wifi", "Open Termux",
        )) assertEquals(t, Helper.QUICK, route(t))
    }

    @Test
    fun ag1_pt13_clearCodingTasks_goToOpenCode() {
        for (t in listOf(
            "run the date command", "Run a script that prints hello", "install python", "open the terminal and run ls",
            "git clone my repo", "ls -la", "Write code that sends an SMS", "Write a python script that sends a WhatsApp message",
            "write a hello.py that prints the date and run it", "Build me a small todo app", "list the files in linux",
        )) assertEquals(t, Helper.AGENT, route(t))
    }

    @Test
    fun ag1_pt13_followUpsOfACodingTurn_stayWithTheAgent() {
        for (t in listOf("run it again", "run the date command", "what's the output?", "fix the error",
            "now make it print the time too", "open the file", "show me the script")) {
            assertEquals(t, Helper.AGENT, route(t, afterCoding = true))
        }
        // a phone task after a coding turn still goes to the quick helper
        for (t in listOf("open WhatsApp", "call big friend", "Send a WhatsApp to big friend saying hi", "set an alarm for 6 am",
            "Remind me to drink water at 4 pm", "Install Google Keep and make a note: Maya test", "open YouTube and search for lofi music")) {
            assertEquals(t, Helper.QUICK, route(t, afterCoding = true))
        }
        // without a coding turn before it, a bare "run it again" is no coding task
        assertEquals(Helper.QUICK, route("run it again"))
        // the user's pin still wins
        assertEquals(Helper.QUICK, QuickRoute.decide("run it again", QuickRoute.PIN_QUICK, true, true))
    }

    @Test
    fun ag1_pt13_linuxCard_notForAPhoneTask() {
        assertFalse(LinuxAsk.needed(false, "Install Google Keep and make a note: Maya test", Helper.AGENT, false))
        assertTrue(LinuxAsk.needed(false, "run the date command", Helper.AGENT, false))
    }

    @Test
    fun ag1_pt13_finishInApp_rules() {
        assertTrue(FinishInApp.calcTask("Calculator 17×23"))
        assertTrue(FinishInApp.calcTask("Work out 7 times 8 in the calculator"))
        assertFalse(FinishInApp.calcTask("Compare RAM prices on Amazon"))
        val typed = "## App window [com.coloros.calculator] \"Calculator\" (active)\n[0] TextView \"17×23\" @360,300\n[1] Button \"=\" @630,1400 {click}"
        val shown = "## App window [com.coloros.calculator] \"Calculator\" (active)\n[0] TextView \"391\" @360,300"
        assertTrue(FinishInApp.resultMissing("Calculator 17×23", "17 × 23 = 391", typed))
        assertFalse(FinishInApp.resultMissing("Calculator 17×23", "17 × 23 = 391", shown))
        assertFalse(FinishInApp.resultMissing("Calculator 17×23", "I couldn't open it.", typed))
        assertFalse(FinishInApp.resultMissing("Send hi to Asha", "Sent 1 message", typed))
        assertEquals(setOf("1234", "391"), FinishInApp.numbers("1,234 and 391.0"))
        assertTrue(FinishInApp.blocksTerminal("Termux", "run the date command"))
        assertFalse(FinishInApp.blocksTerminal("Termux", "Open Termux"))
        assertFalse(FinishInApp.blocksTerminal("Calculator", "run the date command"))
        assertTrue(FinishInApp.claimsNoAccess("I couldn't do it: Maya's accessibility service isn't connected."))
        assertFalse(FinishInApp.claimsNoAccess("Done. I turned on TalkBack in Accessibility."))
    }

    @Test
    fun ag1_pt13_prompts_sayToFinishInTheApp_andNeverOpenATerminal() {
        val cloud = LitePrompt.systemCloud("Calculator 17×23")
        assertTrue(cloud.contains("= in Calculator"))
        assertTrue(cloud.contains("read the answer from the screen"))
        assertTrue(cloud.contains("Never open Termux"))
        assertTrue(LitePrompt.SYSTEM.contains("press ="))
        assertTrue(LitePrompt.SYSTEM_CLOUD.contains("= in Calculator"))
    }

    @Test
    fun pc5_pt13_liveCheck_waitsForAServiceThatIsStarting() {
        var asks = 0
        val slept = mutableListOf<Long>()
        assertTrue(ScreenGate.connectedNow({ ++asks >= 3 }, 1500, { slept += it }))
        assertEquals(2, slept.size)
        slept.clear()
        assertFalse(ScreenGate.connectedNow({ false }, 1000, { slept += it }))
        assertEquals(4, slept.size)
        assertFalse(ScreenGate.connectedNow({ false }, 0, { slept += it }))
        assertTrue(ScreenGate.connectedNow({ true }, 0, { error("no wait when connected") }))
    }

    // ---------------------------------------------------------------- the helper against a fake phone

    private class Phone(var screen: String) {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return screen
            return on[n]?.invoke(a) ?: "ok"
        }
        fun names() = calls.map { it.first }.filter { it != "read_screen" && it != "wait" }
    }

    private class Run(val asked: MutableList<String> = mutableListOf(), val events: MutableList<JSONObject> = mutableListOf()) {
        val result: String get() = events.last { it.getString("type") == "result" }.getString("result")
    }

    private fun agent(phone: Phone, task: String, answers: List<String>): Run {
        val q = ArrayDeque(answers)
        val r = Run()
        LiteAgent("s", { msgs ->
            r.asked += msgs.joinToString("\n") { it.second }
            q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}"""
        }, phone::tool, { r.events += it }, { false }, cloud = true).run(task, "")
        return r
    }

    private val calc0 = "## App window [com.coloros.calculator] \"Calculator\" (active)\n[0] TextView \"0\" @360,300\n[1] Button \"=\" @630,1400 {click}"
    private val calcTyped = "## App window [com.coloros.calculator] \"Calculator\" (active)\n[0] TextView \"17×23\" @360,300\n[1] Button \"=\" @630,1400 {click}"
    private val calcDone = "## App window [com.coloros.calculator] \"Calculator\" (active)\n[0] TextView \"391\" @360,300\n[1] Button \"=\" @630,1400 {click}"

    @Test
    fun ag1_pt13_calculator_answerNotOnScreen_isRefused_thenEqualsIsPressed() {
        val p = Phone(calc0)
        p.on["type_text"] = { p.screen = calcTyped; "Typed." }
        p.on["tap"] = { p.screen = calcDone; "Tapped." }
        val r = agent(p, "Calculator 17×23", listOf(
            """{"action":"open_app","name":"Calculator"}""",
            """{"action":"type","text":"17×23"}""",
            """{"action":"done","answer":"17 × 23 = 391"}""",
            """{"action":"tap_text","text":"="}""",
            """{"action":"done","answer":"17 × 23 = 391"}""",
        ))
        assertTrue(r.asked.any { it.contains(FinishInApp.NOT_SHOWN) })
        assertTrue("= was pressed: ${p.names()}", p.names().contains("tap"))
        assertTrue(r.result, r.result.startsWith("17 × 23 = 391"))
    }

    @Test
    fun ag1_pt13_calculator_neverPressed_noAnswerOfItsOwn() {
        val p = Phone(calc0)
        p.on["type_text"] = { p.screen = calcTyped; "Typed." }
        val r = agent(p, "Calculator 17×23", listOf(
            """{"action":"open_app","name":"Calculator"}""",
            """{"action":"type","text":"17×23"}""",
            """{"action":"done","answer":"391"}""",
            """{"action":"done","answer":"391"}""",
        ))
        assertEquals(FinishInApp.NOT_SHOWN_ANSWER, r.result)
    }

    @Test
    fun ag1_pt13_quickHelper_neverOpensATerminalApp() {
        val p = Phone(calc0)
        val r = agent(p, "run the date command", listOf("""{"action":"open_app","name":"Termux"}"""))
        assertEquals(FinishInApp.TERMINAL_ANSWER, r.result)
        assertFalse(p.names().contains("open_app"))
    }

    @Test
    fun pc5_pt13_accessibilityClaim_whileScreenStepsWork_isNotTaken() {
        val p = Phone(calc0)
        val r = agent(p, "Open the calculator", listOf(
            """{"action":"open_app","name":"Calculator"}""",
            """{"action":"done","answer":"Maya's accessibility service isn't connected, so I can't continue."}""",
            """{"action":"done","answer":"The calculator is open."}""",
        ))
        assertTrue(r.asked.any { it.contains(FinishInApp.ACCESS_IS_ON) })
        assertTrue(r.result, r.result.startsWith("The calculator is open."))
    }
}
