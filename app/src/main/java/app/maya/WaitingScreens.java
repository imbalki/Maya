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

    /**
     * Whether an open card in the full chat hides the collapsed penguin: only when this chat itself shows the
     * waiting/pending card, never when another chat has a pending card.
     */
    static boolean fullChatCardHidesBubble(boolean fullChatHasOpenCard, boolean cardUp, boolean cardForThisChat) {
        return fullChatHasOpenCard && (!cardUp || cardForThisChat);
    }
}
