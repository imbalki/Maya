package app.maya.lite

/**
 * AG-1, phone test 16 (try 1: the OpenRouter connection dropped while the phone changed Wi-Fi, the run ended and the
 * report was left typed in WhatsApp, never sent): a model request that fails for the network's sake (no DNS, a
 * timeout, a reset or refused connection, the service's own 5xx or "busy") is asked again after a wait that grows
 * (2 s, 5 s, 10 s, 20 s, 20 s: about a minute in all), with the run's state kept, so the same step goes on once the
 * network is back. A key the service refuses, no credits or an unknown model are never retried. Pure.
 */
object NetRetry {
    /** The waits before each new try, in ms (about one minute in all). */
    @JvmField
    val DELAYS_MS = longArrayOf(2_000, 5_000, 10_000, 20_000, 20_000)

    private val NET_TYPES = setOf(
        "UnknownHostException", "SocketTimeoutException", "ConnectException", "SocketException", "NoRouteToHostException",
        "SSLException", "SSLHandshakeException", "SSLProtocolException", "EOFException", "InterruptedIOException",
        "ConnectionShutdownException", "StreamResetException", "HttpRetryException", "ProtocolException",
    )

    private val NET_WORDS = Regex(
        """(?i)unable to resolve host|no address associated|failed to connect|connection (reset|refused|abort|closed)|""" +
            """reset by peer|broken pipe|timed? ?out|timeout|network is unreachable|no route to host|software caused connection abort|""" +
            """unexpected end of stream|end of stream|took too long|had a problem|is busy|at its limit|\b50[0-9]\b|bad gateway|""" +
            """service unavailable|gateway time|temporarily unavailable|stream was reset|connection was lost|network""",
    )

    /** Never retried: the user has to change something (the key, credits, the model) or pressed Stop. */
    private val NOT_NET = Regex("""(?i)didn't accept the key|out of credits|doesn't know this model|^stopped\.?$""")

    /** Is this failure the network's (worth a new try after a wait)? Looks through the causes too. */
    @JvmStatic
    fun transient(e: Throwable?): Boolean {
        var t = e
        var depth = 0
        while (t != null && depth < 6) {
            val msg = t.message.orEmpty()
            if (NOT_NET.containsMatchIn(msg.trim())) return false
            if (t.javaClass.simpleName in NET_TYPES) return true
            if (t is java.io.IOException && msg.isBlank()) return true
            if (NET_WORDS.containsMatchIn(msg)) return true
            t = t.cause
            depth++
        }
        return false
    }

    /** The chat's line while Maya waits to try again: "The connection to the model dropped. Trying again in 5 s (2 of 5)…". */
    @JvmStatic
    fun waiting(ms: Long, attempt: Int): String =
        "The connection to the model dropped. Trying again in ${ms / 1000} s ($attempt of ${DELAYS_MS.size})…"

    const val BACK = "The connection is back: going on from the same step."

    /** The run's end after a minute without the network. [draft]: who a message typed in WhatsApp (not sent) was for. */
    @JvmStatic
    fun gaveUp(draft: String?): String {
        val head = "The connection to the model dropped and didn't come back for about a minute, so I stopped."
        return if (draft == null) "$head Check the phone's internet and ask me again."
        else "$head The message to $draft is typed in WhatsApp but NOT sent: open WhatsApp and press Send, or ask me again."
    }

    /** What the model is told after Maya pressed Send for it once the network came back. */
    const val RESUMED = "(The connection to the model dropped while the message was typed in WhatsApp; once it came back Maya pressed Send.)"
}
