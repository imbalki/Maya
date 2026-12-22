package app.maya.lite

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-1, AP-1, phone test 15: the repeat check (Keep: the focused Title field tapped 6 times, then the next, different
 * step refused and the run ended with no reply; Calculator: C and 1 in turn about 30 times), "=" really pressed before
 * a calculation's answer, calculator keys in one step, and saved chats masked again once.
 */
class PhoneTest15LoopTest {
    // ---------------------------------------------------------------- the repeat check itself

    @Test
    fun ag1_pt15_repeat_sameActionInARow_isRefused_aDifferentOneNever() {
        val g = RepeatGuard.forHelper()
        repeat(4) {
            assertNull(g.check("tap:Title"))
            g.record("tap:Title")
        }
        assertEquals(RepeatGuard.Why.SAME, g.check("tap:Title"))
        // the next, different action goes ahead (phone test 15: typing the note was refused too)
        assertNull(g.check("type:Maya test"))
        g.record("type:Maya test")
        // and the first one starts its own count again
        assertNull(g.check("tap:Title"))
    }

    @Test
    fun ag1_pt15_repeat_twoTapsThatChangedNothing_theThirdIsRefused() {
        val g = RepeatGuard.forHelper()
        g.record("tap:Title", changedScreen = false)
        assertNull(g.check("tap:Title"))
        g.record("tap:Title", changedScreen = false)
        assertEquals(RepeatGuard.Why.UNCHANGED, g.check("tap:Title"))
        assertNull(g.check("type:hello"))
        // taps that did change the screen count only as repeats
        val h = RepeatGuard.forHelper()
        h.record("tap:1")
        h.record("tap:1")
        assertNull(h.check("tap:1"))
    }

    @Test
    fun ag1_pt15_repeat_backAndForth_isALoop_untilAThirdActionComes() {
        val g = RepeatGuard.forHelper()
        for (i in 0 until 6) {
            val k = if (i % 2 == 0) "tap:C" else "tap:1"
            assertNull("step $i", g.check(k))
            g.record(k)
        }
        assertEquals(RepeatGuard.Why.BACK_AND_FORTH, g.check("tap:C"))
        // either of the two is part of the loop
        assertEquals(RepeatGuard.Why.BACK_AND_FORTH, g.check("tap:1"))
        // a third action is fine, and breaks it
        assertNull(g.check("tap:="))
        g.record("tap:=")
        assertNull(g.check("tap:C"))
    }

    @Test
    fun ag1_pt15_repeat_phoneTools_refuseTheRepeat_neverEndTheRun() {
        val g = RepeatGuard.forTools()
        repeat(5) { assertNull(g.allow("tap {\"element\":4}")) }
        val why = g.allow("tap {\"element\":4}")
        assertEquals(RepeatGuard.Why.SAME, why)
        val said = RepeatGuard.toolsRefusal(why!!)
        assertTrue(said, said.startsWith(RepeatGuard.TOOLS_PREFIX))
        assertTrue(said.contains("wasn't done this time"))
        // a refused action isn't counted: the next, different one goes ahead, and so does the first again after it
        assertNull(g.allow("type_text {\"text\":\"Maya test\"}"))
        assertNull(g.allow("tap {\"element\":4}"))
    }

    @Test
    fun ag1_pt15_summary_saysWhatWasDone_andThatTheTaskIsNotFinished() {
        val s = RepeatGuard.summary("Open Keep and make a note: Maya test", listOf(
            """{"action":"open_app","name":"Keep"}""", """{"action":"tap_text","text":"Title"}""",
            """{"action":"tap_text","text":"Title"}""", """{"action":"read_screen"}""",
        ))
        assertTrue(s, s.startsWith(RepeatGuard.LOOP_HEAD))
        assertTrue(s, s.contains("What I did: opened Keep, tapped \"Title\"."))
        assertTrue(s, s.contains("Not done: the rest of \"Open Keep and make a note: Maya test\"."))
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
        fun count(n: String) = calls.count { it.first == n }
    }

