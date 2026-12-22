package app.maya.miniapp

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import app.maya.MiniAppGlue
import app.maya.R

/**
 * WI-3 (owner-approved "Maya writes, Maya runs"): one generic home-screen widget, "Maya mini app". Each placed widget
 * is set to one mini app (on its set-up screen, [MiniAppWidgetConfig], or by Maya's request to pin it); it shows the
 * app's title and up to four summary lines from its data ([WidgetSummary]), refreshed whenever the app's data changes,
 * and a tap opens the app.
 */
class MiniAppWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, mgr: AppWidgetManager, ids: IntArray) {
        for (w in ids) update(c, mgr, w)
    }

    override fun onDeleted(c: Context, ids: IntArray) {
        val e = prefs(c).edit()
        for (w in ids) e.remove(key(w))
        e.apply()
    }

    override fun onReceive(c: Context, intent: Intent) {
        super.onReceive(c, intent)
        if (intent.action != ACTION_PINNED) return
        val w = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val app = intent.getStringExtra(EXTRA_APP)
        // (only the pin Maya itself asked for in the last few minutes: this receiver is reachable by the launcher)
        if (w == AppWidgetManager.INVALID_APPWIDGET_ID || app == null || pendingPin(c) != app) return
        assign(c, w, app)
    }

    companion object {
        const val ACTION_PINNED = "app.maya.miniapp.PINNED"
        const val EXTRA_APP = "app.maya.miniapp.APP"
        private const val FILE = "maya_miniapp_widgets"
        private const val PENDING = "pending_pin"
        private const val PENDING_AT = "pending_pin_at"
        private const val PIN_WINDOW_MS = 5 * 60 * 1000L

        private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        private fun key(w: Int) = "w$w"

        /** The mini app widget [w] shows, or null. */
        @JvmStatic
        fun appOf(c: Context, w: Int): String? = prefs(c).getString(key(w), null)

        /** Widget [w] now shows mini app [app]. */
        @JvmStatic
        fun assign(c: Context, w: Int, app: String) {
            prefs(c).edit().putString(key(w), app).remove(PENDING).remove(PENDING_AT).apply()
            update(c, AppWidgetManager.getInstance(c), w)
        }

        /** The mini app Maya asked the home screen to pin in the last few minutes, or null. */
        @JvmStatic
        fun pendingPin(c: Context): String? {
            val p = prefs(c)
            val at = p.getLong(PENDING_AT, 0L)
            if (System.currentTimeMillis() - at > PIN_WINDOW_MS) return null
            return p.getString(PENDING, null)
        }

        @JvmStatic
        fun pinSupported(c: Context): Boolean = try {
            AppWidgetManager.getInstance(c).isRequestPinAppWidgetSupported
        } catch (e: Exception) {
            false
        }

        /**
         * Asks the home screen to add mini app [app]'s widget (Android 8+; the user taps Add there). Null when asked;
         * else why not, in plain words.
         */
        @JvmStatic
        fun requestPin(c: Context, app: String): String? {
            val mgr = AppWidgetManager.getInstance(c)
            if (!pinSupported(c)) return "Your home screen can't add it from here. Long-press the home screen, tap Widgets and drag Maya mini app there."
            prefs(c).edit().putString(PENDING, app).putLong(PENDING_AT, System.currentTimeMillis()).apply()
            val cb = PendingIntent.getBroadcast(c, app.hashCode(),
                Intent(c, MiniAppWidget::class.java).setAction(ACTION_PINNED).putExtra(EXTRA_APP, app),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            return try {
                if (mgr.requestPinAppWidget(ComponentName(c, MiniAppWidget::class.java), null, cb)) null
                else "Your home screen didn't take the request. Long-press the home screen, tap Widgets and drag Maya mini app there."
            } catch (e: Exception) {
                "Couldn't ask the home screen: " + (e.message ?: "error")
            }
        }

        /** Every placed widget that shows mini app [app] is drawn again (its data changed, or it was deleted). */
        @JvmStatic
        fun refresh(c: Context, app: String) {
            val mgr = AppWidgetManager.getInstance(c) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(c, MiniAppWidget::class.java)) ?: return
            for (w in ids) if (appOf(c, w) == app) update(c, mgr, w)
        }

        private val LINES = intArrayOf(R.id.miniapp_line1, R.id.miniapp_line2, R.id.miniapp_line3, R.id.miniapp_line4)

        @JvmStatic
        fun update(c: Context, mgr: AppWidgetManager, w: Int) {
            val v = RemoteViews(c.packageName, R.layout.miniapp_widget)
            val app = appOf(c, w)
            val view = app?.let {
                try {
                    MiniAppGlue.store(c).summary(it)
                } catch (e: Exception) {
                    null
                }
            }
            val tap: Intent
            if (app == null || view == null) {
                v.setTextViewText(R.id.miniapp_title, c.getString(R.string.miniapp_widget_label))
                v.setTextViewText(R.id.miniapp_line1, if (app == null) "Tap to choose a mini app" else "This mini app was deleted. Tap to choose another.")
                for (i in 1 until LINES.size) v.setViewVisibility(LINES[i], View.GONE)
                v.setViewVisibility(LINES[0], View.VISIBLE)
                tap = Intent(c, MiniAppWidgetConfig::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, w)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } else {
                v.setTextViewText(R.id.miniapp_title, view.title)
                for (i in LINES.indices) {
                    val line = view.lines.getOrNull(i)
                    v.setViewVisibility(LINES[i], if (line == null) View.GONE else View.VISIBLE)
                    if (line != null) v.setTextViewText(LINES[i], line)
                }
                tap = MiniAppActivity.intent(c, app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            v.setOnClickPendingIntent(R.id.miniapp_root, PendingIntent.getActivity(c, w, tap,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            mgr.updateAppWidget(w, v)
        }
    }
}
