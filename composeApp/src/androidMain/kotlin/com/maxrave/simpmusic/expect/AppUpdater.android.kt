package com.maxrave.simpmusic.expect

import android.content.Intent
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.mp.KoinPlatform.getKoin
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

actual fun downloadAndInstallUpdate(
    apkUrl: String,
    fallbackUrl: String,
) {
    val activity: AppCompatActivity = getKoin().get()
    val appContext = activity.applicationContext
    Toast.makeText(appContext, "Downloading Melodia update...", Toast.LENGTH_SHORT).show()

    CoroutineScope(Dispatchers.IO).launch {
        try {
            val outFile = File(appContext.cacheDir, "melodia-update.apk")
            if (outFile.exists()) outFile.delete()

            var currentUrl = apkUrl
            var conn: HttpURLConnection? = null
            for (hop in 0 until 5) {
                val c = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 15_000
                    readTimeout = 60_000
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

            val activeConn = conn ?: throw IllegalStateException("Too many redirects")
            if (activeConn.responseCode !in 200..299) {
                activeConn.disconnect()
                throw IllegalStateException("HTTP ${activeConn.responseCode}")
            }

            activeConn.inputStream.use { input ->
                outFile.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            }
            activeConn.disconnect()

            val uri =
                FileProvider.getUriForFile(
                    appContext,
                    "${appContext.packageName}.FileProvider",
                    outFile,
                )
            val installIntent =
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            withContext(Dispatchers.Main) {
                appContext.startActivity(installIntent)
            }
        } catch (_: Exception) {
            withContext(Dispatchers.Main) {
                Toast.makeText(appContext, "Opening download page...", Toast.LENGTH_SHORT).show()
                openUrl(fallbackUrl)
            }
        }
    }
}