    private class Run(val asked: MutableList<String> = mutableListOf(), val events: MutableList<JSONObject> = mutableListOf()) {
        val result: String? get() = events.lastOrNull { it.getString("type") == "result" }?.getString("result")
        val stopped: Boolean get() = events.any { it.getString("type") == "maya_stopped" }
    }

    private fun agent(p: Phone, task: String, answer: (String) -> String): Run {
        val r = Run()
        LiteAgent("s", { msgs ->
            val all = msgs.joinToString("\n") { it.second }
            r.asked += all
            answer(all)
        }, p::tool, { r.events += it }, { false }, maxSteps = 30, cloud = true).run(task, "")
        return r
    }

    private val keep = """
## App window [com.google.android.keep] "Keep" (active)
[0] EditText "Title" (hint) @360,300 {click edit focused}
[1] EditText "Note" (hint) @360,500 {click edit}
[2] ImageButton desc="Navigate up" @60,120 {click}
""".trimIndent()

    private val unchanged = "Tapped (360, 300). NOTHING CHANGED: the screen reads the same as before. It may have missed."

    @Test
    fun ag1_pt15_keep_focusedField_theModelIsToldToType_andTheTypingGoesAhead() {
        val p = Phone(keep)
        p.on["open_app"] = { "Opened Keep (com.google.android.keep)." }
        p.on["tap"] = { unchanged }
        p.on["type_text"] = { "Typed." }
        // r31: a note typed by the model counts as made once Keep's list shows it (Back saves it there)
        p.on["press"] = { p.screen = "## App window [com.google.android.keep] \"Keep\" (active)\n[0] TextView \"Maya test\" @360,600 {click}"; "Pressed back." }
        val task = "Open Keep and make a note: Maya test"
        var i = 0
        val r = agent(p, task) { all ->
            when (++i) {
                1 -> """{"action":"open_app","name":"Keep"}"""
                2, 3, 4 -> """{"action":"tap_text","text":"Title"}"""
                5 -> """{"action":"type","text":"Maya test"}"""
                else -> """{"action":"done","answer":"Made the note Maya test in Keep."}"""
            }
        }
        // the model was told the box is focused, and the third tap that changed nothing wasn't made
        assertTrue(r.asked.any { it.contains("is focused and ready: don't tap it again, use type with the text now") })
        assertEquals(2, p.count("tap"))
        assertTrue(r.asked.any { it.contains("this same step changed nothing the last 2 times") })
        // the next, different step (typing the note) went ahead, and the chat got an answer
        assertEquals(1, p.count("type_text"))
        // (phone test 20: a note task's answer says only what Maya made)
        assertEquals("Made a Keep note: Maya test.", r.result)
        assertFalse(r.stopped)
    }

    @Test
    fun ag1_pt15_keep_refusedTwiceInARow_theModelGetsOneLastStep_andTheChatAnAnswer() {
        val p = Phone(keep)
        p.on["open_app"] = { "Opened Keep (com.google.android.keep)." }
        p.on["tap"] = { unchanged }
        var i = 0
        val r = agent(p, "Open Keep and make a note: Maya test") { all ->
            when {
                all.contains(RepeatGuard.FINAL_CALL) -> """{"action":"done","answer":"I opened Keep, but I couldn't type the note."}"""
                ++i == 1 -> """{"action":"open_app","name":"Keep"}"""
                else -> """{"action":"tap_text","text":"Title"}"""
            }
        }
        assertEquals(2, p.count("tap"))
        assertEquals(RepeatGuard.STOPPED_HEAD + "I opened Keep, but I couldn't type the note.", r.result)
        assertFalse(r.stopped)
    }

    @Test
    fun ag1_pt15_keep_noLastAnswer_MayaSaysWhatWasDoneAndWhatWasnt() {
        val p = Phone(keep)
        p.on["open_app"] = { "Opened Keep (com.google.android.keep)." }
        p.on["tap"] = { unchanged }
        var i = 0
        val r = agent(p, "Open Keep and make a note: Maya test") {
            if (++i == 1) """{"action":"open_app","name":"Keep"}""" else """{"action":"tap_text","text":"Title"}"""
        }
        val res = r.result!!
        assertTrue(res, res.startsWith(RepeatGuard.LOOP_HEAD))
        assertTrue(res, res.contains("opened Keep, tapped \"Title\""))
        assertTrue(res, res.contains("Not done"))
    }

