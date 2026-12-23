package app.maya.approvals

/**
 * AP-1, r35 (owner, Dec 23: "the options cards are not legible … share them in vertical bullet points to select and a
 * final text field with option to write their own"): what Maya's question card shows, the same on every surface (the
 * overlay on the real screen, the bubble's panel, the chat screen, the notification).
 * - One answer per full-width row, one under another, a round bullet before each, large text that wraps (never cut
 *   short).
 * - The card's own Skip when no answer of the question skips by itself ([CardButtons.extraSkip]).
 * - Last, "Something else…": a text field and Send for the user's own words. Typed words go back to the task exactly
 *   like a picked answer ("ANSWER (typed by the user): …").
 * - An approval about a contact (This time / Always / Never / Not now) keeps its answers, in the same rows.
 * - Every row has a stable view id ([ID_OPTION] + number, [ID_SKIP], [ID_OTHER], [ID_OTHER_TEXT], [ID_OTHER_SEND]…), so
 *   a tester over adb finds it by resource-id (app.maya:id/maya_ask_option_1).
 * Pure, so it is unit-tested; the views are AskRows'.
 */
object AskCard {
    /** The last row's words: the user types their own answer. */
    const val OTHER = "Something else\u2026"

    /** The last row's words on a question with no answers of its own (only the user's words will do). */
    const val TYPE_ONLY = "Type your answer\u2026"

    /** The text field's hint. */
    const val OTHER_HINT = "Type your answer here"

    /** The Send button under the text field. */
    const val SEND = "Send"

    /** Answers' text size (sp): large enough to read at a glance (at least 16). */
    const val TEXT_SP = 17f

    /** The question's text size on the overlay and the chat card (sp). */
    const val QUESTION_SP = 18f

    /** A row's least height (dp): an easy target for a thumb. */
    const val ROW_MIN_DP = 52

    /** At most this many answers of the question's own (the card's Skip and "Something else…" come on top). */
    const val MAX_OPTIONS = 6

    // the views' ids, as res/values/ask_ids.xml names them (a tester's resource-id is "app.maya:id/" + one of these)
    const val ID_QUESTION = "maya_ask_question"
    const val ID_OPTION = "maya_ask_option_"
    const val ID_SKIP = "maya_ask_skip"
    const val ID_OTHER = "maya_ask_other"
    const val ID_OTHER_TEXT = "maya_ask_other_text"
    const val ID_OTHER_SEND = "maya_ask_other_send"
    const val ID_ALLOW_ONCE = "maya_ask_allow_once"
    const val ID_THIS_TIME = "maya_ask_this_time"
    const val ID_ALWAYS = "maya_ask_always"
    const val ID_NEVER = "maya_ask_never"
    const val ID_NOT_NOW = "maya_ask_not_now"

    enum class Kind { OPTION, SKIP, OTHER, ALLOW_ONCE, ALWAYS, NEVER, NOT_NOW }

    /** One row: its words, its view id's name, what a tap on it does. */
    data class Row(val label: String, val id: String, val kind: Kind)

    private val OTHER_LIKE = Regex(
        "(?i)^(other|others|something else|anything else|none of (these|them|the above)|i'?ll type( it)?|type (it|my own( answer)?|your own( answer)?)|" +
            "other \\(type( it)?\\)|my own( answer)?|write my own|let me type( it)?)[.\u2026!]*$",
    )

    /** Is [o] an answer that only means "I'll type my own" (the card's last row stands for it)? */
    @JvmStatic
    fun otherLike(o: String?): Boolean = o != null && OTHER_LIKE.matches(o.trim())

    /** The question's own answers as rows show them: trimmed, no repeats, none that means "I'll type it", at most [MAX_OPTIONS]. */
    @JvmStatic
    fun answers(options: List<String>?): List<String> {
        val out = mutableListOf<String>()
        for (o in options.orEmpty()) {
            val t = o.replace(Regex("\\s+"), " ").trim()
            if (t.isEmpty() || otherLike(t) || out.any { it.equals(t, ignoreCase = true) }) continue
            out += t
            if (out.size >= MAX_OPTIONS) break
        }
        return out
    }

    /**
     * A question's rows: its answers (numbered ids from 1), the card's Skip when none of them skips ([skip]: its
     * words), then "Something else…" ([TYPE_ONLY] when the question has no answers of its own).
     */
    @JvmStatic
    fun rows(options: List<String>?, skip: String = "Skip"): List<Row> {
        val a = answers(options)
        val out = a.mapIndexed { i, o -> Row(o, ID_OPTION + (i + 1), Kind.OPTION) }.toMutableList()
        if (CardButtons.extraSkip(a)) out += Row(skip, ID_SKIP, Kind.SKIP)
        out += Row(if (a.isEmpty()) TYPE_ONLY else OTHER, ID_OTHER, Kind.OTHER)
        return out
    }

    /** AP-6: an approval's rows, the same answers as before (with a contact: This time, Always, Never, Not now). */
    @JvmStatic
    fun approvalRows(contact: String?): List<Row> = ApprovalAlertState.approvalAnswers(contact).map { w ->
        when (w) {
            ApprovalAlertState.ALLOW_ONCE -> Row(w, ID_ALLOW_ONCE, Kind.ALLOW_ONCE)
            ApprovalAlertState.THIS_TIME -> Row(w, ID_THIS_TIME, Kind.ALLOW_ONCE)
            ApprovalAlertState.NEVER -> Row(w, ID_NEVER, Kind.NEVER)
            ApprovalAlertState.NOT_NOW -> Row(w, ID_NOT_NOW, Kind.NOT_NOW)
            else -> Row(w, ID_ALWAYS, Kind.ALWAYS)
        }
    }

    /** The most the user's own answer keeps. */
    const val MAX_TYPED = 300

    /** The user's typed answer as it goes back to the task: one line, trimmed, at most [MAX_TYPED]; null when empty. */
    @JvmStatic
    fun typed(text: CharSequence?): String? {
        val t = text?.toString().orEmpty().replace(Regex("\\s+"), " ").trim()
        return if (t.isEmpty()) null else t.take(MAX_TYPED).trim()
    }

    /** The answers the notification offers: the first two answers, then "Something else…" (a reply box). */
    @JvmStatic
    fun noticeAnswers(options: List<String>?): List<String> = answers(options).take(2)
}
