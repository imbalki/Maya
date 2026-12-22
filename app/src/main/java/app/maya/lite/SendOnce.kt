package app.maya.lite

/**
 * AP-1, phone test 13 (the quick helper called send_sms 4 times for one text and went round a Messages / WhatsApp
 * chooser, leaving a draft): each text to one person is tried once in a task. A second call for the same words and
 * number gets what the first came to, and nothing is sent again. Pure, for JVM tests.
 */
object SendOnce {
    /** The same text to the same person by the same channel ([kind]), however the number or the words were spaced. */
    @JvmStatic
    fun key(kind: String, number: String, text: String): String =
        kind + "|" + ContactMatch.same(number) + "|" + text.trim().replace(Regex("\\s+"), " ").lowercase()

    /** The answer to a second try, from the first one's [first] outcome. Never sent again; never a loop. */
    @JvmStatic
    fun again(first: LiteAgent.Outcome, label: String): LiteAgent.Outcome = when {
        first.sent -> LiteAgent.Outcome("ALREADY SENT: this message to $label went earlier in this task. It isn't sent " +
            "again. Use done and tell the user it was sent.")
        first.denied -> LiteAgent.Outcome("NOT SENT: the user said no to this message to $label earlier in this task. " +
            "Don't try again or another way. Use done and tell the user.", denied = true)
        else -> LiteAgent.Outcome("ALREADY TRIED: Maya tried this message to $label once in this task and it didn't go " +
            "(${first.text.take(200)}). Maya doesn't try it a second time, so it can never go twice. Use done and tell " +
            "the user what happened.", failed = true)
    }
}
