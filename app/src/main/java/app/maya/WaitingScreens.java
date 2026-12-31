package app.maya;

/** Pure-Java rule for where a waiting bubble card is already shown on one of Maya's own screens. */
final class WaitingScreens {
    private WaitingScreens() {
    }

    /**
     * True when the Maya screen in front itself lists or shows the waiting card, so the floating bubble stays out of
     * the way: the Chats list, the card's own chat screen, Settings (with its waiting bar), Activity's waiting rows,
     * or a task screen whose own waiting banner covers that card. Screens with no such way keep the bubble.
     */
    /**
     * Whether the bubble is wanted for being switched on or for a waiting card. The full chat in front hides the first:
     * it shows the same state, and the bubble sat on its Stop. A card it does not itself show still brings the bubble.
     */
    static boolean bubbleWanted(boolean onOrControlling, boolean hidingInMaya, boolean fullChatInFront,
                                boolean cardUp, boolean cardListed) {
        return onOrControlling && !hidingInMaya && !fullChatInFront || cardUp && !cardListed;
    }

    static boolean listedInFront(boolean mainShown, boolean chatOnScreen, boolean setupShown,
                                 boolean activityShowsWaiting, boolean taskShowsWaiting) {
        return mainShown || chatOnScreen || setupShown || activityShowsWaiting || taskShowsWaiting;
    }

    /** Widened check including Home (which shows its own "Waiting for you" entry and running task Stop). */
    static boolean listedInFront(boolean mainShown, boolean chatOnScreen, boolean setupShown,
                                 boolean activityShowsWaiting, boolean taskShowsWaiting, boolean homeShown) {
        return listedInFront(mainShown, chatOnScreen, setupShown, activityShowsWaiting, taskShowsWaiting) || homeShown;
    }

    /**
     * On Maya screens that have no waiting UI of their own (You, Saved, Settings sub-screens, Activity's Planned/Done
     * tabs, or another chat's Task/Chat screen), keep only the helper face reachable and hide the wide "Waiting for
     * your answer" pill so it never covers buttons or text.
     */
    static boolean hideCollapsedPillInMaya(boolean inMayaScreen, boolean expanded, boolean cardUp,
                                           boolean handsOn, boolean noteListening, boolean controlling) {
        return inMayaScreen && !expanded && cardUp && !handsOn && !noteListening && !controlling;
    }

    /** Drops a Maya screen count kept over screen-off if unlocking did not resume any Maya screen. */
    static boolean shouldClearStaleCountOnUnlock(boolean keptOverScreenOff, boolean anyMayaResumed) {
        return keptOverScreenOff && !anyMayaResumed;
    }

    /**
     * Whether an open card in the full chat hides the collapsed penguin: only when this chat itself shows the
     * waiting/pending card, never when another chat has a pending card.
     */
    static boolean fullChatCardHidesBubble(boolean fullChatHasOpenCard, boolean cardUp, boolean cardForThisChat) {
        return fullChatHasOpenCard && (!cardUp || cardForThisChat);
    }

    /**
     * Whether a newly shown (or next-queued) card should open the floating bubble panel by itself.
     * Never opens over Maya's own full chat while the bubble is closed (the other chat's question stays in the
     * Waiting count, on Home, and on the small helper sign), nor over a screen that already lists or shows the card.
     * From another app or when the user is already inside the open bubble, everything stays as it is.
     */
    static boolean autoExpandCard(boolean open, boolean cardChatOnScreen, boolean hidingInMaya,
                                  boolean waitingVisibleOnTop, boolean fullChatInFront, boolean alreadyExpanded) {
        if (!open) return false;
        if (cardChatOnScreen) return false;
        if (hidingInMaya && waitingVisibleOnTop) return false;
        if (fullChatInFront && !alreadyExpanded) return false;
        return true;
    }

    /**
     * True when a Task screen in front shows or leads to the shown waiting card itself: only when the Task screen
     * belongs to that card's own chat and that chat has a waiting card (never when another chat's card is shown,
     * even if this task also has a card queued behind it).
     */
    static boolean taskShowsWaiting(boolean taskMatchesShownCard, boolean taskHasWaitingCard) {
        return taskMatchesShownCard && taskHasWaitingCard;
    }
}
