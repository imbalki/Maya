package app.maya.lite

/**
 * AG-1, AP-1, phone test 21 ("Open the Gmail app and write a mail to <address> with subject Test Maya and the text: …
 * Before sending, take a screenshot of only the To address and subject line, send that picture to big friend on
 * WhatsApp, and save it in Google Keep as a note titled test_mail-maya. Then send the mail."):
 *
 * - [applies]: the task writes a mail; the mail is opened in Gmail with Android's mailto: link ([mailUri]), its To,
 *   Subject and words filled in, and nothing is sent by that;
 * - [recipientTyped]: Maya writes only to an address the user typed in their own message (that counts as named);
 * - [before]/[pending]: what the task says to do before sending (the part screenshot, its WhatsApp send, the Keep
 *   note), in the task's order; Gmail's Send isn't pressed while one of them is left;
 * - [isGmailSend]: Gmail's Send button (its description "Send"): pressed only through Maya's send_mail, where Guard's
 *   card asks the user (CommitGuard treats it as an email send);
 * - [steps]: the plan's steps for such a task, in the task's order, Send last.
 * - r32 (phone run 27): each screenshot the task asks for is its own step ([REGION] the crop, [FULL] the whole mail
 *   with its words), each share is bound to its screenshot ([shotFor]); [ownOrder] is the fixed order of Maya's own
 *   mail run (send first by default, [sendFirst]); the mail comes back from Gmail's Drafts ([draftRow], [fields]),
 *   never from Recents.
 *
 * Pure, for JVM tests.
 */
object MailTask {
    const val GMAIL = "com.google.android.gm"
    const val KEEP = "com.google.android.keep"

    /** The steps a mail task may ask for before Send. */
    const val REGION = "region"
    const val WHATSAPP = "whatsapp"
    const val KEEP_NOTE = "keep"
    /** r32: a screenshot of the whole mail with its words (not a crop). */
    const val FULL = "full"

    private val MAIL = Regex("""(?iu)(?<![\p{L}])(?:e-?mails?|mails?|gmail)(?![\p{L}])""")
    private val WRITE = Regex("""(?iu)(?<![\p{L}])(?:write|send|compose|draft|reply|e-?mail)(?![\p{L}])""")
    private val ADDR = Regex("""[\w.+\-]+@[\w\-]+(?:\.[\w\-]+)+""")

    /** Does [task] write a mail? */
    @JvmStatic
    fun applies(task: String?): Boolean = TaskSplit.mailOf(task) != null || (!task.isNullOrBlank() && MAIL.containsMatchIn(task) &&
        (WRITE.containsMatchIn(task) || GalleryPick.wanted(task) != null))

    /**
     * r35: the gallery picture the mail attaches ("attach the latest photo from my gallery", "mail my last screenshot
     * to …"): the split's when one is active, else the task's words; null when it attaches none.
     */
    @JvmStatic
    fun attach(task: String?): GalleryPick.Want? {
        TaskSplit.mailOf(task)?.let { return it.attach }
        // (r35: the task as the user typed it: an answer to one of Maya's questions never names a picture)
        val t = UserAsk.withoutAnswers(task)
        if (t.isBlank() || !MAIL.containsMatchIn(t)) return null
        return GalleryPick.wanted(t)
    }

    /** r35: the words the mail's word rules read: the task without its gallery phrase ([GalleryPick.withoutAttach]). */
    private fun words(task: String): String = if (GalleryPick.wanted(task) != null) GalleryPick.withoutAttach(task) else task

    /** The first mail address the user typed in [task], or null. */
    @JvmStatic
    fun address(task: String?): String? = UserAsk.fieldIn(task, TaskGaps.TO)?.let { a -> ADDR.find(a)?.value?.trimEnd('.') }
        ?: TaskSplit.mailOf(task)?.let { f -> f.to.ifBlank { null } } ?: task?.let { ADDR.find(it)?.value?.trimEnd('.') }

    /** Is [to] an address the user typed in [task] (case doesn't matter)? Every address in [to] must be one. */
    @JvmStatic
    fun recipientTyped(task: String?, to: String?): Boolean {
        val typed = ADDR.findAll(task.orEmpty()).map { it.value.trimEnd('.').lowercase() }.toSet()
        val asked = ADDR.findAll(to.orEmpty()).map { it.value.trimEnd('.').lowercase() }.toList()
        return asked.isNotEmpty() && asked.all { it in typed }
    }

    private val SUBJECT = Regex(
        """(?i)\bsubject(?:\s+line)?(?:\s+as|\s+is|\s*:)?\s+["\u201C]?(.+?)["\u201D]?(?=\s+(?:and|with)\s+(?:the\s+)?(?:text|body|content|message|words)\b|[,;]\s|\.\s|\.?$)""",
    )
    private val BODY = Regex(
        """(?i)\b(?:text|body|content|message|words)(?:\s+as|\s+is)?\s*:?\s+["\u201C]?(.+?)["\u201D]?(?=\.\s+(?:before|then|after|and)\b|\.?\s*$)""",
    )

    /** The subject the task gives ("Test Maya"), or null. */
    @JvmStatic
    fun subject(task: String?): String? {
        // r35: the subject the user typed or picked on Maya's question card
        UserAsk.fieldIn(task, TaskGaps.SUBJECT)?.let { return it }
        // r34: a multi-step task's subject is the split's (never the word rule's)
        TaskSplit.mailOf(task)?.let { return it.subject.ifBlank { null } }
        return task?.let { SUBJECT.find(words(UserAsk.withoutAnswers(it)))?.groupValues?.get(1)?.trim()?.takeIf { s -> s.isNotEmpty() } }
    }

    /** The mail's words the task gives ("test test test test 21 on the way"), or null. */
    @JvmStatic
    fun body(task: String?): String? {
        // r34 (phone run 28: the words became the whole rest of the task): a multi-step task's words are the split's
        UserAsk.fieldIn(task, TaskGaps.BODY)?.let { return it }
        TaskSplit.mailOf(task)?.let { return it.body.ifBlank { null } }
        val t = task?.let { words(UserAsk.withoutAnswers(it)) } ?: return null
        val s = SUBJECT.find(t)
        val from = s?.range?.last?.plus(1) ?: 0
        return BODY.find(t, from.coerceAtMost(t.length))?.groupValues?.get(1)?.trim()?.trimEnd('.')?.takeIf { it.isNotEmpty() }
    }

    private fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** Android's mailto: link with the subject and the words (Gmail opens a new mail with them filled in). */
    @JvmStatic
    fun mailUri(to: String, subject: String?, body: String?): String {
        val q = listOfNotNull(subject?.takeIf { it.isNotBlank() }?.let { "subject=" + enc(it) }, body?.takeIf { it.isNotBlank() }?.let { "body=" + enc(it) })
        return "mailto:" + to.trim() + (if (q.isEmpty()) "" else "?" + q.joinToString("&"))
    }

