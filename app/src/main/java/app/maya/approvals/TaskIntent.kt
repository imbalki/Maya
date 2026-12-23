package app.maya.approvals

import java.util.concurrent.ConcurrentHashMap

/**
 * AP-1, AP-6, phone test 15 (Google Messages, RCS: "send an SMS to big friend: Test message from Maya, please ignore"
 * typed the words and then CALLED big friend instead of pressing Send; the contact's Always rule for calls let it go
 * without a card): what the task in a chat asks for, so Maya never places a call the user didn't ask for.
 *
 * - A text task (SMS, WhatsApp, a message, a share) that doesn't ask for a call never calls: taps on call buttons
 *   (Call, Voice call, Video call, Dial, Phone, ids with call/dial/voip), tel: links, call intents and the call tool are
 *   refused with a clear line for the model ([REFUSE_CALL]).
 * - Always rules are per channel: a call's Always only counts when the task itself asks for a call. Any other call
 *   (a task that isn't a call, or one Maya can't read) gets the card, whatever the rule says.
 *
 * Pure: the task text is registered by the run that knows it (the quick helper) or read from the chat (Tools).
 */
object TaskIntent {
    private val tasks = ConcurrentHashMap<String, String>()

    /** A run in this chat (key: the chat's id) starts on this task. */
    @JvmStatic
    fun begin(key: String?, task: String?) {
        if (key == null) return
        if (task.isNullOrBlank()) tasks.remove(key) else tasks[key] = task
        if (tasks.size > 64) tasks.keys.firstOrNull { it != key }?.let { tasks.remove(it) }
    }

    /** The task a run in this chat works on now, or null. */
    @JvmStatic
    fun task(key: String?): String? = key?.let { tasks[it] }

    /** The run ended. */
    @JvmStatic
    fun end(key: String?) {
        if (key != null) tasks.remove(key)
    }

    /** r36 (memory): how many runs' tasks are held now (0 once every run has ended). */
    @JvmStatic
    fun size(): Int = tasks.size

    // ------------------------------------------------------------------ what the task asks for

    /** Quoted words and what follows "saying"/a colon: the message itself, which may hold "call me later". */
    private val QUOTED = Regex("""("[^"]*"|“[^”]*”|‘[^’]*’|«[^»]*»|(?<![\p{L}])'[^']{2,}'(?![\p{L}]))""")
    private val BODY = Regex(
        """(?iu)(?::|\s(?:saying|that says|which says|with the (?:text|message|words|note)|with a (?:short )?note|text:|message:|""" +
                """the message|telling (?:him|her|them)|to say|and say|asking (?:him|her|them)?)\s).*$"""
    )

    /** A call asked for: call, dial, ring, a voice or video call, phone someone. */
    private val CALL_ASK = Regex(
        """(?iu)(?<![\p{L}])(?:call|calls|calling|dial|dialing|dialling|redial|ring|ring up|video ?call|voice ?call|audio ?call|""" +
                """phone call|make a call|place a call|give (?:\S+ )?a (?:call|ring)|कॉल|फोन करो|फ़ोन करो|அழை|கால்)(?![\p{L}])"""
    )
    private val PHONE_VERB = Regex("""(?iu)(?:^|(?:\band|\bthen|,|\.)\s+)phone\s+(?!app\b|number\b|settings\b)\S""")

    /** A text asked for: SMS, a message, WhatsApp, a share, a reply, an email. */
    private val TEXT_ASK = Regex(
        """(?iu)(?<![\p{L}])(?:sms|smses|text|texts|texting|message|messages|msg|whatsapp|telegram|signal|send|reply|""" +
                """share|e-?mail|mail|dm|rcs|मैसेज|संदेश|மெசேஜ்|செய்தி)(?![\p{L}])"""
    )

    /** The task without the message's own words (what comes after "saying", a colon, or in quotes). */
    @JvmStatic
    fun instruction(task: String?): String {
        val t = task?.trim() ?: return ""
        return BODY.replace(QUOTED.replace(t, " "), " ").trim()
    }

    /** Does the task ask for a call (not just mention one inside the message's words)? */
    @JvmStatic
    fun asksCall(task: String?): Boolean {
        val i = instruction(task)
        return CALL_ASK.containsMatchIn(i) || PHONE_VERB.containsMatchIn(i)
    }

    /** Does the task ask to send a text (SMS, WhatsApp, a message, a share) without asking for a call too? */
    @JvmStatic
    fun textOnly(task: String?): Boolean {
        if (task.isNullOrBlank()) return false
        val i = instruction(task)
        return TEXT_ASK.containsMatchIn(i) && !asksCall(task)
    }

