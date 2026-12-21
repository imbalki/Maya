package app.maya.lite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AG-1, LM-3: Maya's own light helper's prompt stays small and its answers are read leniently (phone test 9 format). */
class LitePromptTest {
    @Test
    fun ag1_systemPromptAndTask_underBudget() {
        val first = LitePrompt.messages("Open Settings and turn on Bluetooth", "", emptyList())
        val tokens = first.sumOf { LitePrompt.tokens(it.second) }
        assertTrue("prompt was $tokens tokens", tokens < LitePrompt.PROMPT_BUDGET)
        assertTrue(LitePrompt.tokens(LitePrompt.SYSTEM) < 600)
    }

    @Test
    fun ag1_longTask_staysUnder8192Context() {
        val steps = (1..30).map { LitePrompt.Step("""{"action":"read_screen"}""", "x".repeat(20_000)) }
        val msgs = LitePrompt.messages("task", "earlier ".repeat(1000), steps, "y".repeat(20_000))
        val tokens = msgs.sumOf { LitePrompt.tokens(it.second) }
        assertTrue("request was $tokens tokens", tokens + 256 < 8192)
        assertTrue(msgs.any { it.second.contains("earlier steps left out") })
        assertTrue(msgs.last().second.contains("Screen now:"))
    }

    @Test
    fun ag1_parse_newFormat_allActions() {
        assertEquals("Calculator", LitePrompt.parse("""{"action":"open_app","name":"Calculator"}""")!!.args.getString("name"))
        assertEquals(12, LitePrompt.parse("""{"action":"tap","id":12}""")!!.args.getInt("id"))
        assertEquals("7", LitePrompt.parse("""{"action":"tap_text","text":"7"}""")!!.args.getString("text"))
        assertEquals("hi", LitePrompt.parse("""{"action":"type","text":"hi"}""")!!.args.getString("text"))
        assertEquals("back", LitePrompt.parse("""{"action":"back"}""")!!.kind)
        assertEquals("Asha", LitePrompt.parse("""{"action":"call","contact":"Asha"}""")!!.args.getString("contact"))
        val sms = LitePrompt.parse("""{"action":"send_sms","contact":"Asha","text":"On my way"}""")!!
        assertEquals("send_sms", sms.kind)
        assertEquals("On my way", sms.args.getString("text"))
        val wa = LitePrompt.parse("""{"action":"whatsapp","contact":"+91 98765 43210","text":"hi"}""")!!
        assertEquals("whatsapp", wa.kind)
        val d = LitePrompt.parse("""{"action":"done","answer":"56"}""")!!
        assertEquals("done", d.kind)
        assertEquals("56", d.answer)
    }

    @Test
    fun ag1_parse_lenient_fencesWordsAndSpellings() {
        val a = LitePrompt.parse("Sure! Here it is:\n```json\n{\"action\": \"tap\", \"id\": \"7\"}\n```\nThat taps it.")!!
        assertEquals("tap", a.kind)
        assertEquals(7, a.args.getInt("id"))
        assertEquals("tap_text", LitePrompt.parse("""{"action":"tap","text":"Equals"}""")!!.kind) // a label, not a number
        assertEquals("open_app", LitePrompt.parse("""{"open_app":"Clock"}""")!!.kind) // the action as its only key
        assertEquals("Clock", LitePrompt.parse("""{"open_app":"Clock"}""")!!.args.getString("name"))
        assertEquals("tap", LitePrompt.parse("""{"type":"tap","id":3}""")!!.kind)
        assertEquals("open_app", LitePrompt.parse("""{"tool":"open","app":"Clock"}""")!!.kind) // the older format
        assertEquals("send_sms", LitePrompt.parse("""{"action":"Send SMS","to":"Asha","message":"hi"}""")!!.kind)
        assertEquals("back", LitePrompt.parse("""<think>hmm {not json}</think>{"action":"press","button":"back"}""")!!.kind)
        assertEquals("type", LitePrompt.parse("""{"action":"type","text":"a {b} \"c\""}""")!!.kind)
        assertEquals("up", LitePrompt.parse("""{"action":"scroll_up"}""")!!.args.getString("direction"))
        assertEquals("It is 5 PM.", LitePrompt.parse("It is 5 PM.")!!.answer) // plain words: the answer
    }