    private val BEFORE = Regex("""(?i)\bbefore\s+(?:you\s+)?(?:send(?:ing)?|it\s+goes|pressing\s+send|it\s+is\s+sent)\b(?:\s+(?:it|the\s+mail|the\s+e-?mail))?""")
    private val THEN_SEND = Regex("""(?i)\b(?:then|and then|finally|after that|afterwards)\s*,?\s+send\b""")
    private val SHOT_WORD = Regex("""(?iu)screen ?shot|picture|crop""")
    private val WHATSAPP_WORD = Regex("""(?iu)(?<![\p{L}])whats ?app(?![\p{L}])""")
    private val KEEP_WORD = Regex("""(?iu)(?<![\p{L}])(?:google\s+)?keep(?:\s+notes?)?(?![\p{L}])""")

    /** The part of [task] that says what comes before Send ("" when the task names no such order). */
    private fun beforePart(task: String): String {
        val b = BEFORE.find(task) ?: return ""
        val rest = task.substring(b.range.last + 1)
        val end = THEN_SEND.find(rest)?.range?.first ?: rest.length
        return rest.substring(0, end)
    }

    /**
     * r32: a new screenshot in the task's words ("take a screenshot", "a screenshot of"); "send that picture" or
     * "save it" only point back to one.
     */
    private val NEW_SHOT = Regex(
        """(?iu)(?<![\p{L}])(?:(?:take|took|taking|capture|grab|make|get)\s+(?:a\s+|an\s+|another\s+|one\s+more\s+|the\s+|one\s+)?""" +
            """(?:screen\s?shot|snapshot|picture|crop)|screen\s?shot\s+of|crop\s+of)(?![\p{L}])""",
    )

    /** r32: what ends a screenshot's own words ("… subject line" | " and send it …"). */
    private val SHOT_END = Regex("""(?iu)[.;]\s|[.;]?$|,\s|\s+(?:and\s+|then\s+)?(?:send|share|save|put|post|forward|keep|then)(?![\p{L}])""")
    private val ONLY_WORD = Regex("""(?iu)(?<![\p{L}])only(?![\p{L}])""")
    private val FULL_WORDS = Regex(
        """(?iu)(?<![\p{L}])(?:content|contents|body|whole|full|entire|complete|showing|with\s+(?:its|the)\s+(?:text|words|message))(?![\p{L}])""",
    )

    /** r32: one step the task puts before Send, where its words start in [beforePart]. */
    private data class Found(val at: Int, val step: String)

    /** r32: the screenshots of [part], each [REGION] (only some lines) or [FULL] (the mail with its words), by place. */
    private fun shotsIn(part: String): List<Found> {
        val news = NEW_SHOT.findAll(part).toList()
        if (news.isEmpty()) return listOfNotNull(SHOT_WORD.find(part)?.let { Found(it.range.first, REGION) })
        return news.mapIndexed { i, m ->
            val stop = news.getOrNull(i + 1)?.range?.first ?: part.length
            val rest = part.substring(m.range.last + 1, stop)
            val end = SHOT_END.find(rest)?.range?.first ?: rest.length
            val words = m.value + rest.substring(0, end)
            val kind = when {
                ONLY_WORD.containsMatchIn(words) -> REGION
                FULL_WORDS.containsMatchIn(words) -> FULL
                else -> REGION
            }
            Found(m.range.first, kind)
        }
    }

    private fun found(task: String): List<Found> {
        val part = beforePart(UserAsk.withoutAnswers(task))
        if (part.isBlank()) return emptyList()
        val out = shotsIn(part).toMutableList()
        WHATSAPP_WORD.find(part)?.let { out += Found(it.range.first, WHATSAPP) }
        KEEP_WORD.find(part)?.let { out += Found(it.range.first, KEEP_NOTE) }
        return out.sortedBy { it.at }
    }

    /**
     * What the task says to do before Send, in the task's order ([REGION], [FULL], [WHATSAPP], [KEEP_NOTE]). r32 (run
     * 27: "a screenshot of only the To address and subject line … Then take a screenshot of the mail showing its
     * content": the second one was never taken): each screenshot the task asks for is a step of its own.
     */
    @JvmStatic
    fun before(task: String?): List<String> {
        TaskSplit.mailOf(task)?.let { return it.before }
        if (!applies(task)) return emptyList()
        return found(task!!).map { it.step }.distinct()
    }

    /** r32: the screenshots the task asks for before Send ([REGION], [FULL]), in its order. */
    @JvmStatic
    fun shots(task: String?): List<String> = before(task).filter { it == REGION || it == FULL }

    /**
     * r32 (run 27: the Keep note got the To+subject crop, not the full mail): the screenshot a share ([WHATSAPP] or
     * [KEEP_NOTE]) sends: the newest one the task asked for before that share's words, else its first one. Null when
     * the task asks for no screenshot.
     */
    @JvmStatic
    fun shotFor(task: String?, share: String): String? {
        TaskSplit.mailOf(task)?.let { f -> return if (share !in f.before) null else f.shotOf[share] ?: f.before.firstOrNull { it == REGION || it == FULL } }
        if (!applies(task)) return null
        val f = found(task!!)
        val at = f.firstOrNull { it.step == share }?.at ?: return null
        val shots = f.filter { it.step == REGION || it.step == FULL }
        return shots.lastOrNull { it.at < at }?.step ?: shots.firstOrNull()?.step
    }

    /**
     * r32: the task says in so many words that the mail goes only after the shares ("don't send it until …", "send
     * the mail only after …", "… must be shared before sending"). "Before sending, take a screenshot …" isn't that: it
     * says when the picture is taken.
     */
    private val SHARES_FIRST = Regex(
        """(?iu)(?<![\p{L}])(?:don'?t|do\s+not|never)\s+send\s+(?:the\s+|this\s+|that\s+)?(?:e-?mail\s+|mail\s+|it\s+)?(?:until|till|before)(?![\p{L}])""" +
            """|(?<![\p{L}])send\s+(?:the\s+|this\s+)?(?:e-?mail|mail|it)\s+only\s+(?:after|once|when)(?![\p{L}])""" +
            """|(?<![\p{L}])only\s+(?:after|once|when)\s+[^.]{0,80}?send\s+(?:the\s+|this\s+)?(?:e-?mail|mail)(?![\p{L}])""" +
            """|(?<![\p{L}])(?:must|has\s+to|have\s+to|should)\s+(?:be\s+)?(?:shared|sent|saved|done|posted)[^.]{0,40}?before\s+(?:you\s+)?(?:send|sending)(?![\p{L}])""",
    )

    /** r32: the task says the shares must happen before the mail is sent. */
    @JvmStatic
    fun sharesFirst(task: String?): Boolean = TaskSplit.mailOf(task)?.sharesFirst ?: (!task.isNullOrBlank() && SHARES_FIRST.containsMatchIn(task))

    /**
     * r32 (owner-approved for the test, and the default plan): a mail task that sends the mail and asks for screenshots
     * of it takes them all while the mail is open, sends it, then shares the saved pictures (WhatsApp, Keep). Not when
     * the task says the shares must come first ([sharesFirst]) or names its order ("in this order": r33, LeaveOrder.fixed).
     */
    @JvmStatic
    fun sendFirst(task: String?): Boolean = wantsSend(task) && shots(task).isNotEmpty() && !app.maya.lite.ret.LeaveOrder.fixed(task)

