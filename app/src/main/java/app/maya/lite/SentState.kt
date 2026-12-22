package app.maya.lite

import app.maya.approvals.TaskIntent
import app.maya.approvals.UiNode

/**
 * AP-1, phone test 18 ("send an SMS to big friend: Test message from Maya, please ignore", SMS Always rule): the SMS
 * went at the first step, but Maya read the screen too soon after Send, saw the words still in the box and went on.
 * In Google Messages the Send button then turned into a microphone, Maya asked to tap it ("record a voice message"),
 * the user said no, and the summary said only "Stopped: you said no." although the SMS had gone.
 *
 * - [after]: did the message go, from one read after Send? The box no longer holds the words (the newest outgoing
 *   bubble shows them), or the Send button turned into a microphone / voice-record button: sent.
 * - [extraLike] / [extraRefusal]: in a text task, Maya never taps the microphone, voice-record, attach, emoji, sticker
 *   or camera buttons of a messaging app (blocked like call buttons), unless the task asks for that (a voice note, a
 *   picture, a file, an emoji).
 *
 * Pure, for JVM tests; used by the quick helper (LiteAgent) and by the phone tools any agent calls (Tools).
 */
object SentState {
    enum class State {
        /** The message went. */
        SENT,

        /** The words are still in the box (and a Send button is there): it may not have gone. */
        IN_BOX,

        /** Nothing could be read. */
        UNKNOWN,
    }

    /** What one read of the screen after a Send press says about the message with these [words]. */
    @JvmStatic
    fun after(s: LiteScreen, words: String): State {
        if (s.items.isEmpty()) return State.UNKNOWN
        if (s.voiceInsteadOfSend()) return State.SENT
        return if (s.boxHolds(words)) State.IN_BOX else State.SENT
    }

    /**
     * The screen shows the message as gone, without a Send press seen by Maya: no box holds the words, and the
     * conversation shows them (its newest outgoing bubble) or the Send button turned into a microphone.
     */
    @JvmStatic
    fun shownAsSent(s: LiteScreen, words: String): Boolean {
        if (s.items.isEmpty() || words.isBlank() || s.boxHolds(words)) return false
        return s.voiceInsteadOfSend() || s.shows(LiteScreen.probe(words).take(60))
    }

    // ------------------------------------------------------------------ the buttons a text task never taps

    /** A microphone or voice-record button, by its words. */
    private val VOICE = Regex(
        """(?iu)(?<![\p{L}])(?:mic|microphone|voice(?: message| note| input| typing| recording| search| clip)?|""" +
            """record(?:ing)?(?: an?)?(?: voice| audio)?(?: message| note| clip)?|hold to record|audio(?: message| note| clip)?|""" +
            """dictat\w*|speech to text|speak)(?![\p{L}])""",
    )

    /** An attach, emoji, sticker, GIF or camera button, by its words. */
    private val ATTACH = Regex(
        """(?iu)(?<![\p{L}])(?:attach\w*|attachment\w*|add (?:an? )?(?:attachment|media|photo|picture|image|file|files|video)|""" +
            """show attach\w*|camera|take (?:a )?(?:photo|picture)|gallery|photos?|media|files?|documents?)(?![\p{L}])""",
    )
    private val EMOJI = Regex("""(?iu)(?<![\p{L}])(?:emoji\w*|emoticons?|smileys?|stickers?|gifs?|expressions?)(?![\p{L}])""")

    /** Ids of such buttons: mic_button, voice_note_btn, record_audio, attach, emoji_picker, camera_button, gallery… */
    private val EXTRA_ID = Regex(
        """(?i)(?:^|[_.:/ -])(?:mic|microphone|voice(?:_?(?:note|message|record|input|btn|button))?|record(?:_?(?:audio|voice))?|""" +
            """audio_?record|attach(?:ment)?s?|emoji\w*|camera|gallery|sticker\w*|gif)(?:_?(?:button|btn|icon|view|image|picker))?(?:$|[_.: -])""",
    )

