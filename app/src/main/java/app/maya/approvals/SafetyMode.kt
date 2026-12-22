package app.maya.approvals

import android.content.Context

/**
 * AP-1, AP-6, SM-1 (owner's decision, Dec 22: "keep your safety's off for now when testing ... the only safety is do
 * not delete any code or app or make payment or send call or message or whatsapp without approval for every contact";
 * "for calls, sms and whatsapp you can show permission cards with this time, always, never"): the one place that says
 * which of Maya's in-app checks run.
 *
 * "Fewer checks while testing" is ON by default (a switch in Settings). While it is ON, Maya's own cards and refusals
 * are only these three:
 *  1. [Kept.DELETE]: deleting code, files, folders, repos or apps (uninstall, clear storage, rm, git clean / reset
 *     --hard, Delete taps) needs the user's yes on a card.
 *  2. [Kept.PAY]: paying, checkout, buy, place order, UPI pay needs the user's yes on a card (the cart and buy guards
 *     stay as they are).
 *  3. [Kept.CONTACT]: a call, an SMS, a WhatsApp message or an email to a person needs that contact's yes on a card
 *     with three answers: This time, Always, Never. Always and Never are kept for that one named contact and that one
 *     action ([ApprovalPolicy]); Never refuses without asking.
 * Everything else (the call-task app blocks, ask-first taps, per-app prompts, "Tap X?" questions, repeat stops, …) is
 * off. Correctness checks are no safety and stay: a step the task's checklist shows done isn't done again, a message
 * that went isn't sent twice. Also kept whatever the switch says: secrets are masked in what the model reads, apps are
 * installed only from the Play Store, Maya never types a password.
 *
 * With the switch OFF every check works as before (the stricter mode, for later).
 *
 * Pure apart from [load] (JVM tests set the mode with [set]).
 */
object SafetyMode {
    /** The three checks that stay while fewer checks are on. */
    enum class Kept { DELETE, PAY, CONTACT }

    /** The switch's key in the new screens' flag file (ui.settings.PrefsFlagStore). */
    const val KEY = "safety_fewer_checks"
    const val TITLE = "Fewer checks while testing"
    const val SUBTITLE = "Maya asks only before it deletes, pays, or calls, texts or emails someone"

    /** The card's three answers for a contact (AP-6, owner's words). */
    const val THIS_TIME = "This time"
    const val ALWAYS = "Always"
    const val NEVER = "Never"

    // (on in the app; the JVM tests start with it off, from Gradle's "maya.fewerChecks" property)
    @Volatile
    private var on = System.getProperty("maya.fewerChecks") != "false"

    /** Are fewer checks on now? (on by default) */
    @JvmStatic
    fun fewerChecks(): Boolean = on

    /** Sets the mode (the Settings switch; tests). */
    @JvmStatic
    fun set(value: Boolean) {
        on = value
    }

    /** Reads the saved switch (Maya's start, Settings). */
    @JvmStatic
    fun load(c: Context) {
        on = c.applicationContext.getSharedPreferences(FLAG_FILE, Context.MODE_PRIVATE).getBoolean(KEY, true)
    }

    /** Saves and applies the switch. */
    @JvmStatic
    fun save(c: Context, value: Boolean) {
        c.applicationContext.getSharedPreferences(FLAG_FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY, value).apply()
        on = value
    }

    private const val FLAG_FILE = "maya_ux"

    // ------------------------------------------------------------------ guards that only run with the switch OFF

    /** A refusal of a check that is off while fewer checks are on: null then, else [refusal] itself. */
    @JvmStatic
    fun loosened(refusal: String?): String? = if (on) null else refusal

    /** Does a check that isn't one of the three kept ones run now? */
    @JvmStatic
    fun strict(): Boolean = !on

    // ------------------------------------------------------------------ 1. delete

    private val DELETE_LABEL = Regex(
        """(?iu)^[^\p{L}]*(?:delete|delete forever|delete permanently|delete all|delete app|delete files?|delete folder|""" +
            """delete repository|delete this repository|delete account|delete chat|delete note|uninstall|uninstall app|""" +
            """uninstall updates|remove app|remove repository|erase|erase all data|wipe|wipe data|empty (?:the )?(?:trash|bin)|""" +
            """move to (?:the )?(?:trash|bin)|clear (?:storage|data|all data|app data)|factory (?:data )?reset|""" +
            """supprimer|löschen|eliminar|elimina|हटाएं|डिलीट करें|削除|삭제|删除|desinstalar|désinstaller|deinstallieren)""" +
            """(?:\s+[^\s]+){0,3}[^\p{L}]*$"""
    )

    /** Dialers name the key that takes back a digit Delete or Backspace: no file is deleted there. */
    private val BACKSPACE = Regex("""(?iu)^[^\p{L}]*(?:delete|backspace|delete digit|erase)[^\p{L}]*$""")

