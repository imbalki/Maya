package app.maya

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import app.maya.run.ScreenGate
import app.maya.ui.permission.PermissionChecks
import app.maya.ui.permission.PermissionKind

/**
 * PC-5, phone test 13: a screen tool was refused because Maya's accessibility service isn't connected. The chat
 * says so with the way to fix it (ScreenGate.CHAT_TEXT), and a notification opens the phone's Accessibility
 * settings at Maya (tap it, turn Maya on). Once a minute at most.
 */
object AccessNotice {
    private const val CHANNEL = "maya_access"
    private const val ID = 0x6d61

    @Volatile
    private var lastAt = 0L

    /** Says it in chat [chat] (when known) and posts the notification; any thread. */
    @JvmStatic
    fun tell(c: Context, chat: String?) {
        val now = SystemClock.elapsedRealtime()
        if (lastAt != 0L && now - lastAt < 60_000) return
        lastAt = now
        val app = c.applicationContext
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try {
                if (chat != null) {
                    val hub = ChatHub.get(app)
                    val ses = hub.sessions.find(chat)
                    if (ses != null) hub.note(ses, Bubble.Kind.ERROR, ScreenGate.CHAT_TEXT)
                }
            } catch (e: Exception) {
                android.util.Log.w("Maya", "access notice (chat): $e")
            }
            try {
                notifyFix(app)
            } catch (e: Exception) {
                android.util.Log.w("Maya", "access notice: $e")
            }
        }
    }

    private fun notifyFix(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Accessibility service", NotificationManager.IMPORTANCE_HIGH))
        val page = PermissionChecks.intents(c, PermissionKind.ACCESSIBILITY).last()
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(c, ID, page, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Turn on Maya in Accessibility")
            .setContentText("Maya can't touch the screen until it's on. Tap to open the setting.")
            .setStyle(Notification.BigTextStyle().bigText(
                "Maya can't touch the screen until its accessibility service is on. Tap here, then Maya, and turn it " +
                    "on. If it says it's malfunctioning, turn it off and on again."))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try {
            nm.notify(ID, n)
        } catch (ignored: SecurityException) {
        }
    }

    /** The service is back: the notification goes. */
    @JvmStatic
    fun clear(c: Context) {
        try {
            c.getSystemService(NotificationManager::class.java)?.cancel(ID)
        } catch (ignored: Exception) {
        }
        lastAt = 0L
    }
}
