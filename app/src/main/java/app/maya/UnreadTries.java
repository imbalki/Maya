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
    /** After this long, or in another app, it is a new try. */
    static final long FRESH_MS = 120_000;
    /** Different steps in one app that may fail before the person is asked. */
    static final int MAX = 3;

    private static final class Tries {
        String app;
        long at;
        final Set<String> steps = new HashSet<>();
    }

    private static final Map<String, Tries> TRIES = new HashMap<>();

    private UnreadTries() {
    }

    /** True: ask the person now. False: the agent looks again first. */
    static synchronized boolean askPerson(String chat, String app, String step, long nowMs) {
        String key = chat == null ? "" : chat;
        String in = app == null ? "" : app;
        Tries t = TRIES.get(key);
        if (t == null || !t.app.equals(in) || nowMs - t.at > FRESH_MS) {
            t = new Tries();
            t.app = in;
            TRIES.put(key, t);
        }
        t.at = nowMs;
        if (t.steps.add(step == null ? "" : step) && t.steps.size() <= MAX) return false;
        TRIES.remove(key);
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
