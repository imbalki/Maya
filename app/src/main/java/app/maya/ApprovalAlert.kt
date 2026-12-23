package app.maya

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import app.maya.approvals.ApprovalAlertState
import app.maya.approvals.AskCard

/**
 * AP-1, AP-2, AP-6 (phone test 12): the card that waits for the user, on the REAL screen. "Call big friend" waited
 * for minutes on a card the user never saw: the task ran on Maya's hidden screen and the card stayed in the bubble.
 * Now every card that waits also shows
 * - as an overlay at the top of the phone's own screen (an accessibility overlay on the default display, so it is
 *   there over any app, whatever screen the task works on), with its answers as buttons, and
 * - as a heads-up notification with the same answers (Allow once, Always with this contact, Never), which stays
 *   (ongoing) until the card ends.
 * Both go when the card is answered (here, in the bubble, in the chat, by voice) or taken down because the task was
 * stopped; never by a timeout. Which card is up is decided by [ApprovalAlertState]; the answers go through the bubble,
 * so the chat notes them as for any answer. Agents can't tap it: while a card waits, Guard refuses every tap.
 */
class ApprovalAlert(private val svc: MayaService) {
    /** What a button does (the bubble answers its own card). */
    interface Answers {
        fun allowOnce()
        fun always()
        fun never()
        fun deny()
        fun option(o: String)

        /** r35: the user's own words, typed under "Something else…" on a question. */
        fun typed(text: String)
    }

    private val wm: WindowManager = svc.getSystemService(WindowManager::class.java)
    private var view: View? = null

    /** When the overlay was last drawn (uptime ms): see ApprovalAlertState.tapCounts. */
    private var shownAt = 0L

    /** AP-1, phone test 12: the overlay's window went away without an answer (Android took it): the card isn't lost. */
    fun interface Lost {
        fun lost()
    }

    /** Told when the overlay's window is taken away by anything but [hideOverlay] (main thread). */
    var onLost: Lost? = null

    private fun dp(v: Int): Int = Ui.dp(svc, v)

