package io.github.nissessenap.alesopor

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.DayOfWeek
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.THURSDAY
import java.time.DayOfWeek.TUESDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleTest {
    private fun sample(name: String) = File("../docs/api-samples/$name").readText()
    private val bundled = parseHolidays(File("src/main/assets/holidays.json").readText()).moves
    private val sthlm = ZoneId.of("Europe/Stockholm")
    private fun d(s: String) = LocalDate.parse(s)
    private fun at(date: String, h: Int, m: Int = 0, zone: ZoneId = sthlm) = ZonedDateTime.of(d(date), LocalTime.of(h, m), zone)
    /** Evening reminder run on time at 19:00 for [date]. */
    private fun eve(bins: List<Bin>, date: String) = reminderFor(bins, d(date), at(date, 19))
    private fun due(vararg types: String, moved: Boolean = false, unverified: Boolean = false, today: Boolean = false) =
        Outcome.Due(Reminder(if (unverified) emptyList() else types.toList(), if (unverified) types.toList() else emptyList(), moved, today))

    @Test fun parsesSearch() {
        val hits = parseBuildings(sample("search_exempelvagen.json"))
        assertEquals(10, hits.size)
        assertEquals("Exempelvägen 1, Älvängen (9000000001)", hits[1])
        assertEquals("0900000001", buildingId(hits[0]))
        assertEquals(emptyList<String>(), parseBuildings(sample("search_no_diacritics_empty.json")))
    }

    @Test fun parsesVilla() {
        val bins = parseBins(sample("schedule_exempelvagen_1_alvangen.json"))
        assertEquals(listOf("Plast,Papp", "Metallbeh", "Glas", "Restavfall", "Matavfall"), bins.map { it.type })
        assertEquals(Bin("Plast,Papp", "2026-12-17", "Torsdag udda vecka, helår.", "1 st 240 l kärl"), bins[0])
        assertEquals(d("2026-12-17"), bins[0].date)
    }

    @Test fun remindsTomorrow() {
        val bins = parseBins(sample("schedule_exempelvagen_1_alvangen.json"), bundled)
        assertEquals(due("Restavfall", "Matavfall"), eve(bins, "2026-12-09"))
        assertEquals(due("Plast,Papp", "Glas"), eve(bins, "2026-12-16"))
        assertEquals(Outcome.NothingDue, eve(bins, "2026-12-10"))
    }

    @Test fun formatsReminder() {
        // Fake resources: key name plus the argument, so the test checks which strings are combined.
        val str = { id: Int, arg: String -> when (id) {
            R.string.notif_tomorrow -> "tomorrow($arg)"
            R.string.notif_today -> "today($arg)"
            R.string.notif_soon -> "soon($arg)"
            R.string.notif_moved_hint -> "moved"
            R.string.notif_unverified_holiday -> "unverified"
            else -> error("unexpected $id")
        } }
        val none = emptyList<String>()
        assertEquals("tomorrow(Restavfall, Matavfall)", reminderText(Reminder(listOf("Restavfall", "Matavfall"), none, false), str))
        assertEquals("tomorrow(Matavfall) moved", reminderText(Reminder(listOf("Matavfall"), none, true), str))
        assertEquals("soon(Glas) unverified", reminderText(Reminder(none, listOf("Glas"), false), str))
        assertEquals("soon(Glas, Mat) unverified", reminderText(Reminder(none, listOf("Glas", "Mat"), false), str))
        // Run after midnight: the pickup is today, not tomorrow.
        assertEquals("today(Matavfall)", reminderText(Reminder(listOf("Matavfall"), none, false, today = true), str))
        // Certain pickups keep their wording; unverified ones get their own line.
        assertEquals("tomorrow(Restavfall) moved\nsoon(Glas) unverified", reminderText(Reminder(listOf("Restavfall"), listOf("Glas"), true), str))
        // "Plast,Papp" is one two-compartment bin, not two items in the list.
        assertEquals("tomorrow(Plast & Papp, Matavfall)", reminderText(Reminder(listOf("Plast,Papp", "Matavfall"), none, false), str))
    }

    @Test fun nonDateValuesAreNeverDue() {
        val bins = parseBins(sample("schedule_exempelgarden_1_nodinge_8types_slam.json"), bundled)
        val slam = bins.first { it.type == "Slam" }
        assertEquals("Jan 2027", slam.next)
        assertNull(slam.date)
        assertFalse(slam.unverifiedHoliday)
        assertEquals("1 st 2,5 kbm brunn", slam.size)
        var day = d("2026-12-01")
        while (day < d("2027-02-01")) {
            val o = reminderFor(bins, day, at(day.toString(), 19))
            assertFalse("$day", o is Outcome.Due && "Slam" in o.reminder.certain + o.reminder.unverified)
            day = day.plusDays(1)
        }
    }

    @Test fun errorsAndZeroBins() {
        val empty = parseBins(sample("schedule_unknown_id_empty.json"))
        assertEquals(emptyList<Bin>(), empty)
        assertEquals(Outcome.AddressNotFound, eve(empty, "2026-12-09"))
        assertThrows(JSONException::class.java) { parseBins(sample("schedule_no_id_error500.html")) }
        // Only an explicit empty list means the address is gone; a missing key is an error.
        assertThrows(JSONException::class.java) { parseBins("{}") }
        assertThrows(JSONException::class.java) { parseBins("""{"RhServices":null}""") }
    }

    @Test fun holidayMovesFromJson() {
        // Surte: Matavfall + Restavfall ordinary Mon 2026-12-21 -> Sun 20 Dec -> remind Sat 19 Dec evening.
        val surte = parseBins(sample("schedule_exempelvagen_6_surte.json"), bundled)
        val mat = surte.first { it.type == "Matavfall" }
        assertEquals("2026-12-20", mat.next)
        assertTrue(mat.moved)
        assertFalse(mat.unverifiedHoliday)
        assertEquals(due("Matavfall", "Restavfall", moved = true), eve(surte, "2026-12-19"))
        assertEquals(Outcome.NothingDue, eve(surte, "2026-12-20"))
        // Exempelgården: Färgat Glas 2027-01-01 (nyårsdagen) -> Wed 30 Dec.
        val villa = parseBins(sample("schedule_exempelgarden_1_nodinge_8types_slam.json"), bundled)
        assertEquals("2026-12-30", villa.first { it.type == "Färgat Glas" }.next)
        assertEquals(due("Färgat Glas", moved = true), eve(villa, "2026-12-29"))
        assertEquals(Outcome.NothingDue, eve(villa, "2026-12-31"))
    }

    @Test fun safetyNetWithoutOverride() {
        // Without the override table the jul week is still flagged, and reminded a day early as well.
        val surte = parseBins(sample("schedule_exempelvagen_6_surte.json"))
        assertTrue(surte.first { it.type == "Matavfall" }.unverifiedHoliday)
        assertFalse(surte.first { it.type == "Plast,Papp" }.unverifiedHoliday) // Fri 18 Dec, W51
        assertEquals(due("Matavfall", "Restavfall", unverified = true), eve(surte, "2026-12-19"))
        assertEquals(due("Matavfall", "Restavfall", unverified = true), eve(surte, "2026-12-20"))
        assertEquals(due("Matavfall", "Restavfall", unverified = true), eve(surte, "2026-12-18")) // up to 2 days earlier
        assertEquals(due("Plast,Papp", "Metallbeh"), eve(surte, "2026-12-17")) // Mon 21 is 3 days away

        // Annandag påsk 2027, no override published.
        val glas = parseBins("""{"RhServices":[{"WasteType":"Glas","NextWastePickup":"2027-03-29"}]}""", bundled)
        assertTrue(glas[0].unverifiedHoliday)
        assertEquals(due("Glas", unverified = true), eve(glas, "2027-03-27"))
        assertEquals(due("Glas", unverified = true), eve(glas, "2027-03-28"))
        assertEquals(due("Glas", unverified = true), eve(glas, "2027-03-26"))
        assertEquals(Outcome.NothingDue, eve(glas, "2027-03-25"))

        // An override for another day in the same week doesn't cover this one.
        val partial = mapOf(d("2027-03-29") to d("2027-03-28"))
        val tue = parseBins("""{"RhServices":[{"WasteType":"Mat","NextWastePickup":"2027-03-30"}]}""", partial)
        assertTrue(tue[0].unverifiedHoliday)
        assertFalse(parseBins("""{"RhServices":[{"WasteType":"Mat","NextWastePickup":"2027-03-29"}]}""", partial)[0].unverifiedHoliday)
    }

    @Test fun certainPickupsAreNotDowngradedByUnverifiedOnes() {
        // Evening Sat 19 Dec, no override table: Sun 20 (W51) is certain, Tue 22 (jul week) may move.
        val bins = parseBins("""{"RhServices":[{"WasteType":"Mat","NextWastePickup":"2026-12-20"},
            {"WasteType":"Glas","NextWastePickup":"2026-12-22"}]}""")
        assertEquals(Outcome.Due(Reminder(listOf("Mat"), listOf("Glas"), false)), eve(bins, "2026-12-19"))
    }

    @Test fun pickupDaysFromFrequency() {
        assertEquals(setOf(MONDAY, WEDNESDAY, FRIDAY), pickupDays("Varje vecka, mån ons fre"))
        assertEquals(setOf(TUESDAY), pickupDays("Varje vecka, tis"))
        assertEquals(setOf(THURSDAY), pickupDays("Torsdag jämn vecka, helår."))
        assertEquals(setOf(FRIDAY), pickupDays("Fredag udda var 4:e vecka startvecka 1, helår."))
        assertEquals(emptySet<DayOfWeek>(), pickupDays("Varje år, januari."))
        assertEquals(emptySet<DayOfWeek>(), pickupDays("1 gång varje månad. T"))
    }

    @Test fun multiPickupWeekInHolidayWeeks() {
        // The API keeps returning the next ORIGINAL date (it can be today). After the moved date has passed, the
        // original is still "next", so the following pickups must be projected through the move table.
        val raw = sample("schedule_ale_torg_10-16_multiday.json")
        fun binsOn(evening: LocalDate): List<Bin> {
            var api = evening // earliest original mån/ons/fre on or after the evening, as the API would say
            while (api.dayOfWeek !in setOf(MONDAY, WEDNESDAY, FRIDAY)) api = api.plusDays(1)
            return parseBins(raw.replace("2026-12-09", api.toString()), bundled, evening.plusDays(1))
        }
        // Moves: Mon 21->20, Wed 23->21, Fri 25->23, Mon 28->27, Wed 30->28, Fri 1 Jan->30 Dec.
        val reminderEvenings = listOf("2026-12-19", "2026-12-20", "2026-12-22", "2026-12-26", "2026-12-27", "2026-12-29").map(::d)
        var day = d("2026-12-19")
        while (day <= d("2026-12-30")) {
            val o = reminderFor(binsOn(day), day, at(day.toString(), 19))
            assertEquals("$day", if (day in reminderEvenings) due("Restavfall", "Matavfall", moved = true) else Outcome.NothingDue, o)
            day = day.plusDays(1)
        }
        // The UI gets the corrected date, never a past one.
        val ui = parseBins(raw.replace("2026-12-09", "2026-12-21"), bundled, d("2026-12-21"))
        assertEquals("2026-12-21", ui[0].next) // Wed 23 -> Mon 21
        assertTrue(ui[0].moved)
        // Not weekly: don't guess the following pickup.
        val surte = parseBins(sample("schedule_exempelvagen_6_surte.json"), bundled, d("2026-12-21"))
        assertEquals("2026-12-20", surte.first { it.type == "Matavfall" }.next)
    }

    @Test fun lateRunsUseIntendedDateAndSkipPastPickups() {
        val bins = parseBins(sample("schedule_exempelvagen_1_alvangen.json"), bundled)
        // Delayed run for the 9 Dec evening after midnight still checks pickups on the 10th.
        assertEquals(due("Restavfall", "Matavfall", today = true), reminderFor(bins, d("2026-12-09"), at("2026-12-10", 1)))
        assertEquals(due("Restavfall", "Matavfall", today = true), reminderFor(bins, d("2026-12-09"), at("2026-12-10", 5, 59)))
        assertEquals(due("Restavfall", "Matavfall"), reminderFor(bins, d("2026-12-09"), at("2026-12-09", 23, 59)))
        assertEquals(Outcome.TooLate, reminderFor(bins, d("2026-12-09"), at("2026-12-10", 6)))
        // 05:30 UTC is 06:30 in Stockholm: the device zone doesn't matter.
        assertEquals(Outcome.TooLate, reminderFor(bins, d("2026-12-09"), at("2026-12-10", 5, 30, ZoneId.of("UTC"))))
    }

    @Test fun nextRunFresh() {
        val at19 = LocalTime.of(19, 0)
        assertEquals(d("2026-12-09") to Duration.ofHours(1), nextRun(at("2026-12-09", 18), at19))
        assertEquals(d("2026-12-10") to Duration.ofHours(23), nextRun(at("2026-12-09", 20), at19))
        assertEquals(d("2026-12-10") to Duration.ofHours(24), nextRun(at("2026-12-09", 19), at19))
        // Phone set to New York: 12:00 there is 18:00 in Stockholm.
        assertEquals(d("2026-12-09") to Duration.ofHours(1), nextRun(at("2026-12-09", 12, zone = ZoneId.of("America/New_York")), at19))
    }

    @Test fun nextRunAcrossDst() {
        val at19 = LocalTime.of(19, 0)
        // Spring forward: last Sunday of March (2026-03-29, 2027-03-28) has 23 hours.
        assertEquals(d("2026-03-29") to Duration.ofHours(22), nextRun(at("2026-03-28", 20), at19))
        assertEquals(d("2027-03-28") to Duration.ofHours(22), nextRun(at("2027-03-27", 20), at19))
        assertEquals(d("2027-03-28") to Duration.ofHours(23), nextRun(at("2027-03-27", 19), at19, after = d("2027-03-27")))
        // Fall back: last Sunday of October (2026-10-25, 2027-10-31) has 25 hours.
        assertEquals(d("2026-10-25") to Duration.ofHours(24), nextRun(at("2026-10-24", 20), at19))
        assertEquals(d("2026-10-25") to Duration.ofHours(25), nextRun(at("2026-10-24", 19), at19, after = d("2026-10-24")))
        assertEquals(d("2027-10-31") to Duration.ofHours(25), nextRun(at("2027-10-30", 19), at19, after = d("2027-10-30")))
    }

    @Test fun nextRunAfterLateRun() {
        val at19 = LocalTime.of(19, 0)
        // Worker for the 9th ran after midnight: the next run is still the evening of the 10th.
        assertEquals(d("2026-12-10") to Duration.ofHours(18), nextRun(at("2026-12-10", 1), at19, after = d("2026-12-09")))
        // Ran so late the next evening already passed: run for the 10th right away instead of skipping it.
        assertEquals(d("2026-12-10") to Duration.ZERO, nextRun(at("2026-12-10", 21), at19, after = d("2026-12-09")))
    }
}
