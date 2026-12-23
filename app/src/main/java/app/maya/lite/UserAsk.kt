package app.maya.lite

/**
 * AP-1, phone test 23 (the typed task was cut off before its email address; Maya went looking for one in the Phone app
 * and a tap there dialled): a detail the task lacks (who it goes to, an address, a number, the words) is asked of the
 * user on Maya's question card, never searched for in Phone, Contacts or other apps. The pure parts. JVM tests in
 * PhoneTest23SafetyTest.
 */
object UserAsk {
    /** The card's buttons when the model gives none: the user types the detail, or skips it. */
    const val TYPE = "I'll type it"
    const val SKIP = "Skip it"

    /**
     * The card's options: the model's own (at most 6, no repeats). r35: none is fine: the card always ends with
     * "Something else…" for the user's own words, and adds its own Skip ([app.maya.approvals.AskCard.rows]).
     */
    @JvmStatic
    fun options(given: List<String>): List<String> = app.maya.approvals.AskCard.answers(given.map { it.trim().take(80) })

    /** The same question again, for the user's own words after they picked [TYPE]. */
    @JvmStatic
    fun typePrompt(question: String): String = question.trim().trimEnd('?', '.') + "? Type it in the chat box."

    /** Did the user pick [TYPE] (they want to type the detail)? */
    @JvmStatic
    fun wantsToType(answer: String?): Boolean = answer?.trim().equals(TYPE, ignoreCase = true)

    /** Did the user pick [SKIP]? */
    @JvmStatic
    fun skipped(answer: String?): Boolean = answer?.trim().equals(SKIP, ignoreCase = true)

    /**
     * The task with the user's own answer added on a line of its own, so Maya's checks (an address the user typed, a
     * contact the task names) see it. Written after a colon, so it never reads as an instruction of its own (a call).
     */
    @JvmStatic
    fun taskWith(task: String, answer: String): String = task.trimEnd() + "\n(The user's answer: " + answer.trim().take(200) + ")"

    /**
     * r35: the task with the user's answer for one of its fields ([field]: "to", "subject", "body", "title"), on a line
     * of its own, so Maya's readers ([fieldIn], MailTask) take it as that field's value.
     */
    @JvmStatic
    fun taskWithField(task: String, field: String, answer: String): String =
        task.trimEnd() + "\n(The user's answer, " + field + ": " + answer.replace(Regex("\\s+"), " ").trim().take(200) + ")"

    private val ANSWER_LINE = Regex("(?m)^\\(The user's answer(?:, ([a-z_]+))?: (.*)\\)[ \\t]*$")

    /** r35: the value the user gave for [field] on Maya's question card (the newest), or null. */
    @JvmStatic
    fun fieldIn(task: String?, field: String): String? =
        ANSWER_LINE.findAll(task.orEmpty()).filter { it.groupValues[1] == field }.lastOrNull()?.groupValues?.get(2)?.trim()?.takeIf { it.isNotEmpty() }

    /** r35: the task as the user typed it, without the answers Maya's questions added (for the word rules). */
    @JvmStatic
    fun withoutAnswers(task: String?): String = task.orEmpty().replace(ANSWER_LINE, "").trimEnd()

    /** What the model is told after the user's answer. */
    @JvmStatic
    fun answered(answer: String): String = "The user answered: \"" + answer.trim() + "\". Go on with it."

    /** What the model is told when the user didn't give the detail. */
    const val NO_ANSWER = "The user didn't give it. Don't guess it and don't look for it in other apps: use done and " +
        "say what is missing."

    /** A mail task with no address: Maya's own question before anything happens on the phone. */
    const val MAIL_TO = "Which email address should the mail go to?"

    /** The run's answer when the mail has no address after the question. */
    const val MAIL_NO_ADDRESS = "I didn't write the mail: your message has no email address, and I don't look for one " +
        "in your apps. Ask me again with the address."
}
