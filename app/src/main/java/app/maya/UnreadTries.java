package app.maya;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A step in an ordinary place that Maya couldn't read goes back to the agent first: look again, scroll, or go another
 * way. Only when that failed too is the person asked to tap, and about one place only once in a run: after that the
 * agent goes another way, and soon stops. Nothing is pressed either way.
 */
final class UnreadTries {
    /** After this long it is a new try. */
    static final long FRESH_MS = 120_000;
    /** Different steps in one app that may fail before the person is asked. */
    static final int MAX = 3;

    /** Questions about ordinary places in one app, in one run. */
    static final int MAX_ASKED = 2;
    /** This often the agent is sent another way after a question; then it is told to stop. */
    static final int MAX_AFTER = 3;
    /** How near a spot counts as the same place, when nothing tells how large it is. */
    private static final int NEAR = 60;

    /** What the person was asked about in one app: areas on the screen, or steps by name where there is no place. */
    private static final class Asked {
        final List<int[]> areas = new ArrayList<>();
        final Set<String> steps = new HashSet<>();
        int ordinary, after;
    }

    private static final Map<String, Map<String, Asked>> ASKED = new HashMap<>();

    private static final class Tries {
        long at;
        final Set<String> steps = new HashSet<>();
    }

    /** By chat, then by app: work in one app doesn't forget what failed in the other. */
    private static final Map<String, Map<String, Tries>> TRIES = new HashMap<>();

    private UnreadTries() {
    }

    /** What failed: the kind of gesture, on what label (if any), and about where. */
    static String step(String kind, String label, int x, int y) {
        return kind + " " + (label == null ? "" : label.trim()) + " @" + spot(x, y);
    }

    /** The kind of a stroke: with about where it ends, so that one up and one down from the same spot are two. */
    static String stroke(String kind, int x2, int y2) {
        return kind + " to " + spot(x2, y2);
    }

    private static String spot(int x, int y) {
        return Math.round(x / 120f) + "," + Math.round(y / 120f);
    }

    /** True: ask the person now. False: the agent looks again first. */
    static synchronized boolean askPerson(String chat, String app, String step, long nowMs) {
        for (Map<String, Tries> m : TRIES.values()) m.values().removeIf(t -> nowMs - t.at > FRESH_MS);
        TRIES.values().removeIf(Map::isEmpty);
        Map<String, Tries> apps = TRIES.computeIfAbsent(chat == null ? "" : chat, k -> new HashMap<>());
        String in = app == null ? "" : app;
        Tries t = apps.computeIfAbsent(in, k -> new Tries());
        t.at = nowMs;
        if (t.steps.add(step == null ? "" : step) && t.steps.size() <= MAX) return false;
        apps.remove(in);
        return true;
    }

    static synchronized void forget(String chat) {
        TRIES.remove(chat == null ? "" : chat);
        ASKED.remove(chat == null ? "" : chat);
    }

    /** The place of a step at x, y: the whole surface that can't be read (l, t, r, b), or about that spot (null). */
    static int[] area(int x, int y, int[] surface) {
        return surface != null ? surface : new int[]{x - NEAR, y - NEAR, x + NEAR, y + NEAR};
    }

    /** The person is asked now. area: null where only the step's name tells the place (a page in the background). */
    static synchronized void asked(String chat, String app, String step, int[] area, boolean strict) {
        Asked a = ASKED.computeIfAbsent(chat == null ? "" : chat, k -> new HashMap<>())
                .computeIfAbsent(app == null ? "" : app, k -> new Asked());
        if (area != null) a.areas.add(area);
        else a.steps.add(step == null ? "" : step);
        if (!strict) a.ordinary++;
    }

    /**
     * What the agent is told instead of a second question about the same place, or null when the person may be asked.
     * strict: a shop, a paying app or a box for a code, where other places are always the person's to tap.
     */
    static synchronized String notAgain(String chat, String app, String step, int x, int y, int[] area, boolean strict, String did) {
        Map<String, Asked> apps = ASKED.get(chat == null ? "" : chat);
        Asked a = apps == null ? null : apps.get(app == null ? "" : app);
        if (a == null) return null;
        boolean same = area == null && a.steps.contains(step == null ? "" : step);
        if (area != null) for (int[] p : a.areas) same |= x >= p[0] && y >= p[1] && x <= p[2] && y <= p[3];
        if (!same && (strict || a.ordinary < MAX_ASKED)) return null;
        String why = did + ": Maya can't read this place, and the user was already asked about it. They aren't asked again. ";
        return why + (++a.after >= MAX_AFTER
                ? "Stop this task now: say in your reply what is done and what is left for the user to do."
                : "Don't try this place again. Go another way now: press back, another button, or a tool that does it without "
                + "this screen. If there is none, stop and say what is left for the user to do.");
    }

    /** What the agent is told; did: "Not tapped", "Not swiped" or "Not pressed". */
    static String lookAgain(String did) {
        return did + ": Maya couldn't read this part of the screen yet, so nothing was pressed. It may still be changing. "
                + "Call read_screen and do the step again on what it shows, scroll the item into the clear, or go another "
                + "way (press back closes a menu or pop-up). If that fails too, Maya asks the user to tap it.";
    }
}
