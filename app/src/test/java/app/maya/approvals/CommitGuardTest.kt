package app.maya.approvals

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AP-1, AP-3 (phone test: "Texting with 0000" reached with no card): sample screens of Messages, WhatsApp, a dialer, a checkout. */
class CommitGuardTest {
    private val gm = "com.google.android.apps.messaging"

    /** Google Messages' conversation with a number, as the Narzo 20 showed it. */
    private val messages0000 = listOf(
        UiNode(id = "$gm:id/conversation_title", text = "0000", top = 80),
        UiNode(id = "$gm:id/back", desc = "Navigate up", clickable = true, top = 80),
        UiNode(id = "$gm:id/compose_message_text", text = "Hello from Maya", hint = "Texting with 0000 (SMS/MMS)",
            editable = true, focused = true, top = 1900),
        UiNode(id = "$gm:id/send_message_button_icon", desc = "Send SMS", clickable = true, top = 1900),
    )

    @Test
    fun ap1_messagesSendButtonAsksWithRecipientAndText() {
        val btn = listOf(messages0000.last())
        val c = CommitGuard.classify(gm, btn, messages0000)
        assertNotNull(c)
        assertEquals(CommitKind.SEND_TEXT, c!!.kind)
        assertEquals("0000", c.recipient)
        assertEquals("Hello from Maya", c.text)
        val card = c.summary("Messages")
        assertTrue(card, card.contains("Messages") && card.contains("0000") && card.contains("Hello from Maya"))
    }

    @Test
    fun ap1_messagesRecipientFromTheBoxHintWhenNoTitle() {
        val screen = listOf(
            UiNode(id = "$gm:id/compose_message_text", text = "Texting with 0000 (SMS/MMS)", editable = true, showingHint = true),
            UiNode(desc = "Send SMS", clickable = true),
        )
        val c = CommitGuard.classify(gm, listOf(screen.last()), screen)!!
        assertEquals("0000", c.recipient)
        assertNull(c.text) // nothing typed: the hint isn't a message
    }

    @Test
    fun ap1_iconOnlySendByIdInWhatsApp() {
        val screen = listOf(
            UiNode(id = "com.whatsapp:id/conversation_contact_name", text = "Big Friend"),
            UiNode(id = "com.whatsapp:id/conversation_contact_status", text = "online"),
            UiNode(id = "com.whatsapp:id/entry", text = "Test message from Maya, please ignore", editable = true, focused = true),
            UiNode(id = "com.whatsapp:id/send", clickable = true),
        )
        val c = CommitGuard.classify("com.whatsapp", listOf(screen.last()), screen)!!
        assertEquals(CommitKind.SEND_TEXT, c.kind)
        assertEquals("Big Friend", c.recipient)
        assertEquals("Big Friend", c.contact) // AP-6: Always / Never offered for this contact
        assertEquals("Test message from Maya, please ignore", c.text)
    }

    @Test
    fun ap1_whatsAppVoiceAndVideoCallButtonsAreCalls() {
        val screen = listOf(UiNode(id = "com.whatsapp:id/conversation_contact_name", text = "Big Friend"))
        for (d in listOf("Voice call", "Video call")) {
            val c = CommitGuard.classify("com.whatsapp", listOf(UiNode(desc = d, clickable = true)), screen)!!
            assertEquals(d, CommitKind.CALL, c.kind)
            assertEquals("Big Friend", c.recipient)
        }
    }

    @Test
    fun ap1_dialerCallButtonNamesTheNumber() {
        val d = "com.google.android.dialer"
        val screen = listOf(
            UiNode(id = "$d:id/digits", text = "098765 43210", editable = true),
            UiNode(id = "$d:id/dialpad_floating_action_button", desc = "dial", clickable = true),
        )
        val c = CommitGuard.classify(d, listOf(screen.last()), screen)!!
        assertEquals(CommitKind.CALL, c.kind)
        assertEquals("098765 43210", c.recipient)
        assertTrue(c.summary("Phone").startsWith("Call 098765 43210 from Phone"))
        assertNull(c.contact) // calls never get Always
    }

    @Test
    fun ap1_contactsCallRowWithNameAndNumber() {
        val c = CommitGuard.classify("com.android.contacts", listOf(UiNode(desc = "Call Mobile 98765 43210", clickable = true)), emptyList())
        assertEquals(CommitKind.CALL, c!!.kind)
    }

