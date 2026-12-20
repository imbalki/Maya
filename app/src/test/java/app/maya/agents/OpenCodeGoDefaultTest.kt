package app.maya.agents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** AG-1: OpenCode's default provider is OpenCode Go (model ids opencode-go/<id>). */
class OpenCodeGoDefaultTest {
    @Test
    fun ag1_goListed_goModelIsDefault() {
        val listed = listOf("opencode/big-pickle", "opencode-go/glm-5.1", "opencode-go/kimi-k3", "openrouter/x")
        assertEquals("opencode-go/kimi-k3", OpenCodeGoDefault.pick(listed, freeOnly = false))
        // even when OpenCode's plan still reads "free models" (a Go key, no account)
        assertEquals("opencode-go/kimi-k3", OpenCodeGoDefault.pick(listed, freeOnly = true))
    }

    @Test
    fun ag1_preferredGoneFromList_firstGoModel() {
        assertEquals("opencode-go/glm-5.1", OpenCodeGoDefault.pick(listOf("opencode/big-pickle", "opencode-go/glm-5.1"), false))
    }

    @Test
    fun ag1_beforeGoSignIn_quickFreeModel() {
        assertEquals("opencode/big-pickle", OpenCodeGoDefault.pick(listOf("opencode/big-pickle", "opencode/x-free"), true))
        assertEquals("", OpenCodeGoDefault.pick(listOf("opencode/x-free"), true))
        // an account without Go: left to OpenCode's own default, as before
        assertEquals("", OpenCodeGoDefault.pick(listOf("opencode/big-pickle", "opencode/zen-x"), false))
    }

    @Test
    fun isGoModel() {
        assertTrue(OpenCodeGoDefault.isGoModel("opencode-go/kimi-k3"))
        assertFalse(OpenCodeGoDefault.isGoModel("opencode-go/"))
        assertFalse(OpenCodeGoDefault.isGoModel("opencode/kimi-k3"))
        assertFalse(OpenCodeGoDefault.isGoModel(null))
    }
}
