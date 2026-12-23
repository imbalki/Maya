package app.maya.lite


/**
 * AG-1, r28 (root cause after 25 phone rounds: a multi-part task was done right, then its main sequence was started
 * again, pictures went twice and the summary was wrong): the task's parts as a live checklist that the model sees at the
 * top of every request.
 *
 * - Built once a run from the parts the task asks for ([TaskSteps.wanted]: one part per outcome the user can see, such
 *   as "the mail written", "the picture sent to big friend on WhatsApp", "the Keep note saved", "the mail sent") and the
 *   planner's steps (those that match no part are shown as other plan steps).
 * - Each part is [State.PENDING], [State.DONE], [State.FAILED] or [State.UNSURE], with proof words. A part becomes DONE
 *   only from what Maya saw on the phone ([mark] is called from Maya's own checks, never from the model's words).
 * - [block]: what the model reads ("Done: … / Still to do: … / Do not redo done parts.").
 * - [refusal]: the answer when the model asks again for a part that is done ("Already done: … Go on with: …").
 * - [summary]: the run's final lines, one a part.
 *
 * Pure, for JVM tests.
 */
class TaskChecklist private constructor(val parts: List<Part>, val extras: List<String>) {
    enum class State { PENDING, DONE, FAILED, UNSURE }

    /** One outcome the task asks for. [todo]: what the model is told to do; [doneText]/[notText]: the summary's words. */
    class Part(val key: String, val todo: String, val doneText: String, val notText: String) {
        var state: State = State.PENDING
            internal set
        var proof: String = ""
            internal set

        /** No more tries in this run (failed twice, or stopped). */
        var final: Boolean = false
            internal set

        /** Still worth doing: not done, not unconfirmed, not given up. */
        val open: Boolean get() = state == State.PENDING || (state == State.FAILED && !final)
    }

    fun isEmpty(): Boolean = parts.isEmpty()

    fun part(key: String): Part? = parts.firstOrNull { it.key == key }

    /**
     * Records what Maya saw for the part [key]. A part that is done stays done; an unconfirmed one isn't turned into a
     * failure by a later look (it may have gone), unless [answer]: the user said it didn't work. True when the part
     * changed.
     */
    @JvmOverloads
    fun mark(key: String, state: State, proof: String = "", final: Boolean = false, answer: Boolean = false): Boolean {
        val p = part(key) ?: return false
        if (p.state == State.DONE) return false
        if (p.state == State.UNSURE && !answer && (state == State.FAILED || state == State.PENDING)) return false
        val changed = p.state != state || p.proof != proof || p.final != final
        p.state = state
        p.proof = proof.trim()
        p.final = final && state == State.FAILED
        return changed
    }

    /** Every part is done (false for an empty checklist). */
    fun allDone(): Boolean = parts.isNotEmpty() && parts.all { it.state == State.DONE }

    /** The next part still worth doing, in the task's order, or null. */
    fun next(): Part? = parts.firstOrNull { it.open }

    /** The parts still worth doing. */
    fun left(): List<Part> = parts.filter { it.open }

    /** What the model reads at the top of every request ("" for an empty checklist). */
    fun block(): String {
        if (parts.isEmpty()) return ""
        val b = StringBuilder(HEAD)
        val done = parts.filter { it.state == State.DONE }
        val unsure = parts.filter { it.state == State.UNSURE }
        val failed = parts.filter { it.state == State.FAILED && it.final }
        val left = left()
        if (done.isNotEmpty()) b.append("\nDone (never do these again): ").append(done.joinToString("; ") { it.todo + proofOf(it) })
        if (unsure.isNotEmpty()) b.append("\nTried, not confirmed (don't repeat): ").append(unsure.joinToString("; ") { it.todo + proofOf(it) })
        if (failed.isNotEmpty()) b.append("\nGiven up (don't try again): ").append(failed.joinToString("; ") { it.todo + proofOf(it) })
        if (left.isNotEmpty()) {
            b.append("\nStill to do, in this order: ").append(left.joinToString("; ") { it.todo + if (it.state == State.FAILED) " (failed once: try another way)" else "" })
            b.append("\nNext: ").append(left.first().todo).append('.')
        } else b.append("\nNothing is left of these parts: use done.")
        if (extras.isNotEmpty() && left.isNotEmpty()) b.append("\nOther plan steps (each once, only if not done yet): ").append(extras.joinToString("; "))
        b.append("\nDo not redo done parts. Maya checks each part on the phone itself.")
        return b.toString()
    }

