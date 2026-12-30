package app.maya;

/**
 * When a screen has come to rest after an action: looked at again and again (never one fixed wait), it is ready once
 * nearly all of it reads the same for a moment and nothing on it says it is still loading. Pure decisions; Tools does
 * the looking.
 */
final class Settle {
    enum Verdict {WAIT, READY, GIVE_UP}

    /** How often Tools looks, and the longest it goes on: after an ordinary step, and while something loads. */
    static final long POLL_MS = 120, STEP_MS = 1500, BUSY_MS = 2500, OPEN_MS = 5000;
    /** How long the screen has to read the same: an app's, a web page's (it stops between parts), one Maya can't read. */
    static final long QUIET_MS = 300, QUIET_WEB_MS = 500, QUIET_BLIND_MS = 900;
    /** An app or page that was asked for shows up within this, or was there already. */
    static final long APPEAR_MS = 1500;
    /** A change in only a few lines counts as what the action did from here on: before, it may be a ticker's. */
    static final long SMALL_MS = 600;
    /** Faster settle for plain taps inside a multi-tap do_steps batch in the same steady non-browser app. */
    static final long FAST_POLL_MS = 60, FAST_APPEAR_MS = 300, FAST_QUIET_MS = 100, FAST_SMALL_MS = 100;

    private final String before;
    private final boolean open, fast;
    private final long appear;
    private String last;
    private long since, from;
    private boolean any, changed, moved;

    /**
     * before: how the screen read just before (null: not known); open: an app or a link was opened; appear: how long to
     * wait for any change at all, the time to come to rest only starts then (0: not waited for).
     */
    Settle(String before, boolean open, long appear) {
        this(before, open, appear, false);
    }

    Settle(String before, boolean open, long appear, boolean fast) {
        this.before = before;
        this.open = open;
        this.fast = fast && !open;
        this.appear = open || before != null ? (this.fast ? Math.min(appear, FAST_APPEAR_MS) : appear) : 0;
    }

    /** True for a plain tap inside a multi-tap do_steps batch in the same non-browser app. */
    static boolean fastTapStep(String action, String prevAction, String nextAction, boolean hasUntil, boolean browser) {
        if (hasUntil || browser || !"tap".equals(action)) return false;
        return "tap".equals(nextAction) || "tap".equals(prevAction);
    }

    long pollMs() {
        return fast ? FAST_POLL_MS : POLL_MS;
    }

    /** Something else shows that the action did something (a toast): no more waiting for a change. */
    void reacted() {
        changed = true;
    }

    /** The screen read differently from before at some look. */
    boolean moved() {
        return moved;
    }

    /**
     * One look, t ms after the start. print: how the screen reads (null: Maya can't tell); busy: something on it is
     * loading; web: a web page is on it.
     */
    Verdict look(long t, String print, boolean busy, boolean web) {
        // held against the look the quiet time began with, so what creeps in line by line still adds up to a change
        if (!any || !nearly(last, print)) {
            since = t;
            last = print;
        }
        any = true;
        moved |= !java.util.Objects.equals(before, print);
        long small = fast && !web ? FAST_SMALL_MS : SMALL_MS;
        if (!changed && (t >= appear || moved && (t >= small || !nearly(before, print)))) {
            changed = true;
            if (!open) from = t;
        }
        long quiet = print == null ? QUIET_BLIND_MS : web ? QUIET_WEB_MS : fast ? FAST_QUIET_MS : QUIET_MS;
        if (!busy && changed && t - since >= quiet) return Verdict.READY;
        return changed && t - from >= (open ? OPEN_MS : busy ? BUSY_MS : STEP_MS) ? Verdict.GIVE_UP : Verdict.WAIT;
    }

    /**
     * Nearly all the lines of two looks the same (nine in ten): a carousel, a ticker, a countdown or an advert that
     * keeps moving doesn't keep the screen from being steady.
     */
    static boolean nearly(String a, String b) {
        if (a == null || b == null) return a == b;
        if (a.equals(b)) return true;
        java.util.Map<String, Integer> had = new java.util.HashMap<>();
        String[] x = a.split("\n"), y = b.split("\n");
        for (String l : x) had.merge(l, 1, Integer::sum);
        int same = 0;
        for (String l : y) {
            Integer n = had.get(l);
            if (n == null || n == 0) continue;
            had.put(l, n - 1);
            same++;
        }
        return same * 10 >= Math.max(x.length, y.length) * 9;
    }

