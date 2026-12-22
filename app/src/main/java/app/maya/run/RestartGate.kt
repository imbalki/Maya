package app.maya.run

/**
 * AP-1, phone test 21 r24: after Android killed Maya (an ANR) and it started again, a stray message ("restart", from a
 * tap, not typed) started a new run while the old question card was still up, and that run went to force-stop Gmail.
 * After a restart that cut off a running task (or after Maya's own crash):
 *
 * - the chat says [NOTE] and waits: nothing runs by itself;
 * - [autoSend]: a message handed to the chat screen to send at once (the Home's suggestions, a share) is not sent; it
 *   waits in the box for the user's own Send. Nor is it ever sent again when the screen is brought back from Recents
 *   (its old intent);
 * - [release]: the hold ends with the user's own typed Send, Continue or Dismiss.
 *
 * Pure, for JVM tests.
 */
object RestartGate {
    const val NOTE = "Maya restarted, the last task stopped."

    /** Said where a message handed to the chat was kept in the box instead of sent. */
    const val KEPT = "$NOTE Your message is in the box: press Send when you want Maya to start it."

    /** Does Maya hold new runs after this start? [interrupted]: chats cut off at start; [crashed]: Maya's own crash. */
    @JvmStatic
    fun holdAtStart(interrupted: Int, crashed: Boolean): Boolean = interrupted > 0 || crashed

    /**
     * May a draft handed to the chat screen be sent by itself? [sendDraft]: it asked to be; [fromHistory]: the screen
     * came back from Recents (its intent is the old one); [restored]: the screen was made again from saved state;
     * [held]: Maya restarted and the user hasn't said anything since.
     */
    @JvmStatic
    fun autoSend(sendDraft: Boolean, fromHistory: Boolean, restored: Boolean, held: Boolean): Boolean =
        sendDraft && !fromHistory && !restored && !held

    /** Does this user action end the hold? Only their own typed (or spoken) Send, Continue or Dismiss. */
    @JvmStatic
    fun release(typedByUser: Boolean): Boolean = typedByUser
}