    /** r32: words for steps Maya's own mail run doesn't do (the model's loop does those tasks). */
    private val OTHER_STEP = Regex(
        """(?iu)(?<![\p{L}])(?:sms|text\s+message|call|dial|attach\w*|cc|bcc|schedule\w*|reply|forward|telegram|signal|slack|instagram|""" +
            """facebook|twitter|drive|calendar|remind\w*|alarm|translate|summari[sz]e|read\s+(?:my|the)|find|search|look\s+up)(?![\p{L}])""",
    )

    /**
     * r32 (runs 25-27: the model merged the two screenshots and the mail was lost between apps): the order of Maya's
     * own mail run, as ledger keys, when Maya understands every part of [task]: the mail written (address, subject and
     * words given), each screenshot before Send, each share bound to its screenshot, Send. With [sendFirst]: the mail
     * written, every screenshot while it is open, Send, then the shares from the saved pictures; else the shares before
     * Send (the mail kept in Drafts meanwhile). Null when the task asks for anything else (the model's loop then).
     */
    @JvmStatic
    fun ownOrder(task: String?): List<String>? {
        // r34: a split task's order comes from its steps (null when they aren't one mail run)
        TaskSplit.mailOf(task)?.let { return it.ownOrder }
        // r35: a mail with a gallery picture: Maya's own run when the words are only the mail and the picture
        if (attach(task) != null) return attachOrder(task!!)
        if (!applies(task) || !wantsSend(task)) return null
        if (address(task) == null || subject(task) == null || body(task) == null) return null
        // r35: the word rules read the task as the user typed it (the answers to Maya's questions are its fields)
        val t = UserAsk.withoutAnswers(task)
        if (DRAFT.containsMatchIn(t) && !THEN_SEND.containsMatchIn(t)) return null
        var rest = t
        for (w in listOfNotNull(body(task), subject(task))) rest = rest.replace(w, " ")
        // (the mail's words count too, unless quoted: "body hello, then call big friend" may be a second step)
        val unquoted = t.replace(Regex("""(?s)["\u201C].*?["\u201D]"""), " ").let { u -> subject(task)?.let { u.replace(it, " ") } ?: u }
        if (OTHER_STEP.containsMatchIn(unquoted)) return null
        val steps = before(t)
        val shots = steps.filter { it == REGION || it == FULL }
        val shares = steps.filter { it == WHATSAPP || it == KEEP_NOTE }
        if (shares.isNotEmpty() && shots.isEmpty()) return null
        if (WHATSAPP in shares && whatsAppContact(t) == null) return null
        // (a screenshot or a share the task names outside the part before Send: the model's loop)
        if (beforePart(t).isBlank() && (SHOT_WORD.containsMatchIn(rest) || WHATSAPP_WORD.containsMatchIn(rest) || KEEP_WORD.containsMatchIn(rest))) return null
        THEN_SEND.find(t)?.let { m ->
            val after = t.substring(m.range.last + 1).replace(Regex("""(?iu)^\s*(?:the\s+|this\s+|that\s+)?(?:e-?mail|mail|it)?"""), "")
            if (Regex("""\p{L}""").containsMatchIn(after)) return null
        }
        // r33 item 4: r32's send-first rule is now the general one (LeaveOrder): every screenshot while the mail is
        // open, Send, then the shares; the shares before Send only when the task's words fix that order
        return app.maya.lite.ret.LeaveOrder.order(app.maya.lite.ret.LeaveOrder.mailSteps(steps), fixed = !sendFirst(t))
    }

    /** r35: words that may stand around a plain mail with a picture (none of them are the mail's own words). */
    private val FILLER = Regex(
        """(?iu)(?<![\p{L}])(?:please|kindly|can\s+you|could\s+you|send|sending|mail|e-?mail|gmail|an?|the|it|this|that|to|me|my|""" +
            """with|and|via|by|using|in|from|new|app|now|subject|open|write|compose|then)(?![\p{L}])""",
    )

    /**
     * r35: Maya's own order for a mail with a gallery picture ([attach]), when the task's words (its gallery phrase
     * aside, [GalleryPick.withoutAttach]) are only the mail: Send asked, no screenshot, share or
     * other step, and no words for the mail that the word rules can't place (then the split reads them). The picture is
     * picked before the mail is written ([K_ATTACH]); a missing subject is asked. Null otherwise.
     */
    @JvmStatic
    fun attachOrder(task: String): List<String>? {
        // (no address typed: Maya's own run asks for it before anything happens on the phone)
        if (!applies(task) || attach(task) == null || !wantsSend(task)) return null
        // (r35: the word rules read the task as the user typed it; the answers to Maya's questions are its fields)
        val p = words(UserAsk.withoutAnswers(task))
        if (DRAFT.containsMatchIn(p)) return null
        var rest = p.replace(Regex("""(?s)["\u201C].*?["\u201D]"""), " ")
        SUBJECT.find(rest)?.let { rest = rest.removeRange(it.range) }
        // (the mail's words too: the word rules may have read a next step into them, "body hi, then send it on WhatsApp")
        if (WHATSAPP_WORD.containsMatchIn(rest) || KEEP_WORD.containsMatchIn(rest) || TaskSplit.sequenced(rest)) return null
        body(task)?.let { b -> rest = rest.replace(b, " ") }
        if (OTHER_STEP.containsMatchIn(rest) || SHOT_WORD.containsMatchIn(rest)) return null
        if (body(task) == null) {
            // (words the rules can't place, "saying hello", "about the trip": the planner reads them)
            val left = rest.replace(ADDR, " ").replace(Regex("""(?iu)(?<![\p{L}])(?:text|body|content|message|words)(?![\p{L}])"""), " ")
                .replace(FILLER, " ")
            if (Regex("""[\p{L}\p{N}]""").containsMatchIn(left)) return null
        }
        return listOf(K_COMPOSE, K_SEND)
    }

    /**
     * r32: the name a screenshot of the mail is saved under: the Keep note's title for the one the note holds (or the
     * only one), else "mail-to-subject" for the crop and "mail-full" for the whole mail.
     */
    @JvmStatic
    fun shotName(task: String?, shot: String): String {
        val title = keepTitle(task)?.let { RegionShot.clean(it) }?.takeIf { it.isNotEmpty() }
        val list = shots(task)
        if (title != null && (list.size <= 1 || shotFor(task, KEEP_NOTE) == shot)) return title
        if (list.size <= 1) return "mail_picture"
        return if (shot == FULL) "mail-full" else "mail-to-subject"
    }

    /** What is still left of [before] (in order), given the steps [done]. */
    @JvmStatic
    fun pending(task: String?, done: Set<String>): List<String> = before(task).filter { it !in done }

    /** r34: the mail's lines a crop keeps: the split's crop_target, else the task's words ([RegionShot.mailItems]). */
    @JvmStatic
    fun cropItems(task: String?): List<String> = TaskSplit.mailOf(task)?.cropItems ?: RegionShot.mailItems(task)

    /** The words for a step left ("the screenshot of the To and Subject lines"). */
    @JvmStatic
    fun said(step: String): String = when (step) {
        REGION -> "the screenshot of part of the mail (screenshot_region)"
        FULL -> "the screenshot of the whole mail with its words (screenshot)"
        WHATSAPP -> "sending that picture on WhatsApp (send_screenshot with \"file\")"
        KEEP_NOTE -> "the Keep note with that picture (keep_note)"
        else -> step
    }

