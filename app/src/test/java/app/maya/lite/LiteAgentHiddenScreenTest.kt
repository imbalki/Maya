package app.maya.lite

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phone test 12 against a fake phone: an app blank on the hidden screen moves to the real one (said once, remembered);
 * an answer the model worked out itself doesn't count when the task said to use an app; App Lock asks the user and
 * Maya never types there; calls and SMS go straight from Maya after the card where the permission is given.
 */
class LiteAgentHiddenScreenTest {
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

    private class FakeLitePhone(
        val contactsMap: Map<String, String> = emptyMap(),
        val call: Direct = Direct.UNSUPPORTED,
        val sms: Direct = Direct.UNSUPPORTED,
        val approval: Direct = Direct.UNSUPPORTED,
    ) : LitePhone {
        val remembered = mutableSetOf<String>()
        val texts = mutableListOf<Triple<String?, String, String>>()
        var placed = 0
        var asked = 0
        override fun contacts(name: String) = contactsMap.filterKeys { it.contains(name, true) }.toList()
        override fun international(number: String): String? = null
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?): Direct {
            asked++
            return approval
        }
        override fun line(kind: CommsKind): Line =
            Line(if (kind == CommsKind.CALL) call != Direct.UNSUPPORTED else sms != Direct.UNSUPPORTED)
        override fun directCall(session: String, label: String, number: String, sim: String?): Direct {
            placed++
            return call
        }
        override fun directSms(session: String, name: String?, number: String, text: String, sim: String?): Direct {
            texts += Triple(name, number, text)
            return sms
        }
        override fun hiddenScreenFails(app: String) = app in remembered
        override fun rememberHiddenScreenFails(app: String) {
            remembered += app
        }
    }

    private class Run(val events: MutableList<JSONObject> = mutableListOf()) {
        val result: String get() = events.last { it.getString("type") == "result" }.getString("result")
        val steps: List<String> get() = events.filter { it.getString("type") == "maya_step" }.map { it.getString("text") }
    }

    private fun agent(phone: Phone, task: String, answers: List<String>, lp: LitePhone): Run {
        val q = ArrayDeque(answers)
        val r = Run()
        LiteAgent("s", { q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }, phone::tool,
            { r.events += it }, { false }, phone = lp).run(task, "")
        return r
    }

    private val blank = "Screen 720x1600 px\nThis is the chat's background screen: the user doesn't see it and keeps using their phone meanwhile.\n"
    private val calc = """
## App window [com.coloros.calculator] "Calculator" (active)
[0] TextView "0" @360,300
[1] Button "7" @90,900 {click}
""".trimIndent()
    private val hiddenOpen = "Opened Calculator (com.coloros.calculator) on this chat's background screen. Call read_screen to see it."

    @Test
    fun pc2_blankOnHiddenScreen_movesToRealScreen_saysSoOnce_andRemembers() {
        val p = Phone(blank)
        p.on["open_app"] = { hiddenOpen }
        p.on["use_real_screen"] = { p.screen = calc; "Moved to the real screen." }
        val lp = FakeLitePhone()
        val r = agent(p, "Use the calculator to work out 17 times 23", listOf(
            """{"action":"open_app","name":"Calculator"}""", """{"action":"done","answer":"I couldn't finish: I'll stop here."}"""), lp)
        assertEquals(listOf("open_app", "use_real_screen", "open_app"), p.names())
        // the first read and two more, a second apart, before moving
        assertEquals(2, p.calls.count { it.first == "wait" })
        assertEquals(1, r.steps.count { it == HiddenScreen.NOTE })
        assertTrue(lp.remembered.contains("com.coloros.calculator"))
    }

    @Test
    fun pc2_rememberedApp_goesToRealScreenStraightAway() {
        val p = Phone(blank)
        p.on["open_app"] = { hiddenOpen }
        p.on["use_real_screen"] = { p.screen = calc; "Moved." }
        val lp = FakeLitePhone().apply { remembered += "com.coloros.calculator" }
        agent(p, "Open the calculator app", listOf("""{"action":"open_app","name":"Calculator"}"""), lp)
        assertEquals(listOf("open_app", "use_real_screen", "open_app"), p.names())
        assertEquals(0, p.calls.count { it.first == "wait" })
    }

    @Test
    fun pc2_appThatShowsOnHiddenScreen_staysThere() {
        val p = Phone(calc)
        p.on["open_app"] = { hiddenOpen }
        val lp = FakeLitePhone()
        agent(p, "Open the calculator app", listOf("""{"action":"open_app","name":"Calculator"}"""), lp)
        assertEquals(listOf("open_app"), p.names())
        assertTrue(lp.remembered.isEmpty())
    }

    @Test
    fun ag1_ownMathsAnswer_whenTaskSaidUseTheApp_isAFailure() {
        // the calculator read empty everywhere: "391" from the model's own maths must not count as success
        val p = Phone(blank)
        p.on["open_app"] = { "Opened Calculator (com.coloros.calculator). Call read_screen to see it." }
        val r = agent(p, "Use the calculator to work out 17 times 23", listOf(
            """{"action":"open_app","name":"Calculator"}""",
            """{"action":"done","answer":"17 times 23 is 391."}""",
            """{"action":"done","answer":"391"}"""), FakeLitePhone())
        assertEquals(HiddenScreen.NO_APP_ANSWER, r.result)
        assertFalse(r.result.contains("391"))
    }

    @Test
    fun ag1_answerAfterSeeingTheApp_passes() {
        val p = Phone(calc)
        p.on["open_app"] = { "Opened Calculator (com.coloros.calculator). Call read_screen to see it." }
        val r = agent(p, "Use the calculator to work out 7 times 1", listOf(
            """{"action":"open_app","name":"Calculator"}""", """{"action":"done","answer":"It shows 7."}"""), FakeLitePhone())
        assertTrue(r.result.startsWith("It shows 7."))
    }

    private val lock = """
## App window [com.coloros.safecenter] (active)
[0] TextView "Enter privacy password" @360,400
[1] EditText @360,600 {click edit focused password}
""".trimIndent()
    private val youtube = """
## App window [com.google.android.youtube] "YouTube" (active)
[0] TextView "Home" @100,1500 {click}
[1] EditText hint="Search YouTube" @360,100 {click edit}
""".trimIndent()

    @Test
    fun ap1_appLock_asksUnlockOrSkip_goesOnWhenUnlocked_neverTypes() {
        val p = Phone(lock)
        p.on["open_app"] = { "Opened YouTube (com.google.android.youtube). Call read_screen to see it." }
        p.on["ask"] = { p.screen = youtube; "ANSWER: \u201cUnlock done\u201d" }
        val r = agent(p, "Open YouTube and search lofi", listOf(
            """{"action":"open_app","name":"YouTube"}""", """{"action":"done","answer":"YouTube is open."}"""), FakeLitePhone())
        assertEquals(listOf("open_app", "ask"), p.names())
        val ask = p.calls.first { it.first == "ask" }.second
        assertEquals("YouTube is locked with your App Lock. Unlock it on the screen, use the web version, or skip?", ask.getString("question"))
        assertTrue(r.result.startsWith("YouTube is open."))
    }

    @Test
    fun ap1_appLock_skip_endsTheTask() {
        val p = Phone(lock)
        p.on["open_app"] = { "Opened YouTube (com.google.android.youtube). Call read_screen to see it." }
        p.on["ask"] = { "ANSWER: \u201cSkip\u201d" }
        val r = agent(p, "Open YouTube", listOf("""{"action":"open_app","name":"YouTube"}"""), FakeLitePhone())
        assertEquals("OK, I skipped this: YouTube is locked with your App Lock.", r.result)
        assertFalse(p.names().contains("type_text"))
        assertFalse(p.names().contains("tap"))
    }

    @Test
    fun ap1_appLock_onHiddenScreen_comesToRealScreenFirst() {
        val p = Phone(lock)
        p.on["open_app"] = { "Opened YouTube (com.google.android.youtube) on this chat's background screen. Call read_screen to see it." }
        p.on["use_real_screen"] = { "Moved." }
        p.on["ask"] = { "ANSWER: \u201cSkip\u201d" }
        agent(p, "Open YouTube", listOf("""{"action":"open_app","name":"YouTube"}"""), FakeLitePhone())
        assertEquals(listOf("open_app", "use_real_screen", "open_app", "ask"), p.names())
    }

    @Test
    fun ap1_directCall_afterTheCard_noDialerTaps() {
        val p = Phone(calc)
        p.on["confirm"] = { "APPROVED by the user." }
        val lp = FakeLitePhone(mapOf("big friend" to "+91 98765 43210"), call = Direct(Direct.Status.DONE))
        val r = agent(p, "Call big friend", listOf("""{"action":"call","contact":"big friend"}"""), lp)
        assertEquals(listOf("confirm"), p.names())
        assertEquals(1, lp.placed)
        assertFalse(r.result.startsWith("I couldn't"))
    }

    @Test
    fun ap1_directCall_deniedOnCard_neverPlaced() {
        val p = Phone(calc)
        p.on["confirm"] = { "DENIED by the user." }
        val lp = FakeLitePhone(mapOf("big friend" to "+91 98765 43210"), call = Direct(Direct.Status.DONE))
        val r = agent(p, "Call big friend", listOf("""{"action":"call","contact":"big friend"}"""), lp)
        assertEquals(0, lp.placed)
        assertEquals("Stopped: you said no.", r.result)
    }

    @Test
    fun ap1_directSms_sent_noMessagesAppTaps() {
        val p = Phone(calc)
        val lp = FakeLitePhone(mapOf("big friend" to "+91 98765 43210"), sms = Direct(Direct.Status.DONE),
            approval = Direct(Direct.Status.DONE))
        val r = agent(p, "SMS big friend Test message from Maya", listOf(
            """{"action":"send_sms","contact":"big friend","text":"Test message from Maya, please ignore"}"""), lp)
        assertTrue(p.names().isEmpty()) // Maya's own card (approve), then SmsManager: no app, no confirm tool
        assertEquals(1, lp.asked)
        assertEquals(Triple<String?, String, String>("big friend", "+919876543210", "Test message from Maya, please ignore"), lp.texts.single())
        assertFalse(r.result.startsWith("I couldn't"))
    }

    @Test
    fun ap1_directSms_failed_saysWhy_andIsNotTriedAgainInTheApp() {
        val p = Phone(calc)
        val lp = FakeLitePhone(mapOf("big friend" to "+91 98765 43210"),
            sms = Direct(Direct.Status.FAILED, "The SMS wasn't sent: there is no mobile signal."), approval = Direct(Direct.Status.DONE))
        val r = agent(p, "SMS big friend hi", listOf("""{"action":"send_sms","contact":"big friend","text":"hi"}""",
            """{"action":"done","answer":"Sent."}""", """{"action":"done","answer":"Sent."}"""), lp)
        assertFalse(p.names().contains("open_url"))
        assertTrue(r.result, r.result.contains("no mobile signal"))
    }

    @Test
    fun ap6_directSms_neverForContact_isTheUsersNo() {
        val p = Phone(calc)
        val lp = FakeLitePhone(mapOf("big friend" to "+91 98765 43210"), sms = Direct(Direct.Status.DONE),
            approval = Direct(Direct.Status.DENIED, "BLOCKED by Maya: the user chose never to text \u201cbig friend\u201d. Nothing was sent."))
        val r = agent(p, "SMS big friend hi", listOf("""{"action":"send_sms","contact":"big friend","text":"hi"}"""), lp)
        assertEquals("Stopped: you said no.", r.result)
        assertTrue(lp.texts.isEmpty())
    }

    @Test
    fun ap1_noSmsPermission_usesTheMessagesAppAsBefore() {
        val p = Phone(calc)
        p.on["open_url"] = { "Opened." }
        val lp = FakeLitePhone(mapOf("big friend" to "+91 98765 43210"), sms = Direct(Direct.Status.NO_PERMISSION),
            approval = Direct(Direct.Status.DONE))
        agent(p, "SMS big friend hi", listOf("""{"action":"send_sms","contact":"big friend","text":"hi"}"""), lp)
        assertTrue(p.names().contains("open_url"))
        assertFalse(p.names().contains("confirm")) // the card was Maya's own, before; Guard takes that OK at Send
    }
}
