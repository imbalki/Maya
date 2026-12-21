package app.maya

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyManager
import app.maya.calls.IncomingCalls
import app.maya.calls.SmsSend
import app.maya.lite.Direct
import app.maya.ui.settings.ExtraFeature
import app.maya.ui.settings.Features

/**
 * "Answer calls for me" (off by default; Settings → Extra features). While it is on and Android lets Maya read the
 * call state, a ringing call gets a heads-up notification from Maya: who is calling, and Answer, Decline, and
 * Text "I'll call you back". Each button is the user's own tap (their OK); nothing is answered or sent by itself.
 * Answer and Decline use Android's call controls (ANSWER_PHONE_CALLS); the reply is an SMS. The decisions are in
 * [IncomingCalls]; this is the Android side. Lives as long as Maya's accessibility service.
 */
class CallWatch(private val svc: MayaService) {
    private val calls = IncomingCalls()
    private var listening = false
    private var receiverOn = false

    @Suppress("DEPRECATION")
    private val listener = object : PhoneStateListener() {
        @Deprecated("Deprecated in Java")
        override fun onCallStateChanged(state: Int, phoneNumber: String?) {
            val name = phoneNumber?.takeIf { it.isNotBlank() }?.let { nameOf(it) }
            when (val a = calls.onState(state, phoneNumber, name)) {
                is IncomingCalls.Action.Show -> show(a.caller, a.number)
                IncomingCalls.Action.Hide -> hide()
                IncomingCalls.Action.None -> Unit
            }
        }
    }

    private fun granted(p: String) = svc.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    /** Starts or stops watching, as the switch and the permissions are now. Main thread. */
    @Suppress("DEPRECATION")
    fun refresh() {
        val want = IncomingCalls.canWatch(Features.of(svc).isOn(ExtraFeature.ANSWER_CALLS),
            granted(Manifest.permission.READ_PHONE_STATE))
        val tm = svc.getSystemService(TelephonyManager::class.java) ?: return
        if (want == listening) return
        try {
            tm.listen(listener, if (want) PhoneStateListener.LISTEN_CALL_STATE else PhoneStateListener.LISTEN_NONE)
            listening = want
        } catch (e: SecurityException) {
            listening = false
        }
        if (want && !receiverOn) {
            val f = IntentFilter().apply {
                addAction(ANSWER)
                addAction(DECLINE)
                addAction(REPLY)
            }
            if (Build.VERSION.SDK_INT >= 33) svc.registerReceiver(buttons, f, Context.RECEIVER_NOT_EXPORTED)
            else svc.registerReceiver(buttons, f)
            receiverOn = true
        } else if (!want && receiverOn) {
            stopReceiver()
        }
        if (!want) hide()
    }

    @Suppress("DEPRECATION")
    fun stop() {
        if (listening) {
            try {
                svc.getSystemService(TelephonyManager::class.java)?.listen(listener, PhoneStateListener.LISTEN_NONE)
            } catch (ignored: Exception) {
            }
            listening = false
        }
        if (receiverOn) stopReceiver()
        hide()
    }

    private fun stopReceiver() {
        try {
            svc.unregisterReceiver(buttons)
        } catch (ignored: Exception) {
        }
        receiverOn = false
    }

    private val buttons = object : BroadcastReceiver() {
        @Suppress("DEPRECATION")
        override fun onReceive(c: Context, i: Intent) {
            val tc = svc.getSystemService(TelecomManager::class.java)
            val canControl = granted(Manifest.permission.ANSWER_PHONE_CALLS)
            when (i.action) {
                ANSWER -> {
                    var done = false
                    if (canControl) {
                        try {
                            tc?.acceptRingingCall()
                            done = true
                        } catch (e: SecurityException) {
                        }
                    }
                    if (!done) toast("Maya isn't allowed to answer calls. Allow it in Answer calls for me.")
                }
                DECLINE -> endCall(tc, canControl)
                REPLY -> {
                    val number = i.getStringExtra("number")
                    endCall(tc, canControl)
                    if (IncomingCalls.canReply(number, granted(Manifest.permission.SEND_SMS))) {
                        // from the default SIM for texts, and said only once Android says it went (not on the main
                        // thread: Android's answer comes there)
                        Thread({
                            val r = SmsSend.send(svc, number!!, IncomingCalls.REPLY, null)
                            svc.mainHandler().post {
                                toast(if (r.status == Direct.Status.DONE) "Texted: " + IncomingCalls.REPLY else r.text)
                            }
                        }, "maya-call-reply").start()
                    } else {
                        toast("Maya can't text back: no number, or texting isn't allowed.")
                    }
                }
            }
            hide()
        }
    }

    @Suppress("DEPRECATION")
    private fun endCall(tc: TelecomManager?, canControl: Boolean) {
        if (!canControl) {
            toast("Maya isn't allowed to decline calls. Allow it in Answer calls for me.")
            return
        }
        try {
            tc?.endCall()
        } catch (e: SecurityException) {
            toast("Maya isn't allowed to decline calls. Allow it in Answer calls for me.")
        }
    }

    private fun toast(s: String) = android.widget.Toast.makeText(svc, s, android.widget.Toast.LENGTH_SHORT).show()

    /** The contact's name for this number, or null (not a contact, or contacts not allowed). */
    private fun nameOf(number: String): String? {
        if (!granted(Manifest.permission.READ_CONTACTS)) return null
        return try {
            svc.contentResolver.query(
                Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null,
            )?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (e: Exception) {
            null
        }
    }

    private fun show(caller: String, number: String?) {
        val nm = svc.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Calls Maya can answer", NotificationManager.IMPORTANCE_HIGH))
        fun pi(action: String, code: Int) = PendingIntent.getBroadcast(svc, code,
            Intent(action).setPackage(svc.packageName).putExtra("number", number),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = Notification.Builder(svc, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Call from $caller")
            .setContentText("Answer, decline, or text back \u201c${IncomingCalls.REPLY}\u201d.")
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Answer", pi(ANSWER, 1)).build())
            .addAction(Notification.Action.Builder(null, "Decline", pi(DECLINE, 2)).build())
        if (IncomingCalls.canReply(number, granted(Manifest.permission.SEND_SMS))) {
            b.addAction(Notification.Action.Builder(null, "Text: I'll call back", pi(REPLY, 3)).build())
        }
        try {
            nm.notify(ID, b.build())
        } catch (ignored: SecurityException) {
        }
    }

    private fun hide() {
        svc.getSystemService(NotificationManager::class.java)?.cancel(ID)
    }

    companion object {
        private const val CHANNEL = "maya_calls"
        private const val ID = 0x5CA11
        private const val ANSWER = "app.maya.CALL_ANSWER"
        private const val DECLINE = "app.maya.CALL_DECLINE"
        private const val REPLY = "app.maya.CALL_REPLY"
    }
}
