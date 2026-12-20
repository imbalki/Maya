package app.maya.agents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AG-1, AG-2, AG-5: the agent catalogue. */
class AgentCatalogTest {
    @Test
    fun ag1_sixAgents_openCodeIsDefault() {
        assertEquals(listOf("opencode", "codex", "claude", "pi", "hermes", "agy"), AgentCatalog.ALL.map { it.id })
        assertEquals("opencode", AgentCatalog.default().id)
        assertEquals(listOf("opencode"), AgentCatalog.ALL.filter { it.isDefault }.map { it.id })
    }

    @Test
    fun ag1_deepseekShDropped_antigravityListed() {
        assertTrue(AgentCatalog.ALL.none { it.id.contains("deepseek") || it.cli.contains("dsh") })
        assertEquals("Antigravity", AgentCatalog.byId("agy")!!.name)
        assertEquals("Hermes Agent", AgentCatalog.byId("hermes")!!.name)
    }

    @Test
    fun ag1_openCodeSignsInToItsAccountWithADeviceCode() {
        val cmd = AgentCatalog.signInCommand("opencode")!!.toList()
        assertEquals(listOf("opencode", "auth", "login", "opencode", "--method", "device", "--standalone"), cmd)
        assertEquals(SignIn.DEVICE_CODE, AgentCatalog.byId("opencode")!!.signIn.first())
    }

    @Test
    fun ag5_everyAgentHasASignInWay_deviceCodeFirstWhereOffered() {
        for (a in AgentCatalog.ALL) assertTrue(a.id, a.signIn.isNotEmpty())
        for (id in listOf("opencode", "codex", "hermes")) {
            assertEquals(id, SignIn.DEVICE_CODE, AgentCatalog.byId(id)!!.signIn.first())
        }
        assertEquals(listOf("hermes", "auth", "add", "nous", "--type", "oauth", "--no-browser"),
            AgentCatalog.signInCommand("hermes")!!.toList())
        assertNull(AgentCatalog.signInCommand("pi")) // Pi's /login runs in Maya's terminal
    }

    @Test
    fun ag4_runtimes() {
        assertEquals(setOf(SharedRuntime.NODE), AgentCatalog.runtimesFor("opencode"))
        assertEquals(setOf(SharedRuntime.NODE), AgentCatalog.runtimesFor("pi"))
        assertEquals(setOf(SharedRuntime.NODE, SharedRuntime.PYTHON), AgentCatalog.runtimesFor("hermes"))
        assertEquals(emptySet<SharedRuntime>(), AgentCatalog.runtimesFor("claude"))
        assertEquals(emptySet<SharedRuntime>(), AgentCatalog.runtimesFor("agy"))
        // agents kept from before the six, and unknown ones
        assertEquals(setOf(SharedRuntime.NODE), AgentCatalog.runtimesFor("copilot"))
        assertEquals(emptySet<SharedRuntime>(), AgentCatalog.runtimesFor("vibe"))
        assertEquals(emptySet<SharedRuntime>(), AgentCatalog.runtimesFor("nope"))
        assertEquals(emptySet<SharedRuntime>(), AgentCatalog.runtimesFor(null))
    }

    @Test
    fun ag2_sizeTableFromResearch() {
        assertEquals(220, AgentCatalog.byId("opencode")!!.approxMb)
        assertEquals(430, AgentCatalog.byId("codex")!!.approxMb)
        assertEquals(230, AgentCatalog.byId("claude")!!.approxMb)
        assertEquals(25, AgentCatalog.byId("pi")!!.approxMb)
        assertNull(AgentCatalog.byId("hermes")!!.approxMb)
        assertNull(AgentCatalog.byId("agy")!!.approxMb)
        assertEquals(75, SharedRuntime.NODE.approxMb)
    }

    @Test
    fun hermesInstallsFromPyPiWithItsMcpClient() {
        val h = AgentCatalog.byId("hermes")!!
        assertEquals(InstallKind.PIP, h.install.kind)
        assertEquals("hermes-agent[mcp]", h.install.source)
        assertFalse(h.phoneTested)
        assertNotNull(AgentCatalog.byId("codex"))
    }
}
