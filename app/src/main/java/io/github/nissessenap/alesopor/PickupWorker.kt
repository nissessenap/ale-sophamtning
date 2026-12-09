package io.github.nissessenap.alesopor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

fun prefs(ctx: Context) = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
fun notifyTime(ctx: Context) = prefs(ctx).run { LocalTime.of(getInt("hour", 19), getInt("minute", 0)) }

object Api {
    private const val BASE = "https://edp.ale.se/FutureWeb/SimpleWastePickup/"

    // Apostrophes give HTTP 500 on the server, so strip them.
    suspend fun search(q: String) = parseBuildings(
        http(BASE + "SearchAdress", JSONObject().put("searchText", q.replace("'", "")).toString())
    )

    /** Pass [moves] from [loadMoves] to get holiday-shifted dates. An empty list means the address is gone. */
    suspend fun schedule(address: String, moves: Map<LocalDate, LocalDate> = emptyMap()): List<Bin> {
        val id = buildingId(address) ?: throw IOException("Inget ID i adressen")
        return parseBins(http(BASE + "GetWastePickupSchedule?address=" + URLEncoder.encode("($id)", "UTF-8")), moves)
    }
}

/** Ale's errors come back as HTTP 500 + an HTML "Runtime Error" page, never JSON, hence [requireJson]. */
private suspend fun http(url: String, postBody: String? = null, requireJson: Boolean = true): String = withContext(Dispatchers.IO) {
    val c = URL(url).openConnection() as HttpURLConnection
    try {
        c.connectTimeout = 15_000
        c.readTimeout = 15_000
        if (postBody != null) {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(postBody.toByteArray()) }
        }
        if (c.responseCode != 200 || (requireJson && c.contentType?.contains("json") != true)) {
            throw IOException("HTTP ${c.responseCode} ${c.contentType}")
        }
        c.inputStream.bufferedReader().use { it.readText() }
    } finally {
        c.disconnect()
    }
}

private const val HOLIDAYS_URL = "https://raw.githubusercontent.com/NissesSenap/ale-sophamtning/main/app/src/main/assets/holidays.json"

/**
 * Holiday moves: fetch the remote copy (cached in filesDir on success), merged with the bundled asset.
 * Never throws: a failed fetch falls back to cache, then the bundled asset.
 */
suspend fun loadMoves(ctx: Context): Map<LocalDate, LocalDate> = withContext(Dispatchers.IO) {
    val cache = File(ctx.filesDir, "holidays.json")
    try {
        val text = http(HOLIDAYS_URL, requireJson = false) // raw.githubusercontent serves text/plain
        parseHolidays(text) // validate before caching
        val tmp = File(ctx.filesDir, "holidays.json.tmp")
        tmp.writeText(text)
        tmp.renameTo(cache)
    } catch (_: Exception) { // ponytail: repo is private for now, so this 404s; that's expected
    }
    val bundled = runCatching { parseHolidays(ctx.assets.open("holidays.json").bufferedReader().use { it.readText() }) }.getOrNull()
    val cached = runCatching { parseHolidays(cache.readText()) }.getOrNull()
    mergeHolidays(bundled, cached)
}

private const val KEY_DATE = "remindDate"

/**
 * Enqueue the next daily check. KEEP on app start (REPLACE would cancel an evening run still waiting for
 * network), REPLACE when the time or address changes, APPEND_OR_REPLACE from inside the worker so it doesn't
 * cancel itself. The evening it is for travels as input data, so a delayed run or retry checks the right day.
 */
fun scheduleDaily(ctx: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE, after: LocalDate? = null) {
    val (date, delay) = nextRun(ZonedDateTime.now(STOCKHOLM), notifyTime(ctx), after)
    val req = OneTimeWorkRequestBuilder<PickupWorker>()
        .setInitialDelay(delay.toMillis(), TimeUnit.MILLISECONDS)
        .setInputData(workDataOf(KEY_DATE to date.toString()))
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .build()
    WorkManager.getInstance(ctx).enqueueUniqueWork("daily", policy, req)
}

/**
 * Fetch and notify about pickups the day after [remindDate]. With force=true always posts (for "Testa notis nu").
 * Returns null on fetch error, else the [Outcome] (AddressNotFound when the saved address has no bins).
 */
suspend fun check(ctx: Context, force: Boolean, remindDate: LocalDate = LocalDate.now(STOCKHOLM)): Outcome? {
    val address = prefs(ctx).getString("address", null) ?: return Outcome.NothingDue
    val res = localized(ctx) // in-app language, not only the system one
    val bins = try {
        Api.schedule(address, loadMoves(ctx))
    } catch (e: Exception) {
        if (force) notify(ctx, "${res.getString(R.string.schedule_failed)}: ${e.message}")
        return null
    }
    val outcome = reminderFor(bins, remindDate, ZonedDateTime.now(STOCKHOLM))
    when (outcome) {
        is Outcome.Due -> notify(ctx, reminderText(outcome.reminder) { id, arg -> res.getString(id, arg) })
        // ponytail: nags every evening until the user searches again; better than silently never reminding.
        Outcome.AddressNotFound -> notify(ctx, res.getString(R.string.address_not_found))
        Outcome.NothingDue, Outcome.TooLate -> if (force) notify(ctx, res.getString(R.string.notif_nothing_tomorrow))
    }
    return outcome
}

fun notify(ctx: Context, text: String) {
    val res = localized(ctx)
    val nm = NotificationManagerCompat.from(ctx)
    nm.createNotificationChannel(NotificationChannel("pickup", res.getString(R.string.notif_channel_name), NotificationManager.IMPORTANCE_DEFAULT))
    if (!nm.areNotificationsEnabled()) return
    val tap = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    val n = NotificationCompat.Builder(ctx, "pickup")
        .setSmallIcon(R.drawable.ic_launcher_foreground) // white-only vector, so it works as a status bar icon
        .setContentTitle(res.getString(R.string.app_name))
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text)) // holiday hints don't fit on one line
        .setContentIntent(tap)
        .setAutoCancel(true)
        .build()
    try {
        nm.notify(1, n)
    } catch (_: SecurityException) { // POST_NOTIFICATIONS revoked between check and post
    }
}

class PickupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        // Work enqueued by the PoC has no date: fall back to today.
        val date = inputData.getString(KEY_DATE)?.let(LocalDate::parse) ?: LocalDate.now(STOCKHOLM)
        if (check(applicationContext, force = false, date) == null && runAttemptCount < 3) return Result.retry()
        scheduleDaily(applicationContext, ExistingWorkPolicy.APPEND_OR_REPLACE, after = date)
        return Result.success()
    }
}
