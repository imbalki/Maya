package app.maya;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * A step in an ordinary place that Maya couldn't read goes back to the agent first: look again, scroll, or go another
 * way. Only when that failed too is the person asked to tap. Nothing is pressed either way.
 */
final class UnreadTries {
    /** After this long it is a new try. */
    static final long FRESH_MS = 120_000;
    /** Different steps in one app that may fail before the person is asked. */
    static final int MAX = 3;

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
    }

    /** What the agent is told; did: "Not tapped", "Not swiped" or "Not pressed". */
    static String lookAgain(String did) {
        return did + ": Maya couldn't read this part of the screen yet, so nothing was pressed. It may still be changing. "
                + "Call read_screen and do the step again on what it shows, scroll the item into the clear, or go another "
                + "way. If that fails too, Maya asks the user to tap it.";
    }
}
