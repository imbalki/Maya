package app.maya.mcp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** PC-5, phone test 7: empty and keep-alive requests to /event are no "bad event". */
class EventBodyTest {
    @Test
    fun pc5_emptyBodies_areIgnored() {
        assertTrue(EventBody.empty(null))
        assertTrue(EventBody.empty(ByteArray(0)))
        assertTrue(EventBody.empty("\n".toByteArray()))
        assertTrue(EventBody.empty(" \r\n\t ".toByteArray()))
        assertTrue(EventBody.empty(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), '\n'.code.toByte())))
    }

    @Test
    fun pc5_realEvents_areRead() {
        assertFalse(EventBody.empty("{\"type\":\"maya_done\"}".toByteArray()))
        assertFalse(EventBody.empty("  x".toByteArray()))
    }
}
