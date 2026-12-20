package com.maxrave.simpmusic.update

import com.maxrave.common.MelodiaLinks
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.isSuccess
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class MelodiaReleaseInfo(
    val versionTag: String,
    val publishedAt: String,
    val releaseNotesPlainText: String,
    val downloadUrl: String,
)

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val release: MelodiaReleaseInfo) : UpdateCheckResult
    data object UpToDate : UpdateCheckResult
    data object Throttled : UpdateCheckResult
    data object Disabled : UpdateCheckResult
    data object Skipped : UpdateCheckResult
    data class Error(val reason: String) : UpdateCheckResult
}

interface UpdateSource {
    suspend fun fetchLatestRelease(): Result<MelodiaReleaseInfo?>
}

@Serializable
internal data class GitHubAssetDto(
    val name: String = "",
    @SerialName("browser_download_url") val browserDownloadUrl: String = "",
)

@Serializable
internal data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    @SerialName("published_at") val publishedAt: String = "",
    val body: String? = null,
    @SerialName("html_url") val htmlUrl: String = "",
    val prerelease: Boolean = false,
    val draft: Boolean = false,
    val assets: List<GitHubAssetDto> = emptyList(),
)

/**
 * Fetches latest release metadata strictly from Melodia's GitHub repository over HTTPS.
 * Rejects any non-HTTPS URL or host outside [MelodiaLinks.ALLOWED_UPDATE_HOSTS].
 */
class MelodiaGitHubUpdateSource(
    private val httpClient: HttpClient,
    private val apiUrl: String = MelodiaLinks.releasesApiUrl,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val customFetcher: (suspend (String) -> Pair<Int, String>)? = null,
) : UpdateSource {
    private val json =
        Json {
            ignoreUnknownKeys = true
        }

    override suspend fun fetchLatestRelease(): Result<MelodiaReleaseInfo?> =
        runCatching {
            require(isAllowedUpdateUrl(apiUrl, setOf("api.github.com"))) {
                "Rejected update API URL: $apiUrl"
            }
            val responseText =
                withTimeoutOrNull(timeoutMs) {
                    if (customFetcher != null) {
                        val (statusCode, body) = customFetcher.invoke(apiUrl)
                        if (statusCode !in 200..299) {
                            error("HTTP $statusCode")
                        }
                        body
                    } else {
                        val response =
                            httpClient.get(apiUrl) {
                                header(HttpHeaders.Accept, "application/vnd.github+json")
                            }
                        if (!response.status.isSuccess()) {
                            error("HTTP ${response.status.value}")
                        }
                        response.bodyAsText()
                    }
                } ?: error("Update request timed out")

            require(responseText.length <= MAX_RESPONSE_BYTES) {
                "Update response exceeded max size"
            }

            val dto = json.decodeFromString(GitHubReleaseDto.serializer(), responseText)
            if (dto.draft || dto.prerelease || dto.tagName.isBlank()) {
                return@runCatching null
            }

            val apkDownloadUrl =
                dto.assets
                    .firstOrNull { asset ->
                        asset.name.endsWith(".apk", ignoreCase = true) &&
                            isAllowedDownloadUrl(asset.browserDownloadUrl)
                    }?.browserDownloadUrl

            val safeHtmlUrl =
                dto.htmlUrl.takeIf { isAllowedDownloadUrl(it) }
                    ?: MelodiaLinks.releasesPageUrl.orEmpty()

            val targetUrl = apkDownloadUrl ?: safeHtmlUrl
            require(isAllowedDownloadUrl(targetUrl)) {
                "Rejected download URL: $targetUrl"
            }

            MelodiaReleaseInfo(
                versionTag = dto.tagName.trim(),
                publishedAt = dto.publishedAt.take(10),
                releaseNotesPlainText = sanitizeReleaseNotes(dto.body.orEmpty()),
                downloadUrl = targetUrl,
            )
        }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 8_000L
        const val MAX_RESPONSE_BYTES = 256 * 1024
        const val MAX_NOTES_LENGTH = 600

        private val DOWNLOAD_HOSTS = setOf("github.com", "objects.githubusercontent.com")

        fun isAllowedUpdateUrl(
            urlString: String,
            allowedHosts: Set<String> = MelodiaLinks.ALLOWED_UPDATE_HOSTS,
        ): Boolean =
            runCatching {
                val parsed = Url(urlString.trim())
                parsed.protocol.name.equals("https", ignoreCase = true) &&
                    parsed.host.lowercase() in allowedHosts
            }.getOrDefault(false)

        fun isAllowedDownloadUrl(urlString: String): Boolean =
            isAllowedUpdateUrl(urlString, DOWNLOAD_HOSTS)

        fun sanitizeReleaseNotes(raw: String): String {
            if (raw.isBlank()) return ""
            var text = raw
                .replace(Regex("<[^>]+>"), " ")
                .replace(Regex("\\[([^\\]]+)]\\((https?://[^)]+)\\)"), "$1")
                .replace(Regex("https?://\\S+"), "")
                .replace(Regex("[ \\t]+"), " ")
                .replace(Regex("\\n{3,}"), "\n\n")
                .trim()
            if (text.length > MAX_NOTES_LENGTH) {
                text = text.take(MAX_NOTES_LENGTH).trimEnd() + "…"
            }
            return text
        }
    }
}

