package com.maxrave.simpmusic.expect

actual fun downloadAndInstallUpdate(
    apkUrl: String,
    fallbackUrl: String,
    versionTag: String,
    autoPromptInstall: Boolean,
) {
    if (autoPromptInstall) openUrl(fallbackUrl)
}
