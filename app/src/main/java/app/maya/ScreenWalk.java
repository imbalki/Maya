package app.maya;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One walk and one touch decision for every gesture. Tests and the phone share this: Tools wraps
 * accessibility nodes; tests use {@link Tree}.
 */
final class ScreenWalk {
    private ScreenWalk() {
    }

    enum Kind { TAP, LONG_PRESS, SWIPE, DRAG, SCROLL, ROUTINE, GESTURE }

    /**
     * A visible node. Phone Tools wraps {@code AccessibilityNodeInfo}; tests build {@link Tree}.
     */
    interface N {
        String words();
        String desc();
        String hint();
        /** The words are the box's own hint, not typed ones. */
        boolean showingHint();
        String viewId();
        String pkg();
        String inputType();
        String className();
        boolean clickable();
        boolean editable();
        boolean scrollable();
        boolean visible();
        boolean dialog();
        /** True when the node exposes a range (SeekBar / slider), even with no slider class name. */
        boolean ranged();
        /** The scroll commands this node offers now: {@link #DOWN}, {@link #UP}, {@link #LEFT}, ... */
        int scrolls();
        /** True when the node says it is a single row that runs sideways. */
        boolean sideways();
        int l();
        int t();
        int r();
        int b();
        int childCount();
        N child(int i);
        N parent();
        /** Reads the node afresh; false when it is gone. */
        boolean refresh();
        /** It offers the click command (hold: the long click). */
        boolean takes(boolean hold);
        /** Sends it; false when it wasn't done. */
        boolean act(boolean hold);
        /** Phone: {@code AccessibilityNodeInfo.equals}. Tests: the same tree node across fresh wrappers. */
        boolean sameAs(N other);
    }

    /** A window. {@link #root} is null when the window has no accessibility root. */
    /**
     * The windows of the app that has the button: another app's window, huge or unreadable, says nothing about what
     * the button sends. None left (its own can't be read) reads as unread.
     */
    static List<Win> sameApp(List<Win> windows, String pkg) {
        List<Win> out = new ArrayList<>();
        if (windows == null || pkg == null || pkg.isEmpty()) return out;
        for (Win w : windows) if (w != null && pkg.equals(w.pkg)) out.add(w);
        return out;
    }

    static final class Win {
        final int type, layer, l, t, r, b;
        final String pkg;
        final N root;
        final boolean focused, active;

        Win(int type, int layer, String pkg, N root, int l, int t, int r, int b, boolean focused, boolean active) {
            this.type = type;
            this.layer = layer;
            this.pkg = pkg == null ? "" : pkg;
            this.root = root;
            this.l = l;
            this.t = t;
            this.r = r;
            this.b = b;
            this.focused = focused;
            this.active = active;
        }
    }

    static final class Walk {
        final List<ScreenDecision.Snippet> snippets = new ArrayList<>();
        final List<ScreenDecision.EditBox> edits = new ArrayList<>();
        boolean partMissing;
        boolean overtime;
        int visits;
        long deadlineNs;
        /** overtime, no_root, empty_dialog, max_visit, no_app, no_windows, unnamed. First cause only. */
        String cutCause;
        /** Accessibility window type of the first cut, else 0. Never a package name. */
        int cutWinType;
        /** True when this walk is the second pass after overtime or a cold root. */
        boolean retried;
        /** A window that can't matter to the control gave nothing: worth one more look, but the page isn't unread for it. */
        boolean aside;
        /** Bar-shaped system windows with no package name; QA can see if a real phone hits this. */
        int unnamed;
        StopCheck stop;
    }

    /** Fresh windows on each call so a retry can pick up a root that was null. */
    interface WindowSource {
        List<Win> windows();
    }

    /** Stop during a long read: the Sessions tab or Thread interrupt. */
    interface StopCheck {
        boolean stopped();
    }

    /**
     * What one gesture should do. {@link #rereadThenUnseen} means there was no window root or no node:
     * do not touch, read the screen once, then UNSEEN if it is still missing.
     */
    static final class Touch {
        final ScreenDecision.Outcome outcome;
        final boolean rereadThenUnseen;
        final N node;
        final ScreenDecision.Control control;
        final ScreenDecision.Screen screen;
        final String containerText;

        Touch(ScreenDecision.Outcome outcome, boolean rereadThenUnseen, N node,
              ScreenDecision.Control control, ScreenDecision.Screen screen, String containerText) {
            this.outcome = outcome == null ? ScreenDecision.Outcome.UNSEEN : outcome;
            this.rereadThenUnseen = rereadThenUnseen;
            this.node = node;
            this.control = control;
            this.screen = screen;
            this.containerText = containerText == null ? "" : containerText;
        }

        static Touch unseenReread() {
            return new Touch(ScreenDecision.Outcome.UNSEEN, true, null, null, null, "");
        }
    }

    /** Deepest visible node at (x, y) in the top app window. Null when there is no window or no root. */
    static N nodeAt(List<Win> windows, int x, int y) {
        Win top = topWindow(windows, x, y);
        return top == null || top.root == null ? null : deepest(top.root, x, y);
    }

    /**
     * The row under a big empty layer at (x, y), or null when what lies on top there is anything else. Apps lay empty
     * containers over their lists (for a floating search bar, say). Only a button with words of its own counts, only in
     * an ordinary app, never through a drawn surface or in a web page. Nothing says who would get a finger there, so
     * this row is pressed by its own command ({@link NodePress}), never by a gesture.
     */
    static N rowUnder(List<Win> windows, int x, int y, int screenW, int screenH) {
        N hit = nodeAt(windows, x, y);
        if (hit == null || !seeThrough(hit, screenW, screenH) || webViewClass(hit)
                || ScreenDecision.shopOrPayPkg(hit.pkg())) return null;
        N under = beneath(topWindow(windows, x, y).root, x, y, screenW, screenH, 0);
        N row = under == null || webViewClass(under) ? null : press(under);
        return row != null && hasWords(row, 0) ? under : null;
    }

    /** Both are part of one button. */
    static boolean sameRow(N a, N b) {
        N p = press(a), q = press(b);
        return p != null && q != null && p.sameAs(q);
    }

    /** The button at hit lies over all of the row aimed at: nothing of it shows. */
    static boolean coversAll(N hit, N aimed) {
        N over = press(hit), row = press(aimed);
        return over != null && row != null && over.l() <= row.l() && over.t() <= row.t() && over.r() >= row.r() && over.b() >= row.b();
    }

    /**
     * A press of one node by its own accessibility command, with no finger: whatever lies over it, nothing else can get
     * it. Made before the node is judged; {@link #press} goes ahead only when it is still that node, with the same words.
     */
    static final class NodePress {
        private final N node;
        private final boolean hold;
        private final String words;

        private NodePress(N node, boolean hold) {
            this.node = node;
            this.hold = hold;
            this.words = allWords(node, false);
        }

        /** Null when the node can't be pressed this way. */
        static NodePress of(N node, boolean hold) {
            return node == null || !node.visible() || !node.takes(hold) ? null : new NodePress(node, hold);
        }

        /** False, and nothing pressed, when the node is gone, changed or no longer takes the command. */
        boolean press() {
            return node.refresh() && node.visible() && node.takes(hold) && words.equals(allWords(node, true)) && node.act(hold);
        }
    }

    /** A row about money: every digit in it counts. */
    private static final java.util.regex.Pattern MONEY = java.util.regex.Pattern.compile("(?ium)\\p{Sc}"
            + "|(?<![\\p{L}\\p{M}])(?:rs|inr|usd|eur|gbp|rupees?|dollars?|euros?|pounds?|price|total|amount|fare|cost|fees?|balance"
            + "|\u0930\u0941|\u0930\u0941\u092a\u092f\u0947|\u0930\u0941\u092a\u090f|\u0bb0\u0bc2|\u0bb0\u0bc2\u0baa\u0bbe\u0baf\u0bcd)(?![\\p{L}\\p{M}])");

