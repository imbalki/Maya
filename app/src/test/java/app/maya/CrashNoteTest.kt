package app.maya

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phone test 19: Maya's own crash is named on the next start ("Maya hit an error and stopped this task") with a
 * short reason: the exception's class and Maya's first frame, never its message (which may hold personal data).
 */
class CrashNoteTest {
    private fun thrownHere(): Throwable = try {
        java.util.regex.Pattern.compile("(")
        error("compiled")
    } catch (e: java.util.regex.PatternSyntaxException) {
        e
    }

    @Test
    fun pt19_reason_namesClassAndFirstAppFrame() {
        val r = CrashNote.describe(thrownHere())
        assertTrue(r, r.startsWith("PatternSyntaxException in CrashNoteTest."))
    }

    @Test
    fun pt19_reason_usesTheDeepestCause() {
        val e = RuntimeException("wrapper", IllegalStateException("inner"))
        assertTrue(CrashNote.describe(e).startsWith("IllegalStateException"))
    }

    @Test
    fun pt19_reason_neverHoldsTheMessage() {
        val r = CrashNote.describe(RuntimeException("call +91 98765 43210 about the order"))
        assertFalse(r, r.contains("98765"))
        assertFalse(r, r.contains("order"))
    }

    @Test
    fun pt19_reason_withoutAppFrames_isTheClass() {
        val e = IllegalArgumentException()
        e.stackTrace = arrayOf(StackTraceElement("java.util.ArrayList", "get", "ArrayList.java", 1))
        assertEquals("IllegalArgumentException", CrashNote.describe(e))
    }

    @Test
    fun pt19_frameName_stripsLambdas() {
        assertEquals("Planner.parse",
            CrashNote.frameName(StackTraceElement("app.maya.lite.Planner\$parse\$1", "parse\$lambda\$0", "Planner.kt", 3)))
        val frames = arrayOf(
            StackTraceElement("java.lang.Thread", "run", "Thread.java", 1),
            StackTraceElement("app.maya.CrashNote", "describe", "CrashNote.kt", 2),
            StackTraceElement("app.maya.lite.LiteAgent", "step", "LiteAgent.kt", 3),
        )
        assertEquals("app.maya.lite.LiteAgent", CrashNote.appFrame(frames)!!.className)
    }
}
