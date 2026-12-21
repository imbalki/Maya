package app.maya.background

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * PC-1, phone test 8: finds Wireless debugging's pairing and connect ports on this phone with Android's own mDNS
 * (NsdManager), the way Shizuku does on Android 11, instead of reading them off the screen (realme UI keeps the
 * "Pair with device" dialog out of reach of accessibility). [onPairing] gets the pairing port when the dialog opens
 * and 0 when it closes; [onConnect] gets the connect port. [stop] ends both discoveries and drops every listener.
 *
 * Android 11 resolves one service at a time (a second resolve fails with FAILURE_ALREADY_ACTIVE), so resolves wait
 * in a queue here.
 */
class PairingWatcher(
    context: Context,
    private val onPairing: (Int) -> Unit,
    private val onConnect: (Int) -> Unit,
) {
    private val nsd: NsdManager? = context.getSystemService(NsdManager::class.java)
    private val stopped = AtomicBoolean(false)
    private val queue = ConcurrentLinkedQueue<NsdServiceInfo>()
    private val resolving = AtomicBoolean(false)
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    /** The pairing service's name while it's there (its loss names it). */
    @Volatile
    private var pairingName: String? = null

    fun start(): PairingWatcher {
        val m = nsd ?: return this
        for (type in listOf(AdbMdns.PAIRING, AdbMdns.CONNECT)) {
            val l = listener()
            try {
                m.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l)
                synchronized(listeners) { listeners += l }
            } catch (e: Exception) {
                Log.w(TAG, "mDNS discovery of $type didn't start", e)
            }
        }
        return this
    }

    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        queue.clear()
        val ls = synchronized(listeners) { listeners.toList().also { listeners.clear() } }
        for (l in ls) {
            try {
                nsd?.stopServiceDiscovery(l)
            } catch (ignored: Exception) {
            }
        }
    }

    private fun listener() = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(info: NsdServiceInfo) {
            if (stopped.get() || AdbMdns.kindOf(info.serviceType) == null) return
            queue.add(info)
            next()
        }

        override fun onServiceLost(info: NsdServiceInfo) {
            if (stopped.get()) return
            if (AdbMdns.kindOf(info.serviceType) == AdbMdns.Kind.PAIRING && info.serviceName == pairingName) {
                pairingName = null
                onPairing(0)
            }
        }

        override fun onDiscoveryStarted(serviceType: String) {}
        override fun onDiscoveryStopped(serviceType: String) {}
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            Log.w(TAG, "mDNS discovery of $serviceType failed: $errorCode")
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
    }

    /** Resolves the next service in the queue, one at a time. */
    private fun next() {
        if (stopped.get() || !resolving.compareAndSet(false, true)) return
        val info = queue.poll()
        if (info == null) {
            resolving.set(false)
            return
        }
        try {
            nsd?.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(i: NsdServiceInfo, errorCode: Int) {
                    resolving.set(false)
                    if (errorCode == NsdManager.FAILURE_ALREADY_ACTIVE && !stopped.get()) queue.add(info)
                    next()
                }

                override fun onServiceResolved(i: NsdServiceInfo) {
                    resolving.set(false)
                    handle(i)
                    next()
                }
            }) ?: resolving.set(false)
        } catch (e: Exception) {
            resolving.set(false)
        }
    }

    private fun handle(i: NsdServiceInfo) {
        if (stopped.get()) return
        val host = i.host?.hostAddress
        val s = AdbMdns.parse(i.serviceType, i.serviceName, host, i.port, ownAddresses()) ?: return
        when (s.kind) {
            AdbMdns.Kind.PAIRING -> {
                pairingName = s.name
                onPairing(s.port)
            }
            AdbMdns.Kind.CONNECT -> onConnect(s.port)
        }
    }

    private fun ownAddresses(): Set<String> = try {
        val out = HashSet<String>()
        for (n in NetworkInterface.getNetworkInterfaces()) for (a in n.inetAddresses) a.hostAddress?.let { out += it }
        out
    } catch (e: Exception) {
        emptySet()
    }

    companion object {
        private const val TAG = "Maya"
    }
}
