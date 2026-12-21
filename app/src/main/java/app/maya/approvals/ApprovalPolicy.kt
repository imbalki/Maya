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
 * the same name in SMS), or null when not known.
 */
data class Contact(val app: String?, val name: String) {
    /** The name as compared: case, width, spacing and a trailing message count ("Asha (2)") don't matter. */
    val key: String get() = normName(name)

    companion object {
        @JvmStatic
        fun normName(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKC)
            .replace(Regex("""\s*\(\d+[^)]*\)\s*$"""), "")
            .trim().replace(Regex("""\s+"""), " ").lowercase(Locale.ROOT)
    }
}

/** A stored rule, as Settings lists it. */
data class ContactRule(
    val kind: ActionKind,
    val choice: Choice,
    val app: String?,
    val name: String,
    val createdAt: Long,
) {
    fun matches(kind: ActionKind, c: Contact): Boolean =
        this.kind == kind && app == c.app && Contact.normName(name) == c.key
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
        rules.removeAll { it.kind == rule.kind && it.app == rule.app && Contact.normName(it.name) == Contact.normName(rule.name) }
        rules.add(0, rule)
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
                if (lasting) store.put(ContactRule(request.kind, Choice.ALWAYS, c!!.app, c.name.trim(), clock()))
                Decision.ALLOW
            }
            Answer.NEVER -> {
                if (lasting) store.put(ContactRule(request.kind, Choice.NEVER, c!!.app, c.name.trim(), clock()))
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