    /** How a call Maya found (a Call button, a call tool, a tel: link) goes in a task. */
    enum class CallRule {
        /** The task is a text: no call, no card (the model is told to use Send). */
        REFUSE,

        /** The task didn't ask for a call (or Maya can't read it): the card, even with an Always rule. */
        CARD,

        /** The task asks for a call: the user's rules for calls (Always, Never) apply. */
        RULES,
    }

    /**
     * AP-1, phone test 23 (a Gmail task cut short, Maya looked for the address in the Phone app and tapped a favourite,
     * which dialled at once): a task that doesn't ask for a call never calls, whatever it is (a text, a mail, a search,
     * Settings). Only a task Maya can't read (none registered) gets the card.
     */
    @JvmStatic
    fun callRule(task: String?): CallRule = when {
        task.isNullOrBlank() -> CallRule.CARD
        asksCall(task) -> CallRule.RULES
        else -> CallRule.REFUSE
    }

    /**
     * AP-6, phone test 23: a call's Always counts only when the task itself asks for a call to that contact ([contact]
     * by name, or [number]). A call task that names someone else (or no one) gets the card for this call.
     */
    @JvmStatic
    @JvmOverloads
    fun callRuleFor(task: String?, contact: String?, number: String? = null): CallRule {
        val r = callRule(task)
        if (r != CallRule.RULES) return r
        return if (namesContact(task, contact, number)) CallRule.RULES else CallRule.CARD
    }

    private val DIGIT_RUN = Regex("""\+?\d[\d \-().]{5,}\d""")

    /** Does the task's instruction (not the message's words) name this contact, by name or by number? */
    @JvmStatic
    @JvmOverloads
    fun namesContact(task: String?, contact: String?, number: String? = null): Boolean {
        val t = task?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val said = " " + Contact.normName(instruction(t)) + " "
        val name = contact?.let { Contact.normName(it) }?.takeIf { it.isNotEmpty() && Channels.digits(contact) == null }
        if (name != null && said.contains(" $name ")) return true
        val theirs = listOfNotNull(Channels.digits(number), Channels.digits(contact))
        if (theirs.isEmpty()) return false
        val typed = DIGIT_RUN.findAll(t).mapNotNull { Channels.digits(it.value) }.toList()
        return typed.any { d -> theirs.any { Channels.sameNumber(it, d) } }
    }

    /** What the model is told when a call is refused in a text task. */
    const val REFUSE_CALL = "BLOCKED by Maya: this task is a text, not a call, so Maya places no call (nothing was " +
            "called). To send the message, tap the Send button next to the message box (its label is Send, Send SMS, " +
            "Send message or the SIM), or press the keyboard's Send key. Never tap Call, Voice call, Video call or Dial."

    /** AP-1, phone test 23: what the model is told when a call is refused in a task that isn't a text or a call. */
    const val NOT_A_CALL = "BLOCKED by Maya: this task doesn't ask for a call, so Maya places no call (nothing was " +
            "called). Never tap Call, a contact's tile or a number in the Phone app. If the task is missing a detail " +
            "(who it goes to, an email address, a number), use ask_user to ask the user."

    /** The refusal for a call in this task, or null when a call may go on (to the card or the user's rules). */
    @JvmStatic
    fun callRefusal(task: String?): String? = when {
        callRule(task) != CallRule.REFUSE -> null
        textOnly(task) -> REFUSE_CALL
        else -> NOT_A_CALL
    }

    // ------------------------------------------------------------------ the button

    /**
     * A button that places a call by its words, as its whole label: Call, Voice call, Video call, Start video call,
     * Dial, Redial, Phone, Phone call, Call button; or "Call Asha", "Video call +91 98765 43210" ([CommitGuard.isCallLabel]).
     * Not a chat line or a list ("Call me later", "Call log", "Calls", "Missed call from Asha").
     */
    private val CALL_LABEL = Regex(
        """(?iu)^[^\p{L}]*(?:start (?:an? )?|make (?:an? )?|place (?:an? )?|join )?(?:voice |video |audio |phone |meet |whatsapp |""" +
                """wi-?fi |hd |volte )?(?:call|dial|redial|voip)(?: button| now)?[^\p{L}\d]*$|^[^\p{L}]*phone(?: call)?[^\p{L}]*$|""" +
                """^[^\p{L}]*(?:कॉल करें|कॉल|அழை|appeler|llamar|anrufen|chiama|позвонить|拨打|発信)[^\p{L}]*$"""
    )