    @Test
    fun ag1_pt15_phoneToolsRefusal_countsTheSame_andTheRunStillAnswers() {
        val p = Phone(keep)
        p.on["open_app"] = { "Opened Keep (com.google.android.keep)." }
        var taps = 0
        p.on["tap"] = { if (++taps <= 1) "Tapped." else RepeatGuard.toolsRefusal(RepeatGuard.Why.SAME) }
        var i = 0
        val r = agent(p, "Open Keep and make a note: Maya test") { all ->
            when {
                all.contains(RepeatGuard.FINAL_CALL) -> """{"action":"done","answer":"I couldn't type the note."}"""
                ++i == 1 -> """{"action":"open_app","name":"Keep"}"""
                i % 2 == 0 -> """{"action":"tap_text","text":"Title"}"""
                else -> """{"action":"tap_text","text":"Note"}"""
            }
        }
        assertEquals(RepeatGuard.STOPPED_HEAD + "I couldn't type the note.", r.result)
    }

    // ---------------------------------------------------------------- Calculator

    private fun calc(formula: String, preview: String) = """
## App window [com.google.android.calculator] "Calculator" (active)
[0] TextView "$formula" @360,300
[1] TextView "$preview" @360,400
[2] Button "1" @90,900 {click}
[3] Button "7" @270,900 {click}
[4] ImageButton desc="multiply" @630,900 {click}
[5] Button "2" @270,1100 {click}
[6] Button "3" @450,1100 {click}
[7] ImageButton desc="equals" @630,1400 {click}
[8] Button "C" @90,700 {click}
""".trimIndent()

    @Test
    fun ag1_pt15_calc_previewIsNoAnswer_equalsMustBePressed() {
        val p = Phone(calc("", ""))
        p.on["open_app"] = { "Opened Calculator (com.google.android.calculator)." }
        val pressed = mutableListOf<Int>()
        p.on["tap"] = { a ->
            val e = a.optInt("element", -1)
            pressed += e
            p.screen = if (e == 7) calc("391", "") else calc("17×23", "391")
            "Tapped."
        }
        var i = 0
        val r = agent(p, "Use the calculator to work out 17×23") {
            when (++i) {
                1 -> """{"action":"open_app","name":"Calculator"}"""
                2 -> """{"action":"tap_keys","keys":["1","7","×","2","3"]}"""
                3 -> """{"action":"done","answer":"The calculator shows 391."}"""
                4 -> """{"action":"tap_keys","keys":["="]}"""
                else -> """{"action":"done","answer":"17 × 23 = 391"}"""
            }
        }
        // × found by its description "multiply"; "=" by "equals"
        assertEquals(listOf(2, 3, 4, 5, 6, 7), pressed)
        assertTrue(r.asked.any { it.contains(FinishInApp.NO_EQUALS) })
        assertTrue(r.result, r.result!!.startsWith("17 × 23 = 391"))
    }

    @Test
    fun ag1_pt15_calc_neverPressedEquals_noAnswerOfItsOwn() {
        val p = Phone(calc("", ""))
        p.on["open_app"] = { "Opened Calculator (com.google.android.calculator)." }
        p.on["tap"] = { p.screen = calc("17×23", "391"); "Tapped." }
        var i = 0
        val r = agent(p, "Calculator 17×23") {
            when (++i) {
                1 -> """{"action":"open_app","name":"Calculator"}"""
                2 -> """{"action":"tap_keys","keys":"17×23"}"""
                else -> """{"action":"done","answer":"It shows 391"}"""
            }
        }
        assertEquals(FinishInApp.NO_EQUALS_ANSWER, r.result)
    }

