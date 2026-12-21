package app.maya

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.PhoneNumberUtils
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import app.maya.approvals.Answer
import app.maya.approvals.Approvals
import app.maya.approvals.Decision
import app.maya.lite.Direct
import app.maya.lite.LitePhone
import app.maya.run.RunStop
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * AG-1, phone test 9: the light helper's contacts and number formats. Contacts are read only for a call or a text
 * the model asked for by name; the first time, Android asks the user to allow it (as the calendar tools do).
 */
class LitePhoneImpl(private val c: Context) : LitePhone {
    override fun contacts(name: String): List<Pair<String, String>> {
        if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            val r = try {
                PhoneToolActivity.run(c, PhoneToolActivity.CONTACTS_PERMISSION, null, 120)
            } catch (e: InterruptedException) {
                null
            }
            if (r != true) return emptyList()
        }
        val out = mutableListOf<Pair<String, String>>()
        try {
            c.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?", arrayOf("%" + name.trim() + "%"),
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC",
            )?.use { cur ->
                while (cur.moveToNext() && out.size < 10) {
                    val n = cur.getString(0) ?: continue
                    val num = cur.getString(1) ?: continue
                    if (out.none { it.first == n }) out += n to num
                }
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return out
    }

    // ------------------------------------------------------------------ AP-1, phone test 12: calls and SMS from Maya

