package app.maya.lite

import org.json.JSONObject

/**
 * AP-1, phone test 15: answers saved before this build's number masking (round 14's answer with a full phone number)
 * still showed the whole number. Once, on the first start of this build, every saved chat's messages are masked again
 * as new ones are: keys, tokens and card numbers hidden, phone numbers by their last 4 digits. The user's own messages
 * stay as they were, and so do numbers the user typed in them (wherever Maya repeats one). Pure (a chat's saved JSON).
 */
object ChatRemask {
    /** Raised when the masking changes again (the chats are then masked once more). */
    const val VERSION = 1

    /** A saved chat (Sessions' JSON) masked in place; true when any message changed. */
    @JvmStatic
    fun remask(chat: JSONObject): Boolean {
        val msgs = chat.optJSONArray("messages") ?: return false
        val keep = HashSet<String>()
        for (i in 0 until msgs.length()) {
            val m = msgs.optJSONObject(i) ?: continue
            // (a notification rule's line holds someone else's words: not the user's own numbers)
            if (m.optString("k") == "USER" && !m.optBoolean("r")) keep += PhoneMask.numbersIn(m.optString("t"))
        }
        var changed = false
        for (i in 0 until msgs.length()) {
            val m = msgs.optJSONObject(i) ?: continue
            if (m.optString("k") == "USER") continue
            for (k in listOf("t", "q", "th")) { // its words, a quote it carries, its thinking
                if (!m.has(k)) continue
                val t = m.optString(k)
                val masked = text(t, keep)
                if (masked != t) {
                    m.put(k, masked)
                    changed = true
                }
            }
        }
        return changed
    }

    /** One message's words masked, with the user's own numbers ([keep], by PhoneMask.key) whole. */
    @JvmStatic
    fun text(t: String, keep: Set<String>): String = PhoneMask.forModelText(t, keep)
}
