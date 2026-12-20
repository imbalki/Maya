package app.maya.ui

import app.maya.ui.firstrun.BrainChoice
import app.maya.ui.firstrun.FirstRunPrefs
import app.maya.ui.firstrun.FirstRunState
import app.maya.ui.firstrun.FirstRunStep
import app.maya.ui.settings.FlagStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapFlagStore : FlagStore {
    val map = mutableMapOf<String, Boolean>()
    override fun get(key: String, default: Boolean) = map[key] ?: default
    override fun put(key: String, value: Boolean) {
        map[key] = value
    }
}

class FirstRunStateTest {
    @Test
    fun ux1_fourScreens_inOrder() {
        var s = FirstRunState()
        val seen = mutableListOf(s.step)
        repeat(5) {
            s = s.next()
            seen += s.step
        }
        assertEquals(
            listOf(FirstRunStep.WELCOME, FirstRunStep.HOW_IT_WORKS, FirstRunStep.CONNECT_BRAIN, FirstRunStep.FIRST_TASK),
            seen.distinct(),
        )
        assertEquals(4, s.count)
        assertEquals(3, s.index)
    }

    @Test
    fun ux1_backFromWelcome_leavesTheTour() {
        assertNull(FirstRunState().back())
        assertEquals(FirstRunStep.HOW_IT_WORKS, FirstRunState(step = FirstRunStep.CONNECT_BRAIN).back()!!.step)
    }

    @Test
    fun ux2_openRouterIsPickedFirst_andEachChoiceHasOneSignIn() {
        assertEquals(BrainChoice.OPENROUTER, FirstRunState().choice)
        assertEquals("Sign in with OpenRouter", BrainChoice.OPENROUTER.signInLabel)
        assertEquals("Sign in with OpenCode Go", BrainChoice.OPENCODE_GO.signInLabel)
        assertEquals(BrainChoice.OPENCODE_GO, FirstRunState().pick(BrainChoice.OPENCODE_GO).choice)
    }

    @Test
    fun ux2_backConnectedAfterSignIn_movesOnByItself() {
        val s = FirstRunState(step = FirstRunStep.CONNECT_BRAIN).signInStarted()
        assertEquals(FirstRunStep.FIRST_TASK, s.onReturn(connected = true).step)
    }

    @Test
    fun ux2_backNotConnected_staysToTryAgain() {
        val s = FirstRunState(step = FirstRunStep.CONNECT_BRAIN).signInStarted()
        assertEquals(FirstRunStep.CONNECT_BRAIN, s.onReturn(connected = false).step)
    }

    @Test
    fun ux7_replayAlreadyConnected_waitsForContinue() {
        val s = FirstRunState(step = FirstRunStep.CONNECT_BRAIN)
        assertEquals(FirstRunStep.CONNECT_BRAIN, s.onReturn(connected = true).step)
    }

    @Test
    fun ux1_shownOnce_thenDone() {
        val store = MapFlagStore()
        assertFalse(FirstRunPrefs.isDone(store, setUpBefore = false))
        store.put(FirstRunPrefs.KEY_DONE, true)
        assertTrue(FirstRunPrefs.isDone(store, setUpBefore = false))
    }

    @Test
    fun ux1_setUpBeforeTheTourExisted_notShown() {
        assertTrue(FirstRunPrefs.isDone(MapFlagStore(), setUpBefore = true))
    }
}
