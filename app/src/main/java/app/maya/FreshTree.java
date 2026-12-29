package app.maya;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.os.Build;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.List;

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
        again();
    }

    /** Another walk of what the last look read. */
    static void again() {
        LEFT.get()[0] = BOXES;
        SMALL.get()[0] = BOXES;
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

    /** How many parts of boxes out of view one look goes through at most (a long page has thousands). */
    static final int BOXES = 120;
    /** How many of them inside each other. Wikipedia's article is two deep. */
    static final int DEEP = 3;
    private static final ThreadLocal<int[]> LEFT = ThreadLocal.withInitial(() -> new int[]{BOXES}),
            SMALL = ThreadLocal.withInitial(() -> new int[]{BOXES});

    /**
     * n's parts, for a walk through what is on screen. A web page's box can be out of view while what is in it is not:
     * once Wikipedia is scrolled, the box around the whole article has no height left on the screen. So such a box
     * gives the parts of it that do show in its place, instead of hiding the page. Apps' own views don't do this.
     */
    static List<AccessibilityNodeInfo> parts(AccessibilityNodeInfo n) {
        return parts(n, false);
    }

    /** The same, to see what a finger would press: also through the small boxes out of view (counted on their own). */
    static List<AccessibilityNodeInfo> underFinger(AccessibilityNodeInfo n) {
        return parts(n, true);
    }

    private static List<AccessibilityNodeInfo> parts(AccessibilityNodeInfo n, boolean small) {
        List<AccessibilityNodeInfo> out = new ArrayList<>();
        Rect whole = null, r = new Rect();
        for (AccessibilityNodeInfo c : NODES.parts(n)) {
            if (c.isVisibleToUser() || !ofPage(c)) {
                out.add(c);
                continue;
            }
            if (whole == null) n.getBoundsInScreen(whole = new Rect());
            c.getBoundsInScreen(r);
            if (around(r.top, r.width(), whole.bottom, whole.width())) shown(c, NODES, DEEP, LEFT.get(), out);
            else if (small) shown(c, NODES, DEEP, SMALL.get(), out);
        }
        return out;
    }

    /**
     * Can this box out of view be around something in view? One as wide as what it is in, and not one that is still to
     * come below: most of a long page is neither, and going through all of it would slow every look down.
     */
    static boolean around(int top, int width, int bottom, int across) {
        return width >= across * 4 / 5 && (top < bottom || bottom <= 0);
    }

    /** A part of a web page: Chrome's engine says so on each one. */
    private static boolean ofPage(AccessibilityNodeInfo n) {
        return n.getExtras().containsKey("AccessibilityNodeInfo.chromeRole");
    }

    /** What parts goes through (the tests have their own). */
    interface Tree<T> {
        List<T> parts(T of);

        boolean visible(T t);
    }

    private static final Tree<AccessibilityNodeInfo> NODES = new Tree<AccessibilityNodeInfo>() {
        @Override
        public List<AccessibilityNodeInfo> parts(AccessibilityNodeInfo of) {
            List<AccessibilityNodeInfo> out = new ArrayList<>();
            for (int i = 0, count = of.getChildCount(); i < count; i++) {
                AccessibilityNodeInfo c = of.getChild(i);
                if (c != null) out.add(c);
            }
            return out;
        }

        @Override
        public boolean visible(AccessibilityNodeInfo t) {
            return t.isVisibleToUser();
        }
    };

    /** Adds the topmost visible parts of box, itself out of view, in their order. left: how many it may still go through. */
    static <T> void shown(T box, Tree<T> tree, int deep, int[] left, List<T> out) {
        if (deep <= 0 || left[0] <= 0) return;
        for (T c : tree.parts(box)) {
            if (left[0]-- <= 0) return;
            if (tree.visible(c)) out.add(c);
            else shown(c, tree, deep - 1, left, out);
        }
    }
}
