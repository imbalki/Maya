package app.maya;

/** Pure rule for Try again / Choose another model on a model-trouble card. */
final class TroubleRetry {
    private TroubleRetry() {
    }

    enum Attempt {
        SEND,
        MOVED_ON,
        BUSY
    }

    /**
     * What a tap on the card should do: send only while the chat still holds that failed task (the saved retry, a
     * real pending continuation or a failed free-AI check). Once a newer message moved the chat on, nothing is sent.
     */
    static Attempt attempt(Sessions.Session ses, boolean busy) {
        if (ses == null) return Attempt.MOVED_ON;
        if (busy) return Attempt.BUSY;
        if (!ses.hasRetryAfterModel() && !ses.hasPendingContinuation()
                && !(ses.pendingFreeCheckFailed && ses.hasPendingFreeCheck())) return Attempt.MOVED_ON;
        return Attempt.SEND;
    }

    /** A new message from the person in this chat makes any saved retry from an older card stale. */
    static boolean clearOnNewMessage(Sessions.Session ses) {
        if (ses == null || !ses.hasRetryAfterModel()) return false;
        ses.clearRetryAfterModel();
        return true;
    }

    /**
     * Which sender kinds are the person's own words moving the chat on: a message typed or spoken now, a words-added-
     * while-working note, a scheduled message and a team message. Continue is the old card retrying itself, so it must
     * keep the saved task if that send is refused; Maya's own carry-on, helpers, and rules/checks are not the person's
     * new message either.
     */
    static boolean clearsOnNewMessage(FreeModels.SendGate.SenderKind kind) {
        if (kind == null) return false;
        switch (kind) {
            case USER:
            case LATE_NOTE:
            case SCHEDULED:
            case MEMBER:
                return true;
            default:
                return false;
        }
    }
}
