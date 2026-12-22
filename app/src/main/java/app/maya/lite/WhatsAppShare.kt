package app.maya.lite

/**
 * AG-1, AP-1, phone test 15 (share_table: the WhatsApp text went with prices only, and the table's picture stayed on
 * WhatsApp's send screen): the pure parts of sending a long text and a picture on WhatsApp. A long message (links,
 * several lines) is typed whole into the chat's box and checked by type_text's own read-back, since a screen read cuts
 * a box at 157 characters; on the picture's send screens (the contact list, then the preview with its caption box)
 * Maya finds the Send button by its description; afterwards it looks for the picture in the chat.
 */
object WhatsAppShare {
    /** A message Maya types whole into WhatsApp's box (WhatsApp's own link may cut it or leave parts out). */
    @JvmStatic
    fun typeWhole(text: String): Boolean = text.length > 120 || text.contains('\n') || Regex("(?i)https?://").containsMatchIn(text)

    /** type_text's answer says the box doesn't hold what was typed ("The field now reads …"). */
    @JvmStatic
    fun typedShort(answer: String): Boolean = answer.contains("field now reads", ignoreCase = true)

    /** WhatsApp's chat id for a number: country code and number, digits only, "@s.whatsapp.net". Null for no number. */
    @JvmStatic
    fun jid(international: String?): String? = international?.let { WhatsAppLink.number(it) }?.let { "$it@s.whatsapp.net" }

    /** Is this WhatsApp's picture preview (the picture with its caption box)? */
    @JvmStatic
    fun preview(s: LiteScreen): Boolean = inWhatsApp(s) && ScreenshotShare.captionBox(s) != null

    /**
     * The Send button on WhatsApp's picture screens: the preview's (desc "Send", beside the caption box) or the
     * contact list's (the green arrow, desc "Send", once a contact is ticked). Null when there is none.
     */
    @JvmStatic
    fun sendOn(s: LiteScreen): LiteScreen.Item? {
        if (!inWhatsApp(s)) return null
        val byDesc = s.items.filter { !it.editable && it.enabled && !it.covered && LiteScreen.norm(it.desc) == "send" }
        // (AG-1, phone test 23: an unnamed button counts as Send only on the preview, never in the chat afterwards)
        return byDesc.lastOrNull { it.clickable } ?: byDesc.lastOrNull() ?: if (preview(s)) s.sendButton() else null
    }

    /** WhatsApp's search button on its contact list (to find a contact who isn't among the first rows). */
    @JvmStatic
    fun searchButton(s: LiteScreen): LiteScreen.Item? = if (!inWhatsApp(s)) null else s.items.firstOrNull {
        !it.editable && it.enabled && (LiteScreen.norm(it.desc) == "search" || LiteScreen.norm(it.text) == "search")
    }

    /**
     * After the picture's Send: WhatsApp's chat with the picture in it (its caption as a sent bubble, or an item
     * WhatsApp describes as a photo or image), and no send screen left. False when Maya can't see it.
     */
    @JvmStatic
    fun pictureInChat(s: LiteScreen, caption: String): Boolean {
        if (!inWhatsApp(s) || preview(s)) return false
        val c = caption.trim()
        if (c.isNotEmpty() && s.shows(LiteScreen.probe(c).take(40))) return true
        return s.items.any { !it.editable && PHOTO.containsMatchIn(it.desc) }
    }

    /** A price-table text the model wrote itself for WhatsApp (two prices or more): Maya's share_table sends it. */
    @JvmStatic
    fun looksLikeTable(text: String): Boolean = PriceText.amounts(text).count { (PriceText.digits(it)?.length ?: 0) >= 4 } >= 2

    /**
     * AG-1, phone test 23: one of WhatsApp's picture send screens is in front (the preview with its caption box, or the
     * contact list with its Send arrow), so a copy of the picture waits there.
     */
    @JvmStatic
    fun sendScreen(s: LiteScreen): Boolean = inWhatsApp(s) && (preview(s) ||
        s.items.any { !it.editable && LiteScreen.norm(it.desc) == "send" })

    private val DISCARD = setOf("discard", "discard changes", "discard media")

    /** WhatsApp's "Discard?" question's Discard button (after Back on an edited preview), or null. */
    @JvmStatic
    fun discardButton(s: LiteScreen): LiteScreen.Item? = if (!inWhatsApp(s)) null else s.items.filter {
        !it.editable && (LiteScreen.norm(it.text) in DISCARD || LiteScreen.norm(it.desc) in DISCARD)
    }.let { l -> l.firstOrNull { it.clickable } ?: l.firstOrNull { !it.text.trim().endsWith("?") } }

    private val PHOTO = Regex("""(?i)\b(photo|image|picture)\b""")

    private fun inWhatsApp(s: LiteScreen): Boolean = s.front?.pkg?.startsWith(ScreenshotShare.WHATSAPP) == true
}
