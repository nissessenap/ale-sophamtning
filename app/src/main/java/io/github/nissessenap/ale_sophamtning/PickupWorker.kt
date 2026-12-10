package io.github.nissessenap.ale_sophamtning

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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

/** Ale's errors come back as HTTP 500 + an HTML "Runtime Error" page, never JSON, hence [httpBytes] requires JSON. */
private suspend fun http(url: String, postBody: String? = null): String = httpBytes(url, postBody).decodeToString()

/** Follows redirects within https (GitHub release downloads redirect to release-assets.githubusercontent.com). */
private suspend fun httpBytes(url: String, postBody: String? = null, requireJson: Boolean = true): ByteArray = withContext(Dispatchers.IO) {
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
        c.inputStream.use { it.readBytes() }
    } finally {
        c.disconnect()
    }
}

// Fixed release `holidays`, published by .github/workflows/holidays-publish.yml (signed, see docs/RELEASING.md).
private const val HOLIDAYS_URL = "https://github.com/NissesSenap/ale-sophamtning/releases/download/holidays/holidays.json"

/** Atomic replace, so a reader (the alarm) never sees half a file. */
private fun writeAtomic(f: File, bytes: ByteArray) {
    val tmp = File(f.path + ".tmp")
    tmp.writeBytes(bytes)
    if (!tmp.renameTo(f)) throw IOException("rename to $f failed")
}

/** Compiled-in public key for the signed holiday data. */
private fun holidaysKey(ctx: Context) = parsePublicKey(
    ctx.assets.open("holidays.pub.pem").bufferedReader().use {
        it.readText()
    }
)

private fun bundledHolidays(ctx: Context) = runCatching {
    parseHolidays(ctx.assets.open("holidays.json").bufferedReader().use { it.readText() })
}.getOrNull()

/** The cached download, re-verified on every load: a cache file without a valid signature is ignored. */
private fun cachedHolidays(ctx: Context) = runCatching {
    verifiedHolidays(File(ctx.filesDir, "holidays.json").readBytes(), File(ctx.filesDir, "holidays.json.sig").readBytes(), holidaysKey(ctx))
}.getOrNull()

/**
 * Fetch the signed remote holidays.json into filesDir, at most once per 24h (failures count too). Only cached if
 * the signature verifies and it is not older than the bundled/cached data ([acceptDownload]). Any failure keeps
 * the old cache and the bundled asset, silently.
 */
private suspend fun refreshHolidays(ctx: Context) = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    if (now - prefs(ctx).getLong("holidaysAt", 0) in 0 until TimeUnit.HOURS.toMillis(24)) return@withContext
    prefs(ctx).edit { putLong("holidaysAt", now) }
    try {
        val data = httpBytes(HOLIDAYS_URL, requireJson = false) // release assets are application/octet-stream
        val sig = httpBytes("$HOLIDAYS_URL.sig", requireJson = false)
        acceptDownload(data, sig, holidaysKey(ctx), bundledHolidays(ctx), cachedHolidays(ctx)) ?: return@withContext
        // A crash between the two renames leaves a mismatched pair: it fails verification and is ignored.
        writeAtomic(File(ctx.filesDir, "holidays.json.sig"), sig)
        writeAtomic(File(ctx.filesDir, "holidays.json"), data)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) { // offline, 404 (not published yet), etc.: keep what we have
    }
}

/** Holiday moves from local data only: the verified cached download merged with the bundled asset. Never throws. */
fun loadMoves(ctx: Context): Map<LocalDate, LocalDate> = mergeHolidays(bundledHolidays(ctx), cachedHolidays(ctx))

private val fetchLock = Mutex()

/**
 * Fetch the saved address's schedule into the cache: filesDir/schedule.json, plus fetch time and address in prefs.
 * Returns false on failure; the previous cache then stays in use. Serialized: the app and the worker can both
 * fetch, and an overlap could leave one address's schedule cached for another.
 */
suspend fun fetch(ctx: Context): Boolean = fetchLock.withLock {
    val address = prefs(ctx).getString("address", null) ?: return true
    refreshHolidays(ctx)
    try {
        val json = Api.schedule(address)
        parseBins(json) // validate before caching (throws on Ale's HTML error page)
        withContext(Dispatchers.IO) {
            writeAtomic(File(ctx.filesDir, "schedule.json"), json.toByteArray())
            prefs(ctx).edit(commit = true) {
                putLong("fetchedAt", System.currentTimeMillis())
                putString("cacheFor", address)
            }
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
    if (!contains("fetchedAt") || getString("cacheFor", null) != getString("address", null)) {
        null
    } else {
        Instant.ofEpochMilli(getLong("fetchedAt", 0))
    }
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