    private fun proofOf(p: Part): String = StepLedger.tidyWhy(p.proof).let { if (it.isBlank()) "" else " [" + LitePrompt.cut(it, 80) + "]" }

    /** The answer when the model asks again for the part [key] that is done; null when it isn't done. */
    fun refusal(key: String): String? {
        val p = part(key) ?: return null
        if (p.state != State.DONE) return null
        return ALREADY + " " + p.doneText.trimEnd('.') + ". " + goOn()
    }

    /** "Go on with: <next part>." or, with nothing left, "Every part is done: use done." */
    fun goOn(): String = next()?.let { "Go on with: " + it.todo + "." } ?: ALL_DONE

    /**
     * The run's final lines: each part done (with [all]), unconfirmed, failed or not done. The words are those of
     * [StepLedger.report], so the summary reads the same whatever path ended the run.
     */
    fun summary(all: Boolean): List<String> = parts.mapNotNull { p ->
        when (p.state) {
            State.DONE -> if (all) "\u2713 " + p.doneText else null
            // r32 (run 27: page text trailed the summary): a reason is one plain line, never screen text
            State.UNSURE -> StepLedger.tidyWhy(p.proof).let { w -> "? " + p.notText + ": it may have gone, but Maya couldn't confirm it" + (if (w.isBlank()) "." else " (" + w.trimEnd('.') + ").") }
            State.FAILED -> "\u2717 " + p.notText + ": " + StepLedger.tidyWhy(p.proof).ifBlank { "it didn't work" }.trimEnd('.') + "."
            State.PENDING -> "\u2717 " + p.notText + ": " + StepLedger.NOT_TRIED + "."
        }
    }

    /** The model said done with parts left: what it is told (once). */
    fun notFinished(): String {
        val left = left()
        val done = parts.filter { it.state == State.DONE }
        return "Not finished: still to do: " + left.joinToString("; ") { it.todo } + "." +
            (if (done.isEmpty()) "" else " Already done (don't redo): " + done.joinToString("; ") { it.todo } + ".") +
            " Do the next part, or use done and say why you can't."
    }

