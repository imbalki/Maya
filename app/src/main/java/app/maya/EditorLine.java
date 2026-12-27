package app.maya;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.InputMethod;
import android.annotation.TargetApi;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.SurroundingText;

/** The line to the field that has the cursor, which Android 13 and newer gives an accessibility service too ({@link LineTyping}). */
@TargetApi(33)
final class EditorLine implements LineTyping.Line {
    private static final int MAX = 50_000;

    private final AccessibilityService svc;
    private final AccessibilityNodeInfo field;
    /** One and the same line from the first look to the words, and the box it was opened for: Android tells of a new box
     * with each line it opens, and closes the old line then. */
    private InputMethod.AccessibilityInputConnection line;
    private EditorInfo opened;

    EditorLine(AccessibilityService svc, AccessibilityNodeInfo field) {
        this.svc = svc;
        this.field = field;
    }

    /** What the app told about the box that has the cursor, when that box is in the field's app; else null. */
    private EditorInfo about() {
        InputMethod im = svc.getInputMethod();
        EditorInfo e = im == null || !im.getCurrentInputStarted() ? null : im.getCurrentInputEditorInfo();
        return e == null || e.packageName == null || field.getPackageName() == null || !field.isFocused()
                || !e.packageName.contentEquals(field.getPackageName()) ? null : e;
    }

    /** {its hint, its input type} by the line; empty when there is none. */
    String[] tells() {
        EditorInfo e = about();
        return e == null ? new String[]{"", ""} : new String[]{e.hintText == null ? "" : e.hintText.toString(),
                ScreenWalk.inputTypeName(e.inputType)};
    }

    /** The line leads to this very field: same app, kind of input and, where Android tells them, the same id. */
    boolean same() {
        if (!field.refresh() || !field.isFocused() || !field.isVisibleToUser()) return false;
        EditorInfo e = about();
        if (e == null || e.inputType != field.getInputType()) return false;
        String name = field.getViewIdResourceName();
        if (name != null && name.contains(":id/")) {
            try {
                int id = svc.getPackageManager().getResourcesForApplication(e.packageName).getIdentifier(name, null, null);
                if (id != 0 && id != e.fieldId) return false;
            } catch (android.content.pm.PackageManager.NameNotFoundException x) {
                return false;
            }
        }
        if (line == null) {
            line = svc.getInputMethod().getCurrentInputConnection();
            opened = e;
        }
        return line != null && e == opened && svc.getInputMethod().getCurrentInputEditorInfo() == e;
    }

    @Override public LineTyping.Held read() {
        SurroundingText s = line == null ? null : line.getSurroundingText(MAX, MAX, 0);
        // (a cut-off text never equals what the screen shows, and a wrong place in it would)
        return s == null || s.getOffset() > 0 || s.getText().length() >= MAX || s.getSelectionStart() < 0 || s.getSelectionEnd() < 0 ? null
                : new LineTyping.Held(s.getText().toString(), s.getSelectionStart(), s.getSelectionEnd());
    }

    @Override public void select(int from, int to) {
        line.setSelection(from, to);
    }

    @Override public void put(String words) {
        line.commitText(words, 1, null);
    }
}
