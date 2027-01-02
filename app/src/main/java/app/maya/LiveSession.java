package app.maya;

import java.util.List;

/**
 * Plain-Java rules for live voice's recogniser sessions (task 6): when a new opened session needs a fresh
 * recogniser after a short delay, when a segmented session has failed twice quickly, and how long busy errors are
 * tolerated after our own close. No Android so a scripted one-session recogniser can test it.
 */
final class LiveSession {
    /** Position in a recording shared by successive audio pipes. Only writes that succeed move it forward. */
    static final class FeedCursor {
        int chunk, offset;

        void written(List<byte[]> audio, int bytes) {
            offset += bytes;
            if (offset == audio.get(chunk).length) {
                chunk++;
                offset = 0;
            }
        }

        /** After closing a pipe's writer, put back exactly the bytes still unread in that pipe. */
        void unread(List<byte[]> audio, int bytes) {
            while (bytes > offset) {
                bytes -= offset;
                offset = audio.get(--chunk).length;
            }
            offset -= bytes;
        }
    }

    static final long REOPEN_MS = 300;
    static final long BUSY_LIMIT_MS = 15_000;
    static final long BUSY_RETRY_MS = 1_000;
    static final long QUICK_EMPTY_MS = 1_500;
    static final int QUICK_EMPTY_FAILS = 2;
    static final int ERR_BUSY = 8, ERR_SERVER = 4, ERR_SERVER_GONE = 11;

    private int segFails;
    private boolean ownClose;
    private long closedAt, busySince;

    void reset() {
        segFails = 0;
        ownClose = false;
        closedAt = 0;
        busySince = 0;
    }

    /** We cancelled/destroyed an open run ourselves; the service may still be letting it go. */
    void closedByUs(long now) {
        ownClose = true;
        closedAt = now;
    }

    /** A new run opened on the service (still not healthy until it is ready or hears words). */
    void opened() {
    }

    /** The session is really working (ready, or words/segment heard): the earlier close is over. */
    void healthy() {
        ownClose = false;
        busySince = 0;
    }

    boolean busyAfterOwnClose() {
        return ownClose;
    }

    /** Milliseconds still to wait before opening a fresh recogniser after our own close (0: now). */
    long reopenDelay(long now) {
        if (!ownClose) return 0;
        long left = REOPEN_MS - (now - closedAt);
        return Math.max(0, left);
    }

    /**
     * A segmented session ended (by itself, cancelled, or a quiet error). True when segmented mode should be
     * given up: it ended within about 1.5 s of starting without words or a segment, twice in a row.
     */
    boolean segmentedEnded(boolean asked, boolean hadInput, long ranMs) {
        boolean quickEmpty = !asked && !hadInput && ranMs < QUICK_EMPTY_MS;
        if (quickEmpty) {
            segFails++;
            return segFails >= QUICK_EMPTY_FAILS;
        }
        segFails = 0;
        return false;
    }

    static boolean isBusy(int error) {
        return error == ERR_BUSY;
    }

    /** Error 8 (busy), 11 (server disconnected) and 4 (server): destroy the recogniser and open a fresh one. */
    static boolean freshRecogniser(int error) {
        return error == ERR_BUSY || error == ERR_SERVER_GONE || error == ERR_SERVER;
    }

    /**
     * When a scheduled reopen's delay has ended: only open if the call is still here and quiet, Maya isn't speaking,
     * no card is waiting and no run is open. Otherwise the next tick decides.
     */
    static boolean mayOpenAfterDelay(boolean ended, boolean paused, boolean speaking, boolean cardUp, boolean runOpen) {
        return !ended && !paused && !speaking && !cardUp && !runOpen;
    }

    /**
     * A busy error after our own close does not count toward giving up; true only once it has lasted about 15 s
     * from the first such error, when the call should end with held words kept in the message box.
     */
    boolean busyTooLong(long now, boolean afterOwnClose) {
        if (!afterOwnClose) return false;
        if (busySince == 0) busySince = now;
        return now - busySince >= BUSY_LIMIT_MS;
    }

    void clearBusy() {
        busySince = 0;
    }
}