    companion object {
        const val HEAD = "Task checklist (from Maya's own checks on the phone, never from your words):"
        const val ALREADY = "Already done:"
        const val ALL_DONE = "Every part of the task is done: use done."

        /**
         * The checklist for [task]: one part for each of [wanted] (in the task's order), and the [planSteps] that match
         * no part as other plan steps (at most [MAX_EXTRAS]).
         */
        @JvmStatic
        fun build(task: String, wanted: List<StepLedger.Wanted>, planSteps: List<String> = emptyList()): TaskChecklist {
            val parts = wanted.distinctBy { it.key }.map { Part(it.key, todo(it.key, task), it.doneText, it.notText) }
            val keys = parts.map { it.key }.toSet()
            val extras = if (parts.isEmpty()) emptyList() else planSteps.map { it.trim() }.filter { it.isNotEmpty() && partOfStep(it, keys) == null }
                .map { LitePrompt.cut(it, 80) }.take(MAX_EXTRAS)
            return TaskChecklist(parts, extras)
        }

        const val MAX_EXTRAS = 4

        /**
         * r34: the checklist of a split task: one part for each of the split's steps ([TaskSplit.parts]: its key, what
         * the model is told, the summary's words), never parts read from the task's words.
         */
        @JvmStatic
        fun ofSplit(parts: List<TaskSplit.PartSpec>): TaskChecklist =
            TaskChecklist(parts.distinctBy { it.key }.map { Part(it.key, it.todo, it.wanted.doneText, it.wanted.notText) }, emptyList())

        /** What is still to do for a part, in the model's words (with the action that does it). */
        @JvmStatic
        fun todo(key: String, task: String): String {
            val to = MailTask.address(task) ?: "the address the user typed"
            val name = MailTask.keepTitle(task)
            val who = MailTask.whatsAppContact(task) ?: StoreResearch.contact(task) ?: "the contact"
            val two = MailTask.shots(task).size >= 2
            return when (key) {
                MailTask.K_COMPOSE -> "the mail to $to written in Gmail with its subject and words (compose_mail)"
                MailTask.K_REGION -> "the screenshot of only " + MailTask.cropItems(task).ifEmpty { listOf("To", "Subject") }.joinToString(" and ") +
                    (name?.let { ", named $it" } ?: "") + " (screenshot_region)"
                MailTask.K_FULL -> "the screenshot of the whole mail with its words, named " + MailTask.shotName(task, MailTask.FULL) + " (screenshot)"
                MailTask.K_WHATSAPP -> if (two) "the picture " + MailTask.shotName(task, MailTask.shotFor(task, MailTask.WHATSAPP) ?: MailTask.REGION) +
                    " sent to $who on WhatsApp (send_screenshot with \"file\")" else "that picture sent to $who on WhatsApp (send_screenshot with \"file\")"
                MailTask.K_KEEP -> "the Keep note" + (name?.let { " \"$it\"" } ?: "") + (if (two) " saved with the picture " +
                    MailTask.shotName(task, MailTask.shotFor(task, MailTask.KEEP_NOTE) ?: MailTask.REGION) else " saved with that picture") + " (keep_note)"
                MailTask.K_SEND -> "the mail sent from Gmail (send_mail, last)"
                MailTask.K_ATTACH -> (MailTask.attach(task)?.said ?: "the picture from your gallery") + " picked (Maya's own step)"
                TaskSteps.SMS -> "the SMS sent (send_sms)"
                TaskSteps.WHATSAPP -> "the WhatsApp message sent (whatsapp)"
                TaskSteps.CALL -> "the call placed (call)"
                TaskSteps.SCREENSHOT -> "the screenshot sent on WhatsApp (send_screenshot)"
                TaskSteps.NOTE -> "the note saved (keep_note)"
                else -> key
            }
        }

        /** The part a planner step is about (one of [keys]), or null. */
        @JvmStatic
        fun partOfStep(step: String, keys: Set<String>): String? {
            val s = step.lowercase()
            fun has(vararg w: String) = w.any { s.contains(it) }
            val guess = when {
                has("send_mail", "send the mail", "send the e-mail", "send the email", "press send in gmail", "send in gmail") -> listOf(MailTask.K_SEND)
                has("compose", "write the mail", "write a mail", "new mail", "draft") -> listOf(MailTask.K_COMPOSE)
                has("screenshot_region", "crop", "part of the screen", "to and subject", "to address and subject") -> listOf(MailTask.K_REGION)
                // r32: the picture of the whole mail with its words
                has("screenshot", "picture") && has("whole mail", "full mail", "its words", "its content", "showing its") &&
                    !has("whatsapp", "keep") -> listOf(MailTask.K_FULL)
                has("keep") -> listOf(MailTask.K_KEEP, TaskSteps.NOTE)
                has("send_screenshot", "screenshot") && has("whatsapp") -> listOf(MailTask.K_WHATSAPP, TaskSteps.SCREENSHOT)
                has("whatsapp") -> listOf(MailTask.K_WHATSAPP, TaskSteps.WHATSAPP, TaskSteps.SCREENSHOT)
                has("send_sms", "sms", "text message") -> listOf(TaskSteps.SMS)
                has("call", "dial") -> listOf(TaskSteps.CALL)
                has("note") -> listOf(TaskSteps.NOTE, MailTask.K_KEEP)
                else -> emptyList()
            }
            return guess.firstOrNull { it in keys }
        }

        /**
         * The checklist part a ledger step belongs to: a mail task's steps are its parts; elsewhere a Keep note by its
         * title is the note, and a picture to a contact is the screenshot sent.
         */
        @JvmStatic
        fun partKeyOf(ledgerKey: String): String = when {
            ledgerKey.startsWith("keep:") -> TaskSteps.NOTE
            ledgerKey.startsWith("share:") -> TaskSteps.SCREENSHOT
            else -> ledgerKey
        }

        private val ASKS_MORE = Regex(
            """(?iu)(?<![\p{L}])(?:what|which|how much|how many|tell me|find|search|look up|compare|prices?|cheapest|weather|battery|news|""" +
                """read|summari[sz]e|list|show me|check)(?![\p{L}])""",
        )

        /**
         * Does the checklist hold every part of [task]? True when the task asks only for steps it lists (no question,
         * search or reading besides). Then the run ends as soon as every part is done.
         */
        @JvmStatic
        fun covers(task: String?): Boolean {
            val t = task?.trim().orEmpty()
            if (t.isEmpty() || PriceTable.wanted(t)) return false
            if (TaskSteps.wanted(t).size < 2) return false
            // (quoted words are the message's own; any other word that asks for more keeps the model's own done)
            val plain = t.replace(Regex("""(?s)["\u201C].*?["\u201D]"""), " ")
            return !ASKS_MORE.containsMatchIn(plain)
        }
    }
}