    /**
     * Puts the card on top of the real screen (replacing any other). options: a question's answers (null: approval).
     * compact (AP-1, phone test 12): a lock, password or PIN screen is in front: a small banner at the top, one line
     * and small buttons, so the keypad below stays free and touches outside it go through.
     */
    @JvmOverloads
    fun showOverlay(title: String, text: String, contact: String?, options: List<String>?, a: Answers, compact: Boolean = false) {
        hideOverlay()
        val box = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            if (compact) setPadding(dp(12), dp(8), dp(12), dp(8)) else setPadding(dp(16), dp(14), dp(16), dp(12))
            background = GradientDrawable().apply {
                setColor(Ui.CARD)
                cornerRadius = dp(20).toFloat()
                setStroke(dp(2), Ui.ACCENT)
            }
            elevation = dp(12).toFloat()
        }
        if (!compact) box.addView(TextView(svc).apply {
            this.text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Ui.ACCENT_TEXT)
            typeface = Ui.sans(svc, 700)
            letterSpacing = 0.06f
        })
        box.addView(TextView(svc).apply {
            this.text = text
            id = R.id.maya_ask_question
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 13f else AskCard.QUESTION_SP)
            setTextColor(Ui.TEXT)
            typeface = Ui.sans(svc, 500)
            maxLines = if (compact) 2 else 8
            ellipsize = TextUtils.TruncateAt.END
            if (compact) setPadding(0, 0, 0, dp(4)) else setPadding(0, dp(6), 0, dp(10))
            // TalkBack reads it out when it comes
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE
        })
        // r35 (owner, Dec 23: the answers weren't legible two to a row and cut short): the full card lists its answers one
        // under another, large and wrapping, then "Something else…" with a text field for the user's own words
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP
            y = statusBar() + dp(8)
            horizontalMargin = 0f
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            setTitle("Maya approval")
        }
        val frame = LinearLayout(svc)
        if (!compact) {
            val skip = svc.getString(R.string.card_skip)
            val rows = if (options != null) AskCard.rows(options, skip) else AskCard.approvalRows(contact)
            // (a long list scrolls inside the card, so the card never runs past the screen)
            val most = (svc.resources.displayMetrics.heightPixels * 0.6f).toInt()
            val scroll = object : android.widget.ScrollView(svc) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(most, View.MeasureSpec.AT_MOST))
                }
            }
            box.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            scroll.addView(AskRows.build(svc, rows, object : AskRows.Listener {
                override fun row(r: AskCard.Row) {
                    hideOverlay()
                    when (r.kind) {
                        AskCard.Kind.OPTION -> a.option(r.label)
                        AskCard.Kind.SKIP, AskCard.Kind.NOT_NOW -> a.deny()
                        AskCard.Kind.ALLOW_ONCE -> a.allowOnce()
                        AskCard.Kind.ALWAYS -> a.always()
                        AskCard.Kind.NEVER -> a.never()
                        AskCard.Kind.OTHER -> Unit
                    }
                }

                override fun typed(text: String) {
                    hideOverlay()
                    a.typed(text)
                }

                override fun fieldOpened() {
                    // the overlay takes the keyboard now (it couldn't while it only had buttons); touches outside it
                    // still go to the app under it
                    lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                    try {
                        if (view === frame) wm.updateViewLayout(frame, lp)
                    } catch (e: Exception) {
                        android.util.Log.w("Maya", "question overlay focus: " + e)
                    }
                }
            }, canTap = {
                // AG-1, AP-1, phone test 21: a tap that came as the overlay appeared was meant for the app under it
                ApprovalAlertState.tapCounts(android.os.SystemClock.uptimeMillis() - shownAt)
            }), android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.WRAP_CONTENT))
        }
        val labels: List<Pair<String, () -> Unit>> = if (!compact) emptyList() else if (options != null) {
            // (the question's own Skip or Cancel stands for the card's: never two Skips)
            val skip = svc.getString(R.string.card_skip)
            app.maya.approvals.CardButtons.withSkip(options, skip).map { o -> o to (if (o == skip && o !in options) ({ a.deny() }) else ({ a.option(o) })) }
        } else {
            val words = ApprovalAlertState.approvalAnswers(contact)
            words.map { w ->
                w to when {
                    w == ApprovalAlertState.ALLOW_ONCE || w == ApprovalAlertState.THIS_TIME -> ({ a.allowOnce() })
                    w == ApprovalAlertState.NEVER -> ({ a.never() })
                    w == ApprovalAlertState.NOT_NOW -> ({ a.deny() })
                    else -> ({ a.always() })
                }
            }
        }
        // two to a row: big enough to tap, short enough not to cover the app (compact: all in one small row)
        var row: LinearLayout? = null
        if (compact) {
            row = LinearLayout(svc).apply { orientation = LinearLayout.HORIZONTAL }
            box.addView(android.widget.HorizontalScrollView(svc).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        labels.forEachIndexed { i, (label, act) ->
            if (!compact && i % 2 == 0) {
                row = LinearLayout(svc).apply { orientation = LinearLayout.HORIZONTAL }
                box.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(6) })
            }
            val primary = i == 0
            val b = Button(svc).apply {
                this.text = label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Ui.sans(svc, 600)
                setTextColor(if (primary) Ui.ON_ACCENT else if (label == ApprovalAlertState.NEVER) Ui.ERR else Ui.TEXT)
                background = GradientDrawable().apply {
                    setColor(if (primary) Ui.ACCENT else Ui.CARD2)
                    cornerRadius = dp(14).toFloat()
                }
                minHeight = dp(if (compact) 34 else 44)
                if (compact) {
                    minimumHeight = dp(34)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setPadding(dp(12), 0, dp(12), 0)
                }
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
                setOnClickListener {
                    // AG-1, AP-1, phone test 21: a tap that came as the overlay appeared was meant for the app under it
                    if (!ApprovalAlertState.tapCounts(android.os.SystemClock.uptimeMillis() - shownAt)) return@setOnClickListener
                    hideOverlay()
                    act()
                }
            }
            if (compact) {
                row!!.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply {
                    if (i > 0) marginStart = dp(6)
                })
            } else {
                row!!.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i % 2 == 1) marginStart = dp(8)
                })
            }
        }
        frame.apply {
            setPadding(dp(10), 0, dp(10), 0)
            addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        frame.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}

            override fun onViewDetachedFromWindow(v: View) {
                if (view !== v) return // (hideOverlay took it down: the card was answered or ended)
                view = null
                onLost?.lost()
            }
        })
        try {
            shownAt = android.os.SystemClock.uptimeMillis()
            wm.addView(frame, lp)
            view = frame
        } catch (e: Exception) {
            android.util.Log.w("Maya", "approval overlay: " + e)
        }
    }

    /** AP-1, r36: is the card's overlay on the screen now (Android may take it away: a reconnect, a crash of the UI)? */
    val showing: Boolean get() = view?.isAttachedToWindow == true

    fun hideOverlay() {
        val v = view ?: return
        view = null
        try {
            wm.removeView(v)
        } catch (ignored: Exception) {
        }
    }

    private fun statusBar(): Int {
        val id = svc.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) svc.resources.getDimensionPixelSize(id) else dp(24)
    }

    /**
     * The card's heads-up notification, with its answers. Shares its tag and id with the lock screen's notice for the
     * same chat (Triggers.approvalShown), so there is one per chat; it is ongoing, so it can't be swiped away unanswered.
     */
    fun notify(chat: String?, title: String, text: String, contact: String?, options: List<String>?) {
        val nm = svc.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(Triggers.APPROVALS, svc.getString(R.string.approvals_channel),
            NotificationManager.IMPORTANCE_HIGH))
        val id = chat.toString().hashCode()
        val open = if (chat != null && ChatHub.get(svc).sessions.find(chat) != null) Triggers.openChat(svc, chat)
        else PendingIntent.getActivity(svc, 0, Intent(svc, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(svc, Triggers.APPROVALS)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            // what it asks may be private (a message's text): a lock screen that hides such things shows this
            .setPublicVersion(Notification.Builder(svc, Triggers.APPROVALS).setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(svc.getString(R.string.card_locked_title, svc.getString(R.string.app_name))).build())
        if (options == null) {
            fun action(label: String, code: Int, ok: Boolean, choice: String?): Notification.Action {
                val pi = PendingIntent.getBroadcast(svc, id * 8 + code, Intent(Triggers.ACTION_CARD).setPackage(svc.packageName)
                    .putExtra("chat", chat).putExtra("text", text).putExtra("ok", ok).putExtra("choice", choice),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                val ab = Notification.Action.Builder(null, label, pi)
                // a yes from the lock screen needs the phone unlocked first (Android 12+; older: checked when it comes)
                if (ok && Build.VERSION.SDK_INT >= 31) ab.setAuthenticationRequired(true)
                return ab.build()
            }
            b.addAction(action(if (contact.isNullOrBlank()) ApprovalAlertState.ALLOW_ONCE else ApprovalAlertState.THIS_TIME, 1, true, null))
            if (!contact.isNullOrBlank()) { // AP-6 (a notification shows three actions: Not now is on the overlay)
                b.addAction(action(ApprovalAlertState.ALWAYS, 5, true, Bubble.CHOICE_ALWAYS))
                b.addAction(action(ApprovalAlertState.NEVER, 6, false, Bubble.CHOICE_NEVER))
            } else {
                b.addAction(action(ApprovalAlertState.NOT_NOW, 0, false, null))
            }
        } else {
            var k = 0
            // r35: the first two answers, then "Something else…", a reply box for the user's own words
            for (o in AskCard.noticeAnswers(options)) {
                val pi = PendingIntent.getBroadcast(svc, id * 8 + 2 + k++, Intent(Triggers.ACTION_CARD).setPackage(svc.packageName)
                    .putExtra("chat", chat).putExtra("text", text).putExtra("option", o),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                b.addAction(Notification.Action.Builder(null, o, pi).build())
            }
            // (a reply box's answer is written into the intent, so its PendingIntent must be mutable on Android 12+)
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val reply = PendingIntent.getBroadcast(svc, id * 8 + 7, Intent(Triggers.ACTION_CARD).setPackage(svc.packageName)
                .putExtra("chat", chat).putExtra("text", text).putExtra("typed_reply", true),
                mutable or PendingIntent.FLAG_UPDATE_CURRENT)
            val input = android.app.RemoteInput.Builder(REPLY_KEY).setLabel(AskCard.OTHER_HINT).build()
            b.addAction(Notification.Action.Builder(null, if (AskCard.answers(options).isEmpty()) AskCard.TYPE_ONLY else AskCard.OTHER, reply)
                .addRemoteInput(input).build())
        }
        try {
            nm.notify(TAG, id, b.build())
        } catch (ignored: SecurityException) {
        }
    }

    /**
     * AP-1, r36: the card waited minutes with no answer: its notification goes again, so the phone sounds once more
     * (a notification posted again with the same id stays quiet: it is taken down first).
     */
    fun remind(chat: String?, title: String, text: String, contact: String?, options: List<String>?) {
        cancel(chat)
        notify(chat, title, text, contact, options)
    }

    fun cancel(chat: String?) {
        svc.getSystemService(NotificationManager::class.java)?.cancel(TAG, chat.toString().hashCode())
    }

    companion object {
        /** Triggers' tag for an approval's notification (one per chat). */
        const val TAG = "rule_ok"

        /** r35: the reply box's key on a question's notification ("Something else…"). */
        const val REPLY_KEY = "maya_ask_other_text"

        /** r35: the words typed in a question notification's reply box, or null. */
        @JvmStatic
        fun typedReply(i: Intent): String? {
            if (!i.getBooleanExtra("typed_reply", false)) return null
            val r = android.app.RemoteInput.getResultsFromIntent(i) ?: return null
            return AskCard.typed(r.getCharSequence(REPLY_KEY))
        }
    }
}
