package app.maya.approvals

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContactOnScreenTest {
    @Test
    fun ap6_readsWhatsAppConversationTitle() {
        val nodes = listOf(
            "com.whatsapp:id/toolbar" to null,
            "com.whatsapp:id/conversation_contact_name" to "Asha Kumar",
            "com.whatsapp:id/conversation_contact_status" to "online",
            "com.whatsapp:id/entry" to "hi",
        )
        assertEquals("Asha Kumar", ContactOnScreen.pick(nodes))
    }

    @Test
    fun ap6_skipsStatusLinesAndUnknownIds() {
        assertNull(ContactOnScreen.pick(listOf("x:id/conversation_title" to "typing…", "x:id/message_text" to "Asha")))
        assertNull(ContactOnScreen.pick(listOf(null to "Asha", "x:id/subtitle" to "Ravi")))
        assertNull(ContactOnScreen.pick(emptyList()))
    }

    @Test
    fun ap6_cleansCountsAndSpaces() {
        assertEquals("Family", ContactOnScreen.pick(listOf("app:id/chat_title" to "  Family   (3) ")))
        assertEquals("Ravi", ContactOnScreen.pick(listOf("top_app_bar_title" to "Ravi")))
    }

    @Test
    fun ap6_aListOfContactsIsNoContact() {
        // a forward or share picker shows many names: Maya can't tell which one a Send goes to
        val picker = listOf("com.whatsapp:id/contact_name" to "Asha", "com.whatsapp:id/contact_name" to "Ravi")
        assertNull(ContactOnScreen.pick(picker))
        // the same name twice (title and a header) is still one contact
        assertEquals("Asha", ContactOnScreen.pick(listOf("a:id/toolbar_title" to "Asha", "a:id/contact_name" to "asha")))
    }
}