    private static final String NOT_IN = "(?<![\\p{L}\\p{M}\\p{Nd}_.,:/])", ENDS = "(?![\\p{L}\\p{M}\\p{Nd}_]|[.:/]\\p{Alnum})",
            ONE_TIME = "\\p{Nd}+(?:[.,]\\p{Nd}+)?\\s*(?:s|secs?|seconds?|mins?|minutes?|h|hrs?|hours?)" + ENDS;
    /** What goes on changing in a row that stays the same: a percentage; a time such as 0:47, 1:02:33, 12 s or 1 h 5 min. */
    private static final java.util.regex.Pattern PERCENT = java.util.regex.Pattern.compile(
            NOT_IN + "\\p{Nd}+(?:[.,]\\p{Nd}+)?\\s*%" + ENDS),
            TIME = java.util.regex.Pattern.compile("(?iu)" + NOT_IN + "(?:\\p{Nd}{1,2}(?::\\p{Nd}{2}){1,2}" + ENDS
                    + "|" + ONE_TIME + "(?:\\s*" + ONE_TIME + ")*)");

    /**
     * Every word on a node and in it, for telling whether it is still the same. Every digit counts, but for a running
     * percentage or time in a row that isn't about money. afresh: as they are right now.
     */
    private static String allWords(N n, boolean afresh) {
        StringBuilder exact = new StringBuilder(), any = new StringBuilder();
        allWords(n, afresh, exact, any, new int[1], 0);
        return (MONEY.matcher(exact).find() ? exact : any).toString();
    }

    private static void allWords(N n, boolean afresh, StringBuilder exact, StringBuilder any, int[] seen, int depth) {
        if (n == null || depth > 12 || ++seen[0] > 80) return;
        if (afresh && depth > 0 && !n.refresh()) return; // (gone: its words are missed)
        String at = depth + "|" + n.viewId() + "|", says = n.words() + "|" + n.desc() + "\n";
        exact.append(at).append(says);
        any.append(at).append(TIME.matcher(PERCENT.matcher(says).replaceAll("#%")).replaceAll("#time"));
        for (int i = 0; i < n.childCount(); i++) allWords(n.child(i), afresh, exact, any, seen, depth + 1);
    }

    /** The first clickable thing from n outwards (as far as a press looks), or null. */
    static N press(N n) {
        for (int i = 0; i < 8 && n != null; i++, n = n.parent()) if (n.clickable()) return n;
        return null;
    }

    /** As {@link #deepest}, going past the see-through layers; null when there is nothing else here. */
    private static N beneath(N n, int x, int y, int screenW, int screenH, int depth) {
        if (depth > 60) return null;
        boolean child = false;
        for (int i = n.childCount() - 1; i >= 0; i--) {
            N ch = n.child(i);
            if (ch == null || !ch.visible() || !holds(ch, x, y)) continue;
            child = true;
            N found = beneath(ch, x, y, screenW, screenH, depth + 1);
            if (found != null) return found;
        }
        if (child) return n.clickable() ? n : null; // (its own empty layer lies on it: the finger is on it)
        return seeThrough(n, screenW, screenH) ? null : n;
    }

    /** A large layer with nothing in it that takes no touch: not clickable, scrollable or drawn by the app itself. */
    private static boolean seeThrough(N n, int screenW, int screenH) {
        if (n.clickable() || n.editable() || n.scrollable() || n.ranged() || n.scrolls() != 0) return false;
        String last = classLast(n.className());
        if (!(last.isEmpty() || last.equals("view") || last.equals("viewgroup") || last.endsWith("layout"))) return false;
        return largeBlank(n, screenW, screenH);
    }

    private static boolean holds(N n, int x, int y) {
        return x >= n.l() && x < n.r() && y >= n.t() && y < n.b();
    }

    /** Does the finger on hit press another button than the row aimed at, one lying over it in the same window? */
    static boolean otherButton(N aimed, N hit) {
        if (aimed == null || hit == null) return false;
        N there = press(hit), mine = press(aimed);
        return there != null && !there.sameAs(aimed) && (mine == null || !there.sameAs(mine))
                && !inside(there, aimed) && !inside(aimed, there);
    }

    private static boolean inside(N n, N outer) {
        for (int i = 0; n != null && i < 60; i++, n = n.parent()) if (n.sameAs(outer)) return true;
        return false;
    }

    private static N deepest(N n, int x, int y) {
        for (int depth = 0; depth < 60; depth++) {
            N next = null;
            for (int i = n.childCount() - 1; i >= 0; i--) {
                N ch = n.child(i);
                if (ch == null || !ch.visible()) continue;
                if (holds(ch, x, y)) {
                    next = ch;
                    break;
                }
            }
            if (next == null) break;
            n = next;
        }
        return n;
    }

    /**
     * Nearest ancestor that is not a list and not the whole window, with words beyond the tapped
     * control and its sibling buttons.
     */
    static String containerText(N target, int screenW, int screenH) {
        if (target == null) return "";
        int winA = Math.max(1, (screenW > 0 ? screenW : 1080) * (screenH > 0 ? screenH : 1920));
        List<N> skip = new ArrayList<>();
        skip.add(target);
        N row = target.parent();
        if (row != null) {
            for (int i = 0; i < row.childCount(); i++) {
                N sib = row.child(i);
                if (sib == null || sib.sameAs(target)) continue;
                if (sib.clickable()) skip.add(sib);
            }
        }
        N p = target.parent();
        while (p != null) {
            if (!pageLikeContainer(p, winA)) {
                String extra = wordsBeyond(p, skip);
                if (!extra.isEmpty()) return extra;
            }
            p = p.parent();
        }
        return "";
    }

    /**
     * Article, main, a scrolling list, or the whole window: not the control's local around-area.
     */
    static boolean pageLikeContainer(N n, int winA) {
        if (n == null) return true;
        if (n.scrollable()) return true;
        int a = Math.max(0, n.r() - n.l()) * Math.max(0, n.b() - n.t());
        if (a >= (winA * 9) / 10) return true;
        String cls = n.className() == null ? "" : n.className();
        int dot = cls.lastIndexOf('.');
        String last = dot >= 0 ? cls.substring(dot + 1) : cls;
        if ("Article".equalsIgnoreCase(last) || "Main".equalsIgnoreCase(last)
                || "article".equalsIgnoreCase(last) || "main".equalsIgnoreCase(last)) {
            return true;
        }
        String id = ScreenDecision.idLastSegment(n.viewId());
        return "article".equalsIgnoreCase(id) || "main".equalsIgnoreCase(id);
    }

    private static boolean skipped(List<N> skip, N n) {
        if (n == null || skip == null) return false;
        for (int i = 0; i < skip.size(); i++) {
            N s = skip.get(i);
            if (s != null && s.sameAs(n)) return true;
        }
        return false;
    }

    private static String wordsBeyond(N n, List<N> skip) {
        StringBuilder b = new StringBuilder();
        collectBeyond(n, skip, b, 0);
        return b.toString().trim();
    }

    private static void collectBeyond(N n, List<N> skip, StringBuilder b, int depth) {
        if (n == null || depth > 12) return;
        if (skipped(skip, n)) return;
        String w = nodeWords(n);
        if (!w.isEmpty()) {
            if (b.length() > 0) b.append('\n');
            b.append(w);
        }
        int cap = Math.min(n.childCount(), 16);
        for (int i = 0; i < cap; i++) collectBeyond(n.child(i), skip, b, depth + 1);
    }

    static String nodeWords(N n) {
        if (n == null) return "";
        return ScreenDecision.nodeText(n.editable() ? null : n.words(), n.desc(), n.hint(), n.viewId());
    }

    /**
     * A large surface with no words in or on it: canvas, game, map, video, a web view that gives no nodes.
     */
    static boolean largeBlank(N n, int screenW, int screenH) {
        if (n == null) return true;
        if (screenW <= 0) screenW = 1080;
        if (screenH <= 0) screenH = 1920;
        int w = Math.max(0, n.r() - n.l());
        int h = Math.max(0, n.b() - n.t());
        int a = w * h;
        int sa = Math.max(1, screenW * screenH);
        boolean large = a >= sa / 4 || (w >= (screenW * 5) / 10 && h >= (screenH * 5) / 10);
        if (!large) return false;
        return !hasWords(n, 0);
    }

    private static boolean hasWords(N n, int depth) {
        if (n == null || depth > 8) return false;
        if (!nodeWords(n).isEmpty()) return true;
        if (n.words() != null && !n.words().trim().isEmpty()) return true;
        int cap = Math.min(n.childCount(), 24);
        for (int i = 0; i < cap; i++) {
            if (hasWords(n.child(i), depth + 1)) return true;
        }
        return false;
    }

