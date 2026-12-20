package app.maya.approvals

/**
 * AP-6: who an in-app "Send" goes to, read by Maya from the conversation's title on the screen (never from the
 * agent). Pure: Guard hands it (view id, text) pairs from the window, top of the screen first.
 */
object ContactOnScreen {
    /** View ids that messaging apps give a conversation's title (WhatsApp, Google Messages, Signal, Telegram forks...). */
    private val TITLE_ID = Regex(
        """(?i)(?:^|[_/.:])(?:conversation_contact_name|contact_name|conversation_title|conversation_name|chat_title|""" +
                """chat_name|thread_title|contact_title|toolbar_title|action_bar_title|top_app_bar_title|title_view)$"""
    )

    /** Lines under a title that aren't a name: presence and typing lines, counts. */
    private val NOT_A_NAME = Regex(
        """(?iu)^(?:online|offline|typing…?|typing\.\.\.|recording audio…?|last seen.*|tap here for contact info|""" +
                """click here for contact info|\d+ (?:members|participants|unread).*|chats?|messages?|calls?|status|updates)$"""
    )

    /**
     * The conversation's contact from (id, text) pairs, or null when none can be read surely: then the card offers
     * only "Only this time" and "Deny", never a lasting choice.
     */
    @JvmStatic
    fun pick(nodes: List<Pair<String?, String?>>): String? {
        val names = LinkedHashMap<String, String>()
        for ((id, text) in nodes) {
            if (id == null || text == null) continue
            val raw = id.substringAfterLast('/')
            if (!TITLE_ID.containsMatchIn(raw)) continue
            val name = clean(text) ?: continue
            names.putIfAbsent(Contact.normName(name), name)
        }
        // one name only: a list of contacts (a forward or share picker) has many, and none of them is "the" contact
        return names.values.singleOrNull()
    }

    @JvmStatic
    fun clean(text: String): String? {
        val s = text.replace(Regex("""\s+"""), " ").replace(Regex("""\s*\(\d+[^)]*\)\s*$"""), "").trim()
        if (s.isEmpty() || s.length > 60 || NOT_A_NAME.matches(s)) return null
        return s
    }
}
