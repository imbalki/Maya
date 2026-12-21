package app.maya.lite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AG-9: Maya finds any installed app the task names: label, short names, package, near spellings. */
class AppFinderTest {
    private val phone = listOf(
        AppFinder.App("com.instagram.android", "Instagram"),
        AppFinder.App("com.google.android.youtube", "YouTube"),
        AppFinder.App("com.whatsapp", "WhatsApp"),
        AppFinder.App("com.flipkart.android", "Flipkart"),
        AppFinder.App("com.amazon.mp3", "Amazon Music"),
        AppFinder.App("com.amazon.dee.app", "Amazon Alexa"),
        AppFinder.App("com.coloros.calculator", "Calculator"),
        AppFinder.App("com.google.android.apps.nbu.paisa.user", "GPay"),
        AppFinder.App("com.spotify.music", "Spotify"),
        AppFinder.App("com.oplus.camera", "Camera"),
        AppFinder.App("com.android.vending", "Play Store"),
        AppFinder.App("com.android.settings", "Settings"),
        AppFinder.App("com.google.android.apps.maps", "Maps"),
        AppFinder.App("com.example.notes", "Notes"),
        AppFinder.App("org.other.notes", "Notes"),
    )

    private fun one(q: String): String? = (AppFinder.resolve(q, phone) as? AppFinder.Match.One)?.app?.pkg

    @Test
    fun ag9_byLabel_package_andFillerWords() {
        assertEquals("com.flipkart.android", one("Flipkart"))
        assertEquals("com.flipkart.android", one("open the flipkart app"))
        assertEquals("com.spotify.music", one("com.spotify.music"))
        assertEquals("com.coloros.calculator", one("calculator"))
        assertEquals("com.android.settings", one("Settings"))
        assertEquals("com.google.android.apps.maps", one("Google Maps"))
    }

    @Test
    fun ag9_aliases_andFuzzy() {
        assertEquals("com.instagram.android", one("insta"))
        assertEquals("com.instagram.android", one("IG"))
        assertEquals("com.google.android.youtube", one("yt"))
        assertEquals("com.whatsapp", one("wa"))
        assertEquals("com.whatsapp", one("whatsap"))
        assertEquals("com.flipkart.android", one("flipcart"))
        assertEquals("com.instagram.android", one("instagarm"))
        assertEquals("com.coloros.calculator", one("calc"))
        assertEquals("com.google.android.apps.nbu.paisa.user", one("Google Pay")) // (labelled GPay: its package)
        assertEquals("com.android.vending", one("playstore"))
    }

    @Test
    fun ag9_knownAppNotInstalled_neverOpensACousin() {
        // "Amazon" is Amazon Shopping: Amazon Music or Alexa is never opened for it
        assertTrue(AppFinder.resolve("Amazon", phone) is AppFinder.Match.None)
        assertEquals("com.amazon.mp3", one("Amazon Music"))
        assertTrue(AppFinder.resolve("Myntra", phone) is AppFinder.Match.None)
        assertTrue(AppFinder.resolve("Zomato", phone) is AppFinder.Match.None)
        assertTrue(AppFinder.resolve("", phone) is AppFinder.Match.None)
    }

    @Test
    fun ag9_twoEqualMatches_areAskedAbout() {
        val m = AppFinder.resolve("Notes", phone)
        assertTrue(m is AppFinder.Match.Many)
        assertEquals(2, (m as AppFinder.Match.Many).apps.size)
    }

    @Test
    fun ag9_shortWords_dontMatchByAccident() {
        assertTrue(AppFinder.resolve("ma", phone) is AppFinder.Match.None)
        assertTrue(AppFinder.resolve("xyzzy app", phone) is AppFinder.Match.None)
        assertFalse(AppFinder.close("phone", "phonepe"))
        assertTrue(AppFinder.close("flipcart", "flipkart"))
    }

    @Test
    fun ag9_knownApps_names_store_andWeb() {
        assertEquals("Instagram", AppFinder.displayName("insta"))
        assertEquals("Zepto", AppFinder.displayName("zepto"))
        assertEquals("Pocket FM", AppFinder.displayName("Pocket FM"))
        assertEquals("market://details?id=com.instagram.android", AppFinder.playStoreUrl("insta"))
        assertEquals("market://details?id=in.amazon.mShop.android.shopping", AppFinder.playStoreUrl("Amazon"))
        assertTrue(AppFinder.playStoreUrl("Pocket FM").startsWith("market://search?q=Pocket+FM"))
        assertEquals("https://www.amazon.in", AppFinder.webUrl("Amazon"))
        assertEquals("https://www.flipkart.com", AppFinder.webUrl("flipkart"))
        assertEquals("https://m.youtube.com", AppFinder.webUrl("YouTube"))
        assertEquals("https://www.instagram.com", AppFinder.webUrl("insta"))
        assertEquals("https://web.whatsapp.com", AppFinder.webUrl("WhatsApp"))
        assertTrue(AppFinder.known("WhatsApp")!!.webNote!!.contains("pair"))
        assertEquals("https://mail.google.com", AppFinder.webUrl("Gmail"))
        assertEquals("https://maps.google.com", AppFinder.webUrl("Google Maps"))
        assertEquals("https://www.zomato.com", AppFinder.webUrl("Zomato"))
        assertEquals("https://www.swiggy.com", AppFinder.webUrl("swiggy"))
        assertEquals("https://www.myntra.com", AppFinder.webUrl("Myntra"))
        assertEquals("https://x.com", AppFinder.webUrl("Twitter"))
        assertEquals("https://www.google.com/search?q=Pocket+FM+official+site", AppFinder.webUrl("Pocket FM"))
        assertNull(AppFinder.known("Pocket FM"))
    }
}
