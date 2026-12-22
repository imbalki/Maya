package app.maya.lite

import app.maya.lite.QuickRoute.Helper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AG-1, UX-8: phone tasks go to Maya's quick helper, coding to the chat's agent, the user's pick wins. */
class QuickRouteTest {
    private fun route(text: String, pin: String = "", ready: Boolean = true) = QuickRoute.decide(text, pin, ready)

    @Test
    fun ag1_phoneTasks_goToQuickHelper() {
        for (t in listOf(
            "open YouTube", "Open YouTube", "call big friend", "Call big friend and hang up after a few rings",
            "compare RAM prices", "Compare 16 GB DDR4 laptop RAM prices on Amazon, Google and Flipkart",
            "Send an SMS to Asha saying I'm late", "send a WhatsApp to big friend: Test message from Maya, please ignore",
            "what's on my screen?", "search for cricket scores in Chrome", "set an alarm for 6 am", "open the GitHub app",
            "Work out 7 times 8 in the calculator", "turn on wifi",
        )) assertEquals(t, Helper.QUICK, route(t))
    }

    @Test
    fun ag1_codingTasks_goToOpenCode() {
        for (t in listOf(
            "make an app for my shop's bills", "build an android app for my shop", "make me an APK that tracks expenses",
            "write a python script to rename my photos", "create a website for Kool Maxx", "fix the bug in my kotlin code",
            "list the files in linux", "run git status in my repo", "debug this stack trace", "make a todo app",
        )) assertEquals(t, Helper.AGENT, route(t))
    }

    @Test
    fun ag1_phoneTest11_aNamedSourceFile_goesToOpenCode() {
        for (t in listOf(
            "write a hello.py that prints the date and run it", "Write hello.py that prints the date, then run it",
            "make index.html with a red title", "run test.sh", "edit main.kt",
        )) assertEquals(t, Helper.AGENT, route(t))
        // links and app names with a dot stay phone tasks
        for (t in listOf("open google.com", "open flipkart.com and search for RAM", "Take a screenshot and send it on WhatsApp to big friend")) {
            assertEquals(t, Helper.QUICK, route(t))
        }
    }

    @Test
    fun pr1_phoneTest11_openCodeRunsTheUsersOpenRouterModel() {
        assertEquals("@openrouter/deepseek/deepseek-v4.1-flash", OpenRouterPick.ref("openrouter", "deepseek/deepseek-v4.1-flash"))
        assertEquals("@openrouter/deepseek/deepseek-v4.1-flash", OpenRouterPick.ref("openrouter", "openrouter/deepseek/deepseek-v4.1-flash"))
        assertNull(OpenRouterPick.ref("openrouter", " "))
        // the pick itself: the Settings model on the OpenRouter service, never a model Maya chose
        val or = QuickService.Svc("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", true, false, emptyList(), "")
        val c = QuickService.pick("", "deepseek/deepseek-v4.1-flash", listOf(or))!!
        assertTrue(c.svc.openRouter)
        assertEquals("deepseek/deepseek-v4.1-flash", c.model)
        assertTrue(QuickService.pick("", "", listOf(or))!!.needsModel)
    }

    @Test
    fun ma5_widgetsAndMiniApps_goToQuickHelper_whichHasTheUsersModelWriteThem() {
        for (t in listOf(
            "build a widget app", "Build me a widget that shows the weather",
            "Build me a home-screen widget to track expenses: when I share a payment screenshot, read it and add a row " +
                "with date, time, amount, to whom and remarks, and let me add comments.",
            "make a mini app to log my petrol", "create an expense tracker",
        )) assertEquals(t, Helper.QUICK, route(t))
        // the chat pinned to its agent: OpenCode writes it (with Maya's mini-app skill)
        assertEquals(Helper.AGENT, route("Build me a widget that shows the weather", pin = QuickRoute.PIN_AGENT))
        // no online model for the quick helper: the agent, as before
        assertEquals(Helper.AGENT, route("Build me a widget that shows the weather", ready = false))
    }

    @Test
    fun ag1_pinAndReadiness() {
        assertEquals(Helper.AGENT, route("open YouTube", pin = QuickRoute.PIN_AGENT))
        assertEquals(Helper.QUICK, route("build a widget app", pin = QuickRoute.PIN_QUICK))
        assertEquals(Helper.AGENT, route("open YouTube", ready = false)) // no online service: as before
        assertEquals(Helper.AGENT, route("open YouTube", pin = QuickRoute.PIN_QUICK, ready = false))
    }

