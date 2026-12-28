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
     * Null or an unrecognised value is treated as {@link Action#UNCLEAR}. A payment is approved with a finger only.
     */
    enum Action { MESSAGE, CALL, DELETE, COMMAND, PAYMENT, UNCLEAR, QUESTION, LINUX_TOOLS }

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
}
