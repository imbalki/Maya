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
}
