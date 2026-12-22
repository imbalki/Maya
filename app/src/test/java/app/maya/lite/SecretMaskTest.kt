package app.maya.lite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AP-1, phone test 11: keys, tokens and card numbers never reach a model as screen text; ordinary text does. */
class SecretMaskTest {
    companion object {
        /** A made-up key in OpenRouter's shape (built here, so the source holds no key-shaped text). */
        val FAKE_OPENROUTER = "sk-" + "or-" + "v1-" + "0a1b2c3d4e5f6071".repeat(4)
    }

    private fun m(s: String) = SecretMask.maskText(s)

    @Test
    fun ap1_openRouterKey_inAChat_isHidden() {
        val key = FAKE_OPENROUTER
        val out = m("[3] TextView \"here is the key $key\" @300,900")
        assertFalse(out.contains(key))
        assertFalse(out.contains("0a1b2c3d4e5f"))
        assertTrue(out.contains(SecretMask.KEY))
        assertTrue(out.contains("here is the key"))
    }

    @Test
    fun ap1_knownKeyShapes_areHidden() {
        for (k in listOf(
            "sk-" + "proj-AbCdEf1234567890GhIjKlMnOpQrStUv",
            "sk-" + "ant-api03-AbCdEf1234567890GhIjKlMnOpQrStUv_wxyz",
            "gh" + "p_1234567890abcdefABCDEF1234567890abcd",
            "github" + "_pat_11ABCDEFG0123456789_abcdefghijklmnop",
            "AI" + "zaSyD-1234567890abcdefghijklmnopqrstu",
            "xo" + "xb-1234567890-abcdefghij",
            "h" + "f_AbCdEfGhIjKlMnOpQrStUvWxYz123456",
            "ey" + "JhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c",
        )) {
            val out = m("token: $k end")
            assertFalse("$k leaked: $out", out.contains(k))
            assertTrue(out, out.startsWith("token: [hidden") && out.endsWith(" end"))
        }
    }

    @Test
    fun ap1_bearer_hexAndBase64Tokens_areHidden() {
        assertEquals("Authorization: Bearer [hidden token]", m("Authorization: Bearer abc.DEF123456789xyz"))
        assertEquals("sha [hidden token]", m("sha 0123456789abcdef0123456789abcdef01234567"))
        assertEquals("[hidden token]", m("dGhpcyBpcyBhIHNlY3JldCB0b2tlbiAxMjM0NTY3ODkw"))
    }

    @Test
    fun ap1_cardNumbers_areHidden_otherNumbersStay() {
        assertEquals("card [hidden card number] exp", m("card 4111 1111 1111 1111 exp"))
        assertEquals("[hidden card number]", m("4111-1111-1111-1111"))
        assertEquals("[hidden card number]", m("5500005555555559"))
        // a phone number, a price, a 13-digit number that fails the card check
        val plain = "Call +91 98765 43210 · ₹2,999 · ref 1234567890123"
        assertEquals(plain, m(plain))
        assertTrue(SecretMask.cardNumber("4111111111111111"))
        assertFalse(SecretMask.cardNumber("4111111111111112"))
        assertFalse(SecretMask.cardNumber("0000000000000"))
    }

    @Test
    fun ap1_shoppingText_linksAndScreenLines_stayAsTheyAre() {
        for (s in listOf(
            "https://www.amazon.in/Crucial-16GB-DDR4-3200MHz-CT16G4SFRA32A/dp/B08C511GQH",
            "Crucial RAM 16GB DDR4 3200MHz SODIMM Laptop Memory ₹2,999 (4,512 ratings)",
            "risk-assessment-for-the-quarter-plan and sk-learn-is-a-python-library-name",
            "[0] TextView \"Hi\" @360,300 {click}",
            "## App window [com.whatsapp] \"WhatsApp\" (active)",
            "/storage/emulated/0/Pictures/Maya/Maya_20261221_101500.jpg",
            "Supercalifragilisticexpialidociousnessandmore",
        )) assertEquals(s, m(s))
    }

    @Test
    fun ap1_mask_isIdempotent_andNullSafe() {
        val once = m("key $FAKE_OPENROUTER and 4111 1111 1111 1111")
        assertEquals(once, m(once))
        assertNull(SecretMask.mask(null))
        assertEquals("short", m("short"))
    }

    // ------------------------------------------------------------------ phone test 12: the key leaked again

    private val hex64 = "0a1b2c3d4e5f6071".repeat(4)
    private val prefix = "sk-" + "or-" + "v1-"

    @Test
    fun ap1_pt12_openRouterKey_cutShort_byTheReadOrAnEllipsis_isHidden() {
        // read_screen clips a node at 157 characters and adds "..."; WhatsApp's chat list ends a preview with "…"
        for (cut in listOf(prefix + "0a1b2c3d4e...", prefix + "0a1b\u2026", prefix + "0a1b2c3d", prefix)) {
            val out = m("[7] TextView \"key for Maya: $cut\" @300,900")
            assertFalse("$cut leaked: $out", out.contains("sk-or"))
            assertFalse(out, out.contains("0a1b"))
            assertTrue(out, out.contains(SecretMask.KEY))
        }
    }

