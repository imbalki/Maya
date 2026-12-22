package app.maya.run

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.zone.ZoneOffsetTransitionRule
import java.time.zone.ZoneRules

/**
 * Phone test 12 (Maya's Linux said the time in UTC): the TZ value Maya's Linux starts with, from the phone's own time
 * zone. Alpine reads a zone by its name only when its tzdata is installed (/usr/share/zoneinfo); otherwise musl takes
 * a POSIX rule, written here from the zone's own rules (its offset, and its summer time where it has one), so `date`,
 * Python and Node say the phone's local time either way. Pure, for JVM tests.
 */
object LinuxTime {
    /** TZ for the zone [id] ("Asia/Kolkata"); [hasZone] says whether Linux has that zone's file. */
    @JvmStatic
    @JvmOverloads
    fun tz(id: String, hasZone: (String) -> Boolean = { false }, now: Instant = Instant.now()): String {
        val zone = try {
            ZoneId.of(id)
        } catch (e: Exception) {
            return "UTC0"
        }
        if (id.contains('/') && hasZone(id)) return id
        return posix(zone.rules, now)
    }

    /** A POSIX TZ rule: "<+0530>-5:30", or with summer time "<+00>0<+01>-1,M3.5.0/1,M10.5.0/2". */
    @JvmStatic
    fun posix(rules: ZoneRules, now: Instant = Instant.now()): String {
        val tr = rules.transitionRules
        if (rules.isFixedOffset || tr.size != 2) return name(rules.getOffset(now)) + offset(rules.getOffset(now))
        // the rule that starts summer time is the one whose offset after is larger
        val (toDst, toStd) = if (tr[0].offsetAfter.totalSeconds > tr[0].offsetBefore.totalSeconds) tr[0] to tr[1] else tr[1] to tr[0]
        val std = toStd.offsetAfter
        val dst = toDst.offsetAfter
        val year = now.atZone(ZoneOffset.UTC).year
        return name(std) + offset(std) + name(dst) + offset(dst) + "," + date(toDst, year) + "," + date(toStd, year)
    }

    /** "<+0530>": the offset as a name (musl takes any name in angle brackets). */
    private fun name(o: ZoneOffset): String {
        val s = o.totalSeconds
        val sign = if (s < 0) "-" else "+"
        val a = Math.abs(s)
        val h = a / 3600
        val m = (a % 3600) / 60
        return "<" + sign + two(h) + (if (m != 0) two(m) else "") + ">"
    }

    private fun two(n: Int): String = n.toString().padStart(2, '0')

    /** POSIX counts the other way round: UTC+5:30 is "-5:30". */
    private fun offset(o: ZoneOffset): String {
        val s = -o.totalSeconds
        val sign = if (s < 0) "-" else ""
        return sign + hms(Math.abs(s))
    }

    private fun hms(a: Int): String {
        val h = a / 3600
        val m = (a % 3600) / 60
        val sec = a % 60
        return h.toString() + (if (m != 0 || sec != 0) ":" + two(m) else "") + (if (sec != 0) ":" + two(sec) else "")
    }

    /** "M3.5.0/1": the month, its week (5: the last), the weekday (0: Sunday) and the local time it changes. */
    private fun date(r: ZoneOffsetTransitionRule, year: Int): String {
        val t = r.createTransition(year)
        val local = t.dateTimeBefore
        val dom = r.dayOfMonthIndicator
        val dow = r.dayOfWeek
        val month = local.monthValue
        val week = when {
            dow == null -> (local.dayOfMonth - 1) / 7 + 1
            dom < 0 || dom + 6 >= local.toLocalDate().lengthOfMonth() -> 5
            else -> (dom - 1) / 7 + 1
        }
        val day = (dow ?: local.dayOfWeek).value % 7
        val secs = local.toLocalTime().toSecondOfDay()
        return "M$month.$week.$day" + (if (secs == 7200) "" else "/" + hms(secs))
    }
}
