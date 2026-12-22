package app.maya.miniapp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** MA-2, MA-3: what the host serves (bridge first, no network) and the user's model's requests. */
class MiniAppWebTextTest {
    @Test
    fun ma3_bridgeScriptFirst_andPathsInsideTheApp() {
        assertEquals("<html><head><script src=\"__maya.js\"></script><title>x</title></head></html>",
            MiniAppWebText.inject("<html><head><title>x</title></head></html>"))
        assertEquals("<HTML lang=\"en\"><head><script src=\"__maya.js\"></script></head><body></body></HTML>",
            MiniAppWebText.inject("<HTML lang=\"en\"><body></body></HTML>"))
        assertEquals("<script src=\"__maya.js\"></script><div>a</div>", MiniAppWebText.inject("<div>a</div>"))
        assertEquals("https://appassets.androidplatform.net/miniapp/expense-tracker/", MiniAppWebText.base("expense-tracker"))
        assertEquals("files/a.jpg", MiniAppWebText.relPath("expense-tracker", "/miniapp/expense-tracker/files/a.jpg"))
        assertEquals("index.html", MiniAppWebText.relPath("expense-tracker", "/miniapp/expense-tracker/"))
        assertNull(MiniAppWebText.relPath("expense-tracker", "/miniapp/other/index.html"))
        assertEquals("application/javascript", MiniAppWebText.mime("app.js"))
        assertEquals("image/jpeg", MiniAppWebText.mime("files/x.JPG"))
        assertTrue(MiniAppWebText.SHIM.contains("window.maya = maya"))
    }

    @Test
    fun ma2_noNetworkUnlessTheManifestAsks() {
        val csp = MiniAppWebText.csp(false)!!
        assertTrue(csp.contains("connect-src 'self'"))
        assertTrue(csp.contains("default-src 'self'"))
        assertNull(MiniAppWebText.csp(true))
    }

    @Test
    fun ma3_modelRequests_pictureAndWords() {
        val o = JSONObject(MiniAppModel.body("google/gemini-2.5-flash", null, MiniAppModel.OCR_PROMPT, "data:image/jpeg;base64,AAA"))
        val content = o.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        assertEquals("text", content.getJSONObject(0).getString("type"))
        assertEquals("data:image/jpeg;base64,AAA", content.getJSONObject(1).getJSONObject("image_url").getString("url"))
        assertEquals(false, o.getBoolean("stream"))
        val w = JSONObject(MiniAppModel.body("m", MiniAppModel.ASK_SYSTEM, "hi"))
        assertEquals("system", w.getJSONArray("messages").getJSONObject(0).getString("role"))
        assertEquals("hi", w.getJSONArray("messages").getJSONObject(1).getString("content"))
        assertEquals("Paid ₹320", MiniAppModel.answer("{\"choices\":[{\"message\":{\"content\":\" Paid ₹320 \"}}]}"))
        assertEquals("ab", MiniAppModel.answer("{\"choices\":[{\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"a\"},{\"type\":\"text\",\"text\":\"b\"}]}}]}"))
        val e = MiniAppModel.errorText(404, "{\"error\":{\"message\":\"No endpoints found that support image input\"}}", "deepseek/deepseek-v4.1-flash", true)
        assertTrue(e, e.startsWith("deepseek/deepseek-v4.1-flash can't read pictures"))
        assertTrue(MiniAppModel.errorText(401, "", "m", false).contains("key"))
    }
}