object MelodiaVersionComparator {
    private data class ParsedVersion(
        val numbers: List<Int>,
        val isPreRelease: Boolean,
    )

    fun isNewer(
        remoteTag: String,
        currentVersion: String,
    ): Boolean {
        val remote = parse(remoteTag) ?: return false
        val current = parse(currentVersion) ?: return false

        val maxLen = maxOf(remote.numbers.size, current.numbers.size)
        for (i in 0 until maxLen) {
            val r = remote.numbers.getOrElse(i) { 0 }
            val c = current.numbers.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return !remote.isPreRelease && current.isPreRelease
    }

    private fun parse(raw: String): ParsedVersion? {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
        if (cleaned.isBlank()) return null
        val core = cleaned.substringBefore('-').substringBefore('+')
        val isPre = cleaned.contains('-')
        val nums =
            core.split('.').mapNotNull { part ->
                part.trim().takeWhile { it.isDigit() }.toIntOrNull()
            }
        if (nums.isEmpty()) return null
        return ParsedVersion(nums, isPre)
    }
}

class MelodiaUpdateManager(
    private val updateSource: UpdateSource,
    private val currentVersionProvider: () -> String,
    private val clockMillis: () -> Long,
) {
    suspend fun check(
        manual: Boolean,
        autoUpdateEnabled: Boolean,
        lastCheckedEpochMs: Long,
        skippedVersion: String?,
        onCheckedTimestamp: suspend (Long) -> Unit,
    ): UpdateCheckResult {
        if (!manual && !autoUpdateEnabled) {
            return UpdateCheckResult.Disabled
        }
        val nowMs = clockMillis()
        if (!manual && lastCheckedEpochMs > 0L && (nowMs - lastCheckedEpochMs) < THROTTLE_24H_MS) {
            return UpdateCheckResult.Throttled
        }
        val fetched = updateSource.fetchLatestRelease()
        val release =
            fetched.getOrElse { err ->
                return if (manual) {
                    UpdateCheckResult.Error(err.message ?: "Unable to check for updates")
                } else {
                    UpdateCheckResult.UpToDate
                }
            }
        onCheckedTimestamp(nowMs)
        if (release == null) {
            return UpdateCheckResult.UpToDate
        }
        val currentVersion = currentVersionProvider()
        if (!MelodiaVersionComparator.isNewer(release.versionTag, currentVersion)) {
            return UpdateCheckResult.UpToDate
        }
        if (!manual && !skippedVersion.isNullOrBlank() &&
            normalizeTag(skippedVersion) == normalizeTag(release.versionTag)
        ) {
            return UpdateCheckResult.Skipped
        }
        return UpdateCheckResult.UpdateAvailable(release)
    }

    private fun normalizeTag(tag: String): String = tag.trim().removePrefix("v").removePrefix("V")

    companion object {
        const val THROTTLE_24H_MS = 24L * 60L * 60L * 1000L
    }
}

object BundledReleaseNotes {
    fun notesForCurrentVersion(versionName: String): String =
        "Melodia $versionName\n" +
            "• Updates check only Melodia's own GitHub releases.\n" +
            "• Upstream promotional links and telemetry have been removed.\n" +
            "• Includes Melodia Lite, local personalized feed, and playlist saving."
}