    @Test
    fun ap1_checkoutPlaceOrderIsAPayment() {
        val screen = listOf(
            UiNode(text = "Review your order"),
            UiNode(text = "Order Total:"),
            UiNode(text = "₹2,349.00"),
            UiNode(text = "Place your order", clickable = true),
        )
        val c = CommitGuard.classify("in.amazon.mShop.android.shopping", listOf(screen.last()), screen)!!
        assertEquals(CommitKind.PAY, c.kind)
        assertEquals("Order Total: ₹2,349.00", c.text)
        assertTrue(c.summary("Amazon").contains("Amazon"))
    }

    @Test
    fun ap1_buyNowAndCheckoutByIdAndContinueOnAReviewPage() {
        assertEquals(CommitKind.PAY, CommitGuard.classify("com.flipkart.android", listOf(UiNode(text = "Buy Now", clickable = true)), emptyList())!!.kind)
        assertEquals(CommitKind.PAY, CommitGuard.classify("x", listOf(UiNode(id = "x:id/checkout_button", clickable = true)), emptyList())!!.kind)
        val review = listOf(UiNode(text = "Order Summary"), UiNode(text = "Payment method"), UiNode(text = "Continue", clickable = true))
        assertEquals(CommitKind.PAY, CommitGuard.classify("x", listOf(review.last()), review)!!.kind)
    }

    @Test
    fun ap1_sendInAMoneyAppPays() {
        val c = CommitGuard.classify("net.one97.paytm", listOf(UiNode(text = "Send", clickable = true)), emptyList(), moneyApp = true)
        assertEquals(CommitKind.PAY, c!!.kind)
    }

    @Test
    fun ap1_gmailSendIsAnEmailToTheChips() {
        val g = "com.google.android.gm"
        val screen = listOf(
            UiNode(id = "$g:id/to", text = "asha@example.com"),
            UiNode(id = "$g:id/subject", text = "Hi", editable = true),
            UiNode(id = "$g:id/send", desc = "Send", clickable = true),
        )
        val c = CommitGuard.classify(g, listOf(screen.last()), screen)!!
        assertEquals(CommitKind.EMAIL, c.kind)
        assertEquals("asha@example.com", c.recipient)
    }

    @Test
    fun ap1_postInASocialApp() {
        val c = CommitGuard.classify("com.twitter.android", listOf(UiNode(text = "Post", clickable = true)),
            listOf(UiNode(text = "hello world", editable = true)))
        assertEquals(CommitKind.POST, c!!.kind)
    }

    @Test
    fun ap1_harmlessTapsAreNotCommits() {
        // a chat list row whose preview starts with a send or call word, a Calls tab, Share, Add to cart, a search
        val list = listOf(UiNode(text = "Send me the doc please", clickable = true), UiNode(text = "Calls", clickable = true),
            UiNode(text = "Call log", clickable = true), UiNode(text = "Share", clickable = true),
            UiNode(text = "Add to Cart", clickable = true), UiNode(desc = "Search", clickable = true),
            UiNode(text = "Call me later", clickable = true), UiNode(desc = "Navigate up", clickable = true))
        for (n in list) assertNull(n.toString(), CommitGuard.classify(gm, listOf(n), list))
        // "Reply" opens a box when nothing is typed; with words in the box it sends
        assertNull(CommitGuard.classify("com.google.android.gm", listOf(UiNode(desc = "Reply", clickable = true)), emptyList()))
        val typed = listOf(UiNode(text = "Thanks!", editable = true, focused = true))
        assertEquals(CommitKind.EMAIL, CommitGuard.classify("com.google.android.gm", listOf(UiNode(desc = "Reply", clickable = true)), typed)!!.kind)
    }

    @Test
    fun ap1_chatAboutMoneyIsNotAPayScreenForSend() {
        val screen = listOf(UiNode(text = "Paid ₹500 by UPI to Asha"), UiNode(text = "ok", editable = true), UiNode(desc = "Send", clickable = true))
        assertEquals(CommitKind.SEND_TEXT, CommitGuard.classify("com.whatsapp", listOf(screen.last()), screen)!!.kind)
    }

