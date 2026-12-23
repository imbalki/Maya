package app.maya.lite

/**
 * AG-1, AP-1, r35 (owner, Dec 23: "why can't it ask the user how it wants to do it, with options to choose"): Maya asks
 * only when it truly can't decide. A field a task needs that the user didn't give (the mail's address, subject or words;
 * the note's title when the note has nothing else) is a gap: one question each, before anything happens on the phone,
 * with 2 to 4 suggested answers (never a made-up address) and the card's own "Something else…" for the user's words.
 * The answer becomes that field ([UserAsk.taskWithField], [TaskSplit.withAnswer]). A mail whose words the user only
 * described ("about the meeting") is the model's to write, so it isn't asked.
 * Pure, for JVM tests (no regex with a brace: Android's ICU regex, RegexIcuTest).
 */
object TaskGaps {
    const val TO = "to"
    const val SUBJECT = "subject"
    const val BODY = "body"
    const val TITLE = "title"

    const val Q_TO = UserAsk.MAIL_TO
    const val Q_SUBJECT = "What should the mail's subject be?"
    const val Q_BODY = "What should the mail say?"
    const val Q_TITLE = "What should the note's title be?"

    /**
     * r35 (gallery mail): the subject answer that means "send it without a subject". A mail that carries a gallery
     * picture offers it beside the suggestions; picked, the subject is left empty (the card's Skip does the same).
     */
    const val NO_SUBJECT = "No subject"

    /** Did the user pick [NO_SUBJECT]? */
    @JvmStatic
    fun noSubject(answer: String?): Boolean = answer?.trim()?.trimEnd('.')?.equals(NO_SUBJECT, ignoreCase = true) == true

    /** Suggestions when nothing in the task gives one. */
    val SUBJECTS = listOf("Quick update", "Hello", "Following up")
    val BODIES = listOf("Hi, just checking in.", "Please see the subject line.", "Thanks!")
    val TITLES = listOf("Quick note", "To do", "Reminder")

    /** The words say what the mail is about, so the model can write it. */
    private val ABOUT = Regex("""(?iu)(?<![\p{L}])(?:about|regarding|saying|telling|asking|explaining|that\s+says|to\s+say|re:)(?![\p{L}])""")
    private val COMPOSE = Regex("""(?iu)(?<![\p{L}])(?:write|compose|draft)(?![\p{L}])""")
    /** Words of the task's own fields or steps: what follows the address isn't the mail's words then. */
    private val FIELD_WORDS = Regex("""(?iu)(?<![\p{L}])(?:subject|body|text|content|message|words|title|then|screen\s?shot|whats\s?app|keep|call|sms)(?![\p{L}])""")
    private val ADDR = Regex("""[\w.+\-]+@[\w\-]+(?:\.[\w\-]+)+""")

    /** Does [task] have Maya write a mail (send one, or write, compose or draft one)? */
    @JvmStatic
    fun mailWritten(task: String?): Boolean =
        MailTask.applies(task) && (MailTask.wantsSend(task) || COMPOSE.containsMatchIn(UserAsk.withoutAnswers(task)))

    /** The user said in words what the mail is about (the model writes it): no subject or words are asked. */
    @JvmStatic
    fun described(task: String?): Boolean = ABOUT.containsMatchIn(UserAsk.withoutAnswers(task))

    /** A short title from [words]: their first sentence, at most 6 words, first letter capital; null when too short. */
    @JvmStatic
    fun titleFrom(words: String?): String? {
        val first = words.orEmpty().trim().split(Regex("""[.!?\n]""")).firstOrNull { it.isNotBlank() }?.trim() ?: return null
        val w = first.split(Regex("""\s+""")).filter { it.isNotEmpty() }.take(6)
        if (w.isEmpty()) return null
        val t = w.joinToString(" ").trim(',', ';', ':', '-', ' ')
        if (t.length < 2) return null
        return t.replaceFirstChar { it.uppercaseChar() }
    }

    private fun pick(first: List<String?>, rest: List<String>): List<String> {
        val out = mutableListOf<String>()
        for (o in first.filterNotNull() + rest) {
            val t = o.trim()
            if (t.isNotEmpty() && out.none { it.equals(t, ignoreCase = true) }) out += t
            if (out.size >= 3) break
        }
        return out
    }

    /** The subject's suggested answers: a title from the mail's words, then plain ones (3). */
    @JvmStatic
    fun subjectOptions(body: String?): List<String> = pick(listOf(titleFrom(body)), SUBJECTS)

