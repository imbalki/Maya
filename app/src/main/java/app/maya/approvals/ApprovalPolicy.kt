package app.maya.approvals

import java.text.Normalizer
import java.util.Locale

/**
 * What a risky action does. Only [SEND_TEXT] and [CALL] to a known contact can ever get a stored "Always" rule
 * (AP-6; calls added with the owner's plan of Dec 21: the call card offers the same three answers as a text).
 */
enum class ActionKind { SEND_TEXT, PAY, DELETE, CALL, INSTALL, OTHER }

/** What Maya does with an action before it happens. */
enum class Decision { ASK, ALLOW, BLOCK }

/**
 * The user's answer on an approval card (AP-6). [NO] is the card's plain "Deny": don't do it, ask again next time.
 */
enum class Answer { ONLY_THIS_TIME, ALWAYS_WITH_CONTACT, NEVER, NO }

/** A stored choice for one contact: send texts without asking, or never send texts. */
enum class Choice { ALWAYS, NEVER }

/**
 * Who a text goes to, as Maya itself read it (a notification's conversation, the chat's title on the screen): never
 * taken from an agent's tool arguments (AP-3). app: the app's package (a contact in WhatsApp is not the same rule as
 * the same name in SMS), or null when not known. number (phone test 12): the contact's number when Maya knows it
 * (its own contacts lookup), so a rule stored under the name also covers the chat that shows only the number, and the
 * other way round.
 */
data class Contact @JvmOverloads constructor(val app: String?, val name: String, val number: String? = null) {
    /** The name as compared: case, width, spacing, emoji and a trailing message count ("Asha (2)") don't matter. */
    val key: String get() = normName(name)

    /** The channel the rule belongs to (all SMS apps are one, WhatsApp and WhatsApp Business are one). */
    val channel: String? get() = Channels.of(app)

    /** The number's digits ([number], else a name that is itself a number), or null. */
    val digits: String? get() = Channels.digits(number) ?: Channels.digits(name)

    companion object {
        @JvmStatic
        fun normName(s: String): String {
            val base = Normalizer.normalize(s, Normalizer.Form.NFKC)
                .replace(Regex("""\s*\(\d+[^)]*\)\s*$"""), "")
                .trim().replace(Regex("""\s+"""), " ").lowercase(Locale.ROOT)
            // phone test 12: "~Big Friend", "Big Friend 😊" and "big friend" are one contact (only letters and digits
            // count); a name of emoji alone keeps them
            val words = base.replace(Regex("""[^\p{L}\p{N}\p{M} ]"""), " ").trim().replace(Regex("""\s+"""), " ")
            return words.ifEmpty { base }
        }
    }
}

/**
 * AP-6, phone test 12 (an Always for a contact was used for SMS, but calls and WhatsApp still asked): which channel an
 * app's package belongs to, and phone numbers as compared. A rule is kept per contact and channel, whatever app of
 * that channel stored it or asks now.
 */
object Channels {
    const val SMS = "sms"
    const val WHATSAPP = "whatsapp"
    const val CALLS = "calls"

    private val SMS_APPS = setOf(
        "com.google.android.apps.messaging", "com.android.mms", "com.android.messaging", "com.samsung.android.messaging",
        "com.oneplus.mms", "com.coloros.mms", "com.oplus.mms", "com.miui.mms", "com.motorola.messaging",
        "com.textra", "org.thoughtcrime.securesms.sms", "com.simplemobiletools.smsmessenger", "org.fossify.messages",
    )
    private val DIALERS = setOf(
        "com.android.dialer", "com.google.android.dialer", "com.samsung.android.dialer", "com.android.server.telecom",
        "com.oplus.dialer", "com.coloros.dialer", "com.android.contacts", "com.android.incallui", "com.oneplus.dialer",
        "com.samsung.android.incallui", "com.miui.voip",
    )

    @JvmStatic
    fun of(app: String?): String? = when {
        app == null -> null
        app == SMS || app in SMS_APPS || app.endsWith(".mms") -> SMS
        app == "com.whatsapp" || app == "com.whatsapp.w4b" || app == WHATSAPP -> WHATSAPP
        app == CALLS || app in DIALERS || app.endsWith(".dialer") || app.endsWith(".incallui") -> CALLS
        else -> app
    }

    /** The digits of a phone number (7 or more, written with +, spaces, dashes, dots or brackets), else null. */
    @JvmStatic
    fun digits(s: String?): String? {
        if (s == null) return null
        val t = s.trim()
        if (t.isEmpty() || !t.all { it.isDigit() || it in "+-() .\u00A0" }) return null
        val d = t.filter { it.isDigit() }
        return d.takeIf { it.length in 7..15 }
    }

    /** One number either way: the last 10 digits (or all of the shorter one, 7 at least) are the same. */
    @JvmStatic
    fun sameNumber(a: String?, b: String?): Boolean {
        if (a == null || b == null) return false
        val n = minOf(10, a.length, b.length)
        return n >= 7 && a.takeLast(n) == b.takeLast(n)
    }
}

