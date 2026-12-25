package app.maya;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The old Buddy checks that still run after Maya's own rules call a step ordinary: the person's
 * always-ask list, Guard.floor (permission / installer / a Settings switch), and built-in risky
 * words. The Smart-mode reviewer and Buddy's longer Hard questions stay out. Tools calls this
 * from tap (element and coordinates), Enter, swipe/scroll (and so do_steps and saved routines).
 * Browser click already used the same ask-list and risky-word test; browser Enter does too.
 * phone_shell always has a command card. Tests run the same methods.
 */
final class SafetyNet {
    private SafetyNet() {
    }

    private static final Pattern DECISION_APP = Pattern.compile("(?i)(permission|installer)");
    private static final Pattern SETTINGS_APP = Pattern.compile("(?i)(settings|security)");

    /** Permission dialogs and installers: every tap is a decision (Allow, Install). */
    static boolean decisionApp(String pkg) {
        return pkg != null && DECISION_APP.matcher(pkg).find();
    }

    /** Settings and security apps: a switch or a row that holds one asks. */
    static boolean settingsApp(String pkg) {
        return pkg != null && SETTINGS_APP.matcher(pkg).find();
    }

    /**
     * Floor from facts the phone walk already has. A permission or installer package always asks.
     * In Settings, a switch or a clickable row that holds one asks; a heading or a plain list row
     * does not.
     */
    static boolean floor(String pkg, boolean checkable, boolean clickableRowHasSwitch, boolean reachedList) {
        if (pkg == null || pkg.trim().isEmpty()) return false;
        if (decisionApp(pkg)) return true;
        if (!settingsApp(pkg)) return false;
        if (reachedList) return false;
        return checkable || clickableRowHasSwitch;
    }

    /**
     * After Maya called the step ordinary (OTHER or NAV): still ask when the person listed the
     * button, the floor hits, or a built-in risky word hits. An already-approved card is not asked
     * twice.
     */
    static boolean stillAsk(boolean alreadyApproved, boolean userAsks, boolean floorTarget, boolean floorHit,
                            boolean builtin, boolean riskyTarget, boolean riskyHit) {
        if (alreadyApproved) return false;
        return userAsks || floorTarget || floorHit || (builtin && (riskyTarget || riskyHit));
    }

    /** Ordinary web click: ask list or built-in risky words, unless the person allow-listed it. */
    static boolean browserOrdinaryAsk(boolean allowListed, boolean askListed, boolean builtin, boolean risky) {
        if (allowListed) return false;
        return stillAsk(false, askListed, false, false, builtin, risky, false);
    }

    static boolean mayaApp(String pkg) {
        if (pkg == null) return false;
        String p = pkg.trim().toLowerCase(Locale.ROOT);
        return p.equals("app.maya") || p.startsWith("app.maya.");
    }
}