    /** The words' suggested answers: what the task says after the address, then plain ones (3). */
    @JvmStatic
    fun bodyOptions(task: String?): List<String> = pick(listOf(leftover(task)), BODIES)

    /** The note title's suggested answers (3). */
    @JvmStatic
    fun titleOptions(text: String?): List<String> = pick(listOf(titleFrom(text)), TITLES)

    /** What the task says after the mail's address (": hello there" → "Hello there"), when it is a few words. */
    @JvmStatic
    fun leftover(task: String?): String? {
        val t = UserAsk.withoutAnswers(task)
        val m = ADDR.find(t) ?: return null
        val rest = t.substring(m.range.last + 1).trim().trimStart(':', ',', '-', ' ').trim().trimEnd('.')
        if (rest.split(Regex("""\s+""")).count { it.isNotEmpty() } < 2 || rest.length > 120 || FIELD_WORDS.containsMatchIn(rest)) return null
        return rest.replaceFirstChar { it.uppercaseChar() }
    }

    /**
     * r35 (gallery mail): a mail that carries a gallery picture's subject answers: a title from its words, "Photo" or
     * "Screenshot" for the picture, then [NO_SUBJECT] (3 at most).
     */
    @JvmStatic
    fun pictureSubjectOptions(body: String?, picture: GalleryPick.Want): List<String> {
        val shot = picture.kind == GalleryPick.Kind.LATEST_SCREENSHOT || picture.screenshot
        return pick(listOf(titleFrom(body), if (shot) "Screenshot" else "Photo", NO_SUBJECT), emptyList())
    }

    /**
     * The gaps of a mail of [to], [subject], [body] in [task]: the address, then the subject, then the words. r35: a
     * mail that carries a gallery picture ([picture]) needs no words (the picture is what it sends), and its subject
     * question offers the picture's own answers and "No subject"; the subject is asked once, here only.
     */
    private fun mailGaps(task: String?, to: String?, subject: String?, body: String?, picture: GalleryPick.Want? = null): List<Planner.Gap> {
        val out = mutableListOf<Planner.Gap>()
        if (to.isNullOrBlank()) out += Planner.Gap(TO, Q_TO, emptyList())
        val free = described(task)
        val noSubject = subject.isNullOrBlank()
        val noBody = body.isNullOrBlank()
        if (picture != null) {
            if (noSubject && (!noBody || !free)) out += Planner.Gap(SUBJECT, Q_SUBJECT, pictureSubjectOptions(body, picture))
            return out
        }
        if (noSubject && (!noBody || !free)) out += Planner.Gap(SUBJECT, Q_SUBJECT, subjectOptions(body))
        if (noBody && (!noSubject || !free)) out += Planner.Gap(BODY, Q_BODY, bodyOptions(task))
        return out
    }

    /** A one-step mail task's gaps (the task's words, [MailTask]'s readers); none when it writes no mail. */
    @JvmStatic
    fun mail(task: String?): List<Planner.Gap> {
        if (!mailWritten(task)) return emptyList()
        return mailGaps(task, MailTask.address(task), MailTask.subject(task), MailTask.body(task), MailTask.attach(task))
    }

    /**
     * A split task's gaps, from its steps' fields and the user's answers so far: the mail's (to, subject, words), then
     * the title of a Keep note with nothing else in it (no words, no picture).
     */
    @JvmStatic
    fun split(task: String?, s: TaskSplit.Split): List<Planner.Gap> {
        val out = mutableListOf<Planner.Gap>()
        s.steps.firstOrNull { it.action == TaskSplit.Action.COMPOSE_MAIL }?.let { c ->
            val f = c.fields
            out += mailGaps(task, UserAsk.fieldIn(task, TO) ?: f.to, UserAsk.fieldIn(task, SUBJECT) ?: f.subject,
                UserAsk.fieldIn(task, BODY) ?: f.body, GalleryPick.parseWant(f.attach))
        }
        s.steps.firstOrNull { it.action == TaskSplit.Action.KEEP_NOTE && it.fields.title.isBlank() && it.fields.text.isBlank() && it.fields.pictureRef.isBlank() }
            ?.let { if (UserAsk.fieldIn(task, TITLE) == null) out += Planner.Gap(TITLE, Q_TITLE, titleOptions(null)) }
        return out
    }

}
