package app.maya.lite

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** AG-1, phone test 12: a coding task for the agent with Linux tools off gets the card, not a run that fails. */
class LinuxAskTest {
    private val agent = QuickRoute.Helper.AGENT

    @Test
    fun ag1_pt12_codingTask_linuxOff_asksFirst() {
        assertTrue(LinuxAsk.needed(false, "write a hello.py that prints the date and run it", agent, false))
        assertTrue(LinuxAsk.needed(false, "Build me a small todo app", agent, false))
    }

    @Test
    fun ag1_pt12_noCard_whenLinuxIsOn_notCoding_quickHelper_orAMembersChat() {
        assertFalse(LinuxAsk.needed(true, "write a hello.py and run it", agent, false))
        assertFalse(LinuxAsk.needed(false, "Call big friend", agent, false))
        assertFalse(LinuxAsk.needed(false, "write a hello.py and run it", QuickRoute.Helper.QUICK, false))
        assertFalse(LinuxAsk.needed(false, "write a hello.py and run it", agent, true))
    }

    @Test
    fun ag1_pt12_theNoteIsKnown_andWordsArePlain() {
        assertTrue(LinuxAsk.isNote(LinuxAsk.NOTE))
        assertFalse(LinuxAsk.isNote("Linux tools are on in this chat."))
        for (w in listOf(LinuxAsk.QUESTION, LinuxAsk.WHY, LinuxAsk.NOTE, LinuxAsk.ON_NOTE, LinuxAsk.OFF_NOTE))
            assertFalse(w, Regex("(?i)proot|alpine|shell|mcp").containsMatchIn(w))
    }
}
