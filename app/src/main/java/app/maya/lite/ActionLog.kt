package app.maya.lite

/**
 * AG-1, phone test 12 (the final summary said "nothing was sent or called" after a WhatsApp message had gone): what
 * the quick helper's calls, texts and screenshots came to, as Maya recorded them from its own steps (Android's word,
 * the screen after the Send tap), never the model's guess. The answer of a run starts with these lines, and a
 * sentence of the model's that says the opposite is left out. Pure, for JVM tests.
 */
class ActionLog {
    enum class Kind { SMS, WHATSAPP, CALL, SCREENSHOT, SEND_TAP, CALL_TAP, HANG_UP, TABLE_PICTURE, STORE_PICTURES, MAIL, KEEP_NOTE }

    /** One step: [who] as the chat shows it (phone numbers by their last 4 digits), [ok] it happened, [at] when (ms, 0: not known). */
    data class Entry(val kind: Kind, val who: String, val ok: Boolean, val why: String = "", val at: Long = 0L)

    private val list = mutableListOf<Entry>()

    val entries: List<Entry> get() = list.toList()

    /** Something was sent or a call was placed. */
    val anyDone: Boolean get() = list.any { it.ok && it.kind != Kind.HANG_UP }

    /** Nothing was recorded (no call, text or screenshot tried). */
    val isEmpty: Boolean get() = list.isEmpty()

    @JvmOverloads
    fun add(kind: Kind, who: String, ok: Boolean, why: String = "", at: Long = 0L) {
        val w = PhoneMask.maskText(who)
        // AP-1, phone test 14: a send that went wins over a later failed try of it (the same kind, to the same person):
        // the summary never says "Not sent" about a text Android confirmed
        if (!ok && kind in SENDS && list.any { it.ok && it.kind == kind && samePerson(it.who, w) }) return
        // AP-1, phone test 16: one message is recorded once, however many times Send was pressed for it
        if (ok && kind != Kind.SEND_TAP && kind in MESSAGES && list.any { it.ok && it.kind == kind && samePerson(it.who, w) }) return
        list += Entry(kind, w, ok, PhoneMask.maskText(why).trim().take(160), at)
    }

    /**
     * AP-1, phone test 16: the whole answer of a task that asked for one message, when exactly one message went and
     * nothing else was done: "Sent an SMS to big friend (••••3210) at 12:10 PM." Null otherwise (the usual lines).
     */
    fun oneLine(clock: (Long) -> String): String? {
        val done = list.filter { it.ok && it.kind != Kind.HANG_UP }
        if (done.size != 1 || done[0].kind !in MESSAGES) return null
        val e = done[0]
        val time = if (e.at > 0L) " at " + clock(e.at) else ""
        return when (e.kind) {
            Kind.SMS -> "Sent an SMS to ${e.who}$time."
            Kind.WHATSAPP -> "Sent a WhatsApp message to ${e.who}$time."
            else -> "Sent the message in ${e.who}$time."
        }
    }

    /** Was a [kind] send to [who] recorded as gone? */
    fun went(kind: Kind, who: String): Boolean = PhoneMask.maskText(who).let { w -> list.any { it.ok && it.kind == kind && samePerson(it.who, w) } }

    /** "big friend (••••3210)" and "big friend" are the same person (the label with or without its number). */
    private fun samePerson(a: String, b: String): Boolean =
        a.equals(b, ignoreCase = true) || a.substringBefore(" (").trim().equals(b.substringBefore(" (").trim(), ignoreCase = true)

