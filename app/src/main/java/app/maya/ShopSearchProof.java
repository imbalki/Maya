package app.maya;

import java.util.Locale;
import java.util.regex.Pattern;

/** Facts required before treating a rotating native-shop suggestion as search. */
final class ShopSearchProof {
    private static final Pattern UNSAFE = Pattern.compile("(?iu)(?:\\d|\\b(?:ask(?:ing)?|question|chat|messag\\w*|repl\\w*|review\\w*|comment\\w*|address\\w*|coupon\\w*|code\\w*|pay\\w*|help\\w*|support\\w*|send\\w*|post\\w*|submit\\w*|order\\w*|delet\\w*)\\b)");

    static boolean shop(String pkg) {
        return "com.flipkart.android".equals(pkg) || "in.amazon.mShop.android.shopping".equals(pkg)
                || "com.amazon.mShop.android.shopping".equals(pkg);
    }
    static final class Facts {
        String pkg, oldLabel, nodeLabel, tapLabel, hint, typed, actual;
        boolean sameRequest, timely, sameWindow, noOtherAction, noTakeover, nativeField, safeApp;
        boolean previousNoFields, controlValid, oneField, focused, singleLine, noPassword, emptyBefore, noButtonsBefore;
        boolean sameField, oneFieldAfter, focusedAfter, noButtonsAfter, readableAfter;
    }
    static boolean allows(Facts f) {
        if (f == null || !shop(f.pkg) || !f.sameRequest || !f.timely || !f.sameWindow || !f.noOtherAction
                || !f.noTakeover || !f.nativeField || !f.safeApp || !f.previousNoFields || !f.controlValid
                || !f.oneField || !f.focused || !f.singleLine || !f.noPassword || !f.emptyBefore || !f.noButtonsBefore
                || !f.sameField || !f.oneFieldAfter || !f.focusedAfter || !f.noButtonsAfter || !f.readableAfter) return false;
        String old = clean(f.oldLabel), node = clean(f.nodeLabel), tap = clean(f.tapLabel), hint = clean(f.hint);
        return cleanLabel(old) && cleanLabel(node) && cleanLabel(tap)
                && (!old.equals(node) || !node.equals(tap)) && tap.equals(hint)
                && f.typed != null && !f.typed.isEmpty() && f.typed.equals(f.actual);
    }
    static boolean searchEnter(boolean ordinarySearch, boolean proof, boolean guarded) {
        return ordinarySearch || proof && !guarded;
    }
    static boolean proofOnly(boolean search, boolean ordinarySearch, boolean proof, boolean signInHandled) {
        return !signInHandled && search && !ordinarySearch && proof;
    }
    private static boolean cleanLabel(String s) { return s.matches("[a-z ]+") && !UNSAFE.matcher(s).find(); }
    private static String clean(String s) { return s == null ? "" : s.trim().toLowerCase(Locale.ROOT); }
    private ShopSearchProof() {}
}
