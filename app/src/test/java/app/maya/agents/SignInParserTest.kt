package app.maya.agents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AG-5: links and device codes read from each agent's sign-in output (sample output, ANSI already stripped). */
class SignInParserTest {
    @Test
    fun ag5_deviceFlows() {
        for (a in listOf("opencode", "hermes", "grok", "copilot", "muse")) assertTrue(a, SignInParser.isDeviceFlow(a, false))
        for (a in listOf("claude", "agy", "vibe")) assertFalse(a, SignInParser.isDeviceFlow(a, true))
        assertFalse(SignInParser.isDeviceFlow("codex", false))
        assertTrue(SignInParser.isDeviceFlow("codex", true))
    }

    @Test
    fun ag1_openCodeAccount_codeFirstThenLink() {
        val out = "┌  Add credential\n│\n●  Enter code: WXYZ-5678\n│\n◇  Authorization started\n│  https://opencode.ai/auth/device?code=WXYZ-5678\n"
        assertEquals("WXYZ-5678", SignInParser.code("opencode", out))
        assertEquals("https://opencode.ai/auth/device?code=WXYZ-5678", SignInParser.url("opencode", true, out))
    }

    @Test
    fun ag1_openCode_linkNotWholeYet_orNotItsSite() {
        assertNull(SignInParser.url("opencode", true, "Authorization started\nhttps://opencode.ai/auth/dev"))
        assertNull(SignInParser.url("opencode", true, "Authorization started\nhttps://opencode.ai.evil.example/x \n"))
        assertNull(SignInParser.url("opencode", true, "https://opencode.ai/auth/device \nAuthorization started\n"))
    }

    @Test
    fun ag5_hermesNousPortal() {
        val out = "\nTo continue:\n  1. Open: https://portal.nousresearch.com/device?user_code=ABCD-EFGH\n" +
            "  2. If prompted, enter code: ABCD-EFGH\nWaiting for approval (polling every 5s)...\n"
        assertEquals("https://portal.nousresearch.com/device?user_code=ABCD-EFGH", SignInParser.url("hermes", true, out))
        assertEquals("ABCD-EFGH", SignInParser.code("hermes", out))
    }

    @Test
    fun ag5_hermes_onlyNousSite_andWholeCode() {
        assertNull(SignInParser.url("hermes", true, "  1. Open: https://nousresearch.com.evil.example/device \n"))
        assertNull(SignInParser.url("hermes", true, "  1. Open: https://portal.nousresearch.com/dev"))
        assertNull(SignInParser.code("hermes", "  2. If prompted, enter code: ABCD-EF"))
    }

    @Test
    fun ag5_codexDeviceCode() {
        val out = "Follow these steps to sign in with ChatGPT using device code authorization:\n\n" +
            "1. Open this link in your browser and sign in to your account\n   https://auth.openai.com/codex/device\n\n" +
            "2. Enter this one-time code (expires in 15 minutes)\n   ABCD-EFGHI\n"
        assertEquals("https://auth.openai.com/codex/device", SignInParser.url("codex", true, out))
        assertEquals("ABCD-EFGHI", SignInParser.code("codex", out))
    }

    @Test
    fun ag5_codexBrowserAndClaudeLinks() {
        val claude = "Browser didn't open? Use the url below to sign in (c to copy)\n\n" +
            "https://claude.ai/oauth/authorize?code=true&client_id=abc&state=s123\n"
        assertEquals("https://claude.ai/oauth/authorize?code=true&client_id=abc&state=s123", SignInParser.url("claude", false, claude))
        val codex = "Starting local login server on http://localhost:1455.\nIf your browser did not open, navigate to this URL to authenticate:\n\n" +
            "https://auth.openai.com/oauth/authorize?response_type=code&client_id=app_x&state=q\n"
        assertEquals("https://auth.openai.com/oauth/authorize?response_type=code&client_id=app_x&state=q", SignInParser.url("codex", false, codex))
    }

    @Test
    fun ag5_antigravityGoogleLink() {
        val out = "Please visit https://accounts.google.com/o/oauth2/auth?client_id=1&scope=x to sign in\n"
        assertEquals("https://accounts.google.com/o/oauth2/auth?client_id=1&scope=x", SignInParser.url("agy", false, out))
    }

    @Test
    fun ag5_dashedCodeFallback() {
        assertEquals("WDJB-MJHT", SignInParser.code("grok", "Your code is WDJB-MJHT, confirm it in the browser"))
        assertNull(SignInParser.code("grok", "no code here"))
    }
}
