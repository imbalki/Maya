package app.maya.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import app.maya.R

/**
 * PC-1, phone test 8: asks for the 6-digit pairing code in a notification with a reply box, posted when Wireless
 * debugging's pairing service appears (the "Pair with device" dialog is open). The user pulls the notification
 * down over the dialog and types the code, so the dialog stays open, the way Shizuku does it on Android 11 on any
 * maker's skin. Notifications need no permission on Android 11 and 12; on 13 and later, when they're off, [post]
 * returns false and Background asks in the bubble's box instead.
 */
object PairingNotice {
    private const val CHANNEL = "maya_pairing"
    private const val ID = 0x5041 // "PA"
    const val KEY_CODE = "pairing_code"

    /** Gets the code the user typed (6 digits, from [PairingText.typed]); set by Background while it waits. */
    @Volatile
    @JvmStatic
    var onCode: ((String) -> Unit)? = null

    /** True when notifications can show (Android 13+: the permission; any version: not switched off for Maya). */
    @JvmStatic
    fun canPost(c: Context): Boolean = try {
        c.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
    } catch (e: Exception) {
        false
    }

    /** Posts (or posts again) the question. [again]: the last answer had no 6-digit code. False when it can't show. */
    @JvmStatic
    fun post(c: Context, again: Boolean): Boolean {
        if (!canPost(c)) return false
        val nm = c.getSystemService(NotificationManager::class.java) ?: return false
        nm.createNotificationChannel(NotificationChannel(CHANNEL, c.getString(R.string.pairing_channel),
            NotificationManager.IMPORTANCE_HIGH))
        val input = RemoteInput.Builder(KEY_CODE).setLabel(c.getString(R.string.pairing_code_hint)).build()
        // (a reply box needs a mutable intent from Android 12 on; it names Maya's own receiver)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
        val reply = PendingIntent.getBroadcast(c, ID, Intent(c, Receiver::class.java).setPackage(c.packageName), flags)
        val action = Notification.Action.Builder(null, c.getString(R.string.pairing_code_action), reply)
            .addRemoteInput(input).build()
        val text = c.getString(if (again) R.string.pairing_code_again else R.string.pairing_code_text)
        val n = Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(c.getString(R.string.pairing_code_title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .addAction(action)
            .setOngoing(true)
            .setOnlyAlertOnce(!again)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .build()
        return try {
            nm.notify(ID, n)
            true
        } catch (e: SecurityException) {
            false
        }
    }

    /** "Pairing…" in place of the question once a code came (the reply box's spinner stops). */
    @JvmStatic
    fun pairing(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        val n = Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(c.getString(R.string.pairing_code_title))
            .setContentText(c.getString(R.string.background_pairing))
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(60_000)
            .build()
        try {
            nm.notify(ID, n)
        } catch (ignored: SecurityException) {
        }
    }

    @JvmStatic
    fun cancel(c: Context) {
        try {
            c.getSystemService(NotificationManager::class.java)?.cancel(ID)
        } catch (ignored: Exception) {
        }
    }

    /** The reply from the notification's box. Not exported: only Maya's own notification reaches it. */
    class Receiver : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            val said = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_CODE)?.toString().orEmpty()
            val code = PairingText.typed(said)?.code
            val listener = onCode
            if (code == null || listener == null) {
                if (listener == null) cancel(c) else post(c, again = true)
                return
            }
            pairing(c)
            listener(code)
        }
    }
}
