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
data class Contact @JvmOverloads constructor(
    val app: String?,
    val name: String,
    val number: String? = null,
    /**
     * Phone test 13: other names saved under the same number (the Narzo had "big friend" and "My Jio" on one number):
     * a rule stored under any of them is this contact's rule. Filled in by [ContactFix.enrich] from the phone's contacts.
     */
    val aliases: List<String> = emptyList(),
    /** Phone test 13: the contact's other numbers (from the phone's contacts), besides [number]. */
    val numbers: List<String> = emptyList(),
) {
    /** The name as compared: case, width, spacing, emoji and a trailing message count ("Asha (2)") don't matter. */
    val key: String get() = normName(name)

    /** The channel the rule belongs to (all SMS apps are one, WhatsApp and WhatsApp Business are one). */
    val channel: String? get() = Channels.of(app)

    /** The number's digits ([number], else a name that is itself a number), or null. */
    val digits: String? get() = Channels.digits(number) ?: Channels.digits(name)

    /** Every number of this contact, as digits (the one given first), the same number counted once. */
    val allDigits: List<String> get() = Channels.distinctNumbers(listOfNotNull(digits) + numbers.mapNotNull { Channels.digits(it) })

    /** The name and every alias, as compared. */
    val keys: List<String> get() = (listOf(key) + aliases.map { normName(it) }).filter { it.isNotEmpty() }.distinct()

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

        /** Phone test 13: a name the screen cut short ("Big Frien...", "Big Frien…"). */
        @JvmStatic
        fun cutShort(s: String?): Boolean {
            val t = s?.trim() ?: return false
            return t.endsWith("...") || t.endsWith("\u2026")
        }

        /** The part of a cut-short name before its dots, as compared ("big frien"); null when [s] isn't cut short. */
        @JvmStatic
        fun shortKey(s: String?): String? {
            if (!cutShort(s)) return null
            val k = normName(s!!.trim().trimEnd('.', '\u2026', ' '))
            return k.takeIf { it.length >= 3 }
        }

        /** Does the compared name [key] go with the stored or read name [name] (equal, or [name] cut short of it)? */
        @JvmStatic
        fun nameFits(name: String, key: String): Boolean {
            if (key.isEmpty()) return false
            val short = shortKey(name)
            return if (short != null) key.startsWith(short) else normName(name) == key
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

    /** Numbers as digits, the same number (by [sameNumber]) counted once, in order. */
    @JvmStatic
    fun distinctNumbers(all: List<String>): List<String> {
        val out = mutableListOf<String>()
        for (n in all) if (out.none { sameNumber(it, n) }) out += n
        return out
    }

    /** One number either way: the last 10 digits (or all of the shorter one, 7 at least) are the same. */
    @JvmStatic
    fun sameNumber(a: String?, b: String?): Boolean {
        if (a == null || b == null) return false
        val n = minOf(10, a.length, b.length)
        return n >= 7 && a.takeLast(n) == b.takeLast(n)
    }
}

/**
 * A stored rule, as Settings lists it. [number]: the contact's number when Maya knew it (phone test 12), or several,
 * comma-separated (phone test 13: every number the contact has in the phone's contacts).
 */
data class ContactRule @JvmOverloads constructor(
    val kind: ActionKind,
    val choice: Choice,
    val app: String?,
    val name: String,
    val createdAt: Long,
    val number: String? = null,
) {
    /** Every number of the rule as digits ([number]'s, else a name that is itself a number). */
    val numbers: List<String>
        get() = Channels.distinctNumbers(
            (number?.split(',').orEmpty().mapNotNull { Channels.digits(it) }).ifEmpty { listOfNotNull(Channels.digits(name)) },
        )

    /**
     * The same kind, the same channel, and the same contact (AP-6, phone test 13): by number first (when the rule and
     * the contact both have numbers, they decide: two "Ravi"s with different numbers are two people), then by name or
     * any other name saved under the contact's number, a name the screen cut short ("Big Frien...") matching by its
     * start.
     */
    fun matches(kind: ActionKind, c: Contact): Boolean {
        if (this.kind != kind || Channels.of(app) != c.channel) return false
        val mine = numbers
        val theirs = c.allDigits
        if (mine.isNotEmpty() && theirs.isNotEmpty()) return mine.any { m -> theirs.any { Channels.sameNumber(m, it) } }
        if (c.keys.any { Contact.nameFits(name, it) }) return true
        // the screen cut the contact's name short, and the rule has the whole name
        val short = Contact.shortKey(c.name)
        return short != null && Contact.normName(name).startsWith(short)
    }

    /** The same rule slot (a later answer replaces it). */
    fun sameSlot(o: ContactRule): Boolean = matches(o.kind, Contact(o.app, o.name, null, emptyList(), o.numbers))

    /**
     * This rule as it replaces [old] ones in its slot: a later answer given where only the number showed (or a name
     * cut short) keeps the contact's whole name (Settings lists it by name, and a chat titled with the name still
     * matches), and the numbers known before are kept with this answer's.
     */
    fun mergedWith(old: List<ContactRule>): ContactRule {
        val same = old.filter { it.sameSlot(this) }
        if (same.isEmpty()) return this
        val weak = Channels.digits(name) != null || Contact.cutShort(name)
        val named = if (weak) same.firstOrNull { Channels.digits(it.name) == null && !Contact.cutShort(it.name) }?.name else null
        val nums = Channels.distinctNumbers(numbers + same.flatMap { it.numbers })
        return copy(name = named ?: name, number = nums.joinToString(",").ifEmpty { null })
    }
}

/**
 * Phone test 13: the phone's contacts, as the approval rules need them. Android's lives in [PhoneContactBook]; tests
 * give their own. Empty answers when Maya may not read contacts.
 */
interface ContactBook {
    /** Can contacts be read now (the permission)? */
    fun ready(): Boolean

    /** Contacts whose name contains [query], as (name, number). */
    fun byName(query: String): List<Pair<String, String>>

    /** The names saved under this number. */
    fun byNumber(number: String): List<String>
}

/**
 * AP-6, phone test 13: a contact as Maya read it (a name the screen cut short, a name without its number, a number
 * that two contacts share) made whole from the phone's contacts, so a rule is stored under the contact's full name
 * and numbers and matches by number first. Pure apart from [ContactBook].
 */
object ContactFix {
    /** [c] with its whole name (when cut short and one contact starts so), its numbers and its other names. */
    @JvmStatic
    fun enrich(c: Contact, book: ContactBook?): Contact {
        if (book == null || !runCatching { book.ready() }.getOrDefault(false)) return c
        return runCatching {
            var name = c.name
            var nums = c.allDigits
            val short = Contact.shortKey(c.name)
            if (short != null) {
                val rows = book.byName(c.name.trim().trimEnd('.', '\u2026', ' '))
                    .filter { Contact.normName(it.first).startsWith(short) }
                val people = rows.map { it.first.trim() }.distinctBy { Contact.normName(it) }
                if (people.size == 1) {
                    name = people[0]
                    nums = Channels.distinctNumbers(nums + rows.mapNotNull { Channels.digits(it.second) })
                }
            } else if (Channels.digits(c.name) == null) {
                val k = Contact.normName(c.name)
                val rows = book.byName(c.name.trim()).filter { Contact.normName(it.first) == k }
                // the numbers of one contact (two different people under one name add none: the name decides)
                val found = Channels.distinctNumbers(rows.mapNotNull { Channels.digits(it.second) })
                if (rows.map { it.first.trim() }.distinct().size == 1) nums = Channels.distinctNumbers(nums + found)
            }
            val aliases = nums.flatMap { book.byNumber(it) }.map { it.trim() }.filter { it.isNotEmpty() }
                .distinctBy { Contact.normName(it) }.filter { Contact.normName(it) != Contact.normName(name) }
            // a contact read only as its number takes the one name saved under it (the rule is listed by name)
            var others = aliases
            if (Channels.digits(name) != null && aliases.size == 1) {
                name = aliases[0]
                others = emptyList()
            }
            val first = nums.firstOrNull()
            c.copy(name = name, number = first ?: c.number, numbers = nums.drop(1), aliases = (c.aliases + others).distinct())
        }.getOrDefault(c)
    }

    /** Does this stored rule need fixing (a name cut short, or no number)? */
    @JvmStatic
    fun needsFix(r: ContactRule): Boolean = Contact.cutShort(r.name) || r.numbers.isEmpty()

    /**
     * Phone test 13 (the WhatsApp Always was saved as "Big Frien..." and never matched): an old rule with its whole
     * name and numbers from the phone's contacts. The rule as it was when nothing surer is found.
     */
    @JvmStatic
    fun fixRule(r: ContactRule, book: ContactBook?): ContactRule {
        if (!needsFix(r)) return r
        val e = enrich(Contact(r.app, r.name, null, emptyList(), r.numbers), book)
        val nums = e.allDigits
        val name = if (Contact.cutShort(r.name) && !Contact.cutShort(e.name)) e.name else r.name
        return r.copy(name = name, number = nums.joinToString(",").ifEmpty { r.number })
    }
}

/**
 * AP-6, phone test 23 (answering a WhatsApp picture card stored an Always "to any one recipient chosen in WhatsApp's
 * share sheet", which then let later sends through without a card): an Always or Never is kept only for one named
 * contact (a name or a number Maya read), never for words that stand for anyone (any, anyone, the recipient, the one
 * chosen in the share sheet, a contact, everyone) or a pattern. A stored rule under such words counts for nothing and
 * is dropped. Pure.
 */
object RuleNames {
    private val VAGUE = Regex(
        """(?iu)(?<![\p{L}])(?:any|anyone|anybody|everyone|everybody|all|someone|somebody|whoever|whomever|recipients?|""" +
            """chosen|selected|picked|share|sheet|contacts?|unknown|people|persons?|users?|wildcard|chats?|list|""" +
            """one or more|others?)(?![\p{L}])"""
    )
    private val PATTERN = Regex("""[*?<>|\[\]{}=%]""")

    /** Is [name] one contact by name or number (Always and Never may be kept for it)? */
    @JvmStatic
    fun named(name: String?): Boolean {
        val n = name?.trim() ?: return false
        if (n.isEmpty() || n.length > 40) return false
        if (Channels.digits(n) != null) return true
        // (a trailing message count, "Asha (2 messages)", is no part of the name)
        val bare = n.replace(Regex("""\s*\(\d+[^)]*\)\s*$"""), "")
        if (PATTERN.containsMatchIn(bare) || VAGUE.containsMatchIn(bare) || bare.contains("share sheet", ignoreCase = true)) return false
        if (n.split(Regex("""\s+""")).size > 5) return false
        return Contact.normName(n).any { it.isLetterOrDigit() }
    }

    /** May this stored rule be used (one named contact; an Always only in a known app or channel)? */
    @JvmStatic
    fun usable(r: ContactRule): Boolean = named(r.name) && (r.choice == Choice.NEVER || !r.app.isNullOrBlank())

    /** The contact for an approval card's Always and Never, or null when it isn't one named contact. */
    @JvmStatic
    fun forCard(contact: String?): String? = contact?.takeIf { named(it) }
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
    /** Phone test 13: the phone's contacts, to make a contact whole (full name, numbers, other names); null in tests. */
    private val book: ContactBook? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Volatile
    private var migrated = false

    /**
     * Phone test 13: rules stored before (a name cut short like "Big Frien...", no number) get the contact's whole
     * name and numbers, once contacts can be read.
     */
    private fun migrate() {
        val b = book ?: return
        if (migrated || !runCatching { b.ready() }.getOrDefault(false)) return
        migrated = true
        for (r in store.all()) {
            if (!ContactFix.needsFix(r)) continue
            val fixed = ContactFix.fixRule(r, book)
            if (fixed != r && store.remove(r)) store.put(fixed)
        }
    }

    /** The request's contact made whole from the phone's contacts (ContactFix). */
    private fun whole(request: ApprovalRequest): Contact? = request.contact?.let { ContactFix.enrich(it, book) }

    // AP-1, AP-3, AP-6: request.toolArgs is deliberately never looked at
    fun decide(request: ApprovalRequest): Decision {
        purge() // (phone test 24: whatever the request, before any early answer)
        if (!canStoreRule(request.kind) || request.contact == null || request.contact.key.isEmpty()) return Decision.ASK
        // AP-6, phone test 23: a recipient that isn't one named contact never matches a rule
        if (!RuleNames.named(request.contact.name)) return Decision.ASK
        migrate()
        val c = whole(request) ?: return Decision.ASK
        // Never wins over Always if a file somehow holds both
        val rules = store.all().filter { RuleNames.usable(it) && it.matches(request.kind, c) }
        if (rules.any { it.choice == Choice.NEVER }) return Decision.BLOCK
        if (rules.any { it.choice == Choice.ALWAYS }) return Decision.ALLOW
        return Decision.ASK
    }

    /** Does the card for this request offer Always with this contact and Never? (AP-6) */
    fun offersContactAnswers(request: ApprovalRequest): Boolean =
        canStoreRule(request.kind) && request.contact != null && request.contact.key.isNotEmpty() &&
            RuleNames.named(request.contact.name)

    @Volatile
    private var purged = false

    /** AP-6, phone test 23: rules stored under words that stand for anyone (or with no app) are dropped, once. */
    private fun purge() {
        if (purged) return
        cleanUp()
    }

    /**
     * AP-6, phone test 24 (a vague WhatsApp Always stayed in the file until a rule was first checked): drops every
     * stored rule that isn't one named contact (or an Always with no app), now. Run when Maya starts (the app and its
     * accessibility service), not only at the first check. Returns how many were dropped.
     */
    @Synchronized
    fun cleanUp(): Int {
        purged = true
        var n = 0
        for (r in store.all()) if (!RuleNames.usable(r) && store.remove(r)) n++
        return n
    }

    /**
     * The user answered the card: store what lasts, and say whether this one action goes ahead (ALLOW) or not
     * (BLOCK). Always and Never are stored only for a text to a known contact; for anything else they count as
     * Only this time and No.
     */
    fun answer(request: ApprovalRequest, answer: Answer): Decision {
        val lasting = offersContactAnswers(request)
        // phone test 13: stored under the contact's whole name and every number it has
        val c = if (lasting) whole(request) else request.contact
        return when (answer) {
            Answer.ONLY_THIS_TIME -> Decision.ALLOW
            Answer.NO -> Decision.BLOCK
            Answer.ALWAYS_WITH_CONTACT -> {
                // AP-6, phone test 23: an Always is one named contact and one action in one app or channel, never more
                if (lasting && !c!!.app.isNullOrBlank()) store.put(ContactRule(request.kind, Choice.ALWAYS, c!!.app, c.name.trim(), clock(), numbersOf(c)))
                Decision.ALLOW
            }
            Answer.NEVER -> {
                if (lasting) store.put(ContactRule(request.kind, Choice.NEVER, c!!.app, c.name.trim(), clock(), numbersOf(c)))
                Decision.BLOCK
            }
        }
    }

    private fun numbersOf(c: Contact): String? = c.allDigits.joinToString(",").ifEmpty { null }

    /** For Settings: every stored choice, newest first. */
    fun rules(): List<ContactRule> {
        purge()
        migrate()
        return store.all().filter { canStoreRule(it.kind) && RuleNames.usable(it) }
    }

    /** For Settings: remove one choice; texts to that contact ask again. */
    fun remove(rule: ContactRule): Boolean = store.remove(rule)

    companion object {
        /** AP-6: only texts and calls to a contact can be allowed (or blocked) for good. Pay, delete, installs: never. */
        @JvmStatic
        fun canStoreRule(kind: ActionKind): Boolean = kind == ActionKind.SEND_TEXT || kind == ActionKind.CALL
    }
}
