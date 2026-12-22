package app.maya.lite

/**
 * AG-1, AP-1, phone test 11: the pure parts of "take a screenshot and send it on WhatsApp": the phone tools it uses
 * (Tools' save_screenshot and share_image), the screenshot's share name in save_screenshot's answer, WhatsApp's chat
 * id for a number, the words on Maya's card, and on WhatsApp's screens the contact's row and the caption box.
 */
object ScreenshotShare {
    /** Tools: takes the screenshot, saves it in Pictures/Maya, answers with its share name. */
    const val SAVE = "save_screenshot"

    /** Tools: hands the screenshot to one app with Android's share (nothing is sent by it). */
    const val SHARE = "share_image"

    const val WHATSAPP = "com.whatsapp"

    private val NAME = Regex("""share name:\s*([A-Za-z0-9_.\-]+\.(?:jpg|jpeg|png))""")

    /** The share name in save_screenshot's answer, or null. */
    @JvmStatic
    fun shareName(answer: String?): String? = answer?.let { NAME.find(it)?.groupValues?.get(1) }

    /** WhatsApp's id for a chat with this number (country code and number, digits only). */
    @JvmStatic
    fun jid(digits: String): String = digits.filter { it.isDigit() } + "@s.whatsapp.net"

    /** The words on Maya's card for this send (the note, with the picture named first). */
    @JvmStatic
    fun cardWords(note: String?): String {
        val n = note?.trim().orEmpty()
        return if (n.isEmpty()) "(a screenshot of your screen)" else "(a screenshot of your screen) $n"
    }

    /** AG-1, phone test 21: the card's words for a picture Maya saved before ([name]), with the note. */
    @JvmStatic
    fun savedWords(name: String, note: String?): String {
        val n = note?.trim().orEmpty()
        val head = "(the picture \"$name\" Maya saved)"
        return if (n.isEmpty()) head else "$head $n"
    }

    /** On WhatsApp's own list of chats: the row of this contact (by name, else by number), never the search box. */
    @JvmStatic
    fun contactRow(s: LiteScreen, name: String?, number: String): LiteScreen.Item? {
        for (want in listOfNotNull(name?.takeIf { it.isNotBlank() }, number.takeIf { it.isNotBlank() })) {
            val hit = s.find(want)
            if (hit != null && !hit.editable) return hit
        }
        return null
    }

    /** WhatsApp's caption box beside the picture ("Add a caption…"), or null. */
    @JvmStatic
    fun captionBox(s: LiteScreen): LiteScreen.Item? = s.items.firstOrNull {
        it.editable && (CAPTION.containsMatchIn(it.hint) || CAPTION.containsMatchIn(it.text) || CAPTION.containsMatchIn(it.desc))
    }

    private val CAPTION = Regex("""(?i)caption""")
}
