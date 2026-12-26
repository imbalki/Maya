package app.maya;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/**
 * Which recording of a live voice call may read the microphone: plain rules, no Android. One at a time, and each asks
 * again before it opens, once it is open and before every read, so the order of start and stop doesn't matter.
 */
final class LiveMic {
    static final class Take {
        private final BooleanSupplier allowed;

        private Take(BooleanSupplier allowed) {
            this.allowed = allowed;
        }
    }

    private final AtomicReference<Take> current = new AtomicReference<>();

    /** A recording is about to open; null: not now (one is on already, or it isn't allowed). */
    Take begin(BooleanSupplier allowed) {
        Take t = new Take(allowed);
        if (!allowed.getAsBoolean() || !current.compareAndSet(null, t)) return null;
        if (goesOn(t)) return t;
        done(t);
        return null;
    }

    /** Whether this recording may still read. */
    boolean goesOn(Take t) {
        return current.get() == t && t.allowed.getAsBoolean();
    }

    /** This recording is over; a newer one isn't touched. */
    void done(Take t) {
        current.compareAndSet(t, null);
    }

    /** Whatever is recording, or still opening, ends. */
    void stop() {
        current.set(null);
    }
}