    @Test
    fun ag1_pt15_calc_CAnd1InTurn_isStopped_withAnAnswer() {
        val p = Phone(calc("1", ""))
        p.on["open_app"] = { "Opened Calculator (com.google.android.calculator)." }
        p.on["tap"] = { "Tapped." }
        var i = 0
        val r = agent(p, "Calculator 17×23") { all ->
            when {
                all.contains(RepeatGuard.FINAL_CALL) -> """{"action":"done","answer":"I couldn't enter the sum."}"""
                ++i == 1 -> """{"action":"open_app","name":"Calculator"}"""
                i % 2 == 0 -> """{"action":"tap_text","text":"C"}"""
                else -> """{"action":"tap_text","text":"1"}"""
            }
        }
        // six taps in turn, then the loop is refused twice and the run answers (not about 30 taps)
        assertEquals(6, p.count("tap"))
        assertEquals(RepeatGuard.STOPPED_HEAD + "I couldn't enter the sum.", r.result)
    }

    @Test
    fun ag1_pt15_tapKeys_parse_andKeys() {
        val a = LitePrompt.parse("""{"action":"tap_keys","keys":["1","7","×","2","3","="]}""")!!
        assertEquals("tap_keys", a.kind)
        assertEquals(6, a.args.getJSONArray("keys").length())
        val b = LitePrompt.parse("""{"action":"press_keys","keys":"17*23="}""")!!
        assertEquals("tap_keys", b.kind)
        assertEquals(listOf("1", "7", "*", "2", "3", "="), (0 until b.args.getJSONArray("keys").length()).map { b.args.getJSONArray("keys").getString(it) })
        val c = LitePrompt.parse("""{"tap_keys":["AC","5","="]}""")!!
        assertEquals("AC", c.args.getJSONArray("keys").getString(0))
        assertEquals(listOf("AC", "1", "2", "+", "3", "="), FinishInApp.splitKeys("AC 12+3="))
        val s = LiteScreen.parse(calc("", ""))
        assertEquals(4, FinishInApp.keyItem(s, "×")!!.id)
        assertEquals(4, FinishInApp.keyItem(s, "*")!!.id)
        assertEquals(7, FinishInApp.keyItem(s, "=")!!.id)
        assertEquals(8, FinishInApp.keyItem(s, "AC")!!.id)
        assertNull(FinishInApp.keyItem(s, "9"))
        assertTrue(FinishInApp.isEquals(s.byId(7)!!))
        assertTrue(FinishInApp.isCalcInput(s.byId(4)!!))
        assertFalse(FinishInApp.isCalcInput(s.byId(7)!!))
        // the calculator rule is in the prompt for a calculation only
        assertTrue(LitePrompt.systemCloud("Calculator 17×23").contains("tap_keys"))
        assertTrue(LitePrompt.systemCloud("Calculator 17×23").contains("only a preview"))
        assertFalse(LitePrompt.systemCloud("Open Keep and make a note").contains("tap_keys"))
    }

    // ---------------------------------------------------------------- saved chats masked again (AP-1)

    @Test
    fun ap1_pt15_savedChats_areMaskedAgain_butTheUsersOwnNumbers() {
        val chat = JSONObject().put("id", "c1").put("messages", JSONArray()
            .put(JSONObject().put("k", "USER").put("t", "Call +91 98765 43210 please"))
            .put(JSONObject().put("k", "MAYA").put("t", "Called +91 98765 43210. Big friend's number is +91 91234 56789."))
            .put(JSONObject().put("k", "STEP").put("t", "Texting 9123456789"))
            .put(JSONObject().put("k", "MAYA").put("t", "Link: https://www.amazon.in/dp/B0123456789012 ₹2,49,900")))
        assertTrue(ChatRemask.remask(chat))
        val m = chat.getJSONArray("messages")
        assertEquals("Call +91 98765 43210 please", m.getJSONObject(0).getString("t"))
        val maya = m.getJSONObject(1).getString("t")
        assertTrue(maya, maya.contains("+91 98765 43210"))
        assertTrue(maya, maya.contains(PhoneMask.DOTS + "6789"))
        assertFalse(maya, maya.contains("91234 56789"))
        assertEquals("Texting ${PhoneMask.DOTS}6789", m.getJSONObject(2).getString("t"))
        assertEquals("Link: https://www.amazon.in/dp/B0123456789012 ₹2,49,900", m.getJSONObject(3).getString("t"))
        // a second pass changes nothing
        assertFalse(ChatRemask.remask(chat))
        assertNotNull(ChatRemask.VERSION)
    }
}
