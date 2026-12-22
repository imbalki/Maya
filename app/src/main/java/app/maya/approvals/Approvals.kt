package app.maya.approvals

import android.content.Context
import java.io.File

/**
 * The app's one [ApprovalPolicy], with the user's contact choices in Maya's private storage (AP-6). Java callers:
 * Guard, Tools and the Settings screen (list and remove).
 */
object Approvals {
    @Volatile
    private var instance: ApprovalPolicy? = null

    @JvmStatic
    fun policy(c: Context): ApprovalPolicy = instance ?: synchronized(this) {
        instance ?: ApprovalPolicy(ContactRuleFile(File(File(c.applicationContext.filesDir, "approvals"), "contact_choices.txt")),
            PhoneContactBook(c)) // phone test 13: rules by the contact's whole name and numbers
            .also { instance = it }
    }

    /**
     * AP-6, phone test 24: vague Always and Never rules (anyone, the share sheet's pick, a pattern) are dropped when
     * Maya starts ([ApprovalPolicy.cleanUp]), off the main thread; a failure is only logged. Returns at once.
     */
    @JvmStatic
    fun cleanUpOnStart(c: Context) {
        val app = c.applicationContext ?: c
        Thread({
            try {
                val n = policy(app).cleanUp()
                if (n > 0) android.util.Log.i("Maya", "approvals: dropped $n vague rule(s) at start")
            } catch (t: Throwable) {
                android.util.Log.w("Maya", "approvals: rule clean-up at start failed", t)
            }
        }, "maya-rules-cleanup").start()
    }

    /**
     * A text to this contact in this app (contact null: not known), for [ApprovalPolicy.decide]. [number]: the
     * contact's number when Maya knows it (phone test 12: a rule then matches by name or number). A contact given only
     * as a number is that number.
     */
    @JvmStatic
    @JvmOverloads
    fun sendText(app: String?, contact: String?, number: String? = null): ApprovalRequest =
        ApprovalRequest(ActionKind.SEND_TEXT, who(app, contact, number))

    /** A call to this contact (AP-6: its own Always / Never, apart from texts), for [ApprovalPolicy.decide]. */
    @JvmStatic
    @JvmOverloads
    fun call(contact: String?, number: String? = null): ApprovalRequest =
        ApprovalRequest(ActionKind.CALL, who(CALLS_APP, contact, number))

    private fun who(app: String?, contact: String?, number: String?): Contact? {
        val name = contact?.trim()?.takeIf { it.isNotEmpty() } ?: number?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return Contact(app, name, number?.trim()?.takeIf { it.isNotEmpty() })
    }

    /**
     * AP-6, phone test 12: the request for a commit Maya found on the screen (a Send or a Call button): a text to the
     * contact in that app, or a call to them (calls tapped in the Phone app share the rule of calls Maya places
     * itself). Null for anything else (pay, post, install: no lasting answer) or when nobody could be read.
     */
    @JvmStatic
    fun forCommit(kind: CommitKind, app: String?, recipient: String?): ApprovalRequest? = when {
        recipient.isNullOrBlank() -> null
        kind == CommitKind.SEND_TEXT -> sendText(app, recipient)
        kind == CommitKind.CALL -> call(recipient)
        else -> null
    }

    /** The app a call rule is kept under (calls go from Maya, whatever the phone app is). */
    const val CALLS_APP = "calls"

    /** Settings: the stored Always and Never choices, newest first. */
    @JvmStatic
    fun rules(c: Context): List<ContactRule> = policy(c).rules()

    /** Settings: remove a choice. */
    @JvmStatic
    fun remove(c: Context, rule: ContactRule): Boolean = policy(c).remove(rule)
}
