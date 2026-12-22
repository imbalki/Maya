package app.maya.lite

import app.maya.approvals.TaskIntent
import org.json.JSONObject

/**
 * AP-1, phone test 20 ("send an SMS to big friend: Test message from Maya, please ignore"): one SMS went, then the
 * model tapped the microphone where Send had been and then the contact's title (its details opened), and the summary
 * said "Not sent … found no box to type in". Maya had never asked for the SMS permission (an earlier "asked once"
 * mark stopped it). An SMS task is now Maya's own steps from start to end, with no model-driven tap:
 *
 * 1. Who and the words come from the task itself ([parse]); only where they can't be read is the model asked, once, for
 *    the two as JSON ([extractPrompt] / [extracted]): words only, never the screen.
 * 2. On the first SMS task without SEND_SMS, Maya's own card asks "Let Maya send texts directly?" ([ACCESS_QUESTION]);
 *    Allow brings Android's question (SEND_SMS, READ_SMS for the proof, phone state for the SIM).
 * 3. With SEND_SMS: SmsManager from the default SIM (or the one the user picks), Android's sent result decides.
 *    Without: the default SMS app on the conversation with the words filled in, its Send button pressed once (by its
 *    words, else by the app's id for it, [sendById]), then the box, the bubble and the sent box say whether it went.
 * 4. The task ends there, sent or not. The model never gets the screen in an SMS task.
 *
 * Pure, for JVM tests.
 */
object SmsTask {
    data class Ask(val contact: String, val text: String)

    /**
     * Is [task] one SMS (not WhatsApp, not a call, nothing after it)? Then Maya does it with its own steps.
     */
    @JvmStatic
    fun applies(task: String?): Boolean {
        if (task.isNullOrBlank()) return false
        if (!MessageGuard.smsTask(task) || TaskIntent.asksCall(task)) return false
        if (SendTask.moreAfterSend(task)) return false
        // a text "in Messages" is still an SMS; a picture, a screenshot or a file isn't one Maya sends this way
        return !PICTURE.containsMatchIn(TaskIntent.instruction(task))
    }

    private val PICTURE = Regex("""(?iu)(?<![\p{L}])(?:photos?|pictures?|pics?|images?|screen ?shots?|files?|videos?|voice|audio|mms)(?![\p{L}])""")

    /**
     * Who and the words, read from the task: "send an SMS to big friend: Test message", "text Asha saying I'm late",
     * "sms 9876543210 that the meeting moved", "send a text message to Ravi with the message \"on my way\"". Null when
     * either part can't be read.
     */
    @JvmStatic
    fun parse(task: String?): Ask? {
        val t = task?.trim()?.replace(Regex("""\s+"""), " ") ?: return null
        val m = ASK.find(t) ?: return null
        val who = cleanWho(m.groupValues[1])
        val words = cleanWords(m.groupValues[2])
        if (who.isEmpty() || words.isEmpty()) return null
        return Ask(who, words)
    }

    /** "send (an) sms / (a) text (message) / (a) message (to) WHO : | saying | that says | that | with the message WORDS". */
    private val ASK = Regex(
        """(?iu)^(?:please |pls |can you |could you |maya,? )*(?:send|text|sms|message|msg)(?: (?:an?|the))?""" +
            """(?: (?:sms|text message|text|message|msg))?(?: (?:message))?(?: (?:to|for))? (.+?)""" +
            """(?:\s*:\s*| saying(?:\s*:\s*|\s+)| that says(?:\s*:\s*|\s+)| which says(?:\s*:\s*|\s+)| telling (?:him|her|them)(?:\s*:\s*|\s+)| to say(?:\s*:\s*|\s+)|""" +
            """ with (?:the |a )?(?:text|message|words|note)(?:\s*:\s*|\s+)| that )(.+)$""",
    )

