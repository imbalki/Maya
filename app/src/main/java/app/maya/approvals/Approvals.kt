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
        instance ?: ApprovalPolicy(ContactRuleFile(File(File(c.applicationContext.filesDir, "approvals"), "contact_choices.txt")))
            .also { instance = it }
    }

    /** A text to this contact in this app (contact null: not known), for [ApprovalPolicy.decide]. */
    @JvmStatic
    fun sendText(app: String?, contact: String?): ApprovalRequest =
        ApprovalRequest(ActionKind.SEND_TEXT, contact?.takeIf { it.isNotBlank() }?.let { Contact(app, it.trim()) })

    /** A call to this contact (AP-6: its own Always / Never, apart from texts), for [ApprovalPolicy.decide]. */
    @JvmStatic
    fun call(contact: String?): ApprovalRequest =
        ApprovalRequest(ActionKind.CALL, contact?.takeIf { it.isNotBlank() }?.let { Contact(CALLS_APP, it.trim()) })

    /** The app a call rule is kept under (calls go from Maya, whatever the phone app is). */
    const val CALLS_APP = "calls"

    /** Settings: the stored Always and Never choices, newest first. */
    @JvmStatic
    fun rules(c: Context): List<ContactRule> = policy(c).rules()

    /** Settings: remove a choice. */
    @JvmStatic
    fun remove(c: Context, rule: ContactRule): Boolean = policy(c).remove(rule)
}