    private fun labels(text: String?, desc: String?): List<String> = listOfNotNull(text, desc)
        .map { it.trim().replace(Regex("""\s+"""), " ") }
        // (phone test 19b: a microphone's label can be long, "Press and hold to record a voice message, release to
        // send": up to 100 characters and 16 words are read)
        .filter { it.isNotEmpty() && it.length <= 100 && it.split(' ').size <= 16 }

    /** A microphone / voice-record button, by its words. */
    @JvmStatic
    fun voiceLike(text: String?, desc: String?): Boolean = labels(text, desc).any { VOICE.containsMatchIn(it) }

    /** Which kind of extra button this is: "voice", "attach", "emoji", or null (none of them). */
    @JvmStatic
    fun extraKind(n: UiNode): String? {
        if (n.editable || TaskIntent.callLike(n)) return null // (a call button has its own rule: TaskIntent)
        val w = labels(n.text, n.desc)
        if (w.any { VOICE.containsMatchIn(it) }) return "voice"
        if (w.any { EMOJI.containsMatchIn(it) }) return "emoji"
        if (w.any { ATTACH.containsMatchIn(it) }) return "attach"
        if (w.isNotEmpty()) return null // (a labelled button whose words are none of these: its id doesn't decide)
        val id = n.id?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: return null
        val m = EXTRA_ID.find(id) ?: return null
        val v = m.value.lowercase()
        return when {
            Regex("mic|voice|record|audio").containsMatchIn(v) -> "voice"
            Regex("emoji|sticker|gif").containsMatchIn(v) -> "emoji"
            else -> "attach"
        }
    }

    @JvmStatic
    fun extraLike(n: UiNode): Boolean = extraKind(n) != null

    /** Tasks that do ask for a voice note, a picture or file, or an emoji (then those buttons may be used). */
    private val ASKS_VOICE = Regex("""(?iu)(?<![\p{L}])(?:voice|audio|record|recording)(?![\p{L}])""")
    private val ASKS_ATTACH = Regex(
        """(?iu)(?<![\p{L}])(?:photos?|pictures?|pics?|images?|screenshots?|screen ?shots?|files?|documents?|pdfs?|attach\w*|""" +
            """videos?|tables?|locations?|camera|gallery|selfies?)(?![\p{L}])""",
    )
    private val ASKS_EMOJI = Regex("""(?iu)(?<![\p{L}])(?:emojis?|stickers?|gifs?|smileys?)(?![\p{L}])""")

    /**
     * The refusal for a tap in this task, or null: in a text task, in a messaging app ([pkg]; null: not known), a tap
     * on a microphone, voice-record, attach, emoji or camera button never happens, unless the task asks for that.
     */
    @JvmStatic
    fun extraRefusal(task: String?, pkg: String?, target: List<UiNode>): String? {
        if (target.isEmpty() || !TaskIntent.textOnly(task)) return null
        if (pkg != null && !MessageGuard.contactsPlace(pkg)) return null
        val asked = TaskIntent.instruction(task)
        for (n in target) {
            val allowed = when (extraKind(n)) {
                null -> true
                "voice" -> ASKS_VOICE.containsMatchIn(asked)
                "emoji" -> ASKS_EMOJI.containsMatchIn(asked)
                else -> ASKS_ATTACH.containsMatchIn(asked)
            }
            if (!allowed) return REFUSE_EXTRA
        }
        return null
    }

    const val REFUSE_EXTRA = "BLOCKED by Maya: this task sends a text, so Maya doesn't tap the microphone, voice-record, " +
        "attach, emoji or camera buttons (nothing was tapped). If the Send button turned into a microphone, the box " +
        "is empty: the message already went. Use done."

    /** What the model is told when Maya sees from the screen that the message went. */
    const val SEEN_SENT = "SENT: the box is empty and the conversation shows the message (or Send turned into a " +
        "microphone), so it went. It is done: don't press anything else for it. Use done, or do the rest of the task."
}
