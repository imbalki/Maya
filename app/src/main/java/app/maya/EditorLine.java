package app.maya;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.InputMethod;
import android.annotation.TargetApi;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.SurroundingText;

/**
 * The line a keyboard types through, which Android 13 and newer also give an accessibility service: an editor that
 * draws its pages itself takes words here though it refuses "set the text". Only for the field on the phone's own
 * screen that has the cursor, and never one for a password or a code.
 */
@TargetApi(33)
final class EditorLine {
    private static final int MAX = 50_000;
    private static final long WAIT_MS = 600;

    private final AccessibilityService svc;
    private final AccessibilityNodeInfo field;

    EditorLine(AccessibilityService svc, AccessibilityNodeInfo field) {
        this.svc = svc;
        this.field = field;
    }

    /** The line to this very field, or null: it isn't open, belongs to another app, or is for a password or a code. */
    private InputMethod.AccessibilityInputConnection line() {
        if (!field.refresh() || !field.isFocused() || field.isPassword()) return null;
        InputMethod im = svc.getInputMethod();
        EditorInfo about = im == null || !im.getCurrentInputStarted() ? null : im.getCurrentInputEditorInfo();
        if (about == null || about.packageName == null || !about.packageName.contentEquals(field.getPackageName() == null ? "" : field.getPackageName())) return null;
        CharSequence hint = about.hintText;
        return SafetyNet.secretBox("", "", hint == null ? "" : hint.toString(), ScreenWalk.inputTypeName(about.inputType)) ? null
                : im.getCurrentInputConnection();
    }

    /** The words of the whole field, or null. */
    String read() {
        InputMethod.AccessibilityInputConnection line = line();
        SurroundingText s = line == null ? null : whole(line);
        return s == null ? null : s.getText().toString();
    }

    private static SurroundingText whole(InputMethod.AccessibilityInputConnection line) {
        SurroundingText s = line.getSurroundingText(MAX, MAX, 0);
        return s == null || s.getOffset() > 0 || s.getText().length() >= MAX ? null : s;
    }

    /** As {@link TypeWays.Way#type}. */
    boolean type(String text, String held, boolean append) throws InterruptedException {
        long end = SystemClock.elapsedRealtime() + WAIT_MS;
        InputMethod.AccessibilityInputConnection line = line();
        while (line == null && SystemClock.elapsedRealtime() < end) { // (it opens a moment after the field got the cursor)
            Thread.sleep(100);
            line = line();
        }
        if (line == null) return false;
        SurroundingText s = whole(line);
        int len = s == null ? 0 : s.getText().length();
        if (append) {
            if (len > 0) line.setSelection(len, len);
        } else if (len > 0) {
            line.setSelection(0, len);
            if (!allSelected(line)) {
                line.performContextMenuAction(android.R.id.selectAll);
                if (!allSelected(line)) return false; // (the words would land amid the old ones)
            }
        } else if (held != null) {
            return false; // it holds words that can't be selected here
        } else {
            line.performContextMenuAction(android.R.id.selectAll); // (it may hold words it doesn't show)
            Thread.sleep(100);
        }
        InputMethod.AccessibilityInputConnection now = line();
        if (now == null) return false;
        now.commitText(text, 1, null);
        return true;
    }

    private static boolean allSelected(InputMethod.AccessibilityInputConnection line) throws InterruptedException {
        Thread.sleep(100);
        SurroundingText s = whole(line);
        return s != null && Math.min(s.getSelectionStart(), s.getSelectionEnd()) == 0
                && Math.max(s.getSelectionStart(), s.getSelectionEnd()) == s.getText().length();
    }
}
