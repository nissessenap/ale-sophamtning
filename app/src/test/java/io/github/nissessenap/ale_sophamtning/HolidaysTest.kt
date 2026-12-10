package io.github.nissessenap.ale_sophamtning

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class HolidaysTest {
    private fun d(s: String) = LocalDate.parse(s)

    /** Structure only: the holidays bot changes the contents. */
    @Test fun parsesBundledAsset() {
        val h = parseHolidays(File("src/main/assets/holidays.json").readText())
        assertTrue(h.updated >= d("2026-12-02"))
        assertTrue(h.moves.isNotEmpty())
        assertEquals(h.moves, mergeHolidays(h)) // no move dropped as a >7 day typo
    }

    @Test fun rejectsGarbage() {
        assertThrows(JSONException::class.java) { parseHolidays("<html>404</html>") }
        assertThrows(Exception::class.java) { parseHolidays("""{"updated":"2026-12-02","moves":{"bad":"2026-12-20"}}""") }
        assertThrows(Exception::class.java) { parseHolidays("""{"moves":{}}""") }
    }

    @Test fun mergeNewerWinsAndKeepsBoth() {
        val bundled =
            Holidays(d("2026-12-02"), mapOf(d("2026-12-21") to d("2026-12-20"), d("2026-12-22") to d("2026-12-20")))
        val cache =
            Holidays(d("2027-03-01"), mapOf(d("2026-12-22") to d("2026-12-21"), d("2027-03-29") to d("2027-03-28")))
        val expected =
            mapOf(d("2026-12-21") to d("2026-12-20"), d("2026-12-22") to d("2026-12-21"), d("2027-03-29") to d("2027-03-28"))
        assertEquals(expected, mergeHolidays(cache, bundled))
        assertEquals(expected, mergeHolidays(bundled, cache))
        // A stale cache from before an app update must not override newer bundled data.
        assertEquals(d("2026-12-20"), mergeHolidays(bundled.copy(updated = d("2027-04-01")), cache)[d("2026-12-22")])
        assertEquals(bundled.moves, mergeHolidays(null, bundled))
    }

    @Test fun mergeTiePrefersFirstSource() {
        // Callers pass the bundled asset first: on equal `updated` it wins over the cache.
        val bundled = Holidays(d("2026-12-02"), mapOf(d("2026-12-22") to d("2026-12-20")))
        val cache = Holidays(d("2026-12-02"), mapOf(d("2026-12-22") to d("2026-12-21")))
        assertEquals(d("2026-12-20"), mergeHolidays(bundled, cache)[d("2026-12-22")])
    }

    @Test fun mergeDropsImplausibleMoves() {
        val h = Holidays(
            d("2026-12-02"),
            mapOf(
                d("2026-12-21") to d("2026-12-14"), // 7 days: kept
                d("2026-12-22") to d("2026-12-14"), // 8 days: typo
                d("2026-12-23") to d("2027-12-21"), // wrong year
            )
        )
        assertEquals(mapOf(d("2026-12-21") to d("2026-12-14")), mergeHolidays(h))
        // A bad entry in a newer source doesn't wipe a good older one.
        val older = Holidays(d("2026-12-01"), mapOf(d("2026-12-22") to d("2026-12-20")))
        assertEquals(d("2026-12-20"), mergeHolidays(older, h)[d("2026-12-22")])
    }

    @Test fun easterSunday() {
        assertEquals(d("2026-04-05"), easter(2026))
        assertEquals(d("2027-03-28"), easter(2027))
        assertEquals(d("2025-04-20"), easter(2025))
        assertEquals(d("2038-04-25"), easter(2038)) // latest possible date
    }

    @Test fun redDays2026() {
        val expected = listOf(
            "2026-01-01", "2026-01-06", "2026-04-03", "2026-04-05", "2026-04-06", "2026-05-01", "2026-05-14",
            "2026-05-24", "2026-06-06", "2026-06-19", "2026-06-20", "2026-10-31", "2026-12-24", "2026-12-25",
            "2026-12-26", "2026-12-31",
        ).map(::d).toSet()
        assertEquals(expected, redDays(2026))
    }

    @Test fun redDays2027() {
        val expected = listOf(
            "2027-01-01", "2027-01-06", "2027-03-26", "2027-03-28", "2027-03-29", "2027-05-01", "2027-05-06",
            "2027-05-16", "2027-06-06", "2027-06-25", "2027-06-26", "2027-11-06", "2027-12-24", "2027-12-25",
            "2027-12-26", "2027-12-31",
        ).map(::d).toSet()
        assertEquals(expected, redDays(2027))
    }

    @Test fun holidayWeek() {
        assertTrue(isHolidayWeek(d("2026-12-21"))) // jul week; Monday 21 Dec itself is a workday
        assertTrue(isHolidayWeek(d("2026-12-28"))) // 2026-W53 contains 2027-01-01 (crosses the year)
        assertTrue(isHolidayWeek(d("2027-03-29"))) // annandag påsk
        assertTrue(isHolidayWeek(d("2027-05-03"))) // Kristi himmelsfärd Thu 6 May
        assertTrue(isHolidayWeek(d("2027-06-21"))) // midsommarafton Fri 25 Jun
        assertFalse(isHolidayWeek(d("2026-12-10")))
        assertFalse(isHolidayWeek(d("2027-04-30"))) // 1 May 2027 is a Saturday: weekday pickups unaffected
        assertFalse(isHolidayWeek(d("2026-10-30"))) // alla helgons is always a Saturday
    }
}
