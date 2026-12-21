package app.maya.approvals

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * AP-1, AP-2 (phone test 12): how a tool's thread waits for the user's answer on a card. It wakes as soon as the card
 * is answered (any of its buttons: the bubble, the overlay on the real screen, the heads-up notification, the chat),
 * or when the task is stopped, the conversation moved on ([stale]), the caller went away ([gone]), or the wait's end
 * passed. With no end ([Long.MAX_VALUE]) it never says no by itself. Pure (the clock and the poll step are given), so
 * the unblocking is unit-tested.
 */
object CardWait {
    enum class End { ANSWERED, STOPPED, STALE, TIMED_OUT }

    @JvmStatic
    @JvmOverloads
    fun await(
        done: CountDownLatch,
        waitMs: Long,
        stopped: () -> Boolean,
        stale: (() -> Boolean)? = null,
        gone: (() -> Boolean)? = null,
        now: () -> Long = System::currentTimeMillis,
        stepMs: Long = 1000,
    ): End {
        val end = if (waitMs == Long.MAX_VALUE) Long.MAX_VALUE else now() + waitMs
        while (!done.await(stepMs, TimeUnit.MILLISECONDS)) {
            if (stopped()) return End.STOPPED
            if (stale != null && stale()) return End.STALE
            if (now() >= end || gone != null && gone()) return End.TIMED_OUT
        }
        return End.ANSWERED
    }
}
