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
        boolean finger, worked;
        long at;
    }

    private final List<Tap> taps = new ArrayList<>();
    private Tap last, latest;
    private final long taken;

    /** taken: how often the person had taken control of the phone by now. */
    TapMemory(long taken) {
        this.taken = taken;
    }

    TapMemory() {
        this(0);
    }

    /** They haven't taken it since: what it knows still holds. */
    boolean since(long takenNow) {
        return taken == takenNow;
    }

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
        last = latest = null;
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
        last = latest = t;
    }

    /** No tap noted: there is nothing typing could make wanted. */
    synchronized boolean empty() {
        return taps.isEmpty();
    }

    /** What the last tap led to, once the screen came to rest. */
    synchronized void ledTo(String screen) {
        if (last != null && screen != null) last.to = screen;
        last = null;
    }

    /** The last tap set a clock or timer (see reacted), which the screens' lines leave out. */
    synchronized void worked() {
        if (latest != null) latest.worked = true;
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
        if (t.to == null || t.worked) return false;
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

    private static final java.util.regex.Pattern TIME = java.util.regex.Pattern.compile("\\d{1,2}:\\d{2}(?::\\d{2})?");
    private static final java.util.regex.Pattern COUNTS = java.util.regex.Pattern.compile(
            "(?i).*(?:\\b(?:increase|increment|decrease|decrement|plus|minus|add|next|previous|later|earlier|more|less|up|down)\\b|[+\u2212-]\\s*\\d).*");

    /** A button that is there to be pressed several times, by its label. */
    static boolean counts(String label) {
        return label != null && (label.trim().matches("[+\u2212-]") || COUNTS.matcher(label.replace('\n', ' ')).matches());
    }

    /**
     * Did the action change what the screen says? before, after: Tools' prints. A clock or countdown that only went on
     * by itself in those ms doesn't count, but one that was set does; after a button that counts (see counts), any.
     */
    static boolean reacted(String before, String after, boolean counts, long ms) {
        if (before == null || after == null) return false;
        String a = lines(before), b = lines(after);
        if (!a.equals(b)) return true;
        java.util.regex.Matcher x = TIME.matcher(before), y = TIME.matcher(after);
        while (x.find() && y.find()) {
            long by = Math.abs(units(x.group()) - units(y.group()));
            if (by != 0 && (counts || by > ms / 1000 + 2)) return true;
        }
        return false;
    }

    /** A time in its smallest part: "5:10" is 310. */
    private static long units(String time) {
        long n = 0;
        for (String p : time.split(":")) n = n * 60 + Long.parseLong(p);
        return n;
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
                    ;
            l = TIME.matcher(l).replaceAll("#");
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
