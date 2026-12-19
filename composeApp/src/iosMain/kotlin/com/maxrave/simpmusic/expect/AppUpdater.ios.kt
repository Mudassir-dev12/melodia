package com.maxrave.simpmusic.expect

actual fun downloadAndInstallUpdate(
    apkUrl: String,
    fallbackUrl: String,
) {
    openUrl(fallbackUrl)
}
