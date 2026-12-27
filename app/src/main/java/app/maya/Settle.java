package app.maya;

/**
 * When a screen has come to rest after an action: looked at again and again (never one fixed wait), it is ready once
 * it reads the same for a moment and nothing on it says it is still loading. Pure decisions; Tools does the looking.
 */
final class Settle {
    enum Verdict {WAIT, READY, GIVE_UP}

    /** How often Tools looks, and the longest it goes on: after an ordinary step, and while something loads. */
    static final long POLL_MS = 120, STEP_MS = 1500, BUSY_MS = 2500, OPEN_MS = 5000;
    /** How long the screen has to read the same: an app's, a web page's (it stops between parts), one Maya can't read. */
    static final long QUIET_MS = 300, QUIET_WEB_MS = 500, QUIET_BLIND_MS = 900;
    /** An app or page that was asked for shows up within this, or was there already. */
    static final long APPEAR_MS = 1500;

    private final String before;
    private final boolean open;
    private String last;
    private long since;
    private boolean any, changed;

    /** before: how the screen read just before an app or a link was opened (open), else not looked at. */
    Settle(String before, boolean open) {
        this.before = before;
        this.open = open;
    }

    /**
     * One look, t ms after the start. print: how the screen reads (null: Maya can't tell); busy: something on it is
     * loading; web: a web page is on it.
     */
    Verdict look(long t, String print, boolean busy, boolean web) {
        if (!any || !java.util.Objects.equals(last, print)) since = t;
        any = true;
        last = print;
        changed |= !open || !java.util.Objects.equals(before, print);
        long quiet = print == null ? QUIET_BLIND_MS : web ? QUIET_WEB_MS : QUIET_MS;
        if (!busy && (changed || t >= APPEAR_MS) && t - since >= quiet) return Verdict.READY;
        return t >= (open ? OPEN_MS : busy ? BUSY_MS : STEP_MS) ? Verdict.GIVE_UP : Verdict.WAIT;
    }

    /** Does this element say that something is still loading? A spinner, a browser's loading bar, an empty web page. */
    static boolean busy(String cls, boolean measured, String viewId, int children) {
        String c = cls == null ? "" : cls;
        if (c.equals("android.webkit.WebView")) return children == 0;
        if (!c.endsWith("ProgressBar")) return false;
        String id = viewId == null ? "" : viewId.substring(viewId.lastIndexOf('/') + 1).toLowerCase(java.util.Locale.ROOT);
        return !measured || id.matches("(?:.*_)?(?:load|loading|page|toolbar|url|web)_?progress.*");
    }
}
