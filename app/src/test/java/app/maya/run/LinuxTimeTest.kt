package app.maya.run

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

/** Phone test 12: Maya's Linux runs on the phone's own time zone, not UTC. */
class LinuxTimeTest {
    private val dec22 = Instant.parse("2026-12-22T03:00:00Z")

    @Test
    fun pt12_india_withoutTzdata_isAPosixRule() {
        assertEquals("<+0530>-5:30", LinuxTime.tz("Asia/Kolkata", { false }, dec22))
    }

    @Test
    fun pt12_zoneByName_whenLinuxHasItsFile() {
        assertEquals("Asia/Kolkata", LinuxTime.tz("Asia/Kolkata", { it == "Asia/Kolkata" }, dec22))
    }

    @Test
    fun pt12_summerTimeZones_carryTheirRules() {
        assertEquals("<+00>0<+01>-1,M3.5.0/1,M10.5.0", LinuxTime.tz("Europe/London", { false }, dec22))
        assertEquals("<-05>5<-04>4,M3.2.0,M11.1.0", LinuxTime.tz("America/New_York", { false }, dec22))
    }

    @Test
    fun pt12_utc_andUnknownZones() {
        assertEquals("<+00>0", LinuxTime.tz("UTC", { true }, dec22))
        assertEquals("UTC0", LinuxTime.tz("Not/AZone", { true }, dec22))
        assertEquals("<-0930>9:30", LinuxTime.tz("Pacific/Marquesas", { false }, dec22))
    }
}