    /** Top of a bottom-sitting keyboard, else 0. */
    static int imeTop(List<Win> windows, int screenH) {
        if (windows == null) return 0;
        int top = 0;
        for (int i = 0; i < windows.size(); i++) {
            Win w = windows.get(i);
            if (w == null) continue;
            int t = ScreenDecision.keyboardTop(w.type, w.t, w.b, screenH);
            if (t > 0 && (top == 0 || t < top)) top = t;
        }
        return top;
    }

    static Walk collect(List<Win> windows, N around, int screenW, int screenH, long deadlineNs) {
        return collect(windows, around, screenW, screenH, deadlineNs, null);
    }

    static Walk collect(List<Win> windows, N around, int screenW, int screenH, long deadlineNs, StopCheck stop) {
        long started = System.nanoTime();
        Walk w = new Walk();
        w.deadlineNs = deadlineNs;
        w.stop = stop;
        int cx = 0, cy = 0;
        String controlPkg = "";
        if (around != null) {
            cx = (around.l() + around.r()) / 2;
            cy = (around.t() + around.b()) / 2;
            controlPkg = around.pkg() == null ? "" : around.pkg();
        }
        if (windows == null) {
            cut(w, "no_windows", 0);
            logCut(w, started);
            return w;
        }
        int usableH = ScreenDecision.usableScreenH(screenH, imeTop(windows, screenH));
        for (int i = 0; i < windows.size(); i++) {
            if (overtime(w)) break;
            Win win = windows.get(i);
            if (win == null) continue;
            if (ScreenDecision.unnamedBarWindow(win.type, win.pkg, win.l, win.t, win.r, win.b,
                    screenW, screenH)) {
                w.unnamed++;
                cut(w, "unnamed", win.type);
                continue;
            }
            if (chromeWindow(win, screenW, screenH)) continue;
            if (!ScreenDecision.countsAsDialog(win.type, win.pkg, win.l, win.t, win.r, win.b,
                    win.focused, win.active, controlPkg, cx, cy, screenW, screenH)) continue;
            if (win.root == null) {
                if (beside(win, windows, around, controlPkg, screenW, screenH)) w.aside = true;
                else cut(w, "no_root", win.type);
                continue;
            }
            if (isMaya(win.root)) continue;
            int before = w.snippets.size();
            collectSnippets(win.root, w, 0, ScreenDecision.BAND_DIALOG, around, usableH, false);
            if (w.snippets.size() == before && !w.overtime
                    && !beside(win, windows, around, controlPkg, screenW, screenH)) cut(w, "empty_dialog", win.type);
        }
        boolean sawApp = false;
        for (int i = 0; i < windows.size(); i++) {
            if (overtime(w)) break;
            Win win = windows.get(i);
            if (win == null || win.type != ScreenDecision.WIN_APPLICATION) continue;
            if (chromeWindow(win, screenW, screenH)) continue;
            if (win.root == null) {
                if (beside(win, windows, around, controlPkg, screenW, screenH)) w.aside = true;
                else cut(w, "no_root", win.type);
                continue;
            }
            if (isMaya(win.root)) continue;
            sawApp = true;
            collectSnippets(win.root, w, 0, -2, around, usableH, false);
        }
        if (!overtime(w)) {
            for (int i = 0; i < windows.size(); i++) {
                if (overtime(w)) break;
                Win win = windows.get(i);
                if (win == null || win.type != ScreenDecision.WIN_APPLICATION) continue;
                if (chromeWindow(win, screenW, screenH) || win.root == null || isMaya(win.root)) continue;
                collectSnippets(win.root, w, 0, -3, around, usableH, false);
            }
        }
        if (!sawApp && !w.partMissing) cut(w, "no_app", ScreenDecision.WIN_APPLICATION);
        logCut(w, started);
        return w;
    }

    /**
     * An app window that can neither hold the control nor be a dialog over it: it lies under the control's own window,
     * or it is a small one (picture-in-picture, a handle) that isn't in use and doesn't touch the control. A wide or
     * tall one may be a sheet with words about the control, so it counts.
     */
    private static boolean beside(Win win, List<Win> windows, N around, String controlPkg, int screenW, int screenH) {
        if (around == null || controlPkg.isEmpty() || win.type != ScreenDecision.WIN_APPLICATION
                || win.focused || win.active || ScreenDecision.shopOrPayPkg(controlPkg)) return false;
        int cx = (around.l() + around.r()) / 2, cy = (around.t() + around.b()) / 2;
        Win own = null; // (the lowest that could be it)
        for (Win w : windows) {
            if (w == null || w == win || w.root == null || w.type != ScreenDecision.WIN_APPLICATION
                    || !controlPkg.equals(w.pkg) || cx < w.l || cx >= w.r || cy < w.t || cy >= w.b) continue;
            if (own == null || w.layer < own.layer) own = w;
        }
        if (own == null) return false;
        if (win.layer < own.layer) return true;
        boolean apart = win.r <= around.l() || win.l >= around.r() || win.b <= around.t() || win.t >= around.b();
        long area = (long) Math.max(0, win.r - win.l) * Math.max(0, win.b - win.t);
        return apart && area <= (long) Math.max(1, screenW) * Math.max(1, screenH) / 8;
    }

