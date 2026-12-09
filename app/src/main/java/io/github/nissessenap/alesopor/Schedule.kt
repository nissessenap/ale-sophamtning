package io.github.nissessenap.alesopor

import org.json.JSONObject
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

// Pure logic: no Android imports beyond org.json, so it runs in plain JUnit.

/** [next] is already holiday-shifted when [moved] is true. */
data class Bin(val type: String, val next: String, val frequency: String, val size: String, val moved: Boolean = false)

// ponytail: hardcoded jul 2026; replace with remote override JSON in real impl.
// The API is NOT holiday-adjusted (docs/HOLIDAYS.md). Ale moves the whole v52/v53 week one day earlier;
// where the notice says "X eller Y" we use X (bin must be out by 06:00 on the first day).
val HOLIDAY_MOVES: Map<String, String> = mapOf(
    "2026-12-21" to "2026-12-20", "2026-12-22" to "2026-12-20", "2026-12-23" to "2026-12-21",
    "2026-12-24" to "2026-12-22", "2026-12-25" to "2026-12-23",
    "2026-12-28" to "2026-12-27", "2026-12-29" to "2026-12-27", "2026-12-30" to "2026-12-28",
    "2026-12-31" to "2026-12-29", "2027-01-01" to "2026-12-30",
)

/** "Exempelvägen 1, Älvängen (9000000001)" hits from SearchAdress. */
fun parseBuildings(json: String): List<String> {
    val arr = JSONObject(json).optJSONArray("Buildings") ?: return emptyList()
    return List(arr.length()) { arr.getString(it) }
}

/** The server only reads the "(ID)" part of the address. */
fun buildingId(address: String): String? = Regex("""\((\d+)\)\s*$""").find(address)?.groupValues?.get(1)

/** Throws JSONException on non-JSON (e.g. the HTML 500 page); callers catch. */
fun parseBins(json: String): List<Bin> {
    val arr = JSONObject(json).optJSONArray("RhServices") ?: return emptyList()
    return List(arr.length()) { i ->
        val s = arr.getJSONObject(i)
        val bt = s.optJSONObject("BinType")
        val size = if (bt == null) "" else
            "${num(s.optDouble("NumberOfBins", 1.0))} st ${num(bt.optDouble("Size"))} ${bt.optString("Unit")} " +
                bt.optString("ContainerType").lowercase()
        // "YYYY-MM-DD" normally, "Jan 2027" for yearly slam. Kept as text; only exact ISO dates ever match.
        val raw = s.optString("NextWastePickup")
        Bin(
            type = s.optString("WasteType"),
            next = HOLIDAY_MOVES[raw] ?: raw,
            moved = raw in HOLIDAY_MOVES,
            frequency = s.optString("WastePickupFrequency").trim(),
            size = size.trim(),
        )
    }
}

private fun num(d: Double) = if (d.isNaN()) "?" else if (d % 1.0 == 0.0) d.toLong().toString() else d.toString().replace('.', ',')

fun dueTomorrow(bins: List<Bin>, today: LocalDate): List<Bin> {
    val tomorrow = today.plusDays(1).toString()
    return bins.filter { it.next == tomorrow }
}

/** Notification text, or null if nothing is due tomorrow. */
fun dueTomorrowText(bins: List<Bin>, today: LocalDate): String? {
    val due = dueTomorrow(bins, today).ifEmpty { return null }
    val note = if (due.any { it.moved }) " (flyttad, helgdag – låt kärlet stå kvar tills det tömts)" else ""
    return due.joinToString(", ", prefix = "Imorgon hämtas: ") { it.type } + note
}

/** Time until the next HH:MM strictly after now (zone-aware, so DST is handled). */
fun delayUntil(now: ZonedDateTime, time: LocalTime): Duration {
    var at = now.with(time).withSecond(0).withNano(0)
    if (!at.isAfter(now)) at = at.plusDays(1)
    return Duration.between(now, at)
}
