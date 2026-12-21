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
}
