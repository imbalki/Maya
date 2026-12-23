package app.maya.lite

import app.maya.approvals.CommitGuard
import app.maya.approvals.TaskIntent
import app.maya.approvals.UiNode
import java.util.concurrent.ConcurrentHashMap

/**
 * AP-1, phone test 16 ("send an SMS to big friend: Test message from Maya, please ignore", the contact has an SMS
 * Always rule): one SMS went, but Maya pressed Send three times, then opened the contact's details for no reason, and
 * its summary said "sent" and "not sent" together. A one-message task is one press of Send:
 *
 * - [SentMessages]: what went in this run (Maya's own send, or a Send press after which the box was empty). Another
 *   Send press is refused when the box is empty (nothing left to send), when it holds the same words to the same
 *   person again, or when the task asks for one message only and it already went.
 * - [detailsRefusal]: in a text task, Maya never opens the contact's details, info or profile in a messaging, phone
 *   or contacts app, and never opens the Contacts app (Maya finds the contact itself).
 *
 * Used by the quick helper (LiteAgent) and by the phone tools any agent calls (Tools). Pure, for JVM tests.
 */
object MessageGuard {
    /** A control that opens a contact's or a chat's details, by its whole label. */
    private val DETAILS_LABEL = Regex(
        """(?iu)^[^\p{L}]*(?:view |see |open |show )?(?:contact|contact (?:info|information|details|card)|details|info|""" +
            """conversation (?:details|info|information|settings)|chat (?:info|details|settings)|group (?:info|details)|""" +
            """people (?:&|and) options|profile|view profile|profile (?:photo|picture)|contact (?:photo|picture|avatar)|avatar|""" +
            """add (?:to )?contacts?|add contact|create (?:new )?contact|new contact|about)[^\p{L}]*$""",
    )

    /** Ids of such controls: contact_photo, avatar, conversation_details, contact_info, profile_picture… */
    private val DETAILS_ID = Regex(
        """(?i)(?:^|[_.:/ -])(?:contact_?(?:photo|picture|info|details|avatar|badge|card)|avatar|conversation_?(?:info|details|settings)|""" +
            """chat_?(?:info|details)|profile_?(?:photo|picture|image|pic)?|details|info)(?:$|[_.: -])""",
    )

    /** One node that opens a contact's details (its words or its id say so). */
    @JvmStatic
    fun detailsLike(n: UiNode): Boolean {
        if (n.editable) return false
        val words = listOfNotNull(n.text, n.desc).map { it.trim() }.filter { it.isNotEmpty() && it.length <= 40 }
        if (words.any { DETAILS_LABEL.matches(it) }) return true
        val id = n.id?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: return false
        return DETAILS_ID.containsMatchIn(id)
    }

    /** An app where a contact's details open: messaging, SMS, the phone app, the contacts app. */
    @JvmStatic
    fun contactsPlace(pkg: String?): Boolean {
        if (pkg == null) return false
        if (pkg.contains("contacts", ignoreCase = true)) return true
        return when (CommitGuard.appKind(pkg)) {
            CommitGuard.AppKind.SMS, CommitGuard.AppKind.CHAT, CommitGuard.AppKind.DIALER -> true
            else -> false
        }
    }

    /** Is this the phone's contacts app (by its package)? */
    @JvmStatic
    fun contactsApp(pkg: String?): Boolean = pkg != null && pkg.contains("contacts", ignoreCase = true)

    /**
     * The refusal for a tap in this task, or null: in a text task, in a messaging, phone or contacts app, a tap that
     * opens the contact's details (or anything at all in the Contacts app) never happens.
     */
    @JvmStatic
    fun detailsRefusal(task: String?, pkg: String?, target: List<UiNode>): String? {
        if (target.isEmpty() || !TaskIntent.textOnly(task) || !contactsPlace(pkg)) return null
        if (contactsApp(pkg) || target.any { detailsLike(it) }) return DETAILS_REFUSAL
        return null
    }

    /** Names of the Contacts app (open_app). */
    private val CONTACTS_NAMES = setOf("contacts", "contact", "people", "phone book", "phonebook", "address book")

    /** Names of an SMS app (open_app): the quick helper sends an SMS itself (send_sms) instead. */
    private val SMS_NAMES = setOf("messages", "message", "messaging", "sms", "google messages", "text messages", "mms")

    @JvmStatic
    fun contactsName(name: String?): Boolean = name != null && LiteScreen.norm(name) in CONTACTS_NAMES

    @JvmStatic
    fun smsAppName(name: String?): Boolean = name != null && LiteScreen.norm(name) in SMS_NAMES

    /** Does the task ask for an SMS (not WhatsApp or another app)? */
    @JvmStatic
    fun smsTask(task: String?): Boolean {
        val i = TaskIntent.instruction(task)
        return SMS_WORD.containsMatchIn(i) && !OTHER_APP.containsMatchIn(i)
    }

    private val SMS_WORD = Regex("""(?iu)(?<![\p{L}])(sms|text message|text|texts|message)(?![\p{L}])""")
    private val OTHER_APP = Regex("""(?iu)(?<![\p{L}])(whatsapp|telegram|signal|instagram|facebook|messenger|e-?mail|gmail|slack|teams)(?![\p{L}])""")

    const val DETAILS_REFUSAL = "BLOCKED by Maya: this task only sends a message, so Maya doesn't open the contact's " +
        "details, info or profile, or the Contacts app (nothing was tapped). Maya finds the contact itself. If the " +
        "message already went, use done; if not, use send_sms or whatsapp with the contact's name."

