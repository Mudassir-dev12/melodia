package com.maxrave.simpmusic.expect

expect fun downloadAndInstallUpdate(
    apkUrl: String,
    fallbackUrl: String,
    versionTag: String = "",
    autoPromptInstall: Boolean = true,
)
