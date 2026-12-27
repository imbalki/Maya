package app.maya;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Small per-task memories of the phone gate (pure Java):
 * - "That's not paying" on a payment card lets that same control on that same screen be judged once more,
 *   so the fitting mail or plain card can show; it is never itself an approval.
 * - A no on a mail card (Don't or skipped) refuses another Send of the same mail in the same run,
 *   unless the user writes something new.
 */
final class GateMemory {
    private static final int MAX = 64;

    private GateMemory() {
    }

    private static final class Refusal {
        final String mailKey, words;

        Refusal(String mailKey, String words) {
            this.mailKey = mailKey;
            this.words = words;
        }
    }

    private static final LinkedHashMap<String, Boolean> NOT_PAYING =
            new LinkedHashMap<String, Boolean>(8, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Boolean> e) {
                    return size() > MAX;
                }
            };
    private static final LinkedHashMap<String, Refusal> MAIL_REFUSALS =
            new LinkedHashMap<String, Refusal>(8, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Refusal> e) {
                    return size() > MAX;
                }
            };

    /**
     * "That's not paying" may bypass a payment stop once only when the control is a Send-like control on an
     * ordinary screen of an app that is not a pay or shop app. Real checkout and payment screens keep their stop.
     */
    static boolean canBypassPayment(ScreenDecision.Screen scr, ScreenDecision.Control ctl, String pkg,
                                    boolean sendLike) {
        if (scr == null || ctl == null || !sendLike || ctl.enter || ctl.slider) return false;
        if (scr.place != ScreenDecision.Place.ORDINARY || scr.browserPage || scr.shopOrPayApp) return false;
        if (pkg == null || pkg.trim().isEmpty()) return false;
        return !ScreenDecision.payPkg(pkg) && !ScreenDecision.shopPkg(pkg);
    }

    private static String notPayingKey(String task, String screen, String control) {
        return String.valueOf(task) + "\n" + String.valueOf(screen) + "\n" + String.valueOf(control);
    }

    static synchronized void rememberNotPaying(String task, String screen, String control) {
        if (blank(task) || blank(screen) || blank(control)) return;
        NOT_PAYING.put(notPayingKey(task, screen, control), Boolean.TRUE);
    }

    /** True once for that same task, screen and control; consumed either way. */
    static synchronized boolean takeNotPaying(String task, String screen, String control) {
        if (blank(task) || blank(screen) || blank(control)) return false;
        return NOT_PAYING.remove(notPayingKey(task, screen, control)) != null;
    }

    private static String refusalKey(String task, String mailKey) {
        String t = task == null ? "" : task;
        String m = mailKey == null ? "" : mailKey;
        return t + "\n" + m;
    }

    static synchronized void rememberMailRefusal(String task, String mailKey, String userWords) {
        if (blank(task) || blank(mailKey)) return;
        MAIL_REFUSALS.put(refusalKey(task, mailKey), new Refusal(mailKey, userWords == null ? "" : userWords));
    }

    /** True while the same mail in the same run was refused and the user has not written anything new. */
    static synchronized boolean mailRefused(String task, String mailKey, String userWords) {
        if (blank(task) || blank(mailKey)) return false;
        String key = refusalKey(task, mailKey);
        Refusal r = MAIL_REFUSALS.get(key);
        if (r == null) return false;
        String words = userWords == null ? "" : userWords;
        if (!Objects.equals(r.words, words)) {
            MAIL_REFUSALS.remove(key);
            return false;
        }
        return true;
    }

    static synchronized void clearForTests() {
        NOT_PAYING.clear();
        MAIL_REFUSALS.clear();
    }

    private static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