    /** Ids of call buttons: action_call, call_button, menu_call, voice_call, video_call_button, dial…, voip. */
    private val CALL_ID = Regex(
        """(?i)(?:^|[_.:/ -])(?:call|dial|redial|voip|voicecall|videocall|audiocall|callbutton|phonecall|startcall|makecall)(?:$|[_.: -])"""
    )

    /**
     * Ids that hold the word but open a list, not a call (the call log, a Calls tab, call settings). Phone test 24
     * (Google Keep's "+" button, id speed_dial_create_close_button, was taken for a Dial button and every tap in Keep
     * was refused): Material's "speed dial" (a button that opens more buttons) places no call, in any app.
     */
    private val NOT_CALL_ID = Regex("""(?i)(log|history|tab|list|setting|ringtone|record|filter|block|speed_?dial|speeddial|fab_?dial)""")

    /**
     * Phone test 24: apps with no way to place a call from a tap (notes, calculator, clock, camera, gallery, files).
     * A label there that reads like a call ("Call Mom" as a note's title) is the app's own text, never a call button.
     */
    private val NO_CALL_APPS = setOf(
        "com.google.android.keep", "com.google.android.calculator", "com.coloros.calculator", "com.oplus.calculator",
        "com.android.calculator2", "com.google.android.deskclock", "com.coloros.alarmclock", "com.oplus.alarmclock",
        "com.android.deskclock", "com.oplus.camera", "com.coloros.camera", "com.android.camera", "com.google.android.GoogleCamera",
        "com.coloros.gallery3d", "com.oplus.gallery", "com.google.android.apps.photos", "com.coloros.filemanager",
        "com.google.android.apps.nbu.files", "com.coloros.note", "com.oplus.note", "com.samsung.android.app.notes",
    )

    /** Is [pkg] an app where no tap places a call (Keep, Calculator, Clock…)? */
    @JvmStatic
    fun noCallApp(pkg: String?): Boolean = pkg?.trim()?.lowercase()?.let { p -> NO_CALL_APPS.any { it.lowercase() == p } } == true

    /** One node that looks like a call button: its label, its description or its id say call, dial, voip. */
    @JvmStatic
    fun callLike(n: UiNode): Boolean {
        if (n.editable) return false
        val words = listOfNotNull(n.text, n.desc).map { it.trim().replace(Regex("""\s+"""), " ") }
            .filter { it.isNotEmpty() && it.length <= 60 && it.split(' ').size <= 8 }
        if (words.any { CALL_LABEL.matches(it) || CommitGuard.isCallLabel(it) }) return true
        val id = n.id?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: return false
        return CALL_ID.containsMatchIn(id) && !NOT_CALL_ID.containsMatchIn(id)
    }

    /** Does a tap on these nodes (the node, its button, the button's label children) press a call button? */
    @JvmStatic
    fun callLike(target: List<UiNode>): Boolean = target.any { callLike(it) }

    /**
     * AP-1, phone test 15: the refusal for a tap in this task, or null: in a text task a tap on a call button never
     * happens (whatever the user's Always for calls says).
     */
    @JvmStatic
    fun tapRefusal(task: String?, target: List<UiNode>): String? =
        if (target.isNotEmpty() && callLike(target)) callRefusal(task) else null

    /** The same, in the app [pkg]: in an app where no tap places a call ([noCallApp]) nothing is refused as a call. */
    @JvmStatic
    fun tapRefusal(task: String?, pkg: String?, target: List<UiNode>): String? =
        if (noCallApp(pkg)) null else tapRefusal(task, target)

    /** A link or intent that places or dials a call: tel:, voicemail:, android.intent.action.CALL / DIAL. */
    private val CALL_URL = Regex("""(?i)^\s*(?:tel:|voicemail:|intent:.*action=android\.intent\.action\.(?:call|dial|call_button|call_privileged))""")
    private val CALL_ACTION = Regex("""(?i)android\.intent\.action\.(?:CALL|DIAL|CALL_BUTTON|CALL_PRIVILEGED|CALL_EMERGENCY)(?![\w.])|(?<![\w])tel:""")

    @JvmStatic
    fun callUrl(url: String?): Boolean = url != null && CALL_URL.containsMatchIn(url)

    /** A shell command that starts a call (am start -a android.intent.action.CALL, a tel: link, telecom add-call). */
    @JvmStatic
    fun callCommand(cmd: String?): Boolean = cmd != null &&
            (CALL_ACTION.containsMatchIn(cmd) || Regex("""(?i)\btelecom\s+(?:add-call|place-call)|\bservice\s+call\s+phone\b""").containsMatchIn(cmd))
}
