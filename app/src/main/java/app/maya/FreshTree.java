package app.maya;

import android.accessibilityservice.AccessibilityService;
import android.os.Build;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

/**
 * Each look at the screen reads what is there now. Android keeps what a service read of an app until an event tells it
 * of a change, and Maya's service doesn't get the ones for changed content (they would wake it all the time): a web page
 * read while still empty stayed empty, and a moved button stayed in its old place.
 */
final class FreshTree {
    private static final boolean CLEARS = Build.VERSION.SDK_INT >= 33;

    private FreshTree() {
    }

    /** Once at the start of a look, before its windows are asked for. */
    static void look(AccessibilityService svc) {
        if (Build.VERSION.SDK_INT >= 33) svc.clearCache();
    }

    /** A window's top element. Before Android 13 nothing clears what is kept: at least this one is read again. */
    static AccessibilityNodeInfo root(AccessibilityWindowInfo w) {
        AccessibilityNodeInfo n = w.getRoot();
        if (!CLEARS && n != null) n.refresh();
        return n;
    }

    /** The same for a web page that had nothing on it yet, before its parts are asked for. */
    static void page(AccessibilityNodeInfo n) {
        if (!CLEARS && n.getChildCount() == 0 && Settle.WEB.contentEquals(String.valueOf(n.getClassName()))) n.refresh();
    }
}
