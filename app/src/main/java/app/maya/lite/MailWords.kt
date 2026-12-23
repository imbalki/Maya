package app.maya.lite

/**
 * AG-1, r36 item 2 (phone run 29: the planner's split was cut off twice, the task went to the model's free loop, which
 * shared the To+subject crop before sending, never kept the draft and lost the mail): when the planner's split can't
 * be used, a mail task to an address the user typed is read from the user's words by Maya itself, one clause at a
 * time, into the same structured steps the planner gives ([TaskSplit.Split]); the split's checks ([TaskSplit.validate])
 * and route ([TaskSplit.Route.MAIL]) then decide, exactly as for the planner's split, and Maya's own mail run does it
 * (send-first by default, LeaveOrder).
 *
 * Sentence-bounded: each value ends where its clause ends (a full stop, a semicolon, "then", or ", and"/"and" before
 * the next step's verb), so a mail's words never run on into the next step's instructions (run 28's word rules took
 * "body second test on the way. Take a screenshot …" whole). Quoted words are the user's own, whatever they say. Null
 * when a clause asks for something Maya's own mail run doesn't do (an SMS, a call, a typed WhatsApp text…).
 *
 * Pure, for JVM tests (no regex with a brace: Android's ICU regex, RegexIcuTest).
 */
object MailWords {
    private val ADDR = Regex("""[\w.+\-]+@[\w\-]+(?:\.[\w\-]+)+""")
    private val QUOTED = Regex("""["\u201C]([^"\u201C\u201D]*)["\u201D]""")

    /** Where one clause ends and the next begins. */
    private val BREAK = Regex(
        """(?iu)[.!?;]+\s+|[.!?;]+$|,?\s+(?:and\s+|aur\s+)?(?:then|phir|fir|uske\s+baad)\s+|,\s*(?:and\s+)?(?=(?:also\s+)?(?:send|share|save|put|post|forward|keep|take|create|make|""" +
            """add|mail|e-?mail|finally|after|before)(?![\p{L}]))|\s+and\s+(?=(?:also\s+)?(?:send|share|save|put|post|forward|take|create|make|add)(?![\p{L}]))""",
    )

    private val MAIL_WORD = Regex("""(?iu)(?<![\p{L}])(?:e-?mails?|mails?|gmail)(?![\p{L}])""")
    private val WHATSAPP = Regex("""(?iu)(?<![\p{L}])whats ?app(?![\p{L}])""")
    private val KEEP = Regex("""(?iu)(?<![\p{L}])(?:google\s+keep|keep\s+notes?|keep)(?![\p{L}])""")
    private val SHOT = Regex("""(?iu)(?<![\p{L}])(?:screen\s?shots?|snapshot|crop)(?![\p{L}])""")
    private val OTHER = Regex(
        """(?iu)(?<![\p{L}])(?:sms|text\s+message|call|dial|ring|telegram|signal|slack|instagram|facebook|twitter|calendar|remind\w*|alarm|""" +
            """cc|bcc|schedule\w*|reply|forward)(?![\p{L}])""",
    )
    private val ONLY = Regex("""(?iu)(?<![\p{L}])only(?![\p{L}])""")
    private val FULL = Regex(
        """(?iu)(?<![\p{L}])(?:content|contents|body|whole|full|entire|complete|showing|with\s+(?:its|the)\s+(?:text|words|message))(?![\p{L}])""",
    )

    /** "send the mail", "then send it", "mail it": the mail's Send, a clause of its own. */
    private val SEND_CLAUSE = Regex(
        """(?iu)^(?:and\s+|then\s+|also\s+|finally\s+|now\s+|please\s+)*(?:send|press\s+send|hit\s+send|mail)\s*(?:the\s+|this\s+|that\s+|my\s+)?(?:e-?mail|mail|it|message)?\s*""" +
            """(?:now|too|as\s+well|after\s+that|afterwards|at\s+the\s+end|last|finally)?$""",
    )