    override fun directCall(session: String, label: String, number: String): Direct {
        if (!permitted(Manifest.permission.CALL_PHONE, PhoneToolActivity.CALL_PERMISSION)) return Direct(Direct.Status.NO_PERMISSION)
        return try {
            c.startActivity(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Direct(Direct.Status.DONE)
        } catch (e: Exception) {
            Direct(Direct.Status.FAILED, "Maya couldn't start the call: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    override fun directSms(session: String, name: String?, number: String, text: String): Direct {
        val svc = MayaService.get() ?: return Direct.UNSUPPORTED
        if (!permitted(Manifest.permission.SEND_SMS, PhoneToolActivity.SMS_PERMISSION)) return Direct(Direct.Status.NO_PERMISSION)
        // AP-6: the user's Always or Never for this contact, as texts in their SMS app are kept
        val app = try {
            Telephony.Sms.getDefaultSmsPackage(c)
        } catch (e: Exception) {
            null
        }
        val policy = Approvals.policy(c)
        val req = Approvals.sendText(app, name)
        when (policy.decide(req)) {
            Decision.BLOCK -> return Direct(Direct.Status.DENIED, "BLOCKED by Maya: the user chose never to text \u201c$name\u201d. " +
                "Nothing was sent. Only they can change it, in Maya's Settings.")
            Decision.ALLOW -> Unit // their Always for this contact
            Decision.ASK -> {
                val label = if (name == null) number else "$name ($number)"
                val answer = asCaller(session) { svc.askConfirm(Direct.smsCard(label, text), false, name) }
                if (MayaService.ALWAYS_APPROVED == answer) policy.answer(req, Answer.ALWAYS_WITH_CONTACT)
                if (MayaService.NEVER_DENIED == answer) {
                    policy.answer(req, Answer.NEVER)
                    return Direct(Direct.Status.DENIED, "BLOCKED by Maya: the user chose never to text \u201c$name\u201d. Nothing was sent.")
                }
                if (answer.startsWith("CHANGES")) return Direct(Direct.Status.CHANGES, "Not sent: the user wants changes first. $answer")
                if (!answer.startsWith("APPROVED")) return Direct(Direct.Status.DENIED, answer)
            }
        }
        if (RunStop.isStopped(session)) return Direct(Direct.Status.DENIED, RunStop.STOPPED)
        return send(number, text)
    }

    /** Sends the SMS and waits for Android's word on each part (a minute at most). */
    private fun send(number: String, text: String): Direct {
        val sm: SmsManager = (if (Build.VERSION.SDK_INT >= 31) c.getSystemService(SmsManager::class.java) else null)
            ?: SmsManager.getDefault()
        val parts = sm.divideMessage(text)
        val action = "app.maya.SMS_SENT." + System.nanoTime()
        val left = CountDownLatch(parts.size)
        val errors = java.util.Collections.synchronizedList(mutableListOf<Int>())
        val rcv = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, i: Intent) {
                if (resultCode != Activity.RESULT_OK) errors += resultCode
                left.countDown()
            }
        }
        val f = IntentFilter(action)
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(rcv, f, Context.RECEIVER_NOT_EXPORTED) else c.registerReceiver(rcv, f)
        try {
            val sent = ArrayList((0 until parts.size).map {
                PendingIntent.getBroadcast(c, it, Intent(action).setPackage(c.packageName), PendingIntent.FLAG_IMMUTABLE)
            })
            try {
                if (parts.size <= 1) sm.sendTextMessage(number, null, text, sent[0], null)
                else sm.sendMultipartTextMessage(number, null, parts, sent, null)
            } catch (e: Exception) {
                return Direct(Direct.Status.FAILED, "The SMS wasn't sent: " + (e.message ?: e.javaClass.simpleName) + ".")
            }
            if (!left.await(60, TimeUnit.SECONDS)) {
                return Direct(Direct.Status.FAILED, "Maya asked the phone to send the SMS, but the phone didn't say whether " +
                    "it went. Check Messages before sending it again.")
            }
            if (errors.isNotEmpty()) return Direct(Direct.Status.FAILED, "The SMS wasn't sent: " + Direct.smsFailure(errors[0]) + ".")
            return Direct(Direct.Status.DONE)
        } finally {
            try {
                c.unregisterReceiver(rcv)
            } catch (ignored: Exception) {
            }
        }
    }

    /**
     * Has the user given this permission? The first time, Maya explains why and Android asks (PhoneToolActivity);
     * after a no, Maya doesn't ask again by itself (the user can allow it in Android's settings) and taps the app.
     */
    private fun permitted(perm: String, job: String): Boolean {
        if (c.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) return true
        val sp = c.getSharedPreferences("maya_direct", Context.MODE_PRIVATE)
        if (sp.getBoolean("asked_$job", false)) return false
        sp.edit().putBoolean("asked_$job", true).apply()
        val r = try {
            PhoneToolActivity.run(c, job, null, 120)
        } catch (e: InterruptedException) {
            null
        }
        return r == true && c.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
    }

    /** Runs [f] as the chat's own tool call would (the card then belongs to that chat, and its Stop takes it down). */
    private fun <T> asCaller(session: String, f: () -> T): T {
        McpServer.CALLER_CHAT.set(session)
        McpServer.CALLER_KEY.set(session)
        try {
            return f()
        } finally {
            McpServer.CALLER_CHAT.remove()
            McpServer.CALLER_KEY.remove()
        }
    }

    // PC-2, phone test 12: apps that read blank on the hidden screen on this phone go to the real screen next time
    override fun hiddenScreenFails(app: String): Boolean =
        c.getSharedPreferences(HIDDEN, Context.MODE_PRIVATE).getBoolean(app, false)

    override fun rememberHiddenScreenFails(app: String) {
        c.getSharedPreferences(HIDDEN, Context.MODE_PRIVATE).edit().putBoolean(app, true).apply()
    }

    override fun international(number: String): String? {
        if (number.startsWith("+")) return number
        val tm = c.getSystemService(TelephonyManager::class.java)
        val iso = listOfNotNull(tm?.simCountryIso, tm?.networkCountryIso, Locale.getDefault().country)
            .firstOrNull { it.isNotBlank() }?.uppercase(Locale.ROOT) ?: return null
        return try {
            PhoneNumberUtils.formatNumberToE164(number, iso)
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        private const val HIDDEN = "maya_hidden_screen_apps"
    }
}
