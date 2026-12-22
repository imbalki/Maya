package app.maya.approvals

/**
 * AP-1, phone test 23 (a Gmail task was cut off before its address; while looking for one, Maya opened the Phone app
 * and tapped a contact's favourite tile, which dials at once; the contact's Always for calls meant no card): in a task
 * that doesn't ask for a call, the Phone, Dialer and Contacts apps (where one tap can place a call) are never opened
 * or tapped. A missing detail is the user's to give (ask_user), never something to look for in those apps.
 *
 * Pure: the task is TaskIntent's, the package is read from the screen by Maya. JVM tests in CallSafetyTest.
 */
object CallSafety {
    /** Apps where a tap on a contact, a favourite tile, a recent call or a number can dial straight away. */
    private val PHONE_PKGS = setOf(
        "com.android.dialer", "com.google.android.dialer", "com.android.contacts", "com.google.android.contacts",
        "com.android.incallui", "com.android.server.telecom", "com.oplus.dialer", "com.coloros.dialer",
        "com.oplus.contacts", "com.coloros.contacts", "com.realme.dialer", "com.oppo.dialer", "com.samsung.android.dialer",
        "com.samsung.android.app.contacts", "com.samsung.android.incallui", "com.oneplus.dialer", "com.miui.voip",
        "com.android.phone", "org.fossify.phone", "com.simplemobiletools.dialer",
    )

    /** Is this package a phone, dialer, contacts or in-call app? */
    @JvmStatic
    fun phoneApp(pkg: String?): Boolean {
        val p = pkg?.trim()?.lowercase() ?: return false
        if (p.isEmpty()) return false
        return p in PHONE_PKGS || p.endsWith(".dialer") || p.endsWith(".incallui") || p.endsWith(".contacts")
    }

    /** The in-call screen (a call is ringing out or going on). */
    @JvmStatic
    fun inCallApp(pkg: String?): Boolean {
        val p = pkg?.trim()?.lowercase() ?: return false
        return p.endsWith(".incallui") || p == "com.android.server.telecom" || p == "com.android.phone"
    }

    /** The names a model gives the Phone app: Phone, Dialer, Dial pad, Contacts, Call log, Calls, Recents. */
    private val PHONE_NAME = Regex(
        """(?iu)^\s*(?:the\s+|my\s+)?(?:phone|dialer|dialler|dial ?pad|keypad|phone dialer|contacts?|people|call ?logs?|""" +
            """call history|calls|recents|recent calls)(?:\s+app)?\s*$"""
    )

    /** Does open_app with this name (or package) open a phone, dialer or contacts app? */
    @JvmStatic
    fun phoneAppName(name: String?): Boolean {
        val n = name?.trim() ?: return false
        return n.isNotEmpty() && (PHONE_NAME.matches(n) || phoneApp(n))
    }

    /** The user's own words name one of these apps ("open Contacts", "in the Phone app", "call log"). */
    private val NAMES_APP = Regex(
        """(?iu)(?<![\p{L}])(?:phone app|dialer|dialler|dial ?pad|contacts?(?: app)?|call ?logs?|call history|recent calls|""" +
            """missed calls?)(?![\p{L}])"""
    )

    /** Does the task's instruction (not a message's words) name the Phone, Dialer or Contacts app? */
    @JvmStatic
    fun namesPhoneApp(task: String?): Boolean = NAMES_APP.containsMatchIn(TaskIntent.instruction(task))

    /** A task Maya can read that doesn't ask for a call. */
    @JvmStatic
    fun notACall(task: String?): Boolean = !task.isNullOrBlank() && !TaskIntent.asksCall(task)

    /**
     * Does this task keep Maya out of the Phone apps? A task that doesn't ask for a call, unless the user's own words
     * send Maya there ("open Contacts and find Asha's number"; a call button still never goes, TaskIntent).
     */
    @JvmStatic
    fun blocks(task: String?): Boolean = notACall(task) && !namesPhoneApp(task)

    /** What the model is told: nothing happened, and a missing detail is asked for, never looked for. */
    const val NO_PHONE_APP = "BLOCKED by Maya: this task doesn't ask for a call, so Maya doesn't open or tap in the " +
        "Phone, Dialer or Contacts app (one tap there can place a call). Nothing was opened or tapped. If the task is " +
        "missing a detail (who it goes to, an email address, a number, the words), use ask_user to ask the user. " +
        "Never look for it in other apps."

    /** The refusal for opening this app (by the name or package the model gave) in this task, or null. */
    @JvmStatic
    fun openRefusal(task: String?, nameOrPkg: String?): String? =
        if (blocks(task) && phoneAppName(nameOrPkg)) NO_PHONE_APP else null

    /** The refusal for a tap, a key or a swipe in the app [pkg] in this task, or null. */
    @JvmStatic
    fun refusal(task: String?, pkg: String?): String? = if (blocks(task) && phoneApp(pkg)) NO_PHONE_APP else null

    /** An End call button (always allowed: it only ends a call). */
    private val END_WORDS = Regex("""(?iu)^\s*(?:end call|end|hang up|end the call|disconnect|end voice call|end video call)\s*$""")

    @JvmStatic
    fun endsCall(labels: List<String?>): Boolean = labels.any { it != null && END_WORDS.matches(it) }

    /** The refusal for a tap on the item with these [labels] in the app [pkg] (End call always goes), or null. */
    @JvmStatic
    fun tapRefusal(task: String?, pkg: String?, labels: List<String?>): String? = if (endsCall(labels)) null else refusal(task, pkg)

    /** Words on an incoming call's screen: then the call isn't Maya's (it rings in, the user answers it). */
    private val INCOMING = Regex("""(?iu)^(?:answer|accept|decline|reject|swipe up to answer|incoming call|incoming)$""")

    /**
     * AP-1, phone test 23, defence in depth: a call Maya started without the user's approval, to end at once. True
     * when the task isn't a call, the screen just before Maya's step showed no call, and now an outgoing or ongoing
     * call shows (the in-call app or a Phone app with an End call button, and no Answer or Decline of a call ringing
     * in). [labels]: the words of the screen's items now.
     */
    @JvmStatic
    fun unapprovedCall(task: String?, callBefore: Boolean, pkgNow: String?, endCallShown: Boolean, labels: List<String>): Boolean {
        if (!notACall(task) || callBefore || !endCallShown) return false
        if (!inCallApp(pkgNow) && !phoneApp(pkgNow)) return false
        return labels.none { INCOMING.matches(it.trim()) }
    }

    /** What the model is told after Maya ended such a call. */
    const val ENDED = "Maya ended a call that started without the user's approval (this task doesn't ask for a call). " +
        "Don't open the Phone app or tap a contact again. If a detail is missing, use ask_user."
}
