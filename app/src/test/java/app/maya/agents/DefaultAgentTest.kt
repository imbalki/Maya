package app.maya.agents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** AG-1, phone test 7: the bubble's new chat uses an installed agent, OpenCode by default. */
class DefaultAgentTest {
    private val order = listOf("claude", "codex", "opencode", "agy", "pi")

    @Test
    fun ag1_nothingInstalled_opencodeNotClaude() {
        assertEquals("opencode", DefaultAgent.choose(null, order, emptySet(), emptySet()))
        // an old saved "claude" that isn't installed doesn't win either
        assertEquals("opencode", DefaultAgent.choose("claude", order, emptySet(), emptySet()))
    }

    @Test
    fun ag1_chosenAndInstalled_wins() {
        assertEquals("codex", DefaultAgent.choose("codex", order, setOf("codex", "opencode"), setOf("opencode")))
    }

    @Test
    fun ag1_chosenMissing_readyAgentNext_opencodeFirst() {
        assertEquals("opencode", DefaultAgent.choose("claude", order, setOf("pi", "opencode"), setOf("pi", "opencode")))
        assertEquals("pi", DefaultAgent.choose("claude", order, setOf("pi", "opencode"), setOf("pi")))
        assertEquals("opencode", DefaultAgent.choose(null, order, setOf("pi", "opencode"), emptySet()))
        assertEquals("agy", DefaultAgent.choose(null, order, setOf("agy"), emptySet()))
    }

    @Test
    fun ag1_phoneModel_onlyWhenNothingElseIsConnected() {
        assertTrue(DefaultAgent.phoneModelFirst(localRunning = true, openCodeAccount = false, otherServices = false))
        assertFalse(DefaultAgent.phoneModelFirst(localRunning = false, openCodeAccount = false, otherServices = false))
        assertFalse(DefaultAgent.phoneModelFirst(localRunning = true, openCodeAccount = true, otherServices = false))
        assertFalse(DefaultAgent.phoneModelFirst(localRunning = true, openCodeAccount = false, otherServices = true))
    }

    @Test
    fun uxLabels_emptyChatOfAnAgentNotReady_followsNewChatsAgent() {
        // phone test 8: "New Claude Code chat" while new chats used OpenCode
        assertEquals("opencode", DefaultAgent.shownAgent("claude", true, "opencode", emptySet()))
        // the user's ready pick, or a chat with messages, keeps its agent
        assertEquals("claude", DefaultAgent.shownAgent("claude", true, "opencode", setOf("claude")))
        assertEquals("claude", DefaultAgent.shownAgent("claude", false, "opencode", emptySet()))
        assertEquals("opencode", DefaultAgent.shownAgent("opencode", true, "opencode", emptySet()))
    }
}