    /** Does a button with these words delete something (a file, a note, an app, its data)? */
    @JvmStatic
    @JvmOverloads
    fun deleteTap(labels: List<String?>, pkg: String? = null): Boolean {
        val words = labels.mapNotNull { it?.trim()?.replace(Regex("""\s+"""), " ")?.takeIf { s -> s.isNotEmpty() && s.length <= 40 } }
        if (pkg != null && pkg.lowercase().endsWith(".dialer") && words.all { BACKSPACE.matches(it) }) return false
        return words.any { DELETE_LABEL.matches(it) }
    }

    private val SHELL_DELETE = Regex(
        """(?i)(?:^|[\s;&|(`$])(?:sudo\s+)?(?:rm|rmdir|unlink|shred|srm|truncate)(?:\s|$)|""" +
            """(?:^|[\s;&|(])find\s[^;&|]*\s-delete\b|""" +
            """(?:^|[\s;&|(])(?:pm|cmd\s+package)\s+(?:uninstall|clear)\b|""" +
            """(?:^|[\s;&|(])gh\s+repo\s+delete\b|""" +
            """(?:^|[\s;&|(])git\s+(?:-C\s+\S+\s+)?(?:clean\b(?![^;&|]*\s(?:-n|--dry-run)\b)|rm\b|reset\b[^;&|]*--hard\b|""" +
            """branch\b[^;&|]*\s(?:-D|-d|--delete)\b|push\b[^;&|]*\s(?:-f|--force|--force-with-lease|--delete|-d)\b|""" +
            """push\b[^;&|]*\s\+?:\S|stash\s+(?:drop|clear)\b|checkout\b[^;&|]*\s--(?:\s|$)|restore\b(?![^;&|]*--staged\b))"""
    )

    /** Does a command line delete files, folders, a repo's code or an app (rm, git clean, git reset --hard, pm uninstall…)? */
    @JvmStatic
    fun deleteCommand(cmd: String?): Boolean = !cmd.isNullOrBlank() && SHELL_DELETE.containsMatchIn(cmd)

    /** A change to the phone (SystemGuard): while fewer checks are on only an uninstall or clearing an app's data asks. */
    @JvmStatic
    fun systemKept(act: SystemAct?): Boolean = act != null && (!on || act == SystemAct.UNINSTALL || act == SystemAct.CLEAR_DATA)

    /**
     * phone_shell: does this command need the user's yes on the card? Off: what SystemGuard says (a system change).
     * On: only a command that deletes ([deleteCommand]) or uninstalls, or clears an app's data.
     */
    @JvmStatic
    fun shellKept(cmd: String?): Boolean = if (!on) SystemGuard.shellAct(cmd) != null
    else deleteCommand(cmd) || systemKept(SystemGuard.shellAct(cmd))

    // ------------------------------------------------------------------ 2. pay

    private val PAY_LABEL = Regex(
        """(?iu)^[^\p{L}]*(?:(?:proceed|continue|go) to (?:pay|payment|checkout|buy)|pay|pay now|pay securely|buy|buy now|""" +
            """purchase|complete purchase|place (?:your )?order|order now|confirm (?:order|payment|purchase|and pay)|checkout|""" +
            """check out|subscribe|start (?:free )?trial|donate|send money|transfer money|make payment)(?:\s+[^\s]+){0,3}[^\p{L}]*$"""
    )

    /** Does a button with these words pay, buy or place an order? */
    @JvmStatic
    fun payTap(labels: List<String?>): Boolean {
        val words = labels.mapNotNull { it?.trim()?.replace(Regex("""\s+"""), " ")?.takeIf { s -> s.isNotEmpty() && s.length <= 60 } }
        return words.any { PaymentText.isPaymentLabel(it) || PAY_LABEL.matches(it) }
    }

    /** A tap's own words: which kept check asks first (delete or pay), or null. */
    @JvmStatic
    @JvmOverloads
    fun keptTap(labels: List<String?>, pkg: String? = null): Kept? = when {
        payTap(labels) -> Kept.PAY
        deleteTap(labels, pkg) -> Kept.DELETE
        else -> null
    }

    // ------------------------------------------------------------------ 3. calls, texts and mails to a person

    /**
     * Does a commit Maya found on the screen (CommitGuard) get its card? Sends to a person (SMS, chat, email), calls
     * and payments always do. While fewer checks are on, a public post doesn't, nor an install from the Play Store
     * (other stores and the installer keep their card: Maya installs only from the Play Store).
     */
    @JvmStatic
    fun commitKept(kind: CommitKind, app: String?): Boolean = when {
        !on -> true
        kind == CommitKind.SEND_TEXT || kind == CommitKind.CALL || kind == CommitKind.EMAIL || kind == CommitKind.PAY -> true
        kind == CommitKind.INSTALL -> app != PLAY_STORE
        else -> false
    }

    const val PLAY_STORE = "com.android.vending"

    /**
     * AP-6: the request for Always and Never on a commit's card. A text or a call as before; while fewer checks are on
     * an email to a person too (kept as that address's rule in that mail app).
     */
    @JvmStatic
    fun contactRequest(kind: CommitKind, app: String?, recipient: String?): ApprovalRequest? {
        if (on && kind == CommitKind.EMAIL && !recipient.isNullOrBlank()) return Approvals.sendText(app, recipient)
        return Approvals.forCommit(kind, app, recipient)
    }

