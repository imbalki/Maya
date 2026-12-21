package app.maya.lite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AG-1, AP-1, phone test 12: realme's App Lock is recognised; Maya asks Unlock done / Skip and never types there. */
class AppLockTest {
    @Test
    fun ap1_realmeSafecenter_isAppLock() {
        val s = LiteScreen.parse("""
## App window [com.coloros.safecenter] (active)
[0] TextView "Enter privacy password" @360,400
[1] EditText @360,600 {click edit focused password}
""".trimIndent())
        assertTrue(AppLock.locked(s))
    }

    @Test
    fun ap1_privacyPasswordWords_inAnyPackage() {
        val s = LiteScreen.parse("""
## App window [com.google.android.youtube] (active)
[0] TextView "Privacy password" @360,400
""".trimIndent())
        assertTrue(AppLock.locked(s))
    }

    @Test
    fun ap1_ordinaryScreens_areNotLocked() {
        val yt = LiteScreen.parse("""
## App window [com.google.android.youtube] "YouTube" (active)
[0] TextView "Home" @100,1500 {click}
[1] EditText hint="Search YouTube" @360,100 {click edit}
""".trimIndent())
        assertFalse(AppLock.locked(yt))
        val wifi = LiteScreen.parse("""
## App window [com.android.settings] "Wi-Fi" (active)
[0] EditText hint="Password" @360,600 {click edit password}
""".trimIndent())
        assertFalse(AppLock.locked(wifi))
    }

    @Test
    fun ap1_questionAndAnswers() {
        assertEquals("YouTube is locked with your App Lock. Unlock it on the screen, use the web version, or skip?", AppLock.question("YouTube"))
        assertEquals(listOf("Unlock done", "Use the web version", "Skip"), AppLock.options())
        assertEquals(AppLock.USE_WEB, AppLock.answer("ANSWER: \u201cUse the browser\u201d"))
        assertEquals(AppLock.UNLOCKED, AppLock.answer("ANSWER: \u201cUnlock done\u201d"))
        assertEquals(AppLock.UNLOCKED, AppLock.answer("ANSWER (typed by the user): \u201cdone, unlocked\u201d"))
        assertEquals(AppLock.SKIP, AppLock.answer("ANSWER: \u201cSkip\u201d"))
        assertNull(AppLock.answer("NO ANSWER: the question was taken down before the user answered."))
    }
}
