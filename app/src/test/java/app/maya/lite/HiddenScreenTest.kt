package app.maya.lite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PC-2, PC-4, AG-1, phone test 12: an app that reads blank on the hidden screen; App Lock; answers without the app. */
class HiddenScreenTest {
    private val header = "Screen 720x1600 px\nThis is the chat's background screen: the user doesn't see it and keeps using their phone meanwhile.\n"

    @Test
    fun pc2_emptyRead_isBlank() {
        assertTrue(HiddenScreen.blank(header, LiteScreen.parse(header)))
    }

    @Test
    fun pc2_onlyABareRoot_isBlank() {
        val raw = header + "\n## App window [com.coloros.calculator] \"Calculator\" (active)\n[0] FrameLayout @360,800 {click}\n"
        assertTrue(HiddenScreen.blank(raw, LiteScreen.parse(raw)))
    }

    @Test
    fun pc2_readOfTheUsersScreenInstead_isBlank() {
        val raw = "Screen 720x1600 px\nThis is the user's real screen, read only: your taps and typing go to your own background screen.\n" +
            "\n## App window [com.android.launcher] (active)\n[0] TextView \"Phone\" @100,100 {click}\n"
        assertTrue(HiddenScreen.blank(raw, LiteScreen.parse(raw)))
    }

    @Test
    fun pc2_realAppScreen_isNotBlank() {
        val raw = header + "\n## App window [com.coloros.calculator] \"Calculator\" (active)\n[0] TextView \"0\" @360,300\n[1] Button \"7\" @90,900 {click}\n"
        assertFalse(HiddenScreen.blank(raw, LiteScreen.parse(raw)))
    }

    @Test
    fun pc2_mayasOwnWindowsDontCount() {
        val raw = header + "\n## Accessibility window [app.maya] (active)\n[0] Button \"Stop\" @100,100 {click}\n"
        assertTrue(HiddenScreen.blank(raw, LiteScreen.parse(raw)))
    }

    @Test
    fun pc2_openAnswer_hiddenAndPackage() {
        val r = "Opened Calculator (com.coloros.calculator) on this chat's background screen. Call read_screen to see it."
        assertTrue(HiddenScreen.onHidden(r))
        assertEquals("com.coloros.calculator", HiddenScreen.packageOf(r))
        assertFalse(HiddenScreen.onHidden("Opened Calculator (com.coloros.calculator). Call read_screen to see it."))
        assertNull(HiddenScreen.packageOf("No installed app matches 'calc'."))
    }

    @Test
    fun ag1_tasksThatSayUseAnApp() {
        assertTrue(HiddenScreen.wantsApp("Use the calculator to work out 17 times 23"))
        assertTrue(HiddenScreen.wantsApp("using calculator, what is 17 x 23"))
        assertTrue(HiddenScreen.wantsApp("Search 16 GB DDR4 RAM in the Amazon app"))
        assertTrue(HiddenScreen.wantsApp("open youtube and play lofi"))
        assertFalse(HiddenScreen.wantsApp("Work out 7 times 8"))
        assertFalse(HiddenScreen.wantsApp("Call Asha"))
        assertFalse(HiddenScreen.wantsApp("What is the capital of France?"))
    }
}
