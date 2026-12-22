package app.maya.approvals

/**
 * AP-1, AP-2 (phone test 12): an approval card must be seen on the REAL screen, whatever screen the task works on.
 * "Call big friend" waited minutes on a card the user never saw (the task ran on Maya's hidden screen). So the card
 * that waits now also shows as an overlay at the top of the real screen and as a heads-up notification with its
 * answers, and both stay until the card ends: answered, or taken down because the task stopped. Nothing here counts
 * time: a card never closes by itself, and a no is never assumed.
 *
 * This keeps track of what is up and says what to change; the views and the notification are Android's. [K] is the
 * card (compared by identity of the key given). Pure, so it is unit-tested.
 */
class ApprovalAlertState<K : Any> {
    /** The card whose overlay is up (null: none). Hidden while the phone is locked: the lock screen keeps it private. */
    var overlay: K? = null
        private set

    /** The card whose notification is posted (null: none). It stays while the phone is locked. */
    var notified: K? = null
        private set

    /** What to change on the screen and in the notifications. [vibrate]: a new card came, buzz once. */
    data class Change<K>(
        val showOverlay: K? = null,
        val hideOverlay: Boolean = false,
        val notify: K? = null,
        val cancel: K? = null,
        val vibrate: Boolean = false,
    ) {
        val none: Boolean get() = showOverlay == null && !hideOverlay && notify == null && cancel == null
    }

    /**
     * [waiting]: the card that waits for the user now (null: none, or it ended: answered or stopped); [locked]: the
     * phone is locked. Called whenever either may have changed; calling it again with the same values changes nothing.
     */
    fun sync(waiting: K?, locked: Boolean): Change<K> {
        val fresh = waiting != null && waiting !== notified
        val cancel = notified?.takeIf { it !== waiting }
        notified = waiting
        val want = if (locked) null else waiting
        val hide = overlay != null && overlay !== want
        val show = if (want != null && want !== overlay) want else null
        overlay = want
        return Change(show, hide, if (fresh) waiting else null, cancel, fresh)
    }

    companion object {
        /**
         * AP-1, phone test 12: how long the tool's thread waits for the user's answer. A notification rule's run waits a
         * minute after its countdown (it answers for itself and mustn't hold up others); everything else waits until
         * the user answers or the task is stopped: no timeout that silently says no.
         */
        @JvmStatic
        fun waitMs(ruleRun: Boolean, countdown: Int): Long =
            if (ruleRun) (countdown.coerceAtLeast(0) + 60) * 1000L else CARD_CAP_MS

        /**
         * AP-1, phone test 11: a card or a question stays open until the person answers it or presses Stop, never
         * closing by itself after seconds; after 10 minutes with no answer the task ends politely (nothing is done).
         */
        const val CARD_CAP_MS = 10 * 60_000L

        /** How the ask and confirm tools' answer starts when a card got no answer in [CARD_CAP_MS]. */
        const val CAP_PREFIX = "NO ANSWER after 10 minutes"

        /** What the chat says when a card got no answer in [CARD_CAP_MS] (nothing was done). */
        const val CAP_TEXT = "I waited 10 minutes for your answer, so I stopped here. Nothing was done. Ask me again when you're ready."

        /** The answers the overlay and the notification offer for an approval (AP-6: three with a known contact). */
        @JvmStatic
        fun approvalAnswers(contact: String?): List<String> =
            if (contact.isNullOrBlank()) listOf(ALLOW_ONCE, NOT_NOW)
            else listOf(THIS_TIME, ALWAYS, NEVER, NOT_NOW) // (owner, Dec 22: This time, Always, Never; the card names who)

        /**
         * AG-1, AP-1, phone test 21: a tap on the card's overlay this soon after it was drawn was meant for the app under
         * it (the overlay appears at the top of the screen, over whatever is being tapped there): it doesn't answer.
         */
        const val TAP_GUARD_MS = 700L

        /** Does a tap on the overlay [sinceShownMs] after it was drawn answer the card? */
        @JvmStatic
        fun tapCounts(sinceShownMs: Long): Boolean = sinceShownMs >= TAP_GUARD_MS

        const val ALLOW_ONCE = "Allow once"
        /** AP-6, SM-1: a contact's card: once, for good, or never (for that contact and that action only). */
        const val THIS_TIME = SafetyMode.THIS_TIME
        const val ALWAYS = SafetyMode.ALWAYS
        const val NOT_NOW = "Not now"
        const val NEVER = "Never"
    }
}
