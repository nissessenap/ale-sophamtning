package io.github.nissessenap.alesopor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

fun prefs(ctx: Context) = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
fun notifyTime(ctx: Context) = prefs(ctx).run { LocalTime.of(getInt("hour", 19), getInt("minute", 0)) }

object Api {
    private const val BASE = "https://edp.ale.se/FutureWeb/SimpleWastePickup/"

    // Apostrophes give HTTP 500 on the server, so strip them.
    suspend fun search(q: String) = parseBuildings(
        http(BASE + "SearchAdress", JSONObject().put("searchText", q.replace("'", "")).toString())
    )

    /** Raw GetWastePickupSchedule JSON; parse with [parseBins]. */
    suspend fun schedule(address: String): String {
        val id = buildingId(address) ?: throw IOException("no building ID in address")
        return http(BASE + "GetWastePickupSchedule?address=" + URLEncoder.encode("($id)", "UTF-8"))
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

/** Atomic replace, so a reader (the alarm) never sees half a file. */
private fun writeAtomic(f: File, text: String) {
    val tmp = File(f.path + ".tmp")
    tmp.writeText(text)
    tmp.renameTo(f)
}

/**
 * Fetch the remote holidays.json into filesDir, at most once per 24h (failures count too).
 * A failed fetch keeps the old cache and the bundled asset.
 */
private suspend fun refreshHolidays(ctx: Context) = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    if (now - prefs(ctx).getLong("holidaysAt", 0) in 0 until TimeUnit.HOURS.toMillis(24)) return@withContext
    prefs(ctx).edit { putLong("holidaysAt", now) }
    try {
        val text = http(HOLIDAYS_URL, requireJson = false) // raw.githubusercontent serves text/plain
        parseHolidays(text) // validate before caching
        writeAtomic(File(ctx.filesDir, "holidays.json"), text)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) { // ponytail: repo is private for now, so this 404s; that's expected
    }
}

/** Holiday moves from local data only: the cached remote copy merged with the bundled asset. Never throws. */
fun loadMoves(ctx: Context): Map<LocalDate, LocalDate> {
    val bundled = runCatching { parseHolidays(ctx.assets.open("holidays.json").bufferedReader().use { it.readText() }) }.getOrNull()
    val cached = runCatching { parseHolidays(File(ctx.filesDir, "holidays.json").readText()) }.getOrNull()
    return mergeHolidays(bundled, cached)
}

/**
 * Fetch the saved address's schedule into the cache: filesDir/schedule.json, plus fetch time and address in prefs.
 * Returns false on failure; the previous cache then stays in use.
 */
suspend fun fetch(ctx: Context): Boolean {
    val address = prefs(ctx).getString("address", null) ?: return true
    refreshHolidays(ctx)
    return try {
        val json = Api.schedule(address)
        parseBins(json) // validate before caching (throws on Ale's HTML error page)
        withContext(Dispatchers.IO) {
            writeAtomic(File(ctx.filesDir, "schedule.json"), json)
            prefs(ctx).edit(commit = true) { putLong("fetchedAt", System.currentTimeMillis()); putString("cacheFor", address) }
        }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
}

/** When the cache for the saved address was fetched; null if there is none (or it is for another address). */
fun fetchedAt(ctx: Context): Instant? = prefs(ctx).run {
    if (!contains("fetchedAt") || getString("cacheFor", null) != getString("address", null)) null
    else Instant.ofEpochMilli(getLong("fetchedAt", 0))
}

/** The cached schedule for the saved address, holiday-shifted and projected from [from]; null if there is none. */
fun cachedBins(ctx: Context, from: LocalDate = LocalDate.now(STOCKHOLM)): List<Bin>? {
    if (fetchedAt(ctx) == null) return null
    return runCatching { parseBins(File(ctx.filesDir, "schedule.json").readText(), loadMoves(ctx), from) }.getOrNull()
}

private fun online() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

/**
 * Keep the cache fresh with one fetch a day, a few hours before the reminder ([dailyFetchDelay]).
 * KEEP on app start so it isn't reset; [timeChanged] re-enqueues it for the new reminder time.
 */
fun schedulePeriodicFetch(ctx: Context, timeChanged: Boolean = false) {
    val delay = dailyFetchDelay(ZonedDateTime.now(STOCKHOLM), notifyTime(ctx))
    val req = PeriodicWorkRequestBuilder<PickupWorker>(24, TimeUnit.HOURS, FETCH_FLEX.toMinutes(), TimeUnit.MINUTES)
        .setInitialDelay(delay.toMinutes(), TimeUnit.MINUTES)
        .setConstraints(online())
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)
        .build()
    val wm = WorkManager.getInstance(ctx)
    wm.cancelUniqueWork("fetch") // the old every-6h job
    // UPDATE would keep the old enqueue time (and so the old window); a new time needs a fresh schedule.
    wm.enqueueUniquePeriodicWork("dailyFetch", if (timeChanged) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE else ExistingPeriodicWorkPolicy.KEEP, req)
}

/** One extra fetch as soon as there is network: after a failed fetch in the app, or a stale cache at reminder time. */
fun fetchSoon(ctx: Context) {
    val req = OneTimeWorkRequestBuilder<PickupWorker>()
        .setConstraints(online())
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
        .build()
    WorkManager.getInstance(ctx).enqueueUniqueWork("fetchSoon", ExistingWorkPolicy.KEEP, req)
}

private const val CHANNEL = "pickup"

fun ensureChannel(ctx: Context) = NotificationManagerCompat.from(ctx).createNotificationChannel(
    NotificationChannel(CHANNEL, localized(ctx).getString(R.string.notif_channel_name), NotificationManager.IMPORTANCE_DEFAULT)
)

/** True when nothing we post would be shown: app notifications off, or our channel turned off. */
fun notificationsBlocked(ctx: Context): Boolean {
    val nm = NotificationManagerCompat.from(ctx)
    return !nm.areNotificationsEnabled() || nm.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
}

fun notify(ctx: Context, text: String) {
    val res = localized(ctx)
    ensureChannel(ctx)
    val nm = NotificationManagerCompat.from(ctx)
    if (!nm.areNotificationsEnabled()) return
    val tap = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    val n = NotificationCompat.Builder(ctx, CHANNEL)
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

/** Fetch only: never posts the reminder (the alarm does, see ReminderReceiver.kt). */
class PickupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = when {
        fetch(applicationContext) -> Result.success()
        runAttemptCount < 5 -> Result.retry()
        else -> Result.failure() // the alarm warns once the cache is 48h old
    }
}
