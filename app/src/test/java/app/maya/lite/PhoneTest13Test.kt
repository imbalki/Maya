package app.maya.lite

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.function.Consumer
import java.util.function.Function

/**
 * Phone test 13 (Narzo 20, Android 11, 4 GB): the accessibility service crashed on a null child under low memory; the
 * Steps screen's pictures showed a key and a whole phone number; an SMS to "big friend" went round a Messages /
 * WhatsApp chooser 4 times, named "My Jio" (the same number) on the card and never used the Always rule.
 */
class PhoneTest13Test {
    /** Made up, built in pieces (no real key looks like it in the code). */
    private val PREFIX = "sk-" + "or-" + "v1-"
    private val KEY = PREFIX + "0a1b2c3d4e5f6071".repeat(4)

    // ------------------------------------------------------------------ 1. the crash: a walk that never fails

    private class N(val name: String, val kids: List<N?> = emptyList(), val broken: Boolean = false)

    private fun walk(root: N?, max: Int = 100, queueMax: Int = 100): List<String> {
        val seen = mutableListOf<String>()
        NodeWalk.breadthFirst(root, max, queueMax, Function<N, List<N?>?> { n ->
            if (n.broken) throw NullPointerException("recycled")
            n.kids
        }, Consumer<N> { seen += it.name })
        return seen
    }

    @Test
    fun pt13_nodeWalk_skipsNullChildren_whichCrashedTheService() {
        val root = N("root", listOf(N("a"), null, N("b", listOf(null, N("c")))))
        assertEquals(listOf("root", "a", "b", "c"), walk(root))
    }

    @Test
    fun pt13_nodeWalk_anItemThatWentAway_isSkipped_theOthersStillCount() {
        val root = N("root", listOf(N("gone", listOf(N("lost")), broken = true), N("b")))
        assertEquals(listOf("root", "gone", "b"), walk(root))
    }

    @Test
    fun pt13_nodeWalk_nullRoot_andLimits() {
        assertEquals(emptyList<String>(), walk(null))
        val wide = N("root", (1..50).map { N("k$it") })
        assertEquals(10, walk(wide, max = 10).size)
        assertEquals(6, walk(wide, queueMax = 5).size) // the root and 5 waiting
    }

    // ------------------------------------------------------------------ 2. step pictures: what is blacked out

    @Test
    fun pt13_shotMask_coversAKey_andAWholeNumber_keepingItsLast4() {
        val items = listOf(
            ShotMask.Item(KEY, 10, 100, 700, 160),
            ShotMask.Item("big friend +91 98765 43210", 10, 200, 700, 260),
            ShotMask.Item("Hello there", 10, 300, 700, 360),
        )
        val boxes = ShotMask.boxes(items, 0.5f, 360, 800)
        assertEquals(2, boxes.size)
        assertEquals("[hidden key]", boxes[0].label)
        assertTrue(boxes[1].label, boxes[1].label.endsWith("3210"))
        assertFalse(boxes[1].label, boxes[1].label.contains("98765"))
        // in the picture's pixels (half the screen), a little larger, clipped to the picture
        assertEquals(3, boxes[0].left)
        assertEquals(48, boxes[0].top)
        assertEquals(352, boxes[0].right)
        assertEquals(82, boxes[0].bottom)
    }

    @Test
    fun pt13_shotMask_userScreenshotKeepsNumbers_butNeverAKey() {
        assertNull(ShotMask.cover("Call +91 98765 43210", phones = false))
        assertEquals("[hidden key]", ShotMask.cover(PREFIX + "abc123", phones = false))
        assertNull(ShotMask.cover(null))
        assertNull(ShotMask.cover("Order #12345 for 499"))
    }

    @Test
    fun pt13_shotMask_emptyOrOffPictureItems_getNoBox() {
        val key = PREFIX + "0123456789abcdef"
        assertTrue(ShotMask.boxes(listOf(ShotMask.Item(key, 50, 50, 50, 90)), 1f, 100, 100).isEmpty())
        assertTrue(ShotMask.boxes(listOf(ShotMask.Item(key, 500, 500, 600, 600)), 1f, 100, 100).isEmpty())
        // one box for the same bounds twice (a text and its description)
        assertEquals(1, ShotMask.boxes(listOf(ShotMask.Item(key, 0, 0, 50, 20), ShotMask.Item(key, 0, 0, 50, 20)), 1f, 100, 100).size)
    }

    @Test
    fun pt13_shotMask_lockOrUnreadableScreen_isAPlaceholder() {
        assertTrue(ShotMask.placeholder(secret = true, readable = true))
        assertTrue(ShotMask.placeholder(secret = false, readable = false))
        assertFalse(ShotMask.placeholder(secret = false, readable = true))
    }

    @Test
    fun pt13_stepPictures_keptSevenDaysAtMost() {
        val now = 1_800_000_000_000L
        val day = 24L * 60 * 60 * 1000
        val names = listOf((now - 8 * day).toString(), (now - 6 * day).toString(), "notes", now.toString())
        assertEquals(listOf((now - 8 * day).toString()), ShotMask.expiredRuns(names, now))
        assertEquals(7, ShotMask.KEEP_DAYS)
    }

