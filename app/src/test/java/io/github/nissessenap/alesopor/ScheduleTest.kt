package io.github.nissessenap.alesopor

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleTest {
    private fun sample(name: String) = File("../docs/api-samples/$name").readText()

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
    }

    @Test fun dueTomorrow() {
        val bins = parseBins(sample("schedule_exempelvagen_1_alvangen.json"))
        assertEquals("Imorgon hämtas: Restavfall, Matavfall", dueTomorrowText(bins, LocalDate.of(2026, 12, 9)))
        assertEquals("Imorgon hämtas: Plast,Papp, Glas", dueTomorrowText(bins, LocalDate.of(2026, 12, 16)))
        assertNull(dueTomorrowText(bins, LocalDate.of(2026, 12, 10)))
    }

    @Test fun nonDateValuesAndErrors() {
        val bins = parseBins(sample("schedule_exempelgarden_1_nodinge_8types_slam.json"))
        assertEquals("Jan 2027", bins.first { it.type == "Slam" }.next)
        assertEquals("1 st 2,5 kbm brunn", bins.first { it.type == "Slam" }.size)
        assertEquals(emptyList<Bin>(), parseBins(sample("schedule_unknown_id_empty.json")))
        assertThrows(JSONException::class.java) { parseBins(sample("schedule_no_id_error500.html")) }
    }

    @Test fun holidayMoves() {
        // Surte: Matavfall + Restavfall ordinary Mon 2026-12-21 -> Sun 20 Dec -> remind Sat 19 Dec evening.
        val surte = parseBins(sample("schedule_exempelvagen_6_surte.json"))
        val mat = surte.first { it.type == "Matavfall" }
        assertEquals("2026-12-20", mat.next)
        assertTrue(mat.moved)
        assertEquals(
            "Imorgon hämtas: Matavfall, Restavfall (flyttad, helgdag – låt kärlet stå kvar tills det tömts)",
            dueTomorrowText(surte, LocalDate.of(2026, 12, 19)),
        )
        assertNull(dueTomorrowText(surte, LocalDate.of(2026, 12, 20)))
        // Exempelgården: Färgat Glas 2027-01-01 (nyårsdagen) -> Wed 30 Dec.
        val villa = parseBins(sample("schedule_exempelgarden_1_nodinge_8types_slam.json"))
        assertEquals("2026-12-30", villa.first { it.type == "Färgat Glas" }.next)
        assertNull(dueTomorrowText(villa, LocalDate.of(2026, 12, 31)))
    }

    @Test fun delayHandlesDst() {
        val z = ZoneId.of("Europe/Stockholm")
        val at19 = LocalTime.of(19, 0)
        assertEquals(Duration.ofHours(1), delayUntil(ZonedDateTime.of(2026, 12, 9, 18, 0, 0, 0, z), at19))
        assertEquals(Duration.ofHours(23), delayUntil(ZonedDateTime.of(2026, 12, 9, 20, 0, 0, 0, z), at19))
        // 2027-03-28 is the spring-forward day: 20:00 Sat -> 19:00 Sun is only 22h.
        assertEquals(Duration.ofHours(22), delayUntil(ZonedDateTime.of(2027, 3, 27, 20, 0, 0, 0, z), at19))
    }
}
