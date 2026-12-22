package app.maya.lite

/**
 * AG-1, AP-1, phone test 17 (the store pages' pictures go to the contact on WhatsApp too): how share_image hands
 * pictures to one app. One picture: ACTION_SEND with its type; several (up to [MAX]): ACTION_SEND_MULTIPLE with
 * "image/<one type>" or "image/{asterisk}" for a mix, every picture's address (and read permission) in the clip. The
 * app (WhatsApp: com.whatsapp) and its chat id ("jid", number@s.whatsapp.net) go with both, and the caption. Pure:
 * Tools builds Android's Intent from it.
 */
object ShareIntent {
    const val SEND = "android.intent.action.SEND"
    const val SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE"

    /** Pictures in one share at most (WhatsApp takes more, but a message of 5 store pages is plenty). */
    const val MAX = 6

    /** What the intent holds: [action], [type], the pictures' share [names] in order, [pkg], [jid], [text] (caption). */
    data class Spec(val action: String, val type: String, val names: List<String>, val pkg: String?, val jid: String?, val text: String?) {
        val multiple: Boolean get() = action == SEND_MULTIPLE
    }

    /** A share name Maya made (no path, no hidden file, a picture's ending). */
    @JvmStatic
    fun validName(name: String?): Boolean {
        val n = name?.trim().orEmpty()
        return n.isNotEmpty() && !n.contains('/') && !n.contains('\\') && !n.startsWith(".") && Regex("(?i)\\.(jpe?g|png)$").containsMatchIn(n)
    }

    /** "image/png" or "image/jpeg" by the name's ending. */
    @JvmStatic
    fun mime(name: String): String = if (name.lowercase().endsWith(".png")) "image/png" else "image/jpeg"

    /**
     * The share for [names] (the valid ones, without repeats, at most [MAX]); null when none is valid. [pkg], [jid]
     * and [text] are left out when blank.
     */
    @JvmStatic
    fun build(names: List<String>, pkg: String?, jid: String?, text: String?): Spec? {
        val ok = names.map { it.trim() }.filter { validName(it) }.distinct().take(MAX)
        if (ok.isEmpty()) return null
        val types = ok.map { mime(it) }.distinct()
        val action = if (ok.size == 1) SEND else SEND_MULTIPLE
        val type = if (types.size == 1) types[0] else "image/*"
        return Spec(action, type, ok, pkg?.trim()?.ifEmpty { null }, jid?.trim()?.ifEmpty { null }, text?.trim()?.ifEmpty { null })
    }
}