    /** Does a line of this look (see Tools.print) have exactly want as its text or description? */
    static boolean says(String print, String want) {
        if (print == null || want == null || want.trim().isEmpty()) return false;
        String w = want.trim();
        for (String l : print.split("\n")) {
            String[] part = l.split("\\|", -1);
            if (part.length < 3) continue;
            // (the first part begins with the place and the marks: "0,0,10,10 c s Text")
            String text = part[0].replaceFirst("^-?\\d+,-?\\d+,-?\\d+,-?\\d+(?: c)?(?: s)?(?: f)?(?: d)? ", "");
            if (text.trim().equalsIgnoreCase(w) || part[1].trim().equalsIgnoreCase(w)) return true;
        }
        return false;
    }

    /**
     * Has collect read enough? null: scroll on. added: the new lines this look brought, onPage: all it showed;
     * total: lines so far; enough: how many were asked for (0: not said).
     */
    static String collectStop(int scrolls, int max, int added, int onPage, int total, int enough) {
        if (enough > 0 && total >= enough) return "enough";
        if (total > 1500) return "full";
        if (scrolls > 0 && added * 10 <= onPage) return "little";
        return scrolls >= max ? "max" : null;
    }

    /** Gave up while something said it was loading: only then is the screen told as still loading. */
    static boolean stillLoading(Verdict v, boolean busy) {
        return v == Verdict.GIVE_UP && busy;
    }

    /** The system's status bar: a thin strip of System UI at the top. The shade and quick settings are far taller. */
    static boolean statusBar(String pkg, int top, int height, int screenHeight) {
        return "com.android.systemui".equals(pkg) && top <= 0 && height < screenHeight / 8;
    }

    /** The longest one wait_for goes on, whatever is asked (installs have wait_for_install). */
    static final long WAIT_MAX_MS = 10_000;

    static long waitTimeout(long asked) {
        return Math.max(500, Math.min(WAIT_MAX_MS, asked));
    }

    /** collect stops scrolling here and returns what it has. */
    static final long COLLECT_MS = 15_000;

    static boolean collectLate(long ms) {
        return ms >= COLLECT_MS;
    }

    /** How long the words on screen have to read nearly the same for wait_for's "settled". */
    static final long SETTLED_MS = 700;

    /** wait_for's "settled", by the same rule: nearly the same as the look the quiet time began with. */
    static final class Quiet {
        private String ref;
        private long since;

        /** One look at t ms; true once it has been steady long enough. */
        boolean steady(long t, String words) {
            if (ref == null || !nearly(ref, words)) {
                ref = words;
                since = t;
            }
            return t - since >= SETTLED_MS;
        }
    }

    /** The last action ended with the screen at rest (rested: how it read), and it still reads nearly so. */
    static boolean atRest(String rested, String now, boolean busy) {
        return rested != null && now != null && !busy && nearly(rested, now);
    }

    /** How long to sleep before wait_for's next look, t ms in: never past its timeout. */
    static long pause(long t, long timeout) {
        return Math.max(0, Math.min(250, timeout - t));
    }

    static final String WEB = "android.webkit.WebView";

    /**
     * A web page with nothing on it to read yet. share: how much of the screen it takes (a small one is an ad, whose
     * picture may well say nothing); readable: something in it has words or can be pressed.
     */
    static boolean emptyPage(String cls, double share, boolean readable) {
        return WEB.equals(cls) && !readable && share >= 0.3;
    }

    /** Does this element say that something is still loading? A spinner, a browser's loading bar. */
    static boolean busy(String cls, boolean measured, String viewId) {
        String c = cls == null ? "" : cls;
        if (!c.endsWith("ProgressBar")) return false;
        String id = viewId == null ? "" : viewId.substring(viewId.lastIndexOf('/') + 1).toLowerCase(java.util.Locale.ROOT);
        return !measured || id.matches("(?:.*_)?(?:load|loading|page|toolbar|url|web)_?progress.*");
    }
}
