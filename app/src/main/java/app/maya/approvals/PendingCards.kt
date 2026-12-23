package app.maya.approvals

/**
 * AP-1, r36 (phone run 29: the accessibility service reconnected while a question waited (an adb `uiautomator dump`
 * does it; on a real phone the system or another app can too), Android took the card's overlay away within seconds,
 * the new service drew a fresh bubble without the card, and the task waited with nothing on the screen): every card a
 * task waits on is kept here, by the thread that waits, until it ends, so a service that (re)connects shows each one
 * again with its own question and answers, and its answer still reaches the waiting task.
 *
 * Also says when a card that waits long gets its notification posted again ([remindDue]). Pure (no Android): [T] is
 * the answer's sink (the bubble's callback), compared by identity. Thread-safe. JVM tests in R36CardTest.
 */
class PendingCards<T : Any>(
    /** How long a card waits before its notification is posted again (then again after as long). */
    private val remindEveryMs: Long = REMIND_EVERY_MS,
) {
    /**
     * One waiting card. [options]: a question's answers (null: an approval); [contact]: an approval's contact (AP-6);
     * [countdown]: seconds before a rule's card approves itself (0: none); [handsOn]: a question with a step for the user
     * on the screen first; [key], [from]: a card from outside Maya; [question]: the ask tool's card (an approval else).
     * Words only: no picture, no screen, nothing large.
     */
    data class Card<T>(
        val sink: T,
        val chat: String?,
        val text: String,
        val options: List<String>?,
        val contact: String?,
        val countdown: Int,
        val handsOn: Boolean,
        val key: String?,
        val from: String?,
        val since: Long,
        val question: Boolean = options != null,
    )

    private val cards = LinkedHashMap<T, Card<T>>()
    private val reminded = HashMap<T, Long>()

    /** A card starts to wait (shown on the bubble by the caller). */
    @Synchronized
    fun add(card: Card<T>) {
        cards[card.sink] = card.copy(options = card.options?.toList())
        reminded[card.sink] = card.since
        // (a runaway that never ends its cards can't grow this without end: the oldest go first)
        while (cards.size > MAX) {
            val first = cards.keys.first()
            cards.remove(first)
            reminded.remove(first)
        }
    }

    /** The card ended: answered, stopped, timed out or taken down. Safe to call twice. */
    @Synchronized
    fun remove(sink: T) {
        cards.remove(sink)
        reminded.remove(sink)
    }

    /** Is this card still waiting? */
    @Synchronized
    fun waiting(sink: T): Boolean = cards.containsKey(sink)

    /** Every waiting card, oldest first: what a (re)connected service shows again, in this order. */
    @Synchronized
    fun all(): List<Card<T>> = cards.values.toList()

    @Synchronized
    fun size(): Int = cards.size

    /**
     * The waiting cards whose notification is due again at [now] (each card's last post, or its start, at least
     * [remindEveryMs] ago); they are marked as posted now.
     */
    @Synchronized
    fun remindDue(now: Long): List<Card<T>> {
        val out = mutableListOf<Card<T>>()
        for ((k, c) in cards) {
            val last = reminded[k] ?: c.since
            if (now - last >= remindEveryMs) {
                reminded[k] = now
                out += c
            }
        }
        return out
    }

    /** Everything goes (tests; a process that starts over). */
    @Synchronized
    fun clear() {
        cards.clear()
        reminded.clear()
    }

    companion object {
        /** AP-1, r36: a card with no answer gets its notification posted again after this long, and again after as long. */
        const val REMIND_EVERY_MS = 3 * 60_000L

        /** How often the waiting cards are looked at (their reminder, an overlay Android took away). */
        const val CHECK_EVERY_MS = 15_000L

        /** At most this many waiting cards are kept (each waits on a thread of its own). */
        const val MAX = 32

        /** What Maya's log says when a card shows (a tester over adb finds the question and its answers by text). */
        @JvmStatic
        fun logLine(text: String, options: List<String>?, contact: String?): String {
            val rows = if (options != null) AskCard.rows(options) else AskCard.approvalRows(contact)
            return "card: \"" + text.replace(Regex("\\s+"), " ").trim().take(200) + "\" answers: " +
                rows.joinToString(" | ") { it.id + "=" + it.label }
        }
    }
}
