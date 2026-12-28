package app.maya;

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

    private Hush() {
    }

    /** The current stop count (any thread). */
    static int count() {
        return STOPS.get();
    }

    /** A stop now: everything asked for under an older count must not begin. */
    static int stop() {
        return STOPS.incrementAndGet();
    }

    /** True when a reading that took this count before a stop is now stale. */
    static boolean stale(int seen) {
        return seen != STOPS.get();
    }
}