    /**
     * One place taps, swipes, routines, gestures and Enter share. A timed-out (or cold-root)
     * first walk is read again with the remaining total budget before answering unread.
     * Longer read makes the answer better, never looser: only a still-incomplete read is unread.
     * Stop still works. Callers must not run this on the main thread.
     */
    static Walk collectRetrying(WindowSource src, N around, int screenW, int screenH,
                                long firstDeadlineNs, long totalDeadlineNs, StopCheck stop) {
        List<Win> first = src == null ? null : src.windows();
        Walk w = collect(first, around, screenW, screenH, firstDeadlineNs, stop);
        if (!shouldRetry(w) && !w.aside) return w;
        if (stopped(stop)) return w;
        List<Win> again = src == null ? first : src.windows();
        // On a busy phone asking for the windows alone can use up the time: the second read still gets its own share.
        // (equal limits: the main thread, which must not wait)
        boolean mayWait = totalDeadlineNs > firstDeadlineNs && firstDeadlineNs > 0;
        long now = System.nanoTime();
        long until = mayWait ? Math.max(totalDeadlineNs, now + SECOND_READ_NS) : totalDeadlineNs;
        while (true) {
            Walk w2 = collect(again, around, screenW, screenH, until, stop);
            w2.retried = true;
            // A window without a root is mostly one that is just opening or closing: look again until it has settled
            if (!mayWait || w2.overtime || !shouldRetry(w2) || System.nanoTime() - now > SETTLE_NS
                    || System.nanoTime() >= until || stopped(stop)) return w2;
            try {
                Thread.sleep(SETTLE_STEP_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return w2;
            }
            again = src == null ? first : src.windows();
        }
    }

    /** The least time the second read gets, however long it took to be handed the windows. */
    static final long SECOND_READ_NS = 700_000_000L;
    /** How long a changing screen is looked at again before it counts as unread, and the pause between looks. */
    static final long SETTLE_NS = 1_000_000_000L;
    static final long SETTLE_STEP_MS = 120;

    /**
     * One step of the agent: what kind of gesture it is, and the time all its longer reads together may still take.
     * They are only used after a first read that was cut short.
     */
    static final class Step {
        static final long LONGER_NS = 3_000_000_000L;
        /** Of that, kept for the last look before the press: as much as all reads before it get, so it sees as much. */
        static final long LAST_NS = LONGER_NS / 2;
        final String kind;
        private long left = LONGER_NS;
        private boolean last;

        Step(String kind) {
            this.kind = kind;
        }

        /** The last look before the press starts: it may use all that is left. */
        void lastLook() {
            last = true;
        }

        /** The most the next longer read may take. 0: no longer read. */
        long next() {
            long may = last ? left : left - LAST_NS;
            return may < SECOND_READ_NS ? 0 : may;
        }

        /** The most a wait for a screen that is just opening may take: a longer read must still fit after it. */
        long settle() {
            return Math.max(0, Math.min(SETTLE_NS, next() - SECOND_READ_NS));
        }

        void spent(long ns) {
            left -= Math.max(0, ns);
        }
    }

    /** Cut short, and only because the time was over: every window that was looked at gave something. */
    static boolean outOfTime(Walk w) {
        return w != null && w.overtime && "overtime".equals(w.cutCause) && !stopped(w.stop);
    }

    static boolean shouldRetry(Walk w) {
        if (w == null || !w.partMissing) return false;
        if (w.overtime) return true;
        // (a window whose root isn't ready yet has no package name either, so a real bar looks unnamed at first)
        return "no_root".equals(w.cutCause) || "no_windows".equals(w.cutCause) || "unnamed".equals(w.cutCause);
    }

    private static boolean chromeWindow(Win win, int screenW, int screenH) {
        if (win == null) return false;
        if (isMaya(win.root)) return true;
        return ScreenDecision.chromeWindow(win.type, win.pkg, win.l, win.t, win.r, win.b, screenW, screenH);
    }

    private static void cut(Walk w, String cause, int winType) {
        w.partMissing = true;
        if (w.cutCause == null) {
            w.cutCause = cause;
            w.cutWinType = winType;
        }
    }

    /**
     * QA log of a cut-short read. Cause, milliseconds, nodes visited, window type.
     * Never page text, labels, addresses, or package names.
     */
    static void logCut(Walk w, long startedNs) {
        if (w == null || !w.partMissing) return;
        long ms = Math.max(0L, (System.nanoTime() - startedNs) / 1_000_000L);
        String cause = w.cutCause == null ? (w.overtime ? "overtime" : "unread") : w.cutCause;
        android.util.Log.i("Maya", "walk cut cause=" + cause + " ms=" + ms + " visits=" + w.visits
                + " winType=" + w.cutWinType + (w.unnamed > 0 ? " unnamed=" + w.unnamed : ""));
    }

    private static boolean isMaya(N n) {
        if (n == null) return false;
        String p = n.pkg();
        return p != null && p.startsWith("app.maya");
    }

    static boolean overtime(Walk w) {
        if (w == null) return false;
        if (stopped(w.stop) || Thread.currentThread().isInterrupted()) {
            w.overtime = true;
            cut(w, "overtime", w.cutWinType);
            return true;
        }
        if (w.deadlineNs > 0 && System.nanoTime() >= w.deadlineNs) {
            w.overtime = true;
            cut(w, "overtime", w.cutWinType);
            return true;
        }
        return w.overtime;
    }

    private static boolean stopped(StopCheck stop) {
        if (stop == null) return false;
        try {
            return stop.stopped();
        } catch (Throwable ignored) {
            return false;
        }
    }

    static void collectSnippets(N node, Walk w, int depth, int forceBand, N around, int screenH,
                                boolean onSheet) {
        if (node == null) return;
        if (overtime(w)) return;
        if (w.visits >= ScreenDecision.MAX_VISIT) {
            cut(w, "max_visit", w.cutWinType);
            return;
        }
        w.visits++;
        if (!node.visible()) return;
        boolean sheetHere = onSheet || ScreenDecision.largeLowerSheet(node.l(), node.t(), node.r(), node.b(), screenH);
        String words = nodeWords(node);
        if (node.editable()) {
            String kind = ScreenDecision.editKind(node.words(), node.viewId(), node.hint(), node.inputType(), node.desc());
            w.edits.add(new ScreenDecision.EditBox(node.words() == null ? "" : node.words(), kind,
                    node.l(), node.t(), node.r(), node.b(), true, node.inputType(),
                    SafetyNet.secretBox(node.desc(), node.viewId(), node.hint(), node.inputType())));
        }
        if (!words.isEmpty()) {
            int ctlL = 0, ctlT = 0, ctlR = 0, ctlB = 0;
            if (around != null) {
                ctlL = around.l();
                ctlT = around.t();
                ctlR = around.r();
                ctlB = around.b();
            }
            ScreenDecision.Snippet snip = ScreenDecision.snippetFromBounds(words, node.viewId(),
                    node.clickable(), node.editable(), false, node.l(), node.t(), node.r(), node.b(), depth,
                    forceBand, ctlL, ctlT, ctlR, ctlB, screenH, sheetHere);
            if (snip != null) w.snippets.add(snip);
        }
        if (depth > ScreenDecision.MAX_DEPTH) return;
        for (int i = 0; i < node.childCount(); i++) {
            if (overtime(w) || w.visits >= ScreenDecision.MAX_VISIT) {
                if (w.visits >= ScreenDecision.MAX_VISIT && !w.overtime) cut(w, "max_visit", w.cutWinType);
                return;
            }
            collectSnippets(node.child(i), w, depth + 1, forceBand, around, screenH, sheetHere);
        }
    }

    /**
     * First gate every gesture uses: no window root, no node, or a large unlabeled surface.
     * Null means the control is ordinary and the caller still walks and decides.
     */
    static Touch missingOrBlank(Kind kind, List<Win> windows, int x, int y, int screenW, int screenH,
                                boolean shop, boolean moneyOrPayApp, String pkg) {
        if (kind == null) kind = Kind.TAP;
        boolean tapLike = kind == Kind.TAP || kind == Kind.LONG_PRESS;
        boolean swipeLike = kind == Kind.SWIPE || kind == Kind.DRAG || kind == Kind.SCROLL
                || kind == Kind.GESTURE || kind == Kind.ROUTINE;
        Win top = topWindow(windows, x, y);
        if (top == null || top.root == null) return Touch.unseenReread();
        N hit = nodeAt(windows, x, y);
        if (hit == null) return Touch.unseenReread();
        if (tapLike && largeBlank(hit, screenW, screenH)) {
            if (ordinaryMediaSurface(hit, pkg)) return null;
            return new Touch(ScreenDecision.Outcome.UNSEEN, false, hit, unlabeled(hit), null, "");
        }
        if (swipeLike && largeBlank(hit, screenW, screenH)) {
            boolean person = shop || moneyOrPayApp || ScreenDecision.shopOrPayPkg(pkg);
            ScreenDecision.Outcome o = person ? ScreenDecision.Outcome.PERSON : ScreenDecision.Outcome.SILENT;
            return new Touch(o, false, hit, unlabeled(hit), null, "");
        }
        return null;
    }

    /** Android's own scroll commands a node offers, see {@link N#scrolls()}. */
    static final int DOWN = 1, UP = 2, LEFT = 4, RIGHT = 8, FORWARD = 16, BACKWARD = 32;

    /** Which node to send which scroll command; {@code atEnd}: it scrolls that way but is already at its end. */
    static final class ScrollPlan {
        final N node;
        final int action;
        final boolean atEnd;

        ScrollPlan(N node, int action, boolean atEnd) {
            this.node = node;
            this.action = action;
            this.atEnd = atEnd;
        }
    }

    /**
     * The list or page that Android's own scroll command moves, from this node outwards, or null when there is
     * none and the caller must use a finger gesture with the full gate. A scroll command has no finger: it cannot
     * press, slide or drag what is on the page. It goes only to Android's own kinds of list and page
     * ({@link #passiveScroller}), never to a control that an app drew itself, one with paying, deleting, posting or
     * calling words, a page with "slide to pay" on it, a slider, switch, picker or draggable thing, to Maya's
     * screens, or to a dialer, call, permission, installer or security app ({@link #noScrollCommand}).
     */
    static ScrollPlan scrollPlan(N start, String dir, int screenW, int screenH) {
        boolean vertical = "down".equals(dir) || "up".equals(dir);
        boolean ahead = "down".equals(dir) || "right".equals(dir);
        if (!vertical && !"left".equals(dir) && !"right".equals(dir)) return null;
        int want = "down".equals(dir) ? DOWN : "up".equals(dir) ? UP : "left".equals(dir) ? LEFT : RIGHT;
        int back = "down".equals(dir) ? UP : "up".equals(dir) ? DOWN : "left".equals(dir) ? RIGHT : LEFT;
        N ended = null, fits = null;
        boolean other = false; // something here scrolls: the page fitting on the screen isn't the whole story
        int depth = 0;
        for (N n = start; n != null; n = n.parent()) {
            if (++depth > ScreenDecision.MAX_DEPTH + 20) return null;
            if (isMaya(n) || noScrollCommand(n.pkg(), vertical) || pickerLike(n)) return null;
            if (webPage(n) && !n.scrollable() && n.scrolls() == 0) fits = n;
            if (n.scrollable() || n.scrolls() != 0) other = true;
            if (!scrollsLikeAPage(n, vertical, screenW, screenH)) continue;
            if (!passiveScroller(n)) continue;
            List<String> own = nodeLabels(n);
            if (SafetyMode.slideAction(own)) return null;
            // (a web page's own words are its title, not a button's)
            if (!webPage(n) && (SafetyMode.keptTap(own, n.pkg()) != null
                    || SendRules.callButton(n.pkg(), own, n.viewId()))) return null;
            if (!vertical && slideInside(n)) return null;
            int can = n.scrolls();
            boolean named = (can & (DOWN | UP | LEFT | RIGHT)) != 0;
            if ((can & want) != 0) return new ScrollPlan(n, want, false);
            if ((can & back) != 0) {
                if (ended == null) ended = n;
                continue;
            }
            // Forward and backward do not say which way: only an up-and-down list, never a sideways one.
            if (!vertical || named || sidewaysList(n)) continue;
            int plain = ahead ? FORWARD : BACKWARD, opposite = ahead ? BACKWARD : FORWARD;
            if ((can & plain) != 0) return new ScrollPlan(n, plain, false);
            if ((can & opposite) != 0 && ended == null) ended = n;
        }
        // a web page that fits on the screen has nowhere to go: nothing is sent and no finger moves
        if (ended == null && vertical && !other) ended = fits;
        return ended == null ? null : new ScrollPlan(ended, 0, true);
    }

    /**
     * Dialer, call, permission, installer and security screens keep the finger gesture and its full gate. Android's
     * own Settings lists do go up and down with the command: it can't press a switch, and a finger there always asks.
     */
    private static boolean noScrollCommand(String pkg, boolean vertical) {
        if (pkg == null || pkg.trim().isEmpty()) return false;
        if (vertical && "com.android.settings".equals(pkg)) return false;
        return SendRules.dialer(pkg) || SafetyNet.decisionApp(pkg) || SafetyNet.settingsApp(pkg);
    }

    /** Scrolls, is visible, and is large enough to be a page or list, not a slider track. */
    private static boolean scrollsLikeAPage(N n, boolean vertical, int screenW, int screenH) {
        if (!n.scrollable() || !n.visible() || isSliderLike(n) || isSwitchLike(n) || isDraggable(n)) return false;
        int w = Math.max(0, n.r() - n.l());
        int h = Math.max(0, n.b() - n.t());
        int along = vertical ? h : w;
        int cross = vertical ? w : h;
        return along >= Math.max(96, (vertical ? screenH : screenW) / 6)
                && cross >= Math.max(48, (vertical ? screenW : screenH) / 10);
    }

    /** A wheel that picks a number, date or time: scrolling it changes the value. */
    private static boolean pickerLike(N n) {
        String last = classLast(n.className());
        String id = n.viewId() == null ? "" : n.viewId().toLowerCase(Locale.ROOT);
        return last.contains("picker") || last.contains("wheel") || last.equals("spinner")
                || id.contains("picker") || id.contains("wheel");
    }

    private static boolean sidewaysList(N n) {
        String last = classLast(n.className());
        return n.sideways() || last.contains("horizontal") || last.contains("viewpager") || last.contains("carousel");
    }

    private static boolean webPage(N n) {
        return "android.webkit.WebView".equals(n.className());
    }

    /**
     * Android's own lists and pages: all their scroll command does is move what they hold. By their full names: an
     * app's own class that only ends the same way (com.shop.WebView) keeps the finger and its gate.
     */
    private static boolean passiveScroller(N n) {
        switch (n.className() == null ? "" : n.className()) {
            case "android.webkit.WebView":
                return true;
            case "android.widget.ScrollView":
            case "android.widget.HorizontalScrollView":
            case "android.widget.ListView":
            case "android.widget.ExpandableListView":
            case "android.widget.GridView":
            case "android.widget.AbsListView":
            case "androidx.core.widget.NestedScrollView":
            case "androidx.recyclerview.widget.RecyclerView":
            case "androidx.viewpager.widget.ViewPager":
            case "androidx.viewpager2.widget.ViewPager2":
            case "android.support.v4.widget.NestedScrollView":
            case "android.support.v7.widget.RecyclerView":
            case "android.support.v4.view.ViewPager":
                return !n.clickable();
            default:
                return false;
        }
    }

    /**
     * "Slide to pay" and the like, or any slider, inside a sideways scroller, which could be the slide itself. Too
     * long or not ready to check counts as yes. (Up and down, the command only moves the page the slide sits on.)
     */
    private static boolean slideInside(N root) {
        List<N> todo = new ArrayList<>();
        todo.add(root);
        for (int seen = 0; !todo.isEmpty(); seen++) {
            N n = todo.remove(todo.size() - 1);
            if (SafetyMode.slideAction(nodeLabels(n)) || isSliderLike(n)) return true;
            if (seen + todo.size() + n.childCount() >= 200) return true;
            for (int i = 0; i < n.childCount(); i++) {
                N c = n.child(i);
                if (c == null) return true;
                todo.add(c);
            }
        }
        return false;
    }

    /**
     * True when the box at these bounds is the only box on screen that words could be written in, on windows that
     * could be read to the end. Search and address boxes don't count; a To or Subject box does.
     */
    static boolean onlyWritingBox(List<Win> windows, int l, int t, int r, int b) {
        if (windows == null) return false;
        int seen = 0, found = 0;
        boolean here = false;
        for (Win win : windows) {
            if (win == null || win.type != ScreenDecision.WIN_APPLICATION) continue;
            if (win.root == null) return false;
            if (isMaya(win.root)) continue;
            List<N> todo = new ArrayList<>();
            todo.add(win.root);
            while (!todo.isEmpty()) {
                if (++seen > ScreenDecision.MAX_VISIT) return false;
                N n = todo.remove(todo.size() - 1);
                if (!n.visible()) continue;
                if (n.editable()) {
                    String kind = SafetyNet.postFieldKind(n.desc(), n.viewId(), n.hint(), n.inputType());
                    if (!"search".equals(kind) && !"address".equals(kind)) {
                        if (++found > 1) return false;
                        here = n.l() == l && n.t() == t && n.r() == r && n.b() == b
                                && !SafetyNet.neverPostField(kind);
                    }
                }
                for (int i = 0; i < n.childCount(); i++) {
                    N c = n.child(i);
                    if (c == null) return false;
                    todo.add(c);
                }
            }
        }
        return found == 1 && here;
    }

    private static final java.util.regex.Pattern NO_NAME = java.util.regex.Pattern.compile(
            "(?iu)^(?:button|image|img|icon|graphic|picture|null|undefined|unlabell?ed.*)$");
    private static final String KNOWN_SIGNS = "\u00d7\u2715\u2716\u2717\u2a2f\u274c\u2190\u2039\u22ee";

    /** These words tell what a control is: a letter, in more than just "button", or a cross, back or dots sign. A number
     * alone (how many files are attached, say) doesn't. */
    static boolean tellsWhat(String words) {
        String t = words == null ? "" : words.trim();
        if (t.isEmpty() || NO_NAME.matcher(t).matches()) return false;
        if (t.codePointCount(0, t.length()) == 1 && KNOWN_SIGNS.contains(t)) return true;
        return t.codePoints().anyMatch(Character::isLetter);
    }

    /** Its own words, or those lying on a button. A web page's words are its title: they name no spot on it. */
    private static boolean named(N n) {
        if (webPage(n)) return false;
        if (tellsWhat(n.words()) || tellsWhat(n.desc())) return true;
        if (!n.clickable()) return false;
        for (int i = 0; i < Math.min(n.childCount(), 6); i++) {
            N c = n.child(i);
            if (c != null && (tellsWhat(c.words()) || tellsWhat(c.desc()))) return true;
        }
        for (String s : innerWords(n)) if (tellsWhat(s)) return true;
        return false;
    }

    /**
     * The words lying deeper in a button or row than its direct children (a title in a text column, say), at most 6.
     * Not those of another button in it, nor what is typed in a box.
     */
    static List<String> innerWords(N n) {
        List<String> out = new ArrayList<>();
        if (n != null && n.clickable() && !webPage(n)) innerWords(n, out, 0);
        return out;
    }

    private static void innerWords(N n, List<String> out, int depth) {
        for (int i = 0; i < Math.min(n.childCount(), 8) && out.size() < 6; i++) {
            N c = n.child(i);
            if (c == null || !c.visible() || c.clickable() || c.editable()) continue;
            addLabel(out, c.words());
            addLabel(out, c.desc());
            if (depth < 3) innerWords(c, out, depth + 1);
        }
    }

    /**
     * Nothing on the control, inside it, or on the button it is part of says what it does. A name further out
     * (a "Reply" panel around a picture button) is not the button's own and doesn't count.
     */
    static boolean nameless(N n) {
        if (n == null || n.editable()) return false;
        if (named(n)) return false;
        N p = n;
        for (int i = 0; i < 8 && p != null && !p.clickable(); i++) p = p.parent(); // (as far as the press looks)
        return p == null || !p.clickable() || !named(p);
    }

    /**
     * What the finger would press has no name: the thing aimed at, or a nameless button lying on it at that spot.
     */
    static boolean namelessPress(N target, N hit) {
        if (hit != null && hit.editable()) return false;
        if (nameless(target)) return hit == null || nameless(hit);
        // the finger may be on a button's drawing: what gets pressed is the clickable thing around it
        N press = hit;
        for (int i = 0; i < 8 && press != null && !press.clickable(); i++) press = press.parent();
        return press != null && press.clickable() && !press.sameAs(target) && nameless(press);
    }

    /** A long text that starts like this may be a button's, not a title. */
    private static final java.util.regex.Pattern ACTS = java.util.regex.Pattern.compile("(?iu)^[^\\p{L}]*(?:comment|post|reply|subscribe|join|"
            + "become|buy|purchase|order|pay|donate|send|share|publish|upload|delete|remove|call|repost|retweet|follow|invite|"
            + "forward|submit|confirm|accept)(?![\\p{L}\\p{M}]).*", java.util.regex.Pattern.DOTALL);

    /**
     * The long title of an item in a list (a video, a search result), on it or in it, which a press opens; else null. Only where the
     * finger is on that item. Not in a web page, a messaging or mail app, a dialer, a shop or a paying app, nor when it
     * tells of money or starts like a button.
     */
    static String itemTitle(N target, N hit) {
        N item = press(target);
        if (item == null || item.editable() || (hit != null && !sameRow(target, hit)) || webViewClass(item)
                || SendRules.messaging(item.pkg()) || SendRules.dialer(item.pkg()) || ScreenDecision.shopOrPayPkg(item.pkg())
                || Guard.moneyAppName(item.pkg(), null)) return null;
        N list = item.parent();
        for (int i = 0; i < 20 && list != null && !ComposerSend.isListClass(list.className()); i++) list = list.parent();
        if (list == null) return null;
        List<String> own = new ArrayList<>(), others = new ArrayList<>();
        for (String s : new String[]{item.words(), item.desc()}) if (s != null && !s.trim().isEmpty()) own.add(s.trim());
        if (own.isEmpty()) rowTexts(item, own, others, false, 0);
        String title = null;
        for (String t : own) {
            if (MONEY.matcher(t).find() || ACTS.matcher(t).matches()) return null;
            if (title == null && t.length() > 60 && tellsWhat(t) && !others.contains(t)) title = t;
        }
        return title;
    }

    /** The texts shown in a row: its own, and those of other buttons and boxes in it. */
    private static void rowTexts(N n, List<String> own, List<String> others, boolean other, int depth) {
        for (int i = 0; depth < 8 && i < n.childCount(); i++) {
            N c = n.child(i);
            if (c == null || !c.visible()) continue;
            boolean apart = other || c.clickable() || c.editable();
            for (String s : new String[]{c.words(), c.desc()}) if (s != null && !s.trim().isEmpty()) (apart ? others : own).add(s.trim());
            rowTexts(c, own, others, apart, depth + 1);
        }
    }

    private static final java.util.regex.Pattern DIGIT_KEY = java.util.regex.Pattern.compile("\\p{Nd}|00|000|[.,\u066b]"),
            SIGN_KEY = java.util.regex.Pattern.compile("[+\\-\u2212\u2013\u00d7*\u00f7/=%\u00b1\u221a^!]|\\+/[\\-\u2212]|\\(|\\)|\\( ?\\)");

    /**
     * A calculator's key: a button that shows a digit, a decimal point or a calculating sign, among buttons for all of
     * 1 to 9 and such a sign. That says what it does. A lone number (a count, a price), a PIN pad (no signs, or a box
     * for a code), a web page, a messaging app, a dialer, a shop or a paying app has none.
     */
    static boolean calculatorKey(N n) {
        if (key(n) == null || webViewClass(n) || SendRules.messaging(n.pkg()) || SendRules.dialer(n.pkg())
                || ScreenDecision.shopOrPayPkg(n.pkg()) || Guard.moneyAppName(n.pkg(), null)) return false;
        N root = n;
        for (int i = 0; i < 60 && root.parent() != null; i++) root = root.parent();
        java.util.Set<Integer> digits = new java.util.HashSet<>();
        boolean sign = false;
        List<N> todo = new ArrayList<>();
        todo.add(root);
        for (int seen = 0; !todo.isEmpty(); seen++) {
            N at = todo.remove(todo.size() - 1);
            if (seen > ScreenDecision.MAX_VISIT) return false;
            if (!at.visible()) continue;
            if (at.editable() && SafetyNet.secretBox(at.desc(), at.viewId(), at.hint(), at.inputType())) return false;
            String key = key(at);
            if (key != null && key.length() == 1 && Character.digit(key.charAt(0), 10) > 0) digits.add(Character.digit(key.charAt(0), 10));
            sign |= key != null && SIGN_KEY.matcher(key).matches();
            for (int i = 0; i < at.childCount(); i++) if (at.child(i) != null) todo.add(at.child(i));
        }
        return sign && digits.size() == 9;
    }

    /** What a button shows, when that can be a calculator's key; else null. */
    private static String key(N n) {
        if (n == null || !n.clickable() || n.editable()) return null;
        String cls = classLast(n.className()), t = n.words() == null ? "" : n.words().trim();
        return cls.endsWith("button") && !cls.contains("image") && (DIGIT_KEY.matcher(t).matches() || SIGN_KEY.matcher(t).matches()) ? t : null;
    }

    /**
     * Some box on the screen holds words that a button could send or post ({@link SafetyNet#pressMaySend}). Where
     * the box is doesn't matter: a Post button can be beside, below or far from it. A screen that can't be read to
     * the end may hold one too, so that is a yes.
     */
    static boolean unsentWords(List<Win> windows, long deadlineNs) {
        List<String> filled = filledBoxes(windows, deadlineNs, 1);
        return filled == null || !filled.isEmpty();
    }

    /** The words in those boxes ("" for one about a card or a code), up to max of them; null when the screen could not be read to the end before that. */
    static List<String> filledBoxes(List<Win> windows, long deadlineNs, int max) {
        return filledBoxes(windows, deadlineNs, max, true);
    }

    /**
     * A mark of every filled box, to notice that one changed while Maya was asking, also when the card could not
     * show its words: a digest, never the words. A screen that can't be read to the end never matches another one.
     */
    static String filledMark(List<Win> windows, long deadlineNs) {
        List<String> all = filledBoxes(windows, deadlineNs, Integer.MAX_VALUE, false);
        if (all == null) return "unread:" + System.nanoTime();
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            for (String s : all) {
                byte[] b = s.getBytes(StandardCharsets.UTF_8);
                d.update((b.length + ":").getBytes(StandardCharsets.UTF_8));
                d.update(b);
            }
            StringBuilder out = new StringBuilder().append(all.size()).append(':');
            for (byte b : d.digest()) out.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            return out.toString();
        } catch (NoSuchAlgorithmException e) {
            return "unread:" + System.nanoTime();
        }
    }

