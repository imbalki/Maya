package app.maya;

/**
 * When Maya may ask "Have you finished? Can I continue?" while the person has control: once per takeover, after a quiet
 * spell. It only ever asks; nothing here hands control back. Times are one clock's ms. Plain rules, no Android.
 */
final class HandBackQuiet {
    /** No touch anywhere (typing included) for this long. */
    static final long QUIET_MS = 8_000;
    /** The person left it like this for so long: the waiting task is stopped, never gone on with. */
    static final long GIVE_UP_MS = 30 * 60_000;

    private long quietFrom;
    private boolean asked;

    /** Control was just taken. */
    void taken(long now) {
        quietFrom = now;
        asked = false;
    }

    /** busy: a call, a locked phone or a card; the quiet spell starts after it. True until asked(): ask now. */
    boolean due(long now, long lastTouch, boolean busy) {
        if (busy) quietFrom = now;
        return !asked && !busy && now - Math.max(quietFrom, lastTouch) >= QUIET_MS;
    }

    /** The question was really shown: not again in this takeover. */
    void asked() {
        asked = true;
    }

    boolean giveUp(long now, long lastTouch) {
        return now - Math.max(quietFrom, lastTouch) >= GIVE_UP_MS;
    }
}
