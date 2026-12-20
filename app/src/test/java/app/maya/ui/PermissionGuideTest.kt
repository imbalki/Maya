package app.maya.ui

import app.maya.ui.home.Suggestions
import app.maya.ui.permission.PermissionGuideLogic
import app.maya.ui.permission.PermissionGuideLogic.Action
import app.maya.ui.permission.PermissionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionGuideTest {
    @Test
    fun ux4_switchTurnedOnInSettings_resumesTaskOnReturn() {
        val g = PermissionGuideLogic()
        assertEquals(Action.NONE, g.onOpen(granted = false))
        g.onTakeMeThere()
        assertEquals(Action.RESUME, g.onResume(granted = true))
    }

    @Test
    fun ux4_backStillOff_saysSoAndOffersAgain() {
        val g = PermissionGuideLogic()
        g.onTakeMeThere()
        assertEquals(Action.STILL_OFF, g.onResume(granted = false))
    }

    @Test
    fun ux4_firstShow_isNotAnError() {
        assertEquals(Action.NONE, PermissionGuideLogic().onResume(granted = false))
    }

    @Test
    fun ux4_alreadyOn_goesOnAtOnce() {
        assertEquals(Action.RESUME, PermissionGuideLogic().onOpen(granted = true))
    }

    @Test
    fun ux4_cabTask_needsAccessibility_andTheGuideSaysWhy() {
        val cab = Suggestions.home.first { it.id == "cab" }
        val missing = PermissionKind.firstMissing(cab.needs) { false }
        assertEquals(PermissionKind.ACCESSIBILITY, missing)
        assertEquals("To book your cab, Maya needs to see and tap the screen.", missing!!.why(cab.purpose))
        assertEquals(3, missing.steps().size)
        assertEquals("Press back. Maya continues by itself", missing.steps().last())
    }

    @Test
    fun ux3_taskWhoseSwitchesAreOn_asksNothing() {
        val cab = Suggestions.home.first { it.id == "cab" }
        assertNull(PermissionKind.firstMissing(cab.needs) { true })
    }

    @Test
    fun ux3_buildTasks_needNoSwitch() {
        for (id in listOf("voice_notes", "water", "remind", "calendar")) {
            assertTrue(id, Suggestions.byId(id)!!.needs.isEmpty())
        }
    }

    @Test
    fun ux3_severalMissing_asksInOrderOneAtATime() {
        val needs = setOf(PermissionKind.NOTIFICATION_ACCESS, PermissionKind.ACCESSIBILITY)
        assertEquals(PermissionKind.ACCESSIBILITY, PermissionKind.firstMissing(needs) { false })
        assertEquals(PermissionKind.NOTIFICATION_ACCESS, PermissionKind.firstMissing(needs) { it == PermissionKind.ACCESSIBILITY })
    }

    @Test
    fun ux4_wirelessDebugging_hiddenDeveloperOptions_comeFirst() {
        assertEquals("Tap Build number 7 times", PermissionKind.WIRELESS_DEBUGGING.steps(developerOptionsShown = false)[1])
        assertEquals("Turn on Wireless debugging", PermissionKind.WIRELESS_DEBUGGING.steps(developerOptionsShown = true)[1])
    }
}
