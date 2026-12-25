package app.maya;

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
        int l();
        int t();
        int r();
        int b();
        int childCount();
        N child(int i);
        N parent();
        /** Phone: {@code AccessibilityNodeInfo.equals}. Tests: the same tree node across fresh wrappers. */
        boolean sameAs(N other);
    }

    /** A window. {@link #root} is null when the window has no accessibility root. */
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
        if (windows == null) return null;
        Win top = null;
        for (int i = 0; i < windows.size(); i++) {
            Win w = windows.get(i);
            if (w == null) continue;
            if (w.type == ScreenDecision.WIN_A11Y_OVERLAY) continue;
            if (x < w.l || x >= w.r || y < w.t || y >= w.b) continue;
            if (top == null || w.layer > top.layer) top = w;
        }
        if (top == null || top.root == null) return null;
        N n = top.root;
        for (int depth = 0; depth < 60; depth++) {
            N next = null;
            for (int i = n.childCount() - 1; i >= 0; i--) {
                N ch = n.child(i);
                if (ch == null || !ch.visible()) continue;
                if (x >= ch.l() && x < ch.r() && y >= ch.t() && y < ch.b()) {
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
                cut(w, "no_root", win.type);
                continue;
            }
            if (isMaya(win.root)) continue;
            int before = w.snippets.size();
            collectSnippets(win.root, w, 0, ScreenDecision.BAND_DIALOG, around, usableH, false);
            if (w.snippets.size() == before && !w.overtime) cut(w, "empty_dialog", win.type);
        }
        boolean sawApp = false;
        for (int i = 0; i < windows.size(); i++) {
            if (overtime(w)) break;
            Win win = windows.get(i);
            if (win == null || win.type != ScreenDecision.WIN_APPLICATION) continue;
            if (chromeWindow(win, screenW, screenH)) continue;
            if (win.root == null) {
                cut(w, "no_root", win.type);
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
     * One place taps, swipes, routines, gestures and Enter share. A timed-out (or cold-root)
     * first walk is read again with the remaining total budget before answering unread.
     * Longer read makes the answer better, never looser: only a still-incomplete read is unread.
     * Stop still works. Callers must not run this on the main thread.
     */
    static Walk collectRetrying(WindowSource src, N around, int screenW, int screenH,
                                long firstDeadlineNs, long totalDeadlineNs, StopCheck stop) {
        List<Win> first = src == null ? null : src.windows();
        Walk w = collect(first, around, screenW, screenH, firstDeadlineNs, stop);
        if (!shouldRetry(w)) return w;
        if (stopped(stop)) return w;
        List<Win> again = src == null ? first : src.windows();
        Walk w2 = collect(again, around, screenW, screenH, totalDeadlineNs, stop);
        w2.retried = true;
        return w2;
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
            String kind = ScreenDecision.editKind(node.words(), node.viewId(), node.hint(), node.inputType());
            w.edits.add(new ScreenDecision.EditBox(node.words() == null ? "" : node.words(), kind,
                    node.l(), node.t(), node.r(), node.b(), true, node.inputType()));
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

    /**
     * True when this stroke only moves a page or a list. Vertical strokes only: a sideways stroke
     * always takes the full swipe gate. Every sampled point must sit in the start's window with the
     * same vertical scroller as ancestor. Overlay, dialog, keyboard, another window, or a missing
     * node on the path is not only scrolling. Dialer, in-call, incoming-call, permission, installer,
     * settings-decision and system windows never use the shortcut.
     */
    static boolean onlyScrolling(Kind kind, List<Win> windows, int x1, int y1, int x2, int y2,
                                 int screenW, int screenH) {
        return proveScrolling(kind, windows, x1, y1, x2, y2, screenW, screenH).ok;
    }

    /**
     * Identity of a vertical only-scrolling proof, so the caller can read the windows again
     * immediately before the gesture. If the proof no longer holds, or the start window, package
     * or scroller changed, take the full gate as if the shortcut did not exist.
     */
    static final class ScrollLock {
        final boolean ok;
        final int winType, winLayer, winL, winT, winR, winB;
        final String pkg;
        final int scrollerL, scrollerT, scrollerR, scrollerB;

        ScrollLock(boolean ok, Win win, String pkg, N scroller) {
            this.ok = ok;
            this.winType = win == null ? 0 : win.type;
            this.winLayer = win == null ? 0 : win.layer;
            this.winL = win == null ? 0 : win.l;
            this.winT = win == null ? 0 : win.t;
            this.winR = win == null ? 0 : win.r;
            this.winB = win == null ? 0 : win.b;
            this.pkg = pkg == null ? "" : pkg;
            this.scrollerL = scroller == null ? 0 : scroller.l();
            this.scrollerT = scroller == null ? 0 : scroller.t();
            this.scrollerR = scroller == null ? 0 : scroller.r();
            this.scrollerB = scroller == null ? 0 : scroller.b();
        }

        static ScrollLock none() {
            return new ScrollLock(false, null, "", null);
        }

        boolean sameContext(ScrollLock o) {
            if (o == null || !ok || !o.ok) return false;
            if (winType != o.winType || winLayer != o.winLayer) return false;
            if (winL != o.winL || winT != o.winT || winR != o.winR || winB != o.winB) return false;
            if (!pkg.equals(o.pkg)) return false;
            return scrollerL == o.scrollerL && scrollerT == o.scrollerT
                    && scrollerR == o.scrollerR && scrollerB == o.scrollerB;
        }
    }

    static ScrollLock proveScrolling(Kind kind, List<Win> windows, int x1, int y1, int x2, int y2,
                                     int screenW, int screenH) {
        if (kind == null || kind == Kind.TAP || kind == Kind.LONG_PRESS) return ScrollLock.none();
        if (windows == null) return ScrollLock.none();
        if (screenW <= 0) screenW = 1080;
        if (screenH <= 0) screenH = 1920;
        int adx = Math.abs(x2 - x1), ady = Math.abs(y2 - y1);
        if (adx < 24 && ady < 24) return ScrollLock.none();
        boolean vertical = ady >= adx;
        if (!vertical) return ScrollLock.none();
        Win top = windowAt(windows, x1, y1);
        if (top == null || top.root == null) return ScrollLock.none();
        if (top.type != ScreenDecision.WIN_APPLICATION) return ScrollLock.none();
        if (isMaya(top.root) || gatedScrollPkg(top.pkg)) return ScrollLock.none();
        N start = nodeInWindow(top, x1, y1);
        if (start == null || isMaya(start) || gatedScrollPkg(start.pkg())) return ScrollLock.none();
        N scroller = scrollerInDirection(start, true, screenW, screenH);
        if (scroller == null) return ScrollLock.none();
        for (int[] pt : sampleStroke(x1, y1, x2, y2)) {
            Win w = windowAt(windows, pt[0], pt[1]);
            if (w == null || !sameWindow(top, w)) return ScrollLock.none();
            if (w.type == ScreenDecision.WIN_INPUT_METHOD || w.type == ScreenDecision.WIN_A11Y_OVERLAY
                    || w.type == ScreenDecision.WIN_SYSTEM) {
                return ScrollLock.none();
            }
            N n = nodeInWindow(w, pt[0], pt[1]);
            if (n == null) return ScrollLock.none();
            if (!hasAncestor(n, scroller)) return ScrollLock.none();
            if (strokeControl(n, true, scroller, screenW, screenH)) return ScrollLock.none();
        }
        String pkg = start.pkg() == null || start.pkg().isEmpty() ? top.pkg : start.pkg();
        return new ScrollLock(true, top, pkg, scroller);
    }

    /**
     * Read the windows again just before the gesture. False when it is no longer only scrolling,
     * or the start window, package or scroller changed.
     */
    static boolean stillScrolling(ScrollLock first, Kind kind, List<Win> now, int x1, int y1, int x2, int y2,
                                  int screenW, int screenH) {
        if (first == null || !first.ok) return false;
        ScrollLock again = proveScrolling(kind, now, x1, y1, x2, y2, screenW, screenH);
        return first.sameContext(again);
    }

    /**
     * Sample points along a stroke, always including both ends, spaced so a control of 24 dp
     * (tests use 1 px = 1 dp) cannot fall between two of them.
     */
    static int[][] sampleStroke(int x1, int y1, int x2, int y2) {
        double dist = Math.hypot(x2 - x1, y2 - y1);
        int segments = dist <= 1.0 ? 0 : Math.max(1, (int) Math.ceil(dist / 24.0));
        if (segments == 0) return new int[][]{{x1, y1}};
        int[][] out = new int[segments + 1][2];
        for (int i = 0; i <= segments; i++) {
            out[i][0] = Math.round(x1 + (x2 - x1) * (i / (float) segments));
            out[i][1] = Math.round(y1 + (y2 - y1) * (i / (float) segments));
        }
        return out;
    }

    private static boolean gatedScrollPkg(String pkg) {
        if (pkg == null || pkg.trim().isEmpty()) return false;
        if (SendRules.dialer(pkg)) return true;
        if (SafetyNet.decisionApp(pkg) || SafetyNet.settingsApp(pkg)) return true;
        return false;
    }

    static boolean sameWindow(Win a, Win b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        return a.type == b.type && a.layer == b.layer && a.l == b.l && a.t == b.t && a.r == b.r && a.b == b.b
                && (a.pkg == null ? "" : a.pkg).equals(b.pkg == null ? "" : b.pkg);
    }

    static boolean hasAncestor(N n, N ancestor) {
        if (n == null || ancestor == null) return false;
        for (N p = n; p != null; p = p.parent()) {
            if (p.sameAs(ancestor)) return true;
        }
        return false;
    }

    /**
     * Nearest ancestor (or the node itself) that scrolls in this stroke's direction and is large
     * enough to be a page or list, not a thin slider track.
     */
    static N scrollerInDirection(N start, boolean vertical, int screenW, int screenH) {
        int minLong = Math.max(96, (vertical ? screenH : screenW) / 6);
        int minCross = Math.max(48, (vertical ? screenW : screenH) / 10);
        for (N n = start; n != null; n = n.parent()) {
            if (isSliderLike(n) || isSwitchLike(n) || isDraggable(n)) continue;
            if (!n.scrollable()) continue;
            int w = Math.max(0, n.r() - n.l());
            int h = Math.max(0, n.b() - n.t());
            int along = vertical ? h : w;
            int cross = vertical ? w : h;
            if (along < minLong || cross < minCross) continue;
            return n;
        }
        return null;
    }

    /**
     * A control that means this stroke is not only scrolling: slider, switch, draggable, slide-to-*,
     * pay/delete/call/post words, a clickable list row on a horizontal stroke, or a small unlabeled
     * track, thumb or button.
     */
    static boolean strokeControl(N n, boolean vertical, N scroller, int screenW, int screenH) {
        if (n == null) return true;
        if (isSliderLike(n) || isSwitchLike(n) || isDraggable(n)) return true;
        List<String> labels = nodeLabels(n);
        if (SafetyMode.slideAction(labels)) return true;
        if (SafetyMode.keptTap(labels, n.pkg()) != null) return true;
        if (SendRules.callButton(n.pkg(), labels, n.viewId())) return true;
        if (!vertical && clickableRow(n, scroller, screenH)) return true;
        if (smallUnlabeled(n, screenW, screenH)) return true;
        N p = n.parent();
        for (int up = 0; p != null && up < 2; up++, p = p.parent()) {
            if (isSliderLike(p) || isSwitchLike(p) || isDraggable(p)) return true;
            if (SafetyMode.slideAction(nodeLabels(p))) return true;
        }
        return false;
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
     * A clickable row much shorter than the list: a horizontal stroke here can delete or call.
     * The large scroller itself is not a row.
     */
    static boolean clickableRow(N n, N scroller, int screenH) {
        if (n == null || !n.clickable()) return false;
        if (scroller != null && n.sameAs(scroller)) return false;
        int h = Math.max(0, n.b() - n.t());
        int scrollerH = scroller == null ? screenH : Math.max(0, scroller.b() - scroller.t());
        return h > 0 && h <= Math.max(96, scrollerH / 6) && h <= screenH / 5;
    }

    /**
     * A small unlabeled track, thumb or button. A page-sized unlabeled WebView is not small.
     * A web slider with no role and no words is small in at least one axis: both directions
     * stay with today's answer (not "only scrolling").
     */
    static boolean smallUnlabeled(N n, int screenW, int screenH) {
        if (n == null) return true;
        if (!nodeWords(n).isEmpty()) return false;
        int w = Math.max(0, n.r() - n.l());
        int h = Math.max(0, n.b() - n.t());
        int a = w * h;
        int sa = Math.max(1, screenW * screenH);
        if (a >= sa / 4) return false;
        boolean thinH = h < Math.max(64, screenH / 12);
        boolean thinW = w < Math.max(64, screenW / 12);
        boolean smallButton = w < screenW / 3 && h < screenH / 8;
        return thinH || thinW || smallButton;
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
        if (onlyScrolling(kind, windows, x, y, x2, y2, screenW, screenH)) {
            return new Touch(ScreenDecision.Outcome.SILENT, false, hit, unlabeled(hit), null, "");
        }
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
        return windowAt(windows, x, y, false);
    }

    /**
     * Topmost window at this point, including overlays, the keyboard and system windows.
     * A path check that skipped those would miss a dialog or IME sitting on the stroke.
     */
    static Win windowAt(List<Win> windows, int x, int y) {
        return windowAt(windows, x, y, true);
    }

    static Win windowAt(List<Win> windows, int x, int y, boolean includeOverlay) {
        if (windows == null) return null;
        Win top = null;
        for (int i = 0; i < windows.size(); i++) {
            Win w = windows.get(i);
            if (w == null) continue;
            if (!includeOverlay && w.type == ScreenDecision.WIN_A11Y_OVERLAY) continue;
            if (x < w.l || x >= w.r || y < w.t || y >= w.b) continue;
            if (top == null || w.layer > top.layer) top = w;
        }
        return top;
    }

    static N nodeInWindow(Win win, int x, int y) {
        if (win == null || win.root == null) return null;
        if (x < win.l || x >= win.r || y < win.t || y >= win.b) return null;
        N n = win.root;
        for (int depth = 0; depth < 60; depth++) {
            N next = null;
            for (int i = n.childCount() - 1; i >= 0; i--) {
                N ch = n.child(i);
                if (ch == null || !ch.visible()) continue;
                if (x >= ch.l() && x < ch.r() && y >= ch.t() && y < ch.b()) {
                    next = ch;
                    break;
                }
            }
            if (next == null) break;
            n = next;
        }
        return n;
    }

    /** Test tree. Parent links are set when children are attached. child/parent return a fresh wrapper. */
    static final class Tree implements N {
        final String words, desc, hint, viewId, inputType, className;
        String pkg;
        final boolean clickable, editable, scrollable, visible, dialog;
        boolean ranged;
        final int l, t, r, b;
        final List<Tree> kids;
        Tree parent;
        final Object id;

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
            this.kids = src.kids;
            this.parent = src.parent;
            this.id = src.id;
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
        return filledBeside(root, box, 0);
    }

    private static boolean filledBeside(N n, int[] tap, int depth) {
        if (n == null || depth > 40) return false;
        if (n.visible() && n.editable()) {
            String t = n.words();
            if (t != null && t.trim().length() > 0) {
                if (ApprovalRules.isBeside(n.l(), n.t(), n.r(), n.b(), tap[0], tap[1], tap[2], tap[3])) {
                    return true;
                }
            }
        }
        for (int i = 0; i < n.childCount(); i++) {
            if (filledBeside(n.child(i), tap, depth + 1)) return true;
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
