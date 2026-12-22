package app.maya.ui

import app.maya.ui.settings.ExtraFeature
import app.maya.ui.settings.FeatureRowTaps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** UX-6 phone-test fix: a row's name opens its page; only the switch turns the feature on or off. */
class SettingsRowTapsTest {
    private val toggled = ArrayList<Pair<ExtraFeature, Boolean>>()
    private val opened = ArrayList<ExtraFeature>()
    private val taps = FeatureRowTaps({ f, on -> toggled.add(f to on) }, { opened.add(it) })

    @Test
    fun ux6_tapOnModelsRow_opensPage_doesNotToggle() {
        taps.rowAction(ExtraFeature.LOCAL_MODELS)!!.invoke()
        assertEquals(listOf(ExtraFeature.LOCAL_MODELS), opened)
        assertTrue(toggled.isEmpty())
    }

    @Test
    fun ux6_everyRowTap_neverToggles() {
        for (f in ExtraFeature.entries) taps.rowAction(f)?.invoke()
        assertTrue(toggled.isEmpty())
        // (MA-1: Mini apps and widgets opens My mini apps)
        assertEquals(listOf(ExtraFeature.BACKGROUND, ExtraFeature.MINI_APPS, ExtraFeature.LOCAL_MODELS, ExtraFeature.MORE_AGENTS,
            ExtraFeature.ANSWER_CALLS), opened)
    }

    @Test
    fun ux6_rowWithoutPage_isNotTappable() {
        assertNull(taps.rowAction(ExtraFeature.MEMORY))
    }

    @Test
    fun ux6_switch_togglesOnly() {
        taps.onSwitch(ExtraFeature.LOCAL_MODELS, true)
        assertEquals(listOf(ExtraFeature.LOCAL_MODELS to true), toggled)
        assertTrue(opened.isEmpty())
    }
}