    /**
     * Phone test 21 r24 ("send an SMS to big friend saying: Test message…" looked for "Big Friend saying" in the
     * contacts): "saying:", "that says:" and the rest take a colon after them. Without any of those words, "text X Y":
     * a phone number first, or the longest start of the rest (up to 4 words) that [isContact] knows, is who; the rest
     * is the words. Null when that can't be told.
     */
    @JvmStatic
    fun parse(task: String?, isContact: java.util.function.Predicate<String>?): Ask? {
        parse(task)?.let { return it }
        val t = task?.trim()?.replace(Regex("""\s+"""), " ") ?: return null
        val m = LOOSE.find(t) ?: return null
        val rest = m.groupValues[1].trim()
        NUMBER_HEAD.find(rest)?.let { n ->
            val words = cleanWords(rest.substring(n.range.last + 1))
            val who = n.groupValues[1].trim()
            if (words.isNotEmpty() && who.count { it.isDigit() } >= 3) return Ask(who, words)
        }
        if (isContact == null) return null
        val parts = rest.split(' ')
        for (k in minOf(4, parts.size - 1) downTo 1) {
            val who = cleanWho(parts.take(k).joinToString(" "))
            val words = cleanWords(parts.drop(k).joinToString(" "))
            if (who.isEmpty() || words.isEmpty()) continue
            if (isContact.test(who)) return if (LINK_WORD.containsMatchIn(words)) null else Ask(who, words)
        }
        return null
    }

    /** "text / send an SMS (to) REST": who and the words with nothing between them. */
    private val LOOSE = Regex(
        """(?iu)^(?:please |pls |can you |could you |maya,? )*(?:send|text|sms|message|msg)(?: (?:an?|the))?""" +
            """(?: (?:sms|text message|text|message|msg))?(?: (?:message))?(?: (?:to|for))? (.+)$""",
    )

    /** Words that start a description, not the message ("to let them know …", "about …"): the model reads those. */
    private val LINK_WORD = Regex("""(?iu)^(?:to|that|and|about|saying|say|tell|telling|let|letting|ask|asking|regarding|re|via|by|with|from|for|on|in|if|whether)(?![\p{L}])""")

    /** A phone number at the start ("+91 98765 43210 on my way"). */
    private val NUMBER_HEAD = Regex("""^(\+?\d[\d\- ]{4,18}\d)(?=\s+\D)""")

    private fun cleanWho(s: String): String = s.trim()
        .replace(Regex("""(?iu)\s+(?:by|via|over|on|through|using) (?:sms|text|messages?)$"""), "")
        .replace(Regex("""(?iu)^(?:my |the )"""), "")
        .trim().trim('"', '\u201C', '\u201D', '\'', ',', '.')
        .trim()

    private fun cleanWords(s: String): String {
        var w = s.trim()
            .replace(Regex("""(?iu)\s+(?:by|via|over|through|using) (?:sms|text)$"""), "")
            .trim()
        // the words in quotes: just what is inside
        val q = Regex("""^["\u201C\u2018'](.+)["\u201D\u2019']$""").find(w)
        if (q != null) w = q.groupValues[1].trim()
        return w
    }

    /** What the model is asked when the task's words can't be read by [parse] (words only, never a step). */
    @JvmStatic
    fun extractPrompt(task: String): List<Pair<String, String>> = listOf(
        "system" to "You read one request to send an SMS. Reply with ONE JSON object and nothing else: " +
            "{\"contact\":\"who it goes to (a name or a phone number, as written)\",\"text\":\"the exact words to send\"}. " +
            "If either is missing, use an empty string for it.",
        "user" to task,
    )

    /** The model's answer to [extractPrompt], or null when it lacks who or the words. */
    @JvmStatic
    fun extracted(answer: String?): Ask? {
        val a = answer ?: return null
        val start = a.indexOf('{')
        val end = a.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try {
            val o = JSONObject(a.substring(start, end + 1))
            val who = cleanWho(o.optString("contact"))
            val words = cleanWords(o.optString("text"))
            if (who.isEmpty() || words.isEmpty()) null else Ask(who, words)
        } catch (e: Exception) {
            null
        }
    }