    /** The refusal when Send comes before the steps the task puts first. */
    @JvmStatic
    fun notYet(left: List<String>): String = "BLOCKED by Maya: the task says to do this before sending the mail: " +
        left.joinToString("; ") { said(it) } + ". Nothing was sent. Do that first (Maya comes back to the mail), then send_mail."

    private val CONTACT = listOf(
        Regex("""(?iu)\bto\s+([\p{L}\p{N}][\p{L}\p{N} ._'\-]{0,38}?)\s+(?:on|via|through|in|over)\s+whats ?app\b"""),
        Regex("""(?iu)\bwhats ?app\s+(?:it\s+)?to\s+([\p{L}\p{N}][\p{L}\p{N} ._'\-]{0,38}?)(?=\s*[,.;]|\s+and\b|\s+then\b|$)"""),
    )

    /** Who the picture goes to on WhatsApp ("big friend"), or null. */
    @JvmStatic
    fun whatsAppContact(task: String?): String? {
        TaskSplit.mailOf(task)?.let { return it.contact }
        val t = task?.let { UserAsk.withoutAnswers(it) } ?: return null
        for (r in CONTACT) r.find(t)?.let { m ->
            val who = m.groupValues[1].trim().removePrefix("my ").trim()
            if (who.isNotEmpty() && !who.equals("it", true) && !who.equals("that picture", true)) return who
        }
        return null
    }

    private const val TITLE_TAIL = """\s+["\u201C]?([\p{L}\p{N}_.\-]+(?:\s[\p{L}\p{N}_.\-]+){0,5}?)["\u201D]?(?=[.,;]\s|[.,;]?\s*$|\s+(?:and|then)\b)"""
    private val TITLE = Regex("(?iu)\\b(?:titled|called|named|with\\s+the\\s+title)" + TITLE_TAIL)
    private val TITLE_AS = Regex("(?iu)\\b(?:as|with)" + TITLE_TAIL)

    /** The Keep note's title the task gives ("test_mail-maya"), or null. */
    @JvmStatic
    fun keepTitle(task: String?): String? {
        UserAsk.fieldIn(task, TaskGaps.TITLE)?.let { return it }
        TaskSplit.mailOf(task)?.let { return it.keepTitle }
        val t = task?.let { UserAsk.withoutAnswers(it) } ?: return null
        val k = KEEP_WORD.find(t) ?: return null
        val m = TITLE.find(t, k.range.first) ?: TITLE_AS.find(t, k.range.first) ?: return null
        return m.groupValues[1].trim().trimEnd('.').takeIf { it.isNotEmpty() && !it.equals("a note", true) && !it.startsWith("a note ", true) }
    }

    /** Gmail's Send button: in Gmail, its words or description "Send" (never the box of a mail's words). */
    @JvmStatic
    fun isGmailSend(pkg: String?, text: String?, desc: String?, editable: Boolean): Boolean {
        if (editable || pkg == null || !pkg.startsWith(GMAIL)) return false
        return listOfNotNull(text, desc).any { LiteScreen.norm(it) == "send" }
    }

    /** Gmail's Send button on this screen, or null. */
    @JvmStatic
    fun gmailSend(s: LiteScreen): LiteScreen.Item? =
        s.items.firstOrNull { isGmailSend(s.windows.getOrNull(it.window)?.pkg, it.text, it.desc, it.editable) && it.enabled && !it.covered }

    /** Gmail's new-mail screen is in front (its Send button shows). */
    @JvmStatic
    fun composeOpen(s: LiteScreen): Boolean {
        if (s.front?.pkg?.startsWith(GMAIL) != true) return false
        return gmailSend(s) != null
    }

    /**
     * The plan's steps for a mail task, in the task's order: the mail opened in Gmail, the steps the task puts before
     * Send, then Send. Empty when [task] isn't one.
     */
    @JvmStatic
    fun steps(task: String?): List<String> {
        if (!applies(task)) return emptyList()
        val to = address(task) ?: "the address you typed"
        val subj = subject(task)
        val name = keepTitle(task) ?: "mail_picture"
        val out = mutableListOf("compose_mail in Gmail to $to" + (subj?.let { " (subject \"$it\")" } ?: ""))
        for (s in before(task)) out += when (s) {
            REGION -> "screenshot_region of " + cropItems(task).ifEmpty { listOf("To", "Subject") }.joinToString(" and ") + ", named " + shotName(task, REGION)
            FULL -> "screenshot of the whole mail with its words, named " + shotName(task, FULL)
            WHATSAPP -> "send_screenshot of that picture (file " + (shotFor(task, WHATSAPP)?.let { shotName(task, it) } ?: name) + ") to " +
                (whatsAppContact(task) ?: "the contact") + " on WhatsApp"
            KEEP_NOTE -> "keep_note titled \"$name\" with the picture " + (shotFor(task, KEEP_NOTE)?.let { shotName(task, it) } ?: name)
            else -> s
        }
        out += "send_mail (Send in Gmail, last)"
        return out
    }

    // ------------------------------------------------------------------ phone test 22: the words, Send, the checklist

    /** Keys of a mail task's steps in [StepLedger]. */
    const val K_COMPOSE = "mail.compose"
    const val K_REGION = "mail.region"
    const val K_WHATSAPP = "mail.whatsapp"
    const val K_KEEP = "mail.keep"
    const val K_FULL = "mail.full"
    const val K_SEND = "mail.send"
    /** r35: the picture picked from the gallery for the mail. */
    const val K_ATTACH = "mail.attach"

    /** The ledger key of a step before Send ([REGION], [WHATSAPP], [KEEP_NOTE]). */
    @JvmStatic
    fun key(step: String): String = when (step) {
        REGION -> K_REGION
        FULL -> K_FULL
        WHATSAPP -> K_WHATSAPP
        KEEP_NOTE -> K_KEEP
        else -> "mail.$step"
    }

    private val SEND_MAIL = Regex("""(?iu)(?<![\p{L}])send\s+(?:the\s+|a\s+|an\s+|this\s+|that\s+)?(?:e-?mail|mail)(?![\p{L}])|(?<![\p{L}])(?:e-?mail|mail)\s+(?:it\s+)?(?:to\s+)?[\w.+\-]+@""")

    /** Does [task] ask for the mail to be sent (not only written or drafted)? */
    @JvmStatic
    fun wantsSend(task: String?): Boolean = TaskSplit.mailOf(task)?.wantsSend ?: (applies(task) && words(task!!).let { t ->
        (THEN_SEND.containsMatchIn(t) || SEND_MAIL.containsMatchIn(t)) &&
            !(DRAFT.containsMatchIn(t) && !THEN_SEND.containsMatchIn(t) && !Regex("""(?iu)(?<![\p{L}])send(?![\p{L}])""").containsMatchIn(t)) })

    private val DRAFT = Regex("""(?iu)(?<![\p{L}])(?:draft|don'?t send|do not send)(?![\p{L}])""")