    /**
     * How far the look for filled boxes goes. Far beyond the other walks: a box can be anywhere, and a press whose
     * mark can't be taken is refused every time.
     */
    static final int FILLED_VISIT = 10 * ScreenDecision.MAX_VISIT;
    static final long MARK_BUDGET_NS = 4 * ScreenDecision.READ_BUDGET_NS;

    private static List<String> filledBoxes(List<Win> windows, long deadlineNs, int max, boolean forCard) {
        if (windows == null || windows.isEmpty()) return null;
        List<String> out = new ArrayList<>();
        int seen = 0;
        for (Win win : windows) {
            if (win == null || win.type != ScreenDecision.WIN_APPLICATION) continue;
            if (win.root == null) return null;
            if (isMaya(win.root)) continue;
            List<N> todo = new ArrayList<>();
            List<Boolean> web = new ArrayList<>();
            todo.add(win.root);
            web.add(false);
            while (!todo.isEmpty()) {
                if (++seen > FILLED_VISIT || System.nanoTime() - deadlineNs > 0) return null;
                N n = todo.remove(todo.size() - 1);
                boolean inPage = web.remove(web.size() - 1) || webPage(n);
                // (a box scrolled out of sight still goes with the button that stays: its words count, unquoted)
                if (n.editable()) {
                    String t = n.words() == null ? "" : n.words().trim();
                    String hint = n.hint() == null ? "" : n.hint().trim();
                    if (!(n.showingHint() && t.equals(hint)) && SafetyNet.pressMaySend(t, n.desc(), n.viewId(), hint, n.inputType(),
                            n.pkg(), inPage)) {
                        // (the mark takes the words as typed: a space counts)
                        out.add(!forCard ? n.words()
                                : !n.visible() || SafetyNet.secretBox(n.desc(), n.viewId(), hint, n.inputType()) ? "" : t);
                        if (out.size() >= max) return out;
                    }
                }
                for (int i = 0; i < n.childCount(); i++) {
                    N c = n.child(i);
                    if (c == null) return null;
                    todo.add(c);
                    web.add(inPage);
                }
            }
        }
        return out;
    }

