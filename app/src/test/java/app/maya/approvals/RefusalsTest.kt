package app.maya.approvals

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AP-1, AP-3 (phone test): a refused step isn't done by another route in the same task. */
class RefusalsTest {
    private val gm = "com.google.android.apps.messaging"

    @Test
    fun ap1_refusedOpenByNameRefusesThePackageAndLinks() {
        val r = Refusals()
        r.record("chat1", Refusals.appKeys(gm), "open Messages: BLOCKED")
        // the same app by its package name
        assertNotNull(r.refused("chat1", Refusals.appKeys(gm)))
        // an sms: link, WhatsApp (same group: another route to the same message)
        assertNotNull(r.refused("chat1", Refusals.urlKeys("sms:0000?body=hi")))
        assertNotNull(r.refused("chat1", Refusals.urlKeys("smsto:0000")))
        assertNotNull(r.refused("chat1", Refusals.appKeys("com.whatsapp")))
        assertNotNull(r.refused("chat1", Refusals.urlKeys("https://wa.me/919876543210?text=hi")))
        // other apps, plain web pages and other chats are not affected
        assertNull(r.refused("chat1", Refusals.appKeys("com.android.chrome")))
        assertNull(r.refused("chat1", Refusals.urlKeys("https://www.amazon.in/")))
        assertNull(r.refused("chat2", Refusals.appKeys(gm)))
    }

    @Test
    fun ap1_deniedSendRefusesTheSameRecipientElsewhere() {
        val r = Refusals()
        val c = Commit(CommitKind.SEND_TEXT, gm, "0000", "hi", "Send SMS")
        r.record("t", Refusals.commitKeys(c), "the user said no")
        assertNotNull(r.refused("t", Refusals.urlKeys("smsto:0000")))
        assertNotNull(r.refused("t", Refusals.commitKeys(Commit(CommitKind.SEND_TEXT, "org.telegram.messenger", "0000", "hi", "Send"))))
        assertTrue(Refusals.answer("the user said no").startsWith("BLOCKED"))
    }

    @Test
    fun ap1_newTaskClears() {
        val r = Refusals()
        r.record("t", listOf("group:calls"), "no")
        assertNotNull(r.refused("t", Refusals.urlKeys("tel:0000")))
        r.clear("t")
        assertNull(r.refused("t", Refusals.urlKeys("tel:0000")))
    }

    @Test
    fun ap1_whatCountsAsARefusal() {
        assertTrue(Refusals.isRefusal("BLOCKED by Maya's safety rule: the user did not approve"))
        assertTrue(Refusals.isRefusal("DENIED: no"))
        assertFalse(Refusals.isRefusal("No installed app matches 'x'."))
        assertFalse(Refusals.isRefusal("Opened Messages (com.google.android.apps.messaging)."))
    }

    @Test
    fun ap1_intentLinksNameTheirPackage() {
        val k = Refusals.urlKeys("intent://send#Intent;scheme=smsto;package=com.google.android.apps.messaging;end")
        assertTrue(k.toString(), k.contains("app:$gm"))
        assertEquals(listOf("group:email"), Refusals.urlKeys("mailto:a@b.c"))
    }
}
