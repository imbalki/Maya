package app.maya.mcp

/**
 * PC-5, phone test 7: the tools server (127.0.0.1:8765) logged "bad event" 63 times, for /event requests that carry
 * nothing (a run's helper posting an empty line, a keep-alive). Those are ignored quietly; only a body with something
 * in it is read as an event.
 */
object EventBody {
    /** Nothing to read: no bytes, or only spaces and line breaks (a byte-order mark too). */
    @JvmStatic
    fun empty(body: ByteArray?): Boolean {
        if (body == null) return true
        for (b in body) {
            val c = b.toInt() and 0xff
            if (c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code || c == 0xEF || c == 0xBB || c == 0xBF) continue
            return false
        }
        return true
    }
}
