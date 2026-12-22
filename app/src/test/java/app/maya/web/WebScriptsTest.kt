package app.maya.web

import app.maya.lite.LitePage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-9, AG-1, phone test 12: Maya's own built-in browser (a WebView, no setting needed) reads pages as text with
 * numbered items the quick helper knows, acts on them by number, never leaves for another app, and goes straight to a
 * shop's search results.
 */
class WebScriptsTest {
    private fun read(text: String, title: String = "Amazon.in : ram", url: String = "https://www.amazon.in/s?k=ram", items: Int = 3, cut: Boolean = false) =
        JSONObject().put("url", url).put("title", title).put("text", text).put("items", items).put("cut", cut).toString()

    @Test
    fun ag9_phoneTest12_readIsTheHelpersPage_withItemsAndSensitiveFields() {
        val json = read("[1] searchbox \"Search Amazon.in\" value: ram\nCrucial 16GB DDR4 3200 SODIMM ₹3,299\n" +
            "[2] link \"Crucial 16GB DDR4 3200 SODIMM\"\n[3] textbox \"Password\" ${WebScripts.SENSITIVE}")
        val text = WebScripts.format(json, closed = 1)!!
        assertTrue(text.startsWith("Page: Amazon.in : ram\nURL: https://www.amazon.in/s?k=ram\n"))
        assertTrue(text.contains("Maya closed 1 pop-up"))
        assertTrue(text.contains(WebScripts.PAGE_TEXT_LINE))
        val page = LitePage.parse(text)
        assertEquals(3, page.items.size)
        assertEquals("searchbox", page.byRef(1)!!.role)
        assertTrue(page.byRef(1)!!.typable)
        assertFalse(page.byRef(3)!!.typable) // (a password field: the user fills it in)
        assertEquals(2, page.find("Crucial 16GB DDR4 3200 SODIMM")!!.ref)
        assertTrue(page.text.contains("₹3,299"))
        assertFalse(page.text.contains(WebScripts.PAGE_TEXT_LINE))
    }

    @Test
    fun ag9_phoneTest12_emptyOrCutPages_saySo_andWaitUntilReadable() {
        assertTrue(WebScripts.format(read("", items = 0))!!.contains("no text yet"))
        assertTrue(WebScripts.format(read("x".repeat(200), cut = true))!!.contains("scroll down to read more"))
        assertNull(WebScripts.format("not json"))
        assertFalse(WebScripts.readable(read("Loading…", items = 0)))
        assertTrue(WebScripts.readable(read("y".repeat(300), items = 0)))
        assertTrue(WebScripts.readable(read("a", items = 6)))
        assertFalse(WebScripts.readable("{"))
    }

    @Test
    fun ag9_phoneTest12_onlyWebPagesOpen_otherLinksNeverLeaveForAnApp() {
        assertTrue(WebScripts.webPage("https://www.flipkart.com/search?q=ram"))
        assertFalse(WebScripts.webPage("intent://open#Intent;scheme=flipkart;end"))
        assertFalse(WebScripts.webPage("market://details?id=x"))
        assertFalse(WebScripts.webPage(null))
        assertEquals("https://amazon.in/s?k=ram", WebScripts.normalize("amazon.in/s?k=ram"))
        assertEquals("https://www.google.com/search?q=x", WebScripts.normalize(" https://www.google.com/search?q=x "))
        assertNull(WebScripts.normalize("tel:12345"))
        assertNull(WebScripts.normalize("smsto:12345"))
        assertNull(WebScripts.normalize("whatsapp://send?text=hi"))
        assertNull(WebScripts.normalize(""))
        assertEquals("https://www.flipkart.com/p/x",
            WebScripts.intentFallback("intent://p/x#Intent;scheme=flipkart;S.browser_fallback_url=https%3A%2F%2Fwww.flipkart.com%2Fp%2Fx;end"))
        assertNull(WebScripts.intentFallback("intent://p/x#Intent;scheme=flipkart;end"))
        assertNull(WebScripts.intentFallback("https://x.com"))
    }

    @Test
    fun ag9_phoneTest12_scriptsActOnTheNumberedItem_withTextSafelyQuoted() {
        assertTrue(WebScripts.click(12).contains("[data-maya-ref=\"12\"]"))
        val t = WebScripts.type(3, "16GB \"DDR4\" </script>\u2028", true)
        assertTrue(t.contains("[data-maya-ref=\"3\"]"))
        assertTrue(t, t.contains("\"16GB \\\"DDR4\\\" <\\/script>\\u2028\""))
        assertTrue(t.endsWith(",true)"))
        assertTrue(WebScripts.isSearch(4).contains("'SENSITIVE'"))
        assertTrue(WebScripts.READ.contains("data-maya-ref"))
        assertTrue(WebScripts.READ.contains(WebScripts.SENSITIVE))
        assertTrue(WebScripts.CLOSE_POPUPS.contains("reject all"))
        assertFalse(WebScripts.CLOSE_POPUPS.contains("accept all")) // (never Accept all)
        assertFalse(Regex("(?i)sign ?in|log ?in").containsMatchIn(WebScripts.CLOSE_POPUPS)) // (never a sign-in)
    }

    @Test
    fun ag9_phoneTest12_evaluateJavascriptAnswers_decode() {
        assertEquals("OK", WebScripts.decode("\"OK\""))
        assertEquals("", WebScripts.decode("null"))
        assertEquals("", WebScripts.decode(null))
        assertEquals("2", WebScripts.decode("2"))
        assertEquals("{\"a\":1}", WebScripts.decode("\"{\\\"a\\\":1}\""))
    }

    @Test
    fun ag9_phoneTest12_userAgent_isAPhoneBrowsers() {
        val wv = "Mozilla/5.0 (Linux; Android 11; RMX2193 Build/RP1A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0 Mobile Safari/537.36"
        val ua = WebScripts.userAgent(wv)
        assertFalse(ua.contains("; wv"))
        assertFalse(ua.contains("Version/4.0"))
        assertTrue(ua.contains("Chrome/131.0 Mobile"))
    }

    @Test
    fun ag9_phoneTest12_shopsGoStraightToTheirSearchResults() {
        assertEquals("https://www.amazon.in/s?k=16GB+DDR4+laptop+RAM", SiteSearch.url("https://www.amazon.in/", "16GB DDR4 laptop RAM"))
        assertEquals("https://www.flipkart.com/search?q=16GB+DDR4", SiteSearch.url("https://www.flipkart.com/", "16GB DDR4"))
        assertEquals("https://www.google.com/search?q=ram&tbm=shop", SiteSearch.url("https://www.google.com/search?tbm=shop&q=x", "ram"))
        assertEquals("https://www.google.co.in/search?q=ram", SiteSearch.url("https://www.google.co.in/", "ram"))
        assertEquals("https://en.wikipedia.org/w/index.php?search=RAM", SiteSearch.url("https://en.wikipedia.org/wiki/Main", "RAM"))
        assertNull(SiteSearch.url("https://www.zomato.com/", "biryani"))
        assertNull(SiteSearch.url("https://www.amazon.in/", " "))
        assertNull(SiteSearch.url(null, "ram"))
        assertEquals("amazon.in", SiteSearch.host("https://www.amazon.in/s?k=1"))
        assertEquals("flipkart.com", SiteSearch.host("https://m.flipkart.com"))
        assertTrue(SiteSearch.HINT.contains("amazon.in/s?k="))
        assertTrue(SiteSearch.HINT.contains("flipkart.com/search?q="))
        assertTrue(SiteSearch.HINT.contains("tbm=shop"))
    }
}