    /**
     * Phone test 22: the steps a mail task asks for, in its order, for the final checklist: the mail written (To,
     * subject, words), the steps before Send, then Send (when the task asks to send).
     */
    @JvmStatic
    @JvmOverloads
    fun wanted(task: String?, named: Boolean = false, picked: String? = null): List<StepLedger.Wanted> {
        if (!applies(task)) return emptyList()
        val to = address(task) ?: "the address you typed"
        val name = keepTitle(task) ?: "the picture"
        val who = whatsAppContact(task) ?: "the contact"
        // r32: with two screenshots (or in Maya's own run, [named]) each line names its picture
        val two = named || shots(task).size >= 2
        val out = mutableListOf(StepLedger.Wanted(K_COMPOSE, "Wrote the mail to $to in Gmail (To, subject and words filled in).", "Mail not written in Gmail"))
        for (s in before(task)) out += when (s) {
            REGION -> StepLedger.Wanted(K_REGION, "Took the screenshot of only the To and subject lines (" + (if (two) shotName(task, REGION) else name) + ").",
                "Screenshot of the To and subject lines not taken")
            FULL -> StepLedger.Wanted(K_FULL, "Took the screenshot of the whole mail with its words (${shotName(task, FULL)}).", "Screenshot of the whole mail not taken")
            WHATSAPP -> StepLedger.Wanted(K_WHATSAPP, if (two) "Sent the screenshot ${shotName(task, shotFor(task, WHATSAPP) ?: REGION)} to $who on WhatsApp."
                else "Sent the screenshot to $who on WhatsApp.", "Screenshot not sent to $who on WhatsApp")
            KEEP_NOTE -> StepLedger.Wanted(K_KEEP, if (two) "Saved the Keep note \"$name\" with the picture ${shotName(task, shotFor(task, KEEP_NOTE) ?: REGION)}."
                else "Saved the Keep note \"$name\".", "Keep note \"$name\" not saved")
            else -> StepLedger.Wanted(key(s), s, s)
        }
        if (wantsSend(task)) out += StepLedger.Wanted(K_SEND, "Sent the mail to $to from Gmail.", "Mail not sent")
        // r35: a mail with a gallery picture: the picture picked first, the mail written with it attached, Send naming it
        attach(task)?.let { w ->
            val pic = picked?.let { "the picture $it" } ?: "the picture"
            out.replaceAll {
                when (it.key) {
                    K_COMPOSE -> StepLedger.Wanted(K_COMPOSE, "Wrote the mail to $to in Gmail with $pic attached.", "Mail with the picture not written in Gmail")
                    K_SEND -> StepLedger.Wanted(K_SEND, "Sent the mail to $to from Gmail" + (if (picked != null) " with $pic attached." else "."), "Mail not sent")
                    else -> it
                }
            }
            out.add(0, StepLedger.Wanted(K_ATTACH, "Picked $pic from your gallery (" + w.said.removePrefix("the ").removeSuffix(" in your gallery") + ").",
                "Picture not picked from your gallery"))
        }
        return out
    }

    /**
     * Phone test 22 (To and subject filled, the words not: Gmail drops EXTRA_TEXT with some mailto: links): how the new
     * mail is opened, in order of preference. Android's share (ACTION_SEND, message/rfc822 then text/plain) pinned to
     * Gmail, with EXTRA_EMAIL = {address}, EXTRA_SUBJECT and EXTRA_TEXT; then the mailto: link pinned to Gmail; then
     * the mailto: link for any mail app.
     */
    data class ComposeWay(val action: String, val type: String?, val uri: String?, val pkg: String?)

    const val SEND = "SEND"
    const val SENDTO = "SENDTO"

    @JvmStatic
    @JvmOverloads
    fun composeWays(to: String, subject: String?, body: String?, pkg: String = GMAIL, attachType: String? = null): List<ComposeWay> {
        val uri = mailUri(to, subject, body)
        // r35: a mail with a picture: Android's share only (a mailto: link carries no attachment), the picture's own
        // type first, then message/rfc822; both pinned to Gmail
        if (!attachType.isNullOrBlank()) return listOf(ComposeWay(SEND, attachType, null, pkg), ComposeWay(SEND, "message/rfc822", null, pkg))
        return listOf(
            ComposeWay(SEND, "message/rfc822", null, pkg),
            ComposeWay(SEND, "text/plain", null, pkg),
            ComposeWay(SENDTO, null, uri, pkg),
            ComposeWay(SENDTO, null, uri, null),
        )
    }

    private fun inGmail(s: LiteScreen, it: LiteScreen.Item): Boolean =
        (s.windows.getOrNull(it.window)?.pkg ?: s.front?.pkg)?.startsWith(GMAIL) == true

    /** Phone test 22: Gmail's box for the mail's words (its id "body", or "Compose email"), or null. */
    @JvmStatic
    fun bodyBox(s: LiteScreen): LiteScreen.Item? {
        val boxes = s.items.filter { it.editable && inGmail(s, it) }
        return boxes.firstOrNull { it.vid == "body" || it.vid.endsWith(":id/body") }
            ?: boxes.firstOrNull { LiteScreen.norm(it.hint) == "compose email" || LiteScreen.norm(it.desc) == "compose email" ||
                ("hint" in it.flags && LiteScreen.norm(it.text) == "compose email") }
    }

    /** Phone test 22: the mail's words show in Gmail's new mail (in its words box, or any box of it). */
    @JvmStatic
    fun bodyHas(s: LiteScreen, body: String?): Boolean {
        val want = LiteScreen.norm(body ?: return true)
        if (want.isEmpty()) return true
        val box = bodyBox(s)
        if (box != null) return "hint" !in box.flags && LiteScreen.norm(box.text).contains(want)
        return s.items.any { it.editable && inGmail(s, it) && "hint" !in it.flags && LiteScreen.norm(it.text).contains(want) }
    }

    private val SENT_NOTE = setOf("sent", "sending", "sending…", "sending...", "message sent", "sent.")

    /**
     * Phone test 24 (the mail went, but Maya asked "Did it work?"): Gmail's bar after Send in any of its wordings
     * ("Sending…", "Sending 1 message", "Sent", "Message sent", "Sent. Undo"), as the item's words or its description.
     */
    private val SENT_BAR = Regex("""(?iu)^(?:sending(?:\s+(?:\d+\s+)?(?:messages?|mail|e-?mail))?|(?:message|mail|e-?mail)\s+sent|sent)(?:\s*[.…]+)?(?:\s*[.,]?\s*undo)?\s*$""")

    private fun sentWords(w: String): Boolean {
        val n = LiteScreen.norm(w)
        return n.isNotEmpty() && n.length <= 30 && (n in SENT_NOTE || SENT_BAR.matches(n))
    }

    /** Phone test 22: Gmail's "Sending…" / "Sent" notice (its bar at the bottom after Send) on this screen. */
    @JvmStatic
    fun sentNotice(s: LiteScreen): Boolean = s.items.any { inGmail(s, it) && !it.editable && (sentWords(it.text) || sentWords(it.desc)) }

    // ------------------------------------------------------------------ phone test 24: one mail, proof of Send

    /** Gmail's Subject box on its mail screen (id "subject", hint or description "Subject"), or null. */
    @JvmStatic
    fun subjectBox(s: LiteScreen): LiteScreen.Item? = s.items.firstOrNull {
        it.editable && inGmail(s, it) && (it.vid == "subject" || it.vid.endsWith(":id/subject") || LiteScreen.norm(it.hint) == "subject" ||
            LiteScreen.norm(it.desc) == "subject")
    }

