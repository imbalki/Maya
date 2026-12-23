package app.maya

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import app.maya.approvals.AskCard

/**
 * AP-1, r35 (owner, Dec 23: options weren't legible): the answers of Maya's question card as a vertical list, one full-width
 * row each with a round bullet and large text that wraps, then "Something else…" with a text field and Send for the
 * user's own words. The same rows on the overlay ([ApprovalAlert]), the bubble's panel and the chat screen. What each
 * row is and its view id come from [AskCard]; a tester over adb finds them by resource-id (app.maya:id/maya_ask_option_1…).
 */
object AskRows {
    /** What the rows do. */
    interface Listener {
        /** A row other than "Something else…" was tapped (an answer, Skip, or an approval's answer). */
        fun row(r: AskCard.Row)

        /** The user's own words, sent from the text field (already trimmed, never empty). */
        fun typed(text: String)

        /** The text field just opened: a window that can't take the keyboard yet makes itself able to. */
        fun fieldOpened() {}
    }

    /** The view id of an [AskCard] id name (View.NO_ID for one that has none). */
    @JvmStatic
    fun viewId(name: String): Int = when (name) {
        "maya_ask_question" -> R.id.maya_ask_question
        "maya_ask_option_1" -> R.id.maya_ask_option_1
        "maya_ask_option_2" -> R.id.maya_ask_option_2
        "maya_ask_option_3" -> R.id.maya_ask_option_3
        "maya_ask_option_4" -> R.id.maya_ask_option_4
        "maya_ask_option_5" -> R.id.maya_ask_option_5
        "maya_ask_option_6" -> R.id.maya_ask_option_6
        "maya_ask_skip" -> R.id.maya_ask_skip
        "maya_ask_other" -> R.id.maya_ask_other
        "maya_ask_other_text" -> R.id.maya_ask_other_text
        "maya_ask_other_send" -> R.id.maya_ask_other_send
        "maya_ask_allow_once" -> R.id.maya_ask_allow_once
        "maya_ask_this_time" -> R.id.maya_ask_this_time
        "maya_ask_always" -> R.id.maya_ask_always
        "maya_ask_never" -> R.id.maya_ask_never
        "maya_ask_not_now" -> R.id.maya_ask_not_now
        else -> View.NO_ID
    }

    private fun dp(c: Context, v: Int): Int = Ui.dp(c, v)

    /**
     * The rows, in a vertical box. [canTap]: false while a tap can't count yet (the overlay's first moments); a tap
     * then does nothing. [typeInline]: "Something else…" opens a text field and Send under it; false: it is only
     * reported as tapped ([Listener.row] with [AskCard.Kind.OTHER]), and the surface has its own place to type.
     */
    @JvmStatic
    @JvmOverloads
    fun build(c: Context, rows: List<AskCard.Row>, l: Listener, canTap: () -> Boolean = { true }, typeInline: Boolean = true): LinearLayout {
        val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        for (r in rows) {
            val row = rowView(c, r)
            box.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(c, 8) })
            if (r.kind == AskCard.Kind.OTHER && typeInline) {
                row.setOnClickListener {
                    if (!canTap()) return@setOnClickListener
                    openField(c, box, row, l, canTap)
                }
            } else {
                row.setOnClickListener {
                    if (!canTap()) return@setOnClickListener
                    l.row(r)
                }
            }
        }
        return box
    }

    private fun primary(r: AskCard.Row) = r.kind == AskCard.Kind.ALLOW_ONCE

    private fun rowView(c: Context, r: AskCard.Row): LinearLayout {
        val fill = if (primary(r)) Ui.ACCENT else Ui.CARD2
        val ink = when {
            primary(r) -> Ui.ON_ACCENT
            r.kind == AskCard.Kind.NEVER -> Ui.ERR
            r.kind == AskCard.Kind.SKIP || r.kind == AskCard.Kind.NOT_NOW -> Ui.TEXT2
            else -> Ui.TEXT
        }
        val row = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(c, AskCard.ROW_MIN_DP)
            setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12))
            background = Ui.outlined(c, fill, 14, if (primary(r)) fill else Theme.withAlpha(Ui.ACCENT, 0x55), 1)
            isClickable = true
            isFocusable = true
            id = viewId(r.id)
            contentDescription = r.label
        }
        // the bullet: a ring (a radio button's look), a filled dot for the main answer
        val dot = View(c).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (primary(r)) setColor(Ui.ON_ACCENT) else setStroke(dp(c, 2), if (r.kind == AskCard.Kind.NEVER) Ui.ERR else Ui.ACCENT_TEXT)
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        row.addView(dot, LinearLayout.LayoutParams(dp(c, 18), dp(c, 18)).apply { marginEnd = dp(c, 14) })
        val label = TextView(c).apply {
            text = r.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, AskCard.TEXT_SP)
            setTextColor(ink)
            typeface = Ui.sans(c, if (primary(r)) 600 else 500)
            // never cut short: long answers wrap to as many lines as they need
            setSingleLine(false)
            maxLines = Int.MAX_VALUE
            setLineSpacing(0f, 1.1f)
            // r36 (phone run 29): the answer's words are in the accessibility tree as text (not only the row's
            // description), so a tester over adb finds the row by its text; TalkBack still reads the row once
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        row.addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    /** "Something else…" tapped: a text field and Send under it (once), with the keyboard. */
    private fun openField(c: Context, box: LinearLayout, other: View, l: Listener, canTap: () -> Boolean) {
        val had = box.findViewById<EditText>(R.id.maya_ask_other_text)
        if (had != null) {
            had.requestFocus()
            return
        }
        l.fieldOpened()
        val field = EditText(c).apply {
            id = R.id.maya_ask_other_text
            Ui.caret(this)
            hint = AskCard.OTHER_HINT
            contentDescription = AskCard.OTHER_HINT
            setHintTextColor(Ui.MUTED)
            setTextColor(Ui.TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, AskCard.TEXT_SP)
            minLines = 1
            maxLines = 5
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12))
            background = Ui.outlined(c, Ui.BG, 12, Ui.ACCENT, 1)
        }
        val send = Button(c).apply {
            id = R.id.maya_ask_other_send
            text = AskCard.SEND
            contentDescription = AskCard.SEND
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, AskCard.TEXT_SP)
            typeface = Ui.sans(c, 600)
            setTextColor(Ui.ON_ACCENT)
            background = Ui.rounded(c, Ui.ACCENT, 14)
            minHeight = dp(c, 48)
        }
        val go = fun() {
            if (!canTap()) return
            val t = AskCard.typed(field.text)
            if (t == null) {
                field.requestFocus()
                return
            }
            try {
                c.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(field.windowToken, 0)
            } catch (ignored: Exception) {
            }
            l.typed(t)
        }
        send.setOnClickListener { go() }
        field.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEND) {
                go()
                true
            } else false
        }
        val at = box.indexOfChild(other) + 1
        box.addView(field, at, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(c, 8) })
        box.addView(send, at + 1, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(c, 8) })
        field.post {
            field.requestFocus()
            try {
                c.getSystemService(InputMethodManager::class.java)?.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
            } catch (ignored: Exception) {
            }
        }
    }
}
