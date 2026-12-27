package app.maya;

/**
 * What a card is for (S3). Each showing of a card records one of these so spoken answers and Always-saving can
 * tell a message from a payment. S5 draws the screens; the kind is already enforced here.
 */
final class MayaCards {
    private static final ThreadLocal<Action> NEXT = new ThreadLocal<>();

    private MayaCards() {
    }

    /**
     * message, mail, call, delete, public post, command, payment, unseen, unclear, ordinary question.
     * Null or an unrecognised value is treated as {@link Action#UNCLEAR} (ask). Paying and unseen never Approve.
     */
    enum Action { MESSAGE, MAIL, CALL, DELETE, PUBLIC_POST, COMMAND, PAYMENT, UNSEEN, UNCLEAR, QUESTION }

    /** There is deliberately no silent YES here: a card always asks unless ApprovalRules already let it through. */
    enum Decision { ASK, NO }

    /** Unknown and unimplemented actions ask. */
    static Decision approval(Action action) {
        return Decision.ASK;
    }

    /** The next card shown on this thread (Tools, BrowserTools, phone commands). */
    static void next(Action action) {
        NEXT.set(action == null ? Action.UNCLEAR : action);
        UNLESS.remove(); // (it is for one card)
    }

    private static final ThreadLocal<java.util.function.BooleanSupplier> UNLESS = new ThreadLocal<>();

    /** Said after {@link #next}: the card, if it has to wait behind another, isn't shown any more when this says so then (main thread): a no. */
    static void unless(java.util.function.BooleanSupplier refused) {
        UNLESS.set(refused);
    }

    /** Takes and clears what {@link #unless} set, or null. */
    static java.util.function.BooleanSupplier takeUnless() {
        java.util.function.BooleanSupplier u = UNLESS.get();
        UNLESS.remove();
        return u;
    }

    /** Takes and clears the kind queued by {@link #next}; UNCLEAR when none was set. */
    static Action takeNext() {
        Action a = NEXT.get();
        NEXT.remove();
        return a == null ? Action.UNCLEAR : a;
    }

    /** The kind {@link #next} queued, or null when none is waiting. Does not consume it. */
    static Action peek() {
        return NEXT.get();
    }

    /** True when {@link #next} has queued a kind that {@link #takeNext} has not consumed yet. */
    static boolean hasNext() {
        return NEXT.get() != null;
    }

    static Action orUnclear(Action action) {
        return action == null ? Action.UNCLEAR : action;
    }

    static Action ofKept(SafetyMode.Kept kept) {
        if (kept == SafetyMode.Kept.PAY) return Action.PAYMENT;
        if (kept == SafetyMode.Kept.DELETE) return Action.DELETE;
        if (kept == SafetyMode.Kept.PUBLIC_POST) return Action.PUBLIC_POST;
        if (kept == SafetyMode.Kept.UNSEEN) return Action.UNSEEN;
        return Action.UNCLEAR;
    }

    /** Always is only offered for a named contact's message, mail or call. */
    static boolean allowsAlways(Action action) {
        return action == Action.MESSAGE || action == Action.MAIL || action == Action.CALL;
    }

    static Action of(ApprovalRules.Kind kind, SendRules.Channel channel) {
        if (kind == null) return Action.UNCLEAR;
        switch (kind) {
            case CALL:
                return Action.CALL;
            case SEND:
                return channel == SendRules.Channel.MAIL ? Action.MAIL : Action.MESSAGE;
            case PAY:
                return Action.PAYMENT;
            case DELETE:
                return Action.DELETE;
            case PUBLIC_POST:
                return Action.PUBLIC_POST;
            case COMMAND:
                return Action.COMMAND;
            case UNKNOWN:
                return Action.UNCLEAR;
            case OTHER:
                return Action.QUESTION;
            default:
                return Action.UNCLEAR;
        }
    }
}
