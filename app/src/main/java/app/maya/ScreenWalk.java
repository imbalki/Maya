package app.maya;

import java.util.ArrayList;
import java.util.List;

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
        Walk w = new Walk();
        w.deadlineNs = deadlineNs;
        int cx = 0, cy = 0;
        String controlPkg = "";
        if (around != null) {
            cx = (around.l() + around.r()) / 2;
            cy = (around.t() + around.b()) / 2;
            controlPkg = around.pkg() == null ? "" : around.pkg();
        }
        if (windows == null) {
            w.partMissing = true;
            return w;
        }
        int usableH = ScreenDecision.usableScreenH(screenH, imeTop(windows, screenH));
        for (int i = 0; i < windows.size(); i++) {
            if (overtime(w)) break;
            Win win = windows.get(i);
            if (win == null) continue;
            if (!ScreenDecision.countsAsDialog(win.type, win.pkg, win.l, win.t, win.r, win.b,
                    win.focused, win.active, controlPkg, cx, cy, screenW, screenH)) continue;
            if (win.root == null) {
                w.partMissing = true;
                continue;
            }
            if (isMaya(win.root)) continue;
            int before = w.snippets.size();
            collectSnippets(win.root, w, 0, ScreenDecision.BAND_DIALOG, around, usableH, false);
            if (w.snippets.size() == before) w.partMissing = true;
        }
        boolean sawApp = false;
        for (int i = 0; i < windows.size(); i++) {
            if (overtime(w)) break;
            Win win = windows.get(i);
            if (win == null || win.type != ScreenDecision.WIN_APPLICATION) continue;
            if (win.root == null) {
                w.partMissing = true;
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
                if (win.root == null || isMaya(win.root)) continue;
                collectSnippets(win.root, w, 0, -3, around, usableH, false);
            }
        }
        if (!sawApp && !w.partMissing) w.partMissing = true;
        return w;
    }

    private static boolean isMaya(N n) {
        if (n == null) return false;
        String p = n.pkg();
        return p != null && p.startsWith("app.maya");
    }

    static boolean overtime(Walk w) {
        if (w.deadlineNs > 0 && System.nanoTime() >= w.deadlineNs) {
            w.overtime = true;
            w.partMissing = true;
            return true;
        }
        return w.overtime;
    }

    static void collectSnippets(N node, Walk w, int depth, int forceBand, N around, int screenH,
                                boolean onSheet) {
        if (node == null) return;
        if (overtime(w)) return;
        if (w.visits >= ScreenDecision.MAX_VISIT) {
            w.partMissing = true;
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
                w.partMissing = true;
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
        ScreenDecision.Control ctl = ScreenDecision.control(labels, hit.viewId(), false, false, false);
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
        if (n == null) return false;
        String cls = n.className() == null ? "" : n.className();
        return cls.contains("WebView");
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
            return new Tree(words, viewId, hint, "", inputType, "", l, t, r, b, false, true, false, true, false);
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
     * Title nodes for {@link SendRules#titleFromBits}: view id, uncut text, content description, row.
     * Tests and Tools use the same walk.
     */
    static void collectTitleBits(N n, List<SendRules.TitleBit> out, int depth) {
        if (n == null || depth > 40 || out.size() > 800 || !n.visible()) return;
        String id = n.viewId();
        if (id != null && !id.isEmpty()) {
            out.add(new SendRules.TitleBit(id, n.words(), n.desc(), rowText(n)));
        }
        for (int i = 0; i < n.childCount(); i++) collectTitleBits(n.child(i), out, depth + 1);
    }

    private static String rowText(N n) {
        N p = n.parent();
        if (p == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < p.childCount() && b.length() < 80; i++) {
            N ch = p.child(i);
            if (ch == null) continue;
            String w = ch.words();
            if (w == null || w.trim().isEmpty()) w = ch.desc();
            if (w == null || w.trim().isEmpty()) continue;
            if (b.length() > 0) b.append(' ');
            b.append(w.trim());
        }
        return b.toString();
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
        if (cls == 3) return "phone";
        if (cls == 2) {
            if ((flags & 0x00002000) != 0) return "decimal";
            return "number";
        }
        if (cls == 1) {
            if (var == 0x80 || var == 0xe0 || var == 0x90) return "password";
            return "text";
        }
        return "";
    }
}
