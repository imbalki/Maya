package app.maya.agents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** AG-4: shared runtimes download once. */
class RuntimePlanTest {
    @Test
    fun ag4_installingPiThenHermes_reusesNode() {
        // nothing installed: Pi needs Node
        assertEquals(setOf(SharedRuntime.NODE), RuntimePlan.missing("pi", emptySet()))
        val afterPi = setOf(SharedRuntime.NODE)
        // then Hermes needs only Python; Node is reused
        assertEquals(setOf(SharedRuntime.PYTHON), RuntimePlan.missing("hermes", afterPi))
        assertEquals(setOf(SharedRuntime.NODE), RuntimePlan.reused("hermes", afterPi))
        // and a third Node agent downloads no runtime at all
        assertEquals(emptySet<SharedRuntime>(), RuntimePlan.missing("opencode", setOf(SharedRuntime.NODE, SharedRuntime.PYTHON)))
    }

    @Test
    fun ag4_apkPackagesForTheInstallLine() {
        assertEquals(" nodejs npm", RuntimePlan.apkPackages("opencode"))
        assertEquals(" nodejs npm", RuntimePlan.apkPackages("codex"))
        assertEquals(" nodejs npm", RuntimePlan.apkPackages("pi"))
        assertEquals(" nodejs npm", RuntimePlan.apkPackages("copilot"))
        assertEquals(" nodejs npm python3 py3-pip", RuntimePlan.apkPackages("hermes"))
        // the ones that brought no Node before still don't
        for (id in listOf("claude", "agy", "grok", "vibe", "muse")) assertEquals(id, "", RuntimePlan.apkPackages(id))
    }

    @Test
    fun ag4_presenceCheck() {
        assertEquals(setOf(SharedRuntime.NODE), RuntimePlan.parsePresent("RT_node\n"))
        assertEquals(setOf(SharedRuntime.NODE, SharedRuntime.PYTHON), RuntimePlan.parsePresent(" RT_python \nRT_node\nnoise"))
        assertEquals(emptySet<SharedRuntime>(), RuntimePlan.parsePresent("RT_nodejs\n"))
        assertEquals(emptySet<SharedRuntime>(), RuntimePlan.parsePresent(null))
        val script = RuntimePlan.presenceScript()
        org.junit.Assert.assertTrue(script.contains("echo RT_node") && script.contains("echo RT_python"))
    }

    @Test
    fun ag2_estimateCountsEachRuntimeOnce() {
        assertEquals(25 + 75, RuntimePlan.estimateMb("pi", emptySet()))
        assertEquals(25, RuntimePlan.estimateMb("pi", setOf(SharedRuntime.NODE)))
        assertEquals(230, RuntimePlan.estimateMb("claude", emptySet()))
        assertNull(RuntimePlan.estimateMb("hermes", emptySet())) // its own size is unknown
        assertNull(RuntimePlan.estimateMb("grok", emptySet())) // not in the store's catalogue
    }
}