    private val SUBJECT = Regex(
        """(?iu)(?<![\p{L}])subject(?:\s+line)?(?:\s+as|\s+is|\s+of|\s*:)?\s+(.+?)(?=\s*,?\s+(?:and\s+|with\s+|aur\s+)+(?:the\s+|a\s+)?(?:text|body|content|message|words|saying)(?![\p{L}])|$)""",
    )
    private val BODY = Regex("""(?iu)(?<![\p{L}])(?:body|text|content|message|words|saying)(?:\s+as|\s+is|\s+of)?\s*:?\s+(.+)$""")
    private val SHOT_OF = Regex("""(?iu)(?<![\p{L}])(?:screen\s?shot|snapshot|crop)s?\s+(?:of\s+)?(.+)$""")
    private val SHARE_TAIL = Regex(
        """(?iu)\s+(?:and\s+)?(?:send|share|post|save|put|keep|in|into|to|on|via)\s+(?:it\s+|that\s+|them\s+)?(?:(?:in|into|to|on|via)\s+)?(?:a\s+|the\s+|my\s+)?""" +
            """(?:google\s+keep|keep|whats ?app|big\s+friend)(?![\p{L}]).*$""",
    )
    private val CONTACT_ON = Regex("""(?iu)(?<![\p{L}])(?:to|with)\s+(.+?)\s+(?:on|via|in|through|using|over)\s+whats ?app(?![\p{L}])""")
    private val CONTACT_AFTER = Regex("""(?iu)whats ?app\s+(?:it\s+|that\s+|this\s+|them\s+)?(?:to\s+)?(.+?)$""")
    private val TITLE = Regex("""(?iu)(?<![\p{L}])(?:titled|named|called|title|with\s+the\s+title)\s*:?\s+(.+?)$""")

    /** The user's [task] (Maya's question answers aside) cut into clauses, each with its quoted words as typed. */
    private fun clauses(task: String): List<String> {
        val quotes = mutableListOf<String>()
        val masked = QUOTED.replace(task) { m ->
            quotes += m.value
            "\u0001" + (quotes.size - 1) + "\u0002"
        }
        val back = Regex("""\u0001(\d+)\u0002""")
        return BREAK.split(masked).map { c -> back.replace(c) { m -> quotes[m.groupValues[1].toInt()] }.trim().trim(',').trim() }
            .filter { it.isNotEmpty() }
    }

    /** [v] without its quotes and end stops; "" when nothing is left. */
    private fun clean(v: String?): String = v.orEmpty().trim().trimEnd('.', ',', ';', ':', '!').trim()
        .let { if (it.length >= 2 && (it.first() == '"' || it.first() == '\u201C') && (it.last() == '"' || it.last() == '\u201D')) it.substring(1, it.length - 1) else it }
        .trim()