    @Test
    fun ap1_pt12_openRouterKey_splitBySpacesOrLineBreaks_isHidden() {
        val groups = hex64.chunked(16)
        for (sep in listOf(" ", "\n", "\r\n", "  ")) {
            val out = m("Use this: " + prefix + groups.joinToString(sep) + " and keep it safe")
            for (g in groups) assertFalse("$sep: $out", out.contains(g))
            assertTrue(out, out.endsWith(" and keep it safe"))
        }
        // a word after the key that happens to be hex letters only ("facade", "add") is not eaten
        assertEquals(SecretMask.KEY + " add it", m(prefix + hex64 + " add it"))
    }

    @Test
    fun ap1_pt12_openRouterKey_withInvisibleMarks_insideALongerBubble_isHidden() {
        val marked = prefix + hex64.substring(0, 20) + "\u200B" + hex64.substring(20, 40) + "\u00AD" + hex64.substring(40)
        val out = m("Hi! Here is the OpenRouter key for testing Maya, please don't share it: $marked thanks, 10:32 PM")
        assertFalse(out, out.contains(hex64.substring(20, 40)))
        assertFalse(out, out.contains(hex64.substring(40)))
        assertTrue(out, out.contains("please don't share it: " + SecretMask.KEY + " thanks, 10:32 PM"))
        // the ordinary marks of other scripts stay (a joiner between Indic letters)
        val malayalam = "\u0D28\u0D4D\u200D\u0D28 is fine and long enough"
        assertEquals(malayalam, m(malayalam))
    }

    @Test
    fun ap1_pt12_keySplitOverTwoNodes_bothPiecesHidden() {
        val screen = "[3] TextView \"key " + prefix + hex64.substring(0, 18) + "\" @300,900\n[4] TextView \"" + hex64.substring(18) + "\" @300,950"
        val out = m(screen)
        assertFalse(out, out.contains(hex64.substring(0, 18)))
        assertFalse(out, out.contains(hex64.substring(18)))
    }

    @Test
    fun ap1_pt12_screenList_masksBeforeCutting_a60CharacterItem() {
        // the quick helper's list cuts an item at 60 characters: masked first, so a key near the cut never shows
        val bubble = "Here is the OpenRouter key for testing Maya today: " + prefix + hex64
        val raw = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[5] TextView \"$bubble\" @300,900"
        val list = LiteScreen.parse(raw).compact(LitePrompt.CLOUD_SCREEN_CHARS)
        assertFalse(list, list.contains("sk-or"))
        assertFalse(list, list.contains("0a1b2c3d"))
        assertTrue(list, list.contains("[hidden")) // (the placeholder itself may be cut at 60)
    }

    @Test
    fun ap1_pt12_webPage_andEveryMessageToTheModel_areMasked() {
        val page = LitePage.parse("[1] heading \"Your key\"\n" + prefix + hex64 + "\n[2] button \"Copy\"")
        assertFalse(page.compact(5000).contains("0a1b2c3d"))
        val sent = CloudModel.safe(listOf("system" to "You are Maya.", "user" to "earlier: $prefix$hex64",
            "assistant" to """{"action":"type","text":"$prefix$hex64"}""", "user" to "Result: typed $prefix${hex64.take(12)}..."))
        assertEquals("You are Maya.", sent[0].second)
        for (x in sent.drop(1)) {
            assertFalse(x.second, x.second.contains("0a1b2c3d"))
            assertTrue(x.second, x.second.contains(SecretMask.KEY))
        }
    }

    @Test
    fun ap1_pt12_hexPieces_needLettersAndDigits_soOrdersAndPricesStay() {
        for (s in listOf("order 402-1234567-1234567", "ref 12345678901", "deadbeefdeadbeefdead feed", "Crucial CT16G4SFRA32A 16GB"))
            assertEquals(s, m(s))
        assertEquals("[hidden token]", m("3d4e5f60718293a4"))
    }

    @Test
    fun ap1_pt12_phoneNumbers_inTheChat_showTheLast4Digits() {
        val d = PhoneMask.DOTS
        assertEquals("Calling big friend (${d}3210).", PhoneMask.maskText("Calling big friend (+919876543210)."))
        assertEquals("Open tel:${d}3210", PhoneMask.maskText("Open tel:+91 98765 43210"))
        assertEquals("https://wa.me/${d}3210?text=hi", PhoneMask.maskText("https://wa.me/919876543210?text=hi"))
        assertEquals("Call ${d}6789 now", PhoneMask.maskText("Call 044 2345 6789 now"))
        for (s in listOf("2026-12-21 10:32", "@360,300", "\u20b92,999", "order 402-1234567-1234567", "v1.2.3.4", "Call 100"))
            assertEquals(s, PhoneMask.maskText(s))
        val once = PhoneMask.maskText("+91 98765-43210")
        assertEquals(once, PhoneMask.maskText(once))
        assertEquals("key ${SecretMask.KEY} to ${d}3210", PhoneMask.forChat("key $prefix$hex64 to +919876543210"))
    }
}
