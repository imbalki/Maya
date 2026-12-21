package app.maya.background

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** PC-1, phone test 7: the pairing code and port, read from every window's texts. */
class PairingTextTest {
    private val own = "app.maya"
    private val settingsPage = PairingText.Window(
        "com.android.settings",
        listOf("Wireless debugging", "Use wireless debugging", "Device name", "RMX2193", "IP address & Port",
            "192.168.1.7:41235", "Pair device with QR code", "Pair device with pairing code", "Paired devices"),
    )

    @Test
    fun pc1_dialogInItsOwnWindow_isRead_notThePageBehindIt() {
        val dialog = PairingText.Window(
            "com.android.settings",
            listOf("Pair with device", "Wi\u2011Fi pairing code", "482913", "IP address & Port", "192.168.1.7:37555", "Cancel"),
        )
        assertEquals(PairingText.Found("482913", 37555), PairingText.pick(listOf(settingsPage, dialog), emptyList(), own))
    }

    @Test
    fun pc1_pageBehindAlone_hasNoCode() {
        assertNull(PairingText.pick(listOf(settingsPage), emptyList(), own))
    }

    @Test
    fun pc1_dialogOfAnotherSettingsPackage_isRead() { // a maker's own settings app (ColorOS style)
        val dialog = PairingText.Window("com.coloros.wirelesssettings", listOf("Pair with device", "105 772", "10.0.0.4:40001"))
        assertEquals(PairingText.Found("105772", 40001), PairingText.pick(listOf(dialog), emptyList(), own))
    }

    @Test
    fun pc1_dialogFieldsWithoutPort_giveCodeOnly() {
        val dialog = PairingText.Window("android", listOf("660021"), dialogFields = true)
        assertEquals(PairingText.Found("660021", null), PairingText.pick(listOf(dialog), emptyList(), own))
    }

    @Test
    fun pc1_phoneLanguageLabel_counts() {
        val dialog = PairingText.Window("com.oplus.something", listOf("डिवाइस से जोड़ें", "३१४१५९"))
        assertEquals(PairingText.Found("314159", null), PairingText.pick(listOf(dialog), listOf("डिवाइस से जोड़ें"), own))
    }

    @Test
    fun pc1_notificationsAndMayasOwnWindows_neverRead() {
        val sms = PairingText.Window("com.android.systemui", listOf("Your OTP is 123456", "pairing code"))
        val mine = PairingText.Window("app.maya", listOf("Pair with device", "654321", "1.2.3.4:5555"))
        assertNull(PairingText.pick(listOf(sms, mine), emptyList(), own))
    }

    @Test
    fun pc1_unrelatedAppWithSixDigits_isNotTheDialog() {
        val shop = PairingText.Window("com.shop.app", listOf("Order 556677", "Track"))
        assertNull(PairingText.pick(listOf(shop), emptyList(), own))
    }

    @Test
    fun pc1_codeInsideALine_andDigitBoxes() {
        assertEquals("482913", PairingText.code(listOf("Wi-Fi pairing code: 482913")))
        assertEquals("482913", PairingText.code(listOf("Code", "4", "8", "2", "9", "1", "3", "Cancel")))
        assertNull(PairingText.code(listOf("192.168.100.200:443")))
        assertNull(PairingText.code(listOf("111111", "222222"))) // two codes: ask the user instead
    }

    @Test
    fun pc1_ports_ipv4AndIpv6() {
        assertEquals(setOf(37555), PairingText.ports(listOf("IP address & Port", "192.168.1.7:37555")))
        assertEquals(setOf(40111), PairingText.ports(listOf("[fe80::1%wlan0]:40111")))
        assertEquals(emptySet<Int>(), PairingText.ports(listOf("999.1.1.1:4000")))
    }

    @Test
    fun pc1_typed_codeAndAddress() {
        assertEquals(PairingText.Found("482913", 37555), PairingText.typed("482913 192.168.1.7:37555"))
        assertEquals(PairingText.Found("482913", 37555), PairingText.typed("192.168.1.7:37555 code 482913"))
        assertEquals(PairingText.Found("482913", 37555), PairingText.typed("code 482 913, port 37555"))
        assertEquals(PairingText.Found("482913", null), PairingText.typed("482913"))
        assertNull(PairingText.typed("no code here 1234"))
    }
}