    @Test
    fun ux8_switchNote_tapTargets() {
        val q = QuickRoute.quickNote("OpenCode")
        assertEquals("Maya's quick helper is doing this. Tap to use OpenCode instead.", q)
        assertTrue(QuickRoute.isSwitchNote(q))
        assertEquals(QuickRoute.PIN_AGENT, QuickRoute.switchTarget(q))
        val a = QuickRoute.agentNote("OpenCode")
        assertTrue(QuickRoute.isSwitchNote(a))
        assertEquals(QuickRoute.PIN_QUICK, QuickRoute.switchTarget(a))
        assertFalse(QuickRoute.isSwitchNote("Switched to OpenCode."))
        assertFalse(QuickRoute.isSwitchNote(null))
        assertFalse(QuickRoute.isSwitchNote(QuickRoute.switchedNote(QuickRoute.PIN_AGENT, "OpenCode")))
    }

    private val or = QuickService.Svc("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", true, false,
        listOf("openai/gpt-4.1-mini", "anthropic/claude-x"))
    private val ds = QuickService.Svc("deepseek", "DeepSeek", "https://api.deepseek.com", true, false, listOf("deepseek-chat"), "deepseek-chat")

    @Test
    fun pr1_service_chatModelFirst_thenSetting_thenTheUsersOwnPick() {
        // the chat's own online model
        assertEquals("deepseek-chat", QuickService.pick("@deepseek/deepseek-chat", "", listOf(or, ds))!!.model)
        // the chat's agent runs an OpenRouter model (OpenCode's "openrouter/…"): the same model, never another
        val oc = QuickService.pick("openrouter/deepseek/deepseek-v4.1-flash", "", listOf(or, ds))!!
        assertEquals("openrouter", oc.svc.id)
        assertEquals("deepseek/deepseek-v4.1-flash", oc.model)
        // the setting: a bare OpenRouter id, or a service's model
        assertEquals("x-ai/grok-fast", QuickService.pick("", "x-ai/grok-fast", listOf(or, ds))!!.model)
        assertEquals("deepseek", QuickService.pick("", "@deepseek/deepseek-chat", listOf(or, ds))!!.svc.id)
        // the model the user picked for OpenRouter
        assertEquals("qwen/qwen3-max", QuickService.pick("", "", listOf(or.copy(defaultModel = "qwen/qwen3-max")))!!.model)
        // no key, switched off, or nothing at all: none
        assertNull(QuickService.pick("", "", listOf(or.copy(hasKey = false))))
        assertNull(QuickService.pick("", "", listOf(or.copy(off = true))))
        assertNull(QuickService.pick("", "", emptyList()))
        // another service alone, with the user's pick for it
        assertEquals("deepseek-chat", QuickService.pick("", "", listOf(ds))!!.model)
    }

    @Test
    fun pr1_noModelPicked_asksInsteadOfPicking() {
        // a plan model (OpenCode Go: Maya holds no key) and nothing picked for OpenRouter: no silent default
        val go = QuickService.pick("opencode-go/kimi-k2", "", listOf(or))!!
        assertTrue(go.needsModel)
        assertEquals("", go.model)
        assertTrue(QuickService.pick("", "", listOf(ds.copy(defaultModel = "")))!!.needsModel)
        assertTrue(QuickRoute.isModelAsk(QuickRoute.modelAskNote("OpenCode")))
        assertFalse(QuickRoute.isSwitchNote(QuickRoute.modelAskNote("OpenCode")))
        assertFalse(QuickRoute.isModelAsk(QuickRoute.quickNote("OpenCode")))
    }

    @Test
    fun pr1_shortList_chatModelFirst_thenFastOnesStillListed() {
        assertEquals(listOf("openai/gpt-4o-mini"), QuickModels.suggestions(listOf("x/y", "openai/gpt-4o-mini")))
        assertEquals(listOf("deepseek/v4", "openai/gpt-4o-mini"), QuickModels.suggestions(listOf("openai/gpt-4o-mini"), listOf("deepseek/v4")))
        assertEquals(5, QuickModels.suggestions(emptyList()).size)
    }
}
