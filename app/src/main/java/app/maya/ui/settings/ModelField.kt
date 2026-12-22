package app.maya.ui.settings

import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * AG-1, phone test 20 (Settings, Quick helper: the Planner model box ignored Backspace and Delete, typing worked, and
 * the dialog didn't move it above the keyboard): the model boxes are plain text fields that behave as any other. No
 * suggestions or word composing (a model id isn't a word, and the keyboard's composing made Backspace act on nothing
 * that showed), Backspace and Delete keys handled by the field itself ([FieldEdit]), a small clear (x) button, and a
 * dialog that scrolls and resizes so the box in use sits above the keyboard.
 */
object ModelField {
    /** A model box with its clear button: the row to add, and the box to read. */
    class Field(val row: LinearLayout, val box: EditText)

    @JvmStatic
    fun make(c: Context, hint: String, value: String): Field {
        val box = EditText(c).apply {
            setSingleLine(true)
            // (one line, no suggestions, no autocorrect: the keyboard sends plain keys and edits)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            this.hint = hint
            setText(value)
            setSelection(text.length)
            isFocusable = true
            isFocusableInTouchMode = true
            setOnKeyListener { v, code, ev -> deleteKey(v as EditText, code, ev) }
        }
        val clear = ImageButton(c).apply {
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            background = null
            contentDescription = "Clear"
            setOnClickListener {
                box.setText("")
                box.requestFocus()
            }
        }
        val row = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(box, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val sz = (40 * c.resources.displayMetrics.density).toInt()
            addView(clear, LinearLayout.LayoutParams(sz, sz))
        }
        return Field(row, box)
    }

    /** Backspace or Delete as a key: the field edits itself ([FieldEdit]) and the key is used up. */
    private fun deleteKey(box: EditText, code: Int, ev: KeyEvent): Boolean {
        if (code != KeyEvent.KEYCODE_DEL && code != KeyEvent.KEYCODE_FORWARD_DEL) return false
        if (ev.action != KeyEvent.ACTION_DOWN) return true // (the up of a key handled on its down)
        val t = box.text?.toString().orEmpty()
        val r = if (code == KeyEvent.KEYCODE_DEL) FieldEdit.backspace(t, box.selectionStart, box.selectionEnd)
        else FieldEdit.forwardDelete(t, box.selectionStart, box.selectionEnd)
        if (r.text != t) {
            box.setText(r.text)
            box.setSelection(r.cursor.coerceIn(0, r.text.length))
        }
        return true
    }

    /** The dialog's content in a scroll view, so the box in use can scroll above the keyboard. */
    @JvmStatic
    fun scrolling(c: Context, content: View): ScrollView = ScrollView(c).apply {
        isFillViewport = true
        addView(content)
    }

    /**
     * The dialog resizes for the keyboard, and the box that gets the focus is scrolled into view (above the keyboard).
     */
    @JvmStatic
    fun keepAboveKeyboard(dialog: android.app.Dialog, scroll: ScrollView, boxes: List<EditText>) {
        @Suppress("DEPRECATION")
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
        for (b in boxes) {
            b.setOnFocusChangeListener { v, has ->
                if (has) v.postDelayed({
                    val r = android.graphics.Rect()
                    v.getDrawingRect(r)
                    scroll.offsetDescendantRectToMyCoords(v, r)
                    scroll.smoothScrollTo(0, (r.bottom - scroll.height + v.height).coerceAtLeast(0))
                    v.requestRectangleOnScreen(android.graphics.Rect(0, 0, v.width, v.height), false)
                }, 300)
            }
        }
    }
}

/** AG-1, phone test 20: what Backspace and Delete do to a one-line field's text (pure, for JVM tests). */
object FieldEdit {
    data class Result(val text: String, val cursor: Int)

    /** Backspace: the selection goes, else the character before the cursor (a surrogate pair as one). */
    @JvmStatic
    fun backspace(text: String, selStart: Int, selEnd: Int): Result {
        val a = minOf(selStart, selEnd).coerceIn(0, text.length)
        val b = maxOf(selStart, selEnd).coerceIn(0, text.length)
        if (a != b) return Result(text.removeRange(a, b), a)
        if (a == 0) return Result(text, 0)
        val from = if (a >= 2 && Character.isLowSurrogate(text[a - 1]) && Character.isHighSurrogate(text[a - 2])) a - 2 else a - 1
        return Result(text.removeRange(from, a), from)
    }

    /** Delete: the selection goes, else the character after the cursor. */
    @JvmStatic
    fun forwardDelete(text: String, selStart: Int, selEnd: Int): Result {
        val a = minOf(selStart, selEnd).coerceIn(0, text.length)
        val b = maxOf(selStart, selEnd).coerceIn(0, text.length)
        if (a != b) return Result(text.removeRange(a, b), a)
        if (a >= text.length) return Result(text, a)
        val to = if (a + 1 < text.length && Character.isHighSurrogate(text[a]) && Character.isLowSurrogate(text[a + 1])) a + 2 else a + 1
        return Result(text.removeRange(a, to), a)
    }
}
