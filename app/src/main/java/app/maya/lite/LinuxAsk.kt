package app.maya.lite

/**
 * AG-1, phone test 12 (OpenCode answered "Linux tools are turned off" for a coding task): a coding task that goes to
 * the chat's agent while the chat's Linux tools are off is not sent to fail. Maya asks first, on a card in the chat:
 * "Turn on Linux tools for this chat?" (Turn on / Not now). Turn on: they go on and the message is sent; Not now: it
 * is sent as it is (the agent can still answer in words). Pure, for JVM tests.
 */
object LinuxAsk {
    const val QUESTION = "Turn on Linux tools for this chat?"
    const val TURN_ON = "Turn on"
    const val NOT_NOW = "Not now"

    /** The card's line under the question (UX-8: plain words). */
    const val WHY = "This looks like a coding task. The agent needs Linux tools to run commands and make files. They stay on for this chat until you turn them off."

    /** The chat's note while the card waits: tappable (the chat opens the card again). */
    const val NOTE = "Linux tools are off in this chat. $QUESTION Tap to choose."

    /** Said after Turn on. */
    const val ON_NOTE = "Linux tools are on in this chat."

    /** Said after Not now. */
    const val OFF_NOTE = "Linux tools stay off in this chat. The agent answers without running commands."

    /**
     * Should Maya ask before sending [text]? Only for a coding task that goes to the chat's agent ([helper]) in a chat
     * of the user's own (not a team member's or a sub-agent's: [subChat]) whose Linux tools are off ([dev] false).
     */
    @JvmStatic
    fun needed(dev: Boolean, text: String, helper: QuickRoute.Helper, subChat: Boolean): Boolean =
        !dev && !subChat && helper == QuickRoute.Helper.AGENT && QuickRoute.isCoding(text)

    /** Is this chat note the one above (the chat makes it tappable)? */
    @JvmStatic
    fun isNote(text: String?): Boolean = text == NOTE
}