    static boolean isSliderLike(N n) {
        return n != null && SafetyMode.sliderNode(n.ranged(), n.className(), n.viewId());
    }

    static boolean isSwitchLike(N n) {
        if (n == null) return false;
        String last = classLast(n.className());
        return last.equals("switch") || last.equals("switchcompat") || last.equals("switchmaterial")
                || last.contains("togglebutton");
    }

    static boolean isDraggable(N n) {
        if (n == null) return false;
        String last = classLast(n.className());
        if (last.contains("drag")) return true;
        String id = n.viewId() == null ? "" : n.viewId().toLowerCase(Locale.ROOT);
        return id.contains("drag_thumb") || id.contains("draggable");
    }

    private static String classLast(String className) {
        String cls = className == null ? "" : className;
        int dot = cls.lastIndexOf('.');
        return (dot >= 0 ? cls.substring(dot + 1) : cls).toLowerCase(Locale.ROOT);
    }

    private static List<String> nodeLabels(N n) {
        List<String> out = new ArrayList<>();
        if (n == null) return out;
        addLabel(out, n.words());
        addLabel(out, n.desc());
        addLabel(out, n.hint());
        return out;
    }

    private static void addLabel(List<String> out, String s) {
        if (s == null) return;
        String t = s.trim();
        if (!t.isEmpty() && t.length() <= 60 && !out.contains(t)) out.add(t);
    }

