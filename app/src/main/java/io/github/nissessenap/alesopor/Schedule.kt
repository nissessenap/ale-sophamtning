package io.github.nissessenap.alesopor

import org.json.JSONObject
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException

// Pure logic: no Android imports beyond org.json (and R ids), so it runs in plain JUnit.

/** All date maths is Swedish time, so a phone abroad still reminds for the bins at home. */
val STOCKHOLM: ZoneId = ZoneId.of("Europe/Stockholm")

/** Bins must be out by 06:00 on pickup day; after that a reminder is pointless. */
private val PICKUP_DEADLINE: LocalTime = LocalTime.of(6, 0)

/**
 * [next] is already holiday-shifted when [moved] is true. [unverifiedHoliday]: the pickup week has a red day
 * but no published override covers this date, so it may move earlier.
 */
data class Bin(
    val type: String,
    val next: String,
    val frequency: String,
    val size: String,
    val moved: Boolean = false,
    val unverifiedHoliday: Boolean = false,
) {
    /** null for month-only values like "Jan 2027" (yearly slam): such bins are never due. */
    val date: LocalDate? get() = isoDate(next)
}

data class Reminder(val wasteTypes: List<String>, val moved: Boolean, val unverifiedHoliday: Boolean)

sealed interface Outcome {
    /** The saved address returned zero services: ask the user to search again ("adressen hittades inte"). */
    data object AddressNotFound : Outcome
    data object NothingDue : Outcome
    /** The run was so late that tomorrow's pickup has already started. */
    data object TooLate : Outcome
    data class Due(val reminder: Reminder) : Outcome
}

private fun isoDate(s: String): LocalDate? = try { LocalDate.parse(s) } catch (_: DateTimeParseException) { null }

/** "Exempelvägen 1, Älvängen (9000000001)" hits from SearchAdress. */
fun parseBuildings(json: String): List<String> {
    val arr = JSONObject(json).optJSONArray("Buildings") ?: return emptyList()
    return List(arr.length()) { arr.getString(it) }
}

/** The server only reads the "(ID)" part of the address. */
fun buildingId(address: String): String? = Regex("""\((\d+)\)\s*$""").find(address)?.groupValues?.get(1)

/**
 * Throws JSONException on non-JSON (e.g. the HTML 500 page); callers catch.
 * The API is NOT holiday-adjusted (docs/HOLIDAYS.md), so [moves] (from holidays.json) is applied here.
 */
fun parseBins(json: String, moves: Map<LocalDate, LocalDate> = emptyMap()): List<Bin> {
    val arr = JSONObject(json).optJSONArray("RhServices") ?: return emptyList()
    return List(arr.length()) { i ->
        val s = arr.getJSONObject(i)
        val bt = s.optJSONObject("BinType")
        val size = if (bt == null) "" else
            "${num(s.optDouble("NumberOfBins", 1.0))} st ${num(bt.optDouble("Size"))} ${bt.optString("Unit")} " +
                bt.optString("ContainerType").lowercase()
        // "YYYY-MM-DD" normally, "Jan 2027" for yearly slam (kept as text, never due).
        val raw = s.optString("NextWastePickup")
        val rawDate = isoDate(raw)
        val movedTo = rawDate?.let(moves::get)
        Bin(
            type = s.optString("WasteType"),
            next = movedTo?.toString() ?: raw,
            frequency = s.optString("WastePickupFrequency").trim(),
            size = size.trim(),
            moved = movedTo != null,
            unverifiedHoliday = movedTo == null && rawDate != null && isHolidayWeek(rawDate),
        )
    }
}

private fun num(d: Double) = if (d.isNaN()) "?" else if (d % 1.0 == 0.0) d.toLong().toString() else d.toString().replace('.', ',')

/**
 * What to remind about on the evening of [remindDate] (pickups the day after), evaluated at [now].
 * Unverified holiday bins are also reminded one evening earlier, because Ale moves holiday weeks earlier.
 */
fun reminderFor(bins: List<Bin>, remindDate: LocalDate, now: ZonedDateTime): Outcome {
    if (bins.isEmpty()) return Outcome.AddressNotFound
    val tomorrow = remindDate.plusDays(1)
    if (!now.isBefore(ZonedDateTime.of(tomorrow, PICKUP_DEADLINE, STOCKHOLM))) return Outcome.TooLate
    val due = bins.filter { it.date == tomorrow || (it.unverifiedHoliday && it.date == tomorrow.plusDays(1)) }
    if (due.isEmpty()) return Outcome.NothingDue
    return Outcome.Due(Reminder(due.map { it.type }.distinct(), due.any { it.moved }, due.any { it.unverifiedHoliday }))
}

/**
 * Notification text. [str] resolves a string resource with one argument (the waste types), e.g.
 * `localized(ctx)::getString`; strings without a placeholder ignore it. Kept free of Context so it's unit-testable.
 */
fun reminderText(r: Reminder, str: (id: Int, arg: String) -> String): String {
    val types = r.wasteTypes.joinToString(", ")
    // ponytail: one wording for "maybe tomorrow, maybe the day after" instead of splitting the list by day.
    if (r.unverifiedHoliday) return str(R.string.notif_soon, types) + " " + str(R.string.notif_unverified_holiday, types)
    return str(R.string.notif_tomorrow, types) + if (r.moved) " " + str(R.string.notif_moved_hint, types) else ""
}

/**
 * Next daily check: the evening (date) it is for and the delay until [time] that evening in Stockholm.
 * Fresh schedule: the next [time] strictly after [now]. After a run for [after]: the evening after it,
 * immediately if that is already past, so a late run never skips an evening.
 */
fun nextRun(now: ZonedDateTime, time: LocalTime, after: LocalDate? = null): Pair<LocalDate, Duration> {
    val local = now.withZoneSameInstant(STOCKHOLM)
    val date = after?.plusDays(1) ?: if (local.toLocalTime() < time) local.toLocalDate() else local.toLocalDate().plusDays(1)
    return date to Duration.between(now, ZonedDateTime.of(date, time, STOCKHOLM)).coerceAtLeast(Duration.ZERO)
}