    const val USE_SEND_SMS = "Not opened: for an SMS, use send_sms with the contact's name and the words. Maya sends it " +
        "itself (or in Messages when it has to) and checks that it went, so there's no need to open Messages."

    const val ALREADY_SENT_EMPTY = "BLOCKED by Maya: Send was already pressed for this message and the box is empty, " +
        "so the message went (nothing was tapped now). Don't press Send again. Use done and say it was sent."

    const val ALREADY_SENT = "BLOCKED by Maya: this same message to this person already went in this task (nothing " +
        "was tapped now). It is never sent twice. Use done and say it was sent."

    const val ONE_MESSAGE = "BLOCKED by Maya: this task asks for one message and it already went (nothing was tapped " +
        "now). Use done and say it was sent."

    /**
     * AP-1, phone test 19b: Maya's phone tools read a send's button again right before the tap; another button there
     * now (Google Messages swaps Send for a microphone once the message went) isn't tapped.
     */
    const val SEND_MOVED = "BLOCKED by Maya: the Send button changed just before the tap (it may have turned into a " +
        "microphone because the message already went), so nothing was tapped. Read the screen: if the box is empty, " +
        "the message went. Use done."

    /** AP-1, phone test 19b: a Send tap Maya would have made again by its place, where another button is now. */
    const val SEND_GONE = "BLOCKED by Maya: the Send button is no longer where it was (the app put another button in " +
        "its place, so the message most likely went), and Maya didn't tap that spot. Use done."

    /** Refusals that say the message already went (a send Maya recorded). */
    private val RECORDED = listOf(ALREADY_SENT_EMPTY, ALREADY_SENT, ONE_MESSAGE)

    /** Refusals that say the message most likely went (Send turned into something else). */
    private val LIKELY = listOf(SentState.REFUSE_EXTRA, SEND_MOVED, SEND_GONE)

    private fun has(text: String?, list: List<String>): Boolean {
        val t = text?.trim() ?: return false
        return list.any { t.contains(it.take(70)) }
    }

    /** AP-1, phone test 19b: a guard's answer says the message already went ("use done"): the run ends there. */
    @JvmStatic
    fun wentRefusal(text: String?): Boolean = has(text, RECORDED) || has(text, LIKELY)

    /** The guard's answer rests on a send Maya recorded (not only on what the screen shows now). */
    @JvmStatic
    fun recordedRefusal(text: String?): Boolean = has(text, RECORDED)

    /** The note after a Send press that Maya confirmed (the box is empty now). */
    const val SENT_NOW = "SENT: the box is empty now, so the message went. It is done: don't press Send again and " +
        "don't open the contact. Use done, or do the rest of the task."

    /** The note after a Send press when the words are still in the box. */
    const val STILL_IN_BOX = "Send was pressed, but the words are still in the box: the message may not have gone. " +
        "Read the screen before pressing Send again."

    // ------------------------------------------------------------------ the phone tools' memory, per chat

    private val chats = ConcurrentHashMap<String, SentMessages>()

    /** What went in this chat's run (a new one when the chat has none). */
    @JvmStatic
    fun forChat(chat: String): SentMessages = chats.computeIfAbsent(chat) { SentMessages() }.also {
        if (chats.size > 64) chats.keys.firstOrNull { k -> k != chat }?.let { k -> chats.remove(k) }
    }

    /** A run starts in this chat: nothing went yet. */
    @JvmStatic
    fun runStarted(chat: String?) {
        if (chat != null) chats.remove(chat)
    }

    /** r36 (memory): how many chats' sent messages are held now (0 once every run has ended). */
    @JvmStatic
    fun size(): Int = chats.size
}

/**
 * AP-1, phone test 16: the messages that went in one run, by whom (as read: a contact's name, the chat's title, or
 * null when unknown) and their words, and whether another press of Send may go ahead. Thread-safe.
 */
class SentMessages {
    data class Sent(val who: String?, val text: String?, val at: Long)

    private val list = mutableListOf<Sent>()

    val any: Boolean
        @Synchronized get() = list.isNotEmpty()

    val all: List<Sent>
        @Synchronized get() = list.toList()

    @Synchronized
    fun record(who: String?, text: String?, at: Long) {
        list += Sent(who?.trim()?.takeIf { it.isNotEmpty() }, text?.trim()?.takeIf { it.isNotEmpty() }, at)
    }

    /**
     * Why another press of Send (or Enter) in [task] doesn't happen, with [typed] in the box now (null or blank:
     * empty) for [who] (null: not known); null when it may go ahead (nothing went yet, or another message the task
     * asks for).
     */
    @Synchronized
    fun refusal(task: String?, who: String?, typed: String?): String? {
        if (list.isEmpty()) return null
        val t = typed?.trim().orEmpty()
        if (t.isEmpty()) return MessageGuard.ALREADY_SENT_EMPTY
        if (list.any { samePerson(it.who, who) && it.text != null && SendOnce.sameText(it.text, t) }) return MessageGuard.ALREADY_SENT
        if (task != null && !SendTask.moreAfterSend(task)) return MessageGuard.ONE_MESSAGE
        return null
    }

    private fun samePerson(a: String?, b: String?): Boolean {
        if (a == null || b == null) return true
        val x = LiteScreen.norm(a.substringBefore(" (")).trim()
        val y = LiteScreen.norm(b.substringBefore(" (")).trim()
        return x == y || x.isEmpty() || y.isEmpty()
    }
}
