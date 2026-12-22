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

    private val MAIL = Regex("""(?iu)(?<![\p{L}])(?:e-?mails?|mails?|gmail)(?![\p{L}])""")
    private val WRITE = Regex("""(?iu)(?<![\p{L}])(?:write|send|compose|draft|reply|e-?mail)(?![\p{L}])""")
    private val ADDR = Regex("""[\w.+\-]+@[\w\-]+(?:\.[\w\-]+)+""")

    /** Does [task] write a mail? */
    @JvmStatic
    fun applies(task: String?): Boolean = !task.isNullOrBlank() && MAIL.containsMatchIn(task) && WRITE.containsMatchIn(task)

    /** The first mail address the user typed in [task], or null. */
    @JvmStatic
    fun address(task: String?): String? = task?.let { ADDR.find(it)?.value?.trimEnd('.') }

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
    fun subject(task: String?): String? = task?.let { SUBJECT.find(it)?.groupValues?.get(1)?.trim()?.takeIf { s -> s.isNotEmpty() } }

    /** The mail's words the task gives ("test test test test 21 on the way"), or null. */
    @JvmStatic
    fun body(task: String?): String? {
        val t = task ?: return null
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

    /** What the task says to do before Send, in the task's order ([REGION], [WHATSAPP], [KEEP_NOTE]). */
    @JvmStatic
    fun before(task: String?): List<String> {
        if (!applies(task)) return emptyList()
        val part = beforePart(task!!)
        if (part.isBlank()) return emptyList()
        val found = listOfNotNull(
            SHOT_WORD.find(part)?.let { it.range.first to REGION },
            WHATSAPP_WORD.find(part)?.let { it.range.first to WHATSAPP },
            KEEP_WORD.find(part)?.let { it.range.first to KEEP_NOTE },
        )
        return found.sortedBy { it.first }.map { it.second }
    }

    /** What is still left of [before] (in order), given the steps [done]. */
    @JvmStatic
    fun pending(task: String?, done: Set<String>): List<String> = before(task).filter { it !in done }

    /** The words for a step left ("the screenshot of the To and Subject lines"). */
    @JvmStatic
    fun said(step: String): String = when (step) {
        REGION -> "the screenshot of part of the mail (screenshot_region)"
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
        val t = task ?: return null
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
        val t = task ?: return null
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
            REGION -> "screenshot_region of " + RegionShot.mailItems(task).ifEmpty { listOf("To", "Subject") }.joinToString(" and ") + ", named $name"
            WHATSAPP -> "send_screenshot of that picture (file $name) to " + (whatsAppContact(task) ?: "the contact") + " on WhatsApp"
            KEEP_NOTE -> "keep_note titled \"$name\" with that picture"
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
    const val K_SEND = "mail.send"

    /** The ledger key of a step before Send ([REGION], [WHATSAPP], [KEEP_NOTE]). */
    @JvmStatic
    fun key(step: String): String = when (step) {
        REGION -> K_REGION
        WHATSAPP -> K_WHATSAPP
        KEEP_NOTE -> K_KEEP
        else -> "mail.$step"
    }

    private val SEND_MAIL = Regex("""(?iu)(?<![\p{L}])send\s+(?:the\s+|a\s+|an\s+|this\s+|that\s+)?(?:e-?mail|mail)(?![\p{L}])|(?<![\p{L}])(?:e-?mail|mail)\s+(?:it\s+)?(?:to\s+)?[\w.+\-]+@""")

    /** Does [task] ask for the mail to be sent (not only written or drafted)? */
    @JvmStatic
    fun wantsSend(task: String?): Boolean = applies(task) && (THEN_SEND.containsMatchIn(task!!) || SEND_MAIL.containsMatchIn(task)) &&
        !(DRAFT.containsMatchIn(task) && !THEN_SEND.containsMatchIn(task) && !Regex("""(?iu)(?<![\p{L}])send(?![\p{L}])""").containsMatchIn(task))

    private val DRAFT = Regex("""(?iu)(?<![\p{L}])(?:draft|don'?t send|do not send)(?![\p{L}])""")

    /**
     * Phone test 22: the steps a mail task asks for, in its order, for the final checklist: the mail written (To,
     * subject, words), the steps before Send, then Send (when the task asks to send).
     */
    @JvmStatic
    fun wanted(task: String?): List<StepLedger.Wanted> {
        if (!applies(task)) return emptyList()
        val to = address(task) ?: "the address you typed"
        val name = keepTitle(task) ?: "the picture"
        val who = whatsAppContact(task) ?: "the contact"
        val out = mutableListOf(StepLedger.Wanted(K_COMPOSE, "Wrote the mail to $to in Gmail (To, subject and words filled in).", "Mail not written in Gmail"))
        for (s in before(task)) out += when (s) {
            REGION -> StepLedger.Wanted(K_REGION, "Took the screenshot of only the To and subject lines ($name).", "Screenshot of the To and subject lines not taken")
            WHATSAPP -> StepLedger.Wanted(K_WHATSAPP, "Sent the screenshot to $who on WhatsApp.", "Screenshot not sent to $who on WhatsApp")
            KEEP_NOTE -> StepLedger.Wanted(K_KEEP, "Saved the Keep note \"$name\".", "Keep note \"$name\" not saved")
            else -> StepLedger.Wanted(key(s), s, s)
        }
        if (wantsSend(task)) out += StepLedger.Wanted(K_SEND, "Sent the mail to $to from Gmail.", "Mail not sent")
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
    fun composeWays(to: String, subject: String?, body: String?, pkg: String = GMAIL): List<ComposeWay> {
        val uri = mailUri(to, subject, body)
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
    const val LOST = "Maya couldn't get back to the mail in Gmail (it looked for it in Gmail and in Drafts; it never writes a second copy), so it wasn't sent"

    // ------------------------------------------------------------------ r31: Gmail's view, and the mail from Recents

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

    private val RECENTS_AVOID = Regex("""(?iu)(close|remove|dismiss|clear|lock|app info|split|pin|freeform|small window|uninstall)""")

    /** The phone's Recents screen is in front (a launcher's window, or one called Recents / Overview). */
    @JvmStatic
    fun inRecents(s: LiteScreen): Boolean {
        val f = s.front ?: return false
        val p = f.pkg.orEmpty().lowercase()
        val t = f.title.orEmpty().lowercase()
        return p.contains("launcher") || p == "com.android.systemui" || t.contains("recent") || t.contains("overview")
    }

    /**
     * r31 (Gmail keeps a mail opened by Maya's share in its own task, ComposeActivityGmailExternal; Gmail's icon then
     * opens the inbox, not the mail): Gmail's cards on the Recents screen, best first: one that names the mail
     * (its [subject], or Compose), then the card itself before its small icon, tappable first, lower on the screen
     * (the card under its name). Never a close, lock or app-info button. Empty when Recents isn't in front.
     */
    @JvmStatic
    fun recentsCards(s: LiteScreen, subject: String?): List<LiteScreen.Item> {
        if (!inRecents(s)) return emptyList()
        val subj = LiteScreen.norm(subject.orEmpty()).takeIf { it.length >= 3 }
        val cards = s.items.filter { i ->
            val pkg = s.windows.getOrNull(i.window)?.pkg.orEmpty()
            val words = LiteScreen.norm(i.text + " " + i.desc)
            !i.editable && !pkg.startsWith(LiteScreen.OWN) && !pkg.startsWith(GMAIL) && !RECENTS_AVOID.containsMatchIn(words) &&
                (LiteScreen.norm(i.text).startsWith("gmail") || LiteScreen.norm(i.desc).startsWith("gmail") ||
                    (subj != null && words.contains(subj)) || (words.contains("compose") && words.contains("gmail")))
        }
        fun names(i: LiteScreen.Item): Boolean {
            val w = LiteScreen.norm(i.text + " " + i.desc)
            return (subj != null && w.contains(subj)) || w.contains("compose")
        }
        fun icon(i: LiteScreen.Item): Boolean = i.vid.contains("icon", true) || i.cls.contains("Image", true)
        return cards.sortedWith(compareByDescending<LiteScreen.Item> { names(it) }.thenBy { icon(it) }
            .thenByDescending { it.clickable }.thenByDescending { it.y })
    }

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