    /**
     * Every touch: tap, long press, swipe, drag, scroll, a saved routine, any other gesture.
     * No window root or no node: do not touch; the caller reads once, then UNSEEN.
     */
    static Touch touch(Kind kind, List<Win> windows, int x, int y, int x2, int y2,
                       int screenW, int screenH, String title, boolean shop, boolean browser,
                       boolean messaging, boolean moneyOrPayApp, String pkg) {
        Touch blank = missingOrBlank(kind, windows, x, y, screenW, screenH, shop, moneyOrPayApp, pkg);
        if (blank != null) return blank;
        N hit = nodeAt(windows, x, y);
        if (hit == null) return Touch.unseenReread();
        Walk w = collect(windows, hit, screenW, screenH, -1L);
        String container = containerText(hit, screenW, screenH);
        boolean containerOk = !container.isEmpty();
        List<String> labels = new ArrayList<>();
        String lw = nodeWords(hit);
        if (!lw.isEmpty()) labels.add(lw);
        boolean showingHint = hit.hint() != null && !hit.hint().isEmpty()
                && hit.hint().equals(hit.words() == null ? "" : hit.words());
        ScreenDecision.Control ctl = ScreenDecision.control(labels, hit.viewId(), false, false, false,
                hit.editable(), hit.inputType(), hit.className(), hit.hint(), hit.desc(), showingHint, container);
        boolean mail = ScreenDecision.hasMailFields(w.edits);
        int usableH = ScreenDecision.usableScreenH(screenH, imeTop(windows, screenH));
        ScreenDecision.Scene scene = ScreenDecision.sceneOf(ctl, hit.l(), hit.t(), hit.r(), hit.b(),
                w.edits, container, containerOk, mail, messaging, usableH);
        ScreenDecision.Screen scr = ScreenDecision.gather(title, w.snippets, null, null, shop, false, false, ctl,
                w.partMissing || w.overtime, -1L, browser, messaging, pkg, scene);
        ScreenDecision.Outcome out = ScreenDecision.decide(ctl, scr);
        return new Touch(out, false, hit, ctl, scr, container);
    }

    private static ScreenDecision.Control unlabeled(N hit) {
        return ScreenDecision.control("", hit == null ? "" : hit.viewId(), "button", false, false, false);
    }

    /**
     * Part of the app's own screen, outside any web page: found by going all the way up to the window's root. Too deep
     * to tell, or with nothing around it, counts as in a page.
     */
    static boolean appOwn(N n) {
        if (n == null || n.parent() == null) return false;
        int i = 0;
        for (; n != null && i < 60; i++, n = n.parent()) {
            if ((n.className() == null ? "" : n.className()).contains("WebView")) return false;
        }
        return n == null;
    }

    static boolean webViewClass(N n) {
        for (; n != null; n = n.parent()) {
            String cls = n.className() == null ? "" : n.className();
            if (cls.contains("WebView")) return true;
        }
        return false;
    }

    /**
     * A wordless tap in a known camera, gallery, video, music or maps app is ordinary unless the
     * surface is a WebView.
     */
    static boolean ordinaryMediaSurface(N hit, String pkg) {
        return ScreenDecision.ordinaryMediaApp(pkg) && !webViewClass(hit);
    }

    static Win topWindow(List<Win> windows, int x, int y) {
        if (windows == null) return null;
        Win top = null;
        for (int i = 0; i < windows.size(); i++) {
            Win w = windows.get(i);
            if (w == null) continue;
            if (w.type == ScreenDecision.WIN_A11Y_OVERLAY) continue;
            if (x < w.l || x >= w.r || y < w.t || y >= w.b) continue;
            if (top == null || w.layer > top.layer) top = w;
        }
        return top;
    }

    /** Test tree. Parent links are set when children are attached. child/parent return a fresh wrapper. */
    static final class Tree implements N {
        final String words, desc, hint, viewId, inputType, className;
        String pkg;
        final boolean clickable, editable, scrollable, visible, dialog;
        boolean ranged, sideways;
        int scrolls;
        final int l, t, r, b;
        final List<Tree> kids;
        Tree parent;
        final Object id;
        /** A test sets it: the words were typed, even where they read like the hint. */
        boolean typed;
        /** Shared by all wrappers of a node: gone from the screen, no longer takes a press, clicks and long clicks it got. */
        final int[] state;
        static final int GONE = 0, DEAF = 1, CLICKS = 2, HOLDS = 3;

        Tree(String words, String viewId, String hint, String pkg, String inputType, String className,
             int l, int t, int r, int b, boolean clickable, boolean editable, boolean scrollable,
             boolean visible, boolean dialog) {
            this(words, "", viewId, hint, pkg, inputType, className, l, t, r, b, clickable, editable,
                    scrollable, visible, dialog);
        }

        Tree(String words, String desc, String viewId, String hint, String pkg, String inputType, String className,
             int l, int t, int r, int b, boolean clickable, boolean editable, boolean scrollable,
             boolean visible, boolean dialog) {
            this.words = words == null ? "" : words;
            this.desc = desc == null ? "" : desc;
            this.hint = hint == null ? "" : hint;
            this.viewId = viewId == null ? "" : viewId;
            this.pkg = pkg == null ? "" : pkg;
            this.inputType = inputType == null ? "" : inputType;
            this.className = className == null ? "" : className;
            this.l = l;
            this.t = t;
            this.r = r;
            this.b = b;
            this.clickable = clickable;
            this.editable = editable;
            this.scrollable = scrollable;
            this.visible = visible;
            this.dialog = dialog;
            this.kids = new ArrayList<>();
            this.state = new int[4];
            this.id = this;
        }

