package app.maya.ui

import app.maya.ui.home.MainTab
import app.maya.ui.home.Suggestions
import app.maya.ui.settings.ExtraFeature
import app.maya.ui.settings.Features
import app.maya.ui.settings.SettingsRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAndSettingsTest {
    @Test
    fun ux5_home_hasTheMockupSuggestions() {
        assertEquals(
            listOf(
                "Book a cab",
                "Reply to my messages",
                "Tell someone I'm late",
                "Build a voice note-taking app",
                "Build a widget to remind me to drink water",
            ),
            Suggestions.home.map { it.text },
        )
    }

    @Test
    fun ux5_threeTabsOnly() {
        assertEquals(listOf("Home", "Tasks", "Settings"), MainTab.entries.map { it.label })
    }

    @Test
    fun ux6_freshInstall_everyExtraFeatureIsOff() {
        val f = Features(MapFlagStore())
        for (x in ExtraFeature.entries) {
            assertFalse(x.name, f.isOn(x))
            assertTrue(x.name, f.shouldOffer(x))
        }
        assertEquals(6, ExtraFeature.entries.size)
    }

    @Test
    fun ux6_switchedOn_staysOn() {
        val store = MapFlagStore()
        Features(store).set(ExtraFeature.MEMORY, true)
        assertTrue(Features(store).isOn(ExtraFeature.MEMORY))
        assertFalse(Features(store).shouldOffer(ExtraFeature.MEMORY))
        assertFalse(Features(store).isOn(ExtraFeature.BACKGROUND))
    }

    @Test
    fun ux6_settingsWordsMatchMockup() {
        assertEquals(
            listOf("Work in the background", "Memory", "Mini apps and widgets", "Models on this phone", "More AI agents",
                "Answer calls for me"),
            ExtraFeature.entries.map { it.title },
        )
    }

    @Test
    fun ux6_brainStatus() {
        assertEquals("Not connected yet", SettingsRules.brainStatus(openRouter = false, openCodeGo = false))
        assertEquals("OpenRouter · connected", SettingsRules.brainStatus(openRouter = true, openCodeGo = false))
        assertEquals("OpenCode Go · connected", SettingsRules.brainStatus(openRouter = false, openCodeGo = true))
    }
}
