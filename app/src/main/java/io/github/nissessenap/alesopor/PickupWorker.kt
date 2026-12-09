package io.github.nissessenap.alesopor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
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
        http("SearchAdress", JSONObject().put("searchText", q.replace("'", "")).toString())
    )

    suspend fun schedule(address: String): List<Bin> {
        val id = buildingId(address) ?: throw IOException("Inget ID i adressen")
        return parseBins(http("GetWastePickupSchedule?address=" + URLEncoder.encode("($id)", "UTF-8")))
    }

    private suspend fun http(path: String, postBody: String? = null): String = withContext(Dispatchers.IO) {
        val c = URL(BASE + path).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 15_000
            if (postBody != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(postBody.toByteArray()) }
            }
            // Errors come back as HTTP 500 + an HTML "Runtime Error" page, never JSON.
            if (c.responseCode != 200 || c.contentType?.contains("json") != true) {
                throw IOException("HTTP ${c.responseCode} ${c.contentType}")
            }
            c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}

/** Enqueue the next daily check. REPLACE from the app; APPEND_OR_REPLACE from inside the worker so it doesn't cancel itself. */
fun scheduleDaily(ctx: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
    val delay = delayUntil(ZonedDateTime.now(), notifyTime(ctx))
    val req = OneTimeWorkRequestBuilder<PickupWorker>()
        .setInitialDelay(delay.toMillis(), TimeUnit.MILLISECONDS)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .build()
    WorkManager.getInstance(ctx).enqueueUniqueWork("daily", policy, req)
}

/** Fetch and notify if something is due tomorrow. With force=true always posts (for "Testa notis nu"). Returns false on fetch error. */
suspend fun check(ctx: Context, force: Boolean): Boolean {
    val address = prefs(ctx).getString("address", null) ?: return true
    val bins = try {
        Api.schedule(address)
    } catch (e: Exception) {
        if (force) notify(ctx, "Kunde inte hämta schemat: ${e.message}")
        return false
    }
    val text = dueTomorrowText(bins, LocalDate.now())
    if (text != null) notify(ctx, text) else if (force) notify(ctx, "Inget hämtas imorgon")
    return true
}

fun notify(ctx: Context, text: String) {
    val nm = NotificationManagerCompat.from(ctx)
    nm.createNotificationChannel(NotificationChannel("pickup", "Sophämtning", NotificationManager.IMPORTANCE_DEFAULT))
    if (!nm.areNotificationsEnabled()) return
    val n = NotificationCompat.Builder(ctx, "pickup")
        .setSmallIcon(android.R.drawable.ic_popup_reminder)
        .setContentTitle("Sophämtning Ale")
        .setContentText(text)
        .setAutoCancel(true)
        .build()
    try {
        nm.notify(1, n)
    } catch (_: SecurityException) { // POST_NOTIFICATIONS revoked between check and post
    }
}

class PickupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (!check(applicationContext, force = false) && runAttemptCount < 3) return Result.retry()
        scheduleDaily(applicationContext, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }
}