    /** One plain line a step ("Sent an SMS to big friend (••••3210).", "Not sent: WhatsApp to Asha (…)."). */
    fun lines(): List<String> = list.map { e ->
        val why = if (e.why.isBlank()) "" else " (" + e.why.trimEnd('.') + ")"
        when (e.kind) {
            Kind.SMS -> if (e.ok) "Sent an SMS to ${e.who}." else "Not sent: SMS to ${e.who}$why."
            Kind.WHATSAPP -> if (e.ok) "Sent a WhatsApp message to ${e.who}." else "Not sent: WhatsApp message to ${e.who}$why."
            Kind.SCREENSHOT -> if (e.ok) "Sent the screenshot to ${e.who} on WhatsApp." else "Not sent: screenshot to ${e.who}$why."
            // AG-1, phone test 14: the price table's picture (share_table)
            Kind.TABLE_PICTURE -> if (e.ok) "Sent the picture of the table to ${e.who} on WhatsApp." else "Not sent: the picture of the table to ${e.who}$why."
            // AG-1, phone test 17: the store pages' pictures (share_table)
            Kind.STORE_PICTURES -> if (e.ok) "Sent the pictures of the store pages to ${e.who} on WhatsApp." else "Not sent: the pictures of the store pages to ${e.who}$why."
            Kind.CALL -> if (e.ok) "Called ${e.who}." else "Not called: ${e.who}$why."
            Kind.SEND_TAP -> if (e.ok) "Tapped Send in ${e.who}." else "Send wasn't tapped in ${e.who}$why."
            Kind.CALL_TAP -> if (e.ok) "Tapped Call in ${e.who}." else "Call wasn't tapped in ${e.who}$why."
            // AG-1, phone test 21: a mail sent from Gmail, a Keep note made with a picture
            Kind.MAIL -> if (e.ok) "Sent the mail to ${e.who} from Gmail." else "Not sent: the mail to ${e.who}$why."
            Kind.KEEP_NOTE -> if (e.ok) "Saved the Keep note \"${e.who}\"." else "Not saved: the Keep note \"${e.who}\"$why."
            Kind.HANG_UP -> if (e.ok) "Hung up the call${if (e.why.isBlank()) "" else " " + e.why}." else "Couldn't hang up the call$why: end it on the phone."
        }
    }

    /**
     * The run's answer: the recorded lines first, then the model's words without a sentence that contradicts them
     * (it says nothing went when something did, or that something went when nothing did). Nothing recorded: the
     * model's words as they are. Only a step that went is said when the model's words agree (a denial, "Stopped: you
     * said no.", stays as it is).
     */
    fun answer(model: String): String {
        if (list.isEmpty()) return model
        val done = anyDone
        // (with something done, the model's own "sent" or "called" sentences are what the lines say already)
        val words = sentences(model).filterNot { s ->
            if (done) DENIES.containsMatchIn(s) || CLAIMS.containsMatchIn(s) || s.equals("Done.", ignoreCase = true)
            else CLAIMS.containsMatchIn(s) && !DENIES.containsMatchIn(s)
        }
            .joinToString(" ").trim()
        val said = if (done) lines().filterIndexed { i, _ -> list[i].ok || list[i].kind == Kind.HANG_UP } else {
            // nothing went: the failures are said only where the model claimed otherwise (its own no stands)
            if (sentences(model).any { CLAIMS.containsMatchIn(it) && !DENIES.containsMatchIn(it) }) lines() else emptyList()
        }
        if (said.isEmpty()) return model
        val head = said.joinToString(" ")
        if (words.isEmpty() || words.equals("Done.", ignoreCase = true) || head.contains(words)) return head
        return "$head\n\n$words"
    }

    /**
     * AG-1, phone test 22: the model's words without a sentence that contradicts Maya's record (for an answer whose
     * record is shown another way, as a mail task's checklist).
     */
    fun wordsOnly(model: String): String {
        if (list.isEmpty()) return model.trim()
        val done = anyDone
        return sentences(model).filterNot { s ->
            if (done) DENIES.containsMatchIn(s) || CLAIMS.containsMatchIn(s) || s.equals("Done.", ignoreCase = true)
            else CLAIMS.containsMatchIn(s) && !DENIES.containsMatchIn(s)
        }.joinToString(" ").trim()
    }

