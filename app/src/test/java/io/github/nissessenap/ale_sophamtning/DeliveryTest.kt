package io.github.nissessenap.ale_sophamtning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class DeliveryTest {
    private val sthlm = ZoneId.of("Europe/Stockholm")
    private val seven = LocalTime.of(19, 0)
    private fun d(s: String) = LocalDate.parse(s)
    private fun at(date: String, h: Int, m: Int = 0) = ZonedDateTime.of(d(date), LocalTime.of(h, m), sthlm)

    @Test fun firstAlarmCoversTonight() {
        // Set up at 20:30: tonight's reminder is still due, so fire now.
        val late = at("2026-12-09", 20, 30)
        assertEquals(d("2026-12-09") to late, nextAlarm(late, seven, null))
        // Set up at 15:00: last night's evening is checked now (TooLate, silent), then 19:00 tonight.
        val early = at("2026-12-09", 15)
        assertEquals(d("2026-12-08") to early, nextAlarm(early, seven, null))
        assertEquals(d("2026-12-09") to at("2026-12-09", 19), nextAlarm(early, seven, d("2026-12-08")))
    }

    @Test fun afterDeliveryArmsTomorrow() {
        assertEquals(d("2026-12-10") to at("2026-12-10", 19), nextAlarm(at("2026-12-09", 19, 1), seven, d("2026-12-09")))
        // Fired late, after midnight.
        assertEquals(d("2026-12-10") to at("2026-12-10", 19), nextAlarm(at("2026-12-10", 0, 30), seven, d("2026-12-09")))
        // Time moved later after tonight's reminder: no second reminder tonight.
        assertEquals(d("2026-12-10") to at("2026-12-10", 20), nextAlarm(at("2026-12-09", 19, 30), LocalTime.of(20, 0), d("2026-12-09")))
    }

    @Test fun missedEveningFiresImmediately() {
        // Phone was off at 19:00 and boots at 01:00: still in time to put the bin out.
        val now = at("2026-12-10", 1)
        assertEquals(d("2026-12-09") to now, nextAlarm(now, seven, d("2026-12-08")))
        // Booted at 20:00 the same evening.
        val late = at("2026-12-09", 20)
        assertEquals(d("2026-12-09") to late, nextAlarm(late, seven, d("2026-12-08")))
    }

    @Test fun neverCatchesUpMoreThanOneEvening() {
        val now = at("2026-12-09", 15)
        assertEquals(d("2026-12-08") to now, nextAlarm(now, seven, d("2026-11-01")))
        // Clock set back: skip at most the one evening already marked handled.
        assertEquals(d("2026-12-10") to at("2026-12-10", 19), nextAlarm(now, seven, d("2026-12-20")))
    }

    @Test fun alarmIsSwedishTimeAcrossDst() {
        val (date, at) = nextAlarm(ZonedDateTime.of(d("2027-03-27"), LocalTime.of(20, 0), ZoneId.of("UTC")), seven, d("2027-03-27"))
        assertEquals(d("2027-03-28"), date)
        assertEquals(ZonedDateTime.of(d("2027-03-28"), seven, sthlm).toInstant(), at.toInstant())
    }

    private val str = { id: Int, arg: String ->
        when (id) {
            R.string.notif_tomorrow -> "tomorrow($arg)"
            R.string.notif_check_failed -> "failed"
            R.string.notif_nothing_tomorrow -> "nothing"
            R.string.address_not_found -> "gone"
            else -> "other"
        }
    }
    private val due = Outcome.Due(Reminder(listOf("Glas"), emptyList(), false))

    @Test fun evening() {
        assertEquals("tomorrow(Glas)", reminderMessage(due, stale = false, force = false, str))
        assertNull(reminderMessage(Outcome.NothingDue, stale = false, force = false, str))
        assertNull(reminderMessage(Outcome.TooLate, stale = false, force = false, str))
        assertEquals("gone", reminderMessage(Outcome.AddressNotFound, stale = false, force = false, str))
    }

    @Test fun staleOrMissingCacheIsNeverSilent() {
        assertEquals("failed", reminderMessage(null, stale = true, force = false, str))
        assertEquals("failed", reminderMessage(Outcome.NothingDue, stale = true, force = false, str))
        // Old data still says tomorrow: remind, and warn.
        assertEquals("tomorrow(Glas)\nfailed", reminderMessage(due, stale = true, force = false, str))
    }

    @Test fun testButtonAlwaysPosts() {
        assertEquals("nothing", reminderMessage(Outcome.NothingDue, stale = false, force = true, str))
        assertEquals("nothing", reminderMessage(Outcome.TooLate, stale = false, force = true, str))
        assertEquals("failed", reminderMessage(null, stale = true, force = true, str))
    }

    @Test fun cacheAge() {
        val now = at("2026-12-09", 19).toInstant()
        assertEquals(false, needsRefetch(now.minusSeconds(19 * 3600), now))
        assertEquals(true, needsRefetch(now.minusSeconds(21 * 3600), now))
        assertEquals(true, needsRefetch(null, now))
        assertEquals(false, isStale(now.minusSeconds(47 * 3600), now))
        assertEquals(true, isStale(now.minusSeconds(49 * 3600), now))
        assertEquals(true, isStale(null, now))
    }

    @Test fun dailyFetchWindowEndsThreeHoursBeforeReminder() {
        // WorkManager's first run is at enqueue + delay + 22h (24h period, 2h flex); for 19:00 it should land at 14:00.
        fun firstRun(now: ZonedDateTime, time: LocalTime = seven) = now.plus(dailyFetchDelay(now, time)).plusHours(22)
        assertEquals(at("2026-12-10", 14), firstRun(at("2026-12-09", 12)))
        assertEquals(at("2026-12-10", 14), firstRun(at("2026-12-09", 16)))
        assertEquals(at("2026-12-11", 14), firstRun(at("2026-12-09", 16, 1)))
        // Reminder at 03:00: window opens 22:00 the evening before.
        assertEquals(at("2026-12-10", 22), firstRun(at("2026-12-09", 12), LocalTime.of(3, 0)))
        // Phone in New York: Stockholm time decides.
        assertEquals(at("2026-12-10", 14), firstRun(at("2026-12-09", 12).withZoneSameInstant(ZoneId.of("America/New_York"))).withZoneSameInstant(sthlm))
        // Fall back (2026-10-25 has 25h): still 14:00 local.
        assertEquals(at("2026-10-25", 14), firstRun(at("2026-10-24", 12)))
    }
}