    @Test
    fun ag1_parse_refusesWhatCantRun() {
        assertNull(LitePrompt.parse("""{"action":"fly"}"""))
        assertNull(LitePrompt.parse("""{"action":"tap"}"""))
        assertNull(LitePrompt.parse("""{"action":"send_sms","contact":"Asha"}""")) // no text
        assertNull(LitePrompt.parse("""{"action":"whatsapp","text":"hi"}""")) // no contact
        assertNull(LitePrompt.parse("{broken"))
    }

    @Test
    fun ag1_route_ownHelper() {
        assertTrue(LiteRoute.ownHelper("maya-local", 8192, false, false))
        assertTrue(LiteRoute.ownHelper("maya-local", 2048, false, false))
        assertFalse(LiteRoute.ownHelper("maya-local", 32768, false, false))
        assertTrue(LiteRoute.ownHelper("maya-local", 32768, true, false)) // LiteRT: JSON in text, no tool calling
        assertFalse(LiteRoute.ownHelper("maya-local", 0, false, false)) // nothing to start: the usual path says so
        assertTrue(LiteRoute.ownHelper("maya-local", 0, false, true)) // Maya starts one itself
        assertFalse(LiteRoute.ownHelper("openrouter", 2048, false, true))
        assertFalse(LiteRoute.ownHelper(null, 2048, true, true))
        assertEquals(LiteRoute.SWITCH_NOTE, LiteRoute.note(8192, false))
        assertEquals(LiteRoute.SWITCH_NOTE_OWN, LiteRoute.note(8192, true))
    }

    @Test
    fun lm3_pick_prefersLargerThatFits() {
        val bonsai = LiteRoute.Candidate("bonsai", "Bonsai 1.7B", 1_100_000_000, true)
        val gemma = LiteRoute.Candidate("gemma", "Gemma 4 E2B", 2_600_000_000, true)
        val huge = LiteRoute.Candidate("big", "Big 8B", 5_000_000_000, false)
        assertEquals("gemma", LiteRoute.pick(listOf(bonsai, gemma, huge))!!.id)
        assertEquals("bonsai", LiteRoute.pick(listOf(bonsai, huge))!!.id)
        assertNull(LiteRoute.pick(listOf(huge)))
    }

    @Test
    fun pr2_cloudPrompt_holdsOnlyTheGroupsTheTaskNeeds() {
        val plain = LitePrompt.systemCloud("Open the calculator and add 7 and 8")
        assertTrue(!plain.contains("send_sms") && !plain.contains("open_url") && !plain.contains("\"call\""))
        assertTrue(plain.contains("open_app") && plain.contains("done"))
        val sms = LitePrompt.systemCloud("Send an SMS to big friend saying hi")
        assertTrue(sms.contains("send_sms") && sms.contains("Maya asks the user"))
        assertTrue(LitePrompt.systemCloud("Call big friend").contains("\"call\""))
        val shop = LitePrompt.systemCloud("Compare the price of 16 GB DDR4 laptop RAM on Amazon and Flipkart")
        assertTrue(shop.contains("open_url") && shop.contains("Never add to cart"))
        assertTrue(LitePrompt.systemCloud("Open the calculator", web = true).contains("open_url"))
        // a short task's prompt stays well under the full one
        assertTrue(LitePrompt.tokens(plain) < LitePrompt.tokens(LitePrompt.SYSTEM_CLOUD))
        assertEquals(setOf("messaging"), LitePrompt.cloudGroups("text Asha that I'm late"))
        // the cloud request uses it
        val m = LitePrompt.messages("Open the calculator", "", emptyList(), null, cloud = true)
        assertEquals(plain, m[0].second)
    }
}
