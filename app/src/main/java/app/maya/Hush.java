package app.maya;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The stop counter for speech. Every time the person acts (touches or types in a message box, sends,
 * taps a card button, stops, ends, or starts a microphone) or anything else stops Maya's speech, the
 * counter goes up. A reading remembers the number from where it was first asked for, before any
 * thread hand-off or network fetch, and is dropped if the number has changed when the sound would
 * begin. A reading asked for after a stop gets the new number and plays as usual.
 */
final class Hush {
    private static final AtomicInteger STOPS = new AtomicInteger();

    /** A chat reply's own ticket (negative): also stale once a newer reply of that chat is asked for. */
    private static final ConcurrentHashMap<Integer, Integer> REPLIES = new ConcurrentHashMap<>(); // ticket to stops
    private static final ConcurrentHashMap<String, Integer> LATEST = new ConcurrentHashMap<>(); // chat to ticket
    private static final AtomicInteger TICKETS = new AtomicInteger();

    private Hush() {
    }

    /** The current stop count (any thread). */
    static int count() {
        return STOPS.get();
    }

    /** A stop now: everything asked for under an older count must not begin. */
    static int stop() {
        int n = STOPS.incrementAndGet();
        REPLIES.clear(); // (every ticket given out before this is stale)
        LATEST.clear();
        return n;
    }

    /**
     * The ticket of a new reply of this chat: it makes the older replies of the same chat stale, and nothing else
     * (not another chat's reading, a card question or the listening after it).
     */
    static int reply(String chat) {
        int ticket = -TICKETS.incrementAndGet();
        REPLIES.put(ticket, STOPS.get());
        Integer older = LATEST.put(chat, ticket);
        if (older != null) REPLIES.remove(older);
        return ticket;
    }

    /** Detaches any active reading of {@code chat} so the next job's reply follows instead of cutting it off. */
    static void keepReading(String chat) {
        if (chat != null) LATEST.remove(chat);
    }

    /** True when a reading that took this count before a stop is now stale. */
    static boolean stale(int seen) {
        if (seen >= 0) return seen != STOPS.get();
        Integer stops = REPLIES.get(seen);
        return stops == null || stops != STOPS.get();
    }
}
