package app.maya.background

/**
 * PC-1, phone test 8: Wireless debugging's two services as this phone announces them on the local network (what
 * Shizuku reads on Android 11, on any maker's skin): `_adb-tls-pairing._tcp` while "Pair device with pairing code"
 * is open, with the port to pair on, and `_adb-tls-connect._tcp` while Wireless debugging is on, with the port to
 * connect to. Pure, so it runs in JVM tests; [PairingWatcher] does the discovery with Android's NsdManager.
 */
object AdbMdns {
    const val PAIRING = "_adb-tls-pairing._tcp"
    const val CONNECT = "_adb-tls-connect._tcp"

    enum class Kind { PAIRING, CONNECT }

    /** One resolved service of this phone. */
    data class Service(val kind: Kind, val name: String, val port: Int)

    /** The kind of a service type as NsdManager reports it ("_adb-tls-pairing._tcp." or "._adb-tls-pairing._tcp"). */
    fun kindOf(type: String?): Kind? {
        val t = type?.trim()?.trim('.')?.lowercase() ?: return null
        return when (t) {
            PAIRING -> Kind.PAIRING
            CONNECT -> Kind.CONNECT
            else -> null
        }
    }

    /**
     * A resolved service, or null when it isn't one of Wireless debugging's, its port is no port, or it is another
     * device's on the same Wi-Fi ([host] not this phone's: not loopback and not in [ownAddresses]). A service
     * resolved with no host is taken as this phone's (Android 11 resolves its own so).
     */
    fun parse(type: String?, name: String?, host: String?, port: Int, ownAddresses: Set<String>): Service? {
        val kind = kindOf(type) ?: return null
        if (port !in 1..65535) return null
        if (host != null && !isLoopback(host) && normalise(host) !in ownAddresses.map { normalise(it) }) return null
        return Service(kind, name.orEmpty(), port)
    }

    private fun isLoopback(host: String): Boolean {
        val h = normalise(host)
        return h == "127.0.0.1" || h == "::1" || h == "0:0:0:0:0:0:0:1" || h == "localhost"
    }

    /** "/192.168.1.7" (InetAddress.toString) and "fe80::1%wlan0" as plain addresses. */
    fun normalise(host: String): String = host.trim().removePrefix("/").substringBefore('%').lowercase()
}

/**
 * PC-1, phone test 8: when to ask for the pairing code. The pairing service appearing means the dialog has just
 * opened (a new code): ask once for it. It going away means the dialog closed: that code is gone, and the next
 * appearance asks again. Pure; [PairingWatcher]'s callbacks drive it.
 */
class PairingAsk {
    /** The pairing port the open dialog announces, 0 while none. */
    @Volatile
    var port: Int = 0
        private set

    /** The service was seen at least once in this set-up (the dialog has been open). */
    @Volatile
    var seen: Boolean = false
        private set

    /** The pairing service appeared on [p]: true when that's a new opening of the dialog, to be asked about. */
    @Synchronized
    fun found(p: Int): Boolean {
        if (p !in 1..65535) return false
        val fresh = port != p
        port = p
        seen = true
        return fresh
    }

    /** The service went away: the dialog closed, its code no longer pairs. */
    @Synchronized
    fun lost() {
        port = 0
    }
}
