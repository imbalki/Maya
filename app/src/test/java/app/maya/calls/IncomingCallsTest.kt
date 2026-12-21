package app.maya.calls

import app.maya.lite.Direct
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phone test 12 (user request): "Answer calls for me": a ringing call shows once, goes when answered or ended. */
class IncomingCallsTest {
    @Test
    fun calls_ringing_showsCaller_thenNumberArrives_thenGoes() {
        val c = IncomingCalls()
        assertEquals(IncomingCalls.Action.Show("Unknown number", null), c.onState(IncomingCalls.RINGING, "", null))
        assertEquals(IncomingCalls.Action.Show("big friend (+919876543210)", "+919876543210"),
            c.onState(IncomingCalls.RINGING, "+919876543210", "big friend"))
        assertEquals(IncomingCalls.Action.None, c.onState(IncomingCalls.RINGING, null, null)) // (the same call again)
        assertEquals(IncomingCalls.Action.Hide, c.onState(IncomingCalls.OFFHOOK, null, null))
        assertEquals(IncomingCalls.Action.None, c.onState(IncomingCalls.IDLE, null, null))
        assertFalse(c.ringing)
    }

    @Test
    fun calls_idleWithoutRinging_doesNothing() {
        assertEquals(IncomingCalls.Action.None, IncomingCalls().onState(IncomingCalls.IDLE, "123", null))
    }

    @Test
    fun calls_offByDefault_andNeedsPermissions() {
        assertFalse(IncomingCalls.canWatch(switchOn = false, phoneState = true))
        assertFalse(IncomingCalls.canWatch(switchOn = true, phoneState = false))
        assertTrue(IncomingCalls.canWatch(switchOn = true, phoneState = true))
        assertFalse(IncomingCalls.canReply(null, true))
        assertFalse(IncomingCalls.canReply("123", false))
        assertTrue(IncomingCalls.canReply("123", true))
    }

    @Test
    fun calls_labels() {
        assertEquals("Asha", IncomingCalls.label("Asha", null))
        assertEquals("+91 98765", IncomingCalls.label(" ", "+91 98765"))
        assertEquals("Unknown number", IncomingCalls.label(null, null))
    }

    @Test
    fun ap1_smsFailureWords() {
        assertEquals("there is no mobile signal", Direct.smsFailure(4))
        assertEquals("the mobile network is off (airplane mode?)", Direct.smsFailure(2))
        assertEquals("the phone reported error 99", Direct.smsFailure(99))
        assertEquals("Send an SMS to Asha (+91 98765):\n\u201chi\u201d", Direct.smsCard("Asha (+91 98765)", "hi"))
    }

    @Test
    fun pc6_talkingToCallers_gatedToAndroid13_andNotClaimedBeforeItIsBuilt() {
        assertFalse(IncomingCalls.canTalk(30, built = true)) // the Narzo 20: Android 11
        assertTrue(IncomingCalls.canTalk(33, built = true))
        assertFalse(IncomingCalls.canTalk(34)) // this build: not yet on any phone
        assertTrue(IncomingCalls.talkNote(30).contains("needs Android 13 or newer"))
        assertTrue(IncomingCalls.talkNote(34).contains("isn't ready yet"))
        assertTrue(IncomingCalls.talkNote(34, built = true).contains("Background mode"))
    }
}
