package io.github.nissessenap.alesopor

import org.json.JSONObject
import java.time.DayOfWeek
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
 * [next] is already holiday-shifted when [moved] is true (and, for weekly bins, past moved dates are skipped). [unverifiedHoliday]: the pickup week has a red day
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

/**
 * [certain]: due tomorrow. [unverified]: in a holiday week without a published move, due within the next 3 days.
 * [today]: the run is after midnight, so "tomorrow" is already today.
 */
data class Reminder(val certain: List<String>, val unverified: List<String>, val moved: Boolean, val today: Boolean = false)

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

private val DAY_ABBR = listOf("mån", "tis", "ons", "tor", "fre", "lör", "sön")

/** Weekdays named in a frequency text: "Varje vecka, mån ons fre", "Torsdag jämn vecka, helår.". */
fun pickupDays(frequency: String): Set<DayOfWeek> =
    frequency.lowercase().split(Regex("""[^\p{L}]+""")).mapNotNull { w ->
        DAY_ABBR.indexOfFirst { w == it || (w.startsWith(it) && w.endsWith("dag")) }.takeIf { it >= 0 }?.let { DayOfWeek.of(it + 1) }
    }.toSet()

/**
 * The API returns the next ORIGINAL date, still after its holiday-moved date has passed. For weekly bins, step to
 * the next original on the same weekdays whose (moved) date is >= [from].
 */
private fun nextOriginal(api: LocalDate, frequency: String, moves: Map<LocalDate, LocalDate>, from: LocalDate): LocalDate {
    if ((moves[api] ?: return api) >= from) return api
    // ponytail: jämn/udda/var 4:e aren't guessed (W53->W1 unknown, docs/HOLIDAYS.md §5), so for 1–2 days after a
    // moved pickup such bins still show the past moved date. Reminders never fire for past dates.
    if (!frequency.lowercase().startsWith("varje vecka")) return api
    val days = pickupDays(frequency)
    return (1L..14L).map(api::plusDays).firstOrNull { it.dayOfWeek in days && (moves[it] ?: it) >= from } ?: api
}

/**
 * Throws JSONException on non-JSON (e.g. the HTML 500 page) or a missing "RhServices"; callers catch.
 * Only an explicit empty list means the address is gone.
 * The API is NOT holiday-adjusted (docs/HOLIDAYS.md), so [moves] (from holidays.json) is applied here.
 * [from]: earliest date that still counts as "next" (today for the UI, tomorrow for an evening reminder).
 */
fun parseBins(json: String, moves: Map<LocalDate, LocalDate> = emptyMap(), from: LocalDate = LocalDate.now(STOCKHOLM)): List<Bin> {
    val arr = JSONObject(json).getJSONArray("RhServices")
    return List(arr.length()) { i ->
        val s = arr.getJSONObject(i)
        val bt = s.optJSONObject("BinType")
        val size = if (bt == null) "" else
            "${num(s.optDouble("NumberOfBins", 1.0))} st ${num(bt.optDouble("Size"))} ${bt.optString("Unit")} " +
                bt.optString("ContainerType").lowercase()
        // "YYYY-MM-DD" normally, "Jan 2027" for yearly slam (kept as text, never due).
        val raw = s.optString("NextWastePickup")
        val frequency = s.optString("WastePickupFrequency").trim()
        val original = isoDate(raw)?.let { nextOriginal(it, frequency, moves, from) }
        val movedTo = original?.let(moves::get)
        Bin(
            type = s.optString("WasteType"),
            next = (movedTo ?: original)?.toString() ?: raw,
            frequency = frequency,
            size = size.trim(),
            moved = movedTo != null,
            unverifiedHoliday = movedTo == null && original != null && isHolidayWeek(original),
        )
    }
}

private fun num(d: Double) = if (d.isNaN()) "?" else if (d % 1.0 == 0.0) d.toLong().toString() else d.toString().replace('.', ',')

/**
 * What to remind about on the evening of [remindDate] (pickups the day after), evaluated at [now].
 * Unverified holiday bins are also reminded up to two evenings earlier: Ale moves holiday-week pickups earlier,
 * Tue–Fri by up to 2 days (jul 2026).
 */
fun reminderFor(bins: List<Bin>, remindDate: LocalDate, now: ZonedDateTime): Outcome {
    if (bins.isEmpty()) return Outcome.AddressNotFound
    val tomorrow = remindDate.plusDays(1)
    if (!now.isBefore(ZonedDateTime.of(tomorrow, PICKUP_DEADLINE, STOCKHOLM))) return Outcome.TooLate
    val due = bins.filter { b -> b.date.let { it == tomorrow || (b.unverifiedHoliday && it != null && it in tomorrow..tomorrow.plusDays(2)) } }
    if (due.isEmpty()) return Outcome.NothingDue
    val (unverified, certain) = due.partition { it.unverifiedHoliday }
    val today = !now.isBefore(tomorrow.atStartOfDay(STOCKHOLM))
    return Outcome.Due(Reminder(certain.map { it.type }.distinct(), unverified.map { it.type }.distinct(), due.any { it.moved }, today))
}

/**
 * Notification text: one line for certain pickups, one for unverified ones. [str] resolves a string resource with
 * one argument (the waste types), e.g. `localized(ctx)::getString`; strings without a placeholder ignore it.
 * Kept free of Context so it's unit-testable.
 */
fun reminderText(r: Reminder, str: (id: Int, arg: String) -> String): String {
    // "Plast,Papp" is one two-compartment bin: its comma must not read as a list separator.
    fun join(types: List<String>) = types.joinToString(", ") { it.replace(Regex("""\s*,\s*"""), " & ") }
    val certain = if (r.certain.isEmpty()) null else
        str(if (r.today) R.string.notif_today else R.string.notif_tomorrow, join(r.certain)) +
            if (r.moved) " " + str(R.string.notif_moved_hint, "") else ""
    // ponytail: one wording for "maybe tomorrow, maybe in two days" instead of splitting the list by day.
    val soon = if (r.unverified.isEmpty()) null else
        str(R.string.notif_soon, join(r.unverified)) + " " + str(R.string.notif_unverified_holiday, "")
    return listOfNotNull(certain, soon).joinToString("\n")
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