    @Test
    fun ap1_enterInAMessagingBoxSends() {
        val c = CommitGuard.enterCommit(gm, "hi", messages0000)!!
        assertEquals(CommitKind.SEND_TEXT, c.kind)
        assertEquals("0000", c.recipient)
        assertEquals("hi", c.text)
        assertNull(CommitGuard.enterCommit("com.android.chrome", "hi", emptyList())) // other apps keep their rules
    }

    @Test
    fun ap1_appKindsAndGroups() {
        assertEquals(CommitGuard.AppKind.SMS, CommitGuard.appKind(gm))
        assertEquals(CommitGuard.AppKind.CHAT, CommitGuard.appKind("com.whatsapp"))
        assertEquals(CommitGuard.AppKind.DIALER, CommitGuard.appKind("com.android.dialer"))
        assertEquals(CommitGuard.AppKind.MONEY, CommitGuard.appKind("com.phonepe.app"))
        assertEquals(CommitGuard.group(CommitGuard.appKind(gm)), CommitGuard.group(CommitGuard.appKind("com.whatsapp")))
    }

    // ------------------------------------------------------------------ phone test 11: an SMS went out as RCS, no card

    /** Google Messages in RCS mode on a dual-SIM phone: a long send name, no id (Compose), "RCS" printed on the button. */
    private val messagesRcs = listOf(
        UiNode(id = "$gm:id/conversation_title", text = "Big Friend", top = 80),
        UiNode(desc = "Navigate up", clickable = true, top = 80),
        UiNode(text = "Test message from Maya, please ignore", hint = "RCS message", editable = true, focused = true, top = 1880),
        UiNode(desc = "Add attachment", clickable = true, top = 1890),
        UiNode(desc = "Send end-to-end encrypted message with SIM 1", clickable = true, top = 1880),
        UiNode(text = "RCS", top = 1950),
    )

    @Test
    fun pt11_rcsSendWithALongNameAsks() {
        val c = CommitGuard.classify(gm, listOf(messagesRcs[4], messagesRcs[5]), messagesRcs)
        assertNotNull(c)
        assertEquals(CommitKind.SEND_TEXT, c!!.kind)
        assertEquals("Test message from Maya, please ignore", c.text)
        assertEquals("Big Friend", c.recipient)
    }

    @Test
    fun pt11_rcsSendNamesAndComposeTagsAsk() {
        for (d in listOf("Send RCS message", "Send message", "Send SMS via Jio", "Send encrypted RCS message",
                "Send message to Big Friend", "Send SMS with SIM 2")) {
            val btn = UiNode(desc = d, clickable = true, top = 1880)
            assertEquals(d, CommitKind.SEND_TEXT, CommitGuard.classify(gm, listOf(btn), messagesRcs)?.kind)
            // named how it sends: asks with nothing readable in the box too
            if (d != "Send message to Big Friend")
                assertEquals(d, CommitKind.SEND_TEXT, CommitGuard.classify(gm, listOf(btn), listOf(messagesRcs[0]))?.kind)
        }
        val tag = UiNode(id = "Compose:Draft:Send", clickable = true, top = 1880)
        assertEquals(CommitKind.SEND_TEXT, CommitGuard.classify(gm, listOf(tag), messagesRcs)?.kind)
    }

    @Test
    fun pt11_iconOnlyOrTransportTagButtonInTheBoxRowSends() {
        val unnamed = UiNode(clickable = true, top = 1880)
        assertEquals(CommitKind.SEND_TEXT, CommitGuard.classify(gm, listOf(unnamed), messagesRcs)?.kind)
        // only "RCS" or the SIM number on it
        for (t in listOf("RCS", "SMS", "1")) {
            assertEquals(t, CommitKind.SEND_TEXT, CommitGuard.classify(gm, listOf(unnamed, UiNode(text = t, top = 1950)), messagesRcs)?.kind)
        }
        // the same in WhatsApp, Telegram and Signal
        for (app in listOf("com.whatsapp", "org.telegram.messenger", "org.thoughtcrime.securesms")) {
            assertEquals(app, CommitKind.SEND_TEXT, CommitGuard.classify(app, listOf(unnamed), messagesRcs)?.kind)
        }
    }

