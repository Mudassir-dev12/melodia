package com.maxrave.simpmusic.service.announcement

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.maxrave.simpmusic.MainActivity
import com.maxrave.simpmusic.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

private const val ANNOUNCEMENT_URL = "https://melodia.mudassir-dev.me/api/v1/app/announcement"
private const val PREFS_NAME = "melodia_announcements"
private const val KEY_LAST_ID = "last_announcement_id"
private const val CHANNEL_ID = "melodia_announcements"
private const val PERIODIC_WORK_NAME = "melodia_announcement_poll"
private const val IMMEDIATE_WORK_NAME = "melodia_announcement_now"

class AnnouncementWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result =
        withContext(Dispatchers.IO) {
            try {
                val conn = (URL(ANNOUNCEMENT_URL).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 10_000
                }
                if (conn.responseCode !in 200..299) return@withContext Result.retry()
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()

                val root = JSONObject(body)
                val ann = root.optJSONObject("announcement") ?: return@withContext Result.success()
                val id = ann.optLong("id", 0L)
                val title = ann.optString("title", "").trim()
                val message = ann.optString("message", "").trim()
                val actionUrl = ann.optString("action_url", "").trim()
                if (id <= 0L || title.isEmpty() || message.isEmpty()) {
                    return@withContext Result.success()
                }

                val prefs = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val lastId = prefs.getLong(KEY_LAST_ID, 0L)
                if (id <= lastId) {
                    return@withContext Result.success()
                }

                showNotification(id.toInt(), title, message, actionUrl)
                prefs.edit().putLong(KEY_LAST_ID, id).apply()
                Result.success()
            } catch (_: Exception) {
                Result.retry()
            }
        }

    private fun showNotification(
        notificationId: Int,
        title: String,
        message: String,
        actionUrl: String,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel =
                    NotificationChannel(
                        CHANNEL_ID,
                        "Melodia Announcements",
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ).apply {
                        description = "Updates and announcements from Melodia"
                    }
                nm.createNotificationChannel(channel)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ActivityCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val intent =
            if (actionUrl.startsWith("http://") || actionUrl.startsWith("https://")) {
                Intent(Intent.ACTION_VIEW, Uri.parse(actionUrl))
            } else {
                Intent(applicationContext, MainActivity::class.java)
            }.apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }

        val pendingIntent =
            PendingIntent.getActivity(
                applicationContext,
                notificationId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val notification =
            NotificationCompat
                .Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.mono)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()

        NotificationManagerCompat.from(applicationContext).notify(9000 + (notificationId % 1000), notification)
    }

    companion object {
        fun checkNow(context: Context) {
            val constraints =
                Constraints
                    .Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                IMMEDIATE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<AnnouncementWorker>()
                    .setConstraints(constraints)
                    .build(),
            )
        }

        fun schedule(context: Context) {
            checkNow(context)
            val constraints =
                Constraints
                    .Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<AnnouncementWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(constraints)
                    .build(),
            )
        }
    }
}