/** A stored rule, as Settings lists it. [number]: the contact's number when Maya knew it (phone test 12). */
data class ContactRule @JvmOverloads constructor(
    val kind: ActionKind,
    val choice: Choice,
    val app: String?,
    val name: String,
    val createdAt: Long,
    val number: String? = null,
) {
    /** The same kind, the same channel, and the same contact by name or by number. */
    fun matches(kind: ActionKind, c: Contact): Boolean {
        if (this.kind != kind || Channels.of(app) != c.channel) return false
        val k = Contact.normName(name)
        if (k.isNotEmpty() && k == c.key) return true
        return Channels.sameNumber(Channels.digits(number) ?: Channels.digits(name), c.digits)
    }

    /** The same rule slot (a later answer replaces it). */
    fun sameSlot(o: ContactRule): Boolean = matches(o.kind, Contact(o.app, o.name, o.number))

    /**
     * This rule as it replaces [old] ones in its slot: a later answer given where only the number showed keeps the
     * contact's name (Settings lists it by name, and a chat titled with the name still matches), and the number is
     * kept from before when this answer had none.
     */
    fun mergedWith(old: List<ContactRule>): ContactRule {
        val same = old.filter { it.sameSlot(this) }
        if (same.isEmpty()) return this
        val named = if (Channels.digits(name) != null) same.firstOrNull { Channels.digits(it.name) == null }?.name else null
        val num = number ?: same.firstNotNullOfOrNull { it.number ?: Channels.digits(it.name) }
        return copy(name = named ?: name, number = num)
    }
}

/**
 * One risky action Maya is about to do. contact: Maya's own reading of the recipient, or null. toolArgs: whatever
 * the agent passed with the call. Kept here only so tests can show it is never read (AP-3).
 */
data class ApprovalRequest @JvmOverloads constructor(
    val kind: ActionKind,
    val contact: Contact? = null,
    val toolArgs: Map<String, Any?> = emptyMap(),
)

/** Where the choices live. */
interface RuleStore {
    fun all(): List<ContactRule>
    fun put(rule: ContactRule)
    fun remove(rule: ContactRule): Boolean
}

/** A store in memory (tests, and while the file can't be read). */
class MemoryRuleStore : RuleStore {
    private val rules = mutableListOf<ContactRule>()

    @Synchronized
    override fun all(): List<ContactRule> = rules.toList()

    @Synchronized
    override fun put(rule: ContactRule) {
        val merged = rule.mergedWith(rules)
        rules.removeAll { it.sameSlot(rule) }
        rules.add(0, merged)
    }

    @Synchronized
    override fun remove(rule: ContactRule): Boolean = rules.remove(rule)
}

/**
 * The approval rules, decided in the app (AP-1, AP-3, AP-6). Pure: no Android, so every rule here has a JVM test.
 *
 * - Sending a text, paying, deleting, calling and installing always ask (AP-1), unless the user stored a choice for
 *   texts or calls to one contact: Always (go ahead without asking) or Never (blocked until removed in Settings)
 *   (AP-6). A choice for texts doesn't cover calls, and the other way round.
 * - Paying, deleting and installs never get a stored rule: they ask every time.
 * - Nothing the agent passes with its tool call is read: no flag can skip the question (AP-3).
 */
class ApprovalPolicy @JvmOverloads constructor(
    private val store: RuleStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    // AP-1, AP-3, AP-6: request.toolArgs is deliberately never looked at
    fun decide(request: ApprovalRequest): Decision {
        val c = request.contact
        if (!canStoreRule(request.kind) || c == null || c.key.isEmpty()) return Decision.ASK
        // Never wins over Always if a file somehow holds both
        val rules = store.all().filter { it.matches(request.kind, c) }
        if (rules.any { it.choice == Choice.NEVER }) return Decision.BLOCK
        if (rules.any { it.choice == Choice.ALWAYS }) return Decision.ALLOW
        return Decision.ASK
    }

    /** Does the card for this request offer Always with this contact and Never? (AP-6) */
    fun offersContactAnswers(request: ApprovalRequest): Boolean =
        canStoreRule(request.kind) && request.contact != null && request.contact.key.isNotEmpty()

    /**
     * The user answered the card: store what lasts, and say whether this one action goes ahead (ALLOW) or not
     * (BLOCK). Always and Never are stored only for a text to a known contact; for anything else they count as
     * Only this time and No.
     */
    fun answer(request: ApprovalRequest, answer: Answer): Decision {
        val c = request.contact
        val lasting = offersContactAnswers(request) && c != null
        return when (answer) {
            Answer.ONLY_THIS_TIME -> Decision.ALLOW
            Answer.NO -> Decision.BLOCK
            Answer.ALWAYS_WITH_CONTACT -> {
                if (lasting) store.put(ContactRule(request.kind, Choice.ALWAYS, c!!.app, c.name.trim(), clock(), c.digits))
                Decision.ALLOW
            }
            Answer.NEVER -> {
                if (lasting) store.put(ContactRule(request.kind, Choice.NEVER, c!!.app, c.name.trim(), clock(), c.digits))
                Decision.BLOCK
            }
        }
    }

    /** For Settings: every stored choice, newest first. */
    fun rules(): List<ContactRule> = store.all().filter { canStoreRule(it.kind) }

    /** For Settings: remove one choice; texts to that contact ask again. */
    fun remove(rule: ContactRule): Boolean = store.remove(rule)

    companion object {
        /** AP-6: only texts and calls to a contact can be allowed (or blocked) for good. Pay, delete, installs: never. */
        @JvmStatic
        fun canStoreRule(kind: ActionKind): Boolean = kind == ActionKind.SEND_TEXT || kind == ActionKind.CALL
    }
}