    @Test
    fun pt11_otherButtonsBesideTheBoxAndAboveItDontSend() {
        // the attach button, an unnamed picture higher up, the box itself, Navigate up
        assertNull(CommitGuard.classify(gm, listOf(messagesRcs[3]), messagesRcs))
        assertNull(CommitGuard.classify(gm, listOf(UiNode(clickable = true, top = 900)), messagesRcs))
        assertNull(CommitGuard.classify(gm, listOf(messagesRcs[2]), messagesRcs))
        assertNull(CommitGuard.classify(gm, listOf(messagesRcs[1]), messagesRcs))
        assertNull(CommitGuard.classify(gm, listOf(UiNode(id = "$gm:id/emoji_button", clickable = true, top = 1880)), messagesRcs))
        // nothing typed: an unnamed button isn't taken for Send
        val empty = listOf(messagesRcs[0], UiNode(hint = "RCS message", text = "RCS message", editable = true, showingHint = true, top = 1880))
        assertNull(CommitGuard.classify(gm, listOf(UiNode(clickable = true, top = 1880)), empty))
        // an unnamed button in an app that isn't for messages keeps Maya's other rules
        assertNull(CommitGuard.classify("com.android.chrome", listOf(UiNode(clickable = true, top = 1880)), messagesRcs))
    }

    @Test
    fun pt11_suggestedReplySends() {
        val chip = UiNode(id = "$gm:id/smart_reply_chip", text = "Sounds good", clickable = true, top = 1700)
        val c = CommitGuard.classify(gm, listOf(chip), listOf(messagesRcs[0]))
        assertEquals(CommitKind.SEND_TEXT, c?.kind)
    }

    @Test
    fun pt11_enterSendsInEveryMessagingApp() {
        for (app in listOf(gm, "com.whatsapp", "org.telegram.messenger", "org.thoughtcrime.securesms", "com.samsung.android.messaging")) {
            val c = CommitGuard.enterCommit(app, "hi", messagesRcs)
            assertEquals(app, CommitKind.SEND_TEXT, c?.kind)
            assertEquals("hi", c!!.text)
        }
    }

    @Test
    fun pt11_keyboardEnterKeyIsEnter() {
        for (k in listOf("Enter", "Send", "Go", "Done", "\u21b5", "Return")) assertTrue(k, CommitGuard.imeEnterKey(listOf(k)))
        for (k in listOf("Search", "a", "Space", "\ud83d\ude00", "Delete")) assertTrue(k, !CommitGuard.imeEnterKey(listOf(k)))
        assertTrue(!CommitGuard.imeEnterKey(listOf(null, "")))
    }

    @Test
    fun pt11_installInAStoreOrTheInstallerAlwaysAsks() {
        val store = "com.android.vending"
        val page = listOf(UiNode(text = "WhatsApp Messenger"), UiNode(text = "Install", clickable = true))
        val c = CommitGuard.classify(store, listOf(page.last()), page)
        assertEquals(CommitKind.INSTALL, c?.kind)
        assertTrue(c!!.summary("Google Play Store"), c.summary("Google Play Store").startsWith("Install an app in Google Play Store"))
        assertEquals(CommitKind.INSTALL, CommitGuard.classify("com.google.android.packageinstaller",
            listOf(UiNode(id = "com.google.android.packageinstaller:id/ok_button", text = "Install", clickable = true)), emptyList())?.kind)
        assertEquals(CommitKind.INSTALL, CommitGuard.classify("com.heytap.market", listOf(UiNode(text = "Get", clickable = true)), emptyList())?.kind)
        // Open and Uninstall don't install; "Install" in another app keeps Maya's other rules
        assertNull(CommitGuard.classify(store, listOf(UiNode(text = "Open", clickable = true)), page))
        assertNull(CommitGuard.classify(store, listOf(UiNode(text = "Uninstall", clickable = true)), page))
        assertNull(CommitGuard.classify("com.example.files", listOf(UiNode(text = "Install", clickable = true)), emptyList()))
        assertEquals(CommitGuard.AppKind.STORE, CommitGuard.appKind(store))
        assertEquals("installs", CommitGuard.group(CommitGuard.appKind(store)))
        assertTrue(Refusals.commitKeys(c).contains("group:installs"))
    }
}
