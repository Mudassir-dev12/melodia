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
import java.util.concurrent.atomic.AtomicBoolean

private val isDownloadingUpdate = AtomicBoolean(false)

actual fun downloadAndInstallUpdate(
    apkUrl: String,
    fallbackUrl: String,
    versionTag: String,
    autoPromptInstall: Boolean,
) {
    val activity: AppCompatActivity = getKoin().get()
    val appContext = activity.applicationContext
    val safeTag = versionTag.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "latest" }
    val outFile = File(appContext.cacheDir, "melodia-update-$safeTag.apk")

    // If already downloaded in background, launch installer immediately
    if (outFile.exists() && outFile.length() > 1_000_000L) {
        if (autoPromptInstall) {
            launchInstaller(appContext, outFile)
        }
        return
    }

    if (!isDownloadingUpdate.compareAndSet(false, true)) {
        if (autoPromptInstall) {
            Toast.makeText(appContext, "Melodia update is downloading in background...", Toast.LENGTH_SHORT).show()
        }
        return
    }

    if (autoPromptInstall) {
        Toast.makeText(appContext, "Downloading Melodia update...", Toast.LENGTH_SHORT).show()
    }

    CoroutineScope(Dispatchers.IO).launch {
        try {
            val tmpFile = File(appContext.cacheDir, "melodia-update-$safeTag.apk.part")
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

            val activeConn = conn ?: throw IllegalStateException("Too many redirects")
            if (activeConn.responseCode !in 200..299) {
                activeConn.disconnect()
                throw IllegalStateException("HTTP ${activeConn.responseCode}")
            }

            activeConn.inputStream.use { input ->
                tmpFile.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            }
            activeConn.disconnect()

            if (outFile.exists()) outFile.delete()
            tmpFile.renameTo(outFile)

            withContext(Dispatchers.Main) {
                launchInstaller(appContext, outFile)
            }
        } catch (_: Exception) {
            if (autoPromptInstall) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(appContext, "Opening download page...", Toast.LENGTH_SHORT).show()
                    openUrl(fallbackUrl)
                }
            }
        } finally {
            isDownloadingUpdate.set(false)
        }
    }
}

private fun launchInstaller(
    appContext: android.content.Context,
    apkFile: File,
) {
    val uri =
        FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.FileProvider",
            apkFile,
        )
    val installIntent =
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    appContext.startActivity(installIntent)
}
