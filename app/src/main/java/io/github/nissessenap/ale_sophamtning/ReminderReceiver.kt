package io.github.nissessenap.ale_sophamtning

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

// Delivery (docs/HOLIDAYS.md §5): an inexact allow-while-idle alarm at the reminder time evaluates the cached
// schedule. WorkManager only fetches (PickupWorker), because Doze can hold a job for hours.

/**
 * The evening the next alarm is for, and when to fire it. [last] is the last evening already handled.
 * A missed evening (phone off at reminder time) fires immediately, once; [reminderFor] then decides whether
 * it's too late. Never two alarms for one evening, even when the time is moved later. Nothing handled yet
 * ([last] null) counts as a missed evening, so setting up at 20:30 still reminds about tomorrow.
 */
fun nextAlarm(now: ZonedDateTime, time: LocalTime, last: LocalDate?): Pair<LocalDate, ZonedDateTime> {
    val local = now.withZoneSameInstant(STOCKHOLM)
    val fresh = if (local.toLocalTime() < time) local.toLocalDate() else local.toLocalDate().plusDays(1)
    val date = when {
        last == null -> fresh.minusDays(1)
        last >= fresh -> fresh.plusDays(1)
        else -> maxOf(last.plusDays(1), fresh.minusDays(1))
    }
    val at = ZonedDateTime.of(date, time, STOCKHOLM)
    return date to if (at.isAfter(now)) at else now
}

/** The daily fetch may run in a [FETCH_FLEX] window that closes [FETCH_LEAD] before the reminder (14:00–16:00 for 19:00). */
val FETCH_FLEX: Duration = Duration.ofHours(2)
private val FETCH_LEAD = Duration.ofHours(3)

/**
 * Initial delay for the 24h periodic fetch. WorkManager runs a flex periodic job's first time at
 * enqueue + delay + (24h - flex), so this lines that up with the next window opening in Stockholm.
 */
fun dailyFetchDelay(now: ZonedDateTime, time: LocalTime): Duration {
    val earliest = now.plus(Duration.ofHours(24).minus(FETCH_FLEX))
    val opens = time.minus(FETCH_LEAD).minus(FETCH_FLEX)
    val day = earliest.withZoneSameInstant(STOCKHOLM).toLocalDate()
    val start = ZonedDateTime.of(day, opens, STOCKHOLM).let {
        if (it.isBefore(earliest)) ZonedDateTime.of(day.plusDays(1), opens, STOCKHOLM) else it
    }
    return Duration.between(earliest, start)
}

/** Cache older than this: kick a fetch from the alarm. */
fun needsRefetch(fetchedAt: Instant?, now: Instant) = fetchedAt == null || Duration.between(fetchedAt, now) > Duration.ofHours(20)

/** Cache older than this (or none): tell the user we couldn't check. */
fun isStale(fetchedAt: Instant?, now: Instant) = fetchedAt == null || Duration.between(fetchedAt, now) > Duration.ofHours(48)

/**
 * Notification text, or null to stay quiet. [outcome] is null without a cache. A [stale] check is never silent;
 * [force] ("Testa notis nu") always posts.
 */
fun reminderMessage(outcome: Outcome?, stale: Boolean, force: Boolean, str: (id: Int, arg: String) -> String): String? {
    val failed = str(R.string.notif_check_failed, "")
    return when (outcome) {
        is Outcome.Due -> reminderText(outcome.reminder, str) + if (stale) "\n$failed" else ""
        // ponytail: nags every evening until the user searches again; better than silently never reminding.
        Outcome.AddressNotFound -> str(R.string.address_not_found, "")
        null, Outcome.NothingDue, Outcome.TooLate -> when {
            stale -> failed
            force -> str(R.string.notif_nothing_tomorrow, "")
            else -> null
        }
    }
}

/** Evaluate [remindDate] from the cache and post. Reads only local data: no network on the notify path. */
fun deliver(ctx: Context, remindDate: LocalDate, force: Boolean, fetchFailed: Boolean = false) {
    val now = ZonedDateTime.now(STOCKHOLM)
    val fetchedAt = fetchedAt(ctx)
    val outcome = cachedBins(ctx, from = remindDate.plusDays(1))?.let { reminderFor(it, remindDate, now) }
    val res = localized(ctx) // in-app language, not only the system one
    reminderMessage(outcome, fetchFailed || isStale(fetchedAt, now.toInstant()), force) { id, arg -> res.getString(id, arg) }
        ?.let { notify(ctx, it) }
    if (needsRefetch(fetchedAt, now.toInstant())) fetchSoon(ctx)
}

private const val ACTION_REMIND = "io.github.nissessenap.ale_sophamtning.REMIND"
private const val KEY_DATE = "remindDate"

/** (Re-)arm the one pending alarm. Idempotent: call it whenever anything changes. */
fun armAlarm(ctx: Context) {
    if (!prefs(ctx).contains("address")) return // a stale alarm then finds no address and stops
    val last = prefs(ctx).getString("lastEvening", null)?.let(LocalDate::parse)
    val (date, at) = nextAlarm(ZonedDateTime.now(STOCKHOLM), notifyTime(ctx), last)
    val intent = Intent(ctx, ReminderReceiver::class.java).setAction(ACTION_REMIND).putExtra(KEY_DATE, date.toString())
    val pi = PendingIntent.getBroadcast(ctx, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    // Inexact: on Android 12+ it fires within an hour of [at], even in Doze. No exact-alarm permission needed.
    ctx.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toInstant().toEpochMilli(), pi)
}

/** The reminder alarm, plus re-arming after boot, app update and clock/time zone changes (alarms don't survive those). */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == ACTION_REMIND && prefs(ctx).contains("address")) {
            val date = intent.getStringExtra(KEY_DATE)?.let(LocalDate::parse) ?: LocalDate.now(STOCKHOLM)
            val firstEver = !prefs(ctx).contains("lastEvening")
            // First alarm right after setup with no cache yet (offline): the app already shows the error.
            if (firstEver && fetchedAt(ctx) == null) {
                fetchSoon(ctx)
            } // ponytail: synchronous; a small file read and parse, well within onReceive's budget.
            // runCatching: a bug in deliver must not stop the re-arm below, or reminders stop for good.
            else {
                runCatching { deliver(ctx, date, force = false) }
            }
            prefs(ctx).edit(commit = true) { putString("lastEvening", date.toString()) }
        }
        armAlarm(ctx)
    }
}