    /** The answer when the SMS didn't go: who, and why in Maya's own words (never the screen's other text). */
    @JvmStatic
    fun notSent(who: String, why: String): String {
        val w = why.trim().lineSequence().firstOrNull()?.trim().orEmpty().removePrefix("ERROR:").trim()
        return "The SMS to $who wasn't sent" + (if (w.isEmpty()) "." else ": " + w.trimEnd('.') + ".")
    }

    /** Said when neither the task nor the model gave who and the words. */
    const val UNCLEAR = "I couldn't tell who to text or what to say. Try: send an SMS to Asha: running 10 minutes late."

    // ------------------------------------------------------------------ the permission card

    const val ACCESS_QUESTION = "Let Maya send texts directly?"
    const val ACCESS_WHY = "Maya then sends your SMS itself (after your OK on each one) and checks that it went, " +
        "instead of tapping through the Messages app."
    const val ALLOW = "Allow"
    const val NOT_NOW = "Not now"

    /** The card's question, with its line under it. */
    @JvmStatic
    fun accessCard(): String = "$ACCESS_QUESTION $ACCESS_WHY"

    /** Did the user pick Allow (a button, or typed yes) on that card? */
    @JvmStatic
    fun allowed(answer: String?): Boolean {
        val t = answer?.trim() ?: return false
        if (!t.startsWith("ANSWER", ignoreCase = true)) return false
        val said = ContactMatch.norm(t.substringAfter(':').trim().trim('"', '\u201c', '\u201d', ' ', '.', '!'))
        return said == "allow" || said == "yes" || said == "ok" || said == "okay" || said.startsWith("allow ") || said.startsWith("yes ")
    }

    /** Said in the chat after Allow when Android didn't give the permission (asked before, "don't ask again"). */
    const val ANDROID_SAID_NO = "Android didn't allow Maya to send texts, so Maya uses the Messages app. You can allow " +
        "it in Android's settings: Apps, Maya, Permissions, SMS."

    // ------------------------------------------------------------------ the Send button by the app's id

    /** Ids of an SMS app's Send button: send_message_button, send_button, Compose:Draft:Send, sendButton… */
    private val SEND_ID = Regex("""(?i)(?:^|[_.:/ -])send(?:_?(?:message|msg|sms|mms|button|btn|icon|view|image|fab|container))*(?:$|[_.:/ -])""")
    private val NOT_SEND_ID = Regex("""(?i)(?:schedul|later|sticker|attach|emoji|gallery|camera|voice|mic|record|audio)""")

    /** Is this id the Send button's? */
    @JvmStatic
    fun sendId(vid: String?): Boolean {
        val id = vid?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        return SEND_ID.containsMatchIn(id) && !NOT_SEND_ID.containsMatchIn(id)
    }

    /** The Send button by the app's own id (no telling words on it), or null. */
    @JvmStatic
    fun sendById(s: LiteScreen): LiteScreen.Item? = s.items.filter {
        it.enabled && !it.covered && !it.editable && sendId(it.vid) && !LiteScreen.callLike(it) &&
            s.windows.getOrNull(it.window)?.pkg?.startsWith(LiteScreen.OWN) != true
    }.maxByOrNull { it.y }

    /** The SMS app's Send button: by its words, the unnamed icon beside the box, else by its id. */
    @JvmStatic
    fun sendButton(s: LiteScreen): LiteScreen.Item? = s.sendButton() ?: sendById(s)

    /** How many reads (a short wait apart) Maya gives the SMS app to show its conversation before it says no box. */
    const val OPEN_READS = 6

    /** The wait (ms) between those reads. */
    const val OPEN_WAIT_MS = 700L
}