    companion object {
        /** One text message (an SMS, a WhatsApp message, or a Send pressed in another app). */
        private val MESSAGES = setOf(Kind.SMS, Kind.WHATSAPP, Kind.SEND_TAP)

        private val SENDS = setOf(Kind.SMS, Kind.WHATSAPP, Kind.SCREENSHOT, Kind.TABLE_PICTURE, Kind.STORE_PICTURES, Kind.CALL, Kind.MAIL, Kind.KEEP_NOTE)

        /** "Nothing was sent", "I couldn't call", "no message went". */
        private val DENIES = Regex(
            "(?i)\\b(nothing (was|has been|got) (sent|called)|(was|were|is|has)( not|n'?t)( been)? (sent|called|delivered|placed)|" +
                "not (sent|called|delivered)|no (message|sms|text|call)s? (was|were|went|has been)|" +
                "(didn'?t|did not|couldn'?t|could not|can'?t|cannot|unable to|failed to|wasn'?t able to) (send|call|place|deliver|make the call|text|message|whatsapp)|" +
                "(couldn'?t|could not|can'?t|cannot|unable to|wasn'?t able to) (do|finish|complete) (it|this|that|the task))",
        )

        /** "I sent", "message sent", "called Asha". */
        private val CLAIMS = Regex("(?i)\\b(sent|called|calling|placed the call|messaged|delivered|went through)\\b")

        @JvmStatic
        fun sentences(s: String): List<String> = s.trim().split(Regex("(?<=[.!?])\\s+|\\n+")).map { it.trim() }.filter { it.isNotEmpty() }
    }
}

/**
 * AG-1, phone test 12 (after placing a call Maya paused, then opened the Phone app again): a call task ends once the
 * call is placed, or once it is hung up when the task asks for that ("hang up after a few rings"). Only a task that
 * asks for more than the call (a text after it, say) goes on, and then never calls or opens the Phone app again.
 */
object CallTask {
    private val HANG = Regex(
        "(?i)\\b(hang ?up|hung up|end (the|it|that) call|end it|cut (the call|it)|disconnect|drop the call|after (a few|a couple of|\\d+|one|two|three|four|five|six) (rings?|seconds?|secs?))\\b",
    )
    private val SECONDS = Regex("(?i)\\b(\\d{1,3})\\s*(seconds?|secs?)\\b")
    private val RINGS = Regex("(?i)\\b(\\d{1,2}|one|two|three|four|five|six)\\s+rings?\\b")
    private val WORDS = mapOf("one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6)

    /** How long to let it ring before hanging up, when the task asks for that; null when it doesn't. */
    @JvmStatic
    fun hangUpAfterMs(task: String): Long? {
        if (!HANG.containsMatchIn(task)) return null
        SECONDS.find(task)?.let { return (it.groupValues[1].toLong() * 1000L).coerceIn(3_000L, 60_000L) }
        RINGS.find(task)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: WORDS[m.groupValues[1].lowercase()] ?: 3
            return (n * RING_MS).coerceIn(RING_MS, 60_000L)
        }
        return DEFAULT_MS
    }

    /** "A few rings": about 15 seconds. */
    const val DEFAULT_MS = 15_000L
    private const val RING_MS = 5_000L

    private val CALL_PART = Regex(
        "(?i)\\b(open|launch|go to|use)\\s+(the\\s+)?(phone|dialer|dialler|contacts?)(\\s+app)?\\b|\\b(call|dial|ring|phone)\\b|" +
            HANG.pattern.removePrefix("(?i)"),
    )
    private val OTHER = Regex(
        "(?i)\\b(sms|text|message|whatsapp|send|screenshot|e-?mail|mail|remind|reminder|alarm|note|search|open|play|book|order|check|read|tell)\\b",
    )

    /** Does the task ask for more than the call (and hanging up)? */
    @JvmStatic
    fun moreAfterCall(task: String): Boolean = OTHER.containsMatchIn(CALL_PART.replace(task, " "))

    /** What the model is told when the task goes on after the call. */
    const val PLACED_NOTE = "The call is placed. Don't call again or open the Phone app: do the rest of the task, or use done."
}