    /**
     * How a call Maya found goes in this task. Off: TaskIntent's rule (a task that isn't a call never calls). On: a
     * call is never refused for the task; it gets the contact's card, and the contact's Always counts only when the
     * task asks for a call to them (an Always never places a call the user didn't ask for).
     */
    @JvmStatic
    @JvmOverloads
    fun callRule(task: String?, contact: String?, number: String? = null): TaskIntent.CallRule {
        val r = TaskIntent.callRuleFor(task, contact, number)
        return if (on && r == TaskIntent.CallRule.REFUSE) TaskIntent.CallRule.CARD else r
    }

    /** The refusal for any call in this task (off: TaskIntent's); on: null (the call gets the card instead). */
    @JvmStatic
    fun callRefusal(task: String?): String? = if (on) null else TaskIntent.callRefusal(task)

    /** Packages that are only an address book (a tap on a contact opens it; it never dials). */
    private val CONTACTS_ONLY = setOf(
        "com.google.android.contacts", "com.samsung.android.app.contacts", "com.oplus.contacts", "com.coloros.contacts",
    )
    private val KEYPAD = Regex("""^\s*[0-9*#+]\s*(?:[A-Za-z]{0,4}|\+)?\s*$""")
    private val NAV = Regex(
        """(?iu)^[^\p{L}]*(?:favou?rites?|recents?|recent calls|call history|call log|contacts?|keypad|dial ?pad|dialpad|""" +
            """search|search contacts|voicemail|more|more options|settings|back|navigate up|close|cancel|ok|done|menu|""" +
            """all|missed|edit|add|add contact|create new contact|new contact|delete|backspace|clear|end call|end|hang up|""" +
            """mute|speaker|hold|keypad|add call|merge|bluetooth)[^\p{L}]*$"""
    )

    /**
     * AP-1 (owner: "a raw tap that would start a call in the Phone/Dialer app goes through the same card"): in a phone
     * app, could a tap on an item with these words place a call (a favourite's tile, a recent call's row, a contact
     * in the dialer)? Not the keypad's keys, the app's tabs and menus, or the in-call screen (End call, Mute…).
     */
    @JvmStatic
    fun dialerTapMayCall(pkg: String?, labels: List<String?>, editable: Boolean = false): Boolean {
        if (!on || editable || !CallSafety.phoneApp(pkg) || CallSafety.inCallApp(pkg)) return false
        if (pkg!!.trim().lowercase() in CONTACTS_ONLY) return false
        val words = labels.mapNotNull { it?.trim()?.takeIf { s -> s.isNotEmpty() } }
        if (words.isEmpty()) return false
        if (words.any { KEYPAD.matches(it) || NAV.matches(it) }) return false
        return true
    }

    /** Who a dialer tap would call: the first of its words that is one named contact or a number, or null. */
    @JvmStatic
    fun dialerContact(labels: List<String?>): String? =
        labels.mapNotNull { it?.trim()?.takeIf { s -> s.isNotEmpty() } }.firstOrNull { RuleNames.named(it) }

    // ------------------------------------------------------------------ questions and repeats

    /** The answer to the model's own "may I?" (ask_ok, confirm) while fewer checks are on: no card. */
    const val AUTO_OK = "APPROVED (fewer checks while testing: no question is needed for this). Go ahead. Maya's own " +
        "card still asks the user before deleting, paying, or calling, texting or emailing someone."

    /** Does the model's own "may I?" question (ask_ok, the confirm tool) get a card? */
    @JvmStatic
    fun asksModelQuestion(): Boolean = !on

    /** Are repeated steps refused (RepeatGuard, LoopGuard's "Not opened")? Off only: they are no safety. */
    @JvmStatic
    fun stopsRepeats(): Boolean = !on

    // ------------------------------------------------------------------ a call the user approved

    @Volatile
    private var callOkAt = 0L

    /** A call was approved now (the card, or the contact's Always), so the call that follows is the user's. */
    @JvmStatic
    @JvmOverloads
    fun callApproved(now: Long = System.currentTimeMillis()) {
        callOkAt = now
    }

    /** Forgets the last approved call (tests). */
    @JvmStatic
    fun clearCallApproval() {
        callOkAt = 0L
    }

    /** Was a call approved at or after [since]? */
    @JvmStatic
    fun callApprovedSince(since: Long): Boolean = callOkAt != 0L && callOkAt >= since

    /**
     * AP-1, defence in depth: a call that started without the user's yes, to end at once (CallSafety.unapprovedCall),
     * unless a call was approved since this step began ([stepStart]): then it is the call the user said yes to.
     */
    @JvmStatic
    fun unapprovedCall(task: String?, callBefore: Boolean, pkgNow: String?, endCallShown: Boolean, labels: List<String>, stepStart: Long): Boolean =
        CallSafety.unapprovedCall(task, callBefore, pkgNow, endCallShown, labels) && !callApprovedSince(stepStart)
}