    /**
     * Phone test 24: the mail screen in front is this run's mail (its subject box holds [subject], or shows no subject
     * to compare). Another mail's screen in front (a copy opened earlier, another draft) is not.
     */
    @JvmStatic
    fun ourMailOpen(s: LiteScreen, subject: String?): Boolean {
        if (!composeOpen(s)) return false
        val want = LiteScreen.norm(subject.orEmpty())
        if (want.isEmpty()) return true
        val box = subjectBox(s) ?: return true
        if ("hint" in box.flags) return false
        return LiteScreen.norm(box.text) == want
    }

    /** Recipients in a To line, each address once (Gmail's chip text "a@b.com, " and its description "a@b.com"). */
    @JvmStatic
    fun recipients(values: List<String?>): List<String> {
        val out = LinkedHashMap<String, String>()
        for (v in values) for (m in ADDR.findAll(v.orEmpty())) {
            val a = m.value.trimEnd('.')
            out.putIfAbsent(a.lowercase(), a)
        }
        return out.values.toList()
    }

    private val SENT_FOLDER = Regex("""(?iu)^sent(?:\s+mail)?(?:\s+\d+)?$""")

    /** The Sent folder in Gmail's menu, or null. */
    @JvmStatic
    fun sentItem(s: LiteScreen): LiteScreen.Item? = s.items.firstOrNull {
        !it.editable && inGmail(s, it) && (SENT_FOLDER.matches(LiteScreen.norm(it.text)) || SENT_FOLDER.matches(LiteScreen.norm(it.desc)))
    }

    private val CLOCK = Regex("""(?iu)^(\d{1,2})[:.](\d{2})\s*([ap]\.?\s?m\.?)?$""")
    private val MINUTES_AGO = Regex("""(?iu)^(?:now|just now|(\d{1,2})\s*(?:m|min|mins|minutes?)(?:\s+ago)?)$""")

    /** A list row's time as Gmail shows it ("11:42 PM", "23:42", "now", "5 min") as minutes of the day, or null. */
    @JvmStatic
    fun rowMinute(text: String?, nowMinute: Int): Int? {
        val t = LiteScreen.norm(text ?: return null)
        MINUTES_AGO.matchEntire(t)?.let { m ->
            val ago = m.groupValues[1].toIntOrNull() ?: 0
            return ((nowMinute - ago) % 1440 + 1440) % 1440
        }
        val m = CLOCK.matchEntire(t) ?: return null
        var h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        if (min > 59) return null
        val ap = m.groupValues[3].replace(Regex("[^apAP]"), "").lowercase()
        if (ap.isNotEmpty()) {
            if (h !in 1..12) return null
            if (ap == "p" && h != 12) h += 12
            if (ap == "a" && h == 12) h = 0
        } else if (h > 23) return null
        return h * 60 + min
    }

    /**
     * Phone test 24: a row shown at [minute] (minutes of the day) was made in this run, which started at [startMinute]
     * and is at [nowMinute] now (a run over midnight too). A row with a date or no time is never this run's.
     */
    @JvmStatic
    fun inRun(minute: Int?, startMinute: Int, nowMinute: Int): Boolean {
        val m = minute ?: return false
        return if (nowMinute >= startMinute) m in startMinute..nowMinute else m >= startMinute || m <= nowMinute
    }

    /** The time shown on [row]'s line in a Gmail list (an item of the same window at about its height), or null. */
    @JvmStatic
    fun rowTimeText(s: LiteScreen, row: LiteScreen.Item, nowMinute: Int): String? = s.items
        .filter { it.window == row.window && !it.editable && kotlin.math.abs(it.y - row.y) <= 70 }
        .flatMap { listOf(it.text, it.desc) }
        .firstOrNull { rowMinute(it, nowMinute) != null }

    /**
     * Phone test 24: rows in a Gmail list (Drafts or Sent) with this run's [subject] (else the start of its [words]),
     * made in this run (their time between [startMinute] and [nowMinute]). Never a box, never on a mail's screen.
     */
    @JvmStatic
    fun runRows(s: LiteScreen, subject: String?, words: String?, startMinute: Int, nowMinute: Int): List<LiteScreen.Item> {
        if (composeOpen(s)) return emptyList()
        val want = LiteScreen.norm(subject.orEmpty()).ifEmpty { LiteScreen.norm(words.orEmpty()).take(30) }
        if (want.length < 3) return emptyList()
        return s.items.filter { !it.editable && inGmail(s, it) && (LiteScreen.norm(it.text).contains(want) || LiteScreen.norm(it.desc).contains(want)) }
            .filter { inRun(rowTimeText(s, it, nowMinute)?.let { t -> rowMinute(t, nowMinute) }, startMinute, nowMinute) }
            .distinctBy { it.y / 70 }
    }

    private val MORE = setOf("more options", "more", "overflow", "options")
    /** (Never "Discard drafts", which removes every selected draft.) */
    private val DISCARD = setOf("discard", "discard draft", "delete draft")

    /** The mail screen's More options button (its menu holds Discard), or null. */
    @JvmStatic
    fun moreButton(s: LiteScreen): LiteScreen.Item? = s.items.firstOrNull {
        !it.editable && inGmail(s, it) && (LiteScreen.norm(it.desc) in MORE || LiteScreen.norm(it.text) in MORE)
    }

    /** A confirm's Discard button (its word alone), or null. */
    @JvmStatic
    fun discardConfirm(s: LiteScreen): LiteScreen.Item? = s.items.firstOrNull {
        !it.editable && inGmail(s, it) && (LiteScreen.norm(it.text) == "discard" || LiteScreen.norm(it.desc) == "discard")
    }

    /** Gmail's Discard (in a mail's menu, or a draft's bar), or null. */
    @JvmStatic
    fun discardItem(s: LiteScreen): LiteScreen.Item? = s.items.firstOrNull {
        !it.editable && inGmail(s, it) && (LiteScreen.norm(it.desc) in DISCARD || LiteScreen.norm(it.text) in DISCARD)
    }

    // ------------------------------------------------------------------ phone test 23: the mail back from Drafts

    private val DRAWER = setOf("open navigation drawer", "navigation drawer", "open drawer", "open menu", "menu", "show navigation drawer")

    /** Gmail's menu button (its list of folders), or null. */
    @JvmStatic
    fun drawerButton(s: LiteScreen): LiteScreen.Item? = s.items.firstOrNull {
        !it.editable && inGmail(s, it) && (LiteScreen.norm(it.desc) in DRAWER || LiteScreen.norm(it.text) in DRAWER)
    }

    private val DRAFTS = Regex("""(?iu)^drafts?(?:\s+\d+)?$""")

    /** The Drafts folder in Gmail's menu ("Drafts", "Drafts 2"), or null. */
    @JvmStatic
    fun draftsItem(s: LiteScreen): LiteScreen.Item? = s.items.firstOrNull {
        !it.editable && inGmail(s, it) && (DRAFTS.matches(LiteScreen.norm(it.text)) || DRAFTS.matches(LiteScreen.norm(it.desc)))
    }

