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

    /**
     * AP-1, phone test 14: two keys ([key]) for the same text: the same channel and person, and the same words once
     * case, spacing and punctuation are set aside, or one of them the other cut short (a model repeats a text loosely).
     */
    @JvmStatic
    fun same(a: String, b: String): Boolean {
        val pa = a.split('|', limit = 3)
        val pb = b.split('|', limit = 3)
        if (pa.size < 3 || pb.size < 3 || pa[0] != pb[0] || pa[1] != pb[1]) return false
        return sameText(pa[2], pb[2])
    }

    /** The same words, set aside case, spacing and punctuation; or the shorter (6 characters or more) inside the longer. */
    @JvmStatic
    fun sameText(a: String, b: String): Boolean {
        val x = words(a)
        val y = words(b)
        if (x == y) return true
        val (short, long) = if (x.length <= y.length) x to y else y to x
        return short.length >= 6 && long.contains(short)
    }

    private fun words(s: String): String =
        s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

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

/**
 * AP-1, phone test 14: a task that asks for one text ("SMS big friend: test message") ends once Maya confirmed it went,
 * so the helper can't wander on (into the contact's details) and report a later step instead. A task that asks for
 * more (another person, a call, a screenshot, "and then…") goes on, told the text is done. The words of the message
 * itself (quoted, or after ":", "saying", "that"…) aren't read as more of the task. Pure, for JVM tests.
 */
object SendTask {
    private val QUOTED = Regex("""(?s)["\u201C\u201D].*?["\u201C\u201D]""")
    private val BODY = Regex("""(?i):|\b(saying|says|say|that|with (the )?(text|message|words?|note)|telling (him|her|them))\b""")
    private val MORE = Regex(
        """(?i)\b(and|then|also|after|before|both|each|every|everyone|all|call|dial|ring|screen ?shots?|e-?mail|mail|""" +
            """remind|reminder|alarm|search|open|play|book|order|check|read|find|look|compare|prices?|table|share)\b|[,&;+]""",
    )

    /** Does the task ask for more than the one text? */
    @JvmStatic
    fun moreAfterSend(task: String): Boolean {
        var t = QUOTED.replace(task, " ")
        BODY.find(t)?.let { t = t.substring(0, it.range.first) }
        return MORE.containsMatchIn(t)
    }

    /** What the model is told when the task goes on after the text went. */
    const val SENT_NOTE = "SENT: Maya confirmed this message went. It is done: don't send it again, and don't open " +
        "Messages, WhatsApp or the contact for it. Do the rest of the task, or use done."
}