        /** Fresh wrapper of the same node, as A11yN does on the phone. */
        Tree(Tree src) {
            this.words = src.words;
            this.desc = src.desc;
            this.hint = src.hint;
            this.viewId = src.viewId;
            this.pkg = src.pkg;
            this.inputType = src.inputType;
            this.className = src.className;
            this.l = src.l;
            this.t = src.t;
            this.r = src.r;
            this.b = src.b;
            this.clickable = src.clickable;
            this.editable = src.editable;
            this.scrollable = src.scrollable;
            this.visible = src.visible;
            this.dialog = src.dialog;
            this.ranged = src.ranged;
            this.scrolls = src.scrolls;
            this.sideways = src.sideways;
            this.kids = src.kids;
            this.parent = src.parent;
            this.id = src.id;
            this.typed = src.typed;
            this.state = src.state;
        }

        @Override public boolean refresh() { return state[GONE] == 0; }
        @Override public boolean takes(boolean hold) { return clickable && state[DEAF] == 0; }
        @Override public boolean act(boolean hold) {
            state[hold ? HOLDS : CLICKS]++;
            return true;
        }

        @Override public boolean showingHint() {
            return !typed && !hint.isEmpty() && hint.equals(words);
        }

        Tree add(Tree... children) {
            if (children != null) {
                for (Tree c : children) {
                    if (c == null) continue;
                    c.parent = this;
                    kids.add(c);
                }
            }
            return this;
        }

        static Tree win(int l, int t, int r, int b, Tree... kids) {
            return new Tree("", "", "", "", "", "", l, t, r, b, false, false, false, true, false).add(kids);
        }

        static Tree group(int l, int t, int r, int b, Tree... kids) {
            return win(l, t, r, b, kids);
        }

        static Tree text(String words, int l, int t, int r, int b) {
            return new Tree(words, "", "", "", "", "", l, t, r, b, false, false, false, true, false);
        }

        /** A conversation title node: visible text may be cut; desc or viewId can hold the whole name. */
        static Tree title(String words, String desc, String viewId, int l, int t, int r, int b) {
            return new Tree(words, desc, viewId, "", "", "", "", l, t, r, b, false, false, false, true, false);
        }

        static Tree button(String words, String desc, String viewId, int l, int t, int r, int b) {
            return new Tree(words, desc, viewId, "", "", "", "", l, t, r, b, true, false, false, true, false);
        }

        static Tree button(String words, int l, int t, int r, int b) {
            return new Tree(words, "", "", "", "", "", l, t, r, b, true, false, false, true, false);
        }

        static Tree edit(String words, String viewId, String hint, String inputType, int l, int t, int r, int b) {
            return edit(words, viewId, hint, inputType, "android.widget.EditText", l, t, r, b);
        }

        static Tree edit(String words, String viewId, String hint, String inputType, String className,
                         int l, int t, int r, int b) {
            return new Tree(words, viewId, hint, "", inputType, className, l, t, r, b, false, true, false, true, false);
        }

        static Tree canvas(int l, int t, int r, int b) {
            return new Tree("", "", "", "", "", "android.view.SurfaceView", l, t, r, b, true, false, false, true, false);
        }

        static Tree map(int l, int t, int r, int b) {
            return new Tree("", "", "", "", "", "MapView", l, t, r, b, true, false, false, true, false);
        }

        static Tree webView(int l, int t, int r, int b) {
            return new Tree("", "", "", "", "", "android.webkit.WebView", l, t, r, b, true, false, false, true, false);
        }

        static Tree scrollWeb(int l, int t, int r, int b, Tree... kids) {
            return new Tree("", "", "", "", "", "android.webkit.WebView", l, t, r, b, true, false, true, true, false)
                    .add(kids);
        }

        static Tree list(int l, int t, int r, int b, Tree... kids) {
            return new Tree("", "", "", "", "", "android.widget.ListView", l, t, r, b, false, false, true, true, false)
                    .add(kids);
        }

        static Tree seekBar(String words, int l, int t, int r, int b) {
            Tree n = new Tree(words, "", "", "", "", "android.widget.SeekBar", l, t, r, b, true, false, false, true, false);
            n.ranged = true;
            return n;
        }

        static Tree unlabeledTrack(int l, int t, int r, int b) {
            return new Tree("", "", "", "", "", "android.view.View", l, t, r, b, true, false, false, true, false);
        }

        static Tree toggle(String words, int l, int t, int r, int b) {
            return new Tree(words, "", "", "", "", "android.widget.Switch", l, t, r, b, true, false, false, true, false);
        }

        Tree offers(int commands) {
            scrolls = commands;
            return this;
        }

        Tree runsSideways() {
            sideways = true;
            return this;
        }

        Tree withRange() {
            ranged = true;
            return this;
        }

        @Override public String words() { return words; }
        @Override public String desc() { return desc; }
        @Override public String hint() { return hint; }
        @Override public String viewId() { return viewId; }
        @Override public String pkg() { return pkg; }
        @Override public String inputType() { return inputType; }
        @Override public String className() { return className; }
        @Override public boolean clickable() { return clickable; }
        @Override public boolean editable() { return editable; }
        @Override public boolean scrollable() { return scrollable; }
        @Override public boolean visible() { return visible; }
        @Override public boolean dialog() { return dialog; }
        @Override public boolean ranged() { return ranged; }
        @Override public int scrolls() { return scrolls; }
        @Override public boolean sideways() { return sideways; }
        @Override public int l() { return l; }
        @Override public int t() { return t; }
        @Override public int r() { return r; }
        @Override public int b() { return b; }
        @Override public int childCount() { return kids.size(); }
        @Override public N child(int i) { return new Tree(kids.get(i)); }
        @Override public N parent() { return parent == null ? null : new Tree(parent); }
        @Override public boolean sameAs(N other) {
            return other instanceof Tree && id == ((Tree) other).id;
        }
    }

    /**
     * Title nodes for {@link SendRules#titleFromBits}: view id, visible text, content description.
     * The parent row is not a source of names. Tests and Tools use the same walk.
     */
    static void collectTitleBits(N n, List<SendRules.TitleBit> out, int depth) {
        if (n == null || depth > 40 || out.size() > 800 || !n.visible()) return;
        String id = n.viewId();
        if (id != null && !id.isEmpty()) {
            out.add(new SendRules.TitleBit(id, n.words(), n.desc(), null));
        }
        for (int i = 0; i < n.childCount(); i++) collectTitleBits(n.child(i), out, depth + 1);
    }

    /**
     * The tap target sits beside a filled message box (hint gone, text present), same geometry Tools uses.
     */
    static boolean besideFilledMessage(N target, N root) {
        if (target == null || root == null) return false;
        int[] box = new int[]{target.l(), target.t(), target.r(), target.b()};
        return filledBeside(root, box, 0, false);
    }

    private static boolean filledBeside(N n, int[] tap, int depth, boolean inPage) {
        if (n == null || depth > 40) return false;
        inPage = inPage || webPage(n);
        // (a browser's own address bar holds an address, not a message)
        if (n.visible() && n.editable() && (inPage || !SafetyNet.addressBar(n.pkg(), n.viewId()))) {
            String t = n.words();
            if (t != null && t.trim().length() > 0) {
                if (ApprovalRules.isBeside(n.l(), n.t(), n.r(), n.b(), tap[0], tap[1], tap[2], tap[3])) {
                    return true;
                }
            }
        }
        for (int i = 0; i < n.childCount(); i++) {
            if (filledBeside(n.child(i), tap, depth + 1, inPage)) return true;
        }
        return false;
    }

    static String inputTypeName(int androidInputType) {
        int cls = androidInputType & 0x0000000f;
        int var = androidInputType & 0x00000ff0;
        int flags = androidInputType & 0x00fff000;
        if (cls == 0) return "";
        if (cls == 3) return "phone";
        if (cls == 4) return "datetime";
        if (cls == 2) {
            if (var == 0x10) return "pin";
            if ((flags & 0x00002000) != 0) return "decimal";
            return "number";
        }
        if (cls == 1) {
            if (var == 0x80 || var == 0xe0 || var == 0x90) return "password";
            if (var == 0x20 || var == 0xd0) return "email";
            if (var == 0xb0) return "search";
            if (var == 0x70) return "address";
            if (var == 0x10) return "uri";
            if ((flags & 0x00020000) != 0 || (flags & 0x00040000) != 0) return "textMultiLine";
            return "text";
        }
        return "";
    }
}