    /**
     * The mail task [task] as structured steps, read clause by clause, or null when it isn't a mail to an address the
     * user typed, or a clause asks for a step Maya's own mail run doesn't do.
     */
    @JvmStatic
    fun split(task: String?): TaskSplit.Split? {
        val t = UserAsk.withoutAnswers(task).trim()
        if (t.isEmpty() || !MAIL_WORD.containsMatchIn(t)) return null
        val to = ADDR.find(t)?.value?.trimEnd('.') ?: return null
        val steps = mutableListOf<TaskSplit.Step>()
        var compose: TaskSplit.Step? = null
        var sends = false
        var lastShot: String? = null
        fun id() = "s" + (steps.size + 1)
        for (c in clauses(t)) {
            val plain = QUOTED.replace(c, " ")
            if (OTHER.containsMatchIn(plain)) return null
            val hasShot = SHOT.containsMatchIn(plain)
            val hasWa = WHATSAPP.containsMatchIn(plain)
            val hasKeep = KEEP.containsMatchIn(plain) && !Regex("""(?iu)(?<![\p{L}])keep\s+(?:it|the|this|that)\s+(?:mail|draft)""").containsMatchIn(plain)
            when {
                compose == null && (ADDR.containsMatchIn(c) || (MAIL_WORD.containsMatchIn(plain) && !hasShot && !hasWa && !hasKeep && !SEND_CLAUSE.matches(plain.trim()))) -> {
                    val subj = SUBJECT.find(c)?.groupValues?.get(1)
                    val after = SUBJECT.find(c)?.range?.last?.plus(1) ?: 0
                    val body = BODY.find(c, after.coerceAtMost(c.length))?.groupValues?.get(1)
                    val st = TaskSplit.Step(id(), "gmail", TaskSplit.Action.COMPOSE_MAIL,
                        TaskSplit.Fields(to = to, subject = clean(subj), body = clean(body)))
                    steps += st
                    compose = st
                    // ("send a mail to …", "mail … to x@y": the clause asks for Send too)
                    if (Regex("""(?iu)^(?:please\s+)?(?:send|mail|e-?mail)(?![\p{L}])""").containsMatchIn(plain.trim())) sends = true
                }
                SEND_CLAUSE.matches(plain.trim()) && !hasShot && !hasWa && !hasKeep -> sends = true
                hasShot || hasWa || hasKeep -> {
                    var shotHere: String? = null
                    if (hasShot) {
                        val target0 = SHOT_OF.find(c)?.groupValues?.get(1)?.let { SHARE_TAIL.replace(it, "") }
                        val target = clean(target0).removePrefix("only ").removePrefix("Only ").trim()
                            .let { if (Regex("""(?iu)^(?:it|this|that|them|lo|le|lena)$""").matches(it)) "" else it }
                        val crop = ONLY.containsMatchIn(plain) || (!FULL.containsMatchIn(plain) && TaskSplit.cropItems(target).isNotEmpty())
                        val st = TaskSplit.Step(id(), "gmail", if (crop) TaskSplit.Action.SCREENSHOT_CROP else TaskSplit.Action.SCREENSHOT_FULL,
                            TaskSplit.Fields(cropTarget = target.ifEmpty { if (crop) "" else "the mail" }), dependsOn = listOfNotNull(compose?.id))
                        steps += st
                        shotHere = st.id
                        lastShot = st.id
                    }
                    val pic = shotHere ?: lastShot
                    if (hasWa) {
                        val who = clean(CONTACT_ON.find(c)?.groupValues?.get(1) ?: CONTACT_AFTER.find(c)?.groupValues?.get(1))
                            .replace(Regex("""(?iu)^(?:it|that|this|them)\s+to\s+"""), "")
                        // (a text on WhatsApp, with no screenshot to send: not Maya's own mail run)
                        if (pic == null || who.isEmpty()) return null
                        steps += TaskSplit.Step(id(), "whatsapp", TaskSplit.Action.WHATSAPP_SEND_PICTURE,
                            TaskSplit.Fields(contact = who, pictureRef = pic), dependsOn = listOf(pic))
                    }
                    if (hasKeep) {
                        val title = clean(TITLE.find(c)?.groupValues?.get(1))
                        if (pic == null) return null
                        steps += TaskSplit.Step(id(), "keep", TaskSplit.Action.KEEP_NOTE,
                            TaskSplit.Fields(title = title, pictureRef = pic), dependsOn = listOf(pic))
                    }
                }
                // ("Open Gmail", "please"…: nothing to do of its own; a clause naming an app is checked by validate)
                else -> Unit
            }
        }
        val c = compose ?: return null
        if (!sends && MailTask.wantsSend(t)) sends = true
        if (sends) steps += TaskSplit.Step(id(), "gmail", TaskSplit.Action.SEND_MAIL, TaskSplit.Fields(), dependsOn = listOf(c.id))
        val send = steps.lastOrNull { it.action == TaskSplit.Action.SEND_MAIL }
        // the user's words that keep the mail back until the shares are done ("don't send until …")
        val order = if (send != null && MailTask.sharesFirst(t))
            steps.filter { it.action == TaskSplit.Action.WHATSAPP_SEND_PICTURE || it.action == TaskSplit.Action.KEEP_NOTE }
                .map { TaskSplit.Order(it.id, send.id, "the user's words") }
        else emptyList()
        return TaskSplit.Split(steps, order)
    }

    /**
     * The split [split] reads from [task] when it passes the split's own checks and is one mail run (Maya's own steps
     * from start to end); null otherwise.
     */
    @JvmStatic
    fun mailRun(task: String?): TaskSplit.Split? {
        val s = split(task) ?: return null
        if (TaskSplit.validate(task.orEmpty(), s).isNotEmpty()) return null
        return s.takeIf { TaskSplit.route(it) == TaskSplit.Route.MAIL }
    }
}
