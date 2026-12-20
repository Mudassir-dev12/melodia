package com.maxrave.simpmusic.service.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.maxrave.simpmusic.BuildConfig
import com.maxrave.simpmusic.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

private const val UPDATE_URL = "https://melodia.mudassir-dev.me/api/v1/app/update"
private const val PREFS_NAME = "melodia_bg_updates"
private const val KEY_NOTIFIED_TAG = "notified_update_tag"
private const val CHANNEL_ID = "melodia_updates"
private const val WORK_NAME = "melodia_background_update_check"

class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result =
        withContext(Dispatchers.IO) {
            try {
                val conn = (URL(UPDATE_URL).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 10_000
                }
                if (conn.responseCode !in 200..299) {
                    conn.disconnect()
                    return@withContext Result.retry()
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()

                val json = JSONObject(body)
                val tagName = json.optString("tag_name", "").trim()
                if (tagName.isEmpty() || !isRemoteNewer(tagName, BuildConfig.VERSION_NAME)) {
                    return@withContext Result.success()
                }

                val apkUrl =
                    if (BuildConfig.IS_LITE) {
                        json.optString("lite_apk_url", "https://melodia.mudassir-dev.me/downloads/Melodia-Lite.apk")
                    } else {
                        json.optString("apk_url", "https://melodia.mudassir-dev.me/downloads/Melodia.apk")
                    }

                val safeTag = tagName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "latest" }
                val outFile = File(applicationContext.cacheDir, "melodia-update-$safeTag.apk")
                if (!outFile.exists() || outFile.length() < 1_000_000L) {
                    downloadApk(apkUrl, outFile)
                }

                val prefs = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                if (prefs.getString(KEY_NOTIFIED_TAG, "") != tagName && outFile.exists() && outFile.length() > 1_000_000L) {
                    showInstallNotification(tagName, outFile)
                    prefs.edit().putString(KEY_NOTIFIED_TAG, tagName).apply()
                }
                Result.success()
            } catch (_: Exception) {
                Result.retry()
            }
        }

    private fun downloadApk(
        apkUrl: String,
        outFile: File,
    ) {
        val tmpFile = File(applicationContext.cacheDir, "${outFile.name}.part")
        if (tmpFile.exists()) tmpFile.delete()

        var currentUrl = apkUrl
        var conn: HttpURLConnection? = null
        for (hop in 0 until 5) {
            val c = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15_000
                readTimeout = 120_000
            }
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location")
                c.disconnect()
                if (loc.isNullOrBlank()) break
                currentUrl = loc
                continue
            }
            conn = c
            break
        }

        val activeConn = conn ?: return
        if (activeConn.responseCode !in 200..299) {
            activeConn.disconnect()
            return
        }
        activeConn.inputStream.use { input ->
            tmpFile.outputStream().use { output ->
                input.copyTo(output, bufferSize = 32 * 1024)
            }
        }
        activeConn.disconnect()
        if (outFile.exists()) outFile.delete()
        tmpFile.renameTo(outFile)
    }

    private fun showInstallNotification(
        tagName: String,
        apkFile: File,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Melodia App Updates",
                        NotificationManager.IMPORTANCE_HIGH,
                    ).apply {
                        description = "Notifies when a downloaded Melodia update is ready to install"
                    },
                )
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ActivityCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val uri =
            FileProvider.getUriForFile(
                applicationContext,
                "${applicationContext.packageName}.FileProvider",
                apkFile,
            )
        val installIntent =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        val pendingIntent =
            PendingIntent.getActivity(
                applicationContext,
                8801,
                installIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val notification =
            NotificationCompat
                .Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.mono)
                .setContentTitle("Melodia $tagName ready")
                .setContentText("Update downloaded in background. Tap to install.")
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()

        NotificationManagerCompat.from(applicationContext).notify(8801, notification)
    }

    private fun isRemoteNewer(
        remoteTag: String,
        localVersion: String,
    ): Boolean {
        val remoteParts = parseVersionParts(remoteTag)
        val localParts = parseVersionParts(localVersion)
        val maxLen = maxOf(remoteParts.size, localParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val l = localParts.getOrElse(i) { 0 }
            if (r != l) return r > l
        }
        return false
    }

    private fun parseVersionParts(raw: String): List<Int> {
        val cleaned = raw.trim().removePrefix("v").substringBefore("-")
        return cleaned.split(".").map { it.toIntOrNull() ?: 0 }
    }

    companion object {
        fun schedule(context: Context) {
            val constraints =
                Constraints
                    .Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<UpdateCheckWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(constraints)
                    .build(),
            )
        }
    }
}
