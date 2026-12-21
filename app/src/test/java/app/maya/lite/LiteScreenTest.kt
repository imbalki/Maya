package app.maya.lite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AG-1, phone test 9: read_screen's text as items; tap_text finds an item by its label. */
class LiteScreenTest {
    private val calc = """
Screen 720x1600 px

## App window [com.realme.calculator] "Calculator" (active)
[0] TextView "17" @360,300
[1] TextView "7" desc="seven" @90,900
  [2] Button "8" @270,900 {click}
[3] LinearLayout desc="7" @90,905 {click}
[4] ImageButton desc="Delete" @630,700 {click}
[5] Button "=" desc="Equals" @630,1300 {click}
[6] Button "÷" desc="Divide" @630,1100 {click disabled}
[7] Button "9" @450,900 {click} (covered by "a window of app.maya")

## System window [app.maya] (active)
[8] TextView "7" @700,100 {click}
""".trimIndent()

    @Test
    fun ag1_parse_itemsWindowsAndFlags() {
        val s = LiteScreen.parse(calc)
        assertEquals(9, s.items.size)
        assertEquals(2, s.windows.size)
        assertEquals("com.realme.calculator", s.front!!.pkg)
        val b = s.byId(2)!!
        assertEquals("8", b.text)
        assertEquals(270, b.x)
        assertEquals(900, b.y)
        assertTrue(b.clickable)
        assertTrue(s.byId(7)!!.covered)
        assertFalse(s.byId(6)!!.enabled)
    }

    @Test
    fun ag1_tapText_exactLabel_prefersClickable_neverMaya() {
        val s = LiteScreen.parse(calc)
        assertEquals(3, s.find("7")!!.id) // "7" text and "7" desc: the clickable one; not Maya's own [8], not "17"
        assertEquals(5, s.find("equals")!!.id) // by its description, any case
        assertEquals(5, s.find("=")!!.id)
        assertEquals(4, s.find("Delete.")!!.id)
        assertNull(s.find("9")) // covered by Maya's bubble
        assertNull(s.find("÷")) // disabled
        assertNull(s.find("1")) // short labels match whole words only ("17" isn't "1")
        assertNull(s.find("Multiply"))
    }

    @Test
    fun ag1_tapText_startsWithAndContains_forLongerLabels() {
        val s = LiteScreen.parse("""
## App window [com.android.settings] "Settings" (active)
[0] TextView "Bluetooth" @100,200
[1] LinearLayout desc="Wireless debugging, off" @300,800 {click}
[2] Switch "Use Bluetooth" @600,200 {click unchecked}
""".trimIndent())
        assertEquals(1, s.find("Wireless debugging")!!.id) // starts with
        assertEquals(2, s.find("use bluetooth")!!.id)
        assertEquals(0, s.find("Bluetooth")!!.id) // the same words win over a longer label
    }

    @Test
    fun ag1_compact_isShortAndNumbered() {
        val c = LiteScreen.parse(calc).compact()
        assertTrue(c.startsWith("App: Calculator"))
        assertTrue(c.contains("2: \"8\" button"))
        assertTrue(c.contains("4: \"Delete\" button"))
        assertTrue(LiteScreen.parse(calc).compact(60).contains("more below"))
    }

    @Test
    fun ag1_unreadableWindow_saysSo() {
        val s = LiteScreen.parse("""
## App window "Developer options" (active): Maya can't read this window (the app hides its screen, or it's still loading). Use screenshot to see it.
""".trimIndent())
        assertTrue(s.unreadable)
        assertTrue(s.compact().contains("can't read this screen"))
    }

    @Test
    fun ag1_sendAndCallButtons_textBox() {
        val s = LiteScreen.parse("""
## App window [com.google.android.apps.messaging] "Messages" (active)
[0] TextView "Asha" @200,100
[1] EditText "On my way" @300,1400 {click edit focused}
[2] ImageButton desc="Send SMS" @650,1400 {click}
""".trimIndent())
        assertEquals(2, s.sendButton()!!.id)
        assertEquals(1, s.textBox()!!.id)
        assertTrue(s.boxHolds("on my way"))
        assertNull(s.callButton())
        val after = LiteScreen.parse("""
## App window [com.google.android.apps.messaging] "Messages" (active)
[0] TextView "On my way" @300,1200
[1] EditText "Text message" (hint) @300,1400 {click edit}
""".trimIndent())
        assertFalse(after.boxHolds("On my way"))
        assertTrue(after.shows("On my way"))
        assertEquals("On my way", after.summary())
    }
}
