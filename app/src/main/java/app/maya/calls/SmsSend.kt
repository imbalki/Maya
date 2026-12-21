package app.maya.calls

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import app.maya.lite.Direct
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * AP-1 (phone test 12): an SMS sent by Maya itself with Android's SmsManager, after the user's OK, waiting for
 * Android's word on each part (a minute at most): sent, or why not. On a dual-SIM phone it goes from [sub] (the SIM the
 * user picked), else from the phone's default SIM for texts. Used by the quick helper and by "Answer calls for me".
 */
object SmsSend {
    private val seq = AtomicInteger()

    /** The SmsManager for this SIM (null: the phone's default for texts). */
    @Suppress("DEPRECATION")
    @JvmStatic
    fun manager(c: Context, sub: Int?): SmsManager {
        val id = sub ?: SubscriptionManager.getDefaultSmsSubscriptionId().takeIf { it != SubscriptionManager.INVALID_SUBSCRIPTION_ID }
        return if (Build.VERSION.SDK_INT >= 31) {
            val base = c.getSystemService(SmsManager::class.java) ?: SmsManager.getDefault()
            if (id != null) base.createForSubscriptionId(id) else base
        } else {
            if (id != null) SmsManager.getSmsManagerForSubscriptionId(id) else SmsManager.getDefault()
        }
    }

    @JvmStatic
    fun send(c: Context, number: String, text: String, sub: Int?): Direct {
        val sm = try {
            manager(c, sub)
        } catch (e: Exception) {
            return Direct(Direct.Status.FAILED, "The SMS wasn't sent: the phone has no SIM Maya can text from.")
        }
        val parts = sm.divideMessage(text)
        if (parts.isEmpty()) return Direct(Direct.Status.FAILED, "The SMS wasn't sent: the message is empty.")
        val action = "app.maya.SMS_SENT." + seq.incrementAndGet() + "." + System.nanoTime()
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
            val base = seq.get() * 16
            val sent = ArrayList((0 until parts.size).map {
                PendingIntent.getBroadcast(c, base + it, Intent(action).setPackage(c.packageName),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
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
}
