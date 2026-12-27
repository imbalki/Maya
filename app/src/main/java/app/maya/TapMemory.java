package app.maya;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Keeps a wrong tap from being done again. A tap was unwanted when nothing changed, or when it led somewhere else and
 * the agent came back to the screen it started from, now about to tap the same thing: then the other way of tapping is
 * used, and the third time it is refused. A button pressed again and again on purpose (plus, next, a key) isn't
 * caught: the screen moves on with each press. One per chat; pure, Tools gives it the screens.
 */
final class TapMemory {
    enum Verdict {GO, OTHER_WAY, REFUSE}

    private static final int KEEP = 12, NEAR_PX = 48;
    private static final long FORGET_MS = 10 * 60_000;
    /** This much of a screen's lines the same: the same screen, with a price or a banner changed. */
    private static final double SAME = 0.9;

    private static final class Tap {
        String key, from, to;
        int x, y, bad;
        boolean finger;
        long at;
    }

    private final List<Tap> taps = new ArrayList<>();
    private Tap last;

    /**
     * About to tap this. key: what it is, wherever it stands (null: nothing to go by, never held back); screen: how the
     * screen reads now (see lines).
     */
    synchronized Verdict before(String key, int x, int y, String screen, long now) {
        taps.removeIf(t -> now - t.at > FORGET_MS);
        Tap t = find(key, x, y, screen);
        if (t == null || !unwanted(t, x, y, screen)) return Verdict.GO;
        return t.bad == 0 ? Verdict.OTHER_WAY : Verdict.REFUSE;
    }

    /** The last tap of this was made with a finger (else by the element's own click). */
    synchronized boolean finger(String key, int x, int y, String screen) {
        Tap t = find(key, x, y, screen);
        return t == null || t.finger;
    }

    /** Tapped: from the screen it was made on, to what the screen read just after. */
    synchronized void tapped(String key, int x, int y, String from, String to, boolean finger, long now) {
        // a tap on something else, on the screen an earlier tap led to: the agent had a use for that screen
        // (closing or leaving it says the opposite)
        if (key != null && !LEAVES.matcher(key).find()) used(from, key);
        last = null;
        if (key == null || from == null) return;
        Tap was = find(key, x, y, from), t = new Tap();
        t.key = key;
        t.x = x;
        t.y = y;
        t.from = from;
        t.to = to;
        t.finger = finger;
        t.at = now;
        t.bad = was != null && unwanted(was, x, y, from) ? was.bad + 1 : 0;
        if (was != null) taps.remove(was);
        taps.add(t);
        if (taps.size() > KEEP) taps.remove(0);
        last = t;
    }

    /** What the last tap led to, once the screen came to rest. */
    synchronized void ledTo(String screen) {
        if (last != null && screen != null) last.to = screen;
        last = null;
    }

    /** The agent typed on this screen: the tap that led to it was wanted. */
    synchronized void used(String screen) {
        used(screen, null);
    }

    private static final java.util.regex.Pattern LEAVES = java.util.regex.Pattern.compile(
            "(?i)\\|(?:close|cancel|dismiss|back|go back|navigate up|menu|not now|no thanks)\\b[^|]*\\|");

    private void used(String screen, String key) {
        if (screen != null) taps.removeIf(t -> !t.key.equals(key) && t.to != null && !t.to.equals(t.from) && same(screen, t.to) && alike(screen, t.to) > alike(screen, t.from));
    }

    /** The same thing's tap from the same place on the screen if there is one, else its latest. */
    private Tap find(String key, int x, int y, String screen) {
        Tap best = null;
        if (key == null || screen == null) return null;
        for (Tap t : taps) if (t.key.equals(key) && (best == null || near(t, x, y) || !near(best, x, y))) best = t;
        return best;
    }

    private static boolean near(Tap t, int x, int y) {
        return Math.abs(t.x - x) <= NEAR_PX && Math.abs(t.y - y) <= NEAR_PX;
    }

    private static boolean unwanted(Tap t, int x, int y, String screen) {
        if (t.to == null) return false;
        if (t.from.equals(screen)) return near(t, x, y); // (the very same screen: another place is another "Add")
        if (t.to.equals(screen) || t.to.equals(t.from)) return false; // it moved on, or reacted late
        double back = alike(screen, t.from);
        return back >= SAME && back > alike(screen, t.to);
    }

    private static boolean same(String a, String b) {
        return a != null && b != null && (a.equals(b) || alike(a, b) >= SAME);
    }

    /** How much of two screens' lines are the same, 0 to 1. */
    static double alike(String a, String b) {
        Set<String> x = new HashSet<>(Arrays.asList(a.split("\n"))), y = new HashSet<>(Arrays.asList(b.split("\n")));
        Set<String> both = new HashSet<>(x);
        both.retainAll(y);
        return (double) both.size() / Math.max(1, x.size() + y.size() - both.size());
    }

    /**
     * Tools' print of a screen without what moves by itself: places, the focus, a clock or countdown. null stays null.
     */
    static String lines(String print) {
        if (print == null) return null;
        StringBuilder b = new StringBuilder();
        for (String l : print.split("\n")) {
            if (l.equals("keyboard")) continue;
            l = l.replaceFirst("^-?\\d+,-?\\d+,-?\\d+,-?\\d+(?=[ ])", "").replaceFirst("^( c)?( s)? f(?= )", "$1$2")
                    .replaceAll("\\d{1,2}:\\d{2}(?::\\d{2})?", "#");
            if (!l.trim().equals("null|null|null")) b.append(l).append('\n');
        }
        return b.toString();
    }

    /**
     * What a tapped thing is, wherever it stands: null for what isn't followed (a text field, a single key such as
     * "5" or "+", or something with neither a name nor an id, as a map or a game).
     */
    static String key(String pkg, String cls, String label, String viewId, boolean field) {
        String l = label == null ? "" : label.trim();
        if (field || l.isEmpty() && (viewId == null || viewId.isEmpty())) return null;
        if (!l.isEmpty() && l.codePointCount(0, l.length()) == 1) return null;
        return pkg + "|" + cls + "|" + l.replaceAll("\\d+", "#") + "|" + viewId;
    }
}
