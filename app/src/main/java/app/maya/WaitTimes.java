package app.maya;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * When a card or question of a chat waited for the user, so that time is left out of the working time. Cards that
 * overlap are one wait (the caller opens it with the first and closes it with the last). Plain Java, tested on the JVM.
 */
final class WaitTimes {
    static final WaitTimes CARDS = new WaitTimes();
    private static final long KEEP_MS = 24 * 60 * 60_000L;

    /** Per chat: {from, to}, to 0 while it still waits. */
    private final Map<String, List<long[]>> spans = new HashMap<>();

    synchronized void began(String chat, long now) {
        List<long[]> of = spans.get(chat);
        if (of == null) spans.put(chat, of = new ArrayList<>());
        for (int i = of.size() - 1; i >= 0; i--)
            if (of.get(i)[1] != 0 && now - of.get(i)[1] > KEEP_MS) of.remove(i);
        of.add(new long[]{now, 0});
    }

    synchronized void ended(String chat, long now) {
        List<long[]> of = spans.get(chat);
        if (of == null) return;
        for (long[] s : of) if (s[1] == 0) s[1] = now;
    }

    /** How long the chat has worked since from: the time that passed, less what it waited for the user in it. */
    synchronized long working(String chat, long from, long now) {
        long worked = now - from;
        List<long[]> of = spans.get(chat);
        if (of != null) for (long[] s : of)
            worked -= Math.max(0, Math.min(now, s[1] == 0 ? now : s[1]) - Math.max(from, s[0]));
        return Math.max(0, worked);
    }
}
