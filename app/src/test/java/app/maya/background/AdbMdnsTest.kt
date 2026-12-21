package app.maya.background

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PC-1, phone test 8: Wireless debugging's mDNS services as NsdManager reports them. */
class AdbMdnsTest {
    private val own = setOf("192.168.1.7", "fe80::1%wlan0", "127.0.0.1")

    @Test
    fun pc1_kindOf_acceptsNsdSpellings() {
        assertEquals(AdbMdns.Kind.PAIRING, AdbMdns.kindOf("_adb-tls-pairing._tcp."))
        assertEquals(AdbMdns.Kind.PAIRING, AdbMdns.kindOf("._adb-tls-pairing._tcp"))
        assertEquals(AdbMdns.Kind.CONNECT, AdbMdns.kindOf("_ADB-TLS-CONNECT._tcp"))
        assertNull(AdbMdns.kindOf("_adb._tcp."))
        assertNull(AdbMdns.kindOf(null))
    }

    @Test
    fun pc1_parse_ownPhoneOnly() {
        val s = AdbMdns.parse("_adb-tls-pairing._tcp.", "adb-RMX2193-abc", "/192.168.1.7", 37555, own)!!
        assertEquals(AdbMdns.Kind.PAIRING, s.kind)
        assertEquals(37555, s.port)
        assertEquals(40123, AdbMdns.parse("_adb-tls-connect._tcp", "adb-x", "fe80::1%wlan0", 40123, own)!!.port)
        assertEquals(40123, AdbMdns.parse("_adb-tls-connect._tcp", "adb-x", null, 40123, own)!!.port)
        assertEquals(40123, AdbMdns.parse("_adb-tls-connect._tcp", "adb-x", "::1", 40123, emptySet())!!.port)
        // another phone pairing on the same Wi-Fi, a bad port, another service
        assertNull(AdbMdns.parse("_adb-tls-pairing._tcp", "adb-other", "192.168.1.9", 37555, own))
        assertNull(AdbMdns.parse("_adb-tls-pairing._tcp", "adb-x", "192.168.1.7", 0, own))
        assertNull(AdbMdns.parse("_adb-tls-pairing._tcp", "adb-x", "192.168.1.7", 70000, own))
        assertNull(AdbMdns.parse("_http._tcp", "web", "192.168.1.7", 80, own))
    }

    @Test
    fun pc1_pairingAsk_asksOncePerOpening() {
        val a = PairingAsk()
        assertFalse(a.seen)
        assertTrue(a.found(37555))
        assertFalse("the same opening, found again", a.found(37555))
        assertTrue(a.seen)
        a.lost()
        assertEquals(0, a.port)
        assertTrue("dialog opened again: a new code", a.found(37555))
        assertTrue(a.found(41000))
        assertFalse(a.found(0))
    }
}