    /**
     * Phone test 23 (in a rerun Maya lost the mail's screen and never sent it; Gmail keeps it in Drafts): the draft in
     * Gmail's list with this [subject] (else these [words]' start), or null. Never a box, never on the mail's screen.
     */
    @JvmStatic
    fun draftRow(s: LiteScreen, subject: String?, words: String?): LiteScreen.Item? {
        if (composeOpen(s)) return null
        val want = LiteScreen.norm(subject.orEmpty()).ifEmpty { LiteScreen.norm(words.orEmpty()).take(30) }
        if (want.length < 3) return null
        val rows = s.items.filter { !it.editable && inGmail(s, it) && (LiteScreen.norm(it.text).contains(want) || LiteScreen.norm(it.desc).contains(want)) }
        return rows.firstOrNull { it.clickable } ?: rows.firstOrNull()
    }

    private val EDIT = setOf("edit", "edit draft", "continue editing")

    /** A draft opened to read: its Edit button (back to the mail's screen), or null. */
    @JvmStatic
    fun editDraftButton(s: LiteScreen): LiteScreen.Item? = s.items.firstOrNull {
        !it.editable && inGmail(s, it) && (LiteScreen.norm(it.desc) in EDIT || LiteScreen.norm(it.text) in EDIT)
    }

    /** What the user is told when the mail's screen couldn't be found again. */
    const val LOST = "Maya couldn't get back to the mail in Gmail (it looked for it in Gmail's Drafts; it never writes a second copy), so it wasn't sent"

    // ------------------------------------------------------------------ r31: Gmail's view

    private val FOLDER = Regex(
        """(?iu)^(primary|social|promotions|updates|forums|important|starred|snoozed|sent|scheduled|outbox|drafts?|all mail|""" +
            """spam|bin|trash|inbox|all inboxes|purchases|unread|chats|subscriptions|travel)(?:\s*,?\s*\d+(?:\s+(?:new|unread))?)?$""",
    )

    /** The folder an item of Gmail's menu opens ("important", "drafts"), or null when it is none. */
    @JvmStatic
    fun folderOf(s: LiteScreen, it: LiteScreen.Item): String? {
        if (it.editable || !inGmail(s, it)) return null
        for (w in listOf(it.text, it.desc)) FOLDER.matchEntire(LiteScreen.norm(w))?.let { m -> return m.groupValues[1].lowercase() }
        return null
    }

    /** Gmail's menu of folders is open (three or more folders show). */
    @JvmStatic
    fun drawerOpen(s: LiteScreen): Boolean = s.items.count { folderOf(s, it) != null } >= 3

    /** Folders that are Gmail's own inbox: opening one puts the view back as the user had it. */
    private val HOME = setOf("primary", "inbox", "all inboxes")

    /** Gmail's inbox in its menu: Primary, else Inbox, else All inboxes; or null. */
    @JvmStatic
    fun homeFolder(s: LiteScreen): LiteScreen.Item? {
        val all = s.items.mapNotNull { i -> folderOf(s, i)?.let { i to it } }
        return listOf("primary", "inbox", "all inboxes").firstNotNullOfOrNull { f -> all.firstOrNull { it.second == f }?.first }
    }

    /**
     * r31 (a run left Gmail showing only "Important"): in a task that doesn't name the folder, the model never opens
     * another folder of Gmail's menu (Primary or Inbox, which put it back, may be opened). The refusal, or null.
     */
    @JvmStatic
    fun viewRefusal(task: String?, s: LiteScreen?, it: LiteScreen.Item?): String? {
        if (s == null || it == null || !drawerOpen(s)) return null
        val f = folderOf(s, it) ?: return null
        if (f in HOME) return null
        if (Regex("""(?iu)(?<![\p{L}])""" + Regex.escape(f) + """(?![\p{L}])""").containsMatchIn(task.orEmpty())) return null
        return VIEW_REFUSAL
    }

    const val VIEW_REFUSAL = "BLOCKED by Maya: this task doesn't ask to change which mails Gmail shows, so Maya doesn't open " +
        "another folder of Gmail's menu (nothing was tapped). Close the menu with back."

    // ------------------------------------------------------------------ r32: leaving the mail and coming back by Drafts

    /**
     * r32 (run 27: the r31 Recents route never reached the mail on realme's Recents and was removed): Gmail's notice
     * that the mail it closed is kept ("Saved as draft", "Draft saved", "Message saved as draft", "Saved to Drafts").
     */
    private val DRAFT_SAVED = Regex("""(?iu)^(?:(?:message\s+|mail\s+)?saved\s+(?:as\s+(?:a\s+)?|to\s+(?:your\s+)?)drafts?|drafts?\s+saved|saving\s+draft)(?:\s*[.…]+)?$""")

    /** r32: Gmail's "Saved as draft" / "Draft saved" notice on this screen (any window but Maya's own). */
    @JvmStatic
    fun draftSavedNotice(s: LiteScreen): Boolean = s.items.any { i ->
        !i.editable && s.windows.getOrNull(i.window)?.pkg?.startsWith(LiteScreen.OWN) != true &&
            listOf(i.text, i.desc).any { w -> LiteScreen.norm(w).let { it.isNotEmpty() && it.length <= 40 && DRAFT_SAVED.matches(it) } }
    }

    private val SAVE_DRAFT = setOf("save", "save draft", "save as draft")

    /** r32: a "Save draft?" question's Save button (never Discard), or null. */
    @JvmStatic
    fun saveDraftButton(s: LiteScreen): LiteScreen.Item? = s.items.firstOrNull {
        !it.editable && inGmail(s, it) && (LiteScreen.norm(it.text) in SAVE_DRAFT || LiteScreen.norm(it.desc) in SAVE_DRAFT)
    }

    /**
     * r32: the draft in Gmail's Drafts list for this run's mail: rows with its [subject] (else its [words]' start);
     * of those, one whose line also shows the recipient [to] (the address, or its name before the @) first, then a
     * tappable one. Null when none shows. Never a box, never on the mail's screen.
     */
    @JvmStatic
    fun draftRow(s: LiteScreen, subject: String?, words: String?, to: String?): LiteScreen.Item? {
        if (composeOpen(s)) return null
        val want = LiteScreen.norm(subject.orEmpty()).ifEmpty { LiteScreen.norm(words.orEmpty()).take(30) }
        if (want.length < 3) return null
        val rows = s.items.filter { !it.editable && inGmail(s, it) && (LiteScreen.norm(it.text).contains(want) || LiteScreen.norm(it.desc).contains(want)) }
        if (rows.isEmpty()) return null
        val addr = LiteScreen.norm(to.orEmpty())
        val local = addr.substringBefore('@').takeIf { it.length >= 3 }
        fun showsTo(r: LiteScreen.Item): Boolean = addr.isNotEmpty() && s.items.any { o ->
            o.window == r.window && kotlin.math.abs(o.y - r.y) <= 90 &&
                listOf(o.text, o.desc).any { w -> LiteScreen.norm(w).let { it.contains(addr) || (local != null && it.contains(local)) } }
        }
        return rows.sortedWith(compareByDescending<LiteScreen.Item> { showsTo(it) }.thenByDescending { it.clickable }).first()
    }

    /** r32: the pencil / Edit on a draft Gmail opened to read (back to its mail screen), or null. */
    private val EDIT_PENCIL = setOf("edit", "edit draft", "continue editing", "compose", "edit message")