    // ------------------------------------------------------------------ 3. SMS: one try, the typed name, no chooser

    @Test
    fun pt13_twoContactsOnOneNumber_theTypedNameWins() {
        assertEquals("big friend", ContactMatch.preferName(listOf("My Jio", "big friend"), "Send an SMS to big friend: hi"))
        assertEquals("My Jio", ContactMatch.preferName(listOf("My Jio", "big friend"), "SMS 9876543210 hi"))
        assertNull(ContactMatch.preferName(emptyList(), "x"))
        // contacts found by name that share one number are one person
        val m = ContactMatch.pick("friend", listOf("My Jio friend" to "+91 98765 43210", "big friend" to "098765 43210"))
        assertTrue(m is ContactMatch.Match.One)
    }

    @Test
    fun pt13_sendOnce_sameTextAndNumber_isOneKey() {
        assertEquals(SendOnce.key("SMS", "+91 98765 43210", "Hi  there"), SendOnce.key("SMS", "09876543210", "hi there"))
        assertFalse(SendOnce.key("SMS", "9876543210", "hi") == SendOnce.key("WHATSAPP", "9876543210", "hi"))
        assertTrue(SendOnce.again(LiteAgent.Outcome("Sent.", sent = true), "big friend").text.startsWith("ALREADY SENT"))
        assertTrue(SendOnce.again(LiteAgent.Outcome("no", denied = true), "big friend").denied)
        assertTrue(SendOnce.again(LiteAgent.Outcome("draft left", failed = true), "big friend").failed)
    }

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

    private class Fake(
        val ready: Boolean = true,
        val smsApp: String? = null,
        val onOpen: () -> Unit = {},
    ) : LitePhone {
        val cards = mutableListOf<String?>()
        val sent = mutableListOf<Pair<String, String>>()
        val opened = mutableListOf<Pair<String, String>>()
        override fun contacts(name: String) = listOf("big friend" to "+91 98765 43210").filter { it.first.contains(name, true) }
        override fun namesFor(number: String) = listOf("My Jio", "big friend")
        override fun international(number: String): String? = number
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?): Direct {
            cards += name
            return Direct(Direct.Status.DONE)
        }
        override fun line(kind: CommsKind) = Line(ready)
        override fun directSms(session: String, name: String?, number: String, text: String, sim: String?): Direct {
            sent += number to text
            return Direct(Direct.Status.DONE)
        }
        override fun defaultSmsApp() = smsApp
        override fun openSms(number: String, text: String): Boolean {
            opened += number to text
            onOpen()
            return true
        }
    }

    private fun run(p: Phone, task: String, steps: List<String>, lp: LitePhone): String {
        val q = ArrayDeque(steps)
        val events = mutableListOf<JSONObject>()
        LiteAgent("s", { q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }, p::tool,
            { events += it }, { false }, phone = lp).run(task, "")
        return events.last { it.getString("type") == "result" }.getString("result")
    }

    private val home = """
## App window [com.android.launcher] "Home" (active)
[0] TextView "Clock" @100,100
""".trimIndent()

    @Test
    fun pt13_sms_calledFourTimes_sentOnce_neverALoop() {
        val p = Phone(home)
        val lp = Fake()
        val sms = """{"action":"send_sms","contact":"big friend","text":"Test message from Maya, please ignore"}"""
        run(p, "SMS big friend Test message from Maya, please ignore", listOf(sms, sms, sms, sms), lp)
        assertEquals(1, lp.sent.size)
        assertEquals(1, lp.cards.size)
    }

    @Test
    fun pt13_sms_toANumberTwoContactsShare_cardNamesTheTypedOne() {
        val p = Phone(home)
        val lp = Fake()
        run(p, "Send an SMS to big friend: hi", listOf("""{"action":"send_sms","contact":"+919876543210","text":"hi"}"""), lp)
        assertEquals(listOf<String?>("big friend"), lp.cards)
    }

    @Test
    fun pt13_sms_withoutPermission_opensTheDefaultSmsApp_noChooser_andTapsSendOnce() {
        val conv = """
## App window [com.google.android.apps.messaging] "big friend" (active)
[0] TextView "big friend" @200,100
[1] EditText "hi" @300,1400 {click edit focused}
[2] ImageButton desc="Send SMS" @650,1400 {click}
""".trimIndent()
        val sentScreen = """
## App window [com.google.android.apps.messaging] "big friend" (active)
[0] TextView "hi" @300,1200
[1] EditText "Text message" (hint) @300,1400 {click edit}
""".trimIndent()
        val p = Phone(home)
        p.on["tap"] = { p.screen = sentScreen; "Tapped." }
        val lp = Fake(ready = false, smsApp = "com.google.android.apps.messaging", onOpen = { p.screen = conv })
        val r = run(p, "SMS big friend hi", listOf("""{"action":"send_sms","contact":"big friend","text":"hi"}"""), lp)
        assertEquals(listOf("+919876543210" to "hi"), lp.opened)
        assertFalse(p.names().contains("open_url"))
        assertEquals(listOf("tap"), p.names())
        assertFalse(r, r.startsWith("I couldn't"))
    }
}
