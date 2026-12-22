package app.maya.lite

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phone test 14 (quick helper on deepseek/deepseek-v4.1-flash-1214 through OpenRouter):
 * 1. tool calls written as text (DeepSeek's DSML, its tool-call tokens, <tool_call>) were shown as the answer;
 * 2. an SMS that went at step 1 was summed up as "Not sent" after the helper wandered on and tried again;
 * 3. a contact's whole phone number reached the model and the chat;
 * 4. step pictures from builds before masking stayed on the phone.
 */
class PhoneTest14PolishTest {
    // ------------------------------------------------------------------ the fake phone

    private class Phone(var screen: String) {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return screen
            return "ok"
        }
        fun names() = calls.map { it.first }.filter { it != "read_screen" && it != "wait" }
    }

    private class Fake(val people: List<Pair<String, String>>) : LitePhone {
        val sent = mutableListOf<Pair<String, String>>()
        override fun contacts(name: String) = people.filter { it.first.contains(name, true) }
        override fun international(number: String): String? =
            if (number.startsWith("+")) number else "+91" + number.filter { it.isDigit() }.takeLast(10)
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?) = Direct(Direct.Status.DONE)
        override fun line(kind: CommsKind) = Line(true)
        override fun directSms(session: String, name: String?, number: String, text: String, sim: String?): Direct {
            sent += number to text
            return Direct(Direct.Status.DONE)
        }
    }

    private class Run(val events: MutableList<JSONObject> = mutableListOf(), val asked: MutableList<List<Pair<String, String>>> = mutableListOf()) {
        val result: String? get() = events.lastOrNull { it.getString("type") == "result" }?.getString("result")
        val error: String? get() = events.lastOrNull { it.getString("type") == "maya_error" }?.getString("text")
        val shown: String get() = events.joinToString("\n") { it.toString() }
    }

    private fun agent(phone: Phone, task: String, answers: List<String>, lp: LitePhone = LitePhone.NONE, cloud: Boolean = true): Run {
        val q = ArrayDeque(answers)
        val r = Run()
        LiteAgent("s", { m -> r.asked += m; q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }, phone::tool,
            { r.events += it }, { false }, phone = lp, cloud = cloud).run(task, "")
        return r
    }

    private val calc = """
## App window [com.android.calculator2] "Calculator" (active)
[0] Button "7" @100,500
[1] Button "=" @300,900
""".trimIndent()

    // ------------------------------------------------------------------ 1. tool calls written as text

    private val dsmlFull = "<\uFF5CDSML\uFF5Cfunction_calls>\n<\uFF5CDSML\uFF5Cinvoke name=\"tap\">\n" +
        "<\uFF5CDSML\uFF5Cparameter name=\"id\" string=\"false\">1</\uFF5CDSML\uFF5Cparameter>\n" +
        "</\uFF5CDSML\uFF5Cinvoke>\n</\uFF5CDSML\uFF5Cfunction_calls>"

    @Test
    fun pt14_dsml_fullWidthBars_isReadAsTheTap() {
        val a = LitePrompt.parse(dsmlFull)!!
        assertEquals("tap", a.kind)
        assertEquals(1, a.args.getInt("id"))
    }

    @Test
    fun pt14_dsml_plainBars_callsTag_andTextParameters() {
        val t = "Let me tap it.\n<|DSML|calls><|DSML|invoke name=\"tap_text\"><|DSML|parameter name=\"text\" string=\"true\">OK" +
            "</|DSML|parameter></|DSML|invoke></|DSML|calls>"
        val a = LitePrompt.parse(t)!!
        assertEquals("tap_text", a.kind)
        assertEquals("OK", a.args.getString("text"))
        val typed = LitePrompt.parse("<|DSML|invoke name=\"type\"><|DSML|parameter name=\"text\">16GB DDR4</|DSML|parameter>" +
            "<|DSML|parameter name=\"submit\" string=\"false\">true</|DSML|parameter></|DSML|invoke>")!!
        assertEquals("type", typed.kind)
        assertEquals("16GB DDR4", typed.args.getString("text"))
        assertTrue(typed.args.getBoolean("submit"))
    }

    @Test
    fun pt14_deepseekToolCallTokens_bothShapes() {
        val v3 = "<\uFF5Ctool\u2581calls\u2581begin\uFF5C><\uFF5Ctool\u2581call\u2581begin\uFF5C>function<\uFF5Ctool\u2581sep\uFF5C>open_app\n" +
            "```json\n{\"name\":\"Calculator\"}\n```<\uFF5Ctool\u2581call\u2581end\uFF5C><\uFF5Ctool\u2581calls\u2581end\uFF5C>"
        val a = LitePrompt.parse(v3)!!
        assertEquals("open_app", a.kind)
        assertEquals("Calculator", a.args.getString("name"))
        val v31 = "<\uFF5Ctool\u2581calls\u2581begin\uFF5C><\uFF5Ctool\u2581call\u2581begin\uFF5Csend_sms<\uFF5Ctool\u2581sep\uFF5C>" +
            "{\"contact\":\"big friend\",\"text\":\"hi\"}<\uFF5Ctool\u2581call\u2581end\uFF5C><\uFF5Ctool\u2581calls\u2581end\uFF5C>"
        val b = LitePrompt.parse(v31)!!
        assertEquals("send_sms", b.kind)
        assertEquals("big friend", b.args.getString("contact"))
    }

    @Test
    fun pt14_hermesToolCall_qwenXml_andOpenAiJson() {
        val h = LitePrompt.parse("<tool_call>\n{\"name\": \"scroll\", \"arguments\": {\"direction\": \"up\"}}\n</tool_call>")!!
        assertEquals("scroll", h.kind)
        assertEquals("up", h.args.getString("direction"))
        val q = LitePrompt.parse("<function=find>\n<parameter=text>\nWi-Fi\n</parameter>\n</function>")!!
        assertEquals("find", q.kind)
        assertEquals("Wi-Fi", q.args.getString("text"))
        val j = LitePrompt.parse("{\"name\":\"tap\",\"arguments\":\"{\\\"id\\\": 4}\"}")!!
        assertEquals("tap", j.kind)
        assertEquals(4, j.args.getInt("id"))
        val f = LitePrompt.parse("{\"tool_calls\":[{\"type\":\"function\",\"function\":{\"name\":\"back\",\"arguments\":\"{}\"}}]}")!!
        assertEquals("back", f.kind)
        val inv = LitePrompt.parse("<function_calls><invoke name=\"home\"></invoke></function_calls>")!!
        assertEquals("home", inv.kind)
    }

    @Test
    fun pt14_unreadableMarkup_isNoAction_neverADoneWithTheMarkup() {
        assertNull(LitePrompt.parse("<|DSML|calls><|DSML|invoke name=\"\">"))
        assertNull(LitePrompt.parse("<\uFF5Ctool\u2581calls\u2581begin\uFF5C>"))
        assertNull(LitePrompt.parse("<tool_call>\n</tool_call>"))
    }

    @Test
    fun pt14_strayTokens_comeOutOfADoneAnswer() {
        val a = LitePrompt.parse("The total is 391.<\uFF5Cend\u2581of\u2581sentence\uFF5C>")!!
        assertEquals("done", a.kind)
        assertEquals("The total is 391.", a.answer)
        val d = LitePrompt.parse("{\"action\":\"done\",\"answer\":\"Sent.<|im_end|>\"}")!!
        assertEquals("Sent.", d.answer)
        assertEquals("", ToolCallText.clean(dsmlFull))
        assertEquals("price < 2 lakh", ToolCallText.clean("price < 2 lakh"))
    }

    @Test
    fun pt14_agent_dsmlStep_isRun_likeItsJson() {
        val p = Phone(calc)
        val r = agent(p, "Tap = on the screen", listOf(dsmlFull, """{"action":"done","answer":"Pressed =."}"""))
        assertTrue(p.names().toString(), p.names().isNotEmpty())
        assertFalse(r.shown, r.shown.contains("DSML"))
        assertNull(r.error)
    }

    @Test
    fun pt14_agent_unreadableMarkup_askedOnceForJson_thenEndsInPlainWords() {
        val bad = "<|DSML|calls><|DSML|invoke name=\"\"></|DSML|invoke></|DSML|calls>"
        val p = Phone(calc)
        val r = agent(p, "Open the calculator", listOf(bad, bad, """{"action":"done","answer":"never"}"""))
        assertEquals(ToolCallText.GAVE_UP, r.error)
        assertFalse(r.shown, r.shown.contains("DSML"))
        // the retry told the model what to send; its markup wasn't sent back to it
        val second = r.asked[1].joinToString("\n") { it.second }
        assertTrue(second.contains(ToolCallText.RETRY))
        assertFalse(second.contains("DSML"))
        assertEquals(2, r.asked.size)
    }

    @Test
    fun pt14_agent_markupOnce_thenJson_goesOn() {
        val bad = "<tool_call>garbage</tool_call>"
        val p = Phone(calc)
        val r = agent(p, "What does the calculator show", listOf(bad, """{"action":"done","answer":"It shows 7."}"""))
        assertNull(r.error)
        assertTrue(r.result!!.startsWith("It shows 7."))
    }

    // ------------------------------------------------------------------ 2. one SMS: recorded, never twice, the task ends

    private val home = """
## App window [com.android.launcher] "Home" (active)
[0] TextView "Clock" @100,100
""".trimIndent()

    private val friend = listOf("big friend" to "+91 98765 43210")

    @Test
    fun pt14_sms_confirmed_endsTheTask_soTheHelperCantWanderOn() {
        val p = Phone(home)
        val lp = Fake(friend)
        val r = agent(p, "Send one SMS to big friend: Test message from Maya, please ignore", listOf(
            """{"action":"send_sms","contact":"big friend","text":"Test message from Maya, please ignore"}""",
            """{"action":"open_app","name":"Contacts"}""",
            """{"action":"send_sms","contact":"big friend","text":"Test message from Maya, please ignore."}""",
            """{"action":"done","answer":"Not sent: compose box wasn't available."}""",
        ), lp)
        assertEquals(1, lp.sent.size)
        assertEquals(1, r.asked.size) // no step after the confirmed send
        assertTrue(r.result!!, r.result!!.startsWith("Sent an SMS to big friend"))
        assertFalse(r.result!!, r.result!!.contains("Not sent"))
        assertFalse(r.result!!, r.result!!.contains("98765"))
    }

    @Test
    fun pt14_sms_taskWithMore_goesOn_butTheSameTextLooselyRepeated_isNeverSentAgain() {
        val p = Phone(home)
        val lp = Fake(friend + ("Asha" to "+91 90000 00001"))
        val r = agent(p, "SMS big friend and Asha: hello there", listOf(
            """{"action":"send_sms","contact":"big friend","text":"hello there"}""",
            """{"action":"send_sms","contact":"big friend","text":"Hello there!"}""",
            """{"action":"send_sms","contact":"Asha","text":"hello there"}""",
            """{"action":"done","answer":"Sent to both."}""",
        ), lp)
        assertEquals(listOf("+919876543210", "+919000000001"), lp.sent.map { it.first.filter { c -> c.isDigit() || c == '+' } })
        // the model was told the first one is done
        assertTrue(r.asked[1].joinToString { it.second }.contains("SENT:"))
        assertTrue(r.result!!, r.result!!.contains("Sent an SMS to big friend"))
        assertTrue(r.result!!, r.result!!.contains("Sent an SMS to Asha"))
    }

    @Test
    fun pt14_sendTask_onlyMoreWhenTheTaskAsksForMore() {
        assertFalse(SendTask.moreAfterSend("Send one SMS to big friend: Test message from Maya, please ignore"))
        assertFalse(SendTask.moreAfterSend("SMS big friend hi"))
        assertFalse(SendTask.moreAfterSend("WhatsApp big friend saying call me and then check the price"))
        assertFalse(SendTask.moreAfterSend("Text big friend \"I'll call later, and bring the table\""))
        assertTrue(SendTask.moreAfterSend("SMS big friend and Asha: hi"))
        assertTrue(SendTask.moreAfterSend("Send an SMS to big friend, then call him"))
        assertTrue(SendTask.moreAfterSend("Read my last message from big friend and reply hi on SMS"))
        assertTrue(SendTask.moreAfterSend("Take a screenshot and WhatsApp it to big friend"))
    }

    @Test
    fun pt14_sendOnce_sameText_setsPunctuationAndCaseAside() {
        assertTrue(SendOnce.sameText("Test message from Maya, please ignore", "test message from maya please ignore."))
        assertTrue(SendOnce.sameText("hello there", "Hello there!"))
        assertTrue(SendOnce.sameText("On my way", "On my way, see you soon"))
        assertFalse(SendOnce.sameText("ok", "ok thanks")) // (too short to call one the other cut short)
        assertFalse(SendOnce.sameText("Meeting at 3", "Lunch at 1"))
        assertTrue(SendOnce.same(SendOnce.key("SMS", "+91 98765 43210", "Hi there!"), SendOnce.key("SMS", "9876543210", "hi there")))
        assertFalse(SendOnce.same(SendOnce.key("SMS", "9876543210", "hi there"), SendOnce.key("WHATSAPP", "9876543210", "hi there")))
    }

    @Test
    fun pt14_actionLog_sentWinsOverALaterFailedTryOfTheSameSend() {
        val log = ActionLog()
        log.add(ActionLog.Kind.SMS, "big friend (+91 98765 43210)", true)
        log.add(ActionLog.Kind.SMS, "big friend", false, "compose box wasn't available")
        assertEquals(listOf("Sent an SMS to big friend (${PhoneMask.DOTS}3210)."), log.lines())
        assertTrue(log.went(ActionLog.Kind.SMS, "big friend"))
        val ans = log.answer("Not sent: compose box wasn't available.")
        assertEquals("Sent an SMS to big friend (${PhoneMask.DOTS}3210).", ans)
        // a failure to someone else stays
        log.add(ActionLog.Kind.SMS, "Asha", false, "no number")
        assertEquals(2, log.lines().size)
    }

    // ------------------------------------------------------------------ 3. phone numbers: last 4 digits

    private val d = PhoneMask.DOTS

    @Test
    fun pt14_phoneMask_indianFormats() {
        for (n in listOf("+91 98765 43210", "+919876543210", "9876543210", "098765 43210", "+91-98765-43210",
            "+91\u00A098765\u00A043210", "(+91) 98765 43210", "+91 98765\u201143210", "98765\u202F43210", "+91 9876 543 210")) {
            val out = PhoneMask.forModelText("Mobile $n home")
            assertFalse("$n -> $out", out.contains("98765") || out.contains("9876 543"))
            assertTrue("$n -> $out", out.contains("${d}3210"))
        }
        assertEquals("STD ${d}5678", PhoneMask.forModelText("STD 0452 234 5678"))
    }

    @Test
    fun pt14_phoneMask_internationalFormats() {
        assertEquals("US ${d}2671", PhoneMask.forModelText("US +1 (415) 555-2671"))
        assertEquals("UK ${d}0958", PhoneMask.forModelText("UK +44 20 7946 0958"))
        assertEquals("UAE ${d}4567", PhoneMask.forModelText("UAE +971 50 123 4567"))
        assertEquals("SG ${d}4567", PhoneMask.forModelText("SG +65 9123 4567"))
        assertEquals("DE ${d}6789", PhoneMask.forModelText("DE +49 30 123456789"))
    }

    @Test
    fun pt14_phoneMask_leavesDatesPricesOrdersAndProductLinks() {
        for (s in listOf("2026-12-21 10:32", "\u20b92,49,900", "order 402-1234567-1234567", "Call 100", "v1.2.3.4",
            "https://www.croma.com/apple-macbook-pro/p/3098765432", "www.example.in/item/9876543210"))
            assertEquals(s, PhoneMask.forModelText(s))
        // a phone link's number is masked
        assertEquals("https://wa.me/${d}3210?text=hi", PhoneMask.forModelText("https://wa.me/919876543210?text=hi"))
        assertEquals("tel:${d}3210", PhoneMask.forModelText("tel:+919876543210"))
    }

    @Test
    fun pt14_phoneMask_keepsTheNumbersTheUserTyped() {
        val keep = PhoneMask.numbersIn("SMS 98765 43210 hi")
        assertEquals(setOf("9876543210"), keep)
        assertEquals("To +91 98765 43210, not ${d}0001", PhoneMask.forModelText("To +91 98765 43210, not +91 90000 00001", keep))
        assertTrue(PhoneMask.numbersIn("Call big friend").isEmpty())
        val once = PhoneMask.forModelText("+91 98765 43210")
        assertEquals(once, PhoneMask.forModelText(once))
    }

    @Test
    fun pt14_cloudGate_masksScreenAndEarlierChat_butNotTheTasksOwnNumber() {
        val sent = CloudModel.safe(listOf(
            "system" to "You are Maya.",
            "user" to "Earlier in this chat:\nUser: my old number +91 91111 22222\n\nTask: SMS +91 98765 43210 hello",
            "assistant" to "{\"action\":\"read_screen\"}",
            "user" to "Result: ok\n\nScreen now:\n[3] TextView \"Mobile +91 90000 00001\"",
        ))
        assertTrue(sent[1].second.contains("Task: SMS +91 98765 43210 hello"))
        assertTrue(sent[1].second.contains("${d}2222"))
        assertFalse(sent[1].second.contains("91111"))
        assertTrue(sent[3].second.contains("Mobile ${d}0001"))
    }

    private val contactCard = """
## App window [com.android.contacts] "Contacts" (active)
[0] TextView "big friend" @100,100
[1] TextView "Mobile +91 90000 12345" @100,200
""".trimIndent()

    @Test
    fun pt14_agent_contactCardNumber_neverReachesTheModelOrTheChat() {
        val p = Phone(contactCard)
        val r = agent(p, "Read my old messages from big friend", listOf(
            """{"action":"read_screen"}""",
            """{"action":"done","answer":"big friend's number is +91 90000 12345 and the last message says hi."}""",
        ))
        for (m in r.asked) for ((role, text) in m) if (role != "system") assertFalse(text, text.contains("90000 12345"))
        assertTrue(r.asked.last().joinToString { it.second }.contains("${d}2345"))
        assertFalse(r.result!!, r.result!!.contains("90000 12345"))
        assertTrue(r.result!!, r.result!!.contains("${d}2345"))
    }

    @Test
    fun pt14_agent_numberTheUserTyped_staysInTheAnswer() {
        val p = Phone(contactCard)
        val r = agent(p, "Whose number is +91 90000 12345?", listOf(
            """{"action":"read_screen"}""",
            """{"action":"done","answer":"+91 90000 12345 is big friend."}""",
        ))
        assertTrue(r.asked.last().joinToString { it.second }.contains("+91 90000 12345"))
        assertTrue(r.result!!, r.result!!.startsWith("+91 90000 12345 is big friend."))
    }

    // ------------------------------------------------------------------ 4. old step pictures

    @Test
    fun pt14_stepFolders_markedBeforeThisMasking_areCleanedOnce() {
        assertTrue(ShotMask.stale(null))
        assertTrue(ShotMask.stale(""))
        assertTrue(ShotMask.stale("1"))
        assertFalse(ShotMask.stale(ShotMask.MASK_VERSION.toString()))
        assertFalse(ShotMask.stale(" ${ShotMask.MASK_VERSION}\n"))
        assertFalse(ShotMask.stale("99"))
    }

    @Test
    fun pt14_stepWords_maskedAgain() {
        val line = JSONObject().put("n", 3).put("label", "Calling big friend (+91\u00A098765\u00A043210)")
            .put("result", "Opened contact: Mobile 90000 12345").toString()
        val o = JSONObject(ShotMask.remaskLine(line))
        assertEquals(3, o.getInt("n"))
        assertEquals("Calling big friend (${d}3210)", o.getString("label"))
        assertEquals("Opened contact: Mobile ${d}2345", o.getString("result"))
        assertEquals("Mobile ${d}2345", ShotMask.remaskLine("Mobile 90000 12345"))
        assertNotNull(ShotMask.remaskLine(""))
    }
}
