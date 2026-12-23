package app.maya.lite

/**
 * AG-1, phone test 22 (Gmail task: the same picture sent twice on WhatsApp and a third share waiting, send_mail called
 * about 15 times, the summary naming only the Keep note): what each step of a multi-step task came to in this run,
 * recorded by Maya from its own checks (never the model's guess).
 *
 * - A step that worked ([State.DONE]) is never done again in the run: the same call is refused with [refusal].
 * - A step that may have gone ([State.UNSURE]: Send was tapped but the screen didn't confirm it) isn't repeated
 *   either, so nothing goes twice.
 * - A step that failed [MAX_FAILS] times isn't tried again ([givenUp]).
 * - [report] lists each step the task asked for as done or not done, for the run's final message.
 *
 * Pure, for JVM tests.
 */
class StepLedger {
    enum class State { DONE, UNSURE, FAILED }

    /** One step: [label] in plain words ("the picture sent to big friend on WhatsApp"), its [state], fails, the last why. */
    data class Entry(val key: String, val label: String, val state: State, val fails: Int, val why: String, val final: Boolean = false,
                     /** r28: how many times the step came out unconfirmed ([State.UNSURE]). */
                     val unsure: Int = 0)

    /** A step the task asks for: its key, the words when it happened, and the words when it didn't. */
    data class Wanted(val key: String, val doneText: String, val notText: String)

    private val map = LinkedHashMap<String, Entry>()

    val entries: List<Entry> get() = map.values.toList()

    fun isEmpty(): Boolean = map.isEmpty()

    fun state(key: String): State? = map[key]?.state

    fun done(key: String): Boolean = map[key]?.state == State.DONE

    fun fails(key: String): Int = map[key]?.fails ?: 0

    fun why(key: String): String = map[key]?.why.orEmpty()

    /** Failed [MAX_FAILS] times (or [stopHere]): not tried again. */
    fun givenUp(key: String): Boolean = map[key]?.let { it.state == State.FAILED && (it.fails >= MAX_FAILS || it.final) } == true

    /** Nothing more happens for this step in the run (it worked, may have gone, or was given up). */
    fun settled(key: String): Boolean = map[key]?.let { it.state != State.FAILED || it.fails >= MAX_FAILS || it.final } == true

    /**
     * AG-1, phone test 23 (the picture went twice; a second copy waited on WhatsApp's send screen): a step that didn't
     * go but mustn't be tried again in the run (the picture was handed to WhatsApp once, and Maya closed its send
     * screen unsent). A step that worked or may have gone stays as it was.
     */
    fun stopHere(key: String, label: String, why: String) {
        val old = map[key]
        if (old != null && old.state != State.FAILED) return
        map[key] = Entry(key, label.ifBlank { old?.label ?: key }, State.FAILED, (old?.fails ?: 0) + 1, clean(why).ifEmpty { old?.why.orEmpty() }, final = true)
    }

    /** Records what the step came to. A step that worked stays worked (a later failure doesn't undo it). */
    fun record(key: String, label: String, state: State, why: String = "") {
        val old = map[key]
        if (old?.state == State.DONE) return
        if (old?.state == State.UNSURE && state == State.FAILED) {
            // (r28: a retry of an unconfirmed step that failed counts as its one retry)
            if (retryable(key)) map[key] = old.copy(unsure = old.unsure + 1)
            return
        }
        val fails = (old?.fails ?: 0) + if (state == State.FAILED) 1 else 0
        if (old?.final == true && state == State.FAILED) return
        val unsure = (old?.unsure ?: 0) + if (state == State.UNSURE) 1 else 0
        map[key] = Entry(key, label.ifBlank { old?.label ?: key }, state, fails, clean(why).ifEmpty { if (state == State.DONE) "" else old?.why.orEmpty() },
            unsure = unsure)
    }

    /**
     * AG-1, r28: the user answered Maya's question about a step whose result the screen didn't confirm. [worked]: it is
     * done (the user's word is the proof). Otherwise it didn't happen and may be tried once more; a second unconfirmed
     * try isn't asked about again ([asked]).
     */
    fun answered(key: String, label: String, worked: Boolean) {
        val old = map[key]
        if (worked) {
            map[key] = Entry(key, label.ifBlank { old?.label ?: key }, State.DONE, old?.fails ?: 0, USER_SAID_YES, unsure = old?.unsure ?: 0)
            return
        }
        map[key] = Entry(key, label.ifBlank { old?.label ?: key }, State.FAILED, MAX_FAILS - 1, USER_SAID_NO, unsure = old?.unsure ?: 0)
    }

    /**
     * AG-1, r28 (item 6): an unconfirmed step that is no send (the mail written, the part screenshot, a Keep note) may be
     * tried once more; a send (a message, a picture, the mail's Send, a call) never is: it may have gone already.
     */
    fun mayRetry(key: String): Boolean = map[key]?.let { it.state == State.UNSURE && retryable(key) && it.unsure < 2 } == true