    @JvmStatic
    fun draftEditButton(s: LiteScreen): LiteScreen.Item? = editDraftButton(s) ?: s.items.firstOrNull {
        !it.editable && inGmail(s, it) && (LiteScreen.norm(it.desc) in EDIT_PENCIL || it.vid.endsWith("edit_draft") || it.vid.endsWith(":id/edit"))
    }

    /** r32: what the mail screen holds, against this run's mail. Each field true when it is as Maya wrote it. */
    data class Fields(val to: Boolean, val subject: Boolean, val body: Boolean) {
        val intact: Boolean get() = to && subject && body
        /** The fields that aren't as written ("To", "Subject", "words"). */
        fun wrong(): List<String> = listOfNotNull("To".takeIf { !to }, "Subject".takeIf { !subject }, "words".takeIf { !body })
    }

    /**
     * r32: the mail screen in front against this run's mail: the To line holds [to] (when the screen shows any address;
     * a chip that shows a name only can't be compared and counts), the Subject box [subject], the words box [body].
     * All false when no mail screen shows.
     */
    @JvmStatic
    fun fields(s: LiteScreen, to: String?, subject: String?, body: String?): Fields {
        if (!composeOpen(s)) return Fields(false, false, false)
        val shown = recipients(s.items.filter { inGmail(s, it) }.flatMap { listOf(it.text, it.desc) })
        val toOk = to.isNullOrBlank() || shown.isEmpty() || shown.any { it.equals(to.trim(), ignoreCase = true) }
        val box = subjectBox(s)
        val want = LiteScreen.norm(subject.orEmpty())
        val subjOk = want.isEmpty() || (box != null && "hint" !in box.flags && LiteScreen.norm(box.text) == want)
        return Fields(toOk, subjOk, bodyHas(s, body))
    }

    /** r32: the words when the mail's draft can't be found again (Maya never writes a second mail). */
    const val DRAFT_LOST = "Maya couldn't find this mail in Gmail's Drafts (it looked twice; it never writes a second copy), so it wasn't sent"

    /** r36 item 3: Maya didn't get back to the mail and didn't look everywhere it may be: no claim that it is lost. */
    const val NOT_BACK = "Maya couldn't get back to the mail in Gmail, so it wasn't sent (it never writes a second copy)"

    /**
     * r36 item 3 (phone run 29: the summary said the draft was lost when Maya had never looked for it): why the mail
     * wasn't sent, saying it wasn't found only when Maya looked at Gmail's open mail screen ([composeChecked]) and in
     * its Drafts ([draftsLooked]).
     */
    @JvmStatic
    fun lostWords(parked: Boolean, composeChecked: Boolean, draftsLooked: Boolean): String = when {
        !composeChecked || !draftsLooked -> NOT_BACK
        parked -> DRAFT_LOST
        else -> LOST
    }

    /** r32: the words when Gmail didn't keep the mail as a draft before Maya left it. */
    const val NOT_KEPT = "Gmail didn't show this mail in its Drafts after Maya closed it, so Maya stopped before leaving Gmail; nothing was sent"

    // ------------------------------------------------------------------ Google Keep's note screen

    /** On Keep's screen: its title box (hint or words "Title"), or null. */
    @JvmStatic
    fun keepTitleBox(s: LiteScreen): LiteScreen.Item? = s.items.firstOrNull {
        it.editable && !keepSearch(it) && (LiteScreen.norm(it.hint) == "title" || LiteScreen.norm(it.desc) == "title" || it.vid.endsWith("editable_title") ||
            ("hint" in it.flags && LiteScreen.norm(it.text) == "title"))
    }

    /**
     * r31: on Keep's note screen, its words box (id edit_note_text, hint or description "Note"; else the first box in
     * Keep's window that is neither the title box nor the search box), or null.
     */
    @JvmStatic
    fun keepBodyBox(s: LiteScreen): LiteScreen.Item? {
        val title = keepTitleBox(s)
        val boxes = s.items.filter {
            it.editable && !keepSearch(it) && it !== title && s.windows.getOrNull(it.window)?.pkg?.startsWith(KEEP) == true
        }
        return boxes.firstOrNull { it.vid.endsWith("edit_note_text") || LiteScreen.norm(it.hint) == "note" || LiteScreen.norm(it.desc) == "note" }
            ?: boxes.firstOrNull()
    }

    private val KEEP_SAVE = setOf("save", "done", "add", "add note", "save note", "add to keep", "ok")

    /** A button on Keep's screen that saves the shared note (Save, Done, Add), or null (then Back saves it). */
    @JvmStatic
    fun keepSaveButton(s: LiteScreen): LiteScreen.Item? = s.items.firstOrNull {
        !it.editable && it.clickable && s.windows.getOrNull(it.window)?.pkg?.startsWith(KEEP) == true &&
            (LiteScreen.norm(it.text) in KEEP_SAVE || LiteScreen.norm(it.desc) in KEEP_SAVE)
    }

    private val PICTURE_ID = Regex("""(?i)image|photo|drawing|thumbnail|picture""")
    private val PICTURE_DESC = Regex("""(?iu)(?<![\p{L}])(?:image|photo|picture|drawing|screenshot)(?![\p{L}])""")

    private fun keepImage(s: LiteScreen, i: LiteScreen.Item): Boolean =
        s.windows.getOrNull(i.window)?.pkg?.startsWith(KEEP) == true && !i.editable && !i.cls.contains("Button") &&
            (PICTURE_ID.containsMatchIn(i.vid) || PICTURE_DESC.containsMatchIn(i.desc) ||
                (i.cls.contains("ImageView") && i.text.isBlank() && i.desc.isBlank() && !i.clickable))

    /**
     * r32 (the checklist must check the Keep note holds a picture): a picture shows in Keep's note screen: an image in
     * Keep's window (an id with image/photo/drawing, a description naming a picture, or a plain picture that isn't a
     * button). Toolbar buttons don't count.
     */
    @JvmStatic
    fun keepPicture(s: LiteScreen): Boolean = keepEditor(s) && s.items.any { keepImage(s, it) }

    /** r32: in Keep's list, the card titled [title] shows a picture (an image in Keep's window near the title). */
    @JvmStatic
    fun keepCardPicture(s: LiteScreen, title: String): Boolean {
        val want = LiteScreen.norm(title)
        if (want.isEmpty()) return false
        val t = s.items.firstOrNull { !it.editable && !keepSearch(it) && LiteScreen.norm(it.text) == want } ?: return false
        return s.items.any { it.window == t.window && kotlin.math.abs(it.y - t.y) <= 600 && keepImage(s, it) }
    }

    /** Keep's editor is open (a box to write in, in Keep's window). */
    @JvmStatic
    fun keepEditor(s: LiteScreen): Boolean = s.front?.pkg?.startsWith(KEEP) == true &&
        s.items.any { it.editable && !keepSearch(it) && s.windows.getOrNull(it.window)?.pkg?.startsWith(KEEP) == true }

    /**
     * Phone test 21 r24 (the note's title typed into Keep's search box twice): Keep's search box ("Search your notes",
     * an id with "search") is never the note's editor or its title box.
     */
    @JvmStatic
    fun keepSearch(it: LiteScreen.Item): Boolean = it.vid.contains("search", true) ||
        LiteScreen.norm(it.hint).startsWith("search") || ("hint" in it.flags && LiteScreen.norm(it.text).startsWith("search"))
}
