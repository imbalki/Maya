package app.maya.run

import java.util.concurrent.ConcurrentHashMap

/**
 * AG-1, AP-1, phone test 10: what the user's Stop means for a chat, for every engine and agent.
 *
 * - [stop] marks the chat stopped at once and runs its canceller: the light helper's in-flight model request is
 *   closed (llama.cpp's server stops generating when its client goes) and LiteRT-LM's conversation is cancelled.
 *   Cloud and OpenCode agents are killed by the helper process (ChatHub.stop); this mark is what refuses whatever
 *   they still had in flight.
 * - [refusal] is checked before every phone tool action (Tools.call) and while an approval card waits
 *   (MayaService.card / awaitAnswer): after Stop nothing more happens on the phone, and a card that waits is taken down.
 * - The mark stays until the chat's next run starts ([clear]), so a late tool call from a run that is being killed
 *   is still refused.
 *
 * Pure: no Android, so it runs in JVM tests.
 */
object RunStop {
    /** What a tool call after Stop answers. Starts with DENIED, so agents and the light helper read it as a no. */
    const val STOPPED =
        "DENIED: the user pressed Stop. Do nothing more on the phone, and don't ask again: the task is over."

    private val stopped = ConcurrentHashMap.newKeySet<String>()
    private val cancellers = ConcurrentHashMap<String, Runnable>()

    /** The user pressed Stop in [chat]: marks it and cancels what it is waiting on now. */
    @JvmStatic
    fun stop(chat: String?) {
        if (chat == null) return
        stopped += chat
        cancellers.remove(chat)?.let { runCancel(it) }
    }

    /** A new run starts in [chat] (the user sent, or tapped Continue): its tools work again. */
    @JvmStatic
    fun clear(chat: String?) {
        if (chat == null) return
        stopped -= chat
        cancellers.remove(chat)
        app.maya.approvals.Refusals.INSTANCE.clear(chat) // AP-1: what the last task refused was for that task
    }

    @JvmStatic
    fun isStopped(chat: String?): Boolean = chat != null && chat in stopped

    /** Null when [chat] may act; [STOPPED] when the user stopped it. Checked before every tool action. */
    @JvmStatic
    fun refusal(chat: String?): String? = if (isStopped(chat)) STOPPED else null

    /**
     * What cancels the request [chat] waits on now (a model's answer). Replaces the one before. When the chat is
     * already stopped it runs at once. Call [done] when the request is over.
     */
    @JvmStatic
    fun whileWaiting(chat: String, cancel: Runnable) {
        cancellers[chat] = cancel
        if (isStopped(chat)) cancellers.remove(chat)?.let { runCancel(it) }
    }

    /** The request [chat] waited on is over: nothing to cancel any more. */
    @JvmStatic
    fun done(chat: String, cancel: Runnable) {
        cancellers.remove(chat, cancel)
    }

    /**
     * r36 (memory): the run in [chat] ended: what cancelled its request goes (it holds the request's connection). The
     * Stop mark stays until the chat's next run ([clear]).
     */
    @JvmStatic
    fun release(chat: String?) {
        if (chat != null) cancellers.remove(chat)
    }

    /** r36: requests that can be cancelled now (0 when no run waits on a model). */
    @JvmStatic
    fun cancellerCount(): Int = cancellers.size

    /** r36: chats the user stopped whose next run hasn't started (kept on purpose, see [clear]). */
    @JvmStatic
    fun stoppedCount(): Int = stopped.size

    private fun runCancel(r: Runnable) {
        try {
            r.run()
        } catch (ignored: Exception) {
        }
    }

    /**
     * Phone test 7: "Android closed Maya ... Continue" is offered only for a chat that was cut off while working:
     * never for one the user stopped (Stop clears the chat's working mark at once, ChatHub.stop).
     */
    @JvmStatic
    fun offerContinue(markedWorking: Boolean, userStopped: Boolean): Boolean = markedWorking && !userStopped

    /** A cut-off chat carries on only on the user's own Continue tap, never by itself, and never one that runs. */
    @JvmStatic
    fun mayResume(interrupted: Boolean, running: Boolean, userTapped: Boolean): Boolean =
        userTapped && interrupted && !running
}