    fun ok(key: String, label: String) = record(key, label, State.DONE)

    fun failed(key: String, label: String, why: String) = record(key, label, State.FAILED, why)

    fun unsure(key: String, label: String, why: String) = record(key, label, State.UNSURE, why)

    /**
     * Why the step with [key] isn't done again (it worked, may have gone, or failed twice), or null when it may go
     * ahead. Starts with [PREFIX] so the run's repeat check counts it.
     */
    fun refusal(key: String): String? {
        val e = map[key] ?: return null
        return when {
            e.state == State.DONE -> "$PREFIX ${e.label} is already done in this task. It isn't done again."
            e.state == State.UNSURE && retryable(key) && e.unsure < 2 -> null
            e.state == State.UNSURE -> "$PREFIX ${e.label} was tried and may have gone (${e.why.ifEmpty { "the screen didn't confirm it" }}). " +
                "It isn't repeated, so nothing goes twice."
            e.final -> "$PREFIX ${e.label} didn't go (${e.why.ifEmpty { "no reason given" }}). It isn't tried again in this task, so nothing goes twice."
            e.fails >= MAX_FAILS -> "$PREFIX ${e.label} didn't work twice (${e.why.ifEmpty { "no reason given" }}). It isn't tried again."
            else -> null
        }
    }

    /**
     * The run's checklist for the steps the task asked for ([wanted], in the task's order): every step with
     * [all], else only those that didn't happen. Each line says done or not done, with the reason where Maya has one.
     */
    fun report(wanted: List<Wanted>, all: Boolean, extraDone: (String) -> Boolean = { false }): List<String> = wanted.mapNotNull { w ->
        val e = map[w.key]
        when {
            e?.state == State.DONE || extraDone(w.key) -> if (all) "\u2713 " + w.doneText else null
            e?.state == State.UNSURE -> "? " + w.notText + ": it may have gone, but Maya couldn't confirm it" + (if (e.why.isBlank()) "." else " (" + e.why.trimEnd('.') + ").")
            e != null -> "\u2717 " + w.notText + ": " + e.why.ifBlank { "it didn't work" }.trimEnd('.') + "."
            else -> "\u2717 " + w.notText + ": " + NOT_TRIED + "."
        }
    }

    companion object {
        const val MAX_FAILS = 2
        const val PREFIX = RepeatGuard.TOOLS_PREFIX
        const val NOT_TRIED = "it wasn't done"

        /** r28: why a step is done or not when the user answered Maya's question about it. */
        const val USER_SAID_YES = "you said it worked"
        const val USER_SAID_NO = "you said it didn't work"

        /**
         * AG-1, r28: steps that send nothing, so an unconfirmed one may be tried once more (the mail written, the part
         * screenshot, a Keep note). Every send waits for the user's word instead.
         */
        @JvmStatic
        fun retryable(key: String): Boolean = key == MailTask.K_COMPOSE || key == MailTask.K_REGION || key == MailTask.K_FULL || key == MailTask.K_KEEP ||
            key.startsWith("keep:") || key == TaskSteps.NOTE || key == TaskSplit.WA_TYPED

        /** r28: is this step a send (a message, a picture, the mail's Send, a call)? */
        @JvmStatic
        fun isSend(key: String): Boolean = !retryable(key)

        /** The heading over the checklist in the final message. */
        const val HEAD = "What was asked:"

        private fun clean(s: String): String = s.replace("\u200B", "").lineSequence().firstOrNull().orEmpty()
            .removePrefix(RepeatGuard.TOOLS_PREFIX).trim().take(160)

        /** Words about what happened to a step (sent, gone, saved, called, failed…): Maya's record says those. */
        private val STATUS = Regex(
            """(?iu)(?<![\p{L}])(?:sent|send|sending|gone|went|go|deliver\w*|mail\w*|e-?mail\w*|gmail|whats ?app|pictures?|""" +
                """screen ?shots?|photos?|images?|notes?|keep|call\w*|sms|texts?|messages?|tapped|saved|save|shar\w+|done|""" +
                """finished|complete\w*|fail\w*|couldn'?t|could not|can'?t|cannot|wasn'?t|weren'?t|didn'?t|not|maybe|might|""" +
                """may|unsure|confirm\w*)(?![\p{L}])"""
        )

        /**
         * AG-1, phone test 23 (the summary said the mail "might not have gone" when it went, and that the WhatsApp
         * picture wasn't sent when it was): the model's words that may stand beside Maya's checklist: only sentences
         * that say nothing about what happened to a step (the checklist, from Maya's own record, says that).
         */
        @JvmStatic
        fun extras(words: String): String = ActionLog.sentences(words).filterNot { STATUS.containsMatchIn(it) || junk(it) }.joinToString(" ").trim()

        /** r32: a line of read_screen's listing ("## App window …", "[3] TextView …", the keyboard note). */
        private val SCREEN_LINE = Regex("""^\s*(?:##\s|\[\d+\]\s|\(The on-screen keyboard)""")

        /** r32: where screen text starts inside a line (an item number and class, a window head, vid=, @x,y, {click). */
        private val SCREEN_BITS = Regex("""\s(?:\[\d+\]\s+[A-Za-z]|##\s|vid=|desc=|hint=|@\d+,\d+|\{click|\{edit)""")

        /**
         * r32 (run 27: page junk trailed the final checklist): screen text, not a sentence: read_screen's listing, or
         * words that are mostly capitalised labels in a row ("Primary Social Promotions Updates Compose").
         */
        @JvmStatic
        fun junk(sentence: String): Boolean {
            val t = sentence.trim()
            if (t.isEmpty()) return false
            if (SCREEN_LINE.containsMatchIn(t) || SCREEN_BITS.containsMatchIn(" $t")) return true
            val words = Regex("""[\p{L}][\p{L}'\-]*""").findAll(t).map { it.value }.toList()
            if (words.size < 4) return false
            val lower = words.count { it.first().isLowerCase() }
            return lower * 4 < words.size
        }

        /**
         * r32: a step's reason as the summary shows it: its first line that isn't screen text, cut where screen text
         * starts, at most 160 characters.
         */
        @JvmStatic
        fun tidyWhy(why: String): String {
            val line = why.replace("\u200B", "").lineSequence().map { it.trim() }
                .firstOrNull { it.isNotEmpty() && !SCREEN_LINE.containsMatchIn(it) }.orEmpty()
            val cut = SCREEN_BITS.find(line)?.let { line.substring(0, it.range.first) } ?: line
            return cut.trim().trimEnd(',', ';', ':').take(160)
        }

        /** The checklist block, or "" when [lines] is empty. */
        @JvmStatic
        fun block(lines: List<String>): String = if (lines.isEmpty()) "" else HEAD + "\n" + lines.joinToString("\n")
    }
}

/**
 * AG-1, phone test 22: the steps a multi-step task asks for, for the final message ([StepLedger.report]). A mail
 * task's come from [MailTask.wanted]; other tasks' from their words (an SMS, a WhatsApp message, a call, a screenshot
 * sent, a Keep note). Pure, for JVM tests.
 */
object TaskSteps {
    const val SMS = "sms"
    const val WHATSAPP = "whatsapp"
    const val CALL = "call"
    const val SCREENSHOT = "screenshot"
    const val NOTE = "note"

    private val SMS_WORD = Regex("""(?iu)(?<![\p{L}])(?:sms|text message|send (?:a |an )?text)(?![\p{L}])""")
    private val SHOT_WORD = Regex("""(?iu)screen ?shot""")
    private val WA_WORD = Regex("""(?iu)(?<![\p{L}])whats ?app(?![\p{L}])""")
    private val CALL_WORD = Regex("""(?iu)(?<![\p{L}])(?:call|dial|ring)(?![\p{L}])""")
    private val NOTE_WORD = Regex("""(?iu)(?<![\p{L}])(?:google\s+keep|keep\s+notes?|(?:save|make|take|add|create|write)\s+(?:a\s+|the\s+|this\s+|it\s+as\s+a\s+)?note)(?![\p{L}])""")
    private val SEND_WORD = Regex("""(?iu)(?<![\p{L}])(?:send|share|message|text)(?![\p{L}])""")

    /** The steps [task] asks for (empty for a price table or research: they have their own checks). */
    @JvmStatic
    fun wanted(task: String?): List<StepLedger.Wanted> {
        val t = task?.trim().orEmpty()
        if (t.isEmpty()) return emptyList()
        if (MailTask.applies(t)) return MailTask.wanted(t)
        if (PriceTable.wanted(t)) return emptyList()
        val found = mutableListOf<Pair<Int, StepLedger.Wanted>>()
        SMS_WORD.find(t)?.let { found += it.range.first to StepLedger.Wanted(SMS, "Sent the SMS.", "SMS not sent") }
        val shot = SHOT_WORD.find(t)
        val wa = WA_WORD.find(t)
        if (shot != null && wa != null) found += shot.range.first to StepLedger.Wanted(SCREENSHOT, "Sent the screenshot on WhatsApp.", "Screenshot not sent")
        if (wa != null && (shot == null || Regex("""(?iu)whats ?app\s+(?:message|text)|message\b.{0,40}whats ?app""").containsMatchIn(t)) &&
            SEND_WORD.containsMatchIn(t)) found += wa.range.first to StepLedger.Wanted(WHATSAPP, "Sent the WhatsApp message.", "WhatsApp message not sent")
        CALL_WORD.find(t)?.let { found += it.range.first to StepLedger.Wanted(CALL, "Placed the call.", "Call not placed") }
        NOTE_WORD.find(t)?.let { found += it.range.first to StepLedger.Wanted(NOTE, "Saved the note.", "Note not saved") }
        return found.sortedBy { it.first }.map { it.second }
    }

    /** A task is multi-step when it asks for two or more of these steps. */
    @JvmStatic
    fun multi(task: String?): Boolean = wanted(task).size >= 2
}
